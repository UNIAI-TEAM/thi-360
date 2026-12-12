"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  EmptyState,
  FormField,
  Input,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  LiveStatus,
  PageHeader,
  Pagination,
  Select,
  Table,
  type TableCards,
  StatusChip,
  cn,
  focusRing,
  formatDateTime,
} from "@thi360/ui";
import { Plus, Search, Tag, WifiOff, X } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useDebouncedSearch, useListUrlState } from "@/lib/list-url-state";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";

import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { usePermissions } from "@/features/session/session-provider";
import { FILTER_FORM, FILTER_SEARCH, FILTER_SELECT } from "@/features/users/components/list-filters";

import { resolvePromotionErrorMessage } from "../errors";
import { formatDiscountSummary } from "../format";
import { usePromotionsListQuery } from "../queries";
import type { PromotionKind, PromotionKindFilter, PromotionStateFilter, PromotionSummary } from "../types";
import { PromotionCapWarningInline } from "./promotion-cap-warning-inline";
import { PromotionRowActions } from "./promotion-row-actions";
import { PromotionStatusChip } from "./promotion-status-chip";

const PAGE_SIZE = 20;
const KIND_FILTER_OPTIONS: readonly PromotionKindFilter[] = ["ALL", "AUTO", "VOUCHER"];
const STATE_FILTER_OPTIONS: readonly PromotionStateFilter[] = [
  "ALL",
  "RUNNING",
  "UPCOMING",
  "ENDED",
  "STOPPED",
];

/**
 * Ẩn cột phụ theo bề rộng vùng chứa (DESIGN.md mục 5.9): dưới 68rem (1280px có sidebar) ẩn Phạm vi & đối tượng
 * và tóm tắt ở cột đầu; dưới 52rem ẩn thêm Hiệu lực.
 */
const DROP_LOW_PRIORITY_COLUMNS = [
  "@container",
  "@max-[68rem]:[&_:is(th,td):has([data-col=scopeAndAudience])]:hidden",
  "@max-[52rem]:[&_:is(th,td):has([data-col=period])]:hidden",
].join(" ");

function parseInitialKind(raw: string | null): PromotionKindFilter {
  return raw === "AUTO" || raw === "VOUCHER" ? raw : "ALL";
}

function PromotionKindChip({ kind }: { kind: PromotionKind }) {
  const t = useTranslations("promotions.kinds");
  return <StatusChip tone={kind === "AUTO" ? "info" : "neutral"}>{t(kind)}</StatusChip>;
}

function parseInitialStateFilter(raw: string | null): PromotionStateFilter {
  if (raw === "UPCOMING" || raw === "RUNNING" || raw === "ENDED" || raw === "STOPPED") {
    return raw;
  }
  return "ALL";
}

function parseInitialPage(raw: string | null): number {
  const num = raw ? Number(raw) : 1;
  return Number.isSafeInteger(num) && num >= 1 ? num : 1;
}

const PROMOTION_FILTER_PARAMS = ["kind", "state", "q", "page"] as const;

interface PromotionListFilters {
  kind: PromotionKindFilter;
  state: PromotionStateFilter;
  q: string;
  page: number;
}

const DEFAULT_PROMOTION_FILTERS: PromotionListFilters = {
  kind: "ALL",
  state: "ALL",
  q: "",
  page: 1,
};

function parsePromotionFilters(search: string): PromotionListFilters {
  const sp = new URLSearchParams(search);
  return {
    kind: parseInitialKind(sp.get("kind")),
    state: parseInitialStateFilter(sp.get("state")),
    q: sp.get("q")?.trim() ?? "",
    page: parseInitialPage(sp.get("page")),
  };
}

function serializePromotionFilters(filters: PromotionListFilters, baseSearch = ""): string {
  const next = new URLSearchParams(baseSearch);
  for (const key of PROMOTION_FILTER_PARAMS) next.delete(key);
  if (filters.kind !== "ALL") next.set("kind", filters.kind);
  if (filters.state !== "ALL") next.set("state", filters.state);
  if (filters.q.trim()) next.set("q", filters.q.trim());
  if (filters.page > 1) next.set("page", String(filters.page));
  return next.toString();
}

function applyPromotionFiltersPatch(
  current: PromotionListFilters,
  patch: Partial<PromotionListFilters>,
): PromotionListFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

export function PromotionListView() {
  const t = useTranslations("promotions");
  const tErrors = useTranslations("promotions.errors");
  const locale = useLocale();
  const { can } = usePermissions();
  const canModify = can("PROMOTION.MODIFY");

  const {
    state: filters,
    update: updateFilters,
    replace: replaceFilters,
  } = useListUrlState<PromotionListFilters>({
    listPath: "/promotions",
    parse: parsePromotionFilters,
    serialize: serializePromotionFilters,
    applyPatch: applyPromotionFiltersPatch,
  });

  const { kind, state: stateFilter, q: debouncedQ, page } = filters;
  const commitSearch = useCallback((q: string) => updateFilters({ q }), [updateFilters]);
  const searchField = useDebouncedSearch(debouncedQ, commitSearch);
  const searchInput = searchField.value;

  const [liveMessage, setLiveMessage] = useState<string>("");
  const [deleteFocusSeq, setDeleteFocusSeq] = useState(0);
  const searchInputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (deleteFocusSeq > 0) {
      searchInputRef.current?.focus();
    }
  }, [deleteFocusSeq]);

  const handleSearchChange = (nextValue: string) => {
    setLiveMessage("");
    searchField.onChange(nextValue);
  };

  const listQuery = usePromotionsListQuery({
    kind,
    stateFilter,
    q: debouncedQ,
    page: page - 1,
    size: PAGE_SIZE,
  });
  const refetchList = listQuery.refetch;
  const isOffline =
    listQuery.fetchStatus === "paused" && (listQuery.isPlaceholderData || !listQuery.data);

  const maxPage =
    !isOffline && listQuery.data && !listQuery.isPlaceholderData
      ? Math.max(1, Math.ceil(listQuery.data.totalItems / PAGE_SIZE))
      : null;

  useEffect(() => {
    if (maxPage !== null && page > maxPage) {
      updateFilters({ page: maxPage });
    }
  }, [maxPage, page, updateFilters]);

  const handleKindFilterChange = (nextKind: PromotionKindFilter) => {
    setLiveMessage("");
    updateFilters({ kind: nextKind, q: searchField.flush() });
  };

  const handleStateFilterChange = (nextState: PromotionStateFilter) => {
    setLiveMessage("");
    updateFilters({ state: nextState, q: searchField.flush() });
  };

  const handleClearFilters = () => {
    setLiveMessage("");
    searchField.reset();
    replaceFilters(DEFAULT_PROMOTION_FILTERS);
  };

  const handlePageChange = (nextPage: number) => {
    setLiveMessage("");
    updateFilters({ page: nextPage });
  };

  const handleMutationConflict = useCallback(() => {
    void refetchList();
  }, [refetchList]);

  const handleRowDeleted = useCallback(() => {
    setDeleteFocusSeq((seq) => seq + 1);
  }, []);

  const scopeSummaryText = useCallback(
    (item: PromotionSummary) => {
      if (item.scope === "EXAM") return t("list.scopeSummary.EXAM");
      if (item.scope === "EXAM_KIND") return t("list.scopeSummary.EXAM_KIND");
      if (item.scope === "BUNDLE") return t("list.scopeSummary.BUNDLE");
      return t("list.scopeSummary.ALL");
    },
    [t],
  );

  const audienceSummaryText = useCallback(
    (item: PromotionSummary) => {
      if (item.kind === "AUTO") return t("list.audienceSummary.ALL");
      if (item.audience === "NEW_ACCOUNT") return t("list.audienceSummary.NEW_ACCOUNT");
      if (item.audience === "SELECTED") return t("list.audienceSummary.SELECTED");
      return t("list.audienceSummary.ALL");
    },
    [t],
  );

  const columns = useMemo<ColumnDef<PromotionSummary>[]>(() => {
    const baseCols: ColumnDef<PromotionSummary>[] = [
      {
        id: "nameAndCode",
        header: t("list.columns.nameAndCode"),
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          const summaryParts = [
            scopeSummaryText(item),
            ...(item.kind === "VOUCHER" ? [audienceSummaryText(item)] : []),
          ];
          return (
            <div className="flex min-w-40 max-w-[13rem] flex-col gap-0.5 py-1">
              <Link
                href={`/promotions/${item.id}`}
                className={cn("font-semibold text-primary-text hover:underline", focusRing)}
              >
                <span data-exam-content className="line-clamp-2 wrap-anywhere">
                  {item.name}
                </span>
              </Link>
              {item.code && (
                <span data-exam-content className="text-caption wrap-anywhere text-text-muted tabular-nums">
                  {item.code}
                </span>
              )}
              <span className="hidden text-caption text-text-muted @max-[68rem]:block">
                {summaryParts.join(" · ")}
              </span>
              <PromotionCapWarningInline warnings={item.capWarnings} />
            </div>
          );
        },
      },
      {
        id: "kind",
        header: t("list.columns.kind"),
        enableSorting: false,
        cell: ({ row }) => <PromotionKindChip kind={row.original.kind} />,
      },
      {
        id: "discount",
        header: t("list.columns.discount"),
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          return (
            <div className="flex max-w-[8rem] flex-col gap-0.5 tabular-nums">
              <span className="font-medium text-text">
                {formatDiscountSummary(
                  item.discountType,
                  item.discountValue,
                  item.maxDiscountVnd,
                  locale,
                  (k, v) => t(`discountLabels.${k}`, v),
                )}
              </span>
              {item.perUserLimit != null && (
                <span className="text-caption text-text-muted">
                  {t(
                    item.kind === "AUTO"
                      ? "discountLabels.perUserUnit"
                      : "discountLabels.perUserOnce",
                    { limit: item.perUserLimit },
                  )}
                </span>
              )}
            </div>
          );
        },
      },
      {
        id: "scopeAndAudience",
        header: () => <span data-col="scopeAndAudience">{t("list.columns.scopeAndAudience")}</span>,
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          return (
            <div data-col="scopeAndAudience" className="flex min-w-28 flex-col gap-0.5">
              <span className="text-body text-text">{scopeSummaryText(item)}</span>
              {item.kind === "VOUCHER" && (
                <span className="text-caption text-text-muted">{audienceSummaryText(item)}</span>
              )}
            </div>
          );
        },
      },
      {
        id: "period",
        header: () => <span data-col="period">{t("list.columns.period")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <div
            data-col="period"
            className="flex flex-col gap-0.5 whitespace-nowrap text-caption text-text-secondary tabular-nums"
          >
            <span>{formatDateTime(row.original.startsAt)}</span>
            <span className="text-text-muted">{formatDateTime(row.original.endsAt)}</span>
          </div>
        ),
      },
      {
        id: "used",
        header: t("list.columns.used"),
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          return (
            <span className="block max-w-[6.5rem] text-text tabular-nums">
              {item.totalLimit != null
                ? t("detail.metrics.usageWithLimit", { used: item.usedCount, limit: item.totalLimit })
                : t("detail.metrics.usageWithoutLimit", { used: item.usedCount })}
            </span>
          );
        },
      },
      {
        id: "status",
        header: t("list.columns.status"),
        enableSorting: false,
        cell: ({ row }) => (
          <PromotionStatusChip status={row.original.status} state={row.original.state} />
        ),
      },
    ];

    if (canModify) {
      baseCols.push({
        id: "actions",
        header: () => <span className="block text-right">{t("list.columns.actions")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <PromotionRowActions
            promotion={row.original}
            onAnnounce={setLiveMessage}
            onMutationConflict={handleMutationConflict}
            onDeleted={handleRowDeleted}
          />
        ),
      });
    }

    return baseCols;
  }, [
    audienceSummaryText,
    canModify,
    handleMutationConflict,
    handleRowDeleted,
    locale,
    scopeSummaryText,
    t,
  ]);

  const cards = useMemo<TableCards<PromotionSummary>>(
    () => ({
      render: (item) => (
        <ListCard
          title={
            <ListCardTitleLink linkComponent={Link} href={`/promotions/${item.id}`}>
              <span data-exam-content>{item.name}</span>
            </ListCardTitleLink>
          }
          caption={item.code ? <span data-exam-content className="tabular-nums">{item.code}</span> : undefined}
          status={<PromotionStatusChip status={item.status} state={item.state} />}
          tags={
            <>
              <ListCardTag>{t(`kinds.${item.kind}`)}</ListCardTag>
              <ListCardTag>
                {formatDiscountSummary(
                  item.discountType,
                  item.discountValue,
                  item.maxDiscountVnd,
                  locale,
                  (k, v) => t(`discountLabels.${k}`, v),
                )}
              </ListCardTag>
              <ListCardTag>{scopeSummaryText(item)}</ListCardTag>
              {item.kind === "VOUCHER" && <ListCardTag>{audienceSummaryText(item)}</ListCardTag>}
            </>
          }
          actions={
            canModify ? (
              <PromotionRowActions
                promotion={item}
                onAnnounce={setLiveMessage}
                onMutationConflict={handleMutationConflict}
                onDeleted={handleRowDeleted}
              />
            ) : undefined
          }
          meta={[
            {
              label: t("list.columns.used"),
              value:
                item.totalLimit != null
                  ? t("detail.metrics.usageWithLimit", { used: item.usedCount, limit: item.totalLimit })
                  : t("detail.metrics.usageWithoutLimit", { used: item.usedCount }),
            },
            {
              label: t("list.columns.period"),
              value: `${formatDateTime(item.startsAt)} - ${formatDateTime(item.endsAt)}`,
            },
          ]}
        >
          <PromotionCapWarningInline warnings={item.capWarnings} />
        </ListCard>
      ),
    }),
    [
      audienceSummaryText,
      canModify,
      handleMutationConflict,
      handleRowDeleted,
      locale,
      scopeSummaryText,
      t,
    ],
  );

  const items = isOffline ? [] : (listQuery.data?.items ?? []);
  const totalItems = isOffline ? 0 : (listQuery.data?.totalItems ?? 0);
  const kindFilterOptions = KIND_FILTER_OPTIONS.map((option) => ({
    value: option,
    label: t(`list.kindFilters.${option}`),
  }));
  const stateFilterOptions = STATE_FILTER_OPTIONS.map((option) => ({
    value: option,
    label: t(`list.stateFilters.${option}`),
  }));
  const isFiltered = kind !== "ALL" || stateFilter !== "ALL" || debouncedQ.trim() !== "";

  const statusAnnouncement = liveMessage
    ? liveMessage
    : listQuery.isLoading || listQuery.isPlaceholderData || listQuery.isError || isOffline
      ? ""
      : t("list.summaryCount", { total: totalItems });

  const errorNode = isOffline ? (
    <EmptyState
      icon={<WifiOff />}
      title={t("list.offlineTitle")}
      description={t("list.offlineDescription")}
      action={
        <Button variant="secondary" onClick={() => void refetchList()}>
          {t("actions.retry")}
        </Button>
      }
    />
  ) : listQuery.isError ? (
    <EmptyState
      title={t("list.errorTitle")}
      description={resolvePromotionErrorMessage(listQuery.error, tErrors)}
      action={
        <Button variant="secondary" onClick={() => void refetchList()}>
          {t("actions.retry")}
        </Button>
      }
    />
  ) : undefined;

  const createCtaLabel = kind === "VOUCHER" ? t("actions.createVoucher") : t("actions.create");
  const createHref = kind === "ALL" ? "/promotions/new" : `/promotions/new?kind=${kind}`;

  const emptyNode = isFiltered ? (
    <EmptyState
      icon={<Search />}
      title={t("list.emptyFilteredTitle")}
      description={t("list.emptyFilteredDescription")}
      action={
        <Button variant="secondary" onClick={handleClearFilters}>
          {t("actions.clearFilters")}
        </Button>
      }
    />
  ) : (
    <EmptyState
      icon={<Tag />}
      title={t("list.emptyTitle")}
      description={t("list.emptyDescription")}
      action={
        canModify ? (
          <Button asChild>
            <Link href={createHref}>
              <Plus />
              <span>{createCtaLabel}</span>
            </Link>
          </Button>
        ) : undefined
      }
    />
  );

  const tablePanel = (
    <Card className="overflow-hidden p-0">
      <div className="@container flex flex-col gap-3 border-b border-border p-4">
        <StatusFilterTabs
          legend={t("list.stateGroupAria")}
          options={stateFilterOptions}
          value={stateFilter}
          onChange={handleStateFilterChange}
        />

        <div className={FILTER_FORM}>
          <FormField label={t("list.searchLabel")} className={FILTER_SEARCH}>
            {(controlProps) => (
              <div className="relative">
                <Input
                  {...controlProps}
                  ref={searchInputRef}
                  type="search"
                  leadingIcon={<Search />}
                  value={searchInput}
                  onChange={(event) => handleSearchChange(event.target.value)}
                  placeholder={t("list.searchPlaceholder")}
                  className={cn(searchInput && "pr-9")}
                />
                {searchInput && (
                  <button
                    type="button"
                    aria-label={t("actions.clearSearch")}
                    onClick={() => handleSearchChange("")}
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

          <FormField label={t("list.columns.kind")} className={cn(FILTER_SELECT, "@3xl:max-w-64 @3xl:min-w-44")}>
            {(controlProps) => (
              <Select
                {...controlProps}
                name="kind"
                options={kindFilterOptions}
                value={kind}
                onValueChange={(value) => handleKindFilterChange(parseInitialKind(value))}
              />
            )}
          </FormField>
        </div>

        {!listQuery.isLoading && !listQuery.isError && !isOffline && (
          <p className="text-caption text-text-muted tabular-nums">
            {t("list.summaryCount", { total: totalItems })}
          </p>
        )}
      </div>

      <div className={DROP_LOW_PRIORITY_COLUMNS}>
        <Table
          columns={columns}
          data={items}
          getRowId={(row) => row.id}
          rowHref={(row) => `/promotions/${row.id}`}
          loading={listQuery.isLoading}
          loadingRows={PAGE_SIZE}
          refreshing={listQuery.isFetching && !listQuery.isLoading && !isOffline}
          error={errorNode}
          empty={emptyNode}
          cards={cards}
          stickyColumns={canModify ? { start: true, end: true } : { start: true }}
          aria-label={t("list.title")}
        />
      </div>

      {!isOffline && !listQuery.isError && totalItems > PAGE_SIZE && (
        <div className="border-t border-border p-4">
          <Pagination
            page={page}
            pageSize={PAGE_SIZE}
            total={totalItems}
            onPageChange={handlePageChange}
          />
        </div>
      )}
    </Card>
  );

  return (
    <div className="flex flex-col gap-5">
      <PageHeader
        title={t("list.title")}
        description={t("list.description")}
        actions={
          canModify ? (
            <Button asChild>
              <Link href={createHref}>
                <Plus />
                <span>{createCtaLabel}</span>
              </Link>
            </Button>
          ) : undefined
        }
      />

      <LiveStatus message={statusAnnouncement} />

      {tablePanel}
    </div>
  );
}
