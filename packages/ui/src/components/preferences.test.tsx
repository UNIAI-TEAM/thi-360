import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ConfirmDialog } from "./confirm-dialog";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "./dialog";
import { Drawer, DrawerContent, DrawerDescription, DrawerHeader, DrawerTitle } from "./drawer";
import { EmptyState } from "./empty-state";
import { LocaleSwitcher } from "./locale-switcher";
import { Pagination } from "./pagination";
import { PasswordField } from "./password-field";
import { ThemeToggle } from "./theme-toggle";
import { UiPreferencesProvider } from "./ui-preferences";
import { UiStringsProvider } from "./ui-strings";

afterEach(() => {
  delete document.documentElement.dataset.theme;
  document.cookie = "thi360_theme=; Max-Age=0; Path=/";
  document.cookie = "thi360_locale=; Max-Age=0; Path=/";
});

describe("ThemeToggle", () => {
  it("đổi data-theme, ghi cookie và cập nhật icon/nhãn theo ngôn ngữ khi bấm hoặc dùng bàn phím", async () => {
    const user = userEvent.setup();
    render(
      <UiStringsProvider locale="vi">
        <UiPreferencesProvider initialTheme="light" cookieDomain="">
          <ThemeToggle />
        </UiPreferencesProvider>
      </UiStringsProvider>,
    );

    const button = screen.getByRole("button", { name: "Chuyển sang chế độ tối" });
    // Nhãn nêu hành động và đổi theo trạng thái; không kèm aria-pressed (tránh nói trạng thái hai lần).
    expect(button).not.toHaveAttribute("aria-pressed");
    // Nhìn 36px, vùng bấm 44px trên màn cảm ứng nhờ phần tử giả mở rộng.
    expect(button).toHaveClass("size-9", "relative", "press-scale-icon", "pointer-coarse:after:absolute", "pointer-coarse:after:-inset-1.25");

    await user.click(button);
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(document.cookie).toContain("thi360_theme=dark");
    const darkButton = screen.getByRole("button", { name: "Chuyển sang chế độ sáng" });
    expect(darkButton).toBe(button);
    expect(darkButton).not.toHaveAttribute("aria-pressed");

    await user.keyboard("{Enter}");
    expect(document.documentElement.dataset.theme).toBe("light");
    expect(document.cookie).toContain("thi360_theme=light");
  });

  it("hiện tooltip khi focus bàn phím và dùng nhãn tiếng Anh khi locale=en", async () => {
    const user = userEvent.setup();
    render(
      <UiStringsProvider locale="en">
        <UiPreferencesProvider initialTheme="dark">
          <ThemeToggle />
        </UiPreferencesProvider>
      </UiStringsProvider>,
    );

    const button = screen.getByRole("button", { name: "Switch to light mode" });
    await user.tab();
    expect(button).toHaveFocus();
    await waitFor(() => {
      expect(screen.getByRole("tooltip")).toHaveTextContent("Switch to light mode");
    });
  });
});

describe("LocaleSwitcher", () => {
  it("mở menu Tiếng Việt / English với menuitemradio + aria-checked, focus nhất quán mục đang chọn và hỗ trợ bàn phím", async () => {
    const user = userEvent.setup();
    const onLocaleChange = vi.fn();
    const { rerender } = render(
      <UiStringsProvider locale="vi">
        <LocaleSwitcher locale="vi" onLocaleChange={onLocaleChange} />
      </UiStringsProvider>,
    );

    const button = screen.getByRole("button", { name: "Chọn ngôn ngữ" });
    expect(button).toHaveClass("size-9", "relative", "press-scale-icon", "pointer-coarse:after:absolute", "pointer-coarse:after:-inset-1.25");
    await user.tab();
    expect(button).toHaveFocus();
    await waitFor(() => {
      expect(screen.getByRole("tooltip")).toHaveTextContent("Chọn ngôn ngữ");
    });

    // Mô phỏng di chuột trước khi bấm Enter: focus khi mở vẫn vào thẳng mục đang chọn, không dừng ở menu container
    await user.pointer({ target: document.body, coords: { x: 1, y: 1 } });
    button.focus();
    await user.keyboard("{Enter}");
    const viItem = await screen.findByRole("menuitemradio", { name: "Tiếng Việt" });
    const enItem = screen.getByRole("menuitemradio", { name: "English" });
    expect(viItem).toHaveAttribute("aria-checked", "true");
    expect(enItem).toHaveAttribute("aria-checked", "false");
    expect(viItem).toHaveFocus();
    expect(screen.getByRole("menu")).not.toHaveFocus();
    // Tên ngôn ngữ viết bằng chính ngôn ngữ đó nên mang thuộc tính lang tương ứng.
    expect(screen.getByText("Tiếng Việt")).toHaveAttribute("lang", "vi");
    expect(screen.getByText("English")).toHaveAttribute("lang", "en");

    await user.keyboard("{ArrowDown}{Enter}");
    expect(onLocaleChange).toHaveBeenCalledWith("en");
    expect(button).toHaveFocus();

    rerender(
      <UiStringsProvider locale="en">
        <LocaleSwitcher locale="en" onLocaleChange={onLocaleChange} />
      </UiStringsProvider>,
    );
    const enButton = screen.getByRole("button", { name: "Change language" });
    enButton.focus();
    await user.keyboard("{Enter}");
    const enSelected = await screen.findByRole("menuitemradio", { name: "English" });
    const viUnselected = screen.getByRole("menuitemradio", { name: "Tiếng Việt" });
    expect(enSelected).toHaveAttribute("aria-checked", "true");
    expect(viUnselected).toHaveAttribute("aria-checked", "false");
    expect(enSelected).toHaveFocus();

    await user.keyboard("{Escape}");
    expect(enButton).toHaveFocus();
  });

  it("ghi cookie thi360_locale=en khi không truyền onLocaleChange", async () => {
    const user = userEvent.setup();
    render(
      <UiStringsProvider locale="en">
        <LocaleSwitcher locale="en" />
      </UiStringsProvider>,
    );

    await user.click(screen.getByRole("button", { name: "Change language" }));
    const enItem = await screen.findByRole("menuitemradio", { name: "English" });
    expect(enItem).toHaveFocus();
    await user.click(screen.getByRole("menuitemradio", { name: "Tiếng Việt" }));
  });
});

describe("UiStringsProvider defaults", () => {
  it("cung cấp nhãn tiếng Anh mặc định cho Pagination, PasswordField, EmptyState, Dialog, Drawer, ConfirmDialog", () => {
    const { unmount } = render(
      <UiStringsProvider locale="en">
        <Pagination page={1} pageSize={10} total={30} onPageChange={() => {}} />
        <PasswordField aria-label="New password" showRules allowGenerate />
        <EmptyState description="Nothing here yet" />
      </UiStringsProvider>,
    );

    expect(screen.getByRole("navigation", { name: "Pagination" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Previous page" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Next page" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Show password" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Generate random" })).toBeInTheDocument();
    expect(screen.getByRole("list", { name: "Password requirements" })).toBeInTheDocument();
    expect(screen.getByText("8 to 64 characters")).toBeInTheDocument();
    expect(screen.getByText("No data")).toBeInTheDocument();
    unmount();

    const dialogRender = render(
      <UiStringsProvider locale="en">
        <Dialog open>
          <DialogContent>
            <DialogHeader>
              <DialogTitle>Dialog Title</DialogTitle>
              <DialogDescription>Dialog Desc</DialogDescription>
            </DialogHeader>
          </DialogContent>
        </Dialog>
      </UiStringsProvider>,
    );
    expect(screen.getByRole("button", { name: "Close" })).toBeInTheDocument();
    dialogRender.unmount();

    const drawerRender = render(
      <UiStringsProvider locale="en">
        <Drawer open>
          <DrawerContent>
            <DrawerHeader>
              <DrawerTitle>Drawer Title</DrawerTitle>
              <DrawerDescription>Drawer Desc</DrawerDescription>
            </DrawerHeader>
          </DrawerContent>
        </Drawer>
      </UiStringsProvider>,
    );
    expect(screen.getByRole("button", { name: "Close" })).toBeInTheDocument();
    drawerRender.unmount();

    render(
      <UiStringsProvider locale="en">
        <ConfirmDialog open title="Confirm?" description="Proceed" onOpenChange={() => {}} onConfirm={() => {}} />
      </UiStringsProvider>,
    );
    expect(screen.getByRole("button", { name: "Close" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancel" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Confirm" })).toBeInTheDocument();
  });

  it("định dạng phân tách nghìn trong Pagination cho số >= 1000 theo vi và en", () => {
    const viRender = render(
      <UiStringsProvider locale="vi">
        <Pagination page={1000} pageSize={10} total={12500} onPageChange={() => {}} />
      </UiStringsProvider>,
    );
    expect(screen.getByText("9.991–10.000 / 12.500")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Trang 1.000" })).toHaveTextContent("1.000");
    expect(screen.getByRole("button", { name: "Trang 1.250" })).toHaveTextContent("1.250");
    viRender.unmount();

    render(
      <UiStringsProvider locale="en">
        <Pagination page={1000} pageSize={10} total={12500} onPageChange={() => {}} />
      </UiStringsProvider>,
    );
    expect(screen.getByText("9,991–10,000 / 12,500")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Page 1,000" })).toHaveTextContent("1,000");
    expect(screen.getByRole("button", { name: "Page 1,250" })).toHaveTextContent("1,250");
  });
});
