import { act, render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { Tooltip } from "./tooltip";

describe("Tooltip", () => {
  it("hiện khi focus bàn phím và ẩn khi rời", async () => {
    render(
      <Tooltip content="Sửa vai trò" delayDuration={0}>
        <button>Mở</button>
      </Tooltip>,
    );
    expect(screen.queryByRole("tooltip")).toBeNull();
    await userEvent.tab();
    expect(await screen.findByRole("tooltip")).toHaveTextContent("Sửa vai trò");
    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("tooltip")).toBeNull();
  });

  it("hiện khi rê chuột", async () => {
    render(
      <Tooltip content="Xóa" delayDuration={0}>
        <button>Mở</button>
      </Tooltip>,
    );
    await userEvent.hover(screen.getByRole("button", { name: "Mở" }));
    expect(await screen.findByRole("tooltip")).toHaveTextContent("Xóa");
  });

  it("không hiện khi focus do chương trình trả về, như sau khi đóng hộp thoại (UNI-2588)", async () => {
    render(
      <Tooltip content="Mở menu điều hướng" delayDuration={0}>
        <button>Menu</button>
      </Tooltip>,
    );
    const button = screen.getByRole("button", { name: "Menu" });
    // Đóng lớp phủ bằng Esc rồi focus về nút đã mở nó.
    await userEvent.keyboard("{Escape}");
    act(() => button.focus());
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(screen.queryByRole("tooltip")).toBeNull();
  });

  it("không hiện khi bấm vào nút (focus theo con trỏ)", async () => {
    render(
      <Tooltip content="Xóa" delayDuration={0}>
        <button>Mở</button>
      </Tooltip>,
    );
    const button = screen.getByRole("button", { name: "Mở" });
    await userEvent.pointer({ keys: "[TouchA]", target: button });
    expect(button).toHaveFocus();
    await new Promise((resolve) => setTimeout(resolve, 20));
    expect(screen.queryByRole("tooltip")).toBeNull();
  });

  it("hiện dần + dịch 2px theo phía trong 150 ms và chỉ gắn hiệu ứng trong motion-safe", async () => {
    render(
      <Tooltip content="Sửa vai trò" delayDuration={0} side="bottom">
        <button>Mở</button>
      </Tooltip>,
    );
    await userEvent.tab();
    const tooltip = await screen.findByRole("tooltip");
    const content = tooltip.closest("[data-state]") as HTMLElement;
    expect(content).toHaveClass(
      "data-[side=top]:[--tooltip-y:2px]",
      "data-[side=bottom]:[--tooltip-y:-2px]",
      "data-[side=left]:[--tooltip-x:2px]",
      "data-[side=right]:[--tooltip-x:-2px]",
      "motion-safe:data-[state=delayed-open]:animate-tooltip-in",
      "motion-safe:data-[state=instant-open]:animate-tooltip-in",
      "motion-safe:data-[state=closed]:animate-tooltip-out",
    );
    const animated = content.className.split(/\s+/).filter((name) => name.includes("animate-"));
    expect(animated.length).toBeGreaterThan(0);
    for (const name of animated) {
      expect(name).toMatch(/^motion-safe:/);
    }
    expect(content.className).not.toContain("motion-reduce:animate-none");
  });
});
