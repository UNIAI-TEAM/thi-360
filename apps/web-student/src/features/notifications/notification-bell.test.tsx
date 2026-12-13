import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ComponentProps } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import {
  UNREAD_COUNT_POLL_INTERVAL_MS,
  type PageResponseStudentNotificationView,
  type StudentNotificationView,
} from "./api";
import { formatUnreadBadgeCount } from "./format";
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
});
