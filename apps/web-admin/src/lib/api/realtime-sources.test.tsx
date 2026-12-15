import { act, screen, waitFor } from "@testing-library/react";
import { DeskHttpError } from "@thi360/api-client";
import { isSessionLoss } from "@thi360/web-kit/realtime";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "@/test/render";
import { gatedSourceFetch, useGatedQuery } from "./gated-query";
import { ApiStatusError } from "./query-client";
import { REALTIME_SOURCES, type RealtimeSourceSpec } from "./realtime-sources";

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

    const { client } = renderWithProviders(<Probe />);

    await expect(
      gatedSourceFetch(client, messagesSource, async () => {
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

      const { client } = renderWithProviders(<Harness />);
      await waitFor(() => expect(screen.getByTestId("main")).toHaveTextContent(`DATA-${spec.id}-V1`));
      expect(screen.getByTestId("other")).toHaveTextContent("OTHER-V1");

      // Bắt đầu 1 lượt GET đang treo trước khi 403 xảy ra.
      lateDeferred = Promise.withResolvers<{ label: string }>();
      mode = "late";
      const hangingPromise = gatedSourceFetch(client, source, () => lateDeferred.promise, {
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
});
