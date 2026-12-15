import { groupLabel } from "@/features/support/group-label";

export type OpsScopeActionKey = "grantQueue" | "revokeQueue" | "grantMetric" | "revokeMetric";
export type OpsScopeMetricGroup = "COMMERCE" | "EXAM_LEARNING" | "AI" | "SUPPORT";

export interface AuditRecordPayload {
  action?: string | null;
  before?: Record<string, unknown> | null;
  after?: Record<string, unknown> | null;
}

export interface ParsedOpsScopeAuditEvent {
  actionKey: OpsScopeActionKey;
  groupNameVi?: string;
  groupNameEn?: string;
  metricGroup?: OpsScopeMetricGroup;
}

function readStringField(
  bag: Record<string, unknown> | null | undefined,
  key: string,
): string | undefined {
  const value = bag?.[key];
  return typeof value === "string" && value.trim().length > 0 ? value.trim() : undefined;
}

function asMetricGroup(value: string | undefined): OpsScopeMetricGroup | undefined {
  if (
    value === "COMMERCE" ||
    value === "EXAM_LEARNING" ||
    value === "AI" ||
    value === "SUPPORT"
  ) {
    return value;
  }
  return undefined;
}

export function parseOpsScopeAuditEvent(
  event: AuditRecordPayload,
): ParsedOpsScopeAuditEvent | null {
  if (event.action !== "OPS_SCOPE_GRANT" && event.action !== "OPS_SCOPE_REVOKE") {
    return null;
  }
  const kind = readStringField(event.after, "kind") ?? readStringField(event.before, "kind");
  if (kind !== "QUEUE" && kind !== "METRIC") {
    return null;
  }
  const actionKey: OpsScopeActionKey =
    event.action === "OPS_SCOPE_GRANT"
      ? kind === "QUEUE"
        ? "grantQueue"
        : "grantMetric"
      : kind === "QUEUE"
        ? "revokeQueue"
        : "revokeMetric";
  return {
    actionKey,
    groupNameVi:
      readStringField(event.after, "groupNameVi") ?? readStringField(event.before, "groupNameVi"),
    groupNameEn:
      readStringField(event.after, "groupNameEn") ?? readStringField(event.before, "groupNameEn"),
    metricGroup: asMetricGroup(
      readStringField(event.after, "metricGroup") ?? readStringField(event.before, "metricGroup"),
    ),
  };
}

export function resolveAuditGroupName(
  event: Pick<AuditRecordPayload, "before" | "after">,
  locale: string,
): string | null {
  const fromAfter = groupLabel(
    {
      queueNameVi: readStringField(event.after, "queueNameVi"),
      queueNameEn: readStringField(event.after, "queueNameEn"),
      groupNameVi: readStringField(event.after, "groupNameVi"),
      groupNameEn: readStringField(event.after, "groupNameEn"),
      nameVi: readStringField(event.after, "nameVi"),
      nameEn: readStringField(event.after, "nameEn"),
    },
    locale,
  );
  if (fromAfter) return fromAfter;
  const fromBefore = groupLabel(
    {
      queueNameVi: readStringField(event.before, "queueNameVi"),
      queueNameEn: readStringField(event.before, "queueNameEn"),
      groupNameVi: readStringField(event.before, "groupNameVi"),
      groupNameEn: readStringField(event.before, "groupNameEn"),
      nameVi: readStringField(event.before, "nameVi"),
      nameEn: readStringField(event.before, "nameEn"),
    },
    locale,
  );
  return fromBefore || null;
}
