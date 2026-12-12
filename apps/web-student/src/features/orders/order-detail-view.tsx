"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Badge,
  Button,
  CardList,
  CardListItem,
  ConfirmDialog,
  EmptyState,
  ListCard,
  ListCardTag,
  notify,
  randomUuid,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
  focusRingInset,
  formatDateTime,
  formatTime,
  useCardMode,
} from "@thi360/ui";
import { ArrowLeft, Clock, ShieldCheck, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { SupportEntry } from "@/features/support/entry-link";
import { useEffect, useRef, useState } from "react";
import { ListReturnLink } from "@/components/list-return-link";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { withCallbackUrl } from "@/features/account/account-links";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";
import { ApiStatusError } from "@/lib/api/client";
import { BenefitList } from "@/features/storefront/benefit-list";
import { adminUrl } from "@/lib/env";
import { coarseTextHitArea, studentContainer } from "@/lib/styles";
import {
  cancelMyOrder,
  loadMyOrderDetail,
  MY_ORDER_DETAIL_QUERY_KEY,
  type OrderCancelAction,
  type OrderDetailLoader,
  type OrderLineView,
  type OrderPayAction,
  payMyOrder,
} from "./api";
import {
  extractFirstLineName,
  focusAfterDialogUnmount,
  formatOrderSupportSummary,
  hasUnsettledPayment,
  mapHistoryActorKey,
  mapOrderActionError,
  mapVnpayResponseCode,
  ORDER_STATE_TONE,
  type OrderErrorKey,
  parseHistoryReason,
  PAYMENT_STATE_TONE,
  readBenefitsSnapshot,
  shouldResetIdempotencyKey,
} from "./format";

const PAYMENTS_CARD_BREAKPOINT = 768;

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

export function OrderDetailView({
  code,
  loadCurrentSession = loadSession,
  loadOrderDetail = loadMyOrderDetail,
  payOrder = payMyOrder,
  cancelOrder = cancelMyOrder,
  navigate = (url: string) => window.location.assign(url),
}: {
  code: string;
  loadCurrentSession?: SessionLoader;
  loadOrderDetail?: OrderDetailLoader;
  payOrder?: OrderPayAction;
  cancelOrder?: OrderCancelAction;
  navigate?: (url: string) => void;
}) {
  const t = useTranslations("orders");
  const common = useTranslations("common");
  const storefront = useTranslations("storefront");
  const support = useTranslations("landing.support");
  const queryClient = useQueryClient();

  const [paying, setPaying] = useState(false);
  const [actionError, setActionError] = useState<OrderErrorKey | null>(null);
  const [cancelOpen, setCancelOpen] = useState(false);
  const [cancelling, setCancelling] = useState(false);
  const [cancelError, setCancelError] = useState<string | undefined>();

  const payKeyRef = useRef<string | null>(null);
  const cancelKeyRef = useRef<string | null>(null);
  const inFlightActionRef = useRef(false);
  const headingRef = useRef<HTMLHeadingElement | null>(null);
  const prevCodeRef = useRef(code);
  const pendingCancelFocusRef = useRef(false);

  useEffect(() => {
    if (cancelOpen || !pendingCancelFocusRef.current) return;
    pendingCancelFocusRef.current = false;
    return focusAfterDialogUnmount(() => headingRef.current);
  }, [cancelOpen]);

  useEffect(() => {
    if (prevCodeRef.current === code) return;
    prevCodeRef.current = code;
    setActionError(null);
    setCancelOpen(false);
    setCancelError(undefined);
    payKeyRef.current = null;
    cancelKeyRef.current = null;
  }, [code]);

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const userId = sessionQuery.data?.id ?? null;
  const isStudent = sessionQuery.data?.access === "EXAM";
  const orderQuery = useQuery({
    queryKey: MY_ORDER_DETAIL_QUERY_KEY(code, userId),
    queryFn: () => loadOrderDetail(code),
    enabled: isStudent,
  });

  const account: HeaderAccount = sessionQuery.data
    ? { kind: "user", session: sessionQuery.data }
    : sessionQuery.isLoading
      ? { kind: "loading" }
      : { kind: "none" };

  const order = orderQuery.data;
  const hasUnsettledOrderPayment = Boolean(
    order && order.state === "PENDING_PAYMENT" && hasUnsettledPayment(order),
  );
  const isOrderNotFound =
    orderQuery.isError &&
    orderQuery.error instanceof ApiStatusError &&
    (orderQuery.error.status === 404 || orderQuery.error.code === "ORDER_NOT_FOUND");

  const lineCount = order ? (order.lineCount ?? order.lines?.length ?? 1) : 1;
  const isMultiLine = lineCount > 1;
  const orderLines = order?.lines ?? [];
  const showLinesSection = Boolean(
    isStudent &&
      order &&
      orderLines.length > 0 &&
      (orderLines.length > 1 ||
        orderLines.some((line) => line.quantity > 1 || line.returnedUnits > 0)),
  );
  const [linesContainerRef, linesCardMode] = useCardMode<HTMLDivElement>(
    showLinesSection,
    PAYMENTS_CARD_BREAKPOINT,
  );
  const [linesScrollerRef, linesOverflow] = useInlineOverflow(showLinesSection && !linesCardMode);

  const hasPayments = Boolean(isStudent && order && order.payments.length > 0);
  const [paymentsContainerRef, paymentsCardMode] = useCardMode<HTMLDivElement>(
    hasPayments,
    PAYMENTS_CARD_BREAKPOINT,
  );
  const [paymentsScrollerRef, paymentsOverflow] = useInlineOverflow(hasPayments && !paymentsCardMode);

  const supportSummary = formatOrderSupportSummary();

  async function handlePay() {
    if (!order || inFlightActionRef.current || paying || cancelling) return;
    inFlightActionRef.current = true;
    setActionError(null);
    const key = payKeyRef.current ?? randomUuid();
    payKeyRef.current = key;
    setPaying(true);
    try {
      const response = await payOrder(order.code, key);
      payKeyRef.current = null;
      navigate(response.paymentUrl);
    } catch (error) {
      if (shouldResetIdempotencyKey(error)) {
        payKeyRef.current = null;
      }
      setActionError(mapOrderActionError(error));
      void orderQuery.refetch();
    } finally {
      inFlightActionRef.current = false;
      setPaying(false);
    }
  }

  function openCancelDialog() {
    if (inFlightActionRef.current || paying || cancelling) return;
    setCancelError(undefined);
    cancelKeyRef.current ??= randomUuid();
    setCancelOpen(true);
  }

  async function handleConfirmCancel() {
    if (!order || inFlightActionRef.current || paying || cancelling) return;
    inFlightActionRef.current = true;
    const key = cancelKeyRef.current ?? randomUuid();
    cancelKeyRef.current = key;
    setCancelling(true);
    setCancelError(undefined);
    try {
      const updated = await cancelOrder(order.code, key);
      queryClient.setQueryData(MY_ORDER_DETAIL_QUERY_KEY(code, userId), updated);
      void queryClient.invalidateQueries({ queryKey: ["me", "orders"] });
      notify.success(t("cancelDialog.success", { code: order.code }));
      pendingCancelFocusRef.current = true;
      setCancelOpen(false);
      cancelKeyRef.current = null;
      void orderQuery.refetch();
    } catch (error) {
      if (shouldResetIdempotencyKey(error)) {
        cancelKeyRef.current = null;
      }
      const errKey = mapOrderActionError(error);
      setCancelError(formatActionErrorMessage(errKey));
      setActionError(errKey);
      void orderQuery.refetch();
    } finally {
      inFlightActionRef.current = false;
      setCancelling(false);
    }
  }

  function formatStateName(rawState: string): string {
    if (
      rawState === "PENDING_PAYMENT" ||
      rawState === "PAID" ||
      rawState === "FULFILLED" ||
      rawState === "EXPIRED" ||
      rawState === "REPLACED" ||
      rawState === "CANCELLED" ||
      rawState === "REFUNDED"
    ) {
      return t(`states.${rawState}`);
    }
    return rawState;
  }

  function formatHistoryReason(rawReason: string): string {
    const parsed = parseHistoryReason(rawReason);
    if (parsed.key === "unknown") {
      return t("detail.history.reasons.unknown");
    }
    return t(`detail.history.reasons.${parsed.key}`, { ref: parsed.ref || "—" });
  }

  function formatActionErrorMessage(errKey: OrderErrorKey): string {
    if (errKey === "PRODUCT_UNAVAILABLE") {
      return t("lines.errors.PRODUCT_UNAVAILABLE");
    }
    return t(`errors.${errKey}`);
  }

  function formatLineAmount(amount: number): string {
    return amount === 0 ? t("lines.free") : storefront("price", { amount });
  }

  function renderLineUnitGroups(line: OrderLineView) {
    if (line.unitGroups.length === 0) return <span>—</span>;
    return (
      <div className="flex flex-col gap-0.5 tabular-nums">
        {line.unitGroups.map((group, idx) => {
          const priceAfterPromo = Math.max(0, group.listPriceVnd - group.promotionDiscountVnd);
          return (
            <span
              key={`${line.id}-g-${idx}-${group.listPriceVnd}-${group.promotionDiscountVnd}`}
              className="inline-flex flex-wrap items-baseline gap-1.5"
            >
              <span className="font-medium text-text">
                {t("lines.unitGroup", {
                  count: group.count,
                  price: formatLineAmount(priceAfterPromo),
                })}
              </span>
              {group.promotionDiscountVnd > 0 && (
                <s className="text-caption text-text-muted">
                  {storefront("price", { amount: group.listPriceVnd })}
                </s>
              )}
            </span>
          );
        })}
      </div>
    );
  }

  function renderActionErrorCta(error: OrderErrorKey, productCode: string) {
    if (error === "ORDER_EXPIRED" || error === "PAYMENT_ATTEMPTS_EXCEEDED") {
      return (
        <Button asChild variant="secondary" size="sm" className={coarseTextHitArea}>
          <Link href={isMultiLine ? "/cart" : `/checkout/${encodeURIComponent(productCode)}`}>
            {t("actions.createNew")}
          </Link>
        </Button>
      );
    }
    if (
      error === "PRODUCT_DISCONTINUED" ||
      error === "PRODUCT_NOT_FOUND" ||
      error === "PRODUCT_UNAVAILABLE"
    ) {
      return (
        <Button asChild variant="secondary" size="sm" className={coarseTextHitArea}>
          <ListReturnLink listPath="/exams">{t("actions.toCatalog")}</ListReturnLink>
        </Button>
      );
    }
    return null;
  }

  return (
    <div className="min-h-screen bg-page text-text">
      <StudentHeader account={account} />

      <main className={cn(studentContainer, "flex flex-col gap-6 py-10")}>
        <ListReturnLink
          listPath="/account/orders"
          className={cn(
            "inline-flex min-h-11 items-center gap-1.5 self-start rounded-sm font-medium text-primary-text hover:underline",
            focusRing,
          )}
        >
          <ArrowLeft aria-hidden className="size-4" />
          {t("backToList")}
        </ListReturnLink>

        {sessionQuery.isLoading && (
          <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-4">
            <Skeleton className="h-9.5 w-64 max-w-full" />
            <Skeleton className="h-64 w-full rounded-xl" />
          </div>
        )}

        {sessionQuery.isError && (
          <div className="rounded-xl border border-border bg-surface">
            <EmptyState
              headingLevel={1}
              icon={<TriangleAlert />}
              title={t("detail.errorTitle")}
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

        {isStudent && orderQuery.isLoading && !order && (
          <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-4">
            <Skeleton className="h-9.5 w-64 max-w-full" />
            <Skeleton className="h-64 w-full rounded-xl" />
            <Skeleton className="h-48 w-full rounded-xl" />
          </div>
        )}

        {isStudent && isOrderNotFound && (
          <div
            role="alert"
            className="flex flex-col items-start gap-4 rounded-xl border border-danger/30 bg-surface p-6 sm:p-8"
          >
            <div className="flex items-start gap-3 text-danger">
              <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0" />
              <div className="flex flex-col gap-1">
                <h1 className="text-h3 font-bold text-text">{t("notFound.title")}</h1>
                <p className="text-body text-text-secondary">{t("notFound.description")}</p>
              </div>
            </div>
            <div className="flex flex-wrap gap-3">
              <Button asChild variant="secondary">
                <Link href={withCallbackUrl("/login", `/account/orders/${encodeURIComponent(code)}`)}>
                  {t("notFound.otherAccount")}
                </Link>
              </Button>
              <Button asChild>
                <ListReturnLink listPath="/account/orders">{t("notFound.backToOrders")}</ListReturnLink>
              </Button>
            </div>
          </div>
        )}

        {isStudent && orderQuery.isError && !isOrderNotFound && !order && (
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
            <h1 className="text-title font-semibold text-text">{t("detail.errorTitle")}</h1>
            <p className="max-w-sm text-body text-text-muted">{t("errorDescription")}</p>
            <Button type="button" variant="secondary" onClick={() => void orderQuery.refetch()}>
              {common("retry")}
            </Button>
          </div>
        )}

        {isStudent && order && !isOrderNotFound && (
          <div className="motion-safe:animate-content-in flex flex-col gap-6">
            <div className="flex flex-wrap items-start justify-between gap-4">
              <div className="flex flex-col gap-2">
                <h1 ref={headingRef} tabIndex={-1} className="text-h1 font-bold text-text tabular-nums outline-hidden">
                  {t("detail.heading", { code: order.code })}
                </h1>
                <div className="flex flex-wrap items-center gap-2">
                  <StatusChip tone={ORDER_STATE_TONE[order.state]}>{t(`states.${order.state}`)}</StatusChip>
                  <span className="inline-flex h-6 items-center rounded-full bg-subtle px-2.5 text-caption font-medium text-text-secondary">
                    {order.paymentMethod === "FREE"
                      ? order.voucherDiscountVnd > 0
                        ? t("amount.freeVoucherNote")
                        : t("amount.free")
                      : t("amount.vnpay")}
                  </span>
                  {!isMultiLine && order.productType === "BUNDLE" && (
                    <span className="inline-flex h-6 items-center rounded-full bg-info-bg px-2.5 text-caption font-semibold text-info">
                      {t("bundleBadge")}
                    </span>
                  )}
                </div>
              </div>

              <div className="flex flex-wrap items-center gap-2.5">
                <SupportEntry
                  kind="ORDER"
                  id={order.id}
                  from={`/account/orders/${encodeURIComponent(order.code)}`}
                  appearance="button"
                />
                {order.state === "PENDING_PAYMENT" && (
                  <>
                    <Button
                      type="button"
                      loading={paying}
                      disabled={cancelling}
                      onClick={() => void handlePay()}
                    >
                      {t("actions.continuePayment")}
                    </Button>
                    <Button
                      type="button"
                      variant="secondary"
                      disabled={paying || cancelling}
                      onClick={openCancelDialog}
                    >
                      {t("actions.cancel")}
                    </Button>
                  </>
                )}

                {order.state === "FULFILLED" && (
                  <Button asChild>
                    <Link href="/home">{t("actions.goMyExams")}</Link>
                  </Button>
                )}

                {order.state === "REPLACED" && order.replacedByOrderCode && (
                  <Button
                    asChild
                    variant="secondary"
                    className="h-auto min-h-11 max-w-full py-2.5 text-center whitespace-normal wrap-anywhere"
                  >
                    <Link href={`/account/orders/${encodeURIComponent(order.replacedByOrderCode)}`}>
                      {t("actions.viewReplacement", { code: order.replacedByOrderCode })}
                    </Link>
                  </Button>
                )}
              </div>
            </div>

            {orderQuery.isError && (
              <div
                role="alert"
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-warning bg-warning-bg px-4 py-3.5"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-2.5 text-warning">
                  <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0" />
                  <p className="text-body">
                    <strong className="font-semibold">{t("staleTitle")}</strong>{" "}
                    <span className="text-text-secondary">
                      {orderQuery.dataUpdatedAt > 0
                        ? t("staleDescription", {
                            time: formatTime(orderQuery.dataUpdatedAt),
                          })
                        : t("staleDescriptionNoTime")}
                    </span>
                  </p>
                </div>
                <Button
                  type="button"
                  variant="secondary"
                  loading={orderQuery.isFetching}
                  onClick={() => void orderQuery.refetch()}
                >
                  {common("retry")}
                </Button>
              </div>
            )}

            {actionError && (
              <div
                role="alert"
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-danger/30 bg-danger-bg px-4 py-3.5 text-danger"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-2.5">
                  <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0" />
                  <span className="text-body">{formatActionErrorMessage(actionError)}</span>
                </div>
                {renderActionErrorCta(actionError, order.productCode)}
              </div>
            )}

            {order.state === "PAID" && (
              <div
                role="status"
                className="flex items-start gap-3 rounded-xl border border-warning bg-warning-bg px-4 py-3.5 text-warning"
              >
                <Clock aria-hidden className="mt-0.5 size-4.5 shrink-0" />
                <div className="flex flex-col gap-1 text-body text-text-secondary">
                  <strong className="font-semibold text-warning">{t("paidChecking", { code: order.code })}</strong>
                  <span>
                    {supportSummary
                      ? t("paidCheckingSupport", { code: order.code, contact: supportSummary })
                      : t("paidCheckingSupportPending", { code: order.code, pending: support("pending") })}
                  </span>
                </div>
              </div>
            )}

            {hasUnsettledOrderPayment && (
              <div
                role="status"
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-warning bg-warning-bg px-4 py-3.5 text-warning"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
                  <Clock aria-hidden className="mt-0.5 size-4.5 shrink-0" />
                  <div className="flex flex-col gap-1 text-body text-text-secondary">
                    <strong className="font-semibold text-warning">
                      {t("pendingChecking", { code: order.code })}
                    </strong>
                    <span>{t("pendingCheckingDescription")}</span>
                  </div>
                </div>
                <Button asChild variant="secondary" size="sm" className="shrink-0">
                  <Link href={`/checkout/result?order=${encodeURIComponent(order.code)}&state=checking`}>
                    {t("actions.viewPaymentStatus")}
                  </Link>
                </Button>
              </div>
            )}

            {(() => {
              const benefits = readBenefitsSnapshot(order.benefits);
              const versionNo = order.bundleVersionNo ?? order.examVersionNo;
              const displayProductTitle = isMultiLine
                ? t("lines.multiProductTitle", {
                    first:
                      orderLines[0]?.productName ??
                      extractFirstLineName(order.productName, lineCount),
                    others: lineCount - 1,
                  })
                : order.productName;

              return (
                <section
                  aria-labelledby="order-snapshot-title"
                  className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-6"
                >
                  <h2 id="order-snapshot-title" className="text-h3 font-bold text-text">
                    {t("detail.snapshotTitle")}
                  </h2>
                  <dl className="grid grid-cols-[repeat(auto-fit,minmax(min(15rem,100%),1fr))] gap-x-6 gap-y-4 tabular-nums">
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-caption text-text-muted">{t("detail.fields.buyer")}</dt>
                      <dd className="font-semibold text-text">
                        {order.buyerUsername}{" "}
                        <span className="font-normal text-text-secondary">· {order.buyerFullName}</span>
                      </dd>
                    </div>
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-caption text-text-muted">{t("detail.fields.product")}</dt>
                      <dd className="font-semibold text-text">
                        <span data-exam-content>{displayProductTitle}</span>
                        {!isMultiLine && (
                          <>
                            {" "}
                            <span className="font-normal text-text-muted">· {order.productCode}</span>
                          </>
                        )}
                      </dd>
                    </div>
                    {!isMultiLine && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-text-muted">{t("detail.fields.version")}</dt>
                        <dd className="font-medium text-text">{versionNo ? `v${versionNo}` : "—"}</dd>
                      </div>
                    )}
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-caption text-text-muted">{t("detail.fields.listPrice")}</dt>
                      <dd className="font-medium text-text">{storefront("price", { amount: order.listPriceVnd })}</dd>
                    </div>
                    {order.promotionDiscountVnd > 0 && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-text-muted">{t("detail.fields.promotion")}</dt>
                        <dd className="font-medium text-success">
                          −{storefront("price", { amount: order.promotionDiscountVnd })}
                        </dd>
                      </div>
                    )}
                    {order.voucherCode && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-text-muted">{t("detail.fields.voucher")}</dt>
                        <dd className="font-medium text-text">
                          {order.voucherCode}{" "}
                          {order.voucherDiscountVnd > 0 && (
                            <span className="text-success">
                              −{storefront("price", { amount: order.voucherDiscountVnd })}
                            </span>
                          )}
                        </dd>
                      </div>
                    )}
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-caption text-text-muted">{t("detail.fields.amountDue")}</dt>
                      <dd className="text-title font-bold text-primary-900">
                        {order.paymentMethod === "FREE" || order.amountDueVnd === 0
                          ? order.voucherDiscountVnd > 0
                            ? t("amount.freeVoucher")
                            : t("amount.freeAmount")
                          : storefront("price", { amount: order.amountDueVnd })}
                      </dd>
                    </div>
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-caption text-text-muted">{t("detail.fields.attempts")}</dt>
                      <dd className="font-medium text-text">
                        {t("detail.attemptsValue", { count: order.attemptsGranted })}
                      </dd>
                    </div>
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-caption text-text-muted">{t("detail.fields.createdAt")}</dt>
                      <dd className="font-medium text-text">{formatDateTime(order.createdAt)}</dd>
                    </div>
                    {order.expiresAt && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-text-muted">{t("detail.fields.expiresAt")}</dt>
                        <dd className="font-medium text-text">{formatDateTime(order.expiresAt)}</dd>
                      </div>
                    )}
                    {order.paidAt && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-text-muted">{t("detail.fields.paidAt")}</dt>
                        <dd className="font-medium text-text">{formatDateTime(order.paidAt)}</dd>
                      </div>
                    )}
                    {order.fulfilledAt && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-caption text-text-muted">{t("detail.fields.fulfilledAt")}</dt>
                        <dd className="font-medium text-text">{formatDateTime(order.fulfilledAt)}</dd>
                      </div>
                    )}
                  </dl>

                  <div className="border-t border-border pt-4">
                    <h3 className="mb-2 text-label font-semibold text-text">{t("detail.fields.benefits")}</h3>
                    <BenefitList benefits={benefits} />
                  </div>

                  {!showLinesSection &&
                    order.items.length > 0 &&
                    (order.productType === "BUNDLE" || order.items.length > 1) && (
                    <div className="border-t border-border pt-4">
                      <h3 className="mb-2 text-label font-semibold text-text">
                        {t("detail.itemsTitle", { count: order.items.length })}
                      </h3>
                      <ul className="flex flex-col gap-2">
                        {order.items.map((item) => (
                          <li
                            key={item.id}
                            className="flex flex-wrap items-center justify-between gap-2 rounded-lg bg-page px-3.5 py-2.5"
                          >
                            <div className="flex flex-wrap items-center gap-2">
                              <span data-exam-content className="font-medium text-text">
                                {item.examName}
                              </span>
                              <span className="text-caption text-text-muted">({item.examCode})</span>
                            </div>
                            <span className="text-field-label font-medium text-text-secondary tabular-nums">
                              {t("detail.attemptsValue", { count: item.attemptsGranted })}
                            </span>
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </section>
              );
            })()}

            {showLinesSection && (
              <section
                aria-labelledby="order-lines-title"
                className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-6"
              >
                <h2 id="order-lines-title" className="text-h3 font-bold text-text tabular-nums">
                  {t("lines.sectionTitle", { count: orderLines.length })}
                </h2>
                <div ref={linesContainerRef} className="min-w-0">
                  {linesCardMode ? (
                    <CardList
                      aria-label={t("lines.tableLabel")}
                      className="rounded-lg border border-border bg-surface"
                    >
                      {orderLines.map((line) => {
                        const promoTotal = line.unitGroups.reduce(
                          (sum, g) => sum + g.count * g.promotionDiscountVnd,
                          0,
                        );
                        const voucherTotal = line.unitGroups.reduce(
                          (sum, g) => sum + g.count * g.voucherDiscountVnd,
                          0,
                        );
                        return (
                          <CardListItem key={line.id}>
                            <div className="min-w-0 flex-1">
                              <ListCard
                                title={<span data-exam-content>{line.productName}</span>}
                                caption={
                                  <span className="tabular-nums">
                                    {line.productCode} · v{line.versionNo} ·{" "}
                                    {t("lines.attemptsPerUnit", { count: line.attemptsPerUnit })}
                                  </span>
                                }
                                tags={
                                  <>
                                    <ListCardTag>{t(`lines.productTypes.${line.productType}`)}</ListCardTag>
                                    <ListCardTag>×{line.quantity}</ListCardTag>
                                    {line.returnedUnits > 0 && (
                                      <ListCardTag>
                                        {t("lines.returnedValue", {
                                          returned: line.returnedUnits,
                                          total: line.quantity,
                                        })}
                                      </ListCardTag>
                                    )}
                                  </>
                                }
                                meta={[
                                  ...(promoTotal > 0
                                    ? [
                                        {
                                          label: t("lines.columns.promotion"),
                                          value: `−${storefront("price", { amount: promoTotal })}`,
                                        },
                                      ]
                                    : []),
                                  ...(voucherTotal > 0
                                    ? [
                                        {
                                          label: t("lines.columns.voucher"),
                                          value: `−${storefront("price", { amount: voucherTotal })}`,
                                        },
                                      ]
                                    : []),
                                  {
                                    label: t("lines.columns.lineTotal"),
                                    value: formatLineAmount(line.lineTotalVnd),
                                  },
                                ]}
                              >
                                <div className="text-caption text-text-secondary">
                                  {renderLineUnitGroups(line)}
                                </div>
                                {line.productType === "BUNDLE" &&
                                  line.items &&
                                  line.items.length > 0 && (
                                    <ul className="mt-1 flex flex-col gap-1 border-t border-border pt-2 text-caption text-text-secondary">
                                      {line.items.map((item) => (
                                        <li
                                          key={item.id}
                                          className="flex flex-wrap items-center justify-between gap-2"
                                        >
                                          <span data-exam-content className="text-text">
                                            {item.examName}
                                          </span>
                                          <span className="tabular-nums">
                                            {t("detail.attemptsValue", { count: item.attemptsGranted })}
                                          </span>
                                        </li>
                                      ))}
                                    </ul>
                                  )}
                              </ListCard>
                            </div>
                          </CardListItem>
                        );
                      })}
                    </CardList>
                  ) : (
                    <div
                      ref={linesScrollerRef}
                      role={linesOverflow ? "region" : undefined}
                      aria-label={linesOverflow ? t("lines.tableLabel") : undefined}
                      tabIndex={linesOverflow ? 0 : undefined}
                      className={cn("overflow-x-auto rounded-lg border border-border", focusRingInset)}
                    >
                      <table
                        aria-label={t("lines.tableLabel")}
                        className="w-full border-collapse text-left tabular-nums"
                      >
                        <thead>
                          <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                            <th scope="col" className="min-w-52 px-3.5 py-2.5">
                              {t("lines.columns.product")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5 text-right">
                              {t("lines.columns.quantity")}
                            </th>
                            <th scope="col" className="min-w-36 px-3.5 py-2.5">
                              {t("lines.columns.unitGroups")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5 text-right">
                              {t("lines.columns.promotion")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5 text-right">
                              {t("lines.columns.voucher")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5 text-right">
                              {t("lines.columns.lineTotal")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5 text-right">
                              {t("lines.columns.returned")}
                            </th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-border">
                          {orderLines.map((line) => {
                            const promoTotal = line.unitGroups.reduce(
                              (sum, g) => sum + g.count * g.promotionDiscountVnd,
                              0,
                            );
                            const voucherTotal = line.unitGroups.reduce(
                              (sum, g) => sum + g.count * g.voucherDiscountVnd,
                              0,
                            );
                            return (
                              <tr key={line.id}>
                                <td className="min-w-52 px-3.5 py-3 align-top">
                                  <div className="flex flex-col gap-1">
                                    <div className="flex flex-wrap items-center gap-1.5">
                                      <Badge>{t(`lines.productTypes.${line.productType}`)}</Badge>
                                      <span data-exam-content className="font-semibold text-text">
                                        {line.productName}
                                      </span>
                                    </div>
                                    <span className="text-caption text-text-muted">
                                      {line.productCode} · v{line.versionNo} ·{" "}
                                      {t("lines.attemptsPerUnit", { count: line.attemptsPerUnit })}
                                    </span>
                                    {line.productType === "BUNDLE" &&
                                      line.items &&
                                      line.items.length > 0 && (
                                        <details className="mt-1 text-caption text-text-secondary">
                                          <summary className="cursor-pointer font-medium text-primary-text">
                                            {t("lines.bundleItemsLabel", { count: line.items.length })}
                                          </summary>
                                          <ul className="mt-1.5 flex flex-col gap-1 pl-3">
                                            {line.items.map((item) => (
                                              <li
                                                key={item.id}
                                                className="flex flex-wrap items-center justify-between gap-2"
                                              >
                                                <span data-exam-content className="text-text">
                                                  {item.examName} ({item.examCode})
                                                </span>
                                                <span>
                                                  {t("detail.attemptsValue", {
                                                    count: item.attemptsGranted,
                                                  })}
                                                </span>
                                              </li>
                                            ))}
                                          </ul>
                                        </details>
                                      )}
                                  </div>
                                </td>
                                <td className="px-3.5 py-3 text-right align-top font-semibold whitespace-nowrap">
                                  {line.quantity}
                                </td>
                                <td className="min-w-36 px-3.5 py-3 align-top text-caption text-text-secondary">
                                  {renderLineUnitGroups(line)}
                                </td>
                                <td className="px-3.5 py-3 text-right align-top whitespace-nowrap">
                                  {promoTotal > 0 ? (
                                    <span className="font-medium text-success">
                                      −{storefront("price", { amount: promoTotal })}
                                    </span>
                                  ) : (
                                    <span className="text-text-muted">—</span>
                                  )}
                                </td>
                                <td className="px-3.5 py-3 text-right align-top whitespace-nowrap">
                                  {voucherTotal > 0 ? (
                                    <span className="font-medium text-primary-text">
                                      −{storefront("price", { amount: voucherTotal })}
                                    </span>
                                  ) : (
                                    <span className="text-text-muted">—</span>
                                  )}
                                </td>
                                <td className="px-3.5 py-3 text-right align-top font-semibold whitespace-nowrap text-text">
                                  {formatLineAmount(line.lineTotalVnd)}
                                </td>
                                <td className="px-3.5 py-3 text-right align-top whitespace-nowrap text-caption">
                                  {line.returnedUnits > 0 ? (
                                    <span className="font-medium text-warning">
                                      {t("lines.returnedValue", {
                                        returned: line.returnedUnits,
                                        total: line.quantity,
                                      })}
                                    </span>
                                  ) : (
                                    <span className="text-text-muted">—</span>
                                  )}
                                </td>
                              </tr>
                            );
                          })}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>
              </section>
            )}

            <section
              aria-labelledby="order-payments-title"
              className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-6"
            >
              <h2 id="order-payments-title" className="text-h3 font-bold text-text">
                {t("detail.payments.title")}
              </h2>
              {order.payments.length === 0 ? (
                <p className="text-body text-text-muted">
                  {order.paymentMethod === "FREE" ? t("detail.payments.empty") : t("detail.payments.emptyVnpay")}
                </p>
              ) : (
                <div ref={paymentsContainerRef} className="min-w-0">
                  {paymentsCardMode ? (
                    <CardList
                      aria-label={t("detail.payments.tableLabel")}
                      className="rounded-lg border border-border bg-surface"
                    >
                      {order.payments.map((payment) => (
                        <CardListItem key={payment.id}>
                          <div className="min-w-0 flex-1">
                            <ListCard
                              title={
                                <span className="tabular-nums">
                                  #{String(payment.attemptSeq).padStart(2, "0")} · {payment.txnRef}
                                </span>
                              }
                              status={
                                <StatusChip tone={PAYMENT_STATE_TONE[payment.state]}>
                                  {t(`detail.payments.states.${payment.state}`)}
                                </StatusChip>
                              }
                              tags={
                                payment.duplicate ? (
                                  <ListCardTag>{t("detail.payments.duplicate")}</ListCardTag>
                                ) : undefined
                              }
                              meta={[
                                {
                                  label: t("detail.payments.amount"),
                                  value: storefront("price", { amount: payment.amountVnd }),
                                },
                                {
                                  label: t("detail.payments.bank"),
                                  value: [payment.bankCode, payment.cardType].filter(Boolean).join(" · ") || "—",
                                },
                                {
                                  label: t("detail.payments.createdAt"),
                                  value: formatDateTime(payment.createdAt),
                                },
                              ]}
                            >
                              {payment.responseCode && payment.state !== "SUCCEEDED" && (
                                <p className="text-caption text-danger">
                                  {t(`vnpayReasons.${mapVnpayResponseCode(payment.responseCode)}`)}
                                </p>
                              )}
                            </ListCard>
                          </div>
                        </CardListItem>
                      ))}
                    </CardList>
                  ) : (
                    <div
                      ref={paymentsScrollerRef}
                      role={paymentsOverflow ? "region" : undefined}
                      aria-label={paymentsOverflow ? t("detail.payments.tableLabel") : undefined}
                      tabIndex={paymentsOverflow ? 0 : undefined}
                      className={cn("overflow-x-auto rounded-lg border border-border", focusRingInset)}
                    >
                      <table aria-label={t("detail.payments.tableLabel")} className="w-full border-collapse text-left tabular-nums">
                        <thead>
                          <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                            <th scope="col" className="px-3.5 py-2.5">
                              {t("detail.payments.attemptSeq")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5">
                              {t("detail.payments.txnRef")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5">
                              {t("detail.payments.bank")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5 text-right">
                              {t("detail.payments.amount")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5">
                              {t("detail.payments.status")}
                            </th>
                            <th scope="col" className="min-w-48 px-3.5 py-2.5">
                              {t("detail.payments.reason")}
                            </th>
                            <th scope="col" className="px-3.5 py-2.5">
                              {t("detail.payments.createdAt")}
                            </th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-border">
                          {order.payments.map((payment) => (
                            <tr key={payment.id}>
                              <td className="px-3.5 py-3 font-semibold">
                                {String(payment.attemptSeq).padStart(2, "0")}
                              </td>
                              <td className="px-3.5 py-3 font-medium text-text">{payment.txnRef}</td>
                              <td className="px-3.5 py-3 text-text-secondary">
                                {[payment.bankCode, payment.cardType].filter(Boolean).join(" · ") || "—"}
                              </td>
                              <td className="px-3.5 py-3 text-right font-semibold">
                                {storefront("price", { amount: payment.amountVnd })}
                              </td>
                              <td className="px-3.5 py-3">
                                <div className="flex flex-wrap items-center gap-1.5">
                                  <StatusChip tone={PAYMENT_STATE_TONE[payment.state]}>
                                    {t(`detail.payments.states.${payment.state}`)}
                                  </StatusChip>
                                  {payment.duplicate && (
                                    <span className="rounded-full bg-warning-bg px-2 py-0.5 text-caption font-semibold text-warning">
                                      {t("detail.payments.duplicate")}
                                    </span>
                                  )}
                                </div>
                              </td>
                              <td className="min-w-48 px-3.5 py-3 text-caption text-text-secondary">
                                {payment.responseCode && payment.state !== "SUCCEEDED"
                                  ? t(`vnpayReasons.${mapVnpayResponseCode(payment.responseCode)}`)
                                  : "—"}
                              </td>
                              <td className="px-3.5 py-3 text-text-secondary whitespace-nowrap">
                                {formatDateTime(payment.createdAt)}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>
              )}
            </section>

            <section
              aria-labelledby="order-history-title"
              className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-6"
            >
              <h2 id="order-history-title" className="text-h3 font-bold text-text">
                {t("detail.history.title")}
              </h2>
              {order.history.length === 0 ? (
                <p className="text-body text-text-muted">{t("detail.history.empty")}</p>
              ) : (
                <ol className="flex flex-col divide-y divide-border">
                  {order.history.map((entry) => (
                    <li key={entry.id} className="flex flex-wrap items-baseline justify-between gap-2 py-3 first:pt-0 last:pb-0">
                      <div className="flex flex-col gap-0.5">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="font-semibold text-text">
                            {entry.fromState
                              ? t("detail.history.transition", {
                                  from: formatStateName(entry.fromState),
                                  to: formatStateName(entry.toState),
                                })
                              : t("detail.history.created")}
                          </span>
                          <span className="text-caption text-text-muted">
                            {t(`detail.history.actors.${mapHistoryActorKey(entry.actor)}`)}
                          </span>
                        </div>
                        {entry.reason && (
                          <span className="text-caption text-text-secondary">
                            {formatHistoryReason(entry.reason)}
                          </span>
                        )}
                      </div>
                      <span className="text-caption text-text-muted tabular-nums">
                        {formatDateTime(entry.at)}
                      </span>
                    </li>
                  ))}
                </ol>
              )}
            </section>
          </div>
        )}
      </main>

      <ConfirmDialog
        open={cancelOpen}
        onOpenChange={(open) => {
          if (!open && !cancelling) {
            if (!cancelError) {
              cancelKeyRef.current = null;
            }
            setCancelOpen(false);
            setCancelError(undefined);
          }
        }}
        title={order ? t("cancelDialog.title", { code: order.code }) : ""}
        description={order ? t("cancelDialog.description", { code: order.code }) : ""}
        confirmLabel={t("cancelDialog.confirm")}
        cancelLabel={t("cancelDialog.keep")}
        tone="danger"
        loading={cancelling}
        error={cancelError}
        onConfirm={() => void handleConfirmCancel()}
      />
    </div>
  );
}
