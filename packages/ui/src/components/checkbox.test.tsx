import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { Checkbox } from "./checkbox";

describe("Checkbox", () => {
  it("bấm để chọn rồi bỏ chọn, báo giá trị mới", async () => {
    const onCheckedChange = vi.fn();
    render(<Checkbox aria-label="Chọn dòng" onCheckedChange={onCheckedChange} />);
    const box = screen.getByRole("checkbox", { name: "Chọn dòng" });
    await userEvent.click(box);
    expect(box).toBeChecked();
    await userEvent.click(box);
    expect(box).not.toBeChecked();
    expect(onCheckedChange.mock.calls.map(([value]) => value)).toEqual([true, false]);
  });

  it("chọn một phần: aria-checked=mixed", () => {
    render(<Checkbox aria-label="Chọn tất cả" checked="indeterminate" />);
    expect(screen.getByRole("checkbox", { name: "Chọn tất cả" })).toBePartiallyChecked();
  });

  it("bị khóa thì không đổi", async () => {
    const onCheckedChange = vi.fn();
    render(<Checkbox aria-label="Chọn dòng" disabled onCheckedChange={onCheckedChange} />);
    await userEvent.click(screen.getByRole("checkbox", { name: "Chọn dòng" }));
    expect(onCheckedChange).not.toHaveBeenCalled();
  });

  it("vẽ nét dấu tích trong motion-safe khi người dùng chọn, không chạy hiệu ứng lúc tải trang đã chọn sẵn", async () => {
    render(
      <>
        <Checkbox aria-label="Mới chọn" />
        <Checkbox aria-label="Đã chọn sẵn" defaultChecked />
      </>,
    );

    const preset = screen.getByRole("checkbox", { name: "Đã chọn sẵn" });
    expect(preset).not.toHaveAttribute("data-animate-check");

    const fresh = screen.getByRole("checkbox", { name: "Mới chọn" });
    expect(fresh).toHaveClass("duration-(--duration-fast)", "ease-(--ease-out)", "motion-reduce:transition-none");
    await userEvent.click(fresh);
    expect(fresh).toHaveAttribute("data-animate-check", "true");

    const path = fresh.querySelector("svg path");
    expect(path).not.toBeNull();
    expect(path).toHaveAttribute("pathLength", "1");
    expect(path).toHaveClass("motion-safe:group-data-[animate-check=true]:animate-check-draw");
    // Lớp animate chỉ nằm trong motion-safe (giảm chuyển động hiện đủ nét ngay).
    const animated = (path?.getAttribute("class") ?? "").split(/\s+/).filter((c) => c.includes("animate-"));
    expect(animated).toEqual(["motion-safe:group-data-[animate-check=true]:animate-check-draw"]);
  });
});
