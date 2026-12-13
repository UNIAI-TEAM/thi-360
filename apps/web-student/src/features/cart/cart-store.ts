import { randomUuid } from "@thi360/ui";
import { z } from "zod";
import { safeStorageGet, safeStorageSet } from "@/features/attempt-draft/session-storage";

export const CART_STORAGE_PREFIX = "thi360:cart:";
export const CART_MAX_LINES = 20;
export const CART_MIN_QUANTITY = 1;
export const CART_MAX_QUANTITY = 10;

export const cartLineSchema = z.object({
  code: z.string().trim().min(1),
  quantity: z.number().int().min(CART_MIN_QUANTITY).max(CART_MAX_QUANTITY),
  generation: z.string().min(1),
});

export const checkoutSessionLineSchema = z.object({
  code: z.string().trim().min(1),
  generation: z.string(),
  quantity: z.number().int().min(CART_MIN_QUANTITY).max(CART_MAX_QUANTITY),
});

export const checkoutSessionSchema = z.object({
  orderCode: z.string().trim().min(1),
  accountId: z.string().min(1),
  source: z.enum(["CART", "BUY_NOW"]),
  lines: z.array(checkoutSessionLineSchema).max(CART_MAX_LINES),
});

export const cartStateSchema = z.object({
  v: z.literal(1),
  accountId: z.string().min(1),
  lines: z
    .array(cartLineSchema)
    .max(CART_MAX_LINES)
    .refine(
      (lines) => {
        const seen = new Set<string>();
        for (const line of lines) {
          const normalized = line.code.toLowerCase();
          if (seen.has(normalized)) return false;
          seen.add(normalized);
        }
        return true;
      },
      { message: "Duplicate product code in cart" },
    ),
  settled: z.array(z.string().min(1)),
  checkoutSessions: z.array(checkoutSessionSchema).default([]),
});

export type CartLine = z.infer<typeof cartLineSchema>;
export type CheckoutSessionLine = z.infer<typeof checkoutSessionLineSchema>;
export type CheckoutSession = z.infer<typeof checkoutSessionSchema>;
export type CartState = z.infer<typeof cartStateSchema>;

export type AddCartItemResult =
  | { kind: "added"; code: string; quantity: number }
  | { kind: "incremented"; code: string; quantity: number; capped?: boolean }
  | { kind: "maxQuantity"; code: string; quantity: number }
  | { kind: "maxLines" };

export interface AddLineOptions {
  quantity?: number;
  generateId?: () => string;
}

export type AddLineArg = (() => string) | AddLineOptions;

function resolveAddLineOptions(arg?: AddLineArg): { quantity: number; generateId: () => string } {
  if (typeof arg === "function") {
    return { quantity: 1, generateId: arg };
  }
  const rawQty = arg?.quantity ?? 1;
  const normalized = Number.isFinite(rawQty) ? Math.trunc(rawQty) : 1;
  const quantity = Math.min(CART_MAX_QUANTITY, Math.max(CART_MIN_QUANTITY, normalized));
  return { quantity, generateId: arg?.generateId ?? randomUuid };
}

export function cartStorageKey(accountId: string): string {
  return `${CART_STORAGE_PREFIX}${accountId}`;
}

export function emptyCart(accountId: string): CartState {
  return { v: 1, accountId, lines: [], settled: [], checkoutSessions: [] };
}

const EMPTY_GUEST_CART: CartState = {
  v: 1,
  accountId: "",
  lines: [],
  settled: [],
  checkoutSessions: [],
};
const serverCartCache = new Map<string, CartState>();
const snapshotCache = new Map<string, { raw: string | null; state: CartState }>();
const listenersByAccount = new Map<string, Set<() => void>>();

export function getServerCartSnapshot(accountId: string | null): CartState {
  if (!accountId) return EMPTY_GUEST_CART;
  let cached = serverCartCache.get(accountId);
  if (!cached) {
    cached = emptyCart(accountId);
    serverCartCache.set(accountId, cached);
  }
  return cached;
}

function normalizeCode(code: string): string {
  return code.trim().toLowerCase();
}

export function readCart(accountId: string): CartState {
  if (!accountId) return EMPTY_GUEST_CART;
  const key = cartStorageKey(accountId);
  const raw = safeStorageGet("local", key);
  if (raw === null) {
    return emptyCart(accountId);
  }

  try {
    const parsedJson: unknown = JSON.parse(raw);
    const parsed = cartStateSchema.safeParse(parsedJson);
    if (parsed.success && parsed.data.accountId === accountId) {
      return parsed.data;
    }
  } catch {
    // Fall through to overwrite corrupt storage below.
  }

  const repaired = emptyCart(accountId);
  const serialized = JSON.stringify(repaired);
  safeStorageSet("local", key, serialized);
  snapshotCache.set(accountId, { raw: serialized, state: repaired });
  return repaired;
}

export function writeCart(state: CartState): void {
  if (!state.accountId) return;
  const key = cartStorageKey(state.accountId);
  const serialized = JSON.stringify(state);
  safeStorageSet("local", key, serialized);
  snapshotCache.set(state.accountId, { raw: serialized, state });
}

export function getCartSnapshot(accountId: string | null): CartState {
  if (!accountId) return EMPTY_GUEST_CART;
  const key = cartStorageKey(accountId);
  const raw = safeStorageGet("local", key);
  const cached = snapshotCache.get(accountId);
  if (cached && cached.raw === raw) {
    return cached.state;
  }
  const state = readCart(accountId);
  const finalRaw = raw === null ? null : safeStorageGet("local", key);
  snapshotCache.set(accountId, { raw: finalRaw, state });
  return state;
}

export function notifyCartListeners(accountId: string): void {
  const listeners = listenersByAccount.get(accountId);
  if (!listeners) return;
  for (const listener of listeners) {
    listener();
  }
}

export function subscribeCart(accountId: string | null, listener: () => void): () => void {
  if (!accountId) return () => {};

  let set = listenersByAccount.get(accountId);
  if (!set) {
    set = new Set();
    listenersByAccount.set(accountId, set);
  }
  set.add(listener);

  const key = cartStorageKey(accountId);
  const onStorage = (event: StorageEvent) => {
    if (event.storageArea && typeof window !== "undefined" && event.storageArea !== window.localStorage) {
      return;
    }
    if (event.key === null || event.key === key) {
      snapshotCache.delete(accountId);
      listener();
    }
  };

  if (typeof window !== "undefined") {
    window.addEventListener("storage", onStorage);
  }

  return () => {
    const activeSet = listenersByAccount.get(accountId);
    if (activeSet) {
      activeSet.delete(listener);
      if (activeSet.size === 0) {
        listenersByAccount.delete(accountId);
      }
    }
    if (typeof window !== "undefined") {
      window.removeEventListener("storage", onStorage);
    }
  };
}

export function addLineToCart(
  state: CartState,
  code: string,
  generateIdOrOptions: AddLineArg = randomUuid,
): { state: CartState; result: AddCartItemResult } {
  const { quantity: delta, generateId } = resolveAddLineOptions(generateIdOrOptions);
  const trimmed = code.trim();
  const targetKey = normalizeCode(trimmed);
  const existingIndex = state.lines.findIndex((line) => normalizeCode(line.code) === targetKey);

  if (existingIndex >= 0) {
    const existing = state.lines[existingIndex]!;
    if (existing.quantity >= CART_MAX_QUANTITY) {
      return {
        state,
        result: { kind: "maxQuantity", code: existing.code, quantity: existing.quantity },
      };
    }
    const sum = existing.quantity + delta;
    const nextQuantity = Math.min(CART_MAX_QUANTITY, sum);
    const capped = sum > CART_MAX_QUANTITY;
    const nextLines = state.lines.map((line, index) =>
      index === existingIndex ? { ...line, quantity: nextQuantity } : line,
    );
    return {
      state: { ...state, lines: nextLines },
      result: {
        kind: "incremented",
        code: existing.code,
        quantity: nextQuantity,
        ...(capped ? { capped: true } : {}),
      },
    };
  }

  if (state.lines.length >= CART_MAX_LINES) {
    return { state, result: { kind: "maxLines" } };
  }

  const nextLine: CartLine = {
    code: trimmed,
    quantity: delta,
    generation: generateId(),
  };
  return {
    state: { ...state, lines: [...state.lines, nextLine] },
    result: { kind: "added", code: nextLine.code, quantity: delta },
  };
}

export function setLineQuantityInCart(state: CartState, code: string, rawQuantity: number): CartState {
  const targetKey = normalizeCode(code);
  const existingIndex = state.lines.findIndex((line) => normalizeCode(line.code) === targetKey);
  if (existingIndex < 0) return state;

  const existing = state.lines[existingIndex]!;
  const normalized = Number.isFinite(rawQuantity) ? Math.trunc(rawQuantity) : existing.quantity;
  const clamped = Math.min(CART_MAX_QUANTITY, Math.max(CART_MIN_QUANTITY, normalized));
  if (clamped === existing.quantity) return state;

  const nextLines = state.lines.map((line, index) =>
    index === existingIndex ? { ...line, quantity: clamped } : line,
  );
  return { ...state, lines: nextLines };
}

export function removeLineFromCart(state: CartState, code: string): CartState {
  const targetKey = normalizeCode(code);
  const nextLines = state.lines.filter((line) => normalizeCode(line.code) !== targetKey);
  if (nextLines.length === state.lines.length) return state;
  return { ...state, lines: nextLines };
}
