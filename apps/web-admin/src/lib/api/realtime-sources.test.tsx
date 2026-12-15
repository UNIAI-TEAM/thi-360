import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor } from "@testing-library/react";
import { DeskHttpError } from "@thi360/api-client";
import {
  createRealtimeHub,
  isSessionLoss,
  RealtimeProvider,
  type RealtimeHub,
  type SseFrame,
} from "@thi360/web-kit/realtime";
import { StrictMode, useEffect } from "react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import {
  createGatedClientStore,
  gatedSourceFetch,
  GatedStoreProvider,
  setGatedQueryData,
  useGatedQuery,
  useGatedStore,
} from "./gated-query";
import { keepPreviousWhileSameScope } from "./keep-previous";
import { getPrincipalGuard } from "./principal-guard";
import { ApiStatusError } from "./query-client";
import { REALTIME_SOURCES, type RealtimeSourceSpec } from "./realtime-sources";
import { createControllableRealtimeHub } from "./realtime-test-helpers";

describe("REALTIME_SOURCES gating", () => {
  it("late 2xx started before denial stays hidden", async () => {
    const resourceId = "ticket-late-2xx";
    const ticketSource = REALTIME_SOURCES.deskTicket.source(resourceId);
    const messagesSource = REALTIME_SOURCES.deskTicketMessages.source(resourceId);
    const lateTicket = Promise.withResolvers<{ code: string }>();

    function Probe() {
      const query = useGatedQuery({
        source: ticketSource,
        spec: REALTIME_SOURCES.deskTicket,
        queryKey: ["probe-late-2xx", resourceId],
        queryFn: () => lateTicket.promise,
        retry: false,
      });
      return (
        <div data-testid="probe" data-status={query.status}>
          {query.data?.code ?? "HIDDEN"}
        </div>
      );
    }

    const { gatedStore } = renderWithProviders(<Probe />);

    await expect(
      gatedSourceFetch(gatedStore, messagesSource, async () => {
        throw new DeskHttpError(404);
      }),
    ).rejects.toBeInstanceOf(DeskHttpError);

    await act(async () => {
      lateTicket.resolve({ code: "HT-STALE-LATE-2XX" });
    });
    await waitFor(() =>
      expect(screen.getByTestId("probe")).toHaveAttribute("data-status", "success"),
    );

    expect(screen.getByTestId("probe")).toHaveTextContent("HIDDEN");
    expect(screen.queryByText("HT-STALE-LATE-2XX")).toBeNull();
  });

  const allSpecs: RealtimeSourceSpec[] = Object.values(REALTIME_SOURCES);

  it.each(allSpecs.map((spec) => [spec.id, spec] as const))(
    "AC-7 / QC-2 [%s]: 200 -> 403 -> 503 -> late 200 ẩn hoàn toàn cho đến 200 mới; nguồn khác vẫn cập nhật",
    async (_id, spec) => {
      const source = spec.source("res-1");
      const otherSpec =
        spec.gate === "dash-grading"
          ? REALTIME_SOURCES.dashOrdersAttention
          : REALTIME_SOURCES.dashGradingCounts;
      const otherSource = otherSpec.source("other-res");

      let mode: "initial" | "late" | "403" | "503" | "recovered" = "initial";
      let otherValue = "OTHER-V1";
      let lateDeferred = Promise.withResolvers<{ label: string }>();

      function Harness() {
        const main = useGatedQuery({
          source,
          spec,
          queryKey: ["qc2-main", spec.id],
          retry: false,
          queryFn: async () => {
            if (mode === "initial") return { label: `DATA-${spec.id}-V1` };
            if (mode === "late") return lateDeferred.promise;
            if (mode === "403") throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
            if (mode === "503") throw new ApiStatusError(503, "down", "INTERNAL_ERROR");
            return { label: `DATA-${spec.id}-V2` };
          },
        });
        const other = useGatedQuery({
          source: otherSource,
          spec: otherSpec,
          queryKey: ["qc2-other", spec.id],
          retry: false,
          queryFn: async () => ({ label: otherValue }),
        });
        return (
          <div>
            <span data-testid="main">{main.data?.label ?? "HIDDEN"}</span>
            <span data-testid="main-denied">{main.denied ? String(main.denied.status) : "none"}</span>
            <span data-testid="other">{other.data?.label ?? "HIDDEN"}</span>
          </div>
        );
      }

      const { client, gatedStore } = renderWithProviders(<Harness />);
      await waitFor(() => expect(screen.getByTestId("main")).toHaveTextContent(`DATA-${spec.id}-V1`));
      expect(screen.getByTestId("other")).toHaveTextContent("OTHER-V1");

      // Bắt đầu 1 lượt GET đang treo trước khi 403 xảy ra.
      lateDeferred = Promise.withResolvers<{ label: string }>();
      mode = "late";
      const hangingPromise = gatedSourceFetch(gatedStore, source, () => lateDeferred.promise, {
        denyStatuses: spec.denyStatuses,
      });

      // 403 xảy ra: ẩn ngay dữ liệu cũ.
      mode = "403";
      await act(async () => {
        await client.refetchQueries({ queryKey: ["qc2-main", spec.id] });
      });
      expect(screen.getByTestId("main")).toHaveTextContent("HIDDEN");
      expect(screen.getByTestId("main-denied")).toHaveTextContent("403");

      // Nguồn khác vẫn cập nhật bình thường trong khi nguồn này bị ẩn.
      otherValue = "OTHER-V2";
      await act(async () => {
        await client.refetchQueries({ queryKey: ["qc2-other", spec.id] });
      });
      await waitFor(() => expect(screen.getByTestId("other")).toHaveTextContent("OTHER-V2"));

      // Lượt sau 503: vẫn giữ ẩn.
      mode = "503";
      await act(async () => {
        await client.refetchQueries({ queryKey: ["qc2-main", spec.id] });
      });
      expect(screen.getByTestId("main")).toHaveTextContent("HIDDEN");

      // Phản hồi 200 muộn khởi phát trước 403 về sau: không được mở lại.
      await act(async () => {
        lateDeferred.resolve({ label: `STALE-LATE-${spec.id}` });
        await hangingPromise;
      });
      expect(screen.getByTestId("main")).toHaveTextContent("HIDDEN");
      expect(screen.queryByText(`STALE-LATE-${spec.id}`)).toBeNull();

      // Lượt GET mới sau denial trả 200: mở lại với dữ liệu mới.
      mode = "recovered";
      await act(async () => {
        await client.refetchQueries({ queryKey: ["qc2-main", spec.id] });
      });
      expect(screen.getByTestId("main")).toHaveTextContent(`DATA-${spec.id}-V2`);
      expect(screen.getByTestId("main-denied")).toHaveTextContent("none");
    },
  );

  it("đối chứng 200 -> 503 giữ nguyên dữ liệu cũ; hai truy vấn cùng đường dẫn khác bộ lọc độc lập nhau; 401 là mất phiên", async () => {
    const sourceA = REALTIME_SOURCES.deskQueue.source("state=NEW");
    const sourceB = REALTIME_SOURCES.deskQueue.source("state=IN_PROGRESS");
    let failA: number | null = null;
    const failB: number | null = null;

    function TwoFilters() {
      const qA = useGatedQuery({
        source: sourceA,
        spec: REALTIME_SOURCES.deskQueue,
        queryKey: ["two-filters", "A"],
        retry: false,
        queryFn: async () => {
          if (failA) throw new ApiStatusError(failA);
          return { label: "FILTER-A-DATA" };
        },
      });
      const qB = useGatedQuery({
        source: sourceB,
        spec: REALTIME_SOURCES.deskQueue,
        queryKey: ["two-filters", "B"],
        retry: false,
        queryFn: async () => {
          if (failB) throw new ApiStatusError(failB);
          return { label: "FILTER-B-DATA" };
        },
      });
      return (
        <div>
          <span data-testid="a">{qA.data?.label ?? "HIDDEN"}</span>
          <span data-testid="b">{qB.data?.label ?? "HIDDEN"}</span>
        </div>
      );
    }

    const { client } = renderWithProviders(<TwoFilters />);
    await waitFor(() => expect(screen.getByTestId("a")).toHaveTextContent("FILTER-A-DATA"));
    await waitFor(() => expect(screen.getByTestId("b")).toHaveTextContent("FILTER-B-DATA"));

    // 200 -> 503 trên A: giữ nguyên dữ liệu A.
    failA = 503;
    await act(async () => {
      await client.refetchQueries({ queryKey: ["two-filters", "A"] });
    });
    expect(screen.getByTestId("a")).toHaveTextContent("FILTER-A-DATA");

    // 403 trên A: chỉ A bị ẩn, B cùng endpoint nhưng khác bộ lọc vẫn giữ nguyên.
    failA = 403;
    await act(async () => {
      await client.refetchQueries({ queryKey: ["two-filters", "A"] });
    });
    expect(screen.getByTestId("a")).toHaveTextContent("HIDDEN");
    expect(screen.getByTestId("b")).toHaveTextContent("FILTER-B-DATA");

    // 401 vẫn là lỗi mất phiên (session loss), không che giấu như 403 tài nguyên.
    expect(isSessionLoss(new ApiStatusError(401))).toBe(true);
    expect(isSessionLoss(new ApiStatusError(403, "", "FORBIDDEN"))).toBe(false);
  });

  it("R1-2 (red-first): 403 xóa dữ liệu cached trong QueryClient để không lộ lại qua cache hoặc khi quay lại trang", async () => {
    const source = REALTIME_SOURCES.deskIncident.source("inc-cache-clear");
    const queryKey = ["r1-2-cache", "inc-cache-clear"] as const;
    let shouldDeny = false;
    let pendingRemount: PromiseWithResolvers<{ title: string }> | null = null;

    function IncidentProbe() {
      const q = useGatedQuery({
        source,
        spec: REALTIME_SOURCES.deskIncident,
        queryKey,
        retry: false,
        gcTime: 60_000,
        queryFn: async () => {
          if (pendingRemount) return pendingRemount.promise;
          if (shouldDeny) throw new DeskHttpError(403);
          return { title: "SECRET-INCIDENT-CACHE" };
        },
      });
      return <div data-testid="inc">{q.data?.title ?? "HIDDEN"}</div>;
    }

    const { client, gatedStore, unmount } = renderWithProviders(<IncidentProbe />);
    await waitFor(() => expect(screen.getByTestId("inc")).toHaveTextContent("SECRET-INCIDENT-CACHE"));

    shouldDeny = true;
    await act(async () => {
      await client.refetchQueries({ queryKey });
    });
    expect(screen.getByTestId("inc")).toHaveTextContent("HIDDEN");
    expect(client.getQueryData(queryKey)).toBeUndefined();

    // Quay lại trang trong khi GET mới đang chờ: dữ liệu bị từ chối tuyệt đối không hiện lại.
    unmount();
    pendingRemount = Promise.withResolvers<{ title: string }>();
    renderWithProviders(<IncidentProbe />, { client, gatedStore });
    expect(screen.getByTestId("inc")).toHaveTextContent("HIDDEN");
    expect(screen.queryByText("SECRET-INCIDENT-CACHE")).toBeNull();

    await act(async () => {
      pendingRemount?.resolve({ title: "RECOVERED-INCIDENT" });
    });
    await waitFor(() => expect(screen.getByTestId("inc")).toHaveTextContent("RECOVERED-INCIDENT"));
  });

  it("R1-6 (red-first): setGatedQueryData không ghi bẩn QueryCache khi nguồn đang bị từ chối", async () => {
    const source = REALTIME_SOURCES.deskIncident.source("inc-r1-6");
    const queryKey = ["desk-incident", "inc-r1-6"] as const;

    const { client, gatedStore } = renderWithProviders(<div />);
    await expect(
      gatedSourceFetch(gatedStore, source, async () => {
        throw new DeskHttpError(403);
      }),
    ).rejects.toBeInstanceOf(DeskHttpError);

    const written = setGatedQueryData(gatedStore, source, queryKey, {
      title: "MUTATED-WHILE-DENIED",
    });

    expect(written).toBeUndefined();
    expect(client.getQueryData(queryKey)).toBeUndefined();
  });

  it("R1-9 (red-first): đăng ký hub.subscribe trước lượt queryFn đầu và đọc bù 1 lượt khi cache đã ấm trên hub healthy", async () => {
    const order: string[] = [];
    const baseHub = createControllableRealtimeHub("healthy");
    const wrappedHub: RealtimeHub = {
      ...baseHub,
      subscribe(topic, key, onSync) {
        order.push("hub.subscribe");
        return baseHub.subscribe(topic, key, onSync);
      },
    };

    const coldSource = REALTIME_SOURCES.deskQueue.source("cold");
    function ColdProbe() {
      const q = useGatedQuery({
        source: coldSource,
        spec: REALTIME_SOURCES.deskQueue,
        queryKey: ["r1-9-cold"],
        retry: false,
        queryFn: async () => {
          order.push("queryFn.start");
          return { ok: true };
        },
      });
      return <div data-testid="cold">{q.data ? "OK" : "WAIT"}</div>;
    }

    renderWithProviders(
      <RealtimeProvider hub={wrappedHub}>
        <ColdProbe />
      </RealtimeProvider>,
    );
    await waitFor(() => expect(screen.getByTestId("cold")).toHaveTextContent("OK"));
    expect(order.slice(0, 2)).toEqual(["hub.subscribe", "queryFn.start"]);

    // Warm cache (staleTime > 0) khi gắn vào hub đã healthy: phải đọc bù 1 lượt sau khi đăng ký.
    const warmSource = REALTIME_SOURCES.deskQueue.source("warm");
    const warmKey = ["r1-9-warm"] as const;
    const warmQueryFn = vi.fn(async () => ({ label: "FRESH-FROM-ATTACH" }));

    function WarmProbe() {
      const q = useGatedQuery({
        source: warmSource,
        spec: REALTIME_SOURCES.deskQueue,
        queryKey: warmKey,
        staleTime: 60_000,
        retry: false,
        queryFn: warmQueryFn,
      });
      return <div data-testid="warm">{q.data?.label ?? "EMPTY"}</div>;
    }

    const first = renderWithProviders(<div />);
    first.client.setQueryData(warmKey, { label: "WARM-CACHE" });
    first.unmount();

    renderWithProviders(
      <RealtimeProvider hub={baseHub}>
        <WarmProbe />
      </RealtimeProvider>,
      { client: first.client },
    );

    await waitFor(() => expect(warmQueryFn).toHaveBeenCalledTimes(1));
  });

  it("R1-10 (red-first): ẩn tab quá hiddenCloseMs rồi quay lại (visible + ready) dưới createRealtimeHub thật không bắn 2 GET song song", async () => {
    let visible = true;
    const visListeners = new Set<(next: boolean) => void>();
    const visibility = {
      isVisible: () => visible,
      subscribe: (listener: (next: boolean) => void) => {
        visListeners.add(listener);
        return () => visListeners.delete(listener);
      },
    };
    const setVisible = (next: boolean) => {
      visible = next;
      for (const listener of [...visListeners]) listener(next);
    };
    const locks = {
      request: async <T,>(
        _name: string,
        _options: { signal?: AbortSignal } | (() => Promise<T>),
        callback?: () => Promise<T>,
      ): Promise<T> => {
        const fn = typeof _options === "function" ? _options : callback!;
        return fn();
      },
    };
    const createChannel = () => ({
      postMessage: () => {},
      addEventListener: () => {},
      removeEventListener: () => {},
      close: () => {},
    });
    let streamRelease: Array<() => void> = [];

    const realHub = createRealtimeHub({
      hiddenCloseMs: 40,
      supportsStreamingFetch: true,
      locks,
      createChannel,
      visibility,
      principal: () => "APP:admin-sync-gate",
      sessionEventId: () => "se-sync-gate",
      epoch: () => 1,
      open: async (signal) => {
        const frames: AsyncIterable<SseFrame> = {
          [Symbol.asyncIterator]() {
            let sentReady = false;
            return {
              async next() {
                if (signal.aborted) return { value: undefined, done: true };
                if (!sentReady) {
                  sentReady = true;
                  return { value: { event: "ready", key: null }, done: false };
                }
                await new Promise<void>((resolve) => {
                  if (signal.aborted) {
                    resolve();
                    return;
                  }
                  const done = () => resolve();
                  signal.addEventListener("abort", done, { once: true });
                  streamRelease.push(done);
                });
                return { value: undefined, done: true };
              },
            };
          },
        };
        return {
          kind: "open",
          principal: "APP:admin-sync-gate",
          frames,
          close() {
            for (const fn of streamRelease) fn();
            streamRelease = [];
          },
        };
      },
    });

    let inFlight = 0;
    let maxConcurrent = 0;
    let fetchCount = 0;
    const pendingResolvers: Array<() => void> = [];
    let holdFetches = false;

    const source = REALTIME_SOURCES.deskQueue.source("r1-10-sync");
    function SyncProbe() {
      const q = useGatedQuery({
        source,
        spec: REALTIME_SOURCES.deskQueue,
        queryKey: ["r1-10-sync"],
        retry: false,
        queryFn: async () => {
          fetchCount += 1;
          inFlight += 1;
          maxConcurrent = Math.max(maxConcurrent, inFlight);
          try {
            if (holdFetches) {
              await new Promise<void>((resolve) => {
                pendingResolvers.push(resolve);
              });
            }
            return { count: fetchCount };
          } finally {
            inFlight -= 1;
          }
        },
      });
      return <div data-testid="sync-count">{q.data?.count ?? 0}</div>;
    }

    try {
      renderWithProviders(
        <RealtimeProvider hub={realHub}>
          <SyncProbe />
        </RealtimeProvider>,
      );

      await waitFor(() => expect(realHub.health().kind).toBe("healthy"));
      await waitFor(() => expect(fetchCount).toBeGreaterThanOrEqual(1));

      // Ẩn tab quá hiddenCloseMs (40ms) cho tới khi hub đóng kênh về idle.
      act(() => {
        setVisible(false);
      });
      await waitFor(() => expect(realHub.health().kind).toBe("idle"));

      // Bật giữ GET đang bay rồi quay lại tab: visible + ready không được tạo 2 GET song song.
      maxConcurrent = 0;
      holdFetches = true;
      act(() => {
        setVisible(true);
      });

      await waitFor(() => expect(realHub.health().kind).toBe("healthy"));
      await waitFor(() => expect(pendingResolvers.length).toBeGreaterThanOrEqual(1));
      // Cho microtask/event ổn định trước khi thả GET đầu.
      await act(async () => {
        await new Promise((r) => setTimeout(r, 25));
      });
      expect(maxConcurrent).toBe(1);

      holdFetches = false;
      await act(async () => {
        while (pendingResolvers.length > 0) {
          pendingResolvers.shift()?.();
          await Promise.resolve();
        }
      });
      await waitFor(() => expect(inFlight).toBe(0));
      expect(maxConcurrent).toBe(1);
    } finally {
      realHub.dispose();
    }
  });

  it("R1-2: đổi bộ lọc A (403) -> B (200) -> quay lại A (đang tải) và late 200 không lộ dữ liệu qua placeholder hay cache", async () => {
    const pendingBackToA = Promise.withResolvers<{ label: string }>();
    const pendingSwitchToC = Promise.withResolvers<{ label: string }>();
    const lateA = Promise.withResolvers<{ label: string }>();
    let stateA: "ok" | "403" | "pending" = "ok";

    function FilterProbe({ filter }: { filter: "A" | "B" | "C" }) {
      const queryKey = ["r1-2-matrix", "scope", filter] as const;
      const source = REALTIME_SOURCES.deskQueue.source(filter);
      const q = useGatedQuery({
        source,
        spec: REALTIME_SOURCES.deskQueue,
        queryKey,
        retry: false,
        placeholderData: keepPreviousWhileSameScope(queryKey),
        queryFn: async () => {
          if (filter === "B") return { label: "FILTER-B-OK" };
          if (filter === "C") return pendingSwitchToC.promise;
          if (stateA === "403") throw new DeskHttpError(403);
          if (stateA === "pending") return pendingBackToA.promise;
          return { label: "SECRET-FILTER-A" };
        },
      });
      return <div data-testid="matrix">{q.data?.label ?? "HIDDEN"}</div>;
    }

    const { client, gatedStore, rerender } = renderWithProviders(<FilterProbe filter="A" />);
    await waitFor(() => expect(screen.getByTestId("matrix")).toHaveTextContent("SECRET-FILTER-A"));

    // Bắt đầu 1 late 200 trước khi A bị 403.
    const lateFetch = gatedSourceFetch(
      gatedStore,
      REALTIME_SOURCES.deskQueue.source("A"),
      () => lateA.promise,
      { denyStatuses: REALTIME_SOURCES.deskQueue.denyStatuses, queryKey: ["r1-2-matrix", "scope", "A"] },
    );

    stateA = "403";
    await act(async () => {
      await client.refetchQueries({ queryKey: ["r1-2-matrix", "scope", "A"] });
    });
    expect(screen.getByTestId("matrix")).toHaveTextContent("HIDDEN");

    // Late 200 về sau 403 -> không ghi cache và đổi sang C đang tải không lộ dữ liệu A hay late 200.
    await act(async () => {
      lateA.resolve({ label: "LATE-200-A" });
      await lateFetch;
    });
    expect(client.getQueryData(["r1-2-matrix", "scope", "A"])).toBeUndefined();

    rerender(<FilterProbe filter="C" />);
    expect(screen.getByTestId("matrix")).toHaveTextContent("HIDDEN");

    // Đổi sang B (200) -> thấy B; sau đó quay lại A đang tải -> không lộ A cũ hay B trên A bị từ chối.
    rerender(<FilterProbe filter="B" />);
    await waitFor(() => expect(screen.getByTestId("matrix")).toHaveTextContent("FILTER-B-OK"));

    stateA = "pending";
    rerender(<FilterProbe filter="A" />);
    expect(screen.getByTestId("matrix")).toHaveTextContent("HIDDEN");
    expect(screen.queryByText("SECRET-FILTER-A")).toBeNull();
    expect(screen.queryByText("FILTER-B-OK")).toBeNull();

    await act(async () => {
      pendingBackToA.resolve({ label: "RECOVERED-A" });
      pendingSwitchToC.resolve({ label: "FILTER-C-OK" });
    });
    await waitFor(() => expect(screen.getByTestId("matrix")).toHaveTextContent("RECOVERED-A"));
  });

  it("R1-6: setGatedQueryData trả undefined sẽ xóa acceptedValues & cache, và đổi epoch xóa giá trị đã ghi", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    guard.bind("APP:r1-6-epoch-A");
    const source = REALTIME_SOURCES.deskIncident.source("inc-r1-6-clear");
    const queryKey = ["desk-incident", "inc-r1-6-clear"] as const;

    const { client, gatedStore } = renderWithProviders(<div />);
    const written = setGatedQueryData(gatedStore, source, queryKey, { title: "INITIAL" });
    expect(written).toEqual({ title: "INITIAL" });
    expect(gatedStore.getAccepted(source)).toEqual({ title: "INITIAL" });

    // Updater trả undefined phải xóa cả acceptedValues lẫn QueryCache.
    const cleared = setGatedQueryData<{ title: string }>(gatedStore, source, queryKey, () => undefined);
    expect(cleared).toBeUndefined();
    expect(gatedStore.getAccepted(source)).toBeUndefined();
    expect(client.getQueryData(queryKey)).toBeUndefined();

    // Ghi lại rồi đổi epoch -> acceptedValues và QueryCache đều bị xóa.
    setGatedQueryData(gatedStore, source, queryKey, { title: "EPOCH-A-DATA" });
    expect(gatedStore.getAccepted(source)).toEqual({ title: "EPOCH-A-DATA" });
    act(() => {
      guard.bind("APP:r1-6-epoch-B");
    });
    expect(gatedStore.getAccepted(source)).toBeUndefined();
    expect(client.getQueryData(queryKey)).toBeUndefined();
    guard.reset();
  });

  it("R2-3 (red-first): 200 muộn đi qua useGatedQuery thật sau 403 không bao giờ nằm lại trong QueryCache", async () => {
    const resourceId = "ticket-r2-3-real-hook";
    const ticketSource = REALTIME_SOURCES.deskTicket.source(resourceId);
    const messagesSource = REALTIME_SOURCES.deskTicketMessages.source(resourceId);
    const queryKey = ["r2-3-real-hook", resourceId] as const;
    const late200 = Promise.withResolvers<{ title: string }>();
    let started = false;

    function HookProbe() {
      const q = useGatedQuery({
        source: ticketSource,
        spec: REALTIME_SOURCES.deskTicket,
        queryKey,
        retry: false,
        queryFn: async () => {
          started = true;
          return late200.promise;
        },
      });
      return <div data-testid="r2-3-hook">{q.data?.title ?? "HIDDEN"}</div>;
    }

    const { client, gatedStore } = renderWithProviders(<HookProbe />);
    await waitFor(() => expect(started).toBe(true));

    // Nguồn anh em cùng cổng nhận 403 trong lúc useGatedQuery thật đang chờ 200 muộn.
    await act(async () => {
      await expect(
        gatedSourceFetch(
          gatedStore,
          messagesSource,
          () => Promise.reject(new DeskHttpError(403)),
          { denyStatuses: REALTIME_SOURCES.deskTicketMessages.denyStatuses },
        ),
      ).rejects.toBeInstanceOf(DeskHttpError);
    });
    expect(screen.getByTestId("r2-3-hook")).toHaveTextContent("HIDDEN");

    // Thả 200 muộn qua chính useGatedQuery thật rồi chờ toàn bộ microtask/Retryer hoàn tất.
    await act(async () => {
      late200.resolve({ title: "LATE-200-WRITTEN-TO-CACHE" });
      await new Promise((r) => setTimeout(r, 25));
    });

    expect(screen.getByTestId("r2-3-hook")).toHaveTextContent("HIDDEN");
    expect(client.getQueryData(queryKey)).toBeUndefined();
  });

  it("R2-3 (red-first): setGatedQueryData không đọc fallback từ QueryCache chưa được chấp nhận", () => {
    const source = REALTIME_SOURCES.deskIncident.source("inc-r2-3-no-fallback");
    const queryKey = ["r2-3-no-fallback"] as const;
    const { client, gatedStore } = renderWithProviders(<div />);

    // Đặt dữ liệu chưa được gatedStore chấp nhận trực tiếp vào QueryCache.
    client.setQueryData(queryKey, { title: "UNACCEPTED-CACHE-STALE" });

    let observedPrev: { title: string } | undefined = { title: "SENTINEL" };
    const result = setGatedQueryData<{ title: string }>(gatedStore, source, queryKey, (prev) => {
      observedPrev = prev;
      return prev ? { title: `PROMOTED:${prev.title}` } : undefined;
    });

    expect(observedPrev).toBeUndefined();
    expect(result).toBeUndefined();
    expect(gatedStore.getAccepted(source)).toBeUndefined();
    expect(client.getQueryData(queryKey)).toBeUndefined();
  });

  it("R2-4 (red-first): useGatedStore ném lỗi khi không bọc trong GatedStoreProvider", () => {
    const spy = vi.spyOn(console, "error").mockImplementation(() => {});
    function BareConsumer() {
      useGatedStore();
      return <div>OK</div>;
    }
    try {
      const bareClient = new QueryClient();
      expect(() =>
        render(
          <QueryClientProvider client={bareClient}>
            <BareConsumer />
          </QueryClientProvider>,
        ),
      ).toThrow(/GatedStoreProvider/);
    } finally {
      spy.mockRestore();
    }
  });

  it("R3-3 (red-first): <StrictMode> cùng epoch không xóa dữ liệu đã chấp nhận hoặc cache ấm", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    guard.bind("APP:strict-same-epoch");

    const syncSource = REALTIME_SOURCES.deskIncident.source("inc-r3-3-sync");
    const syncKey = ["r3-3-strict-sync"] as const;
    const warmSource = REALTIME_SOURCES.deskIncident.source("inc-r3-3-warm");
    const warmKey = ["r3-3-strict-warm"] as const;

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const store = createGatedClientStore(client);
    setGatedQueryData(store, warmSource, warmKey, { label: "PREWARMED" });
    const warmFetcher = vi.fn(async () => ({ label: "REFETCHED" }));

    function StrictChild() {
      const gated = useGatedStore();
      useEffect(() => {
        setGatedQueryData(gated, syncSource, syncKey, { label: "CHILD-EFFECT" });
      }, [gated]);
      const syncQuery = useGatedQuery({
        source: syncSource,
        spec: REALTIME_SOURCES.deskIncident,
        queryKey: syncKey,
        enabled: false,
        queryFn: async () => ({ label: "NEVER" }),
      });
      const warmQuery = useGatedQuery({
        source: warmSource,
        spec: REALTIME_SOURCES.deskIncident,
        queryKey: warmKey,
        staleTime: 60_000,
        queryFn: warmFetcher,
      });
      return (
        <div>
          <span data-testid="strict-sync">{syncQuery.data?.label ?? "WIPED"}</span>
          <span data-testid="strict-warm">{warmQuery.data?.label ?? "WIPED"}</span>
        </div>
      );
    }

    render(
      <StrictMode>
        <QueryClientProvider client={client}>
          <GatedStoreProvider store={store}>
            <StrictChild />
          </GatedStoreProvider>
        </QueryClientProvider>
      </StrictMode>,
    );

    await act(async () => {
      await new Promise((r) => setTimeout(r, 20));
    });

    expect(screen.getByTestId("strict-sync")).toHaveTextContent("CHILD-EFFECT");
    expect(client.getQueryData(syncKey)).toEqual({ label: "CHILD-EFFECT" });
    expect(screen.getByTestId("strict-warm")).toHaveTextContent("PREWARMED");
    expect(client.getQueryData(warmKey)).toEqual({ label: "PREWARMED" });
    expect(warmFetcher).not.toHaveBeenCalled();
    guard.reset();
  });
});
