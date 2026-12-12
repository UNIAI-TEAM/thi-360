import type { components } from "@thi360/api-client";
import {
  type CartLineRequest,
  type CartQuote,
  type CartQuoteAction,
  type CartQuoteGroup,
  type CartQuoteLine,
  type CartQuoteRequest,
  type CartQuoteTotals,
  type CartQuoteUnit,
  type CartQuoteUnitPromotion,
  type CartQuoteVoucher,
  fetchCartQuote,
} from "@/features/cart/use-cart-quote";
import type { OrderDetail } from "@/features/orders/api";
import { isFullProductDetail } from "@/features/storefront/format";
import type { ProductDetail } from "@/features/storefront/types";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

export {
  fetchCartQuote,
  type CartLineRequest,
  type CartQuote,
  type CartQuoteAction,
  type CartQuoteGroup,
  type CartQuoteLine,
  type CartQuoteRequest,
  type CartQuoteTotals,
  type CartQuoteUnit,
  type CartQuoteUnitPromotion,
  type CartQuoteVoucher,
};

export interface CreateOrderRequest {
  lines: CartLineRequest[];
  voucherCode?: string;
  quoteFingerprint: string;
  expectedAmountDue: number;
  expectedAccountId: string;
}

export interface CreateOrderResponse {
  next: "REDIRECT" | "FULFILLED" | "CHECKING";
  order: OrderDetail;
  paymentUrl?: string;
}

export interface OrderPriceChangedResponse {
  code: string;
  message: string;
  quote?: CartQuote;
  productCode?: string;
}

export type ProductGoneResponse = components["schemas"]["ProductGoneResponse"];
export type VnpayReturnResponse = components["schemas"]["VnpayReturnResponse"];

export type ProductCheckoutLookup =
  | { status: "ok"; product: ProductDetail }
  | { status: "gone"; product: { code: string; name: string } }
  | { status: "unavailable"; product?: ProductDetail }
  | { status: "notFound" };

export type CheckoutProductLoader = (code: string) => Promise<ProductCheckoutLookup>;
export type OrderCreateAction = (
  request: CreateOrderRequest,
  idempotencyKey: string,
) => Promise<CreateOrderResponse>;
export type VnpayReturnVerifier = (params: Record<string, string>) => Promise<VnpayReturnResponse>;

export class ProductGoneError extends Error {
  readonly status = 410;
  readonly code = "PRODUCT_DISCONTINUED";
  readonly product: { code: string; name: string };

  constructor(product: { code: string; name: string }, message?: string) {
    super(message ?? "Product is discontinued");
    this.name = "ProductGoneError";
    this.product = product;
  }
}

export class ProductUnavailableError extends Error {
  readonly status = 409;
  readonly code = "PRODUCT_UNAVAILABLE";
  readonly productCode?: string;

  constructor(message?: string, productCode?: string) {
    super(message ?? "Product is unavailable");
    this.name = "ProductUnavailableError";
    this.productCode = productCode;
  }
}

export class OrderConflictError extends Error {
  readonly status = 409;
  readonly code: string;
  readonly quote?: CartQuote;
  readonly productCode?: string;

  constructor(code: string, message: string, quote?: CartQuote, productCode?: string) {
    super(message);
    this.name = "OrderConflictError";
    this.code = code;
    this.quote = quote;
    this.productCode = productCode;
  }
}

export const CHECKOUT_PRODUCT_QUERY_KEY = (code: string) => ["checkout", "product", code] as const;

export const VNPAY_RETURN_QUERY_KEY = (serialized: string) =>
  ["checkout", "vnpay-return", serialized] as const;

export async function loadProductForCheckout(code: string): Promise<ProductCheckoutLookup> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/public/storefront/products/{code}", {
    cache: "no-cache",
    params: { path: { code } },
  });
  if (response.status === 410) {
    const gone = error as ProductGoneResponse | undefined;
    return {
      status: "gone",
      product: gone?.product ?? { code, name: code },
    };
  }
  if (response.status === 409) {
    const unavailable = error as { code?: string; product?: unknown } | undefined;
    if (unavailable?.code === "PRODUCT_UNAVAILABLE") {
      return {
        status: "unavailable",
        product: isFullProductDetail(unavailable.product) ? unavailable.product : undefined,
      };
    }
  }
  if (response.status === 404) {
    return { status: "notFound" };
  }
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  if ((data as ProductDetail & { saleState?: string }).saleState === "UNAVAILABLE") {
    return { status: "unavailable", product: data };
  }
  return { status: "ok", product: data };
}

export async function createOrder(
  request: CreateOrderRequest,
  idempotencyKey: string,
): Promise<CreateOrderResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/me/orders", {
    // Bridge until T5 updates the generated OpenAPI schema for CreateOrderRequest.
    body: request as unknown as components["schemas"]["CreateOrderRequest"],
    params: {
      header: { "Idempotency-Key": idempotencyKey },
    },
  });
  if (response.status === 410) {
    const gone = error as ProductGoneResponse | undefined;
    const fallbackCode = request.lines[0]?.code ?? "";
    throw new ProductGoneError(
      gone?.product ?? { code: fallbackCode, name: fallbackCode },
      gone?.message,
    );
  }
  if (response.status === 409) {
    const conflict = error as OrderPriceChangedResponse | undefined;
    if (conflict?.code === "PRODUCT_UNAVAILABLE") {
      throw new ProductUnavailableError(conflict.message, conflict.productCode);
    }
    throw new OrderConflictError(
      conflict?.code ?? "CONFLICT",
      conflict?.message ?? "Order conflict",
      conflict?.quote,
      conflict?.productCode,
    );
  }
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data as CreateOrderResponse;
}

export async function verifyVnpayReturn(
  params: Record<string, string>,
): Promise<VnpayReturnResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/public/payments/vnpay/return", {
    params: { query: { params } },
    querySerializer: () => {
      const search = new URLSearchParams();
      for (const [key, value] of Object.entries(params)) {
        if (value !== undefined) {
          search.append(key, value);
        }
      }
      return search.toString();
    },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}
