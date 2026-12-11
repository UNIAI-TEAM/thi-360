"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type CSSProperties,
  type HTMLAttributes,
  type ReactNode,
  type Ref,
} from "react";
import { cn } from "../lib/cn";

export type StickyBarSurface = "surface" | "page";
export type StickyBarPadding = "default" | "compact";

export interface StickyBarProps extends Omit<HTMLAttributes<HTMLElement>, "children"> {
  /** Thẻ ngữ nghĩa cho vỏ dính ngoài cùng (mặc định `"div"`; dùng `"header"` cho thanh đầu trang). */
  as?: "div" | "header" | "section";
  /** Nội dung vùng bên trái (ngữ cảnh bước, trạng thái lưu, tab, chip tóm tắt). */
  start?: ReactNode;
  /** Nội dung vùng bên phải (các nút thao tác). */
  end?: ReactNode;
  /** Dòng phụ phía dưới hàng `start`/`end` (ví dụ lý do khóa công bố, ghi chú giữ bài). */
  footer?: ReactNode;
  /** Nội dung tùy biến thay cho bố cục `start`/`end` (ví dụ bọc `DetailHeader`). */
  children?: ReactNode;
  /**
   * Khoảng dính tính từ mép trên vùng cuộn: số px (`8`), biểu thức CSS (`"calc(var(--review-sticky-top, 0px) + 16px)"`),
   * hoặc `null` để nhường cho lớp `top-*` trong `className` (ví dụ `-top-9 pointer-coarse:-top-14`). Mặc định `8`.
   */
  topOffset?: number | string | null;
  /** Token nền đặc: `"surface"` (mặc định) hoặc `"page"`. Không dùng nền bán trong suốt. */
  surface?: StickyBarSurface;
  /** Độ thoáng dọc: `"default"` (`py-3`) hoặc `"compact"` (`py-2`). */
  padding?: StickyBarPadding;
  /** Điều khiển trực tiếp trạng thái dính từ ngoài (bỏ qua `IntersectionObserver` nội bộ khi truyền). */
  stuck?: boolean;
  /** Gọi khi trạng thái dính đổi giữa `false` và `true`. */
  onStuckChange?: (stuck: boolean) => void;
  /** Lớp bổ sung cho phần nền bên trong `[data-slot="sticky-bar-inner"]`. */
  innerClassName?: string;
  /** Ref gắn lên phần tử dính ngoài cùng (dùng cho `ResizeObserver` đo chiều cao). */
  ref?: Ref<HTMLElement>;
}

/**
 * Tìm vùng cuộn dọc gần nhất của phần tử dính; trả `null` khi cuộn theo khung nhìn trang.
 * Khớp mẫu polyfill `IntersectionObserver` của `state-aware-sticky-headers`.
 */
function getScrollParent(node: HTMLElement | null): HTMLElement | null {
  let current = node?.parentElement ?? null;
  while (current && current !== document.body && current !== document.documentElement) {
    const { overflowY } = getComputedStyle(current);
    if (overflowY === "auto" || overflowY === "scroll" || overflowY === "overlay") {
      return current;
    }
    current = current.parentElement;
  }
  return null;
}

function assignRef<T>(ref: Ref<T> | undefined, value: T | null): void {
  if (!ref) return;
  if (typeof ref === "function") {
    ref(value);
  } else {
    (ref as { current: T | null }).current = value;
  }
}

function resolveTopStyle(topOffset: number | string | null | undefined): string | undefined {
  if (topOffset === null) return undefined;
  if (topOffset === undefined) return "8px";
  return typeof topOffset === "number" ? `${topOffset}px` : topOffset;
}

/**
 * Thanh dính dùng chung (DESIGN.md, `UNI-3228`):
 * - Dạng thẻ nổi trong đúng cột nội dung (không tràn lề ngang), nền đặc theo token (`bg-surface` hoặc `bg-page`,
 *   đúng sáng/tối), không bán trong suốt, viền đủ 4 cạnh `border-border-strong` và bo góc như `Card` (`rounded-lg`).
 * - Phẳng ở vị trí ban đầu, chỉ bật `shadow-md` khi đang dính (tầng 1: `@container sticky-bar scroll-state(stuck: top)`;
 *   tầng 2 fallback mọi trình duyệt: `IntersectionObserver` quan sát đầu dò `1px` theo đúng điểm dính thực
 *   `rootPaddingTop + topPx` có dấu cho cả scrollport có padding và offset âm). Tôn trọng `prefers-reduced-motion`.
 */
export function StickyBar({
  as = "div",
  start,
  end,
  footer,
  children,
  topOffset = 8,
  surface = "surface",
  padding = "default",
  stuck: controlledStuck,
  onStuckChange,
  className,
  innerClassName,
  style,
  ref,
  ...rest
}: StickyBarProps) {
  const localRef = useRef<HTMLElement | null>(null);
  const probeRef = useRef<HTMLSpanElement | null>(null);
  const onStuckChangeRef = useRef(onStuckChange);
  onStuckChangeRef.current = onStuckChange;

  const [internalStuck, setInternalStuck] = useState(false);
  const isStuck = controlledStuck ?? internalStuck;

  const setMergedRef = useCallback(
    (node: HTMLElement | null) => {
      localRef.current = node;
      assignRef(ref, node);
    },
    [ref],
  );

  useEffect(() => {
    if (controlledStuck !== undefined) return;
    const el = localRef.current;
    const probeEl = probeRef.current;
    if (!el || !probeEl || typeof IntersectionObserver === "undefined") return;

    const root = getScrollParent(el);
    let currentKey = "";
    let observer: IntersectionObserver | null = null;

    const setupObserver = () => {
      // Điểm dính thực trong scrollport có padding: `paddingTop + top` (có dấu).
      // Nếu âm (ví dụ `-top-9` trong `#main`), đặt đầu dò `1px` lùi xuống `-stuckTopOffset` bên trong thanh
      // để đầu dò chạm mép trên vùng cuộn đúng tại pixel thanh thực sự bị giữ lại.
      const rootPaddingTop = root ? Number.parseFloat(getComputedStyle(root).paddingTop) || 0 : 0;
      const computedTop = Number.parseFloat(getComputedStyle(el).top);
      const topPx = Number.isFinite(computedTop)
        ? computedTop
        : typeof topOffset === "number"
          ? topOffset
          : 0;
      const stuckTopOffset = rootPaddingTop + topPx;
      const probeTop = stuckTopOffset < 0 ? Math.round(-stuckTopOffset) : 0;
      const rootMarginTop = stuckTopOffset >= 0 ? Math.round(stuckTopOffset) + 1 : 1;
      const nextKey = `${probeTop}:${rootMarginTop}`;
      if (nextKey === currentKey && observer) return;
      currentKey = nextKey;

      observer?.disconnect();
      probeEl.style.top = `${probeTop}px`;

      observer = new IntersectionObserver(
        (entries) => {
          const entry = entries[entries.length - 1];
          if (!entry) return;
          const atTop =
            entry.rootBounds != null ? entry.boundingClientRect.top <= entry.rootBounds.top : true;
          const nextStuck = entry.intersectionRatio < 1 && atTop;
          setInternalStuck((prev) => {
            if (prev !== nextStuck) {
              onStuckChangeRef.current?.(nextStuck);
            }
            return nextStuck;
          });
        },
        {
          root,
          threshold: [1],
          rootMargin: `-${rootMarginTop}px 0px 0px 0px`,
        },
      );

      observer.observe(probeEl);
    };

    setupObserver();

    let resizeObserver: ResizeObserver | null = null;
    if (root && typeof ResizeObserver !== "undefined") {
      resizeObserver = new ResizeObserver(() => setupObserver());
      resizeObserver.observe(root);
    }

    return () => {
      observer?.disconnect();
      resizeObserver?.disconnect();
    };
  }, [controlledStuck, topOffset]);

  const topValue = resolveTopStyle(topOffset);
  const mergedStyle: CSSProperties | undefined =
    topValue !== undefined ? { top: topValue, ...style } : style;

  const innerContent =
    children !== undefined ? (
      children
    ) : (
      <>
        <div
          data-slot="sticky-bar-row"
          className={cn(
            "flex flex-wrap items-center gap-x-3 gap-y-2",
            start ? "justify-between" : "justify-end",
          )}
        >
          {start && (
            <div
              data-slot="sticky-bar-start"
              className="flex min-w-0 max-w-full flex-wrap items-center gap-x-3 gap-y-1.5"
            >
              {start}
            </div>
          )}
          {end && (
            <div
              data-slot="sticky-bar-end"
              className="ml-auto flex max-w-full flex-wrap items-center justify-end gap-2"
            >
              {end}
            </div>
          )}
        </div>
        {footer}
      </>
    );

  const innerClasses = cn(
    "flex flex-col gap-2 rounded-lg border border-border-strong px-4 transition-shadow duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none sm:px-5",
    surface === "page" ? "bg-page" : "bg-surface",
    padding === "compact" ? "py-2" : "py-3",
    isStuck ? "shadow-md" : "shadow-none",
    innerClassName,
  );

  const outerClasses = cn("sticky-bar-shell sticky z-20", className);

  const sharedProps = {
    ...rest,
    "data-slot": "sticky-bar",
    "data-stuck": isStuck ? "true" : "false",
    className: outerClasses,
    style: mergedStyle,
  };

  const body = (
    <>
      <span
        ref={probeRef}
        aria-hidden="true"
        data-slot="sticky-bar-probe"
        className="pointer-events-none absolute inset-x-0 top-0 h-px"
      />
      <div data-slot="sticky-bar-inner" className={innerClasses}>
        {innerContent}
      </div>
    </>
  );

  if (as === "header") {
    return (
      <header ref={setMergedRef as Ref<HTMLElement>} {...sharedProps}>
        {body}
      </header>
    );
  }

  if (as === "section") {
    return (
      <section ref={setMergedRef as Ref<HTMLElement>} {...sharedProps}>
        {body}
      </section>
    );
  }

  return (
    <div ref={setMergedRef as Ref<HTMLDivElement>} {...sharedProps}>
      {body}
    </div>
  );
}
