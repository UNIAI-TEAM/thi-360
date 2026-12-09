"use client";

import { useCallback, useEffect, useRef, useState, type ComponentProps, type CSSProperties } from "react";
import { Toaster as Sonner, toast } from "sonner";
import { cn } from "../lib/cn";
import { useUiStrings } from "./ui-strings";

export { toast };

/*
 * Màu của sonner lấy từ token; style inline thắng theme mặc định của sonner. Các biến `--success-*`, `--info-*`,
 * `--warning-*`, `--error-*` chỉ được sonner đọc khi bật `richColors` (S-24), nên `Toaster` bật nó và khai đủ
 * bốn loại ở đây để không loại nào rơi về màu viết sẵn của sonner. Token trạng thái được định nghĩa lại ở chế
 * độ tối và cặp chữ/nền của chúng do tokens.test.ts kiểm.
 */
const tokenStyle = {
  "--normal-bg": "var(--color-surface)",
  "--normal-text": "var(--color-text)",
  "--normal-border": "var(--color-border)",
  "--success-bg": "var(--color-success-bg)",
  "--success-text": "var(--color-success)",
  "--success-border": "var(--color-success)",
  "--info-bg": "var(--color-info-bg)",
  "--info-text": "var(--color-info)",
  "--info-border": "var(--color-info)",
  "--warning-bg": "var(--color-warning-bg)",
  "--warning-text": "var(--color-warning)",
  "--warning-border": "var(--color-warning)",
  "--error-bg": "var(--color-danger-bg)",
  "--error-text": "var(--color-danger)",
  "--error-border": "var(--color-danger)",
  "--border-radius": "var(--radius-lg)",
} as CSSProperties;

/*
 * Chuyển động của toast (docs/specs/2026-12-09-chuyen-dong.md, UNI-3091):
 *   - Mọi ghi đè đặt trong `motion-safe:` + `!` để thắng CSS không layer của sonner khi bật chuyển động,
 *     nhưng KHÔNG ghi đè luật `@media (prefers-reduced-motion)` tắt chuyển động của chính sonner.
 *   - Xếp chồng, mở thành danh sách và dồn chỗ sau khi đóng: lò xo `smooth`.
 *   - Toast mới trượt vào mặt trước: lò xo `snappy`.
 *   - Đóng / vuốt đóng: trượt ra + mờ nhanh 150 ms theo `--ease-in`.
 *   - Đang kéo vuốt (`data-swiping="true"`): bỏ transition để bám tay tức thời.
 */
const toastMotionClass = cn(
  "motion-safe:[transition:transform_var(--duration-spring-smooth)_var(--ease-spring-smooth),opacity_var(--duration-fast)_var(--ease-out),height_var(--duration-spring-smooth)_var(--ease-spring-smooth),box-shadow_var(--duration-fast)_var(--ease-out)]!",
  "motion-safe:data-[front=true]:data-[expanded=false]:data-[removed=false]:data-[swiping=false]:[transition:transform_var(--duration-spring-snappy)_var(--ease-spring-snappy),opacity_var(--duration-fast)_var(--ease-out),height_var(--duration-spring-smooth)_var(--ease-spring-smooth),box-shadow_var(--duration-fast)_var(--ease-out)]!",
  "motion-safe:data-[removed=true]:[transition:transform_var(--duration-fast)_var(--ease-in),opacity_var(--duration-fast)_var(--ease-in)]!",
  "motion-safe:data-[swipe-out=true]:[animation-duration:var(--duration-fast)]! motion-safe:data-[swipe-out=true]:[animation-timing-function:var(--ease-in)]!",
  "motion-safe:data-[swiping=true]:transition-none!",
  "motion-safe:[&>*]:duration-(--duration-fast)! motion-safe:[&>*]:ease-(--ease-out)!",
);

/*
 * Nút đóng của sonner rộng 20×20 và là cách duy nhất (ngoài vuốt) để đóng toast lỗi không tự ẩn (S-24, S-12).
 * CSS của sonner không nằm trong layer nào nên thắng mọi lớp tiện ích thường; phải dùng dạng `!` (important).
 *   - `size-6!`: 24×24 (WCAG 2.5.8) với mọi thiết bị.
 *   - `pointer-coarse:after:*`: trên màn cảm ứng, phần tử giả nới vùng chạm ra 44×44 (WCAG 2.5.5) mà không đổi
 *     hình nút; trên máy tính giữ nguyên.
 *   - hover: sonner tô nền xám sáng viết sẵn, ở chế độ tối làm mất dấu ×; đổi sang token.
 */
const closeButtonClass =
  "size-6! hover:border-border-strong! hover:bg-subtle! motion-safe:duration-(--duration-fast)! motion-safe:ease-(--ease-out)! pointer-coarse:after:absolute pointer-coarse:after:-inset-2.5";

/** Khoảng thụt mỗi tầng khi xếp chồng và khoảng cách giữa các toast khi mở thành danh sách (8px). */
const STACK_GAP_PX = 8;
/** Tối đa 3 toast thấy được trong chồng. */
const DEFAULT_VISIBLE_TOASTS = 3;

export type ToasterProps = ComponentProps<typeof Sonner> & {
  /** Nhãn vùng thông báo cho trình đọc màn hình (chuyển xuống `containerAriaLabel` của sonner). */
  containerAriaLabel?: string;
  /** Nhãn nút đóng toast cho trình đọc màn hình (gắn vào `toastOptions.closeButtonAriaLabel`). */
  closeButtonAriaLabel?: string;
};

/**
 * Đặt một lần ở layout gốc. Góc trên phải, tự ẩn sau 4 giây (DESIGN.md mục 5.10). Toast thành công, thông tin,
 * cảnh báo, lỗi mang cặp màu trạng thái của token (`richColors`); toast lỗi vì thế khác hẳn toast thường.
 * Nhiều toast tự xếp chồng (thụt 8px, scale 0,95, tối đa 3 thấy được) và mở thành danh sách khi rê chuột, focus
 * bàn phím hoặc chạm.
 */
export function Toaster({
  containerAriaLabel,
  closeButtonAriaLabel,
  toastOptions,
  expand,
  gap = STACK_GAP_PX,
  visibleToasts = DEFAULT_VISIBLE_TOASTS,
  style,
  ref,
  ...props
}: ToasterProps) {
  const { toaster } = useUiStrings();
  const sectionRef = useRef<HTMLElement | null>(null);
  const setSectionRef = useCallback(
    (node: HTMLElement | null) => {
      sectionRef.current = node;
      if (typeof ref === "function") ref(node);
      else if (ref) ref.current = node;
    },
    [ref],
  );
  const [interactionExpanded, setInteractionExpanded] = useState(false);

  /*
   * Sonner mặc định chỉ mở chồng khi rê chuột hoặc bấm phím nóng Alt+T. Bổ sung mở khi nhận focus bàn phím
   * (`focusin`) hoặc chạm cảm ứng (`pointerdown` với `pointerType === "touch"`), và thu lại khi rời focus,
   * chạm ra ngoài, bấm Escape hoặc chỉ còn tối đa một toast.
   */
  useEffect(() => {
    const section = sectionRef.current;
    if (!section) return;

    const hasStackedToasts = () => section.querySelectorAll("[data-sonner-toast]").length > 1;

    const onFocusIn = (event: FocusEvent) => {
      if (event.target instanceof Node && section.contains(event.target) && hasStackedToasts()) {
        setInteractionExpanded(true);
      }
    };
    const onFocusOut = (event: FocusEvent) => {
      const next = event.relatedTarget;
      if (!(next instanceof Node) || !section.contains(next)) {
        setInteractionExpanded(false);
      }
    };
    const onPointerDown = (event: PointerEvent) => {
      if (event.pointerType !== "touch") return;
      if (event.target instanceof Node && section.contains(event.target) && hasStackedToasts()) {
        setInteractionExpanded(true);
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        setInteractionExpanded(false);
      }
    };

    section.addEventListener("focusin", onFocusIn);
    section.addEventListener("focusout", onFocusOut);
    section.addEventListener("pointerdown", onPointerDown);
    section.addEventListener("keydown", onKeyDown);
    return () => {
      section.removeEventListener("focusin", onFocusIn);
      section.removeEventListener("focusout", onFocusOut);
      section.removeEventListener("pointerdown", onPointerDown);
      section.removeEventListener("keydown", onKeyDown);
    };
  }, []);

  useEffect(() => {
    if (!interactionExpanded) return;
    const section = sectionRef.current;

    const onDocumentPointerDown = (event: PointerEvent) => {
      if (!section || !(event.target instanceof Node) || !section.contains(event.target)) {
        setInteractionExpanded(false);
      }
    };
    document.addEventListener("pointerdown", onDocumentPointerDown, true);

    let observer: MutationObserver | undefined;
    if (section && typeof MutationObserver !== "undefined") {
      observer = new MutationObserver(() => {
        if (section.querySelectorAll("[data-sonner-toast]").length <= 1) {
          setInteractionExpanded(false);
        }
      });
      observer.observe(section, { childList: true, subtree: true });
    }

    return () => {
      document.removeEventListener("pointerdown", onDocumentPointerDown, true);
      observer?.disconnect();
    };
  }, [interactionExpanded]);

  return (
    <Sonner
      ref={setSectionRef}
      position="top-right"
      duration={4000}
      gap={gap}
      visibleToasts={visibleToasts}
      expand={expand ?? (interactionExpanded ? true : undefined)}
      closeButton
      richColors
      containerAriaLabel={containerAriaLabel ?? toaster.containerAriaLabel}
      style={style ? { ...tokenStyle, ...style } : tokenStyle}
      toastOptions={{
        ...toastOptions,
        closeButtonAriaLabel: closeButtonAriaLabel ?? toaster.closeButtonAriaLabel,
        classNames: {
          ...toastOptions?.classNames,
          toast: cn(toastMotionClass, toastOptions?.classNames?.toast),
          closeButton: cn(closeButtonClass, toastOptions?.classNames?.closeButton),
        },
      }}
      {...props}
    />
  );
}

/** Lỗi không tự ẩn: người dùng phải đóng (DESIGN.md mục 5.10). */
export const notify = {
  success: (message: string) => toast.success(message),
  error: (message: string) => toast.error(message, { duration: Infinity }),
  info: (message: string) => toast.info(message),
};
