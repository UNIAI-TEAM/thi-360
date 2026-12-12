"use client";

import type { ColumnDef, RowSelectionState } from "@tanstack/react-table";
import {
  Button,
  Card,
  cn,
  EmptyState,
  focusRing,
  formatDateTime,
  IconButton,
  ListCard,
  ListCardTitleLink,
  LiveStatus,
  PageHeader,
  Pagination,
  Skeleton,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { normalizeUiLocale } from "@thi360/web-kit/preferences";
import {
  AlertTriangle,
  ClipboardCheck,
  Eye,
  PenLine,
  TriangleAlert,
  UserPlus,
  WifiOff,
} from "lucide-react";
import { useFormatter, useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { formatDisplayScore } from "@/features/exams/display-number";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { defaultGradingApiDeps, resolveGradingErrorMessage, type GradingApiDeps } from "../api";
import { canManageGrading, isPlatformAdminSession } from "../grading-tabs";
import { useGradingCounts, useGradingExamKinds, useGradingItems } from "../queries";
import { GRADING_STATUS_TONE, gradingItemHref, shortAttemptCode } from "../status";
import type { GradingQueueItemView, GradingQueueState } from "../types";
import { AssignGradingDialog, MAX_BULK_ASSIGN_ITEMS } from "./assign-grading-dialog";
import { GradingFiltersBar, resolveExamKindLabel } from "./grading-filters";
import {
  GRADING_PAGE_SIZES,
  hasActiveGradingFilters,
  RESET_GRADING_FILTERS_PATCH,
  toGradingCountsQuery,
  toListGradingQuery,
  useGradingFiltersUrlState,
} from "./grading-filters-state";
import { useIsInsideGradingLayout } from "./grading-layout-view";
import { ScoreCorrectionPanel } from "./score-correction-panel";

const DROP_LOW_PRIORITY_COLUMNS = [
  "@container",
  "@max-[76rem]:[&_:is(th,td):has([data-col=grader])]:hidden",
  "@max-[68rem]:[&_:is(th,td):has([data-col=kind])]:hidden",
  "@max-[58rem]:[&_:is(th,td):has([data-col=submitted])]:hidden",
].join(" ");

export interface GradingListViewProps {
  deps?: Partial<GradingApiDeps>;
}

export function GradingListView({ deps }: GradingListViewProps) {
  const t = useTranslations("grading");
  const tErrors = useTranslations("grading.errors");
  const format = useFormatter();
  const uiLocale = normalizeUiLocale(useLocale());
  const router = useRouter();
  const insideLayout = useIsInsideGradingLayout();
  const sessionState = useSession();
  const { permissions } = usePermissions();
  const canManage = canManageGrading(permissions, isPlatformAdminSession(sessionState));
  const api = useMemo(() => ({ ...defaultGradingApiDeps, ...deps }), [deps]);

  const [filters, setFilters] = useGradingFiltersUrlState();
  const listParams = useMemo(() => toListGradingQuery(filters), [filters]);
  const countsParams = useMemo(() => toGradingCountsQuery(filters), [filters]);

  const listQuery = useGradingItems(listParams, api);
  const countsQuery = useGradingCounts(countsParams, api);
  const examKindsQuery = useGradingExamKinds(api);

  const [announcement, setAnnouncement] = useState("");
  const [announcedKey, setAnnouncedKey] = useState<string | null>(null);
  const [rowSelection, setRowSelection] = useState<RowSelectionState>({});
  const [assignDialogOpen, setAssignDialogOpen] = useState(false);
  const searchInputRef = useRef<HTMLInputElement>(null);

  const isOffline =
    listQuery.fetchStatus === "paused" &&
    (listQuery.isPending || listQuery.isPlaceholderData);

  const items = useMemo(
    () => (isOffline ? [] : (listQuery.data?.items ?? [])),
    [isOffline, listQuery.data],
  );
  const totalItems = isOffline ? 0 : (listQuery.data?.totalItems ?? 0);
  const totalPages = Math.max(1, listQuery.data?.totalPages ?? 1);
  const hasFilters = hasActiveGradingFilters(filters);
  const myOverdue = countsQuery.data?.myOverdue ?? 0;

  const selectedItemIds = useMemo(
    () => Object.entries(rowSelection).filter(([, checked]) => checked).map(([id]) => id),
    [rowSelection],
  );

  const pageOutOfRange =
    listQuery.isSuccess && !listQuery.isPlaceholderData && totalItems > 0 && filters.page > totalPages;
  useEffect(() => {
    if (pageOutOfRange) setFilters({ page: totalPages });
  }, [pageOutOfRange, totalPages, setFilters]);

  const filterKey = JSON.stringify({
    state: listParams.state,
    exam: listParams.exam,
    kind: listParams.kind,
    from: listParams.from,
    to: listParams.to,
    assignee: listParams.assignee,
    overdue: listParams.overdue,
    ai: listParams.ai,
    sort: listParams.sort,
  });
  if (listQuery.isSuccess && !listQuery.isPlaceholderData && announcedKey !== filterKey) {
    setAnnouncedKey(filterKey);
    if (announcedKey !== null) setAnnouncement(t("list.filteredCount", { count: totalItems }));
  }

  const kindLabel = useMemo(
    () => (code: string | undefined) => resolveExamKindLabel(code, examKindsQuery.data, uiLocale),
    [examKindsQuery.data, uiLocale],
  );

  const columns = useMemo<ColumnDef<GradingQueueItemView>[]>(
    () => [
      {
        id: "item",
        header: t("list.table.item"),
        cell: ({ row }) => {
          const item = row.original;
          const itemId = item.itemId ?? "";
          const attemptCode = shortAttemptCode(item.attemptId);
          return (
            <div className="flex min-w-36 max-w-52 flex-col gap-0.5">
              <div className="flex flex-wrap items-center gap-1.5">
                <Link
                  href={gradingItemHref(itemId)}
                  className={cn(
                    "w-fit rounded-sm text-label font-semibold text-text tabular-nums hover:text-primary-text hover:underline",
                    focusRing,
                  )}
                >
                  <span className="tabular-nums">#{attemptCode}</span> ·{" "}
                  {t("list.questionNo", { number: item.displayNo ?? 0 })}
                </Link>
                {item.regrading && (
                  <StatusChip tone="warning">{t("list.regrading")}</StatusChip>
                )}
              </div>
              {item.examName && (
                <span data-exam-content className="line-clamp-2 text-caption font-medium text-text-secondary">
                  {item.examName}
                </span>
              )}
              {item.partName && (
                <span data-exam-content className="line-clamp-1 text-caption text-text-muted">
                  {item.partName}
                </span>
              )}
            </div>
          );
        },
      },
      {
        id: "kind",
        header: () => <span data-col="kind">{t("list.table.kind")}</span>,
        cell: ({ row }) => (
          <span
            data-col="kind"
            className="line-clamp-2 max-w-40 text-caption leading-snug wrap-break-word text-text-secondary"
          >
            {kindLabel(row.original.examKindCode) || "—"}
          </span>
        ),
      },
      {
        id: "submittedAt",
        header: () => <span data-col="submitted">{t("list.table.submittedAt")}</span>,
        cell: ({ row }) => (
          <span data-col="submitted" className="text-caption whitespace-nowrap text-text tabular-nums">
            {row.original.submittedAt
              ? formatDateTime(row.original.submittedAt, { fallback: "—" })
              : "—"}
          </span>
        ),
      },
      {
        id: "dueAt",
        header: t("list.table.dueAt"),
        cell: ({ row }) => <DueCell item={row.original} />,
      },
      {
        id: "ai",
        header: t("list.table.ai"),
        cell: ({ row }) => <AiSummaryCell item={row.original} />,
      },
      {
        id: "assignee",
        header: t("list.table.assignee"),
        cell: ({ row }) => <AssigneeCell item={row.original} />,
      },
      {
        id: "score",
        header: () => <span className="block text-end">{t("list.table.score")}</span>,
        cell: ({ row }) => (
          <div className="flex min-w-16 justify-end text-end">
            <ScoreText item={row.original} />
          </div>
        ),
      },
      {
        id: "grader",
        header: () => <span data-col="grader">{t("list.table.grader")}</span>,
        cell: ({ row }) => {
          const item = row.original;
          return (
            <span
              data-col="grader"
              className={cn("block min-w-28", item.graderName ? "text-text" : "text-text-muted")}
            >
              {item.graderName
                ? item.claimExpired
                  ? t("list.graderExpired", { name: item.graderName })
                  : item.graderName
                : t("list.noGrader")}
            </span>
          );
        },
      },
      {
        id: "status",
        header: t("list.table.status"),
        cell: ({ row }) => {
          const state: GradingQueueState = row.original.state ?? "WAITING";
          return (
            <StatusChip tone={GRADING_STATUS_TONE[state]}>{t(`status.${state}`)}</StatusChip>
          );
        },
      },
      {
        id: "actions",
        header: () => <span className="block text-end">{t("list.table.actions")}</span>,
        cell: ({ row }) => (
          <div className="flex items-center justify-end">
            <RowAction
              item={row.original}
              onOpen={(id) => router.push(gradingItemHref(id))}
            />
          </div>
        ),
      },
    ],
    [t, router, kindLabel],
  );

  const cards = useMemo<TableCards<GradingQueueItemView>>(
    () => ({
      render: (item) => {
        const itemId = item.itemId ?? "";
        const attemptCode = shortAttemptCode(item.attemptId);
        const state: GradingQueueState = item.state ?? "WAITING";
        return (
          <ListCard
            title={
              <ListCardTitleLink linkComponent={Link} href={gradingItemHref(itemId)}>
                <span className="tabular-nums">#{attemptCode}</span> ·{" "}
                {t("list.questionNo", { number: item.displayNo ?? 0 })}
              </ListCardTitleLink>
            }
            caption={
              item.examName ? (
                <span data-exam-content>{item.examName}</span>
              ) : undefined
            }
            status={<StatusChip tone={GRADING_STATUS_TONE[state]}>{t(`status.${state}`)}</StatusChip>}
            tags={
              <>
                {item.examKindCode && (
                  <span className="inline-flex min-h-6 max-w-full items-center rounded-full border border-border bg-surface px-2.5 py-0.5 text-caption leading-snug whitespace-normal wrap-break-word text-text-secondary">
                    {kindLabel(item.examKindCode)}
                  </span>
                )}
                {item.overdue && (
                  <StatusChip tone="warning">{t("list.overdue")}</StatusChip>
                )}
                {item.regrading && (
                  <StatusChip tone="warning">{t("list.regrading")}</StatusChip>
                )}
              </>
            }
            meta={[
              ...(item.partName
                ? [{ label: t("list.table.part"), value: <span data-exam-content>{item.partName}</span> }]
                : []),
              {
                label: t("list.table.submittedAt"),
                value: item.submittedAt
                  ? formatDateTime(item.submittedAt, { fallback: "—" })
                  : "—",
              },
              ...(item.dueAt
                ? [
                    {
                      label: t("list.table.dueAt"),
                      value: formatDateTime(item.dueAt, { fallback: "—" }),
                    },
                  ]
                : []),
              { label: t("list.table.ai"), value: <AiSummaryCell item={item} /> },
              { label: t("list.table.assignee"), value: <AssigneeCell item={item} /> },
              { label: t("list.table.score"), value: <ScoreText item={item} /> },
              {
                label: t("list.table.grader"),
                value: item.graderName
                  ? item.claimExpired
                    ? t("list.graderExpired", { name: item.graderName })
                    : item.graderName
                  : t("list.noGrader"),
              },
            ]}
          />
        );
      },
    }),
    [t, kindLabel],
  );

  return (
    <div className="flex flex-col gap-5">
      {!insideLayout && (
        <PageHeader title={t("list.title")} description={t("list.description")} />
      )}

      {myOverdue > 0 && (
        <div
          role="status"
          data-testid="my-overdue-banner"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/40 bg-warning-bg px-4 py-3 text-body text-text"
        >
          <span className="flex items-center gap-2 font-medium text-warning">
            <AlertTriangle aria-hidden className="size-4 shrink-0" />
            <span>{t("list.myOverdueBanner", { count: myOverdue })}</span>
          </span>
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => setFilters({ assignee: "me", overdue: true, sort: "due" })}
          >
            {t("list.viewMyOverdue")}
          </Button>
        </div>
      )}

      {process.env.NEXT_PUBLIC_SCORE_CORRECTIONS_ENABLED === "true" && <ScoreCorrectionPanel />}

      <GradingFiltersBar
        filters={filters}
        onChange={setFilters}
        examKinds={examKindsQuery.data}
        counts={countsQuery.data}
        canManage={canManage}
        searchInputRef={searchInputRef}
        deps={api}
      />

      <Card padding="none" className="overflow-hidden">
        <LiveStatus message={announcement} />
        <div className="flex min-w-0 flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3">
          <p className="text-body font-medium text-text tabular-nums">
            {isOffline
              ? t("list.offlineTitle")
              : listQuery.isLoading
                ? t("list.loadingCount")
                : listQuery.isError
                  ? t("list.errorCount")
                  : t.rich("list.filteredCountRich", {
                      count: totalItems,
                      strong: (chunks) => <strong className="font-semibold">{chunks}</strong>,
                    })}
          </p>
          <p className="text-caption text-text-muted">
            {filters.sort === "due" ? t("list.hintDue") : t("list.hint")}
          </p>
        </div>

        {canManage && selectedItemIds.length > 0 && (
          <div
            role="region"
            aria-label={t("assign.bulkBarAria")}
            className="flex flex-wrap items-center justify-between gap-3 border-b border-border bg-primary-50/60 px-4 py-2.5"
          >
            <div className="flex flex-wrap items-center gap-2 text-body">
              <strong className="font-semibold text-primary-text tabular-nums">
                {t("assign.selectedCount", { count: selectedItemIds.length })}
              </strong>
              {selectedItemIds.length > MAX_BULK_ASSIGN_ITEMS && (
                <span className="text-caption text-danger">
                  {t("assign.limitExceeded", { max: MAX_BULK_ASSIGN_ITEMS })}
                </span>
              )}
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => setRowSelection({})}
              >
                {t("assign.clearSelection")}
              </Button>
              <Button
                type="button"
                size="sm"
                disabled={selectedItemIds.length > MAX_BULK_ASSIGN_ITEMS}
                onClick={() => setAssignDialogOpen(true)}
              >
                <UserPlus />
                <span>{t("assign.bulkAction")}</span>
              </Button>
            </div>
          </div>
        )}

        <div className={DROP_LOW_PRIORITY_COLUMNS}>
          <Table
            aria-label={t("list.tableAriaLabel")}
            stickyColumns={{ start: true, end: true }}
            columns={columns}
            data={items}
            getRowId={(row) => row.itemId ?? `${row.attemptId}-${row.displayNo}`}
            rowHref={(row) => (row.itemId ? gradingItemHref(row.itemId) : undefined)}
            selection={
              canManage
                ? {
                    state: rowSelection,
                    onChange: setRowSelection,
                    selectAllLabel: t("assign.selectAll"),
                    rowLabel: (_index, row) =>
                      t("assign.selectRow", {
                        code: shortAttemptCode(row.attemptId),
                        number: row.displayNo ?? 0,
                      }),
                  }
                : undefined
            }
            loading={listQuery.isLoading && !isOffline}
            loadingRows={filters.size}
            refreshing={listQuery.isPlaceholderData && !isOffline}
            cards={cards}
            error={
              isOffline ? (
                <EmptyState
                  icon={<WifiOff />}
                  title={t("list.offlineTitle")}
                  description={t("list.offlineDescription")}
                  headingLevel={2}
                  action={
                    <Button
                      variant="secondary"
                      onClick={() => {
                        void listQuery.refetch();
                        void countsQuery.refetch();
                        void examKindsQuery.refetch();
                      }}
                    >
                      {t("list.retry")}
                    </Button>
                  }
                />
              ) : listQuery.isError ? (
                <EmptyState
                  icon={<TriangleAlert />}
                  title={t("list.errorTitle")}
                  description={resolveGradingErrorMessage(listQuery.error, tErrors)}
                  headingLevel={2}
                  action={
                    <Button
                      variant="secondary"
                      onClick={() => {
                        void listQuery.refetch();
                        void countsQuery.refetch();
                        void examKindsQuery.refetch();
                      }}
                    >
                      {t("list.retry")}
                    </Button>
                  }
                />
              ) : undefined
            }
            empty={
              <EmptyState
                icon={<ClipboardCheck />}
                title={hasFilters ? t("list.emptyFilteredTitle") : t("list.emptyTitle")}
                description={
                  hasFilters ? t("list.emptyFilteredDescription") : t("list.emptyDescription")
                }
                headingLevel={2}
                action={
                  hasFilters ? (
                    <Button
                      variant="secondary"
                      onClick={() =>
                        setFilters({ ...RESET_GRADING_FILTERS_PATCH, size: filters.size })
                      }
                    >
                      {t("filters.clearAll")}
                    </Button>
                  ) : undefined
                }
              />
            }
          />
        </div>

        {!isOffline && !listQuery.isError && totalItems > 0 && (
          <div className="border-t border-border px-4 py-3">
            <Pagination
              page={filters.page}
              pageSize={filters.size}
              total={totalItems}
              onPageChange={(page) => setFilters({ page })}
              pageSizeOptions={[...GRADING_PAGE_SIZES]}
              onPageSizeChange={(size) => setFilters({ size })}
              labels={{
                nav: t("list.paginationNav"),
                previous: t("list.paginationPrevious"),
                next: t("list.paginationNext"),
                rowsPerPage: t("list.paginationRowsPerPage"),
                page: (page) => t("list.paginationPage", { page: format.number(page) }),
                range: ({ from, to, total }) =>
                  t("list.paginationRange", {
                    from: format.number(from),
                    to: format.number(to),
                    total: format.number(total),
                  }),
              }}
            />
          </div>
        )}
      </Card>

      {canManage && (
        <AssignGradingDialog
          open={assignDialogOpen}
          onOpenChange={setAssignDialogOpen}
          itemIds={selectedItemIds}
          onCompleted={() => setRowSelection({})}
          deps={api}
        />
      )}
    </div>
  );
}

function DueCell({ item }: { item: GradingQueueItemView }) {
  const t = useTranslations("grading.list");
  if (!item.dueAt && !item.overdue) {
    return <span className="text-caption text-text-muted">—</span>;
  }
  return (
    <div className="flex flex-col items-start gap-1">
      {item.dueAt && (
        <span className="text-caption whitespace-nowrap text-text tabular-nums">
          {formatDateTime(item.dueAt, { fallback: "—" })}
        </span>
      )}
      {item.overdue && <StatusChip tone="warning">{t("overdue")}</StatusChip>}
    </div>
  );
}

function AiSummaryCell({ item }: { item: GradingQueueItemView }) {
  const t = useTranslations("grading.list.ai");
  const format = useFormatter();
  const ai = item.ai;
  if (!ai || !ai.state || ai.state === "NONE") {
    return <span className="text-caption text-text-muted">—</span>;
  }
  if (ai.state === "GENERATING") {
    return <StatusChip tone="info">{t("generating")}</StatusChip>;
  }
  if (ai.state === "FAILED") {
    return <StatusChip tone="danger">{t("failed")}</StatusChip>;
  }
  if (ai.state === "READY") {
    return (
      <div className="flex flex-col items-start gap-1">
        <span className="text-caption font-semibold whitespace-nowrap text-text tabular-nums">
          {ai.points != null
            ? `${formatDisplayScore(format, ai.points)} / ${formatDisplayScore(format, item.pointsMax ?? 0)}`
            : "—"}
        </span>
        {ai.confidence === "LOW" && <StatusChip tone="warning">{t("uncertain")}</StatusChip>}
      </div>
    );
  }
  return <span className="text-caption text-text-muted">—</span>;
}

function AssigneeCell({ item }: { item: GradingQueueItemView }) {
  const t = useTranslations("grading.list");
  if (!item.assignee?.fullName && !item.assignee?.email) {
    return <span className="text-caption text-text-muted">{t("unassigned")}</span>;
  }
  return (
    <div className="flex min-w-28 flex-col">
      {item.assignee.fullName && (
        <span className="text-body font-medium text-text">{item.assignee.fullName}</span>
      )}
      {item.assignee.email && (
        <span className="text-caption text-text-muted">{item.assignee.email}</span>
      )}
    </div>
  );
}

function ScoreText({ item }: { item: GradingQueueItemView }) {
  const t = useTranslations("grading.list");
  const format = useFormatter();
  const max = formatDisplayScore(format, item.pointsMax ?? 0);
  if (item.state === "DONE" && item.earnedPoints !== undefined && item.earnedPoints !== null) {
    return (
      <span className="font-semibold whitespace-nowrap text-text tabular-nums">
        {t("scoreValue", {
          score: formatDisplayScore(format, item.earnedPoints),
          max,
        })}
      </span>
    );
  }
  return (
    <span className="whitespace-nowrap text-text-muted tabular-nums">
      {t("scorePending", { max })}
    </span>
  );
}

function RowAction({
  item,
  onOpen,
}: {
  item: GradingQueueItemView;
  onOpen: (itemId: string) => void;
}) {
  const t = useTranslations("grading.list.actions");
  const done = item.state === "DONE";
  const code = shortAttemptCode(item.attemptId);
  const number = item.displayNo ?? 0;
  return (
    <IconButton
      icon={done ? <Eye /> : <PenLine />}
      aria-label={done ? t("viewAria", { code, number }) : t("gradeAria", { code, number })}
      tooltip={done ? t("viewTooltip") : t("gradeTooltip")}
      onClick={() => {
        if (item.itemId) onOpen(item.itemId);
      }}
    />
  );
}

export function GradingListSkeleton() {
  return (
    <div className="flex flex-col gap-5" aria-busy="true">
      <Skeleton className="h-12 w-80 max-w-full" />
      <Skeleton className="h-36" />
      <Skeleton className="h-96" />
    </div>
  );
}
