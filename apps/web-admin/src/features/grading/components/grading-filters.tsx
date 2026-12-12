"use client";

import { Button, Card, Checkbox, cn, DateField, focusRing, formatDate, FormField, Input, Select } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { normalizeUiLocale } from "@thi360/web-kit/preferences";
import { Search, X } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useRef, useState, type RefObject } from "react";
import { StatusFilterTabs, type StatusFilterOption } from "@/components/list-filter/status-filter-tabs";
import { FILTER_FORM, FILTER_SEARCH, FILTER_SELECT } from "@/features/users/components/list-filters";
import type { GradingApiDeps } from "../api";
import {
  GRADING_AI_FILTERS,
  GRADING_QUEUE_STATES,
  type ExamKindCatalogOption,
  type GraderOptionView,
  type GradingAiFilter,
  type GradingQueueCountsResponse,
  type GradingQueueState,
} from "../types";
import { formatGraderLabel, GraderPicker } from "./grader-picker";
import {
  hasActiveGradingFilters,
  RESET_GRADING_FILTERS_PATCH,
  type GradingFilters,
} from "./grading-filters-state";

const ALL = "__all__";
const DEFAULT_SORT = "__default__";
const SEARCH_DEBOUNCE_MS = 300;

export interface GradingFiltersBarProps {
  filters: GradingFilters;
  onChange: (patch: Partial<GradingFilters>) => void;
  examKinds: readonly ExamKindCatalogOption[] | undefined;
  counts: GradingQueueCountsResponse | undefined;
  canManage?: boolean;
  searchInputRef?: RefObject<HTMLInputElement | null>;
  deps?: Pick<GradingApiDeps, "listEligibleGraders">;
}

interface ActiveFilter {
  key: string;
  label: string;
  clear: Partial<GradingFilters>;
}

export function resolveExamKindLabel(
  code: string | undefined,
  examKinds: readonly ExamKindCatalogOption[] | undefined,
  uiLocale: "vi" | "en",
): string {
  if (!code) return "";
  const found = examKinds?.find((kind) => kind.code === code);
  if (!found) return code;
  return pickName({ nameVi: found.nameVi, nameEn: found.nameEn }, uiLocale) || code;
}

export function GradingFiltersBar({
  filters,
  onChange,
  examKinds,
  counts,
  canManage = false,
  searchInputRef,
  deps,
}: GradingFiltersBarProps) {
  const t = useTranslations("grading.filters");
  const statusT = useTranslations("grading.status");
  const uiLocale = normalizeUiLocale(useLocale());
  const chipsRef = useRef<HTMLDivElement>(null);
  const localSearchRef = useRef<HTMLInputElement>(null);
  const searchRef = searchInputRef ?? localSearchRef;

  const [examInput, setExamInput] = useState(filters.exam);
  const [syncedExam, setSyncedExam] = useState(filters.exam);
  const [pickedGrader, setPickedGrader] = useState<GraderOptionView | null>(null);

  if (syncedExam !== filters.exam) {
    setSyncedExam(filters.exam);
    setExamInput(filters.exam);
  }

  useEffect(() => {
    const trimmed = examInput.trim();
    if (trimmed === filters.exam) return;
    if (trimmed === "") {
      onChange({ exam: "" });
      return;
    }
    const timer = window.setTimeout(() => onChange({ exam: trimmed }), SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [examInput, filters.exam, onChange]);

  const kinds = examKinds ?? [];
  const kindLabel = (code: string) => resolveExamKindLabel(code, kinds, uiLocale);

  const kindOptions = [
    { value: ALL, label: t("all") },
    ...kinds.map((kind) => ({
      value: kind.code,
      label: pickName({ nameVi: kind.nameVi, nameEn: kind.nameEn }, uiLocale) || kind.code,
    })),
  ];
  if (filters.kind && !kinds.some((k) => k.code === filters.kind)) {
    kindOptions.push({ value: filters.kind, label: filters.kind });
  }

  const aiOptions = [
    { value: ALL, label: t("all") },
    ...GRADING_AI_FILTERS.map((code) => ({
      value: code,
      label: t(`aiOptions.${code}`),
    })),
  ];

  const assigneePreset =
    filters.assignee === "me" || filters.assignee === "none" ? filters.assignee : ALL;
  const specificAssigneeId =
    filters.assignee && filters.assignee !== "me" && filters.assignee !== "none"
      ? filters.assignee
      : null;

  const assigneePresetOptions = [
    { value: ALL, label: t("all") },
    { value: "me", label: t("assigneeMe") },
    { value: "none", label: t("assigneeNone") },
  ];

  const sortOptions = [
    { value: DEFAULT_SORT, label: t("sortSubmitted") },
    { value: "due", label: t("sortDue") },
  ];

  const fromSelect = (value: string) => (value === ALL ? null : value);

  const assigneeChipValue = () => {
    if (filters.assignee === "me") return t("assigneeMe");
    if (filters.assignee === "none") return t("assigneeNone");
    if (pickedGrader && pickedGrader.userId === filters.assignee) {
      return formatGraderLabel(pickedGrader);
    }
    return t("assigneeSelected");
  };

  const chip = (label: string, value: string) => t("chip", { label, value });
  const candidates: Array<ActiveFilter | null | false | "" | undefined> = [
    filters.state && {
      key: "state",
      label: chip(t("statusLegend"), statusT(filters.state)),
      clear: { state: null },
    },
    filters.exam && {
      key: "exam",
      label: chip(t("examSearch"), filters.exam),
      clear: { exam: "" },
    },
    filters.kind && {
      key: "kind",
      label: chip(t("kind"), kindLabel(filters.kind)),
      clear: { kind: null },
    },
    filters.from && {
      key: "from",
      label: chip(t("from"), formatDate(filters.from) || filters.from),
      clear: { from: "" },
    },
    filters.to && {
      key: "to",
      label: chip(t("to"), formatDate(filters.to) || filters.to),
      clear: { to: "" },
    },
    filters.assignee && {
      key: "assignee",
      label: chip(t("assignee"), assigneeChipValue()),
      clear: { assignee: undefined },
    },
    filters.ai && {
      key: "ai",
      label: chip(t("ai"), t(`aiOptions.${filters.ai}`)),
      clear: { ai: undefined },
    },
    filters.overdue && {
      key: "overdue",
      label: t("overdueOnly"),
      clear: { overdue: undefined },
    },
    filters.sort === "due" && {
      key: "sort",
      label: chip(t("sort"), t("sortDue")),
      clear: { sort: undefined },
    },
  ];
  const active = candidates.filter((item): item is ActiveFilter => Boolean(item));

  function removeChip(index: number, clear: Partial<GradingFilters>) {
    onChange(clear);
    if (clear.exam !== undefined) setExamInput("");
    if ("assignee" in clear) setPickedGrader(null);
    requestAnimationFrame(() => {
      const buttons = chipsRef.current?.querySelectorAll<HTMLButtonElement>("[data-chip-remove]") ?? [];
      const target = buttons[Math.min(index, buttons.length - 1)];
      (target ?? searchRef.current)?.focus();
    });
  }

  function resetAll() {
    setExamInput("");
    setPickedGrader(null);
    onChange({ ...RESET_GRADING_FILTERS_PATCH, size: filters.size });
    requestAnimationFrame(() => searchRef.current?.focus());
  }

  const countByState: Record<GradingQueueState, number | undefined> = {
    WAITING: counts?.waiting,
    IN_PROGRESS: counts?.inProgress,
    DONE: counts?.done,
  };

  const statusOptions: Array<StatusFilterOption<GradingQueueState | null>> = [
    { value: null, label: t("statusAll"), count: counts?.total },
    ...GRADING_QUEUE_STATES.map((state) => ({
      value: state,
      label: statusT(state),
      count: countByState[state],
    })),
  ];

  const overdueCount = counts?.overdue ?? 0;

  return (
    <search className="block">
      <Card padding="md" className="@container">
        <form
          aria-label={t("ariaLabel")}
          onSubmit={(event) => {
            event.preventDefault();
            onChange({ exam: examInput.trim() });
          }}
          className="flex flex-col gap-3"
        >
          <StatusFilterTabs
            legend={t("statusLegend")}
            options={statusOptions}
            value={filters.state}
            onChange={(state) => onChange({ state })}
          />

          <div className={FILTER_FORM}>
            <FormField label={t("examSearch")} className={FILTER_SEARCH}>
              {(controlProps) => (
                <Input
                  {...controlProps}
                  ref={searchRef}
                  type="search"
                  name="exam"
                  leadingIcon={<Search />}
                  value={examInput}
                  onChange={(event) => setExamInput(event.target.value)}
                  placeholder={t("examSearchPlaceholder")}
                  autoComplete="off"
                  autoCorrect="off"
                  spellCheck={false}
                />
              )}
            </FormField>

            <FormField label={t("kind")} className={cn(FILTER_SELECT, "@3xl:min-w-48")}>
              {(controlProps) => (
                <Select
                  {...controlProps}
                  name="kind"
                  options={kindOptions}
                  value={filters.kind ?? ALL}
                  onValueChange={(value) => onChange({ kind: fromSelect(value) })}
                />
              )}
            </FormField>

            <FormField label={t("from")} className={cn(FILTER_SELECT, "@3xl:min-w-40")}>
              {(controlProps) => (
                <DateField
                  {...controlProps}
                  name="from"
                  value={filters.from}
                  max={filters.to || undefined}
                  onChange={(next) => onChange({ from: next })}
                />
              )}
            </FormField>

            <FormField label={t("to")} className={cn(FILTER_SELECT, "@3xl:min-w-40")}>
              {(controlProps) => (
                <DateField
                  {...controlProps}
                  name="to"
                  value={filters.to}
                  min={filters.from || undefined}
                  onChange={(next) => onChange({ to: next })}
                />
              )}
            </FormField>
          </div>

          <div className="flex flex-wrap items-end gap-3 border-t border-border pt-3">
            <FormField label={t("assignee")} className="min-w-40 flex-1 sm:max-w-48">
              {(controlProps) => (
                <Select
                  {...controlProps}
                  name="assigneePreset"
                  options={assigneePresetOptions}
                  value={assigneePreset}
                  onValueChange={(value) => {
                    setPickedGrader(null);
                    onChange({ assignee: value === ALL ? undefined : value });
                  }}
                />
              )}
            </FormField>

            {canManage && (
              <FormField label={t("assigneeByPerson")} className="min-w-52 flex-1 sm:max-w-64">
                {(controlProps) => (
                  <GraderPicker
                    id={controlProps.id}
                    value={specificAssigneeId}
                    selectedGrader={pickedGrader}
                    onChange={(grader) => {
                      setPickedGrader(grader);
                      onChange({ assignee: grader ? grader.userId : undefined });
                    }}
                    placeholder={t("assigneeByPersonPlaceholder")}
                    deps={deps}
                  />
                )}
              </FormField>
            )}

            <FormField label={t("ai")} className="min-w-44 flex-1 sm:max-w-52">
              {(controlProps) => (
                <Select
                  {...controlProps}
                  name="ai"
                  options={aiOptions}
                  value={filters.ai ?? ALL}
                  onValueChange={(value) =>
                    onChange({ ai: value === ALL ? undefined : (value as GradingAiFilter) })
                  }
                />
              )}
            </FormField>

            <FormField label={t("sort")} className="min-w-44 flex-1 sm:max-w-52">
              {(controlProps) => (
                <Select
                  {...controlProps}
                  name="sort"
                  options={sortOptions}
                  value={filters.sort ?? DEFAULT_SORT}
                  onValueChange={(value) =>
                    onChange({ sort: value === "due" ? "due" : undefined })
                  }
                />
              )}
            </FormField>

            <label className="inline-flex min-h-10 cursor-pointer items-center gap-2 rounded-md border border-border bg-surface px-3 text-body text-text hover:bg-subtle">
              <Checkbox
                checked={Boolean(filters.overdue)}
                onCheckedChange={(checked) =>
                  onChange({ overdue: checked === true ? true : undefined })
                }
              />
              <span>
                {overdueCount > 0
                  ? t("overdueOnlyCount", { count: overdueCount })
                  : t("overdueOnly")}
              </span>
            </label>
          </div>

          {hasActiveGradingFilters(filters) && (
            <div
              ref={chipsRef}
              role="group"
              aria-label={t("activeLabel")}
              className="flex flex-wrap items-center gap-2 border-t border-border pt-3"
            >
              <span aria-hidden className="text-caption font-medium text-text-muted">
                {t("activeLabel")}
              </span>
              {active.map((item, index) => (
                <span
                  key={item.key}
                  className="inline-flex h-8 max-w-full items-center gap-1 rounded-full border border-primary-200 bg-primary-50 ps-3 pe-1 text-caption font-medium text-primary-text"
                >
                  <span className="min-w-0 truncate">{item.label}</span>
                  <button
                    type="button"
                    data-chip-remove
                    aria-label={t("remove", { label: item.label })}
                    onClick={() => removeChip(index, item.clear)}
                    className={cn(
                      "relative grid size-6 shrink-0 place-items-center rounded-full hover:bg-primary-100",
                      "pointer-coarse:after:absolute pointer-coarse:after:-inset-2.5",
                      focusRing,
                    )}
                  >
                    <X aria-hidden className="size-3.5" />
                  </button>
                </span>
              ))}
              <Button type="button" variant="link" size="sm" onClick={resetAll}>
                {t("clearAll")}
              </Button>
            </div>
          )}
        </form>
      </Card>
    </search>
  );
}
