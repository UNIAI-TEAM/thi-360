"use client";

import { Button, Input } from "@thi360/ui";
import { Check, Info, Tag, TriangleAlert, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { type FormEvent, useEffect, useRef, useState } from "react";
import { ApiStatusError } from "@/lib/api/client";
import { coarseTextHitArea, touchFieldText } from "@/lib/styles";
import {
  type CartLineRequest,
  type CartQuote,
  type CartQuoteAction,
  type CartQuoteVoucher,
  fetchCartQuote,
} from "./api";

export type VoucherErrorKey =
  | "RATE_LIMITED"
  | "VOUCHER_EXHAUSTED"
  | "VOUCHER_EXPIRED"
  | "VOUCHER_INVALID"
  | "VOUCHER_MIN_SUBTOTAL"
  | "VOUCHER_NOT_APPLICABLE"
  | "VOUCHER_NOT_ELIGIBLE"
  | "VOUCHER_USER_LIMIT"
  | "generic";

const KNOWN_VOUCHER_ERRORS = new Set<string>([
  "RATE_LIMITED",
  "VOUCHER_EXHAUSTED",
  "VOUCHER_EXPIRED",
  "VOUCHER_INVALID",
  "VOUCHER_MIN_SUBTOTAL",
  "VOUCHER_NOT_APPLICABLE",
  "VOUCHER_NOT_ELIGIBLE",
  "VOUCHER_USER_LIMIT",
]);

type VoucherErrorState = Exclude<CartQuoteVoucher["state"], "APPLIED" | "NOT_BETTER">;

const QUOTE_ERROR_VOUCHER_STATES = new Set<CartQuoteVoucher["state"]>([
  "INVALID",
  "EXPIRED",
  "EXHAUSTED",
  "USER_LIMIT",
  "NOT_APPLICABLE",
  "NOT_ELIGIBLE",
  "MIN_SUBTOTAL",
]);

export function mapVoucherErrorKey(error: unknown): VoucherErrorKey {
  if (error instanceof ApiStatusError) {
    if (error.status === 429 || error.code === "RATE_LIMITED") {
      return "RATE_LIMITED";
    }
    if (error.code && KNOWN_VOUCHER_ERRORS.has(error.code)) {
      return error.code as VoucherErrorKey;
    }
  }
  return "generic";
}

type VoucherFeedback =
  | { kind: "empty" }
  | { kind: "httpError"; errorKey: VoucherErrorKey }
  | { kind: "stateError"; state: VoucherErrorState; shortfallVnd?: number }
  | { kind: "notBetter"; code: string }
  | {
      kind: "applied";
      variant: "applied" | "combined" | "replacedPromo";
      code: string;
      discountVnd: number;
    };

export function VoucherBox({
  lines,
  isBundle = false,
  quote,
  requestQuote = fetchCartQuote,
  onQuoteApplied,
  onUnauthorized,
  disabled = false,
}: {
  lines: readonly CartLineRequest[];
  isBundle?: boolean;
  quote: CartQuote;
  requestQuote?: CartQuoteAction;
  onQuoteApplied: (
    nextQuote: CartQuote,
    meta: { action: "apply" | "remove"; submittedCode?: string },
  ) => void;
  onUnauthorized?: () => Promise<boolean | void> | void;
  disabled?: boolean;
}) {
  const t = useTranslations("checkout.voucher");
  const cartT = useTranslations("checkout.cart.voucher");
  const storefront = useTranslations("storefront");

  const appliedVoucher = quote.voucher?.state === "APPLIED" ? quote.voucher : undefined;
  const [codeInput, setCodeInput] = useState(appliedVoucher?.code ?? "");
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<VoucherFeedback | null>(null);

  const inputRef = useRef<HTMLInputElement>(null);
  const shouldFocusInputRef = useRef(false);

  const isDisabled = disabled || submitting;
  const quoteVoucherError =
    quote.voucher && QUOTE_ERROR_VOUCHER_STATES.has(quote.voucher.state)
      ? (quote.voucher as CartQuoteVoucher & { state: VoucherErrorState })
      : null;

  const activeFeedback: VoucherFeedback | null =
    feedback ??
    (quoteVoucherError
      ? {
          kind: "stateError",
          state: quoteVoucherError.state,
          shortfallVnd: quoteVoucherError.shortfallVnd,
        }
      : quote.voucher?.state === "NOT_BETTER"
        ? { kind: "notBetter", code: quote.voucher.code }
        : null);

  const hasError =
    activeFeedback?.kind === "empty" ||
    activeFeedback?.kind === "httpError" ||
    activeFeedback?.kind === "stateError";

  useEffect(() => {
    if (!submitting && shouldFocusInputRef.current) {
      shouldFocusInputRef.current = false;
      inputRef.current?.focus();
    }
  }, [submitting]);

  function toPayloadLines(): CartLineRequest[] {
    return lines.map((line) => ({ code: line.code, quantity: line.quantity }));
  }

  async function handleApply(event: FormEvent) {
    event.preventDefault();
    if (isDisabled) return;

    const trimmed = codeInput.trim();
    if (!trimmed) {
      setFeedback({ kind: "empty" });
      inputRef.current?.focus();
      return;
    }

    setSubmitting(true);
    setFeedback(null);
    const hadPromotion = quote.totals.promotionVnd > 0;
    try {
      const nextQuote = await requestQuote({
        lines: toPayloadLines(),
        voucherCode: trimmed,
      });

      const nextVoucher = nextQuote.voucher;
      onQuoteApplied(nextQuote, { action: "apply", submittedCode: trimmed });

      if (!nextVoucher) {
        shouldFocusInputRef.current = true;
        setFeedback({ kind: "httpError", errorKey: "generic" });
        return;
      }

      if (nextVoucher.state === "APPLIED") {
        setCodeInput(nextVoucher.code);
        const variant =
          nextQuote.totals.promotionVnd > 0
            ? "combined"
            : hadPromotion
              ? "replacedPromo"
              : "applied";
        setFeedback({
          kind: "applied",
          variant,
          code: nextVoucher.code,
          discountVnd: nextVoucher.discountVnd,
        });
        return;
      }

      if (nextVoucher.state === "NOT_BETTER") {
        setFeedback({ kind: "notBetter", code: nextVoucher.code || trimmed });
        return;
      }

      shouldFocusInputRef.current = true;
      setFeedback({
        kind: "stateError",
        state: nextVoucher.state,
        shortfallVnd: nextVoucher.shortfallVnd,
      });
    } catch (error) {
      if (error instanceof ApiStatusError && error.status === 401) {
        const sessionStillActive = await onUnauthorized?.();
        if (sessionStillActive) {
          shouldFocusInputRef.current = true;
          setFeedback({ kind: "httpError", errorKey: "generic" });
        }
        return;
      }
      shouldFocusInputRef.current = true;
      setFeedback({ kind: "httpError", errorKey: mapVoucherErrorKey(error) });
    } finally {
      setSubmitting(false);
    }
  }

  async function handleRemove() {
    if (isDisabled) return;
    setSubmitting(true);
    setFeedback(null);
    try {
      const nextQuote = await requestQuote({
        lines: toPayloadLines(),
      });
      setCodeInput("");
      shouldFocusInputRef.current = true;
      onQuoteApplied(nextQuote, { action: "remove" });
    } catch (error) {
      if (error instanceof ApiStatusError && error.status === 401) {
        const sessionStillActive = await onUnauthorized?.();
        if (sessionStillActive) {
          shouldFocusInputRef.current = true;
          setFeedback({ kind: "httpError", errorKey: "generic" });
        }
        return;
      }
      shouldFocusInputRef.current = true;
      setFeedback({ kind: "httpError", errorKey: mapVoucherErrorKey(error) });
    } finally {
      setSubmitting(false);
    }
  }

  function renderHttpErrorText(errorKey: VoucherErrorKey): string {
    if (errorKey === "VOUCHER_MIN_SUBTOTAL") {
      return cartT("VOUCHER_MIN_SUBTOTAL");
    }
    if (errorKey === "VOUCHER_NOT_APPLICABLE" && isBundle && lines.length === 1) {
      return t("errors.VOUCHER_NOT_APPLICABLE_BUNDLE");
    }
    return t(`errors.${errorKey}`);
  }

  function renderStateErrorText(state: VoucherErrorState, shortfallVnd?: number): string {
    if (state === "MIN_SUBTOTAL") {
      return cartT("MIN_SUBTOTAL", {
        shortfall: storefront("price", { amount: shortfallVnd ?? 0 }),
      });
    }
    if (state === "NOT_APPLICABLE" && isBundle && lines.length === 1) {
      return t("errors.VOUCHER_NOT_APPLICABLE_BUNDLE");
    }
    return cartT(state);
  }

  return (
    <section
      aria-labelledby="checkout-voucher-heading"
      className="flex flex-col gap-3 rounded-xl border border-border bg-surface p-5"
    >
      <div className="flex items-center justify-between gap-2">
        <h2
          id="checkout-voucher-heading"
          className="inline-flex items-center gap-2 text-title font-semibold text-text"
        >
          <Tag aria-hidden className="size-4 text-primary-text" />
          {t("sectionTitle")}
        </h2>
        {appliedVoucher && (
          <Button
            type="button"
            variant="outline"
            size="sm"
            disabled={isDisabled}
            onClick={() => void handleRemove()}
            className={`h-auto min-h-8 px-2.5 py-1 text-caption text-text-secondary hover:text-text ${coarseTextHitArea}`}
          >
            <X aria-hidden className="size-3.5" />
            {t("remove")}
          </Button>
        )}
      </div>

      <form onSubmit={(event) => void handleApply(event)} className="flex flex-wrap items-end gap-2">
        <div className="flex min-w-0 flex-1 basis-52 flex-col gap-1.5">
          <label htmlFor="voucher-code-input" className="text-caption font-medium text-text-secondary">
            {t("label")}
          </label>
          <Input
            ref={inputRef}
            id="voucher-code-input"
            name="voucherCode"
            type="text"
            size="lg"
            value={codeInput}
            disabled={isDisabled}
            autoComplete="off"
            autoCapitalize="none"
            autoCorrect="off"
            spellCheck={false}
            enterKeyHint="done"
            placeholder={t("placeholder")}
            aria-invalid={hasError || undefined}
            aria-describedby={hasError ? "voucher-error-msg" : undefined}
            className={touchFieldText}
            onChange={(event) => {
              setCodeInput(event.target.value);
              if (
                feedback?.kind === "empty" ||
                feedback?.kind === "httpError" ||
                feedback?.kind === "stateError"
              ) {
                setFeedback(null);
              }
            }}
          />
        </div>
        <Button
          type="submit"
          variant="secondary"
          size="lg"
          loading={submitting}
          disabled={disabled}
          className="shrink-0"
        >
          {t("apply")}
        </Button>
      </form>

      {activeFeedback?.kind === "empty" && (
        <p
          id="voucher-error-msg"
          role="alert"
          className="motion-safe:animate-content-in flex items-start gap-2 text-caption font-medium text-danger"
        >
          <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>{t("emptyInput")}</span>
        </p>
      )}

      {activeFeedback?.kind === "httpError" && (
        <p
          id="voucher-error-msg"
          role="alert"
          className="motion-safe:animate-content-in flex items-start gap-2 text-caption font-medium text-danger"
        >
          <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>{renderHttpErrorText(activeFeedback.errorKey)}</span>
        </p>
      )}

      {activeFeedback?.kind === "stateError" && (
        <p
          id="voucher-error-msg"
          role="alert"
          className="motion-safe:animate-content-in flex items-start gap-2 text-caption font-medium text-danger tabular-nums"
        >
          <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>{renderStateErrorText(activeFeedback.state, activeFeedback.shortfallVnd)}</span>
        </p>
      )}

      {activeFeedback?.kind === "notBetter" && (
        <p
          role="status"
          className="motion-safe:animate-content-in flex items-start gap-2 rounded-lg border border-info/30 bg-info-bg px-3 py-2 text-caption text-text-secondary"
        >
          <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-info" />
          <span>{cartT("NOT_BETTER", { code: activeFeedback.code })}</span>
        </p>
      )}

      {activeFeedback?.kind === "applied" && (
        <p
          role="status"
          className="motion-safe:animate-content-in flex items-start gap-2 rounded-lg border border-border-primary bg-primary-50 px-3 py-2 text-caption font-medium text-primary-text tabular-nums"
        >
          <Check aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>
            {activeFeedback.variant === "combined"
              ? t("appliedCombined", {
                  code: activeFeedback.code,
                  discount: storefront("price", { amount: activeFeedback.discountVnd }),
                })
              : activeFeedback.variant === "replacedPromo"
                ? t("appliedReplacedPromo", {
                    code: activeFeedback.code,
                    discount: storefront("price", { amount: activeFeedback.discountVnd }),
                  })
                : t("applied", {
                    code: activeFeedback.code,
                    discount: storefront("price", { amount: activeFeedback.discountVnd }),
                  })}
          </span>
        </p>
      )}

      {!activeFeedback && appliedVoucher && (
        <p
          role="status"
          className="motion-safe:animate-content-in flex items-start gap-2 rounded-lg border border-border-primary bg-primary-50 px-3 py-2 text-caption font-medium text-primary-text tabular-nums"
        >
          <Check aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>
            {quote.totals.promotionVnd > 0
              ? t("appliedCombined", {
                  code: appliedVoucher.code,
                  discount: storefront("price", { amount: appliedVoucher.discountVnd }),
                })
              : t("applied", {
                  code: appliedVoucher.code,
                  discount: storefront("price", { amount: appliedVoucher.discountVnd }),
                })}
          </span>
        </p>
      )}
    </section>
  );
}
