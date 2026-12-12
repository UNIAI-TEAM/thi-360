"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useDebouncedSearch } from "@/features/catalog/use-debounced-value";
import { listExams } from "@/features/exams/api";
import type { ExamSummary } from "@/features/exams/types";
import { AsyncSearchPicker, type SearchOptionItem } from "./async-search-picker";

const PICKER_SEARCH_DEBOUNCE_MS = 180;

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
  const debouncedQuery = useDebouncedSearch(searchText, PICKER_SEARCH_DEBOUNCE_MS);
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
