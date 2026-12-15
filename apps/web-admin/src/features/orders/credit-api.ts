import { createBrowserApiClient } from "@/lib/api/client";
import { toOrderApiError } from "./errors";

const route = "/api/v1/admin/orders/{order}/payments/{payment}/refund-decisions/{decision}/refunds/{refund}/credit-evidence";
export interface CreditPath { order: string; payment: string; decision: string; refund: string }
export interface ConfirmRefundCreditPayload { documentId: string; effectiveDate: string }

export async function readRefundCredit(path: CreditPath, signal?: AbortSignal) {
  const { data, error, response } = await createBrowserApiClient().GET(route, { params: { path }, signal, cache: "no-store" });
  if (!data || error) throw toOrderApiError(response.status, error);
  return data;
}

export async function confirmRefundCredit(path: CreditPath, body: ConfirmRefundCreditPayload) {
  const { data, error, response } = await createBrowserApiClient().POST(route, { params: { path }, body });
  if (!data || error) throw toOrderApiError(response.status, error);
  return data;
}
