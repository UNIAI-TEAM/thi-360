"use client";

import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useDebouncedSearch } from "@/features/catalog/use-debounced-value";
import { defaultGradingApiDeps, type GradingApiDeps } from "../api";
import { useEligibleGraders } from "../queries";
import type { GraderOptionView } from "../types";
import { AsyncSearchPicker, type SearchOptionItem } from "./async-search-picker";

const PICKER_SEARCH_DEBOUNCE_MS = 180;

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
  const debouncedQuery = useDebouncedSearch(searchText, PICKER_SEARCH_DEBOUNCE_MS);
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
