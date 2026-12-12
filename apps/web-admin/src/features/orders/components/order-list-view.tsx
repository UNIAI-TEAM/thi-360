"use client";

import {
  AlertCircle,
  Eye,
  ReceiptText,
  RefreshCw,
  RotateCcw,
  Search,
  SlidersHorizontal,
  Users,
} from "lucide-react";
import Link from "next/link";
import { useDebouncedSearch, useListUrlState } from "@/lib/list-url-state";
import { useLocale, useTranslations } from "next-intl";
import { type ComponentProps, Fragment, useCallback, useEffect, useId, useMemo, useState } from "react";

import {
  Badge,
  Button,
  Card,
  CollapsibleChevron,
  Combobox,
  DateField,
  EmptyState,
  ExpandablePanel,
  FormField,
  Input,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  LiveStatus,
  PageHeader,
  Pagination,
  Select,
  type SelectOption,
  Table,
  Tooltip,
  cn,
  focusRing,
  formatDateTime,
} from "@thi360/ui";

import { usePermissions, useSession } from "@/features/session/session-provider";
import { FILTER_FORM, FILTER_SEARCH } from "@/features/users/components/list-filters";

import { resolveOrderErrorMessage } from "../errors";
import {
  formatVnd,
  isValidVnCalendarDate,
  parseAllowedSort,
} from "../format";
import {
  useAdminBundlesForFilterQuery,
  useAdminExamsForFilterQuery,
  useAdminOrderAttentionQuery,
  useAdminOrdersListQuery,
  useOrderDerivedExamsForFilterQuery,
} from "../queries";
import type {
  AdminOrderSummary,
  AdminPaymentStatus,
  AdminRefundStatus,
  OrderAttentionType,
  OrdersListQueryParams,
  PaymentMethod,
} from "../types";
import { OrderAttentionStrip } from "./order-attention-strip";
import {
  OrderPaymentStatusChip,
  OrderRefundStatusChip,
  OrderStateChip,
} from "./order-status-chips";
import { ReconciliationStatus } from "./reconciliation-status";
import { useExamOptionContentMarker } from "./use-exam-option-content-marker";

const DEFAULT_PAGE_SIZE = 20;
const DEFAULT_SORT = "createdAt,desc";
const ORDER_SORT_FIELDS = new Set([
  "createdAt",
  "paidAt",
  "fulfilledAt",
  "amountDueVnd",
  "code",
  "state",
]);

/**
 * Hide low-priority columns when the table container is narrower than `@68rem` / `@54rem`
 * (e.g. 1280px viewport with 248px sidebar has ~967px card width) so all remaining columns
 * fit without slicing or colliding with the sticky action column (DESIGN.md 5.9).
 */
const DROP_LOW_PRIORITY_COLUMNS = [
  "@container",
  "@max-[68rem]:[&_:is(th,td):has([data-col=timestamps])]:hidden",
  "@max-[54rem]:[&_:is(th,td):has([data-col=refundStatus])]:hidden",
].join(" ");

const VALID_PAYMENT_STATUSES = new Set<AdminPaymentStatus>([
  "SUCCEEDED",
  "PENDING",
  "FAILED",
  "FREE",
]);
const VALID_REFUND_STATUSES = new Set<AdminRefundStatus>([
  "NONE",
  "IN_PROGRESS",
  "PARTIAL",
  "FULL",
]);
const VALID_PAYMENT_METHODS = new Set<PaymentMethod>(["VNPAY", "FREE"]);
const VALID_ATTENTION_TYPES = new Set<OrderAttentionType>([
  "LATE_SUCCESS_PENDING",
  "PAID_UNFULFILLED",
  "PAYMENT_UNKNOWN_OVER_24H",
  "DUPLICATE_UNREFUNDED",
  "NEEDS_REVIEW",
  "REFUND_UNKNOWN",
]);

const ORDER_FILTER_PARAMS = [
  "q",
  "examId",
  "collected",
  "productId",
  "from",
  "to",
  "paymentStatus",
  "refundStatus",
  "paymentMethod",
  "attention",
  "page",
  "size",
  "sort",
] as const;

const DEFAULT_ORDER_PARAMS: OrdersListQueryParams = {
  q: "",
  examId: "",
  fromDate: "",
  toDate: "",
  paymentStatus: "ALL",
  refundStatus: "ALL",
  paymentMethod: "ALL",
  attention: "",
  page: 0,
  size: DEFAULT_PAGE_SIZE,
  sort: DEFAULT_SORT,
};

function parseQueryParams(search: string): OrdersListQueryParams {
  const sp = new URLSearchParams(search);
  const q = sp.get("q") ?? "";
  const examId = sp.get("examId") ?? "";
  const rawFrom = sp.get("from") ?? "";
  const rawTo = sp.get("to") ?? "";
  const fromDate = rawFrom && isValidVnCalendarDate(rawFrom) ? rawFrom : "";
  const toDate = rawTo && isValidVnCalendarDate(rawTo) ? rawTo : "";

  const rawPaymentStatus = sp.get("paymentStatus") ?? "ALL";
  const paymentStatus = VALID_PAYMENT_STATUSES.has(rawPaymentStatus as AdminPaymentStatus)
    ? (rawPaymentStatus as AdminPaymentStatus)
    : "ALL";

  const rawRefundStatus = sp.get("refundStatus") ?? "ALL";
  const refundStatus = VALID_REFUND_STATUSES.has(rawRefundStatus as AdminRefundStatus)
    ? (rawRefundStatus as AdminRefundStatus)
    : "ALL";

  const rawPaymentMethod = sp.get("paymentMethod") ?? "ALL";
  const paymentMethod = VALID_PAYMENT_METHODS.has(rawPaymentMethod as PaymentMethod)
    ? (rawPaymentMethod as PaymentMethod)
    : "ALL";

  const rawAttention = sp.get("attention") ?? "";
  const attention = VALID_ATTENTION_TYPES.has(rawAttention as OrderAttentionType)
    ? (rawAttention as OrderAttentionType)
    : "";

  const rawPage = Number(sp.get("page") ?? "0");
  const page = Number.isInteger(rawPage) && rawPage >= 0 ? rawPage : 0;

  const rawSize = Number(sp.get("size") ?? String(DEFAULT_PAGE_SIZE));
  const size = Number.isInteger(rawSize) && rawSize >= 1 && rawSize <= 100 ? rawSize : DEFAULT_PAGE_SIZE;

  const sort = parseAllowedSort(sp.get("sort"), ORDER_SORT_FIELDS, DEFAULT_SORT);

  return {
    q,
    examId,
    ...(sp.get("collected") === "true" ? { collected: true } : {}),
    ...(sp.get("productId") ? { productId: sp.get("productId")! } : {}),
    fromDate,
    toDate,
    paymentStatus,
    refundStatus,
    paymentMethod,
    attention,
    page,
    size,
    sort,
  };
}

function buildSearchString(params: OrdersListQueryParams, baseSearch = ""): string {
  const next = new URLSearchParams(baseSearch);
  for (const key of ORDER_FILTER_PARAMS) next.delete(key);
  if (params.q.trim()) next.set("q", params.q.trim());
  if (params.examId) next.set("examId", params.examId);
  if (params.collected) next.set("collected", "true");
  if (params.productId) next.set("productId", params.productId);
  if (params.fromDate) next.set("from", params.fromDate);
  if (params.toDate) next.set("to", params.toDate);
  if (params.paymentStatus !== "ALL") next.set("paymentStatus", params.paymentStatus);
  if (params.refundStatus !== "ALL") next.set("refundStatus", params.refundStatus);
  if (params.paymentMethod !== "ALL") next.set("paymentMethod", params.paymentMethod);
  if (params.attention) next.set("attention", params.attention);
  if (params.page > 0) next.set("page", String(params.page));
  if (params.size !== DEFAULT_PAGE_SIZE) next.set("size", String(params.size));
  if (params.sort !== DEFAULT_SORT) next.set("sort", params.sort);
  return next.toString();
}

export function OrderListView() {
  const t = useTranslations("orders");
  const tErrors = useTranslations("orders.errors");
  const locale = useLocale();
  const permissions = usePermissions();
  const sessionState = useSession();

  const fromId = useId();
  const toId = useId();
  const productFilterId = useId();
  const examFilterId = useId();
  const advancedFiltersId = useId();
  const paymentStatusId = useId();
  const refundStatusId = useId();
  const paymentMethodId = useId();

  const {
    state: params,
    update: updateUrlParams,
    replace: replaceUrlParams,
  } = useListUrlState<OrdersListQueryParams>({
    listPath: "/orders",
    parse: parseQueryParams,
    serialize: buildSearchString,
  });

  const commitSearch = useCallback(
    (q: string) => updateUrlParams({ q, page: 0 }),
    [updateUrlParams],
  );
  const searchField = useDebouncedSearch(params.q, commitSearch);
  const searchInput = searchField.value;

  const isPlatformAdmin =
    sessionState.status === "ready" && sessionState.session.realm === "MASTER";
  const canViewExams = !permissions.isLoading && (isPlatformAdmin || permissions.can("EXAM.VIEW"));
  const adminExamsQuery = useAdminExamsForFilterQuery(canViewExams);
  const adminBundlesQuery = useAdminBundlesForFilterQuery(canViewExams);
  const derivedExamsQuery = useOrderDerivedExamsForFilterQuery(!permissions.isLoading && !canViewExams);

  const listQuery = useAdminOrdersListQuery(params);
  const attentionQuery = useAdminOrderAttentionQuery(true);

  const totalPages = listQuery.data?.totalPages ?? 0;
  useEffect(() => {
    if (listQuery.data && totalPages > 0 && params.page >= totalPages) {
      updateUrlParams({ page: Math.max(0, totalPages - 1) });
    }
  }, [listQuery.data, totalPages, params.page, updateUrlParams]);

  const examOptions: SelectOption[] = useMemo(() => {
    const source = canViewExams ? adminExamsQuery.data : derivedExamsQuery.data;
    const base: SelectOption[] = [
      { value: "__ALL__", label: t("filters.examAll"), textValue: t("filters.examAll") },
    ];
    for (const exam of source ?? []) {
      const display = exam.code ? `${exam.name} (${exam.code})` : exam.name;
      base.push({
        value: exam.id,
        label: <span data-exam-content>{display}</span>,
        textValue: display,
      });
    }
    if (params.examId && !base.some((opt) => opt.value === params.examId)) {
      base.push({
        value: params.examId,
        label: <span data-exam-content>{params.examId}</span>,
        textValue: params.examId,
      });
    }
    return base;
  }, [canViewExams, adminExamsQuery.data, derivedExamsQuery.data, params.examId, t]);

  const examSelectRef = useExamOptionContentMarker(
    examOptions.map((opt) => opt.value).join("|"),
  );

  const productOptions: SelectOption[] = useMemo(() => {
    const base: SelectOption[] = [
      {
        value: "__ALL__",
        label: t("lines.productFilterAll"),
        textValue: t("lines.productFilterAll"),
      },
    ];
    const seen = new Set<string>();
    const examSource = canViewExams ? adminExamsQuery.data : derivedExamsQuery.data;
    for (const exam of examSource ?? []) {
      if (seen.has(exam.id)) continue;
      seen.add(exam.id);
      const display = exam.code ? `${exam.name} (${exam.code})` : exam.name;
      base.push({
        value: exam.id,
        label: <span data-exam-content>{display}</span>,
        textValue: display,
      });
    }
    const bundleSource = canViewExams ? adminBundlesQuery.data : undefined;
    for (const bundle of bundleSource ?? []) {
      if (seen.has(bundle.id)) continue;
      seen.add(bundle.id);
      const display = bundle.code ? `${bundle.name} (${bundle.code})` : bundle.name;
      base.push({
        value: bundle.id,
        label: (
          <span className="inline-flex items-center gap-1.5">
            <span data-exam-content>{display}</span>
            <Badge>{t("bundle.badge")}</Badge>
          </span>
        ),
        textValue: `${display} ${t("bundle.badge")}`,
      });
    }
    for (const order of listQuery.data?.items ?? []) {
      const pid = order.bundleId ?? order.examId;
      if (!pid || seen.has(pid)) continue;
      seen.add(pid);
      const cleanName =
        (order.lineCount ?? 1) > 1
          ? order.productName.replace(/\s+\+\d+$/, "")
          : order.productName;
      const display = order.productCode ? `${cleanName} (${order.productCode})` : cleanName;
      base.push({
        value: pid,
        label: <span data-exam-content>{display}</span>,
        textValue: display,
      });
    }
    if (params.productId && !seen.has(params.productId)) {
      base.push({
        value: params.productId,
        label: t("lines.productFilterSelected"),
        textValue: t("lines.productFilterSelected"),
      });
    }
    return base;
  }, [
    adminBundlesQuery.data,
    adminExamsQuery.data,
    canViewExams,
    derivedExamsQuery.data,
    listQuery.data?.items,
    params.productId,
    t,
  ]);

  const paymentStatusOptions: SelectOption[] = useMemo(
    () => [
      { value: "ALL", label: t("filters.paymentStatusAll") },
      { value: "SUCCEEDED", label: t("paymentStatuses.SUCCEEDED") },
      { value: "PENDING", label: t("paymentStatuses.PENDING") },
      { value: "FAILED", label: t("paymentStatuses.FAILED") },
      { value: "FREE", label: t("paymentStatuses.FREE") },
    ],
    [t],
  );

  const refundStatusOptions: SelectOption[] = useMemo(
    () => [
      { value: "ALL", label: t("filters.refundStatusAll") },
      { value: "NONE", label: t("refundStatuses.NONE") },
      { value: "IN_PROGRESS", label: t("refundStatuses.IN_PROGRESS") },
      { value: "PARTIAL", label: t("refundStatuses.PARTIAL") },
      { value: "FULL", label: t("refundStatuses.FULL") },
    ],
    [t],
  );

  const paymentMethodOptions: SelectOption[] = useMemo(
    () => [
      { value: "ALL", label: t("filters.paymentMethodAll") },
      { value: "VNPAY", label: t("paymentMethods.VNPAY") },
      { value: "FREE", label: t("paymentMethods.FREE") },
    ],
    [t],
  );

  const pageSizeOptions = useMemo(
    () => Array.from(new Set([10, 20, 50, 100, params.size])).sort((a, b) => a - b),
    [params.size],
  );

  const hasActiveFilters = Boolean(
    params.collected || params.productId || params.q ||
      params.examId ||
      params.fromDate ||
      params.toDate ||
      params.paymentStatus !== "ALL" ||
      params.refundStatus !== "ALL" ||
      params.paymentMethod !== "ALL" ||
      params.attention,
  );

  // Bộ lọc ngoài ô tìm kiếm mặc định thu gọn; mở sẵn khi URL đã có bộ lọc (uniworkos UNI-1717).
  const advancedFilterCount = [
    params.fromDate,
    params.toDate,
    params.productId,
    params.examId,
    params.paymentStatus !== "ALL",
    params.refundStatus !== "ALL",
    params.paymentMethod !== "ALL",
  ].filter(Boolean).length;
  const [filtersOpen, setFiltersOpen] = useState(advancedFilterCount > 0);

  const handleResetFilters = () => {
    searchField.reset();
    replaceUrlParams(DEFAULT_ORDER_PARAMS);
  };

  const columns: ComponentProps<typeof Table<AdminOrderSummary>>["columns"] = useMemo(
    () => [
      {
        id: "code",
        header: t("columns.code"),
        cell: ({ row }) => {
          const item = row.original;
          return (
            <div className="flex flex-col gap-1">
              <Link
                href={`/orders/${encodeURIComponent(item.code)}`}
                className={cn("text-xs font-semibold text-primary-text tabular-nums hover:underline", focusRing)}
              >
                {item.code}
              </Link>
              <span
                data-col-summary="timestamps"
                className="hidden text-caption text-text-secondary tabular-nums @max-[68rem]:block"
              >
                {item.paidAt
                  ? t("list.cardPaid", { date: formatDateTime(item.paidAt) })
                  : t("list.cardCreated", { date: formatDateTime(item.createdAt) })}
              </span>
              {item.refundStatus !== "NONE" ? (
                <div data-col-summary="refundStatus" className="hidden @max-[54rem]:block">
                  <OrderRefundStatusChip status={item.refundStatus} />
                </div>
              ) : null}
              {item.needsReview ? (
                <span className="inline-flex w-fit rounded border border-warning/40 bg-warning-bg px-1.5 py-0.5 text-caption font-medium text-warning">
                  {t("list.needsReviewTag")}
                </span>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "buyer",
        header: t("columns.buyer"),
        cell: ({ row }) => {
          const item = row.original;
          return (
            <div className="flex min-w-[7rem] max-w-[10.5rem] flex-col">
              <span className="line-clamp-2 text-xs font-medium wrap-break-word text-text" data-exam-content>
                {item.buyerFullName}
              </span>
              <span className="text-caption wrap-break-word text-text-secondary">
                {item.buyerUsername}
              </span>
            </div>
          );
        },
      },
      {
        id: "exam",
        header: t("columns.exam"),
        cell: ({ row }) => {
          const item = row.original;
          const lineCount = item.lineCount ?? 1;
          const isBundle = item.productType === "BUNDLE" && lineCount <= 1;
          const sortedItems = isBundle
            ? [...(item.items ?? [])].sort((a, b) => a.position - b.position)
            : [];
          return (
            <div className={cn("flex min-w-0 flex-col gap-0.5", isBundle ? "max-w-[180px]" : "max-w-[140px]")}>
              <div className="flex flex-wrap items-center gap-1.5">
                <span className="line-clamp-2 text-xs font-medium wrap-anywhere text-text" data-exam-content>
                  {item.productName}
                </span>
                {isBundle ? <Badge>{t("bundle.badge")}</Badge> : null}
                {lineCount > 1 ? (
                  <Badge>{t("lines.lineCountBadge", { count: lineCount })}</Badge>
                ) : null}
              </div>
              <span className="text-caption wrap-anywhere text-text-secondary tabular-nums">
                {item.productCode}
              </span>
              {isBundle && sortedItems.length > 0 ? (
                <span className="line-clamp-2 text-caption text-text-muted">
                  <span>{t("bundle.itemsCount", { count: sortedItems.length })}</span>
                  {": "}
                  {sortedItems.map((sub, idx) => (
                    <Fragment key={sub.examId}>
                      {idx > 0 ? ", " : null}
                      <span data-exam-content>{sub.examName}</span>
                    </Fragment>
                  ))}
                </span>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "amount",
        header: () => <span className="block text-right">{t("columns.amount")}</span>,
        cell: ({ row }) => (
          <div className="text-right font-semibold whitespace-nowrap text-text tabular-nums">
            {formatVnd(row.original.amountDueVnd, locale)}
          </div>
        ),
      },
      {
        id: "state",
        header: t("columns.state"),
        cell: ({ row }) => <OrderStateChip state={row.original.orderState} />,
      },
      {
        id: "paymentStatus",
        header: t("columns.paymentStatus"),
        cell: ({ row }) => <OrderPaymentStatusChip status={row.original.paymentStatus} />,
      },
      {
        id: "refundStatus",
        header: () => <span data-col="refundStatus">{t("columns.refundStatus")}</span>,
        cell: ({ row }) => (
          <div data-col="refundStatus">
            <OrderRefundStatusChip status={row.original.refundStatus} />
          </div>
        ),
      },
      {
        id: "timestamps",
        header: () => <span data-col="timestamps">{t("columns.timestamps")}</span>,
        cell: ({ row }) => {
          const item = row.original;
          return (
            <div
              data-col="timestamps"
              className="flex flex-col gap-0.5 text-caption whitespace-nowrap text-text-secondary tabular-nums"
            >
              <span>
                {t("list.cardCreated", { date: formatDateTime(item.createdAt) })}
              </span>
              <span>
                {item.paidAt
                  ? t("list.cardPaid", { date: formatDateTime(item.paidAt) })
                  : t("list.cardNotPaid")}
              </span>
            </div>
          );
        },
      },
      {
        id: "actions",
        header: () => <span className="block text-right">{t("columns.actions")}</span>,
        cell: ({ row }) => {
          const actionLabel = t("nav.viewOrderTransactions", { code: row.original.code });
          return (
            <div className="flex justify-end">
              <Tooltip content={actionLabel}>
                <Link
                  href={`/orders/${encodeURIComponent(row.original.code)}`}
                  aria-label={actionLabel}
                  className={cn(
                    "inline-flex size-10 items-center justify-center rounded-lg text-text-secondary transition-colors hover:bg-subtle hover:text-text pointer-coarse:min-h-11 pointer-coarse:min-w-11",
                    focusRing,
                  )}
                >
                  <Eye className="size-[18px]" aria-hidden="true" />
                </Link>
              </Tooltip>
            </div>
          );
        },
      },
    ],
    [locale, t],
  );

  const isOffline =
    listQuery.fetchStatus === "paused" &&
    (listQuery.isPending || listQuery.isPlaceholderData);
  const items = listQuery.data?.items ?? [];
  const totalItems = listQuery.data?.totalItems ?? 0;

  return (
    <div className="@container flex flex-col gap-5">
      <PageHeader
        title={t(params.collected ? "receiptTitle" : "title")}
        description={t(params.collected ? "receiptDescription" : "description")}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Button type="button" variant="secondary" size="sm" onClick={() => void listQuery.refetch()}>
              <RefreshCw className="h-4 w-4" aria-hidden="true" />
              <span>{t("filters.refresh")}</span>
            </Button>
            <Button asChild variant="outline" size="sm">
              <Link href="/orders/buyers">
                <Users aria-hidden="true" />
                <span>{t("nav.buyers")}</span>
              </Link>
            </Button>
          </div>
        }
      />

      <OrderAttentionStrip
        summary={listQuery.data?.attention ?? attentionQuery.data}
        isLoading={listQuery.isPending && attentionQuery.isPending}
        isError={listQuery.isError && attentionQuery.isError}
        activeAttention={params.attention}
        onSelectAttention={(next) => updateUrlParams({ attention: next, page: 0 })}
        reconciliation={<ReconciliationStatus />}
      />

      <Card className="@container p-4">
        <form
          className="flex flex-col gap-3"
          onSubmit={(event) => {
            event.preventDefault();
            updateUrlParams({ q: searchInput.trim(), page: 0 });
          }}
        >
          <div className={FILTER_FORM}>
            <FormField label={t("filters.searchLabel")} className={FILTER_SEARCH}>
              {(controlProps) => (
                <Input
                  {...controlProps}
                  type="search"
                  maxLength={200}
                  leadingIcon={<Search />}
                  value={searchInput}
                  onChange={(event) => searchField.onChange(event.target.value)}
                  placeholder={t("filters.searchPlaceholder")}
                />
              )}
            </FormField>
            <div className="col-span-full flex flex-wrap items-end gap-2 @3xl:col-auto">
              <Button
                type="button"
                variant="secondary"
                size="md"
                className="shrink-0"
                aria-expanded={filtersOpen}
                aria-controls={advancedFiltersId}
                onClick={() => setFiltersOpen((open) => !open)}
              >
                <SlidersHorizontal className="h-4 w-4" aria-hidden="true" />
                <span>{t("filters.more")}</span>
                {advancedFilterCount > 0 && (
                  <span className="rounded-full bg-primary-fill px-1.5 text-caption font-semibold text-on-primary tabular-nums">
                    <span aria-hidden>{advancedFilterCount}</span>
                    <span className="sr-only">{t("filters.moreCount", { count: advancedFilterCount })}</span>
                  </span>
                )}
                <CollapsibleChevron open={filtersOpen} className="h-4 w-4" />
              </Button>
              {hasActiveFilters ? (
                <Button
                  type="button"
                  variant="secondary"
                  size="md"
                  className="shrink-0"
                  onClick={handleResetFilters}
                >
                  <RotateCcw className="h-4 w-4" aria-hidden="true" />
                  <span>{t("filters.clear")}</span>
                </Button>
              ) : null}
            </div>
          </div>

          <ExpandablePanel
            id={advancedFiltersId}
            open={filtersOpen}
            className="grid grid-cols-1 items-end gap-3 border-t border-border pt-3 @sm:grid-cols-2 @3xl:grid-cols-4"
          >

          <div className="flex min-w-0 flex-col gap-1">
            <label htmlFor={fromId} className="text-field-label font-medium text-text-secondary">
              {t(params.collected ? "filters.paidFrom" : "filters.from")}
            </label>
            <DateField
              id={fromId}
              value={params.fromDate}
              max={params.toDate || undefined}
              onChange={(next) => updateUrlParams({ fromDate: next, page: 0 })}
              aria-label={t(params.collected ? "filters.paidFrom" : "filters.from")}
            />
          </div>

          <div className="flex min-w-0 flex-col gap-1">
            <label htmlFor={toId} className="text-field-label font-medium text-text-secondary">
              {t(params.collected ? "filters.paidTo" : "filters.to")}
            </label>
            <DateField
              id={toId}
              value={params.toDate}
              min={params.fromDate || undefined}
              onChange={(next) => updateUrlParams({ toDate: next, page: 0 })}
              aria-label={t(params.collected ? "filters.paidTo" : "filters.to")}
            />
          </div>

          <div className="flex min-w-0 flex-col gap-1">
            <label htmlFor={productFilterId} className="text-field-label font-medium text-text-secondary">
              {t("lines.productFilterLabel")}
            </label>
            <Combobox
              id={productFilterId}
              aria-label={t("lines.productFilterLabel")}
              options={productOptions}
              value={params.productId || "__ALL__"}
              labels={{
                filterPlaceholder: t("lines.productFilterPlaceholder"),
                filterLabel: t("lines.productFilterLabel"),
              }}
              onValueChange={(value) =>
                updateUrlParams({ productId: value === "__ALL__" ? undefined : value, page: 0 })
              }
            />
          </div>

          <div ref={examSelectRef} className="flex min-w-0 flex-col gap-1">
            <label htmlFor={examFilterId} className="text-field-label font-medium text-text-secondary">
              {t("filters.exam")}
            </label>
            <Select
              id={examFilterId}
              aria-label={t("filters.exam")}
              options={examOptions}
              value={params.examId || "__ALL__"}
              onValueChange={(value) =>
                updateUrlParams({ examId: value === "__ALL__" ? "" : value, page: 0 })
              }
            />
          </div>

          <div className="flex min-w-0 flex-col gap-1">
            <label htmlFor={paymentStatusId} className="text-field-label font-medium text-text-secondary">
              {t("filters.paymentStatus")}
            </label>
            <Select
              id={paymentStatusId}
              aria-label={t("filters.paymentStatus")}
              options={paymentStatusOptions}
              value={params.paymentStatus}
              onValueChange={(value) =>
                updateUrlParams({ paymentStatus: value as OrdersListQueryParams["paymentStatus"], page: 0 })
              }
            />
          </div>

          <div className="flex min-w-0 flex-col gap-1">
            <label htmlFor={refundStatusId} className="text-field-label font-medium text-text-secondary">
              {t("filters.refundStatus")}
            </label>
            <Select
              id={refundStatusId}
              aria-label={t("filters.refundStatus")}
              options={refundStatusOptions}
              value={params.refundStatus}
              onValueChange={(value) =>
                updateUrlParams({ refundStatus: value as OrdersListQueryParams["refundStatus"], page: 0 })
              }
            />
          </div>

          <div className="flex min-w-0 flex-col gap-1">
            <label htmlFor={paymentMethodId} className="text-field-label font-medium text-text-secondary">
              {t("filters.paymentMethod")}
            </label>
            <Select
              id={paymentMethodId}
              aria-label={t("filters.paymentMethod")}
              options={paymentMethodOptions}
              value={params.paymentMethod}
              onValueChange={(value) =>
                updateUrlParams({ paymentMethod: value as OrdersListQueryParams["paymentMethod"], page: 0 })
              }
            />
          </div>
          </ExpandablePanel>
        </form>
      </Card>

      <LiveStatus
        message={
          listQuery.isPending
            ? t("list.loading")
            : listQuery.data
              ? t("list.totalItems", { total: totalItems })
              : ""
        }
      />

      {isOffline ? (
        <EmptyState
          headingLevel={2}
          icon={<AlertCircle className="h-6 w-6" />}
          title={t("list.offlineTitle")}
          description={t("list.offlineDescription")}
          action={
            <Button type="button" variant="secondary" onClick={() => void listQuery.refetch()}>
              {t("list.retry")}
            </Button>
          }
        />
      ) : listQuery.isError ? (
        <EmptyState
          headingLevel={2}
          icon={<AlertCircle className="h-6 w-6" />}
          title={t("list.errorTitle")}
          description={resolveOrderErrorMessage(listQuery.error, tErrors)}
          action={
            <Button type="button" variant="secondary" onClick={() => void listQuery.refetch()}>
              {t("list.retry")}
            </Button>
          }
        />
      ) : (
        <Card padding="none" className={cn("overflow-hidden", DROP_LOW_PRIORITY_COLUMNS)}>
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3 text-body">
            <p className="font-medium text-text tabular-nums">
              {listQuery.isPending
                ? t("list.loading")
                : t("list.totalItems", { total: totalItems })}
            </p>
          </div>
          <Table
            aria-label={t("list.tableLabel")}
            columns={columns}
            data={items}
            getRowId={(row) => row.orderId}
            rowHref={(row) => `/orders/${encodeURIComponent(row.code)}`}
            stickyColumns={{ start: true, end: true }}
            loading={listQuery.isPending}
            loadingRows={params.size}
            refreshing={listQuery.isFetching && !listQuery.isPending}
            className="[&_:is(th,td)]:px-2.5 [&_:is(th,td):first-child]:ps-4 [&_:is(th,td):last-child]:pe-4"
            empty={
              <EmptyState
                headingLevel={2}
                icon={<ReceiptText className="h-6 w-6" />}
                title={hasActiveFilters ? t("list.filteredEmptyTitle") : t("list.emptyTitle")}
                description={
                  hasActiveFilters ? t("list.filteredEmptyDescription") : t("list.emptyDescription")
                }
                action={
                  hasActiveFilters ? (
                    <Button type="button" variant="secondary" onClick={handleResetFilters}>
                      {t("filters.clear")}
                    </Button>
                  ) : undefined
                }
              />
            }
            cards={{
              render: (row) => {
                const lineCount = row.lineCount ?? 1;
                const isBundle = row.productType === "BUNDLE" && lineCount <= 1;
                const sortedItems = isBundle
                  ? [...(row.items ?? [])].sort((a, b) => a.position - b.position)
                  : [];
                return (
                  <ListCard
                    title={
                      <ListCardTitleLink
                        linkComponent={Link}
                        href={`/orders/${encodeURIComponent(row.code)}`}
                      >
                        <span className="tabular-nums">{row.code}</span>
                      </ListCardTitleLink>
                    }
                    caption={
                      <span data-exam-content>
                        {row.productName} · {row.buyerFullName}
                      </span>
                    }
                    status={<OrderStateChip state={row.orderState} />}
                    tags={
                      <>
                        {isBundle ? <ListCardTag>{t("bundle.badge")}</ListCardTag> : null}
                        {lineCount > 1 ? (
                          <ListCardTag>{t("lines.lineCountBadge", { count: lineCount })}</ListCardTag>
                        ) : null}
                        <OrderPaymentStatusChip status={row.paymentStatus} />
                        <OrderRefundStatusChip status={row.refundStatus} />
                        {row.needsReview ? (
                          <ListCardTag>{t("list.needsReviewTag")}</ListCardTag>
                        ) : null}
                      </>
                    }
                    meta={[
                      {
                        label: t("columns.amount"),
                        value: (
                          <span className="font-semibold text-text tabular-nums">
                            {formatVnd(row.amountDueVnd, locale)}
                          </span>
                        ),
                      },
                      {
                        label: row.paidAt ? t("columns.paidAt") : t("columns.createdAt"),
                        value: row.paidAt
                          ? formatDateTime(row.paidAt)
                          : formatDateTime(row.createdAt),
                      },
                    ]}
                  >
                    <p className="text-xs text-text-secondary">
                      {t("list.cardAccount", { username: row.buyerUsername })}
                    </p>
                    {isBundle && sortedItems.length > 0 ? (
                      <p className="text-xs text-text-muted">
                        <span>{t("bundle.itemsCount", { count: sortedItems.length })}</span>
                        {": "}
                        {sortedItems.map((sub, idx) => (
                          <Fragment key={sub.examId}>
                            {idx > 0 ? ", " : null}
                            <span data-exam-content>{sub.examName}</span>
                          </Fragment>
                        ))}
                      </p>
                    ) : null}
                  </ListCard>
                );
              },
            }}
          />

          {listQuery.data && (listQuery.data.totalPages > 1 || params.page > 0) ? (
            <div className="border-t border-border px-4 py-3">
              <Pagination
                page={params.page + 1}
                pageSize={params.size}
                total={totalItems}
                pageSizeOptions={pageSizeOptions}
                onPageSizeChange={(nextSize) => updateUrlParams({ size: nextSize, page: 0 })}
                onPageChange={(nextPage) => updateUrlParams({ page: Math.max(0, nextPage - 1) })}
              />
            </div>
          ) : null}
        </Card>
      )}
    </div>
  );
}
