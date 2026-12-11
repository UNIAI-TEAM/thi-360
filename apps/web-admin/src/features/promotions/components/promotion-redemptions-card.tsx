"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  EmptyState,
  FormField,
  Input,
  ListCard,
  Pagination,
  StatusChip,
  type StatusTone,
  Table,
  type TableCards,
  cn,
  focusRing,
} from "@thi360/ui";
import { Search, Ticket, WifiOff, X } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo } from "react";

import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { FILTER_FORM, FILTER_SEARCH } from "@/features/users/components/list-filters";

import { formatPromotionDateTime } from "../datetime";
import { resolvePromotionErrorMessage } from "../errors";
import { formatVnd } from "../format";
import type {
  PromotionDetail,
  PromotionRedemptionView,
  RedemptionStateFilter,
} from "../types";

const REDEMPTION_FILTERS: readonly RedemptionStateFilter[] = [
  "ALL",
  "CONFIRMED",
  "RESERVED",
  "RELEASED",
];

const REDEMPTION_TONE: Record<PromotionRedemptionView["state"], StatusTone> = {
  CONFIRMED: "success",
  RESERVED: "info",
  RELEASED: "neutral",
};

export function PromotionRedemptionsCard({
  redemptions,
  page,
  onPageChange,
  stateFilter,
  onStateFilterChange,
  searchInput,
  debouncedQ,
  onSearchInputChange,
  onClearFilters,
  refreshing,
  error,
  isOffline = false,
  onRetry,
}: {
  redemptions: PromotionDetail["redemptions"];
  page: number;
  onPageChange: (nextPage: number) => void;
  stateFilter: RedemptionStateFilter;
  onStateFilterChange: (nextState: RedemptionStateFilter) => void;
  searchInput: string;
  debouncedQ: string;
  onSearchInputChange: (nextQ: string) => void;
  onClearFilters: () => void;
  refreshing: boolean;
  error: unknown;
  isOffline?: boolean;
  onRetry: () => void;
}) {
  const t = useTranslations("promotions");
  const tErrors = useTranslations("promotions.errors");
  const locale = useLocale();

  const isFiltered = stateFilter !== "ALL" || debouncedQ.trim() !== "";

  const columns = useMemo<ColumnDef<PromotionRedemptionView>[]>(
    () => [
      {
        id: "student",
        header: t("redemptions.columns.student"),
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          const primary = item.fullName ?? item.username ?? item.userId.slice(0, 8);
          return (
            <div className="flex flex-col">
              <span data-exam-content className="font-medium text-text">
                {primary}
              </span>
              {item.username && (
                <span data-exam-content className="text-caption text-text-muted">
                  @{item.username}
                </span>
              )}
            </div>
          );
        },
      },
      {
        id: "orderCode",
        header: t("redemptions.columns.orderCode"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="text-caption wrap-anywhere text-text tabular-nums">
            {row.original.orderCode ?? row.original.orderId.slice(0, 8)}
          </span>
        ),
      },
      {
        id: "discountVnd",
        header: t("redemptions.columns.discountVnd"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="font-medium text-text tabular-nums">
            -{formatVnd(row.original.discountVnd, locale)}
          </span>
        ),
      },
      {
        id: "state",
        header: t("redemptions.columns.state"),
        enableSorting: false,
        cell: ({ row }) => (
          <StatusChip tone={REDEMPTION_TONE[row.original.state]}>
            {t(`redemptions.statusLabels.${row.original.state}`)}
          </StatusChip>
        ),
      },
      {
        id: "timestamp",
        header: t("redemptions.columns.timestamp"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-caption text-text-secondary tabular-nums">
            {formatPromotionDateTime(row.original.createdAt, locale)}
          </span>
        ),
      },
    ],
    [locale, t],
  );

  const cards = useMemo<TableCards<PromotionRedemptionView>>(
    () => ({
      render: (item) => {
        const studentLabel = item.fullName ?? item.username ?? item.userId.slice(0, 8);
        return (
          <ListCard
            title={<span data-exam-content>{studentLabel}</span>}
            caption={item.username ? <span data-exam-content>@{item.username}</span> : undefined}
            status={
              <StatusChip tone={REDEMPTION_TONE[item.state]}>
                {t(`redemptions.statusLabels.${item.state}`)}
              </StatusChip>
            }
            meta={[
              { label: t("redemptions.columns.orderCode"), value: item.orderCode ?? item.orderId.slice(0, 8) },
              { label: t("redemptions.columns.discountVnd"), value: `-${formatVnd(item.discountVnd, locale)}` },
              {
                label: t("redemptions.columns.timestamp"),
                value: formatPromotionDateTime(item.createdAt, locale),
              },
            ]}
          />
        );
      },
    }),
    [locale, t],
  );

  const errorNode =
    isOffline || error ? (
      <EmptyState
        headingLevel={3}
        icon={isOffline ? <WifiOff /> : undefined}
        title={isOffline ? t("list.offlineTitle") : t("redemptions.errorTitle")}
        description={
          isOffline ? t("list.offlineDescription") : resolvePromotionErrorMessage(error, tErrors)
        }
        action={
          <div className="flex flex-wrap items-center justify-center gap-2">
            <Button variant="secondary" onClick={onRetry}>
              {t("actions.retry")}
            </Button>
            {isFiltered && (
              <Button variant="secondary" onClick={onClearFilters}>
                {t("actions.clearFilters")}
              </Button>
            )}
          </div>
        }
      />
    ) : undefined;

  const emptyNode = isFiltered ? (
    <EmptyState
      headingLevel={3}
      icon={<Search />}
      title={t("redemptions.emptyFilteredTitle")}
      description={t("redemptions.emptyFilteredDescription")}
      action={
        <Button variant="secondary" onClick={onClearFilters}>
          {t("actions.clearFilters")}
        </Button>
      }
    />
  ) : (
    <EmptyState
      headingLevel={3}
      icon={<Ticket />}
      title={t("redemptions.emptyNeverUsedTitle")}
      description={t("redemptions.emptyNeverUsedDescription")}
    />
  );

  return (
    <Card className="overflow-hidden p-0">
      <div className="@container flex flex-col gap-3 border-b border-border p-5">
        <div className="flex flex-col gap-1">
          <h2 className="text-title font-semibold text-text">{t("redemptions.title")}</h2>
          <p className="text-caption text-text-muted">{t("redemptions.description")}</p>
        </div>

        <StatusFilterTabs
          legend={t("redemptions.columns.state")}
          options={REDEMPTION_FILTERS.map((option) => ({
            value: option,
            label: t(`redemptions.filters.${option}`),
          }))}
          value={stateFilter}
          onChange={onStateFilterChange}
        />

        <div className={FILTER_FORM}>
          <FormField label={t("list.searchLabel")} className={FILTER_SEARCH}>
            {(controlProps) => (
              <div className="relative">
                <Input
                  {...controlProps}
                  type="search"
                  leadingIcon={<Search />}
                  value={searchInput}
                  onChange={(event) => onSearchInputChange(event.target.value)}
                  placeholder={t("redemptions.searchPlaceholder")}
                  className={cn(searchInput && "pr-9")}
                />
                {searchInput && (
                  <button
                    type="button"
                    aria-label={t("actions.clearSearch")}
                    onClick={() => onSearchInputChange("")}
                    className={cn(
                      "absolute top-1/2 right-2 inline-flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-text-muted hover:bg-subtle hover:text-text pointer-coarse:after:absolute pointer-coarse:after:-inset-2",
                      focusRing,
                    )}
                  >
                    <X aria-hidden className="size-4" />
                  </button>
                )}
              </div>
            )}
          </FormField>
        </div>
      </div>

      <Table
        columns={columns}
        data={redemptions.items}
        getRowId={(row) => row.id}
        refreshing={refreshing}
        error={errorNode}
        empty={emptyNode}
        cards={cards}
        aria-label={t("redemptions.title")}
      />

      {!errorNode && redemptions.totalItems > redemptions.size && (
        <div className="border-t border-border p-4">
          <Pagination
            page={page}
            pageSize={redemptions.size}
            total={redemptions.totalItems}
            onPageChange={onPageChange}
          />
        </div>
      )}
    </Card>
  );
}
