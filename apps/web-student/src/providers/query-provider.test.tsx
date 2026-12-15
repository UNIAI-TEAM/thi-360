import { useQuery } from "@tanstack/react-query";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { NextIntlClientProvider } from "next-intl";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PRINCIPAL_HEADER_NAME } from "@thi360/api-client";
import { loadSession } from "@/features/session/api";
import type * as SessionApi from "@/features/session/api";
import { ApiStatusError, createBrowserApiClient, studentPrincipalGuard } from "@/lib/api/client";
import { useGatedQuery } from "@/lib/realtime/gated-query";
import { attemptResultSource } from "@/lib/realtime/sources";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import en_messages from "@/messages/en.json";
import vi_messages from "@/messages/vi.json";
import { FORBIDDEN_PATH, QueryProvider } from "./query-provider";

const mocks = vi.hoisted(() => ({
  replace: vi.fn(),
  pathname: { current: "/home" },
  toastError: vi.fn(),
  toaster: vi.fn(),
  refreshSession: vi.fn(),
  clearSessionBestEffort: vi.fn(),
  navigate: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: mocks.replace }),
  usePathname: () => mocks.pathname.current,
}));
vi.mock("@thi360/ui", () => ({
  notify: { error: mocks.toastError },
  Toaster: (props: Record<string, unknown>) => {
    mocks.toaster(props);
    return null;
  },
}));
vi.mock("@/features/session/api", async (importOriginal) => {
  const actual = await importOriginal<typeof SessionApi>();
  return {
    ...actual,
    refreshSession: mocks.refreshSession,
    clearSessionBestEffort: mocks.clearSessionBestEffort,
  };
});

const queryFn = vi.fn<() => Promise<unknown>>();

function Query({ name }: { name: string }) {
  const { status } = useQuery({ queryKey: [name], queryFn });
  return <p data-testid={name}>{status}</p>;
}

function Probe({ keys = ["a"] }: { keys?: string[] }) {
  return (
    <>
      {keys.map((key) => (
        <Query key={key} name={key} />
      ))}
    </>
  );
}

function renderProbe(keys?: string[]) {
  return render(
    <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
      <QueryProvider navigate={mocks.navigate}>
        <Probe keys={keys} />
      </QueryProvider>
    </NextIntlClientProvider>,
  );
}

beforeEach(() => {
  mocks.pathname.current = "/home";
  mocks.refreshSession.mockResolvedValue(undefined);
  mocks.clearSessionBestEffort.mockResolvedValue(undefined);
  window.sessionStorage.clear();
});

afterEach(() => {
  queryFn.mockReset();
  mocks.replace.mockReset();
  mocks.toastError.mockReset();
  mocks.toaster.mockReset();
  mocks.refreshSession.mockReset();
  mocks.clearSessionBestEffort.mockReset();
  mocks.navigate.mockReset();
  window.sessionStorage.clear();
});

describe("web-student QueryProvider", () => {
  it("401 đồng thời gọi /auth/refresh một lần (single-flight) rồi tải lại khi thành công", async () => {
    queryFn.mockRejectedValue(new ApiStatusError(401));
    renderProbe(["a", "b", "c"]);

    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith(window.location.href));
    expect(mocks.refreshSession).toHaveBeenCalledTimes(1);
    expect(mocks.navigate).toHaveBeenCalledTimes(1);
  });

  it("401 khi /auth/refresh trả 401 thì chuyển về /login kèm callbackUrl", async () => {
    mocks.refreshSession.mockRejectedValue(new ApiStatusError(401));
    queryFn.mockRejectedValue(new ApiStatusError(401));
    renderProbe();

    await waitFor(() =>
      expect(mocks.navigate).toHaveBeenCalledWith(
        `http://localhost:3000/login?callbackUrl=${encodeURIComponent(window.location.href)}`,
      ),
    );
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
  });

  it("401 khi /auth/refresh lỗi tạm (503 hoặc mất mạng) thì không dọn phiên, không điều hướng, hồi phục khi refresh được", async () => {
    mocks.refreshSession
      .mockRejectedValueOnce(new ApiStatusError(503))
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce(undefined);
    queryFn.mockRejectedValue(new ApiStatusError(401));
    const hub = createFakeRealtimeHub();

    const { rerender } = render(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <Probe keys={["transient-503"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(1));
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.navigate).not.toHaveBeenCalled();
    expect(hub.logouts).toBe(0);

    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <Probe keys={["transient-net"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );
    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(2));
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
    expect(mocks.navigate).not.toHaveBeenCalled();

    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <Probe keys={["recover"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );
    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith(window.location.href));
    expect(mocks.refreshSession).toHaveBeenCalledTimes(3);
    expect(mocks.clearSessionBestEffort).not.toHaveBeenCalled();
  });

  it("403 tài nguyên trên query thuộc màn dùng kênh xử lý tại chỗ, không sang /forbidden và không refresh; ATTEMPT_ACCESS_FORBIDDEN/ORIGIN_INVALID vẫn đi đường chung", async () => {
    const gatedFn = vi
      .fn<() => Promise<string>>()
      .mockRejectedValueOnce(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));

    function GatedProbe({ attemptId }: { attemptId: string }) {
      const q = useGatedQuery(attemptResultSource(attemptId), {
        queryKey: ["gated-probe", attemptId],
        queryFn: gatedFn,
        retry: false,
      });
      return <p data-testid="gated-state">{q.isDenied ? "inline-denied" : q.status}</p>;
    }

    const hub = createFakeRealtimeHub();
    const { rerender } = render(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <GatedProbe attemptId="att-inline-403" />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(screen.getByTestId("gated-state")).toHaveTextContent("inline-denied"));
    expect(mocks.replace).not.toHaveBeenCalled();
    expect(mocks.toastError).not.toHaveBeenCalled();
    expect(mocks.refreshSession).not.toHaveBeenCalled();

    gatedFn.mockRejectedValueOnce(
      new ApiStatusError(403, "Attempt access forbidden", { code: "ATTEMPT_ACCESS_FORBIDDEN" }),
    );
    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate} hub={hub}>
          <GatedProbe attemptId="att-loss-403" />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith(FORBIDDEN_PATH));
    expect(mocks.toastError).toHaveBeenCalledWith(vi_messages.errors.forbiddenToast);
    expect(hub.logouts).toBeGreaterThanOrEqual(1);
    studentPrincipalGuard.reset();
  });

  it("cập nhật pathname khi chuyển từ /login sang /home và khử trùng lặp 403", async () => {
    mocks.pathname.current = "/login";
    queryFn.mockRejectedValueOnce(new ApiStatusError(403));

    const { rerender } = render(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <Probe keys={["init"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(screen.getByTestId("init")).toHaveTextContent("error"));
    expect(mocks.toastError).not.toHaveBeenCalled();
    expect(mocks.replace).not.toHaveBeenCalled();

    mocks.pathname.current = "/home";
    queryFn.mockRejectedValue(new ApiStatusError(403));
    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <Probe keys={["a", "b"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith(FORBIDDEN_PATH));
    expect(mocks.replace).toHaveBeenCalledTimes(1);
    expect(mocks.toastError).toHaveBeenCalledTimes(1);
    expect(mocks.toastError).toHaveBeenCalledWith(vi_messages.errors.forbiddenToast);

    mocks.pathname.current = FORBIDDEN_PATH;
    rerender(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <Probe keys={["c"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );
    await waitFor(() => expect(screen.getByTestId("c")).toHaveTextContent("error"));
    expect(mocks.replace).toHaveBeenCalledTimes(1);
    expect(mocks.toastError).toHaveBeenCalledTimes(1);
  });

  it("truyền nhãn aria đã dịch cho Toaster theo locale vi và en", () => {
    render(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <span />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    expect(mocks.toaster).toHaveBeenCalledWith(
      expect.objectContaining({
        containerAriaLabel: vi_messages.common.notificationsLabel,
        closeButtonAriaLabel: vi_messages.common.closeToast,
      }),
    );

    mocks.toaster.mockClear();

    render(
      <NextIntlClientProvider locale="en" messages={en_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <span />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    expect(mocks.toaster).toHaveBeenCalledWith(
      expect.objectContaining({
        containerAriaLabel: en_messages.common.notificationsLabel,
        closeButtonAriaLabel: en_messages.common.closeToast,
      }),
    );
  });

  it("giữ nguyên cây con và dùng forbiddenToast tiếng Anh mới khi đổi locale vi -> en", async () => {
    const user = userEvent.setup();
    queryFn.mockResolvedValue("ok");

    const { rerender } = render(
      <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <input aria-label="draft" />
          <Probe keys={["init"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    const input = screen.getByLabelText("draft");
    await user.type(input, "student01");
    expect(input).toHaveValue("student01");

    queryFn.mockRejectedValue(new ApiStatusError(403));
    rerender(
      <NextIntlClientProvider locale="en-GB" messages={en_messages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={mocks.navigate}>
          <input aria-label="draft" />
          <Probe keys={["forbidden"]} />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    expect(screen.getByLabelText("draft")).toBe(input);
    expect(input).toHaveValue("student01");
    await waitFor(() => expect(mocks.replace).toHaveBeenCalledWith(FORBIDDEN_PATH));
    expect(mocks.toastError).toHaveBeenCalledWith(en_messages.errors.forbiddenToast);
  });

  it("T-1: gắn chủ lần đầu (chưa có chủ -> A) khi GET cần đăng nhập của chính A đang bay song song vẫn tự nạp lại và hiện dữ liệu", async () => {
    studentPrincipalGuard.reset();
    let resolveMe!: (res: Response) => void;
    const meDeferred = new Promise<Response>((resolve) => {
      resolveMe = resolve;
    });
    let resolveFirstData!: (res: Response) => void;
    const firstDataDeferred = new Promise<Response>((resolve) => {
      resolveFirstData = resolve;
    });
    let dataCalls = 0;

    const fetchSpy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      if (url.includes("/api/v1/me/notifications/unread-count")) {
        dataCalls += 1;
        if (dataCalls === 1) {
          return firstDataDeferred;
        }
        return new Response(JSON.stringify({ count: 7 }), {
          status: 200,
          headers: {
            "content-type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "principal-init-A",
          },
        });
      }
      if (url.includes("/api/v1/me")) {
        return meDeferred;
      }
      return new Response("{}", { status: 404, headers: { "content-type": "application/json" } });
    });

    function ParallelAuthProbe() {
      const me = useQuery({ queryKey: ["session", "me"], queryFn: loadSession, retry: false });
      const data = useGatedQuery(attemptResultSource("att-init-race"), {
        queryKey: ["parallel-auth-init"],
        queryFn: async () => {
          const { data: payload, response } = await createBrowserApiClient().GET(
            "/api/v1/me/notifications/unread-count",
          );
          if (!response.ok || !payload) throw new ApiStatusError(response.status);
          return payload.count;
        },
        retry: false,
      });
      return (
        <div>
          <span data-testid="init-user">{me.data?.username ?? "loading"}</span>
          <span data-testid="init-data">{data.data !== undefined ? String(data.data) : data.status}</span>
        </div>
      );
    }

    const hub = createFakeRealtimeHub();
    try {
      render(
        <NextIntlClientProvider locale="vi" messages={vi_messages} timeZone="Asia/Ho_Chi_Minh">
          <QueryProvider navigate={mocks.navigate} hub={hub}>
            <ParallelAuthProbe />
          </QueryProvider>
        </NextIntlClientProvider>,
      );

      await waitFor(() => expect(fetchSpy).toHaveBeenCalledTimes(2));

      // /me resolves FIRST and binds principal-init-A (null -> A)
      resolveMe(
        new Response(
          JSON.stringify({
            id: "u-init-a",
            username: "student.init.a",
            fullName: "Học viên A",
            realm: "APP",
            access: "EXAM",
            permissions: [],
            homeUrl: "http://localhost:3000/home",
          }),
          {
            status: 200,
            headers: {
              "content-type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "principal-init-A",
            },
          },
        ),
      );
      await waitFor(() => expect(studentPrincipalGuard.current()).toBe("principal-init-A"));

      // In-flight authenticated GET of A resolves SECOND with principal-init-A
      resolveFirstData(
        new Response(JSON.stringify({ count: 7 }), {
          status: 200,
          headers: {
            "content-type": "application/json",
            [PRINCIPAL_HEADER_NAME]: "principal-init-A",
          },
        }),
      );

      await waitFor(() => {
        expect(screen.getByTestId("init-data")).toHaveTextContent("7");
      });
      expect(dataCalls).toBe(1);
      expect(fetchSpy).toHaveBeenCalledTimes(2);
    } finally {
      fetchSpy.mockRestore();
      studentPrincipalGuard.reset();
    }
  });
});
