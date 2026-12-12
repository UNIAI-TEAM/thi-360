import { describe, expect, it } from "vitest";
import { buildReport, listHref, metricValue, metricChange, shiftDay, vnDay, type AttemptDay } from "./report";

const day = (date: string, starts: number, submitted: number): AttemptDay => ({
  day: date,
  examId: "exam",
  examName: "Đề HSA",
  kind: "HSA",
  starts,
  submitted,
});
describe("dashboard reporting", () => {
  it("compares two equal civil periods and weights submission rates across all days", () => {
    const rows = [
      day("2026-11-16", 300, 300),
      day("2026-11-17", 10, 4),
      day("2026-11-24", 2, 2),
      day("2026-11-30", 18, 8),
    ];
    const r = buildReport("2026-11-30", 7, rows, [
      {
        day: "2026-11-30",
        productId: "bundle",
        productName: "Bundle",
        productType: "BUNDLE",
        orders: 3,
        amountVnd: 50_000,
      },
    ]);
    expect(r.previous.starts).toBe(10);
    expect(r.current).toEqual({ starts: 20, submitted: 10, receipts: 50_000, orders: 3 });
    expect(metricValue(r.current, "rate")).toBe(50);
    expect(r.daily.get("2026-11-30")?.orders).toBe(3);
    expect(r.priorExams.get("exam:HSA")?.starts).toBe(10);
    expect(metricChange(50, 40, "rate")).toBe(10);
    expect(metricChange(10, 0, "orders")).toBeNull();
    expect(listHref("orders", r.first, r.end)).toContain("/orders?");
    expect(r.exams[0]?.starts).toBe(20);
    expect(r.kinds).toEqual([["HSA", { current: 20, previous: 10 }]]);
    expect(r.daily.get("2026-11-25")?.starts).toBe(0);
    expect(rows[2]?.starts).toBe(2);
  });
  it("keeps a zero denominator distinct from 0% and uses Vietnam midnight", () => {
    const r = buildReport("2028-03-01", 30, [], []);
    expect(r.daily.size).toBe(60);
    expect(metricValue(r.current, "rate")).toBeNull();
    expect(vnDay(Date.parse("2028-02-29T17:00:00Z"))).toBe("2028-03-01");
    expect(shiftDay("2028-03-01", -1)).toBe("2028-02-29");
  });
  it("links a collected product to payment-date filtering, and a submitted cohort to attempt filtering", () => {
    expect(listHref("receipts", "2026-11-24", "2026-11-30", { productId: "p" })).toContain(
      "productId=p&collected=true",
    );
    expect(listHref("submitted", "2026-11-30", "2026-11-30", { exam: "e" })).toBe(
      "/attempts?from=2026-11-30&to=2026-11-30&exam=e&submitted=true",
    );
  });
  it("counts distinct daily and period orders from dayOrders when one multi-line order emits multiple product rows", () => {
    const r = buildReport("2026-11-30", 7, [], [
      { day: "2026-11-30", productId: "exam-a", productName: "Đề A", productType: "EXAM", orders: 2, amountVnd: 260_000, dayOrders: 2 },
      { day: "2026-11-30", productId: "bundle-b", productName: "Bộ đề B", productType: "BUNDLE", orders: 1, amountVnd: 300_000, dayOrders: 2 },
      { day: "2026-11-30", productId: "exam-c", productName: "Đề C", productType: "EXAM", orders: 1, amountVnd: 50_000, dayOrders: 2 },
      { day: "2026-11-28", productId: "exam-a", productName: "Đề A", productType: "EXAM", orders: 1, amountVnd: 160_000, dayOrders: 1 },
      { day: "2026-11-28", productId: "bundle-b", productName: "Bộ đề B", productType: "BUNDLE", orders: 1, amountVnd: 300_000, dayOrders: 1 },
      { day: "2026-11-20", productId: "exam-a", productName: "Đề A", productType: "EXAM", orders: 1, amountVnd: 100_000, dayOrders: 1 },
      { day: "2026-11-20", productId: "bundle-b", productName: "Bộ đề B", productType: "BUNDLE", orders: 1, amountVnd: 200_000, dayOrders: 1 },
    ]);
    expect(r.daily.get("2026-11-30")).toEqual({ starts: 0, submitted: 0, orders: 2, receipts: 610_000 });
    expect(r.daily.get("2026-11-28")).toEqual({ starts: 0, submitted: 0, orders: 1, receipts: 460_000 });
    expect(r.daily.get("2026-11-20")).toEqual({ starts: 0, submitted: 0, orders: 1, receipts: 300_000 });
    expect(r.current).toEqual({ starts: 0, submitted: 0, orders: 3, receipts: 1_070_000 });
    expect(r.previous).toEqual({ starts: 0, submitted: 0, orders: 1, receipts: 300_000 });
    expect(metricChange(r.current.orders, r.previous.orders, "orders")).toBe(200);
  });
});
