import type { ComponentProps } from "react";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";

const base =
  "inline-flex items-center gap-2 rounded-full border text-caption font-medium whitespace-nowrap";

type ChipCommon = {
  /** Class nền của chấm màu 8px đứng trước chữ, ví dụ `bg-primary-600`. Không có thì không hiện chấm. Chip lọc đang chọn tự đổi chấm sang màu chữ (`on-primary`) để tương phản với nền. */
  dotClassName?: string;
};

export type ChipProps =
  | (ChipCommon &
      ComponentProps<"span"> & {
        /** Chip nhỏ, chỉ để hiển thị (DESIGN.md mục 5.3). */
        variant: "tag";
      })
  | (ChipCommon &
      ComponentProps<"button"> & {
        /** Chip lọc: bấm để chọn hoặc bỏ chọn (mặc định). */
        variant?: "filter";
        selected?: boolean;
        /** `sm` cao 32px (admin), `md` cao 40px (web học viên). */
        size?: "sm" | "md";
      });

export function Chip(props: ChipProps) {
  if (props.variant === "tag") {
    const { variant, dotClassName, className, children, ...rest } = props;
    return (
      <span
        data-variant={variant}
        className={cn(
          base,
          "h-8 border-primary-600 bg-primary-50 px-3 text-primary-700",
          className,
        )}
        {...rest}
      >
        {dotClassName && <Dot className={dotClassName} />}
        {children}
      </span>
    );
  }

  const {
    variant = "filter",
    dotClassName,
    className,
    children,
    selected = false,
    size = "sm",
    type = "button",
    ...rest
  } = props;
  return (
    <button
      type={type}
      data-variant={variant}
      aria-pressed={selected}
      className={cn(
        base,
        "border-border bg-surface px-4 text-text-secondary press-scale",
        "hover:border-border-strong disabled:pointer-events-none disabled:opacity-50",
        "group aria-pressed:border-primary-fill aria-pressed:bg-primary-fill aria-pressed:text-on-primary",
        size === "md" ? "h-10" : "h-8",
        focusRing,
        className,
      )}
      {...rest}
    >
      {dotClassName && <Dot className={dotClassName} />}
      {children}
    </button>
  );
}

function Dot({ className }: { className: string }) {
  // Chip lọc đang chọn có nền primary-fill: chấm đổi sang on-primary để còn thấy được.
  return (
    <span
      aria-hidden
      className={cn(
        "size-2 shrink-0 rounded-full transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
        className,
        "group-aria-pressed:bg-on-primary",
      )}
    />
  );
}
