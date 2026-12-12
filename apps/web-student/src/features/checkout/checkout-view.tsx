"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Badge,
  Button,
  cn,
  EmptyState,
  focusRing,
  QuantityStepper,
  randomUuid,
  Skeleton,
  StatusChip,
} from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import {
  ArrowLeft,
  Clock,
  Info,
  ShieldCheck,
  ShoppingCart,
  TriangleAlert,
  UserCheck,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { ListReturnLink } from "@/components/list-return-link";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { withCallbackUrl } from "@/features/account/account-links";
import { CART_MAX_QUANTITY, CART_MIN_QUANTITY } from "@/features/cart/cart-store";
import { useCartForAccount } from "@/features/cart/use-cart";
import { serializeCartLines } from "@/features/cart/use-cart-quote";
import { formatOrderSupportSummary, shouldResetIdempotencyKey } from "@/features/orders/format";
import {
  loadSession,
  SESSION_QUERY_KEY,
  type SessionLoader,
  type StudentSession,
} from "@/features/session/api";
import { BenefitList } from "@/features/storefront/benefit-list";
import { type ExamAccessLoader, loadExamAccess } from "@/features/storefront/exam-access";
import {
  isBundleProduct,
  rangeText,
  REVIEW_BUILD_MODE,
  scoreRangeText,
} from "@/features/storefront/format";
import { FormatChip } from "@/features/storefront/product-card";
import type { BundleDetailItem } from "@/features/storefront/types";
import { ApiStatusError } from "@/lib/api/client";
import { adminUrl } from "@/lib/env";
import { coarseTextHitArea, studentContainer } from "@/lib/styles";
import { useAppNavigate } from "@/lib/use-app-navigate";
import {
  type CartLineRequest,
  type CartQuote,
  type CartQuoteAction,
  type CartQuoteLine,
  CHECKOUT_PRODUCT_QUERY_KEY,
  type CheckoutProductLoader,
  createOrder,
  fetchCartQuote,
  loadProductForCheckout,
  OrderConflictError,
  type OrderCreateAction,
  type ProductCheckoutLookup,
  ProductGoneError,
  ProductUnavailableError,
} from "./api";
import {
  type CheckoutSessionLine,
  type CheckoutSource,
  recordCheckoutSession,
} from "./checkout-session";
import { mapVoucherErrorKey, VoucherBox, type VoucherErrorKey } from "./voucher-box";

type SubmitErrorState =
  | { kind: "rateLimited" }
  | { kind: "paymentAttemptsExceeded" }
  | { kind: "cartInvalid" }
  | { kind: "voucher"; key: VoucherErrorKey }
  | { kind: "generic" };

interface LinePriceChange {
  previousTotalVnd: number;
  currentTotalVnd: number;
}

interface PriceChangePromptState {
  changedLines: Map<string, LinePriceChange>;
  pendingAccept: boolean;
}

const STEPPER_TOUCH_INPUT_CLASS =
  "[&_input]:max-sm:text-title [&_input]:pointer-coarse:text-title";

function normalizeCode(code: string): string {
  return code.trim().toLowerCase();
}

function buildLinePriceDiffs(previous: CartQuote, next: CartQuote): Map<string, LinePriceChange> {
  const diffs = new Map<string, LinePriceChange>();
  const prevByCode = new Map(previous.lines.map((line) => [normalizeCode(line.code), line]));
  for (const line of next.lines) {
    const key = normalizeCode(line.code);
    const prev = prevByCode.get(key);
    if (prev && prev.lineTotalVnd !== line.lineTotalVnd) {
      diffs.set(key, {
        previousTotalVnd: prev.lineTotalVnd,
        currentTotalVnd: line.lineTotalVnd,
      });
    }
  }
  return diffs;
}

function CheckoutLineCard({
  line,
  priceChange,
  isDiscontinued,
  isUnavailable,
  formatPrice,
}: {
  line: CartQuoteLine;
  priceChange?: LinePriceChange;
  isDiscontinued: boolean;
  isUnavailable: boolean;
  formatPrice: (amount: number) => string;
}) {
  const cartT = useTranslations("checkout.cart");
  const storefront = useTranslations("storefront");
  const displayName = line.productName?.trim() || line.code;
  const blocked = isDiscontinued || isUnavailable;

  const promoSavingsVnd = line.units.reduce(
    (sum, unit) => sum + (unit.promotion?.discountVnd ?? 0),
    0,
  );
  const voucherSavingsVnd = line.units.reduce((sum, unit) => sum + unit.voucherShareVnd, 0);

  return (
    <li
      data-line-code={line.code}
      className={cn(
        "flex flex-col gap-3 rounded-xl border p-4 sm:p-5",
        blocked
          ? "border-danger/40 bg-danger-bg/30"
          : priceChange
            ? "border-warning bg-warning-bg/20"
            : "border-border bg-surface",
      )}
    >
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between sm:gap-4">
        <div className="flex min-w-0 flex-1 flex-col gap-1.5">
          <div className="flex flex-wrap items-center gap-2">
            {line.productType && <Badge>{cartT(`productTypes.${line.productType}`)}</Badge>}
            <span className="text-caption font-medium text-text-muted tabular-nums wrap-anywhere">
              {line.code}
            </span>
            <Badge className="tabular-nums">{cartT("quantityBadge", { count: line.quantity })}</Badge>
            {isDiscontinued && (
              <StatusChip tone="danger">{cartT("discontinued.badge")}</StatusChip>
            )}
            {!isDiscontinued && isUnavailable && (
              <StatusChip tone="danger">{cartT("unavailable.badge")}</StatusChip>
            )}
            {priceChange && !blocked && (
              <StatusChip tone="warning">{cartT("priceChanged.badge")}</StatusChip>
            )}
          </div>

          <h3 data-exam-content className="text-title font-semibold text-text wrap-break-word">
            {displayName}
          </h3>

          {line.attemptsPerUnit !== undefined && !blocked && (
            <p className="text-caption text-text-muted tabular-nums">
              {cartT("attemptsPerUnit", { count: line.attemptsPerUnit })}
            </p>
          )}

          {isDiscontinued ? (
            <p role="alert" className="text-field-label font-medium text-danger">
              {cartT("discontinued.lineHint")}
            </p>
          ) : isUnavailable ? (
            <p role="alert" className="text-field-label font-medium text-danger">
              {cartT("unavailable.lineHint")}
            </p>
          ) : (
            <div className="flex flex-col gap-1 pt-0.5 text-field-label text-text-secondary tabular-nums">
              {line.groups.length > 0 && (
                <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                  {line.groups.map((group, idx) => (
                    <span
                      key={`${group.promotionId ?? "base"}-${group.priceAfterPromotionVnd}-${idx}`}
                      className="inline-flex flex-wrap items-baseline gap-1.5"
                    >
                      <span className="font-medium text-text">
                        {cartT("unitGroup", {
                          count: group.count,
                          price: formatPrice(group.priceAfterPromotionVnd),
                        })}
                      </span>
                      {group.listPriceVnd > group.priceAfterPromotionVnd && (
                        <s className="text-caption text-text-muted">
                          {storefront("price", { amount: group.listPriceVnd })}
                        </s>
                      )}
                    </span>
                  ))}
                </div>
              )}

              {promoSavingsVnd > 0 && (
                <p className="text-caption font-medium text-success">
                  {cartT("linePromoDiscount", {
                    amount: storefront("price", { amount: promoSavingsVnd }),
                  })}
                </p>
              )}

              {voucherSavingsVnd > 0 && (
                <p className="text-caption font-medium text-primary-text">
                  {cartT("lineVoucherDiscount", {
                    amount: storefront("price", { amount: voucherSavingsVnd }),
                  })}
                </p>
              )}

              {priceChange && (
                <p role="status" className="text-caption font-medium text-warning">
                  {cartT("priceChanged.lineDiff", {
                    oldPrice: formatPrice(priceChange.previousTotalVnd),
                    newPrice: formatPrice(priceChange.currentTotalVnd),
                  })}
                </p>
              )}
            </div>
          )}
        </div>

        <div className="shrink-0 text-left tabular-nums sm:text-right">
          <p className={cn("text-h3 font-bold", blocked ? "text-text-muted" : "text-text")}>
            {blocked ? "—" : formatPrice(line.lineTotalVnd)}
          </p>
        </div>
      </div>
    </li>
  );
}

export function CheckoutView({
  code,
  mode: modeProp,
  initialProduct,
  loadCurrentSession = loadSession,
  loadProduct = loadProductForCheckout,
  loadAccess = loadExamAccess,
  requestQuote = fetchCartQuote,
  submitOrder = createOrder,
  navigate: navigateProp,
}: {
  code?: string;
  mode?: "cart" | "buyNow";
  initialProduct?: ProductCheckoutLookup;
  loadCurrentSession?: SessionLoader;
  loadProduct?: CheckoutProductLoader;
  loadAccess?: ExamAccessLoader;
  requestQuote?: CartQuoteAction;
  submitOrder?: OrderCreateAction;
  navigate?: (url: string) => void;
}) {
  const mode: "cart" | "buyNow" = modeProp ?? (code ? "buyNow" : "cart");
  const buyNowCode = mode === "buyNow" ? (code ?? "") : "";
  const isCartMode = mode === "cart";

  const appNavigate = useAppNavigate();
  const navigate = navigateProp ?? appNavigate;
  const t = useTranslations("checkout");
  const cartT = useTranslations("checkout.cart");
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

  const currentQueryString = searchParams.toString();
  const currentCheckoutPath = useMemo(() => {
    const base = isCartMode ? "/checkout" : `/checkout/${encodeURIComponent(buyNowCode)}`;
    return currentQueryString ? `${base}?${currentQueryString}` : base;
  }, [buyNowCode, currentQueryString, isCartMode]);

  const [baselineSession, setBaselineSession] = useState<StudentSession | null>(null);
  const [accountConflict, setAccountConflict] = useState<{
    previousUsername: string;
    current: StudentSession;
  } | null>(null);
  const [buyNowQuantity, setBuyNowQuantity] = useState(1);
  const [appliedVoucherCode, setAppliedVoucherCode] = useState("");
  const [overrideQuote, setOverrideQuote] = useState<CartQuote | null>(null);
  const [discontinuedLine, setDiscontinuedLine] = useState<{ code: string; name: string } | null>(
    null,
  );
  const [unavailableLineCode, setUnavailableLineCode] = useState<string | null>(null);
  const [priceChangeState, setPriceChangeState] = useState<PriceChangePromptState | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<SubmitErrorState | null>(null);
  const [voucherResetVersion, setVoucherResetVersion] = useState(0);

  const idempotencyKeyRef = useRef<string | null>(null);
  const inFlightSubmitRef = useRef(false);
  const paySectionRef = useRef<HTMLDivElement | null>(null);
  const payButtonRef = useRef<HTMLButtonElement | null>(null);
  const prevSourceResetKeyRef = useRef(`${mode}:${buyNowCode}`);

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
    (baselineSession &&
    liveSession &&
    liveSession.access === "EXAM" &&
    liveSession.id !== baselineSession.id
      ? { previousUsername: baselineSession.username, current: liveSession }
      : null);

  const cartStore = useCartForAccount(isCartMode ? (acknowledgedSession?.id ?? null) : null);

  const checkoutSource: CheckoutSource = useMemo(
    () =>
      isCartMode
        ? { kind: "CART", lines: cartStore.lines }
        : { kind: "BUY_NOW", code: buyNowCode, quantity: buyNowQuantity },
    [buyNowCode, buyNowQuantity, cartStore.lines, isCartMode],
  );

  const requestLines: CartLineRequest[] = useMemo(() => {
    if (checkoutSource.kind === "CART") {
      return checkoutSource.lines.map((line) => ({ code: line.code, quantity: line.quantity }));
    }
    return checkoutSource.code
      ? [{ code: checkoutSource.code, quantity: checkoutSource.quantity }]
      : [];
  }, [checkoutSource]);

  const linesKey = useMemo(() => serializeCartLines(requestLines), [requestLines]);
  const totalUnits = useMemo(
    () => requestLines.reduce((sum, line) => sum + line.quantity, 0),
    [requestLines],
  );

  useEffect(() => {
    const nextKey = `${mode}:${buyNowCode}`;
    if (prevSourceResetKeyRef.current === nextKey) return;
    prevSourceResetKeyRef.current = nextKey;
    setBuyNowQuantity(1);
    setAppliedVoucherCode("");
    setOverrideQuote(null);
    setDiscontinuedLine(null);
    setUnavailableLineCode(null);
    setPriceChangeState(null);
    setSubmitError(null);
    setVoucherResetVersion((v) => v + 1);
    idempotencyKeyRef.current = null;
  }, [buyNowCode, mode]);

  const prevLinesKeyRef = useRef(linesKey);
  useEffect(() => {
    if (prevLinesKeyRef.current === linesKey) return;
    prevLinesKeyRef.current = linesKey;
    setOverrideQuote(null);
    setDiscontinuedLine(null);
    setUnavailableLineCode(null);
    setPriceChangeState(null);
    setSubmitError(null);
    idempotencyKeyRef.current = null;
  }, [linesKey]);

  const productQuery = useQuery({
    queryKey: CHECKOUT_PRODUCT_QUERY_KEY(buyNowCode),
    queryFn: () => loadProduct(buyNowCode),
    initialData: isCartMode ? undefined : initialProduct,
    enabled: !isCartMode && Boolean(buyNowCode) && !initialProduct && !discontinuedLine,
  });

  const preQuoteLookup: ProductCheckoutLookup | undefined = isCartMode
    ? undefined
    : discontinuedLine
      ? { status: "gone", product: discontinuedLine }
      : (productQuery.data ?? initialProduct);
  const preQuoteProduct =
    preQuoteLookup?.status === "ok" || preQuoteLookup?.status === "unavailable"
      ? preQuoteLookup.product
      : undefined;

  const quoteQueryKey = [
    "checkout",
    "cart-quote",
    mode,
    acknowledgedSession?.id ?? null,
    linesKey,
    appliedVoucherCode,
  ] as const;

  const baseQuoteQuery = useQuery({
    queryKey: quoteQueryKey,
    queryFn: () =>
      requestQuote({
        lines: requestLines,
        ...(appliedVoucherCode ? { voucherCode: appliedVoucherCode } : {}),
      }),
    enabled:
      isStudent &&
      requestLines.length > 0 &&
      (isCartMode
        ? true
        : Boolean(preQuoteProduct) &&
          !discontinuedLine &&
          !unavailableLineCode &&
          preQuoteLookup?.status !== "unavailable"),
    staleTime: 30_000,
    retry: false,
  });

  const activeQuote = overrideQuote ?? baseQuoteQuery.data;
  const buyNowQuoteLine = !isCartMode ? activeQuote?.lines[0] : undefined;

  const needsProductVersionSync = Boolean(
    !isCartMode &&
      buyNowQuoteLine?.versionNo !== undefined &&
      preQuoteProduct &&
      buyNowQuoteLine.versionNo !== preQuoteProduct.versionNo &&
      !discontinuedLine &&
      !unavailableLineCode &&
      preQuoteLookup?.status !== "unavailable",
  );

  const versionProductQuery = useQuery({
    queryKey: [
      ...CHECKOUT_PRODUCT_QUERY_KEY(buyNowCode),
      "version",
      buyNowQuoteLine?.versionNo ?? null,
    ],
    queryFn: () => loadProduct(buyNowCode),
    enabled: needsProductVersionSync,
    retry: false,
    staleTime: 0,
  });

  const effectiveLookup: ProductCheckoutLookup | undefined = isCartMode
    ? undefined
    : discontinuedLine
      ? { status: "gone", product: discontinuedLine }
      : needsProductVersionSync && versionProductQuery.data
        ? versionProductQuery.data
        : (productQuery.data ?? initialProduct);

  const product =
    effectiveLookup?.status === "ok" || effectiveLookup?.status === "unavailable"
      ? effectiveLookup.product
      : undefined;
  const isBundle = !isCartMode && Boolean(product && isBundleProduct(product));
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
      buyNowQuoteLine?.versionNo !== undefined &&
      product.versionNo !== buyNowQuoteLine.versionNo,
  );
  const isProductVersionError = Boolean(
    needsProductVersionSync &&
      !isProductVersionLoading &&
      (versionProductQuery.isError || isProductVersionMismatch),
  );
  const isProductVersionPending = isProductVersionLoading || isProductVersionError;

  const accessQuery = useQuery({
    queryKey: ["checkout", "access", buyNowCode, acknowledgedSession?.id ?? null],
    queryFn: () => loadAccess([buyNowCode]),
    enabled: !isCartMode && isStudent && Boolean(product),
    staleTime: 0,
  });

  const isAccessForbidden = !isCartMode && accessQuery.data?.kind === "forbidden";
  const accessUnavailable =
    !isCartMode &&
    (accessQuery.isLoading || accessQuery.isError || accessQuery.data?.kind !== "rows");

  const forbiddenSessionKey = `${buyNowCode}:${acknowledgedSession?.id ?? ""}`;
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
    if (isCartMode || accessQuery.data?.kind !== "rows") return undefined;
    return accessQuery.data.rows.find((row) => row.code === buyNowCode);
  }, [accessQuery.data, buyNowCode, isCartMode]);

  const bundleAccessItems = useMemo(
    () => (isBundle && accessRow?.items ? accessRow.items : []),
    [accessRow, isBundle],
  );
  const accessByExamCode = useMemo(
    () => new Map(bundleAccessItems.map((item) => [item.code, item])),
    [bundleAccessItems],
  );

  const pendingOrderCode = accessRow?.pendingOrderCode ?? null;
  const isBlockedByChecking = Boolean(
    !isCartMode && accessRow && (accessRow.state === "CHECKING" || accessRow.hasPendingFulfillment),
  );
  const hasExistingAccess = Boolean(
    !isCartMode &&
      accessRow &&
      (accessRow.state === "CAN_START" || accessRow.state === "IN_PROGRESS"),
  );

  const unavailableCodesSet = useMemo(() => {
    const codes = new Set<string>();
    if (unavailableLineCode) {
      codes.add(normalizeCode(unavailableLineCode));
    }
    if (activeQuote) {
      for (const line of activeQuote.lines) {
        if (line.status === "UNAVAILABLE") {
          codes.add(normalizeCode(line.code));
        }
      }
    }
    return codes;
  }, [activeQuote, unavailableLineCode]);

  const hasQuoteUnavailable = Boolean(
    activeQuote && (!activeQuote.purchasable || unavailableCodesSet.size > 0),
  );
  const isBuyNowUnavailable = Boolean(
    !isCartMode &&
      (effectiveLookup?.status === "unavailable" ||
        unavailableLineCode !== null ||
        buyNowQuoteLine?.status === "UNAVAILABLE"),
  );
  const hasBlockedLine = Boolean(
    discontinuedLine || unavailableCodesSet.size > 0 || (activeQuote && !activeQuote.purchasable),
  );
  const isPriceChangePending = Boolean(priceChangeState?.pendingAccept);

  const account: HeaderAccount = liveSession
    ? { kind: "user", session: liveSession }
    : sessionQuery.isLoading || isSessionUnauthorized
      ? { kind: "loading" }
      : { kind: "none" };

  const displaySession = accountChanged
    ? accountChanged.current
    : (acknowledgedSession ?? liveSession);
  const supportSummary = formatOrderSupportSummary();

  const formatPrice = (amount: number) =>
    amount === 0 ? cartT("free") : storefront("price", { amount });

  const appliedVoucher =
    activeQuote?.voucher?.state === "APPLIED" ? activeQuote.voucher : undefined;

  const singlePromoName = useMemo(() => {
    if (!activeQuote || activeQuote.totals.promotionVnd <= 0) return null;
    const names = new Set<string>();
    for (const line of activeQuote.lines) {
      for (const unit of line.units) {
        if (unit.promotion?.name) {
          names.add(unit.promotion.name);
        }
      }
    }
    return names.size === 1 ? [...names][0]! : null;
  }, [activeQuote]);

  async function handleAcknowledgeNewAccount() {
    if (!accountChanged) return;
    const nextUser = accountChanged.current;
    setBaselineSession(nextUser);
    setAccountConflict(null);
    setOverrideQuote(null);
    setAppliedVoucherCode("");
    setPriceChangeState(null);
    setDiscontinuedLine(null);
    setUnavailableLineCode(null);
    setSubmitError(null);
    setVoucherResetVersion((v) => v + 1);
    idempotencyKeyRef.current = null;
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ["checkout", "access"] }),
      queryClient.invalidateQueries({ queryKey: ["checkout", "cart-quote"] }),
    ]);
  }

  function handleAcceptNewPrice() {
    setPriceChangeState(null);
    setSubmitError(null);
    idempotencyKeyRef.current = null;
  }

  function handleRetryProductVersion() {
    if (
      isProductVersionMismatch &&
      product &&
      buyNowQuoteLine?.versionNo !== undefined &&
      product.versionNo > buyNowQuoteLine.versionNo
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
      isBuyNowUnavailable ||
      hasBlockedLine ||
      isPriceChangePending ||
      isProductVersionPending ||
      Boolean(accountChanged) ||
      !activeQuote ||
      !acknowledgedSession ||
      requestLines.length === 0
    ) {
      return;
    }

    inFlightSubmitRef.current = true;
    setSubmitting(true);
    setSubmitError(null);

    const idempotencyKey = idempotencyKeyRef.current ?? randomUuid();
    idempotencyKeyRef.current = idempotencyKey;

    const sessionLines: CheckoutSessionLine[] =
      checkoutSource.kind === "CART"
        ? checkoutSource.lines.map((line) => ({
            code: line.code,
            generation: line.generation,
            quantity: line.quantity,
          }))
        : [{ code: checkoutSource.code, generation: "", quantity: checkoutSource.quantity }];

    try {
      const response = await submitOrder(
        {
          lines: requestLines,
          ...(appliedVoucher ? { voucherCode: appliedVoucher.code } : {}),
          quoteFingerprint: activeQuote.quoteFingerprint,
          expectedAmountDue: activeQuote.totals.amountDueVnd,
          expectedAccountId: acknowledgedSession.id,
        },
        idempotencyKey,
      );

      idempotencyKeyRef.current = null;

      await recordCheckoutSession({
        orderCode: response.order.code,
        accountId: acknowledgedSession.id,
        source: checkoutSource.kind,
        lines: sessionLines,
      });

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
        setDiscontinuedLine(error.product);
        return;
      }

      if (
        error instanceof ProductUnavailableError ||
        (error instanceof OrderConflictError && error.code === "PRODUCT_UNAVAILABLE") ||
        (error instanceof ApiStatusError &&
          error.status === 409 &&
          error.code === "PRODUCT_UNAVAILABLE")
      ) {
        const failedCode =
          error instanceof ProductUnavailableError || error instanceof OrderConflictError
            ? (error.productCode ?? requestLines[0]?.code ?? "")
            : (requestLines[0]?.code ?? "");
        setUnavailableLineCode(failedCode);
        return;
      }

      if (error instanceof OrderConflictError) {
        if (error.code === "PRICE_CHANGED" && error.quote) {
          const changedLines = buildLinePriceDiffs(activeQuote, error.quote);
          setOverrideQuote(error.quote);
          setAppliedVoucherCode(
            error.quote.voucher?.state === "APPLIED" ? error.quote.voucher.code : "",
          );
          setPriceChangeState({ changedLines, pendingAccept: true });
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
        if (error.status === 400 && error.code === "CART_INVALID") {
          setSubmitError({ kind: "cartInvalid" });
          return;
        }
        if (
          error.status === 422 ||
          error.code === "PAYMENT_ATTEMPTS_EXCEEDED" ||
          error.code?.startsWith("VOUCHER_")
        ) {
          if (error.code === "PAYMENT_ATTEMPTS_EXCEEDED") {
            setSubmitError({ kind: "paymentAttemptsExceeded" });
            return;
          }
          if (error.code?.startsWith("VOUCHER_")) {
            setSubmitError({ kind: "voucher", key: mapVoucherErrorKey(error) });
            setAppliedVoucherCode("");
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
    if (err.kind === "cartInvalid") return cartT("voucher.CART_INVALID");
    if (err.kind === "voucher") {
      if (err.key === "VOUCHER_MIN_SUBTOTAL") {
        return cartT("voucher.VOUCHER_MIN_SUBTOTAL");
      }
      if (err.key === "VOUCHER_NOT_APPLICABLE" && isBundle) {
        return t("voucher.errors.VOUCHER_NOT_APPLICABLE_BUNDLE");
      }
      return t(`voucher.errors.${err.key}`);
    }
    return t("summary.errorGeneric");
  }

  function renderAccessBanner() {
    if (isCartMode) return null;

    if (accessQuery.isError || isAccessForbidden) {
      return (
        <section
          role="alert"
          className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-danger/30 bg-danger-bg p-5"
        >
          <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
            <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-danger" />
            <div className="flex flex-col gap-1">
              <h2 className="text-title font-semibold text-danger">
                {t("accessBanner.loadErrorTitle")}
              </h2>
              <p className="text-body text-text-secondary">
                {t("accessBanner.loadErrorDescription")}
              </p>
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
      <div
        role="status"
        aria-busy="true"
        aria-label={common("loading")}
        className="flex flex-col gap-4"
      >
        <Skeleton className="h-9 w-64" />
        <Skeleton className="h-44 w-full rounded-xl" />
        <Skeleton className="h-64 w-full rounded-xl" />
      </div>
    );
  }

  function findUnavailableProductDisplay(): { code: string; name: string } | null {
    const targetCode =
      unavailableLineCode ??
      activeQuote?.lines.find((line) => line.status === "UNAVAILABLE")?.code ??
      null;
    if (!targetCode) return null;
    const matched = activeQuote?.lines.find(
      (line) => normalizeCode(line.code) === normalizeCode(targetCode),
    );
    return {
      code: matched?.code ?? targetCode,
      name: matched?.productName?.trim() || matched?.code || targetCode,
    };
  }

  function renderMainContent() {
    if (sessionQuery.isLoading || isSessionUnauthorized) {
      return renderSkeleton();
    }

    if (sessionQuery.isError && !liveSession) {
      return (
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
      );
    }

    if (!liveSession) {
      return renderSkeleton();
    }

    if (liveSession.access !== "EXAM") {
      return (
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
      );
    }

    if (isCartMode && requestLines.length === 0) {
      return (
        <div className="rounded-xl border border-border bg-surface p-6">
          <EmptyState
            headingLevel={1}
            icon={<ShoppingCart />}
            title={cartT("emptyTitle")}
            description={cartT("emptyDescription")}
            action={
              <div className="flex flex-wrap justify-center gap-3">
                <Button asChild variant="primary">
                  <Link href="/exams">{t("backToCatalog")}</Link>
                </Button>
                <Button asChild variant="secondary">
                  <Link href="/cart">{cartT("goToCart")}</Link>
                </Button>
              </div>
            }
          />
        </div>
      );
    }

    if (!isCartMode) {
      if (!effectiveLookup && productQuery.isLoading) {
        return renderSkeleton();
      }
      if (effectiveLookup?.status === "notFound") {
        return (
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
        );
      }
      if (effectiveLookup?.status === "gone") {
        return (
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
        );
      }
      if (effectiveLookup?.status === "unavailable" && !product) {
        return (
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
            <h1 className="text-title font-semibold text-warning">
              {bundleT("checkout.unavailableTitle")}
            </h1>
            <p className="max-w-md text-body text-text">{bundleT("detail.unavailableBody")}</p>
            <div className="flex flex-wrap justify-center gap-3">
              <Button asChild variant="secondary">
                <Link href={`/exams/${encodeURIComponent(buyNowCode)}`}>
                  {bundleT("checkout.unavailableActionBack")}
                </Link>
              </Button>
              <Button asChild variant="primary">
                <ListReturnLink listPath="/exams">{t("backToCatalog")}</ListReturnLink>
              </Button>
            </div>
          </div>
        );
      }
      if (!product) {
        return (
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
        );
      }
    }

    const unavailableInfo = findUnavailableProductDisplay();
    const buyNowLinePriceChange =
      !isCartMode && buyNowCode
        ? priceChangeState?.changedLines.get(normalizeCode(buyNowCode))
        : undefined;

    return (
      <div className="motion-safe:animate-content-in flex flex-col gap-6">
        <header className="flex flex-col gap-1.5">
          <h1 className="text-h2 font-bold tracking-tight text-text">{t("heading")}</h1>
          <p className="text-body text-text-secondary">
            {isCartMode
              ? cartT("subtitle")
              : isBundle
                ? bundleT("checkout.subtitle")
                : t("subtitle")}
          </p>
        </header>

        {isCartMode && discontinuedLine && (
          <section
            role="alert"
            className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-danger/30 bg-danger-bg p-5"
          >
            <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
              <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-danger" />
              <div className="flex flex-col gap-1">
                <h2 className="text-title font-semibold text-danger">
                  {cartT("discontinued.bannerTitle")}
                </h2>
                <p className="text-body text-text-secondary">
                  {cartT("discontinued.bannerDescription", {
                    name: discontinuedLine.name,
                    code: discontinuedLine.code,
                  })}
                </p>
              </div>
            </div>
            <Button asChild variant="secondary" className="shrink-0">
              <Link href="/cart">{cartT("backToCart")}</Link>
            </Button>
          </section>
        )}

        {isCartMode && !discontinuedLine && (hasQuoteUnavailable || unavailableLineCode !== null) && (
          <section
            role="alert"
            className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-danger/30 bg-danger-bg p-5"
          >
            <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
              <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-danger" />
              <div className="flex flex-col gap-1">
                <h2 className="text-title font-semibold text-danger">
                  {cartT("unavailable.bannerTitle")}
                </h2>
                <p className="text-body text-text-secondary">
                  {unavailableInfo
                    ? cartT("unavailable.bannerDescriptionWithProduct", {
                        name: unavailableInfo.name,
                        code: unavailableInfo.code,
                      })
                    : cartT("unavailable.bannerDescription")}
                </p>
              </div>
            </div>
            <Button asChild variant="secondary" className="shrink-0">
              <Link href="/cart">{cartT("backToCart")}</Link>
            </Button>
          </section>
        )}

        {!isCartMode && isBuyNowUnavailable && (
          <section
            role="alert"
            className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-warning bg-warning-bg p-5 text-body text-text"
          >
            <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
              <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-warning" />
              <div className="flex flex-col gap-1">
                <h2 className="text-title font-semibold text-warning">
                  {bundleT("checkout.unavailableTitle")}
                </h2>
                <p className="text-body text-text">
                  {unavailableLineCode
                    ? cartT("unavailable.bannerDescriptionWithProduct", {
                        name: product?.name ?? unavailableLineCode,
                        code: unavailableLineCode,
                      })
                    : bundleT("checkout.unavailableBody")}
                </p>
              </div>
            </div>
            <Button asChild variant="secondary" className="shrink-0">
              <Link href={`/exams/${encodeURIComponent(buyNowCode)}`}>
                {bundleT("checkout.unavailableActionBack")}
              </Link>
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
                <h2 className="text-title font-semibold text-danger">
                  {t("account.changedTitle")}
                </h2>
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

        {isPriceChangePending && activeQuote && (
          <section
            role="alert"
            className="flex flex-wrap items-center justify-between gap-4 rounded-xl border border-warning bg-warning-bg p-5"
          >
            <div className="flex min-w-0 flex-1 basis-72 items-start gap-3">
              <TriangleAlert aria-hidden className="mt-0.5 size-5 shrink-0 text-warning" />
              <div className="flex flex-col gap-1">
                <h2 className="text-title font-semibold text-warning">
                  {cartT("priceChanged.title")}
                </h2>
                <p className="text-body text-text-secondary">
                  {cartT("priceChanged.description")}
                </p>
              </div>
            </div>
            <Button
              type="button"
              variant="primary"
              size="md"
              onClick={handleAcceptNewPrice}
              className="shrink-0"
            >
              {cartT("priceChanged.accept")}
            </Button>
          </section>
        )}

        {renderAccessBanner()}

        <div className="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1.15fr)_minmax(0,0.85fr)]">
          <div className="flex min-w-0 flex-col gap-5">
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
                  <span className="text-caption text-text-secondary">
                    {displaySession.username}
                  </span>
                </div>
                <p className="text-body text-text-secondary">
                  {isCartMode
                    ? cartT("grantNotice", { username: displaySession.username })
                    : isBundle
                      ? bundleT("checkout.grantNotice", {
                          count: bundleItems.length,
                          username: displaySession.username,
                        })
                      : t("account.grantNotice", { username: displaySession.username })}
                </p>
              </section>
            )}

            {isCartMode ? (
              <section
                aria-labelledby="checkout-cart-lines-heading"
                className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-5"
              >
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h2
                    id="checkout-cart-lines-heading"
                    className="text-h3 font-bold text-text tabular-nums"
                  >
                    {cartT("sectionTitle", {
                      lines: requestLines.length,
                      units: totalUnits,
                    })}
                  </h2>
                </div>

                {baseQuoteQuery.isLoading && !activeQuote ? (
                  <div
                    role="status"
                    aria-busy="true"
                    aria-label={common("loading")}
                    className="flex flex-col gap-3"
                  >
                    <Skeleton className="h-24 w-full rounded-xl" />
                    <Skeleton className="h-24 w-full rounded-xl" />
                  </div>
                ) : baseQuoteQuery.isError && !activeQuote ? (
                  <div role="alert" className="flex flex-col items-start gap-3">
                    <p className="text-body text-danger">{t("loadError.description")}</p>
                    <Button
                      type="button"
                      variant="secondary"
                      onClick={() => void baseQuoteQuery.refetch()}
                    >
                      {common("retry")}
                    </Button>
                  </div>
                ) : activeQuote ? (
                  <ul role="list" className="flex flex-col gap-3">
                    {activeQuote.lines.map((line) => {
                      const key = normalizeCode(line.code);
                      const isLineDiscontinued = Boolean(
                        discontinuedLine && normalizeCode(discontinuedLine.code) === key,
                      );
                      const isLineUnavailable =
                        line.status === "UNAVAILABLE" || unavailableCodesSet.has(key);
                      return (
                        <CheckoutLineCard
                          key={`${line.position}-${line.code}`}
                          line={line}
                          priceChange={priceChangeState?.changedLines.get(key)}
                          isDiscontinued={isLineDiscontinued}
                          isUnavailable={isLineUnavailable}
                          formatPrice={formatPrice}
                        />
                      );
                    })}
                  </ul>
                ) : null}
              </section>
            ) : (
              product && (
                <section
                  aria-labelledby="checkout-product-heading"
                  className="flex flex-col gap-4 rounded-xl border border-border bg-surface p-5"
                >
                  <div className="flex flex-wrap items-center gap-2">
                    <span className="inline-flex min-h-6 items-center rounded-full bg-subtle px-2.5 py-0.5 text-caption font-medium text-text-secondary">
                      {pickName(product.examKind, locale) || product.examKind.code}
                    </span>
                    <FormatChip format={product.format} scopeLabel={product.scopeLabel} />
                    {isBundle && (
                      <Badge>{bundleT("detail.examCountValue", { count: bundleItems.length })}</Badge>
                    )}
                    {product.buildMode === REVIEW_BUILD_MODE && (
                      <span className="inline-flex min-h-6 items-center rounded-full bg-info-bg px-2.5 py-0.5 text-caption font-semibold text-info">
                        {storefront("review")}
                      </span>
                    )}
                    <StatusChip tone="neutral" className="ml-auto">
                      {t("product.version", {
                        version: buyNowQuoteLine?.versionNo ?? product.versionNo,
                      })}
                    </StatusChip>
                  </div>

                  <div className="flex flex-wrap items-start justify-between gap-4">
                    <div className="flex min-w-0 flex-1 flex-col gap-1">
                      <span className="text-caption font-medium text-text-muted">
                        {isBundle ? bundleT("checkout.sectionTitle") : t("product.sectionTitle")}
                      </span>
                      <h2
                        id="checkout-product-heading"
                        data-exam-content
                        className="text-h3 font-bold text-text wrap-break-word"
                      >
                        {isProductVersionPending && buyNowQuoteLine?.productName
                          ? buyNowQuoteLine.productName
                          : product.name}
                      </h2>
                    </div>

                    <div className="flex flex-col items-start gap-1 sm:items-end">
                      <span className="text-caption font-medium text-text-muted">
                        {cartT("quantity")}
                      </span>
                      <div data-exam-content>
                        <QuantityStepper
                          value={buyNowQuantity}
                          min={CART_MIN_QUANTITY}
                          max={CART_MAX_QUANTITY}
                          disabled={submitting || isBuyNowUnavailable || Boolean(accountChanged)}
                          label={cartT("quantityLabel", { name: product.name })}
                          decrementLabel={cartT("decreaseQuantity", { name: product.name })}
                          incrementLabel={cartT("increaseQuantity", { name: product.name })}
                          onChange={(nextQuantity) => setBuyNowQuantity(nextQuantity)}
                          className={STEPPER_TOUCH_INPUT_CLASS}
                        />
                      </div>
                    </div>
                  </div>

                  {buyNowQuoteLine && buyNowQuoteLine.groups.length > 0 && (
                    <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-field-label text-text-secondary tabular-nums">
                      {buyNowQuoteLine.groups.map((group, idx) => (
                        <span
                          key={`${group.promotionId ?? "base"}-${group.priceAfterPromotionVnd}-${idx}`}
                          className="inline-flex flex-wrap items-baseline gap-1.5"
                        >
                          <span className="font-medium text-text">
                            {cartT("unitGroup", {
                              count: group.count,
                              price: formatPrice(group.priceAfterPromotionVnd),
                            })}
                          </span>
                          {group.listPriceVnd > group.priceAfterPromotionVnd && (
                            <s className="text-caption text-text-muted">
                              {storefront("price", { amount: group.listPriceVnd })}
                            </s>
                          )}
                        </span>
                      ))}
                    </div>
                  )}

                  {buyNowLinePriceChange && (
                    <div className="flex flex-wrap items-center gap-2 text-caption font-medium text-warning tabular-nums">
                      <StatusChip tone="warning">{cartT("priceChanged.badge")}</StatusChip>
                      <span>
                        {cartT("priceChanged.lineDiff", {
                          oldPrice: formatPrice(buyNowLinePriceChange.previousTotalVnd),
                          newPrice: formatPrice(buyNowLinePriceChange.currentTotalVnd),
                        })}
                      </span>
                    </div>
                  )}

                  {isProductVersionLoading ? (
                    <div
                      aria-busy="true"
                      aria-live="polite"
                      className="flex flex-col gap-3 border-t border-border pt-3"
                    >
                      <p className="text-caption text-text-secondary">
                        {t("product.updatingVersion", {
                          version: buyNowQuoteLine?.versionNo ?? product.versionNo,
                        })}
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
                        <TriangleAlert
                          aria-hidden
                          className="mt-0.5 size-4.5 shrink-0 text-danger"
                        />
                        <div className="flex flex-col gap-0.5">
                          <p className="text-label font-semibold text-danger">
                            {t("product.versionLoadErrorTitle", {
                              version: buyNowQuoteLine?.versionNo ?? product.versionNo,
                            })}
                          </p>
                          <p className="text-caption text-text-secondary">
                            {t("product.versionLoadErrorDescription")}
                          </p>
                        </div>
                      </div>
                      <Button
                        type="button"
                        variant="secondary"
                        size="sm"
                        onClick={handleRetryProductVersion}
                      >
                        {common("retry")}
                      </Button>
                    </div>
                  ) : (
                    <>
                      {isBundle ? (
                        <div className="flex flex-col gap-3">
                          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-body text-text-secondary tabular-nums">
                            <span>
                              {bundleT("detail.attemptsPerExam", {
                                count: buyNowQuoteLine?.attemptsPerUnit ?? product.attemptsGranted,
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
                                const subjectLabel = item.subjectName
                                  ? pickName(item.subjectName, locale)
                                  : "";
                                const q = rangeText(item.questionCount, locale);
                                const d = rangeText(item.durationMinutes, locale);
                                const p = scoreRangeText(item.maxPoints, locale);
                                const existing = accessByExamCode.get(item.code);

                                return (
                                  <li
                                    key={item.examId || item.code}
                                    className="flex flex-col gap-1.5 px-3.5 py-3"
                                  >
                                    <div className="flex flex-wrap items-center gap-1.5">
                                      <span
                                        data-exam-content
                                        className="font-semibold wrap-break-word text-text"
                                      >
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
                                            count:
                                              (buyNowQuoteLine?.attemptsPerUnit ??
                                                item.attemptsGranted) * buyNowQuantity,
                                          })}
                                        </dd>
                                      </div>
                                    </dl>
                                    {existing && existing.attemptsLeft > 0 && (
                                      <p className="text-caption font-medium text-primary-text">
                                        {storefront("access.attemptsLeft", {
                                          count: existing.attemptsLeft,
                                        })}
                                      </p>
                                    )}
                                  </li>
                                );
                              })}
                            </ul>
                          )}
                          <p className="text-caption text-text-muted">
                            {bundleT("checkout.existingNote")}
                          </p>
                        </div>
                      ) : (
                        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-body text-text-secondary tabular-nums">
                          <span>
                            {t("product.attemptsGranted", {
                              count:
                                (buyNowQuoteLine?.attemptsPerUnit ?? product.attemptsGranted) *
                                buyNowQuantity,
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
              )
            )}

            <section
              aria-labelledby="checkout-refund-heading"
              className="flex flex-col gap-1.5 rounded-xl border border-border bg-surface p-5 text-body text-text-secondary"
            >
              <h2
                id="checkout-refund-heading"
                className="inline-flex items-center gap-2 text-label font-semibold text-text"
              >
                <ShieldCheck aria-hidden className="size-4 text-primary-text" />
                {t("refund.title")}
              </h2>
              <p>
                {isCartMode
                  ? cartT("refundBody")
                  : isBundle
                    ? bundleT("checkout.refundBody")
                    : t("refund.body")}
              </p>
              <p className="text-caption text-text-muted">
                {t("refund.supportLabel")} {supportSummary || support("pending")}
              </p>
            </section>
          </div>

          <div ref={paySectionRef} className="flex min-w-0 flex-col gap-5">
            {activeQuote && (
              <VoucherBox
                key={`${mode}:${buyNowCode}:${acknowledgedSession?.id ?? ""}:${voucherResetVersion}`}
                lines={requestLines}
                isBundle={isBundle}
                quote={activeQuote}
                requestQuote={requestQuote}
                disabled={
                  isBlockedByChecking ||
                  isBuyNowUnavailable ||
                  hasBlockedLine ||
                  Boolean(accountChanged) ||
                  submitting
                }
                onUnauthorized={async () => {
                  const res = await sessionQuery.refetch();
                  return res.isSuccess;
                }}
                onQuoteApplied={(nextQuote, meta) => {
                  const nextVoucherCode =
                    meta.action === "apply" && nextQuote.voucher?.state === "APPLIED"
                      ? nextQuote.voucher.code
                      : "";
                  queryClient.setQueryData(
                    [
                      "checkout",
                      "cart-quote",
                      mode,
                      acknowledgedSession?.id ?? null,
                      linesKey,
                      nextVoucherCode,
                    ],
                    nextQuote,
                  );
                  setOverrideQuote(nextQuote);
                  setAppliedVoucherCode(nextVoucherCode);
                  setPriceChangeState(null);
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

              {!isCartMode && isBuyNowUnavailable && !activeQuote && product ? (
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
                <div
                  role="status"
                  aria-busy="true"
                  aria-label={common("loading")}
                  className="flex flex-col gap-3"
                >
                  <Skeleton className="h-5 w-full" />
                  <Skeleton className="h-5 w-3/4" />
                  <Skeleton className="h-11 w-full rounded-lg" />
                </div>
              ) : baseQuoteQuery.isError && !activeQuote ? (
                <div className="flex flex-col gap-3">
                  <p role="alert" className="text-body text-danger">
                    {t("loadError.description")}
                  </p>
                  <Button
                    type="button"
                    variant="secondary"
                    onClick={() => void baseQuoteQuery.refetch()}
                  >
                    {common("retry")}
                  </Button>
                </div>
              ) : activeQuote ? (
                <>
                  <dl className="flex flex-col gap-2.5 text-body">
                    <div className="flex items-baseline justify-between gap-2">
                      <dt className="text-text-secondary">{t("summary.listPrice")}</dt>
                      <dd className="font-medium text-text">
                        {storefront("price", { amount: activeQuote.totals.listVnd })}
                      </dd>
                    </div>

                    {activeQuote.totals.promotionVnd > 0 && (
                      <div className="flex items-baseline justify-between gap-2 text-primary-text">
                        <dt>
                          {singlePromoName
                            ? t.rich("summary.promotion", {
                                name: singlePromoName,
                                examContent: (chunks) => <span data-exam-content>{chunks}</span>,
                              })
                            : t("summary.promotionFallback")}
                        </dt>
                        <dd className="font-medium">
                          -{storefront("price", { amount: activeQuote.totals.promotionVnd })}
                        </dd>
                      </div>
                    )}

                    {appliedVoucher && activeQuote.totals.voucherVnd > 0 && (
                      <div className="flex items-baseline justify-between gap-2 text-primary-text">
                        <dt>{t("summary.voucherDiscount", { code: appliedVoucher.code })}</dt>
                        <dd className="font-medium">
                          -{storefront("price", { amount: activeQuote.totals.voucherVnd })}
                        </dd>
                      </div>
                    )}

                    <div className="mt-1 flex items-baseline justify-between gap-2 border-t border-border pt-3">
                      <dt className="font-semibold text-text">{t("summary.totalDue")}</dt>
                      <dd className="text-h3 font-bold text-primary-text">
                        {activeQuote.totals.amountDueVnd === 0 && appliedVoucher
                          ? t("summary.freeVoucher")
                          : storefront("price", { amount: activeQuote.totals.amountDueVnd })}
                      </dd>
                    </div>
                  </dl>

                  {submitError && (
                    <p
                      role="alert"
                      className="flex items-start gap-2 text-caption font-medium text-danger"
                    >
                      <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
                      <span>{renderSubmitErrorText(submitError)}</span>
                    </p>
                  )}

                  <Button
                    id="checkout-buy-button"
                    ref={payButtonRef}
                    type="button"
                    variant={activeQuote.totals.amountDueVnd === 0 ? "exam" : "primary"}
                    size="lg"
                    loading={
                      submitting ||
                      (!isCartMode && accessQuery.isLoading) ||
                      isProductVersionLoading
                    }
                    disabled={
                      accessUnavailable ||
                      isBlockedByChecking ||
                      isBuyNowUnavailable ||
                      hasBlockedLine ||
                      isPriceChangePending ||
                      isProductVersionPending ||
                      Boolean(accountChanged) ||
                      !acknowledgedSession
                    }
                    onClick={() => void handleCreateOrder()}
                    className="w-full"
                  >
                    {activeQuote.totals.amountDueVnd === 0
                      ? appliedVoucher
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
    );
  }

  return (
    <div className="min-h-screen bg-page text-text">
      <StudentHeader account={account} />

      <main className={cn(studentContainer, "flex flex-col gap-6 py-8")}>
        <div className="flex flex-wrap items-center gap-3 text-body">
          <Link
            href={isCartMode ? "/cart" : `/exams/${encodeURIComponent(buyNowCode)}`}
            className={cn(
              "inline-flex min-h-11 items-center gap-1.5 rounded-sm font-medium text-text-secondary transition-colors duration-(--duration-fast) ease-(--ease-out) hover:text-text motion-reduce:transition-none",
              focusRing,
            )}
          >
            <ArrowLeft aria-hidden className="size-4" />
            {isCartMode
              ? cartT("backToCart")
              : isBundle || (effectiveLookup?.status === "unavailable" && !product)
                ? bundleT("checkout.backToBundle")
                : t("backToExam")}
          </Link>
        </div>

        {renderMainContent()}
      </main>
    </div>
  );
}
