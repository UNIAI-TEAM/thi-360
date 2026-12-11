import * as api from "@thi360/api-client";

type Schema = api.components["schemas"];
export type Summary = Schema["ReportSnapshotSummary"];
export type Filter = Schema["ReportFilter"];
export type Group = NonNullable<Filter["group"]>;
export type Mode = "totals" | "cash" | "received" | "resolved";
export type T = (key: string) => string;
/** Wraps the `reports` translator so a server code without a label has a readable fallback. */
export function reportLabels(tr: { (key: string): string; has(key: string): boolean }): T {
  return (key) => (tr.has(key) ? tr(key) : tr("unspecified"));
}
export function failure(e: unknown) {
  if (e instanceof api.ReportHttpError) {
    if (e.status === 410) return "expired";
    if ([401, 403, 404].includes(e.status)) return "denied";
  }
  return "error";
}
export function exportBody(
  snapshotId: string,
  mode: Mode,
): Schema["ReportExportCreateRequest"] {
  if (mode === "cash")
    return { snapshotId, detail: "ORDER_DETAILS", metric: "cashSourceFields" };
  return {
    snapshotId,
    detail: mode === "totals" ? "TOTALS" : "TICKET_DETAILS",
  };
}
export const cashColumns = [
  "paymentAmountVnd",
  "refundAmountVnd",
  "reversalAmountVnd",
] as const;
export function columns(group: Group, mode: Mode) {
  if (mode === "cash") return cashColumns;
  if (mode !== "totals") return ["metric", "businessDate"];
  return {
    COMMERCE: [
      "people",
      "paidOrders",
      "quantity",
      "primary",
      "excess",
      "gross",
      "voucherDiscount",
      "refund",
      "net",
    ],
    EXAM_LEARNING: [
      "started",
      "completed",
      "technicalFailure",
      "awaitingGrade",
      "scoreDistribution",
      "knowledgeRate",
    ],
    AI: ["tasks", "processing", "succeeded", "failed", "aiUsers", "chargedUnits"],
    SUPPORT: ["received", "resolved", "incidents", "firstResponseOverdue"],
  }[group];
}
export async function apply(c: api.ApiClient, filter: Filter, mode: Mode) {
  const body = { filterVersion: 1, filter };
  if (mode === "cash")
    return (await api.applyCommerceSourceFieldReport(c, body)).snapshotId;
  if (mode !== "totals")
    return (
      await api.applySupportTicketReport(c, {
        ...body,
        cell: mode === "received" ? "RECEIVED" : "RESOLVED",
      })
    ).snapshotId!;
  return (await api.applyReportSnapshot(c, body)).snapshotId!;
}
export async function reopen(
  c: api.ApiClient,
  id: string,
  mode: Mode,
  cursor?: string,
) {
  const summary = await api.getReportSnapshotSummary(c, id);
  if (
    !summary.filter?.group ||
    !summary.asOf ||
    !summary.dictionary ||
    !summary.totals
  )
    throw new Error();
  const common = { summary, group: summary.filter.group };
  if (mode === "cash") {
    const page = await api.readSavedCommerceSourceFields(c, id, { cursor });
    return {
      ...common,
      kind: "cash" as const,
      rows: page.sourceFields,
      next: page.nextCursor,
    };
  }
  if (mode !== "totals") {
    const page = await api.readSavedSupportTicketPage(c, id, { cursor });
    return {
      ...common,
      kind: "ticket" as const,
      rows: page.items,
      next: page.nextCursor,
    };
  }
  return { ...common, kind: "totals" as const };
}
export type Saved = Awaited<ReturnType<typeof reopen>>;
