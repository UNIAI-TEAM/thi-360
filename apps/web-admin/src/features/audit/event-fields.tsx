"use client";
import { useLocale, useTranslations } from "next-intl";
import { useMemo } from "react";
import { listAuditEvents, type components } from "@thi360/api-client";
import { Card } from "@thi360/ui";
import { groupLabel } from "@/features/support/group-label";
import { createBrowserApiClient } from "@/lib/api/client";
import { useGatedQuery } from "@/lib/api/gated-query";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { parseOpsScopeAuditEvent, resolveAuditGroupName } from "./ops-scope";
import { auditFeedOptions, Notice } from "./shared";

type Event = components["schemas"]["AuditEventSummary"];

export function EventFields({ row, scope }: { row: Event; scope: string }) {
  const t = useTranslations("journal");
  const auditOpsT = useTranslations("audit.opsScope");
  const opsScopeT = useTranslations("opsScope");
  const locale = useLocale();
  const source = useMemo(
    () => REALTIME_SOURCES.auditEventFields.source(row.id ?? ""),
    [row.id],
  );
  const q = useGatedQuery({
    source,
    spec: REALTIME_SOURCES.auditEventFields,
    queryKey: ["journal", scope, "published-fields", row.id],
    enabled: !!(row.id && row.occurredAt && row.targetType && row.targetId),
    queryFn: async ({ signal }) => {
      const client = createBrowserApiClient();
      const query = {
        targetType: row.targetType,
        targetId: row.targetId,
        action: row.action,
        from: row.occurredAt,
        to: row.occurredAt,
        size: 100,
        sort: "occurredAt,asc",
      };
      // A single timestamp can contain more than one page. Keep only this receipt's fields.
      let limit = 1;
      for (let page = 0; page < limit; page++) {
        signal.throwIfAborted();
        const result = await listAuditEvents(client, { ...query, page });
        const found = result.items.find((item) => item.id === row.id);
        if (found) return found;
        if (!result.items.length || result.page !== page) break;
        limit = page === 0 ? result.totalPages : Math.min(limit, result.totalPages);
      }
      return null;
    },
    ...auditFeedOptions,
  });
  if (q.denied || (q.isError && !q.data))
    return <Notice error={q.denied ?? q.error} retry={() => void q.refetch()} />;
  const matched = q.data;
  if (!matched) return null;

  const revisions = (["before", "after"] as const)
    .map((k) => {
      const state = matched[k];
      const version: unknown = state?.workingVersionNo ?? state?.currentVersionNo;
      const revision: unknown = state?.versionId;
      const revisionId =
        typeof revision === "string" &&
        /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(revision)
          ? revision
          : undefined;
      const versionNo =
        typeof version === "number" && Number.isSafeInteger(version)
          ? version
          : undefined;
      return revisionId || versionNo !== undefined
        ? { key: k, versionNo, revisionId }
        : null;
    })
    .filter((item): item is NonNullable<typeof item> => item !== null);

  const opsScope = parseOpsScopeAuditEvent(matched);
  const opsScopeGroup = opsScope
    ? groupLabel(
        { groupNameVi: opsScope.groupNameVi, groupNameEn: opsScope.groupNameEn },
        locale,
        opsScope.metricGroup ? opsScopeT(`metrics.${opsScope.metricGroup}.name`) : "",
      ) || null
    : null;
  const ticketTeam =
    matched.targetType?.trim().toUpperCase() === "TICKET"
      ? resolveAuditGroupName(matched, locale)
      : null;
  const beforeBag = matched.before as Record<string, unknown> | undefined;
  const afterBag = matched.after as Record<string, unknown> | undefined;
  const renamePrevious =
    matched.action === "SUPPORT_GROUP_RENAME"
      ? [beforeBag?.nameVi, beforeBag?.nameEn]
          .filter((v): v is string => typeof v === "string" && v.trim().length > 0)
          .join(" / ") || null
      : null;
  const renameNext =
    matched.action === "SUPPORT_GROUP_RENAME"
      ? [afterBag?.nameVi, afterBag?.nameEn]
          .filter((v): v is string => typeof v === "string" && v.trim().length > 0)
          .join(" / ") || null
      : null;

  if (
    !revisions.length &&
    !opsScopeGroup &&
    !ticketTeam &&
    !renamePrevious &&
    !renameNext &&
    !matched.reason &&
    !matched.errorCode
  ) {
    return null;
  }

  return (
    <Card padding="md" className="flex flex-col gap-4">
      <h2 className="text-title font-semibold text-text">{t("changesSection")}</h2>
      <dl className="grid grid-cols-1 gap-x-6 gap-y-4 text-body @md:grid-cols-2">
        {opsScopeGroup && (
          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{auditOpsT("scopeGroup")}</dt>
            <dd className="font-medium wrap-anywhere text-text">{opsScopeGroup}</dd>
          </div>
        )}
        {ticketTeam && (
          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{auditOpsT("supportTeam")}</dt>
            <dd className="font-medium wrap-anywhere text-text">{ticketTeam}</dd>
          </div>
        )}
        {renamePrevious && (
          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{auditOpsT("previousNames")}</dt>
            <dd className="wrap-anywhere text-text">{renamePrevious}</dd>
          </div>
        )}
        {renameNext && (
          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{auditOpsT("newNames")}</dt>
            <dd className="font-medium wrap-anywhere text-text">{renameNext}</dd>
          </div>
        )}
        {revisions.map(({ key, versionNo, revisionId }) => (
          <div key={key} className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{t(key)}</dt>
            <dd className="flex flex-wrap items-center gap-2 text-text">
              {versionNo !== undefined && (
                <span className="font-medium tabular-nums">{versionNo}</span>
              )}
              {revisionId && (
                <code className="text-caption wrap-anywhere text-text-secondary tabular-nums">
                  {revisionId}
                </code>
              )}
            </dd>
          </div>
        ))}
        {matched.reason && (
          <div className="flex flex-col gap-1 @md:col-span-2">
            <dt className="text-caption text-text-muted">{t("reason")}</dt>
            <dd className="wrap-anywhere text-text">{matched.reason}</dd>
          </div>
        )}
        {matched.errorCode && (
          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{t("errorCode")}</dt>
            <dd className="text-caption wrap-anywhere text-danger tabular-nums sm:text-body">
              {matched.errorCode}
            </dd>
          </div>
        )}
      </dl>
    </Card>
  );
}
