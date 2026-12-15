import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ProfileHttpError } from "@thi360/api-client";
import { PROFILE_AVATAR_MAX_BYTES } from "@thi360/ui";
import type * as ProfileApi from "@/features/profile/api";
import type { ProfileResponse } from "@/features/profile/api";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { AppShell } from "@/features/shell/app-shell";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import { AdminProfileView } from "./admin-profile-view";

const mocks = vi.hoisted(() => ({
  loadProfile: vi.fn(),
  updateProfile: vi.fn(),
  uploadAvatar: vi.fn(),
  updateAvatarFocus: vi.fn(),
  removeAvatar: vi.fn(),
  pathname: { current: "/profile" },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => mocks.pathname.current,
}));

vi.mock("@/features/profile/api", async () => {
  const actual = await vi.importActual<typeof ProfileApi>("@/features/profile/api");
  return {
    ...actual,
    loadProfile: mocks.loadProfile,
    updateProfile: mocks.updateProfile,
    uploadAvatar: mocks.uploadAvatar,
    updateAvatarFocus: mocks.updateAvatarFocus,
    removeAvatar: mocks.removeAvatar,
  };
});

const staffProfile = (overrides: Partial<ProfileResponse> = {}): ProfileResponse => ({
  username: "ops.admin",
  fullName: "Vận hành CSKH",
  email: "ops.admin@thi360.vn",
  emailVerified: true,
  phone: "0912345678",
  avatarAssetId: "0192f3a1-0000-7000-8000-000000000001",
  avatarUrl: "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000001",
  avatarSourceUrl: "/api/v1/me/avatar/source/0192f3a1-0000-7000-8000-000000000002",
  avatarFocus: { x: 0.5, y: 0.5 },
  pendingEmail: null,
  roles: ["Vận hành / CSKH", "Quản trị nội dung"],
  ...overrides,
});

function renderProfile(session: Session = TEST_ADMIN_SESSION, withShell = false) {
  const loadSession = vi.fn().mockResolvedValue(session);
  const content = withShell ? (
    <AppShell>
      <AdminProfileView />
    </AppShell>
  ) : (
    <AdminProfileView />
  );
  return {
    loadSession,
    ...renderWithProviders(<SessionProvider loadSession={loadSession}>{content}</SessionProvider>),
  };
}

beforeEach(() => {
  mocks.loadProfile.mockResolvedValue(staffProfile());
});

afterEach(() => {
  mocks.loadProfile.mockReset();
  mocks.updateProfile.mockReset();
  mocks.uploadAvatar.mockReset();
  mocks.updateAvatarFocus.mockReset();
  mocks.removeAvatar.mockReset();
  vi.unstubAllGlobals();
});

describe("AdminProfileView", () => {
  it("hiện đủ 4 trạng thái: đang tải, lỗi có nút Thử lại, rỗng và có dữ liệu", async () => {
    mocks.loadProfile.mockRejectedValueOnce(new ProfileHttpError(500, "err"));
    const user = userEvent.setup();
    renderProfile();

    expect(screen.getByRole("status", { name: "Đang tải" })).toBeInTheDocument();
    expect(await screen.findByText("Không tải được hồ sơ")).toBeInTheDocument();

    mocks.loadProfile.mockResolvedValueOnce(
      staffProfile({ avatarAssetId: null, avatarUrl: null, phone: null, email: null, roles: [] }),
    );
    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    expect(await screen.findByRole("heading", { name: "Hồ sơ", level: 1 })).toBeInTheDocument();
    expect(screen.getByRole("img", { name: "Chưa có ảnh đại diện, đang hiện chữ cái đầu tên" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Xóa ảnh" })).toBeNull();
    expect(screen.getByText("Bạn chưa nhập số điện thoại.")).toBeInTheDocument();
    expect(screen.getByText("Tài khoản chưa có email.")).toBeInTheDocument();
    expect(screen.getByText("Chưa gắn vai trò")).toBeInTheDocument();
  });

  it("nhân viên APP: hiện email đã che, vai trò đọc được (không hiện mã quyền thô) và liên kết Đổi mật khẩu", async () => {
    renderProfile();

    expect(await screen.findByText("op***@thi360.vn")).toBeInTheDocument();
    expect(screen.getByText("Đã xác minh")).toBeInTheDocument();
    expect(screen.getByText("Vận hành / CSKH")).toBeInTheDocument();
    expect(screen.getByText("Quản trị nội dung")).toBeInTheDocument();
    expect(screen.queryByText("USER.VIEW")).toBeNull();
    expect(screen.queryByText("ROLE.MODIFY")).toBeNull();
    expect(screen.getByRole("link", { name: "Đổi mật khẩu" })).toHaveAttribute(
      "href",
      "http://localhost:3000/change-password?source=account-menu",
    );
  });

  it("quản trị nền tảng MASTER: hiện vai trò Quản trị nền tảng và ẩn link đổi mật khẩu không hỗ trợ", async () => {
    mocks.loadProfile.mockResolvedValue(
      staffProfile({
        username: "platform",
        fullName: "Quản trị Nền tảng",
        email: null,
        emailVerified: false,
        roles: undefined,
      }),
    );
    renderProfile({ ...TEST_ADMIN_SESSION, realm: "MASTER", username: "platform", fullName: "Quản trị Nền tảng" });

    expect(await screen.findByText("Quản trị nền tảng")).toBeInTheDocument();
    expect(screen.getByText("Mật khẩu tài khoản quản trị nền tảng được quản lý trực tiếp trong hệ thống định danh.")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Đổi mật khẩu" })).toBeNull();
  });

  it("sửa họ tên và số điện thoại thành công, kiểm tra hợp lệ phía client", async () => {
    mocks.updateProfile.mockImplementation(async (body: { fullName?: string; phone?: string }) =>
      staffProfile({ fullName: body.fullName ?? "Vận hành CSKH", phone: body.phone ?? "0912345678" }),
    );
    const user = userEvent.setup();
    renderProfile();

    const username = await screen.findByLabelText("Tên đăng nhập");
    expect(username).toHaveAttribute("readonly");

    const phone = screen.getByLabelText(/Số điện thoại/);
    await user.clear(phone);
    await user.type(phone, "123");
    await user.tab();
    expect(await screen.findByText("Số điện thoại gồm 10 chữ số, bắt đầu bằng 0.")).toBeInTheDocument();

    await user.clear(phone);
    await user.type(phone, "0987654321");
    const fullName = screen.getByLabelText(/Họ và tên/);
    await user.clear(fullName);
    await user.type(fullName, "  Nguyễn Minh Tú ");
    await user.click(screen.getByRole("button", { name: "Lưu thay đổi" }));

    await waitFor(() =>
      expect(mocks.updateProfile).toHaveBeenCalledWith({ fullName: "Nguyễn Minh Tú", phone: "0987654321" }),
    );
    await waitFor(() => expect(screen.getByRole("button", { name: "Lưu thay đổi" })).toBeDisabled());
  });

  it("đổi ảnh và xóa ảnh qua ConfirmDialog cập nhật ngay avatar ở header và breadcrumb Hồ sơ", async () => {
    const updatedUrl = "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000099";
    mocks.uploadAvatar.mockResolvedValue(
      staffProfile({
        avatarAssetId: "0192f3a1-0000-7000-8000-000000000099",
        avatarUrl: updatedUrl,
      }),
    );
    mocks.removeAvatar.mockResolvedValue(undefined);
    const user = userEvent.setup();

    const { loadSession } = renderProfile({ ...TEST_ADMIN_SESSION, avatarUrl: null }, true);

    const breadcrumb = await screen.findByRole("navigation", { name: "Vị trí hiện tại" });
    expect(breadcrumb).toHaveTextContent("Hồ sơ");

    // Chặn ảnh > 20 MB ngay trên trình duyệt.
    const uploadInput = await screen.findByLabelText("Tải ảnh lên");
    const bigFile = new File([new ArrayBuffer(PROFILE_AVATAR_MAX_BYTES + 1)], "qua-lon.png", { type: "image/png" });
    await user.upload(uploadInput, bigFile);
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).toContain("qua-lon.png");
    expect(alert.textContent).toContain("quá mức 20 MB");
    expect(mocks.uploadAvatar).not.toHaveBeenCalled();

    // Tải ảnh hợp lệ -> header cập nhật ảnh ngay.
    loadSession.mockResolvedValue({ ...TEST_ADMIN_SESSION, avatarUrl: updatedUrl });
    await user.upload(
      screen.getByLabelText("Tải ảnh lên"),
      new File([new Uint8Array(16)], "moi.png", { type: "image/png" }),
    );

    const trigger = await screen.findByRole("button", { name: "Menu tài khoản" });
    await waitFor(() => {
      const headerImg = trigger.querySelector("img");
      expect(headerImg).not.toBeNull();
      expect(headerImg).toHaveAttribute("src", updatedUrl);
    });

    // Xóa ảnh mở ConfirmDialog trước khi gọi API.
    loadSession.mockResolvedValue({ ...TEST_ADMIN_SESSION, avatarUrl: null });
    await user.click(screen.getByRole("button", { name: "Xóa ảnh" }));
    expect(mocks.removeAvatar).not.toHaveBeenCalled();

    const dialog = await screen.findByRole("dialog", { name: "Xóa ảnh đại diện?" });
    await user.click(within(dialog).getByRole("button", { name: "Xóa ảnh" }));

    await waitFor(() => expect(mocks.removeAvatar).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(trigger.querySelector("img")).toBeNull());
  });

  it("điều chỉnh vị trí ảnh đại diện gọi updateAvatarFocus và cập nhật header; ảnh cũ không có nguồn hiện chú thích", async () => {
    const adjustedUrl = "/api/v1/avatars/0192f3a1-0000-7000-8000-000000000077";
    mocks.updateAvatarFocus.mockResolvedValueOnce(
      staffProfile({
        avatarAssetId: "0192f3a1-0000-7000-8000-000000000077",
        avatarUrl: adjustedUrl,
        avatarFocus: { x: 0.5, y: 0.5 },
      }),
    );
    vi.stubGlobal("fetch", vi.fn(async () => new Response("", { status: 200 })));
    const user = userEvent.setup();

    const { loadSession, unmount } = renderProfile({ ...TEST_ADMIN_SESSION }, true);
    loadSession.mockResolvedValue({ ...TEST_ADMIN_SESSION, avatarUrl: adjustedUrl });

    await user.click(await screen.findByRole("button", { name: "Điều chỉnh" }));
    const dialog = await screen.findByRole("dialog", { name: "Điều chỉnh ảnh đại diện" });
    await user.click(within(dialog).getByRole("button", { name: "Lưu" }));

    await waitFor(() =>
      expect(mocks.updateAvatarFocus).toHaveBeenCalledWith({
        assetId: "0192f3a1-0000-7000-8000-000000000001",
        x: 0.5,
        y: 0.5,
      }),
    );
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    const trigger = await screen.findByRole("button", { name: "Menu tài khoản" });
    await waitFor(() => {
      expect(trigger.querySelector("img")).toHaveAttribute("src", adjustedUrl);
    });

    unmount();
    mocks.loadProfile.mockResolvedValueOnce(staffProfile({ avatarSourceUrl: null, avatarFocus: null }));
    renderProfile();
    expect(await screen.findByText("Để chỉnh vị trí, bạn hãy tải ảnh lên lại.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Điều chỉnh" })).toBeNull();
  });
});
