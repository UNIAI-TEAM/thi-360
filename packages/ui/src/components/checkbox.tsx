"use client";

import * as CheckboxPrimitive from "@radix-ui/react-checkbox";
import { useCallback, useEffect, useRef, type ComponentProps } from "react";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";

export type CheckboxProps = ComponentProps<typeof CheckboxPrimitive.Root>;

/** `checked="indeterminate"` hiện dấu trừ (chọn một phần). */
export function Checkbox({ className, checked, ref, ...props }: CheckboxProps) {
  const rootRef = useRef<HTMLButtonElement | null>(null);
  const setRootRef = useCallback(
    (node: HTMLButtonElement | null) => {
      rootRef.current = node;
      if (typeof ref === "function") ref(node);
      else if (ref) ref.current = node;
    },
    [ref],
  );

  // Chỉ vẽ nét khi trạng thái đổi sau lần dựng đầu (không chạy hiệu ứng cho ô đã chọn sẵn khi tải trang).
  useEffect(() => {
    const root = rootRef.current;
    if (!root || typeof MutationObserver === "undefined") return;
    let previousState = root.dataset.state;
    const observer = new MutationObserver(() => {
      const nextState = root.dataset.state;
      if (nextState !== previousState) {
        previousState = nextState;
        if (nextState === "checked" || nextState === "indeterminate") {
          root.dataset.animateCheck = "true";
        }
      }
    });
    observer.observe(root, { attributes: true, attributeFilter: ["data-state"] });
    return () => observer.disconnect();
  }, []);

  return (
    <CheckboxPrimitive.Root
      ref={setRootRef}
      checked={checked}
      className={cn(
        "group peer grid size-5 shrink-0 place-items-center rounded-sm border border-border-strong bg-surface text-on-primary transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
        "hover:border-primary-600 disabled:cursor-not-allowed disabled:opacity-50",
        "data-[state=checked]:border-primary-fill data-[state=checked]:bg-primary-fill",
        "data-[state=indeterminate]:border-primary-fill data-[state=indeterminate]:bg-primary-fill",
        focusRing,
        className,
      )}
      {...props}
    >
      <CheckboxPrimitive.Indicator>
        {checked === "indeterminate" ? (
          <svg
            key="indeterminate"
            aria-hidden="true"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth={3}
            strokeLinecap="round"
            strokeLinejoin="round"
            className="size-3.5"
          >
            <path
              d="M5 12h14"
              pathLength={1}
              className="[stroke-dasharray:1] [stroke-dashoffset:0] motion-safe:group-data-[animate-check=true]:animate-check-draw"
            />
          </svg>
        ) : (
          <svg
            key="check"
            aria-hidden="true"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth={3}
            strokeLinecap="round"
            strokeLinejoin="round"
            className="size-3.5"
          >
            {/* Vẽ từ trái xuống đáy rồi lên phải (khớp hình của icon Check 24x24, vẽ nét xuôi chiều). */}
            <path
              d="M4 12 9 17 20 6"
              pathLength={1}
              className="[stroke-dasharray:1] [stroke-dashoffset:0] motion-safe:group-data-[animate-check=true]:animate-check-draw"
            />
          </svg>
        )}
      </CheckboxPrimitive.Indicator>
    </CheckboxPrimitive.Root>
  );
}
