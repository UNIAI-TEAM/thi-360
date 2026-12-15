import type { ExamBuyersQueryParams, OrdersListQueryParams } from "./types";

export const orderKeys = {
  all: ["orders"] as const,
  lists: () => [...orderKeys.all, "list"] as const,
  list: (params: OrdersListQueryParams) => [...orderKeys.lists(), params] as const,
  attention: () => [...orderKeys.all, "attention"] as const,
  reconciliationLatest: () => [...orderKeys.all, "reconciliation-latest"] as const,
  details: () => [...orderKeys.all, "detail"] as const,
  detail: (code: string) => [...orderKeys.details(), code] as const,
  buyersAll: () => [...orderKeys.all, "buyers"] as const,
  buyers: (examId: string, params: ExamBuyersQueryParams) =>
    [...orderKeys.buyersAll(), examId, params] as const,
  examFilterAdmin: () => [...orderKeys.all, "exam-filter-admin"] as const,
  examFilterOrders: () => [...orderKeys.all, "exam-filter-orders"] as const,
  bundleFilterAdmin: () => [...orderKeys.all, "bundle-filter-admin"] as const,
  lineReturnQuotes: (code: string) => [...orderKeys.detail(code), "line-return-quote"] as const,
  lineReturnQuote: (code: string, lineId: string, units?: number) =>
    [...orderKeys.lineReturnQuotes(code), lineId, units ?? "default"] as const,
  refundDecisions: (code: string, paymentId: string) =>
    [...orderKeys.detail(code), "refund-decisions", paymentId] as const,
};
