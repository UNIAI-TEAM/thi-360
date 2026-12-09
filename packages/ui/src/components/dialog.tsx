"use client";

import * as DialogPrimitive from "@radix-ui/react-dialog";
import { X } from "lucide-react";
import type { ComponentProps } from "react";
import { cn } from "../lib/cn";
import { ReturnFocusContext, useReturnFocusContent, useReturnFocusRoot } from "../lib/return-focus";
import { focusRing } from "../lib/styles";
import { useUiStrings } from "./ui-strings";

/**
 * Gốc của hộp thoại. Ghi nhớ phần tử đang giữ focus lúc `open` thành `true` để `DialogContent` trả focus về đó
 * khi đóng (xem `lib/return-focus.ts`); nơi gọi không cần `DialogTrigger`.
 */
export function Dialog({ open, ...props }: ComponentProps<typeof DialogPrimitive.Root>) {
  const returnFocus = useReturnFocusRoot(open);
  return (
    <ReturnFocusContext.Provider value={returnFocus}>
      <DialogPrimitive.Root open={open} {...props} />
    </ReturnFocusContext.Provider>
  );
}
export const DialogTrigger = DialogPrimitive.Trigger;
export const DialogClose = DialogPrimitive.Close;

/*
 * Chuyển động (DESIGN.md mục 7): hiệu ứng mở/đóng chỉ khai báo trong `motion-safe:` (tức
 * `@media (prefers-reduced-motion: no-preference)`). Không viết `data-[state=open]:animate-*` rồi hủy bằng
 * `motion-reduce:animate-none`: bộ chọn có thuộc tính `[data-state]` nặng hơn lớp `animate-none` nên lệnh hủy
 * không bao giờ thắng (U-13). Không có hiệu ứng thì Presence của Radix gỡ phần tử ngay khi đóng.
 */
export function DialogOverlay({
  className,
  ...props
}: ComponentProps<typeof DialogPrimitive.Overlay>) {
  return (
    <DialogPrimitive.Overlay
      className={cn(
        "fixed inset-0 z-50 bg-overlay motion-safe:data-[state=open]:animate-fade-in motion-safe:data-[state=closed]:animate-fade-out",
        className,
      )}
      {...props}
    />
  );
}

export type DialogContentProps = ComponentProps<typeof DialogPrimitive.Content> & {
  /** `md` rộng 480px (biểu mẫu ngắn), `lg` rộng 720px, `xl` rộng 920px (biểu mẫu hai cột). */
  size?: "md" | "lg" | "xl";
  /** Tên nút đóng (×) cho trình đọc màn hình. Bắt buộc vì không có chuỗi mặc định. */
  closeLabel?: string;
};

export function DialogContent({
  className,
  children,
  size = "md",
  closeLabel,
  onCloseAutoFocus,
  ...props
}: DialogContentProps) {
  const { common } = useUiStrings();
  const returnFocusProps = useReturnFocusContent(onCloseAutoFocus);
  return (
    <DialogPrimitive.Portal>
      <DialogOverlay />
      <DialogPrimitive.Content
        className={cn(
          "fixed top-1/2 left-1/2 z-50 flex max-h-[calc(100dvh-2rem)] w-[calc(100vw-2rem)] -translate-x-1/2 -translate-y-1/2 flex-col gap-4 rounded-2xl bg-surface p-4 shadow-xl sm:p-6",
          "motion-safe:data-[state=open]:animate-dialog-in motion-safe:data-[state=closed]:animate-dialog-out",
          size === "xl" ? "max-w-[920px]" : size === "lg" ? "max-w-[720px]" : "max-w-[480px]",
          className,
        )}
        {...props}
        {...returnFocusProps}
      >
        {/*
          Vùng cuộn: cao tối đa bằng phần còn lại của hộp thoại (max-h theo viewport) nên
          nội dung dài cuộn bên trong, tiêu đề (DialogHeader) và chân (DialogFooter) dính
          mép trên/dưới. Margin âm + padding chỉ theo chiều ngang (chừa chỗ cho vòng focus bị
          overflow cắt); theo chiều dọc KHÔNG có padding/margin âm, nếu không nội dung cuộn
          sẽ lộ ra phía trên tiêu đề dính (V2-4).
        */}
        <div className="-mx-2 flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-2">
          {children}
        </div>
        {/* z-20 > z-10 của DialogHeader/DialogFooter dính: nút × luôn là phần tử trên cùng tại tâm của nó (V2-2). */}
        <DialogPrimitive.Close
          aria-label={closeLabel ?? common.close}
          className={cn(
            "absolute top-4 right-4 z-20 inline-flex size-9 items-center justify-center rounded-lg text-text-muted transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-subtle motion-reduce:transition-none",
            focusRing,
          )}
        >
          <X aria-hidden className="size-[18px]" />
        </DialogPrimitive.Close>
      </DialogPrimitive.Content>
    </DialogPrimitive.Portal>
  );
}

export function DialogHeader({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      className={cn("sticky top-0 z-10 flex flex-col gap-1.5 bg-surface pb-2 pr-10", className)}
      {...props}
    />
  );
}

export function DialogTitle({
  className,
  ...props
}: ComponentProps<typeof DialogPrimitive.Title>) {
  return (
    <DialogPrimitive.Title
      className={cn("text-h3 font-bold text-text", className)}
      {...props}
    />
  );
}

export function DialogDescription({
  className,
  ...props
}: ComponentProps<typeof DialogPrimitive.Description>) {
  return (
    <DialogPrimitive.Description
      className={cn("text-body text-text-muted", className)}
      {...props}
    />
  );
}

/** Nút căn phải, nút chính ở ngoài cùng bên phải (đặt nút chính cuối cùng); thiếu chỗ (màn hẹp) thì xuống dòng. */
export function DialogFooter({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      className={cn("sticky bottom-0 z-10 flex flex-wrap justify-end gap-3 bg-surface pt-2 pb-1", className)}
      {...props}
    />
  );
}
