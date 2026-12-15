import { fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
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
