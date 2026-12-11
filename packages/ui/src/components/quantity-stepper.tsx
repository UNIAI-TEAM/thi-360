"use client";

import { Minus, Plus } from "lucide-react";
import { useEffect, useState, type KeyboardEvent } from "react";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";

export type QuantityStepperProps = {
  value: number;
  min?: number;
  max?: number;
  onChange: (value: number) => void;
  disabled?: boolean;
  label: string;
  decrementLabel: string;
  incrementLabel: string;
  size?: "sm" | "md" | "lg";
  id?: string;
  className?: string;
};

function clampValue(raw: number, min: number, max: number): number {
  const normalized = Number.isFinite(raw) ? Math.trunc(raw) : min;
  if (max < min) return min;
  return Math.min(max, Math.max(min, normalized));
}

// Expand hit area outward on coarse pointers to >=44x44px (DESIGN.md) without overlapping the middle input.
const SIZE_CLASSES = {
  sm: {
    root: "h-9",
    button: "w-9",
    decrementTouch:
      "pointer-coarse:after:absolute pointer-coarse:after:-inset-y-1.25 pointer-coarse:after:-left-2.5 pointer-coarse:after:right-0",
    incrementTouch:
      "pointer-coarse:after:absolute pointer-coarse:after:-inset-y-1.25 pointer-coarse:after:left-0 pointer-coarse:after:-right-2.5",
    input: "w-10",
  },
  md: {
    root: "h-10",
    button: "w-10",
    decrementTouch:
      "pointer-coarse:after:absolute pointer-coarse:after:-inset-y-1 pointer-coarse:after:-left-1.25 pointer-coarse:after:right-0",
    incrementTouch:
      "pointer-coarse:after:absolute pointer-coarse:after:-inset-y-1 pointer-coarse:after:left-0 pointer-coarse:after:-right-1.25",
    input: "w-11",
  },
  lg: {
    root: "h-12",
    button: "w-12",
    decrementTouch: "",
    incrementTouch: "",
    input: "w-12",
  },
} as const;

export function QuantityStepper({
  value,
  min = 1,
  max = 10,
  onChange,
  disabled = false,
  label,
  decrementLabel,
  incrementLabel,
  size = "md",
  id,
  className,
}: QuantityStepperProps) {
  const clampedValue = clampValue(value, min, max);
  const [draft, setDraft] = useState(() => String(clampedValue));

  useEffect(() => {
    setDraft(String(clampedValue));
  }, [clampedValue]);

  const commit = (next: number) => {
    const clamped = clampValue(next, min, max);
    setDraft(String(clamped));
    if (clamped !== clampedValue) {
      onChange(clamped);
    }
  };

  const commitDraft = () => {
    if (draft === "") {
      setDraft(String(clampedValue));
      return;
    }
    const parsed = Number.parseInt(draft, 10);
    if (Number.isNaN(parsed)) {
      setDraft(String(clampedValue));
      return;
    }
    commit(parsed);
  };

  const handleInputChange = (raw: string) => {
    if (disabled) return;
    const digits = raw.replace(/\D+/g, "");
    if (digits === "") {
      if (raw === "") {
        setDraft("");
      }
      return;
    }
    const parsed = Number.parseInt(digits, 10);
    if (parsed > max) {
      commit(max);
      return;
    }
    if (parsed < min) {
      if (parsed > 0 && parsed * 10 <= max) {
        setDraft(digits);
      } else {
        commit(min);
      }
      return;
    }
    commit(parsed);
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (disabled) return;
    switch (event.key) {
      case "ArrowUp":
        event.preventDefault();
        commit(clampedValue + 1);
        break;
      case "ArrowDown":
        event.preventDefault();
        commit(clampedValue - 1);
        break;
      case "Home":
        event.preventDefault();
        commit(min);
        break;
      case "End":
        event.preventDefault();
        commit(max);
        break;
      case "Enter":
        commitDraft();
        break;
      default:
        break;
    }
  };

  const sizes = SIZE_CLASSES[size];
  const canDecrement = !disabled && clampedValue > min;
  const canIncrement = !disabled && clampedValue < max;

  return (
    <div
      data-slot="quantity-stepper"
      className={cn(
        "inline-flex items-stretch rounded-md border border-border bg-surface text-text shadow-xs transition-[color,background-color,border-color,box-shadow] duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
        disabled
          ? "cursor-not-allowed bg-subtle opacity-60"
          : "hover:border-border-strong focus-within:border-primary-text focus-within:ring-3 focus-within:ring-primary-text/15",
        sizes.root,
        className,
      )}
    >
      <button
        type="button"
        aria-label={decrementLabel}
        disabled={!canDecrement}
        onClick={() => commit(clampedValue - 1)}
        className={cn(
          "relative inline-flex shrink-0 items-center justify-center rounded-l-[calc(var(--radius-md)-1px)] border-r border-border text-text-secondary transition-colors hover:bg-subtle hover:text-text disabled:pointer-events-none disabled:opacity-40",
          focusRing,
          sizes.button,
          sizes.decrementTouch,
        )}
      >
        <Minus aria-hidden className="size-4" />
      </button>
      <input
        id={id}
        type="text"
        inputMode="numeric"
        pattern="[0-9]*"
        role="spinbutton"
        aria-label={label}
        aria-valuenow={clampedValue}
        aria-valuemin={min}
        aria-valuemax={max}
        value={draft}
        disabled={disabled}
        autoComplete="off"
        onChange={(event) => handleInputChange(event.target.value)}
        onBlur={commitDraft}
        onKeyDown={handleKeyDown}
        className={cn(
          "min-w-0 bg-transparent text-center text-body font-medium tabular-nums text-text focus:outline-hidden disabled:cursor-not-allowed",
          sizes.input,
        )}
      />
      <button
        type="button"
        aria-label={incrementLabel}
        disabled={!canIncrement}
        onClick={() => commit(clampedValue + 1)}
        className={cn(
          "relative inline-flex shrink-0 items-center justify-center rounded-r-[calc(var(--radius-md)-1px)] border-l border-border text-text-secondary transition-colors hover:bg-subtle hover:text-text disabled:pointer-events-none disabled:opacity-40",
          focusRing,
          sizes.button,
          sizes.incrementTouch,
        )}
      >
        <Plus aria-hidden className="size-4" />
      </button>
    </div>
  );
}
