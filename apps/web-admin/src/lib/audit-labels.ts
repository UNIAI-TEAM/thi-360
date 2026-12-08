import { useTranslations } from "next-intl";
import { useMemo } from "react";

const AUDIT_ACTION_MESSAGE_GROUPS = [
  "catalog.auditActions",
  "orders.auditActions",
  "users.auditActions",
  "opsDashboard.actions",
  "journal.actions",
] as const;

const AUDIT_TARGET_MESSAGE_GROUPS = [
  "opsDashboard.targets",
  "journal.targets",
] as const;

const UUID_RE = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i;

function addNestedLabels(
  labels: Map<string, string>,
  messages: unknown,
  prefix = "",
  uppercaseKeys = false,
) {
  if (!messages || typeof messages !== "object") return;
  for (const [key, value] of Object.entries(messages as Record<string, unknown>)) {
    if (key === "UNKNOWN_ACTION") continue;
    if (typeof value === "string") {
      const fullKey = prefix + key;
      labels.set(uppercaseKeys ? fullKey.toUpperCase() : fullKey, value);
    } else if (value && typeof value === "object") {
      addNestedLabels(labels, value, prefix + key + ".", uppercaseKeys);
    }
  }
}

function collectGroups(
  messages: ReturnType<typeof useTranslations>,
  groups: readonly string[],
  uppercaseKeys = false,
): Map<string, string> {
  const labels = new Map<string, string>();
  for (const group of groups) {
    if (!messages.has(group)) continue;
    addNestedLabels(labels, messages.raw(group), "", uppercaseKeys);
  }
  return labels;
}

/**
 * Dự phòng dễ đọc khi gặp mã kỹ thuật (hành động hoặc loại đối tượng) chưa có bản dịch,
 * tránh hiện nguyên mã IN_HOA_GẠCH_DƯỚI lên bảng.
 */
export function formatFallbackAuditCode(code: string): string {
  const cleaned = code
    .trim()
    .replace(/[._-]+/g, " ")
    .replace(/\s+/g, " ");
  if (!cleaned) return "";
  return cleaned.charAt(0).toUpperCase() + cleaned.slice(1).toLowerCase();
}

export function useAuditActionLabels(): Map<string, string> {
  const messages = useTranslations();
  return useMemo(() => collectGroups(messages, AUDIT_ACTION_MESSAGE_GROUPS), [messages]);
}

export function useAuditTargetLabels(): Map<string, string> {
  const messages = useTranslations();
  return useMemo(() => collectGroups(messages, AUDIT_TARGET_MESSAGE_GROUPS, true), [messages]);
}

export function resolveAuditActionLabel(
  action: string,
  labels: ReadonlyMap<string, string>,
  fallback?: string,
): string {
  return labels.get(action) ?? fallback ?? formatFallbackAuditCode(action);
}

export function resolveAuditTargetTypeLabel(
  targetType: string | null | undefined,
  labels: ReadonlyMap<string, string>,
): string | null {
  const trimmed = targetType?.trim();
  if (!trimmed) return null;
  return labels.get(trimmed.toUpperCase()) ?? formatFallbackAuditCode(trimmed);
}

export function resolveReadableTargetLabel(
  targetType: string | null | undefined,
  targetLabel: string | null | undefined,
  bulkChanges?: Readonly<Record<string, string>>,
): string | null {
  const trimmed = targetLabel?.trim();
  if (!trimmed || UUID_RE.test(trimmed)) return null;
  const normalizedType = targetType?.trim().toUpperCase();
  if (normalizedType === "AUTHZ_BULK" && bulkChanges && Object.hasOwn(bulkChanges, trimmed)) {
    return bulkChanges[trimmed] ?? null;
  }
  if (normalizedType === "SYSTEM_SETTING" && trimmed.toLowerCase() === "appearance") {
    return null;
  }
  return trimmed;
}

export function resolveAuditActorDisplay(
  actorUsername: string | null | undefined,
  actorType: "USER" | "PLATFORM" | "SYSTEM",
  actorTypeLabel: string,
): { primary: string; secondary: string | null } {
  const trimmed = actorUsername?.trim();
  if (!trimmed || (actorType === "SYSTEM" && /^(system|worker)$/i.test(trimmed))) {
    return { primary: actorTypeLabel, secondary: null };
  }
  return { primary: trimmed, secondary: actorTypeLabel };
}
