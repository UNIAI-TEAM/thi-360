import { fireEvent, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { readListReturnUrl } from "@/lib/list-return";
import { renderWithProviders } from "@/test/render";
import { SupportList } from "./list";
import { supportApi } from "./submission";

vi.mock("next/navigation", () => ({
  useSearchParams: () => new URLSearchParams(location.search),
  useRouter: () => ({ replace: (url: string) => history.replaceState(null, "", url) }),
}));

afterEach(() => {
  history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it("renders clickable ticket cards with clamped title, fallback title, HT short code without UUIDs, copies short code, and hides missing deadline", async () => {
  const id = "01a25e58-ad44-7cbd-8fa7-214d0075be90";
  const fallbackId = "99bb1122-3344-5566-7788-99aabbccddee";
  const shortCode = "HT261210ABC123";
  const fallbackCode = "HT261209DEF456";
  const title = "Cần kiểm tra <đơn> đã trả tiền";
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, "clipboard", {
    configurable: true,
    value: { writeText },
  });

  vi.stubGlobal("fetch", async () =>
    Response.json({
      items: [
        {
          ticketId: id,
          code: shortCode,
          shortTitle: title,
          category: "ORDER",
          state: "NEW",
          receivedAt: "2026-12-10T05:06:00Z",
          latestVisibleAt: "2026-12-10T05:06:15Z",
          publicDeadlineAt: null,
          relatedTicketId: null,
          source: null,
        },
        {
          ticketId: fallbackId,
          code: fallbackCode,
          category: "AI",
          state: "IN_PROGRESS",
          receivedAt: "2026-12-09T02:00:00Z",
          latestVisibleAt: "2026-12-10T03:30:00Z",
          publicDeadlineAt: "2026-12-11T05:00:00Z",
          relatedTicketId: null,
          source: null,
        },
      ],
      nextCursor: null,
    }),
  );

  renderWithProviders(<SupportList owner="learner" api={supportApi(null)} intake={true} />);

  const primaryLink = await screen.findByRole("link", { name: title });
  expect(primaryLink.getAttribute("href")).toContain(`/account/support/${id}?`);
  expect(primaryLink.textContent).not.toContain(id);

  const fallbackLink = screen.getByRole("link", { name: `Yêu cầu #${fallbackCode}` });
  expect(fallbackLink.getAttribute("href")).toContain(`/account/support/${fallbackId}?`);

  // Short HT code visible, raw UUID never rendered in text or title tooltip
  const shortCodeEl = screen.getByText(shortCode);
  expect(shortCodeEl).not.toHaveAttribute("title");
  expect(screen.queryByText(id)).toBeNull();

  // Copy button copies short HT code (not raw UUID)
  fireEvent.click(screen.getByRole("button", { name: `Sao chép mã phiếu ${shortCode}` }));
  await waitFor(() => expect(writeText).toHaveBeenCalledWith(shortCode));

  // Received time formatted as HH:mm dd/MM/yyyy in Asia/Ho_Chi_Minh
  expect(screen.getByText("12:06 10/12/2026")).toBeVisible();

  // Latest activity hidden when same minute as receivedAt, shown when distinct
  expect(screen.getAllByText(/Trao đổi gần nhất/)).toHaveLength(1);
  expect(screen.getByText("10:30 10/12/2026")).toBeVisible();

  // Deadline shown only on ticket with publicDeadlineAt, no "deadlineUnavailable" text
  expect(screen.getAllByText(/Hạn phản hồi công khai/)).toHaveLength(1);
  expect(screen.getByText("12:00 11/12/2026")).toBeVisible();
  expect(screen.queryByText("Hiện chưa có hạn phản hồi riêng cho yêu cầu này.")).toBeNull();

  // Counts shown on filter chips when full list is loaded (nextCursor === null)
  expect(screen.getByRole("button", { name: /^Tất cả\s*2$/ })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  expect(screen.getByRole("button", { name: /^Mới\s*1$/ })).toHaveAttribute(
    "aria-pressed",
    "false",
  );
  expect(screen.getByRole("button", { name: /^Đang xử lý\s*1$/ })).toBeVisible();
  expect(screen.getByRole("button", { name: /^Đã xử lý\s*0$/ })).toBeVisible();
});

it("renders semantic navigation tabs and switches to the receipts card list without state filters", async () => {
  const ticketId = "1234abcd-5678-90ef-1234-567890abcdef";
  vi.stubGlobal("fetch", async (req: Request) => {
    const url = new URL(req.url);
    if (url.pathname.endsWith("/receipts")) {
      return Response.json({
        items: [
          {
            result: "RECORDED",
            requestKey: crypto.randomUUID(),
            ticketId,
            code: "HT261210REC001",
            receivedAt: "2026-12-10T05:06:00Z",
          },
        ],
        nextCursor: null,
      });
    }
    return Response.json({ items: [], nextCursor: null });
  });

  history.replaceState(null, "", "/account/support?view=receipts");
  renderWithProviders(<SupportList owner="learner" api={supportApi(null)} intake={true} />);

  const nav = screen.getByRole("navigation", { name: "Mục hỗ trợ" });
  expect(nav).toBeVisible();
  const ticketsTab = screen.getByRole("link", { name: "Yêu cầu hỗ trợ" });
  const receiptsTab = screen.getByRole("link", { name: "Biên nhận đã gửi" });
  expect(ticketsTab).toHaveAttribute("href", "/account/support");
  expect(ticketsTab).not.toHaveAttribute("aria-current");
  expect(receiptsTab).toHaveAttribute("href", "/account/support?view=receipts");
  expect(receiptsTab).toHaveAttribute("aria-current", "page");

  // Status filter is hidden on receipts tab
  expect(screen.queryByRole("group", { name: "Lọc theo trạng thái" })).toBeNull();

  // Receipt renders using the same clickable card pattern with short HT code (no raw UUID)
  const receiptLink = await screen.findByRole("link", { name: "Biên nhận #HT261210REC001" });
  expect(receiptLink.getAttribute("href")).toContain(`/account/support/${ticketId}?`);
  expect(screen.getByText("Đã ghi nhận")).toBeVisible();
  expect(screen.getByText("HT261210REC001")).not.toHaveAttribute("title");
  expect(screen.queryByText(ticketId)).toBeNull();
  expect(screen.getByText("12:06 10/12/2026")).toBeVisible();
});

it("starts a separate filtered timeline, pages that state, and clears a confirmed empty result", async () => {
  const [recent, older, oldest] = [
    "aaaa1111-0000-4000-8000-000000000001",
    "bbbb2222-0000-4000-8000-000000000002",
    "cccc3333-0000-4000-8000-000000000003",
  ];
  const calls: string[][] = [];
  const row = (ticketId: string, state: string) => ({
    ticketId,
    category: "OTHER",
    state,
    receivedAt: "2026-12-01T02:00:00Z",
    relatedTicketId: null,
    source: null,
  });
  vi.stubGlobal("fetch", async (req: Request) => {
    const url = new URL(req.url);
    expect(url.pathname).toBe("/api/v1/me/support/tickets");
    const state = url.searchParams.get("state") ?? "";
    const cursor = url.searchParams.get("cursor") ?? "";
    calls.push([state, cursor]);
    if (!state) return Response.json({ items: [row(recent, "NEW")], nextCursor: "all-next" });
    if (state === "IN_PROGRESS") return Response.json({ items: [], nextCursor: null });
    return Response.json({
      items: [row(cursor ? oldest : older, "RESOLVED")],
      nextCursor: cursor ? null : "resolved-next",
    });
  });

  const api = supportApi(null);
  history.replaceState(null, "", "/account/support");
  const page = renderWithProviders(<SupportList owner="learner" api={api} intake={true} />);

  // Active tab marked current
  expect(screen.getByRole("link", { name: "Yêu cầu hỗ trợ" })).toHaveAttribute(
    "aria-current",
    "page",
  );

  await screen.findByRole("link", { name: "Yêu cầu #aaaa1111" });
  async function filter(value: string) {
    fireEvent.click(
      screen.getByRole("button", { name: value === "RESOLVED" ? /^Đã xử lý/ : /^Đang xử lý/ }),
    );
    page.rerender(<SupportList owner="learner" api={api} intake={true} />);
  }

  await filter("RESOLVED");
  await screen.findByRole("link", { name: "Yêu cầu #bbbb2222" });
  expect(screen.queryByRole("link", { name: "Yêu cầu #aaaa1111" })).toBeNull();

  fireEvent.click(screen.getByRole("button", { name: /Xem thêm/i }));
  await screen.findByRole("link", { name: "Yêu cầu #cccc3333" });

  await filter("IN_PROGRESS");
  expect(await screen.findByText("Không có yêu cầu nào ở trạng thái này.")).toBeVisible();
  expect(screen.getByRole("link", { name: "Xóa bộ lọc" })).toHaveAttribute(
    "href",
    "/account/support",
  );
  expect(screen.queryByRole("link", { name: "Yêu cầu #bbbb2222" })).toBeNull();
  expect(calls).toEqual([
    ["", ""],
    ["RESOLVED", ""],
    ["RESOLVED", "resolved-next"],
    ["IN_PROGRESS", ""],
  ]);
});

it("shows EmptyState for empty tickets and error state with retry", async () => {
  let fail = true;
  vi.stubGlobal("fetch", async () => {
    if (fail) return Response.json({}, { status: 500 });
    return Response.json({ items: [], nextCursor: null });
  });

  renderWithProviders(<SupportList owner="learner" api={supportApi(null)} intake={false} />);

  expect(await screen.findByRole("alert")).toHaveTextContent("Không tải được danh sách");
  fail = false;
  fireEvent.click(screen.getByRole("button", { name: "Thử lại" }));

  expect(await screen.findByText("Bạn chưa gửi yêu cầu hỗ trợ nào.")).toBeVisible();
  expect(screen.queryByRole("link", { name: "Gửi yêu cầu" })).toBeNull();
});

it("UNI-3209: ghi lại URL danh sách hỗ trợ đã lọc theo trạng thái và tab biên nhận", async () => {
  window.sessionStorage.clear();
  vi.stubGlobal("fetch", async () => Response.json({ items: [], nextCursor: null }));
  history.replaceState(null, "", "/account/support?state=RESOLVED");

  const view = renderWithProviders(<SupportList owner="learner" api={supportApi(null)} intake={true} />);
  await screen.findByText("Không có yêu cầu nào ở trạng thái này.");
  expect(readListReturnUrl("/account/support")).toBe("/account/support?state=RESOLVED");

  history.replaceState(null, "", "/account/support?view=receipts");
  view.rerender(<SupportList owner="learner" api={supportApi(null)} intake={true} />);
  await waitFor(() => expect(readListReturnUrl("/account/support")).toBe("/account/support?view=receipts"));
});
