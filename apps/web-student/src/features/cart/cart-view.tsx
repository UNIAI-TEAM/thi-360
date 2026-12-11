"use client";

import { useQuery } from "@tanstack/react-query";
import { Button, cn, ConfirmDialog, EmptyState, Skeleton } from "@thi360/ui";
import { ArrowLeft, RefreshCw, ShoppingCart, TriangleAlert } from "lucide-react";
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
  fetchCartQuote,
  serializeCartQuoteInput,
  useCartQuote,
} from "./use-cart-quote";

interface AcknowledgedQuote {
  requestKey: string;
  quote: CartQuote;
}

interface PendingRemove {
  code: string;
  name: string;
}

function buildLinePriceChanges(
  baseline: CartQuote,
  current: CartQuote,
): Map<string, CartLinePriceChange> {
  const previousByCode = new Map(
    baseline.lines.map((line) => [line.code.toLowerCase(), line]),
  );
  const changes = new Map<string, CartLinePriceChange>();
  for (const line of current.lines) {
    const prev = previousByCode.get(line.code.toLowerCase());
    if (prev && prev.lineTotalVnd !== line.lineTotalVnd) {
      changes.set(line.code.toLowerCase(), {
        previousTotalVnd: prev.lineTotalVnd,
        currentTotalVnd: line.lineTotalVnd,
      });
    }
  }
  return changes;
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
  const accountId = isStudent ? session.id : null;

  const { lines, lineCount, totalUnits, updateQuantity, removeItem } = useCartForAccount(accountId);

  const [appliedVoucherCode, setAppliedVoucherCode] = useState("");
  const [acknowledged, setAcknowledged] = useState<AcknowledgedQuote | null>(null);
  const [lastQuote, setLastQuote] = useState<CartQuote | null>(null);
  const [pendingRemove, setPendingRemove] = useState<PendingRemove | null>(null);

  const effectiveVoucherCode = lines.length === 0 ? "" : appliedVoucherCode;

  const currentRequestKey = useMemo(
    () => serializeCartQuoteInput(lines, effectiveVoucherCode),
    [lines, effectiveVoucherCode],
  );

  const quoteQuery = useCartQuote(lines, effectiveVoucherCode, {
    accountId,
    enabled: isStudent && lines.length > 0,
    requestQuote,
  });

  const isRateLimitedVoucherError =
    quoteQuery.isError &&
    Boolean(effectiveVoucherCode) &&
    quoteQuery.error instanceof ApiStatusError &&
    (quoteQuery.error.status === 429 || quoteQuery.error.code === "RATE_LIMITED");

  if (lines.length === 0) {
    if (acknowledged !== null) setAcknowledged(null);
    if (lastQuote !== null) setLastQuote(null);
    if (appliedVoucherCode !== "") setAppliedVoucherCode("");
  } else if (quoteQuery.data) {
    if (lastQuote !== quoteQuery.data) {
      setLastQuote(quoteQuery.data);
    }
    if (!acknowledged || acknowledged.requestKey !== currentRequestKey) {
      setAcknowledged({ requestKey: currentRequestKey, quote: quoteQuery.data });
    }
  }

  const activeQuote = quoteQuery.data ?? (isRateLimitedVoucherError ? lastQuote : null) ?? (quoteQuery.isFetching ? lastQuote : null);

  const hasPriceChanged =
    Boolean(
      quoteQuery.data &&
        acknowledged &&
        acknowledged.requestKey === currentRequestKey &&
        acknowledged.quote.quoteFingerprint !== quoteQuery.data.quoteFingerprint,
    );

  const changedLinesByCode = useMemo(() => {
    if (!hasPriceChanged || !acknowledged || !quoteQuery.data) {
      return new Map<string, CartLinePriceChange>();
    }
    return buildLinePriceChanges(acknowledged.quote, quoteQuery.data);
  }, [acknowledged, hasPriceChanged, quoteQuery.data]);

  const headerAccount: HeaderAccount = session
    ? { kind: "user", session }
    : sessionQuery.isLoading && !sessionQuery.isPaused
      ? { kind: "loading" }
      : { kind: "none" };

  function handleAcceptNewPrice() {
    if (!quoteQuery.data) return;
    setAcknowledged({ requestKey: currentRequestKey, quote: quoteQuery.data });
  }

  async function handleConfirmRemove() {
    if (!pendingRemove) return;
    const codeToRemove = pendingRemove.code;
    setPendingRemove(null);
    await removeItem(codeToRemove);
  }

  return (
    <div className="flex min-h-screen flex-col bg-page text-text">
      <StudentHeader account={headerAccount} skipTo="#student-work" />

      <main
        id="student-work"
        className={cn(studentContainer, "flex flex-1 flex-col gap-6 py-6 sm:py-8")}
      >
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div className="flex flex-col gap-1">
            <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
            {isStudent && lineCount > 0 && (
              <p className="text-body text-text-secondary tabular-nums">
                {t("subtitle", { lines: lineCount, units: totalUnits })}
              </p>
            )}
          </div>
          {isStudent && lineCount > 0 && (
            <Button asChild variant="secondary" size="md">
              <Link href="/exams">
                <ArrowLeft aria-hidden className="size-4" />
                {t("continueShopping")}
              </Link>
            </Button>
          )}
        </div>

        {sessionQuery.isLoading ? (
          <CartLoadingSkeleton label={t("loading")} />
        ) : sessionQuery.isError ? (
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
        ) : !isStudent ? (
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
        ) : lineCount === 0 ? (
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
        ) : quoteQuery.isError && !isRateLimitedVoucherError ? (
          <section
            role="alert"
            className="flex flex-col items-center gap-4 rounded-xl border border-danger/30 bg-surface p-8 text-center shadow-xs"
          >
            <TriangleAlert aria-hidden className="size-10 text-danger" />
            <div className="flex max-w-md flex-col gap-1">
              <h2 className="text-h3 font-bold text-text">{t("errorTitle")}</h2>
              <p className="text-body text-text-secondary">{t("errorDescription")}</p>
            </div>
            <Button type="button" variant="primary" onClick={() => void quoteQuery.refetch()}>
              <RefreshCw aria-hidden className="size-4" />
              {t("retry")}
            </Button>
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
                      priceChange={changedLinesByCode.get(quoteLine.code.toLowerCase())}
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
              appliedVoucherCode={appliedVoucherCode}
              voucherRateLimited={isRateLimitedVoucherError}
              hasUnavailable={activeQuote.lines.some((line) => line.status === "UNAVAILABLE")}
              hasPriceChanged={hasPriceChanged}
              isUpdating={quoteQuery.isFetching}
              onApplyVoucher={(code) => setAppliedVoucherCode(code)}
              onRemoveVoucher={() => setAppliedVoucherCode("")}
              onAcceptNewPrice={handleAcceptNewPrice}
            />
          </div>
        )}
      </main>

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
    </div>
  );
}
