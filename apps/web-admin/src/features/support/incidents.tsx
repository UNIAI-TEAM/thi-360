"use client";

import { useQuery } from "@tanstack/react-query";
import { listSupportIncidents } from "@thi360/api-client";
import {
  Badge,
  Button,
  Card,
  EmptyState,
  ListCard,
  ListCardTitleLink,
  PageHeader,
  Skeleton,
  Table,
  Tooltip,
  cn,
  focusRing,
  type TableProps,
} from "@thi360/ui";
import { AlertTriangle, ArrowLeft, ArrowRight } from "lucide-react";
import { useLocale } from "next-intl";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState } from "react";
import { formatEventTime } from "@/features/audit/event-time";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { useRememberListUrl } from "@/lib/list-return";
import {
  CopyIdButton,
  denied,
  formatQueueLabel,
  formatRelativeTime,
  formatShortVietnamDateTime,
  Notice,
  scopeOptions,
  useDesk,
  type Desk,
} from "./shared";
import { SupportNavTabs } from "./support-nav-tabs";

type IncidentsResponse = Awaited<ReturnType<typeof listSupportIncidents>>;
type IncidentItem = NonNullable<IncidentsResponse["items"]>[number];
type IncidentRow = IncidentItem & { incidentId: string };

const PAGE_SIZE = 30;
const RELATIVE_TICK_MS = 60_000;

function incidentHref(id: string) {
  return "/support/incidents/" + encodeURIComponent(id);
}

function incidentsPageHref(cursor?: string) {
  return cursor ? "/support/incidents?cursor=" + encodeURIComponent(cursor) : "/support/incidents";
}

function formatCreator(row: IncidentRow, t: Desk["t"]): { primary: string; secondary: string | null } {
  const displayName = row.creatorName?.trim() || "";
  const username = row.creatorUsername?.trim() || "";
  const primary =
    displayName ||
    username ||
    (row.creatorRealm === "MASTER" ? t("platformAdminBadge") : t("unknownAccount"));
  const secondaryParts = [
    displayName && username && username !== displayName ? username : null,
    row.creatorRealm === "MASTER" && primary !== t("platformAdminBadge") ? t("MASTER") : null,
  ].filter(Boolean);
  return {
    primary,
    secondary: secondaryParts.length > 0 ? secondaryParts.join(" · ") : null,
  };
}

function creatorMetaText(row: IncidentRow, t: Desk["t"]): string {
  const { primary, secondary } = formatCreator(row, t);
  return secondary ? `${primary} (${secondary})` : primary;
}

function CreatorCell({ row, t }: { row: IncidentRow; t: Desk["t"] }) {
  const { primary, secondary } = formatCreator(row, t);
  return (
    <div className="flex min-w-28 max-w-48 flex-col gap-0.5">
      <span className="line-clamp-1 font-medium text-text">{primary}</span>
      {secondary && <span className="line-clamp-1 text-caption text-text-muted">{secondary}</span>}
    </div>
  );
}

function CreatedAtCell({
  createdAt,
  nowMs,
  locale,
  t,
}: {
  createdAt?: string;
  nowMs: number;
  locale: string;
  t: Desk["t"];
}) {
  if (!createdAt) {
    return <span className="text-text-muted">{t("unknown")}</span>;
  }
  const relative = formatRelativeTime(createdAt, nowMs, locale, t("justNow"));
  const shortTime = formatShortVietnamDateTime(createdAt);
  const fullTime = formatEventTime(createdAt) ?? createdAt;

  return (
    <div className="flex min-w-36 flex-col items-start gap-0.5">
      {relative ? (
        <Tooltip content={t("createdAtTooltip", { time: fullTime })}>
          <time dateTime={createdAt} className="text-body whitespace-nowrap text-text tabular-nums">
            {relative}
          </time>
        </Tooltip>
      ) : (
        <span className="text-text-muted">{t("unknown")}</span>
      )}
      {shortTime && (
        <span className="text-caption whitespace-nowrap text-text-muted tabular-nums">
          {shortTime}
        </span>
      )}
    </div>
  );
}

function IncidentRows({
  items,
  desk,
  loading,
  refreshing,
  nowMs,
  locale,
}: {
  items: IncidentItem[];
  desk: Desk;
  loading: boolean;
  refreshing: boolean;
  nowMs: number;
  locale: string;
}) {
  const { t } = desk;
  const data = useMemo(
    () => items.filter((row): row is IncidentRow => Boolean(row.incidentId)),
    [items],
  );

  const columns = useMemo<TableProps<IncidentRow>["columns"]>(
    () => [
      {
        id: "incident",
        header: t("incidentColumn"),
        cell: ({ row }) => {
          const item = row.original;
          const displayCode = item.code?.trim();
          const title = item.title?.trim() || displayCode || t("incident");
          return (
            <div className="flex min-w-56 max-w-md flex-col items-start gap-1 py-1">
              <Link
                href={incidentHref(item.incidentId)}
                className={cn(
                  "block rounded-sm text-start text-body font-semibold text-primary-text hover:underline",
                  focusRing,
                )}
              >
                <span className="line-clamp-2 wrap-anywhere">{title}</span>
              </Link>
              {displayCode && (
                <span className="inline-flex items-center gap-1 text-caption text-text-muted">
                  <span className="font-mono text-text-secondary">{displayCode}</span>
                  <CopyIdButton
                    value={displayCode}
                    label={t("copyId", { target: t("incidentId") })}
                    copiedLabel={t("copied")}
                  />
                </span>
              )}
            </div>
          );
        },
      },
      {
        id: "team",
        header: t("teamLabel"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text">
            {formatQueueLabel(row.original.queueCode, row.original.defaultIntakeQueue, t)}
          </span>
        ),
      },
      {
        id: "linkedTickets",
        header: t("linkedTickets"),
        cell: ({ row }) => (
          <Badge className="whitespace-nowrap tabular-nums">
            {t("incidentTicketCount", { count: row.original.linkedTicketCount ?? 0 })}
          </Badge>
        ),
      },
      {
        id: "creator",
        header: t("creatorColumn"),
        cell: ({ row }) => <CreatorCell row={row.original} t={t} />,
      },
      {
        id: "createdAt",
        header: t("createdAtColumn"),
        cell: ({ row }) => (
          <CreatedAtCell
            createdAt={row.original.createdAt}
            nowMs={nowMs}
            locale={locale}
            t={t}
          />
        ),
      },
    ],
    [t, nowMs, locale],
  );

  return (
    <Table
      columns={columns}
      data={data}
      loading={loading}
      loadingRows={8}
      refreshing={refreshing}
      getRowId={(row) => row.incidentId}
      rowHref={(row) => incidentHref(row.incidentId)}
      stickyColumns={{ start: true }}
      aria-label={t("incidentsResultsTitle")}
      empty={
        <EmptyState
          headingLevel={2}
          icon={<AlertTriangle />}
          title={t("incidentsEmptyTitle")}
          description={t("incidentsEmptyDescription")}
        />
      }
      cards={{
        render: (row) => {
          const displayCode = row.code?.trim();
          const title = row.title?.trim() || displayCode || t("incident");
          const createdShort = row.createdAt ? formatShortVietnamDateTime(row.createdAt) : null;
          return (
            <ListCard
              title={
                <ListCardTitleLink href={incidentHref(row.incidentId)} linkComponent={Link}>
                  {title}
                </ListCardTitleLink>
              }
              actions={
                displayCode ? (
                  <CopyIdButton
                    value={displayCode}
                    label={t("copyId", { target: t("incidentId") })}
                    copiedLabel={t("copied")}
                  />
                ) : undefined
              }
              caption={displayCode ? <span className="font-mono">{displayCode}</span> : undefined}
              status={
                <Badge className="tabular-nums">
                  {t("incidentTicketCount", { count: row.linkedTicketCount ?? 0 })}
                </Badge>
              }
              meta={[
                {
                  label: t("teamLabel"),
                  value: formatQueueLabel(row.queueCode, row.defaultIntakeQueue, t),
                },
                { label: t("creatorColumn"), value: creatorMetaText(row, t) },
                createdShort ? { label: t("createdAtColumn"), value: createdShort } : false,
              ]}
            />
          );
        },
      }}
    />
  );
}

export function Incidents() {
  const desk = useDesk();
  const { t, client, user } = desk;
  const locale = useLocale();
  const searchParams = useSearchParams();
  const cursor = searchParams.get("cursor")?.trim() || undefined;

  useSetBreadcrumbLeaf(t("tabIncidents"));
  useRememberListUrl("/support/incidents");

  const [nowMs, setNowMs] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), RELATIVE_TICK_MS);
    return () => window.clearInterval(timer);
  }, []);

  const queryKey = useMemo(
    () => ["desk-incidents", user?.realm, user?.id, cursor ?? ""] as const,
    [user?.realm, user?.id, cursor],
  );

  const query = useQuery({
    ...scopeOptions,
    queryKey,
    enabled: !!user,
    placeholderData: keepPreviousWhileSameScope(queryKey),
    queryFn: () =>
      listSupportIncidents(client(), {
        ...(cursor ? { cursor } : {}),
        size: PAGE_SIZE,
      }),
  });

  if (desk.loading) {
    return (
      <section className="flex w-full min-w-0 flex-col gap-5 break-words">
        <PageHeader title={t("incidentsTitle")} description={t("incidentsDescription")} />
        <SupportNavTabs active="incidents" />
        <Card
          padding="md"
          role="status"
          aria-busy="true"
          aria-label={t("loading")}
          className="space-y-3"
        >
          <Skeleton className="h-5 w-40" />
          <Skeleton className="h-12 w-full" />
          <Skeleton className="h-12 w-full" />
          <Skeleton className="h-12 w-full" />
        </Card>
      </section>
    );
  }

  if (!user) return <Notice desk={desk} />;

  const items = query.data?.items;
  const isLostAccess = query.isError && denied(query.error);
  const isInitialLoading = query.isPending && !query.data;
  const isRefreshing = query.isPlaceholderData;
  const nextCursor = query.data?.nextCursor;

  return (
    <section className="flex w-full min-w-0 flex-col gap-5 break-words">
      <PageHeader title={t("incidentsTitle")} description={t("incidentsDescription")} />
      <SupportNavTabs active="incidents" />
      {isLostAccess || (!items && query.isError) ? (
        <div className="flex flex-wrap items-center gap-3">
          <Notice desk={desk} error={query.error} reload={() => void query.refetch()} />
          {cursor && !isLostAccess && (
            <Button asChild variant="secondary">
              <Link href={incidentsPageHref()}>
                <ArrowLeft aria-hidden className="size-4" />
                {t("firstPage")}
              </Link>
            </Button>
          )}
        </div>
      ) : (
        <>
          {query.isError && (
            <Notice desk={desk} error={query.error} reload={() => void query.refetch()} />
          )}
          <Card
            role="region"
            aria-label={t("incidentsResultsTitle")}
            padding="none"
            className="overflow-hidden"
          >
            <div
              role="status"
              className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3"
            >
              <p className="text-body font-medium text-text tabular-nums">
                {query.data?.total == null
                  ? t("incidentsResultsTitle")
                  : t("incidentsCount", { count: query.data.total })}
              </p>
              <p className="text-caption text-text-muted">{t("incidentsNewestFirst")}</p>
            </div>
            <IncidentRows
              items={items ?? []}
              desk={desk}
              loading={isInitialLoading}
              refreshing={isRefreshing}
              nowMs={nowMs}
              locale={locale}
            />
            {(cursor || nextCursor) && (
              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border px-4 py-3">
                <div>
                  {cursor && (
                    <Button asChild variant="secondary">
                      <Link href={incidentsPageHref()}>
                        <ArrowLeft aria-hidden className="size-4" />
                        {t("firstPage")}
                      </Link>
                    </Button>
                  )}
                </div>
                {nextCursor && (
                  <Button asChild variant="secondary">
                    <Link href={incidentsPageHref(nextCursor)}>
                      {t("next")}
                      <ArrowRight aria-hidden className="size-4" />
                    </Link>
                  </Button>
                )}
              </div>
            )}
          </Card>
        </>
      )}
    </section>
  );
}
