"use client";

import { ChevronDown, ChevronRight } from "lucide-react";
import { useEffect, useLayoutEffect, useRef, useState, type AriaRole, type ReactNode } from "react";
import { cn } from "../lib/cn";

const useIsomorphicLayoutEffect = typeof window === "undefined" ? useEffect : useLayoutEffect;

export interface ExpandablePanelProps {
  id?: string;
  open: boolean;
  /**
   * Giữ nội dung luôn gắn DOM khi đóng (hữu ích cho bộ lọc trong form) hoặc chỉ dựng khi mở / đang đóng.
   * Mặc định `true`.
   */
  keepMounted?: boolean;
  /**
   * Khi `keepMounted={false}` và đã đóng hẳn: `true` trả về `null` (dùng cho nhánh `role="group"` trong `TreeView`
   * hoặc panel chỉ gắn DOM khi mở); `false` (mặc định) giữ vỏ `<div id={id} hidden>`.
   */
  unmountOnExit?: boolean;
  /**
   * Giữ bản nội dung gần nhất lúc đang đóng để nơi gọi lọc sẵn danh sách (như `TreeView` với `TreeItemsPanel`)
   * vẫn chạy được hiệu ứng khép mượt thay vì biến mất cắt cứng.
   */
  preserveContentOnClose?: boolean;
  role?: AriaRole;
  /** Lớp đặt lên phần tử bao nội dung bên trong (sau lớp cắt chiều cao). */
  className?: string;
  /** Lớp đặt lên phần tử lưới ngoài cùng của khối mở rộng. */
  containerClassName?: string;
  /** Lớp đặt lên phần tử cắt chiều cao `min-h-0` ở giữa. */
  clipClassName?: string;
  /** Thuộc tính dữ liệu đánh dấu nhánh cây cho `TreeView`. */
  "data-tree-branch"?: "";
  /** Nội dung tĩnh hoặc hàm render lười (khuyên dùng với `keepMounted={false}` để tránh dựng nhánh ẩn). */
  children: ReactNode | (() => ReactNode);
}

/**
 * Khối mở rộng / thu gọn chiều cao dùng chung (bộ lọc nâng cao, nhánh cây, tiểu mục kết quả, form ẩn/hiện…).
 *
 * - Không chạy hiệu ứng lúc tải trang lần đầu.
 * - Mở: chiều cao `grid-template-rows: 0fr -> 1fr` + hiện dần theo lò xo `smooth` (`@starting-style`); khi xong
 *   gỡ `overflow-hidden` (`data-settled="true"`) để không cắt vòng focus hay popover con.
 * - Đóng: nhanh hơn (`--duration-base` `--ease-in`), ngắt được giữa chừng nếu bấm mở lại ngay; gắn `inert` và
 *   `aria-hidden` ngay lập tức, chờ `getAnimations()` kết thúc mới đặt `hidden` (hoặc gỡ DOM nếu `unmountOnExit`).
 * - Giảm chuyển động / không có transition đang chạy (jsdom): đóng tức thời và mở chỉ hiện dần 150 ms.
 */
export function ExpandablePanel({
  id,
  open,
  keepMounted = true,
  unmountOnExit = false,
  preserveContentOnClose = false,
  role,
  className,
  containerClassName,
  clipClassName,
  "data-tree-branch": dataTreeBranch,
  children,
}: ExpandablePanelProps) {
  const ref = useRef<HTMLDivElement>(null);
  const [prevOpen, setPrevOpen] = useState(open);
  const [phase, setPhase] = useState<"closed" | "opening" | "open" | "closing">(open ? "open" : "closed");
  const [animated, setAnimated] = useState(false);
  const [closingContent, setClosingContent] = useState<ReactNode>(null);
  const lastOpenContentRef = useRef<ReactNode>(null);

  if (open !== prevOpen) {
    setPrevOpen(open);
    setAnimated(true);
    if (open) {
      setPhase("opening");
      setClosingContent(null);
    } else {
      setPhase("closing");
      if (preserveContentOnClose) {
        const snapshot = typeof children === "function" ? null : children;
        setClosingContent(snapshot ?? lastOpenContentRef.current);
      }
    }
  }

  const isExpanded = phase === "opening" || phase === "open";
  const shouldRenderChildren = keepMounted || phase !== "closed";
  const liveContent = shouldRenderChildren
    ? typeof children === "function"
      ? children()
      : children
    : null;

  useIsomorphicLayoutEffect(() => {
    if (!preserveContentOnClose) return;
    if (open && liveContent != null) {
      lastOpenContentRef.current = liveContent;
    } else if (phase === "closed") {
      lastOpenContentRef.current = null;
    }
  });

  useIsomorphicLayoutEffect(() => {
    if (phase !== "closing") return;
    const el = ref.current;
    const animations =
      el && typeof el.getAnimations === "function"
        ? el.getAnimations().filter((a) => a.playState !== "finished" && a.playState !== "idle")
        : [];
    if (animations.length === 0) {
      setPhase("closed");
      setClosingContent(null);
      return;
    }
    let cancelled = false;
    void Promise.allSettled(animations.map((animation) => animation.finished)).then(() => {
      if (!cancelled) {
        setPhase((current) => (current === "closing" ? "closed" : current));
        setClosingContent(null);
      }
    });
    return () => {
      cancelled = true;
    };
  }, [phase]);

  useEffect(() => {
    if (phase !== "opening") return;
    const el = ref.current;
    if (!el || typeof requestAnimationFrame === "undefined") {
      setPhase("open");
      return;
    }
    let cancelled = false;
    const frameId = requestAnimationFrame(() => {
      if (cancelled) return;
      const animations =
        typeof el.getAnimations === "function"
          ? el.getAnimations().filter((a) => a.playState !== "finished" && a.playState !== "idle")
          : [];
      if (animations.length === 0) {
        setPhase("open");
        return;
      }
      void Promise.allSettled(animations.map((animation) => animation.finished)).then(() => {
        if (!cancelled) {
          setPhase((current) => (current === "opening" ? "open" : current));
        }
      });
    });
    return () => {
      cancelled = true;
      cancelAnimationFrame(frameId);
    };
  }, [phase]);

  if (phase === "closed" && unmountOnExit) {
    return null;
  }

  const isClosed = phase === "closed";
  const isAnimating = phase === "opening" || phase === "closing";
  const renderedContent =
    phase === "closing" && preserveContentOnClose ? (liveContent ?? closingContent) : liveContent;

  return (
    <div
      ref={ref}
      id={id}
      role={role}
      hidden={isClosed}
      inert={!isExpanded || undefined}
      aria-hidden={!isExpanded || undefined}
      data-tree-branch={dataTreeBranch}
      data-open={isExpanded ? "true" : "false"}
      data-state={isExpanded ? "open" : "closed"}
      data-animated={animated ? "true" : "false"}
      data-settled={phase === "open" ? "true" : "false"}
      className={cn(
        isClosed ? "hidden" : "grid grid-cols-1 motion-safe:transition-[grid-template-rows,opacity]",
        !isClosed &&
          (isExpanded
            ? cn(
                "grid-rows-[1fr] opacity-100 motion-safe:duration-(--duration-spring-smooth) motion-safe:ease-(--ease-spring-smooth)",
                phase === "opening" &&
                  "motion-safe:starting:grid-rows-[0fr] motion-safe:starting:opacity-0 motion-reduce:transition-opacity motion-reduce:duration-(--duration-fast) motion-reduce:ease-(--ease-out) motion-reduce:starting:opacity-0",
              )
            : "grid-rows-[0fr] opacity-0 motion-safe:duration-(--duration-base) motion-safe:ease-(--ease-in)"),
        containerClassName,
      )}
    >
      <div role="none" className={cn("min-h-0 min-w-0", (isAnimating || isClosed) && "overflow-hidden", clipClassName)}>
        {shouldRenderChildren &&
          (className ? <div className={className}>{renderedContent}</div> : renderedContent)}
      </div>
    </div>
  );
}

export interface CollapsibleChevronProps {
  open: boolean;
  /** `"down"` xoay 180° (mặc định cho Bộ lọc khác / mở rộng); `"right"` xoay 90° (nhánh cây / dòng bảng). */
  direction?: "down" | "right";
  className?: string;
}

/** Mũi tên xoay cùng nhịp với `ExpandablePanel` (mở `smooth`, đóng `--duration-base` `--ease-in`); giảm chuyển động đổi tức thời. */
export function CollapsibleChevron({
  open,
  direction = "down",
  className,
}: CollapsibleChevronProps) {
  const Icon = direction === "right" ? ChevronRight : ChevronDown;
  return (
    <Icon
      aria-hidden="true"
      className={cn(
        "shrink-0 transition-transform motion-reduce:transition-none",
        open
          ? cn(
              direction === "right" ? "rotate-90" : "rotate-180",
              "duration-(--duration-spring-smooth) ease-(--ease-spring-smooth)",
            )
          : "duration-(--duration-base) ease-(--ease-in)",
        className,
      )}
    />
  );
}
