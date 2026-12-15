"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  Chip,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  PageHeader,
  Pagination,
  Table,
  type TableCards,
  formatDateTime,
  notify,
} from "@thi360/ui";
import { AlertTriangle, Ban, Eye, Megaphone, Pencil, Plus } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";

import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { ApiStatusError } from "@/lib/api/query-client";
import { useListUrlState } from "@/lib/list-url-state";

import { getAnnouncement } from "../api";
import { announcementErrorCode, resolveAnnouncementErrorMessage } from "../errors";
import { useAnnouncementAccess } from "../permissions";
import { useAnnouncementsListQuery, useCancelAnnouncementMutation } from "../queries";
import type {
  AnnouncementDetail,
  AnnouncementStatusFilter,
  AnnouncementSummary,
} from "../types";
import { AnnouncementCancelSummary } from "./announcement-cancel-summary";
import { AnnouncementStatusChip } from "./announcement-status-chip";

const PAGE_SIZE = 20;
const STATUS_FILTER_OPTIONS: readonly AnnouncementStatusFilter[] = [
  "ALL",
  "SCHEDULED",
  "SENDING",
  "SENT",
  "CANCELLED",
  "FAILED",
];

interface AnnouncementListFilters {
  status: AnnouncementStatusFilter;
  page: number;
}

const DEFAULT_FILTERS: AnnouncementListFilters = {
  status: "ALL",
  page: 1,
};

type CancelDialogState =
  | { stage: "closed" }
  | {
      stage: "confirming";
      detail: AnnouncementDetail;
      submitting: boolean;
      error: string | null;
    }
  | {
      stage: "conflict";
      detail: AnnouncementDetail;
      code: "ANNOUNCEMENT_STALE" | "ANNOUNCEMENT_ALREADY_STARTED";
      reloading: boolean;
      reloadError: string | null;
    }
  | {
      stage: "unavailable";
      detail: AnnouncementDetail;
      message: string;
    };

function parseStatusFilter(raw: string | null): AnnouncementStatusFilter {
  if (
    raw === "SCHEDULED" ||
    raw === "SENDING" ||
    raw === "SENT" ||
    raw === "CANCELLED" ||
    raw === "FAILED"
  ) {
    return raw;
  }
  return "ALL";
}

function parsePage(raw: string | null): number {
  const num = raw ? Number(raw) : 1;
  return Number.isSafeInteger(num) && num >= 1 ? num : 1;
}

function parseAnnouncementFilters(search: string): AnnouncementListFilters {
  const sp = new URLSearchParams(search);
  return {
    status: parseStatusFilter(sp.get("status")),
    page: parsePage(sp.get("page")),
  };
}

function serializeAnnouncementFilters(
  filters: AnnouncementListFilters,
  baseSearch = "",
): string {
  const next = new URLSearchParams(baseSearch);
  next.delete("status");
  next.delete("page");
  if (filters.status !== "ALL") next.set("status", filters.status);
  if (filters.page > 1) next.set("page", String(filters.page));
  return next.toString();
}

function applyAnnouncementFilterPatch(
  current: AnnouncementListFilters,
  patch: Partial<AnnouncementListFilters>,
): AnnouncementListFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

export function AnnouncementListView() {
  const t = useTranslations("announcements");
  const tErrors = useTranslations("announcements.errors");
  const format = useFormatter();
  const router = useRouter();
  const { canModify } = useAnnouncementAccess();

  const { state: filters, update: updateFilters, replace: replaceFilters } =
    useListUrlState<AnnouncementListFilters>({
      listPath: "/announcements",
      parse: parseAnnouncementFilters,
      serialize: serializeAnnouncementFilters,
      applyPatch: applyAnnouncementFilterPatch,
    });

  const { status, page } = filters;

  const listQuery = useAnnouncementsListQuery({
    status,
    page: page - 1,
    size: PAGE_SIZE,
  });
  const refetchList = listQuery.refetch;

  const maxPage =
    listQuery.data && !listQuery.isPlaceholderData
      ? Math.max(1, Math.ceil(listQuery.data.totalItems / PAGE_SIZE))
      : null;

  useEffect(() => {
    if (maxPage !== null && page > maxPage) {
      updateFilters({ page: maxPage });
    }
  }, [maxPage, page, updateFilters]);

  const cancelMutation = useCancelAnnouncementMutation();
  const [cancelState, setCancelState] = useState<CancelDialogState>({ stage: "closed" });
  const [loadingCancelId, setLoadingCancelId] = useState<string | null>(null);
  const cancelFetchControllerRef = useRef<AbortController | null>(null);

  useEffect(() => {
    return () => {
      cancelFetchControllerRef.current?.abort();
    };
  }, []);

  const toOpenedCancelState = useCallback(
    (detail: AnnouncementDetail): CancelDialogState => {
      if (detail.status === "SCHEDULED") {
        return { stage: "confirming", detail, submitting: false, error: null };
      }
      return {
        stage: "unavailable",
        detail,
        message:
          detail.status === "CANCELLED"
            ? t("detail.notes.CANCELLED")
            : tErrors("ANNOUNCEMENT_ALREADY_STARTED"),
      };
    },
    [t, tErrors],
  );

  const handleOpenCancel = useCallback(
    async (item: AnnouncementSummary) => {
      if (loadingCancelId !== null) return;
      cancelFetchControllerRef.current?.abort();
      const controller = new AbortController();
      cancelFetchControllerRef.current = controller;
      setLoadingCancelId(item.id);
      try {
        const detail = await getAnnouncement(item.id, controller.signal);
        if (controller.signal.aborted) return;
        if (detail.status !== "SCHEDULED") {
          void refetchList();
        }
        setCancelState(toOpenedCancelState(detail));
      } catch (error) {
        if (controller.signal.aborted) return;
        notify.error(resolveAnnouncementErrorMessage(error, tErrors));
        void refetchList();
      } finally {
        if (cancelFetchControllerRef.current === controller) {
          cancelFetchControllerRef.current = null;
          setLoadingCancelId(null);
        }
      }
    },
    [loadingCancelId, refetchList, tErrors, toOpenedCancelState],
  );

  const handleConfirmCancel = async () => {
    if (cancelState.stage === "confirming") {
      const target = cancelState.detail;
      setCancelState({ stage: "confirming", detail: target, submitting: true, error: null });
      try {
        await cancelMutation.mutateAsync({ id: target.id, version: target.version });
        setCancelState({ stage: "closed" });
        notify.success(t("cancelDialog.success"));
      } catch (error) {
        const code = announcementErrorCode(error);
        const isConflict =
          code === "ANNOUNCEMENT_STALE" ||
          code === "ANNOUNCEMENT_ALREADY_STARTED" ||
          (error instanceof ApiStatusError && error.status === 409);
        if (isConflict) {
          setCancelState({
            stage: "conflict",
            detail: target,
            code:
              code === "ANNOUNCEMENT_ALREADY_STARTED"
                ? "ANNOUNCEMENT_ALREADY_STARTED"
                : "ANNOUNCEMENT_STALE",
            reloading: false,
            reloadError: null,
          });
          void refetchList();
          return;
        }
        setCancelState({
          stage: "confirming",
          detail: target,
          submitting: false,
          error: resolveAnnouncementErrorMessage(error, tErrors),
        });
      }
      return;
    }

    if (cancelState.stage === "conflict") {
      const target = cancelState.detail;
      cancelFetchControllerRef.current?.abort();
      const controller = new AbortController();
      cancelFetchControllerRef.current = controller;
      setCancelState({ ...cancelState, reloading: true, reloadError: null });
      try {
        const fresh = await getAnnouncement(target.id, controller.signal);
        if (controller.signal.aborted) return;
        void refetchList();
        setCancelState(toOpenedCancelState(fresh));
      } catch (error) {
        if (controller.signal.aborted) return;
        setCancelState({
          ...cancelState,
          reloading: false,
          reloadError: resolveAnnouncementErrorMessage(error, tErrors),
        });
      } finally {
        if (cancelFetchControllerRef.current === controller) {
          cancelFetchControllerRef.current = null;
        }
      }
      return;
    }

    if (cancelState.stage === "unavailable") {
      const targetId = cancelState.detail.id;
      setCancelState({ stage: "closed" });
      router.push(`/announcements/${targetId}`);
    }
  };

  const formatRecipientCount = useCallback(
    (item: AnnouncementSummary) =>
      item.recipientCountIsEstimate
        ? t("list.estimatedSuffix", { count: item.recipientCount })
        : format.number(item.recipientCount),
    [format, t],
  );

  const renderRowActions = useCallback(
    (item: AnnouncementSummary) => {
      const canEditOrCancel = canModify && item.status === "SCHEDULED";
      return (
        <div className="inline-flex items-center justify-end gap-1">
          <IconButton
            icon={<Eye />}
            tooltip={t("actions.view")}
            aria-label={t("list.rowActionView", { title: item.title })}
            onClick={() => router.push(`/announcements/${item.id}`)}
          />
          {canEditOrCancel && (
            <>
              <IconButton
                icon={<Pencil />}
                tooltip={t("actions.edit")}
                aria-label={t("list.rowActionEdit", { title: item.title })}
                onClick={() => router.push(`/announcements/${item.id}/edit`)}
              />
              <IconButton
                icon={<Ban />}
                tone="danger"
                disabled={loadingCancelId !== null}
                tooltip={t("actions.cancelSchedule")}
                aria-label={t("list.rowActionCancel", { title: item.title })}
                onClick={() => void handleOpenCancel(item)}
              />
            </>
          )}
        </div>
      );
    },
    [canModify, handleOpenCancel, loadingCancelId, router, t],
  );

  const columns = useMemo<ColumnDef<AnnouncementSummary>[]>(
    () => [
      {
        id: "title",
        header: t("list.columns.title"),
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          return (
            <Link
              href={`/announcements/${item.id}`}
              className="font-semibold text-text hover:text-primary-text"
            >
              {item.title}
            </Link>
          );
        },
      },
      {
        id: "audience",
        header: t("list.columns.audience"),
        enableSorting: false,
        cell: ({ row }) => (
          <Chip variant="tag">{t(`audienceTypes.${row.original.audienceType}`)}</Chip>
        ),
      },
      {
        id: "recipients",
        header: () => <span className="block text-right">{t("list.columns.recipients")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span className="block text-right tabular-nums">
            {formatRecipientCount(row.original)}
          </span>
        ),
      },
      {
        id: "status",
        header: t("list.columns.status"),
        enableSorting: false,
        cell: ({ row }) => <AnnouncementStatusChip status={row.original.status} />,
      },
      {
        id: "time",
        header: t("list.columns.time"),
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          const displayTime = formatDateTime(item.startedAt ?? item.scheduledAt);
          return (
            <div className="tabular-nums">
              <div>{displayTime}</div>
              <div className="text-caption text-text-muted">
                {item.startedAt ? t("list.timeStartedLabel") : t("list.timeScheduledLabel")}
              </div>
            </div>
          );
        },
      },
      {
        id: "author",
        header: t("list.columns.author"),
        enableSorting: false,
        cell: ({ row }) => (
          <span>{row.original.createdByName || t("detail.unknownAuthor")}</span>
        ),
      },
      {
        id: "actions",
        header: () => <span className="block text-right">{t("list.columns.actions")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <div className="text-right">{renderRowActions(row.original)}</div>
        ),
      },
    ],
    [formatRecipientCount, renderRowActions, t],
  );

  const cards = useMemo<TableCards<AnnouncementSummary>>(
    () => ({
      render: (item) => {
        const displayTime = formatDateTime(item.startedAt ?? item.scheduledAt);
        return (
          <ListCard
            title={
              <ListCardTitleLink href={`/announcements/${item.id}`} linkComponent={Link}>
                {item.title}
              </ListCardTitleLink>
            }
            actions={renderRowActions(item)}
            status={<AnnouncementStatusChip status={item.status} />}
            tags={<ListCardTag>{t(`audienceTypes.${item.audienceType}`)}</ListCardTag>}
            meta={[
              { label: t("list.columns.recipients"), value: formatRecipientCount(item) },
              {
                label: item.startedAt ? t("list.timeStartedLabel") : t("list.timeScheduledLabel"),
                value: displayTime,
              },
              {
                label: t("list.columns.author"),
                value: item.createdByName || t("detail.unknownAuthor"),
              },
            ]}
          />
        );
      },
    }),
    [formatRecipientCount, renderRowActions, t],
  );

  const filterOptions = useMemo(
    () =>
      STATUS_FILTER_OPTIONS.map((value) => ({
        value,
        label: value === "ALL" ? t("list.filterAll") : t(`statuses.${value}`),
      })),
    [t],
  );

  const items = listQuery.data?.items ?? [];
  const totalItems = listQuery.data?.totalItems ?? 0;
  const totalPages = Math.max(1, listQuery.data?.totalPages ?? 1);
  const isInitialLoading = listQuery.isLoading && !listQuery.data;
  const isRefreshing = listQuery.isFetching && Boolean(listQuery.data);

  const cancelDialogOpen = cancelState.stage !== "closed";
  const cancelBusy =
    (cancelState.stage === "confirming" && cancelState.submitting) ||
    (cancelState.stage === "conflict" && cancelState.reloading);
  const cancelDialogTone = cancelState.stage === "confirming" ? "danger" : "primary";
  const cancelDialogConfirmLabel =
    cancelState.stage === "conflict"
      ? t("actions.reload")
      : cancelState.stage === "unavailable"
        ? t("actions.view")
        : t("cancelDialog.confirm");
  const cancelDialogCancelLabel =
    cancelState.stage === "confirming" ? t("actions.keepScheduled") : t("actions.close");
  const cancelDialogError =
    cancelState.stage === "confirming"
      ? cancelState.error
      : cancelState.stage === "conflict"
        ? (cancelState.reloadError ?? tErrors(cancelState.code))
        : cancelState.stage === "unavailable"
          ? cancelState.message
          : null;

  return (
    <div className="flex flex-col gap-5">
      <PageHeader
        title={t("list.title")}
        actions={
          canModify ? (
            <Button asChild>
              <Link href="/announcements/new">
                <Plus aria-hidden className="size-4" />
                {t("actions.create")}
              </Link>
            </Button>
          ) : undefined
        }
      />

      <Card padding="md">
        <StatusFilterTabs
          legend={t("list.filterLegend")}
          options={filterOptions}
          value={status}
          onChange={(nextStatus) => updateFilters({ status: nextStatus })}
        />
      </Card>

      {listQuery.isError && !listQuery.data ? (
        <Card>
          <EmptyState
            icon={<AlertTriangle />}
            title={t("list.errorTitle")}
            description={t("list.errorDescription")}
            action={
              <Button variant="secondary" onClick={() => void listQuery.refetch()}>
                {t("actions.retry")}
              </Button>
            }
          />
        </Card>
      ) : (
        <Card padding="none" className="overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3">
            <div className="text-body font-medium text-text tabular-nums">
              {t("list.totalCount", { count: totalItems })}
            </div>
            <div className="text-caption text-text-muted">{t("list.sortNote")}</div>
          </div>

          <Table
            aria-label={t("list.title")}
            data={items}
            columns={columns}
            cards={cards}
            loading={isInitialLoading}
            refreshing={isRefreshing}
            getRowId={(row) => row.id}
            rowHref={(row) => `/announcements/${row.id}`}
            empty={
              <EmptyState
                icon={<Megaphone />}
                title={t("list.emptyTitle")}
                description={
                  status !== "ALL"
                    ? t("list.emptyFilteredDescription")
                    : t("list.emptyDescription")
                }
                action={
                  status !== "ALL" ? (
                    <Button variant="secondary" onClick={() => replaceFilters(DEFAULT_FILTERS)}>
                      {t("actions.clearFilter")}
                    </Button>
                  ) : canModify ? (
                    <Button asChild>
                      <Link href="/announcements/new">
                        <Plus aria-hidden className="size-4" />
                        {t("actions.create")}
                      </Link>
                    </Button>
                  ) : undefined
                }
              />
            }
          />

          {totalPages > 1 && (
            <div className="border-t border-border px-4 py-3">
              <Pagination
                page={page}
                total={totalItems}
                pageSize={PAGE_SIZE}
                onPageChange={(nextPage) => updateFilters({ page: nextPage })}
              />
            </div>
          )}
        </Card>
      )}

      <ConfirmDialog
        open={cancelDialogOpen}
        onOpenChange={(open) => {
          if (!open && !cancelBusy) {
            setCancelState({ stage: "closed" });
          }
        }}
        title={t("cancelDialog.title")}
        description={
          cancelState.stage === "closed" ? (
            ""
          ) : (
            <AnnouncementCancelSummary
              detail={cancelState.detail}
              showHint={cancelState.stage === "confirming"}
            />
          )
        }
        confirmLabel={cancelDialogConfirmLabel}
        cancelLabel={cancelDialogCancelLabel}
        tone={cancelDialogTone}
        loading={cancelBusy}
        error={cancelDialogError}
        onConfirm={() => void handleConfirmCancel()}
      />
    </div>
  );
}
