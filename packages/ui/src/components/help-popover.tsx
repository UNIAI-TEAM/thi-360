"use client";

import * as Popover from "@radix-ui/react-popover";
import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";

/** Trợ giúp có hành động: mở bằng hover, focus hoặc chạm. Tab từ nhãn tới hành động rồi tiếp tục trong danh sách. */
export function HelpPopover({ label, description, children, action, onShow, triggerClassName }: {
  label: string;
  description: string;
  children: ReactNode;
  action?: ReactNode;
  onShow?: () => void;
  triggerClassName?: string;
}) {
  const [open, setOpen] = useState(false);
  const descriptionId = useId();
  const root = useRef<HTMLDivElement>(null);
  const content = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const closeTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const returningFocus = useRef(false);
  const hovered = useRef(false);
  useEffect(() => () => clearTimeout(closeTimer.current), []);

  const show = () => {
    clearTimeout(closeTimer.current);
    if (!open) onShow?.();
    setOpen(true);
  };
  const closeWhenOutside = () => {
    clearTimeout(closeTimer.current);
    // Khoảng hở giữa nút và bảng nổi không được làm mất liên kết khi đang đưa chuột tới đó.
    closeTimer.current = setTimeout(() => {
      if (!hovered.current && !root.current?.contains(document.activeElement) && !content.current?.contains(document.activeElement)) setOpen(false);
    }, 180);
  };
  return (
    <div ref={root} className="inline-flex max-w-full" onBlur={(event) => {
      if (!event.currentTarget.contains(event.relatedTarget) && !content.current?.contains(event.relatedTarget)) closeWhenOutside();
    }} onPointerEnter={(event) => {
      if (event.pointerType !== "touch") { hovered.current = true; show(); }
    }} onPointerLeave={() => { hovered.current = false; closeWhenOutside(); }}>
      <Popover.Root open={open} onOpenChange={setOpen} modal={false}>
        <Popover.Trigger asChild>
          <button type="button" ref={trigger} className={cn("inline-flex min-h-8 items-center rounded-full", focusRing, triggerClassName)}
            aria-label={label} aria-describedby={descriptionId}
            onFocus={() => { if (!returningFocus.current) show(); returningFocus.current = false; }}
            onKeyDown={(event) => {
              const first = content.current?.querySelector<HTMLElement>("a[href], button:not(:disabled)");
              if (open && event.key === "Tab" && !event.shiftKey && first) {
                event.preventDefault();
                first.focus();
              }
            }}
            onClick={(event) => { event.preventDefault(); show(); }}>
            {children}
          </button>
        </Popover.Trigger>
        {!open && <span id={descriptionId} hidden>{description}</span>}
        <Popover.Portal>
          <Popover.Content ref={content} side="bottom" align="start" sideOffset={4} collisionPadding={8}
            aria-label={label} aria-describedby={descriptionId}
            className="z-50 w-72 max-w-[calc(100vw-1rem)] origin-(--radix-popover-content-transform-origin) rounded-md border border-border bg-surface p-3 text-body text-text shadow-md motion-safe:data-[state=open]:animate-popover-in motion-safe:data-[state=closed]:animate-popover-out"
            onOpenAutoFocus={(event) => event.preventDefault()}
            onCloseAutoFocus={(event) => event.preventDefault()}
            onEscapeKeyDown={() => {
              if (trigger.current && content.current?.contains(document.activeElement)) {
                returningFocus.current = true;
                trigger.current.focus({ preventScroll: true });
              }
            }}
            onKeyDownCapture={(event) => {
              if (event.key !== "Tab") return;
              const actions = Array.from(event.currentTarget.querySelectorAll<HTMLElement>("a[href], button:not(:disabled)"));
              if (document.activeElement !== (event.shiftKey ? actions[0] : actions.at(-1))) return;
              // Trở lại thứ tự DOM của nhãn khi rời portal: Tab tới mục kế, Shift+Tab về nhãn.
              event.stopPropagation();
              if (event.shiftKey) event.preventDefault();
              returningFocus.current = true;
              trigger.current?.focus({ preventScroll: true });
              if (!event.shiftKey) setOpen(false);
            }}>
            <p id={descriptionId}>{description}</p>
            {action && <div className="mt-2">{action}</div>}
          </Popover.Content>
        </Popover.Portal>
      </Popover.Root>
    </div>
  );
}
