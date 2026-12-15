import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { fakeApi, ok, withRealApi } from "@/test/fake-api";

import { AnnouncementForm } from "../components/announcement-form";
import {
  ANN_ID_1,
  ANNOUNCEMENT_ESTIMATE_PATH,
  ANNOUNCEMENTS_PATH,
  announcementDetailFixture,
  renderWithAnnouncementSession,
} from "./announcement-fixtures";

const mockPush = vi.fn();

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: mockPush, replace: vi.fn() }),
  usePathname: () => "/announcements/new",
  useSearchParams: () => new URLSearchParams(),
}));

withRealApi();

beforeEach(() => {
  mockPush.mockReset();
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("Announcement create & idempotent retry flow (AC-2: ĐT 35, ĐT 38)", () => {
  it("mở ConfirmDialog với số ước tính & thời điểm, gửi POST kèm Idempotency-Key và điều hướng khi 201, không gọi window.confirm", async () => {
    const confirmSpy = vi.spyOn(window, "confirm");
    const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    fakeApi.post(ANNOUNCEMENT_ESTIMATE_PATH, ok({ count: 1240 }));
    fakeApi.post(ANNOUNCEMENTS_PATH, ok(announcementDetailFixture({ id: ANN_ID_1 }), { status: 201 }));

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    fireEvent.change(screen.getByLabelText(/Tiêu đề/), {
      target: { value: "Lịch mở đề thi thử ĐGNL HSA đợt 2" },
    });
    fireEvent.change(screen.getByLabelText(/Nội dung/), {
      target: { value: "Đề mở vào 08:00 ngày 20/12/2026." },
    });

    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));

    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveAccessibleDescription(
      "Kiểm tra số người nhận dự kiến và thời điểm gửi trước khi xác nhận.",
    );
    const header = within(dialog).getByRole("heading", { name: "Xác nhận tạo thông báo" }).parentElement;
    const summary = dialog.querySelector("dl");
    expect(summary).not.toBeNull();
    expect(header).not.toContainElement(summary);
    expect(summary!.closest("p")).toBeNull();
    expect(within(summary!).getByText("Tiêu đề")).toBeInTheDocument();
    expect(within(summary!).getByText("Lịch mở đề thi thử ĐGNL HSA đợt 2")).toBeInTheDocument();
    expect(within(summary!).getByText("Nhóm người nhận")).toBeInTheDocument();
    expect(within(summary!).getByText("Tất cả học viên")).toBeInTheDocument();
    expect(within(summary!).getByText("Người nhận dự kiến")).toBeInTheDocument();
    expect(within(summary!).getByText("1.240 học viên")).toBeInTheDocument();
    expect(within(summary!).getByText("Thời điểm gửi")).toBeInTheDocument();
    expect(within(summary!).getByText("Gửi ngay")).toBeInTheDocument();
    expect(
      within(dialog).getByText(
        "Số người nhận được chốt khi gửi. Học viên không dùng ứng dụng vẫn nhận tin trên web.",
      ),
    ).toBeInTheDocument();
    expect(dialog.querySelector("p div")).toBeNull();
    expect(confirmSpy).not.toHaveBeenCalled();

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận gửi" }));

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith(`/announcements/${ANN_ID_1}`);
    });

    const postCalls = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENTS_PATH,
    );
    expect(postCalls).toHaveLength(1);
    const key = (postCalls[0]?.options?.params as { header?: Record<string, string> })?.header?.[
      "Idempotency-Key"
    ];
    expect(key).toBeTruthy();
    expect(confirmSpy).not.toHaveBeenCalled();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it("trạng thái đang tính ước tính trong ConfirmDialog không lồng div trong p và không phát console.error", async () => {
    const consoleErrorSpy = vi.spyOn(console, "error").mockImplementation(() => {});
    let resolveEstimate!: (value: ReturnType<typeof ok>) => void;
    const pendingEstimate = new Promise<ReturnType<typeof ok>>((resolve) => {
      resolveEstimate = resolve;
    });
    fakeApi.post(ANNOUNCEMENT_ESTIMATE_PATH, () => pendingEstimate);

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    fireEvent.change(screen.getByLabelText(/Tiêu đề/), {
      target: { value: "Kiểm tra ước tính hộp xác nhận" },
    });
    fireEvent.change(screen.getByLabelText(/Nội dung/), {
      target: { value: "Đảm bảo không có lỗi validateDOMNesting khi đang tính ước tính." },
    });

    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Đang tính số người nhận dự kiến…")).toBeInTheDocument();
    expect(dialog.querySelector("p div")).toBeNull();
    expect(consoleErrorSpy).not.toHaveBeenCalled();

    resolveEstimate(ok({ count: 512 }));
    expect(await within(dialog).findByText("512 học viên")).toBeInTheDocument();
    expect(dialog.querySelector("p div")).toBeNull();
    expect(consoleErrorSpy).not.toHaveBeenCalled();
  });

  it("lỗi mạng rồi bấm Thử lại: giữ nguyên Idempotency-Key và thân đã xác nhận, không gọi estimate lần hai, 200 là thành công", async () => {
    fakeApi.post(ANNOUNCEMENT_ESTIMATE_PATH, ok({ count: 325 }));

    let postAttempts = 0;
    fakeApi.post(ANNOUNCEMENTS_PATH, () => {
      postAttempts += 1;
      if (postAttempts === 1) {
        return Promise.reject(new TypeError("Failed to fetch"));
      }
      return ok(announcementDetailFixture({ id: ANN_ID_1 }), { status: 200 });
    });

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    fireEvent.change(screen.getByLabelText(/Tiêu đề/), {
      target: { value: "Thông báo quan trọng" },
    });
    fireEvent.change(screen.getByLabelText(/Nội dung/), {
      target: { value: "Kiểm tra cơ chế thử lại chống gửi trùng." },
    });
    await user.click(screen.getByLabelText(/Hẹn giờ/));
    const dtInput = screen.getByLabelText(/Ngày và giờ hẹn/);
    await user.clear(dtInput);
    await user.type(dtInput, "20/12/2026 08:00");
    dtInput.blur();

    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("325 học viên")).toBeInTheDocument();
    expect(within(dialog).getByText("20/12/2026 08:00 (giờ VN)")).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận gửi" }));

    expect(await within(dialog).findByText("Không rõ kết quả gửi")).toBeInTheDocument();
    expect(within(dialog).getByText("Thử lại sẽ không gửi trùng thông báo.")).toBeInTheDocument();

    const retryButton = within(dialog).getByRole("button", { name: "Thử lại" });
    await user.click(retryButton);

    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith(`/announcements/${ANN_ID_1}`);
    });

    const estimateCalls = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENT_ESTIMATE_PATH,
    );
    expect(estimateCalls).toHaveLength(1);

    const postCalls = fakeApi.calls.filter(
      (c) => c.method === "POST" && c.path === ANNOUNCEMENTS_PATH,
    );
    expect(postCalls).toHaveLength(2);
    const key1 = (postCalls[0]?.options?.params as { header?: Record<string, string> })?.header?.[
      "Idempotency-Key"
    ];
    const key2 = (postCalls[1]?.options?.params as { header?: Record<string, string> })?.header?.[
      "Idempotency-Key"
    ];
    expect(key1).toBeTruthy();
    expect(key2).toBe(key1);
    expect(postCalls[1]?.options?.body).toEqual(postCalls[0]?.options?.body);
  });

  it("hiện cảnh báo khi ước tính 0 học viên nhưng vẫn cho xác nhận tạo", async () => {
    fakeApi.post(ANNOUNCEMENT_ESTIMATE_PATH, ok({ count: 0 }));
    fakeApi.post(ANNOUNCEMENTS_PATH, ok(announcementDetailFixture({ id: ANN_ID_1 }), { status: 201 }));

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    fireEvent.change(screen.getByLabelText(/Tiêu đề/), { target: { value: "Tin thử nghiệm" } });
    fireEvent.change(screen.getByLabelText(/Nội dung/), { target: { value: "Ước tính 0 người." } });

    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));
    const dialog = await screen.findByRole("dialog");
    expect(
      within(dialog).getByText("Dự kiến 0 học viên khớp điều kiện hiện tại"),
    ).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận gửi" }));
    await waitFor(() => {
      expect(mockPush).toHaveBeenCalledWith(`/announcements/${ANN_ID_1}`);
    });
  });
});
