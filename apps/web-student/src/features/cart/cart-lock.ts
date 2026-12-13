import {
  type AddCartItemResult,
  type AddLineArg,
  addLineToCart,
  type CartState,
  notifyCartListeners,
  readCart,
  removeLineFromCart,
  setLineQuantityInCart,
  writeCart,
} from "./cart-store";

export const CART_LOCK_PREFIX = "thi360-cart:";

export function cartLockName(accountId: string): string {
  return `${CART_LOCK_PREFIX}${accountId}`;
}

export interface CartMutationResult<TResult> {
  state: CartState;
  result: TResult;
}

export type CartUpdater<TResult> = (
  current: CartState,
) => CartMutationResult<TResult> | CartState;

function isCartMutationResult<TResult>(
  value: CartMutationResult<TResult> | CartState,
): value is CartMutationResult<TResult> {
  return "state" in value && !("v" in value);
}

export async function withCartLock<T>(accountId: string, task: () => Promise<T> | T): Promise<T> {
  const locks = typeof navigator !== "undefined" ? navigator.locks : undefined;
  if (locks && typeof locks.request === "function") {
    return locks.request(cartLockName(accountId), async () => await task());
  }
  return await task();
}

export async function mutateCart<TResult = void>(
  accountId: string,
  updater: CartUpdater<TResult>,
): Promise<CartMutationResult<TResult>> {
  return withCartLock(accountId, () => {
    const current = readCart(accountId);
    const output = updater(current);
    const nextState = isCartMutationResult(output) ? output.state : output;
    const result = (isCartMutationResult(output) ? output.result : undefined) as TResult;
    if (nextState !== current) {
      writeCart(nextState);
      notifyCartListeners(accountId);
    }
    return { state: nextState, result };
  });
}

export async function addToCart(
  accountId: string,
  code: string,
  generateIdOrOptions?: AddLineArg,
): Promise<CartMutationResult<AddCartItemResult>> {
  return mutateCart(accountId, (current) => addLineToCart(current, code, generateIdOrOptions));
}

export async function updateCartQuantity(
  accountId: string,
  code: string,
  quantity: number,
): Promise<CartState> {
  const { state } = await mutateCart(accountId, (current) => setLineQuantityInCart(current, code, quantity));
  return state;
}

export async function removeFromCart(accountId: string, code: string): Promise<CartState> {
  const { state } = await mutateCart(accountId, (current) => removeLineFromCart(current, code));
  return state;
}
