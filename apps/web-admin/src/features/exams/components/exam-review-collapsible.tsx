"use client";

import { cn, CollapsibleChevron, ExpandablePanel, focusRing, prefersReducedMotion } from "@thi360/ui";
import { CircleCheck, TriangleAlert } from "lucide-react";
import { type ReactNode, type RefObject, useEffect, useId, useRef, useState } from "react";

const HIGHLIGHT_MS = 1800;

/** Khoảng chừa cuộn động theo tổng chiều cao thực của thanh công cụ + thanh tóm tắt dính. */
export const CHECK_SCROLL_MARGIN_CLASS = "scroll-mt-[var(--review-scroll-margin,1rem)]";

/** Lớp làm nổi bật ngắn khi nhảy từ thanh tóm tắt dính hoặc nút "Lỗi tiếp theo", tôn trọng reduced-motion. */
export const CHECK_HIGHLIGHT_CLASSES =
  "transition-[box-shadow,background-color,border-color] duration-(--duration-base) ease-(--ease-out) motion-reduce:transition-none data-[check-highlight=true]:ring-2 data-[check-highlight=true]:ring-primary-600 data-[check-highlight=true]:ring-offset-2 data-[check-highlight=true]:ring-offset-page";

export const CHECK_ERROR_HIGHLIGHT_CLASSES =
  "transition-[box-shadow,background-color,border-color] duration-(--duration-base) ease-(--ease-out) motion-reduce:transition-none data-[check-highlight=true]:ring-2 data-[check-highlight=true]:ring-danger data-[check-highlight=true]:ring-offset-2 data-[check-highlight=true]:ring-offset-page data-[check-highlight=true]:bg-danger-bg/60";

/** Cuộn tới phần tử có tính phần thanh dính phía trên, tôn trọng `prefers-reduced-motion`. */
export function scrollToCheckTarget(element: HTMLElement, block: ScrollLogicalPosition = "start"): void {
  if (typeof element.scrollIntoView !== "function") return;
  element.scrollIntoView({
    behavior: prefersReducedMotion() ? "auto" : "smooth",
    block,
  });
}

/** Quản lý trạng thái làm nổi bật ngắn trên phần tử DOM vừa được cuộn tới (tự tắt sau 1,8 giây hoặc khi tương tác). */
export function useCheckHighlight() {
  const activeRef = useRef<HTMLElement | null>(null);
  const timerRef = useRef<number | null>(null);
  const cleanupRef = useRef<(() => void) | null>(null);

  const clear = () => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
      timerRef.current = null;
    }
    cleanupRef.current?.();
    cleanupRef.current = null;
    activeRef.current?.removeAttribute("data-check-highlight");
    activeRef.current = null;
  };

  useEffect(() => clear, []);

  return (element: HTMLElement) => {
    clear();
    activeRef.current = element;
    element.setAttribute("data-check-highlight", "true");
    const onInteract = () => clear();
    document.addEventListener("pointerdown", onInteract, { capture: true, once: true });
    document.addEventListener("keydown", onInteract, { capture: true, once: true });
    cleanupRef.current = () => {
      document.removeEventListener("pointerdown", onInteract, { capture: true });
      document.removeEventListener("keydown", onInteract, { capture: true });
    };
    timerRef.current = window.setTimeout(clear, HIGHLIGHT_MS);
  };
}

export interface CollapsibleCheckSectionProps {
  id: string;
  titleId: string;
  testId?: string;
  tone: "success" | "warning" | "neutral";
  title: ReactNode;
  /** Dòng tóm tắt ngắn bên cạnh tiêu đề (ví dụ "Tất cả 2 đường lựa chọn đều hợp lệ"). */
  summary?: ReactNode;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  expandLabel: string;
  collapseLabel: string;
  /** Phần tử đặt trước nút mở/đóng (ví dụ liên kết "Sửa thông tin bán"). */
  headerAction?: ReactNode;
  headingRef?: RefObject<HTMLHeadingElement | null>;
  sectionRef?: RefObject<HTMLElement | null>;
  children: ReactNode | (() => ReactNode);
}

/**
 * Khối chi tiết đóng/mở thống nhất trong tab Kiểm tra cấu hình:
 * - Khi đóng: một dòng gọn (xanh khi tất cả đạt, vàng cho cảnh báo).
 * - Khi mở: bung mượt theo `ExpandablePanel` dùng token chuyển động sẵn có.
 */
export function CollapsibleCheckSection({
  id,
  titleId,
  testId,
  tone,
  title,
  summary,
  open,
  onOpenChange,
  expandLabel,
  collapseLabel,
  headerAction,
  headingRef,
  sectionRef,
  children,
}: CollapsibleCheckSectionProps) {
  const panelId = useId();
  const toggleTextId = useId();
  const [controlled, setControlled] = useState(false);

  const frameClass =
    tone === "success" && !open
      ? "border-success/30 bg-success-bg/50"
      : tone === "warning"
        ? "border-warning/35 bg-surface"
        : "border-border bg-surface";

  const headerBg =
    tone === "warning"
      ? "bg-warning-bg/60"
      : tone === "success" && open
        ? "bg-success-bg/40"
        : undefined;

  return (
    <section
      id={id}
      ref={sectionRef}
      data-testid={testId}
      aria-labelledby={titleId}
      className={cn(
        CHECK_SCROLL_MARGIN_CLASS,
        "overflow-hidden rounded-lg border",
        frameClass,
        CHECK_HIGHLIGHT_CLASSES,
      )}
    >
      <div
        className={cn(
          "flex flex-wrap items-center justify-between gap-x-3 gap-y-2 px-4 py-2.5",
          open && "border-b border-border",
          headerBg,
        )}
      >
        <div className="flex min-w-0 flex-1 flex-wrap items-center gap-x-2 gap-y-1">
          {tone === "success" && <CircleCheck aria-hidden className="size-4 shrink-0 text-success" />}
          {tone === "warning" && <TriangleAlert aria-hidden className="size-4 shrink-0 text-warning" />}
          <h2
            id={titleId}
            ref={headingRef}
            tabIndex={-1}
            className={cn(
              CHECK_SCROLL_MARGIN_CLASS,
              "m-0 outline-hidden",
              open ? "text-title font-semibold text-text" : "text-label font-semibold text-text",
            )}
          >
            {title}
          </h2>
          {summary && (
            <span
              className={cn(
                "text-body",
                tone === "success" ? "text-success" : tone === "warning" ? "text-warning" : "text-text-secondary",
              )}
            >
              {summary}
            </span>
          )}
        </div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">
          {headerAction}
          <button
            type="button"
            aria-expanded={open}
            aria-controls={panelId}
            aria-labelledby={`${toggleTextId} ${titleId}`}
            onClick={() => {
              setControlled(true);
              onOpenChange(!open);
            }}
            className={cn(
              "inline-flex min-h-9 items-center gap-1.5 rounded-md px-2.5 py-1 text-label font-medium text-primary-text transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-primary-50 motion-reduce:transition-none",
              focusRing,
            )}
          >
            <span id={toggleTextId}>{open ? collapseLabel : expandLabel}</span>
            <CollapsibleChevron open={open} className="size-4" />
          </button>
        </div>
      </div>
      <ExpandablePanel id={panelId} open={open} keepMounted={controlled}>
        {() => <div className="p-4">{typeof children === "function" ? children() : children}</div>}
      </ExpandablePanel>
    </section>
  );
}
