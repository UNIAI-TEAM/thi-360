import { screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { OperationsDashboard } from "./operations-dashboard";
import * as reports from "./report-api";
import * as grades from "@/features/grading/api";
import * as orders from "@/features/orders/api";

afterEach(() => {
  vi.restoreAllMocks();
});
it("shows the real grading queue to a grader without requesting financial or attempt data", async () => {
  const attempts = vi.spyOn(reports, "attemptReport");
  const receipts = vi.spyOn(reports, "receiptReport");
  const attention = vi.spyOn(orders, "getAdminOrderAttentionSummary");
  const orderList = vi.spyOn(orders, "listAdminOrders");
  vi.spyOn(grades, "listGradingItems").mockResolvedValue({ items: [], page: 0, size: 5, totalItems: 0, totalPages: 0 });
  vi.spyOn(grades, "getGradingItemCounts").mockResolvedValue({
    waiting: 12,
    inProgress: 2,
    done: 3,
    total: 17,
  });
  renderWithProviders(<OperationsDashboard permissions={new Set(["GRADING.VIEW"])} />);
  const queue = await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*12/ });
  expect(queue).toHaveAttribute("href", "/grading?state=WAITING");
  expect(screen.queryByRole("heading", { name: "Tiền thu theo ngày" })).not.toBeInTheDocument();
  expect(screen.getByRole("heading", { name: "Hồ sơ đang chờ" })).toBeVisible();
  expect(orderList).not.toHaveBeenCalled();
  expect(attempts).not.toHaveBeenCalled();
  expect(receipts).not.toHaveBeenCalled();
  expect(attention).not.toHaveBeenCalled();
});
