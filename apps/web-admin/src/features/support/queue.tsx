"use client";
import { useQuery } from "@tanstack/react-query";
import { searchSupportQueue } from "@thi360/api-client";
import {
  Badge,
  Button,
  Card,
  Checkbox,
  EmptyState,
  ExpandablePanel,
  ListCard,
  PageHeader,
  StatusChip,
  Table,
  type TableProps,
} from "@thi360/ui";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { FilterInput, QuerySelect, formQuery } from "@/components/list-filter/filter-fields";
import { FILTER_FORM, FILTER_TOGGLES } from "@/features/users/components/list-filters";
import { useRouter, useSearchParams } from "next/navigation";
import { ArrowRight, Inbox, SlidersHorizontal } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import { EventTime } from "@/features/audit/event-time";
import { categories, cleanFilter, listHref, queueQuery, states } from "./filters";
import {
  categoryLabel,
  channelLabel,
  denied,
  Notice,
  scopeOptions,
  useDesk,
  type Desk,
} from "./shared";

type Item = NonNullable<Awaited<ReturnType<typeof searchSupportQueue>>["items"]>[number];
type Row = Item & { ticketId: string };

function ticketHref(id: string, filters: string) {
  return "/support/" + encodeURIComponent(id) + (filters ? "?" + filters : "");
}

function TicketLink({ id, filters }: { id: string; filters: string }) {
  const ref = useRef<HTMLAnchorElement>(null);
  useEffect(() => {
    if (location.hash === "#ticket-" + id && document.activeElement === document.body) {
      ref.current?.focus();
    }
  }, [id]);
  return (
    <Link
      ref={ref}
      className="wrap-anywhere rounded-sm text-caption text-text-muted hover:underline focus-visible:outline-primary-text"
      id={"ticket-" + id}
      href={ticketHref(id, filters)}
    >
      {id}
    </Link>
  );
}

function who(row: Row, t: Desk["t"]) {
  return row.assignee ? t(row.assignee.realm) + " · " + row.assignee.id : t("unassigned");
}

function owner(row: Row, desk: Desk) {
  if (row.accountId) return row.accountId;
  if (row.channel === "SYSTEM" || row.category === "QUESTION") {
    return desk.tQuestion("noOwner");
  }
  return desk.t("unknown");
}

function status(row: Row, t: Desk["t"]) {
  return row.state ? (
    <StatusChip
      tone={row.state === "RESOLVED" ? "success" : row.state === "IN_PROGRESS" ? "info" : "neutral"}
    >
      {t(row.state)}
    </StatusChip>
  ) : (
    t("unknown")
  );
}

function received(row: Row, t: Desk["t"]) {
  return row.receivedAt ? <EventTime value={row.receivedAt} /> : t("unknown");
}

function QueueRows({ items, filters, desk }: { items: Item[]; filters: string; desk: Desk }) {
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
        cell: ({ row }) => (
          <div className="flex flex-col items-start py-1">
            <div className="font-semibold text-primary-text">
              <span className="sr-only">{t("category")}: </span>
              {categoryLabel(row.original.category, desk)}
            </div>
            <div className="flex flex-wrap items-center gap-1.5">
              <TicketLink id={row.original.ticketId} filters={filters} />
              {row.original.channel && <Badge>{channelLabel(row.original.channel, desk)}</Badge>}
            </div>
          </div>
        ),
      },
      { id: "state", header: t("state"), cell: ({ row }) => status(row.original, t) },
      { id: "account", header: t("account"), accessorFn: (row: Row) => owner(row, desk) },
      { id: "assignee", header: t("assignee"), accessorFn: (row) => who(row, t) },
      { id: "received", header: t("received"), cell: ({ row }) => received(row.original, t) },
    ],
    [filters, desk, t],
  );
  return (
    <Table
      columns={columns}
      data={data}
      getRowId={(row) => row.ticketId}
      rowHref={(row) => ticketHref(row.ticketId, filters)}
      stickyColumns={{ start: true }}
      aria-label={t("queue")}
      className="[&_td]:wrap-anywhere"
      empty={
        <EmptyState
          headingLevel={2}
          icon={<Inbox />}
          title={t("empty")}
          description={t(filtered ? "emptyFiltered" : "emptyQueue")}
        />
      }
      cards={{
        render: (row) => (
          <ListCard
            title={<TicketLink id={row.ticketId} filters={filters} />}
            caption={row.category ? categoryLabel(row.category, desk) : undefined}
            status={status(row, t)}
            tags={row.channel ? <Badge>{channelLabel(row.channel, desk)}</Badge> : undefined}
            meta={[
              { label: t("account"), value: owner(row, desk) },
              { label: t("assignee"), value: who(row, t) },
              { label: t("received"), value: received(row, t) },
            ]}
          />
        ),
      }}
    />
  );
}

function QueueFilters({
  params,
  state,
  desk,
  onApply,
}: {
  params: URLSearchParams;
  state: string | null;
  desk: Desk;
  onApply: (query: URLSearchParams) => void;
}) {
  const { t } = desk;
  const [expanded, setExpanded] = useState(() =>
    ["accountId", "assigneeId", "from", "until", "oldestFirst"].some((k) =>
      Boolean(params.get(k)),
    ),
  );
  return (
    <form
      action="/support"
      className="space-y-3"
      onSubmit={(e) => {
        e.preventDefault();
        onApply(formQuery(e.currentTarget));
      }}
    >
      {state && <input type="hidden" name="state" value={state} />}
      <div className="flex flex-wrap items-end gap-3">
        <div className="min-w-0 w-full @lg:w-72">
          <FilterInput
            placeholder={t("codePlaceholder")}
            label={t("code")}
            name="code"
            search
            defaultValue={params.get("code") ?? ""}
          />
        </div>
        <div className="w-full min-w-0 @sm:w-48">
          <QuerySelect
            name="category"
            initial={params.get("category") ?? ""}
            label={t("category")}
            options={[
              { value: "", label: t("all") },
              ...categories.map((v) => ({ value: v, label: categoryLabel(v, desk) })),
            ]}
          />
        </div>
        <label className="inline-flex min-h-10 items-center gap-2 text-label">
          <Checkbox
            name="unassigned"
            value="1"
            defaultChecked={params.get("unassigned") === "1"}
          />
          {t("unassigned")}
        </label>
        <div className="flex max-w-full flex-wrap items-center gap-2">
          <Button
            type="button"
            variant="secondary"
            aria-expanded={expanded}
            aria-controls="support-filter-options"
            onClick={() => setExpanded(!expanded)}
          >
            <SlidersHorizontal aria-hidden className="size-4" />
            {t("moreFilters")}
          </Button>
          <Button type="submit">{t("apply")}</Button>
          {Array.from(params.keys()).some((k) => k !== "assigneeRealm") && (
            <Button asChild variant="link">
              <Link href="/support">{t("clearFilters")}</Link>
            </Button>
          )}
        </div>
      </div>
      <ExpandablePanel id="support-filter-options" open={expanded}>
        <div className={FILTER_FORM + " border-t border-border pt-3"}>
          {(["accountId", "assigneeId", "from", "until"] as const).map((key) => (
            <FilterInput
              key={key}
              name={key}
              label={t(key === "accountId" ? "account" : key === "assigneeId" ? "assignee" : key)}
              defaultValue={params.get(key) ?? ""}
              type={key === "from" || key === "until" ? "date" : "text"}
            />
          ))}
          <QuerySelect
            name="assigneeRealm"
            initial={params.get("assigneeRealm") ?? "APP"}
            label={t("realm")}
            options={(["APP", "MASTER"] as const).map((v) => ({ value: v, label: t(v) }))}
          />
          <div className={FILTER_TOGGLES}>
            <label className="inline-flex min-h-10 items-center gap-2 text-label">
              <Checkbox
                name="oldestFirst"
                value="1"
                defaultChecked={params.get("oldestFirst") === "1"}
              />
              {t("oldest")}
            </label>
          </div>
        </div>
      </ExpandablePanel>
    </form>
  );
}

export function Queue() {
  const desk = useDesk();
  const { t, client, user } = desk;
  const router = useRouter();
  const params = cleanFilter(new URLSearchParams(useSearchParams().toString()));
  const filters = params.toString();
  const query = useQuery({
    ...scopeOptions,
    queryKey: ["desk-queue", user?.realm, user?.id, filters],
    enabled: !!user,
    queryFn: () => searchSupportQueue(client(), queueQuery(params)),
  });
  const items = query.data?.items;
  if (!user) return <Notice desk={desk} />;
  const next = new URLSearchParams(filters);
  if (query.data?.nextCursor) next.set("cursor", query.data.nextCursor);
  const state = states.find((v) => v === params.get("state")) ?? null;
  return (
    <section className="flex w-full min-w-0 flex-col gap-5 break-words">
      <PageHeader title={t("queue")} description={t("queueDescription")} />
      <Card padding="md" className="@container space-y-3">
        <StatusFilterTabs
          legend={t("state")}
          value={state}
          options={[{ value: null, label: t("all") }, ...states.map((v) => ({ value: v, label: t(v) }))]}
          onChange={(v) => {
            const p = new URLSearchParams(filters);
            p.delete("cursor");
            if (v) p.set("state", v);
            else p.delete("state");
            router.replace(listHref(p.toString()), { scroll: false });
          }}
        />
        <QueueFilters
          key={filters}
          params={params}
          state={state}
          desk={desk}
          onApply={(q) => router.replace(listHref(q.toString()), { scroll: false })}
        />
      </Card>
      {!items || (query.isError && denied(query.error)) ? (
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
            <QueueRows items={items} filters={filters} desk={desk} />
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
