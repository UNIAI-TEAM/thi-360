import { loadMyOrderDetail } from "@/features/orders/api";
import { loadOfficialResultRevision } from "@/features/attempt-result/api";
import { loadAttemptHistory } from "@/features/attempt-history/api";
import { parseHistorySearchParams, toHistoryApiParams } from "@/features/attempt-history/history-query";
import { returnPath } from "./context";
import type { Category } from "./submission";

export async function readEntrySource(owner: string, kind: Category, id: string, from: string) {
  const url = new URL(returnPath(from), "https://local.invalid");
  if (kind === "ORDER" && url.pathname.startsWith("/account/orders/")) {
    const order = await loadMyOrderDetail(url.pathname.slice("/account/orders/".length));
    return order.userId === owner && order.id === id ? order.code : null;
  }
  if (kind === "RESULT" && /^\/attempts\/[0-9a-f-]{36}\/result$/i.test(url.pathname)) {
    const revision = await loadOfficialResultRevision(id);
    return revision.id === id && url.pathname === "/attempts/" + revision.attemptId + "/result" ? id : null;
  }
  if (kind === "ATTEMPT" && url.pathname === "/history") {
    const page = await loadAttemptHistory(toHistoryApiParams(parseHistorySearchParams(url.searchParams)));
    const row = page.items.find(item => item.attemptId === id && item.action !== "CONTINUE");
    return row ? row.examName || id : null;
  }
  return null;
}
