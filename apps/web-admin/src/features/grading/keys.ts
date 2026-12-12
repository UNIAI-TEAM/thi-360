import type {
  GradingCountsQuery,
  GradingStatsQuery,
  ListGradingItemsQuery,
  ListRegradeCasesQuery,
} from "./types";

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
  regradeRequestsRoot: () => ["grading", "regrade-requests"] as const,
  regradeRequests: (query: ListRegradeCasesQuery) =>
    ["grading", "regrade-requests", query] as const,
  appealsRoot: () => ["grading", "appeals"] as const,
  appeals: (query: ListRegradeCasesQuery) => ["grading", "appeals", query] as const,
  attemptFinalizedItems: (examId: string, attemptId: string) =>
    ["grading", "attempt-items", examId, attemptId] as const,
};
