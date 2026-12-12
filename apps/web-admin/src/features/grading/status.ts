import type { StatusTone } from "@thi360/ui";
import type { GradingQueueState } from "./types";

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const GRADING_STATUS_TONE: Record<GradingQueueState, StatusTone> = {
  WAITING: "warning",
  IN_PROGRESS: "info",
  DONE: "success",
};

export const REGRADE_CASE_STATUS_TONE: Record<string, StatusTone> = {
  PENDING: "warning",
  SUBMITTED: "warning",
  APPROVED: "info",
  REJECTED: "danger",
  RESOLVED: "success",
};

export function gradingItemHref(itemId: string): string {
  return `/grading/${encodeURIComponent(itemId)}`;
}

export function shortAttemptCode(attemptId: string | undefined): string {
  if (!attemptId) return "---";
  return attemptId.slice(0, 8).toUpperCase();
}

export function formatAttemptCode(code: string | undefined): string {
  const trimmed = code?.trim();
  if (!trimmed) return "---";
  return UUID_REGEX.test(trimmed) ? trimmed.slice(0, 8).toUpperCase() : trimmed;
}
