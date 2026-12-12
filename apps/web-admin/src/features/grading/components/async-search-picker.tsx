"use client";

import { Button, cn, focusRing, Input } from "@thi360/ui";
import { Check, ChevronDown, Search, X } from "lucide-react";
import { useEffect, useEffectEvent, useId, useRef, useState, type KeyboardEvent } from "react";

export const PICKER_SEARCH_DEBOUNCE_MS = 180;

export interface SearchOptionItem {
  value: string;
  primary: string;
  secondary?: string;
}

export interface AsyncSearchPickerProps {
  id?: string;
  value: string | null;
  selectedLabel: string | null;
  options: readonly SearchOptionItem[];
  loading: boolean;
  error: boolean;
  onRetry: () => void;
  searchText: string;
  onSearchTextChange: (next: string) => void;
  onOpenChange?: (open: boolean) => void;
  onSelect: (value: string) => void;
  onClear?: () => void;
  disabled?: boolean;
  placeholder: string;
  searchPlaceholder: string;
  searchAriaLabel: string;
  listAriaLabel: string;
  loadingLabel: string;
  emptyLabel: string;
  errorLabel: string;
  retryLabel: string;
  clearLabel: string;
  "aria-label"?: string;
  "aria-invalid"?: boolean;
  "aria-describedby"?: string;
  className?: string;
}

export function AsyncSearchPicker({
  id,
  value,
  selectedLabel,
  options,
  loading,
  error,
  onRetry,
  searchText,
  onSearchTextChange,
  onOpenChange,
  onSelect,
  onClear,
  disabled = false,
  placeholder,
  searchPlaceholder,
  searchAriaLabel,
  listAriaLabel,
  loadingLabel,
  emptyLabel,
  errorLabel,
  retryLabel,
  clearLabel,
  "aria-label": ariaLabel,
  "aria-invalid": ariaInvalid,
  "aria-describedby": ariaDescribedBy,
  className,
}: AsyncSearchPickerProps) {
  const [open, setOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState(0);
  const rootRef = useRef<HTMLDivElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const searchInputRef = useRef<HTMLInputElement>(null);
  const listId = useId();

  const updateOpen = (next: boolean) => {
    if (next) setActiveIndex(0);
    setOpen(next);
    onOpenChange?.(next);
  };

  const closeFromOutside = useEffectEvent(() => {
    updateOpen(false);
  });

  useEffect(() => {
    if (!open) return;
    searchInputRef.current?.focus();

    const handlePointerDown = (event: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(event.target as Node)) {
        closeFromOutside();
      }
    };
    document.addEventListener("mousedown", handlePointerDown);
    return () => document.removeEventListener("mousedown", handlePointerDown);
  }, [open]);

  const clampedActive = options.length > 0 ? Math.min(activeIndex, options.length - 1) : -1;

  const handleSearchKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "Escape") {
      event.preventDefault();
      updateOpen(false);
      triggerRef.current?.focus();
    } else if (event.key === "ArrowDown") {
      event.preventDefault();
      if (options.length > 0) setActiveIndex((prev) => (prev + 1) % options.length);
    } else if (event.key === "ArrowUp") {
      event.preventDefault();
      if (options.length > 0) setActiveIndex((prev) => (prev - 1 + options.length) % options.length);
    } else if (event.key === "Enter") {
      event.preventDefault();
      const target = clampedActive >= 0 ? options[clampedActive] : undefined;
      if (target) {
        onSelect(target.value);
        updateOpen(false);
        triggerRef.current?.focus();
      }
    }
  };

  return (
    <div ref={rootRef} className={cn("relative min-w-0", className)}>
      <div className="flex items-center gap-1">
        <button
          ref={triggerRef}
          id={id}
          type="button"
          role="combobox"
          aria-expanded={open}
          aria-haspopup="listbox"
          aria-controls={open ? listId : undefined}
          aria-label={ariaLabel}
          aria-invalid={ariaInvalid}
          aria-describedby={ariaDescribedBy}
          disabled={disabled}
          onClick={() => updateOpen(!open)}
          className={cn(
            "flex min-h-10 w-full items-center justify-between gap-2 rounded-md border border-border bg-surface px-3 py-1.5 text-left text-body text-text shadow-xs transition-colors duration-(--duration-fast) hover:border-border-strong disabled:cursor-not-allowed disabled:opacity-60",
            ariaInvalid && "border-danger",
            focusRing,
          )}
        >
          <span className={cn("min-w-0 truncate", !selectedLabel && "text-text-placeholder")}>
            {selectedLabel ?? placeholder}
          </span>
          <ChevronDown aria-hidden className="size-4 shrink-0 text-text-muted" />
        </button>

        {value && onClear && !disabled && (
          <button
            type="button"
            aria-label={clearLabel}
            onClick={() => {
              onClear();
              onSearchTextChange("");
            }}
            className={cn(
              "inline-flex size-9 shrink-0 items-center justify-center rounded-md border border-border bg-surface text-text-muted hover:bg-subtle hover:text-text",
              focusRing,
            )}
          >
            <X aria-hidden className="size-4" />
          </button>
        )}
      </div>

      {open && (
        <div className="absolute top-full left-0 z-50 mt-1 flex w-full min-w-64 flex-col overflow-hidden rounded-lg border border-border bg-surface shadow-md">
          <div className="border-b border-border p-2">
            <Input
              ref={searchInputRef}
              type="search"
              leadingIcon={<Search />}
              value={searchText}
              onChange={(event) => {
                onSearchTextChange(event.target.value);
                setActiveIndex(0);
              }}
              onKeyDown={handleSearchKeyDown}
              placeholder={searchPlaceholder}
              aria-label={searchAriaLabel}
              autoComplete="off"
              spellCheck={false}
            />
          </div>

          <div
            id={listId}
            role="listbox"
            aria-label={listAriaLabel}
            className="max-h-64 overflow-y-auto p-1"
          >
            {loading ? (
              <p role="status" className="px-3 py-2.5 text-caption text-text-muted">
                {loadingLabel}
              </p>
            ) : error ? (
              <div role="alert" className="flex items-center justify-between gap-2 px-3 py-2 text-caption text-danger">
                <span>{errorLabel}</span>
                <Button type="button" variant="secondary" size="sm" onClick={onRetry}>
                  {retryLabel}
                </Button>
              </div>
            ) : options.length === 0 ? (
              <p role="status" className="px-3 py-2.5 text-caption text-text-muted">
                {emptyLabel}
              </p>
            ) : (
              options.map((option, index) => {
                const selected = option.value === value;
                const highlighted = index === clampedActive;
                return (
                  <div
                    key={option.value}
                    role="option"
                    aria-selected={selected}
                    onMouseDown={(event) => event.preventDefault()}
                    onMouseEnter={() => setActiveIndex(index)}
                    onClick={() => {
                      onSelect(option.value);
                      updateOpen(false);
                      triggerRef.current?.focus();
                    }}
                    className={cn(
                      "flex cursor-pointer items-center justify-between gap-2 rounded-sm px-2.5 py-2 text-body transition-colors",
                      highlighted && "bg-subtle",
                      selected && "text-primary-text",
                    )}
                  >
                    <div className="min-w-0 flex-1">
                      <p className="truncate font-medium text-text">{option.primary}</p>
                      {option.secondary && (
                        <p className="truncate text-caption text-text-muted">{option.secondary}</p>
                      )}
                    </div>
                    {selected && <Check aria-hidden className="size-4 shrink-0 text-primary-text" />}
                  </div>
                );
              })
            )}
          </div>
        </div>
      )}
    </div>
  );
}
