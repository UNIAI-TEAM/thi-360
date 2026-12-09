import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { Chip } from "./chip";

describe("Chip", () => {
  it("chip lọc là nút bật/tắt, aria-pressed theo selected", async () => {
    const onClick = vi.fn();
    const { rerender } = render(<Chip onClick={onClick}>Đang hoạt động</Chip>);
    const chip = screen.getByRole("button", { name: "Đang hoạt động" });
    expect(chip).toHaveAttribute("aria-pressed", "false");
    await userEvent.click(chip);
    expect(onClick).toHaveBeenCalledTimes(1);

    rerender(
      <Chip selected onClick={onClick}>
        Đang hoạt động
      </Chip>,
    );
    expect(screen.getByRole("button", { name: "Đang hoạt động" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
  });

  it("cao 32px (admin) mặc định, 40px với size md", () => {
    render(
      <>
        <Chip>Nhỏ</Chip>
        <Chip size="md">Lớn</Chip>
      </>,
    );
    expect(screen.getByRole("button", { name: "Nhỏ" })).toHaveClass("h-8");
    expect(screen.getByRole("button", { name: "Lớn" })).toHaveClass("h-10");
  });

  it("chip nhỏ chỉ hiển thị, không phải nút", () => {
    render(<Chip variant="tag">Toán</Chip>);
    expect(screen.getByText("Toán")).toBeInTheDocument();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("chấm màu giấu khỏi trình đọc màn hình", () => {
    render(<Chip dotClassName="bg-accent-500">Cam</Chip>);
    expect(screen.getByRole("button", { name: "Cam" }).querySelector("[aria-hidden]")).not.toBeNull();
  });

  it("chip lọc đang chọn: chấm đổi sang màu on-primary để không chìm vào nền primary-fill", () => {
    render(
      <Chip selected dotClassName="bg-primary-600">
        Đang chọn
      </Chip>,
    );
    const chip = screen.getByRole("button", { name: "Đang chọn" });
    const dot = chip.querySelector("[aria-hidden]");
    expect(chip).toHaveClass("group", "aria-pressed:bg-primary-fill");
    expect(dot).toHaveClass("group-aria-pressed:bg-on-primary");
    // Lớp đổi màu phải đứng sau lớp nền của bên gọi để thắng khi cùng áp dụng.
    const classes = dot?.className.split(" ") ?? [];
    expect(classes.indexOf("group-aria-pressed:bg-on-primary")).toBeGreaterThan(
      classes.indexOf("bg-primary-600"),
    );
  });

  it("chip lọc dùng tiện ích nhấn xuống press-scale và chấm đổi màu theo token; chip tag giữ tĩnh", () => {
    render(
      <>
        <Chip dotClassName="bg-primary-600">Lọc</Chip>
        <Chip variant="tag">Nhãn</Chip>
      </>,
    );
    const filter = screen.getByRole("button", { name: "Lọc" });
    const dot = filter.querySelector("[aria-hidden]");
    const tag = screen.getByText("Nhãn");
    expect(filter).toHaveClass("press-scale");
    expect(dot).toHaveClass("duration-(--duration-fast)", "ease-(--ease-out)", "motion-reduce:transition-none");
    expect(tag).not.toHaveClass("press-scale");
  });
});
