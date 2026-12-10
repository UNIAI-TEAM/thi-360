import type { OrderSummary } from "./api";
import { ORDER_STATE_TONE } from "./format";

export const ORDERS_PATH = "/account/orders";
const MAX_ORDERS_PAGE = 10_000;

export type OrderFilterStateValue = OrderSummary["state"] | "ALL";

export interface OrdersFilterState {
  state: OrderFilterStateValue;
  /** 1-based page number on the URL (API uses `page - 1`). */
  page: number;
}

export function isValidOrderState(value: string | null | undefined): value is OrderSummary["state"] {
  return Boolean(value && Object.hasOwn(ORDER_STATE_TONE, value));
}

export function parseOrdersSearchParams(params: Pick<URLSearchParams, "get">): OrdersFilterState {
  const rawState = params.get("state")?.trim() ?? "";
  const state: OrderFilterStateValue = isValidOrderState(rawState) ? rawState : "ALL";
  const rawPage = params.get("page")?.trim() ?? "";
  let page = 1;
  if (/^\d+$/.test(rawPage)) {
    const parsed = Number(rawPage);
    if (Number.isSafeInteger(parsed) && parsed >= 1) {
      page = Math.min(parsed, MAX_ORDERS_PAGE);
    }
  }
  return { state, page };
}

export function toOrdersSearchString(filter: OrdersFilterState): string {
  const params = new URLSearchParams();
  if (filter.state !== "ALL") params.set("state", filter.state);
  if (filter.page > 1) params.set("page", String(Math.min(filter.page, MAX_ORDERS_PAGE)));
  return params.toString();
}

export function buildOrdersHref(filter: OrdersFilterState): string {
  const qs = toOrdersSearchString(filter);
  return qs ? `${ORDERS_PATH}?${qs}` : ORDERS_PATH;
}
