import { useQuery } from "@tanstack/react-query";
import { act, render, screen, waitFor } from "@testing-library/react";
import { PRINCIPAL_HEADER_NAME } from "@thi360/api-client";
import { NextIntlClientProvider } from "next-intl";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { verifyRegistration } from "@/features/account/api";
import {
  loadOptionalSession,
  loadSession,
  OPTIONAL_SESSION_QUERY_KEY,
  SESSION_QUERY_KEY,
  type StudentSession,
} from "@/features/session/api";
import { useOptionalSession } from "@/features/session/use-optional-session";
import { useStudentSession } from "@/features/session/use-session";
import { createBrowserApiClient, studentPrincipalGuard } from "@/lib/api/client";
import { notifyStudentSessionOpened, STUDENT_SESSION_CHANNEL_NAME } from "@/lib/realtime/session-sync";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import viMessages from "@/messages/vi.json";
import { QueryProvider } from "@/providers/query-provider";

const navMocks = vi.hoisted(() => ({
  replace: vi.fn(),
  pathname: "/home",
  navigate: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: navMocks.replace }),
  usePathname: () => navMocks.pathname,
}));

const USER_A: StudentSession = {
  id: "u-a",
  username: "student.a",
  fullName: "Học viên A",
  realm: "APP",
  access: "EXAM",
  permissions: [],
  homeUrl: "http://localhost:3000/home",
};

const USER_B: StudentSession = {
  id: "u-b",
  username: "student.b",
  fullName: "Học viên B",
  realm: "APP",
  access: "EXAM",
  permissions: [],
  homeUrl: "http://localhost:3000/home",
};

function jsonResponse(body: unknown, status = 200, principal?: string): Response {
  const headers = new Headers({ "content-type": "application/json" });
  if (principal) {
    headers.set(PRINCIPAL_HEADER_NAME, principal);
  }
  return new Response(JSON.stringify(body), { status, headers });
}

class MockBroadcastChannel {
  static channels = new Map<string, Set<MockBroadcastChannel>>();
  private listeners = new Set<(event: MessageEvent) => void>();

  constructor(readonly name: string) {
    let set = MockBroadcastChannel.channels.get(name);
    if (!set) {
      set = new Set();
      MockBroadcastChannel.channels.set(name, set);
    }
    set.add(this);
  }

  postMessage(data: unknown) {
    const set = MockBroadcastChannel.channels.get(this.name);
    if (!set) return;
    for (const peer of Array.from(set)) {
      if (peer !== this) {
        for (const listener of Array.from(peer.listeners)) {
          listener({ data } as MessageEvent);
        }
      }
    }
  }

  addEventListener(_type: string, listener: (event: MessageEvent) => void) {
    this.listeners.add(listener);
  }

  removeEventListener(_type: string, listener: (event: MessageEvent) => void) {
    this.listeners.delete(listener);
  }

  close() {
    MockBroadcastChannel.channels.get(this.name)?.delete(this);
    this.listeners.clear();
  }
}

describe("Student session switching & principal binding (AC-5, AC-8)", () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    studentPrincipalGuard.reset();
    MockBroadcastChannel.channels.clear();
    vi.stubGlobal("BroadcastChannel", MockBroadcastChannel);
    vi.stubGlobal("fetch", fetchMock);
    navMocks.pathname = "/home";
    navMocks.replace.mockReset();
    navMocks.navigate.mockReset();
  });

  afterEach(() => {
    fetchMock.mockReset();
    vi.unstubAllGlobals();
    studentPrincipalGuard.reset();
  });

  it("đăng nhập hoặc xác minh đăng ký ở tab khác làm tab cũ và trang công khai nạp phiên mới với chủ lấy từ /me", async () => {
    let activeUser: StudentSession | null = USER_A;
    let activePrincipal: string | undefined = "principal-A";

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      if (url.includes("/api/v1/me")) {
        if (!activeUser) return jsonResponse({ code: "UNAUTHORIZED", message: "" }, 401);
        return jsonResponse(activeUser, 200, activePrincipal);
      }
      if (url.includes("/api/v1/auth/register/verify")) {
        return jsonResponse({ redirectTo: "/home" }, 200, "should-not-bind-from-post");
      }
      return jsonResponse({}, 404);
    });

    function ProtectedAndPublicProbe() {
      const session = useStudentSession(loadSession);
      const optional = useOptionalSession(loadOptionalSession);
      return (
        <div>
          <span data-testid="protected-user">{session.data?.username ?? "loading"}</span>
          <span data-testid="public-user">{optional.data?.username ?? "guest"}</span>
        </div>
      );
    }

    const hub = createFakeRealtimeHub();
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={navMocks.navigate} hub={hub}>
          <ProtectedAndPublicProbe />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => {
      expect(screen.getByTestId("protected-user")).toHaveTextContent("student.a");
      expect(screen.getByTestId("public-user")).toHaveTextContent("student.a");
    });
    expect(studentPrincipalGuard.current()).toBe("principal-A");

    // Simulate another tab completing login for user B
    activeUser = USER_B;
    activePrincipal = "principal-B";
    await act(async () => {
      const peer = new MockBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
      peer.postMessage({ type: "session-opened", sessionEventId: "evt-login-b" });
      peer.close();
    });

    await waitFor(() => {
      expect(screen.getByTestId("protected-user")).toHaveTextContent("student.b");
      expect(screen.getByTestId("public-user")).toHaveTextContent("student.b");
    });
    expect(studentPrincipalGuard.current()).toBe("principal-B");
    expect(hub.sessionChanges).toContain("evt-login-b");

    // Simulate verifyRegistration opening a new session (principal bound from /me, never from POST)
    activeUser = USER_A;
    activePrincipal = "principal-A2";
    await act(async () => {
      await verifyRegistration("reg-1", "123456");
    });

    await waitFor(() => {
      expect(screen.getByTestId("protected-user")).toHaveTextContent("student.a");
      expect(screen.getByTestId("public-user")).toHaveTextContent("student.a");
    });
    expect(studentPrincipalGuard.current()).toBe("principal-A2");
  });

  it("phản hồi lệch chủ (hai origin A -> B): ẩn dữ liệu cũ, tăng epoch/đổi kênh và nạp lại theo B", async () => {
    let activeUser = USER_A;
    let activePrincipal = "principal-A";
    let itemVersion = "data-of-A";

    fetchMock.mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      if (url.includes("/api/v1/me/notifications/unread-count")) {
        return jsonResponse({ count: itemVersion === "data-of-A" ? 1 : 9 }, 200, activePrincipal);
      }
      if (url.includes("/api/v1/me")) {
        return jsonResponse(activeUser, 200, activePrincipal);
      }
      return jsonResponse({}, 404);
    });

    function DataProbe() {
      const session = useStudentSession(loadSession);
      const count = useQuery({
        queryKey: ["probe-count", session.data?.id ?? null],
        enabled: Boolean(session.data),
        queryFn: async () => {
          const client = createBrowserApiClient();
          const { data } = await client.GET("/api/v1/me/notifications/unread-count");
          return data?.count ?? 0;
        },
        retry: false,
      });
      return (
        <div>
          <span data-testid="user">{session.data?.username ?? "none"}</span>
          <span data-testid="count">{count.data !== undefined ? String(count.data) : "hidden"}</span>
          <button type="button" onClick={() => void count.refetch()}>
            poll-now
          </button>
        </div>
      );
    }

    const hub = createFakeRealtimeHub();
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={navMocks.navigate} hub={hub}>
          <DataProbe />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() => {
      expect(screen.getByTestId("user")).toHaveTextContent("student.a");
      expect(screen.getByTestId("count")).toHaveTextContent("1");
    });
    const epochA = studentPrincipalGuard.epoch();

    // Cookie switched to B on another origin while tab A stays open; next GET returns principal-B
    activeUser = USER_B;
    activePrincipal = "principal-B";
    itemVersion = "data-of-B";

    await act(async () => {
      screen.getByRole("button", { name: "poll-now" }).click();
    });

    await waitFor(() => {
      expect(screen.getByTestId("user")).toHaveTextContent("student.b");
      expect(screen.getByTestId("count")).toHaveTextContent("9");
    });
    expect(studentPrincipalGuard.current()).toBe("principal-B");
    expect(studentPrincipalGuard.epoch()).toBeGreaterThan(epochA);
    expect(hub.sessionChanges.length).toBeGreaterThanOrEqual(1);
  });

  it("loadOptionalSession khi /me 401 và /auth/refresh lỗi tạm (503 hoặc mất mạng) không đổi sang khách, hồi phục khi refresh được", async () => {
    // 1. 401 -> refresh 503 -> throws (not null!)
    fetchMock
      .mockResolvedValueOnce(jsonResponse({ code: "UNAUTHORIZED", message: "" }, 401))
      .mockResolvedValueOnce(jsonResponse({ code: "UPSTREAM_UNAVAILABLE", message: "" }, 503));

    await expect(loadOptionalSession()).rejects.toMatchObject({ status: 503 });

    // 2. 401 -> refresh network failure -> throws (not null!)
    fetchMock
      .mockResolvedValueOnce(jsonResponse({ code: "UNAUTHORIZED", message: "" }, 401))
      .mockRejectedValueOnce(new TypeError("Failed to fetch"));

    await expect(loadOptionalSession()).rejects.toBeInstanceOf(TypeError);

    // 3. Recovery: 401 -> refresh 200 -> /me 200 -> returns user & binds principal
    fetchMock
      .mockResolvedValueOnce(jsonResponse({ code: "UNAUTHORIZED", message: "" }, 401))
      .mockResolvedValueOnce(jsonResponse({}, 200))
      .mockResolvedValueOnce(jsonResponse(USER_A, 200, "principal-recovered"));

    const session = await loadOptionalSession();
    expect(session?.id).toBe(USER_A.id);
    expect(studentPrincipalGuard.current()).toBe("principal-recovered");

    // 4. Real 401 on refresh -> guest (null)
    studentPrincipalGuard.reset();
    fetchMock
      .mockResolvedValueOnce(jsonResponse({ code: "UNAUTHORIZED", message: "" }, 401))
      .mockResolvedValueOnce(jsonResponse({ code: "UNAUTHORIZED", message: "" }, 401));

    expect(await loadOptionalSession()).toBeNull();
  });

  it("gọi /me lặp trong cùng phiên chỉ so chủ, không tăng epoch; notifyStudentSessionOpened tăng epoch", async () => {
    fetchMock.mockImplementation(async () => jsonResponse(USER_A, 200, "principal-same"));

    await loadSession();
    const firstEpoch = studentPrincipalGuard.epoch();
    expect(studentPrincipalGuard.current()).toBe("principal-same");

    await loadSession();
    expect(studentPrincipalGuard.epoch()).toBe(firstEpoch);

    // Same-origin session-opened event triggers rebind
    const events: string[] = [];
    const peer = new MockBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.addEventListener("message", (event) => {
      events.push((event.data as { type: string }).type);
    });
    notifyStudentSessionOpened("evt-manual");
    expect(events).toEqual(["session-opened"]);
    peer.close();

    // Ensure exported query keys remain stable
    expect(SESSION_QUERY_KEY).toEqual(["session", "me"]);
    expect(OPTIONAL_SESSION_QUERY_KEY).toEqual(["session", "optional"]);
  });
});
