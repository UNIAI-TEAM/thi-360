import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { QuantityStepper, type QuantityStepperProps } from "../quantity-stepper";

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
    render(<ControlledStepper initialValue={1} label="Số lượng Đề A" onValueChange={onValueChange} />);

    const input = screen.getByRole("spinbutton", { name: "Số lượng Đề A" });
    const dec = screen.getByRole("button", { name: "Decrease Số lượng Đề A" });
    const inc = screen.getByRole("button", { name: "Increase Số lượng Đề A" });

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
    render(<ControlledStepper initialValue={3} label="Số lượng" onValueChange={onValueChange} />);

    const input = screen.getByRole("spinbutton", { name: "Số lượng" });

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
    render(<ControlledStepper initialValue={2} min={1} max={10} label="Số lượng đề" />);

    const input = screen.getByRole("spinbutton", { name: "Số lượng đề" });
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

  it("exposes required label, custom button labels, disabled state, and semantic light/dark tokens", async () => {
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
        />
      </div>,
    );
    const enabledRoot = container.querySelector("[data-slot='quantity-stepper']");
    expect(enabledRoot?.className).toContain("bg-surface");
    expect(screen.getByRole("spinbutton", { name: "Số đơn vị trả lại" })).not.toBeDisabled();
    expect(screen.getByRole("button", { name: "Increase Số đơn vị trả lại" })).not.toBeDisabled();
  });
});
