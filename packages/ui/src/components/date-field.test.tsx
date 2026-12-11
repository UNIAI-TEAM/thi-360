import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { DateField, DateTimeField } from "./date-field";
import { FormField } from "./form-field";
import { UiStringsProvider } from "./ui-strings";

afterEach(() => {
  cleanup();
  vi.useRealTimers();
});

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
    <FormField label="Thời điểm bắt đầu" required={required}>
      {(field) => (
        <DateTimeField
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

  it("R1-01: không ghi đè bản đang nhập/xóa/chọn lịch khi bên gọi cập nhật value bất đồng bộ", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();

    function AsyncParent() {
      const [committed, setCommitted] = useState("2026-12-01");
      return (
        <div>
          <FormField label="Từ ngày">
            {(field) => (
              <DateField
                {...field}
                value={committed}
                onChange={(next) => {
                  // Không gọi setCommitted ngay để mô phỏng router.replace bất đồng bộ
                  onChange(next);
                }}
              />
            )}
          </FormField>
          <button type="button" onClick={() => setCommitted("2026-12-15")}>
            Đồng bộ URL
          </button>
          <button type="button" onClick={() => setCommitted("")}>
            Đặt lại ngoài
          </button>
        </div>
      );
    }

    render(<AsyncParent />);
    const input = screen.getByLabelText("Từ ngày") as HTMLInputElement;
    expect(input.value).toBe("01/12/2026");

    // Xóa rỗng khi prop chưa đổi -> textbox giữ rỗng, không bật lại 01/12/2026
    await user.clear(input);
    expect(onChange).toHaveBeenLastCalledWith("");
    expect(input.value).toBe("");

    // Gõ ngày mới khi prop vẫn là 2026-12-01 -> phát 2026-12-05 và giữ nguyên 05/12/2026
    await user.type(input, "05/12/2026");
    expect(onChange).toHaveBeenLastCalledWith("2026-12-05");
    expect(input.value).toBe("05/12/2026");

    // Chọn từ lịch khi prop vẫn chậm -> giữ 15/12/2026
    await user.click(screen.getByRole("button", { name: "Mở lịch chọn ngày" }));
    const dialog = screen.getByRole("dialog", { name: "Chọn ngày" });
    await user.click(within(dialog).getByRole("button", { name: "15/12/2026" }));
    expect(onChange).toHaveBeenLastCalledWith("2026-12-15");
    expect(input.value).toBe("15/12/2026");

    // Khi URL cuối cùng phản hồi 2026-12-15 -> giữ 15/12/2026
    await user.click(screen.getByRole("button", { name: "Đồng bộ URL" }));
    expect(input.value).toBe("15/12/2026");

    // Khi bên ngoài đặt lại về rỗng -> đồng bộ xóa sạch textbox
    await user.click(screen.getByRole("button", { name: "Đặt lại ngoài" }));
    expect(input.value).toBe("");
  });

  it("R1-02: đóng lịch bằng click ô bên ngoài hoặc chuyển focus ra ngoài không cướp tiêu điểm", async () => {
    const user = userEvent.setup();

    function PairedRange() {
      const [from, setFrom] = useState("2026-12-01");
      const [to, setTo] = useState("2026-12-10");
      return (
        <div>
          <FormField label="Từ ngày">
            {(field) => <DateField {...field} value={from} onChange={setFrom} />}
          </FormField>
          <FormField label="Đến ngày">
            {(field) => <DateField {...field} value={to} onChange={setTo} />}
          </FormField>
        </div>
      );
    }

    render(<PairedRange />);
    const triggers = screen.getAllByRole("button", { name: "Mở lịch chọn ngày" });
    const fromTrigger = triggers[0]!;
    const toInput = screen.getByLabelText("Đến ngày") as HTMLInputElement;

    // Mở lịch của Từ ngày rồi click thẳng vào ô Đến ngày
    await user.click(fromTrigger);
    expect(screen.getByRole("dialog", { name: "Chọn ngày" })).toBeInTheDocument();

    await user.click(toInput);
    expect(screen.queryByRole("dialog", { name: "Chọn ngày" })).not.toBeInTheDocument();
    expect(toInput).toHaveFocus();
    expect(fromTrigger).not.toHaveFocus();

    // Gõ tiếp đi thẳng vào ô Đến ngày
    await user.clear(toInput);
    await user.type(toInput, "20/12/2026");
    expect(toInput.value).toBe("20/12/2026");

    // Mở lịch của Từ ngày rồi chuyển focus sang ô bên ngoài -> đóng lịch và giữ tiêu điểm ở ô đích
    await user.click(fromTrigger);
    expect(screen.getByRole("dialog", { name: "Chọn ngày" })).toBeInTheDocument();
    act(() => {
      toInput.focus();
    });
    await waitFor(() => {
      expect(screen.queryByRole("dialog", { name: "Chọn ngày" })).not.toBeInTheDocument();
    });
    expect(toInput).toHaveFocus();
    expect(fromTrigger).not.toHaveFocus();

    // Kiểm tra luồng bàn phím trong popover: Tab vòng trong lịch (Radix FocusScope loop), Esc đóng và trả tiêu điểm về nút lịch
    await user.click(fromTrigger);
    const dialogForKeys = screen.getByRole("dialog", { name: "Chọn ngày" });
    await user.tab();
    expect(dialogForKeys.contains(document.activeElement)).toBe(true);
    await user.keyboard("{Escape}");
    expect(screen.queryByRole("dialog", { name: "Chọn ngày" })).not.toBeInTheDocument();
    expect(fromTrigger).toHaveFocus();
  });

  it("R2-01: resetKey xóa draft đã nhập hoặc chưa hoàn chỉnh kể cả khi prop value giữ nguyên", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();

    function AsyncResettableDate() {
      const [resetKey, setResetKey] = useState(0);
      return (
        <div>
          <FormField label="Từ ngày">
            {(field) => (
              <DateField {...field} value="" resetKey={resetKey} onChange={onChange} />
            )}
          </FormField>
          <button type="button" onClick={() => setResetKey((n) => n + 1)}>
            Xóa bộ lọc
          </button>
        </div>
      );
    }

    render(<AsyncResettableDate />);
    const input = screen.getByLabelText("Từ ngày") as HTMLInputElement;

    // 1. Gõ ngày hợp lệ khi parent chưa phản hồi value (value vẫn là "") -> bấm Xóa bộ lọc xóa sạch textbox
    await user.type(input, "05/12/2026");
    expect(onChange).toHaveBeenLastCalledWith("2026-12-05");
    expect(input.value).toBe("05/12/2026");

    await user.click(screen.getByRole("button", { name: "Xóa bộ lọc" }));
    expect(input.value).toBe("");

    // Gõ lại chính ngày vừa xóa phải phát lại onChange (lastEmittedRef đã reset về "")
    onChange.mockClear();
    await user.type(input, "05/12/2026");
    expect(onChange).toHaveBeenLastCalledWith("2026-12-05");

    // 2. Draft chưa hoàn chỉnh/lỗi khi value vẫn "" -> bấm Xóa bộ lọc xóa sạch textbox và lỗi
    await user.clear(input);
    await user.type(input, "31/02/2026");
    await user.tab();
    expect(screen.getByRole("alert")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Xóa bộ lọc" }));
    expect(input.value).toBe("");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("R1-04: dùng inputMode='text' để bàn phím điện thoại có đủ '/' và hỗ trợ gõ/sửa giữa chuỗi/dán", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateField initial="2026-12-01" onValue={onValue} />);

    const input = screen.getByLabelText("Từ ngày") as HTMLInputElement;
    expect(input.getAttribute("inputmode")).toBe("text");

    await user.clear(input);
    await user.paste("15/08/2026");
    expect(input.value).toBe("15/08/2026");
    expect(onValue).toHaveBeenLastCalledWith("2026-08-15");

    // Sửa giữa chuỗi: đổi tháng 08 -> 09
    input.setSelectionRange(3, 5);
    await user.keyboard("{Backspace}09");
    expect(input.value).toBe("15/09/2026");
    expect(onValue).toHaveBeenLastCalledWith("2026-09-15");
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

  it("R1-01: DateTimeField không ghi đè bản đang nhập/chọn lịch khi parent cập nhật value bất đồng bộ", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();

    render(
      <FormField label="Thời điểm bắt đầu">
        {(field) => (
          <DateTimeField {...field} value="2026-12-01T08:00" onChange={onChange} />
        )}
      </FormField>,
    );

    const input = screen.getByLabelText("Thời điểm bắt đầu") as HTMLInputElement;
    expect(input.value).toBe("01/12/2026 08:00");

    await user.clear(input);
    expect(onChange).toHaveBeenLastCalledWith("");
    expect(input.value).toBe("");

    await user.type(input, "05/12/2026 14:30");
    expect(onChange).toHaveBeenLastCalledWith("2026-12-05T14:30");
    expect(input.value).toBe("05/12/2026 14:30");

    // Mở lịch và đổi giờ khi prop vẫn là 2026-12-01T08:00 -> giữ ngày 05/12/2026
    await user.click(screen.getByRole("button", { name: "Mở lịch chọn ngày" }));
    const dialog = screen.getByRole("dialog", { name: "Chọn ngày" });
    await user.selectOptions(within(dialog).getByLabelText("Giờ"), "16");
    expect(onChange).toHaveBeenLastCalledWith("2026-12-05T16:30");
    expect(input.value).toBe("05/12/2026 16:30");
  });

  it("R1-03: DateTimeField kiểm tra đầy đủ phần giờ trong min/max khi gõ tay, chọn lịch/giờ và bấm Bây giờ", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();

    // Giả lập hiện tại là 11/12/2026 11:00 giờ Việt Nam (04:00Z), trước min 12:00 cùng ngày
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.setSystemTime(new Date("2026-12-11T04:00:00Z"));

    render(
      <ControlledDateTimeField
        min="2026-12-11T12:00"
        max="2026-12-11T18:30"
        onValue={onValue}
      />,
    );

    const input = screen.getByLabelText("Thời điểm bắt đầu") as HTMLInputElement;

    // Cùng ngày nhưng trước giờ min -> không hợp lệ
    await user.type(input, "11/12/2026 09:00");
    expect(input.validity.valid).toBe(false);
    await user.tab();
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Thời điểm không được trước 11/12/2026 12:00.",
    );

    // Đúng cận dưới 12:00 -> hợp lệ
    await user.clear(input);
    await user.type(input, "11/12/2026 12:00");
    expect(input.validity.valid).toBe(true);
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();

    // Đúng cận trên 18:30 -> hợp lệ
    await user.clear(input);
    await user.type(input, "11/12/2026 18:30");
    expect(input.validity.valid).toBe(true);
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();

    // Cùng ngày nhưng sau giờ max 18:31 -> không hợp lệ
    await user.clear(input);
    await user.type(input, "11/12/2026 18:31");
    expect(input.validity.valid).toBe(false);
    await user.tab();
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Thời điểm không được sau 11/12/2026 18:30.",
    );

    // Mở popover: giờ ngoài [12..18] bị vô hiệu, phút > 30 ở 18h bị vô hiệu, nút Bây giờ (11:00 VN) bị vô hiệu
    await user.click(screen.getByRole("button", { name: "Mở lịch chọn ngày" }));
    const dialog = screen.getByRole("dialog", { name: "Chọn ngày" });
    const hourSelect = within(dialog).getByLabelText("Giờ") as HTMLSelectElement;
    const minuteSelect = within(dialog).getByLabelText("Phút") as HTMLSelectElement;

    expect((within(hourSelect).getByRole("option", { name: "11" }) as HTMLOptionElement).disabled).toBe(true);
    expect((within(hourSelect).getByRole("option", { name: "12" }) as HTMLOptionElement).disabled).toBe(false);
    expect((within(hourSelect).getByRole("option", { name: "18" }) as HTMLOptionElement).disabled).toBe(false);
    expect((within(hourSelect).getByRole("option", { name: "19" }) as HTMLOptionElement).disabled).toBe(true);
    expect((within(minuteSelect).getByRole("option", { name: "30" }) as HTMLOptionElement).disabled).toBe(false);
    expect((within(minuteSelect).getByRole("option", { name: "31" }) as HTMLOptionElement).disabled).toBe(true);
    expect(within(dialog).getByRole("button", { name: "Bây giờ" })).toBeDisabled();

    // Chọn ngày 11/12/2026 từ lịch khi giờ đang là 18:31 -> tự kẹp về cận hợp lệ 18:30
    await user.click(within(dialog).getByRole("button", { name: "11/12/2026" }));
    expect(onValue).toHaveBeenLastCalledWith("2026-12-11T18:30");
    expect(input.value).toBe("11/12/2026 18:30");
    expect(input.validity.valid).toBe(true);
  });

  it("R1-03 (en): thông báo lỗi min/max có đủ mốc ngày-giờ bằng tiếng Anh", async () => {
    const user = userEvent.setup();
    render(
      <UiStringsProvider locale="en">
        <ControlledDateTimeField min="2026-12-11T12:00" max="2026-12-11T18:00" />
      </UiStringsProvider>,
    );

    const input = screen.getByLabelText("Thời điểm bắt đầu") as HTMLInputElement;
    await user.type(input, "11/12/2026 09:00");
    await user.tab();
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Date and time must not be before 11/12/2026 12:00.",
    );
  });

  it("R1-04: DateTimeField dùng inputMode='text' để nhập được '/', khoảng trắng và ':' trên điện thoại", async () => {
    const user = userEvent.setup();
    const onValue = vi.fn();
    render(<ControlledDateTimeField onValue={onValue} />);

    const input = screen.getByLabelText("Thời điểm bắt đầu") as HTMLInputElement;
    expect(input.getAttribute("inputmode")).toBe("text");

    await user.click(input);
    await user.paste("11/12/2026 14:45");
    expect(input.value).toBe("11/12/2026 14:45");
    expect(onValue).toHaveBeenLastCalledWith("2026-12-11T14:45");
  });
});
