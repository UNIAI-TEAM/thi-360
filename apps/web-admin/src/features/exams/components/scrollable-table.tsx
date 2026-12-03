"use client";

import { cn, focusRingInset } from "@thi360/ui";
import { ArrowLeftRight } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState, type ReactNode } from "react";

interface ScrollableTableProps {
  /** Tên của vùng cuộn khi không có tiêu đề để trỏ tới. */
  label?: string;
  /** Id của tiêu đề đặt tên cho vùng cuộn. */
  labelledBy?: string;
  /** Viền và bo góc của khung; bỏ trống khi khung ngoài đã có viền. */
  className?: string;
  children: ReactNode;
}

/**
 * Ô trải hết các cột (biểu mẫu sửa dòng) đứng yên ở phần nhìn thấy của khung và rộng đúng phần đó, như ô rỗng/lỗi
 * của `Table` trong `@thi360/ui`: không thì ô rộng bằng cả bảng, phần ngoài khung bị cắt và phải cuộn mới tới.
 */
export const FRAME_WIDE_CELL = "sticky start-0 w-[var(--table-frame-width,100%)]";

/**
 * Bảng tràn hay không tùy cả bề rộng khung (cửa sổ, sidebar, cột bên) lẫn bề rộng bảng (dữ liệu, ô đang mở), nên
 * đo bằng `ResizeObserver` trên cả hai; lệch 1px là do làm tròn khi thu phóng lẻ.
 */
function useFrame() {
  const ref = useRef<HTMLDivElement>(null);
  const [overflows, setOverflows] = useState(false);

  useEffect(() => {
    const scroller = ref.current;
    if (!scroller || typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(() => {
      setOverflows(scroller.scrollWidth - scroller.clientWidth > 1);
      scroller.style.setProperty("--table-frame-width", `${scroller.clientWidth}px`);
    });
    observer.observe(scroller);
    if (scroller.firstElementChild) observer.observe(scroller.firstElementChild);
    return () => observer.disconnect();
  }, []);

  return [ref, overflows] as const;
}

export function ScrollableTable({ label, labelledBy, className, children }: ScrollableTableProps) {
  const t = useTranslations("exams.create.overview");
  const [ref, overflows] = useFrame();
  return (
    <div className={cn("overflow-hidden", className)}>
      <p className={cn("items-center gap-1.5 border-b border-border bg-subtle px-3 py-1.5 text-caption text-text-muted", overflows ? "flex" : "hidden")}>
        <ArrowLeftRight aria-hidden className="size-3.5 shrink-0" />
        {t("scrollHint")}
      </p>
      <div ref={ref} role="region" tabIndex={0} aria-label={label} aria-labelledby={label ? undefined : labelledBy} className={cn("relative max-w-full overflow-x-auto", focusRingInset)}>
        {children}
      </div>
    </div>
  );
}
