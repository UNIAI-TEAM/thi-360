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
