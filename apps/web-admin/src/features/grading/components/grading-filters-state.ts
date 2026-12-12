"use client";

import { useMemo } from "react";
import { useListUrlState } from "@/lib/list-url-state";
import { isValidCalendarDate } from "../scoring";
import {
  GRADING_AI_FILTERS,
  GRADING_QUEUE_STATES,
  type GradingAiFilter,
  type GradingCountsQuery,
  type GradingQueueState,
  type GradingSort,
  type ListGradingItemsQuery,
} from "../types";

export interface GradingFilters {
  state: GradingQueueState | null;
  exam: string;
  kind: string | null;
  from: string;
  to: string;
  assignee?: string | null;
  overdue?: boolean;
  ai?: GradingAiFilter | null;
  sort?: GradingSort | null;
  page: number;
  size: number;
}

export const GRADING_PAGE_SIZES = [10, 20, 50] as const;
export const DEFAULT_GRADING_PAGE_SIZE = 20;

export const DEFAULT_GRADING_FILTERS: GradingFilters = {
  state: null,
  exam: "",
  kind: null,
  from: "",
  to: "",
  page: 1,
  size: DEFAULT_GRADING_PAGE_SIZE,
};

export const RESET_GRADING_FILTERS_PATCH: Partial<GradingFilters> = {
  ...DEFAULT_GRADING_FILTERS,
  assignee: undefined,
  overdue: undefined,
  ai: undefined,
  sort: undefined,
};

const PARAMS = [
  "state",
  "exam",
  "kind",
  "from",
  "to",
  "assignee",
  "overdue",
  "ai",
  "sort",
  "page",
  "size",
] as const;

function cleanText(value: string | null): string | null {
  const trimmed = value?.trim();
  return trimmed ? trimmed : null;
}

export function parseGradingFilters(search: string): GradingFilters {
  const params = new URLSearchParams(search);
  const rawState = params.get("state");
  const state =
    rawState !== null && (GRADING_QUEUE_STATES as readonly string[]).includes(rawState)
      ? (rawState as GradingQueueState)
      : null;

  const rawFrom = params.get("from") ?? "";
  const rawTo = params.get("to") ?? "";
  const from = rawFrom && isValidCalendarDate(rawFrom) ? rawFrom.trim() : "";
  const to = rawTo && isValidCalendarDate(rawTo) ? rawTo.trim() : "";

  const assignee = cleanText(params.get("assignee"));
  const rawOverdue = params.get("overdue");
  const overdue = rawOverdue === "true" || rawOverdue === "1";

  const rawAi = params.get("ai");
  const ai =
    rawAi !== null && (GRADING_AI_FILTERS as readonly string[]).includes(rawAi)
      ? (rawAi as GradingAiFilter)
      : null;

  const rawSort = params.get("sort");
  const sort: GradingSort | null = rawSort === "due" ? "due" : null;

  const page = Number.parseInt(params.get("page") ?? "", 10);
  const size = Number.parseInt(params.get("size") ?? "", 10);

  return {
    state,
    exam: params.get("exam")?.trim() ?? "",
    kind: cleanText(params.get("kind")),
    from,
    to,
    ...(assignee ? { assignee } : {}),
    ...(overdue ? { overdue: true } : {}),
    ...(ai ? { ai } : {}),
    ...(sort ? { sort } : {}),
    page: Number.isFinite(page) && page > 0 ? page : 1,
    size: (GRADING_PAGE_SIZES as readonly number[]).includes(size) ? size : DEFAULT_GRADING_PAGE_SIZE,
  };
}

export function serializeGradingFilters(filters: GradingFilters, baseSearch = ""): string {
  const params = new URLSearchParams(baseSearch);
  for (const name of PARAMS) params.delete(name);

  const set = (name: string, value: string | null | undefined) => {
    if (value) params.set(name, value);
  };
  set("state", filters.state);
  set("exam", filters.exam.trim() || null);
  set("kind", filters.kind);
  set("from", filters.from || null);
  set("to", filters.to || null);
  set("assignee", filters.assignee || null);
  set("overdue", filters.overdue ? "true" : null);
  set("ai", filters.ai || null);
  set("sort", filters.sort || null);
  set("page", filters.page > 1 ? String(filters.page) : null);
  set("size", filters.size !== DEFAULT_GRADING_PAGE_SIZE ? String(filters.size) : null);
  return params.toString();
}

export function toListGradingQuery(filters: GradingFilters): ListGradingItemsQuery {
  return {
    ...(filters.state ? { state: filters.state } : {}),
    ...(filters.exam ? { exam: filters.exam } : {}),
    ...(filters.kind ? { kind: filters.kind } : {}),
    ...(filters.from ? { from: filters.from } : {}),
    ...(filters.to ? { to: filters.to } : {}),
    ...(filters.assignee ? { assignee: filters.assignee } : {}),
    ...(filters.overdue ? { overdue: true } : {}),
    ...(filters.ai ? { ai: filters.ai } : {}),
    ...(filters.sort ? { sort: filters.sort } : {}),
    page: filters.page - 1,
    size: filters.size,
  };
}

export function toGradingCountsQuery(filters: GradingFilters): GradingCountsQuery {
  return {
    ...(filters.exam ? { exam: filters.exam } : {}),
    ...(filters.kind ? { kind: filters.kind } : {}),
    ...(filters.from ? { from: filters.from } : {}),
    ...(filters.to ? { to: filters.to } : {}),
  };
}

export function hasActiveGradingFilters(filters: GradingFilters): boolean {
  return Boolean(
    filters.state ||
      filters.exam ||
      filters.kind ||
      filters.from ||
      filters.to ||
      filters.assignee ||
      filters.overdue ||
      filters.ai ||
      filters.sort,
  );
}

export function applyGradingFiltersPatch(
  current: GradingFilters,
  patch: Partial<GradingFilters>,
): GradingFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

export function useGradingFiltersUrlState(): [
  GradingFilters,
  (patch: Partial<GradingFilters>) => void,
] {
  const { state, update } = useListUrlState<GradingFilters>({
    listPath: "/grading",
    parse: parseGradingFilters,
    serialize: serializeGradingFilters,
    applyPatch: applyGradingFiltersPatch,
  });
  return useMemo(() => [state, update], [state, update]);
}
