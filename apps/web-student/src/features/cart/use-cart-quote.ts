"use client";

import { useQuery } from "@tanstack/react-query";
import type { components } from "@thi360/api-client";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

export type CartLineRequest = components["schemas"]["CartLineRequest"];
export type CartQuoteRequest = components["schemas"]["CartQuoteRequest"];
export type CartQuote = components["schemas"]["CartQuote"];
export type CartQuoteLine = components["schemas"]["CartQuoteLine"];
export type CartQuoteGroup = components["schemas"]["CartQuoteGroup"];
export type CartQuoteUnit = components["schemas"]["CartQuoteUnit"];
export type CartQuoteUnitPromotion = components["schemas"]["CartQuoteUnitPromotion"];
export type CartQuoteVoucher = components["schemas"]["CartQuoteVoucher"];
export type CartQuoteTotals = components["schemas"]["CartQuoteTotals"];

export type CartQuoteAction = (request: CartQuoteRequest) => Promise<CartQuote>;

export function serializeCartLines(lines: readonly CartLineRequest[]): string {
  return lines.map((line) => `${line.code.trim().toLowerCase()}:${line.quantity}`).join("|");
}

export function serializeCartQuoteInput(lines: readonly CartLineRequest[], voucherCode?: string): string {
  const normalizedVoucher = voucherCode?.trim() ?? "";
  return `${serializeCartLines(lines)}::${normalizedVoucher}`;
}

export function cartQuoteQueryKey(
  lines: readonly CartLineRequest[],
  voucherCode?: string,
  accountId: string | null = null,
) {
  return ["cart", "quote", accountId, serializeCartQuoteInput(lines, voucherCode)] as const;
}

export async function fetchCartQuote(request: CartQuoteRequest): Promise<CartQuote> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/me/cart-quote", {
    body: request,
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export function useCartQuote(
  lines: readonly CartLineRequest[],
  voucherCode?: string,
  options: {
    accountId?: string | null;
    enabled?: boolean;
    requestQuote?: CartQuoteAction;
  } = {},
) {
  const { accountId = null, enabled = true, requestQuote = fetchCartQuote } = options;
  const trimmedVoucher = voucherCode?.trim() || undefined;
  const payloadLines = lines.map((line) => ({ code: line.code, quantity: line.quantity }));

  return useQuery({
    queryKey: cartQuoteQueryKey(payloadLines, trimmedVoucher, accountId),
    queryFn: () =>
      requestQuote({
        lines: payloadLines,
        ...(trimmedVoucher ? { voucherCode: trimmedVoucher } : {}),
      }),
    enabled: enabled && payloadLines.length > 0,
    refetchOnWindowFocus: false,
  });
}
