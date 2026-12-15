import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { AnnouncementListView } from "../components/announcement-list-view";
import {
  ANN_ID_1,
  ANN_ID_2,
  ANNOUNCEMENT_CANCEL_PATH,
  ANNOUNCEMENT_DETAIL_PATH,
  ANNOUNCEMENTS_PATH,
  announcementDetailFixture,
  announcementSummaryFixture,
  productOptionFixture,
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

  it("hủy lịch gửi từ danh sách giữ cố định version v2 đã xem, nhận 409 + Tải lại rồi mới xác nhận hủy v3", async () => {
    const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    let serverVersion = 2;
    let serverDetail = announcementDetailFixture({
      id: ANN_ID_1,
      title: "Thông báo hẹn giờ v2",
      audienceType: "ALL_STUDENTS",
      status: "SCHEDULED",
      scheduledAt: "2026-12-20T01:00:00Z",
      timing: { mode: "SCHEDULED", scheduledAt: "2026-12-20T01:00:00Z" },
      version: 2,
    });

    fakeApi.get(
      ANNOUNCEMENTS_PATH,
      () =>
        ok({
          items: [
            announcementSummaryFixture({
              id: ANN_ID_1,
              title: serverDetail.title,
              audienceType: serverDetail.audienceType,
              status: serverDetail.status,
              scheduledAt: serverDetail.scheduledAt,
            }),
          ],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        }),
    );
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, () => ok(serverDetail));
    fakeApi.post(ANNOUNCEMENT_CANCEL_PATH, (call) => {
      const body = call.options?.body as { version?: number } | undefined;
      if (body?.version !== serverVersion) {
        return fail(409, { code: "ANNOUNCEMENT_STALE" });
      }
      serverDetail = { ...serverDetail, status: "CANCELLED", version: serverVersion + 1 };
      return ok(serverDetail);
    });

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementListView />);

    await user.click(
      await screen.findByRole("button", { name: "Hủy lịch gửi Thông báo hẹn giờ v2" }),
    );
    const dialog = await screen.findByRole("dialog");

    // Tab khác sửa thông báo lên v3 trước khi người dùng bấm Xác nhận hủy
    serverVersion = 3;
    serverDetail = announcementDetailFixture({
      id: ANN_ID_1,
      title: "Thông báo hẹn giờ v3 đã đổi",
      audienceType: "BUYERS",
      audienceProduct: productOptionFixture(),
      status: "SCHEDULED",
      scheduledAt: "2026-12-21T02:30:00Z",
      timing: { mode: "SCHEDULED", scheduledAt: "2026-12-21T02:30:00Z" },
      version: 3,
    });

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận hủy" }));

    await waitFor(() => {
      const cancelCalls = fakeApi.calls.filter(
        (c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH,
      );
      expect(cancelCalls).toHaveLength(1);
    });

    const firstCancelCalls = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH,
    );
    expect(firstCancelCalls[0]?.options?.body).toEqual({ version: 2 });

    expect(await within(dialog).findByText("Thông báo đã thay đổi, tải lại")).toBeInTheDocument();
    expect(within(dialog).queryByRole("button", { name: "Xác nhận hủy" })).not.toBeInTheDocument();
    const reloadButton = within(dialog).getByRole("button", { name: "Tải lại" });

    await user.click(reloadButton);

    expect(await within(dialog).findByText("Thông báo hẹn giờ v3 đã đổi")).toBeInTheDocument();
    expect(within(dialog).getByText("21/12/2026 09:30 (giờ VN)")).toBeInTheDocument();
    expect(
      within(dialog).getByText(/DE-0001 · Đề thi thử ĐGNL HSA số 1/),
    ).toBeInTheDocument();

    // Tải lại chỉ nạp bản v3 để xem, tuyệt đối không tự hủy
    const callsAfterReload = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH,
    );
    expect(callsAfterReload).toHaveLength(1);

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận hủy" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    const finalCancelCalls = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH,
    );
    expect(finalCancelCalls).toHaveLength(2);
    expect(finalCancelCalls[1]?.options?.body).toEqual({ version: 3 });
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it("GET chi tiết trước khi mở hộp hủy hiện tiêu đề, lịch, nhóm người nhận và xử lý 409 khi lịch đã bắt đầu", async () => {
    const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    let started = false;
    const makeDetail = () =>
      announcementDetailFixture({
        id: ANN_ID_1,
        title: "Thông báo mở đề đợt 2",
        audienceType: "BUYERS",
        audienceProduct: productOptionFixture(),
        status: started ? "SENDING" : "SCHEDULED",
        scheduledAt: "2026-12-20T01:00:00Z",
        timing: { mode: "SCHEDULED", scheduledAt: "2026-12-20T01:00:00Z" },
        version: started ? 3 : 2,
      });

    fakeApi.get(
      ANNOUNCEMENTS_PATH,
      () =>
        ok({
          items: [
            announcementSummaryFixture({
              id: ANN_ID_1,
              title: "Thông báo mở đề đợt 2",
              audienceType: "BUYERS",
              status: started ? "SENDING" : "SCHEDULED",
              scheduledAt: "2026-12-20T01:00:00Z",
            }),
          ],
          page: 0,
          size: 20,
          totalItems: 1,
          totalPages: 1,
        }),
    );
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, () => ok(makeDetail()));
    fakeApi.post(
      ANNOUNCEMENT_CANCEL_PATH,
      () => fail(409, { code: "ANNOUNCEMENT_ALREADY_STARTED" }),
    );

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementListView />);

    await user.click(
      await screen.findByRole("button", { name: "Hủy lịch gửi Thông báo mở đề đợt 2" }),
    );
    const dialog = await screen.findByRole("dialog");

    const detailCallsBeforeConfirm = fakeApi.calls.filter(
      (c) => c.method === "GET" && c.path === ANNOUNCEMENT_DETAIL_PATH,
    );
    expect(detailCallsBeforeConfirm).toHaveLength(1);
    expect(dialog).toHaveAccessibleDescription("Học viên sẽ không nhận được thông báo này.");
    const header = within(dialog).getByRole("heading", {
      name: "Hủy lịch gửi thông báo này?",
    }).parentElement;
    const summary = dialog.querySelector("dl");
    expect(summary).not.toBeNull();
    expect(header).not.toContainElement(summary);
    expect(summary!.closest("p")).toBeNull();
    expect(within(summary!).getByText("Thông báo mở đề đợt 2")).toBeInTheDocument();
    expect(within(summary!).getByText("20/12/2026 08:00 (giờ VN)")).toBeInTheDocument();
    expect(
      within(summary!).getByText(/Học viên đã mua sản phẩm · DE-0001 · Đề thi thử ĐGNL HSA số 1/),
    ).toBeInTheDocument();
    expect(dialog.querySelector("p div")).toBeNull();

    started = true;
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận hủy" }));

    expect(await within(dialog).findByText("Thông báo đã bắt đầu gửi")).toBeInTheDocument();
    const cancelCalls = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH,
    );
    expect(cancelCalls).toHaveLength(1);
    expect(cancelCalls[0]?.options?.body).toEqual({ version: 2 });

    await user.click(within(dialog).getByRole("button", { name: "Tải lại" }));

    await waitFor(() => {
      const detailCallsAfterReload = fakeApi.calls.filter(
        (c) => c.method === "GET" && c.path === ANNOUNCEMENT_DETAIL_PATH,
      );
      expect(detailCallsAfterReload).toHaveLength(2);
    });
    expect(within(dialog).getByText("Thông báo đã bắt đầu gửi")).toBeInTheDocument();
    expect(within(dialog).queryByRole("button", { name: "Xác nhận hủy" })).not.toBeInTheDocument();
    expect(
      fakeApi.calls.filter((c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH),
    ).toHaveLength(1);
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });
});
