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
