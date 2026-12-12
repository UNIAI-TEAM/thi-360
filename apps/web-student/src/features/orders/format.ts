import type { StatusTone } from "@thi360/ui";
import { OrderConflictError, ProductGoneError, ProductUnavailableError } from "@/features/checkout/api";
import { readSupportContact } from "@/features/storefront/support";
import { ApiStatusError } from "@/lib/api/client";
import type { OrderDetail, OrderPaymentView, OrderSummary } from "./api";

/**
 * Only reset an Idempotency-Key on deterministic client rejections (409/410/422/etc.); keep the same key across
 * network, timeout (408), rate-limit (429), and 5xx failures so retries replay safely (TM §8.3, AC-11).
 */
export function shouldResetIdempotencyKey(error: unknown): boolean {
  return (
    error instanceof ProductGoneError ||
    error instanceof ProductUnavailableError ||
    error instanceof OrderConflictError ||
    (error instanceof ApiStatusError &&
      error.status >= 400 &&
      error.status < 500 &&
      error.status !== 408 &&
      error.status !== 429)
  );
}

export const ORDER_STATE_TONE: Record<OrderSummary["state"], StatusTone> = {
  PENDING_PAYMENT: "warning",
  PAID: "warning",
  FULFILLED: "success",
  EXPIRED: "neutral",
  REPLACED: "neutral",
  CANCELLED: "neutral",
  REFUNDED: "info",
};

export const PAYMENT_STATE_TONE: Record<OrderPaymentView["state"], StatusTone> = {
  CREATED: "neutral",
  SUCCEEDED: "success",
  FAILED: "danger",
  UNKNOWN: "warning",
};

/**
 * Returns true if any payment attempt on the order is not definitively FAILED
 * (e.g. still CREATED/UNKNOWN or already SUCCEEDED).
 * When a signed VNPAY return confirms a specific CREATED attempt has FAILED before IPN arrives,
 * only that matching attempt is treated as settled-failed; any other unsettled attempt still blocks retry.
 */
export function hasUnsettledPayment(
  order: Pick<OrderDetail, "payments">,
  verifiedFailedTxnRef?: string,
): boolean {
  return order.payments.some((payment) => {
    if (payment.state === "FAILED") {
      return false;
    }
    if (
      payment.state === "CREATED" &&
      verifiedFailedTxnRef &&
      payment.txnRef === verifiedFailedTxnRef
    ) {
      return false;
    }
    return true;
  });
}

/**
 * Shared predicate for allowing a learner to start/retry payment on a pending order:
 * only allowed when the order is PENDING_PAYMENT and NO payment attempt is still unsettled.
 */
export function canRetryOrderPayment(
  order: Pick<OrderDetail, "state" | "payments">,
  verifiedFailedTxnRef?: string,
): boolean {
  return order.state === "PENDING_PAYMENT" && !hasUnsettledPayment(order, verifiedFailedTxnRef);
}

export type OrderErrorKey =
  | "ORDER_EXPIRED"
  | "ORDER_NOT_FOUND"
  | "ORDER_NOT_PENDING"
  | "PAYMENT_ATTEMPTS_EXCEEDED"
  | "PRODUCT_DISCONTINUED"
  | "PRODUCT_NOT_FOUND"
  | "PRODUCT_UNAVAILABLE"
  | "RATE_LIMITED"
  | "generic";

export function mapOrderActionError(error: unknown): OrderErrorKey {
  if (error instanceof ProductUnavailableError) {
    return "PRODUCT_UNAVAILABLE";
  }
  if (error instanceof ProductGoneError) {
    return "PRODUCT_DISCONTINUED";
  }
  if (error instanceof ApiStatusError) {
    if (error.status === 429 || error.code === "RATE_LIMITED") return "RATE_LIMITED";
    if (error.status === 410 || error.code === "PRODUCT_DISCONTINUED") return "PRODUCT_DISCONTINUED";
    if (error.status === 409 && error.code === "PRODUCT_UNAVAILABLE") return "PRODUCT_UNAVAILABLE";
    if (error.status === 404 && error.code === "PRODUCT_NOT_FOUND") return "PRODUCT_NOT_FOUND";
    if (error.status === 404 || error.code === "ORDER_NOT_FOUND") return "ORDER_NOT_FOUND";
    if (
      error.code === "ORDER_EXPIRED" ||
      error.code === "ORDER_NOT_PENDING" ||
      error.code === "PAYMENT_ATTEMPTS_EXCEEDED"
    ) {
      return error.code;
    }
  }
  return "generic";
}

export function orderErrorTranslationKey(key: OrderErrorKey): `errors.${OrderErrorKey}` {
  return `errors.${key}`;
}

function extractFirstLineName(productName: string, lineCount: number): string {
  const suffix = ` +${lineCount - 1}`;
  return productName.endsWith(suffix)
    ? productName.slice(0, -suffix.length).trimEnd()
    : productName;
}

export function orderDisplayTitle(
  order: {
    productName: string;
    lineCount?: number;
    lines?: ReadonlyArray<{ productName: string }>;
  },
  t: (key: "lines.multiProductTitle", values: { first: string; others: number }) => string,
): string {
  const lineCount = order.lines ? order.lines.length : (order.lineCount ?? 1);
  if (lineCount > 1) {
    const first =
      order.lines?.[0]?.productName ?? extractFirstLineName(order.productName, lineCount);
    return t("lines.multiProductTitle", { first, others: lineCount - 1 });
  }
  return order.productName;
}

export type HistoryActorKey = "LEARNER" | "SYSTEM" | "VNPAY_IPN" | "ADMIN" | "unknown";

const KNOWN_HISTORY_ACTORS = new Set<string>(["LEARNER", "SYSTEM", "VNPAY_IPN", "ADMIN"]);

export function mapHistoryActorKey(actor: string): HistoryActorKey {
  const normalized = actor.trim().toUpperCase();
  return KNOWN_HISTORY_ACTORS.has(normalized) ? (normalized as HistoryActorKey) : "unknown";
}

export type HistoryReasonKey =
  | "ORDER_CREATED"
  | "FREE_ORDER_PAID"
  | "PAYMENT_ATTEMPT_CREATED"
  | "REUSE_PENDING_PAYMENT"
  | "REPLACED_BY"
  | "CANCELLED_BY_USER"
  | "PAYMENT_SUCCEEDED"
  | "FULFILLED"
  | "EXCESS_AFTER_COUNTED"
  | "AUTO_EXCESS_AFTER_COUNTED"
  | "LATE_SUCCESS_PENDING_REVIEW"
  | "DOUBLE_CHARGE_REVIEW"
  | "DOUBLE_CHARGE_REPLACED_ORDER"
  | "LATE_PAYMENT_RECLAIMED"
  | "LATE_PAYMENT_REPLACED_RECLAIMED"
  | "LATE_PAYMENT_REPLACED_DOUBLE_CHARGE"
  | "EXPIRED"
  | "REFUNDED"
  | "unknown";

const KNOWN_HISTORY_REASONS = new Set<string>([
  "ORDER_CREATED",
  "FREE_ORDER_PAID",
  "PAYMENT_ATTEMPT_CREATED",
  "REUSE_PENDING_PAYMENT",
  "REPLACED_BY",
  "CANCELLED_BY_USER",
  "PAYMENT_SUCCEEDED",
  "FULFILLED",
  "EXCESS_AFTER_COUNTED",
  "AUTO_EXCESS_AFTER_COUNTED",
  "LATE_SUCCESS_PENDING_REVIEW",
  "DOUBLE_CHARGE_REVIEW",
  "DOUBLE_CHARGE_REPLACED_ORDER",
  "LATE_PAYMENT_RECLAIMED",
  "LATE_PAYMENT_REPLACED_RECLAIMED",
  "LATE_PAYMENT_REPLACED_DOUBLE_CHARGE",
  "EXPIRED",
  "REFUNDED",
]);

export function parseHistoryReason(rawReason: string): { key: HistoryReasonKey; ref: string } {
  const trimmed = rawReason.trim();
  const colonIdx = trimmed.indexOf(":");
  const prefix = (colonIdx >= 0 ? trimmed.slice(0, colonIdx) : trimmed).trim().toUpperCase();
  const ref = colonIdx >= 0 ? trimmed.slice(colonIdx + 1).trim() : "";
  if (KNOWN_HISTORY_REASONS.has(prefix)) {
    return { key: prefix as HistoryReasonKey, ref };
  }
  return { key: "unknown", ref };
}

export type VnpayReasonKey =
  | "07"
  | "09"
  | "10"
  | "11"
  | "12"
  | "13"
  | "24"
  | "51"
  | "65"
  | "75"
  | "79"
  | "99"
  | "generic";

const KNOWN_VNPAY_CODES = new Set<string>(["07", "09", "10", "11", "12", "13", "24", "51", "65", "75", "79", "99"]);

export function mapVnpayResponseCode(responseCode: string | null | undefined): VnpayReasonKey {
  const code = responseCode?.trim() ?? "";
  return KNOWN_VNPAY_CODES.has(code) ? (code as VnpayReasonKey) : "generic";
}

export function formatOrderSupportSummary(): string {
  const contact = readSupportContact();
  const channels = [contact.phone, contact.email].filter(Boolean).join(" · ");
  if (!channels) return contact.hours;
  return contact.hours ? `${channels} (${contact.hours})` : channels;
}

export interface BenefitsSnapshot {
  aiExplanation: boolean;
  strengthWeakness: boolean;
  note?: string;
}

export function readBenefitsSnapshot(raw: unknown): BenefitsSnapshot {
  const record = typeof raw === "object" && raw !== null ? (raw as Record<string, unknown>) : {};
  return {
    aiExplanation: record.aiExplanation === true,
    strengthWeakness: record.strengthWeakness === true,
    note: typeof record.note === "string" && record.note.trim().length > 0 ? record.note.trim() : undefined,
  };
}

/**
 * Restore focus after ConfirmDialog finishes its exit animation and unmounts from the DOM
 * so Radix FocusScope does not trap or revert focus during the 200ms dialog-out transition.
 */
export function focusAfterDialogUnmount(getTarget: () => HTMLElement | null): () => void {
  if (typeof document === "undefined" || typeof window === "undefined") {
    return () => {};
  }

  let focusTimer: number | undefined;
  let cancelled = false;

  const scheduleFocus = () => {
    if (cancelled) return;
    focusTimer = window.setTimeout(() => {
      if (!cancelled) {
        getTarget()?.focus();
      }
    }, 0);
  };

  if (!document.querySelector('[role="dialog"]') || typeof MutationObserver === "undefined") {
    scheduleFocus();
    return () => {
      cancelled = true;
      if (focusTimer !== undefined) window.clearTimeout(focusTimer);
    };
  }

  let fallbackTimer: number | undefined;
  const observer = new MutationObserver(() => {
    if (!document.querySelector('[role="dialog"]')) {
      observer.disconnect();
      if (fallbackTimer !== undefined) {
        window.clearTimeout(fallbackTimer);
        fallbackTimer = undefined;
      }
      scheduleFocus();
    }
  });
  observer.observe(document.body, { childList: true, subtree: true });
  fallbackTimer = window.setTimeout(() => {
    observer.disconnect();
    scheduleFocus();
  }, 400);

  return () => {
    cancelled = true;
    observer.disconnect();
    if (focusTimer !== undefined) window.clearTimeout(focusTimer);
    if (fallbackTimer !== undefined) window.clearTimeout(fallbackTimer);
  };
}
