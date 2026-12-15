import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { AnnouncementDetailView } from "../components/announcement-detail-view";
import { AnnouncementEditPage } from "../components/announcement-form-page";
import { toFormValues } from "../schema";
import type { AnnouncementDetail, StudentOptionView, UpdateAnnouncementRequest } from "../types";
import {
  ANN_ID_1,
  ANNOUNCEMENT_CANCEL_PATH,
  ANNOUNCEMENT_DETAIL_PATH,
  ANNOUNCEMENT_PRODUCTS_PATH,
  ANNOUNCEMENT_STUDENTS_PATH,
  BUNDLE_PRODUCT_ID,
  EXAM_PRODUCT_ID,
  announcementDetailFixture,
  bundleOptionFixture,
  makeStudents,
  productOptionFixture,
  renderWithAnnouncementSession,
} from "./announcement-fixtures";

const mockPush = vi.fn();

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: mockPush, replace: vi.fn() }),
  usePathname: () => `/announcements/${ANN_ID_1}`,
  useSearchParams: () => new URLSearchParams(),
}));

withRealApi();

const TWENTY_FIVE_USERS: StudentOptionView[] = Array.from({ length: 25 }, (_, index) => {
  const num = String(index + 1).padStart(2, "0");
  return {
    userId: `00000000-0000-4000-8000-0000000000${num}`,
    fullName: `Hoc vien ${num}`,
    email: `student${num}@example.com`,
  };
});

beforeEach(() => {
  mockPush.mockReset();
  fakeApi.get(ANNOUNCEMENT_PRODUCTS_PATH, ok([productOptionFixture(), bundleOptionFixture()]));
  // Ô tìm cố định trả tối đa 20 kết quả
  fakeApi.get(ANNOUNCEMENT_STUDENTS_PATH, ok(TWENTY_FIVE_USERS.slice(0, 20)));
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("toFormValues", () => {
  it("toFormValues keeps 25 selected users", () => {
    const detail: AnnouncementDetail = {
      id: "11111111-1111-4111-8111-111111111111",
      title: "Thong bao cho nhom 25 hoc vien",
      body: "Noi dung gui rieng.",
      audienceType: "SELECTED",
      selectedUsers: TWENTY_FIVE_USERS,
      recipientCount: 25,
      recipientCountIsEstimate: true,
      status: "SCHEDULED",
      scheduledAt: "2026-12-20T01:00:00Z",
      timing: {
        mode: "SCHEDULED",
        scheduledAt: "2026-12-20T01:00:00Z",
      },
      createdByName: "Nguyen Minh Anh",
      notificationsCreated: 0,
      push: {
        accepted: 0,
        pending: 0,
        failed: 0,
        recipientsWithoutDevice: 0,
      },
      version: 2,
    };

    const values = toFormValues(detail);

    expect(values.selectedUsers.map((user) => user.userId)).toEqual(
      TWENTY_FIVE_USERS.map((user) => user.userId),
    );
    expect(values.audienceType).toBe("SELECTED");
  });
});

describe("AnnouncementDetailView & AnnouncementEditPage (AC-4: ĐT 46, ĐT 42)", () => {
  it("hiện đầy đủ số liệu push và chỉ hiện Sửa/Hủy khi trạng thái là SCHEDULED", async () => {
    const sentDetail = announcementDetailFixture({
      status: "SENT",
      recipientCount: 25,
      recipientCountIsEstimate: false,
      notificationsCreated: 25,
      startedAt: "2026-12-13T02:00:00Z",
      link: productOptionFixture(),
      audienceType: "SELECTED",
      selectedUsers: makeStudents(3),
      push: {
        accepted: 24,
        pending: 1,
        failed: 3,
        recipientsWithoutDevice: 4,
      },
      version: 3,
    });
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, ok(sentDetail));

    const first = renderWithAnnouncementSession(<AnnouncementDetailView announcementId={ANN_ID_1} />);

    expect(await screen.findByText("Lịch mở đề thi thử ĐGNL HSA đợt 2")).toBeInTheDocument();
    expect(screen.getByText(/DE-0001 · Đề thi thử ĐGNL HSA số 1/)).toBeInTheDocument();
    expect(screen.getByText("Nhà cung cấp đã nhận")).toBeInTheDocument();
    expect(screen.getByText("24")).toBeInTheDocument();
    expect(screen.getByText("1")).toBeInTheDocument();
    expect(screen.getByText("3")).toBeInTheDocument();
    expect(screen.getByText("4")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Sửa" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Hủy lịch gửi" })).not.toBeInTheDocument();
    expect(screen.queryByText(ANN_ID_1)).not.toBeInTheDocument();
    expect(screen.queryByText(EXAM_PRODUCT_ID)).not.toBeInTheDocument();
    first.unmount();

    fakeApi.get(
      ANNOUNCEMENT_DETAIL_PATH,
      ok(announcementDetailFixture({ status: "SCHEDULED", version: 5 })),
    );
    renderWithAnnouncementSession(<AnnouncementDetailView announcementId={ANN_ID_1} />);
    expect(await screen.findByRole("link", { name: "Sửa" })).toHaveAttribute(
      "href",
      `/announcements/${ANN_ID_1}/edit`,
    );
    expect(screen.getByRole("button", { name: "Hủy lịch gửi" })).toBeInTheDocument();
  });

  it("sửa chỉ tiêu đề của lần gửi BUYERS có liên kết: PUT giữ đúng link.productId, audience.product.productId và version", async () => {
    const buyersDetail = announcementDetailFixture({
      status: "SCHEDULED",
      link: productOptionFixture({ type: "EXAM", productId: EXAM_PRODUCT_ID }),
      audienceType: "BUYERS",
      audienceProduct: bundleOptionFixture({ type: "BUNDLE", productId: BUNDLE_PRODUCT_ID }),
      version: 4,
    });
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, ok(buyersDetail));
    fakeApi.put(ANNOUNCEMENT_DETAIL_PATH, ok({ ...buyersDetail, title: "Tiêu đề đã sửa", version: 5 }));

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementEditPage announcementId={ANN_ID_1} />);

    const titleInput = await screen.findByLabelText(/Tiêu đề/);
    fireEvent.change(titleInput, { target: { value: "Tiêu đề đã sửa" } });
    await user.click(screen.getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith(`/announcements/${ANN_ID_1}`);
    });

    const putCall = fakeApi.calls.find(
      (c) => c.method === "PUT" && c.path === ANNOUNCEMENT_DETAIL_PATH,
    );
    expect(putCall).toBeDefined();
    const payload = putCall?.options?.body as UpdateAnnouncementRequest;
    expect(payload.title).toBe("Tiêu đề đã sửa");
    expect(payload.version).toBe(4);
    expect(payload.link).toEqual({ type: "EXAM", productId: EXAM_PRODUCT_ID });
    expect(payload.audience).toEqual({
      type: "BUYERS",
      product: { type: "BUNDLE", productId: BUNDLE_PRODUCT_ID },
    });
  });

  it("sửa chỉ tiêu đề của lần gửi SELECTED 25 người (ô tìm chỉ trả 20): PUT giữ đủ 25 userIds và version", async () => {
    const selectedDetail = announcementDetailFixture({
      status: "SCHEDULED",
      audienceType: "SELECTED",
      selectedUsers: TWENTY_FIVE_USERS,
      recipientCount: 25,
      version: 7,
    });
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, ok(selectedDetail));
    fakeApi.put(
      ANNOUNCEMENT_DETAIL_PATH,
      ok({ ...selectedDetail, title: "Tiêu đề mới cho 25 học viên", version: 8 }),
    );

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementEditPage announcementId={ANN_ID_1} />);

    const titleInput = await screen.findByLabelText(/Tiêu đề/);
    fireEvent.change(titleInput, { target: { value: "Tiêu đề mới cho 25 học viên" } });
    await user.click(screen.getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith(`/announcements/${ANN_ID_1}`);
    });

    const putCall = fakeApi.calls.find(
      (c) => c.method === "PUT" && c.path === ANNOUNCEMENT_DETAIL_PATH,
    );
    const payload = putCall?.options?.body as UpdateAnnouncementRequest;
    expect(payload.version).toBe(7);
    expect(payload.audience.type).toBe("SELECTED");
    expect(payload.audience.userIds).toEqual(TWENTY_FIVE_USERS.map((u) => u.userId));
    expect(payload.audience.userIds).toHaveLength(25);
  });

  it("hủy lịch gửi gửi đúng version và hiện hai câu 409 kèm nút Tải lại", async () => {
    const detail = announcementDetailFixture({ status: "SCHEDULED", version: 6 });
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, ok(detail));
    fakeApi.post(
      ANNOUNCEMENT_CANCEL_PATH,
      ok({ ...detail, status: "CANCELLED", version: 7 }),
    );

    const user = userEvent.setup();
    const first = renderWithAnnouncementSession(<AnnouncementDetailView announcementId={ANN_ID_1} />);

    await user.click(await screen.findByRole("button", { name: "Hủy lịch gửi" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveAccessibleDescription("Học viên sẽ không nhận được thông báo này.");
    const header = within(dialog).getByRole("heading", {
      name: "Hủy lịch gửi thông báo này?",
    }).parentElement;
    const summary = dialog.querySelector("dl");
    expect(summary).not.toBeNull();
    expect(header).not.toContainElement(summary);
    expect(summary!.closest("p")).toBeNull();
    expect(within(summary!).getByText("Tiêu đề")).toBeInTheDocument();
    expect(within(summary!).getByText("Lịch mở đề thi thử ĐGNL HSA đợt 2")).toBeInTheDocument();
    expect(within(summary!).getByText("Thời điểm gửi")).toBeInTheDocument();
    expect(within(summary!).getByText("20/12/2026 08:00 (giờ VN)")).toBeInTheDocument();
    expect(within(summary!).getByText("Nhóm người nhận")).toBeInTheDocument();
    expect(within(summary!).getByText("Tất cả học viên")).toBeInTheDocument();
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận hủy" }));

    await waitFor(() => {
      const cancelCall = fakeApi.calls.find(
        (c) => c.method === "POST" && c.path === ANNOUNCEMENT_CANCEL_PATH,
      );
      expect(cancelCall?.options?.body).toEqual({ version: 6 });
    });
    first.unmount();

    // 409 ANNOUNCEMENT_ALREADY_STARTED
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, ok(detail));
    fakeApi.post(
      ANNOUNCEMENT_CANCEL_PATH,
      fail(409, { code: "ANNOUNCEMENT_ALREADY_STARTED" }),
    );
    const second = renderWithAnnouncementSession(<AnnouncementDetailView announcementId={ANN_ID_1} />);
    await user.click(await screen.findByRole("button", { name: "Hủy lịch gửi" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Xác nhận hủy" }));
    expect(await screen.findByText("Thông báo đã bắt đầu gửi")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Tải lại" })).toBeInTheDocument();
    second.unmount();

    // 409 ANNOUNCEMENT_STALE ở trang sửa
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, ok(detail));
    fakeApi.put(
      ANNOUNCEMENT_DETAIL_PATH,
      fail(409, { code: "ANNOUNCEMENT_STALE" }),
    );
    renderWithAnnouncementSession(<AnnouncementEditPage announcementId={ANN_ID_1} />);
    await user.click(await screen.findByRole("button", { name: "Lưu thay đổi" }));
    expect(await screen.findByText("Thông báo đã thay đổi, tải lại")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Tải lại" })).toBeInTheDocument();
  });

  it("trả về 404 hiện trang Không tìm thấy thông báo", async () => {
    fakeApi.get(ANNOUNCEMENT_DETAIL_PATH, fail(404, { code: "NOT_FOUND" }));

    renderWithAnnouncementSession(<AnnouncementDetailView announcementId={ANN_ID_1} />);

    expect(await screen.findByRole("heading", { name: "Không tìm thấy thông báo" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Danh sách thông báo" })).toHaveAttribute(
      "href",
      "/announcements",
    );
  });
});
