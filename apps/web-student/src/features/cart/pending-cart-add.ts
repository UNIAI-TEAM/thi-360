import { randomUuid } from "@thi360/ui";
import { validateCallbackUrl } from "@thi360/web-kit/redirect";
import { withCallbackUrl } from "@/features/account/account-links";
import { safeStorageGet, safeStorageSet } from "@/features/attempt-draft/session-storage";
import { CART_MAX_QUANTITY, CART_MIN_QUANTITY } from "./cart-store";

export const ADD_TO_CART_PARAM = "addToCart";
export const ADD_TO_CART_QTY_PARAM = "addQty";
export const ADD_TO_CART_TOKEN_PARAM = "addToken";

const CONSUMED_TOKENS_KEY = "thi360:cart:consumed-add-tokens";
const MAX_CONSUMED_TOKENS = 50;

const consumedTokensMemory = new Set<string>();

export interface PendingCartAddIntent {
  code: string;
  quantity: number;
  token: string | null;
}

export function generateAddToken(): string {
  return randomUuid().replace(/-/g, "").slice(0, 12);
}

function clampQuantity(raw: number): number {
  const normalized = Number.isFinite(raw) ? Math.trunc(raw) : 1;
  return Math.min(CART_MAX_QUANTITY, Math.max(CART_MIN_QUANTITY, normalized));
}

/**
 * Dựng URL `/login?callbackUrl=...` giữ nguyên trang hiện tại kèm tham số tự thêm sản phẩm vào giỏ sau khi
 * đăng nhập hoặc đăng ký xong.
 */
export function buildGuestAddToCartLoginUrl(
  pathname: string,
  search: string,
  code: string,
  quantity = 1,
  createToken: () => string = generateAddToken,
): string {
  const safePath = pathname.startsWith("/") && !pathname.startsWith("//") ? pathname : "/";
  const trimmedCode = code.trim();
  const clampedQty = clampQuantity(quantity);
  const token = createToken();

  const params = new URLSearchParams(search);
  params.delete(ADD_TO_CART_PARAM);
  params.delete(ADD_TO_CART_QTY_PARAM);
  params.delete(ADD_TO_CART_TOKEN_PARAM);
  params.set(ADD_TO_CART_PARAM, trimmedCode);
  if (clampedQty > 1) {
    params.set(ADD_TO_CART_QTY_PARAM, String(clampedQty));
  }
  if (token) {
    params.set(ADD_TO_CART_TOKEN_PARAM, token);
  }

  const candidate = `${safePath}?${params.toString()}`;
  if (validateCallbackUrl(candidate)) {
    return withCallbackUrl("/login", candidate);
  }

  // Dự phòng khi query cũ có chuỗi bị bộ lọc double-encoding từ chối: vẫn giữ đường dẫn và tham số thêm giỏ.
  const fallbackParams = new URLSearchParams();
  fallbackParams.set(ADD_TO_CART_PARAM, trimmedCode);
  if (clampedQty > 1) {
    fallbackParams.set(ADD_TO_CART_QTY_PARAM, String(clampedQty));
  }
  if (token) {
    fallbackParams.set(ADD_TO_CART_TOKEN_PARAM, token);
  }
  return withCallbackUrl("/login", `${safePath}?${fallbackParams.toString()}`);
}

export function parsePendingCartAdd(
  searchParams: Pick<URLSearchParams, "get">,
): PendingCartAddIntent | null {
  const code = searchParams.get(ADD_TO_CART_PARAM)?.trim() ?? "";
  if (!code) return null;

  const rawQty = searchParams.get(ADD_TO_CART_QTY_PARAM);
  const parsedQty = rawQty !== null && /^\d+$/.test(rawQty.trim()) ? Number.parseInt(rawQty.trim(), 10) : 1;
  const token = searchParams.get(ADD_TO_CART_TOKEN_PARAM)?.trim() || null;

  return {
    code,
    quantity: clampQuantity(parsedQty),
    token,
  };
}

export function stripPendingCartAddFromUrl(
  pathname: string,
  searchParams: Pick<URLSearchParams, "toString">,
): string {
  const params = new URLSearchParams(searchParams.toString());
  params.delete(ADD_TO_CART_PARAM);
  params.delete(ADD_TO_CART_QTY_PARAM);
  params.delete(ADD_TO_CART_TOKEN_PARAM);
  const qs = params.toString();
  return qs ? `${pathname}?${qs}` : pathname;
}

function readStoredConsumedTokens(): string[] {
  const raw = safeStorageGet("session", CONSUMED_TOKENS_KEY);
  if (!raw) return [];
  try {
    const parsed: unknown = JSON.parse(raw);
    if (Array.isArray(parsed)) {
      return parsed.filter((item): item is string => typeof item === "string" && item.length > 0);
    }
  } catch {
    // Bỏ qua dữ liệu hỏng trong sessionStorage.
  }
  return [];
}

export function hasConsumedAddToken(token: string): boolean {
  if (!token) return false;
  if (consumedTokensMemory.has(token)) return true;
  const stored = readStoredConsumedTokens();
  if (stored.includes(token)) {
    consumedTokensMemory.add(token);
    return true;
  }
  return false;
}

export function markConsumedAddToken(token: string): void {
  if (!token) return;
  consumedTokensMemory.add(token);
  const stored = readStoredConsumedTokens().filter((entry) => entry !== token);
  stored.push(token);
  const trimmed = stored.slice(-MAX_CONSUMED_TOKENS);
  safeStorageSet("session", CONSUMED_TOKENS_KEY, JSON.stringify(trimmed));
}

export function resetPendingCartAddMemoryForTests(): void {
  consumedTokensMemory.clear();
}
