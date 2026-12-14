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

export const UUID_RE = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i;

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
 * Readable fallback when a technical code (action, module, or target type) has no translation yet,
 * avoiding raw ALL_CAPS_UNDERSCORE identifiers in the UI.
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

export function useAuditModuleLabels(): Map<string, string> {
  const messages = useTranslations();
  return useMemo(() => {
    const labels = new Map<string, string>();
    if (!messages.has("journal.modules")) return labels;
    const raw = messages.raw("journal.modules") as Record<string, unknown>;
    for (const [key, value] of Object.entries(raw)) {
      if (typeof value === "string") {
        labels.set(key.toLowerCase(), value);
      }
    }
    return labels;
  }, [messages]);
}

export function resolveAuditModuleLabel(
  moduleCode: string | null | undefined,
  labels: ReadonlyMap<string, string>,
): string | null {
  const trimmed = moduleCode?.trim();
  if (!trimmed) return null;
  return labels.get(trimmed.toLowerCase()) ?? formatFallbackAuditCode(trimmed);
}

export function useAuditTraceRelationTitles(): Map<string, string> {
  const messages = useTranslations();
  return useMemo(() => {
    const labels = new Map<string, string>();
    if (!messages.has("journal.traceRelationTitles")) return labels;
    const raw = messages.raw("journal.traceRelationTitles") as Record<string, unknown>;
    for (const [key, value] of Object.entries(raw)) {
      if (typeof value === "string") {
        labels.set(key.toUpperCase(), value);
      }
    }
    return labels;
  }, [messages]);
}

export function useAuditTraceRelationDescriptions(): Map<string, string> {
  const messages = useTranslations();
  return useMemo(() => {
    const labels = new Map<string, string>();
    if (!messages.has("journal.traceRelations")) return labels;
    const raw = messages.raw("journal.traceRelations") as Record<string, unknown>;
    for (const [key, value] of Object.entries(raw)) {
      if (typeof value === "string") {
        labels.set(key.toUpperCase(), value);
      }
    }
    return labels;
  }, [messages]);
}

export function resolveTraceRelationTitle(
  relation: string | null | undefined,
  destKind: string | null | undefined,
  relationTitles: ReadonlyMap<string, string>,
  actionLabels: ReadonlyMap<string, string>,
  targetLabels: ReadonlyMap<string, string>,
): string {
  const trimmed = relation?.trim();
  if (trimmed) {
    const upper = trimmed.toUpperCase();
    return (
      relationTitles.get(upper) ??
      actionLabels.get(trimmed) ??
      actionLabels.get(upper) ??
      formatFallbackAuditCode(trimmed)
    );
  }
  return resolveAuditTargetTypeLabel(destKind, targetLabels) ?? "";
}

export function resolveTraceRelationDescription(
  relation: string | null | undefined,
  destKind: string | null | undefined,
  descriptions: ReadonlyMap<string, string>,
): string | null {
  const trimmed = relation?.trim();
  if (!trimmed) return null;
  const upperRelation = trimmed.toUpperCase();
  const upperKind = destKind?.trim().toUpperCase();
  if (upperKind) {
    const specific = descriptions.get(`${upperRelation}_TO_${upperKind}`);
    if (specific) return specific;
  }
  return descriptions.get(upperRelation) ?? null;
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
