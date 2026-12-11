"use client";

import { useQuery } from "@tanstack/react-query";
import { Button, cn, ConfirmDialog, EmptyState, Skeleton } from "@thi360/ui";
import { ArrowLeft, RefreshCw, ShoppingCart, TriangleAlert, X } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useMemo, useState } from "react";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";
import { ApiStatusError } from "@/lib/api/client";
import { studentContainer } from "@/lib/styles";
import { CartLineRow, type CartLinePriceChange } from "./cart-line-row";
import { CartSummary } from "./cart-summary";
import { useCartForAccount } from "./use-cart";
import {
  type CartQuote,
  type CartQuoteAction,
  type CartQuoteLine,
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

interface PendingRemove {
  code: string;
  name: string;
}

interface PreVoucherUnitPricing {
  listPriceVnd: number;
  promotionId: string | null;
  promotionDiscountVnd: number;
  priceAfterPromotionVnd: number;
}

function appliedVoucherKey(quote: CartQuote): string | null {
  return quote.voucher?.state === "APPLIED" ? quote.voucher.code.trim().toLowerCase() : null;
}

function sameLineSignature(a: CartQuote, b: CartQuote): boolean {
  if (a.lines.length !== b.lines.length) return false;
  return a.lines.every((lineA, idx) => {
    const lineB = b.lines[idx]!;
    return lineA.code.toLowerCase() === lineB.code.toLowerCase() && lineA.quantity === lineB.quantity;
  });
}

function linePreVoucherUnits(line: CartQuoteLine): PreVoucherUnitPricing[] {
  if (line.units.length > 0) {
    return [...line.units]
      .sort((a, b) => a.ordinal - b.ordinal)
      .map((unit) => {
        const promoDiscount = unit.promotion?.discountVnd ?? 0;
        return {
          listPriceVnd: unit.listPriceVnd,
          promotionId: unit.promotion?.id ?? null,
          promotionDiscountVnd: promoDiscount,
          priceAfterPromotionVnd: unit.listPriceVnd - promoDiscount,
        };
      });
  }
  const expanded: PreVoucherUnitPricing[] = [];
  for (const group of line.groups) {
    for (let i = 0; i < group.count; i += 1) {
      expanded.push({
        listPriceVnd: group.listPriceVnd,
        promotionId: group.promotionId ?? null,
        promotionDiscountVnd: group.listPriceVnd - group.priceAfterPromotionVnd,
        priceAfterPromotionVnd: group.priceAfterPromotionVnd,
      });
    }
  }
  return expanded;
}

function preVoucherLineTotal(line: CartQuoteLine): number {
  const units = linePreVoucherUnits(line);
  if (units.length > 0) {
    return units.reduce((sum, unit) => sum + unit.priceAfterPromotionVnd, 0);
  }
  return line.lineTotalVnd;
}

function evaluatePriceChange(
  baseline: CartQuote,
  current: CartQuote,
): { hasPriceChanged: boolean; changedLines: Map<string, CartLinePriceChange> } {
  const changedLines = new Map<string, CartLinePriceChange>();
  const prevByCode = new Map(baseline.lines.map((line) => [line.code.toLowerCase(), line]));
  const sameEffectiveInputs =
    sameLineSignature(baseline, current) &&
    appliedVoucherKey(baseline) === appliedVoucherKey(current);

  if (sameEffectiveInputs) {
    if (baseline.quoteFingerprint === current.quoteFingerprint) {
      return { hasPriceChanged: false, changedLines };
    }
    for (const line of current.lines) {
      const key = line.code.toLowerCase();
      const prev = prevByCode.get(key);
      if (
        prev &&
        prev.status === "AVAILABLE" &&
        line.status === "AVAILABLE" &&
        prev.lineTotalVnd !== line.lineTotalVnd
      ) {
        changedLines.set(key, {
          previousTotalVnd: prev.lineTotalVnd,
          currentTotalVnd: line.lineTotalVnd,
        });
      }
    }
    if (!current.purchasable && changedLines.size === 0) {
      return { hasPriceChanged: false, changedLines };
    }
    return { hasPriceChanged: true, changedLines };
  }

  let anyUnderlyingChange = false;
  for (const line of current.lines) {
    const key = line.code.toLowerCase();
    const prev = prevByCode.get(key);
    if (!prev || prev.status !== "AVAILABLE" || line.status !== "AVAILABLE") continue;

    const prevUnits = linePreVoucherUnits(prev);
    const currUnits = linePreVoucherUnits(line);
    const overlapCount = Math.min(prevUnits.length, currUnits.length);

    let unitChanged = false;
    for (let i = 0; i < overlapCount; i += 1) {
      const pu = prevUnits[i]!;
      const cu = currUnits[i]!;
      if (
        pu.listPriceVnd !== cu.listPriceVnd ||
        pu.promotionId !== cu.promotionId ||
        pu.promotionDiscountVnd !== cu.promotionDiscountVnd
      ) {
        unitChanged = true;
        break;
      }
    }

    if (prev.quantity === line.quantity) {
      const prevPre = preVoucherLineTotal(prev);
      const currPre = preVoucherLineTotal(line);
      if (unitChanged || prevPre !== currPre) {
        anyUnderlyingChange = true;
        if (prevPre !== currPre) {
          changedLines.set(key, {
            previousTotalVnd: prevPre,
            currentTotalVnd: currPre,
          });
        }
      }
    } else if (unitChanged && overlapCount > 0) {
      anyUnderlyingChange = true;
      const prevOverlapTotal = prevUnits
        .slice(0, overlapCount)
        .reduce((sum, unit) => sum + unit.priceAfterPromotionVnd, 0);
      const currOverlapTotal = currUnits
        .slice(0, overlapCount)
        .reduce((sum, unit) => sum + unit.priceAfterPromotionVnd, 0);
      if (prevOverlapTotal !== currOverlapTotal) {
        changedLines.set(key, {
          previousTotalVnd: prevOverlapTotal,
          currentTotalVnd: currOverlapTotal,
        });
      }
    }
  }

  return { hasPriceChanged: anyUnderlyingChange, changedLines };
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
  const { lines, lineCount, totalUnits, updateQuantity, removeItem } = useCartForAccount(accountId);

  const [appliedVoucherCode, setAppliedVoucherCode] = useState("");
  const [acknowledged, setAcknowledged] = useState<CartQuote | null>(null);
  const [lastValidQuote, setLastValidQuote] = useState<ScopedQuote | null>(null);
  const [pendingRemove, setPendingRemove] = useState<PendingRemove | null>(null);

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

  if (lines.length === 0) {
    if (acknowledged !== null) setAcknowledged(null);
    if (lastValidQuote !== null) setLastValidQuote(null);
    if (appliedVoucherCode !== "") setAppliedVoucherCode("");
  } else if (quoteQuery.data) {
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
    if (!acknowledged) {
      setAcknowledged(quoteQuery.data);
    } else {
      const diff = evaluatePriceChange(acknowledged, quoteQuery.data);
      if (!diff.hasPriceChanged && acknowledged !== quoteQuery.data) {
        setAcknowledged(quoteQuery.data);
      }
    }
  }

  // Only reuse a previous quote when it matches the exact current lines snapshot; never display removed lines or stale totals.
  const sameLinesFallback =
    lastValidQuote && lastValidQuote.linesKey === currentLinesKey ? lastValidQuote.quote : null;
  const hasValidCurrentQuote = Boolean(quoteQuery.data && !quoteQuery.isError);
  const activeQuote = quoteQuery.data ?? (isRateLimitedVoucherError || quoteQuery.isFetching ? sameLinesFallback : null);

  const priceChangeState = useMemo(() => {
    if (!quoteQuery.data || !acknowledged) {
      return { hasPriceChanged: false, changedLines: new Map<string, CartLinePriceChange>() };
    }
    return evaluatePriceChange(acknowledged, quoteQuery.data);
  }, [acknowledged, quoteQuery.data]);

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
    if (!quoteQuery.data) return;
    setAcknowledged(quoteQuery.data);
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
            {quoteQuery.isFetching && (
              <p role="status" className="text-caption text-text-muted">
                {t("updatingQuote")}
              </p>
            )}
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

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const session = sessionQuery.data ?? null;
  const isStudent = session?.access === "EXAM";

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
