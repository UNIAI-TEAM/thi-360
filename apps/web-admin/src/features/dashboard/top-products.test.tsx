import { screen, within } from "@testing-library/react";
import { expect, it } from "vitest";
import { renderWithProviders } from "@/test/render";
import { summarizeProducts } from "./product-totals";
import { TopProducts } from "./top-products";
import type { ReceiptDay } from "./report";

const receipt = (day: string, productId: string, productName: string, orders: number, amountVnd: number): ReceiptDay =>
  ({ day, productId, productName, productType: "EXAM", orders, amountVnd });

it("ranks current-period products across days, keeping distinct IDs/types, most recent names and the full-period AOV", () => {
  const rows = [
    receipt("2026-12-02", "exam-1", "Đề mới", 2, 200000),
    receipt("2026-12-01", "exam-1", "Đề cũ", 1, 50000),
    { ...receipt("2026-12-01", "exam-1", "Bộ đề", 1, 300000), productType: "BUNDLE" },
    receipt("2026-11-30", "old", "Kỳ trước", 10, 1000000),
    receipt("2026-12-03", "future", "Sau kỳ", 1, 1000),
    ...Array.from({ length: 4 }, (_, n) => receipt("2026-12-02", String(n), "Đề " + n, 1, 10000)),
  ];
  const data = summarizeProducts(rows, "2026-12-01", "2026-12-02");
  expect(data).toMatchObject({ orders: 8, total: 590000, average: 73750 });
  expect(data.products.slice(0, 2)).toMatchObject([{ type: "BUNDLE", amount: 300000 }, { name: "Đề mới", amount: 250000, orders: 3 }]);
  expect(summarizeProducts(rows, "2026-12-04", "2026-12-05").average).toBeNull();
});

it("drills into collected orders for the same product and period", () => {
  renderWithProviders(<TopProducts first="2026-12-01" end="2026-12-07" receipts={[receipt("2026-12-02", "exam-1", "HSA 01", 2, 100000)]} />);
  const panel = screen.getByRole("region", { name: "Sản phẩm bán chạy" });
  const href = within(panel).getByRole("link", { name: "HSA 01" }).getAttribute("href");
  const url = new URL(href!, "https://example.test");
  expect(url.pathname).toBe("/orders");
  expect(Object.fromEntries(url.searchParams)).toMatchObject({ from: "2026-12-01", to: "2026-12-07", productId: "exam-1", collected: "true" });
  expect(panel).toHaveTextContent("50.000 đ");
});

it("does not present a zero AOV when the receipt report is pending, unavailable or empty", () => {
  const { rerender } = renderWithProviders(<TopProducts first="2026-12-01" end="2026-12-07" />);
  expect(screen.getByRole("status")).toBeVisible();
  rerender(<TopProducts first="2026-12-01" end="2026-12-07" isError retry={() => {}} />);
  expect(screen.getByRole("alert")).toHaveTextContent("Thử lại");
  rerender(<TopProducts first="2026-12-01" end="2026-12-07" receipts={[]} />);
  expect(screen.getByText("Chưa có đơn đã thu tiền trong kỳ này.")).toBeVisible();
  expect(screen.queryByText("0 đ")).toBeNull();
});

it("ranks each line product from a multi-line cart order separately without exposing UUIDs or double-counting orders", () => {
  const examId = "11111111-2222-4333-8444-555555555555";
  const bundleId = "66666666-7777-4888-8999-aaaaaaaaaaaa";
  const multiLineRows: ReceiptDay[] = [
    { day: "2026-12-02", productId: examId, productName: "Đề A", productType: "EXAM", orders: 1, amountVnd: 160000, dayOrders: 1 },
    { day: "2026-12-02", productId: bundleId, productName: "Bộ đề B", productType: "BUNDLE", orders: 1, amountVnd: 300000, dayOrders: 1 },
  ];
  const summary = summarizeProducts(multiLineRows, "2026-12-01", "2026-12-07");
  expect(summary.total).toBe(460000);
  expect(summary.orders).toBe(1);
  expect(summary.average).toBe(460000);
  expect(summary.products).toMatchObject([
    { id: bundleId, type: "BUNDLE", name: "Bộ đề B", orders: 1, amount: 300000 },
    { id: examId, type: "EXAM", name: "Đề A", orders: 1, amount: 160000 },
  ]);

  renderWithProviders(<TopProducts first="2026-12-01" end="2026-12-07" receipts={multiLineRows} />);
  const panel = screen.getByRole("region", { name: "Sản phẩm bán chạy" });
  const items = within(panel).getAllByRole("listitem");
  expect(items).toHaveLength(2);
  expect(items[0]).toHaveTextContent("Bộ đề B");
  expect(items[0]).toHaveTextContent("300.000 đ");
  expect(items[1]).toHaveTextContent("Đề A");
  expect(items[1]).toHaveTextContent("160.000 đ");
  expect(panel).toHaveTextContent("460.000 đ");
  expect(panel.textContent).not.toContain("230.000 đ");
  expect(panel.textContent).not.toContain(examId);
  expect(panel.textContent).not.toContain(bundleId);
  expect(within(panel).getByRole("link", { name: "Đề A" }).getAttribute("href")).toContain(`productId=${examId}`);
  expect(within(panel).getByRole("link", { name: "Bộ đề B" }).getAttribute("href")).toContain(`productId=${bundleId}`);
});

it("computes distinct period order count and AOV across overlapping multi-line orders and multiple days", () => {
  const rows: ReceiptDay[] = [
    { day: "2026-12-02", productId: "exam-a", productName: "Đề A", productType: "EXAM", orders: 2, amountVnd: 260000, dayOrders: 2 },
    { day: "2026-12-02", productId: "bundle-b", productName: "Bộ đề B", productType: "BUNDLE", orders: 1, amountVnd: 300000, dayOrders: 2 },
    { day: "2026-12-02", productId: "exam-c", productName: "Đề C", productType: "EXAM", orders: 1, amountVnd: 50000, dayOrders: 2 },
    { day: "2026-12-01", productId: "exam-a", productName: "Đề A", productType: "EXAM", orders: 1, amountVnd: 100000, dayOrders: 1 },
    { day: "2026-12-01", productId: "bundle-b", productName: "Bộ đề B", productType: "BUNDLE", orders: 1, amountVnd: 200000, dayOrders: 1 },
    { day: "2026-11-29", productId: "exam-a", productName: "Đề A", productType: "EXAM", orders: 1, amountVnd: 999000, dayOrders: 1 },
  ];
  const summary = summarizeProducts(rows, "2026-12-01", "2026-12-07");
  expect(summary.total).toBe(910000);
  expect(summary.orders).toBe(3);
  expect(summary.average).toBe(Math.round(910000 / 3));
  expect(summary.products).toMatchObject([
    { id: "bundle-b", type: "BUNDLE", orders: 2, amount: 500000 },
    { id: "exam-a", type: "EXAM", orders: 3, amount: 360000 },
    { id: "exam-c", type: "EXAM", orders: 1, amount: 50000 },
  ]);
});
