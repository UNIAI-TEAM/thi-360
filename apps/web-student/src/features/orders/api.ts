import type { components } from "@thi360/api-client";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

export interface OrderLineUnitGroupView {
  count: number;
  listPriceVnd: number;
  promotionDiscountVnd: number;
  voucherDiscountVnd: number;
  amountDueVnd: number;
}

export interface OrderLineView {
  id: string;
  position: number;
  productType: "EXAM" | "BUNDLE";
  productCode: string;
  productName: string;
  versionNo: number;
  quantity: number;
  attemptsPerUnit: number;
  benefits?: Record<string, unknown>;
  optionCodes?: string[];
  unitGroups: OrderLineUnitGroupView[];
  returnedUnits: number;
  lineTotalVnd: number;
  items?: OrderItemView[];
}

export type OrderItemView = components["schemas"]["OrderItemView"];
export type OrderPaymentView = components["schemas"]["OrderPaymentView"];
export type OrderHistoryView = components["schemas"]["OrderHistoryView"];

export type OrderSummary = components["schemas"]["OrderSummary"] & {
  lineCount?: number;
};

export type OrderDetail = components["schemas"]["OrderDetail"] & {
  lineCount?: number;
  lines?: OrderLineView[];
};

export type OrderPage = Omit<components["schemas"]["PageResponseOrderSummary"], "items"> & {
  items: OrderSummary[];
};

export type PayOrderResponse = Omit<components["schemas"]["PayOrderResponse"], "order"> & {
  order: OrderDetail;
};

export const ORDERS_PAGE_SIZE = 20;

export const MY_ORDERS_QUERY_KEY = (
  page: number,
  size: number,
  userId: string | null = null,
  state?: OrderSummary["state"],
) => ["me", "orders", userId, page, size, ...(state ? [state] : [])] as const;

export const MY_ORDER_DETAIL_QUERY_KEY = (code: string, userId: string | null = null) =>
  ["me", "orders", "detail", userId, code] as const;

export type OrdersLoader = (params: {
  page: number;
  size: number;
  state?: OrderSummary["state"];
}) => Promise<OrderPage>;
export type OrderDetailLoader = (code: string) => Promise<OrderDetail>;
export type OrderPayAction = (code: string, idempotencyKey: string) => Promise<PayOrderResponse>;
export type OrderCancelAction = (code: string, idempotencyKey: string) => Promise<OrderDetail>;

export async function loadMyOrders({
  page,
  size,
  state,
}: {
  page: number;
  size: number;
  state?: OrderSummary["state"];
}): Promise<OrderPage> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/orders", {
    params: { query: { page, size, state } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data as OrderPage;
}

export async function loadMyOrderDetail(code: string): Promise<OrderDetail> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/orders/{code}", {
    params: { path: { code } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data as OrderDetail;
}

export async function payMyOrder(code: string, idempotencyKey: string): Promise<PayOrderResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/me/orders/{code}/pay", {
    params: {
      path: { code },
      header: { "Idempotency-Key": idempotencyKey },
    },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data as PayOrderResponse;
}

export async function cancelMyOrder(code: string, idempotencyKey: string): Promise<OrderDetail> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/me/orders/{code}/cancel", {
    params: {
      path: { code },
      header: { "Idempotency-Key": idempotencyKey },
    },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data as OrderDetail;
}
