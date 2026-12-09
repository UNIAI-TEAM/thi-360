"use client";

import { cn, Input, type InputProps } from "@thi360/ui";
import { useState } from "react";
import { type BudgetCell, useAcceptWhenAllowed } from "./difficulty-budget-cells";

const INTEGER = /^\d+$/;
const DECIMAL = /^\d+([.,]\d{1,2})?$/;

/** Đọc chữ đã gõ thành số: ô trống là 0; sai định dạng trả `null`. */
export function parseNumberText(text: string, allowDecimal: boolean): number | null {
  const trimmed = text.trim();
  if (trimmed === "") return 0;
  if (!(allowDecimal ? DECIMAL : INTEGER).test(trimmed)) return null;
  return Number(trimmed.replace(",", "."));
}

/** Đọc chữ tỷ lệ % trong đoạn 0–100; ngoài khoảng hoặc sai định dạng trả `null`. */
export function parsePercentText(text: string): number | null {
  const parsed = parseNumberText(text, true);
  return parsed !== null && parsed >= 0 && parsed <= 100 ? parsed : null;
}

/** Chuỗi hiển thị của số theo dấu phẩy thập phân; `null` (ô để trống) là chuỗi rỗng. */
export function formatNumberText(value: number | null): string {
  return value === null ? "" : String(value).replace(".", ",");
}

type BlockNumberInputProps = Omit<InputProps, "value" | "onChange" | "type" | "inputMode"> & {
  value: number;
  onValueChange: (value: number) => void;
  /** Cho nhập số thập phân (tỷ lệ %), tối đa hai chữ số sau dấu phẩy. */
  allowDecimal?: boolean;
  /** Giới hạn dưới cho giá trị hợp lệ (khi đặt `>= 1`, ô trống không gửi `0` mà báo lỗi nhập). */
  min?: number;
  /** Báo chữ gõ sai định dạng (để hiện lỗi ở ô hoặc bảng). */
  onInvalidChange?: (invalid: boolean, text: string) => void;
  /** Ngân sách độ khó của ô: giá trị vượt không ghi, chữ đã gõ giữ ở nhập thô. */
  budget?: BudgetCell;
  /** Chữ sai đang giữ ở bộ nhập thô (R-15): hiện lại khi ô dựng lại, thay cho số đã lưu. */
  rawText?: string;
};

export function BlockNumberInput({
  value,
  onValueChange,
  allowDecimal = false,
  min,
  onInvalidChange,
  budget,
  rawText,
  className,
  ...props
}: BlockNumberInputProps) {
  const [text, setText] = useState(() => budget?.raw ?? rawText ?? formatNumberText(value));
  const [lastValue, setLastValue] = useState(value);
  const parse = (raw: string): number | null => {
    if (min !== undefined && min > 0 && raw.trim() === "") return null;
    const n = parseNumberText(raw, allowDecimal);
    if (n === null) return null;
    if (min !== undefined && n < min) return null;
    return n;
  };
  const parsed = parse(text);
  // Giá trị đổi từ bên ngoài (quy đổi, hoàn tác): hiện giá trị mới thay cho chữ cũ.
  if (value !== lastValue) {
    setLastValue(value);
    if (parsed !== value) setText(formatNumberText(value));
  }
  const invalid = parsed === null;
  useAcceptWhenAllowed(budget, parsed ?? undefined, (accepted) => onValueChange(accepted ?? 0));

  return (
    <Input
      {...props}
      type="text"
      inputMode={allowDecimal ? "decimal" : "numeric"}
      autoComplete="off"
      value={text}
      aria-invalid={invalid || budget?.error || props["aria-invalid"] ? true : undefined}
      className={cn("text-right tabular-nums", className)}
      onChange={(event) => {
        const next = event.target.value;
        setText(next);
        const nextValue = parse(next);
        onInvalidChange?.(nextValue === null, next);
        if (nextValue !== null && budget?.refuse(next, nextValue)) return;
        if (nextValue !== null && nextValue !== value) {
          setLastValue(nextValue);
          onValueChange(nextValue);
        }
      }}
    />
  );
}
