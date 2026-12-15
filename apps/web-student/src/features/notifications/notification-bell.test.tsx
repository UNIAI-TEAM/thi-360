import { QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import type { ComponentProps } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError, studentPrincipalGuard } from "@/lib/api/client";
import { createFakeRealtimeHub, createTestRealtimeHub } from "@/lib/realtime/test-hub";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import {
  loadMyNotifications,
  loadUnreadNotificationCount,
  markAllNotificationsRead,
  NOTIFICATIONS_LIST_QUERY_KEY,
  NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY,
  UNREAD_COUNT_POLL_INTERVAL_MS,
  type AnnouncementNotificationView,
  type PageResponseStudentNotificationView,
  type StudentNotificationView,
  type UnreadNotificationCountResponse,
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

function createDeferred<T = void>() {
  let resolve!: (value: T | PromiseLike<T>) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function hasUnreadDot(row: HTMLElement): boolean {
  return row.querySelector(".bg-primary-fill") !== null;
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
    const readIds = new Set<string>();
    const markRead = vi.fn<(id: string) => Promise<void>>(async (id) => {
      readIds.add(id);
    });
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
        loadUnreadCount={async () => ({ count: Math.max(0, 2 - readIds.size) })}
        loadNotifications={async () =>
          makePage([
            {
              ...unreadAnnouncement,
              readAt: readIds.has(unreadAnnouncement.id) ? "2026-12-13T02:06:00Z" : null,
            },
            alreadyReadAnnouncement,
            SAMPLE_ITEMS[2]!,
          ])
        }
        markRead={markRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");

    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    const firstOpenRow = await screen.findByRole("menuitem", { name: /Lịch mở đề đợt 2/ });
    expect(hasUnreadDot(firstOpenRow)).toBe(true);
    await user.click(firstOpenRow);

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
    const reopenedRow = await screen.findByRole("menuitem", { name: /Lịch mở đề đợt 2/ });
    expect(hasUnreadDot(reopenedRow)).toBe(false);
    await user.click(reopenedRow);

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

  it("R1-1 (poll cũ về muộn): GET số chưa đọc cũ về sau khi POST đọc thành công không làm huy hiệu quay lại 2", async () => {
    const user = userEvent.setup();
    const stalePoll = createDeferred<{ count: number }>();
    const postRead = createDeferred<void>();
    let unreadCalls = 0;
    let isReadOnServer = false;

    const announcement: AnnouncementNotificationView = {
      id: "ann-r1-poll",
      kind: "ANNOUNCEMENT",
      title: "Thông báo lịch mở đề",
      body: "Chi tiết lịch mở đề.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    const markRead = vi.fn<(id: string) => Promise<void>>(() => postRead.promise);
    const loadUnreadCount = vi.fn<() => Promise<{ count: number }>>(() => {
      unreadCalls += 1;
      if (unreadCalls === 2) {
        return stalePoll.promise;
      }
      return Promise.resolve({ count: isReadOnServer ? 1 : 2 });
    });
    const loadNotifications = vi.fn(async () =>
      makePage([
        {
          ...announcement,
          readAt: isReadOnServer ? "2026-12-13T02:06:00Z" : null,
        },
        SAMPLE_ITEMS[2]!,
      ]),
    );

    renderWithProviders(
      <NotificationBell
        userId="u-r1-poll"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markRead={markRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    const row = await screen.findByRole("menuitem", { name: /Thông báo lịch mở đề/ });

    act(() => {
      setVisibility("visible");
    });
    await waitFor(() => {
      expect(loadUnreadCount).toHaveBeenCalledTimes(2);
    });

    await user.click(row);
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    isReadOnServer = true;
    await act(async () => {
      postRead.resolve();
      await postRead.promise;
    });

    await act(async () => {
      stalePoll.resolve({ count: 2 });
      await stalePoll.promise;
    });

    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await user.click(getFooterCloseButton(screen.getByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    const reopenedRow = await screen.findByRole("menuitem", { name: /Thông báo lịch mở đề/ });
    expect(hasUnreadDot(reopenedRow)).toBe(false);
    await user.click(reopenedRow);
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
  });

  it("R1-1 (mở lại nhanh khi POST còn chờ & không giảm hai lần khi máy chủ đã đúng): giữ đã đọc, không còn chấm và đúng 1 POST", async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const postRead = createDeferred<void>();
    let isReadOnServer = false;

    const announcement: AnnouncementNotificationView = {
      id: "ann-r1-rapid",
      kind: "ANNOUNCEMENT",
      title: "Tin mở nhanh",
      body: "Nội dung tin mở nhanh.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    const markRead = vi.fn<(id: string) => Promise<void>>(() => postRead.promise);
    const loadUnreadCount = vi.fn(async () => ({ count: isReadOnServer ? 1 : 2 }));
    const loadNotifications = vi.fn(async () =>
      makePage([
        {
          ...announcement,
          readAt: isReadOnServer ? "2026-12-13T02:06:00Z" : null,
        },
        SAMPLE_ITEMS[2]!,
      ]),
    );

    renderWithProviders(
      <NotificationBell
        userId="u-r1-rapid"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markRead={markRead}
      />,
      { client: queryClient },
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Tin mở nhanh/ }));

    const dialog = await screen.findByRole("dialog");
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await user.click(getFooterCloseButton(dialog, "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    await waitFor(() => {
      expect(loadNotifications).toHaveBeenCalledTimes(2);
    });
    const rowWhilePending = await screen.findByRole("menuitem", { name: /Tin mở nhanh/ });
    expect(hasUnreadDot(rowWhilePending)).toBe(false);

    await user.keyboard("{Escape}");
    isReadOnServer = true;
    await act(async () => {
      await queryClient.fetchQuery({
        queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY("u-r1-rapid"),
        queryFn: loadUnreadCount,
      });
    });
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await act(async () => {
      postRead.resolve();
      await postRead.promise;
    });

    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    const rowAfterSuccess = await screen.findByRole("menuitem", { name: /Tin mở nhanh/ });
    expect(hasUnreadDot(rowAfterSuccess)).toBe(false);
    await user.click(rowAfterSuccess);
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
  });

  it("R1-2 (POST 500 + giữ GET mới đang chờ): hoàn tác dấu đọc tạm để mở lại gửi POST thứ hai và thành công còn 1 chưa đọc", async () => {
    const user = userEvent.setup();
    const postFirst = createDeferred<void>();
    const postSecond = createDeferred<void>();
    const heldListFetch = createDeferred<PageResponseStudentNotificationView>();
    let postAttempt = 0;
    let listCalls = 0;
    let isReadOnServer = false;

    const announcement: AnnouncementNotificationView = {
      id: "ann-r1-fail",
      kind: "ANNOUNCEMENT",
      title: "Tin thử lại khi lỗi",
      body: "Nội dung tin thử lại.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    const markRead = vi.fn<(id: string) => Promise<void>>(() => {
      postAttempt += 1;
      return postAttempt === 1 ? postFirst.promise : postSecond.promise;
    });
    const loadUnreadCount = vi.fn(async () => ({ count: isReadOnServer ? 1 : 2 }));
    const loadNotifications = vi.fn(() => {
      listCalls += 1;
      if (listCalls === 2) {
        return heldListFetch.promise;
      }
      return Promise.resolve(
        makePage([
          {
            ...announcement,
            readAt: isReadOnServer ? "2026-12-13T02:06:00Z" : null,
          },
          SAMPLE_ITEMS[2]!,
        ]),
      );
    });

    renderWithProviders(
      <NotificationBell
        userId="u-r1-fail"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markRead={markRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Tin thử lại khi lỗi/ }));

    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    expect(markRead).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await act(async () => {
      postFirst.reject(new Error("500"));
      await Promise.resolve();
    });

    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");
    });

    await user.click(getFooterCloseButton(screen.getByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await waitFor(() => {
      expect(loadNotifications).toHaveBeenCalledTimes(2);
    });
    const retryRow = await screen.findByRole("menuitem", { name: /Tin thử lại khi lỗi/ });
    expect(hasUnreadDot(retryRow)).toBe(true);

    await user.click(retryRow);
    expect(await screen.findByRole("dialog")).toBeInTheDocument();
    expect(markRead).toHaveBeenCalledTimes(2);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    isReadOnServer = true;
    await act(async () => {
      postSecond.resolve();
      await postSecond.promise;
    });
    await act(async () => {
      heldListFetch.resolve(makePage([announcement, SAMPLE_ITEMS[2]!]));
      await heldListFetch.promise;
    });

    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await user.click(getFooterCloseButton(screen.getByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    const settledRow = await screen.findByRole("menuitem", { name: /Tin thử lại khi lỗi/ });
    expect(hasUnreadDot(settledRow)).toBe(false);
  });

  it("R1-2 (đọc tin khác trong lúc chờ): lỗi tin A chỉ hoàn tác tin A, giữ nguyên trạng thái đọc của tin B", async () => {
    const user = userEvent.setup();
    const postA = createDeferred<void>();
    const postB = createDeferred<void>();
    const readIds = new Set<string>();

    const itemA: AnnouncementNotificationView = {
      id: "ann-concurrent-a",
      kind: "ANNOUNCEMENT",
      title: "Thông báo A",
      body: "Nội dung A",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const itemB: AnnouncementNotificationView = {
      id: "ann-concurrent-b",
      kind: "ANNOUNCEMENT",
      title: "Thông báo B",
      body: "Nội dung B",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };

    const markRead = vi.fn<(id: string) => Promise<void>>((id) =>
      id === itemA.id ? postA.promise : postB.promise,
    );

    renderWithProviders(
      <NotificationBell
        userId="u-r1-concurrent"
        loadUnreadCount={async () => ({ count: Math.max(0, 2 - readIds.size) })}
        loadNotifications={async () =>
          makePage([
            { ...itemA, readAt: readIds.has(itemA.id) ? "2026-12-13T02:06:00Z" : null },
            { ...itemB, readAt: readIds.has(itemB.id) ? "2026-12-13T02:07:00Z" : null },
          ])
        }
        markRead={markRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Thông báo A/ }));
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await user.click(getFooterCloseButton(await screen.findByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Thông báo B/ }));
    await waitFor(() => {
      expect(screen.queryByTestId("notification-unread-badge")).not.toBeInTheDocument();
    });

    await user.click(getFooterCloseButton(await screen.findByRole("dialog"), "Đóng"));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await act(async () => {
      postA.reject(new Error("500"));
      await Promise.resolve();
    });
    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    readIds.add(itemB.id);
    await act(async () => {
      postB.resolve();
      await postB.promise;
    });

    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    const rowA = await screen.findByRole("menuitem", { name: /Thông báo A/ });
    const rowB = await screen.findByRole("menuitem", { name: /Thông báo B/ });
    expect(hasUnreadDot(rowA)).toBe(true);
    expect(hasUnreadDot(rowB)).toBe(false);
  });

  it("R1-3 (đổi tài khoản giữ instance chuông): chuyển A -> B -> A đóng hộp cũ và không sửa cache tài khoản B", async () => {
    const user = userEvent.setup();
    const postA = createDeferred<void>();
    const announcementA: AnnouncementNotificationView = {
      id: "ann-user-a",
      kind: "ANNOUNCEMENT",
      title: "Thông báo riêng của A",
      body: "Nội dung của A.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    const loadUnreadA = vi.fn(async () => ({ count: 1 }));
    const loadListA = vi.fn(async () => makePage([announcementA]));
    const markReadA = vi.fn(() => postA.promise);

    const loadUnreadB = vi.fn(async () => ({ count: 3 }));
    const loadListB = vi.fn(async () => makePage([]));

    const view = renderWithProviders(
      <NotificationBell
        userId="user-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Thông báo riêng của A/ }));
    expect(await screen.findByRole("dialog")).toHaveTextContent("Thông báo riêng của A");

    view.rerender(
      <NotificationBell
        userId="user-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");

    await act(async () => {
      postA.reject(new Error("500"));
      await Promise.resolve();
    });
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("3");

    view.rerender(
      <NotificationBell
        userId="user-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
      />,
    );
    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("T-1 (390px pointer: coarse): các dòng thông báo và nút đánh dấu tất cả ghi đè pointer-coarse:h-auto để không bị ép cao 44px", async () => {
    const user = userEvent.setup();
    const announcement: AnnouncementNotificationView = {
      id: "ann-coarse",
      kind: "ANNOUNCEMENT",
      title: "Thông báo kiểm tra chiều cao cảm ứng",
      body: "Đoạn nội dung đủ dài để hiển thị hai dòng trên màn hình 390px mà không bị ép chiều cao 44px.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    renderWithProviders(
      <NotificationBell
        userId="u-coarse"
        loadUnreadCount={async () => ({ count: 2 })}
        loadNotifications={async () => makePage([announcement, SAMPLE_ITEMS[2]!])}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));

    const markAllItem = await screen.findByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" });
    const announcementRow = await screen.findByRole("menuitem", {
      name: /Thông báo kiểm tra chiều cao cảm ứng/,
    });
    const systemRow = await screen.findByRole("menuitem", { name: /Đã có điểm tự luận/ });

    for (const item of [markAllItem, announcementRow, systemRow]) {
      expect(item).toHaveClass("pointer-coarse:h-auto");
      expect(item).not.toHaveClass("pointer-coarse:h-11");
    }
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

  it("P8/R1-1 (đọc tất cả khi GET danh sách còn chờ, POST 204): không báo rỗng, tải lại 2 dòng đã đọc và tắt huy hiệu", async () => {
    const user = userEvent.setup();
    const initialListFetch = createDeferred<PageResponseStudentNotificationView>();
    const postMarkAll = createDeferred<void>();
    let allReadOnServer = false;
    let listCalls = 0;

    const item1: AnnouncementNotificationView = {
      id: "ann-p8-r11-1",
      kind: "ANNOUNCEMENT",
      title: "Thông báo mở đề số 1",
      body: "Nội dung thông báo 1.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const item2: AnnouncementNotificationView = {
      id: "ann-p8-r11-2",
      kind: "ANNOUNCEMENT",
      title: "Thông báo mở đề số 2",
      body: "Nội dung thông báo 2.",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };

    const loadUnreadCount = vi.fn(async () => ({ count: allReadOnServer ? 0 : 2 }));
    const loadNotifications = vi.fn(() => {
      listCalls += 1;
      if (listCalls === 1) {
        return initialListFetch.promise;
      }
      const readAt = allReadOnServer ? "2026-12-13T02:10:00Z" : null;
      return Promise.resolve(
        makePage([
          { ...item1, readAt },
          { ...item2, readAt },
        ]),
      );
    });
    const markAllRead = vi.fn(() => postMarkAll.promise);

    renderWithProviders(
      <NotificationBell
        userId="u-p8-r11-ok"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markAllRead={markAllRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    expect(await screen.findByRole("status", { name: "Đang tải thông báo" })).toBeInTheDocument();

    await user.click(screen.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));
    expect(markAllRead).toHaveBeenCalledTimes(1);
    expect(screen.queryByText("Chưa có thông báo nào")).not.toBeInTheDocument();

    allReadOnServer = true;
    await act(async () => {
      postMarkAll.resolve();
      await postMarkAll.promise;
    });
    await act(async () => {
      initialListFetch.resolve(makePage([item1, item2]));
      await initialListFetch.promise;
    });

    const row1 = await screen.findByRole("menuitem", { name: /Thông báo mở đề số 1/ });
    const row2 = await screen.findByRole("menuitem", { name: /Thông báo mở đề số 2/ });
    expect(hasUnreadDot(row1)).toBe(false);
    expect(hasUnreadDot(row2)).toBe(false);
    expect(screen.queryByText("Chưa có thông báo nào")).not.toBeInTheDocument();
    expect(screen.queryByTestId("notification-unread-badge")).not.toBeInTheDocument();
    expect(loadNotifications).toHaveBeenCalledTimes(2);
  });

  it("P8/R1-1 (đọc tất cả khi GET danh sách còn chờ, POST 500): khôi phục huy hiệu và tải lại 2 dòng chưa đọc để thử lại được", async () => {
    const user = userEvent.setup();
    const initialListFetch = createDeferred<PageResponseStudentNotificationView>();
    const postMarkAllFirst = createDeferred<void>();
    const postMarkAllSecond = createDeferred<void>();
    let allReadOnServer = false;
    let listCalls = 0;
    let markAllCalls = 0;

    const item1: AnnouncementNotificationView = {
      id: "ann-p8-r11-err-1",
      kind: "ANNOUNCEMENT",
      title: "Tin lỗi đánh dấu tất cả 1",
      body: "Nội dung 1.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const item2: AnnouncementNotificationView = {
      id: "ann-p8-r11-err-2",
      kind: "ANNOUNCEMENT",
      title: "Tin lỗi đánh dấu tất cả 2",
      body: "Nội dung 2.",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };

    const loadUnreadCount = vi.fn(async () => ({ count: allReadOnServer ? 0 : 2 }));
    const loadNotifications = vi.fn(() => {
      listCalls += 1;
      if (listCalls === 1) {
        return initialListFetch.promise;
      }
      const readAt = allReadOnServer ? "2026-12-13T02:10:00Z" : null;
      return Promise.resolve(
        makePage([
          { ...item1, readAt },
          { ...item2, readAt },
        ]),
      );
    });
    const markAllRead = vi.fn(() => {
      markAllCalls += 1;
      return markAllCalls === 1 ? postMarkAllFirst.promise : postMarkAllSecond.promise;
    });

    renderWithProviders(
      <NotificationBell
        userId="u-p8-r11-err"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markAllRead={markAllRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    expect(await screen.findByRole("status", { name: "Đang tải thông báo" })).toBeInTheDocument();

    await user.click(screen.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));
    expect(screen.queryByText("Chưa có thông báo nào")).not.toBeInTheDocument();

    await act(async () => {
      postMarkAllFirst.reject(new Error("500"));
      await Promise.resolve();
    });
    await act(async () => {
      initialListFetch.resolve(makePage([item1, item2]));
      await initialListFetch.promise;
    });

    const row1AfterError = await screen.findByRole("menuitem", { name: /Tin lỗi đánh dấu tất cả 1/ });
    const row2AfterError = await screen.findByRole("menuitem", { name: /Tin lỗi đánh dấu tất cả 2/ });
    expect(hasUnreadDot(row1AfterError)).toBe(true);
    expect(hasUnreadDot(row2AfterError)).toBe(true);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");

    await user.click(await screen.findByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));
    allReadOnServer = true;
    await act(async () => {
      postMarkAllSecond.resolve();
      await postMarkAllSecond.promise;
    });

    await waitFor(() => {
      expect(screen.queryByTestId("notification-unread-badge")).not.toBeInTheDocument();
    });
    expect(
      hasUnreadDot(screen.getByRole("menuitem", { name: /Tin lỗi đánh dấu tất cả 1/ })),
    ).toBe(false);
    expect(
      hasUnreadDot(screen.getByRole("menuitem", { name: /Tin lỗi đánh dấu tất cả 2/ })),
    ).toBe(false);
    expect(markAllRead).toHaveBeenCalledTimes(2);
  });

  it("P8/R1-2 (tháo/gắn A -> B -> A khi POST đọc chậm, GET mới trả 1 trước 204): giữ huy hiệu 1, không đụng B, mở lại không POST lặp", async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const postA = createDeferred<void>();
    const readIdsA = new Set<string>();

    const itemA1: AnnouncementNotificationView = {
      id: "ann-p8-r12-a1",
      kind: "ANNOUNCEMENT",
      title: "Thông báo A số 1",
      body: "Nội dung A1.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const itemA2: AnnouncementNotificationView = {
      id: "ann-p8-r12-a2",
      kind: "ANNOUNCEMENT",
      title: "Thông báo A số 2",
      body: "Nội dung A2.",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };

    const loadUnreadA = vi.fn(async () => ({ count: Math.max(0, 2 - readIdsA.size) }));
    const loadListA = vi.fn(async () =>
      makePage([
        { ...itemA1, readAt: readIdsA.has(itemA1.id) ? "2026-12-13T02:06:00Z" : null },
        { ...itemA2, readAt: readIdsA.has(itemA2.id) ? "2026-12-13T02:07:00Z" : null },
      ]),
    );
    const markReadA = vi.fn<(id: string) => Promise<void>>(() => postA.promise);

    const loadUnreadB = vi.fn(async () => ({ count: 3 }));
    const loadListB = vi.fn(async () => makePage([]));

    const view = renderWithProviders(
      <NotificationBell
        userId="p8-user-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
      />,
      { client: queryClient },
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Thông báo A số 1/ }));
    expect(markReadA).toHaveBeenCalledTimes(1);

    view.rerender(
      <NotificationBell
        userId="p8-user-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");

    readIdsA.add(itemA1.id);

    view.rerender(
      <NotificationBell
        userId="p8-user-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
      />,
    );
    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await act(async () => {
      postA.resolve();
      await postA.promise;
    });
    await act(async () => {
      await Promise.resolve();
    });

    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    const rowA1 = await screen.findByRole("menuitem", { name: /Thông báo A số 1/ });
    const rowA2 = await screen.findByRole("menuitem", { name: /Thông báo A số 2/ });
    expect(hasUnreadDot(rowA1)).toBe(false);
    expect(hasUnreadDot(rowA2)).toBe(true);

    await user.click(rowA1);
    expect(await screen.findByRole("dialog")).toHaveTextContent("Thông báo A số 1");
    expect(markReadA).toHaveBeenCalledTimes(1);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");

    view.rerender(
      <NotificationBell
        userId="p8-user-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");
  });

  it("P8/R1-2 (biến thể GET mới còn chờ khi POST cũ trả 204): buộc đối soát observer đang mở, hội tụ đúng 1 chưa đọc", async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const postA = createDeferred<void>();
    const pendingUnreadA = createDeferred<{ count: number }>();
    const pendingListA = createDeferred<PageResponseStudentNotificationView>();
    const readIdsA = new Set<string>();
    let unreadCallsA = 0;
    let listCallsA = 0;

    const itemA1: AnnouncementNotificationView = {
      id: "ann-p8-r12-pending-a1",
      kind: "ANNOUNCEMENT",
      title: "Tin A đang chờ GET 1",
      body: "Nội dung A1.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const itemA2: AnnouncementNotificationView = {
      id: "ann-p8-r12-pending-a2",
      kind: "ANNOUNCEMENT",
      title: "Tin A đang chờ GET 2",
      body: "Nội dung A2.",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };

    const loadUnreadA = vi.fn(() => {
      unreadCallsA += 1;
      if (unreadCallsA === 2) {
        return pendingUnreadA.promise;
      }
      return Promise.resolve({ count: Math.max(0, 2 - readIdsA.size) });
    });
    const loadListA = vi.fn(() => {
      listCallsA += 1;
      if (listCallsA === 2) {
        return pendingListA.promise;
      }
      return Promise.resolve(
        makePage([
          { ...itemA1, readAt: readIdsA.has(itemA1.id) ? "2026-12-13T02:06:00Z" : null },
          { ...itemA2, readAt: readIdsA.has(itemA2.id) ? "2026-12-13T02:07:00Z" : null },
        ]),
      );
    });
    const markReadA = vi.fn<(id: string) => Promise<void>>(() => postA.promise);

    const loadUnreadB = vi.fn(async () => ({ count: 3 }));
    const loadListB = vi.fn(async () => makePage([]));

    const view = renderWithProviders(
      <NotificationBell
        userId="p8-pending-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
      />,
      { client: queryClient },
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Tin A đang chờ GET 1/ }));
    expect(markReadA).toHaveBeenCalledTimes(1);

    view.rerender(
      <NotificationBell
        userId="p8-pending-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");

    view.rerender(
      <NotificationBell
        userId="p8-pending-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
      />,
    );
    await waitFor(() => {
      expect(loadUnreadA).toHaveBeenCalledTimes(2);
    });
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await waitFor(() => {
      expect(loadListA).toHaveBeenCalledTimes(2);
    });

    readIdsA.add(itemA1.id);
    await act(async () => {
      postA.resolve();
      await postA.promise;
    });
    await act(async () => {
      pendingUnreadA.resolve({ count: 2 });
      pendingListA.resolve(makePage([itemA1, itemA2]));
      await Promise.all([pendingUnreadA.promise, pendingListA.promise]);
    });

    await waitFor(() => {
      expect(loadUnreadA).toHaveBeenCalledTimes(3);
      expect(loadListA).toHaveBeenCalledTimes(3);
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    const rowA1 = await screen.findByRole("menuitem", { name: /Tin A đang chờ GET 1/ });
    const rowA2 = await screen.findByRole("menuitem", { name: /Tin A đang chờ GET 2/ });
    expect(hasUnreadDot(rowA1)).toBe(false);
    expect(hasUnreadDot(rowA2)).toBe(true);

    await user.click(rowA1);
    expect(markReadA).toHaveBeenCalledTimes(1);

    view.rerender(
      <NotificationBell
        userId="p8-pending-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");
  });

  it("P8/R1-2 (đọc tất cả chậm qua tháo/gắn A -> B -> A): phản hồi 204 muộn không xóa tin mới đến của A", async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const postAllA = createDeferred<void>();
    let newNotificationArrived = false;

    const itemA1: AnnouncementNotificationView = {
      id: "ann-p8-all-a1",
      kind: "ANNOUNCEMENT",
      title: "Tin cũ A1",
      body: "Nội dung cũ A1.",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };
    const itemA3: AnnouncementNotificationView = {
      id: "ann-p8-all-a3",
      kind: "ANNOUNCEMENT",
      title: "Tin mới vừa gửi cho A",
      body: "Nội dung mới A3.",
      link: null,
      createdAt: "2026-12-13T03:05:00Z",
      readAt: null,
    };

    const loadUnreadA = vi.fn(async () => ({ count: newNotificationArrived ? 1 : 2 }));
    const loadListA = vi.fn(async () =>
      newNotificationArrived
        ? makePage([itemA3, { ...itemA1, readAt: "2026-12-13T02:06:00Z" }])
        : makePage([itemA1, SAMPLE_ITEMS[2]!]),
    );
    const markAllReadA = vi.fn(() => postAllA.promise);

    const loadUnreadB = vi.fn(async () => ({ count: 3 }));
    const loadListB = vi.fn(async () => makePage([]));

    const view = renderWithProviders(
      <NotificationBell
        userId="p8-all-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markAllRead={markAllReadA}
      />,
      { client: queryClient },
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await screen.findByRole("menuitem", { name: /Tin cũ A1/ });
    await user.click(screen.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));
    expect(markAllReadA).toHaveBeenCalledTimes(1);

    view.rerender(
      <NotificationBell
        userId="p8-all-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");

    newNotificationArrived = true;

    view.rerender(
      <NotificationBell
        userId="p8-all-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markAllRead={markAllReadA}
      />,
    );
    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await act(async () => {
      postAllA.resolve();
      await postAllA.promise;
    });
    await act(async () => {
      await Promise.resolve();
    });

    await waitFor(() => {
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    });

    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    const newRow = await screen.findByRole("menuitem", { name: /Tin mới vừa gửi cho A/ });
    const oldRow = await screen.findByRole("menuitem", { name: /Tin cũ A1/ });
    expect(hasUnreadDot(newRow)).toBe(true);
    expect(hasUnreadDot(oldRow)).toBe(false);

    view.rerender(
      <NotificationBell
        userId="p8-all-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");
  });

  it("P8 (nhịp 60s sau lỗi ghi và khi quay lại tab): khôi phục poll 60 giây và tải lại ngay khi hiện lại tab", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const postRead = createDeferred<void>();
    let unreadCount = 2;

    const item: AnnouncementNotificationView = {
      id: "ann-p8-poll-after-err",
      kind: "ANNOUNCEMENT",
      title: "Tin kiểm tra poll sau lỗi",
      body: "Nội dung kiểm tra.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };

    const loadUnreadCount = vi.fn(async () => ({ count: unreadCount }));
    const loadNotifications = vi.fn(async () => makePage([item, SAMPLE_ITEMS[2]!]));
    const markRead = vi.fn<(id: string) => Promise<void>>(() => postRead.promise);

    const view = renderWithProviders(
      <NotificationBell
        userId="u-p8-poll-err"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markRead={markRead}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    expect(loadUnreadCount).toHaveBeenCalledTimes(1);

    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await user.click(await screen.findByRole("menuitem", { name: /Tin kiểm tra poll sau lỗi/ }));
    expect(markRead).toHaveBeenCalledTimes(1);

    await act(async () => {
      setVisibility("hidden");
      setVisibility("visible");
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadUnreadCount).toHaveBeenCalledTimes(1);

    await act(async () => {
      postRead.reject(new Error("500"));
      await vi.advanceTimersByTimeAsync(20);
    });
    const callsAfterReject = loadUnreadCount.mock.calls.length;
    expect(callsAfterReject).toBeGreaterThanOrEqual(2);
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");

    unreadCount = 3;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(UNREAD_COUNT_POLL_INTERVAL_MS);
    });
    await waitFor(() => {
      expect(loadUnreadCount.mock.calls.length).toBeGreaterThan(callsAfterReject);
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("3");
    });

    const callsBeforeTabReturn = loadUnreadCount.mock.calls.length;
    unreadCount = 4;
    await act(async () => {
      setVisibility("hidden");
      setVisibility("visible");
      await vi.advanceTimersByTimeAsync(20);
    });
    await waitFor(() => {
      expect(loadUnreadCount.mock.calls.length).toBeGreaterThan(callsBeforeTabReturn);
      expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("4");
    });
    view.unmount();
  });

  it("P8/R2-1 (đọc tất cả khi GET đầu chờ, tháo/gắn lại A mở menu trước 204): hủy GET chưa có dữ liệu, GET thứ ba trả 2 dòng đã đọc, GET thứ hai về muộn không chấm và không POST lặp", async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const firstListFetch = createDeferred<PageResponseStudentNotificationView>();
    const secondListFetch = createDeferred<PageResponseStudentNotificationView>();
    const postMarkAll = createDeferred<void>();
    let allReadOnServer = false;
    let listCalls = 0;

    const item1: AnnouncementNotificationView = {
      id: "ann-p8-r21-1",
      kind: "ANNOUNCEMENT",
      title: "Tin R2-1 số 1",
      body: "Nội dung tin R2-1 số 1.",
      link: null,
      createdAt: "2026-12-13T02:05:00Z",
      readAt: null,
    };
    const item2: AnnouncementNotificationView = {
      id: "ann-p8-r21-2",
      kind: "ANNOUNCEMENT",
      title: "Tin R2-1 số 2",
      body: "Nội dung tin R2-1 số 2.",
      link: null,
      createdAt: "2026-12-13T01:05:00Z",
      readAt: null,
    };

    const loadUnreadA = vi.fn(async () => ({ count: allReadOnServer ? 0 : 2 }));
    const loadListA = vi.fn(() => {
      listCalls += 1;
      if (listCalls === 1) {
        return firstListFetch.promise;
      }
      if (listCalls === 2) {
        return secondListFetch.promise;
      }
      const readAt = allReadOnServer ? "2026-12-13T02:10:00Z" : null;
      return Promise.resolve(
        makePage([
          { ...item1, readAt },
          { ...item2, readAt },
        ]),
      );
    });
    const markAllReadA = vi.fn(() => postMarkAll.promise);
    const markReadA = vi.fn<(id: string) => Promise<void>>(async () => {});

    const loadUnreadB = vi.fn(async () => ({ count: 3 }));
    const loadListB = vi.fn(async () => makePage([]));

    const view = renderWithProviders(
      <NotificationBell
        userId="p8-r21-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
        markAllRead={markAllReadA}
      />,
      { client: queryClient },
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    expect(await screen.findByRole("status", { name: "Đang tải thông báo" })).toBeInTheDocument();
    expect(loadListA).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));
    expect(markAllReadA).toHaveBeenCalledTimes(1);

    view.rerender(
      <NotificationBell
        userId="p8-r21-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");

    view.rerender(
      <NotificationBell
        userId="p8-r21-A"
        loadUnreadCount={loadUnreadA}
        loadNotifications={loadListA}
        markRead={markReadA}
        markAllRead={markAllReadA}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");

    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    expect(await screen.findByRole("status", { name: "Đang tải thông báo" })).toBeInTheDocument();
    expect(loadListA).toHaveBeenCalledTimes(2);

    allReadOnServer = true;
    await act(async () => {
      postMarkAll.resolve();
      await postMarkAll.promise;
    });
    await act(async () => {
      firstListFetch.resolve(makePage([item1, item2]));
      secondListFetch.resolve(makePage([item1, item2]));
      await Promise.all([firstListFetch.promise, secondListFetch.promise]);
    });

    const row1 = await screen.findByRole("menuitem", { name: /Tin R2-1 số 1/ });
    const row2 = await screen.findByRole("menuitem", { name: /Tin R2-1 số 2/ });
    await waitFor(() => {
      expect(screen.queryByTestId("notification-unread-badge")).not.toBeInTheDocument();
    });
    expect(hasUnreadDot(row1)).toBe(false);
    expect(hasUnreadDot(row2)).toBe(false);
    expect(loadListA).toHaveBeenCalledTimes(3);

    await user.click(row1);
    expect(await screen.findByRole("dialog")).toHaveTextContent("Tin R2-1 số 1");
    expect(markReadA).not.toHaveBeenCalled();

    view.rerender(
      <NotificationBell
        userId="p8-r21-B"
        loadUnreadCount={loadUnreadB}
        loadNotifications={loadListB}
      />,
    );
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("3");
  });

  it("stale read-all 204 does not zero badge", async () => {
    const user = userEvent.setup();
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    const stale204 = createDeferred<void>();

    const oldItem: AnnouncementNotificationView = {
      id: "ann-stale-old",
      kind: "ANNOUNCEMENT",
      title: "Tin cũ trước read-all",
      body: "Nội dung tin cũ.",
      link: null,
      createdAt: "2026-12-15T01:00:00Z",
      readAt: null,
    };
    const newItem: AnnouncementNotificationView = {
      id: "ann-stale-new",
      kind: "ANNOUNCEMENT",
      title: "Tin mới đến khi read-all đang chạy",
      body: "Nội dung tin mới.",
      link: null,
      createdAt: "2026-12-15T02:00:00Z",
      readAt: null,
    };

    const pendingExtraFetch = createDeferred<UnreadNotificationCountResponse>();
    let unreadCalls = 0;
    let listCalls = 0;
    const loadUnreadCount = vi.fn(async () => {
      unreadCalls += 1;
      if (unreadCalls <= 2) return { count: 1 };
      return pendingExtraFetch.promise;
    });
    const loadNotifications = vi.fn(async () => {
      listCalls += 1;
      if (listCalls === 1) return makePage([oldItem]);
      if (listCalls === 2) {
        return makePage([newItem, { ...oldItem, readAt: "2026-12-15T01:30:00Z" }]);
      }
      return new Promise<PageResponseStudentNotificationView>(() => {});
    });
    const markAllRead = vi.fn(() => stale204.promise);

    renderWithProviders(
      <NotificationBell
        userId="u-stale-204"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
        markAllRead={markAllRead}
      />,
      { client: queryClient },
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    await screen.findByRole("menuitem", { name: /Tin cũ trước read-all/ });

    await user.click(screen.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));
    expect(markAllRead).toHaveBeenCalledTimes(1);

    await act(async () => {
      await queryClient.refetchQueries({
        queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY("u-stale-204"),
      });
      await queryClient.refetchQueries({
        queryKey: NOTIFICATIONS_LIST_QUERY_KEY("u-stale-204"),
      });
    });

    await act(async () => {
      stale204.resolve();
      await stale204.promise;
    });
    await act(async () => {
      await Promise.resolve();
    });

    expect(screen.queryByTestId("notification-unread-badge")?.textContent ?? "0").toBe("1");
    const newRow = await screen.findByRole("menuitem", {
      name: /Tin mới đến khi read-all đang chạy/,
    });
    expect(hasUnreadDot(newRow)).toBe(true);
  });

  it("AC-1 & AC-3 (#17): tín hiệu learner.bell lúc mở chuông tải trang 0 và bỏ trang 1 cũ; lúc đóng chuông không tải danh sách đến khi mở", async () => {
    const user = userEvent.setup();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let phase: "initial" | "updated" = "initial";
    const page0Initial = SAMPLE_ITEMS[0]!;
    const page1Old: AnnouncementNotificationView = {
      id: "ann-page-1-old",
      kind: "ANNOUNCEMENT",
      title: "Tin trang 1 cũ cần bỏ",
      body: "Nội dung trang 1.",
      link: null,
      createdAt: "2026-12-10T00:00:00Z",
      readAt: "2026-12-10T01:00:00Z",
    };
    const page0Fresh: AnnouncementNotificationView = {
      id: "ann-page-0-fresh",
      kind: "ANNOUNCEMENT",
      title: "Tin mới từ tín hiệu SSE",
      body: "Nội dung tin mới.",
      link: null,
      createdAt: "2026-12-15T05:00:00Z",
      readAt: null,
    };

    const loadUnreadCount = vi.fn(async () => ({ count: phase === "initial" ? 1 : 2 }));
    const loadNotifications = vi.fn(async (page = 0) => {
      if (phase === "initial" && page === 0) {
        return makePage([page0Initial], 0, 2, 2);
      }
      if (phase === "initial" && page === 1) {
        return makePage([page1Old], 1, 2, 2);
      }
      return makePage([page0Fresh, page0Initial], 0, 1, 2);
    });

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <NotificationBell
          userId="u-sse-bell"
          loadUnreadCount={loadUnreadCount}
          loadNotifications={loadNotifications}
        />
      </RealtimeProvider>,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    expect(await screen.findByRole("menuitem", { name: /Đã có kết quả phúc khảo/ })).toBeInTheDocument();

    // Load page 1
    await user.click(screen.getByRole("menuitem", { name: "Xem thêm" }));
    expect(await screen.findByRole("menuitem", { name: /Tin trang 1 cũ cần bỏ/ })).toBeInTheDocument();

    // Emit learner.bell while popover is open -> reloads page 0 only, drops stale page 1
    phase = "updated";
    act(() => {
      hub.emit("learner.bell", "u-sse-bell");
    });

    expect(await screen.findByRole("menuitem", { name: /Tin mới từ tín hiệu SSE/ })).toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: /Tin trang 1 cũ cần bỏ/ })).not.toBeInTheDocument();
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");

    // Close popover, then emit learner.bell again -> reloads count only, does NOT fetch list while closed
    await user.keyboard("{Escape}");
    const listCallsWhileClosed = loadNotifications.mock.calls.length;
    const unreadCallsBeforeSignal = loadUnreadCount.mock.calls.length;

    act(() => {
      hub.emit("learner.bell", "u-sse-bell");
    });

    await waitFor(() => {
      expect(loadUnreadCount.mock.calls.length).toBeGreaterThan(unreadCallsBeforeSignal);
    });
    expect(loadNotifications).toHaveBeenCalledTimes(listCallsWhileClosed);

    // Reopening popover fetches fresh list because closed signal invalidated it
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    await waitFor(() => {
      expect(loadNotifications.mock.calls.length).toBeGreaterThan(listCallsWhileClosed);
    });
    view.unmount();
  });

  it("AC-3 (#17): nhịp 60s cả khi khỏe và dự phòng đều đồng bộ danh sách khi số chưa đọc không đổi; hết phiên dừng poll", async () => {
    vi.useFakeTimers();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let listRevision = 1;
    const loadUnreadCount = vi.fn(async () => ({ count: 2 }));
    const loadNotifications = vi.fn(async () =>
      makePage([
        {
          id: `ann-rev-${listRevision}`,
          kind: "ANNOUNCEMENT",
          title: listRevision === 1 ? "Tin ban đầu cùng số 2" : "Tin mới thay thế cùng số 2",
          body: "Nội dung.",
          link: null,
          createdAt: "2026-12-15T06:00:00Z",
          readAt: null,
        },
      ]),
    );

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <NotificationBell
          userId="u-sync-same-count"
          loadUnreadCount={loadUnreadCount}
          loadNotifications={loadNotifications}
        />
      </RealtimeProvider>,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("2");

    // Open popover using pointerDown (Radix DropdownMenu trigger)
    const trigger = screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" });
    await act(async () => {
      fireEvent.pointerDown(trigger, { button: 0, ctrlKey: false });
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(screen.getByRole("menuitem", { name: /Tin ban đầu cùng số 2/ })).toBeInTheDocument();

    // Server replaces content while count stays 2 -> 60s safety net refreshes list anyway
    listRevision = 2;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(UNREAD_COUNT_POLL_INTERVAL_MS);
    });
    expect(screen.getByRole("menuitem", { name: /Tin mới thay thế cùng số 2/ })).toBeInTheDocument();

    // Unhealthy fallback at 60s also keeps syncing list even when count stays 2
    act(() => {
      hub.setHealth({ kind: "unhealthy", reason: "eof" });
    });
    const listCallsBeforeFallback60s = loadNotifications.mock.calls.length;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(UNREAD_COUNT_POLL_INTERVAL_MS);
    });
    expect(loadNotifications.mock.calls.length).toBeGreaterThan(listCallsBeforeFallback60s);

    // Session loss (userId becomes undefined / bell unmounts on logout) stops further polling
    const countBeforeUnmount = loadUnreadCount.mock.calls.length;
    view.unmount();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(UNREAD_COUNT_POLL_INTERVAL_MS * 2);
    });
    expect(loadUnreadCount).toHaveBeenCalledTimes(countBeforeUnmount);
  });

  it("AC-3 (#17): markAllNotificationsRead gửi expectedPrincipal từ nguồn chủ đã gắn và giữ supports=ANNOUNCEMENT", async () => {
    studentPrincipalGuard.reset();
    studentPrincipalGuard.bind("principal-bell-1");
    const fetchSpy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValue(new Response(null, { status: 204 }));

    try {
      await markAllNotificationsRead();
      expect(fetchSpy).toHaveBeenCalledTimes(1);
      const request = fetchSpy.mock.calls[0]![0];
      const url = typeof request === "string" ? request : request instanceof URL ? request.href : request.url;
      expect(url).toContain("/api/v1/me/notifications/read-all");
      expect(url).toContain("supports=ANNOUNCEMENT");
      expect(url).toContain("expectedPrincipal=principal-bell-1");
    } finally {
      fetchSpy.mockRestore();
      studentPrincipalGuard.reset();
    }
  });

  it("R1-8 (#17): chuyển tab hidden -> visible dưới createRealtimeHub thật chỉ bắn đúng 1 GET unread-count", async () => {
    const prevVisibility = document.visibilityState;
    const hub = createTestRealtimeHub({
      principal: () => "principal-bell-r1-8",
    });
    const loadUnreadCount = vi.fn(async () => ({ count: 1 }));
    const loadNotifications = vi.fn(async () => makePage([]));

    try {
      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <NotificationBell
            userId="u-r1-8-bell"
            loadUnreadCount={loadUnreadCount}
            loadNotifications={loadNotifications}
          />
        </RealtimeProvider>,
      );

      expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");

      await act(async () => {
        Object.defineProperty(document, "visibilityState", { configurable: true, value: "hidden" });
        document.dispatchEvent(new Event("visibilitychange"));
        await Promise.resolve();
      });
      const beforeVisible = loadUnreadCount.mock.calls.length;

      await act(async () => {
        Object.defineProperty(document, "visibilityState", { configurable: true, value: "visible" });
        document.dispatchEvent(new Event("visibilitychange"));
        await new Promise((resolve) => setTimeout(resolve, 30));
      });

      expect(loadUnreadCount.mock.calls.length - beforeVisible).toBe(1);
      view.unmount();
    } finally {
      Object.defineProperty(document, "visibilityState", { configurable: true, value: prevVisibility });
      document.dispatchEvent(new Event("visibilitychange"));
      hub.dispose();
    }
  });

  it("R1-7 (#17): 403 tài nguyên ẩn huy hiệu và danh sách, 503 giữ ẩn, 200 muộn không mở lại, 200 mới hồi phục", async () => {
    const user = userEvent.setup();
    let resolveStaleUnread!: (v: UnreadNotificationCountResponse) => void;
    let resolveStaleList!: (v: PageResponseStudentNotificationView) => void;
    let unreadCall = 0;
    let listCall = 0;

    const loadUnreadCount = vi.fn((): Promise<UnreadNotificationCountResponse> => {
      unreadCall += 1;
      if (unreadCall === 1) return Promise.resolve({ count: 2 });
      if (unreadCall === 2) return new Promise((r) => { resolveStaleUnread = r; });
      if (unreadCall === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
      if (unreadCall === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
      return Promise.resolve({ count: 4 });
    });

    const loadNotifications = vi.fn((): Promise<PageResponseStudentNotificationView> => {
      listCall += 1;
      if (listCall === 1) return Promise.resolve(makePage([SAMPLE_ITEMS[0]!]));
      if (listCall === 2) return new Promise((r) => { resolveStaleList = r; });
      if (listCall === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "RESOURCE_DENIED" }));
      if (listCall === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
      return Promise.resolve(makePage([SAMPLE_ITEMS[1]!]));
    });

    const view = renderWithProviders(
      <NotificationBell
        userId="u-r1-7-bell"
        loadUnreadCount={loadUnreadCount}
        loadNotifications={loadNotifications}
      />,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("2");
    await user.click(screen.getByRole("button", { name: "Thông báo (2 chưa đọc)" }));
    expect(await screen.findByRole("menuitem", { name: /Đã có kết quả phúc khảo/ })).toBeVisible();

    // Start overlapping stale GET #2 for both unread & list, then trigger 403 (#3)
    void view.client.refetchQueries();
    await waitFor(() => {
      expect(unreadCall).toBe(2);
      expect(listCall).toBe(2);
    });

    await act(async () => {
      await view.client.refetchQueries();
    });
    expect(screen.queryByTestId("notification-unread-badge")).toBeNull();
    expect(screen.queryByRole("menuitem", { name: /Đã có kết quả phúc khảo/ })).toBeNull();

    // 503 (#4) keeps both hidden
    await act(async () => {
      await view.client.refetchQueries();
    });
    expect(screen.queryByTestId("notification-unread-badge")).toBeNull();

    // Stale 200 (#2) resolves -> must NOT reveal badge or item
    await act(async () => {
      resolveStaleUnread({ count: 9 });
      resolveStaleList(makePage([SAMPLE_ITEMS[0]!]));
      await Promise.resolve();
    });
    expect(screen.queryByTestId("notification-unread-badge")).toBeNull();
    expect(screen.queryByRole("menuitem", { name: /Đã có kết quả phúc khảo/ })).toBeNull();

    // Fresh 200 (#5) restores badge and fresh item
    await act(async () => {
      await view.client.refetchQueries();
    });
    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("4");
    expect(await screen.findByRole("menuitem", { name: /Phúc khảo được chấp nhận/ })).toBeVisible();
    view.unmount();
  });

  it("R1-12 (#17): trong lúc markAllRead đang treo, tin mới đồng bộ về vẫn hiện chấm chưa đọc ngay trước khi 204 cũ kết thúc", async () => {
    const user = userEvent.setup();
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let releaseMarkAll!: () => void;
    const markAllRead = vi.fn(() => new Promise<void>((r) => { releaseMarkAll = r; }));
    let phase: "old" | "new" = "old";
    const loadUnreadCount = vi.fn(async () => ({ count: 1 }));
    const loadNotifications = vi.fn(async () =>
      makePage([
        phase === "old"
          ? {
              id: "n-old-r1-12",
              kind: "ANNOUNCEMENT",
              title: "Tin cũ trước mark-all",
              body: "Cũ",
              link: null,
              createdAt: "2026-12-15T01:00:00Z",
              readAt: null,
            }
          : {
              id: "n-new-r1-12",
              kind: "ANNOUNCEMENT",
              title: "Tin mới giữa lúc mark-all treo",
              body: "Mới",
              link: null,
              createdAt: "2026-12-15T02:00:00Z",
              readAt: null,
            },
      ]),
    );

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <NotificationBell
          userId="u-r1-12"
          loadUnreadCount={loadUnreadCount}
          loadNotifications={loadNotifications}
          markAllRead={markAllRead}
        />
      </RealtimeProvider>,
    );

    expect(await screen.findByTestId("notification-unread-badge")).toHaveTextContent("1");
    await user.click(screen.getByRole("button", { name: "Thông báo (1 chưa đọc)" }));
    expect(await screen.findByRole("menuitem", { name: /Tin cũ trước mark-all/ })).toBeVisible();
    await user.click(screen.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }));

    // While markAllRead is STILL pending (204 not returned yet), newer signal delivers a brand new unread item
    phase = "new";
    act(() => {
      hub.emit("learner.bell", "u-r1-12");
    });

    const newItem = await screen.findByRole("menuitem", { name: /Tin mới giữa lúc mark-all treo/ });
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    // Unread dot & highlight class must be visible IMMEDIATELY while markAllRead is still in flight
    expect(newItem.className).toContain("bg-primary-50/70");
    expect(newItem.querySelector("span.rounded-full.bg-primary-fill")).not.toBeNull();

    await act(async () => {
      releaseMarkAll();
      await Promise.resolve();
    });
    expect(screen.getByTestId("notification-unread-badge")).toHaveTextContent("1");
    view.unmount();
  });
});
