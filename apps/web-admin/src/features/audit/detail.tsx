"use client";
import { useTranslations } from "next-intl";
import { getAuditTraceEventDetail } from "@thi360/api-client";
import { Button, Card, Chip, DetailHeader, IconButton, Skeleton, StatusChip } from "@thi360/ui";
import { Check, Copy, GitBranch } from "lucide-react";
import Link from "next/link";
import { useMemo, useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { useGatedQuery } from "@/lib/api/gated-query";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { useListBackHref } from "@/lib/list-return";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import {
  resolveAuditActionLabel,
  resolveAuditActorDisplay,
  resolveAuditModuleLabel,
  resolveAuditTargetTypeLabel,
  resolveReadableTargetLabel,
  useAuditActionLabels,
  useAuditModuleLabels,
  useAuditTargetLabels,
} from "@/lib/audit-labels";
import {
  AuditDetailDeniedView,
  auditFeedOptions,
  Back,
  Gate,
  Notice,
  recordAuditNavigation,
} from "./shared";
import { readFilters, listParams } from "./query";
import { EventFields } from "./event-fields";
import { EventTime } from "./event-time";

export function Detail({ id, search }: { id: string; search: string }) {
  return (
    <Gate>{(scope) => <Receipt key={id} id={id} search={search} scope={scope} />}</Gate>
  );
}

function Receipt({
  id,
  search,
  scope,
}: {
  id: string;
  search: string;
  scope: string;
}) {
  const t = useTranslations("journal");
  const rootMessages = useTranslations();
  const actionLabels = useAuditActionLabels();
  const moduleLabels = useAuditModuleLabels();
  const targetLabels = useAuditTargetLabels();
  const bulkChanges = useMemo(
    () =>
      rootMessages.has("opsDashboard.bulkChanges")
        ? (rootMessages.raw("opsDashboard.bulkChanges") as Record<string, string>)
        : undefined,
    [rootMessages],
  );
  const [copyStatus, setCopyStatus] = useState("");
  const [copiedKey, setCopiedKey] = useState<string | null>(null);

  const detailSource = useMemo(() => REALTIME_SOURCES.auditDetail.source(id), [id]);
  const req = useGatedQuery({
    source: detailSource,
    spec: REALTIME_SOURCES.auditDetail,
    queryKey: ["journal", scope, "detail", id],
    queryFn: () => getAuditTraceEventDetail(createBrowserApiClient(), id),
    ...auditFeedOptions,
  });

  const row = req.denied ? undefined : req.data;
  const rememberedBackHref = useListBackHref("/audit");
  const actionLabel = row?.action
    ? resolveAuditActionLabel(row.action, actionLabels)
    : t("detail");
  useSetBreadcrumbLeaf(row ? actionLabel : null);

  if (req.denied) {
    return <AuditDetailDeniedView status={req.denied.status} />;
  }

  if (req.isError && !row)
    return <Notice error={req.error} retry={() => void req.refetch()} />;

  if (!row) {
    return (
      <div role="status" aria-busy="true" className="flex flex-col gap-5">
        <span className="sr-only">{t("loading")}</span>
        <Skeleton className="h-12 w-72" />
        <Card padding="md" className="space-y-4">
          <Skeleton className="h-5 w-44" />
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
            <Skeleton className="h-12 w-full" />
          </div>
        </Card>
        <Card padding="md" className="space-y-4">
          <Skeleton className="h-5 w-44" />
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <Skeleton className="h-10 w-full" />
            <Skeleton className="h-10 w-full" />
          </div>
        </Card>
      </div>
    );
  }

  const hasSearchFilters = search.trim().length > 0;
  const params = listParams(readFilters(new URLSearchParams(search)) ?? {});
  const baseBack = hasSearchFilters
    ? "/audit?" + params
    : rememberedBackHref.includes("?")
      ? rememberedBackHref
      : "/audit?" + params;
  const back = baseBack + "#event-" + encodeURIComponent(id);
  params.set("eventId", id);
  const traceHref = "/audit/trace?" + params;

  const moduleLabel = resolveAuditModuleLabel(row.module, moduleLabels);
  const targetTypeLabel = resolveAuditTargetTypeLabel(row.targetType, targetLabels);
  const businessTargetLabel = resolveReadableTargetLabel(
    row.targetType,
    row.targetLabel,
    bulkChanges,
  );
  const actorType = row.actorType ?? "SYSTEM";
  const actor = resolveAuditActorDisplay(row.actorUsername, actorType, t(actorType));

  async function copyValue(value: string, key: string) {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedKey(key);
      setCopyStatus(t("copied"));
    } catch {
      setCopiedKey(null);
      setCopyStatus(t("copyError"));
    }
  }

  const technicalItems = [
    row.id ? { key: "id", label: t("id"), value: row.id } : null,
    row.targetId ? { key: "targetId", label: t("targetId"), value: row.targetId } : null,
    row.traceId ? { key: "traceId", label: t("traceId"), value: row.traceId } : null,
    row.actorId ? { key: "actorId", label: t("actorId"), value: row.actorId } : null,
  ].filter((item): item is NonNullable<typeof item> => item !== null);

  return (
    <article className="@container flex min-w-0 flex-col gap-5">
      {req.isError && <Notice error={req.error} retry={() => void req.refetch()} />}
      <DetailHeader
        back={{ href: back, label: t("backToList") }}
        linkComponent={Back}
        title={actionLabel}
        chips={
          <>
            {row.outcome && (
              <StatusChip tone={row.outcome === "SUCCESS" ? "success" : "danger"}>
                {t(row.outcome)}
              </StatusChip>
            )}
            {moduleLabel && <Chip variant="tag">{moduleLabel}</Chip>}
          </>
        }
        description={
          <span className="flex flex-wrap items-center gap-x-2 gap-y-1">
            {row.occurredAt && <EventTime value={row.occurredAt} />}
            <span aria-hidden="true">·</span>
            <span>
              {actor.secondary ? `${actor.primary} (${actor.secondary})` : actor.primary}
            </span>
            {(businessTargetLabel || targetTypeLabel) && (
              <>
                <span aria-hidden="true">·</span>
                <span>{businessTargetLabel ?? targetTypeLabel}</span>
              </>
            )}
          </span>
        }
        actions={
          <>
            {row.traceId && (
              <Button
                type="button"
                variant="secondary"
                onClick={() => void copyValue(row.traceId!, "header-trace")}
              >
                {copiedKey === "header-trace" ? (
                  <Check aria-hidden="true" />
                ) : (
                  <Copy aria-hidden="true" />
                )}
                {t("copy")}
              </Button>
            )}
            <Button asChild variant="secondary">
              <Link
                href={traceHref}
                onClick={(e) => {
                  if (e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.altKey) {
                    recordAuditNavigation(traceHref);
                  }
                }}
              >
                <GitBranch aria-hidden="true" />
                {t("trace")}
              </Link>
            </Button>
          </>
        }
      />

      <span role="status" className="sr-only">
        {copyStatus}
      </span>

      <Card padding="md" className="flex flex-col gap-4">
        <h2 className="text-title font-semibold text-text">{t("summarySection")}</h2>
        <dl className="grid grid-cols-1 gap-x-6 gap-y-4 text-body @md:grid-cols-2">
          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{t("action")}</dt>
            <dd className="font-medium wrap-anywhere text-text">{actionLabel}</dd>
          </div>

          {row.outcome && (
            <div className="flex flex-col gap-1">
              <dt className="text-caption text-text-muted">{t("outcome")}</dt>
              <dd>
                <StatusChip tone={row.outcome === "SUCCESS" ? "success" : "danger"}>
                  {t(row.outcome)}
                </StatusChip>
              </dd>
            </div>
          )}

          <div className="flex flex-col gap-1">
            <dt className="text-caption text-text-muted">{t("actor")}</dt>
            <dd className="flex flex-col">
              <span className="font-medium wrap-anywhere text-text">{actor.primary}</span>
              {actor.secondary && (
                <span className="text-caption text-text-muted">{actor.secondary}</span>
              )}
            </dd>
          </div>

          {row.occurredAt && (
            <div className="flex flex-col gap-1">
              <dt className="text-caption text-text-muted">{t("occurredAt")}</dt>
              <dd className="text-text">
                <EventTime value={row.occurredAt} inDefinition />
              </dd>
            </div>
          )}

          {moduleLabel && (
            <div className="flex flex-col gap-1">
              <dt className="text-caption text-text-muted">{t("module")}</dt>
              <dd className="wrap-anywhere text-text">{moduleLabel}</dd>
            </div>
          )}

          {targetTypeLabel && (
            <div className="flex flex-col gap-1">
              <dt className="text-caption text-text-muted">{t("targetType")}</dt>
              <dd className="wrap-anywhere text-text">{targetTypeLabel}</dd>
            </div>
          )}

          {businessTargetLabel && (
            <div className="flex flex-col gap-1 @md:col-span-2">
              <dt className="text-caption text-text-muted">{t("target")}</dt>
              <dd className="font-medium wrap-anywhere text-text">{businessTargetLabel}</dd>
            </div>
          )}
        </dl>
      </Card>

      <EventFields row={row} scope={scope} />

      {technicalItems.length > 0 && (
        <Card padding="md" className="flex flex-col gap-4">
          <h2 className="text-title font-semibold text-text">{t("technicalSection")}</h2>
          <dl className="grid grid-cols-1 gap-x-6 gap-y-4 text-body @md:grid-cols-2">
            {technicalItems.map((item) => (
              <div key={item.key} className="flex flex-col gap-1">
                <dt className="text-caption text-text-muted">{item.label}</dt>
                <dd className="flex items-start justify-between gap-2">
                  <code className="min-w-0 text-caption wrap-anywhere text-text-secondary tabular-nums sm:text-body">
                    {item.value}
                  </code>
                  <IconButton
                    size="md"
                    className="size-8 shrink-0"
                    aria-label={t("copyField", { field: item.label })}
                    icon={copiedKey === item.key ? <Check /> : <Copy />}
                    onClick={() => void copyValue(item.value, item.key)}
                  />
                </dd>
              </div>
            ))}
          </dl>
        </Card>
      )}
    </article>
  );
}
