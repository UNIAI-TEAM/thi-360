import { createBrowserApiClient } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";
import type { Period } from "./report";

export async function attemptReport(end: string, days: Period, signal: AbortSignal) {
  const { data, response } = await createBrowserApiClient().GET("/api/v1/admin/attempts/activity-report", {
    params: { query: { end, days } },
    signal,
  });
  if (!data) throw new ApiStatusError(response.status);
  return data;
}

export async function receiptReport(end: string, days: Period, signal: AbortSignal) {
  const { data, response } = await createBrowserApiClient().GET("/api/v1/admin/orders/receipts-report", {
    params: { query: { end, days } },
    signal,
  });
  if (!data) throw new ApiStatusError(response.status);
  return data;
}
