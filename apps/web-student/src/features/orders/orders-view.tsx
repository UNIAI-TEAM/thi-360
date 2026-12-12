"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  CardList,
  CardListItem,
  ConfirmDialog,
  EmptyState,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  notify,
  Pagination,
  randomUuid,
  Select,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
  focusRingInset,
  formatDateTime,
  formatTime,
  getClickableRowProps,
  useCardMode,
} from "@thi360/ui";
import { Receipt, ShieldCheck, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";
import { adminUrl } from "@/lib/env";
import { useRecordListReturn } from "@/lib/list-return";
import { coarseTextHitArea } from "@/lib/styles";
import {
  cancelMyOrder,
  loadMyOrders,
  MY_ORDER_DETAIL_QUERY_KEY,
  MY_ORDERS_QUERY_KEY,
  type OrderCancelAction,
  type OrderPayAction,
  ORDERS_PAGE_SIZE,
  type OrdersLoader,
  type OrderSummary,
  payMyOrder,
} from "./api";
import {
  extractFirstLineName,
  focusAfterDialogUnmount,
  formatOrderSupportSummary,
  mapOrderActionError,
  ORDER_STATE_TONE,
  type OrderErrorKey,
  shouldResetIdempotencyKey,
} from "./format";

import {
  buildOrdersHref,
  type OrderFilterStateValue,
  ORDERS_PATH,
  type OrdersFilterState,
  parseOrdersSearchParams,
} from "./orders-query";

const ORDERS_CARD_BREAKPOINT = 768;

function useInlineOverflow(active: boolean) {
  const ref = useRef<HTMLDivElement>(null);
  const [overflows, setOverflows] = useState(false);

  useEffect(() => {
    if (!active) return;
    const scroller = ref.current;
    if (!scroller || typeof ResizeObserver === "undefined") return;
    const measure = () => setOverflows(scroller.scrollWidth - scroller.clientWidth > 1);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(scroller);
    if (scroller.firstElementChild) observer.observe(scroller.firstElementChild);
    return () => observer.disconnect();
  }, [active]);

  return [ref, active && overflows] as const;
}

function getFreeAmountText(order: OrderSummary, t: ReturnType<typeof useTranslations<"orders">>) {
  return order.voucherDiscountVnd > 0 ? t("amount.freeVoucherNote") : t("amount.free");
}

function OrderAmountCell({ order }: { order: OrderSummary }) {
  const t = useTranslations("orders");
  const storefront = useTranslations("storefront");
  const totalDiscount = order.promotionDiscountVnd + order.voucherDiscountVnd;

  if (order.paymentMethod === "FREE" || order.amountDueVnd === 0) {
    return (
      <div className="tabular-nums">
        <div className="font-semibold text-text">{storefront("price", { amount: 0 })}</div>
        <div className="text-caption text-text-muted">{getFreeAmountText(order, t)}</div>
      </div>
    );
  }

  return (
    <div className="tabular-nums">
      <div className="font-semibold text-text">{storefront("price", { amount: order.amountDueVnd })}</div>
      <div className="text-caption text-text-muted">
        {totalDiscount > 0
          ? `${t("amount.vnpay")} · ${t("amount.discountSummary", { amount: storefront("price", { amount: totalDiscount }) })}`
          : t("amount.vnpay")}
      </div>
    </div>
  );
}

function OrderStatusCell({ order }: { order: OrderSummary }) {
  const t = useTranslations("orders");
  return (
    <div className="flex flex-col items-start gap-1">
      <StatusChip tone={ORDER_STATE_TONE[order.state]}>{t(`states.${order.state}`)}</StatusChip>
      {order.state === "PENDING_PAYMENT" && order.expiresAt && (
        <span className="text-caption text-text-muted tabular-nums">
          {t("pendingHoldUntil", { time: formatTime(order.expiresAt) })}
        </span>
      )}
      {order.state === "PAID" && (
        <span className="text-caption text-text-muted">{t("stateSubtext.PAID")}</span>
      )}
    </div>
  );
}

export function OrdersView({
  loadCurrentSession = loadSession,
  loadOrders = loadMyOrders,
  payOrder = payMyOrder,
  cancelOrder = cancelMyOrder,
  navigate = (url: string) => window.location.assign(url),
}: {
  loadCurrentSession?: SessionLoader;
  loadOrders?: OrdersLoader;
  payOrder?: OrderPayAction;
  cancelOrder?: OrderCancelAction;
  navigate?: (url: string) => void;
}) {
  const t = useTranslations("orders");
  const common = useTranslations("common");
  const storefront = useTranslations("storefront");
  const support = useTranslations("landing.support");
  const queryClient = useQueryClient();
  const router = useRouter();
  const searchParams = useSearchParams();

  const searchParamsKey = searchParams.toString();
  const filter = useMemo(
    () => parseOrdersSearchParams(new URLSearchParams(searchParamsKey)),
    [searchParamsKey],
  );
  const state = filter.state;
  const statusFilter = state === "ALL" ? undefined : state;
  const workspace = useTranslations("workspace.orders");
  const page = filter.page - 1;

  const updateFilter = useCallback(
    (next: OrdersFilterState, options?: { scroll?: boolean }) => {
      router.replace(buildOrdersHref(next), { scroll: options?.scroll ?? false });
    },
    [router],
  );

  useRecordListReturn(ORDERS_PATH, buildOrdersHref(filter));
  const [payingCode, setPayingCode] = useState<string | null>(null);
  const [actionError, setActionError] = useState<{
    code: OrderErrorKey;
    productCode: string;
    isMultiLine: boolean;
  } | null>(null);
  const [cancelTarget, setCancelTarget] = useState<OrderSummary | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const [cancelError, setCancelError] = useState<string | undefined>();

  const payKeyRef = useRef<{ orderCode: string; key: string } | null>(null);
  const cancelKeyRef = useRef<{ orderCode: string; key: string } | null>(null);
  const inFlightActionRef = useRef(false);
  const headingRef = useRef<HTMLHeadingElement | null>(null);
  const pendingCancelFocusRef = useRef<string | null>(null);

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const userId = sessionQuery.data?.id ?? null;
  const isStudent = sessionQuery.data?.access === "EXAM";
  const ordersQuery = useQuery({
    queryKey: MY_ORDERS_QUERY_KEY(page, ORDERS_PAGE_SIZE, userId, statusFilter),
    queryFn: () => loadOrders({ page, size: ORDERS_PAGE_SIZE, ...(statusFilter ? {state: statusFilter} : {}) }),
    enabled: isStudent,
  });

  const currentOrders = ordersQuery.data?.items ?? [];
  // Cột Thao tác chỉ hiện khi trang này có đơn còn việc để làm; ô của đơn không có việc gì để trống.
  const showActionsColumn = currentOrders.some(
    (order) => order.state === "PENDING_PAYMENT" || order.state === "PAID",
  );
  const hasOrders = Boolean(isStudent && ordersQuery.data && ordersQuery.data.items.length > 0);
  const [ordersContainerRef, cardMode] = useCardMode<HTMLDivElement>(hasOrders, ORDERS_CARD_BREAKPOINT);
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(hasOrders && !cardMode);

  useEffect(() => {
    const cancelledCode = pendingCancelFocusRef.current;
    if (cancelTarget !== null || !cancelledCode) return;
    pendingCancelFocusRef.current = null;
    return focusAfterDialogUnmount(() => {
      const orderLink = ordersContainerRef.current?.querySelector<HTMLAnchorElement>(
        `a[href="/account/orders/${encodeURIComponent(cancelledCode)}"]`,
      );
      return orderLink ?? headingRef.current;
    });
  }, [cancelTarget, ordersContainerRef]);

  const supportSummary = formatOrderSupportSummary();

  async function handlePay(order: OrderSummary) {
    if (inFlightActionRef.current || payingCode !== null || cancelling) return;
    inFlightActionRef.current = true;
    setActionError(null);
    const key =
      payKeyRef.current?.orderCode === order.code ? payKeyRef.current.key : randomUuid();
    payKeyRef.current = { orderCode: order.code, key };
    setPayingCode(order.code);
    try {
      const response = await payOrder(order.code, key);
      payKeyRef.current = null;
      navigate(response.paymentUrl);
    } catch (error) {
      if (shouldResetIdempotencyKey(error)) {
        payKeyRef.current = null;
      }
      setActionError({
        code: mapOrderActionError(error),
        productCode: order.productCode,
        isMultiLine: (order.lineCount ?? 1) > 1,
      });
      void ordersQuery.refetch();
    } finally {
      inFlightActionRef.current = false;
      setPayingCode(null);
    }
  }

  function openCancelDialog(order: OrderSummary) {
    if (inFlightActionRef.current || payingCode !== null || cancelling) return;
    setCancelError(undefined);
    if (cancelKeyRef.current?.orderCode !== order.code) {
      cancelKeyRef.current = { orderCode: order.code, key: randomUuid() };
    }
    setCancelTarget(order);
  }

  async function handleConfirmCancel() {
    if (!cancelTarget || inFlightActionRef.current || payingCode !== null || cancelling) return;
    inFlightActionRef.current = true;
    const cancelledCode = cancelTarget.code;
    const key =
      cancelKeyRef.current?.orderCode === cancelledCode
        ? cancelKeyRef.current.key
        : randomUuid();
    cancelKeyRef.current = { orderCode: cancelledCode, key };
    setCancelling(true);
    setCancelError(undefined);
    try {
      await cancelOrder(cancelledCode, key);
      notify.success(t("cancelDialog.success", { code: cancelledCode }));
      void queryClient.invalidateQueries({ queryKey: MY_ORDER_DETAIL_QUERY_KEY(cancelledCode, userId) });
      pendingCancelFocusRef.current = cancelledCode;
      setCancelTarget(null);
      cancelKeyRef.current = null;
      void ordersQuery.refetch();
    } catch (error) {
      if (shouldResetIdempotencyKey(error)) {
        cancelKeyRef.current = null;
      }
      const errKey = mapOrderActionError(error);
      setCancelError(
        errKey === "PRODUCT_UNAVAILABLE"
          ? t("lines.errors.PRODUCT_UNAVAILABLE")
          : t(`errors.${errKey}`),
      );
      void ordersQuery.refetch();
    } finally {
      inFlightActionRef.current = false;
      setCancelling(false);
    }
  }

  /**
   * Việc học viên còn làm được với đơn: thanh toán tiếp/hủy (chờ thanh toán) hoặc lời nhắn hỗ trợ (đã thanh toán, chờ cấp).
   * Đơn khác không có gì; mở chi tiết bằng cách bấm cả dòng/thẻ.
   */
  function renderOrderActions(order: OrderSummary, compact: boolean) {
    const anyActionPending = payingCode !== null || cancelling;
    if (order.state === "PENDING_PAYMENT") {
      return (
        <div className={cn("flex flex-wrap items-center gap-2", compact ? "pt-1" : "-my-1.5 justify-end")}>
          <Button
            type="button"
            size={compact ? "md" : "sm"}
            loading={payingCode === order.code}
            disabled={cancelling || (payingCode !== null && payingCode !== order.code)}
            onClick={() => void handlePay(order)}
            className={cn(compact && "flex-1", "pointer-coarse:min-h-11")}
          >
            {t("actions.continuePayment")}
          </Button>
          <Button
            type="button"
            variant="secondary"
            size={compact ? "md" : "sm"}
            disabled={anyActionPending}
            onClick={() => openCancelDialog(order)}
            className="pointer-coarse:min-h-11"
          >
            {t("actions.cancel")}
          </Button>
        </div>
      );
    }
    if (order.state === "PAID") {
      return (
        <p className={cn("text-caption text-text-secondary", compact ? "pt-1" : "text-right")}>
          {supportSummary
            ? t("paidCheckingSupport", { code: order.code, contact: supportSummary })
            : t("paidCheckingSupportPending", { code: order.code, pending: support("pending") })}
        </p>
      );
    }
    return null;
  }

  function formatOrderProductLabel(order: OrderSummary): string {
    const lineCount = order.lineCount ?? 1;
    if (lineCount > 1) {
      const first = extractFirstLineName(order.productName, lineCount);
      return t("lines.multiProductTitle", { first, others: lineCount - 1 });
    }
    return order.productName;
  }

  function formatActionErrorMessage(code: OrderErrorKey): string {
    if (code === "PRODUCT_UNAVAILABLE") {
      return t("lines.errors.PRODUCT_UNAVAILABLE");
    }
    return t(`errors.${code}`);
  }

  function renderActionErrorCta(error: {
    code: OrderErrorKey;
    productCode: string;
    isMultiLine: boolean;
  }) {
    if (error.code === "ORDER_EXPIRED" || error.code === "PAYMENT_ATTEMPTS_EXCEEDED") {
      return (
        <Button asChild variant="secondary" size="sm" className={coarseTextHitArea}>
          <Link href={error.isMultiLine ? "/cart" : `/checkout/${encodeURIComponent(error.productCode)}`}>
            {t("actions.createNew")}
          </Link>
        </Button>
      );
    }
    if (
      error.code === "PRODUCT_DISCONTINUED" ||
      error.code === "PRODUCT_NOT_FOUND" ||
      error.code === "PRODUCT_UNAVAILABLE"
    ) {
      return (
        <Button asChild variant="secondary" size="sm" className={coarseTextHitArea}>
          <Link href="/exams">{t("actions.toCatalog")}</Link>
        </Button>
      );
    }
    return null;
  }

  return (
    <>
      {sessionQuery.isLoading && (
          <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-4">
            <Skeleton className="h-9.5 w-48 max-w-full" />
            <Skeleton className="h-5.25 w-96 max-w-full" />
            <Skeleton className="h-64 w-full rounded-xl" />
          </div>
        )}

        {sessionQuery.isError && (
          <div className="rounded-xl border border-border bg-surface">
            <EmptyState
              headingLevel={1}
              icon={<TriangleAlert />}
              title={t("errorTitle")}
              description={t("errorDescription")}
              action={
                <Button type="button" onClick={() => void sessionQuery.refetch()}>
                  {common("retry")}
                </Button>
              }
            />
          </div>
        )}

        {sessionQuery.data && sessionQuery.data.access === "MANAGE" && (
          <div className="rounded-xl border border-border bg-surface">
            <EmptyState
              headingLevel={1}
              icon={<ShieldCheck />}
              title={t("adminNotice.title")}
              description={t("adminNotice.description")}
              action={
                <Button asChild className="h-11">
                  <a href={adminUrl()}>{t("adminNotice.cta")}</a>
                </Button>
              }
            />
          </div>
        )}

        {isStudent && sessionQuery.data && (
          <>
            <div className="flex flex-col gap-1.5">
              <h1 ref={headingRef} tabIndex={-1} className="text-h1 font-bold text-text outline-hidden">
                {t("pageTitle")}
              </h1>
              <p className="text-body text-text-muted">
                {t("subtitle", { username: sessionQuery.data.username })}
              </p>
            </div>

            {(hasOrders || statusFilter) && (
              <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-3">
                {hasOrders && ordersQuery.data && (
                  <dl aria-label={workspace("summary")} className="flex flex-wrap items-baseline gap-x-6 gap-y-1">
                    {(["paid","pending"] as const).map(key => {
                      const rows = currentOrders.filter(o => key === "paid" ? o.state === "PAID" || o.state === "FULFILLED" : o.state === "PENDING_PAYMENT");
                      if (key === "pending" && rows.length === 0) return null;
                      return <div key={key} className="flex items-baseline gap-2">
                        <dt className="text-body text-text-secondary">{workspace(key)}</dt>
                        <dd className="text-title font-bold tabular-nums text-text">{storefront("price",{amount:rows.reduce((sum,o)=>sum+o.amountDueVnd,0)})}</dd>
                        <dd className="text-caption text-text-muted">{ordersQuery.data.totalPages > 1 ? workspace("onPage",{count:rows.length,page:page+1}) : workspace("count",{count:rows.length})}</dd>
                      </div>;
                    })}
                  </dl>
                )}
                <div className="ml-auto w-56 max-w-full"><Select aria-label={workspace("filter")} value={state} onValueChange={(v) => updateFilter({ state: v as OrderFilterStateValue, page: 1 })}
                  options={[{value:"ALL", label:workspace("all")}, ...Object.keys(ORDER_STATE_TONE).map(value => ({value, label:t(`states.${value as OrderSummary["state"]}`)}))]} /></div>
              </div>
            )}

            {actionError && (
              <div
                role="alert"
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-danger/30 bg-danger-bg px-4 py-3.5 text-danger"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-2.5">
                  <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0" />
                  <span className="text-body">{formatActionErrorMessage(actionError.code)}</span>
                </div>
                {renderActionErrorCta(actionError)}
              </div>
            )}

            {ordersQuery.isLoading && !ordersQuery.data && (
              <div
                role="status"
                aria-busy="true"
                aria-label={common("loading")}
                className="flex flex-col gap-3 rounded-xl border border-border bg-surface p-5"
              >
                {[0, 1, 2, 3].map((row) => (
                  <Skeleton key={row} className="h-12 w-full rounded-lg" />
                ))}
              </div>
            )}

            {ordersQuery.isError && !ordersQuery.data && (
              <div
                role="alert"
                className="flex flex-col items-center gap-3 rounded-xl border border-border bg-surface px-6 py-12 text-center"
              >
                <span
                  aria-hidden
                  className="grid size-12 place-items-center rounded-xl bg-danger-bg text-danger [&_svg]:size-6"
                >
                  <TriangleAlert />
                </span>
                <h2 className="text-title font-semibold text-text">{t("errorTitle")}</h2>
                <p className="max-w-sm text-body text-text-muted">{t("errorDescription")}</p>
                <Button type="button" variant="secondary" onClick={() => void ordersQuery.refetch()}>
                  {common("retry")}
                </Button>
              </div>
            )}

            {ordersQuery.isError && ordersQuery.data && (
              <div
                role="alert"
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-warning bg-warning-bg px-4 py-3.5"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-2.5 text-warning">
                  <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0" />
                  <p className="text-body">
                    <strong className="font-semibold">{t("staleTitle")}</strong>{" "}
                    <span className="text-text-secondary">
                      {ordersQuery.dataUpdatedAt > 0
                        ? t("staleDescription", {
                            time: formatTime(ordersQuery.dataUpdatedAt),
                          })
                        : t("staleDescriptionNoTime")}
                    </span>
                  </p>
                </div>
                <Button
                  type="button"
                  variant="secondary"
                  loading={ordersQuery.isFetching}
                  onClick={() => void ordersQuery.refetch()}
                >
                  {common("retry")}
                </Button>
              </div>
            )}

            {ordersQuery.data && ordersQuery.data.items.length === 0 && statusFilter && (
              <EmptyState icon={<Receipt />} title={workspace("noMatch")} action={<Button variant="secondary" onClick={() => updateFilter({ state: "ALL", page: 1 })}>{workspace("all")}</Button>} />
            )}
            {ordersQuery.data && ordersQuery.data.items.length === 0 && !statusFilter && (
              <div className="rounded-xl border border-border bg-surface">
                <EmptyState
                  icon={<Receipt />}
                  title={t("emptyTitle")}
                  description={t("emptyDescription")}
                  action={
                    <Button asChild className="h-11">
                      <Link href="/exams">{t("exploreExams")}</Link>
                    </Button>
                  }
                />
              </div>
            )}

            {hasOrders && ordersQuery.data && (
              <div className="motion-safe:animate-content-in flex flex-col gap-5 sm:gap-6">
                <div ref={ordersContainerRef} className="min-w-0">
                  {cardMode ? (
                    <CardList
                      aria-label={t("tableLabel")}
                      className="rounded-xl border border-border bg-surface"
                    >
                      {currentOrders.map((order) => (
                        <CardListItem key={order.id}>
                          <div className="min-w-0 flex-1">
                            <ListCard
                              title={
                                <ListCardTitleLink
                                  href={`/account/orders/${encodeURIComponent(order.code)}`}
                                  linkComponent={Link}
                                >
                                  <span className="tabular-nums">{order.code}</span>
                                </ListCardTitleLink>
                              }
                              caption={<span data-exam-content>{formatOrderProductLabel(order)}</span>}
                              status={
                                <StatusChip tone={ORDER_STATE_TONE[order.state]}>
                                  {t(`states.${order.state}`)}
                                </StatusChip>
                              }
                              tags={
                                (order.lineCount ?? 1) <= 1 && order.productType === "BUNDLE" ? (
                                  <ListCardTag>{t("bundleBadge")}</ListCardTag>
                                ) : undefined
                              }
                              meta={[
                                { label: t("columns.createdAt"), value: formatDateTime(order.createdAt) },
                                {
                                  label: t("columns.attempts"),
                                  value: t("detail.attemptsValue", { count: order.attemptsGranted }),
                                },
                                {
                                  label: t("columns.amount"),
                                  value:
                                    order.paymentMethod === "FREE" || order.amountDueVnd === 0
                                      ? order.voucherDiscountVnd > 0
                                        ? t("amount.freeVoucher")
                                        : storefront("price", { amount: 0 })
                                      : storefront("price", { amount: order.amountDueVnd }),
                                },
                              ]}
                            >
                              {order.state === "PENDING_PAYMENT" && order.expiresAt && (
                                <p className="text-caption text-text-muted tabular-nums">
                                  {t("pendingHoldUntil", { time: formatTime(order.expiresAt) })}
                                </p>
                              )}
                              {order.state === "PAID" && (
                                <p className="text-caption text-text-muted">{t("stateSubtext.PAID")}</p>
                              )}
                              <div className="relative z-1">{renderOrderActions(order, true)}</div>
                            </ListCard>
                          </div>
                        </CardListItem>
                      ))}
                    </CardList>
                  ) : (
                    <div
                      ref={tableScrollerRef}
                      role={tableOverflows ? "region" : undefined}
                      aria-label={tableOverflows ? t("tableLabel") : undefined}
                      tabIndex={tableOverflows ? 0 : undefined}
                      className={cn("overflow-x-auto rounded-xl border border-border bg-surface", focusRingInset)}
                    >
                      <table aria-label={t("tableLabel")} className="w-full border-collapse text-left">
                        <thead>
                          <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                            <th scope="col" className="px-4 py-3">
                              {t("columns.code")}
                            </th>
                            <th scope="col" className="min-w-48 px-4 py-3">
                              {t("columns.product")}
                            </th>
                            <th scope="col" className="px-4 py-3 text-right">
                              {t("columns.attempts")}
                            </th>
                            <th scope="col" className="px-4 py-3">
                              {t("columns.createdAt")}
                            </th>
                            <th scope="col" className="px-4 py-3 text-right">
                              {t("columns.amount")}
                            </th>
                            <th scope="col" className="px-4 py-3">
                              {t("columns.status")}
                            </th>
                            {showActionsColumn && (
                              <th scope="col" className="px-4 py-3 text-right">
                                {t("columns.actions")}
                              </th>
                            )}
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-border">
                          {currentOrders.map((order) => (
                            <tr
                              key={order.id}
                              {...getClickableRowProps(`/account/orders/${encodeURIComponent(order.code)}`)}
                              className="cursor-pointer transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-subtle/50 motion-reduce:transition-none"
                            >
                              <td className="px-4 py-3.5 align-top font-semibold whitespace-nowrap tabular-nums">
                                <Link
                                  href={`/account/orders/${encodeURIComponent(order.code)}`}
                                  className={cn(
                                    "inline-flex items-center rounded-sm text-primary-text hover:underline",
                                    focusRing,
                                    coarseTextHitArea,
                                  )}
                                >
                                  {order.code}
                                </Link>
                              </td>
                              <td className="min-w-48 px-4 py-3.5 align-top">
                                <div className="flex flex-wrap items-center gap-2">
                                  {(order.lineCount ?? 1) <= 1 && order.productType === "BUNDLE" && (
                                    <span className="inline-flex h-6 items-center rounded-full bg-info-bg px-2.5 text-caption font-semibold text-info">
                                      {t("bundleBadge")}
                                    </span>
                                  )}
                                  <span data-exam-content className="font-medium text-text">
                                    {formatOrderProductLabel(order)}
                                  </span>
                                </div>
                              </td>
                              <td className="px-4 py-3.5 text-right align-top font-medium whitespace-nowrap tabular-nums">
                                {t("detail.attemptsValue", { count: order.attemptsGranted })}
                              </td>
                              <td className="px-4 py-3.5 align-top text-text-secondary whitespace-nowrap tabular-nums">
                                {formatDateTime(order.createdAt)}
                              </td>
                              <td className="px-4 py-3.5 text-right align-top whitespace-nowrap">
                                <OrderAmountCell order={order} />
                              </td>
                              <td className="px-4 py-3.5 align-top">
                                <OrderStatusCell order={order} />
                              </td>
                              {showActionsColumn && (
                                <td className="px-4 py-3.5 align-top">{renderOrderActions(order, false)}</td>
                              )}
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>

                {ordersQuery.data.totalPages > 1 && (
                  <Pagination
                    page={page + 1}
                    pageSize={ORDERS_PAGE_SIZE}
                    total={ordersQuery.data.totalItems}
                    onPageChange={(nextPage) => updateFilter({ state, page: nextPage }, { scroll: true })}
                  />
                )}
              </div>
            )}
          </>
        )}

      <ConfirmDialog
        open={cancelTarget !== null}
        onOpenChange={(open) => {
          if (!open && !cancelling) {
            if (!cancelError) {
              cancelKeyRef.current = null;
            }
            setCancelTarget(null);
            setCancelError(undefined);
          }
        }}
        title={cancelTarget ? t("cancelDialog.title", { code: cancelTarget.code }) : ""}
        description={cancelTarget ? t("cancelDialog.description", { code: cancelTarget.code }) : ""}
        confirmLabel={t("cancelDialog.confirm")}
        cancelLabel={t("cancelDialog.keep")}
        tone="danger"
        loading={cancelling}
        error={cancelError}
        onConfirm={() => void handleConfirmCancel()}
      />
    </>
  );
}
