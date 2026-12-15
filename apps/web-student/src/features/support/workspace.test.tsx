import { QueryClient } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { NextIntlClientProvider } from "next-intl";
import { useEffect } from "react";
import { expect, it, vi } from "vitest";
import { PRINCIPAL_HEADER_NAME } from "@thi360/api-client";
import { UiStringsProvider } from "@thi360/ui";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import { ApiStatusError, createBrowserApiClient, studentPrincipalGuard } from "@/lib/api/client";
import { writeListReturnUrl } from "@/lib/list-return";
import {
  type SessionReconcileEvent,
  type SessionReconciler,
  useSessionReconciler,
} from "@/lib/realtime/gated-query";
import { STUDENT_SESSION_CHANNEL_NAME } from "@/lib/realtime/session-sync";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import * as session from "@/features/session/api";
import viMessages from "@/messages/vi.json";
import { QueryProvider } from "@/providers/query-provider";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import * as boundary from "./submission";
import { SupportWorkspace } from "./workspace";

vi.mock("next/navigation", () => ({ usePathname: () => "/account/support", useRouter: () => ({ replace: vi.fn(), push: vi.fn(), refresh: vi.fn() }), useSearchParams: () => new URLSearchParams() }));
it("removes the account, thread and file on an owner-check 401 without a second conversation read", async () => {
  document.cookie = "thi360_xsrf=workspace; path=/";
  const id = crypto.randomUUID();
  const api = boundary.supportApi("workspace");
  vi.spyOn(session,"loadOptionalSession").mockResolvedValue(STUDENT_SESSION);
  vi.spyOn(session,"loadSession").mockRejectedValue(new ApiStatusError(401));
  vi.spyOn(api,"getMySupportIntakeState").mockResolvedValue({ intakeAllowed: false });
  vi.spyOn(api,"getMySupportTicket").mockResolvedValue({ ticketId:id, category:"OTHER", state:"NEW", source:null, relatedTicketId:null, receivedAt:"2026-01-01T00:00:00Z" });
  const reads = vi.spyOn(api,"listMySupportMessages").mockResolvedValue({ items:[{ messageId:crypto.randomUUID(), author:"LEARNER", receivedAt:"2026-01-01T00:00:00Z", text:"private message", files:[{ id:crypto.randomUUID(), name:"private.pdf" }] }], nextCursor:null });
  vi.spyOn(boundary,"supportApi").mockReturnValue(api);
  try {
    renderWithProviders(<SupportWorkspace screen={{ view:"detail", id }}/>);
    fireEvent.click(await screen.findByRole("button", {name:"private.pdf"}));
    await screen.findByText("Không thể tiếp tục với phiên hiện tại.", {exact:false});
    expect(screen.queryByText("private message")).toBeNull();
    expect(screen.queryByRole("button",{name:"private.pdf"})).toBeNull();
    expect(screen.queryByRole("heading",{name:new RegExp(id)})).toBeNull();
    expect(screen.queryByText(STUDENT_SESSION.username)).toBeNull();
    expect(reads).toHaveBeenCalledTimes(1);
  } finally { vi.restoreAllMocks(); }
});

it("UNI-3209: nút quay lại trên màn tạo/chi tiết hỗ trợ dùng URL danh sách đã lọc khi không có tham số from", async () => {
  window.sessionStorage.clear();
  writeListReturnUrl("/account/support", "/account/support?state=NEW");
  document.cookie = "thi360_xsrf=workspace-return; path=/";
  const id = crypto.randomUUID();
  const api = boundary.supportApi("workspace-return");
  vi.spyOn(session, "loadOptionalSession").mockResolvedValue(STUDENT_SESSION);
  vi.spyOn(api, "getMySupportIntakeState").mockResolvedValue({ intakeAllowed: false });
  vi.spyOn(api, "getMySupportTicket").mockResolvedValue({
    ticketId: id,
    category: "OTHER",
    state: "NEW",
    source: null,
    relatedTicketId: null,
    receivedAt: "2026-01-01T00:00:00Z",
  });
  vi.spyOn(api, "listMySupportMessages").mockResolvedValue({ items: [], nextCursor: null });
  vi.spyOn(boundary, "supportApi").mockReturnValue(api);

  try {
    renderWithProviders(<SupportWorkspace screen={{ view: "detail", id }} />);
    await waitFor(() =>
      expect(screen.getByRole("link", { name: "Quay lại nơi vừa mở" })).toHaveAttribute(
        "href",
        "/account/support?state=NEW",
      ),
    );
  } finally {
    window.sessionStorage.clear();
    vi.restoreAllMocks();
  }
});

it("resource 403 keeps session", async () => {
  document.cookie = "thi360_xsrf=workspace-403; path=/";
  const id = crypto.randomUUID();
  let denied = false;
  vi.spyOn(session, "loadOptionalSession").mockResolvedValue(STUDENT_SESSION);
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const pathname = new URL(url, window.location.origin).pathname;
    if (pathname.endsWith("/intake-state")) {
      return new Response(JSON.stringify({ intakeAllowed: false }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    if (pathname.endsWith(`/tickets/${id}/messages`)) {
      if (denied) {
        return new Response(
          JSON.stringify({
            code: "SUPPORT_TICKET_FORBIDDEN",
            message: "Forbidden",
            traceId: "tr-msg-403",
            fieldErrors: [],
          }),
          { status: 403, headers: { "content-type": "application/json" } },
        );
      }
      return new Response(
        JSON.stringify({
          items: [
            {
              messageId: "m-secret",
              author: "STAFF",
              receivedAt: "2026-12-10T02:05:00Z",
              text: "Nội dung phiếu trước khi bị 403",
              files: [],
            },
          ],
          nextCursor: null,
        }),
        { status: 200, headers: { "content-type": "application/json" } },
      );
    }
    if (pathname.endsWith(`/tickets/${id}`)) {
      if (denied) {
        return new Response(
          JSON.stringify({
            code: "SUPPORT_TICKET_FORBIDDEN",
            message: "Forbidden",
            traceId: "tr-ticket-403",
            fieldErrors: [],
          }),
          { status: 403, headers: { "content-type": "application/json" } },
        );
      }
      return new Response(
        JSON.stringify({
          ticketId: id,
          code: "HT-40301",
          shortTitle: "Phiếu cần ẩn khi bị 403",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-10T02:00:00Z",
        }),
        { status: 200, headers: { "content-type": "application/json" } },
      );
    }
    return new Response("{}", { status: 404, headers: { "content-type": "application/json" } });
  });

  try {
    renderWithProviders(<SupportWorkspace screen={{ view: "detail", id }} />);
    expect(await screen.findByText("Nội dung phiếu trước khi bị 403")).toBeVisible();
    expect(screen.getByText("HT-40301")).toBeVisible();
    expect(screen.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();

    denied = true;
    fireEvent.click(screen.getByRole("button", { name: "Tải lại" }));

    await waitFor(() => {
      expect(screen.queryByText("Nội dung phiếu trước khi bị 403")).toBeNull();
    });

    const expiredShown = screen.queryByText("Không thể tiếp tục với phiên hiện tại.", {
      exact: false,
    }) !== null;
    expect(expiredShown ? "expired" : "inline-denied").toBe("inline-denied");
    expect(screen.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
    expect(screen.queryByText("HT-40301")).toBeNull();
    expect(screen.queryByText("Phiếu cần ẩn khi bị 403")).toBeNull();
  } finally {
    vi.restoreAllMocks();
  }
});

it("AC-9 (không có cookieStore): xoay XSRF giữa GET cùng người A không hiện hết phiên, giữ vết từ chối cũ; đổi A -> B nạp lại theo B", async () => {
  const prevCookieStore = (window as unknown as { cookieStore?: unknown }).cookieStore;
  Object.defineProperty(window, "cookieStore", { configurable: true, value: undefined });
  document.cookie = "thi360_xsrf=xsrf-v1; path=/";
  const id = crypto.randomUUID();
  const USER_B = { ...STUDENT_SESSION, id: "user-b-id", username: "student.b", fullName: "Học viên B" };
  let activeSession = STUDENT_SESSION;
  let ticketMode: "ok" | "rotate-same-user" | "denied" | "rotate-to-b" = "ok";

  const loadOptionalSpy = vi.spyOn(session, "loadOptionalSession").mockImplementation(async () => activeSession);
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const pathname = new URL(url, window.location.origin).pathname;
    if (pathname.endsWith("/intake-state")) {
      return new Response(JSON.stringify({ intakeAllowed: false }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    if (pathname.endsWith(`/tickets/${id}/messages`)) {
      if (ticketMode === "denied") {
        return new Response(
          JSON.stringify({ code: "SUPPORT_TICKET_FORBIDDEN", message: "Forbidden", traceId: "t1", fieldErrors: [] }),
          { status: 403, headers: { "content-type": "application/json" } },
        );
      }
      return new Response(
        JSON.stringify({
          items: [
            {
              messageId: activeSession.id === USER_B.id ? "m-b" : "m-a",
              author: "STAFF",
              receivedAt: "2026-12-10T02:05:00Z",
              text: activeSession.id === USER_B.id ? "Tin của học viên B" : "Tin của học viên A",
              files: [],
            },
          ],
          nextCursor: null,
        }),
        { status: 200, headers: { "content-type": "application/json" } },
      );
    }
    if (pathname.endsWith(`/tickets/${id}`)) {
      if (ticketMode === "rotate-same-user") {
        document.cookie = "thi360_xsrf=xsrf-v2; path=/";
        ticketMode = "ok";
      } else if (ticketMode === "rotate-to-b") {
        activeSession = USER_B;
        document.cookie = "thi360_xsrf=xsrf-v3; path=/";
        ticketMode = "ok";
      } else if (ticketMode === "denied") {
        return new Response(
          JSON.stringify({ code: "SUPPORT_TICKET_FORBIDDEN", message: "Forbidden", traceId: "t2", fieldErrors: [] }),
          { status: 403, headers: { "content-type": "application/json" } },
        );
      }
      return new Response(
        JSON.stringify({
          ticketId: id,
          code: activeSession.id === USER_B.id ? "HT-USER-B" : "HT-USER-A",
          shortTitle: activeSession.id === USER_B.id ? "Phiếu của B" : "Phiếu của A",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-10T02:00:00Z",
        }),
        { status: 200, headers: { "content-type": "application/json" } },
      );
    }
    return new Response("{}", { status: 404, headers: { "content-type": "application/json" } });
  });

  try {
    renderWithProviders(<SupportWorkspace screen={{ view: "detail", id }} />);
    expect(await screen.findByText("Tin của học viên A")).toBeVisible();
    const sessionCallsBeforeRotate = loadOptionalSpy.mock.calls.length;

    // Rotate XSRF mid-GET for the SAME user A -> must NOT show "expired", re-verifies /me -> keeps showing A
    ticketMode = "rotate-same-user";
    fireEvent.click(screen.getByRole("button", { name: "Tải lại" }));

    await waitFor(() => {
      expect(loadOptionalSpy.mock.calls.length).toBeGreaterThan(sessionCallsBeforeRotate);
      expect(screen.getByText("Tin của học viên A")).toBeVisible();
      expect(screen.getByRole("button", { name: "Tải lại" })).toBeVisible();
    });
    expect(screen.queryByText("Không thể tiếp tục với phiên hiện tại.", { exact: false })).toBeNull();

    // Deny the ticket (403), then rotate XSRF cookie for the SAME user A -> denial MUST stay intact (not cleared by XSRF rotation)
    ticketMode = "denied";
    fireEvent.click(screen.getByRole("button", { name: "Tải lại" }));
    await waitFor(() => expect(screen.queryByText("Tin của học viên A")).toBeNull());
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeVisible();

    const sessionCallsBeforeDeniedRotate = loadOptionalSpy.mock.calls.length;
    document.cookie = "thi360_xsrf=xsrf-v2b; path=/";
    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => {
      expect(loadOptionalSpy.mock.calls.length).toBeGreaterThan(sessionCallsBeforeDeniedRotate);
    });
    expect(screen.queryByText("Tin của học viên A")).toBeNull();
    expect(await screen.findByRole("button", { name: "Thử lại" })).toBeVisible();

    // Switch session A -> B with XSRF rotation -> clears A's denial and loads B
    ticketMode = "rotate-to-b";
    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Tin của học viên B")).toBeVisible();
    expect(screen.queryByText("Tin của học viên A")).toBeNull();
  } finally {
    Object.defineProperty(window, "cookieStore", { configurable: true, value: prevCookieStore });
    vi.restoreAllMocks();
  }
});

it("R1-2: SupportWorkspace đang mở ẩn ngay phiếu A và nạp B khi lệch chủ hai origin không đổi XSRF", async () => {
  studentPrincipalGuard.reset();
  document.cookie = "thi360_xsrf=same-xsrf-token; path=/";
  const id = crypto.randomUUID();
  const USER_B = { ...STUDENT_SESSION, id: "user-b-origin", username: "student.b", fullName: "Học viên B" };
  let activeSession = STUDENT_SESSION;
  let activePrincipal = "principal-A";

  vi.spyOn(session, "loadOptionalSession").mockImplementation(async () => {
    if (studentPrincipalGuard.current() === null) {
      studentPrincipalGuard.bind(activePrincipal);
    }
    return activeSession;
  });
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const pathname = new URL(url, window.location.origin).pathname;
    const headers = {
      "content-type": "application/json",
      [PRINCIPAL_HEADER_NAME]: activePrincipal,
    };
    if (pathname.endsWith("/intake-state")) {
      return new Response(JSON.stringify({ intakeAllowed: false }), { status: 200, headers });
    }
    if (pathname.endsWith(`/tickets/${id}/messages`)) {
      return new Response(
        JSON.stringify({
          items: [
            {
              messageId: activeSession.id === USER_B.id ? "m-b-origin" : "m-a-origin",
              author: "STAFF",
              receivedAt: "2026-12-10T02:05:00Z",
              text: activeSession.id === USER_B.id ? "Phiếu của B sau đổi origin" : "Phiếu bí mật của A",
              files: [],
            },
          ],
          nextCursor: null,
        }),
        { status: 200, headers },
      );
    }
    if (pathname.endsWith(`/tickets/${id}`)) {
      return new Response(
        JSON.stringify({
          ticketId: id,
          code: activeSession.id === USER_B.id ? "HT-ORIGIN-B" : "HT-ORIGIN-A",
          shortTitle: activeSession.id === USER_B.id ? "Tiêu đề B" : "Tiêu đề bí mật A",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-10T02:00:00Z",
        }),
        { status: 200, headers },
      );
    }
    return new Response(JSON.stringify({ count: 1 }), { status: 200, headers });
  });

  try {
    renderWithProviders(<SupportWorkspace screen={{ view: "detail", id }} />);
    expect(await screen.findByText("Phiếu bí mật của A")).toBeVisible();
    expect(studentPrincipalGuard.current()).toBe("principal-A");

    // Cookie switched to B on another origin (XSRF cookie unchanged); a guarded GET triggers onMismatch
    activeSession = USER_B;
    activePrincipal = "principal-B";
    await expect(createBrowserApiClient().GET("/api/v1/me/notifications/unread-count")).rejects.toThrow();

    await waitFor(() => {
      expect(screen.queryByText("Phiếu bí mật của A")).toBeNull();
      expect(screen.getByText("Phiếu của B sau đổi origin")).toBeVisible();
    });
  } finally {
    studentPrincipalGuard.reset();
    vi.restoreAllMocks();
  }
});

class WorkspaceBroadcastChannel {
  static channels = new Map<string, Set<WorkspaceBroadcastChannel>>();
  private listeners = new Set<(event: MessageEvent) => void>();

  constructor(readonly name: string) {
    let set = WorkspaceBroadcastChannel.channels.get(name);
    if (!set) {
      set = new Set();
      WorkspaceBroadcastChannel.channels.set(name, set);
    }
    set.add(this);
  }

  postMessage(data: unknown) {
    const set = WorkspaceBroadcastChannel.channels.get(this.name);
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
    WorkspaceBroadcastChannel.channels.get(this.name)?.delete(this);
    this.listeners.clear();
  }
}

function deferredResponse() {
  let resolve!: (res: Response) => void;
  const promise = new Promise<Response>((r) => {
    resolve = r;
  });
  return { promise, resolve };
}

function makeWorkspaceJson(body: unknown, principal: string, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "content-type": "application/json",
      [PRINCIPAL_HEADER_NAME]: principal,
    },
  });
}

it("R2-1: cây thật <QueryProvider><SupportWorkspace/> đổi phiên A->B qua session-opened chỉ gắn chủ đúng 1 lần, không stale-epoch kẹt màn lỗi", async () => {
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r2-1-opened; path=/";
  const id = crypto.randomUUID();
  const USER_A = { ...STUDENT_SESSION, id: "u-r21-a", username: "student.a", fullName: "Học viên A" };
  const USER_B = { ...STUDENT_SESSION, id: "u-r21-b", username: "student.b", fullName: "Học viên B" };
  let activeSession = USER_A;
  let activePrincipal = "principal-r21-A";
  let switchingToB = false;
  let bMeCallCount = 0;
  let secondBMe: ReturnType<typeof deferredResponse> | null = null;
  const bTicketInFlight: Array<ReturnType<typeof deferredResponse>> = [];
  const bindSpy = vi.spyOn(studentPrincipalGuard, "bind");

  vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const pathname = new URL(url, window.location.origin).pathname;
    if (pathname === "/api/v1/me") {
      if (switchingToB) {
        bMeCallCount += 1;
        if (bMeCallCount === 2) {
          secondBMe = deferredResponse();
          return secondBMe.promise;
        }
      }
      return makeWorkspaceJson(activeSession, activePrincipal);
    }
    if (pathname.endsWith("/intake-state")) {
      return makeWorkspaceJson({ intakeAllowed: false }, activePrincipal);
    }
    if (pathname.endsWith(`/tickets/${id}/messages`)) {
      return makeWorkspaceJson(
        {
          items: [
            {
              messageId: `m-${activeSession.id}`,
              author: "STAFF",
              receivedAt: "2026-12-10T02:05:00Z",
              text: activeSession.id === USER_B.id ? "Nội dung phiếu của B" : "Nội dung phiếu của A",
              files: [],
            },
          ],
          nextCursor: null,
        },
        activePrincipal,
      );
    }
    if (pathname.endsWith(`/tickets/${id}`)) {
      if (switchingToB && activeSession.id === USER_B.id && secondBMe) {
        const d = deferredResponse();
        bTicketInFlight.push(d);
        return d.promise;
      }
      return makeWorkspaceJson(
        {
          ticketId: id,
          code: activeSession.id === USER_B.id ? "HT-R21-B" : "HT-R21-A",
          shortTitle: activeSession.id === USER_B.id ? "Phiếu R21 B" : "Phiếu R21 A",
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-10T02:00:00Z",
        },
        activePrincipal,
      );
    }
    return makeWorkspaceJson({}, activePrincipal, 404);
  });

  const hub = createFakeRealtimeHub();
  try {
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
        <UiStringsProvider locale="vi">
          <QueryProvider hub={hub}>
            <SupportWorkspace screen={{ view: "detail", id }} />
          </QueryProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>,
    );

    expect(await screen.findByText("Nội dung phiếu của A")).toBeVisible();
    expect(studentPrincipalGuard.current()).toBe("principal-r21-A");

    bindSpy.mockClear();
    activeSession = USER_B;
    activePrincipal = "principal-r21-B";
    switchingToB = true;

    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r21-b" });
    peer.close();

    // Old data of A must hide immediately (synchronously)
    expect(screen.queryByText("Nội dung phiếu của A")).toBeNull();

    // If a second /me was fired by a parallel race, release it while B's ticket GET is in flight
    await act(async () => {
      await new Promise((r) => setTimeout(r, 30));
      if (secondBMe) {
        secondBMe.resolve(makeWorkspaceJson(USER_B, "principal-r21-B"));
        secondBMe = null;
      }
      for (const pending of bTicketInFlight.splice(0)) {
        pending.resolve(
          makeWorkspaceJson(
            {
              ticketId: id,
              code: "HT-R21-B",
              shortTitle: "Phiếu R21 B",
              category: "OTHER",
              state: "IN_PROGRESS",
              source: null,
              relatedTicketId: null,
              receivedAt: "2026-12-10T02:00:00Z",
            },
            "principal-r21-B",
          ),
        );
      }
    });

    expect(await screen.findByText("Nội dung phiếu của B")).toBeVisible();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(bindSpy).toHaveBeenCalledTimes(1);
    expect(bindSpy).toHaveBeenCalledWith("principal-r21-B", "evt-r21-b");
    expect(bMeCallCount).toBe(1);
  } finally {
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it("R2-1: cây thật <QueryProvider><SupportWorkspace/> đổi phiên A->B qua onMismatch, A->B->C liên tiếp và đăng xuất giữa chừng", async () => {
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r2-1-mismatch; path=/";
  const id = crypto.randomUUID();
  const USER_A = { ...STUDENT_SESSION, id: "u-r21m-a", username: "student.a", fullName: "Học viên A" };
  const USER_B = { ...STUDENT_SESSION, id: "u-r21m-b", username: "student.b", fullName: "Học viên B" };
  const USER_C = { ...STUDENT_SESSION, id: "u-r21m-c", username: "student.c", fullName: "Học viên C" };
  let activeSession = USER_A;
  let activePrincipal = "principal-m-A";
  let holdMeQueue: Array<ReturnType<typeof deferredResponse>> = [];
  let holdNextMeCount = 0;
  let slowSecondMe: ReturnType<typeof deferredResponse> | null = null;
  let mismatchMeCalls = 0;
  let mismatchPhase = false;
  const mismatchTicketInFlight: Array<ReturnType<typeof deferredResponse>> = [];
  const bindSpy = vi.spyOn(studentPrincipalGuard, "bind");

  vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const pathname = new URL(url, window.location.origin).pathname;
    if (pathname === "/api/v1/me") {
      if (holdNextMeCount > 0) {
        holdNextMeCount -= 1;
        const d = deferredResponse();
        holdMeQueue.push(d);
        return d.promise;
      }
      if (mismatchPhase) {
        mismatchMeCalls += 1;
        if (mismatchMeCalls === 2) {
          slowSecondMe = deferredResponse();
          return slowSecondMe.promise;
        }
      }
      return makeWorkspaceJson(activeSession, activePrincipal);
    }
    if (pathname.endsWith("/intake-state")) {
      return makeWorkspaceJson({ intakeAllowed: false }, activePrincipal);
    }
    if (pathname.endsWith(`/tickets/${id}/messages`)) {
      return makeWorkspaceJson(
        {
          items: [
            {
              messageId: `m-${activeSession.id}`,
              author: "STAFF",
              receivedAt: "2026-12-10T02:05:00Z",
              text: `Tin của ${activeSession.username}`,
              files: [],
            },
          ],
          nextCursor: null,
        },
        activePrincipal,
      );
    }
    if (pathname.endsWith(`/tickets/${id}`)) {
      if (mismatchPhase && slowSecondMe) {
        const d = deferredResponse();
        mismatchTicketInFlight.push(d);
        return d.promise;
      }
      return makeWorkspaceJson(
        {
          ticketId: id,
          code: `HT-${activeSession.username}`,
          shortTitle: `Phiếu của ${activeSession.username}`,
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-10T02:00:00Z",
        },
        activePrincipal,
      );
    }
    return makeWorkspaceJson({ count: 1 }, activePrincipal);
  });

  const hub = createFakeRealtimeHub();
  try {
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
        <UiStringsProvider locale="vi">
          <QueryProvider hub={hub}>
            <SupportWorkspace screen={{ view: "detail", id }} />
          </QueryProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>,
    );

    expect(await screen.findByText("Tin của student.a")).toBeVisible();

    // 1. A -> B via onMismatch
    bindSpy.mockClear();
    activeSession = USER_B;
    activePrincipal = "principal-m-B";
    mismatchPhase = true;

    await expect(createBrowserApiClient().GET("/api/v1/me/notifications/unread-count")).rejects.toThrow();

    await act(async () => {
      await new Promise((r) => setTimeout(r, 30));
      if (slowSecondMe) {
        slowSecondMe.resolve(makeWorkspaceJson(USER_B, "principal-m-B"));
        slowSecondMe = null;
      }
      for (const pending of mismatchTicketInFlight.splice(0)) {
        pending.resolve(
          makeWorkspaceJson(
            {
              ticketId: id,
              code: "HT-student.b",
              shortTitle: "Phiếu của student.b",
              category: "OTHER",
              state: "IN_PROGRESS",
              source: null,
              relatedTicketId: null,
              receivedAt: "2026-12-10T02:00:00Z",
            },
            "principal-m-B",
          ),
        );
      }
    });

    expect(await screen.findByText("Tin của student.b")).toBeVisible();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(bindSpy).toHaveBeenCalledTimes(1);
    expect(mismatchMeCalls).toBe(1);
    mismatchPhase = false;

    // 2. Consecutive B -> C while B's rebind /me is still pending -> final state MUST be C
    bindSpy.mockClear();
    holdMeQueue = [];
    holdNextMeCount = 2;
    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-seq-b" });
    await waitFor(() => expect(holdMeQueue.length).toBe(1));
    expect(screen.queryByText("Tin của student.b")).toBeNull();

    activeSession = USER_C;
    activePrincipal = "principal-m-C";
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-seq-c" });
    await waitFor(() => expect(holdMeQueue.length).toBe(2));

    await act(async () => {
      // Older B resolves BEFORE C — must be ignored and never bind B
      holdMeQueue[0]!.resolve(makeWorkspaceJson(USER_B, "principal-m-B"));
      await Promise.resolve();
      holdMeQueue[1]!.resolve(makeWorkspaceJson(USER_C, "principal-m-C"));
    });

    expect(await screen.findByText("Tin của student.c")).toBeVisible();
    expect(screen.queryByText("Tin của student.b")).toBeNull();
    expect(bindSpy).toHaveBeenCalledTimes(1);
    expect(bindSpy).toHaveBeenCalledWith("principal-m-C", "evt-seq-c");

    // 3. Logout midway while a new session-opened /me is still in flight -> must stay guest
    bindSpy.mockClear();
    holdMeQueue = [];
    holdNextMeCount = 1;
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-before-logout" });
    await waitFor(() => expect(holdMeQueue.length).toBe(1));

    peer.postMessage({ type: "session-logged-out" });
    peer.close();

    await act(async () => {
      holdMeQueue[0]!.resolve(makeWorkspaceJson(USER_B, "principal-m-B"));
      await new Promise((r) => setTimeout(r, 20));
    });

    expect(studentPrincipalGuard.current()).toBeNull();
    expect(screen.queryByText("Tin của student.b")).toBeNull();
    expect(screen.queryByText("Tin của student.c")).toBeNull();
    expect(bindSpy).not.toHaveBeenCalled();
    expect(screen.getAllByRole("link", { name: "Đăng nhập" }).length).toBeGreaterThanOrEqual(2);
  } finally {
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

function setDocumentHidden(hidden: boolean): () => void {
  const prevHidden = Object.getOwnPropertyDescriptor(document, "hidden");
  const prevState = Object.getOwnPropertyDescriptor(document, "visibilityState");
  Object.defineProperty(document, "hidden", { configurable: true, value: hidden });
  Object.defineProperty(document, "visibilityState", {
    configurable: true,
    value: hidden ? "hidden" : "visible",
  });
  return () => {
    if (prevHidden) Object.defineProperty(document, "hidden", prevHidden);
    else delete (document as { hidden?: boolean }).hidden;
    if (prevState) Object.defineProperty(document, "visibilityState", prevState);
    else delete (document as { visibilityState?: DocumentVisibilityState }).visibilityState;
  };
}

function ReconcileObserver({
  events,
  onReady,
}: {
  events: SessionReconcileEvent[];
  onReady: (reconciler: SessionReconciler | null) => void;
}) {
  const reconciler = useSessionReconciler();
  useEffect(() => {
    onReady(reconciler);
    if (!reconciler) return;
    return reconciler.subscribe((event) => {
      events.push(event);
    });
  }, [events, onReady, reconciler]);
  return null;
}

function makeReconcileWorkspaceHarness() {
  const id = crypto.randomUUID();
  const USER_A = { ...STUDENT_SESSION, id: "u-r31-a", username: "student.a", fullName: "Học viên A" };
  const USER_B = { ...STUDENT_SESSION, id: "u-r31-b", username: "student.b", fullName: "Học viên B" };
  const USER_C = { ...STUDENT_SESSION, id: "u-r31-c", username: "student.c", fullName: "Học viên C" };
  let activeSession = USER_A;
  let activePrincipal = "principal-r31-A";
  let meHandler: ((signal?: AbortSignal) => Promise<Response>) | null = null;
  let meCalls = 0;

  const fetchSpy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const pathname = new URL(url, window.location.origin).pathname;
    const signal = init?.signal ?? (input instanceof Request ? input.signal : undefined);
    if (pathname === "/api/v1/me") {
      meCalls += 1;
      if (meHandler) {
        return meHandler(signal);
      }
      return makeWorkspaceJson(activeSession, activePrincipal);
    }
    if (pathname.endsWith("/intake-state")) {
      return makeWorkspaceJson({ intakeAllowed: false }, activePrincipal);
    }
    if (pathname.endsWith(`/tickets/${id}/messages`)) {
      return makeWorkspaceJson(
        {
          items: [
            {
              messageId: `m-${activeSession.id}`,
              author: "STAFF",
              receivedAt: "2026-12-10T02:05:00Z",
              text: `Nội dung phiếu của ${activeSession.username}`,
              files: [],
            },
          ],
          nextCursor: null,
        },
        activePrincipal,
      );
    }
    if (pathname.endsWith(`/tickets/${id}`)) {
      return makeWorkspaceJson(
        {
          ticketId: id,
          code: `HT-${activeSession.username}`,
          shortTitle: `Phiếu của ${activeSession.username}`,
          category: "OTHER",
          state: "IN_PROGRESS",
          source: null,
          relatedTicketId: null,
          receivedAt: "2026-12-10T02:00:00Z",
        },
        activePrincipal,
      );
    }
    return makeWorkspaceJson({}, activePrincipal, 404);
  });

  return {
    id,
    USER_A,
    USER_B,
    USER_C,
    fetchSpy,
    getMeCalls: () => meCalls,
    setActive(sessionObj: typeof USER_A, principal: string) {
      activeSession = sessionObj;
      activePrincipal = principal;
    },
    setMeHandler(handler: ((signal?: AbortSignal) => Promise<Response>) | null) {
      meHandler = handler;
    },
  };
}

async function flushAsyncUi(): Promise<void> {
  for (let step = 0; step < 4; step += 1) {
    await act(async () => {
      await vi.advanceTimersByTimeAsync(25);
    });
  }
}

it("R3-1: /me treo quá hạn chờ không kẹt Đang tải, hiện lỗi thân thiện có nút Thử lại và bấm Thử lại nạp sạch B", async () => {
  vi.useFakeTimers();
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r3-1-hang; path=/";
  const harness = makeReconcileWorkspaceHarness();
  const bindSpy = vi.spyOn(studentPrincipalGuard, "bind");
  const events: SessionReconcileEvent[] = [];
  const reconcilerRef: { current: SessionReconciler | null } = { current: null };
  let hungSignal: AbortSignal | undefined;
  const hungDeferred = deferredResponse();

  const hub = createFakeRealtimeHub();
  try {
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
        <UiStringsProvider locale="vi">
          <QueryProvider hub={hub}>
            <ReconcileObserver events={events} onReady={(r) => { reconcilerRef.current = r; }} />
            <SupportWorkspace screen={{ view: "detail", id: harness.id }} />
          </QueryProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(screen.getByText("Nội dung phiếu của student.a")).toBeVisible();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-A");

    bindSpy.mockClear();
    harness.setActive(harness.USER_B, "principal-r31-B");
    harness.setMeHandler((signal) => {
      hungSignal = signal;
      return hungDeferred.promise;
    });

    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-hang" });
    peer.close();

    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();
    expect(reconcilerRef.current?.isReconciling()).toBe(true);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(5_000);
    });
    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();
    expect(screen.getByRole("status")).toBeVisible();
    expect(reconcilerRef.current?.isReconciling()).toBe(true);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(11_000);
    });

    expect(hungSignal?.aborted).toBe(true);
    expect(reconcilerRef.current?.isReconciling()).toBe(false);
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(1);
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeVisible();
    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();

    await act(async () => {
      hungDeferred.resolve(makeWorkspaceJson(harness.USER_A, "principal-r31-A"));
      await vi.advanceTimersByTimeAsync(50);
    });
    expect(bindSpy).not.toHaveBeenCalled();
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(1);

    harness.setMeHandler(null);
    fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));
    await flushAsyncUi();

    expect(screen.getByText("Nội dung phiếu của student.b")).toBeVisible();
    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-B");
    expect(bindSpy).toHaveBeenCalledTimes(1);
  } finally {
    vi.useRealTimers();
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it("R3-1: /me treo quá hạn rồi đổi tab (hidden -> visible) tự hồi phục nạp sạch B", async () => {
  vi.useFakeTimers();
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r3-1-tab; path=/";
  const harness = makeReconcileWorkspaceHarness();
  const bindSpy = vi.spyOn(studentPrincipalGuard, "bind");
  const restoreHidden = setDocumentHidden(false);

  const hub = createFakeRealtimeHub();
  try {
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
        <UiStringsProvider locale="vi">
          <QueryProvider hub={hub}>
            <SupportWorkspace screen={{ view: "detail", id: harness.id }} />
          </QueryProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(screen.getByText("Nội dung phiếu của student.a")).toBeVisible();

    bindSpy.mockClear();
    harness.setActive(harness.USER_B, "principal-r31-B");
    harness.setMeHandler(() => new Promise<Response>(() => {}));

    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-tab" });
    peer.close();

    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(16_000);
    });
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeVisible();

    harness.setMeHandler(null);
    await act(async () => {
      setDocumentHidden(true);
      document.dispatchEvent(new Event("visibilitychange"));
      setDocumentHidden(false);
      document.dispatchEvent(new Event("visibilitychange"));
    });
    await flushAsyncUi();

    expect(screen.getByText("Nội dung phiếu của student.b")).toBeVisible();
    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-B");
    expect(bindSpy).toHaveBeenCalledTimes(1);
  } finally {
    restoreHidden();
    vi.useRealTimers();
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it("R3-1: /me treo rồi rời trang Hỗ trợ và quay lại sau khi mạng hồi phục tự nạp sạch B", async () => {
  vi.useFakeTimers();
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r3-1-leave; path=/";
  const harness = makeReconcileWorkspaceHarness();
  const bindSpy = vi.spyOn(studentPrincipalGuard, "bind");
  const events: SessionReconcileEvent[] = [];
  const reconcilerRef: { current: SessionReconciler | null } = { current: null };
  const onReady = (reconciler: SessionReconciler | null) => {
    reconcilerRef.current = reconciler;
  };

  const hub = createFakeRealtimeHub();
  const buildTree = (showSupport: boolean) => (
    <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
      <UiStringsProvider locale="vi">
        <QueryProvider hub={hub}>
          <ReconcileObserver events={events} onReady={onReady} />
          {showSupport ? (
            <SupportWorkspace screen={{ view: "detail", id: harness.id }} />
          ) : (
            <div data-testid="other-page">Trang khác</div>
          )}
        </QueryProvider>
      </UiStringsProvider>
    </NextIntlClientProvider>
  );

  try {
    const { rerender } = render(buildTree(true));

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(screen.getByText("Nội dung phiếu của student.a")).toBeVisible();

    bindSpy.mockClear();
    harness.setActive(harness.USER_B, "principal-r31-B");
    harness.setMeHandler(() => new Promise<Response>(() => {}));

    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-leave" });
    peer.close();

    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();

    rerender(buildTree(false));
    expect(screen.getByTestId("other-page")).toBeVisible();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(16_000);
    });
    expect(reconcilerRef.current?.isReconciling()).toBe(false);

    harness.setMeHandler(null);
    rerender(buildTree(true));
    await flushAsyncUi();

    expect(screen.getByText("Nội dung phiếu của student.b")).toBeVisible();
    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-B");
    expect(bindSpy).toHaveBeenCalledTimes(1);
  } finally {
    vi.useRealTimers();
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it("R3-1: lượt đổi phiên mới hoặc đăng xuất đè lượt cũ đang treo sẽ huỷ lượt cũ, không ghi đè lượt mới và không phát kết thúc thừa", async () => {
  vi.useFakeTimers();
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r3-1-supersede; path=/";
  const harness = makeReconcileWorkspaceHarness();
  const bindSpy = vi.spyOn(studentPrincipalGuard, "bind");
  const events: SessionReconcileEvent[] = [];
  const reconcilerRef: { current: SessionReconciler | null } = { current: null };
  let firstSignal: AbortSignal | undefined;
  let secondSignal: AbortSignal | undefined;
  let thirdSignal: AbortSignal | undefined;
  const firstDef = deferredResponse();
  const secondDef = deferredResponse();
  const thirdDef = deferredResponse();
  let rebindCall = 0;

  const hub = createFakeRealtimeHub();
  try {
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
        <UiStringsProvider locale="vi">
          <QueryProvider hub={hub}>
            <ReconcileObserver events={events} onReady={(r) => { reconcilerRef.current = r; }} />
            <SupportWorkspace screen={{ view: "detail", id: harness.id }} />
          </QueryProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(screen.getByText("Nội dung phiếu của student.a")).toBeVisible();

    bindSpy.mockClear();
    events.length = 0;
    harness.setMeHandler((signal) => {
      rebindCall += 1;
      if (rebindCall === 1) {
        firstSignal = signal;
        return firstDef.promise;
      }
      if (rebindCall === 2) {
        secondSignal = signal;
        return secondDef.promise;
      }
      thirdSignal = signal;
      return thirdDef.promise;
    });

    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    harness.setActive(harness.USER_B, "principal-r31-B");
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-old-b" });

    await act(async () => {
      await vi.advanceTimersByTimeAsync(5_000);
    });
    expect(rebindCall).toBe(1);
    expect(firstSignal?.aborted).toBe(false);

    harness.setActive(harness.USER_C, "principal-r31-C");
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-new-c" });

    await act(async () => {
      await vi.advanceTimersByTimeAsync(50);
    });
    expect(firstSignal?.aborted).toBe(true);
    expect(secondSignal?.aborted).toBe(false);
    expect(reconcilerRef.current?.isReconciling()).toBe(true);

    await act(async () => {
      secondDef.resolve(makeWorkspaceJson(harness.USER_C, "principal-r31-C"));
      await vi.advanceTimersByTimeAsync(100);
    });

    expect(screen.getByText("Nội dung phiếu của student.c")).toBeVisible();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-C");
    expect(bindSpy).toHaveBeenCalledTimes(1);
    expect(bindSpy).toHaveBeenCalledWith("principal-r31-C", "evt-r31-new-c");
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(1);

    await act(async () => {
      firstDef.resolve(makeWorkspaceJson(harness.USER_B, "principal-r31-B"));
      await vi.advanceTimersByTimeAsync(20_000);
    });

    expect(screen.getByText("Nội dung phiếu của student.c")).toBeVisible();
    expect(screen.queryByText("Nội dung phiếu của student.b")).toBeNull();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-C");
    expect(reconcilerRef.current?.isReconciling()).toBe(false);
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(1);

    // Logout while a hanging rebind is active -> aborts signal immediately and stays guest
    bindSpy.mockClear();
    events.length = 0;
    harness.setActive(harness.USER_B, "principal-r31-B");
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-pre-logout" });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(50);
    });
    expect(thirdSignal?.aborted).toBe(false);

    peer.postMessage({ type: "session-logged-out" });
    peer.close();

    expect(thirdSignal?.aborted).toBe(true);
    expect(reconcilerRef.current?.isReconciling()).toBe(false);

    await act(async () => {
      thirdDef.resolve(makeWorkspaceJson(harness.USER_B, "principal-r31-B"));
      await vi.advanceTimersByTimeAsync(20_000);
    });
    expect(studentPrincipalGuard.current()).toBeNull();
    expect(bindSpy).not.toHaveBeenCalled();
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(0);
  } finally {
    vi.useRealTimers();
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it("R3-1: invalidateQueries hoặc cancelQueries ném lỗi không làm đổi kết quả phiên đã xác nhận và không phát lặp settled", async () => {
  vi.useFakeTimers();
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r3-1-cache-err; path=/";
  const harness = makeReconcileWorkspaceHarness();
  const events: SessionReconcileEvent[] = [];
  const reconcilerRef: { current: SessionReconciler | null } = { current: null };

  const hub = createFakeRealtimeHub();
  try {
    render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone={APP_TIME_ZONE}>
        <UiStringsProvider locale="vi">
          <QueryProvider hub={hub}>
            <ReconcileObserver events={events} onReady={(r) => { reconcilerRef.current = r; }} />
            <SupportWorkspace screen={{ view: "detail", id: harness.id }} />
          </QueryProvider>
        </UiStringsProvider>
      </NextIntlClientProvider>,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });
    expect(screen.getByText("Nội dung phiếu của student.a")).toBeVisible();

    events.length = 0;
    const invSpy = vi
      .spyOn(QueryClient.prototype, "invalidateQueries")
      .mockRejectedValueOnce(new Error("invalidate boom"));

    harness.setActive(harness.USER_B, "principal-r31-B");
    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-inv" });

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });

    expect(invSpy).toHaveBeenCalledTimes(1);
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(1);
    expect(reconcilerRef.current?.isReconciling()).toBe(false);
    expect(screen.getByText("Nội dung phiếu của student.b")).toBeVisible();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-B");
    invSpy.mockRestore();

    events.length = 0;
    const cancelSpy = vi
      .spyOn(QueryClient.prototype, "cancelQueries")
      .mockRejectedValueOnce(new Error("cancel boom"));

    harness.setActive(harness.USER_C, "principal-r31-C");
    peer.postMessage({ type: "session-opened", sessionEventId: "evt-r31-cancel" });
    peer.close();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(100);
    });

    expect(cancelSpy).toHaveBeenCalledTimes(1);
    expect(events.filter((e) => e.phase === "settled")).toHaveLength(1);
    expect(reconcilerRef.current?.isReconciling()).toBe(false);
    expect(screen.getByText("Nội dung phiếu của student.c")).toBeVisible();
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-C");
    cancelSpy.mockRestore();
  } finally {
    vi.useRealTimers();
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it("R3-3: SupportWorkspace đứng ngoài QueryProvider vẫn reset studentPrincipalGuard khi nhận session-logged-out", async () => {
  studentPrincipalGuard.reset();
  WorkspaceBroadcastChannel.channels.clear();
  vi.stubGlobal("BroadcastChannel", WorkspaceBroadcastChannel);
  document.cookie = "thi360_xsrf=r3-3-outside; path=/";
  const harness = makeReconcileWorkspaceHarness();
  try {
    renderWithProviders(<SupportWorkspace screen={{ view: "detail", id: harness.id }} />);
    expect(await screen.findByText("Nội dung phiếu của student.a")).toBeVisible();
    expect(studentPrincipalGuard.current()).toBe("principal-r31-A");

    const peer = new WorkspaceBroadcastChannel(STUDENT_SESSION_CHANNEL_NAME);
    peer.postMessage({ type: "session-logged-out" });
    peer.close();

    expect(studentPrincipalGuard.current()).toBeNull();
    expect(screen.queryByText("Nội dung phiếu của student.a")).toBeNull();
  } finally {
    studentPrincipalGuard.reset();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});
