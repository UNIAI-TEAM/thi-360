import { afterEach, expect, it, vi } from "vitest";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import * as api from "@thi360/api-client";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import userEvent from "@testing-library/user-event";
import { renderWithProviders } from "@/test/render";
import { readRememberedListHref, rememberListUrl } from "@/lib/list-return";
import { Detail } from "./detail";
import { Queue } from "./queue";

const nav = vi.hoisted(() => ({ search: "", replace: vi.fn() }));
const sessionState = vi.hoisted(() => ({
  status: "ready" as const,
  session: { realm: "APP" as "APP" | "MASTER", id: "agent", permissions: ["SUPPORT.VIEW"] },
}));
vi.mock("next/navigation", () => ({
  usePathname: () => "/support",
  useSearchParams: () => new URLSearchParams(nav.search),
  useRouter: () => ({ replace: nav.replace }),
}));
vi.mock("@/features/session/session-provider", () => ({
  useSession: () => sessionState,
}));
afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
  nav.search = "";
  nav.replace.mockClear();
  sessionState.session.realm = "APP";
  sessionState.session.id = "agent";
  sessionState.session.permissions = ["SUPPORT.VIEW"];
  history.replaceState(null, "", "/");
});

it("switches status with counts from a paged filtered queue without carrying its old cursor", async () => {
  nav.search = "category=ORDER&state=NEW&cursor=old-page";
  vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
    items: [],
    total: 3,
    stateCounts: { all: 9, newTickets: 3, inProgress: 4, resolved: 2 },
  });
  renderWithProviders(<Queue />);
  const newTab = await screen.findByRole("radio", { name: /Mới/ });
  expect(newTab).toBeChecked();
  await waitFor(() => {
    expect(screen.getByRole("radio", { name: /Tất cả/ }).closest("label")).toHaveTextContent("9");
    expect(newTab.closest("label")).toHaveTextContent("3");
    expect(screen.getByRole("radio", { name: /Đang xử lý/ }).closest("label")).toHaveTextContent("4");
    expect(screen.getByRole("radio", { name: /Đã đóng/ }).closest("label")).toHaveTextContent("2");
  });

  fireEvent.click(screen.getByRole("radio", { name: /Đang xử lý/ }));
  expect(window.location.pathname + window.location.search).toBe(
    "/support?category=ORDER&state=IN_PROGRESS",
  );
  expect(readRememberedListHref("/support")).toBe("/support?category=ORDER&state=IN_PROGRESS");
});

it("applies search and unassigned filters immediately without an Apply button", async () => {
  nav.search = "state=NEW&cursor=old-page";
  vi.spyOn(api, "searchSupportQueue").mockResolvedValue({ items: [], total: 0 });
  renderWithProviders(<Queue />);

  expect(screen.queryByRole("button", { name: "Áp dụng" })).toBeNull();

  const searchInput = await screen.findByRole("searchbox", { name: "Tìm kiếm" });
  fireEvent.change(searchInput, { target: { value: "  Nguyễn Văn An  " } });
  fireEvent.submit(searchInput.closest("form")!);
  expect(window.location.pathname + window.location.search).toBe(
    "/support?q=Nguy%E1%BB%85n+V%C4%83n+An&state=NEW",
  );

  fireEvent.click(screen.getByRole("checkbox", { name: "Chưa giao" }));
  expect(window.location.pathname + window.location.search).toBe(
    "/support?q=Nguy%E1%BB%85n+V%C4%83n+An&state=NEW&unassigned=1",
  );
  expect(readRememberedListHref("/support")).toBe(
    "/support?q=Nguy%E1%BB%85n+V%C4%83n+An&state=NEW&unassigned=1",
  );
});

it("falls back to remembered /support URL in Detail when opened without query filters", async () => {
  const id = crypto.randomUUID();
  rememberListUrl("/support", "/support?state=IN_PROGRESS&category=ORDER");
  vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
    version: 1,
    ownerId: "owner-1",
    queueId: "queue-1",
    ticket: {
      ticketId: id,
      code: "HT261210MEM001",
      category: "ORDER",
      state: "IN_PROGRESS",
      receivedAt: "2026-12-10T01:00:00Z",
    },
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });

  renderWithProviders(<Detail id={id} />);
  const back = await screen.findByRole("link", { name: "Về hàng chờ" });
  expect(back).toHaveAttribute(
    "href",
    `/support?state=IN_PROGRESS&category=ORDER#ticket-${encodeURIComponent(id)}`,
  );
});

it.each([320, 1100])(
  "renders human-readable summary, sender, source, assignee and hides raw UUIDs at width %i",
  async (width) => {
    nav.search = "";
    vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
      new DOMRect(0, 0, width, 100),
    );
    const id = crypto.randomUUID();
    const studentId = crypto.randomUUID();
    const staffId = crypto.randomUUID();
    const nextId = crypto.randomUUID();

    vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
      total: 2,
      stateCounts: { all: 2, newTickets: 1, inProgress: 1, resolved: 0 },
      items: [
        {
          ticketId: id,
          code: "HT261210ABC123",
          accountId: studentId,
          ownerName: "Nguyễn Văn An",
          ownerUsername: "an.nv",
          ownerEmailMasked: "an***@gmail.com",
          state: "IN_PROGRESS",
          category: "ORDER",
          channel: "WEB",
          sourceKind: "ORDER",
          sourceLabel: "DH20261210-01",
          summary: "Đã chuyển khoản nhưng chưa thấy mở bài thi thử HSA",
          assignee: { realm: "MASTER", id: staffId },
          assigneeName: "Trần Thị Hỗ Trợ",
          assigneeUsername: "support.admin",
          receivedAt: "2026-12-10T05:00:00Z",
          lastActivityAt: "2026-12-10T05:30:00Z",
        },
        {
          ticketId: nextId,
          code: "HT261210DEF456",
          accountId: studentId,
          ownerName: "Lê Minh Bình",
          ownerEmailMasked: "le***@gmail.com",
          state: "NEW",
          category: "AI",
          channel: "ANDROID",
          summary: "Giải thích AI câu 12 chưa đúng đáp án",
          receivedAt: "2026-12-10T04:00:00Z",
        },
      ],
    });

    renderWithProviders(<Queue />);
    const link = await screen.findByRole("link", {
      name: "Đã chuyển khoản nhưng chưa thấy mở bài thi thử HSA",
    });
    const area = screen.getByRole(width === 320 ? "list" : "table", { name: "Hàng chờ hỗ trợ" });
    expect(area).toContainElement(link);

    const row = link.closest(width === 320 ? "li" : "tr")!;
    expect(row).toHaveTextContent("HT261210ABC123");
    expect(row).toHaveTextContent("Nguyễn Văn An");
    expect(row).toHaveTextContent("an.nv · an***@gmail.com");
    expect(row).toHaveTextContent("Đơn hàng");
    expect(row).toHaveTextContent("DH20261210-01");
    expect(row).toHaveTextContent("WEB");
    expect(row).toHaveTextContent("Trần Thị Hỗ Trợ");
    expect(row).toHaveTextContent("support.admin");
    expect(row).toHaveTextContent("Nền tảng");
    // Raw UUIDs must NOT be shown in visible row text.
    expect(row).not.toHaveTextContent(id);
    expect(row).not.toHaveTextContent(studentId);
    expect(row).not.toHaveTextContent(staffId);

    const second = within(area)
      .getByRole("link", { name: "Giải thích AI câu 12 chưa đúng đáp án" })
      .closest(width === 320 ? "li" : "tr")!;
    expect(second).toHaveTextContent("Lê Minh Bình");
    expect(second).toHaveTextContent("Chưa giao");
    expect(second).not.toHaveTextContent(nextId);
    expect(second).not.toHaveTextContent(studentId);

    if (width > 640) {
      expect(within(area).getByRole("columnheader", { name: "Phiếu" })).toBeVisible();
      expect(within(area).getByRole("columnheader", { name: "Người gửi" })).toBeVisible();
      expect(within(area).getByRole("columnheader", { name: "Trạng thái" })).toBeVisible();
      expect(within(area).getByRole("columnheader", { name: "Phụ trách" })).toBeVisible();
      expect(within(area).getByRole("columnheader", { name: "Cập nhật / hạn" })).toBeVisible();
    }
  },
);

it("shows overdue and due-soon deadline chips for open tickets and hides them for resolved tickets", async () => {
  vi.spyOn(Date, "now").mockReturnValue(Date.parse("2026-12-10T06:00:00Z"));
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
    new DOMRect(0, 0, 1100, 100),
  );
  vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
    total: 3,
    items: [
      {
        ticketId: "01a25e58-0001-7000-8000-000000000001",
        category: "ORDER",
        state: "IN_PROGRESS",
        summary: "Phiếu quá hạn phản hồi",
        ownerName: "Học viên A",
        receivedAt: "2026-12-09T02:00:00Z",
        lastActivityAt: "2026-12-10T05:55:00Z",
        responseDueAt: "2026-12-10T05:00:00Z",
      },
      {
        ticketId: "01a25e58-0002-7000-8000-000000000002",
        category: "ATTEMPT",
        state: "NEW",
        summary: "Phiếu sắp đến hạn phản hồi",
        ownerName: "Học viên B",
        receivedAt: "2026-12-10T03:00:00Z",
        lastActivityAt: "2026-12-10T05:50:00Z",
        responseDueAt: "2026-12-10T08:00:00Z",
      },
      {
        ticketId: "01a25e58-0003-7000-8000-000000000003",
        category: "OTHER",
        state: "RESOLVED",
        summary: "Phiếu đã đóng",
        ownerName: "Học viên C",
        receivedAt: "2026-12-08T02:00:00Z",
        lastActivityAt: "2026-12-09T02:00:00Z",
        responseDueAt: "2026-12-09T01:00:00Z",
      },
    ],
  });

  renderWithProviders(<Queue />);
  const overdueRow = (await screen.findByRole("link", { name: "Phiếu quá hạn phản hồi" })).closest(
    "tr",
  )!;
  expect(within(overdueRow).getByText("Quá hạn")).toHaveAttribute("data-tone", "danger");
  expect(overdueRow).toHaveTextContent("5 phút trước");

  const soonRow = screen.getByRole("link", { name: "Phiếu sắp đến hạn phản hồi" }).closest("tr")!;
  expect(within(soonRow).getByText("Sắp đến hạn")).toHaveAttribute("data-tone", "warning");

  const resolvedRow = screen.getByRole("link", { name: "Phiếu đã đóng" }).closest("tr")!;
  expect(within(resolvedRow).queryByText("Quá hạn")).toBeNull();
  expect(within(resolvedRow).queryByText("Sắp đến hạn")).toBeNull();
});

it.each([
  ["state=NEW&cursor=page2", "Mới cập nhật trước"],
  ["state=NEW&oldestFirst=1&cursor=page2", "Tiếp nhận cũ nhất trước"],
])(
  "clears the whole queue URL and preserves the current row focus on return: %s",
  async (search, order) => {
    nav.search = search;
    const id = "c480a389-e0b7-4dbe-9fdd-2c21b8892e15";
    history.replaceState(null, "", "/support?" + search + "#ticket-" + id);
    const read = vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
      items: [{ ticketId: id, category: "OTHER", summary: "Lỗi truy cập bài thi" }],
      total: 1,
    });
    const { client } = renderWithProviders(<Queue />);
    const row = await screen.findByRole("link", { name: "Lỗi truy cập bài thi" });
    expect(row).toHaveFocus();
    expect(row).toHaveAttribute("href", "/support/" + id + "?" + search);
    expect(screen.getByRole("status")).toHaveTextContent(order);
    expect(screen.getByRole("link", { name: "Xóa lọc" })).toHaveAttribute("href", "/support");

    const filter = screen.getByRole("searchbox", { name: "Tìm kiếm" });
    filter.focus();
    read.mockResolvedValue({
      items: [{ ticketId: id, category: "OTHER", state: "IN_PROGRESS", summary: "Lỗi truy cập bài thi" }],
      total: 1,
    });
    await act(async () => {
      await client.invalidateQueries({ queryKey: ["desk-queue"] });
    });
    expect(filter).toHaveFocus();
  },
);

it("keeps the listed tickets when one background read fails and drops them on lost access", async () => {
  nav.search = "";
  const id = crypto.randomUUID();
  const read = vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
    items: [{ ticketId: id, summary: "Yêu cầu kiểm tra tài khoản" }],
    total: 1,
  });
  const { client } = renderWithProviders(<Queue />);
  await screen.findByRole("link", { name: "Yêu cầu kiểm tra tài khoản" });
  read.mockRejectedValue(new api.DeskHttpError(500));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });
  expect(await screen.findByRole("alert")).toHaveTextContent("Không tải được dữ liệu.");
  expect(screen.getByRole("link", { name: "Yêu cầu kiểm tra tài khoản" })).toBeVisible();
  read.mockRejectedValue(new api.DeskHttpError(403));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });
  await waitFor(() =>
    expect(screen.queryByRole("link", { name: "Yêu cầu kiểm tra tài khoản" })).toBeNull(),
  );
});

it.each([
  ["", "Phiếu mới sẽ xuất hiện tại đây khi có yêu cầu hỗ trợ."],
  ["state=NEW", "Thử đổi trạng thái hoặc xóa bộ lọc để tìm lại."],
])("explains the empty queue for query %s", async (search, message) => {
  nav.search = search;
  vi.spyOn(api, "searchSupportQueue").mockResolvedValue({ items: [], total: 0 });
  renderWithProviders(<Queue />);
  const results = await screen.findByRole("region", { name: "Danh sách phiếu" });
  expect(await within(results).findByText(message)).toBeVisible();
});

it("shows short code, student and assignee names in Detail without raw UUIDs and copies short code", async () => {
  const id = "05d69396-9182-43ce-bb90-815947b821b1";
  const ownerId = "3bfe2b17-c13a-45c8-aa65-86a966975d3e";
  const staffId = "8b0d3c1e-5f2a-4c7d-9e1b-2a3c4d5e6f70";
  const shortCode = "HT261210XYZ999";
  const writeText = vi.fn().mockResolvedValue(undefined);
  Object.defineProperty(navigator, "clipboard", {
    configurable: true,
    value: { writeText },
  });

  vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
    version: 2,
    queueId: "queue-1",
    queueNameVi: "Tiếp nhận chung",
    queueNameEn: "General intake",
    ownerId,
    ownerName: "Nguyễn Văn An",
    ownerUsername: "an.nv",
    ownerEmailMasked: "an***@gmail.com",
    assignee: { realm: "APP", id: staffId, displayName: "Trần Thị Hỗ Trợ", username: "support01" },
    summary: "Đã thanh toán nhưng chưa mở bài thi",
    channel: "WEB",
    ticket: {
      ticketId: id,
      code: shortCode,
      category: "ORDER",
      state: "IN_PROGRESS",
      receivedAt: "2026-12-10T05:00:00Z",
    },
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });

  renderWithProviders(<Detail id={id} />);
  expect(
    await screen.findByRole("heading", { level: 1, name: "Đã thanh toán nhưng chưa mở bài thi" }),
  ).toBeVisible();
  expect(screen.getByText("Nguyễn Văn An (an.nv · an***@gmail.com)")).toBeVisible();
  expect(screen.getByText("Trần Thị Hỗ Trợ")).toBeVisible();
  expect(screen.getByText("support01")).toBeVisible();
  expect(screen.getByText("Tiếp nhận chung")).toBeVisible();
  expect(screen.getAllByText(shortCode).length).toBeGreaterThanOrEqual(1);

  // Raw UUIDs must NOT appear anywhere in visible text
  expect(document.body).not.toHaveTextContent(id);
  expect(document.body).not.toHaveTextContent(ownerId);
  expect(document.body).not.toHaveTextContent(staffId);

  fireEvent.click(screen.getAllByRole("button", { name: "Sao chép Mã phiếu" })[0]!);
  await waitFor(() => expect(writeText).toHaveBeenCalledWith(shortCode));
});

it("shows primary action and More menu items strictly according to ticket state and available options", async () => {
  const id = "05d69396-9182-43ce-bb90-815947b821b1";
  const incId = "05d69396-9182-43ce-bb90-815947b82222";
  const otherQueueId = "05d69396-9182-43ce-bb90-815947b82333";
  sessionState.session.permissions = ["SUPPORT.VIEW", "SUPPORT.MODIFY"];
  const user = userEvent.setup();

  const getTicket = vi.spyOn(api, "getSupportDeskTicket").mockResolvedValue({
    version: 1,
    queueId: "queue-1",
    queueNameVi: "Tiếp nhận chung",
    queueNameEn: "General intake",
    ownerId: "owner-1",
    ownerName: "Nguyễn Văn An",
    summary: "Cần hỗ trợ thanh toán",
    channel: "WEB",
    ticket: {
      ticketId: id,
      code: "HT261210NEW001",
      category: "ORDER",
      state: "NEW",
      receivedAt: "2026-12-10T05:00:00Z",
    },
  });
  vi.spyOn(api, "listSupportDeskMessages").mockResolvedValue({
    publicMessages: [],
    internalNotes: [],
    nextCursor: undefined,
  });
  vi.spyOn(api, "getSupportTicketHistory").mockResolvedValue({ items: [] });
  vi.spyOn(api, "listSupportTicketAssignees").mockResolvedValue([
    {
      realm: "APP",
      id: "agent",
      displayName: "Nhân viên Hiện Tại",
      username: "agent",
      emailMasked: "ag***@example.com",
      platformAdmin: false,
    },
  ]);
  vi.spyOn(api, "listSupportTransferQueues").mockResolvedValue([
    {
      queueId: otherQueueId,
      defaultIntake: false,
      nameVi: "Hỗ trợ thanh toán",
      nameEn: "Payment support",
    },
  ]);
  vi.spyOn(api, "listSupportIncidents").mockResolvedValue({
    items: [{ incidentId: incId, code: "SC261210INC001", title: "Gián đoạn VNPAY" }],
    total: 1,
  });

  const view = renderWithProviders(<Detail id={id} />);

  // NEW + unassigned: primary is "Nhận xử lý", "Đóng phiếu" is hidden
  expect(await screen.findByRole("button", { name: "Nhận xử lý" })).toBeVisible();
  expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull();
  expect(screen.getByRole("button", { name: "Giao cho nhân viên" })).toBeVisible();

  // Open More menu: "Liên kết sự cố" & "Chuyển nhóm" visible; "Gỡ liên kết sự cố" hidden
  await user.click(screen.getByRole("button", { name: "Thêm" }));
  expect(await screen.findByRole("menuitem", { name: "Liên kết sự cố" })).toBeVisible();
  expect(screen.getByRole("menuitem", { name: "Chuyển nhóm" })).toBeVisible();
  expect(screen.queryByRole("menuitem", { name: "Gỡ liên kết sự cố" })).toBeNull();
  await user.keyboard("{Escape}");

  // Now switch to IN_PROGRESS + assigned + linked incident
  getTicket.mockResolvedValue({
    version: 3,
    queueId: "queue-1",
    queueNameVi: "Tiếp nhận chung",
    queueNameEn: "General intake",
    ownerId: "owner-1",
    ownerName: "Nguyễn Văn An",
    assignee: { realm: "APP", id: "agent", displayName: "Nhân viên Hiện Tại", username: "agent" },
    incident: { incidentId: incId, code: "SC261210INC001", title: "Gián đoạn VNPAY" },
    summary: "Cần hỗ trợ thanh toán",
    channel: "WEB",
    ticket: {
      ticketId: id,
      code: "HT261210NEW001",
      category: "ORDER",
      state: "IN_PROGRESS",
      receivedAt: "2026-12-10T05:00:00Z",
    },
  });
  await act(async () => {
    await view.client.invalidateQueries({ queryKey: ["desk-ticket"] });
  });

  // IN_PROGRESS + assigned: primary is "Đóng phiếu", "Nhận xử lý" is hidden
  expect(await screen.findByRole("button", { name: "Đóng phiếu" })).toBeVisible();
  expect(screen.queryByRole("button", { name: "Nhận xử lý" })).toBeNull();

  // More menu now hides "Liên kết sự cố" and shows "Gỡ liên kết sự cố"
  await user.click(screen.getByRole("button", { name: "Thêm" }));
  expect(await screen.findByRole("menuitem", { name: "Gỡ liên kết sự cố" })).toBeVisible();
  expect(screen.queryByRole("menuitem", { name: "Liên kết sự cố" })).toBeNull();

  // Clicking "Gỡ liên kết sự cố" pre-selects the linked incident (no manual UUID typing!)
  await user.click(screen.getByRole("menuitem", { name: "Gỡ liên kết sự cố" }));
  const dialog = await screen.findByRole("dialog");
  expect(dialog).toHaveTextContent("SC261210INC001");
  expect(dialog).toHaveTextContent("Gián đoạn VNPAY");
  expect(dialog).not.toHaveTextContent(incId);
  await user.click(within(dialog).getByRole("button", { name: "Hủy" }));

  // Switch to RESOLVED: all write actions and inline composers disappear
  getTicket.mockResolvedValue({
    version: 4,
    queueId: "queue-1",
    ownerId: "owner-1",
    ownerName: "Nguyễn Văn An",
    summary: "Cần hỗ trợ thanh toán",
    ticket: {
      ticketId: id,
      code: "HT261210NEW001",
      category: "ORDER",
      state: "RESOLVED",
      receivedAt: "2026-12-10T05:00:00Z",
    },
  });
  await act(async () => {
    await view.client.invalidateQueries({ queryKey: ["desk-ticket"] });
  });
  await waitFor(() => expect(screen.queryByRole("button", { name: "Đóng phiếu" })).toBeNull());
  expect(screen.queryByRole("button", { name: "Giao cho nhân viên" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Thêm" })).toBeNull();
  expect(screen.getByText("Phiếu đã đóng và không thể gửi thêm phản hồi.")).toBeVisible();
});

it("AC-1 & AC-4: Queue dùng 60s khi hub healthy + refetch theo tín hiệu, 4s khi unhealthy; 403 ẩn bảng/bộ đếm tại chỗ; 400 cursor bỏ cursor gọi trang 1 một lần rồi dừng nếu tiếp tục lỗi", async () => {
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockReturnValue(
    new DOMRect(0, 0, 1100, 100),
  );
  const hub = createControllableRealtimeHub("healthy");
  nav.search = "state=NEW&cursor=expired-cursor";

  const makeItem = (code: string, summary: string) => ({
    ticketId: "01a25ed2-0001-7000-8000-000000000777",
    code,
    accountId: "owner-1",
    ownerName: "Minh An",
    category: "ORDER" as const,
    state: "NEW" as const,
    receivedAt: "2026-12-14T05:00:00Z",
    summary,
    queueNameVi: "Tiếp nhận chung",
    queueNameEn: "General intake",
    version: 1,
  });

  const searchSpy = vi.spyOn(api, "searchSupportQueue").mockResolvedValue({
    total: 5,
    items: [makeItem("HT261214Q01", "Phiếu ban đầu")],
  });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <Queue />
    </RealtimeProvider>,
  );

  expect(await screen.findByText("HT261214Q01")).toBeVisible();
  expect(hub.listenerCount("desk.tickets")).toBe(1);

  const query = client
    .getQueryCache()
    .findAll({ queryKey: ["desk-queue"] })
    .find((q) => q.observers.length > 0);
  expect(query?.observers[0]?.options.refetchInterval).toBe(60_000);

  // Tín hiệu SSE cập nhật hàng chờ
  searchSpy.mockResolvedValue({
    total: 6,
    items: [makeItem("HT261214Q02", "Phiếu mới qua SSE")],
  });
  act(() => {
    hub.emit("desk.tickets");
  });
  expect(await screen.findByText("HT261214Q02")).toBeVisible();

  // Mất kênh chuyển về 4s
  act(() => {
    hub.setHealth("unhealthy");
  });
  await waitFor(() => {
    expect(query?.observers[0]?.options.refetchInterval).toBe(4_000);
  });
  act(() => {
    hub.setHealth("healthy");
  });

  // 403 trên danh sách: giữ khung & SupportNavTabs, ẩn bảng và dòng cũ tại chỗ
  searchSpy.mockRejectedValueOnce(new api.DeskHttpError(403));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });
  await waitFor(() => expect(screen.queryByText("HT261214Q02")).toBeNull());
  expect(screen.getByRole("navigation", { name: "Điều hướng khu vực hỗ trợ" })).toBeVisible();

  // Phục hồi 200 trước khi thử 400 cursor
  searchSpy.mockResolvedValue({
    total: 2,
    items: [makeItem("HT261214Q03", "Phiếu trang 2")],
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });
  await waitFor(() => expect(screen.getByText("HT261214Q03")).toBeVisible());

  // 400 cursor: bỏ cursor, giữ bộ lọc state=NEW, thử tải trang 1 đúng một lần; nếu trang 1 cũng lỗi thì dừng và không lặp.
  const callsBefore400 = searchSpy.mock.calls.length;
  searchSpy.mockRejectedValue(new api.DeskHttpError(400));
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });

  expect(await screen.findByRole("button", { name: "Tải lại trang đầu" })).toBeVisible();
  expect(screen.queryByText("HT261214Q03")).toBeNull();
  expect(window.location.search).toContain("state=NEW");
  expect(window.location.search).not.toContain("cursor=");
  const callsAfter = searchSpy.mock.calls.length;
  expect(callsAfter - callsBefore400).toBeLessThanOrEqual(2);
});

it("R1-2 (red-first): Filter A bị 403 rồi chuyển sang Filter B đang tải không làm lộ dữ liệu cũ của Filter A qua placeholderData", async () => {
  nav.search = "state=NEW";
  const pendingFilterB = Promise.withResolvers<Awaited<ReturnType<typeof api.searchSupportQueue>>>();
  const searchSpy = vi.spyOn(api, "searchSupportQueue").mockImplementation(async (_client, query) => {
    if (query?.state === "IN_PROGRESS") {
      return pendingFilterB.promise;
    }
    return {
      total: 1,
      items: [
        {
          ticketId: "05d69396-9182-43ce-bb90-815947b89901",
          code: "HT261215SECRET-A",
          ownerName: "Học viên Mật A",
          category: "ORDER" as const,
          state: "NEW" as const,
          receivedAt: "2026-12-15T01:00:00Z",
          summary: "Phiếu bí mật bộ lọc A",
          queueNameVi: "Tiếp nhận chung",
          queueNameEn: "General intake",
          version: 1,
        },
      ],
    };
  });

  const { client, rerender } = renderWithProviders(<Queue />);
  expect(await screen.findByText("HT261215SECRET-A")).toBeVisible();

  searchSpy.mockImplementation(async (_client, query) => {
    if (query?.state === "IN_PROGRESS") {
      return pendingFilterB.promise;
    }
    throw new api.DeskHttpError(403);
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });
  await waitFor(() => expect(screen.queryByText("HT261215SECRET-A")).toBeNull());

  nav.search = "state=IN_PROGRESS";
  rerender(<Queue />);
  await waitFor(() =>
    expect(searchSpy).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ state: "IN_PROGRESS" })),
  );

  expect(screen.queryByText("HT261215SECRET-A")).toBeNull();
  expect(screen.queryByText("Phiếu bí mật bộ lọc A")).toBeNull();

  await act(async () => {
    pendingFilterB.resolve({ total: 0, items: [] });
  });
});

it("R1-12: đang hồi phục 400 cursor về trang 1 mà trang 1 trả 403 thì hiện thẻ từ chối quyền thay vì lỗi phân trang", async () => {
  nav.search = "state=NEW&cursor=expired-cursor";
  const searchSpy = vi.spyOn(api, "searchSupportQueue").mockImplementation(async (_client, query) => {
    if (query?.cursor) {
      throw new api.DeskHttpError(400);
    }
    throw new api.DeskHttpError(403);
  });

  renderWithProviders(<Queue />);

  await waitFor(() =>
    expect(searchSpy).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ state: "NEW" })),
  );
  expect(await screen.findByText("Không có quyền xem hàng chờ hỗ trợ")).toBeVisible();
  expect(screen.queryByRole("button", { name: "Tải lại trang đầu" })).toBeNull();
});

it("R2-2 (red-first): Page 1 (200) -> Page 2 (200) -> Page 2 (403) -> quay lại Page 1 (503) vẫn giữ ẩn và 400 cursor không khóa cổng", async () => {
  nav.search = "state=NEW";
  let page1Mode: "200" | "503" = "200";
  let page2Mode: "200" | "403" = "200";
  const searchSpy = vi.spyOn(api, "searchSupportQueue").mockImplementation(async (_client, query) => {
    if (query?.cursor === "c2") {
      if (page2Mode === "403") throw new api.DeskHttpError(403);
      return {
        total: 2,
        items: [
          {
            ticketId: "05d69396-9182-43ce-bb90-815947b89922",
            code: "HT261215PAGE2",
            ownerName: "Học viên Trang 2",
            category: "ORDER" as const,
            state: "NEW" as const,
            receivedAt: "2026-12-15T01:05:00Z",
            summary: "Phiếu trang 2",
            queueNameVi: "Tiếp nhận chung",
            queueNameEn: "General intake",
            version: 1,
          },
        ],
      };
    }
    if (page1Mode === "503") throw new api.DeskHttpError(503);
    return {
      total: 2,
      nextCursor: "c2",
      items: [
        {
          ticketId: "05d69396-9182-43ce-bb90-815947b89921",
          code: "HT261215PAGE1-SECRET",
          ownerName: "Học viên Trang 1",
          category: "ORDER" as const,
          state: "NEW" as const,
          receivedAt: "2026-12-15T01:00:00Z",
          summary: "Phiếu bí mật trang 1",
          queueNameVi: "Tiếp nhận chung",
          queueNameEn: "General intake",
          version: 1,
        },
      ],
    };
  });

  const { client, rerender } = renderWithProviders(<Queue />);
  expect(await screen.findByText("HT261215PAGE1-SECRET")).toBeVisible();

  const nextLink = screen.getByRole("link", { name: "Trang sau" });
  const nextHref = nextLink.getAttribute("href");
  expect(nextHref).toBeTruthy();
  nav.search = new URL(nextHref!, "http://localhost").search.slice(1);
  rerender(<Queue />);
  expect(await screen.findByText("HT261215PAGE2")).toBeVisible();

  page2Mode = "403";
  await act(async () => {
    await client.refetchQueries({ queryKey: ["desk-queue"] });
  });
  await waitFor(() => expect(screen.queryByText("HT261215PAGE2")).toBeNull());
  expect(await screen.findByText("Không có quyền xem hàng chờ hỗ trợ")).toBeVisible();

  page1Mode = "503";
  nav.search = "state=NEW";
  rerender(<Queue />);
  await waitFor(() =>
    expect(searchSpy).toHaveBeenCalledWith(expect.anything(), expect.objectContaining({ state: "NEW" })),
  );
  await act(async () => {
    await new Promise((r) => setTimeout(r, 15));
  });
  expect(screen.queryByText("HT261215PAGE1-SECRET")).toBeNull();
  expect(screen.getByText("Không có quyền xem hàng chờ hỗ trợ")).toBeVisible();
});

it("R2-2: các trang cùng bộ lọc không đè dữ liệu của nhau và 400 do cursor hết hạn không khóa cổng", async () => {
  nav.search = "state=NEW";
  let page1Fail503 = false;
  vi.spyOn(api, "searchSupportQueue").mockImplementation(async (_client, query) => {
    if (query?.cursor === "expired") {
      throw new api.DeskHttpError(400);
    }
    if (query?.cursor === "c2") {
      return {
        total: 2,
        items: [
          {
            ticketId: "05d69396-9182-43ce-bb90-815947b89932",
            code: "HT261215P2-OWN",
            ownerName: "Học viên P2",
            category: "ORDER" as const,
            state: "NEW" as const,
            receivedAt: "2026-12-15T01:05:00Z",
            summary: "Dữ liệu trang 2",
            queueNameVi: "Tiếp nhận chung",
            queueNameEn: "General intake",
            version: 1,
          },
        ],
      };
    }
    if (page1Fail503) throw new api.DeskHttpError(503);
    return {
      total: 2,
      nextCursor: "c2",
      items: [
        {
          ticketId: "05d69396-9182-43ce-bb90-815947b89931",
          code: "HT261215P1-OWN",
          ownerName: "Học viên P1",
          category: "ORDER" as const,
          state: "NEW" as const,
          receivedAt: "2026-12-15T01:00:00Z",
          summary: "Dữ liệu trang 1",
          queueNameVi: "Tiếp nhận chung",
          queueNameEn: "General intake",
          version: 1,
        },
      ],
    };
  });

  const { gatedStore, rerender } = renderWithProviders(<Queue />);
  expect(await screen.findByText("HT261215P1-OWN")).toBeVisible();

  nav.search = "state=NEW&cursor=c2";
  rerender(<Queue />);
  expect(await screen.findByText("HT261215P2-OWN")).toBeVisible();

  // Quay lại trang 1 khi 503 vẫn giữ đúng dữ liệu trang 1 (không bị trang 2 đè).
  page1Fail503 = true;
  nav.search = "state=NEW";
  rerender(<Queue />);
  await act(async () => {
    await new Promise((r) => setTimeout(r, 15));
  });
  expect(screen.getByText("HT261215P1-OWN")).toBeVisible();
  expect(screen.queryByText("HT261215P2-OWN")).toBeNull();

  // 400 do cursor hết hạn không khóa cổng list-tickets cho state=NEW.
  page1Fail503 = false;
  nav.search = "state=NEW&cursor=expired";
  rerender(<Queue />);
  await waitFor(() => expect(window.location.search).not.toContain("cursor="));
  expect(gatedStore.isGateDenied({ gate: "list-tickets", resource: "state=NEW" })).toBe(false);
  expect(await screen.findByText("HT261215P1-OWN")).toBeVisible();
});
