import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type * as Ui from "@thi360/ui";
import { UiPreferencesProvider } from "@thi360/ui";
import type * as SessionApi from "@/features/session/api";
import { ApiStatusError } from "@/lib/api/client";
import { renderWithProviders } from "@/test/render";
import { StudentUserMenu } from "./student-user-menu";

const mocks = vi.hoisted(() => ({
  logoutSession: vi.fn(),
  navigate: vi.fn(),
  notifyError: vi.fn(),
}));

vi.mock("@/features/session/api", async () => {
  const actual = await vi.importActual<typeof SessionApi>("@/features/session/api");
  return { ...actual, logoutSession: mocks.logoutSession };
});

vi.mock("@thi360/ui", async () => {
  const actual = await vi.importActual<typeof Ui>("@thi360/ui");
  return { ...actual, notify: { ...actual.notify, error: mocks.notifyError } };
});

const STUDENT = {
  id: "u-stu",
  username: "student01",
  fullName: "Học viên 01",
  realm: "APP" as const,
  access: "EXAM" as const,
  permissions: [],
  homeUrl: "http://localhost:3000/home",
};

afterEach(() => {
  mocks.logoutSession.mockReset();
  mocks.navigate.mockReset();
  mocks.notifyError.mockReset();
});

async function openMenu() {
  renderWithProviders(<StudentUserMenu session={STUDENT} navigate={mocks.navigate} />);
  await userEvent.click(screen.getByRole("button", { name: "Menu tài khoản" }));
}

describe("StudentUserMenu", () => {
  it("màn nhỏ: Sáng/Tối và Ngôn ngữ nằm trong menu tài khoản (ẩn từ sm), đổi qua bộ tùy chọn chung", async () => {
    const onThemeChange = vi.fn();
    const onLocaleChange = vi.fn();
    renderWithProviders(
      <UiPreferencesProvider initialTheme="light" locale="vi" onThemeChange={onThemeChange} onLocaleChange={onLocaleChange}>
        <StudentUserMenu session={STUDENT} navigate={mocks.navigate} />
      </UiPreferencesProvider>,
    );
    const user = userEvent.setup();
    await user.click(screen.getByRole("button", { name: "Menu tài khoản" }));

    const themeItem = screen.getByRole("menuitem", { name: "Chuyển sang chế độ tối" });
    expect(themeItem.closest(".sm\\:hidden")).not.toBeNull();
    await user.click(themeItem);
    expect(onThemeChange).toHaveBeenCalledWith("dark");
    expect(screen.getByRole("menuitem", { name: "Chuyển sang chế độ sáng" })).toBeInTheDocument();

    await user.click(screen.getByRole("menuitem", { name: "Chọn ngôn ngữ: English" }));
    expect(onLocaleChange).toHaveBeenCalledWith("en");
    document.documentElement.removeAttribute("data-theme");
  });

  it("Hồ sơ đứng đầu menu (UNI-3149); Hỗ trợ mở liên hệ công khai; không có Trang học viên", async () => {
    await openMenu();
    expect(screen.getAllByRole("menuitem").map((item) => item.textContent)).toEqual(["Hồ sơ", "Hỗ trợ", "Đổi mật khẩu", "Đăng xuất"]);
    expect(screen.getByRole("menuitem", { name: "Hồ sơ" })).toHaveAttribute("href", "/account/profile");
    expect(screen.getByRole("menuitem", { name: "Hỗ trợ" })).toHaveAttribute("href", "/#support");
  });

  it("đổi về liên hệ công khai ngay khi điểm tiếp nhận không còn khả dụng", async () => {
    const { rerender } = renderWithProviders(<StudentUserMenu session={STUDENT} supportHref="/account/support" />);
    const user = userEvent.setup();
    const trigger = screen.getByRole("button", { name: "Menu tài khoản" });
    trigger.focus();
    await user.keyboard("{Enter}");
    const item = screen.getByRole("menuitem", { name: "Hỗ trợ" });
    expect(item).toHaveAttribute("href", "/account/support");
    rerender(<StudentUserMenu session={STUDENT} />);
    expect(item).toHaveAttribute("href", "/#support");
    await user.keyboard("{Escape}");
    expect(trigger).toHaveFocus();
  });

  it("Đăng xuất gọi API rồi về trang chủ /, không về /login (AC-10)", async () => {
    mocks.logoutSession.mockResolvedValue(undefined);
    await openMenu();

    await userEvent.click(screen.getByRole("menuitem", { name: "Đăng xuất" }));

    await waitFor(() => expect(mocks.navigate).toHaveBeenCalledWith("/"));
    expect(mocks.logoutSession).toHaveBeenCalledTimes(1);
    expect(mocks.navigate).not.toHaveBeenCalledWith("/login");
  });

  it("nút mở menu chỉ hiện avatar, không cắt tên đăng nhập dài trên thanh điều hướng; tên đầy đủ nằm trong menu", async () => {
    const longSession = { ...STUDENT, username: "qa1-tsa-prep-176534567890", fullName: "Thí sinh TSA dài" };
    renderWithProviders(<StudentUserMenu session={longSession} navigate={mocks.navigate} />);

    const trigger = screen.getByRole("button", { name: "Menu tài khoản" });
    expect(trigger).not.toHaveTextContent(longSession.username);
    await userEvent.click(trigger);
    expect(screen.getByText("Thí sinh TSA dài")).toBeInTheDocument();
  });

  it("Đăng xuất lỗi thì ở lại trang và báo lỗi", async () => {
    mocks.logoutSession.mockRejectedValue(new ApiStatusError(500, "x"));
    await openMenu();

    await userEvent.click(screen.getByRole("menuitem", { name: "Đăng xuất" }));

    await waitFor(() => expect(mocks.notifyError).toHaveBeenCalledWith("Không đăng xuất được. Hãy thử lại."));
    expect(mocks.navigate).not.toHaveBeenCalled();
  });
});
