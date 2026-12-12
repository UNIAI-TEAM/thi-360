import type { components } from "@thi360/api-client";

export type AttemptDay = components["schemas"]["AttemptActivityDay"];
export type ReceiptDay = components["schemas"]["OrderReceiptDay"];
export type Metric = "starts" | "submitted" | "rate" | "orders" | "receipts";
export type Period = 7 | 30;
export type Totals = { starts: number; submitted: number; orders: number; receipts: number };

const DAY = 86_400_000;
const VN_OFFSET = 7 * 3_600_000;
export const vnDay = (now: number) => new Date(now + VN_OFFSET).toISOString().slice(0, 10);
export function shiftDay(day: string, offset: number) {
  return new Date(Date.parse(day + "T00:00:00Z") + offset * DAY).toISOString().slice(0, 10);
}

export function buildReport(end: string, days: Period, attempts: AttemptDay[], receipts: ReceiptDay[]) {
  const first = shiftDay(end, 1 - days);
  const dates = Array.from({ length: days * 2 }, (_, index) => shiftDay(first, index - days));
  const empty = (): Totals => ({ starts: 0, submitted: 0, orders: 0, receipts: 0 });
  const daily = new Map(dates.map((date) => [date, empty()]));
  const exams = new Map<string, AttemptDay>();
  const priorExams = new Map<string, AttemptDay>();
  const kinds = new Map<string, { current: number; previous: number }>();
  const current = empty(),
    previous = empty();
  for (const row of attempts) {
    const point = daily.get(row.day);
    if (!point) continue;
    const recent = row.day >= first;
    const total = recent ? current : previous;
    for (const name of ["starts", "submitted"] as const) {
      point[name] += row[name];
      total[name] += row[name];
    }
    const kind = kinds.get(row.kind) ?? { current: 0, previous: 0 };
    kind[recent ? "current" : "previous"] += row.starts;
    kinds.set(row.kind, kind);
    const collection = recent ? exams : priorExams;
    const key = row.examId + ":" + row.kind;
    const exam = collection.get(key);
    if (exam) {
      exam.starts += row.starts;
      exam.submitted += row.submitted;
    } else collection.set(key, { ...row });
  }
  const dayOrders = new Map<string, number>();
  for (const row of receipts) {
    const point = daily.get(row.day);
    if (!point) continue;
    point.receipts += row.amountVnd;
    const total = row.day >= first ? current : previous;
    total.receipts += row.amountVnd;
    if (row.dayOrders != null) {
      dayOrders.set(row.day, row.dayOrders);
    } else if (!dayOrders.has(row.day)) {
      point.orders += row.orders;
    }
  }
  for (const [date, point] of daily) {
    const exact = dayOrders.get(date);
    if (exact != null) point.orders = exact;
    if (point.orders > 0) {
      const total = date >= first ? current : previous;
      total.orders += point.orders;
    }
  }
  return {
    first,
    end,
    dates: dates.slice(days),
    days,
    daily,
    current,
    previous,
    priorExams,
    exams: [...exams.values()].sort((a, b) => b.starts - a.starts || a.examName.localeCompare(b.examName)),
    kinds: [...kinds].sort((a, b) => b[1].current - a[1].current),
  };
}
export type Report = ReturnType<typeof buildReport>;
export function isSalesMetric(metric: Metric) {
  return metric === "receipts" || metric === "orders";
}
/** Rates compare in percentage points; a missing or zero baseline is not a zero change. */
export function metricChange(current: number | null, previous: number | null, metric: Metric) {
  if (current === null || previous === null) return null;
  if (metric === "rate") return current - previous;
  return previous === 0 ? null : (current / previous - 1) * 100;
}
export function metricValue(t: Totals, metric: Metric): number | null {
  return metric === "rate" ? (t.starts ? (t.submitted * 100) / t.starts : null) : t[metric];
}
export function listHref(metric: Metric, from: string, to: string, extra: Record<string, string> = {}) {
  const query = new URLSearchParams({ from, to, ...extra });
  if (isSalesMetric(metric)) {
    query.set("collected", "true");
    query.set("sort", "paidAt,desc");
    return "/orders?" + query;
  }
  if (metric === "submitted") query.set("submitted", "true");
  return "/attempts?" + query;
}
