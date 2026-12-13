import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ComponentProps } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import {
  loadMyNotifications,
  loadUnreadNotificationCount,
  markAllNotificationsRead,
  UNREAD_COUNT_POLL_INTERVAL_MS,
  type AnnouncementNotificationView,
  type PageResponseStudentNotificationView,
  type StudentNotificationView,
} from "./api";
import { buildAnnouncementLinkHref, formatUnreadBadgeCount } from "./format";
import { NotificationBell } from "./notification-bell";

const mockLinkNavigate = vi.fn<(href: string) => void>();

vi.mock("next/link", () => ({
  default: ({ href, onClick, children, ...rest }: ComponentProps<"a"> & { href: string }) => (
    <a
      href={href}
      {...rest}
      onClick={(event) => {
        onClick?.(event);
        if (!event.defaultPrevented) {
          mockLinkNavigate(href);
        }
        event.preventDefault();
      }}
    >
      {children}
    </a>
  ),
}));

function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, "visibilityState", {
    configurable: true,
    value: state,
  });
  document.dispatchEvent(new Event("visibilitychange"));
}

function getFooterCloseButton(dialog: HTMLElement, label: string): HTMLElement {
  const buttons = within(dialog).getAllByRole("button", { name: label });
  const footerButton = buttons.find((button) => button.textContent?.trim() === label);
  expect(footerButton).toBeDefined();
  return footerButton!;
}

const SAMPLE_ITEMS: StudentNotificationView[] = [
  {
    id: "n-3",
    kind: "ESSAY_REGRADED",
    attemptId: "att-333",
    payload: { examName: "Đề Văn SPT", before: "6", after: "4", scaleMax: "10", isAppeal: true },
    createdAt: "2026-12-12T08:00:00Z",
    readAt: null,
  },
  {
    id: "n-2",
    kind: "APPEAL_APPROVED",
    attemptId: "att-222",
    payload: { examName: "Đề Văn 2", itemNumbers: [41] },
    createdAt: "2026-12-12T07:00:00Z",
    readAt: null,
  },
  {
    id: "n-1",
    kind: "ESSAY_GRADED",
    attemptId: "att-111",
    payload: { examName: "Đề Văn 1", score: "8.5", scaleMax: "10" },
    createdAt: "2026-12-12T06:00:00Z",
    readAt: null,
  },
];

function makePage(
  items: StudentNotificationView[],
  page = 0,
  totalPages = 1,
  totalItems = items.length,
): PageResponseStudentNotificationView {
  return { items, page, size: 20, totalItems, totalPages };
}

describe("NotificationBell (AC-5, ĐT 36, 38)", () => {
  afterEach(() => {
    setVisibility("visible");
    vi.useRealTimers();
    mockLinkNavigate.mockReset();
    vi.restoreAllMocks();
  });

  it("formatUnreadBadgeCount: 0 -> null, 3 -> '3', 99 -> '99', 100 -> '99+'", () => {
    expect(formatUnreadBadgeCount(0)).toBeNull();
    expect(formatUnreadBadgeCount(3)).toBe("3");
    expect(formatUnreadBadgeCount(99)).toBe("99");
    expect(formatUnreadBadgeCount(100)).toBe("99+");
  });

  it("3 chưa đọc -> chuông hiện '3', bấm một mục -> gọi markRead, giảm còn '2', mở đúng trang kết quả; Đánh dấu tất cả -> 0", async () => {
    const user = userEvent.setup();
    const markRead = vi.fn<(id: string) => Promise<void>>().mockResolvedValue(undefined);
    const markAllRead = vi.fn<() => Promise<void>>().mockResolvedValue(undefined);

    renderWithProviders(
      <NotificationBell
        userId="u-1"
        loadUnreadCount={async () => ({ count: 3 })}
        loadNotifications={async () => makePage(SAMPLE_ITEMS)}
        markRead={markRead}
        markAllRead={markAllRead}
      />,
    );

    const badge = await screen.findByTestId("notification-unread-badge");
    expect(badge).toHaveTextContent("3");

    await user.click(screen.getByRole("button", { name: "Thông báo (3 chưa đọc)" }));

    const firstItem = await screen.findByRole("menuitem", { name: /Đã có kết quả phúc khảo/ });
    expect(firstItem).toHaveAttribute("href", "/attempts/att-333/result");
    expect(firstItem).toHaveTextContent("Bài Đề Văn SPT: 6 → 4.");
    expect(screen.getByText(/Bài Đề Văn 1 đã có điểm: 8,5\/10/)).toBeInTheDocument();

    await user.click(firstItem);

    expect(markRead).toHaveBeenCalledWith("n-3");
    expect(mockLinkNavigate).toHaveBeenCalledWith("/attempts/att-333/result");
    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    const markAllItem = await screen.findByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" });
    await user.click(markAllItem);

    expect(markAllRead).toHaveBeenCalledTimes(1);
    await waitFor(() => {
      expect(screen.queryByTestId("notification-unread-badge")).not.toBeInTheDocument();
    });
  });

  it("100 chưa đọc -> chuông hiện '99+' và hỗ trợ Xem thêm phân trang 20 mục", async () => {
    const user = userEvent.setup();
    const loadNotifications = vi
      .fn<(page: number, size: number) => Promise<PageResponseStudentNotificationView>>()
      .mockResolvedValueOnce(makePage([SAMPLE_ITEMS[0]!], 0, 2, 21))
      .mockResolvedValueOnce(
        makePage(
          [
            {
              id: "n-page2",
              kind: "APPEAL_REJECTED",
              attemptId: "att-444",
              payload: { examName: "Đề trang 2", rejectReason: "Chấm đã đúng đáp án" },
              createdAt: "2026-12-11T08:00:00Z",
              readAt: "2026-12-11T09:00:00Z",
            },
          ],
          1,
          2,
          21,
        ),
      );

    renderWithProviders(
      <NotificationBell
        userId="u-100"
        loadUnreadCount={async () => ({ count: 100 })}
        loadNotifications={loadNotifications}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("99+");

    await user.click(screen.getByRole("button", { name: "Thông báo (99+ chưa đọc)" }));
    expect(await screen.findByText(/Bài Đề Văn SPT: 6 → 4/)).toBeInTheDocument();

    const loadMoreBtn = screen.getByRole("menuitem", { name: "Xem thêm" });
    await user.click(loadMoreBtn);

    expect(loadNotifications).toHaveBeenNthCalledWith(1, 0, 20);
    expect(loadNotifications).toHaveBeenNthCalledWith(2, 1, 20);
    expect(
      await screen.findByText("Phúc khảo bài Đề trang 2 không được chấp nhận: Chấm đã đúng đáp án"),
    ).toBeInTheDocument();
  });

  it("đủ 4 trạng thái: đang tải, rỗng, lỗi có Thử lại, có dữ liệu", async () => {
    const user = userEvent.setup();

    // 1. Đang tải
    const loadingView = renderWithProviders(
      <NotificationBell
        userId="u-loading"
        loadUnreadCount={async () => ({ count: 0 })}
        loadNotifications={() => new Promise(() => {})}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Thông báo" }));
    expect(await screen.findByRole("status", { name: "Đang tải thông báo" })).toHaveAttribute(
      "aria-busy",
      "true",
    );
    loadingView.unmount();

    // 2. Rỗng
    const emptyView = renderWithProviders(
      <NotificationBell
        userId="u-empty"
        loadUnreadCount={async () => ({ count: 0 })}
        loadNotifications={async () => makePage([])}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Thông báo" }));
    expect(await screen.findByText("Chưa có thông báo nào")).toBeInTheDocument();
    emptyView.unmount();

    // 3. Lỗi có Thử lại -> phục hồi sang có dữ liệu
    const flakyLoader = vi
      .fn<(page: number, size: number) => Promise<PageResponseStudentNotificationView>>()
      .mockRejectedValueOnce(new Error("network"))
      .mockResolvedValueOnce(makePage([SAMPLE_ITEMS[2]!]));

    renderWithProviders(
      <NotificationBell
        userId="u-err"
        loadUnreadCount={async () => ({ count: 1 })}
        loadNotifications={flakyLoader}
      />,
    );
    await screen.findByTestId("notification-unread-badge");
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Không tải được thông báo");

    await user.click(screen.getByRole("menuitem", { name: "Thử lại" }));
    expect(await screen.findByText(/Bài Đề Văn 1 đã có điểm: 8,5\/10/)).toBeInTheDocument();
  });

  it("điều khiển hoàn toàn bằng bàn phím (Enter và mũi tên): Đánh dấu tất cả đã đọc, Xem thêm và Thử lại", async () => {
    const user = userEvent.setup();
    const markAllRead = vi.fn<() => Promise<void>>().mockResolvedValue(undefined);
    const loadNotifications = vi
      .fn<(page: number, size: number) => Promise<PageResponseStudentNotificationView>>()
      .mockResolvedValueOnce(makePage([SAMPLE_ITEMS[0]!], 0, 2, 21))
      .mockResolvedValueOnce(
        makePage(
          [
            {
              id: "n-kb-page2",
              kind: "ESSAY_GRADED",
              attemptId: "att-555",
              payload: { examName: "Đề trang 2 bàn phím", score: "9", scaleMax: "10" },
              createdAt: "2026-12-11T08:00:00Z",
              readAt: null,
            },
          ],
          1,
          2,
          21,
        ),
      );

    const view = renderWithProviders(
      <NotificationBell
        userId="u-kb"
        loadUnreadCount={async () => ({ count: 2 })}
        loadNotifications={loadNotifications}
        markAllRead={markAllRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");

    const trigger = screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" });
    trigger.focus();
    await user.keyboard("{Enter}");

    const markAllItem = await screen.findByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" });
    const loadMoreItem = await screen.findByRole("menuitem", { name: "Xem thêm" });

    for (let step = 0; step < 5 && document.activeElement !== loadMoreItem; step += 1) {
      await user.keyboard("{ArrowDown}");
    }
    expect(loadMoreItem).toHaveFocus();
    await user.keyboard("{Enter}");

    expect(
      await screen.findByText(/Bài Đề trang 2 bàn phím đã có điểm: 9\/10/),
    ).toBeInTheDocument();
    expect(screen.getByRole("menu")).toBeInTheDocument();

    for (let step = 0; step < 6 && document.activeElement !== markAllItem; step += 1) {
      await user.keyboard("{ArrowUp}");
    }
    expect(markAllItem).toHaveFocus();
    await user.keyboard("{Enter}");

    expect(markAllRead).toHaveBeenCalledTimes(1);
    await waitFor(() => {
      expect(screen.queryByTestId("notification-unread-badge")).not.toBeInTheDocument();
    });

    const firstNotification = screen.getByRole("menuitem", { name: /Đã có kết quả phúc khảo/ });
    for (let step = 0; step < 4 && document.activeElement !== firstNotification; step += 1) {
      await user.keyboard("{ArrowDown}");
    }
    expect(firstNotification).toHaveFocus();
    await user.keyboard("{Enter}");
    expect(mockLinkNavigate).toHaveBeenCalledWith("/attempts/att-333/result");
    view.unmount();

    const retryLoader = vi
      .fn<(page: number, size: number) => Promise<PageResponseStudentNotificationView>>()
      .mockRejectedValueOnce(new Error("offline"))
      .mockResolvedValueOnce(makePage([SAMPLE_ITEMS[2]!]));

    renderWithProviders(
      <NotificationBell
        userId="u-kb-err"
        loadUnreadCount={async () => ({ count: 0 })}
        loadNotifications={retryLoader}
      />,
    );

    const retryTrigger = screen.getByRole("button", { name: "Thông báo" });
    retryTrigger.focus();
    await user.keyboard("{Enter}");

    const retryItem = await screen.findByRole("menuitem", { name: "Thử lại" });
    if (document.activeElement !== retryItem) {
      await user.keyboard("{ArrowDown}");
    }
    expect(retryItem).toHaveFocus();
    await user.keyboard("{Enter}");

    expect(await screen.findByText(/Bài Đề Văn 1 đã có điểm: 8,5\/10/)).toBeInTheDocument();
  });

  it("hỏi lại số chưa đọc mỗi 60s khi tab hiện, dừng khi tab ẩn và gọi ngay khi hiện lại", async () => {
    vi.useFakeTimers();
    const loadUnreadCount = vi
      .fn<() => Promise<{ count: number }>>()
      .mockResolvedValueOnce({ count: 1 })
      .mockResolvedValueOnce({ count: 2 })
      .mockResolvedValueOnce({ count: 3 });

    const view = renderWithProviders(
      <NotificationBell userId="u-poll" loadUnreadCount={loadUnreadCount} />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadUnreadCount).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await act(async () => {
      await vi.advanceTimersByTimeAsync(UNREAD_COUNT_POLL_INTERVAL_MS);
    });
    expect(loadUnreadCount).toHaveBeenCalledTimes(2);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");

    // Ẩn tab -> không gọi trong 5 phút
    await act(async () => {
      setVisibility("hidden");
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(5 * UNREAD_COUNT_POLL_INTERVAL_MS);
    });
    expect(loadUnreadCount).toHaveBeenCalledTimes(2);

    // Hiện lại tab -> gọi ngay
    await act(async () => {
      setVisibility("visible");
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadUnreadCount).toHaveBeenCalledTimes(3);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("3");
    view.unmount();
  });

  it("tiếng Anh: mọi chữ chuông và danh sách lấy từ en.json, không lẫn tiếng Việt", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <NotificationBell
        userId="u-en"
        loadUnreadCount={async () => ({ count: 1 })}
        loadNotifications={async () => makePage([SAMPLE_ITEMS[0]!])}
      />,
      { locale: "en", messages: enMessages },
    );

    await screen.findByTestId("notification-unread-badge");
    await user.click(screen.getByRole("button", { name: "Notifications (1 unread)" }));
    expect(await screen.findByText("Mark all as read")).toBeInTheDocument();
    expect(screen.getByText("Appeal result ready")).toBeInTheDocument();
  });

  it("AC-1 (ĐT 30, D-13): mọi lời gọi chuông gửi supports=ANNOUNCEMENT; hằng poll 60.000 và hook dùng mặc định", async () => {
    expect(UNREAD_COUNT_POLL_INTERVAL_MS).toBe(60_000);

    const fixtureListResponse = {
      items: [
        {
          id: "00000000-0000-4000-8000-000000000001",
          kind: "ANNOUNCEMENT",
          title: "Lịch thi thử đợt mới",
          body: "Đề thi thử BCA đã mở đăng ký trên hệ thống.",
          link: { type: "EXAM", code: "BCA-MINI-01" },
          createdAt: "2026-01-01T00:00:00Z",
        },
        {
          id: "00000000-0000-4000-8000-000000000005",
          kind: "ESSAY_GRADED",
          attemptId: "00000000-0000-4000-8000-000000000015",
          payload: { examName: "BCA đầy đủ (thu nhỏ)", score: 7, scaleMax: 47.75 },
          createdAt: "2026-01-01T00:00:00Z",
          readAt: null,
        },
      ],
      page: 0,
      size: 20,
      totalItems: 2,
      totalPages: 1,
    };

    const requests: Array<{ url: string; method: string }> = [];
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
      const method = (init?.method ?? (input instanceof Request ? input.method : "GET")).toUpperCase();
      requests.push({ url, method });

      if (url.includes("/api/v1/me/notifications/unread-count")) {
        return new Response(JSON.stringify({ count: 5 }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        });
      }
      if (url.includes("/api/v1/me/notifications/read-all")) {
        return new Response(null, { status: 204 });
      }
      if (url.includes("/api/v1/me/notifications")) {
        return new Response(JSON.stringify(fixtureListResponse), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        });
      }
      return new Response(null, { status: 404 });
    });

    const unread = await loadUnreadNotificationCount();
    expect(unread).toEqual({ count: 5 });

    const page = await loadMyNotifications(0, 20);
    expect(page.items).toHaveLength(2);
    expect(page.items[0]?.kind).toBe("ANNOUNCEMENT");
    expect(page.items[1]?.kind).toBe("ESSAY_GRADED");

    await markAllNotificationsRead();

    expect(requests).toHaveLength(3);
    const unreadUrl = new URL(requests[0]!.url, "http://localhost");
    expect(unreadUrl.pathname).toBe("/api/v1/me/notifications/unread-count");
    expect(unreadUrl.searchParams.getAll("supports")).toEqual(["ANNOUNCEMENT"]);

    const listUrl = new URL(requests[1]!.url, "http://localhost");
    expect(listUrl.pathname).toBe("/api/v1/me/notifications");
    expect(listUrl.searchParams.get("page")).toBe("0");
    expect(listUrl.searchParams.get("size")).toBe("20");
    expect(listUrl.searchParams.getAll("supports")).toEqual(["ANNOUNCEMENT"]);

    const readAllUrl = new URL(requests[2]!.url, "http://localhost");
    expect(requests[2]!.method).toBe("POST");
    expect(readAllUrl.pathname).toBe("/api/v1/me/notifications/read-all");
    expect(readAllUrl.searchParams.getAll("supports")).toEqual(["ANNOUNCEMENT"]);

    requests.length = 0;
    fetchMock.mockClear();

    vi.useFakeTimers();
    const view = renderWithProviders(<NotificationBell userId="u-default-poll" />);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(requests).toHaveLength(1);
    expect(new URL(requests[0]!.url, "http://localhost").searchParams.getAll("supports")).toEqual([
      "ANNOUNCEMENT",
    ]);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(59_970);
    });
    expect(requests).toHaveLength(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(50);
    });
    expect(requests).toHaveLength(2);
    view.unmount();
  });

  it("AC-2 (ĐT 31, chèn markup): dòng ANNOUNCEMENT có nhãn, tiêu đề, đoạn đầu 2 dòng, thời gian; hộp giữ xuống dòng và hiển thị <b>x</b> nguyên văn", async () => {
    const user = userEvent.setup();
    const announcement: AnnouncementNotificationView = {
      id: "ann-xss",
      kind: "ANNOUNCEMENT",
      title: "<b>Thông báo</b> lịch thi mới",
      body: "Dòng một mở thi lúc 08:00.\nDòng hai chứa <b>x</b> và <script>alert(1)</script> nguyên văn.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    renderWithProviders(
      <NotificationBell
        userId="u-ac2"
        loadUnreadCount={async () => ({ count: 1 })}
        loadNotifications={async () => makePage([announcement])}
        markRead={async () => undefined}
      />,
    );

    await screen.findByTestId("notification-unread-badge");
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));

    const row = await screen.findByRole("menuitem", { name: /<b>Thông báo<\/b> lịch thi mới/ });
    expect(within(row).getByText("Thông báo")).toBeInTheDocument();
    expect(within(row).getByText("<b>Thông báo</b> lịch thi mới")).toBeInTheDocument();
    const excerpt = within(row).getByText(/Dòng một mở thi lúc 08:00\./);
    expect(excerpt).toHaveClass("line-clamp-2");
    expect(within(row).getByText("13/12/2026 09:05")).toBeInTheDocument();
    expect(row.querySelector("b")).toBeNull();
    expect(row.querySelector("script")).toBeNull();

    await user.click(row);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Thông báo")).toBeInTheDocument();
    expect(within(dialog).getByRole("heading", { name: "<b>Thông báo</b> lịch thi mới" })).toBeInTheDocument();
    expect(within(dialog).getByText("13/12/2026 09:05")).toBeInTheDocument();

    const bodyParagraph = within(dialog).getByText(/Dòng hai chứa <b>x<\/b>/);
    expect(bodyParagraph).toHaveClass("whitespace-pre-line");
    expect(bodyParagraph.textContent).toBe(announcement.body);
    expect(dialog.querySelector("b")).toBeNull();
    expect(dialog.querySelector("script")).toBeNull();

    await user.click(getFooterCloseButton(dialog, "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
  });

  it("AC-3 (ĐT 32, mã hoá): có link EXAM hoặc BUNDLE (chứa /, khoảng trắng, #) trỏ URL mã hoá; không link thì ẩn nút", async () => {
    expect(buildAnnouncementLinkHref({ type: "EXAM", code: "DE 01/A#1" })).toBe("/exams/DE%2001%2FA%231");
    expect(buildAnnouncementLinkHref({ type: "BUNDLE", code: "BD 02/B#2" })).toBe("/exams/BD%2002%2FB%232");
    expect(buildAnnouncementLinkHref(null)).toBeNull();

    const user = userEvent.setup();
    const items: StudentNotificationView[] = [
      {
        id: "ann-exam",
        kind: "ANNOUNCEMENT",
        title: "Đề có ký tự đặc biệt",
        body: "Chi tiết đề thi",
        link: { type: "EXAM", code: "DE 01/A#1" },
        createdAt: "2026-12-13T02:05:00Z",
        readAt: "2026-12-13T03:00:00Z",
      },
      {
        id: "ann-bundle",
        kind: "ANNOUNCEMENT",
        title: "Bộ đề có ký tự đặc biệt",
        body: "Chi tiết bộ đề",
        link: { type: "BUNDLE", code: "BD 02/B#2" },
        createdAt: "2026-12-12T09:40:00Z",
        readAt: "2026-12-12T10:00:00Z",
      },
      {
        id: "ann-nolink",
        kind: "ANNOUNCEMENT",
        title: "Thông báo bảo trì",
        body: "Hệ thống bảo trì 15 phút.",
        link: null,
        createdAt: "2026-12-11T09:00:00Z",
        readAt: "2026-12-11T10:00:00Z",
      },
    ];

    renderWithProviders(
      <NotificationBell
        userId="u-ac3"
        loadUnreadCount={async () => ({ count: 0 })}
        loadNotifications={async () => makePage(items)}
      />,
    );

    await user.click(screen.getByRole("button", { name: "Thông báo" }));
    await user.click(await screen.findByRole("menuitem", { name: /Đề có ký tự đặc biệt/ }));
    const examDialog = await screen.findByRole("dialog");
    const examLink = within(examDialog).getByRole("link", { name: "Xem bài thi" });
    expect(examLink).toHaveAttribute("href", "/exams/DE%2001%2FA%231");
    await user.click(examLink);
    expect(mockLinkNavigate).toHaveBeenCalledWith("/exams/DE%2001%2FA%231");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo" }));
    await user.click(await screen.findByRole("menuitem", { name: /Bộ đề có ký tự đặc biệt/ }));
    const bundleDialog = await screen.findByRole("dialog");
    const bundleLink = within(bundleDialog).getByRole("link", { name: "Xem bài thi" });
    expect(bundleLink).toHaveAttribute("href", "/exams/BD%2002%2FB%232");
    await user.click(getFooterCloseButton(bundleDialog, "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo" }));
    await user.click(await screen.findByRole("menuitem", { name: /Thông báo bảo trì/ }));
    const noLinkDialog = await screen.findByRole("dialog");
    expect(within(noLinkDialog).queryByRole("link", { name: "Xem bài thi" })).not.toBeInTheDocument();
    expect(getFooterCloseButton(noLinkDialog, "Đóng")).toBeInTheDocument();
  });

  it("AC-4 (ĐT 26, đọc không lặp): mở tin chưa đọc gọi read một lần, số chưa đọc giảm một; mở lại không gọi lại", async () => {
    const user = userEvent.setup();
    const markRead = vi.fn<(id: string) => Promise<void>>().mockResolvedValue(undefined);
    const unreadAnnouncement: AnnouncementNotificationView = {
      id: "ann-unread-1",
      kind: "ANNOUNCEMENT",
      title: "Lịch mở đề đợt 2",
      body: "Nội dung chi tiết thông báo.",
      link: { type: "EXAM", code: "DS-HSA-FULL" },
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const alreadyReadAnnouncement: AnnouncementNotificationView = {
      id: "ann-read-2",
      kind: "ANNOUNCEMENT",
      title: "Tin đã đọc trước đó",
      body: "Nội dung đã đọc.",
      link: null,
      createdAt: "2026-12-12T09:40:00Z",
      readAt: "2026-12-12T10:00:00Z",
    };

    renderWithProviders(
      <NotificationBell
        userId="u-ac4"
        loadUnreadCount={async () => ({ count: 2 })}
        loadNotifications={async () => makePage([unreadAnnouncement, alreadyReadAnnouncement, SAMPLE_ITEMS[2]!])}
        markRead={markRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");

    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Lịch mở đề đợt 2/ }));

    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(markRead).toHaveBeenCalledWith("ann-unread-1");
    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await user.click(getFooterCloseButton(screen.getByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Lịch mở đề đợt 2/ }));

    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await user.click(getFooterCloseButton(screen.getByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Tin đã đọc trước đó/ }));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
  });

  it("tiếng Anh cho thông báo admin: nhãn, hộp chi tiết và nút Xem bài thi không trộn tiếng Việt", async () => {
    const user = userEvent.setup();
    const announcement: AnnouncementNotificationView = {
      id: "ann-en",
      kind: "ANNOUNCEMENT",
      title: "HSA Round 2 schedule",
      body: "Round 2 opens at 08:00.",
      link: { type: "EXAM", code: "DE-0001" },
      createdAt: "2026-12-13T02:05:00Z",
      readAt: "2026-12-13T03:00:00Z",
    };

    renderWithProviders(
      <NotificationBell
        userId="u-en-ann"
        loadUnreadCount={async () => ({ count: 0 })}
        loadNotifications={async () => makePage([announcement])}
      />,
      { locale: "en", messages: enMessages },
    );

    await user.click(screen.getByRole("button", { name: "Notifications" }));
    const row = await screen.findByRole("menuitem", { name: /HSA Round 2 schedule/ });
    expect(within(row).getByText("Announcement")).toBeInTheDocument();
    expect(within(row).queryByText("Thông báo")).not.toBeInTheDocument();

    await user.click(row);
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Announcement")).toBeInTheDocument();
    expect(within(dialog).getByRole("link", { name: "View exam" })).toHaveAttribute(
      "href",
      "/exams/DE-0001",
    );
    expect(getFooterCloseButton(dialog, "Close")).toBeInTheDocument();
  });
});
