"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useQuery } from "@tanstack/react-query";
import {
  Button,
  Card,
  EmptyState,
  focusRing,
  formatDateTime,
  IconButton,
  ListCard,
  ListCardTitleLink,
  Pagination,
  Skeleton,
  StatusChip,
  type StatusTone,
  Table,
  type TableCards,
} from "@thi360/ui";
import { Eye, FileSpreadsheet, History, TriangleAlert } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useMemo, useState } from "react";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import {
  BULK_IMPORT_QUERY_KEYS,
  type BulkImportApiDeps,
  defaultBulkImportApiDeps,
  type ImportBatch,
  type ImportBatchStatus,
} from "../api";
import { BulkImportHeader } from "./bulk-import-header";
import { BulkImportNavTabs } from "./bulk-import-nav-tabs";

const DEFAULT_PAGE_SIZE = 20;
const PAGE_SIZE_OPTIONS = [10, 20, 50];
const EMPTY_BATCHES: ImportBatch[] = [];
const getBatchId = (batch: ImportBatch) => batch.id;

const BATCH_STATUS_TONE: Record<ImportBatchStatus, StatusTone> = {
  UPLOADED: "neutral",
  VALIDATED: "info",
  CONFIRMED: "info",
  PROCESSING: "warning",
  COMPLETED: "success",
  COMPLETED_WITH_ERRORS: "warning",
  FAILED: "danger",
};

const FILTER_STATUSES: readonly ImportBatchStatus[] = [
  "VALIDATED",
  "PROCESSING",
  "COMPLETED",
  "COMPLETED_WITH_ERRORS",
  "FAILED",
];

function batchDetailHref(id: string): string {
  return `/users/bulk-import/${encodeURIComponent(id)}`;
}

export interface BulkImportHistoryViewProps {
  deps?: Partial<BulkImportApiDeps>;
}

export function BulkImportHistoryView({ deps }: BulkImportHistoryViewProps) {
  const t = useTranslations("bulkImport");
  const common = useTranslations("common");
  const sessionState = useSession();
  const { can } = usePermissions();
  const apiDeps = useMemo<BulkImportApiDeps>(
    () => ({ ...defaultBulkImportApiDeps, ...deps }),
    [deps],
  );

  if (sessionState.status === "loading") {
    return (
      <div role="status" aria-label={common("loading")} className="@container flex flex-col gap-4">
        <Skeleton className="h-12 w-72 max-w-full" />
        <Skeleton className="h-10 w-64 max-w-full" />
        <Skeleton className="h-80 w-full" />
      </div>
    );
  }

  if (sessionState.status === "error") {
    return (
      <Card>
        <EmptyState
          icon={<TriangleAlert />}
          title={t("sessionError.title")}
          description={t("sessionError.description")}
          action={<Button onClick={sessionState.retry}>{common("retry")}</Button>}
        />
      </Card>
    );
  }

  if (!can("USER.MODIFY")) {
    return <ForbiddenView />;
  }

  return <BulkImportHistoryContent deps={apiDeps} />;
}

function BulkImportHistoryContent({ deps }: { deps: BulkImportApiDeps }) {
  const t = useTranslations("bulkImport");
  const common = useTranslations("common");
  const format = useFormatter();
  const router = useRouter();
  const [statusFilter, setStatusFilter] = useState<ImportBatchStatus | null>(null);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(DEFAULT_PAGE_SIZE);

  const queryParams = useMemo(
    () => ({
      page: page - 1,
      size: pageSize,
      ...(statusFilter ? { status: statusFilter } : {}),
    }),
    [page, pageSize, statusFilter],
  );

  const queryKey = BULK_IMPORT_QUERY_KEYS.list(queryParams);
  const listQuery = useQuery({
    queryKey,
    queryFn: () => deps.listImportBatches(queryParams),
    placeholderData: keepPreviousWhileSameScope(queryKey),
  });

  const items = listQuery.data?.items ?? EMPTY_BATCHES;
  const totalItems = listQuery.data?.totalItems ?? 0;

  const statusOptions = useMemo(
    () => [
      { value: null, label: t("history.filterAll") },
      ...FILTER_STATUSES.map((status) => ({
        value: status,
        label: t(`history.statuses.${status}`),
      })),
    ],
    [t],
  );

  const columns = useMemo<ColumnDef<ImportBatch>[]>(
    () => [
      {
        id: "file",
        header: t("history.columns.file"),
        cell: ({ row }) => {
          const batch = row.original;
          const fileName = batch.originalFilename?.trim() || t("history.untitledFile");
          return (
            <Link
              href={batchDetailHref(batch.id)}
              className={`inline-flex items-center gap-2 rounded-sm font-medium wrap-anywhere text-primary-text hover:underline ${focusRing}`}
            >
              <FileSpreadsheet aria-hidden className="size-4 shrink-0 text-text-muted" />
              <span>{fileName}</span>
            </Link>
          );
        },
      },
      {
        id: "status",
        header: t("history.columns.status"),
        cell: ({ row }) => {
          const status = row.original.status;
          return (
            <StatusChip tone={BATCH_STATUS_TONE[status]}>
              {t(`history.statuses.${status}`)}
            </StatusChip>
          );
        },
      },
      {
        id: "rows",
        header: t("history.columns.rows"),
        cell: ({ row }) => {
          const batch = row.original;
          return (
            <div className="flex flex-col tabular-nums">
              <span className="font-medium text-text">{format.number(batch.totalRows)}</span>
              <span className="text-caption text-text-muted">
                {t("history.rowsSummary", {
                  valid: batch.validRows,
                  invalid: batch.invalidRows,
                })}
              </span>
            </div>
          );
        },
      },
      {
        id: "result",
        header: t("history.columns.createdFailed"),
        cell: ({ row }) => {
          const batch = row.original;
          return (
            <span className="text-body text-text-secondary tabular-nums">
              {t("history.resultSummary", {
                created: batch.createdRows,
                failed: batch.failedRows,
              })}
            </span>
          );
        },
      },
      {
        id: "createdAt",
        header: t("history.columns.createdAt"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text-secondary tabular-nums">
            {formatDateTime(row.original.createdAt, { fallback: "—" })}
          </span>
        ),
      },
      {
        id: "actions",
        header: () => <span className="sr-only">{t("history.columns.actions")}</span>,
        cell: ({ row }) => {
          const batch = row.original;
          const fileName = batch.originalFilename?.trim() || t("history.untitledFile");
          return (
            <div className="flex justify-end">
              <IconButton
                icon={<Eye />}
                tooltip={t("history.openDetail", { name: fileName })}
                aria-label={t("history.openDetail", { name: fileName })}
                onClick={() => router.push(batchDetailHref(batch.id))}
              />
            </div>
          );
        },
      },
    ],
    [format, router, t],
  );

  const cards = useMemo<TableCards<ImportBatch>>(
    () => ({
      render: (batch) => {
        const fileName = batch.originalFilename?.trim() || t("history.untitledFile");
        return (
          <ListCard
            title={
              <ListCardTitleLink href={batchDetailHref(batch.id)} linkComponent={Link}>
                {fileName}
              </ListCardTitleLink>
            }
            caption={formatDateTime(batch.createdAt, { fallback: "—" })}
            status={
              <StatusChip tone={BATCH_STATUS_TONE[batch.status]}>
                {t(`history.statuses.${batch.status}`)}
              </StatusChip>
            }
            meta={[
              {
                label: t("history.columns.rows"),
                value: `${format.number(batch.totalRows)} (${t("history.rowsSummary", {
                  valid: batch.validRows,
                  invalid: batch.invalidRows,
                })})`,
              },
              {
                label: t("history.columns.createdFailed"),
                value: t("history.resultSummary", {
                  created: batch.createdRows,
                  failed: batch.failedRows,
                }),
              },
            ]}
          />
        );
      },
    }),
    [format, t],
  );

  const paginationLabels = useMemo(
    () => ({
      nav: t("history.paginationNav"),
      previous: t("history.paginationPrevious"),
      next: t("history.paginationNext"),
      rowsPerPage: t("history.paginationRowsPerPage"),
      page: (pageNum: number) => t("history.paginationPage", { page: pageNum }),
      range: ({ from, to, total }: { from: number; to: number; total: number }) =>
        t("history.paginationRange", { from, to, total }),
    }),
    [t],
  );

  return (
    <div className="@container flex flex-col gap-4">
      <BulkImportHeader deps={deps} />
      <BulkImportNavTabs active="history" />

      <Card padding="md">
        <StatusFilterTabs
          legend={t("history.filterLegend")}
          value={statusFilter}
          options={statusOptions}
          onChange={(nextStatus) => {
            setStatusFilter(nextStatus);
            setPage(1);
          }}
        />
      </Card>

      {listQuery.isError ? (
        <Card>
          <EmptyState
            icon={<TriangleAlert />}
            title={t("history.errorTitle")}
            description={t("history.errorDescription")}
            action={<Button onClick={() => void listQuery.refetch()}>{common("retry")}</Button>}
          />
        </Card>
      ) : (
        <Card padding="none" className="overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3 text-body">
            <p
              role={listQuery.isPending ? "status" : undefined}
              className="font-medium text-text tabular-nums"
            >
              {listQuery.isPending
                ? t("history.loadingCount")
                : t("history.count", { count: totalItems })}
            </p>
          </div>

          <Table
            aria-label={t("history.tableAriaLabel")}
            columns={columns}
            data={items}
            getRowId={getBatchId}
            rowHref={(batch) => batchDetailHref(batch.id)}
            loading={listQuery.isPending}
            loadingRows={pageSize}
            refreshing={listQuery.isFetching && !listQuery.isPending}
            cards={cards}
            empty={
              <EmptyState
                icon={<History />}
                title={statusFilter ? t("history.emptyFilteredTitle") : t("history.emptyTitle")}
                description={
                  statusFilter
                    ? t("history.emptyFilteredDescription")
                    : t("history.emptyDescription")
                }
                action={
                  statusFilter ? (
                    <Button
                      variant="secondary"
                      onClick={() => {
                        setStatusFilter(null);
                        setPage(1);
                      }}
                    >
                      {t("history.filterAll")}
                    </Button>
                  ) : (
                    <Button asChild>
                      <Link href="/users/bulk-import">{t("tabs.upload")}</Link>
                    </Button>
                  )
                }
              />
            }
          />

          {totalItems > 0 && (
            <div className="border-t border-border px-4 py-3">
              <Pagination
                page={page}
                pageSize={pageSize}
                total={totalItems}
                onPageChange={setPage}
                pageSizeOptions={PAGE_SIZE_OPTIONS}
                onPageSizeChange={(nextSize) => {
                  setPageSize(nextSize);
                  setPage(1);
                }}
                labels={paginationLabels}
              />
            </div>
          )}
        </Card>
      )}
    </div>
  );
}
