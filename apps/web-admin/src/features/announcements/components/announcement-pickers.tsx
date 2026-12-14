"use client";

import { Button, Checkbox, Input, Label, cn, focusRing } from "@thi360/ui";
import { Check, Link2, Search, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useId, useRef, useState } from "react";

import {
  useAnnouncementProductOptionsQuery,
  useAnnouncementStudentOptionsQuery,
} from "../queries";
import { MAX_SELECTED_USERS } from "../schema";
import type { AnnouncementProductView, StudentOptionView } from "../types";

function useLocalDebouncedQuery(delayMs = 200) {
  const [searchText, setSearchText] = useState("");
  const [debouncedQ, setDebouncedQ] = useState("");
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (timerRef.current !== null) window.clearTimeout(timerRef.current);
    };
  }, []);

  const onChange = (next: string) => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
      timerRef.current = null;
    }
    setSearchText(next);
    if (next.trim() === "") {
      setDebouncedQ("");
      return;
    }
    timerRef.current = window.setTimeout(() => {
      setDebouncedQ(next.trim());
      timerRef.current = null;
    }, delayMs);
  };

  return { searchText, debouncedQ, onChange };
}

export function formatProductOptionLabel(
  product: Pick<AnnouncementProductView, "type" | "code" | "name">,
  typeLabel: string,
): string {
  const title = product.code && product.name
    ? `${product.code} · ${product.name}`
    : (product.name || product.code);
  return title ? `${title} (${typeLabel})` : typeLabel;
}

export function formatStudentOptionLabel(student: Pick<StudentOptionView, "fullName" | "email">): string {
  if (student.fullName && student.email) {
    return `${student.fullName} · ${student.email}`;
  }
  return student.fullName || student.email || "";
}

export function AnnouncementProductPicker({
  label,
  optionalHint,
  required,
  placeholder,
  value,
  onChange,
  disabled,
  error,
  showLinkIcon = false,
}: {
  label: string;
  optionalHint?: string;
  required?: boolean;
  placeholder: string;
  value: AnnouncementProductView | null;
  onChange: (next: AnnouncementProductView | null) => void;
  disabled?: boolean;
  error?: string;
  showLinkIcon?: boolean;
}) {
  const t = useTranslations("announcements");
  const inputId = useId();
  const errorId = useId();
  const search = useLocalDebouncedQuery();
  const [open, setOpen] = useState(false);

  const query = useAnnouncementProductOptionsQuery(search.debouncedQ, open && !disabled);

  const productLabel = (item: AnnouncementProductView) =>
    formatProductOptionLabel(item, t(`productTypes.${item.type}`));

  const isSelected = (item: AnnouncementProductView) =>
    value?.productId === item.productId && value?.type === item.type;

  return (
    <div className="flex flex-col gap-1.5">
      <div className="flex items-center justify-between gap-2">
        <Label htmlFor={inputId} required={required}>
          {label}
        </Label>
        {optionalHint && <span className="text-caption text-text-muted">{optionalHint}</span>}
      </div>

      <div className="relative">
        <Search
          aria-hidden
          className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-text-muted"
        />
        <Input
          id={inputId}
          value={search.searchText}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : undefined}
          placeholder={placeholder}
          autoComplete="off"
          onFocus={() => setOpen(true)}
          onChange={(event) => {
            setOpen(true);
            search.onChange(event.target.value);
          }}
          className={cn("pl-9", search.searchText && "pr-9")}
        />
        {search.searchText && !disabled && (
          <button
            type="button"
            aria-label={t("actions.clearSearch")}
            onClick={() => search.onChange("")}
            className={cn(
              "absolute top-1/2 right-2 inline-flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-text-muted hover:bg-subtle hover:text-text",
              focusRing,
            )}
          >
            <X aria-hidden className="size-4" />
          </button>
        )}
      </div>

      {open && !disabled && (
        <div className="overflow-hidden rounded-md border border-border-strong bg-surface shadow-sm">
          {query.isLoading && (
            <p className="px-3 py-2.5 text-caption text-text-muted">{t("form.picker.loading")}</p>
          )}
          {query.isError && (
            <div role="alert" className="flex flex-wrap items-center justify-between gap-2 px-3 py-2.5 text-caption text-danger">
              <span>{t("form.picker.error")}</span>
              <Button type="button" variant="secondary" size="sm" onClick={() => void query.refetch()}>
                {t("actions.retry")}
              </Button>
            </div>
          )}
          {!query.isLoading && !query.isError && (query.data?.length ?? 0) === 0 && (
            <p className="px-3 py-2.5 text-caption text-text-muted">
              {t("form.picker.emptyProducts")}
            </p>
          )}
          {(query.data?.length ?? 0) > 0 && (
            <ul
              role="listbox"
              aria-label={label}
              className="scroll-shadows-y max-h-56 divide-y divide-border overflow-y-auto"
            >
              {query.data!.map((item) => {
                const selected = isSelected(item);
                const text = productLabel(item);
                return (
                  <li key={`${item.type}:${item.productId}`} role="option" aria-selected={selected}>
                    <button
                      type="button"
                      onClick={() => {
                        onChange(item);
                        setOpen(false);
                      }}
                      className={cn(
                        "flex w-full cursor-pointer items-center justify-between gap-2 px-3 py-2 text-left text-body transition-colors hover:bg-subtle",
                        selected && "bg-primary-50 font-medium text-primary-text",
                        focusRing,
                      )}
                    >
                      <span className="min-w-0 flex-1 wrap-anywhere tabular-nums">{text}</span>
                      {selected && <Check aria-hidden className="size-4 shrink-0" />}
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      )}

      {value && (
        <div className="flex flex-wrap gap-2 pt-0.5">
          <span className="inline-flex max-w-full items-center gap-1.5 rounded-full border border-primary-200 bg-primary-50 px-3 py-1 text-caption font-medium text-primary-text">
            {showLinkIcon && <Link2 aria-hidden className="size-3.5 shrink-0" />}
            <span className="min-w-0 wrap-anywhere tabular-nums">{productLabel(value)}</span>
            {!disabled && (
              <button
                type="button"
                aria-label={t("form.picker.removeItem", { label: productLabel(value) })}
                onClick={() => onChange(null)}
                className={cn(
                  "relative inline-flex size-4 items-center justify-center rounded-full text-primary-text hover:bg-primary-100 pointer-coarse:after:absolute pointer-coarse:after:-inset-3.5",
                  focusRing,
                )}
              >
                <X aria-hidden className="size-3.5" />
              </button>
            )}
          </span>
        </div>
      )}

      {error && (
        <p id={errorId} role="alert" className="text-caption font-medium text-danger">
          {error}
        </p>
      )}
    </div>
  );
}

export function AnnouncementStudentPicker({
  selectedUsers,
  onChange,
  disabled,
  error,
}: {
  selectedUsers: readonly StudentOptionView[];
  onChange: (next: StudentOptionView[]) => void;
  disabled?: boolean;
  error?: string;
}) {
  const t = useTranslations("announcements");
  const inputId = useId();
  const errorId = useId();
  const search = useLocalDebouncedQuery();
  const [open, setOpen] = useState(true);

  const query = useAnnouncementStudentOptionsQuery(search.debouncedQ, open && !disabled);

  const selectedIds = new Set(selectedUsers.map((user) => user.userId));
  const atLimit = selectedUsers.length >= MAX_SELECTED_USERS;

  const toggleStudent = (student: StudentOptionView) => {
    if (selectedIds.has(student.userId)) {
      onChange(selectedUsers.filter((item) => item.userId !== student.userId));
    } else if (selectedUsers.length < MAX_SELECTED_USERS) {
      onChange([...selectedUsers, student]);
    }
  };

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-center justify-between gap-2">
        <Label htmlFor={inputId} required>
          {t("form.selectedUsersLabel")}
        </Label>
        <span
          className={cn(
            "text-caption tabular-nums",
            selectedUsers.length > MAX_SELECTED_USERS ? "font-medium text-danger" : "text-text-muted",
          )}
        >
          {t("form.picker.selectedUsersCount", { count: selectedUsers.length })}
        </span>
      </div>

      <div className="relative">
        <Search
          aria-hidden
          className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-text-muted"
        />
        <Input
          id={inputId}
          value={search.searchText}
          disabled={disabled}
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? errorId : undefined}
          placeholder={t("form.selectedUsersPlaceholder")}
          autoComplete="off"
          onFocus={() => setOpen(true)}
          onChange={(event) => {
            setOpen(true);
            search.onChange(event.target.value);
          }}
          className={cn("pl-9", search.searchText && "pr-9")}
        />
        {search.searchText && !disabled && (
          <button
            type="button"
            aria-label={t("actions.clearSearch")}
            onClick={() => search.onChange("")}
            className={cn(
              "absolute top-1/2 right-2 inline-flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-text-muted hover:bg-subtle hover:text-text",
              focusRing,
            )}
          >
            <X aria-hidden className="size-4" />
          </button>
        )}
      </div>

      {!disabled && (
        <div className="overflow-hidden rounded-md border border-border bg-surface">
          {query.isLoading && (
            <p className="px-3 py-2.5 text-caption text-text-muted">{t("form.picker.loading")}</p>
          )}
          {query.isError && (
            <div role="alert" className="flex flex-wrap items-center justify-between gap-2 px-3 py-2.5 text-caption text-danger">
              <span>{t("form.picker.error")}</span>
              <Button type="button" variant="secondary" size="sm" onClick={() => void query.refetch()}>
                {t("actions.retry")}
              </Button>
            </div>
          )}
          {!query.isLoading && !query.isError && (query.data?.length ?? 0) === 0 && (
            <p className="px-3 py-2.5 text-caption text-text-muted">
              {t("form.picker.emptyStudents")}
            </p>
          )}
          {(query.data?.length ?? 0) > 0 && (
            <ul
              role="list"
              aria-label={t("form.selectedUsersLabel")}
              className="scroll-shadows-y max-h-52 divide-y divide-border overflow-y-auto"
            >
              {query.data!.map((student) => {
                const checked = selectedIds.has(student.userId);
                const checkboxId = `announcement-student-${student.userId}`;
                const optionDisabled = !checked && atLimit;
                return (
                  <li key={student.userId}>
                    <label
                      htmlFor={checkboxId}
                      className={cn(
                        "flex items-center gap-2.5 px-3 py-2 text-body transition-colors pointer-coarse:min-h-11",
                        optionDisabled ? "cursor-not-allowed opacity-60" : "cursor-pointer hover:bg-subtle",
                        checked && "bg-primary-50/70",
                      )}
                    >
                      <Checkbox
                        id={checkboxId}
                        checked={checked}
                        disabled={optionDisabled}
                        onCheckedChange={() => toggleStudent(student)}
                      />
                      <span className="min-w-0 flex-1 wrap-anywhere">
                        <span className="font-medium text-text">
                          {student.fullName || t("detail.unknownStudent")}
                        </span>
                        {student.email && (
                          <span className="ml-2 text-caption text-text-muted">{student.email}</span>
                        )}
                      </span>
                    </label>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      )}

      {atLimit && selectedUsers.length === MAX_SELECTED_USERS && (
        <p className="text-caption text-text-muted">{t("form.picker.maxSelectedReached")}</p>
      )}

      {selectedUsers.length > 0 && (
        <div
          role="group"
          aria-label={t("form.picker.selectedUsersGroup", { count: selectedUsers.length })}
          className="flex flex-wrap gap-1.5 pt-0.5"
        >
          {selectedUsers.map((student) => {
            const label = formatStudentOptionLabel(student) || t("detail.unknownStudent");
            return (
              <span
                key={student.userId}
                className="inline-flex max-w-full items-center gap-1.5 rounded-full border border-primary-200 bg-primary-50 px-2.5 py-1 text-caption font-medium text-primary-text"
              >
                <span className="min-w-0 wrap-anywhere">{label}</span>
                {!disabled && (
                  <button
                    type="button"
                    aria-label={t("form.picker.removeItem", { label })}
                    onClick={() =>
                      onChange(selectedUsers.filter((item) => item.userId !== student.userId))
                    }
                    className={cn(
                      "relative inline-flex size-4 items-center justify-center rounded-full text-primary-text hover:bg-primary-100 pointer-coarse:after:absolute pointer-coarse:after:-inset-3.5",
                      focusRing,
                    )}
                  >
                    <X aria-hidden className="size-3.5" />
                  </button>
                )}
              </span>
            );
          })}
        </div>
      )}

      {error && (
        <p id={errorId} role="alert" className="text-caption font-medium text-danger">
          {error}
        </p>
      )}
    </div>
  );
}
