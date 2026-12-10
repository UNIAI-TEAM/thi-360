"use client";

import { useInfiniteQuery } from "@tanstack/react-query";
import {
  Button,
  CardList,
  CardListItem,
  EmptyState,
  NavTab,
  NavTabs,
  PageHeader,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
  notify,
  type StatusTone,
} from "@thi360/ui";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import { Check, Clock, Copy, FileCheck2, LifeBuoy, Plus, SearchX, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { StudentStateFilter } from "@/components/student-state-filter";
import { useRecordListReturn } from "@/lib/list-return";
import { coarseTextHitArea } from "@/lib/styles";
import { supportError, type SupportApi } from "./submission";

type Ticket = Awaited<ReturnType<SupportApi["getMySupportTicket"]>>;
type ReceiptRow = Pick<Ticket, "ticketId" | "receivedAt" | "code">;
type TicketState = Ticket["state"];

const TICKET_STATES: readonly TicketState[] = ["NEW", "IN_PROGRESS", "RESOLVED"];

const TICKET_STATE_TONE: Record<TicketState, StatusTone> = {
  NEW: "neutral",
  IN_PROGRESS: "info",
  RESOLVED: "success",
};

const SUPPORT_DATE_TIME = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
  timeZone: APP_TIME_ZONE,
});

function formatSupportDateTime(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const parts = Object.fromEntries(
    SUPPORT_DATE_TIME.formatToParts(date).map((part) => [part.type, part.value]),
  );
  return `${parts.hour}:${parts.minute} ${parts.day}/${parts.month}/${parts.year}`;
}

function displayTicketCode(code: string | undefined, ticketId: string): string {
  const trimmed = code?.trim();
  return trimmed ? trimmed : ticketId.slice(0, 8);
}

function hasDistinctLatestActivity(
  receivedAt: string,
  latestVisibleAt?: string,
): latestVisibleAt is string {
  if (!latestVisibleAt || latestVisibleAt === receivedAt) return false;
  const receivedMs = Date.parse(receivedAt);
  const latestMs = Date.parse(latestVisibleAt);
  if (!Number.isNaN(receivedMs) && !Number.isNaN(latestMs) && receivedMs === latestMs) {
    return false;
  }
  return formatSupportDateTime(latestVisibleAt) !== formatSupportDateTime(receivedAt);
}

function SupportTime({ value }: { value: string }) {
  return (
    <time dateTime={value} className="tabular-nums">
      {formatSupportDateTime(value)}
    </time>
  );
}

function SupportListSkeleton({ label }: { label: string }) {
  return (
    <div
      role="status"
      aria-busy="true"
      aria-label={label}
      className="rounded-xl border border-border bg-surface"
    >
      <ul role="list" className="divide-y divide-border">
        {[0, 1, 2].map((index) => (
          <li key={index} className="flex flex-col gap-2.5 px-4 py-4">
            <div className="flex items-center justify-between gap-3">
              <Skeleton className="h-5 w-3/5 max-w-sm" />
              <Skeleton className="h-6 w-20 rounded-full" />
            </div>
            <Skeleton className="h-4 w-4/5 max-w-md" />
          </li>
        ))}
      </ul>
    </div>
  );
}

export function SupportList({
  owner,
  api,
  intake,
}: {
  owner: string;
  api: SupportApi;
  intake: boolean;
}) {
  const t = useTranslations("supportFlow");
  const params = useSearchParams();
  const router = useRouter();
  const receipts = params.get("view") === "receipts";
  const selected = receipts ? null : params.get("state");
  const state: TicketState | undefined =
    selected === "NEW" || selected === "IN_PROGRESS" || selected === "RESOLVED"
      ? selected
      : undefined;

  const query = useInfiniteQuery({
    queryKey: ["support", owner, receipts ? "receipts" : "tickets", state],
    queryFn: async ({ pageParam }) => {
      const q = { cursor: pageParam };
      if (!receipts) return api.listMySupportTickets(state ? { ...q, state } : q);
      const page = await api.listMySupportReceipts(q);
      return {
        ...page,
        items: page.items.flatMap((r) =>
          r.result === "RECORDED" && r.ticketId && r.receivedAt
            ? [{ ticketId: r.ticketId, receivedAt: r.receivedAt, ...(r.code ? { code: r.code } : {}) }]
            : [],
        ),
      };
    },
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p) => p.nextCursor ?? undefined,
    retry: false,
  });

  const rows = query.data?.pages.flatMap<Ticket | ReceiptRow>((p) => p.items);
  const here = "/account/support" + (params.size ? "?" + params.toString() : "");
  useRecordListReturn("/account/support", here);
  const { isSuccess, isFetching, hasNextPage, fetchNextPage } = query;

  const [copiedId, setCopiedId] = useState<string | null>(null);
  const copyTimerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (copyTimerRef.current !== null) {
        window.clearTimeout(copyTimerRef.current);
      }
    };
  }, []);

  const handleCopyCode = useCallback(
    async (ticketId: string) => {
      if (typeof navigator === "undefined" || !navigator.clipboard?.writeText) {
        notify.error(t("copyFailed"));
        return;
      }
      try {
        await navigator.clipboard.writeText(ticketId);
        setCopiedId(ticketId);
        notify.success(t("copiedCode"));
        if (copyTimerRef.current !== null) {
          window.clearTimeout(copyTimerRef.current);
        }
        copyTimerRef.current = window.setTimeout(() => {
          setCopiedId((current) => (current === ticketId ? null : current));
          copyTimerRef.current = null;
        }, 1500);
      } catch {
        notify.error(t("copyFailed"));
      }
    },
    [t],
  );

  useEffect(() => {
    const target = window.location.hash.slice(1);
    if (!/^request-[a-f0-9-]{36}$/i.test(target) || !isSuccess || isFetching) return;
    const link = document.getElementById(target)?.querySelector("a");
    if (link) {
      link.focus({ preventScroll: true });
      link.scrollIntoView({ block: "nearest" });
    } else if (hasNextPage) {
      void fetchNextPage();
    }
  }, [isSuccess, isFetching, hasNextPage, fetchNextPage, rows?.length]);

  const ticketRows = !receipts && rows ? (rows as Ticket[]) : undefined;
  const allLoaded = Boolean(ticketRows && query.isSuccess && !query.hasNextPage);
  const filterOptions: ReadonlyArray<{ value: "" | TicketState; label: string; count?: number }> = [
    {
      value: "",
      label: t("all"),
      count: allLoaded && !state && ticketRows!.length > 0 ? ticketRows!.length : undefined,
    },
    ...TICKET_STATES.map((value) => ({
      value,
      label: t(value),
      count:
        allLoaded && !state && ticketRows!.length > 0
          ? ticketRows!.filter((item) => item.state === value).length
          : allLoaded && state === value && ticketRows!.length > 0
            ? ticketRows!.length
            : undefined,
    })),
  ];

  const submitAction = intake ? (
    <Button asChild>
      <Link href="/account/support/new">
        <Plus aria-hidden />
        {t("submit")}
      </Link>
    </Button>
  ) : undefined;

  return (
    <>
      <PageHeader
        title={t("title")}
        description={t(receipts ? "receiptsSubtitle" : "listSubtitle")}
        actions={submitAction}
      />

      <div className="flex flex-col gap-3 border-b border-border pb-3 md:flex-row md:flex-wrap md:items-center md:justify-between">
        <NavTabs aria-label={t("tabsLabel")}>
          <NavTab asChild current={!receipts}>
            <Link href="/account/support">{t("title")}</Link>
          </NavTab>
          <NavTab asChild current={receipts}>
            <Link href="/account/support?view=receipts">{t("receipts")}</Link>
          </NavTab>
        </NavTabs>

        {!receipts && (
          <StudentStateFilter
            label={t("filter")}
            value={state ?? ""}
            options={filterOptions}
            onChange={(value) =>
              router.replace("/account/support" + (value ? "?state=" + value : ""), {
                scroll: false,
              })
            }
          />
        )}
      </div>

      <div
        key={receipts ? "receipts" : "tickets"}
        className="animate-route-in flex flex-col gap-4 motion-reduce:animate-none"
      >
        {query.isError ? (
          <div role="alert" className="rounded-xl border border-border bg-surface">
            <EmptyState
              headingLevel={2}
              icon={<TriangleAlert />}
              title={t("errorTitle")}
              description={t(supportError(query.error))}
              action={
                <Button type="button" variant="secondary" onClick={() => void query.refetch()}>
                  {t("retry")}
                </Button>
              }
            />
          </div>
        ) : !rows ? (
          <SupportListSkeleton label={t("loading")} />
        ) : rows.length === 0 ? (
          <div className="rounded-xl border border-border bg-surface">
            {receipts ? (
              <EmptyState
                headingLevel={2}
                icon={<FileCheck2 />}
                title={t("noReceipts")}
                description={t("noReceiptsDescription")}
                action={
                  intake ? (
                    <Button asChild variant="secondary">
                      <Link href="/account/support/new">{t("submit")}</Link>
                    </Button>
                  ) : undefined
                }
              />
            ) : state ? (
              <EmptyState
                headingLevel={2}
                icon={<SearchX />}
                title={t("noMatch")}
                description={t("noMatchDescription")}
                action={
                  <Button asChild variant="secondary">
                    <Link href="/account/support">{t("clearFilter")}</Link>
                  </Button>
                }
              />
            ) : (
              <EmptyState
                headingLevel={2}
                icon={<LifeBuoy />}
                title={t("empty")}
                description={t("emptyDescription")}
                action={submitAction}
              />
            )}
          </div>
        ) : (
          <>
            <CardList
              aria-label={t(receipts ? "receipts" : "title")}
              className="motion-safe:animate-content-in rounded-xl border border-border bg-surface"
            >
              {rows.map((row) => {
                const isTicket = "state" in row;
                const displayCode = displayTicketCode(row.code, row.ticketId);
                const copyValue = row.code?.trim() || displayCode;
                const detailHref =
                  "/account/support/" +
                  encodeURIComponent(row.ticketId) +
                  "?" +
                  new URLSearchParams({ from: here + "#request-" + row.ticketId });
                const showLatest =
                  isTicket && hasDistinctLatestActivity(row.receivedAt, row.latestVisibleAt);
                const showDeadline = isTicket && Boolean(row.publicDeadlineAt);

                return (
                  <CardListItem
                    id={"request-" + row.ticketId}
                    key={row.ticketId}
                    className="group py-4 first:rounded-t-xl last:rounded-b-xl hover:bg-subtle/50"
                  >
                    <div className="flex min-w-0 flex-1 flex-col gap-1.5">
                      <div className="flex items-start justify-between gap-3">
                        <Link
                          href={detailHref}
                          onClick={() => {
                            history.replaceState(
                              history.state,
                              "",
                              here + "#request-" + row.ticketId,
                            );
                          }}
                          className={cn(
                            "block min-w-0 flex-1 rounded-sm text-body font-semibold text-text transition-colors duration-(--duration-fast) ease-(--ease-out) group-hover:text-primary-text hover:text-primary-text motion-reduce:transition-none after:absolute after:inset-0",
                            focusRing,
                          )}
                        >
                          <span className="line-clamp-2 wrap-anywhere">
                            {isTicket && row.shortTitle ? (
                              <span data-exam-content>{row.shortTitle}</span>
                            ) : isTicket ? (
                              t("ticketFallbackTitle", { code: displayCode })
                            ) : (
                              t("receiptTitle", { code: displayCode })
                            )}
                          </span>
                        </Link>
                        <StatusChip
                          className="shrink-0"
                          tone={isTicket ? TICKET_STATE_TONE[row.state] : "success"}
                        >
                          {isTicket ? t(row.state) : t("recorded")}
                        </StatusChip>
                      </div>

                      <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-caption text-text-muted">
                        {isTicket && (
                          <>
                            <span className="font-medium text-text-secondary">
                              {t(row.category)}
                            </span>
                            <span aria-hidden>·</span>
                          </>
                        )}
                        <span className="inline-flex items-center gap-1">
                          <span className="font-mono text-text-secondary tabular-nums">
                            {row.code ? displayCode : `#${displayCode}`}
                          </span>
                          <button
                            type="button"
                            aria-label={t("copyCode", { code: displayCode })}
                            onClick={() => void handleCopyCode(copyValue)}
                            className={cn(
                              "relative z-1 inline-flex size-6 items-center justify-center rounded-sm text-text-muted transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-subtle hover:text-text motion-reduce:transition-none",
                              coarseTextHitArea,
                              focusRing,
                            )}
                          >
                            {copiedId === copyValue ? (
                              <Check aria-hidden className="size-3.5 text-success" />
                            ) : (
                              <Copy aria-hidden className="size-3.5" />
                            )}
                          </button>
                        </span>
                        <span aria-hidden>·</span>
                        <span>
                          {t("received")} <SupportTime value={row.receivedAt} />
                        </span>
                        {showLatest && (
                          <>
                            <span aria-hidden>·</span>
                            <span>
                              {t("latest")} <SupportTime value={row.latestVisibleAt!} />
                            </span>
                          </>
                        )}
                      </div>

                      {showDeadline && (
                        <p className="flex items-start gap-1.5 text-caption text-text-muted">
                          <Clock aria-hidden className="mt-0.5 size-3.5 shrink-0" />
                          <span>
                            {t("publicDeadline")}: <SupportTime value={row.publicDeadlineAt!} />
                          </span>
                        </p>
                      )}
                    </div>
                  </CardListItem>
                );
              })}
            </CardList>

            {query.hasNextPage && (
              <div className="flex justify-center">
                <Button
                  type="button"
                  variant="secondary"
                  loading={query.isFetchingNextPage}
                  disabled={query.isFetching}
                  onClick={() => void query.fetchNextPage()}
                >
                  {t("more")}
                </Button>
              </div>
            )}
          </>
        )}
      </div>
    </>
  );
}
