import type { GradingCountsQuery, GradingStatsQuery, ListGradingItemsQuery } from "./types";

export const GRADING_QUERY_KEYS = {
  all: ["grading"] as const,
  lists: () => ["grading", "list"] as const,
  list: (query: ListGradingItemsQuery) => ["grading", "list", query] as const,
  countsRoot: () => ["grading", "counts"] as const,
  counts: (query: GradingCountsQuery) => ["grading", "counts", query] as const,
  examKinds: () => ["grading", "exam-kinds"] as const,
  detail: (itemId: string) => ["grading", "detail", itemId] as const,
  graders: (query: string) => ["grading", "graders", query] as const,
  settings: () => ["grading", "settings"] as const,
  statsRoot: () => ["grading", "stats"] as const,
  stats: (query: GradingStatsQuery) => ["grading", "stats", query] as const,
};
