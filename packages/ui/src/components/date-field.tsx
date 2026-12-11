"use client";

import * as Popover from "@radix-ui/react-popover";
import {
  Calendar,
  ChevronLeft,
  ChevronRight,
  ChevronsLeft,
  ChevronsRight,
} from "lucide-react";
import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
  type Ref,
} from "react";
import { cn } from "../lib/cn";
import {
  formatDisplayDateFromIso,
  formatDisplayDateTimeFromLocal,
  getVietnamNowLocal,
  getVietnamTodayIso,
  parseDisplayDateTimeToLocal,
  parseDisplayDateToIso,
  parseIsoDate,
  shiftIsoDate,
  toIsoDate,
} from "../lib/date-time";
import { fieldBase, focusRing } from "../lib/styles";
import { useUiStrings } from "./ui-strings";

const HOURS = Array.from({ length: 24 }, (_, i) => String(i).padStart(2, "0"));
const MINUTES = Array.from({ length: 60 }, (_, i) => String(i).padStart(2, "0"));

function pad2(n: number): string {
  return String(n).padStart(2, "0");
}

function mergeRefs<T>(...refs: Array<Ref<T> | undefined>) {
  return (node: T | null) => {
    for (const ref of refs) {
      if (!ref) continue;
      if (typeof ref === "function") {
        ref(node);
      } else {
        (ref as { current: T | null }).current = node;
      }
    }
  };
}

function mergeDescribedBy(...ids: Array<string | undefined | false>): string | undefined {
  const joined = ids.filter(Boolean).join(" ").trim();
  return joined || undefined;
}

interface CalendarCell {
  iso: string;
  day: number;
  inCurrentMonth: boolean;
  disabled: boolean;
}

function buildMonthGrid(
  year: number,
  monthIndex: number,
  minIso?: string,
  maxIso?: string,
): CalendarCell[][] {
  const firstOfMonth = new Date(Date.UTC(year, monthIndex, 1));
  // Thứ Hai = 0 ... Chủ Nhật = 6
  const startWeekday = (firstOfMonth.getUTCDay() + 6) % 7;
  const gridStart = new Date(Date.UTC(year, monthIndex, 1 - startWeekday));

  const weeks: CalendarCell[][] = [];
  for (let week = 0; week < 6; week++) {
    const row: CalendarCell[] = [];
    for (let col = 0; col < 7; col++) {
      const current = new Date(
        Date.UTC(
          gridStart.getUTCFullYear(),
          gridStart.getUTCMonth(),
          gridStart.getUTCDate() + week * 7 + col,
        ),
      );
      const y = current.getUTCFullYear();
      const m = current.getUTCMonth();
      const d = current.getUTCDate();
      const iso = toIsoDate(y, m + 1, d);
      const disabled = Boolean((minIso && iso < minIso) || (maxIso && iso > maxIso));
      row.push({
        iso,
        day: d,
        inCurrentMonth: y === year && m === monthIndex,
        disabled,
      });
    }
    weeks.push(row);
  }
  return weeks;
}

function addMonths(year: number, monthIndex: number, deltaMonths: number): { year: number; monthIndex: number } {
  const d = new Date(Date.UTC(year, monthIndex + deltaMonths, 1));
  return { year: d.getUTCFullYear(), monthIndex: d.getUTCMonth() };
}

function clampIsoToMonthDay(year: number, monthIndex: number, day: number): string {
  const lastDay = new Date(Date.UTC(year, monthIndex + 1, 0)).getUTCDate();
  return toIsoDate(year, monthIndex + 1, Math.min(day, lastDay));
}

function extractIsoDatePart(localOrIso: string | undefined): string | undefined {
  if (!localOrIso) return undefined;
  const trimmed = localOrIso.trim();
  if (/^\d{4}-\d{2}-\d{2}/.test(trimmed)) {
    const candidate = trimmed.slice(0, 10);
    return parseIsoDate(candidate) ? candidate : undefined;
  }
  return undefined;
}

interface CalendarGridPopoverProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  selectedIso: string;
  minIso?: string;
  maxIso?: string;
  onSelectIso: (iso: string) => void;
  onToday?: () => void;
  todayLabel: string;
  onClear?: () => void;
  clearLabel: string;
  timeSection?: React.ReactNode;
  footerRight?: React.ReactNode;
  triggerRef: React.RefObject<HTMLButtonElement | null>;
  trigger: React.ReactNode;
}

function CalendarGridPopover({
  open,
  onOpenChange,
  selectedIso,
  minIso,
  maxIso,
  onSelectIso,
  onToday,
  todayLabel,
  onClear,
  clearLabel,
  timeSection,
  footerRight,
  triggerRef,
  trigger,
}: CalendarGridPopoverProps) {
  const { dateField: s } = useUiStrings();
  const todayIso = getVietnamTodayIso();

  const resolveInitialFocusIso = useCallback(() => {
    const candidate = parseIsoDate(selectedIso) ? selectedIso : todayIso;
    if (minIso && candidate < minIso) return minIso;
    if (maxIso && candidate > maxIso) return maxIso;
    return candidate;
  }, [selectedIso, todayIso, minIso, maxIso]);

  const initialParts = parseIsoDate(resolveInitialFocusIso()) ?? {
    year: 2026,
    month: 1,
    day: 1,
  };

  const [viewYear, setViewYear] = useState(initialParts.year);
  const [viewMonth, setViewMonth] = useState(initialParts.month - 1);
  const [focusedIso, setFocusedIso] = useState(resolveInitialFocusIso);
  const dayButtonRefs = useRef<Map<string, HTMLButtonElement>>(new Map());
  const pendingFocusIso = useRef<string | null>(null);

  const syncViewToIso = useCallback((iso: string) => {
    const parsed = parseIsoDate(iso);
    if (!parsed) return;
    setViewYear(parsed.year);
    setViewMonth(parsed.month - 1);
    setFocusedIso(iso);
  }, []);

  const handleOpenChange = (nextOpen: boolean) => {
    if (nextOpen) {
      const targetIso = resolveInitialFocusIso();
      syncViewToIso(targetIso);
      pendingFocusIso.current = targetIso;
    }
    onOpenChange(nextOpen);
  };

  useEffect(() => {
    if (!open || !pendingFocusIso.current) return;
    const target = pendingFocusIso.current;
    pendingFocusIso.current = null;
    dayButtonRefs.current.get(target)?.focus({ preventScroll: true });
  }, [open, viewYear, viewMonth, focusedIso]);

  const weeks = useMemo(
    () => buildMonthGrid(viewYear, viewMonth, minIso, maxIso),
    [viewYear, viewMonth, minIso, maxIso],
  );

  const moveFocusToIso = (nextIso: string) => {
    const parsed = parseIsoDate(nextIso);
    if (!parsed) return;
    const sameMonth = parsed.year === viewYear && parsed.month - 1 === viewMonth;
    setViewYear(parsed.year);
    setViewMonth(parsed.month - 1);
    setFocusedIso(nextIso);
    if (sameMonth && dayButtonRefs.current.has(nextIso)) {
      dayButtonRefs.current.get(nextIso)?.focus({ preventScroll: true });
    } else {
      pendingFocusIso.current = nextIso;
    }
  };

  const shiftMonth = (deltaMonths: number) => {
    const next = addMonths(viewYear, viewMonth, deltaMonths);
    setViewYear(next.year);
    setViewMonth(next.monthIndex);
    const currentDay = parseIsoDate(focusedIso)?.day ?? 1;
    setFocusedIso(clampIsoToMonthDay(next.year, next.monthIndex, currentDay));
  };

  const handleGridKeyDown = (event: KeyboardEvent<HTMLButtonElement>, cell: CalendarCell) => {
    let nextIso: string | null = null;
    switch (event.key) {
      case "ArrowLeft":
        nextIso = shiftIsoDate(cell.iso, -1);
        break;
      case "ArrowRight":
        nextIso = shiftIsoDate(cell.iso, 1);
        break;
      case "ArrowUp":
        nextIso = shiftIsoDate(cell.iso, -7);
        break;
      case "ArrowDown":
        nextIso = shiftIsoDate(cell.iso, 7);
        break;
      case "Home": {
        const parsed = parseIsoDate(cell.iso);
        if (parsed) {
          const weekday = (new Date(Date.UTC(parsed.year, parsed.month - 1, parsed.day)).getUTCDay() + 6) % 7;
          nextIso = shiftIsoDate(cell.iso, -weekday);
        }
        break;
      }
      case "End": {
        const parsed = parseIsoDate(cell.iso);
        if (parsed) {
          const weekday = (new Date(Date.UTC(parsed.year, parsed.month - 1, parsed.day)).getUTCDay() + 6) % 7;
          nextIso = shiftIsoDate(cell.iso, 6 - weekday);
        }
        break;
      }
      case "PageUp": {
        const parsed = parseIsoDate(cell.iso);
        if (parsed) {
          const target = addMonths(parsed.year, parsed.month - 1, event.shiftKey ? -12 : -1);
          nextIso = clampIsoToMonthDay(target.year, target.monthIndex, parsed.day);
        }
        break;
      }
      case "PageDown": {
        const parsed = parseIsoDate(cell.iso);
        if (parsed) {
          const target = addMonths(parsed.year, parsed.month - 1, event.shiftKey ? 12 : 1);
          nextIso = clampIsoToMonthDay(target.year, target.monthIndex, parsed.day);
        }
        break;
      }
      case "Enter":
      case " ":
        event.preventDefault();
        if (!cell.disabled) {
          onSelectIso(cell.iso);
        }
        return;
      default:
        return;
    }
    if (nextIso) {
      event.preventDefault();
      moveFocusToIso(nextIso);
    }
  };

  const monthHeading = s.monthYear(viewMonth, viewYear);
  const todayDisabled = Boolean((minIso && todayIso < minIso) || (maxIso && todayIso > maxIso));

  return (
    <Popover.Root open={open} onOpenChange={handleOpenChange} modal={false}>
      <Popover.Trigger asChild>{trigger}</Popover.Trigger>
      <Popover.Portal>
        <Popover.Content
          role="dialog"
          aria-modal="false"
          aria-label={s.calendarDialogLabel}
          side="bottom"
          align="start"
          sideOffset={4}
          collisionPadding={8}
          avoidCollisions
          onOpenAutoFocus={(event) => {
            event.preventDefault();
            const target = pendingFocusIso.current ?? focusedIso;
            pendingFocusIso.current = null;
            dayButtonRefs.current.get(target)?.focus({ preventScroll: true });
          }}
          onCloseAutoFocus={(event) => {
            event.preventDefault();
            triggerRef.current?.focus({ preventScroll: true });
          }}
          className="z-50 w-72 max-w-[calc(100vw-1rem)] origin-(--radix-popover-content-transform-origin) rounded-lg border border-border bg-surface p-3 text-body text-text shadow-md motion-safe:data-[state=open]:animate-popover-in motion-safe:data-[state=closed]:animate-popover-out"
        >
          <div className="mb-2 flex items-center justify-between gap-1">
            <div className="flex items-center gap-0.5">
              <button
                type="button"
                aria-label={s.previousYear}
                onClick={() => shiftMonth(-12)}
                className={cn(
                  "inline-flex size-8 items-center justify-center rounded-sm text-text-secondary transition-colors hover:bg-subtle hover:text-text",
                  focusRing,
                )}
              >
                <ChevronsLeft aria-hidden className="size-4" />
              </button>
              <button
                type="button"
                aria-label={s.previousMonth}
                onClick={() => shiftMonth(-1)}
                className={cn(
                  "inline-flex size-8 items-center justify-center rounded-sm text-text-secondary transition-colors hover:bg-subtle hover:text-text",
                  focusRing,
                )}
              >
                <ChevronLeft aria-hidden className="size-4" />
              </button>
            </div>
            <span aria-live="polite" className="text-label font-semibold text-text tabular-nums">
              {monthHeading}
            </span>
            <div className="flex items-center gap-0.5">
              <button
                type="button"
                aria-label={s.nextMonth}
                onClick={() => shiftMonth(1)}
                className={cn(
                  "inline-flex size-8 items-center justify-center rounded-sm text-text-secondary transition-colors hover:bg-subtle hover:text-text",
                  focusRing,
                )}
              >
                <ChevronRight aria-hidden className="size-4" />
              </button>
              <button
                type="button"
                aria-label={s.nextYear}
                onClick={() => shiftMonth(12)}
                className={cn(
                  "inline-flex size-8 items-center justify-center rounded-sm text-text-secondary transition-colors hover:bg-subtle hover:text-text",
                  focusRing,
                )}
              >
                <ChevronsRight aria-hidden className="size-4" />
              </button>
            </div>
          </div>

          <table role="grid" aria-label={monthHeading} className="w-full border-collapse">
            <thead>
              <tr>
                {s.weekdayShort.map((shortName, idx) => (
                  <th
                    key={shortName}
                    scope="col"
                    abbr={s.weekdayFull[idx]}
                    className="pb-1.5 text-center text-caption font-medium text-text-muted"
                  >
                    {shortName}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {weeks.map((week, rowIdx) => (
                <tr key={rowIdx}>
                  {week.map((cell) => {
                    const isSelected = cell.iso === selectedIso;
                    const isToday = cell.iso === todayIso;
                    const isFocused = cell.iso === focusedIso;
                    const fullLabel = formatDisplayDateFromIso(cell.iso);
                    return (
                      <td
                        key={cell.iso}
                        role="gridcell"
                        aria-selected={isSelected || undefined}
                        className="p-0.5 text-center"
                      >
                        <button
                          ref={(el) => {
                            if (el) {
                              dayButtonRefs.current.set(cell.iso, el);
                            } else {
                              dayButtonRefs.current.delete(cell.iso);
                            }
                          }}
                          type="button"
                          tabIndex={isFocused ? 0 : -1}
                          aria-label={fullLabel}
                          aria-current={isToday ? "date" : undefined}
                          aria-disabled={cell.disabled || undefined}
                          onFocus={() => setFocusedIso(cell.iso)}
                          onClick={() => {
                            if (!cell.disabled) {
                              onSelectIso(cell.iso);
                            }
                          }}
                          onKeyDown={(event) => handleGridKeyDown(event, cell)}
                          className={cn(
                            "inline-flex size-8 items-center justify-center rounded-sm text-body tabular-nums transition-colors",
                            focusRing,
                            isSelected
                              ? "bg-primary-fill font-semibold text-on-primary"
                              : cell.disabled
                                ? "cursor-not-allowed text-text-muted/40 line-through"
                                : cell.inCurrentMonth
                                  ? "text-text hover:bg-subtle"
                                  : "text-text-muted hover:bg-subtle",
                            isToday && !isSelected && "border border-primary-600 font-semibold text-primary-text",
                          )}
                        >
                          {cell.day}
                        </button>
                      </td>
                    );
                  })}
                </tr>
              ))}
            </tbody>
          </table>

          {timeSection}

          <div className="mt-2.5 flex items-center justify-between gap-2 border-t border-border pt-2">
            <div className="flex items-center gap-1.5">
              {onToday && (
                <button
                  type="button"
                  disabled={todayDisabled}
                  onClick={onToday}
                  className={cn(
                    "rounded-sm px-2 py-1 text-caption font-medium text-primary-text transition-colors hover:bg-primary-50 disabled:cursor-not-allowed disabled:opacity-45",
                    focusRing,
                  )}
                >
                  {todayLabel}
                </button>
              )}
              {onClear && (
                <button
                  type="button"
                  onClick={onClear}
                  className={cn(
                    "rounded-sm px-2 py-1 text-caption font-medium text-text-secondary transition-colors hover:bg-subtle hover:text-text",
                    focusRing,
                  )}
                >
                  {clearLabel}
                </button>
              )}
            </div>
            {footerRight}
          </div>
        </Popover.Content>
      </Popover.Portal>
    </Popover.Root>
  );
}

export interface DateFieldProps {
  id?: string;
  name?: string;
  /** Giá trị ISO `yyyy-mm-dd` hoặc `""`. */
  value: string;
  /** Gọi khi giá trị hợp lệ đổi (hoặc xóa về `""`). */
  onChange: (isoDate: string) => void;
  /** Giới hạn dưới dạng `yyyy-mm-dd`. */
  min?: string;
  /** Giới hạn trên dạng `yyyy-mm-dd`. */
  max?: string;
  required?: boolean;
  disabled?: boolean;
  size?: "md" | "lg";
  placeholder?: string;
  className?: string;
  inputClassName?: string;
  "aria-label"?: string;
  "aria-labelledby"?: string;
  "aria-describedby"?: string;
  "aria-invalid"?: boolean | "true" | "false";
  "aria-required"?: boolean | "true" | "false";
  onValidityChange?: (error: string | null) => void;
  hideInlineError?: boolean;
  onBlur?: () => void;
  ref?: Ref<HTMLInputElement>;
}

/**
 * Ô nhập ngày chuẩn `dd/mm/yyyy` không phụ thuộc ngôn ngữ/vùng máy người dùng.
 * Trao đổi với code bằng chuỗi ISO `yyyy-mm-dd` (hoặc `""`).
 */
export function DateField({
  id,
  name,
  value,
  onChange,
  min,
  max,
  required,
  disabled,
  size = "md",
  placeholder,
  className,
  inputClassName,
  "aria-label": ariaLabel,
  "aria-labelledby": ariaLabelledBy,
  "aria-describedby": ariaDescribedBy,
  "aria-invalid": externalInvalid,
  "aria-required": ariaRequired,
  onValidityChange,
  hideInlineError = false,
  onBlur,
  ref,
}: DateFieldProps) {
  const { dateField: s } = useUiStrings();
  const localErrorId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const lastCommittedRef = useRef<string>(value);

  const [text, setText] = useState<string>(() => formatDisplayDateFromIso(value));
  const [showError, setShowError] = useState(false);
  const [open, setOpen] = useState(false);

  // Đồng bộ khi prop `value` đổi từ bên ngoài (ví dụ bấm Xóa bộ lọc hoặc tải bản ghi mới).
  if (value !== lastCommittedRef.current) {
    lastCommittedRef.current = value;
    const nextDisplay = formatDisplayDateFromIso(value);
    if (nextDisplay !== text) {
      setText(nextDisplay);
    }
    if (showError) {
      setShowError(false);
    }
  }

  const minIso = extractIsoDatePart(min);
  const maxIso = extractIsoDatePart(max);

  const validateText = useCallback(
    (raw: string): { iso: string | null; error: string | null } => {
      const trimmed = raw.trim();
      if (!trimmed) {
        return {
          iso: "",
          error: required ? s.requiredError : null,
        };
      }
      const parsedIso = parseDisplayDateToIso(trimmed);
      if (!parsedIso) {
        return { iso: null, error: s.invalidDateError };
      }
      if (minIso && parsedIso < minIso) {
        return { iso: parsedIso, error: s.minDateError(formatDisplayDateFromIso(minIso)) };
      }
      if (maxIso && parsedIso > maxIso) {
        return { iso: parsedIso, error: s.maxDateError(formatDisplayDateFromIso(maxIso)) };
      }
      return { iso: parsedIso, error: null };
    },
    [required, minIso, maxIso, s],
  );

  const { error: validationError } = useMemo(() => validateText(text), [validateText, text]);

  useEffect(() => {
    inputRef.current?.setCustomValidity(validationError ?? "");
    onValidityChange?.(validationError);
  }, [validationError, onValidityChange]);

  const commitIso = useCallback(
    (iso: string, nextDisplay: string) => {
      lastCommittedRef.current = iso;
      setText(nextDisplay);
      setShowError(false);
      onChange(iso);
    },
    [onChange],
  );

  const handleTextChange = (raw: string) => {
    setText(raw);
    const { iso, error } = validateText(raw);
    if (error === null) {
      setShowError(false);
    }
    if (iso !== null && iso !== lastCommittedRef.current) {
      lastCommittedRef.current = iso;
      onChange(iso);
    }
  };

  const handleBlur = () => {
    const { iso, error } = validateText(text);
    if (iso !== null) {
      const normalized = formatDisplayDateFromIso(iso);
      if (normalized !== text) {
        setText(normalized);
      }
      if (iso !== lastCommittedRef.current) {
        lastCommittedRef.current = iso;
        onChange(iso);
      }
    }
    setShowError(Boolean(error));
    onBlur?.();
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.nativeEvent.isComposing) return;
    if (event.key === "Enter") {
      const { iso, error } = validateText(text);
      if (error) {
        setShowError(true);
        inputRef.current?.setCustomValidity(error);
      } else if (iso !== null) {
        setShowError(false);
        setText(formatDisplayDateFromIso(iso));
        if (iso !== lastCommittedRef.current) {
          lastCommittedRef.current = iso;
          onChange(iso);
        }
      }
    }
  };

  const inlineError = !hideInlineError && showError && validationError ? validationError : undefined;
  const isInvalid =
    externalInvalid === true || externalInvalid === "true" || Boolean(showError && validationError);

  return (
    <div className={cn("flex min-w-0 flex-col gap-1", className)}>
      <div className="relative w-full">
        <input
          ref={mergeRefs(inputRef, ref)}
          id={id}
          name={name}
          type="text"
          inputMode="numeric"
          autoComplete="off"
          autoCorrect="off"
          autoCapitalize="none"
          spellCheck={false}
          maxLength={10}
          disabled={disabled}
          required={required}
          value={text}
          placeholder={placeholder ?? s.datePlaceholder}
          aria-label={ariaLabel}
          aria-labelledby={ariaLabelledBy}
          aria-invalid={isInvalid ? true : undefined}
          aria-required={ariaRequired}
          aria-describedby={mergeDescribedBy(ariaDescribedBy, inlineError && localErrorId)}
          onChange={(event) => handleTextChange(event.target.value)}
          onBlur={handleBlur}
          onKeyDown={handleKeyDown}
          onInvalid={(event) => {
            event.preventDefault();
            setShowError(true);
          }}
          className={cn(
            fieldBase,
            size === "lg" ? "h-12" : "h-10",
            "ps-3 pe-10 tabular-nums",
            inputClassName,
          )}
        />
        <CalendarGridPopover
          open={open}
          onOpenChange={setOpen}
          selectedIso={parseIsoDate(value) ? value : ""}
          minIso={minIso}
          maxIso={maxIso}
          onSelectIso={(iso) => {
            commitIso(iso, formatDisplayDateFromIso(iso));
            setOpen(false);
          }}
          onToday={() => {
            const today = getVietnamTodayIso();
            commitIso(today, formatDisplayDateFromIso(today));
            setOpen(false);
          }}
          todayLabel={s.today}
          onClear={
            !required && (value || text)
              ? () => {
                  commitIso("", "");
                  setOpen(false);
                }
              : undefined
          }
          clearLabel={s.clear}
          triggerRef={triggerRef}
          trigger={
            <button
              ref={triggerRef}
              type="button"
              disabled={disabled}
              aria-label={s.openCalendar}
              aria-expanded={open}
              aria-haspopup="dialog"
              className={cn(
                "absolute inset-y-0 end-0 inline-flex w-10 items-center justify-center rounded-e-md text-text-muted transition-colors hover:text-text disabled:cursor-not-allowed disabled:opacity-45",
                focusRing,
              )}
            >
              <Calendar aria-hidden className="size-4" />
            </button>
          }
        />
      </div>
      {inlineError && (
        <p id={localErrorId} role="alert" className="text-caption text-danger">
          {inlineError}
        </p>
      )}
    </div>
  );
}

export interface DateTimeFieldProps {
  id?: string;
  name?: string;
  /** Giá trị giờ Việt Nam `yyyy-mm-ddTHH:mm` hoặc `""`. */
  value: string;
  /** Gọi khi giá trị hợp lệ đổi (hoặc xóa về `""`). */
  onChange: (localDateTime: string) => void;
  /** Giới hạn dưới dạng `yyyy-mm-dd` hoặc `yyyy-mm-ddTHH:mm`. */
  min?: string;
  /** Giới hạn trên dạng `yyyy-mm-dd` hoặc `yyyy-mm-ddTHH:mm`. */
  max?: string;
  required?: boolean;
  disabled?: boolean;
  size?: "md" | "lg";
  placeholder?: string;
  className?: string;
  inputClassName?: string;
  "aria-label"?: string;
  "aria-labelledby"?: string;
  "aria-describedby"?: string;
  "aria-invalid"?: boolean | "true" | "false";
  "aria-required"?: boolean | "true" | "false";
  onValidityChange?: (error: string | null) => void;
  hideInlineError?: boolean;
  onBlur?: () => void;
  ref?: Ref<HTMLInputElement>;
}

function splitLocalDateTime(localValue: string): { date: string; hour: string; minute: string } {
  const match = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2})/.exec(localValue.trim());
  if (!match) {
    return { date: "", hour: "00", minute: "00" };
  }
  return { date: match[1]!, hour: match[2]!, minute: match[3]! };
}

/**
 * Ô nhập ngày giờ chuẩn `dd/mm/yyyy HH:mm` (24 giờ, múi giờ Việt Nam) không phụ thuộc máy người dùng.
 * Trao đổi với code bằng chuỗi `yyyy-mm-ddTHH:mm` (hoặc `""`).
 */
export function DateTimeField({
  id,
  name,
  value,
  onChange,
  min,
  max,
  required,
  disabled,
  size = "md",
  placeholder,
  className,
  inputClassName,
  "aria-label": ariaLabel,
  "aria-labelledby": ariaLabelledBy,
  "aria-describedby": ariaDescribedBy,
  "aria-invalid": externalInvalid,
  "aria-required": ariaRequired,
  onValidityChange,
  hideInlineError = false,
  onBlur,
  ref,
}: DateTimeFieldProps) {
  const { dateField: s } = useUiStrings();
  const localErrorId = useId();
  const hourId = useId();
  const minuteId = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const triggerRef = useRef<HTMLButtonElement>(null);
  const lastCommittedRef = useRef<string>(value);

  const [text, setText] = useState<string>(() => formatDisplayDateTimeFromLocal(value));
  const [showError, setShowError] = useState(false);
  const [open, setOpen] = useState(false);

  if (value !== lastCommittedRef.current) {
    lastCommittedRef.current = value;
    const nextDisplay = formatDisplayDateTimeFromLocal(value);
    if (nextDisplay !== text) {
      setText(nextDisplay);
    }
    if (showError) {
      setShowError(false);
    }
  }

  const minIso = extractIsoDatePart(min);
  const maxIso = extractIsoDatePart(max);

  const validateText = useCallback(
    (raw: string): { localValue: string | null; error: string | null } => {
      const trimmed = raw.trim();
      if (!trimmed) {
        return {
          localValue: "",
          error: required ? s.requiredError : null,
        };
      }
      const parsedLocal = parseDisplayDateTimeToLocal(trimmed);
      if (!parsedLocal) {
        return { localValue: null, error: s.invalidDateTimeError };
      }
      const datePart = parsedLocal.slice(0, 10);
      if (minIso && datePart < minIso) {
        return { localValue: parsedLocal, error: s.minDateError(formatDisplayDateFromIso(minIso)) };
      }
      if (maxIso && datePart > maxIso) {
        return { localValue: parsedLocal, error: s.maxDateError(formatDisplayDateFromIso(maxIso)) };
      }
      return { localValue: parsedLocal, error: null };
    },
    [required, minIso, maxIso, s],
  );

  const { error: validationError } = useMemo(() => validateText(text), [validateText, text]);

  useEffect(() => {
    inputRef.current?.setCustomValidity(validationError ?? "");
    onValidityChange?.(validationError);
  }, [validationError, onValidityChange]);

  const commitLocal = useCallback(
    (localValue: string) => {
      lastCommittedRef.current = localValue;
      setText(formatDisplayDateTimeFromLocal(localValue));
      setShowError(false);
      onChange(localValue);
    },
    [onChange],
  );

  const handleTextChange = (raw: string) => {
    setText(raw);
    const { localValue, error } = validateText(raw);
    if (error === null) {
      setShowError(false);
    }
    if (localValue !== null && localValue !== lastCommittedRef.current) {
      lastCommittedRef.current = localValue;
      onChange(localValue);
    }
  };

  const handleBlur = () => {
    const { localValue, error } = validateText(text);
    if (localValue !== null) {
      const normalized = formatDisplayDateTimeFromLocal(localValue);
      if (normalized !== text) {
        setText(normalized);
      }
      if (localValue !== lastCommittedRef.current) {
        lastCommittedRef.current = localValue;
        onChange(localValue);
      }
    }
    setShowError(Boolean(error));
    onBlur?.();
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.nativeEvent.isComposing) return;
    if (event.key === "Enter") {
      const { localValue, error } = validateText(text);
      if (error) {
        setShowError(true);
        inputRef.current?.setCustomValidity(error);
      } else if (localValue !== null) {
        setShowError(false);
        setText(formatDisplayDateTimeFromLocal(localValue));
        if (localValue !== lastCommittedRef.current) {
          lastCommittedRef.current = localValue;
          onChange(localValue);
        }
      }
    }
  };

  const parts = splitLocalDateTime(value);
  const inlineError = !hideInlineError && showError && validationError ? validationError : undefined;
  const isInvalid =
    externalInvalid === true || externalInvalid === "true" || Boolean(showError && validationError);

  const updateTime = (nextHour: string, nextMinute: string) => {
    const baseDate = parts.date || getVietnamTodayIso();
    commitLocal(`${baseDate}T${pad2(Number(nextHour))}:${pad2(Number(nextMinute))}`);
  };

  return (
    <div className={cn("flex min-w-0 flex-col gap-1", className)}>
      <div className="relative w-full">
        <input
          ref={mergeRefs(inputRef, ref)}
          id={id}
          name={name}
          type="text"
          inputMode="numeric"
          autoComplete="off"
          autoCorrect="off"
          autoCapitalize="none"
          spellCheck={false}
          maxLength={16}
          disabled={disabled}
          required={required}
          value={text}
          placeholder={placeholder ?? s.dateTimePlaceholder}
          aria-label={ariaLabel}
          aria-labelledby={ariaLabelledBy}
          aria-invalid={isInvalid ? true : undefined}
          aria-required={ariaRequired}
          aria-describedby={mergeDescribedBy(ariaDescribedBy, inlineError && localErrorId)}
          onChange={(event) => handleTextChange(event.target.value)}
          onBlur={handleBlur}
          onKeyDown={handleKeyDown}
          onInvalid={(event) => {
            event.preventDefault();
            setShowError(true);
          }}
          className={cn(
            fieldBase,
            size === "lg" ? "h-12" : "h-10",
            "ps-3 pe-10 tabular-nums",
            inputClassName,
          )}
        />
        <CalendarGridPopover
          open={open}
          onOpenChange={setOpen}
          selectedIso={parts.date}
          minIso={minIso}
          maxIso={maxIso}
          onSelectIso={(iso) => {
            commitLocal(`${iso}T${parts.hour}:${parts.minute}`);
          }}
          onToday={() => {
            commitLocal(getVietnamNowLocal());
            setOpen(false);
          }}
          todayLabel={s.now}
          onClear={
            !required && (value || text)
              ? () => {
                  commitLocal("");
                  setOpen(false);
                }
              : undefined
          }
          clearLabel={s.clear}
          timeSection={
            <div className="mt-2.5 flex items-center justify-between gap-2 border-t border-border pt-2.5">
              <span className="text-caption font-medium text-text-secondary">{s.timeLabel}</span>
              <div className="flex items-center gap-1.5">
                <select
                  id={hourId}
                  aria-label={s.hourLabel}
                  value={parts.hour}
                  onChange={(event) => updateTime(event.target.value, parts.minute)}
                  className={cn(
                    "h-8 rounded-sm border border-border bg-surface px-2 text-body text-text tabular-nums",
                    focusRing,
                  )}
                >
                  {HOURS.map((h) => (
                    <option key={h} value={h}>
                      {h}
                    </option>
                  ))}
                </select>
                <span aria-hidden className="font-semibold text-text-muted">
                  :
                </span>
                <select
                  id={minuteId}
                  aria-label={s.minuteLabel}
                  value={parts.minute}
                  onChange={(event) => updateTime(parts.hour, event.target.value)}
                  className={cn(
                    "h-8 rounded-sm border border-border bg-surface px-2 text-body text-text tabular-nums",
                    focusRing,
                  )}
                >
                  {MINUTES.map((m) => (
                    <option key={m} value={m}>
                      {m}
                    </option>
                  ))}
                </select>
              </div>
            </div>
          }
          footerRight={
            <button
              type="button"
              onClick={() => setOpen(false)}
              className={cn(
                "rounded-sm bg-primary-fill px-2.5 py-1 text-caption font-semibold text-on-primary transition-colors hover:bg-primary-fill-hover",
                focusRing,
              )}
            >
              {s.done}
            </button>
          }
          triggerRef={triggerRef}
          trigger={
            <button
              ref={triggerRef}
              type="button"
              disabled={disabled}
              aria-label={s.openCalendar}
              aria-expanded={open}
              aria-haspopup="dialog"
              className={cn(
                "absolute inset-y-0 end-0 inline-flex w-10 items-center justify-center rounded-e-md text-text-muted transition-colors hover:text-text disabled:cursor-not-allowed disabled:opacity-45",
                focusRing,
              )}
            >
              <Calendar aria-hidden className="size-4" />
            </button>
          }
        />
      </div>
      {inlineError && (
        <p id={localErrorId} role="alert" className="text-caption text-danger">
          {inlineError}
        </p>
      )}
    </div>
  );
}
