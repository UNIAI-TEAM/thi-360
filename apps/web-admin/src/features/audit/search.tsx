"use client";
import { useFormatter, useLocale, useTranslations } from "next-intl";
import { listAuditEvents } from "@thi360/api-client";
import {
  Button,
  Card,
  cn,
  CollapsibleChevron,
  DetailHeader,
  EmptyState,
  ExpandablePanel,
  focusRing,
  ListCard,
  PageHeader,
  StatusChip,
  Table,
  type TableProps,
} from "@thi360/ui";
import { History, SlidersHorizontal } from "lucide-react";
import Link from "next/link";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { FilterInput, QuerySelect, formQuery } from "@/components/list-filter/filter-fields";
import { useRouter } from "next/navigation";
import { FILTER_FORM } from "@/features/users/components/list-filters";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import {
  formatFallbackAuditCode,
  resolveAuditActionLabel,
  resolveAuditActorDisplay,
  resolveAuditTargetTypeLabel,
  resolveReadableTargetLabel,
  useAuditActionLabels,
  useAuditModuleLabels,
  useAuditTargetLabels,
} from "@/lib/audit-labels";
import { apiQuery, fields, readFilters, listParams } from "./query";
import { auditFeedOptions, Gate, Notice, recordAuditNavigation } from "./shared";
import { rememberReturnSource, rememberReturnSourceOnClick, useReturnPath } from "./return-link";
import { useGatedQuery } from "@/lib/api/gated-query";
import { getErrorStatus, isAccessDeniedStatus } from "@/lib/api/query-client";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { rememberListUrl } from "@/lib/list-return";
import { EventTime } from "./event-time";
import { parseOpsScopeAuditEvent, resolveAuditGroupName } from "./ops-scope";
import { vietnamDate } from "@/features/support/filters";
import { groupLabel } from "@/features/support/group-label";

export function Search({ search }: { search: string }) {
  return <Gate>{(scope) => <Results scope={scope} search={search} />}</Gate>;
}

type EventRow = Awaited<ReturnType<typeof listAuditEvents>>["items"][number];

function eventHref(id: string, query: string): string {
  return "/audit/events/" + encodeURIComponent(id) + "?" + query;
}

function rememberRowSelection(scope: string, rowId: string) {
  const id = "event-" + rowId;
  history.replaceState(
    { ...history.state, journalRow: { scope, id } },
    "",
    location.pathname + location.search + "#" + encodeURIComponent(id),
  );
}

function EventLink({
  row,
  query,
  scope,
  label,
  cardTitle = false,
  onNavigate,
}: {
  row: EventRow;
  query: string;
  scope: string;
  label: string;
  cardTitle?: boolean;
  onNavigate: (href: string, row: EventRow) => void;
}) {
  const ref = useRef<HTMLAnchorElement>(null);
  const id = "event-" + row.id;
  const href = eventHref(row.id, query);
  useEffect(() => {
    const selected = history.state?.journalRow;
    const target = selected?.scope === scope ? selected.id : location.hash.slice(1);
    if (target === id && (document.activeElement === document.body || document.activeElement === null)) {
      ref.current?.focus();
      ref.current?.scrollIntoView?.({ block: "nearest" });
    }
  }, [id, scope]);
  return (
    <Link
      ref={ref}
      id={id}
      className={cn(
        cardTitle
          ? "block rounded-sm text-start text-primary-text after:absolute after:inset-0 hover:underline"
          : "rounded-sm font-medium wrap-anywhere text-primary-text hover:underline",
        focusRing,
      )}
      href={href}
      onClick={(e) => {
        if (e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.altKey) {
          e.preventDefault();
          onNavigate(href, row);
        }
      }}
    >
      {cardTitle ? <span className="line-clamp-2">{label}</span> : label}
    </Link>
  );
}

function EventRows({
  items,
  query,
  scope,
  loading,
  loadingRows,
  refreshing,
}: {
  items: EventRow[];
  query: string;
  scope: string;
  loading: boolean;
  loadingRows: number;
  refreshing: boolean;
}) {
  const t = useTranslations("journal");
  const auditOpsT = useTranslations("audit.opsScope");
  const opsScopeT = useTranslations("opsScope");
  const locale = useLocale();
  const rootMessages = useTranslations();
  const router = useRouter();
  const actionLabels = useAuditActionLabels();
  const targetLabels = useAuditTargetLabels();
  const bulkChanges = useMemo(
    () =>
      rootMessages.has("opsDashboard.bulkChanges")
        ? (rootMessages.raw("opsDashboard.bulkChanges") as Record<string, string>)
        : undefined,
    [rootMessages],
  );

  const resolveRowAction = useCallback(
    (row: EventRow): { label: string; detail: string | null } => {
      const opsScope = parseOpsScopeAuditEvent(row);
      if (opsScope) {
        const label = auditOpsT(opsScope.actionKey);
        const fallbackMetric = opsScope.metricGroup
          ? opsScopeT(`metrics.${opsScope.metricGroup}.name`)
          : "";
        const detail =
          groupLabel(
            { groupNameVi: opsScope.groupNameVi, groupNameEn: opsScope.groupNameEn },
            locale,
            fallbackMetric,
          ) || null;
        return { label, detail };
      }
      return { label: resolveAuditActionLabel(row.action, actionLabels), detail: null };
    },
    [actionLabels, auditOpsT, locale, opsScopeT],
  );

  const resolveRowTarget = useCallback(
    (row: EventRow): string | null => {
      if (row.targetType?.trim().toUpperCase() === "TICKET") {
        const ticketGroup = resolveAuditGroupName(row, locale);
        if (ticketGroup) return ticketGroup;
      }
      return resolveReadableTargetLabel(row.targetType, row.targetLabel, bulkChanges);
    },
    [bulkChanges, locale],
  );

  const openEvent = useCallback(
    (href: string, row: EventRow) => {
      rememberRowSelection(scope, row.id);
      recordAuditNavigation(href);
      router.push(href);
    },
    [router, scope],
  );

  const columns = useMemo<TableProps<EventRow>["columns"]>(
    () => [
      {
        id: "occurredAt",
        header: t("occurredAt"),
        cell: ({ row }) => (
          <span className="text-text-secondary">
            <EventTime value={row.original.occurredAt} />
          </span>
        ),
      },
      {
        id: "actor",
        header: t("actor"),
        cell: ({ row }) => {
          const actor = resolveAuditActorDisplay(
            row.original.actorUsername,
            row.original.actorType,
            t(row.original.actorType),
          );
          return actor.secondary ? (
            <div className="flex min-w-32 flex-col">
              <span className="font-medium wrap-anywhere text-text">{actor.primary}</span>
              <span className="text-caption text-text-muted">{actor.secondary}</span>
            </div>
          ) : (
            <span className="whitespace-nowrap text-text-secondary">{actor.primary}</span>
          );
        },
      },
      {
        id: "action",
        header: t("action"),
        cell: ({ row }) => {
          const { label, detail } = resolveRowAction(row.original);
          return (
            <div className="min-w-36">
              <EventLink
                row={row.original}
                query={query}
                scope={scope}
                label={label}
                onNavigate={openEvent}
              />
              {detail && <span className="block text-caption text-text-muted">{detail}</span>}
            </div>
          );
        },
      },
      {
        id: "target",
        header: t("target"),
        cell: ({ row }) => {
          const typeLabel = resolveAuditTargetTypeLabel(row.original.targetType, targetLabels);
          const businessLabel = resolveRowTarget(row.original);
          if (businessLabel && typeLabel) {
            return (
              <div className="flex min-w-32 flex-col">
                <span className="font-medium wrap-anywhere text-text">{businessLabel}</span>
                <span className="text-caption text-text-muted">{typeLabel}</span>
              </div>
            );
          }
          if (businessLabel || typeLabel) {
            return (
              <span className="block min-w-28 wrap-anywhere text-text-secondary">
                {businessLabel ?? typeLabel}
              </span>
            );
          }
          return <span className="text-text-muted">—</span>;
        },
      },
      {
        id: "outcome",
        header: t("result"),
        cell: ({ row }) => (
          <StatusChip tone={row.original.outcome === "SUCCESS" ? "success" : "danger"}>
            {t(row.original.outcome)}
          </StatusChip>
        ),
      },
    ],
    [openEvent, query, resolveRowAction, resolveRowTarget, scope, t, targetLabels],
  );

  return (
    <Table
      aria-label={t("title")}
      columns={columns}
      data={items}
      getRowId={(row) => row.id}
      rowHref={(row) => eventHref(row.id, query)}
      onRowNavigate={openEvent}
      loading={loading}
      loadingRows={loadingRows}
      refreshing={refreshing}
      empty={
        <div role="status">
          <EmptyState icon={<History className="size-6" />} title={t("empty")} />
        </div>
      }
      cards={{
        render: (row) => {
          const actor = resolveAuditActorDisplay(
            row.actorUsername,
            row.actorType,
            t(row.actorType),
          );
          const actorValue = actor.secondary
            ? `${actor.primary} · ${actor.secondary}`
            : actor.primary;
          const typeLabel = resolveAuditTargetTypeLabel(row.targetType, targetLabels);
          const businessLabel = resolveRowTarget(row);
          const { label: actionLabel, detail: actionDetail } = resolveRowAction(row);
          const targetValue =
            typeLabel && businessLabel
              ? `${typeLabel}: ${businessLabel}`
              : (businessLabel ?? typeLabel);
          return (
            <ListCard
              title={
                <EventLink
                  row={row}
                  query={query}
                  scope={scope}
                  label={actionLabel}
                  cardTitle
                  onNavigate={openEvent}
                />
              }
              caption={
                actionDetail ? (
                  <>
                    <span>{actionDetail}</span>
                    <span aria-hidden> · </span>
                    <EventTime value={row.occurredAt} />
                  </>
                ) : (
                  <EventTime value={row.occurredAt} />
                )
              }
              status={
                <StatusChip tone={row.outcome === "SUCCESS" ? "success" : "danger"}>
                  {t(row.outcome)}
                </StatusChip>
              }
              meta={[
                { label: t("actor"), value: actorValue },
                targetValue ? { label: t("target"), value: targetValue } : false,
              ]}
            />
          );
        },
      }}
    />
  );
}

function buildAuditFilterOptions(
  labels: ReadonlyMap<string, string>,
  allLabel: string,
  locale: string,
  currentValue: string,
  excludeKeys?: ReadonlySet<string>,
): { value: string; label: string; textValue: string }[] {
  const seen = new Map<string, string>();
  for (const [code, label] of labels) {
    if (excludeKeys?.has(code)) continue;
    seen.set(code, label);
  }
  const trimmed = currentValue.trim();
  if (trimmed) {
    const exact =
      seen.has(trimmed) ||
      Array.from(seen.keys()).some((k) => k.toLowerCase() === trimmed.toLowerCase());
    if (!exact) {
      seen.set(trimmed, formatFallbackAuditCode(trimmed));
    }
  }
  const sorted = Array.from(seen.entries())
    .sort(([, a], [, b]) => a.localeCompare(b, locale))
    .map(([value, label]) => ({ value, label, textValue: `${label} ${value}` }));
  return [{ value: "", label: allLabel, textValue: allLabel }, ...sorted];
}

function resolveCanonicalKey(labels: ReadonlyMap<string, string>, raw: string | null): string {
  const trimmed = raw?.trim() ?? "";
  if (!trimmed) return "";
  if (labels.has(trimmed)) return trimmed;
  for (const key of labels.keys()) {
    if (key.toLowerCase() === trimmed.toLowerCase()) return key;
  }
  return trimmed;
}

const EXCLUDED_MODULE_ALIASES: ReadonlySet<string> = new Set(["questionbank"]);

function canonicalAuditFilterResource(search: string): string {
  const parsed = readFilters(new URLSearchParams(search));
  if (parsed) {
    const next = listParams({ ...parsed, page: 0 });
    next.delete("page");
    next.sort();
    return next.toString();
  }
  const next = new URLSearchParams(search);
  next.delete("page");
  next.delete("returnTo");
  next.sort();
  return next.toString();
}

function Results({ scope, search }: { scope: string; search: string }) {
  const t = useTranslations("journal"),
    locale = useLocale(),
    format = useFormatter(),
    params = new URLSearchParams(search),
    q = readFilters(params);
  const actionLabels = useAuditActionLabels();
  const moduleLabels = useAuditModuleLabels();
  const targetLabels = useAuditTargetLabels();
  const actionInitial = resolveCanonicalKey(actionLabels, params.get("action"));
  const moduleInitial = resolveCanonicalKey(moduleLabels, params.get("module"));
  const targetTypeInitial = resolveCanonicalKey(targetLabels, params.get("targetType"));
  const actionOptions = buildAuditFilterOptions(actionLabels, t("all"), locale, actionInitial);
  const moduleOptions = buildAuditFilterOptions(
    moduleLabels,
    t("all"),
    locale,
    moduleInitial,
    EXCLUDED_MODULE_ALIASES,
  );
  const targetTypeOptions = buildAuditFilterOptions(
    targetLabels,
    t("all"),
    locale,
    targetTypeInitial,
  );
  const router = useRouter();
  const source = useReturnPath(params.get("returnTo"), scope);
  useEffect(() => {
    const clean = listParams(q ?? {}).toString();
    rememberListUrl("/audit", clean ? `/audit?${clean}` : "/audit");
  }, [search]); // eslint-disable-line react-hooks/exhaustive-deps
  const filterResource = canonicalAuditFilterResource(search);
  const listSource = useMemo(
    () => REALTIME_SOURCES.auditList.source(filterResource),
    [filterResource],
  );
  const result = useGatedQuery({
    source: listSource,
    spec: REALTIME_SOURCES.auditList,
    queryKey: ["journal", scope, "list", q],
    enabled: !!q,
    queryFn: () => listAuditEvents(createBrowserApiClient(), apiQuery(q!)),
    ...auditFeedOptions,
  });
  const pageHref = (page: number) => {
    const next = listParams({ ...q, page });
    if (source) next.set("returnTo", source);
    return "/audit?" + next;
  };
  const outcome = q?.outcome ?? null;
  const otherFields = fields.filter((k) => k !== "targetId" && k !== "action");
  const [moreOpen, setMoreOpen] = useState(() => otherFields.some((k) => Boolean(params.get(k))));
  const reset = source ? "/audit?" + new URLSearchParams({ returnTo: source }) : "/audit";
  if (result.denied || (result.isError && isAccessDeniedStatus(getErrorStatus(result.error))))
    return <Notice error={result.denied ?? result.error} retry={() => void result.refetch()} />;

  const items = result.data?.items ?? [];
  const totalItems = result.data?.totalItems ?? 0;
  const hasPrev = Boolean(result.data && result.data.page > 0);
  const hasNext = Boolean(
    result.data && (result.data.page + 1) * result.data.size < result.data.totalItems,
  );
  const pageStart = result.data ? result.data.page * result.data.size : 0;
  const fromItem = totalItems === 0 ? 0 : Math.min(pageStart + 1, totalItems);
  const toItem = result.data
    ? Math.min(pageStart + (items.length || result.data.size), totalItems)
    : 0;

  return (
    <div className="flex min-w-0 flex-col gap-5">
      {source ? (
        <DetailHeader
          title={t("title")}
          back={{ href: source, label: t("back") }}
          linkComponent={Link}
        />
      ) : (
        <PageHeader title={t("title")} />
      )}
      <Card padding="md" className="@container space-y-3">
        <StatusFilterTabs
          legend={t("outcome")}
          value={outcome}
          options={[
            { value: null, label: t("all") },
            { value: "SUCCESS", label: t("SUCCESS") },
            { value: "FAILURE", label: t("FAILURE") },
          ]}
          onChange={(value) => {
            const next = new URLSearchParams(params);
            next.delete("page");
            next.delete("returnTo");
            if (source) {
              next.set("returnTo", source);
              rememberReturnSource(source, scope);
            }
            if (value) next.set("outcome", value);
            else next.delete("outcome");
            router.push("/audit?" + next, { scroll: false });
          }}
        />
        <form
          key={search}
          action="/audit"
          className="space-y-3"
          onSubmit={(event) => {
            event.preventDefault();
            if (source) rememberReturnSource(source, scope);
            router.push("/audit?" + formQuery(event.currentTarget), { scroll: false });
          }}
        >
          {source && <input type="hidden" name="returnTo" value={source} />}
          {outcome && <input type="hidden" name="outcome" value={outcome} />}
          <div className={FILTER_FORM}>
            <FilterInput
              search
              name="targetId"
              label={t("targetId")}
              defaultValue={params.get("targetId") ?? ""}
            />
            <QuerySelect
              name="action"
              label={t("action")}
              initial={actionInitial}
              options={actionOptions}
              searchable
            />
            <QuerySelect
              name="actorType"
              label={t("actorType")}
              initial={q?.actorType ?? ""}
              options={[
                { value: "", label: t("all") },
                ...(["USER", "PLATFORM", "SYSTEM"] as const).map((value) => ({
                  value,
                  label: t(value),
                })),
              ]}
            />
            <div className="col-span-full flex flex-wrap items-center gap-2">
              <Button type="submit">{t("find")}</Button>
              <Button
                type="button"
                variant="secondary"
                aria-expanded={moreOpen}
                aria-controls="audit-filter-options"
                onClick={() => setMoreOpen((open) => !open)}
              >
                <SlidersHorizontal aria-hidden="true" />
                {t("moreFilters")}
                <CollapsibleChevron open={moreOpen} />
              </Button>
              <Button asChild variant="secondary">
                <Link
                  href={reset}
                  scroll={false}
                  onClick={(e) => {
                    if (source) rememberReturnSourceOnClick(e, source, scope);
                  }}
                >
                  {t("clearFilters")}
                </Link>
              </Button>
            </div>
          </div>
          <ExpandablePanel id="audit-filter-options" open={moreOpen} className="border-t border-border pt-3">
            <div className={FILTER_FORM}>
              {otherFields.map((k) => {
                if (k === "module") {
                  return (
                    <QuerySelect
                      key={k}
                      name={k}
                      label={t(k)}
                      initial={moduleInitial}
                      options={moduleOptions}
                      searchable
                    />
                  );
                }
                if (k === "targetType") {
                  return (
                    <QuerySelect
                      key={k}
                      name={k}
                      label={t(k)}
                      initial={targetTypeInitial}
                      options={targetTypeOptions}
                      searchable
                    />
                  );
                }
                const day = k === "from" || k === "to";
                return (
                  <FilterInput
                    key={k}
                    name={k}
                    label={t(k)}
                    type={day ? "date" : "text"}
                    defaultValue={day ? vietnamDate(params.get(k) ?? "") : (params.get(k) ?? "")}
                  />
                );
              })}
            </div>
          </ExpandablePanel>
        </form>
      </Card>
      {!q ? (
        <p role="alert">{t("bad")}</p>
      ) : result.isError ? (
        <Notice error={result.error} retry={() => void result.refetch()} />
      ) : (
        <Card padding="none" className="overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3 text-body">
            <p
              role={result.isPending ? "status" : undefined}
              className="font-medium text-text tabular-nums"
            >
              {result.isPending
                ? t("loading")
                : `${t("total")}: ${format.number(totalItems)}`}
            </p>
          </div>
          <EventRows
            items={items}
            query={listParams(q).toString()}
            scope={scope}
            loading={result.isPending}
            loadingRows={q.size ?? 20}
            refreshing={result.isFetching && !result.isPending}
          />
          {result.data && (hasPrev || hasNext) && (
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border px-4 py-3 text-caption text-text-muted tabular-nums">
              <span>
                {t("paginationRange", {
                  from: format.number(fromItem),
                  to: format.number(toItem),
                  total: format.number(totalItems),
                })}
              </span>
              <nav aria-label={t("title")} className="flex items-center gap-2">
                {hasPrev && (
                  <Button asChild variant="secondary" size="sm">
                    <Link
                      href={pageHref(result.data.page - 1)}
                      scroll={false}
                      onClick={(e) => {
                        if (source) rememberReturnSourceOnClick(e, source, scope);
                      }}
                    >
                      {t("prev")}
                    </Link>
                  </Button>
                )}
                {hasNext && (
                  <Button asChild variant="secondary" size="sm">
                    <Link
                      href={pageHref(result.data.page + 1)}
                      scroll={false}
                      onClick={(e) => {
                        if (source) rememberReturnSourceOnClick(e, source, scope);
                      }}
                    >
                      {t("next")}
                    </Link>
                  </Button>
                )}
              </nav>
            </div>
          )}
        </Card>
      )}
    </div>
  );
}
