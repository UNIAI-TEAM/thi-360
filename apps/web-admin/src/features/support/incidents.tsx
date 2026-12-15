"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  DeskHttpError,
  createSupportIncident,
  listSupportIncidentQueues,
  listSupportIncidents,
} from "@thi360/api-client";
import {
  Badge,
  Button,
  Card,
  DateTimeField,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  FormField,
  Input,
  ListCard,
  ListCardTitleLink,
  PageHeader,
  Select,
  Skeleton,
  StatusChip,
  Table,
  Tooltip,
  cn,
  focusRing,
  toast,
  vietnamDateTimeLocalToIso,
  type SelectOption,
  type TableProps,
} from "@thi360/ui";
import { AlertTriangle, ArrowLeft, ArrowRight, Plus } from "lucide-react";
import { useLocale } from "next-intl";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { formatEventTime } from "@/features/audit/event-time";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { useGatedQuery } from "@/lib/api/gated-query";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { getErrorStatus } from "@/lib/api/query-client";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { useListUrlState } from "@/lib/list-url-state";
import { groupLabel, groupSearchText } from "./group-label";
import {
  CopyIdButton,
  canModifySupport,
  DeskCursorErrorCard,
  DeskListDeniedCard,
  formatIncidentDuration,
  formatIncidentWindowText,
  formatRelativeTime,
  formatShortVietnamDateTime,
  incidentStatusTone,
  Notice,
  scopeOptions,
  useDesk,
  type Desk,
} from "./shared";
import { SupportNavTabs } from "./support-nav-tabs";

type IncidentsResponse = Awaited<ReturnType<typeof listSupportIncidents>>;
type IncidentItem = NonNullable<IncidentsResponse["items"]>[number];
type IncidentRow = IncidentItem & { incidentId: string };
type IncidentStatusFilter = "OPEN" | "CLOSED" | null;

type IncidentListUrlState = {
  status: IncidentStatusFilter;
  cursor: string | null;
};

const PAGE_SIZE = 30;
const RELATIVE_TICK_MS = 60_000;
const INCIDENT_STATUSES = ["OPEN", "CLOSED"] as const;

function parseIncidentListUrl(search: string): IncidentListUrlState {
  const params = new URLSearchParams(search);
  const rawStatus = params.get("status");
  const status: IncidentStatusFilter =
    rawStatus === "OPEN" || rawStatus === "CLOSED" ? rawStatus : null;
  const cursor = params.get("cursor")?.trim() || null;
  return { status, cursor };
}

function serializeIncidentListUrl(state: IncidentListUrlState): string {
  const params = new URLSearchParams();
  if (state.status) params.set("status", state.status);
  if (state.cursor) params.set("cursor", state.cursor);
  return params.toString();
}

function incidentHref(id: string) {
  return "/support/incidents/" + encodeURIComponent(id);
}

function incidentsPageHref(status: IncidentStatusFilter, cursor?: string | null) {
  const query = serializeIncidentListUrl({ status, cursor: cursor ?? null });
  return query ? `/support/incidents?${query}` : "/support/incidents";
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

function OutageWindowCell({
  lostAt,
  restoredAt,
  t,
}: {
  lostAt?: string;
  restoredAt?: string;
  t: Desk["t"];
}) {
  const windowText = formatIncidentWindowText(lostAt, restoredAt, t);
  const duration = formatIncidentDuration(lostAt, restoredAt, t);
  if (!windowText) {
    return <span className="text-caption text-text-muted">{t("incidentWindowUnset")}</span>;
  }
  return (
    <div className="flex min-w-44 flex-col items-start gap-0.5 tabular-nums">
      <span className="text-body text-text">{windowText}</span>
      {duration && (
        <span className="text-caption text-text-muted">
          {t("incidentDurationHours", { duration: duration.text })}
        </span>
      )}
    </div>
  );
}

function CreateIncidentDialog({
  open,
  onOpenChange,
  desk,
  onCreated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  desk: Desk;
  onCreated: () => void;
}) {
  const { client, user, t } = desk;
  const locale = useLocale();
  const [selectedQueueId, setSelectedQueueId] = useState("");
  const [title, setTitle] = useState("");
  const [lostAtLocal, setLostAtLocal] = useState("");
  const [restoredAtLocal, setRestoredAtLocal] = useState("");
  const [lostAtError, setLostAtError] = useState<string | null>(null);
  const [restoredAtError, setRestoredAtError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [errorText, setErrorText] = useState<string | null>(null);

  const queuesQuery = useQuery({
    queryKey: ["desk-incident-queues", user?.realm, user?.id],
    enabled: open && !!user,
    retry: false,
    queryFn: () => listSupportIncidentQueues(client()),
  });

  const queues = useMemo(() => queuesQuery.data ?? [], [queuesQuery.data]);
  const defaultQueueId = useMemo(
    () => queues.find((q) => q.defaultIntake)?.queueId ?? queues[0]?.queueId ?? "",
    [queues],
  );
  const effectiveQueueId = useMemo(() => {
    if (selectedQueueId && queues.some((q) => q.queueId === selectedQueueId)) {
      return selectedQueueId;
    }
    return defaultQueueId;
  }, [selectedQueueId, queues, defaultQueueId]);

  const queueOptions = useMemo<SelectOption[]>(
    () =>
      queues
        .filter((q): q is typeof q & { queueId: string } => Boolean(q.queueId))
        .map((q) => {
          const text = groupLabel(q, locale, t("unknown"));
          return {
            value: q.queueId,
            label: text,
            textValue: groupSearchText(q) || text,
          };
        }),
    [queues, locale, t],
  );

  const lostAtIso = lostAtLocal ? vietnamDateTimeLocalToIso(lostAtLocal) : null;
  const restoredAtIso = restoredAtLocal ? vietnamDateTimeLocalToIso(restoredAtLocal) : null;
  const windowInvalid = Boolean(
    lostAtIso && restoredAtIso && Date.parse(lostAtIso) > Date.parse(restoredAtIso),
  );

  const canSubmit =
    !submitting &&
    !queuesQuery.isPending &&
    Boolean(effectiveQueueId) &&
    title.trim().length > 0 &&
    !lostAtError &&
    !restoredAtError &&
    !windowInvalid;

  function resetForm() {
    setSelectedQueueId("");
    setTitle("");
    setLostAtLocal("");
    setRestoredAtLocal("");
    setErrorText(null);
  }

  async function handleSubmit(event: React.FormEvent) {
    event.preventDefault();
    if (!canSubmit) return;
    setSubmitting(true);
    setErrorText(null);
    try {
      await createSupportIncident(client(), {
        queueId: effectiveQueueId,
        title: title.trim(),
        ...(lostAtIso ? { lostAt: lostAtIso } : {}),
        ...(restoredAtIso ? { restoredAt: restoredAtIso } : {}),
      });
      toast.success(t("toastIncidentCreated"));
      resetForm();
      onOpenChange(false);
      onCreated();
    } catch (error) {
      if (
        error instanceof DeskHttpError &&
        error.status === 409 &&
        error.code === "SUPPORT_GROUP_INACTIVE"
      ) {
        setErrorText(t("incidentGroupInactive"));
        setSelectedQueueId("");
        void queuesQuery.refetch();
      } else {
        setErrorText(t("incidentActionError"));
      }
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Dialog
      open={open}
      onOpenChange={(nextOpen) => {
        if (!nextOpen && !submitting) {
          resetForm();
          onOpenChange(false);
        }
      }}
    >
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle>{t("incidentCreateTitle")}</DialogTitle>
          <DialogDescription>{t("incidentCreateDescription")}</DialogDescription>
        </DialogHeader>
        <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
          {queuesQuery.isPending ? (
            <div role="status" aria-busy="true" aria-label={t("incidentQueueLoading")} className="space-y-2">
              <Skeleton className="h-4 w-32" />
              <Skeleton className="h-10 w-full" />
            </div>
          ) : queuesQuery.isError ? (
            <p role="alert" className="rounded-lg border border-danger/30 bg-danger-bg px-3 py-2 text-caption text-danger">
              {t("error")}
            </p>
          ) : queueOptions.length === 0 ? (
            <p role="status" className="rounded-lg border border-border bg-subtle/50 px-3 py-2 text-body text-text-muted">
              {t("incidentQueueEmpty")}
            </p>
          ) : (
            <>
              <FormField label={t("incidentQueueSelectLabel")} required>
                {(fieldProps) => (
                  <Select
                    {...fieldProps}
                    searchable
                    disabled={submitting}
                    value={effectiveQueueId || undefined}
                    options={queueOptions}
                    placeholder={t("selectQueuePlaceholder")}
                    onValueChange={(nextQueueId) => {
                      setSelectedQueueId(nextQueueId);
                      setErrorText(null);
                    }}
                  />
                )}
              </FormField>

              <FormField label={t("incidentTitleLabel")} required>
                {(fieldProps) => (
                  <Input
                    {...fieldProps}
                    disabled={submitting}
                    maxLength={160}
                    placeholder={t("incidentTitlePlaceholder")}
                    value={title}
                    onChange={(e) => setTitle(e.target.value)}
                  />
                )}
              </FormField>

              <div className="grid gap-3 sm:grid-cols-2">
                <FormField label={t("incidentLostAtLabel")}>
                  {(fieldProps) => (
                    <DateTimeField
                      {...fieldProps}
                      disabled={submitting}
                      value={lostAtLocal}
                      onValidityChange={setLostAtError}
                      onChange={setLostAtLocal}
                    />
                  )}
                </FormField>
                <FormField
                  label={t("incidentRestoredAtLabel")}
                  error={windowInvalid ? t("incidentWindowInvalid") : undefined}
                >
                  {(fieldProps) => (
                    <DateTimeField
                      {...fieldProps}
                      disabled={submitting}
                      value={restoredAtLocal}
                      onValidityChange={setRestoredAtError}
                      onChange={setRestoredAtLocal}
                    />
                  )}
                </FormField>
              </div>
            </>
          )}

          {errorText && (
            <p role="alert" className="rounded-lg border border-danger/30 bg-danger-bg px-3 py-2 text-caption text-danger">
              {errorText}
            </p>
          )}

          <DialogFooter>
            <Button
              type="button"
              variant="secondary"
              disabled={submitting}
              onClick={() => {
                resetForm();
                onOpenChange(false);
              }}
            >
              {t("cancel")}
            </Button>
            <Button type="submit" disabled={!canSubmit} loading={submitting}>
              {t("incidentCreateSubmit")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function IncidentRows({
  items,
  desk,
  loading,
  refreshing,
  filtered,
  nowMs,
  locale,
}: {
  items: IncidentItem[];
  desk: Desk;
  loading: boolean;
  refreshing: boolean;
  filtered: boolean;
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
            <div className="flex min-w-52 max-w-md flex-col items-start gap-1 py-1">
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
                  <span className="text-text-secondary tabular-nums">{displayCode}</span>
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
        id: "status",
        header: t("state"),
        cell: ({ row }) => {
          const item = row.original;
          const status = item.status === "CLOSED" ? "CLOSED" : "OPEN";
          return (
            <div className="flex flex-col items-start gap-1">
              <StatusChip tone={incidentStatusTone(status)}>
                {t(status === "CLOSED" ? "incidentStatusCLOSED" : "incidentStatusOPEN")}
              </StatusChip>
              {item.platformFaultConfirmed && (
                <StatusChip tone="success">{t("incidentFaultShortConfirmed")}</StatusChip>
              )}
            </div>
          );
        },
      },
      {
        id: "window",
        header: t("incidentWindowColumn"),
        cell: ({ row }) => (
          <OutageWindowCell
            lostAt={row.original.lostAt}
            restoredAt={row.original.restoredAt}
            t={t}
          />
        ),
      },
      {
        id: "team",
        header: t("teamLabel"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text">
            {groupLabel(row.original, locale, t("unknown"))}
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
          description={t(filtered ? "incidentsEmptyFiltered" : "incidentsEmptyDescription")}
        />
      }
      cards={{
        render: (row) => {
          const displayCode = row.code?.trim();
          const title = row.title?.trim() || displayCode || t("incident");
          const createdShort = row.createdAt ? formatShortVietnamDateTime(row.createdAt) : null;
          const windowText = formatIncidentWindowText(row.lostAt, row.restoredAt, t);
          const status = row.status === "CLOSED" ? "CLOSED" : "OPEN";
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
              caption={displayCode ? <span className="tabular-nums">{displayCode}</span> : undefined}
              status={
                <>
                  <StatusChip tone={incidentStatusTone(status)}>
                    {t(status === "CLOSED" ? "incidentStatusCLOSED" : "incidentStatusOPEN")}
                  </StatusChip>
                  {row.platformFaultConfirmed && (
                    <StatusChip tone="success">{t("incidentFaultShortConfirmed")}</StatusChip>
                  )}
                  <Badge className="tabular-nums">
                    {t("incidentTicketCount", { count: row.linkedTicketCount ?? 0 })}
                  </Badge>
                </>
              }
              meta={[
                {
                  label: t("incidentWindowColumn"),
                  value: windowText ?? t("incidentWindowUnset"),
                },
                {
                  label: t("teamLabel"),
                  value: groupLabel(row, locale, t("unknown")),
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
  const queryClient = useQueryClient();
  const [createOpen, setCreateOpen] = useState(false);

  const { state: urlState, update: updateUrlState } = useListUrlState<IncidentListUrlState>({
    listPath: "/support/incidents",
    parse: parseIncidentListUrl,
    serialize: serializeIncidentListUrl,
    applyPatch: (current, patch) => ({
      ...current,
      ...patch,
      ...("status" in patch && patch.status !== current.status ? { cursor: null } : {}),
    }),
  });

  const { status, cursor } = urlState;

  useSetBreadcrumbLeaf(t("tabIncidents"));

  const [nowMs, setNowMs] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), RELATIVE_TICK_MS);
    return () => window.clearInterval(timer);
  }, []);

  const pageKey = `${status ?? ""}|${cursor ?? ""}`;
  const firstPageKey = `${status ?? ""}|`;
  const [cursorRecoveryTarget, setCursorRecoveryTarget] = useState<string | null>(null);
  const attemptedCursorRef = useRef<string | null>(null);

  const queryKey = useMemo(
    () => ["desk-incidents", user?.realm, user?.id, status ?? "", cursor ?? ""] as const,
    [user?.realm, user?.id, status, cursor],
  );
  const source = useMemo(() => REALTIME_SOURCES.deskIncidents.source(status ?? ""), [status]);

  const query = useGatedQuery({
    ...scopeOptions,
    source,
    spec: REALTIME_SOURCES.deskIncidents,
    queryKey,
    enabled: !!user,
    placeholderData:
      cursorRecoveryTarget === pageKey ? undefined : keepPreviousWhileSameScope(queryKey),
    queryFn: () =>
      listSupportIncidents(client(), {
        ...(status ? { status } : {}),
        ...(cursor ? { cursor } : {}),
        size: PAGE_SIZE,
      }),
  });

  const shouldRecoverCursor =
    Boolean(cursor) && query.isError && getErrorStatus(query.error) === 400;
  if (shouldRecoverCursor && cursorRecoveryTarget !== firstPageKey) {
    setCursorRecoveryTarget(firstPageKey);
  } else if (!cursor && query.isSuccess && cursorRecoveryTarget === pageKey) {
    setCursorRecoveryTarget(null);
  }

  useEffect(() => {
    if (shouldRecoverCursor && attemptedCursorRef.current !== pageKey) {
      attemptedCursorRef.current = pageKey;
      updateUrlState({ cursor: null });
    } else if (!cursor && query.isSuccess) {
      attemptedCursorRef.current = null;
    }
  }, [cursor, pageKey, query.isSuccess, shouldRecoverCursor, updateUrlState]);

  const handleCreated = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: ["desk-incidents"] });
  }, [queryClient]);

  const canModify = canModifySupport(user);

  const statusOptions = useMemo(
    () => [
      { value: null, label: t("all") },
      ...INCIDENT_STATUSES.map((s) => ({
        value: s,
        label: t(s === "CLOSED" ? "incidentStatusCLOSED" : "incidentStatusOPEN"),
      })),
    ],
    [t],
  );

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

  const isDenied = query.denied !== null;
  const isCursorFailed =
    !isDenied && cursorRecoveryTarget === pageKey && !cursor && query.isError;
  const isCursorDropping = Boolean(
    cursor && query.isError && getErrorStatus(query.error) === 400,
  );
  const items = isCursorFailed || isDenied || isCursorDropping ? undefined : query.data?.items;
  const isInitialLoading = query.isPending && !items;
  const isRefreshing = query.isPlaceholderData && !isCursorFailed && !isDenied && !isCursorDropping;
  const nextCursor = isCursorFailed || isDenied || isCursorDropping ? undefined : query.data?.nextCursor;

  return (
    <section className="flex w-full min-w-0 flex-col gap-5 break-words">
      <PageHeader
        title={t("incidentsTitle")}
        description={t("incidentsDescription")}
        actions={
          canModify ? (
            <Button type="button" onClick={() => setCreateOpen(true)}>
              <Plus aria-hidden className="size-4" />
              {t("incidentCreateAction")}
            </Button>
          ) : undefined
        }
      />
      <SupportNavTabs active="incidents" />

      <Card padding="md">
        <StatusFilterTabs
          legend={t("incidentStatusLabel")}
          value={status}
          options={statusOptions}
          onChange={(nextStatus) => {
            setCursorRecoveryTarget(null);
            attemptedCursorRef.current = null;
            updateUrlState({ status: nextStatus });
          }}
        />
      </Card>

      {isCursorFailed ? (
        <DeskCursorErrorCard
          onReloadFirst={() => void query.refetch()}
          onClearFilters={() => {
            setCursorRecoveryTarget(null);
            attemptedCursorRef.current = null;
            updateUrlState({ status: null, cursor: null });
          }}
        />
      ) : isDenied ? (
        <DeskListDeniedCard
          title={t("inlineIncidentsDeniedTitle")}
          description={t("inlineIncidentsDeniedDesc")}
          reload={() => void query.refetch()}
        />
      ) : !items && query.isError ? (
        <div className="flex flex-wrap items-center gap-3">
          <Notice desk={desk} error={query.error} reload={() => void query.refetch()} />
          {cursor && (
            <Button asChild variant="secondary">
              <Link href={incidentsPageHref(status)}>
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
              filtered={status !== null}
              nowMs={nowMs}
              locale={locale}
            />
            {(cursor || nextCursor) && (
              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border px-4 py-3">
                <div>
                  {cursor && (
                    <Button asChild variant="secondary">
                      <Link href={incidentsPageHref(status)}>
                        <ArrowLeft aria-hidden className="size-4" />
                        {t("firstPage")}
                      </Link>
                    </Button>
                  )}
                </div>
                {nextCursor && (
                  <Button asChild variant="secondary">
                    <Link href={incidentsPageHref(status, nextCursor)}>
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

      {canModify && (
        <CreateIncidentDialog
          open={createOpen}
          onOpenChange={setCreateOpen}
          desk={desk}
          onCreated={handleCreated}
        />
      )}
    </section>
  );
}
