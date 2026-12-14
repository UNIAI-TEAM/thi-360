import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { AnnouncementListView } from "../components/announcement-list-view";
import {
  ANN_ID_1,
  ANN_ID_2,
  ANNOUNCEMENTS_PATH,
  announcementSummaryFixture,
  renderWithAnnouncementSession,
} from "./announcement-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/announcements",
  useSearchParams: () => new URLSearchParams(),
}));

withRealApi();

beforeEach(() => {
  window.history.replaceState(null, "", "/announcements");
  window.sessionStorage.clear();
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(
    () =>
      ({ width: 1024, height: 600, top: 0, left: 0, right: 1024, bottom: 600, x: 0, y: 0, toJSON: () => ({}) }) as DOMRect,
  );
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("AnnouncementListView (AC-3: ĐT 45)", () => {
  it("hiển thị đủ cột, nhãn (dự kiến) khi chưa chốt, lọc theo trạng thái và phân trang", async () => {
    const items = [
      announcementSummaryFixture({
        id: ANN_ID_1,
        title: "Thông báo hẹn giờ đợt 2",
        audienceType: "ALL_STUDENTS",
        recipientCount: 1240,
        recipientCountIsEstimate: true,
        status: "SCHEDULED",
        scheduledAt: "2026-12-20T01:00:00Z",
        createdByName: "Nguyễn Minh Anh",
      }),
      announcementSummaryFixture({
        id: ANN_ID_2,
        title: "Thông báo đã gửi xong",
        audienceType: "BUYERS",
        recipientCount: 842,
        recipientCountIsEstimate: false,
        status: "SENT",
        scheduledAt: "2026-12-12T09:00:00Z",
        startedAt: "2026-12-12T09:40:00Z",
        createdByName: "Trần Quốc Bảo",
      }),
    ];

    fakeApi.get(ANNOUNCEMENTS_PATH, (call) => {
      const query = (call.options?.params as { query?: { status?: string; page?: number } })?.query;
      if (query?.status === "SENT") {
        return ok({
          items: [items[1]],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        });
      }
      if (query?.page === 1) {
        return ok({
          items: [
            announcementSummaryFixture({
              id: "33333333-3333-4333-8333-333333333333",
              title: "Thông báo trang 2",
              status: "SENT",
              recipientCount: 12,
              recipientCountIsEstimate: false,
            }),
          ],
          page: 1,
          size: 20,
          totalItems: 24,
          totalPages: 2,
        });
      }
      return ok({
        items,
        page: 0,
        size: 20,
        totalItems: 24,
        totalPages: 2,
      });
    });

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementListView />);

    const table = await screen.findByRole("table");
    const headers = within(table).getAllByRole("columnheader").map((th) => th.textContent?.trim());
    expect(headers).toEqual([
      "Tiêu đề",
      "Người nhận",
      "Số người nhận",
      "Trạng thái",
      "Giờ hẹn / giờ gửi",
      "Người tạo",
      "Thao tác",
    ]);

    expect(await screen.findByText("Thông báo hẹn giờ đợt 2")).toBeInTheDocument();
    expect(screen.getByText("1.240 (dự kiến)")).toBeInTheDocument();
    expect(screen.getByText("842")).toBeInTheDocument();
    expect(screen.getByText("Nguyễn Minh Anh")).toBeInTheDocument();
    expect(screen.getByText("Trần Quốc Bảo")).toBeInTheDocument();
    expect(screen.queryByText(ANN_ID_1)).not.toBeInTheDocument();

    // Chỉ dòng SCHEDULED có nút Sửa và Hủy
    expect(screen.getByRole("button", { name: "Sửa thông báo Thông báo hẹn giờ đợt 2" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Hủy lịch gửi Thông báo hẹn giờ đợt 2" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Sửa thông báo Thông báo đã gửi xong" })).not.toBeInTheDocument();

    // Phân trang sang trang 2
    const paginationNav = screen.getByRole("navigation", { name: "Phân trang" });
    await user.click(within(paginationNav).getByRole("button", { name: "Trang 2" }));
    expect(await screen.findByText("Thông báo trang 2")).toBeInTheDocument();

    // Lọc theo trạng thái Đã gửi
    await user.click(screen.getByRole("radio", { name: "Đã gửi" }));
    await waitFor(() => {
      expect(screen.getByText("Thông báo đã gửi xong")).toBeInTheDocument();
      expect(screen.queryByText("Thông báo hẹn giờ đợt 2")).not.toBeInTheDocument();
    });
  });

  it("hiển thị đầy đủ ba trạng thái: đang tải, rỗng và lỗi kèm nút Thử lại", async () => {
    fakeApi.pending(ANNOUNCEMENTS_PATH);
    const loadingView = renderWithAnnouncementSession(<AnnouncementListView />);
    expect(screen.getByRole("table")).toBeInTheDocument();
    expect(screen.queryByText("Chưa có thông báo nào")).not.toBeInTheDocument();
    loadingView.unmount();

    fakeApi.get(
      ANNOUNCEMENTS_PATH,
      ok({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }),
    );
    const emptyView = renderWithAnnouncementSession(<AnnouncementListView />);
    expect(await screen.findByText("Chưa có thông báo nào")).toBeInTheDocument();
    emptyView.unmount();

    let attempts = 0;
    fakeApi.get(ANNOUNCEMENTS_PATH, () => {
      attempts += 1;
      if (attempts === 1) return fail(500, { code: "INTERNAL_ERROR" });
      return ok({
        items: [announcementSummaryFixture({ title: "Thông báo sau khi thử lại" })],
        page: 0,
        size: 20,
        totalItems: 1,
        totalPages: 1,
      });
    });

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementListView />);
    expect(await screen.findByText("Không tải được danh sách thông báo")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Thông báo sau khi thử lại")).toBeInTheDocument();
  });
});
