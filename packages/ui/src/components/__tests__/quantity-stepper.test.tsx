import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { QuantityStepper, type QuantityStepperProps } from "../quantity-stepper";

const VI_LABELS = {
  label: "Số lượng Đề A",
  decrementLabel: "Giảm số lượng Đề A",
  incrementLabel: "Tăng số lượng Đề A",
} as const;

const EN_LABELS = {
  label: "Quantity for Exam A",
  decrementLabel: "Decrease quantity for Exam A",
  incrementLabel: "Increase quantity for Exam A",
} as const;

function ControlledStepper(
  props: Omit<QuantityStepperProps, "value" | "onChange"> & {
    initialValue?: number;
    onValueChange?: (value: number) => void;
  },
) {
  const { initialValue = 1, onValueChange, ...rest } = props;
  const [value, setValue] = useState(initialValue);
  return (
    <QuantityStepper
      {...rest}
      value={value}
      onChange={(next) => {
        setValue(next);
        onValueChange?.(next);
      }}
    />
  );
}

describe("QuantityStepper", () => {
  it("clamps button clicks to 1–10 by default and disables boundary buttons", async () => {
    const user = userEvent.setup();
    const onValueChange = vi.fn();
    render(<ControlledStepper initialValue={1} {...VI_LABELS} onValueChange={onValueChange} />);

    const input = screen.getByRole("spinbutton", { name: VI_LABELS.label });
    const dec = screen.getByRole("button", { name: VI_LABELS.decrementLabel });
    const inc = screen.getByRole("button", { name: VI_LABELS.incrementLabel });

    expect(dec).toBeDisabled();
    expect(inc).not.toBeDisabled();
    expect(input).toHaveValue("1");
    expect(input).toHaveAttribute("aria-valuenow", "1");
    expect(input).toHaveAttribute("aria-valuemin", "1");
    expect(input).toHaveAttribute("aria-valuemax", "10");

    await user.click(inc);
    expect(input).toHaveValue("2");
    expect(input).toHaveAttribute("aria-valuenow", "2");
    expect(dec).not.toBeDisabled();

    await user.click(dec);
    expect(input).toHaveValue("1");
    expect(dec).toBeDisabled();

    for (let i = 0; i < 9; i += 1) {
      await user.click(inc);
    }
    expect(input).toHaveValue("10");
    expect(input).toHaveAttribute("aria-valuenow", "10");
    expect(inc).toBeDisabled();
    expect(onValueChange).toHaveBeenLastCalledWith(10);
  });

  it("clamps typed boundaries (0, 11, non-digits) and allows typing valid values including 10", async () => {
    const user = userEvent.setup();
    const onValueChange = vi.fn();
    render(<ControlledStepper initialValue={3} {...VI_LABELS} onValueChange={onValueChange} />);

    const input = screen.getByRole("spinbutton", { name: VI_LABELS.label });

    await user.clear(input);
    await user.type(input, "0");
    expect(input).toHaveValue("1");
    expect(input).toHaveAttribute("aria-valuenow", "1");
    expect(onValueChange).toHaveBeenLastCalledWith(1);

    await user.clear(input);
    await user.type(input, "11");
    expect(input).toHaveValue("10");
    expect(input).toHaveAttribute("aria-valuenow", "10");
    expect(onValueChange).toHaveBeenLastCalledWith(10);

    await user.clear(input);
    await user.type(input, "10");
    expect(input).toHaveValue("10");

    onValueChange.mockClear();
    await user.clear(input);
    await user.type(input, "abc");
    expect(onValueChange).not.toHaveBeenCalled();
    await user.tab();
    expect(input).toHaveValue("10");
    expect(onValueChange).not.toHaveBeenCalled();
  });

  it("supports keyboard ArrowUp, ArrowDown, Home, and End within bounds", async () => {
    const user = userEvent.setup();
    render(<ControlledStepper initialValue={2} min={1} max={10} {...VI_LABELS} />);

    const input = screen.getByRole("spinbutton", { name: VI_LABELS.label });
    await user.click(input);

    await user.keyboard("{ArrowUp}");
    expect(input).toHaveAttribute("aria-valuenow", "3");
    expect(input).toHaveValue("3");

    await user.keyboard("{ArrowDown}{ArrowDown}{ArrowDown}");
    expect(input).toHaveAttribute("aria-valuenow", "1");
    expect(input).toHaveValue("1");

    await user.keyboard("{End}");
    expect(input).toHaveAttribute("aria-valuenow", "10");
    expect(input).toHaveValue("10");

    await user.keyboard("{ArrowUp}");
    expect(input).toHaveAttribute("aria-valuenow", "10");

    await user.keyboard("{Home}");
    expect(input).toHaveAttribute("aria-valuenow", "1");
  });

  it("exposes exact Vietnamese and English accessible names and requires both button labels in TypeScript", () => {
    type MissingDecrement = Omit<QuantityStepperProps, "decrementLabel">;
    type MissingIncrement = Omit<QuantityStepperProps, "incrementLabel">;
    const requireProp = (
      a: MissingDecrement extends QuantityStepperProps ? "optional" : "required",
      b: MissingIncrement extends QuantityStepperProps ? "optional" : "required",
    ) => [a, b];
    expect(requireProp("required", "required")).toEqual(["required", "required"]);

    const onChange = vi.fn();
    const { rerender } = render(<QuantityStepper value={2} onChange={onChange} {...VI_LABELS} />);
    expect(screen.getByRole("spinbutton", { name: VI_LABELS.label })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: VI_LABELS.decrementLabel })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: VI_LABELS.incrementLabel })).toBeInTheDocument();

    rerender(<QuantityStepper value={2} onChange={onChange} {...EN_LABELS} />);
    expect(screen.getByRole("spinbutton", { name: EN_LABELS.label })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: EN_LABELS.decrementLabel })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: EN_LABELS.incrementLabel })).toBeInTheDocument();
  });

  it("expands sm and md button touch targets outward on coarse pointers without overlapping the input", () => {
    const onChange = vi.fn();
    const { rerender } = render(
      <QuantityStepper value={3} size="sm" onChange={onChange} {...VI_LABELS} />,
    );
    const decSm = screen.getByRole("button", { name: VI_LABELS.decrementLabel });
    const incSm = screen.getByRole("button", { name: VI_LABELS.incrementLabel });
    expect(decSm).toHaveClass(
      "relative",
      "w-9",
      "pointer-coarse:after:absolute",
      "pointer-coarse:after:-inset-y-1.25",
      "pointer-coarse:after:-left-2.5",
      "pointer-coarse:after:right-0",
    );
    expect(incSm).toHaveClass(
      "relative",
      "w-9",
      "pointer-coarse:after:absolute",
      "pointer-coarse:after:-inset-y-1.25",
      "pointer-coarse:after:left-0",
      "pointer-coarse:after:-right-2.5",
    );

    rerender(<QuantityStepper value={3} size="md" onChange={onChange} {...VI_LABELS} />);
    const decMd = screen.getByRole("button", { name: VI_LABELS.decrementLabel });
    const incMd = screen.getByRole("button", { name: VI_LABELS.incrementLabel });
    expect(decMd).toHaveClass(
      "relative",
      "w-10",
      "pointer-coarse:after:absolute",
      "pointer-coarse:after:-inset-y-1",
      "pointer-coarse:after:-left-1.25",
      "pointer-coarse:after:right-0",
    );
    expect(incMd).toHaveClass(
      "relative",
      "w-10",
      "pointer-coarse:after:absolute",
      "pointer-coarse:after:-inset-y-1",
      "pointer-coarse:after:left-0",
      "pointer-coarse:after:-right-1.25",
    );
  });

  it("supports disabled state and semantic light/dark tokens", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const { container, rerender } = render(
      <div className="dark">
        <QuantityStepper
          value={4}
          min={1}
          max={5}
          onChange={onChange}
          label="Số đơn vị trả lại"
          decrementLabel="Giảm đơn vị"
          incrementLabel="Tăng đơn vị"
          disabled
        />
      </div>,
    );

    const input = screen.getByRole("spinbutton", { name: "Số đơn vị trả lại" });
    const dec = screen.getByRole("button", { name: "Giảm đơn vị" });
    const inc = screen.getByRole("button", { name: "Tăng đơn vị" });
    expect(input).toBeDisabled();
    expect(dec).toBeDisabled();
    expect(inc).toBeDisabled();
    expect(input).toHaveAttribute("aria-valuenow", "4");
    expect(input).toHaveAttribute("aria-valuemin", "1");
    expect(input).toHaveAttribute("aria-valuemax", "5");

    await user.click(inc);
    expect(onChange).not.toHaveBeenCalled();

    const root = container.querySelector("[data-slot='quantity-stepper']");
    expect(root).not.toBeNull();
    expect(root?.className).toContain("bg-subtle");
    expect(root?.className).toContain("border-border");
    expect(root?.className).toContain("text-text");
    expect(root?.innerHTML).not.toMatch(/#[0-9a-fA-F]{3,6}/);

    rerender(
      <div>
        <QuantityStepper
          value={4}
          min={1}
          max={5}
          onChange={onChange}
          label="Số đơn vị trả lại"
          decrementLabel="Giảm đơn vị"
          incrementLabel="Tăng đơn vị"
        />
      </div>,
    );
    const enabledRoot = container.querySelector("[data-slot='quantity-stepper']");
    expect(enabledRoot?.className).toContain("bg-surface");
    expect(screen.getByRole("spinbutton", { name: "Số đơn vị trả lại" })).not.toBeDisabled();
    expect(screen.getByRole("button", { name: "Tăng đơn vị" })).not.toBeDisabled();
  });
});
