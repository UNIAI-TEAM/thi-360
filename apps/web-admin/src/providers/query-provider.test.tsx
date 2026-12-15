import { QueryClient, useQuery } from "@tanstack/react-query";
import {
  createApiClient,
  getSupportDeskTicket,
  onPrincipalEpochChange,
  openEventStream,
  PRINCIPAL_HEADER_NAME,
} from "@thi360/api-client";
import { createRealtimeHub, type RealtimeHub } from "@thi360/web-kit/realtime";
import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { NextIntlClientProvider } from "next-intl";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type * as SessionApi from "@/features/session/api";
import en_messages from "@/messages/en.json";
import vi_messages from "@/messages/vi.json";
import { ContentApiError } from "@/features/content/api-error";
import { createBrowserApiClient, getPrincipalGuard } from "@/lib/api/client";
import { createGatedClientStore, useGatedQuery } from "@/lib/api/gated-query";
import { ApiStatusError } from "@/lib/api/query-client";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { FORBIDDEN_PATH, QueryProvider } from "./query-provider";

const mocks = vi.hoisted(() => ({
  replace: vi.fn(),
  pathname: { current: "/" },
  toastError: vi.fn(),
  redirectToLogin: vi.fn(),
  refreshSession: vi.fn(),
  clearSessionBestEffort: vi.fn(),
  navigate: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: mocks.replace }),
  usePathname: () => mocks.pathname.current,
}));
vi.mock("@thi360/ui", () => ({ notify: { error: mocks.toastError }, Toaster: () => null }));
vi.mock("@/lib/auth-redirect", () => ({ redirectToLogin: mocks.redirectToLogin }));
vi.mock("@/features/session/api", async (importOriginal) => {
  const actual = await importOriginal<typeof SessionApi>();
  return {
    ...actual,
    refreshSession: mocks.refreshSession,
    clearSessionBestEffort: mocks.clearSessionBestEffort,
  };
});

const queryFn = vi.fn<() => Promise<unknown>>();

function Probe({ keys = ["a"] }: { keys?: string[] }) {
  return (
    <>
      {keys.map((key) => (
        <Query key={key} name={key} />
      ))}
    </>
  );
}

function Query({ name }: { name: string }) {
  const { status } = useQuery({ queryKey: [name], queryFn });
  return <p data-testid={name}>{status}</p>;
}

function renderProbe(keys?: string[]) {
  return render(
    <NextIntlClientProvider locale="vi" messages={vi_messages}>
      <QueryProvider navigate={mocks.navigate}>
        <Probe keys={keys} />
      </QueryProvider>
    </NextIntlClientProvider>,
  );
}

beforeEach(() => {
  mocks.pathname.current = "/";
  mocks.refreshSession.mockResolvedValue(undefined);
  mocks.clearSessionBestEffort.mockResolvedValue(undefined);
  window.sessionStorage.clear();
});

afterEach(() => {
  queryFn.mockReset();
  mocks.replace.mockReset();
  mocks.toastError.mockReset();
  mocks.redirectToLogin.mockReset();
  mocks.refreshSession.mockReset();
  mocks.clearSessionBestEffort.mockReset();
  mocks.navigate.mockReset();
  vi.unstubAllGlobals();
  window.sessionStorage.clear();
});

describe("QueryProvider: lỗi toàn cục", () => {
  it("401 đồng thời gọi /auth/refresh một lần (single-flight) rồi tải lại khi thành công", async () => {
    queryFn.mockRejectedValue(new ApiStatusError(401));
    renderProbe(["a", "b", "c"]);

    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith(window.location.href));
    expect(mocks.refreshSession).toHaveBeenCalledTimes(1);
    expect(mocks.navigate).toHaveBeenCalledTimes(1);
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
  });

  it("401 khi /auth/refresh trả 401 thì chuyển thẳng về trang đăng nhập, không toast", async () => {
    mocks.refreshSession.mockRejectedValue(new ApiStatusError(401));
    queryFn.mockRejectedValue(new ApiStatusError(401));
    renderProbe(["a", "b"]);

    await waitFor(() => expect(mocks.redirectToLogin).toHaveBeenCalledTimes(1));
    expect(mocks.refreshSession).toHaveBeenCalledTimes(1);
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
  });

  it("401 khi /auth/refresh gặp 503 hoặc mất mạng thì không đăng xuất, không redirect và hồi phục khi thử lại", async () => {
    mocks.refreshSession
      .mockRejectedValueOnce(new ApiStatusError(503))
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce(undefined);
    queryFn.mockRejectedValue(new ApiStatusError(401));
    const { rerender } = renderProbe(["a"]);

    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByTestId("a")).toHaveTextContent("error"));
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
    expect(mocks.navigate).not.toHaveBeenCalled();

    // Lượt 401 kế tiếp gặp lỗi mạng (TypeError): vẫn không đăng xuất hay điều hướng.
    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate} hub={null}>
          <Probe keys={["a", "b"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );
    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(2));
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
    expect(mocks.navigate).not.toHaveBeenCalled();

    // Khi mạng/dịch vụ hồi phục, lượt 401 kế tiếp refresh thành công và tải lại trang.
    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate} hub={null}>
          <Probe keys={["a", "b", "c"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );
    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledTimes(1));
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
  });

  it("401 lặp lại ngay sau khi vừa refresh ở cùng URL thì không refresh lại mà đăng xuất rồi về đăng nhập", async () => {
    window.sessionStorage.setItem(
      "thi360:401-refresh-url",
      JSON.stringify({ url: window.location.href, at: Date.now() }),
    );
    queryFn.mockRejectedValue(new ApiStatusError(401));
    renderProbe();

    await waitFor(() => expect(mocks.redirectToLogin).toHaveBeenCalledTimes(1));
    expect(mocks.refreshSession).not.toHaveBeenCalled();
    expect(mocks.clearSessionBestEffort).toHaveBeenCalledTimes(1);
  });
  it("403 lần đầu gọi /auth/refresh một lần rồi điều hướng lại; nhiều 403 đồng thời chỉ gọi một lần", async () => {
    queryFn.mockRejectedValue(new ApiStatusError(403));
    renderProbe(["a", "b", "c"]);

    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith(window.location.href));
    expect(mocks.refreshSession).toHaveBeenCalledTimes(1);
    expect(mocks.navigate).toHaveBeenCalledTimes(1);
    expect(mocks.replace).not.toHaveBeenCalled();
  });

  it("403 sau khi đã refresh và điều hướng lại thì hiện toast lỗi rồi chuyển tới /forbidden", async () => {
    window.sessionStorage.setItem("thi360:403-refresh-url", window.location.href);
    queryFn.mockRejectedValue(new ApiStatusError(403));
    renderProbe();

    await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith(FORBIDDEN_PATH));
    expect(mocks.refreshSession).not.toHaveBeenCalled();
    expect(mocks.toastError).toHaveBeenCalledWith(vi_messages.errors.forbiddenToast);
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
  });

  it("403 ORIGIN_INVALID (G9) không refresh phiên, không toast thiếu quyền, chuyển tới /forbidden?reason=origin", async () => {
    queryFn.mockRejectedValue(new ContentApiError(403, "", "ORIGIN_INVALID"));
    renderProbe();

    await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith(`${FORBIDDEN_PATH}?reason=origin`));
    expect(mocks.refreshSession).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
    expect(mocks.navigate).not.toHaveBeenCalled();
  });

  it("403 khi /auth/refresh trả 401 thì chuyển về trang đăng nhập", async () => {
    mocks.refreshSession.mockRejectedValue(new ApiStatusError(401));
    queryFn.mockRejectedValue(new ApiStatusError(403));
    renderProbe();

    await waitFor(() => expect(mocks.redirectToLogin).toHaveBeenCalledTimes(1));
    expect(mocks.navigate).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
  });

  it("đang ở /forbidden thì 403 không lặp refresh, toast và điều hướng", async () => {
    mocks.pathname.current = FORBIDDEN_PATH;
    queryFn.mockRejectedValue(new ApiStatusError(403));
    renderProbe();

    await waitFor(() => expect(screen.getByTestId("a")).toHaveTextContent("error"));
    expect(mocks.refreshSession).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
  });

  it("lỗi 4xx khác không được thử lại; không kích hoạt xử lý chung", async () => {
    queryFn.mockRejectedValue(new ApiStatusError(400));
    renderProbe();

    await waitFor(() => expect(screen.getByTestId("a")).toHaveTextContent("error"));
    expect(queryFn).toHaveBeenCalledTimes(1);
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
  });

  it("403 khi URL có đoạn #hash (như #main) vẫn reload thật qua window.location.reload", async () => {
    const reload = vi.fn();
    const assign = vi.fn();
    vi.stubGlobal("location", { href: "http://localhost:3001/#main", reload, assign });
    queryFn.mockRejectedValue(new ApiStatusError(403));

    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider>
          <Probe keys={["a"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(reload).toHaveBeenCalledTimes(1));
    expect(assign).not.toHaveBeenCalled();
  });

  it("giữ nguyên cây con và dùng forbiddenToast tiếng Anh mới khi đổi locale vi -> en", async () => {
    const user = userEvent.setup();
    window.sessionStorage.setItem("thi360:403-refresh-url", window.location.href);
    queryFn.mockResolvedValue("ok");

    const { rerender } = render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate}>
          <input aria-label="draft" />
          <Probe keys={["init"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    const input = screen.getByLabelText("draft");
    await user.type(input, "ops.admin");
    expect(input).toHaveValue("ops.admin");

    queryFn.mockRejectedValue(new ApiStatusError(403));
    rerender(
      <NextIntlClientProvider locale="en-GB" messages={en_messages}>
        <QueryProvider navigate={mocks.navigate}>
          <input aria-label="draft" />
          <Probe keys={["forbidden"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    expect(screen.getByLabelText("draft")).toBe(input);
    expect(input).toHaveValue("ops.admin");
    await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith(FORBIDDEN_PATH));
    expect(mocks.toastError).toHaveBeenCalledWith(en_messages.errors.forbiddenToast);
  });

  it("AC-4: 403 tài nguyên trên truy vấn nguồn thời gian thực giữ tại chỗ (không refresh, không reload, không redirect /forbidden)", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const fetch403: typeof fetch = async () =>
      new Response(JSON.stringify({ code: "FORBIDDEN", message: "no scope" }), {
        status: 403,
        headers: { "Content-Type": "application/json" },
      });
    const client = createApiClient("http://api.test", { fetch: fetch403 });
    const ticketId = "01a25ed2-0001-7000-8000-000000000403";

    function RealtimeProbe() {
      const q = useGatedQuery({
        source: REALTIME_SOURCES.deskTicket.source(ticketId),
        spec: REALTIME_SOURCES.deskTicket,
        queryKey: ["rt-403", ticketId],
        queryFn: () => getSupportDeskTicket(client, ticketId),
      });
      return <p data-testid="rt-state">{q.denied ? `denied-${q.denied.status}` : q.status}</p>;
    }

    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <RealtimeProbe />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(screen.getByTestId("rt-state")).toHaveTextContent("denied-403"));
    expect(mocks.refreshSession).not.toHaveBeenCalled();
    expect(mocks.navigate).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
  });

  it("AC-4: 403 ORIGIN_INVALID qua DeskHttpError từ phản hồi HTTP thật vẫn chuyển /forbidden?reason=origin", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const fetchOrigin: typeof fetch = async () =>
      new Response(JSON.stringify({ code: "ORIGIN_INVALID", message: "bad origin" }), {
        status: 403,
        headers: { "Content-Type": "application/json" },
      });
    const client = createApiClient("http://api.test", { fetch: fetchOrigin });
    const ticketId = "01a25ed2-0001-7000-8000-000000000404";

    function OriginProbe() {
      const q = useGatedQuery({
        source: REALTIME_SOURCES.deskTicket.source(ticketId),
        spec: REALTIME_SOURCES.deskTicket,
        queryKey: ["rt-origin", ticketId],
        queryFn: () => getSupportDeskTicket(client, ticketId),
      });
      return <p data-testid="origin-state">{q.status}</p>;
    }

    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <OriginProbe />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() =>
      expect(mocks.replace).toHaveBeenCalledWith(`${FORBIDDEN_PATH}?reason=origin`),
    );
    expect(mocks.refreshSession).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
  });

  it("AC-5: lệch principal ẩn dữ liệu cũ, đóng hub, xóa cache và tải lại trang hiện tại", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const guard = getPrincipalGuard();
    guard.reset();
    guard.bind("APP:admin-A");
    queryFn.mockResolvedValue({ secret: "DATA-OF-ADMIN-A" });

    function SecretProbe() {
      const q = useQuery({ queryKey: ["secret"], queryFn });
      const data = q.data as { secret?: string } | undefined;
      return <p data-testid="secret">{data?.secret ?? "EMPTY"}</p>;
    }

    let domHadSecretInsideNavigate: boolean | null = null;
    const navigateSpy = vi.fn((url: string) => {
      domHadSecretInsideNavigate = document.body.textContent?.includes("DATA-OF-ADMIN-A") ?? false;
      mocks.navigate(url);
    });

    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={navigateSpy} hub={hub}>
          <SecretProbe />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(screen.getByTestId("secret")).toHaveTextContent("DATA-OF-ADMIN-A"));

    await act(async () => {
      const browserClient = createBrowserApiClient({
        fetch: async () =>
          new Response(JSON.stringify({}), {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "APP:admin-B",
            },
          }),
      });
      await browserClient.GET("/api/v1/me").catch(() => {});
    });

    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith(window.location.href));
    expect(domHadSecretInsideNavigate).toBe(false);
    expect(hub.logoutCalls).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText("DATA-OF-ADMIN-A")).toBeNull();
    guard.reset();
  });

  it("AC-8 (R1-4): hai nhịp /me và refresh thật đổi XSRF không tăng epoch, không xóa denial và không mở lại luồng SSE 403; đăng nhập mới cùng chủ mở lại được", async () => {
    const actualSession = await vi.importActual<typeof SessionApi>("@/features/session/api");
    const guard = getPrincipalGuard();
    guard.reset();

    let sseStatus = 403;
    let sseOpenCount = 0;
    const sseRelease: Array<() => void> = [];
    const fetchMock = vi.fn<typeof fetch>().mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/api/v1/auth/refresh")) {
        document.cookie = "thi360_xsrf=xsrf-rotated-ac8; path=/";
        return new Response(null, {
          status: 204,
          headers: { [PRINCIPAL_HEADER_NAME]: "APP:admin-same" },
        });
      }
      if (url.includes("/api/v1/admin/events")) {
        sseOpenCount += 1;
        if (sseStatus === 403) {
          return new Response(JSON.stringify({ code: "FORBIDDEN", message: "No access" }), {
            status: 403,
            headers: {
              "Content-Type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "APP:admin-same",
            },
          });
        }
        const req = input instanceof Request ? input : new Request(url);
        const body = new ReadableStream<Uint8Array>({
          start(controller) {
            controller.enqueue(new TextEncoder().encode("event: ready\ndata: {}\n\n"));
            const close = () => {
              try {
                controller.close();
              } catch {
                // already closed
              }
            };
            req.signal.addEventListener("abort", close, { once: true });
            sseRelease.push(close);
          },
        });
        return new Response(body, {
          status: 200,
          headers: {
            "Content-Type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "APP:admin-same",
          },
        });
      }
      return new Response(
        JSON.stringify({
          id: "u-ac8",
          username: "admin.same",
          fullName: "Admin Same",
          realm: "APP",
          access: "MANAGE",
          homeUrl: "/",
          permissions: ["SUPPORT.VIEW"],
        }),
        {
          status: 200,
          headers: {
            "Content-Type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "APP:admin-same",
          },
        },
      );
    });
    vi.stubGlobal("fetch", fetchMock);
    document.cookie = "thi360_xsrf=xsrf-init-ac8; path=/";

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
    const realHub: RealtimeHub = createRealtimeHub({
      supportsStreamingFetch: true,
      locks,
      createChannel,
      visibility: { isVisible: () => true, subscribe: () => () => {} },
      open: (signal) =>
        openEventStream(createBrowserApiClient(), "/api/v1/admin/events", {
          signal,
          guard,
        }),
      principal: () => guard.current(),
      sessionEventId: () => guard.sessionEventId(),
      epoch: () => guard.epoch(),
      onEpochChange: (listener) => onPrincipalEpochChange(guard, () => listener(guard.epoch())),
    });

    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const store = createGatedClientStore(queryClient);
    const disconnectEpoch = store.connectEpoch();
    const ticketSource = REALTIME_SOURCES.deskTicket.source("ac8-ticket");
    const unsubHub = realHub.subscribe("desk.tickets", null, () => {});

    try {
      await actualSession.loadSession();
      const epochAfterFirst = guard.epoch();
      await waitFor(() => expect(sseOpenCount).toBe(1));
      await waitFor(() => expect(realHub.health()).toEqual({ kind: "unhealthy", reason: "forbidden" }));

      await expect(
        store.gatedFetch(ticketSource, () => Promise.reject(new ApiStatusError(403))),
      ).rejects.toThrow();
      expect(store.isDenied(ticketSource)).toBe(true);

      // Hai nhịp /me và 1 lần refresh thật (đổi XSRF): không tăng epoch, không xóa denial, không mở lại SSE 403.
      sseStatus = 200;
      await actualSession.loadSession();
      await actualSession.loadSession();
      await actualSession.refreshSession();
      await new Promise((r) => setTimeout(r, 20));

      expect(guard.epoch()).toBe(epochAfterFirst);
      expect(store.isDenied(ticketSource)).toBe(true);
      expect(sseOpenCount).toBe(1);
      expect(realHub.health()).toEqual({ kind: "unhealthy", reason: "forbidden" });

      // Đăng nhập mới cùng chủ (newSession: true): tăng epoch, xóa denial và mở lại luồng SSE.
      await actualSession.loadSession({ newSession: true, sessionEventId: "login-ac8-2" });
      expect(guard.epoch()).toBeGreaterThan(epochAfterFirst);
      expect(store.isDenied(ticketSource)).toBe(false);
      await waitFor(() => expect(sseOpenCount).toBe(2));
      await waitFor(() => expect(realHub.health().kind).toBe("healthy"));
    } finally {
      unsubHub();
      disconnectEpoch();
      for (const close of sseRelease) close();
      realHub.dispose();
      vi.unstubAllGlobals();
      guard.reset();
    }
  });

  it("D-55: lần gắn chủ đầu tiên nhận thẳng phản hồi khớp chủ đang bay mà không huỷ hay nạp lại (client trực tiếp và useGatedQuery retry:false)", async () => {
    const actualSession = await vi.importActual<typeof SessionApi>("@/features/session/api");
    const guard = getPrincipalGuard();
    guard.reset();

    const firstGet = Promise.withResolvers<Response>();
    let adminGetCalls = 0;
    const fetchMock = vi.fn<typeof fetch>().mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      if (url.includes("/api/v1/me")) {
        return new Response(
          JSON.stringify({
            id: "u-d47",
            username: "ops.d47",
            fullName: "Ops D47",
            realm: "APP",
            access: "MANAGE",
            homeUrl: "/",
            permissions: ["SUPPORT.VIEW"],
          }),
          {
            status: 200,
            headers: {
              "Content-Type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "APP:u-d47",
            },
          },
        );
      }
      adminGetCalls += 1;
      if (adminGetCalls === 1) {
        return firstGet.promise;
      }
      return new Response(JSON.stringify({ ok: true, attempt: adminGetCalls }), {
        status: 200,
        headers: {
          "Content-Type": "application/json",
          [PRINCIPAL_HEADER_NAME]: "APP:u-d47",
        },
      });
    });
    vi.stubGlobal("fetch", fetchMock);

    try {
      const browserClient = createBrowserApiClient();
      const inflightDirect = browserClient.GET("/api/v1/admin/orders/attention");
      await actualSession.loadSession();
      expect(guard.current()).toBe("APP:u-d47");

      firstGet.resolve(
        new Response(JSON.stringify({ ok: true, attempt: 1 }), {
          status: 200,
          headers: {
            "Content-Type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "APP:u-d47",
          },
        }),
      );
      const directResult = await inflightDirect;
      expect(directResult.response.status).toBe(200);
      expect(directResult.data).toEqual({ ok: true, attempt: 1 });
      expect(adminGetCalls).toBe(1);

      // useGatedQuery với retry:false bắt đầu trước khi gắn chủ lần đầu vẫn hồi phục sạch sau bind đầu.
      guard.reset();
      adminGetCalls = 0;
      const firstGated = Promise.withResolvers<Response>();
      fetchMock.mockImplementation(async (input) => {
        const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
        if (url.includes("/api/v1/me")) {
          return new Response(
            JSON.stringify({
              id: "u-d47",
              username: "ops.d47",
              fullName: "Ops D47",
              realm: "APP",
              access: "MANAGE",
              homeUrl: "/",
              permissions: ["SUPPORT.VIEW"],
            }),
            {
              status: 200,
              headers: {
                "Content-Type": "application/json",
                [PRINCIPAL_HEADER_NAME]: "APP:u-d47",
              },
            },
          );
        }
        adminGetCalls += 1;
        if (adminGetCalls === 1) return firstGated.promise;
        return new Response(JSON.stringify({ totalAttentionOrders: 4 }), {
          status: 200,
          headers: {
            "Content-Type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "APP:u-d47",
          },
        });
      });

      const source = REALTIME_SOURCES.dashOrdersAttention.source("d47-ops");
      function GatedFirstBindProbe() {
        const q = useGatedQuery({
          source,
          spec: REALTIME_SOURCES.dashOrdersAttention,
          queryKey: ["d47-gated"],
          retry: false,
          queryFn: async () => {
            const res = await createBrowserApiClient().GET("/api/v1/admin/orders/attention");
            return res.data as { totalAttentionOrders: number };
          },
        });
        return <p data-testid="d47-count">{q.data?.totalAttentionOrders ?? "EMPTY"}</p>;
      }

      render(
        <NextIntlClientProvider locale="vi" messages={vi_messages}>
          <QueryProvider navigate={mocks.navigate} hub={null}>
            <GatedFirstBindProbe />
          </QueryProvider>
        </NextIntlClientProvider>,
      );

      await waitFor(() => expect(adminGetCalls).toBe(1));
      await actualSession.loadSession();
      firstGated.resolve(
        new Response(JSON.stringify({ totalAttentionOrders: 1 }), {
          status: 200,
          headers: {
            "Content-Type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "APP:u-d47",
          },
        }),
      );

      await waitFor(() => expect(screen.getByTestId("d47-count")).toHaveTextContent("1"));
      expect(adminGetCalls).toBe(1);
    } finally {
      vi.unstubAllGlobals();
      guard.reset();
    }
  });

  it("R1-7: QueryProvider tháo component gọi dispose() hub tự quản lý và hủy listener đổi epoch", async () => {
    const realtime = await import("@thi360/web-kit/realtime");
    const disposeSpy = vi.fn();
    const fakeManagedHub: RealtimeHub = {
      ...createControllableRealtimeHub("healthy"),
      dispose: disposeSpy,
    };
    const createHubSpy = vi.spyOn(realtime, "createRealtimeHub").mockReturnValue(fakeManagedHub);
    try {
      const view = render(
        <NextIntlClientProvider locale="vi" messages={vi_messages}>
          <QueryProvider navigate={mocks.navigate}>
            <div data-testid="managed-child">OK</div>
          </QueryProvider>
        </NextIntlClientProvider>,
      );
      expect(screen.getByTestId("managed-child")).toHaveTextContent("OK");
      expect(createHubSpy).toHaveBeenCalledTimes(1);
      expect(disposeSpy).not.toHaveBeenCalled();

      view.unmount();
      expect(disposeSpy).toHaveBeenCalledTimes(1);
    } finally {
      createHubSpy.mockRestore();
    }
  });

  it("R1-1 (red-first): openEventStream dùng getPrincipalGuard() tự hủy signal khi reset() và phát onMismatch khi lệch chủ", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    guard.bind("APP:admin-sse-A");

    let capturedSignal: AbortSignal | undefined;
    const streamClient = createApiClient("http://api.test", {
      fetch: async (input) => {
        const req = input instanceof Request ? input : new Request(String(input));
        capturedSignal = req.signal;
        const body = new ReadableStream<Uint8Array>({
          start() {
            // Keep SSE stream open until aborted by guard.reset().
          },
        });
        return new Response(body, {
          status: 200,
          headers: {
            "Content-Type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "APP:admin-sse-A",
          },
        });
      },
    });

    const opened = await openEventStream(streamClient, "/api/v1/admin/events", { guard });
    expect(opened.kind).toBe("open");
    expect(capturedSignal?.aborted).toBe(false);

    guard.reset();
    expect(capturedSignal?.aborted).toBe(true);
    if (opened.kind === "open") {
      opened.close();
    }

    guard.bind("APP:admin-sse-A");
    const onMismatch = vi.fn();
    const unsubMismatch = guard.onMismatch(onMismatch);
    const mismatchClient = createApiClient("http://api.test", {
      fetch: async () =>
        new Response("", {
          status: 200,
          headers: {
            "Content-Type": "text/event-stream",
            [PRINCIPAL_HEADER_NAME]: "APP:admin-sse-B",
          },
        }),
    });

    const mismatchResult = await openEventStream(mismatchClient, "/api/v1/admin/events", { guard });
    unsubMismatch();
    guard.reset();

    expect(mismatchResult.kind).toBe("mismatch");
    expect(onMismatch).toHaveBeenCalledTimes(1);
  });

  it("R2-1 (red-first, khe 1): phản hồi chủ B hoặc thiếu header đọc xong trước bind(A) không bao giờ được nhận vào GatedClientStore", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    const client = new QueryClient();
    const store = createGatedClientStore(client);
    const disconnect = store.connectEpoch();
    const source = REALTIME_SOURCES.dashOrdersAttention.source("r2-1-gap1");
    const queryKey = ["r2-1-gap1"] as const;

    const releaseAfterRead = Promise.withResolvers<void>();
    const fetchMock = vi.fn<typeof fetch>().mockImplementation(async () =>
      new Response(JSON.stringify({ totalAttentionOrders: 999, owner: "USER-B" }), {
        status: 200,
        headers: {
          "Content-Type": "application/json",
          [PRINCIPAL_HEADER_NAME]: "APP:u-B",
        },
      }),
    );
    vi.stubGlobal("fetch", fetchMock);

    try {
      // Kịch bản 1a: phản hồi của USER-B đọc xong lúc unbound rồi bind(A) chạy trước khi gatedFetch tiếp tục.
      const pending = store.gatedFetch(
        source,
        async () => {
          const res = await createBrowserApiClient().GET("/api/v1/admin/orders/attention");
          await releaseAfterRead.promise;
          return res.data;
        },
        { queryKey },
      );

      await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
      guard.bind("APP:u-A");
      releaseAfterRead.resolve();
      await pending;

      expect(store.getAccepted(source)).toBeUndefined();

      // Kịch bản 1b: 1 GET đơn qua createBrowserApiClient().GET đua microtask với bind(A) (như P5d).
      guard.reset();
      const singleSource = REALTIME_SOURCES.dashOrdersAttention.source("r2-1-gap1-single");
      const singleKey = ["r2-1-gap1-single"] as const;
      const holdSingle = Promise.withResolvers<Response>();
      fetchMock.mockImplementationOnce(async () => holdSingle.promise);

      const singlePending = store.gatedFetch(
        singleSource,
        async () => {
          const res = await createBrowserApiClient().GET("/api/v1/admin/orders/attention");
          return res.data;
        },
        { queryKey: singleKey },
      );

      holdSingle.resolve(
        new Response(JSON.stringify({ totalAttentionOrders: 777 }), {
          status: 200,
          headers: {
            "Content-Type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "APP:u-B",
          },
        }),
      );
      await Promise.resolve();
      await Promise.resolve();
      guard.bind("APP:u-A");
      await singlePending;

      expect(store.getAccepted(singleSource)).toBeUndefined();
    } finally {
      disconnect();
      vi.unstubAllGlobals();
      guard.reset();
    }
  });

  it("R2-1 (red-first, khe 2): 200 muộn khởi phát unbound trước 404 cùng cổng không được hồi sinh sau bind(A)", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    const client = new QueryClient();
    const store = createGatedClientStore(client);
    const disconnect = store.connectEpoch();

    const ticketSource = REALTIME_SOURCES.deskTicket.source("t-r2-1-gap2");
    const messagesSource = REALTIME_SOURCES.deskTicketMessages.source("t-r2-1-gap2");
    const staleTicket = Promise.withResolvers<{ code: string }>();

    try {
      const pendingTicket = store.gatedFetch(ticketSource, () => staleTicket.promise);
      await expect(
        store.gatedFetch(messagesSource, () => Promise.reject(new ApiStatusError(404))),
      ).rejects.toBeInstanceOf(ApiStatusError);
      expect(store.isGateDenied(ticketSource)).toBe(true);

      guard.bind("APP:u-A");
      staleTicket.resolve({ code: "STALE-PRE-404-TICKET" });
      await pendingTicket;

      expect(store.getAccepted(ticketSource)).toBeUndefined();
    } finally {
      disconnect();
      guard.reset();
    }
  });

  it("R2-1 (red-first, khe 3): anh em 200 khởi phát unbound không được lọt qua sau 403 pre-bind và bind(A)", async () => {
    const guard = getPrincipalGuard();
    guard.reset();
    const client = new QueryClient();
    const store = createGatedClientStore(client);
    const disconnect = store.connectEpoch();

    const ticketSource = REALTIME_SOURCES.deskTicket.source("t-r2-1-gap3");
    const messagesSource = REALTIME_SOURCES.deskTicketMessages.source("t-r2-1-gap3");
    const preBindMessages = Promise.withResolvers<never>();
    const preBindTicket = Promise.withResolvers<{ code: string }>();

    try {
      const pendingMessages = store.gatedFetch(messagesSource, () => preBindMessages.promise);
      const pendingTicket = store.gatedFetch(ticketSource, () => preBindTicket.promise);

      guard.bind("APP:u-A");
      preBindMessages.reject(new ApiStatusError(403));
      await expect(pendingMessages).rejects.toBeInstanceOf(ApiStatusError);

      preBindTicket.resolve({ code: "LEAKED-DESPITE-403" });
      await pendingTicket;

      expect(store.getAccepted(ticketSource)).toBeUndefined();
    } finally {
      disconnect();
      guard.reset();
    }
  });
});
