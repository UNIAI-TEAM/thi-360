import { fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { PRINCIPAL_HEADER_NAME } from "@thi360/api-client";
import { ApiStatusError, createBrowserApiClient, studentPrincipalGuard } from "@/lib/api/client";
import { writeListReturnUrl } from "@/lib/list-return";
import * as session from "@/features/session/api";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import * as boundary from "./submission";
import { SupportWorkspace } from "./workspace";

vi.mock("next/navigation", () => ({ usePathname: () => "/account/support", useRouter: () => ({}), useSearchParams: () => new URLSearchParams() }));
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
