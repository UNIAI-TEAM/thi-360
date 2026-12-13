"use client";

import { Button, Input } from "@thi360/ui";
import { Check, Info, Tag, TriangleAlert, X } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { type FormEvent, useRef, useState } from "react";
import { coarseTextHitArea, touchFieldText } from "@/lib/styles";
import type { CartQuote, CartQuoteVoucher } from "./use-cart-quote";

const ERROR_VOUCHER_STATES = new Set<CartQuoteVoucher["state"]>([
  "INVALID",
  "EXPIRED",
  "EXHAUSTED",
  "USER_LIMIT",
  "NOT_APPLICABLE",
  "NOT_ELIGIBLE",
  "MIN_SUBTOTAL",
]);

export function CartSummary({
  quote,
  appliedVoucherCode,
  voucherRateLimited,
  hasValidCurrentQuote,
  hasUnavailable,
  hasPriceChanged,
  isUpdating,
  onApplyVoucher,
  onRemoveVoucher,
  onAcceptNewPrice,
}: {
  quote: CartQuote;
  appliedVoucherCode: string;
  voucherRateLimited: boolean;
  hasValidCurrentQuote: boolean;
  hasUnavailable: boolean;
  hasPriceChanged: boolean;
  isUpdating: boolean;
  onApplyVoucher: (code: string) => void;
  onRemoveVoucher: () => void;
  onAcceptNewPrice: () => void;
}) {
  const t = useTranslations("cart");
  const storefront = useTranslations("storefront");
  const [codeInput, setCodeInput] = useState(appliedVoucherCode);
  const [emptyError, setEmptyError] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  const voucher = voucherRateLimited ? undefined : quote.voucher;
  const voucherStateError =
    voucher && ERROR_VOUCHER_STATES.has(voucher.state) ? voucher : null;
  const hasInputError = emptyError || voucherRateLimited || voucherStateError !== null;

  const formatAmount = (amount: number) =>
    amount === 0 ? t("free") : storefront("price", { amount });

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (isUpdating) return;
    const trimmed = codeInput.trim();
    if (!trimmed) {
      setEmptyError(true);
      inputRef.current?.focus();
      return;
    }
    setEmptyError(false);
    onApplyVoucher(trimmed);
  }

  function handleRemoveVoucher() {
    setCodeInput("");
    setEmptyError(false);
    onRemoveVoucher();
    inputRef.current?.focus();
  }

  function renderVoucherErrorMessage(): string | null {
    if (emptyError) return t("voucher.states.EMPTY");
    if (voucherRateLimited) return t("voucher.states.RATE_LIMITED");
    if (!voucherStateError) return null;
    if (voucherStateError.state === "MIN_SUBTOTAL") {
      return t("voucher.states.MIN_SUBTOTAL", {
        shortfall: storefront("price", { amount: voucherStateError.shortfallVnd ?? 0 }),
      });
    }
    return t(`voucher.states.${voucherStateError.state}`);
  }

  const voucherErrorText = renderVoucherErrorMessage();
  const canCheckout =
    hasValidCurrentQuote && quote.purchasable && !hasUnavailable && !hasPriceChanged && !isUpdating;
  const blockReasonId = hasUnavailable || !quote.purchasable
    ? "cart-unavailable-notice"
    : hasPriceChanged
      ? "cart-price-changed-notice"
      : !hasValidCurrentQuote && voucherErrorText
        ? "cart-voucher-error"
        : undefined;

  return (
    <aside
      aria-labelledby="cart-summary-heading"
      className="flex flex-col gap-5 rounded-xl border border-border bg-surface p-5 shadow-xs lg:sticky lg:top-20"
    >
      <section aria-labelledby="cart-voucher-heading" className="flex flex-col gap-3">
        <div className="flex items-center justify-between gap-2">
          <h2
            id="cart-voucher-heading"
            className="inline-flex items-center gap-2 text-title font-semibold text-text"
          >
            <Tag aria-hidden className="size-4 text-primary-text" />
            {t("voucher.title")}
          </h2>
          {appliedVoucherCode && (
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={isUpdating}
              onClick={handleRemoveVoucher}
              className={`h-auto min-h-8 px-2.5 py-1 text-caption text-text-secondary hover:text-text ${coarseTextHitArea}`}
            >
              <X aria-hidden className="size-3.5" />
              {t("voucher.remove")}
            </Button>
          )}
        </div>

        <form onSubmit={handleSubmit} className="flex flex-wrap items-end gap-2">
          <div className="flex min-w-0 flex-1 basis-40 flex-col gap-1.5">
            <label
              htmlFor="cart-voucher-input"
              className="text-caption font-medium text-text-secondary"
            >
              {t("voucher.label")}
            </label>
            <Input
              ref={inputRef}
              id="cart-voucher-input"
              name="voucherCode"
              type="text"
              size="lg"
              value={codeInput}
              disabled={isUpdating}
              autoComplete="off"
              autoCapitalize="none"
              autoCorrect="off"
              spellCheck={false}
              enterKeyHint="done"
              placeholder={t("voucher.placeholder")}
              aria-invalid={hasInputError || undefined}
              aria-describedby={hasInputError ? "cart-voucher-error" : undefined}
              className={touchFieldText}
              onChange={(event) => {
                setCodeInput(event.target.value);
                if (emptyError) setEmptyError(false);
              }}
            />
          </div>
          <Button
            type="submit"
            variant="secondary"
            size="lg"
            loading={isUpdating && Boolean(appliedVoucherCode)}
            disabled={isUpdating}
            className="shrink-0"
          >
            {t("voucher.apply")}
          </Button>
        </form>

        {voucherErrorText && (
          <p
            id="cart-voucher-error"
            role="alert"
            className="motion-safe:animate-content-in flex items-start gap-2 text-caption font-medium text-danger"
          >
            <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>{voucherErrorText}</span>
          </p>
        )}

        {!voucherRateLimited && voucher?.state === "NOT_BETTER" && (
          <p
            role="status"
            className="motion-safe:animate-content-in flex items-start gap-2 rounded-lg border border-info/30 bg-info-bg px-3 py-2 text-caption text-text-secondary"
          >
            <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-info" />
            <span>{t("voucher.states.NOT_BETTER")}</span>
          </p>
        )}

        {!voucherRateLimited && voucher?.state === "APPLIED" && (
          <p
            role="status"
            className="motion-safe:animate-content-in flex items-start gap-2 rounded-lg border border-border-primary bg-primary-50 px-3 py-2 text-caption font-medium text-primary-text"
          >
            <Check aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>
              {t("voucher.states.APPLIED", {
                code: voucher.code,
                discount: storefront("price", { amount: voucher.discountVnd }),
              })}
            </span>
          </p>
        )}
      </section>

      <div className="border-t border-border pt-4">
        <h2 id="cart-summary-heading" className="mb-3 text-title font-semibold text-text">
          {t("summaryTitle")}
        </h2>

        <dl
          aria-busy={isUpdating || undefined}
          className={`flex flex-col gap-2.5 text-body tabular-nums transition-opacity duration-(--duration-fast) motion-reduce:transition-none ${isUpdating ? "opacity-60" : ""}`}
        >
          <div className="flex items-baseline justify-between gap-3">
            <dt className="text-text-secondary">{t("listTotal")}</dt>
            <dd className="font-medium text-text">
              {storefront("price", { amount: quote.totals.listVnd })}
            </dd>
          </div>

          {quote.totals.promotionVnd > 0 && (
            <div className="flex items-baseline justify-between gap-3">
              <dt className="text-text-secondary">{t("promotionDiscount")}</dt>
              <dd className="font-medium text-success">
                −{storefront("price", { amount: quote.totals.promotionVnd })}
              </dd>
            </div>
          )}

          {quote.totals.voucherVnd > 0 && (
            <div className="flex items-baseline justify-between gap-3">
              <dt className="text-text-secondary">{t("voucherDiscount")}</dt>
              <dd className="font-medium text-primary-text">
                −{storefront("price", { amount: quote.totals.voucherVnd })}
              </dd>
            </div>
          )}

          <div className="flex items-baseline justify-between gap-3 border-t border-border pt-3">
            <dt className="text-title font-semibold text-text">{t("totalDue")}</dt>
            <dd className="text-h2 font-bold text-text">
              {formatAmount(quote.totals.amountDueVnd)}
            </dd>
          </div>
        </dl>
      </div>

      {(hasUnavailable || !quote.purchasable) && (
        <div
          id="cart-unavailable-notice"
          role="alert"
          className="flex items-start gap-2.5 rounded-lg border border-danger/40 bg-danger-bg px-3.5 py-3 text-field-label text-danger"
        >
          <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0" />
          <span>{t("unavailableSummaryNotice")}</span>
        </div>
      )}

      {hasPriceChanged && (
        <div
          id="cart-price-changed-notice"
          role="alert"
          className="flex flex-col gap-3 rounded-lg border border-warning bg-warning-bg px-3.5 py-3 text-field-label text-text"
        >
          <div className="flex items-start gap-2.5">
            <TriangleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0 text-warning" />
            <span>{t("priceChangedBanner")}</span>
          </div>
          <Button
            type="button"
            variant="primary"
            size="md"
            onClick={onAcceptNewPrice}
            className="w-full"
          >
            {t("acceptNewPrice")}
          </Button>
        </div>
      )}

      {canCheckout ? (
        <Button asChild size="xl" className="w-full">
          <Link href="/checkout?from=cart" prefetch={false}>
            {t("checkout")}
          </Link>
        </Button>
      ) : (
        <Button
          type="button"
          size="xl"
          className="w-full"
          disabled
          aria-disabled="true"
          aria-describedby={blockReasonId}
        >
          {t("checkout")}
        </Button>
      )}
    </aside>
  );
}
