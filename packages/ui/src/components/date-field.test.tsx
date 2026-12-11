import { cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { DateField, DateTimeField } from "./date-field";
import { FormField } from "./form-field";
import { UiStringsProvider } from "./ui-strings";

afterEach(cleanup);

function ControlledDateField({
  initial = "",
  onValue,
  min,
  max,
  required,
}: {
  initial?: string;
  onValue?: (v: string) => void;
  min?: string;
  max?: string;
  required?: boolean;
}) {
  const [value, setValue] = useState(initial);
  return (
    <FormField label="Từ ngày" required={required}>
      {(field) => (
        <DateField
          {...field}
          value={value}
          min={min}
          max={max}
          required={required}
          onChange={(next) => {
            setValue(next);
            onValue?.(next);
          }}
        />
      )}
    </FormField>
  );
}

function ControlledDateTimeField({
  initial = "",
  onValue,
  required,
}: {
  initial?: string;
  onValue?: (v: string) => void;
  required?: boolean;
}) {
  const [value, setValue] = useState(initial);
  return (
    <FormField label="Thời điểm bắt đầu" required={required}>
      {(field) => (
        <DateTimeField
          {...field}
          value={value}
          required={required}
          onChange={(next) => {
            setValue(next);
            onValue?.(next);
          }}
        />
      )}
    </FormField>
  );
}

describe("DateField", () => {
  it("hiển thị dd/mm/yyyy, cho phép gõ tay và phát giá trị ISO yyyy-mm-dd ra ngoài", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateField initial="2026-12-01" onValue={onValue} />);

    const input = screen.getByLabelText("Từ ngày") as HTMLInputElement;
    expect(input.type).toBe("text");
    expect(input.value).toBe("01/12/2026");

    await user.clear(input);
    expect(onValue).toHaveBeenLastCalledWith("");

    await user.type(input, "5/3/2026");
    expect(onValue).toHaveBeenLastCalledWith("2026-03-05");

    await user.tab();
    expect(input.value).toBe("05/03/2026");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("chọn ngày bằng lịch popover và điều hướng bàn phím (mũi tên, Enter, Esc)", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateField initial="2026-12-10" onValue={onValue} />);

    const trigger = screen.getByRole("button", { name: "Mở lịch chọn ngày" });
    await user.click(trigger);

    const dialog = screen.getByRole("dialog", { name: "Chọn ngày" });
    expect(within(dialog).getByText("Tháng 12, 2026")).toBeInTheDocument();

    const day10 = within(dialog).getByRole("button", { name: "10/12/2026" });
    expect(day10).toHaveFocus();

    // Sang phải 1 ngày -> 11/12/2026, nhấn Enter để chọn
    await user.keyboard("{ArrowRight}{Enter}");
    expect(onValue).toHaveBeenLastCalledWith("2026-12-11");
    expect(screen.getByLabelText("Từ ngày")).toHaveValue("11/12/2026");
    expect(screen.queryByRole("dialog", { name: "Chọn ngày" })).not.toBeInTheDocument();

    // Mở lại, bấm Esc đóng và trả tiêu điểm về nút lịch
    await user.click(trigger);
    expect(screen.getByRole("dialog", { name: "Chọn ngày" })).toBeInTheDocument();
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog", { name: "Chọn ngày" })).not.toBeInTheDocument();
    expect(trigger).toHaveFocus();
  });

  it("báo lỗi theo ô khi gõ sai định dạng hoặc ngoài khoảng min/max, không phát giá trị rác", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateField min="2026-12-05" max="2026-12-20" onValue={onValue} />);

    const input = screen.getByLabelText("Từ ngày");
    await user.type(input, "31/02/2026");
    // Chưa hiện lỗi khi đang gõ
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(onValue).not.toHaveBeenCalled();

    // Rời ô -> hiện lỗi
    await user.tab();
    expect(screen.getByRole("alert")).toHaveTextContent("Ngày không hợp lệ (dd/mm/yyyy).");
    expect(input).toHaveAttribute("aria-invalid", "true");

    // Gõ ngày nhỏ hơn min -> vẫn báo lỗi khoảng trên ô nhập và gắn customValidity
    await user.clear(input);
    await user.type(input, "01/12/2026");
    await user.tab();
    expect(screen.getByRole("alert")).toHaveTextContent("Ngày không được trước 05/12/2026.");
    expect((input as HTMLInputElement).validity.customError).toBe(true);

    // Sửa thành ngày hợp lệ -> hết lỗi ngay khi gõ
    await user.clear(input);
    await user.type(input, "12/12/2026");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(onValue).toHaveBeenLastCalledWith("2026-12-12");
  });

  it("hỗ trợ song ngữ tiếng Anh không trộn nhãn", async () => {
    const user = userEvent.setup();
    render(
      <UiStringsProvider locale="en">
        <ControlledDateField initial="2026-12-01" />
      </UiStringsProvider>,
    );

    const trigger = screen.getByRole("button", { name: "Open calendar" });
    await user.click(trigger);

    const dialog = screen.getByRole("dialog", { name: "Choose date" });
    expect(within(dialog).getByText("December 2026")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Today" })).toBeInTheDocument();
  });
});

describe("DateTimeField", () => {
  it("hiển thị và gõ được dd/mm/yyyy HH:mm (24h), chọn lịch + đổi giờ phát yyyy-mm-ddTHH:mm", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateTimeField initial="2026-11-20T08:30" onValue={onValue} />);

    const input = screen.getByLabelText("Thời điểm bắt đầu") as HTMLInputElement;
    expect(input.type).toBe("text");
    expect(input.value).toBe("20/11/2026 08:30");

    await user.clear(input);
    await user.type(input, "25/11/2026 19:45");
    expect(onValue).toHaveBeenLastCalledWith("2026-11-25T19:45");

    // Mở lịch, chọn ngày 28 và đổi giờ thành 00:15
    await user.click(screen.getByRole("button", { name: "Mở lịch chọn ngày" }));
    const dialog = screen.getByRole("dialog", { name: "Chọn ngày" });
    await user.click(within(dialog).getByRole("button", { name: "28/11/2026" }));
    expect(onValue).toHaveBeenLastCalledWith("2026-11-28T19:45");

    await user.selectOptions(within(dialog).getByLabelText("Giờ"), "00");
    await user.selectOptions(within(dialog).getByLabelText("Phút"), "15");
    expect(onValue).toHaveBeenLastCalledWith("2026-11-28T00:15");
    expect(input.value).toBe("28/11/2026 00:15");
  });

  it("báo lỗi khi nhập sai định dạng ngày giờ", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateTimeField onValue={onValue} />);

    const input = screen.getByLabelText("Thời điểm bắt đầu");
    await user.type(input, "20/11/2026 25:99");
    await user.tab();

    expect(screen.getByRole("alert")).toHaveTextContent(
      "Ngày giờ không hợp lệ (dd/mm/yyyy HH:mm).",
    );
    expect(onValue).not.toHaveBeenCalled();
  });
});
