import { mutateCart } from "@/features/cart/cart-lock";
import {
  type CartLine,
  type CheckoutSession,
  type CheckoutSessionLine,
  checkoutSessionSchema,
} from "@/features/cart/cart-store";
import type { OrderSummary } from "@/features/orders/api";

const MAX_STORED_SESSIONS = 50;

export type { CheckoutSession, CheckoutSessionLine };

export type CheckoutSource =
  | { kind: "CART"; lines: readonly CartLine[] }
  | { kind: "BUY_NOW"; code: string; quantity: number };

export type SettleCheckoutResult =
  | { status: "not_paid" }
  | { status: "already_settled" }
  | { status: "no_session" }
  | { status: "wrong_account" }
  | { status: "not_cart" }
  | { status: "settled"; deductedUnits: number };

function normalizeCode(code: string): string {
  return code.trim().toLowerCase();
}

export async function recordCheckoutSession(session: CheckoutSession): Promise<void> {
  const parsed = checkoutSessionSchema.safeParse(session);
  if (!parsed.success) return;

  const valid = parsed.data;
  await mutateCart(valid.accountId, (current) => {
    const settledSet = new Set(current.settled);
    const filtered = current.checkoutSessions.filter(
      (item) => item.orderCode !== valid.orderCode && !settledSet.has(item.orderCode),
    );
    return {
      ...current,
      checkoutSessions: [...filtered, valid].slice(-MAX_STORED_SESSIONS),
    };
  });
}

export async function settleCheckout(
  accountId: string,
  orderCode: string,
  orderState: OrderSummary["state"],
): Promise<SettleCheckoutResult> {
  const trimmedOrderCode = orderCode.trim();
  if (!accountId || !trimmedOrderCode) {
    return { status: "no_session" };
  }
  if (orderState !== "PAID" && orderState !== "FULFILLED") {
    return { status: "not_paid" };
  }

  const { result } = await mutateCart<SettleCheckoutResult>(accountId, (current) => {
    if (current.settled.includes(trimmedOrderCode)) {
      return { state: current, result: { status: "already_settled" } };
    }

    const session = current.checkoutSessions.find((item) => item.orderCode === trimmedOrderCode);
    if (!session) {
      return { state: current, result: { status: "no_session" } };
    }
    if (session.accountId !== accountId) {
      return { state: current, result: { status: "wrong_account" } };
    }

    const remainingSessions = current.checkoutSessions.filter(
      (item) => item.orderCode !== trimmedOrderCode,
    );

    if (session.source !== "CART") {
      return {
        state: {
          ...current,
          checkoutSessions: remainingSessions,
        },
        result: { status: "not_cart" },
      };
    }

    const orderedByKey = new Map<string, { generation: string; quantity: number }>();
    for (const line of session.lines) {
      orderedByKey.set(normalizeCode(line.code), {
        generation: line.generation,
        quantity: line.quantity,
      });
    }

    let deductedUnits = 0;
    const nextLines: CartLine[] = [];
    for (const line of current.lines) {
      const ordered = orderedByKey.get(normalizeCode(line.code));
      if (ordered && ordered.generation === line.generation) {
        const nextQuantity = Math.max(0, line.quantity - ordered.quantity);
        deductedUnits += line.quantity - nextQuantity;
        if (nextQuantity > 0) {
          nextLines.push({ ...line, quantity: nextQuantity });
        }
      } else {
        nextLines.push(line);
      }
    }

    return {
      state: {
        ...current,
        lines: nextLines,
        settled: [...current.settled, trimmedOrderCode],
        checkoutSessions: remainingSessions,
      },
      result: { status: "settled", deductedUnits },
    };
  });

  return result;
}
