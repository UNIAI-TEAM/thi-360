"use client";

import { useQuery } from "@tanstack/react-query";
import { searchSupportQueue } from "@thi360/api-client";
import {
  Badge,
  Button,
  Card,
  Checkbox,
  CollapsibleChevron,
  DateField,
  EmptyState,
  ExpandablePanel,
  FormField,
  Input,
  ListCard,
  ListCardTag,
  PageHeader,
  Select,
  StatusChip,
  Table,
  Tooltip,
  cn,
  focusRing,
  type TableProps,
} from "@thi360/ui";
import { ArrowRight, Inbox, RotateCcw, Search, SlidersHorizontal } from "lucide-react";
import { useLocale } from "next-intl";
import Link from "next/link";
import { useCallback, useEffect, useId, useMemo, useRef, useState } from "react";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { formatEventTime } from "@/features/audit/event-time";
import {
  FILTER_FORM,
  FILTER_SEARCH,
  FILTER_SELECT,
  FILTER_TOGGLES,
} from "@/features/users/components/list-filters";
import { useGatedQuery } from "@/lib/api/gated-query";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { getErrorStatus } from "@/lib/api/query-client";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { useListUrlState } from "@/lib/list-url-state";
import { categories, cleanFilter, listHref, queueQuery, states } from "./filters";
import { groupLabel } from "./group-label";
import {
  categoryLabel,
  channelLabel,
  classifyResponseDeadline,
  DeskCursorErrorCard,
  DeskListDeniedCard,
  formatRelativeTime,
  formatSenderSummary,
  formatShortVietnamDateTime,
  formatTicketCode,
  Notice,
  scopeOptions,
  ticketStateTone,
  useDesk,
  type Desk,
} from "./shared";
import { SupportNavTabs } from "./support-nav-tabs";

type QueueResponse = Awaited<ReturnType<typeof searchSupportQueue>>;
type Item = NonNullable<QueueResponse["items"]>[number];
type Row = Item & { ticketId: string };

const SEARCH_DEBOUNCE_MS = 300;
const RELATIVE_TICK_MS = 60_000;
const ALL_VALUE = "__all__";
const ADVANCED_FILTER_KEYS = ["from", "until", "oldestFirst"] as const;

function ticketHref(id: string, filters: string) {
  return "/support/" + encodeURIComponent(id) + (filters ? "?" + filters : "");
}

function ticketTitle(row: Row, desk: Desk): string {
  const summary = row.summary?.trim();
  if (summary) return summary;
  return desk.t("fallbackTitle", {
    category: categoryLabel(row.category, desk),
    code: formatTicketCode(row.code, row.ticketId),
  });
}

function TicketLink({
  id,
  filters,
  label,
  card = false,
}: {
  id: string;
  filters: string;
  label: string;
  card?: boolean;
}) {
  const ref = useRef<HTMLAnchorElement>(null);
  useEffect(() => {
    if (location.hash === "#ticket-" + id && document.activeElement === document.body) {
      ref.current?.focus();
    }
  }, [id]);
  return (
    <Link
      ref={ref}
      id={"ticket-" + id}
      href={ticketHref(id, filters)}
      className={cn(
        "block rounded-sm text-start text-body font-semibold text-primary-text hover:underline",
        card &&
          "transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none after:absolute after:inset-0",
        focusRing,
      )}
    >
      <span className="line-clamp-2 wrap-anywhere">{label}</span>
    </Link>
  );
}

function StateBadge({ state, t }: { state: Row["state"]; t: Desk["t"] }) {
  return state ? (
    <StatusChip tone={ticketStateTone(state)}>{t(state)}</StatusChip>
  ) : (
    <span className="text-text-muted">{t("unknown")}</span>
  );
}

function SenderCell({ row, desk }: { row: Row; desk: Desk }) {
  const sender = formatSenderSummary(row);
  if (sender.primary) {
    return (
      <div className="flex min-w-32 max-w-52 flex-col gap-0.5">
        <span className="line-clamp-1 font-medium text-text">{sender.primary}</span>
        {sender.secondary && (
          <span className="line-clamp-1 text-caption text-text-muted">{sender.secondary}</span>
        )}
      </div>
    );
  }
  if (!row.accountId && (row.channel === "SYSTEM" || row.category === "QUESTION")) {
    return <span className="text-text-muted">{desk.tQuestion("noOwner")}</span>;
  }
  return <span className="text-text-muted">{desk.t("unknownAccount")}</span>;
}

function senderMetaText(row: Row, desk: Desk): string {
  const sender = formatSenderSummary(row);
  if (sender.primary) {
    return sender.secondary ? `${sender.primary} (${sender.secondary})` : sender.primary;
  }
  if (!row.accountId && (row.channel === "SYSTEM" || row.category === "QUESTION")) {
    return desk.tQuestion("noOwner");
  }
  return desk.t("unknownAccount");
}

function AssigneeCell({ row, t }: { row: Row; t: Desk["t"] }) {
  if (!row.assignee) {
    return <span className="text-text-muted">{t("unassigned")}</span>;
  }
  const displayName = row.assigneeName?.trim() || "";
  const username = row.assigneeUsername?.trim() || "";
  const name = displayName || username || t("assignedFallback");
  const secondary = [
    displayName && username && username !== displayName ? username : null,
    row.assignee.realm === "MASTER" ? t("MASTER") : null,
  ]
    .filter(Boolean)
    .join(" · ");
  return (
    <div className="flex min-w-28 max-w-44 flex-col gap-0.5">
      <span className="line-clamp-1 font-medium text-text">{name}</span>
      {secondary && <span className="line-clamp-1 text-caption text-text-muted">{secondary}</span>}
    </div>
  );
}

function assigneeMetaText(row: Row, t: Desk["t"]): string {
  if (!row.assignee) return t("unassigned");
  const displayName = row.assigneeName?.trim() || "";
  const username = row.assigneeUsername?.trim() || "";
  const name = displayName || username || t("assignedFallback");
  const extra = [
    displayName && username && username !== displayName ? username : null,
    row.assignee.realm === "MASTER" ? t("MASTER") : null,
  ]
    .filter(Boolean)
    .join(", ");
  return extra ? `${name} (${extra})` : name;
}

function DeadlineIndicator({
  dueAt,
  state,
  nowMs,
  t,
}: {
  dueAt?: string;
  state?: Row["state"];
  nowMs: number;
  t: Desk["t"];
}) {
  const status = classifyResponseDeadline(dueAt, state, nowMs);
  if (!status || !dueAt) return null;
  const fullTime = formatEventTime(dueAt) ?? dueAt;
  const tooltip = t("dueTooltip", { time: fullTime });
  if (status === "overdue") {
    return (
      <Tooltip content={tooltip}>
        <StatusChip tone="danger" tabIndex={0}>
          {t("deadlineOverdue")}
        </StatusChip>
      </Tooltip>
    );
  }
  if (status === "soon") {
    return (
      <Tooltip content={tooltip}>
        <StatusChip tone="warning" tabIndex={0}>
          {t("deadlineDueSoon")}
        </StatusChip>
      </Tooltip>
    );
  }
  const shortTime = formatShortVietnamDateTime(dueAt) ?? dueAt;
  return (
    <Tooltip content={tooltip}>
      <span className="text-caption text-text-muted tabular-nums">
        {t("deadlineShort", { time: shortTime })}
      </span>
    </Tooltip>
  );
}

function ActivityCell({
  row,
  nowMs,
  locale,
  t,
}: {
  row: Row;
  nowMs: number;
  locale: string;
  t: Desk["t"];
}) {
  const latestAt = row.lastActivityAt ?? row.receivedAt;
  const latestRelative = latestAt
    ? formatRelativeTime(latestAt, nowMs, locale, t("justNow"))
    : null;
  const latestFull = latestAt ? (formatEventTime(latestAt) ?? latestAt) : null;
  const receivedShort = row.receivedAt ? formatShortVietnamDateTime(row.receivedAt) : null;
  const receivedFull = row.receivedAt ? (formatEventTime(row.receivedAt) ?? row.receivedAt) : null;

  return (
    <div className="flex min-w-36 flex-col items-start gap-1">
      {latestAt && latestRelative && latestFull ? (
        <Tooltip content={t("lastActivityTooltip", { time: latestFull })}>
          <time
            dateTime={latestAt}
            className="text-body whitespace-nowrap text-text tabular-nums"
          >
            {latestRelative}
          </time>
        </Tooltip>
      ) : (
        <span className="text-text-muted">{t("unknown")}</span>
      )}
      {receivedShort && receivedFull && (
        <Tooltip content={t("receivedTooltip", { time: receivedFull })}>
          <span className="text-caption whitespace-nowrap text-text-muted tabular-nums">
            {t("receivedShort", { time: receivedShort })}
          </span>
        </Tooltip>
      )}
      <DeadlineIndicator dueAt={row.responseDueAt} state={row.state} nowMs={nowMs} t={t} />
    </div>
  );
}

function QueueRows({
  items,
  filters,
  desk,
  loading,
  refreshing,
  nowMs,
  locale,
  noSupportGroups,
}: {
  items: Item[];
  filters: string;
  desk: Desk;
  loading: boolean;
  refreshing: boolean;
  nowMs: number;
  locale: string;
  noSupportGroups: boolean;
}) {
  const { t } = desk;
  const data = useMemo(() => items.filter((row): row is Row => !!row.ticketId), [items]);
  const filtered = [...new URLSearchParams(filters).keys()].some(
    (key) => !["assigneeRealm", "oldestFirst"].includes(key),
  );

  const columns = useMemo<TableProps<Row>["columns"]>(
    () => [
      {
        id: "ticket",
        header: t("ticketColumn"),
        cell: ({ row }) => {
          const item = row.original;
          const title = ticketTitle(item, desk);
          const displayCode = item.code?.trim();
          const teamName = groupLabel(item, locale);
          return (
            <div className="flex min-w-56 max-w-md flex-col items-start gap-1 py-1">
              <TicketLink id={item.ticketId} filters={filters} label={title} />
              <div className="flex flex-wrap items-center gap-x-1.5 gap-y-1 text-caption text-text-muted">
                {displayCode && (
                  <>
                    <span className="text-text-secondary tabular-nums">{displayCode}</span>
                    <span aria-hidden>·</span>
                  </>
                )}
                <span>{categoryLabel(item.category, desk)}</span>
                {teamName && (
                  <>
                    <span aria-hidden>·</span>
                    <span className="text-text-secondary">{teamName}</span>
                  </>
                )}
                {item.sourceLabel && (
                  <>
                    <span aria-hidden>·</span>
                    <span
                      title={item.sourceLabel}
                      className={cn(
                        "max-w-44 truncate text-text-secondary",
                        item.sourceKind === "ORDER" && "tabular-nums",
                      )}
                    >
                      {item.sourceLabel}
                    </span>
                  </>
                )}
                {item.channel && (
                  <Badge className="px-2 py-0">{channelLabel(item.channel, desk)}</Badge>
                )}
              </div>
            </div>
          );
        },
      },
      {
        id: "sender",
        header: t("sender"),
        cell: ({ row }) => <SenderCell row={row.original} desk={desk} />,
      },
      {
        id: "state",
        header: t("state"),
        cell: ({ row }) => <StateBadge state={row.original.state} t={t} />,
      },
      {
        id: "assignee",
        header: t("assigneeColumn"),
        cell: ({ row }) => <AssigneeCell row={row.original} t={t} />,
      },
      {
        id: "activity",
        header: t("activityColumn"),
        cell: ({ row }) => (
          <ActivityCell row={row.original} nowMs={nowMs} locale={locale} t={t} />
        ),
      },
    ],
    [filters, desk, t, nowMs, locale],
  );

  return (
    <Table
      columns={columns}
      data={data}
      loading={loading}
      loadingRows={8}
      refreshing={refreshing}
      getRowId={(row) => row.ticketId}
      rowHref={(row) => ticketHref(row.ticketId, filters)}
      stickyColumns={{ start: true }}
      aria-label={t("queue")}
      empty={
        <EmptyState
          headingLevel={2}
          icon={<Inbox />}
          title={noSupportGroups ? t("emptyNoScopeTitle") : t("empty")}
          description={
            noSupportGroups
              ? t("emptyNoScopeDescription")
              : t(filtered ? "emptyFiltered" : "emptyQueue")
          }
        />
      }
      cards={{
        render: (row) => {
          const title = ticketTitle(row, desk);
          const teamName = groupLabel(row, locale);
          const subtitle = [row.code?.trim(), categoryLabel(row.category, desk), row.sourceLabel]
            .filter(Boolean)
            .join(" · ");
          const deadlineStatus = classifyResponseDeadline(row.responseDueAt, row.state, nowMs);
          const latestAt = row.lastActivityAt ?? row.receivedAt;
          const latestRelative = latestAt
            ? formatRelativeTime(latestAt, nowMs, locale, t("justNow"))
            : null;
          const receivedShort = row.receivedAt ? formatShortVietnamDateTime(row.receivedAt) : null;
          const dueShort = row.responseDueAt ? formatShortVietnamDateTime(row.responseDueAt) : null;
          return (
            <ListCard
              title={<TicketLink id={row.ticketId} filters={filters} label={title} card />}
              caption={subtitle || undefined}
              status={
                <>
                  <StateBadge state={row.state} t={t} />
                  {deadlineStatus === "overdue" && (
                    <StatusChip tone="danger">{t("deadlineOverdue")}</StatusChip>
                  )}
                  {deadlineStatus === "soon" && (
                    <StatusChip tone="warning">{t("deadlineDueSoon")}</StatusChip>
                  )}
                </>
              }
              tags={
                row.channel ? (
                  <ListCardTag>{channelLabel(row.channel, desk)}</ListCardTag>
                ) : undefined
              }
              meta={[
                teamName ? { label: t("teamLabel"), value: teamName } : false,
                { label: t("sender"), value: senderMetaText(row, desk) },
                { label: t("assigneeColumn"), value: assigneeMetaText(row, t) },
                latestRelative ? { label: t("lastActivityLabel"), value: latestRelative } : false,
                receivedShort ? { label: t("received"), value: receivedShort } : false,
                deadlineStatus === "scheduled" && dueShort
                  ? { label: t("responseDue"), value: dueShort }
                  : false,
              ]}
            />
          );
        },
      }}
    />
  );
}

function QueueFilters({
  params,
  desk,
  onPatch,
}: {
  params: URLSearchParams;
  desk: Desk;
  onPatch: (patch: Record<string, string | null>) => void;
}) {
  const { t } = desk;
  const advancedId = useId();
  const urlSearch = params.get("q") ?? params.get("code") ?? "";
  const urlCategory = params.get("category") ?? "";
  const urlUnassigned = params.get("unassigned") === "1";
  const urlFrom = params.get("from") ?? "";
  const urlUntil = params.get("until") ?? "";
  const urlOldest = params.get("oldestFirst") === "1";
  const hasScopedAccount = Boolean(params.get("accountId"));

  const advancedCount = ADVANCED_FILTER_KEYS.filter((k) => Boolean(params.get(k))).length;
  const [expanded, setExpanded] = useState(() => advancedCount > 0);

  const [searchDraft, setSearchDraft] = useState(urlSearch);
  const [syncedSearch, setSyncedSearch] = useState(urlSearch);
  if (syncedSearch !== urlSearch) {
    setSyncedSearch(urlSearch);
    setSearchDraft(urlSearch);
  }

  useEffect(() => {
    const trimmed = searchDraft.trim();
    if (trimmed === urlSearch) return;
    if (trimmed === "") {
      onPatch({ q: null, code: null });
      return;
    }
    const timer = window.setTimeout(() => {
      onPatch({ q: trimmed, code: null });
    }, SEARCH_DEBOUNCE_MS);
    return () => window.clearTimeout(timer);
  }, [searchDraft, urlSearch, onPatch]);

  const hasAnyFilter = Array.from(params.keys()).some((k) => k !== "assigneeRealm");

  const categoryOptions = useMemo(
    () => [
      { value: ALL_VALUE, label: t("all") },
      ...categories.map((v) => ({ value: v, label: categoryLabel(v, desk) })),
    ],
    [desk, t],
  );

  return (
    <form
      role="search"
      aria-label={t("queue")}
      className="space-y-3"
      onSubmit={(e) => {
        e.preventDefault();
        const trimmedQ = searchDraft.trim();
        onPatch({
          q: trimmedQ || null,
          code: null,
        });
      }}
    >
      <div className="flex flex-wrap items-end gap-3">
        <FormField label={t("searchLabel")} className={FILTER_SEARCH}>
          {(field) => (
            <Input
              {...field}
              type="search"
              name="q"
              maxLength={120}
              leadingIcon={<Search />}
              placeholder={t("searchPlaceholder")}
              value={searchDraft}
              onChange={(e) => setSearchDraft(e.target.value)}
              autoComplete="off"
              autoCorrect="off"
              spellCheck={false}
            />
          )}
        </FormField>

        <FormField label={t("category")} className="w-full min-w-0 @sm:w-44">
          {(field) => (
            <Select
              {...field}
              value={urlCategory || ALL_VALUE}
              options={categoryOptions}
              onValueChange={(v) => onPatch({ category: v === ALL_VALUE ? null : v })}
            />
          )}
        </FormField>

        <label className="inline-flex min-h-10 cursor-pointer items-center gap-2 text-label whitespace-nowrap text-text">
          <Checkbox
            name="unassigned"
            checked={urlUnassigned}
            onCheckedChange={(checked) =>
              onPatch({
                unassigned: checked === true ? "1" : null,
                ...(checked === true ? { assigneeId: null, assigneeRealm: null } : {}),
              })
            }
          />
          {t("unassigned")}
        </label>

        <div className="flex max-w-full flex-wrap items-center gap-2">
          <Button
            type="button"
            variant="secondary"
            aria-expanded={expanded}
            aria-controls={advancedId}
            onClick={() => setExpanded((open) => !open)}
          >
            <SlidersHorizontal aria-hidden className="size-4" />
            <span>{t("moreFilters")}</span>
            {advancedCount > 0 && (
              <span className="rounded-full bg-primary-fill px-1.5 text-caption font-semibold text-on-primary tabular-nums">
                <span aria-hidden>{advancedCount}</span>
                <span className="sr-only">{t("moreFiltersCount", { count: advancedCount })}</span>
              </span>
            )}
            <CollapsibleChevron open={expanded} className="size-4" />
          </Button>
          {hasAnyFilter && (
            <Button asChild variant="secondary">
              <Link href="/support">
                <RotateCcw aria-hidden className="size-4" />
                {t("clearFilters")}
              </Link>
            </Button>
          )}
        </div>
      </div>

      {hasScopedAccount && (
        <div className="flex flex-wrap items-center gap-2 text-caption text-text-secondary">
          <Badge>{t("filteredByStudent")}</Badge>
          <Button
            type="button"
            variant="link"
            size="sm"
            onClick={() => onPatch({ accountId: null })}
          >
            {t("clearStudentFilter")}
          </Button>
        </div>
      )}

      <ExpandablePanel id={advancedId} open={expanded}>
        <div className={FILTER_FORM + " border-t border-border pt-3"}>
          <FormField label={t("from")} className={cn(FILTER_SELECT, "@3xl:min-w-40")}>
            {(field) => (
              <DateField
                {...field}
                name="from"
                value={urlFrom}
                max={urlUntil || undefined}
                onChange={(next) => onPatch({ from: next || null })}
              />
            )}
          </FormField>

          <FormField label={t("until")} className={cn(FILTER_SELECT, "@3xl:min-w-40")}>
            {(field) => (
              <DateField
                {...field}
                name="until"
                value={urlUntil}
                min={urlFrom || undefined}
                onChange={(next) => onPatch({ until: next || null })}
              />
            )}
          </FormField>

          <div className={FILTER_TOGGLES}>
            <label className="inline-flex min-h-10 cursor-pointer items-center gap-2 text-label text-text">
              <Checkbox
                name="oldestFirst"
                checked={urlOldest}
                onCheckedChange={(checked) =>
                  onPatch({ oldestFirst: checked === true ? "1" : null })
                }
              />
              {t("oldest")}
            </label>
          </div>
        </div>
      </ExpandablePanel>
    </form>
  );
}

function parseSupportQueueSearch(search: string): string {
  return cleanFilter(new URLSearchParams(search)).toString();
}

function serializeSupportQueueSearch(filters: string): string {
  return cleanFilter(new URLSearchParams(filters)).toString();
}

export function Queue() {
  const desk = useDesk();
  const { t, client, user } = desk;
  const locale = useLocale();
  const { state: filters, replace: replaceFilters } = useListUrlState<string>({
    listPath: "/support",
    parse: parseSupportQueueSearch,
    serialize: serializeSupportQueueSearch,
  });
  const params = useMemo(() => new URLSearchParams(filters), [filters]);
  const filtersRef = useRef(filters);
  useEffect(() => {
    filtersRef.current = filters;
  }, [filters]);

  const [nowMs, setNowMs] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), RELATIVE_TICK_MS);
    return () => window.clearInterval(timer);
  }, []);

  const currentCursor = params.get("cursor");
  const filtersWithoutCursor = useMemo(() => {
    const nextParams = new URLSearchParams(filters);
    nextParams.delete("cursor");
    return cleanFilter(nextParams).toString();
  }, [filters]);
  const [cursorRecoveryTarget, setCursorRecoveryTarget] = useState<string | null>(null);
  const attemptedCursorRef = useRef<string | null>(null);

  const queryKey = useMemo(
    () => ["desk-queue", user?.realm, user?.id, filters] as const,
    [user?.realm, user?.id, filters],
  );
  const source = useMemo(
    () => REALTIME_SOURCES.deskQueue.source(filtersWithoutCursor),
    [filtersWithoutCursor],
  );
  const query = useGatedQuery({
    ...scopeOptions,
    source,
    spec: REALTIME_SOURCES.deskQueue,
    queryKey,
    enabled: !!user,
    placeholderData:
      cursorRecoveryTarget === filters ? undefined : keepPreviousWhileSameScope(queryKey),
    queryFn: () => searchSupportQueue(client(), queueQuery(params)),
  });

  const emptyScopeQuery = useQuery({
    queryKey: ["desk-empty-scope", user?.realm, user?.id, query.dataUpdatedAt],
    enabled: Boolean(
      user &&
        user.realm !== "MASTER" &&
        query.denied === null &&
        query.isSuccess &&
        (query.data?.total ?? 0) === 0,
    ),
    retry: false,
    gcTime: 0,
    refetchOnWindowFocus: "always",
    queryFn: async () => {
      try {
        const res = await client().GET("/api/v1/admin/operations/entries", { cache: "no-store" });
        return res.response.ok && res.data ? res.data : null;
      } catch {
        return null;
      }
    },
  });
  const hasNoSupportGroups = emptyScopeQuery.data?.desk === false;

  const shouldRecoverCursor =
    Boolean(currentCursor) && query.isError && getErrorStatus(query.error) === 400;
  if (shouldRecoverCursor && cursorRecoveryTarget !== filtersWithoutCursor) {
    setCursorRecoveryTarget(filtersWithoutCursor);
  } else if (!currentCursor && query.isSuccess && cursorRecoveryTarget === filters) {
    setCursorRecoveryTarget(null);
  }

  useEffect(() => {
    if (shouldRecoverCursor && attemptedCursorRef.current !== filters) {
      attemptedCursorRef.current = filters;
      filtersRef.current = filtersWithoutCursor;
      replaceFilters(filtersWithoutCursor);
    } else if (!currentCursor && query.isSuccess) {
      attemptedCursorRef.current = null;
    }
  }, [currentCursor, filters, filtersWithoutCursor, query.isSuccess, replaceFilters, shouldRecoverCursor]);

  const patchFilters = useCallback(
    (patch: Record<string, string | null>) => {
      const next = new URLSearchParams(filtersRef.current);
      next.delete("cursor");
      for (const [key, value] of Object.entries(patch)) {
        if (value) next.set(key, value);
        else next.delete(key);
      }
      const cleaned = cleanFilter(next).toString();
      setCursorRecoveryTarget(null);
      attemptedCursorRef.current = null;
      filtersRef.current = cleaned;
      replaceFilters(cleaned);
    },
    [replaceFilters],
  );

  if (!user) return <Notice desk={desk} />;

  const isDenied = query.denied !== null;
  const isCursorFailed =
    !isDenied && cursorRecoveryTarget === filters && !currentCursor && query.isError;
  const isCursorDropping = Boolean(
    currentCursor && query.isError && getErrorStatus(query.error) === 400,
  );
  const items = isCursorFailed || isDenied || isCursorDropping ? undefined : query.data?.items;
  const stateCounts =
    isCursorFailed || isDenied || isCursorDropping ? undefined : query.data?.stateCounts;
  const isInitialLoading = query.isPending && !items;
  const isRefreshing = query.isPlaceholderData && !isCursorFailed && !isDenied && !isCursorDropping;
  const next = new URLSearchParams(filters);
  if (query.data?.nextCursor) next.set("cursor", query.data.nextCursor);
  const state = states.find((v) => v === params.get("state")) ?? null;

  const statusOptions = [
    { value: null, label: t("all"), count: stateCounts?.all },
    { value: "NEW" as const, label: t("NEW"), count: stateCounts?.newTickets },
    { value: "IN_PROGRESS" as const, label: t("IN_PROGRESS"), count: stateCounts?.inProgress },
    { value: "RESOLVED" as const, label: t("RESOLVED"), count: stateCounts?.resolved },
  ];

  return (
    <section className="flex w-full min-w-0 flex-col gap-5 break-words">
      <PageHeader title={t("queue")} description={t("queueDescription")} />
      <SupportNavTabs active="tickets" />
      <Card padding="md" className="@container space-y-3">
        <StatusFilterTabs
          legend={t("state")}
          value={state}
          options={statusOptions}
          onChange={(v) => patchFilters({ state: v ?? null })}
        />
        <QueueFilters params={params} desk={desk} onPatch={patchFilters} />
      </Card>
      {isCursorFailed ? (
        <DeskCursorErrorCard
          onReloadFirst={() => void query.refetch()}
          onClearFilters={() => {
            setCursorRecoveryTarget(null);
            attemptedCursorRef.current = null;
            filtersRef.current = "";
            replaceFilters("");
          }}
        />
      ) : isDenied ? (
        <DeskListDeniedCard
          title={t("inlineQueueDeniedTitle")}
          description={t("inlineQueueDeniedDesc")}
          reload={() => void query.refetch()}
        />
      ) : !items && query.isError ? (
        <Notice desk={desk} error={query.error} reload={() => void query.refetch()} />
      ) : (
        <>
          {query.isError && (
            <Notice desk={desk} error={query.error} reload={() => void query.refetch()} />
          )}
          <Card role="region" aria-label={t("resultsTitle")} padding="none" className="overflow-hidden">
            <div
              role="status"
              className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3"
            >
              <p className="text-body font-medium text-text tabular-nums">
                {query.data?.total == null
                  ? t("resultsTitle")
                  : t("resultCount", { count: query.data.total })}
              </p>
              <p className="text-caption text-text-muted">
                {t(params.get("oldestFirst") === "1" ? "oldest" : "latest")}
              </p>
            </div>
            <QueueRows
              items={items ?? []}
              filters={filters}
              desk={desk}
              loading={isInitialLoading}
              refreshing={isRefreshing}
              nowMs={nowMs}
              locale={locale}
              noSupportGroups={hasNoSupportGroups}
            />
            {query.data?.nextCursor && (
              <div className="flex justify-end border-t border-border px-4 py-3">
                <Button asChild variant="secondary">
                  <Link href={listHref(next.toString())}>
                    {t("next")}
                    <ArrowRight aria-hidden className="size-4" />
                  </Link>
                </Button>
              </div>
            )}
          </Card>
        </>
      )}
    </section>
  );
}
