"use client";

import { cn, useSlidingTabIndicator } from "@thi360/ui";
import { useFormatter } from "next-intl";
import { useId, useRef } from "react";

export interface StatusFilterOption<T extends string | null> {
  value: T;
  label: string;
  /** Số bản ghi của trạng thái theo bộ lọc hiện tại; không có thì không hiện ô số. */
  count?: number | undefined;
}

export interface StatusFilterTabsProps<T extends string | null> {
  /** Tên nhóm cho trình đọc màn hình (legend ẩn). */
  legend: string;
  options: ReadonlyArray<StatusFilterOption<T>>;
  value: T;
  onChange: (value: T) => void;
}

/**
 * Dải trạng thái đứng đầu thanh lọc của màn danh sách (DESIGN.md 5.14, UNI-3056): nhóm radio thật có legend,
 * nền `bg-subtle`, mục đang chọn nền `bg-surface` kèm gạch chân (không chỉ dựa vào màu), có thể kèm số đếm. Khung
 * hẹp thì các mục xuống dòng trong cùng nền, không cuộn ngang.
 */
export function StatusFilterTabs<T extends string | null>({
  legend,
  options,
  value,
  onChange,
}: StatusFilterTabsProps<T>) {
  const name = useId();
  const format = useFormatter();
  const listRef = useRef<HTMLDivElement>(null);
  const pillRef = useRef<HTMLSpanElement>(null);

  useSlidingTabIndicator(listRef, pillRef, '[data-state="active"]', "data-state", "pill");

  return (
    <fieldset className="m-0 min-w-0 border-0 p-0">
      <legend className="sr-only">{legend}</legend>
      <div className="flex">
        <div
          ref={listRef}
          className="group/tabs relative isolate flex w-fit max-w-full flex-wrap gap-1 rounded-lg bg-subtle p-1"
        >
          <span
            ref={pillRef}
            aria-hidden="true"
            data-tab-indicator=""
            data-animated="false"
            className="tab-indicator-motion z-0 rounded-md bg-surface opacity-0 shadow-sm"
          />
          {options.map((option) => {
            const checked = value === option.value;
            return (
              <label
                key={option.value ?? ""}
                data-state={checked ? "active" : "inactive"}
                className="relative z-1 shrink-0 cursor-pointer"
              >
                <input
                  type="radio"
                  name={name}
                  value={option.value ?? ""}
                  checked={checked}
                  onChange={() => onChange(option.value)}
                  className="peer sr-only"
                />
                <span
                  className={cn(
                    "relative flex h-10 items-center gap-2 rounded-md px-3.5 text-label font-medium whitespace-nowrap text-text-muted",
                    "transition-colors duration-(--duration-fast) ease-(--ease-out) hover:text-text motion-reduce:transition-none",
                    "peer-checked:bg-surface peer-checked:text-primary-text peer-checked:shadow-sm",
                    "group-data-[indicator-ready=true]/tabs:peer-checked:bg-transparent group-data-[indicator-ready=true]/tabs:peer-checked:shadow-none",
                    // Gạch chân ở mục đang chọn: không chỉ dựa vào màu (như Tabs kiểu segmented).
                    "after:pointer-events-none after:absolute after:inset-x-3 after:bottom-1 peer-checked:after:border-b-2 peer-checked:after:border-current",
                    "peer-focus-visible:outline-3 peer-focus-visible:outline-offset-2 peer-focus-visible:outline-primary-text",
                  )}
                >
                  {option.label}
                  {option.count !== undefined && (
                    <span className="rounded-full bg-neutral-bg px-2 text-caption text-neutral tabular-nums">
                      {format.number(option.count)}
                    </span>
                  )}
                </span>
              </label>
            );
          })}
        </div>
      </div>
    </fieldset>
  );
}
