"use client";

import { useCallback, useSyncExternalStore } from "react";
import type { OptionalSessionLoader } from "@/features/session/api";
import { useOptionalSession } from "@/features/session/use-optional-session";
import { addToCart, removeFromCart, updateCartQuantity } from "./cart-lock";
import {
  type AddCartItemResult,
  type CartLine,
  type CartState,
  emptyCart,
  getCartSnapshot,
  getServerCartSnapshot,
  subscribeCart,
} from "./cart-store";

export interface UseCartResult {
  accountId: string | null;
  cart: CartState;
  lines: CartLine[];
  lineCount: number;
  totalUnits: number;
  addItem: (code: string, quantity?: number) => Promise<AddCartItemResult | null>;
  updateQuantity: (code: string, quantity: number) => Promise<CartState>;
  removeItem: (code: string) => Promise<CartState>;
}

export function useCartForAccount(accountId: string | null): UseCartResult {
  const subscribe = useCallback(
    (onStoreChange: () => void) => subscribeCart(accountId, onStoreChange),
    [accountId],
  );
  const getSnapshot = useCallback(() => getCartSnapshot(accountId), [accountId]);
  const getServerSnapshot = useCallback(() => getServerCartSnapshot(accountId), [accountId]);

  const cart = useSyncExternalStore(subscribe, getSnapshot, getServerSnapshot);

  const addItem = useCallback(
    async (code: string, quantity = 1): Promise<AddCartItemResult | null> => {
      if (!accountId) return null;
      const { result } = await addToCart(accountId, code, { quantity });
      return result;
    },
    [accountId],
  );

  const updateQuantity = useCallback(
    async (code: string, quantity: number): Promise<CartState> => {
      if (!accountId) return emptyCart("");
      return updateCartQuantity(accountId, code, quantity);
    },
    [accountId],
  );

  const removeItem = useCallback(
    async (code: string): Promise<CartState> => {
      if (!accountId) return emptyCart("");
      return removeFromCart(accountId, code);
    },
    [accountId],
  );

  const totalUnits = cart.lines.reduce((sum, line) => sum + line.quantity, 0);

  return {
    accountId,
    cart,
    lines: cart.lines,
    lineCount: cart.lines.length,
    totalUnits,
    addItem,
    updateQuantity,
    removeItem,
  };
}

export function useCart(loadCurrentSession?: OptionalSessionLoader) {
  const session = useOptionalSession(loadCurrentSession);
  const accountId = session.data?.access === "EXAM" ? session.data.id : null;
  const isGuest = !session.isLoading && !session.isError && session.data === null;
  const isAdmin = Boolean(session.data && session.data.access !== "EXAM");
  const cartState = useCartForAccount(accountId);
  return {
    ...cartState,
    isSessionLoading: session.isLoading,
    isGuest,
    isAdmin,
  };
}
