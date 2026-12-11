"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useQuery } from "@tanstack/react-query";
import {
  Button,
  Card,
  EmptyState,
  formatDateTime,
  ListCard,
  Pagination,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { History } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useCallback, useMemo } from "react";
import { type AuditEvent, type UsersApiDeps, USERS_QUERY_KEYS } from "../api";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { resolveAuditActionLabel, useAuditActionLabels } from "@/lib/audit-labels";
import { useListUrlState } from "@/lib/list-url-state";

const PAGE_SIZE = 20;

interface HistoryTabState {
  page: number;
}

function parseHistoryTabState(search: string): HistoryTabState {
  const raw = Number.parseInt(new URLSearchParams(search).get("historyPage") ?? "", 10);
  return { page: Number.isFinite(raw) && raw > 0 ? raw : 1 };
}

function serializeHistoryTabState(state: HistoryTabState, baseSearch = ""): string {
  const params = new URLSearchParams(baseSearch);
  if (state.page > 1) params.set("historyPage", String(state.page));
  else params.delete("historyPage");
  return params.toString();
}

export interface UserHistoryTabProps {
  userId: string;
  listUserAuditEvents: UsersApiDeps["listUserAuditEvents"];
}

export function UserHistoryTab({ userId, listUserAuditEvents }: UserHistoryTabProps) {
  const t = useTranslations("users");
  const common = useTranslations("common");
  const format = useFormatter();
  const { state: historyState, update: updateHistoryState } = useListUrlState<HistoryTabState>({
    parse: parseHistoryTabState,
    serialize: serializeHistoryTabState,
    remember: false,
  });
  const page = historyState.page;

  const queryParams = useMemo(
    () => ({
      page: page - 1,
      size: PAGE_SIZE,
      sort: "occurredAt,desc",
    }),
    [page],
  );

  const historyQuery = useQuery({
    queryKey: USERS_QUERY_KEYS.audit(userId, queryParams),
    queryFn: () => listUserAuditEvents(userId, queryParams),
    placeholderData: keepPreviousWhileSameScope(USERS_QUERY_KEYS.audit(userId, queryParams)),
  });

  const actionLabels = useAuditActionLabels();

  /** Tên hành động hiển thị từ nguồn dùng chung; mã lạ dự phòng dạng dễ đọc. */
  const actionLabel = useCallback(
    (action: string) => resolveAuditActionLabel(action, actionLabels),
    [actionLabels],
  );

  const columns = useMemo<ColumnDef<AuditEvent>[]>(
    () => [
      {
        id: "occurredAt",
        header: t("history.occurredAt"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text-secondary tabular-nums">
            {formatDateTime(row.original.occurredAt, { fallback: "—" })}
          </span>
        ),
      },
      {
        id: "actor",
        header: t("history.actor"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="font-medium whitespace-nowrap text-text">
            {row.original.actorUsername ?? t("history.systemActor")}
          </span>
        ),
      },
      {
        id: "action",
        header: t("history.action"),
        enableSorting: false,
        cell: ({ row }) => <span className="block min-w-40 text-text">{actionLabel(row.original.action)}</span>,
      },
      {
        id: "outcome",
        header: t("history.outcome"),
        enableSorting: false,
        cell: ({ row }) => <OutcomeChip outcome={row.original.outcome} />,
      },
      {
        id: "reason",
        header: t("history.reason"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="block min-w-48 text-text-secondary">{row.original.reason ?? "—"}</span>
        ),
      },
    ],
    [t, actionLabel],
  );

  /**
   * Khung hẹp (dưới 640px): mỗi sự kiện một thẻ, hành động là tiêu đề, thời gian ở dòng phụ, kết quả là chip
   * trạng thái, người thực hiện và lý do ở dòng thông tin thêm. Sự kiện không có trang chi tiết nên tiêu đề là chữ.
   */
  const cards = useMemo<TableCards<AuditEvent>>(
    () => ({
      render: (event) => (
        <ListCard
          title={actionLabel(event.action)}
          caption={formatDateTime(event.occurredAt, { fallback: "—" })}
          status={<OutcomeChip outcome={event.outcome} />}
          meta={[
            { label: t("history.actor"), value: event.actorUsername ?? t("history.systemActor") },
            Boolean(event.reason) && { label: t("history.reason"), value: event.reason },
          ]}
        />
      ),
    }),
    [t, actionLabel],
  );

  const items = historyQuery.data?.items ?? [];
  const totalItems = historyQuery.data?.totalItems ?? 0;

  return (
    <Card padding="none" className="overflow-hidden">
      <Table
        aria-label={t("history.tableAriaLabel")}
        columns={columns}
        data={items}
        getRowId={(row) => row.id}
        loading={historyQuery.isLoading}
        refreshing={historyQuery.isPlaceholderData}
        cards={cards}
        error={
          historyQuery.isError ? (
            <EmptyState
              icon={<History />}
              title={t("history.errorTitle")}
              description={t("history.errorDescription")}
              action={
                <Button variant="secondary" onClick={() => void historyQuery.refetch()}>
                  {common("retry")}
                </Button>
              }
            />
          ) : undefined
        }
        empty={
          <EmptyState
            icon={<History />}
            title={t("history.emptyTitle")}
            description={t("history.emptyDescription")}
          />
        }
      />

      {totalItems > 0 && (
        <div className="border-t border-border px-4 py-3">
          <Pagination
            page={page}
            pageSize={PAGE_SIZE}
            total={totalItems}
            onPageChange={(nextPage) => updateHistoryState({ page: nextPage })}
            labels={{
              nav: t("history.paginationNav"),
              previous: t("list.paginationPrevious"),
              next: t("list.paginationNext"),
              rowsPerPage: t("list.paginationRowsPerPage"),
              page: (pageNum) => t("list.paginationPage", { page: format.number(pageNum) }),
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
  );
}

function OutcomeChip({ outcome }: { outcome: AuditEvent["outcome"] }) {
  const t = useTranslations("users");
  return (
    <StatusChip tone={outcome === "SUCCESS" ? "success" : "danger"}>{t(`history.outcomes.${outcome}`)}</StatusChip>
  );
}
