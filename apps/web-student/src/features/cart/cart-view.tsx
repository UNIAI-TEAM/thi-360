"use client";

import { type QueryClient, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, cn, ConfirmDialog, EmptyState, Skeleton } from "@thi360/ui";
import { ArrowLeft, RefreshCw, ShoppingCart, TriangleAlert, X } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";
import { ApiStatusError } from "@/lib/api/client";
import { studentContainer } from "@/lib/styles";
import { CartLineRow } from "./cart-line-row";
import { type CartLinePriceChange, diffLineTotals } from "./cart-line-summary";
import { CartSummary } from "./cart-summary";
import { useCartForAccount } from "./use-cart";
import {
  type CartQuote,
  type CartQuoteAction,
  fetchCartQuote,
  serializeCartLines,
  serializeCartQuoteInput,
  useCartQuote,
} from "./use-cart-quote";

interface ScopedQuote {
  linesKey: string;
  requestKey: string;
  quote: CartQuote;
}

interface AcknowledgedQuote {
  requestKey: string;
  quote: CartQuote;
}

interface PendingRemove {
  code: string;
  name: string;
}

interface PriceChangeState {
  hasPriceChanged: boolean;
  changedLines: Map<string, CartLinePriceChange>;
}

const NO_PRICE_CHANGE: PriceChangeState = {
  hasPriceChanged: false,
  changedLines: new Map(),
};

const ACKNOWLEDGED_QUERY_PREFIX = ["cart", "acknowledged"] as const;

function acknowledgedQuoteQueryKey(accountId: string) {
  return [...ACKNOWLEDGED_QUERY_PREFIX, accountId] as const;
}

function writeAcknowledgedBaseline(
  queryClient: QueryClient,
  accountId: string,
  baseline: AcknowledgedQuote | null,
) {
  const queryKey = acknowledgedQuoteQueryKey(accountId);
  if (!baseline) {
    queryClient.removeQueries({ queryKey, exact: true });
    return;
  }
  if (queryClient.getQueryDefaults(ACKNOWLEDGED_QUERY_PREFIX).gcTime !== Number.POSITIVE_INFINITY) {
    queryClient.setQueryDefaults(ACKNOWLEDGED_QUERY_PREFIX, { gcTime: Number.POSITIVE_INFINITY });
  }
  queryClient.setQueryData(queryKey, baseline);
}

function compareQuotePriceChange(
  baseline: AcknowledgedQuote,
  currentRequestKey: string,
  current: CartQuote,
): PriceChangeState {
  if (
    baseline.requestKey !== currentRequestKey ||
    baseline.quote.quoteFingerprint === current.quoteFingerprint
  ) {
    return NO_PRICE_CHANGE;
  }

  const changedLines = diffLineTotals(baseline.quote, current);

  if (!current.purchasable && changedLines.size === 0) {
    return NO_PRICE_CHANGE;
  }

  return { hasPriceChanged: true, changedLines };
}

function CartLoadingSkeleton({ label }: { label: string }) {
  return (
    <div
      role="status"
      aria-busy="true"
      aria-label={label}
      className="grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,1fr)_22rem]"
    >
      <div className="flex flex-col gap-4">
        <Skeleton className="h-32 w-full rounded-xl" />
        <Skeleton className="h-32 w-full rounded-xl" />
      </div>
      <Skeleton className="h-72 w-full rounded-xl" />
    </div>
  );
}

function StudentCartBody({
  accountId,
  requestQuote,
}: {
  accountId: string;
  requestQuote: CartQuoteAction;
}) {
  const t = useTranslations("cart");
  const queryClient = useQueryClient();
  const { lines, lineCount, totalUnits, updateQuantity, removeItem } = useCartForAccount(accountId);

  const acknowledgedKey = useMemo(() => acknowledgedQuoteQueryKey(accountId), [accountId]);
  const [appliedVoucherCode, setAppliedVoucherCode] = useState("");
  const [acknowledged, setAcknowledged] = useState<AcknowledgedQuote | null>(
    () => queryClient.getQueryData<AcknowledgedQuote>(acknowledgedKey) ?? null,
  );
  const [lastValidQuote, setLastValidQuote] = useState<ScopedQuote | null>(null);
  const [pendingRemove, setPendingRemove] = useState<PendingRemove | null>(null);

  useEffect(() => {
    queryClient.removeQueries({
      queryKey: ACKNOWLEDGED_QUERY_PREFIX,
      predicate: (query) => query.queryKey[2] !== accountId,
    });
  }, [accountId, queryClient]);

  useEffect(() => {
    writeAcknowledgedBaseline(queryClient, accountId, acknowledged);
  }, [accountId, acknowledged, queryClient]);

  const effectiveVoucherCode = lines.length === 0 ? "" : appliedVoucherCode;
  const currentLinesKey = useMemo(() => serializeCartLines(lines), [lines]);
  const currentRequestKey = useMemo(
    () => serializeCartQuoteInput(lines, effectiveVoucherCode),
    [lines, effectiveVoucherCode],
  );

  const quoteQuery = useCartQuote(lines, effectiveVoucherCode, {
    accountId,
    enabled: lines.length > 0,
    requestQuote,
  });

  const isRateLimitedVoucherError =
    quoteQuery.isError &&
    Boolean(effectiveVoucherCode) &&
    quoteQuery.error instanceof ApiStatusError &&
    (quoteQuery.error.status === 429 || quoteQuery.error.code === "RATE_LIMITED");

  const isSettledCurrentQuote = Boolean(quoteQuery.data && !quoteQuery.isError && !quoteQuery.isFetching);

  if (lines.length === 0) {
    if (acknowledged !== null) setAcknowledged(null);
    if (lastValidQuote !== null) setLastValidQuote(null);
    if (appliedVoucherCode !== "") setAppliedVoucherCode("");
  } else if (quoteQuery.data && !quoteQuery.isError) {
    if (
      !lastValidQuote ||
      lastValidQuote.requestKey !== currentRequestKey ||
      lastValidQuote.quote !== quoteQuery.data
    ) {
      setLastValidQuote({
        linesKey: currentLinesKey,
        requestKey: currentRequestKey,
        quote: quoteQuery.data,
      });
    }
    // Wait for refetch to settle before adopting a new input baseline so stale cached responses for a returned key cannot trigger false price-change alerts.
    if (
      isSettledCurrentQuote &&
      (!acknowledged ||
        acknowledged.requestKey !== currentRequestKey ||
        (acknowledged.quote.quoteFingerprint === quoteQuery.data.quoteFingerprint &&
          acknowledged.quote !== quoteQuery.data))
    ) {
      setAcknowledged({ requestKey: currentRequestKey, quote: quoteQuery.data });
    }
  }

  // Trong lúc báo giá lại sau khi đổi số lượng hoặc xoá dòng, giữ trang và báo giá trước (bỏ các dòng đã xoá) thay vì
  // hiện khung chờ cả trang; tổng tiền được làm mờ và nút Thanh toán khoá cho tới khi có báo giá mới (CartSummary isUpdating).
  // Thêm dòng mới chưa có trong báo giá trước thì vẫn chờ báo giá mới.
  const previousQuoteForCurrentLines = useMemo(() => {
    if (!lastValidQuote) return null;
    const currentCodes = new Set(lines.map((line) => line.code.toLowerCase()));
    const previousLines = lastValidQuote.quote.lines;
    const previousCodes = new Set(previousLines.map((line) => line.code.toLowerCase()));
    for (const code of currentCodes) {
      if (!previousCodes.has(code)) return null;
    }
    if (lastValidQuote.linesKey === currentLinesKey) return lastValidQuote.quote;
    return { ...lastValidQuote.quote, lines: previousLines.filter((line) => currentCodes.has(line.code.toLowerCase())) };
  }, [currentLinesKey, lastValidQuote, lines]);
  const sameLinesFallback =
    lastValidQuote && lastValidQuote.linesKey === currentLinesKey ? lastValidQuote.quote : null;
  const hasValidCurrentQuote = Boolean(quoteQuery.data && !quoteQuery.isError);
  const activeQuote =
    quoteQuery.data ??
    (isRateLimitedVoucherError ? sameLinesFallback : quoteQuery.isFetching ? previousQuoteForCurrentLines : null);

  const priceChangeState = useMemo(() => {
    if (!quoteQuery.data || quoteQuery.isError || !acknowledged) {
      return NO_PRICE_CHANGE;
    }
    return compareQuotePriceChange(acknowledged, currentRequestKey, quoteQuery.data);
  }, [acknowledged, currentRequestKey, quoteQuery.data, quoteQuery.isError]);

  function handleApplyVoucher(code: string) {
    if (quoteQuery.isFetching) return;
    if (code.trim() === effectiveVoucherCode.trim()) {
      void quoteQuery.refetch();
      return;
    }
    setAppliedVoucherCode(code.trim());
  }

  function handleRemoveVoucher() {
    if (quoteQuery.isFetching) return;
    setAppliedVoucherCode("");
  }

  function handleAcceptNewPrice() {
    if (!quoteQuery.data || quoteQuery.isError) return;
    const next = { requestKey: currentRequestKey, quote: quoteQuery.data };
    writeAcknowledgedBaseline(queryClient, accountId, next);
    setAcknowledged(next);
  }

  async function handleConfirmRemove() {
    if (!pendingRemove) return;
    const codeToRemove = pendingRemove.code;
    setPendingRemove(null);
    await removeItem(codeToRemove);
  }

  return (
    <>
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div className="flex flex-col gap-1">
          <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
          {lineCount > 0 && (
            <p className="text-body text-text-secondary tabular-nums">
              {t("subtitle", { lines: lineCount, units: totalUnits })}
            </p>
          )}
        </div>
        {lineCount > 0 && (
          <Button asChild variant="secondary" size="md">
            <Link href="/exams">
              <ArrowLeft aria-hidden className="size-4" />
              {t("continueShopping")}
            </Link>
          </Button>
        )}
      </div>

      {lineCount === 0 ? (
        <div className="rounded-xl border border-border bg-surface p-6 shadow-xs">
          <EmptyState
            headingLevel={2}
            icon={<ShoppingCart />}
            title={t("emptyTitle")}
            description={t("emptyDescription")}
            action={
              <Button asChild variant="primary" size="lg">
                <Link href="/exams">{t("exploreCta")}</Link>
              </Button>
            }
          />
        </div>
      ) : quoteQuery.isError && (!isRateLimitedVoucherError || !sameLinesFallback) ? (
        <section
          role="alert"
          className="flex flex-col items-center gap-4 rounded-xl border border-danger/30 bg-surface p-8 text-center shadow-xs"
        >
          <TriangleAlert aria-hidden className="size-10 text-danger" />
          <div className="flex max-w-md flex-col gap-1">
            <h2 className="text-h3 font-bold text-text">{t("errorTitle")}</h2>
            <p className="text-body text-text-secondary">
              {isRateLimitedVoucherError ? t("voucher.states.RATE_LIMITED") : t("errorDescription")}
            </p>
          </div>
          <div className="flex flex-wrap items-center justify-center gap-2">
            <Button type="button" variant="primary" onClick={() => void quoteQuery.refetch()}>
              <RefreshCw aria-hidden className="size-4" />
              {t("retry")}
            </Button>
            {effectiveVoucherCode && (
              <Button type="button" variant="secondary" onClick={handleRemoveVoucher}>
                <X aria-hidden className="size-4" />
                {t("voucher.remove")}
              </Button>
            )}
          </div>
        </section>
      ) : !activeQuote ? (
        <CartLoadingSkeleton label={t("loading")} />
      ) : (
        <div className="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_22rem]">
          <section aria-label={t("lineListLabel")} className="flex min-w-0 flex-col gap-4">
            {/* Chỉ cho trình đọc màn hình: không chèn dòng chữ làm danh sách nhảy mỗi lần báo giá lại; tổng tiền mờ đi thay thế. */}
            <p role="status" className="sr-only">
              {quoteQuery.isFetching ? t("updatingQuote") : ""}
            </p>
            <ul role="list" className="flex flex-col gap-3">
              {activeQuote.lines.map((quoteLine) => {
                const cartLine = lines.find(
                  (item) => item.code.toLowerCase() === quoteLine.code.toLowerCase(),
                );
                const displayName = quoteLine.productName?.trim() || quoteLine.code;
                const lineQuantity = cartLine?.quantity ?? quoteLine.quantity;
                return (
                  <CartLineRow
                    key={cartLine?.generation ?? quoteLine.code}
                    line={quoteLine}
                    quantity={lineQuantity}
                    disabled={quoteQuery.isFetching}
                    priceChange={priceChangeState.changedLines.get(quoteLine.code.toLowerCase())}
                    onQuantityChange={(nextQuantity) =>
                      void updateQuantity(quoteLine.code, nextQuantity)
                    }
                    onRequestRemove={() =>
                      setPendingRemove({ code: quoteLine.code, name: displayName })
                    }
                  />
                );
              })}
            </ul>
          </section>

          <CartSummary
            quote={activeQuote}
            appliedVoucherCode={effectiveVoucherCode}
            voucherRateLimited={isRateLimitedVoucherError}
            hasValidCurrentQuote={hasValidCurrentQuote}
            hasUnavailable={activeQuote.lines.some((line) => line.status === "UNAVAILABLE")}
            hasPriceChanged={priceChangeState.hasPriceChanged}
            isUpdating={quoteQuery.isFetching}
            onApplyVoucher={handleApplyVoucher}
            onRemoveVoucher={handleRemoveVoucher}
            onAcceptNewPrice={handleAcceptNewPrice}
          />
        </div>
      )}

      <ConfirmDialog
        open={pendingRemove !== null}
        onOpenChange={(open) => {
          if (!open) setPendingRemove(null);
        }}
        title={t("removeDialog.title")}
        description={
          pendingRemove
            ? t("removeDialog.description", {
                name: pendingRemove.name,
                code: pendingRemove.code,
              })
            : ""
        }
        confirmLabel={t("removeDialog.confirm")}
        cancelLabel={t("removeDialog.cancel")}
        tone="danger"
        onConfirm={() => void handleConfirmRemove()}
      />
    </>
  );
}

export function CartView({
  loadCurrentSession = loadSession,
  requestQuote = fetchCartQuote,
}: {
  loadCurrentSession?: SessionLoader;
  requestQuote?: CartQuoteAction;
}) {
  const t = useTranslations("cart");
  const queryClient = useQueryClient();

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const session = sessionQuery.data ?? null;
  const isStudent = session?.access === "EXAM";

  useEffect(() => {
    if (sessionQuery.isError || (!sessionQuery.isLoading && (!isStudent || !session))) {
      queryClient.removeQueries({ queryKey: ACKNOWLEDGED_QUERY_PREFIX });
    }
  }, [isStudent, queryClient, session, sessionQuery.isError, sessionQuery.isLoading]);

  const headerAccount: HeaderAccount = session
    ? { kind: "user", session }
    : sessionQuery.isLoading && !sessionQuery.isPaused
      ? { kind: "loading" }
      : { kind: "none" };

  return (
    <div className="flex min-h-screen flex-col bg-page text-text">
      <StudentHeader account={headerAccount} skipTo="#student-work" />

      <main
        id="student-work"
        className={cn(studentContainer, "flex flex-1 flex-col gap-6 py-6 sm:py-8")}
      >
        {sessionQuery.isLoading ? (
          <>
            <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
            <CartLoadingSkeleton label={t("loading")} />
          </>
        ) : sessionQuery.isError ? (
          <>
            <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
            <section
              role="alert"
              className="flex flex-col items-center gap-4 rounded-xl border border-danger/30 bg-surface p-8 text-center shadow-xs"
            >
              <TriangleAlert aria-hidden className="size-10 text-danger" />
              <div className="flex max-w-md flex-col gap-1">
                <h2 className="text-h3 font-bold text-text">{t("errorTitle")}</h2>
                <p className="text-body text-text-secondary">{t("errorDescription")}</p>
              </div>
              <Button type="button" variant="primary" onClick={() => void sessionQuery.refetch()}>
                <RefreshCw aria-hidden className="size-4" />
                {t("retry")}
              </Button>
            </section>
          </>
        ) : !isStudent || !session ? (
          <>
            <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
            <div className="rounded-xl border border-border bg-surface p-6 shadow-xs">
              <EmptyState
                headingLevel={2}
                icon={<ShoppingCart />}
                title={t("adminTitle")}
                description={t("adminDescription")}
                action={
                  <Button asChild variant="secondary">
                    <Link href="/exams">{t("backToCatalog")}</Link>
                  </Button>
                }
              />
            </div>
          </>
        ) : (
          <StudentCartBody
            key={session.id}
            accountId={session.id}
            requestQuote={requestQuote}
          />
        )}
      </main>
    </div>
  );
}
