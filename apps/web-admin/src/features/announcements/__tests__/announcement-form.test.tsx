import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { AnnouncementForm } from "../components/announcement-form";
import {
  createAnnouncementFormSchema,
  defaultCreateFormValues,
  MAX_BODY_CODE_POINTS,
  MAX_SELECTED_USERS,
  MAX_TITLE_CODE_POINTS,
} from "../schema";
import {
  ANNOUNCEMENT_ESTIMATE_PATH,
  ANNOUNCEMENT_PRODUCTS_PATH,
  ANNOUNCEMENT_STUDENTS_PATH,
  ANNOUNCEMENTS_PATH,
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
  usePathname: () => "/announcements/new",
  useSearchParams: () => new URLSearchParams(),
}));

withRealApi();

beforeEach(() => {
  mockPush.mockReset();
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-12-13T00:00:00Z"));
  fakeApi.get(ANNOUNCEMENT_PRODUCTS_PATH, ok([productOptionFixture(), bundleOptionFixture()]));
  fakeApi.get(ANNOUNCEMENT_STUDENTS_PATH, ok(makeStudents(3)));
  fakeApi.post(ANNOUNCEMENT_ESTIMATE_PATH, ok({ count: 120 }));
});

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("AnnouncementForm validation & timezone (AC-1: ĐT 34, ĐT 19)", () => {
  it("hiện đúng câu cảnh báo màn hình khóa ĐT 19 bằng cả vi và en", () => {
    const first = renderWithAnnouncementSession(
      <AnnouncementForm mode="create" cancelHref="/announcements" />,
      { locale: "vi" },
    );
    expect(
      screen.getByText(
        "Nội dung này hiện trên màn hình khóa điện thoại. Không ghi điểm hay thông tin cá nhân",
      ),
    ).toBeInTheDocument();
    first.unmount();

    renderWithAnnouncementSession(
      <AnnouncementForm mode="create" cancelHref="/announcements" />,
      { locale: "en" },
    );
    expect(
      screen.getByText(
        "This content appears on phone lock screens. Do not include scores or personal information.",
      ),
    ).toBeInTheDocument();
  });

  it("chặn tiêu đề 81 ký tự, chỉ U+00A0, nội dung 501 ký tự, danh sách 0/201; chấp nhận 80 emoji", () => {
    const schema = createAnnouncementFormSchema((key) => key);

    const eightyEmoji = "😀".repeat(MAX_TITLE_CODE_POINTS);
    const eightyOneEmoji = "😀".repeat(MAX_TITLE_CODE_POINTS + 1);
    const fiveHundredBody = "a".repeat(MAX_BODY_CODE_POINTS);
    const fiveHundredOneBody = "a".repeat(MAX_BODY_CODE_POINTS + 1);

    expect(
      schema.safeParse({
        ...defaultCreateFormValues(),
        title: eightyEmoji,
        body: fiveHundredBody,
      }).success,
    ).toBe(true);

    const tooLongTitle = schema.safeParse({
      ...defaultCreateFormValues(),
      title: eightyOneEmoji,
      body: "Noi dung hop le",
    });
    expect(tooLongTitle.success).toBe(false);
    if (!tooLongTitle.success) {
      expect(tooLongTitle.error.issues[0]?.message).toBe("titleTooLong");
    }

    const nbspOnlyTitle = schema.safeParse({
      ...defaultCreateFormValues(),
      title: "\u00A0\u00A0\u00A0",
      body: "Noi dung hop le",
    });
    expect(nbspOnlyTitle.success).toBe(false);
    if (!nbspOnlyTitle.success) {
      expect(nbspOnlyTitle.error.issues[0]?.message).toBe("titleRequired");
    }

    const tooLongBody = schema.safeParse({
      ...defaultCreateFormValues(),
      title: "Tieu de hop le",
      body: fiveHundredOneBody,
    });
    expect(tooLongBody.success).toBe(false);
    if (!tooLongBody.success) {
      expect(tooLongBody.error.issues[0]?.message).toBe("bodyTooLong");
    }

    const emptySelected = schema.safeParse({
      ...defaultCreateFormValues(),
      title: "Tieu de",
      body: "Noi dung",
      audienceType: "SELECTED",
      selectedUsers: [],
    });
    expect(emptySelected.success).toBe(false);
    if (!emptySelected.success) {
      expect(emptySelected.error.issues[0]?.message).toBe("selectedUsersRequired");
    }

    const tooManySelected = schema.safeParse({
      ...defaultCreateFormValues(),
      title: "Tieu de",
      body: "Noi dung",
      audienceType: "SELECTED",
      selectedUsers: makeStudents(MAX_SELECTED_USERS + 1),
    });
    expect(tooManySelected.success).toBe(false);
    if (!tooManySelected.success) {
      expect(tooManySelected.error.issues[0]?.message).toBe("selectedUsersTooMany");
    }
  });

  it("chặn trên UI khi tiêu đề chỉ chứa U+00A0 hoặc quá 80 ký tự và không hiện UUID trên ô chọn", async () => {
    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    const titleInput = screen.getByLabelText(/Tiêu đề/);
    const bodyInput = screen.getByLabelText(/Nội dung/);

    fireEvent.change(titleInput, { target: { value: "\u00A0\u00A0" } });
    fireEvent.change(bodyInput, { target: { value: "Nội dung hợp lệ" } });
    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));

    expect(
      await screen.findByText("Tiêu đề cần 1–80 ký tự, không chỉ gồm khoảng trắng."),
    ).toBeInTheDocument();
    expect(fakeApi.calls.some((c) => c.path === ANNOUNCEMENT_ESTIMATE_PATH)).toBe(false);

    // Chấp nhận đúng 80 emoji và chặn 81 emoji
    fireEvent.change(titleInput, { target: { value: "😀".repeat(81) } });
    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));
    expect(await screen.findByText("Tiêu đề tối đa 80 ký tự.")).toBeInTheDocument();

    // Ô chọn liên kết và chọn tài khoản không hiện UUID
    const linkInput = screen.getByLabelText(/Liên kết bài thi hoặc bộ đề/);
    await user.click(linkInput);
    expect(await screen.findByText(/DE-0001 · Đề thi thử ĐGNL HSA số 1/)).toBeInTheDocument();
    expect(screen.queryByText(EXAM_PRODUCT_ID)).not.toBeInTheDocument();

    await user.click(screen.getByLabelText(/Chọn tài khoản/));
    expect(await screen.findByText("student001@example.com")).toBeInTheDocument();
    expect(screen.queryByText("00000000-0000-4000-8000-000000000001")).not.toBeInTheDocument();
  });

  it("dưới TZ=America/New_York: nhập 20/12/2026 08:00 (giờ VN) gửi 2026-12-20T01:00:00Z và ConfirmDialog hiện 08:00", async () => {
    fakeApi.post(ANNOUNCEMENTS_PATH, ok(announcementDetailFixture(), { status: 201 }));
    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    fireEvent.change(screen.getByLabelText(/Tiêu đề/), { target: { value: "😀".repeat(80) } });
    fireEvent.change(screen.getByLabelText(/Nội dung/), { target: { value: "Hẹn giờ theo VN" } });
    await user.click(screen.getByLabelText(/Hẹn giờ/));

    const dtInput = screen.getByLabelText(/Ngày và giờ hẹn/);
    await user.clear(dtInput);
    await user.type(dtInput, "20/12/2026 08:00");
    dtInput.blur();

    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("20/12/2026 08:00 (giờ VN)")).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Xác nhận gửi" }));

    await waitFor(() => {
      const postCall = fakeApi.calls.find(
        (c) => c.method === "POST" && c.path === ANNOUNCEMENTS_PATH,
      );
      expect(postCall).toBeDefined();
      expect((postCall?.options?.body as { timing?: unknown })?.timing).toEqual({
        mode: "SCHEDULED",
        scheduledAt: "2026-12-20T01:00:00Z",
      });
    });
  });

  it("đồng hồ máy khách lệch 2 ngày vẫn gửi được; lỗi 400 giờ hẹn từ máy chủ hiện ngay dưới ô giờ", async () => {
    // Giả lập đồng hồ máy khách lệch +2 ngày (2026-12-15), chọn giờ 2026-12-14 08:00 (trước máy khách) vẫn gửi lên máy chủ
    vi.setSystemTime(new Date("2026-12-15T12:00:00Z"));
    fakeApi.post(
      ANNOUNCEMENTS_PATH,
      fail(400, {
        code: "VALIDATION_FAILED",
        fieldErrors: [
          {
            field: "timing.scheduledAt",
            code: "ANNOUNCEMENT_SCHEDULED_AT_TOO_FAR",
            message: "Scheduled time must be within 30 days from now",
          },
        ],
      }),
    );

    const user = userEvent.setup();
    renderWithAnnouncementSession(<AnnouncementForm mode="create" cancelHref="/announcements" />);

    fireEvent.change(screen.getByLabelText(/Tiêu đề/), { target: { value: "Thông báo hẹn giờ" } });
    fireEvent.change(screen.getByLabelText(/Nội dung/), { target: { value: "Nội dung kiểm tra" } });
    await user.click(screen.getByLabelText(/Hẹn giờ/));

    const dtInput = screen.getByLabelText(/Ngày và giờ hẹn/);
    await user.clear(dtInput);
    await user.type(dtInput, "14/12/2026 08:00");
    dtInput.blur();

    await user.click(screen.getByRole("button", { name: "Tạo thông báo" }));
    const dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận gửi" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(screen.getByText("Chọn thời điểm trong 30 ngày tới.")).toBeInTheDocument();
    expect(screen.getByLabelText(/Ngày và giờ hẹn/)).toHaveAttribute("aria-invalid", "true");
  });
});
