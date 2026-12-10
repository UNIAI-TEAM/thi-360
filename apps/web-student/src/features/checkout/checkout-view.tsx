"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Badge, Button, cn, EmptyState, focusRing, randomUuid, Skeleton, StatusChip } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { ArrowLeft, Clock, Info, ShieldCheck, TriangleAlert, UserCheck } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { ListReturnLink } from "@/components/list-return-link";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { withCallbackUrl } from "@/features/account/account-links";
import { formatOrderSupportSummary, shouldResetIdempotencyKey } from "@/features/orders/format";
import {
  loadSession,
  SESSION_QUERY_KEY,
  type SessionLoader,
  type StudentSession,
} from "@/features/session/api";
import { BenefitList } from "@/features/storefront/benefit-list";
import { type ExamAccessLoader, loadExamAccess } from "@/features/storefront/exam-access";
import { isBundleProduct, rangeText, REVIEW_BUILD_MODE, scoreRangeText } from "@/features/storefront/format";
import { FormatChip } from "@/features/storefront/product-card";
import type { BundleDetailItem } from "@/features/storefront/types";
import { ApiStatusError } from "@/lib/api/client";
import { useAppNavigate } from "@/lib/use-app-navigate";
import { adminUrl } from "@/lib/env";
import { coarseTextHitArea, studentContainer } from "@/lib/styles";
import {
  CHECKOUT_PRODUCT_QUERY_KEY,
  CHECKOUT_QUOTE_QUERY_KEY,
  type CheckoutProductLoader,
  createOrder,
  fetchPriceQuote,
  loadProductForCheckout,
  type OrderCreateAction,
  OrderConflictError,
  type PriceQuote,
  type PriceQuoteAction,
  type ProductCheckoutLookup,
  ProductGoneError,
  ProductUnavailableError,
} from "./api";
import { mapVoucherErrorKey, VoucherBox, type VoucherErrorKey } from "./voucher-box";

function parseOptionalInt(raw: string | null, min: number): number | undefined {
  if (!raw || !/^\d+$/.test(raw.trim())) return undefined;
  const parsed = Number.parseInt(raw.trim(), 10);
  return Number.isSafeInteger(parsed) && parsed >= min ? parsed : undefined;
}

type SubmitErrorState =
  | { kind: "rateLimited" }
  | { kind: "paymentAttemptsExceeded" }
  | { kind: "voucher"; key: VoucherErrorKey }
  | { kind: "generic" };

export function CheckoutView({
  code,
  initialProduct,
  loadCurrentSession = loadSession,
  loadProduct = loadProductForCheckout,
  loadAccess = loadExamAccess,
  requestQuote = fetchPriceQuote,
  submitOrder = createOrder,
  navigate: navigateProp,
}: {
  code: string;
  initialProduct?: ProductCheckoutLookup;
  loadCurrentSession?: SessionLoader;
  loadProduct?: CheckoutProductLoader;
  loadAccess?: ExamAccessLoader;
  requestQuote?: PriceQuoteAction;
  submitOrder?: OrderCreateAction;
  navigate?: (url: string) => void;
}) {
  const appNavigate = useAppNavigate();
  const navigate = navigateProp ?? appNavigate;
  const t = useTranslations("checkout");
  const bundleT = useTranslations("bundle");
  const ordersT = useTranslations("orders");
  const common = useTranslations("common");
  const storefront = useTranslations("storefront");
  const detailRights = useTranslations("storefront.detail.rights");
  const detailCols = useTranslations("storefront.detail.columns");
  const detailHow = useTranslations("storefront.detail.how");
  const support = useTranslations("landing.support");
  const locale = useLocale();
  const searchParams = useSearchParams();
  const queryClient = useQueryClient();

  const seenVersionNo = parseOptionalInt(searchParams.get("v"), 1);
  const seenPrice = parseOptionalInt(searchParams.get("p"), 0);
  const currentQueryString = searchParams.toString();
  const currentCheckoutPath = useMemo(() => {
    const base = `/checkout/${encodeURIComponent(code)}`;
    return currentQueryString ? `${base}?${currentQueryString}` : base;
  }, [code, currentQueryString]);

  const [baselineSession, setBaselineSession] = useState<StudentSession | null>(null);
  const [accountConflict, setAccountConflict] = useState<{
    previousUsername: string;
    current: StudentSession;
  } | null>(null);
  const [overrideQuote, setOverrideQuote] = useState<PriceQuote | null>(null);
  const [goneProduct, setGoneProduct] = useState<{ code: string; name: string } | null>(null);
  const [bundleUnavailable, setBundleUnavailable] = useState(false);
  const [priceChangedSeen, setPriceChangedSeen] = useState<{ seenPrice?: number } | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<SubmitErrorState | null>(null);
  const [voucherResetVersion, setVoucherResetVersion] = useState(0);

  const idempotencyKeyRef = useRef<string | null>(null);
  const inFlightSubmitRef = useRef(false);
  const paySectionRef = useRef<HTMLDivElement | null>(null);
  const payButtonRef = useRef<HTMLButtonElement | null>(null);
  const prevCodeRef = useRef(code);

  useEffect(() => {
    if (prevCodeRef.current === code) return;
    prevCodeRef.current = code;
    setOverrideQuote(null);
    setGoneProduct(null);
    setBundleUnavailable(false);
    setPriceChangedSeen(null);
    setSubmitError(null);
    setVoucherResetVersion((v) => v + 1);
    idempotencyKeyRef.current = null;
  }, [code]);

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 0,
    refetchOnWindowFocus: true,
    retry: false,
  });

  const liveSession = sessionQuery.data;
  if (!baselineSession && liveSession?.access === "EXAM") {
    setBaselineSession(liveSession);
  }

  const isSessionUnauthorized =
    sessionQuery.isError &&
    sessionQuery.error instanceof ApiStatusError &&
    sessionQuery.error.status === 401;

  const isStudent = liveSession?.access === "EXAM";
  const acknowledgedSession = baselineSession ?? (isStudent ? liveSession : null);
  const accountChanged =
    accountConflict ??
    (baselineSession && liveSession && liveSession.access === "EXAM" && liveSession.id !== baselineSession.id
      ? { previousUsername: baselineSession.username, current: liveSession }
      : null);

  const productQuery = useQuery({
    queryKey: CHECKOUT_PRODUCT_QUERY_KEY(code),
    queryFn: () => loadProduct(code),
    initialData: initialProduct,
    enabled: !initialProduct && !goneProduct,
  });

  const baseQuoteQueryKey = CHECKOUT_QUOTE_QUERY_KEY(
    code,
    seenVersionNo,
    seenPrice,
    acknowledgedSession?.id ?? null,
  );

  const preQuoteLookup: ProductCheckoutLookup | undefined = goneProduct
    ? { status: "gone", product: goneProduct }
    : (productQuery.data ?? initialProduct);
  const preQuoteProduct =
    preQuoteLookup?.status === "ok"
      ? preQuoteLookup.product
      : preQuoteLookup?.status === "unavailable"
        ? preQuoteLookup.product
        : undefined;

  const baseQuoteQuery = useQuery({
    queryKey: baseQuoteQueryKey,
    queryFn: () =>
      requestQuote({
        code,
        ...(seenPrice !== undefined ? { seenPrice } : {}),
        ...(seenVersionNo !== undefined ? { seenVersionNo } : {}),
      }),
    enabled:
      isStudent &&
      Boolean(preQuoteProduct) &&
      !goneProduct &&
      !bundleUnavailable &&
      preQuoteLookup?.status !== "unavailable",
    retry: false,
  });

  const quoteGoneProduct =
    baseQuoteQuery.error instanceof ProductGoneError ? baseQuoteQuery.error.product : null;
  const resolvedGoneProduct = goneProduct ?? quoteGoneProduct;
  const quoteUnavailable =
    baseQuoteQuery.error instanceof ProductUnavailableError ||
    (baseQuoteQuery.error instanceof ApiStatusError &&
      baseQuoteQuery.error.status === 409 &&
      baseQuoteQuery.error.code === "PRODUCT_UNAVAILABLE");

  const activeQuote = overrideQuote ?? baseQuoteQuery.data;

  const needsProductVersionSync = Boolean(
    activeQuote &&
      preQuoteProduct &&
      activeQuote.versionNo !== preQuoteProduct.versionNo &&
      !resolvedGoneProduct &&
      !bundleUnavailable &&
      !quoteUnavailable &&
      preQuoteLookup?.status !== "unavailable",
  );

  const versionProductQuery = useQuery({
    queryKey: [...CHECKOUT_PRODUCT_QUERY_KEY(code), "version", activeQuote?.versionNo ?? null],
    queryFn: () => loadProduct(code),
    enabled: needsProductVersionSync,
    retry: false,
    staleTime: 0,
  });

  const effectiveLookup: ProductCheckoutLookup | undefined = resolvedGoneProduct
    ? { status: "gone", product: resolvedGoneProduct }
    : needsProductVersionSync && versionProductQuery.data
      ? versionProductQuery.data
      : (productQuery.data ?? initialProduct);
  const product =
    effectiveLookup?.status === "ok" || effectiveLookup?.status === "unavailable"
      ? effectiveLookup.product
      : undefined;
  const isProductUnavailable =
    effectiveLookup?.status === "unavailable" || bundleUnavailable || quoteUnavailable;
  const isBundle = product ? isBundleProduct(product) : false;
  const bundleItems: BundleDetailItem[] = isBundle ? (product?.items ?? []) : [];

  const isProductVersionLoading = Boolean(
    needsProductVersionSync && (versionProductQuery.isPending || versionProductQuery.isFetching),
  );
  const isProductVersionMismatch = Boolean(
    needsProductVersionSync &&
      !isProductVersionLoading &&
      !versionProductQuery.isError &&
      effectiveLookup?.status === "ok" &&
      product &&
      activeQuote &&
      product.versionNo !== activeQuote.versionNo,
  );
  const isProductVersionError = Boolean(
    needsProductVersionSync &&
      !isProductVersionLoading &&
      (versionProductQuery.isError || isProductVersionMismatch),
  );
  const isProductVersionPending = isProductVersionLoading || isProductVersionError;

  const accessQuery = useQuery({
    queryKey: ["checkout", "access", code, acknowledgedSession?.id ?? null],
    queryFn: () => loadAccess([code]),
    enabled: isStudent && Boolean(product),
    staleTime: 0,
  });

  const hasBaselineMismatch = useMemo(() => {
    if (!activeQuote) return false;
    if (baseQuoteQuery.data?.changed) return true;
    if (!overrideQuote?.voucher && activeQuote.changed) return true;
    if (seenVersionNo !== undefined && activeQuote.versionNo !== seenVersionNo) return true;
    if (baseQuoteQuery.data && activeQuote.versionNo !== baseQuoteQuery.data.versionNo) return true;
    if (!overrideQuote && seenPrice !== undefined && activeQuote.finalPrice !== seenPrice) return true;
    return false;
  }, [activeQuote, baseQuoteQuery.data, overrideQuote, seenVersionNo, seenPrice]);

  const showPriceChangedBanner = Boolean(priceChangedSeen || hasBaselineMismatch);
  const displaySeenPrice = priceChangedSeen?.seenPrice ?? seenPrice;

  const isAccessForbidden = accessQuery.data?.kind === "forbidden";
  const accessUnavailable =
    accessQuery.isLoading || accessQuery.isError || accessQuery.data?.kind !== "rows";

  const forbiddenSessionKey = `${code}:${acknowledgedSession?.id ?? ""}`;
  const forbiddenRefetchKeyRef = useRef<string | null>(null);
  const { refetch: refetchSession } = sessionQuery;

  useEffect(() => {
    if (!isAccessForbidden) {
      forbiddenRefetchKeyRef.current = null;
      return;
    }
    if (forbiddenRefetchKeyRef.current === forbiddenSessionKey) return;
    forbiddenRefetchKeyRef.current = forbiddenSessionKey;
    void refetchSession();
  }, [forbiddenSessionKey, isAccessForbidden, refetchSession]);

  const accessRow = useMemo(() => {
    if (accessQuery.data?.kind !== "rows") return undefined;
    return accessQuery.data.rows.find((row) => row.code === code);
  }, [accessQuery.data, code]);

  const bundleAccessItems = useMemo(
    () => (isBundle && accessRow?.items ? accessRow.items : []),
    [accessRow, isBundle],
  );
  const accessByExamCode = useMemo(
    () => new Map(bundleAccessItems.map((item) => [item.code, item])),
    [bundleAccessItems],
  );

  const pendingOrderCode = accessRow?.pendingOrderCode ?? null;
  const isBlockedByChecking = Boolean(accessRow && (accessRow.state === "CHECKING" || accessRow.hasPendingFulfillment));
  const hasExistingAccess = Boolean(accessRow && (accessRow.state === "CAN_START" || accessRow.state === "IN_PROGRESS"));

  const account: HeaderAccount = liveSession
    ? { kind: "user", session: liveSession }
    : sessionQuery.isLoading || isSessionUnauthorized
      ? { kind: "loading" }
      : { kind: "none" };

  const displaySession = accountChanged ? accountChanged.current : (acknowledgedSession ?? liveSession);
  const supportSummary = formatOrderSupportSummary();

  async function handleAcknowledgeNewAccount() {
    if (!accountChanged) return;
    const nextUser = accountChanged.current;
    setBaselineSession(nextUser);
    setAccountConflict(null);
    setOverrideQuote(null);
    setPriceChangedSeen(null);
    setSubmitError(null);
    setVoucherResetVersion((v) => v + 1);
    idempotencyKeyRef.current = null;
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ["checkout", "access", code] }),
      queryClient.invalidateQueries({ queryKey: ["checkout", "quote", code] }),
    ]);
  }

  function handleRetryProductVersion() {
    if (
      isProductVersionMismatch &&
      product &&
      activeQuote &&
      product.versionNo > activeQuote.versionNo
    ) {
      setOverrideQuote(null);
      setVoucherResetVersion((v) => v + 1);
      idempotencyKeyRef.current = null;
      void baseQuoteQuery.refetch();
      void versionProductQuery.refetch();
      return;
    }
    void versionProductQuery.refetch();
  }

  async function handleCreateOrder() {
    if (
      inFlightSubmitRef.current ||
      submitting ||
      accessUnavailable ||
      isBlockedByChecking ||
      isProductUnavailable ||
      isProductVersionPending ||
      Boolean(accountChanged) ||
      !activeQuote ||
      !acknowledgedSession
    ) {
      return;
    }

    inFlightSubmitRef.current = true;
    setSubmitting(true);
    setSubmitError(null);

    const idempotencyKey = idempotencyKeyRef.current ?? randomUuid();
    idempotencyKeyRef.current = idempotencyKey;

    try {
      const response = await submitOrder(
        {
          code,
          expectedAccountId: acknowledgedSession.id,
          expectedAmountDue: activeQuote.finalPrice,
          expectedVersionNo: activeQuote.versionNo,
          ...(activeQuote.voucher ? { voucherCode: activeQuote.voucher.code } : {}),
        },
        idempotencyKey,
      );

      idempotencyKeyRef.current = null;

      if (response.next === "FULFILLED") {
        navigate(`/checkout/result?order=${encodeURIComponent(response.order.code)}`);
        return;
      }
      if (response.next === "CHECKING") {
        navigate(`/checkout/result?order=${encodeURIComponent(response.order.code)}&state=checking`);
        return;
      }
      if (response.paymentUrl) {
        navigate(response.paymentUrl);
        return;
      }
      navigate(`/checkout/result?order=${encodeURIComponent(response.order.code)}`);
    } catch (error) {
      if (shouldResetIdempotencyKey(error)) {
        idempotencyKeyRef.current = null;
      }

      if (error instanceof ProductGoneError) {
        setGoneProduct(error.product);
        return;
      }

      if (
        error instanceof ProductUnavailableError ||
        (error instanceof OrderConflictError && error.code === "PRODUCT_UNAVAILABLE") ||
        (error instanceof ApiStatusError && error.status === 409 && error.code === "PRODUCT_UNAVAILABLE")
      ) {
        setBundleUnavailable(true);
        return;
      }

      if (error instanceof OrderConflictError) {
        if (error.code === "PRICE_CHANGED" && error.quote) {
          setPriceChangedSeen({ seenPrice: activeQuote.finalPrice });
          setOverrideQuote(error.quote);
          setVoucherResetVersion((v) => v + 1);
          return;
        }
        if (error.code === "ACCOUNT_CHANGED") {
          const refreshed = await sessionQuery.refetch();
          const current = refreshed.isSuccess ? refreshed.data : null;
          if (current && current.access === "EXAM" && current.id !== acknowledgedSession.id) {
            setAccountConflict({
              previousUsername: acknowledgedSession.username,
              current,
            });
          } else if (!current || current.access !== "EXAM") {
            navigate(withCallbackUrl("/login", currentCheckoutPath));
          } else {
            setSubmitError({ kind: "generic" });
          }
          return;
        }
      }

      if (error instanceof ApiStatusError) {
        if (error.status === 401) {
          const res = await sessionQuery.refetch();
          if (res.isSuccess) {
            setSubmitError({ kind: "generic" });
          }
          return;
        }
        if (error.status === 429 || error.code === "RATE_LIMITED") {
          setSubmitError({ kind: "rateLimited" });
          return;
        }
        if (error.status === 422 || error.code === "PAYMENT_ATTEMPTS_EXCEEDED" || error.code?.startsWith("VOUCHER_")) {
          if (error.code === "PAYMENT_ATTEMPTS_EXCEEDED") {
            setSubmitError({ kind: "paymentAttemptsExceeded" });
            return;
          }
          if (error.code?.startsWith("VOUCHER_")) {
            setSubmitError({ kind: "voucher", key: mapVoucherErrorKey(error) });
            setOverrideQuote(null);
            setVoucherResetVersion((v) => v + 1);
            void baseQuoteQuery.refetch();
            return;
          }
        }
      }

      setSubmitError({ kind: "generic" });
    } finally {
      inFlightSubmitRef.current = false;
      setSubmitting(false);
    }
  }

  function renderSubmitErrorText(err: SubmitErrorState): string {
    if (err.kind === "rateLimited") return t("summary.errorRateLimited");
    if (err.kind === "paymentAttemptsExceeded") return ordersT("errors.PAYMENT_ATTEMPTS_EXCEEDED");
    if (err.kind === "voucher") {
      if (err.key === "VOUCHER_NOT_APPLICABLE" && isBundle) {
        return t("voucher.errors.VOUCHER_NOT_APPLICABLE_BUNDLE");
      }
      return t(`voucher.errors.${err.key}`);
    }
    return t("summary.errorGeneric");
  }

  function renderAccessBanner() {
    if (accessQuery.isError || isAccessForbidden) {
      return (
        <section
          role="alert"
          className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-danger/30 bg-danger-bg p-5"
        >
          <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
            <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-danger" />
            <div className="flex flex-col gap-1">
              <h2 className="text-title font-semibold text-danger">{t("accessBanner.loadErrorTitle")}</h2>
              <p className="text-body text-text-secondary">{t("accessBanner.loadErrorDescription")}</p>
            </div>
          </div>
          <Button
            type="button"
            variant="secondary"
            onClick={() => {
              if (isAccessForbidden) {
                void sessionQuery.refetch();
              }
              void accessQuery.refetch();
            }}
          >
            {common("retry")}
          </Button>
        </section>
      );
    }

    if (!accessRow) return null;

    const checkingBanner = isBlockedByChecking ? (
      <section
        role="status"
        className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-warning border-l-4 bg-warning-bg p-5"
      >
        <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
          <Clock aria-hidden className="mt-0.5 size-5 shrink-0 text-warning" />
          <div className="flex flex-col gap-1">
            <h2 className="text-title font-semibold text-warning">
              {t("accessBanner.checkingTitle", { orderCode: pendingOrderCode ?? "" })}
            </h2>
            <p className="text-body text-text-secondary">{t("accessBanner.checkingDescription")}</p>
          </div>
        </div>
        <Button asChild variant="secondary" className="shrink-0">
          <Link
            href={
              pendingOrderCode
                ? `/checkout/result?order=${encodeURIComponent(pendingOrderCode)}&state=checking`
                : "/account/orders"
            }
          >
            {t("accessBanner.viewPaymentStatus")}
          </Link>
        </Button>
      </section>
    ) : null;

    if (isBundle && bundleAccessItems.length > 0) {
      const ownedBundleItems = bundleAccessItems.filter((item) => item.attemptsLeft > 0);
      const pendingBundleItems = bundleAccessItems.filter(
        (item) => item.hasPendingFulfillment || item.state === "CHECKING",
      );
      if (ownedBundleItems.length === 0 && pendingBundleItems.length === 0 && !checkingBanner) {
        return null;
      }
      return (
        <div className="flex flex-col gap-3">
          {checkingBanner}
          {ownedBundleItems.length > 0 && (
            <section
              role="status"
              className="flex flex-col gap-2 rounded-xl border border-border-primary bg-info-bg p-5 text-body text-text"
            >
              {ownedBundleItems.map((item) => (
                <p key={item.examId || item.code} className="flex items-start gap-2.5">
                  <Info aria-hidden className="mt-0.5 size-4.5 shrink-0 text-info" />
                  <span>
                    {bundleT.rich("detail.existingEntitlement", {
                      count: item.attemptsLeft,
                      name: item.name,
                      examContent: (chunks) => (
                        <span data-exam-content className="font-semibold">
                          {chunks}
                        </span>
                      ),
                    })}
                  </span>
                </p>
              ))}
            </section>
          )}
          {pendingBundleItems.length > 0 && (
            <section
              role="status"
              className="flex flex-col gap-2 rounded-xl border border-warning bg-warning-bg p-5 text-body text-text"
            >
              {pendingBundleItems.map((item) => (
                <p key={item.examId || item.code} className="flex items-start gap-2.5">
                  <Clock aria-hidden className="mt-0.5 size-4.5 shrink-0 text-warning" />
                  <span>
                    {item.pendingOrderCode
                      ? bundleT.rich("checkout.pendingExamOrder", {
                          orderCode: item.pendingOrderCode,
                          name: item.name,
                          examContent: (chunks) => (
                            <span data-exam-content className="font-semibold">
                              {chunks}
                            </span>
                          ),
                        })
                      : bundleT.rich("checkout.pendingExamOrderNoCode", {
                          name: item.name,
                          examContent: (chunks) => (
                            <span data-exam-content className="font-semibold">
                              {chunks}
                            </span>
                          ),
                        })}
                  </span>
                </p>
              ))}
            </section>
          )}
        </div>
      );
    }

    if (checkingBanner) {
      return checkingBanner;
    }

    if (hasExistingAccess) {
      const isInProgress = accessRow.state === "IN_PROGRESS" && Boolean(accessRow.activeAttemptId);
      const enterHref = isInProgress
        ? `/attempts/${encodeURIComponent(accessRow.activeAttemptId!)}`
        : accessRow.entitlementId
          ? `/prepare/${encodeURIComponent(accessRow.entitlementId)}`
          : "/home";

      return (
        <section
          role="status"
          className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-border-primary bg-primary-50 p-5"
        >
          <div className="flex min-w-0 flex-1 basis-72 flex-col gap-1">
            <h2 className="text-title font-semibold text-primary-text">
              {isInProgress
                ? t("accessBanner.existingInProgressTitle", { count: accessRow.attemptsLeft })
                : t("accessBanner.existingTitle", { count: accessRow.attemptsLeft })}
            </h2>
          </div>
          <div className="flex flex-wrap items-center gap-2.5">
            <Button asChild variant="exam">
              <Link href={enterHref} prefetch={false}>
                {isInProgress ? t("accessBanner.continueAttempt") : t("accessBanner.enterExam")}
              </Link>
            </Button>
            <Button
              type="button"
              variant="secondary"
              onClick={() => {
                paySectionRef.current?.scrollIntoView({ behavior: "smooth", block: "center" });
                payButtonRef.current?.focus();
              }}
            >
              {t("accessBanner.buyMore")}
            </Button>
          </div>
        </section>
      );
    }

    return null;
  }

  function renderSkeleton() {
    return (
      <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-4">
        <Skeleton className="h-9 w-64" />
        <Skeleton className="h-44 w-full rounded-xl" />
        <Skeleton className="h-64 w-full rounded-xl" />
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-page text-text">
      <StudentHeader account={account} />

      <main className={cn(studentContainer, "flex flex-col gap-6 py-8")}>
        <div className="flex flex-wrap items-center gap-3 text-body">
          <Link
            href={`/exams/${encodeURIComponent(code)}`}
            className={cn(
              "inline-flex min-h-11 items-center gap-1.5 rounded-sm font-medium text-text-secondary transition-colors duration-(--duration-fast) ease-(--ease-out) hover:text-text motion-reduce:transition-none",
              focusRing,
            )}
          >
            <ArrowLeft aria-hidden className="size-4" />
            {isBundle || (effectiveLookup?.status === "unavailable" && !product)
              ? bundleT("checkout.backToBundle")
              : t("backToExam")}
          </Link>
        </div>

        {sessionQuery.isLoading || isSessionUnauthorized ? (
          renderSkeleton()
        ) : sessionQuery.isError && !liveSession ? (
          <EmptyState
            headingLevel={1}
            icon={<TriangleAlert />}
            title={t("loadError.title")}
            description={t("loadError.description")}
            action={
              <Button type="button" variant="secondary" onClick={() => void sessionQuery.refetch()}>
                {common("retry")}
              </Button>
            }
          />
        ) : !liveSession ? (
          renderSkeleton()
        ) : liveSession.access !== "EXAM" ? (
          <EmptyState
            headingLevel={1}
            icon={<TriangleAlert />}
            title={t("account.adminBlockedTitle")}
            description={t("account.adminBlockedDescription")}
            action={
              <Button asChild variant="primary">
                <a href={adminUrl()}>{t("account.adminBlockedCta")}</a>
              </Button>
            }
          />
        ) : !effectiveLookup && productQuery.isLoading ? (
          renderSkeleton()
        ) : effectiveLookup?.status === "notFound" ? (
          <EmptyState
            headingLevel={1}
            icon={<TriangleAlert />}
            title={t("notFound.title")}
            description={t("notFound.description")}
            action={
              <Button asChild variant="primary">
                <ListReturnLink listPath="/exams">{t("backToCatalog")}</ListReturnLink>
              </Button>
            }
          />
        ) : effectiveLookup?.status === "gone" ? (
          <div className="flex flex-col items-center gap-3 px-6 py-12 text-center">
            <div
              aria-hidden
              className="grid size-12 place-items-center rounded-full bg-primary-50 text-primary-text [&_svg]:size-6"
            >
              <TriangleAlert />
            </div>
            <h1 className="text-title font-semibold text-text">{t("gone.title")}</h1>
            <p className="max-w-sm text-body text-text-muted">
              {t.rich("gone.description", {
                name: effectiveLookup.product.name,
                examContent: (chunks) => <span data-exam-content>{chunks}</span>,
              })}
            </p>
            <Button asChild variant="primary">
              <ListReturnLink listPath="/exams">{t("backToCatalog")}</ListReturnLink>
            </Button>
          </div>
        ) : effectiveLookup?.status === "unavailable" && !product ? (
          <div
            role="alert"
            className="flex flex-col items-center gap-4 rounded-xl border border-warning bg-warning-bg px-6 py-10 text-center"
          >
            <span
              aria-hidden
              className="grid size-12 place-items-center rounded-full bg-surface text-warning [&_svg]:size-6"
            >
              <TriangleAlert />
            </span>
            <h1 className="text-title font-semibold text-warning">{bundleT("checkout.unavailableTitle")}</h1>
            <p className="max-w-md text-body text-text">{bundleT("detail.unavailableBody")}</p>
            <div className="flex flex-wrap justify-center gap-3">
              <Button asChild variant="secondary">
                <Link href={`/exams/${encodeURIComponent(code)}`}>{bundleT("checkout.unavailableActionBack")}</Link>
              </Button>
              <Button asChild variant="primary">
                <ListReturnLink listPath="/exams">{t("backToCatalog")}</ListReturnLink>
              </Button>
            </div>
          </div>
        ) : !product ? (
          <EmptyState
            headingLevel={1}
            icon={<TriangleAlert />}
            title={t("loadError.title")}
            description={t("loadError.description")}
            action={
              <Button type="button" variant="secondary" onClick={() => void productQuery.refetch()}>
                {common("retry")}
              </Button>
            }
          />
        ) : (
          <div className="motion-safe:animate-content-in flex flex-col gap-6">
            <header className="flex flex-col gap-1.5">
              <h1 className="text-h2 font-bold tracking-tight text-text">{t("heading")}</h1>
              <p className="text-body text-text-secondary">
                {isBundle ? bundleT("checkout.subtitle") : t("subtitle")}
              </p>
            </header>

            {isProductUnavailable && (
              <section
                role="alert"
                className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-warning bg-warning-bg p-5 text-body text-text"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
                  <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-warning" />
                  <div className="flex flex-col gap-1">
                    <h2 className="text-title font-semibold text-warning">{bundleT("checkout.unavailableTitle")}</h2>
                    <p className="text-body text-text">{bundleT("checkout.unavailableBody")}</p>
                  </div>
                </div>
                <Button asChild variant="secondary" className="shrink-0">
                  <Link href={`/exams/${encodeURIComponent(code)}`}>{bundleT("checkout.unavailableActionBack")}</Link>
                </Button>
              </section>
            )}

            {accountChanged && (
              <section
                role="alert"
                className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-danger/30 bg-danger-bg p-5"
              >
                <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
                  <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-danger" />
                  <div className="flex flex-col gap-1">
                    <h2 className="text-title font-semibold text-danger">{t("account.changedTitle")}</h2>
                    <p className="text-body text-text-secondary">
                      {t("account.changedDescription", {
                        previous: accountChanged.previousUsername,
                        current: accountChanged.current.username,
                      })}
                    </p>
                  </div>
                </div>
                <Button
                  type="button"
                  variant="primary"
                  onClick={() => void handleAcknowledgeNewAccount()}
                  className="h-auto min-h-11 max-w-full py-2.5 text-center whitespace-normal wrap-anywhere"
                >
                  {t("account.continueAsCurrent", { username: accountChanged.current.username })}
                </Button>
              </section>
            )}

            {showPriceChangedBanner && activeQuote && (
              <section
                role="status"
                className="flex items-start gap-3 rounded-xl border border-warning bg-warning-bg p-4"
              >
                <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-warning" />
                <div className="flex flex-col gap-1">
                  <h2 className="text-label font-semibold text-warning">{t("priceChanged.title")}</h2>
                  <p className="text-body text-text-secondary">
                    {displaySeenPrice !== undefined && displaySeenPrice !== activeQuote.finalPrice
                      ? t("priceChanged.descriptionWithSeen", {
                          latest: storefront("price", { amount: activeQuote.finalPrice }),
                          seen: storefront("price", { amount: displaySeenPrice }),
                        })
                      : t("priceChanged.description", {
                          latest: storefront("price", { amount: activeQuote.finalPrice }),
                        })}
                  </p>
                </div>
              </section>
            )}

            {renderAccessBanner()}

            <div className="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1.15fr)_minmax(0,0.85fr)]">
              <div className="flex flex-col gap-5">
                {displaySession && (
                  <section
                    aria-labelledby="checkout-account-heading"
                    className="flex flex-col gap-3 rounded-xl border border-border bg-surface p-5"
                  >
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <h2
                        id="checkout-account-heading"
                        className="inline-flex items-center gap-2 text-title font-semibold text-text"
                      >
                        <UserCheck aria-hidden className="size-4 text-primary-text" />
                        {t("account.title")}
                      </h2>
                      <Link
                        href={withCallbackUrl("/login", currentCheckoutPath)}
                        className={cn(
                          "inline-flex items-center rounded-sm text-caption font-semibold text-primary-text hover:underline",
                          focusRing,
                          coarseTextHitArea,
                        )}
                      >
                        {t("account.switchAccount")}
                      </Link>
                    </div>
                    <div className="flex flex-col gap-0.5 rounded-lg bg-page px-3.5 py-2.5">
                      <span className="font-semibold text-text">
                        {displaySession.fullName?.trim() || displaySession.username}
                      </span>
                      <span className="text-caption text-text-secondary">{displaySession.username}</span>
                    </div>
                    <p className="text-body text-text-secondary">
                      {isBundle
                        ? bundleT("checkout.grantNotice", {
                            count: bundleItems.length,
                            username: displaySession.username,
                          })
                        : t("account.grantNotice", { username: displaySession.username })}
                    </p>
                  </section>
                )}

                <section
                  aria-labelledby="checkout-product-heading"
                  className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-5"
                >
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="inline-flex min-h-6 items-center rounded-full bg-subtle px-2.5 py-0.5 text-caption font-medium text-text-secondary">
                      {pickName(product.examKind, locale) || product.examKind.code}
                    </span>
                    <FormatChip format={product.format} scopeLabel={product.scopeLabel} />
                    {isBundle && <Badge>{bundleT("detail.examCountValue", { count: bundleItems.length })}</Badge>}
                    {product.buildMode === REVIEW_BUILD_MODE && (
                      <span className="inline-flex min-h-6 items-center rounded-full bg-info-bg px-2.5 py-0.5 text-caption font-semibold text-info">
                        {storefront("review")}
                      </span>
                    )}
                    <StatusChip tone="neutral" className="ml-auto">
                      {t("product.version", { version: activeQuote?.versionNo ?? product.versionNo })}
                    </StatusChip>
                  </div>

                  <div className="flex flex-col gap-1">
                    <span className="text-caption font-medium text-text-muted">
                      {isBundle ? bundleT("checkout.sectionTitle") : t("product.sectionTitle")}
                    </span>
                    <h2 id="checkout-product-heading" data-exam-content className="text-h3 font-bold text-text">
                      {isProductVersionPending && activeQuote?.productName ? activeQuote.productName : product.name}
                    </h2>
                  </div>

                  {isProductVersionLoading ? (
                    <div
                      aria-busy="true"
                      aria-live="polite"
                      className="flex flex-col gap-3 border-t border-border pt-3"
                    >
                      <p className="text-caption text-text-secondary">
                        {t("product.updatingVersion", { version: activeQuote?.versionNo ?? product.versionNo })}
                      </p>
                      <Skeleton className="h-4 w-48" />
                      <Skeleton className="h-4 w-64" />
                      <Skeleton className="h-4 w-40" />
                    </div>
                  ) : isProductVersionError ? (
                    <div
                      role="alert"
                      className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-danger/30 bg-danger-bg p-4"
                    >
                      <div className="flex min-w-0 flex-1 basis-56 items-start gap-2.5">
                        <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0 text-danger" />
                        <div className="flex flex-col gap-0.5">
                          <p className="text-label font-semibold text-danger">
                            {t("product.versionLoadErrorTitle", {
                              version: activeQuote?.versionNo ?? product.versionNo,
                            })}
                          </p>
                          <p className="text-caption text-text-secondary">
                            {t("product.versionLoadErrorDescription")}
                          </p>
                        </div>
                      </div>
                      <Button type="button" variant="secondary" size="sm" onClick={handleRetryProductVersion}>
                        {common("retry")}
                      </Button>
                    </div>
                  ) : (
                    <>
                      {isBundle ? (
                        <div className="flex flex-col gap-3">
                          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-body text-text-secondary">
                            <span>
                              {bundleT("detail.attemptsPerExam", {
                                count: activeQuote?.attemptsGranted ?? product.attemptsGranted,
                              })}
                            </span>
                            {rangeText(product.questionCount, locale) && (
                              <span>
                                {storefront("units.questions", {
                                  value: rangeText(product.questionCount, locale)!,
                                  count: product.questionCount?.max ?? 0,
                                })}
                              </span>
                            )}
                            {rangeText(product.durationMinutes, locale) && (
                              <span>
                                {storefront("units.minutes", {
                                  value: rangeText(product.durationMinutes, locale)!,
                                  count: product.durationMinutes?.max ?? 0,
                                })}
                              </span>
                            )}
                          </div>

                          {bundleItems.length > 0 && (
                            <ul
                              aria-label={bundleT("checkout.tableCaption")}
                              className="m-0 flex list-none flex-col divide-y divide-border rounded-lg border border-border p-0"
                            >
                              {bundleItems.map((item) => {
                                const subjectLabel = item.subjectName ? pickName(item.subjectName, locale) : "";
                                const q = rangeText(item.questionCount, locale);
                                const d = rangeText(item.durationMinutes, locale);
                                const p = scoreRangeText(item.maxPoints, locale);
                                const existing = accessByExamCode.get(item.code);

                                return (
                                  <li key={item.examId || item.code} className="flex flex-col gap-1.5 px-3.5 py-3">
                                    <div className="flex flex-wrap items-center gap-1.5">
                                      <span data-exam-content className="font-semibold wrap-break-word text-text">
                                        {item.name}
                                      </span>
                                      {item.buildMode === REVIEW_BUILD_MODE && (
                                        <span className="inline-flex min-h-6 items-center rounded-full bg-info-bg px-2 py-0.5 text-caption font-semibold text-info">
                                          {storefront("review")}
                                        </span>
                                      )}
                                    </div>
                                    {subjectLabel && (
                                      <p className="text-caption text-text-muted">{subjectLabel}</p>
                                    )}
                                    <dl className="m-0 flex flex-wrap items-baseline gap-x-4 gap-y-1 text-caption text-text-secondary tabular-nums">
                                      {q !== null && (
                                        <div className="flex items-baseline gap-1">
                                          <dt className="sr-only">{detailCols("questions")}</dt>
                                          <dd className="m-0">
                                            {storefront("units.questions", {
                                              value: q,
                                              count: item.questionCount?.max ?? 0,
                                            })}
                                          </dd>
                                        </div>
                                      )}
                                      {d !== null && (
                                        <div className="flex items-baseline gap-1">
                                          <dt className="sr-only">{detailCols("duration")}</dt>
                                          <dd className="m-0">
                                            {storefront("units.minutes", {
                                              value: d,
                                              count: item.durationMinutes?.max ?? 0,
                                            })}
                                          </dd>
                                        </div>
                                      )}
                                      {p !== null && (
                                        <div className="flex items-baseline gap-1">
                                          <dt className="sr-only">{detailCols("maxPoints")}</dt>
                                          <dd className="m-0">{detailHow("maxScore", { score: p })}</dd>
                                        </div>
                                      )}
                                      <div className="flex items-baseline gap-1">
                                        <dt className="sr-only">{detailRights("attempts")}</dt>
                                        <dd className="m-0 font-medium text-text">
                                          {storefront("units.attempts", {
                                            count: activeQuote?.attemptsGranted ?? item.attemptsGranted,
                                          })}
                                        </dd>
                                      </div>
                                    </dl>
                                    {existing && existing.attemptsLeft > 0 && (
                                      <p className="text-caption font-medium text-primary-text">
                                        {storefront("access.attemptsLeft", { count: existing.attemptsLeft })}
                                      </p>
                                    )}
                                  </li>
                                );
                              })}
                            </ul>
                          )}
                          <p className="text-caption text-text-muted">{bundleT("checkout.existingNote")}</p>
                        </div>
                      ) : (
                        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-body text-text-secondary">
                          <span>
                            {t("product.attemptsGranted", {
                              count: activeQuote?.attemptsGranted ?? product.attemptsGranted,
                            })}
                          </span>
                          {rangeText(product.questionCount, locale) && (
                            <span>
                              {storefront("units.questions", {
                                value: rangeText(product.questionCount, locale)!,
                                count: product.questionCount?.max ?? 0,
                              })}
                            </span>
                          )}
                          {rangeText(product.durationMinutes, locale) && (
                            <span>
                              {storefront("units.minutes", {
                                value: rangeText(product.durationMinutes, locale)!,
                                count: product.durationMinutes?.max ?? 0,
                              })}
                            </span>
                          )}
                        </div>
                      )}

                      <BenefitList
                        dense
                        className="border-t border-border pt-3"
                        benefits={product.benefits}
                      />
                    </>
                  )}
                </section>

                <section
                  aria-labelledby="checkout-refund-heading"
                  className="flex flex-col gap-1.5 rounded-xl border border-border bg-surface p-5 text-body text-text-secondary"
                >
                  <h2 id="checkout-refund-heading" className="inline-flex items-center gap-2 text-label font-semibold text-text">
                    <ShieldCheck aria-hidden className="size-4 text-primary-text" />
                    {t("refund.title")}
                  </h2>
                  <p>{isBundle ? bundleT("checkout.refundBody") : t("refund.body")}</p>
                  <p className="text-caption text-text-muted">
                    {t("refund.supportLabel")} {supportSummary || support("pending")}
                  </p>
                </section>
              </div>

              <div ref={paySectionRef} className="flex flex-col gap-5">
                {activeQuote && (
                  <VoucherBox
                    key={`${code}:${acknowledgedSession?.id ?? ""}:${voucherResetVersion}`}
                    productCode={code}
                    isBundle={isBundle}
                    seenPrice={seenPrice}
                    seenVersionNo={seenVersionNo}
                    quote={activeQuote}
                    requestQuote={requestQuote}
                    disabled={isBlockedByChecking || isProductUnavailable || Boolean(accountChanged) || submitting}
                    onProductGone={(gone) => setGoneProduct(gone)}
                    onProductUnavailable={() => setBundleUnavailable(true)}
                    onUnauthorized={async () => {
                      const res = await sessionQuery.refetch();
                      return res.isSuccess;
                    }}
                    onQuoteApplied={(nextQuote) => {
                      setOverrideQuote(nextQuote);
                      setSubmitError(null);
                      idempotencyKeyRef.current = null;
                    }}
                  />
                )}

                <section
                  aria-labelledby="checkout-summary-heading"
                  className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-6 tabular-nums"
                >
                  <h2 id="checkout-summary-heading" className="text-h3 font-bold text-text">
                    {t("summary.title")}
                  </h2>

                  {isProductUnavailable && !activeQuote ? (
                    <>
                      <dl className="flex flex-col gap-2.5 text-body">
                        <div className="flex items-baseline justify-between gap-2">
                          <dt className="text-text-secondary">{t("summary.listPrice")}</dt>
                          <dd className="font-medium text-text">
                            {storefront("price", { amount: product.listPrice })}
                          </dd>
                        </div>
                        <div className="mt-1 flex items-baseline justify-between gap-2 border-t border-border pt-3">
                          <dt className="font-semibold text-text">{t("summary.totalDue")}</dt>
                          <dd className="text-h3 font-bold text-primary-text">
                            {storefront("price", { amount: product.price })}
                          </dd>
                        </div>
                      </dl>
                      <Button
                        id="checkout-buy-button"
                        ref={payButtonRef}
                        type="button"
                        variant="primary"
                        size="lg"
                        disabled
                        className="w-full"
                      >
                        {t("summary.ctaVnpay")}
                      </Button>
                    </>
                  ) : baseQuoteQuery.isLoading && !activeQuote ? (
                    <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-3">
                      <Skeleton className="h-5 w-full" />
                      <Skeleton className="h-5 w-3/4" />
                      <Skeleton className="h-11 w-full rounded-lg" />
                    </div>
                  ) : baseQuoteQuery.isError && !activeQuote ? (
                    <div className="flex flex-col gap-3">
                      <p role="alert" className="text-body text-danger">
                        {t("loadError.description")}
                      </p>
                      <Button type="button" variant="secondary" onClick={() => void baseQuoteQuery.refetch()}>
                        {common("retry")}
                      </Button>
                    </div>
                  ) : activeQuote ? (
                    <>
                      <dl className="flex flex-col gap-2.5 text-body">
                        <div className="flex items-baseline justify-between gap-2">
                          <dt className="text-text-secondary">{t("summary.listPrice")}</dt>
                          <dd className="font-medium text-text">
                            {storefront("price", { amount: activeQuote.listPrice })}
                          </dd>
                        </div>

                        {activeQuote.promotion && activeQuote.promotion.discountVnd > 0 && (
                          <div className="flex items-baseline justify-between gap-2 text-primary-text">
                            <dt>
                              {activeQuote.promotion.name
                                ? t.rich("summary.promotion", {
                                    name: activeQuote.promotion.name,
                                    examContent: (chunks) => <span data-exam-content>{chunks}</span>,
                                  })
                                : t("summary.promotionFallback")}
                            </dt>
                            <dd className="font-medium">
                              -{storefront("price", { amount: activeQuote.promotion.discountVnd })}
                            </dd>
                          </div>
                        )}

                        {activeQuote.voucher && activeQuote.voucher.discountVnd > 0 && (
                          <div className="flex items-baseline justify-between gap-2 text-primary-text">
                            <dt>{t("summary.voucherDiscount", { code: activeQuote.voucher.code })}</dt>
                            <dd className="font-medium">
                              -{storefront("price", { amount: activeQuote.voucher.discountVnd })}
                            </dd>
                          </div>
                        )}

                        <div className="mt-1 flex items-baseline justify-between gap-2 border-t border-border pt-3">
                          <dt className="font-semibold text-text">{t("summary.totalDue")}</dt>
                          <dd className="text-h3 font-bold text-primary-text">
                            {activeQuote.finalPrice === 0 && activeQuote.voucher
                              ? t("summary.freeVoucher")
                              : storefront("price", { amount: activeQuote.finalPrice })}
                          </dd>
                        </div>
                      </dl>

                      {submitError && (
                        <p role="alert" className="flex items-start gap-2 text-caption font-medium text-danger">
                          <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
                          <span>{renderSubmitErrorText(submitError)}</span>
                        </p>
                      )}

                      <Button
                        id="checkout-buy-button"
                        ref={payButtonRef}
                        type="button"
                        variant={activeQuote.finalPrice === 0 ? "exam" : "primary"}
                        size="lg"
                        loading={submitting || accessQuery.isLoading || isProductVersionLoading}
                        disabled={
                          accessUnavailable ||
                          isBlockedByChecking ||
                          isProductUnavailable ||
                          isProductVersionPending ||
                          Boolean(accountChanged) ||
                          !acknowledgedSession
                        }
                        onClick={() => void handleCreateOrder()}
                        className="w-full"
                      >
                        {activeQuote.finalPrice === 0
                          ? activeQuote.voucher
                            ? t("summary.ctaFree")
                            : t("summary.ctaFreeNoVoucher")
                          : t("summary.ctaVnpay")}
                      </Button>
                    </>
                  ) : null}
                </section>
              </div>
            </div>
          </div>
        )}
      </main>
    </div>
  );
}
