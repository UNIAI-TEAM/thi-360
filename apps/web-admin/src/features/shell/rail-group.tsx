"use client";

import { cn, focusRing } from "@thi360/ui";
import { ChevronDown, type LucideIcon } from "lucide-react";
import { useId, useLayoutEffect, useRef, type CSSProperties, type ReactNode } from "react";
import styles from "./shell.module.css";

export type RailSelection = { id: string; pinned: boolean } | null;

type Props = {
  id: string;
  label: string;
  icon: LucideIcon;
  active: boolean;
  compact: boolean;
  inlineOpen: boolean;
  preview: boolean;
  toggleInline: (next: boolean) => void;
  selection: RailSelection;
  onChange: (next: RailSelection) => void;
  badge?: ReactNode;
  badgeDescription?: string;
  children: ReactNode;
};

/** One trigger per group. Expanded groups live inline; closed desktop groups preview the same links above the scrollport. */
export function RailGroup({
  id,
  label,
  icon: Icon,
  active,
  compact,
  inlineOpen,
  preview,
  toggleInline,
  selection,
  onChange,
  badge,
  badgeDescription,
  children,
}: Props) {
  const root = useRef<HTMLDivElement>(null),
    button = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const focusFirst = useRef(false);
  const listId = useId(),
    panelId = useId(),
    anchor = "--nav-" + panelId.replace(/[^\w-]/g, "");
  const open = preview && !inlineOpen && selection?.id === id;

  useLayoutEffect(() => {
    const content = panel.current,
      trigger = button.current;
    if (!open || !content || !trigger) return;
    if (typeof content.showPopover === "function") {
      content.setAttribute("popover", "manual");
      content.showPopover();
    }
    const anchored = window.CSS?.supports("position-area: right span-bottom");
    const place = () => {
      if (!anchored) {
        const rect = trigger.getBoundingClientRect();
        content.style.left = rect.right + "px";
        content.style.top = Math.max(4, Math.min(rect.top, innerHeight - content.offsetHeight - 4)) + "px";
      }
    };
    place();
    if (focusFirst.current) {
      content.querySelector("a")?.focus();
      focusFirst.current = false;
    }
    const resize = () => {
      if (!trigger.getClientRects().length) onChange(null);
      else place();
    };
    const escape = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      if (content.contains(document.activeElement)) trigger.focus();
      onChange(null);
    };
    const outside = (e: PointerEvent) => {
      if (e.target instanceof Node && !root.current?.contains(e.target)) onChange(null);
    };
    window.addEventListener("resize", resize);
    window.addEventListener("scroll", place, true);
    document.addEventListener("keydown", escape);
    document.addEventListener("pointerdown", outside);
    return () => {
      clearTimeout(timer.current);
      content.hidePopover?.();
      window.removeEventListener("resize", resize);
      window.removeEventListener("scroll", place, true);
      document.removeEventListener("keydown", escape);
      document.removeEventListener("pointerdown", outside);
    };
  }, [open, onChange]);

  function openFromKeyboard() {
    if (open) panel.current?.querySelector("a")?.focus();
    else {
      focusFirst.current = true;
      onChange({ id, pinned: true });
    }
  }

  return (
    <div
      ref={root}
      className={styles.group}
      onPointerEnter={(e) => {
        clearTimeout(timer.current);
        if (preview && !inlineOpen && e.pointerType !== "touch" && !open) onChange({ id, pinned: false });
      }}
      onPointerLeave={() => {
        if (open && !selection?.pinned)
          timer.current = setTimeout(() => {
            if (!panel.current?.contains(document.activeElement)) onChange(null);
          }, 160);
      }}
      onBlur={(e) => {
        if (open && e.relatedTarget instanceof Node && !e.currentTarget.contains(e.relatedTarget))
          onChange(null);
      }}
      onKeyDown={(e) => {
        if (e.key !== "ArrowLeft" || (e.target === button.current && !inlineOpen && !open)) return;
        e.preventDefault();
        onChange(null);
        if (e.target === button.current && inlineOpen) toggleInline(false);
        button.current?.focus();
      }}
    >
      <button
        type="button"
        ref={button}
        data-nav-row
        aria-label={label}
        aria-description={!inlineOpen ? badgeDescription : undefined}
        aria-expanded={inlineOpen || open}
        aria-controls={open ? panelId : listId}
        data-active={active}
        data-preview={open}
        style={{ anchorName: anchor } as CSSProperties}
        className={cn(styles.row, focusRing)}
        onClick={() => {
          clearTimeout(timer.current);
          if (compact) onChange(open && selection?.pinned ? null : { id, pinned: true });
          else {
            onChange(null);
            toggleInline(!inlineOpen);
          }
        }}
        onKeyDown={(e) => {
          if (e.key !== "ArrowRight") return;
          e.preventDefault();
          if (compact) openFromKeyboard();
          else {
            onChange(null);
            toggleInline(true);
          }
        }}
      >
        <Icon aria-hidden className="size-[18px]" />
        <span className={styles.rowLabel}>{label}</span>
        {!inlineOpen && badge}
        <ChevronDown aria-hidden className={cn(styles.chevron, "size-4")} />
      </button>
      <div
        id={listId}
        className={styles.branch}
        data-open={inlineOpen}
        inert={!inlineOpen}
        aria-hidden={!inlineOpen}
      >
        <div className={styles.branchClip}>{children}</div>
      </div>
      {preview && (
        <div
          data-flyout
          inert={!open}
          aria-hidden={!open}
          data-open={open}
          id={panelId}
          ref={panel}
          className={styles.flyout}
          style={{ positionAnchor: anchor } as CSSProperties}
        >
          <div
            className={cn(
              styles.flyoutBox,
              "rounded-lg border border-border bg-surface p-2 text-text shadow-md",
            )}
          >
            <p className="border-b border-border px-2 pb-1.5 text-caption font-semibold text-text-muted">
              {label}
            </p>
            {children}
          </div>
        </div>
      )}
    </div>
  );
}
