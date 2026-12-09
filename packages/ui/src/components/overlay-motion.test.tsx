import { readFileSync } from "node:fs";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { Combobox, ComboboxMenu } from "./combobox";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "./dialog";
import { Drawer, DrawerContent, DrawerDescription, DrawerTitle } from "./drawer";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "./dropdown-menu";
import { HelpPopover } from "./help-popover";
import { Select } from "./select";
import { Tooltip } from "./tooltip";

/*
 * U-13. Trước đây: `data-[state=open]:animate-* motion-reduce:animate-none`. CSS sinh ra (Tailwind 4.3.5 đang cài):
 *   .data-\[state\=open\]\:animate-dialog-in[data-state="open"] { animation: … }        độ ưu tiên (0,2,0)
 *   @media (prefers-reduced-motion: reduce) { .motion-reduce\:animate-none { animation: none } }   (0,1,0)
 * nên lệnh hủy không bao giờ thắng. Nay mọi lớp `animate-*` của lớp phủ nằm trong `motion-safe:`, tức
 *   @media (prefers-reduced-motion: no-preference) { .motion-safe\:data-…[data-state="open"] { animation: … } }
 * và khi người dùng bật giảm chuyển động thì không còn khai báo `animation` nào áp dụng.
 * jsdom không áp CSS của Tailwind, nên ở đây kiểm hợp đồng lớp: không lớp `animate-*` nào đứng ngoài `motion-safe:`.
 */
function expectAnimationsOptIn(element: Element | null) {
  expect(element).not.toBeNull();
  const animated = (element as Element).className.split(/\s+/).filter((name) => name.includes("animate-"));
  expect(animated.length).toBeGreaterThan(0);
  for (const name of animated) {
    expect(name, `${name} phải nằm trong motion-safe:`).toMatch(/^motion-safe:/);
  }
  expect((element as Element).className).not.toContain("motion-reduce:animate-none");
}

describe("lớp phủ tôn trọng prefers-reduced-motion (U-13) và dùng token chuyển động (UNI-3091)", () => {
  it("Dialog và nền mờ: hiệu ứng mở/đóng chỉ khai báo trong motion-safe", async () => {
    render(
      <Dialog open onOpenChange={() => {}}>
        <DialogContent closeLabel="Đóng">
          <DialogTitle>Tiêu đề</DialogTitle>
          <DialogDescription>Mô tả</DialogDescription>
        </DialogContent>
      </Dialog>,
    );
    const dialog = await screen.findByRole("dialog");
    expectAnimationsOptIn(dialog);
    expect(dialog).toHaveClass(
      "motion-safe:data-[state=open]:animate-dialog-in",
      "motion-safe:data-[state=closed]:animate-dialog-out",
    );
    const overlay = document.querySelector(".bg-overlay");
    expectAnimationsOptIn(overlay);
    expect(overlay).toHaveClass(
      "motion-safe:data-[state=open]:animate-fade-in",
      "motion-safe:data-[state=closed]:animate-fade-out",
    );
  });

  it("Drawer: hiệu ứng trượt chỉ khai báo trong motion-safe", async () => {
    render(
      <Drawer open onOpenChange={() => {}}>
        <DrawerContent closeLabel="Đóng">
          <DrawerTitle>Chi tiết</DrawerTitle>
          <DrawerDescription>Mô tả</DrawerDescription>
        </DrawerContent>
      </Drawer>,
    );
    const drawer = await screen.findByRole("dialog");
    expectAnimationsOptIn(drawer);
    expect(drawer).toHaveClass(
      "motion-safe:data-[state=open]:animate-drawer-in",
      "motion-safe:data-[state=closed]:animate-drawer-out",
    );
  });

  it("DropdownMenu: mở từ chỗ bấm (transform-origin), snappy, thoát nhanh và chỉ trong motion-safe", async () => {
    render(
      <DropdownMenu>
        <DropdownMenuTrigger>Thao tác</DropdownMenuTrigger>
        <DropdownMenuContent>
          <DropdownMenuItem>Sửa</DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>,
    );
    await userEvent.click(screen.getByRole("button", { name: "Thao tác" }));
    const menu = await screen.findByRole("menu");

    expectAnimationsOptIn(menu);
    expect(menu).toHaveClass(
      "origin-(--radix-dropdown-menu-content-transform-origin)",
      "motion-safe:data-[state=open]:animate-popover-in",
      "motion-safe:data-[state=closed]:animate-popover-out",
    );
  });

  it("Select: mở từ chỗ bấm theo popover-in/out trong motion-safe", async () => {
    render(
      <Select
        aria-label="Trạng thái"
        options={[
          { value: "a", label: "Hoạt động" },
          { value: "b", label: "Khóa" },
        ]}
      />,
    );
    await userEvent.click(screen.getByRole("combobox", { name: "Trạng thái" }));
    const listbox = await screen.findByRole("listbox");
    const content = listbox.closest("[data-state]");
    expectAnimationsOptIn(content);
    expect(content).toHaveClass(
      "origin-(--radix-select-content-transform-origin)",
      "motion-safe:data-[state=open]:animate-popover-in",
      "motion-safe:data-[state=closed]:animate-popover-out",
    );
  });

  it("Combobox và ComboboxMenu: mở từ chỗ bấm theo popover-in/out trong motion-safe", async () => {
    const options = [
      { value: "a", label: "Toán" },
      { value: "b", label: "Văn" },
    ];
    const { unmount } = render(<Combobox aria-label="Môn" options={options} />);
    await userEvent.click(screen.getByRole("combobox", { name: "Môn" }));
    const comboContent = (await screen.findByRole("listbox")).parentElement;
    expectAnimationsOptIn(comboContent);
    expect(comboContent).toHaveClass(
      "origin-(--radix-popover-content-transform-origin)",
      "motion-safe:data-[state=open]:animate-popover-in",
      "motion-safe:data-[state=closed]:animate-popover-out",
    );
    unmount();

    render(
      <ComboboxMenu
        aria-label="Thêm môn"
        options={options}
        onSelect={() => {}}
        trigger={<button type="button">Thêm môn</button>}
      />,
    );
    await userEvent.click(screen.getByRole("button", { name: "Thêm môn" }));
    const menuContent = (await screen.findByRole("listbox")).parentElement;
    expectAnimationsOptIn(menuContent);
    expect(menuContent).toHaveClass(
      "origin-(--radix-popover-content-transform-origin)",
      "motion-safe:data-[state=open]:animate-popover-in",
      "motion-safe:data-[state=closed]:animate-popover-out",
    );
  });

  it("HelpPopover: mở từ chỗ bấm theo popover-in/out trong motion-safe", async () => {
    render(
      <HelpPopover label="Trạng thái kiểm nguồn" description="Đã kiểm tra đủ câu hỏi.">
        <span>Đã kiểm tra</span>
      </HelpPopover>,
    );
    await userEvent.click(screen.getByRole("button", { name: "Trạng thái kiểm nguồn" }));
    const popover = await screen.findByRole("dialog", { name: "Trạng thái kiểm nguồn" });
    expectAnimationsOptIn(popover);
    expect(popover).toHaveClass(
      "origin-(--radix-popover-content-transform-origin)",
      "motion-safe:data-[state=open]:animate-popover-in",
      "motion-safe:data-[state=closed]:animate-popover-out",
    );
  });

  it("Tooltip: hiệu ứng hiện dần chỉ khai báo trong motion-safe", async () => {
    render(
      <Tooltip content="Sửa vai trò" delayDuration={0}>
        <button>Mở</button>
      </Tooltip>,
    );
    await userEvent.tab();
    const tooltip = await screen.findByRole("tooltip");
    const content = tooltip.closest("[data-state]");
    expectAnimationsOptIn(content);
    expect(content).toHaveClass("motion-safe:data-[state=delayed-open]:animate-tooltip-in");
  });

  it("tokens.css: keyframe overlay dùng token lò xo smooth/snappy và thoát nhanh với --ease-in", () => {
    const css = readFileSync("src/styles/tokens.css", "utf8");
    expect(css).toContain("--animate-dialog-in: dialog-in var(--duration-spring-smooth) var(--ease-spring-smooth);");
    expect(css).toContain("--animate-dialog-out: dialog-out var(--duration-fast) var(--ease-in) forwards;");
    expect(css).toContain("--animate-drawer-in: drawer-in var(--duration-spring-smooth) var(--ease-spring-smooth);");
    expect(css).toContain("--animate-drawer-out: drawer-out var(--duration-base) var(--ease-in) forwards;");
    expect(css).toContain("--animate-drawer-in-left: drawer-in-left var(--duration-spring-smooth) var(--ease-spring-smooth);");
    expect(css).toContain("--animate-drawer-out-left: drawer-out-left var(--duration-base) var(--ease-in) forwards;");
    expect(css).toContain("--animate-popover-in: popover-in var(--duration-spring-snappy) var(--ease-spring-snappy);");
    expect(css).toContain("--animate-popover-out: popover-out var(--duration-fast) var(--ease-in) forwards;");
    expect(css).not.toContain("submenu-in");
    expect(css).toContain("--animate-fade-in: fade-in var(--duration-base) var(--ease-out);");
    expect(css).toContain("--animate-fade-out: fade-out var(--duration-fast) var(--ease-in) forwards;");
    expect(css).toContain("--animate-content-in: fade-in var(--duration-fast) var(--ease-out);");
  });
});
