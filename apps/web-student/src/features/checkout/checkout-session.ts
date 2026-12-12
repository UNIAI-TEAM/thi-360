import { z } from "zod";
import { safeStorageGet, safeStorageSet } from "@/features/attempt-draft/session-storage";
import { mutateCart, withCartLock } from "@/features/cart/cart-lock";
import {
  CART_MAX_LINES,
  CART_MAX_QUANTITY,
  CART_MIN_QUANTITY,
  type CartLine,
  readCart,
} from "@/features/cart/cart-store";
import type { OrderSummary } from "@/features/orders/api";

export const CHECKOUT_SESSIONS_STORAGE_PREFIX = "thi360:checkout-sessions:";
const MAX_STORED_SESSIONS = 50;

export type CheckoutSource =
  | { kind: "CART"; lines: readonly CartLine[] }
  | { kind: "BUY_NOW"; code: string; quantity: number };

const checkoutSessionLineSchema = z.object({
  code: z.string().trim().min(1),
  generation: z.string(),
  quantity: z.number().int().min(CART_MIN_QUANTITY).max(CART_MAX_QUANTITY),
});

const checkoutSessionSchema = z.object({
  orderCode: z.string().trim().min(1),
  accountId: z.string().min(1),
  source: z.enum(["CART", "BUY_NOW"]),
  lines: z.array(checkoutSessionLineSchema).max(CART_MAX_LINES),
});

const checkoutSessionStoreSchema = z.object({
  v: z.literal(1),
  accountId: z.string().min(1),
  sessions: z.array(checkoutSessionSchema),
});

export type CheckoutSessionLine = z.infer<typeof checkoutSessionLineSchema>;
export type CheckoutSession = z.infer<typeof checkoutSessionSchema>;

type CheckoutSessionStore = z.infer<typeof checkoutSessionStoreSchema>;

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

export function checkoutSessionsStorageKey(accountId: string): string {
  return `${CHECKOUT_SESSIONS_STORAGE_PREFIX}${accountId}`;
}

function emptySessionStore(accountId: string): CheckoutSessionStore {
  return { v: 1, accountId, sessions: [] };
}

function readCheckoutSessionStore(accountId: string): CheckoutSessionStore {
  if (!accountId) return emptySessionStore("");
  const key = checkoutSessionsStorageKey(accountId);
  const raw = safeStorageGet("local", key);
  if (raw === null) {
    return emptySessionStore(accountId);
  }
  try {
    const parsedJson: unknown = JSON.parse(raw);
    const parsed = checkoutSessionStoreSchema.safeParse(parsedJson);
    if (parsed.success && parsed.data.accountId === accountId) {
      return parsed.data;
    }
  } catch {
    // Fall through to repair corrupt session storage.
  }
  const repaired = emptySessionStore(accountId);
  safeStorageSet("local", key, JSON.stringify(repaired));
  return repaired;
}

function writeCheckoutSessionStore(store: CheckoutSessionStore): void {
  if (!store.accountId) return;
  safeStorageSet("local", checkoutSessionsStorageKey(store.accountId), JSON.stringify(store));
}

export async function recordCheckoutSession(session: CheckoutSession): Promise<void> {
  const parsed = checkoutSessionSchema.safeParse(session);
  if (!parsed.success) return;

  const valid = parsed.data;
  await withCartLock(valid.accountId, () => {
    const cart = readCart(valid.accountId);
    const settledSet = new Set(cart.settled);
    const current = readCheckoutSessionStore(valid.accountId);
    const filtered = current.sessions.filter(
      (item) => item.orderCode !== valid.orderCode && !settledSet.has(item.orderCode),
    );
    const nextSessions = [...filtered, valid].slice(-MAX_STORED_SESSIONS);
    writeCheckoutSessionStore({
      v: 1,
      accountId: valid.accountId,
      sessions: nextSessions,
    });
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

    const store = readCheckoutSessionStore(accountId);
    const session = store.sessions.find((item) => item.orderCode === trimmedOrderCode);
    if (!session) {
      return { state: current, result: { status: "no_session" } };
    }
    if (session.accountId !== accountId) {
      return { state: current, result: { status: "wrong_account" } };
    }

    const remainingSessions = store.sessions.filter((item) => item.orderCode !== trimmedOrderCode);

    if (session.source !== "CART") {
      writeCheckoutSessionStore({ v: 1, accountId, sessions: remainingSessions });
      return { state: current, result: { status: "not_cart" } };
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

    // Remove the session inside the same Web Lock right before mutateCart writes lines + settled atomically.
    writeCheckoutSessionStore({ v: 1, accountId, sessions: remainingSessions });

    return {
      state: {
        ...current,
        lines: nextLines,
        settled: [...current.settled, trimmedOrderCode],
      },
      result: { status: "settled", deductedUnits },
    };
  });

  return result;
}
