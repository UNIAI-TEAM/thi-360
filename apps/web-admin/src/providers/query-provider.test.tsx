import { useQuery } from "@tanstack/react-query";
import {
  createApiClient,
  getSupportDeskTicket,
  openEventStream,
  PRINCIPAL_HEADER_NAME,
} from "@thi360/api-client";
import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { NextIntlClientProvider } from "next-intl";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type * as SessionApi from "@/features/session/api";
import en_messages from "@/messages/en.json";
import vi_messages from "@/messages/vi.json";
import { ContentApiError } from "@/features/content/api-error";
import { createBrowserApiClient, getPrincipalGuard } from "@/lib/api/client";
import { useGatedQuery } from "@/lib/api/gated-query";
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
    mocks.refreshSession.mockRejectedValueOnce(new ApiStatusError(503));
    queryFn.mockRejectedValueOnce(new ApiStatusError(401));
    renderProbe();

    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByTestId("a")).toHaveTextContent("error"));
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.redirectToLogin).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();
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

    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate} hub={hub}>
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
    expect(hub.logoutCalls).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText("DATA-OF-ADMIN-A")).toBeNull();
    guard.reset();
  });

  it("AC-8: refresh cùng phiên không làm đổi epoch principalGuard", async () => {
    const hub = createControllableRealtimeHub("healthy");
    const guard = getPrincipalGuard();
    guard.reset();
    guard.bind("APP:admin-same");
    const epochBefore = guard.epoch();

    queryFn.mockRejectedValueOnce(new ApiStatusError(401));
    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages}>
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <Probe keys={["same-session"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(1));
    expect(guard.epoch()).toBe(epochBefore);
    guard.reset();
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
});
