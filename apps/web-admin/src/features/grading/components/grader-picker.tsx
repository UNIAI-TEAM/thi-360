"use client";

import { useQuery } from "@tanstack/react-query";
import { Button, cn, focusRing, Input } from "@thi360/ui";
import { Check, ChevronDown, Search, X } from "lucide-react";
import { useTranslations } from "next-intl";
import {
  useEffect,
  useEffectEvent,
  useId,
  useMemo,
  useRef,
  useState,
  type KeyboardEvent,
} from "react";
import { listExams } from "@/features/exams/api";
import type { ExamSummary } from "@/features/exams/types";
import { defaultGradingApiDeps, type GradingApiDeps } from "../api";
import { useEligibleGraders } from "../queries";
import type { GraderOptionView } from "../types";

const SEARCH_DEBOUNCE_MS = 180;

interface SearchOptionItem {
  value: string;
  primary: string;
  secondary?: string;
}

function useDebouncedValue(value: string, delayMs: number): string {
  const trimmed = value.trim();
  const [debounced, setDebounced] = useState(trimmed);
  useEffect(() => {
    const timer = window.setTimeout(() => setDebounced(trimmed), trimmed === "" ? 0 : delayMs);
    return () => window.clearTimeout(timer);
  }, [trimmed, delayMs]);
  return trimmed === "" ? "" : debounced;
}

interface AsyncSearchPickerProps {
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

function AsyncSearchPicker({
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

export function formatGraderLabel(grader: { fullName?: string; email?: string } | null | undefined): string {
  if (!grader) return "";
  const name = grader.fullName?.trim();
  const email = grader.email?.trim();
  if (name && email) return `${name} (${email})`;
  return name || email || "";
}

export interface GraderPickerProps {
  id?: string;
  value: string | null;
  selectedGrader?: { fullName?: string; email?: string } | null;
  onChange: (grader: GraderOptionView | null) => void;
  disabled?: boolean;
  allowClear?: boolean;
  placeholder?: string;
  "aria-label"?: string;
  "aria-invalid"?: boolean;
  "aria-describedby"?: string;
  className?: string;
  deps?: Pick<GradingApiDeps, "listEligibleGraders">;
}

export function GraderPicker({
  id,
  value,
  selectedGrader,
  onChange,
  disabled = false,
  allowClear = true,
  placeholder,
  "aria-label": ariaLabel,
  "aria-invalid": ariaInvalid,
  "aria-describedby": ariaDescribedBy,
  className,
  deps = defaultGradingApiDeps,
}: GraderPickerProps) {
  const t = useTranslations("grading.graderPicker");
  const [open, setOpen] = useState(false);
  const [searchText, setSearchText] = useState("");
  const debouncedQuery = useDebouncedValue(searchText, SEARCH_DEBOUNCE_MS);
  const [cached, setCached] = useState<Record<string, GraderOptionView>>({});

  const gradersQuery = useEligibleGraders(debouncedQuery, open && !disabled, deps);

  const byId = useMemo(() => {
    const map: Record<string, GraderOptionView> = { ...cached };
    for (const item of gradersQuery.data ?? []) {
      map[item.userId] = item;
    }
    return map;
  }, [cached, gradersQuery.data]);

  const options = useMemo<SearchOptionItem[]>(
    () =>
      (gradersQuery.data ?? []).map((item) => ({
        value: item.userId,
        primary: item.fullName,
        secondary: item.email,
      })),
    [gradersQuery.data],
  );

  const selectedLabel = useMemo(() => {
    if (!value) return null;
    const found = byId[value] ?? selectedGrader;
    const formatted = formatGraderLabel(found);
    return formatted || t("selectedFallback");
  }, [byId, selectedGrader, t, value]);

  return (
    <AsyncSearchPicker
      id={id}
      value={value}
      selectedLabel={selectedLabel}
      options={options}
      loading={gradersQuery.isLoading || gradersQuery.isFetching}
      error={gradersQuery.isError}
      onRetry={() => void gradersQuery.refetch()}
      searchText={searchText}
      onSearchTextChange={setSearchText}
      onOpenChange={setOpen}
      onSelect={(userId) => {
        const chosen = byId[userId];
        if (!chosen) return;
        setCached((prev) => ({ ...prev, [chosen.userId]: chosen }));
        onChange(chosen);
      }}
      onClear={allowClear ? () => onChange(null) : undefined}
      disabled={disabled}
      placeholder={placeholder ?? t("placeholder")}
      searchPlaceholder={t("searchPlaceholder")}
      searchAriaLabel={t("searchAriaLabel")}
      listAriaLabel={t("listAriaLabel")}
      loadingLabel={t("loading")}
      emptyLabel={t("empty")}
      errorLabel={t("error")}
      retryLabel={t("retry")}
      clearLabel={t("clear")}
      aria-label={ariaLabel ?? t("ariaLabel")}
      aria-invalid={ariaInvalid}
      aria-describedby={ariaDescribedBy}
      className={className}
    />
  );
}

export interface ExamPickerProps {
  id?: string;
  value: string | null;
  onChange: (exam: ExamSummary | null) => void;
  disabled?: boolean;
  "aria-label"?: string;
  className?: string;
}

export function ExamPicker({
  id,
  value,
  onChange,
  disabled = false,
  "aria-label": ariaLabel,
  className,
}: ExamPickerProps) {
  const t = useTranslations("grading.stats.examPicker");
  const [open, setOpen] = useState(false);
  const [searchText, setSearchText] = useState("");
  const debouncedQuery = useDebouncedValue(searchText, SEARCH_DEBOUNCE_MS);
  const [cached, setCached] = useState<Record<string, ExamSummary>>({});

  const examsQuery = useQuery({
    queryKey: ["grading", "exam-picker", debouncedQuery],
    queryFn: ({ signal }) => listExams({ q: debouncedQuery || undefined, page: 0, size: 20 }, signal),
    enabled: open && !disabled,
    staleTime: 30_000,
  });

  const byId = useMemo(() => {
    const map: Record<string, ExamSummary> = { ...cached };
    for (const exam of examsQuery.data?.content ?? []) {
      map[exam.id] = exam;
    }
    return map;
  }, [cached, examsQuery.data]);

  const options = useMemo<SearchOptionItem[]>(
    () =>
      (examsQuery.data?.content ?? []).map((exam) => ({
        value: exam.id,
        primary: exam.name,
        secondary: exam.code,
      })),
    [examsQuery.data],
  );

  const selectedLabel = useMemo(() => {
    if (!value) return null;
    const found = byId[value];
    if (!found) return t("selectedFallback");
    return `${found.name} (${found.code})`;
  }, [byId, t, value]);

  return (
    <AsyncSearchPicker
      id={id}
      value={value}
      selectedLabel={selectedLabel}
      options={options}
      loading={examsQuery.isLoading || examsQuery.isFetching}
      error={examsQuery.isError}
      onRetry={() => void examsQuery.refetch()}
      searchText={searchText}
      onSearchTextChange={setSearchText}
      onOpenChange={setOpen}
      onSelect={(examId) => {
        const chosen = byId[examId];
        if (!chosen) return;
        setCached((prev) => ({ ...prev, [chosen.id]: chosen }));
        onChange(chosen);
      }}
      onClear={() => onChange(null)}
      disabled={disabled}
      placeholder={t("placeholder")}
      searchPlaceholder={t("searchPlaceholder")}
      searchAriaLabel={t("searchAriaLabel")}
      listAriaLabel={t("listAriaLabel")}
      loadingLabel={t("loading")}
      emptyLabel={t("empty")}
      errorLabel={t("error")}
      retryLabel={t("retry")}
      clearLabel={t("clear")}
      aria-label={ariaLabel ?? t("ariaLabel")}
      className={className}
    />
  );
}
