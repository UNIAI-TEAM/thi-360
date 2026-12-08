import { fireEvent, screen, within } from "@testing-library/react";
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

it("does not show an Audit log shortcut on the overview even with the journal entry", () => {
  const permissions = new Set(["SUPPORT.VIEW", "REPORT.VIEW", "AUDIT.VIEW"]);
  const entries = new Set(["desk", "reports", "journal"] as const);
  renderWithProviders(<OperationsDashboard permissions={permissions} entries={entries} />);
  const shortcuts = screen.getByRole("navigation", { name: "Vận hành" });
  expect(within(shortcuts).getByRole("link", { name: "Hỗ trợ" })).toHaveAttribute("href", "/support");
  expect(within(shortcuts).getByRole("link", { name: "Báo cáo" })).toHaveAttribute("href", "/reports");
  expect(within(shortcuts).queryByRole("link", { name: "Nhật ký" })).not.toBeInTheDocument();
});

it("removes operation links when the current session loses the destination scope or read permission", () => {
  const permissions = new Set(["SUPPORT.VIEW", "REPORT.EXPORT"]);
  const entries = new Set(["desk", "reports"] as const);
  const { rerender } = renderWithProviders(<OperationsDashboard permissions={permissions} entries={entries} />);
  expect(screen.getByRole("link", { name: "Hỗ trợ" })).toHaveAttribute("href", "/support");
  expect(screen.queryByRole("link", { name: "Báo cáo" })).not.toBeInTheDocument();
  rerender(<OperationsDashboard permissions={permissions} />);
  expect(screen.queryByRole("link", { name: "Hỗ trợ" })).not.toBeInTheDocument();
  rerender(<OperationsDashboard permissions={new Set()} entries={entries} />);
  expect(screen.queryByRole("navigation", { name: "Vận hành" })).not.toBeInTheDocument();
});

it("bảng Hồ sơ đang chờ: bấm cả dòng mở chi tiết hồ sơ, Ctrl+click mở tab mới", async () => {
  const openSpy = vi.spyOn(window, "open").mockReturnValue(null);
  vi.spyOn(grades, "listGradingItems").mockResolvedValue({
    items: [
      {
        itemId: "item-42",
        attemptId: "00000000-0000-4000-8000-000000000042",
        examName: "Đề HSA Văn 01",
        submittedAt: "2026-12-08T02:00:00Z",
      },
    ],
    page: 0,
    size: 5,
    totalItems: 1,
    totalPages: 1,
  });
  vi.spyOn(grades, "getGradingItemCounts").mockResolvedValue({
    waiting: 1,
    inProgress: 0,
    done: 0,
    total: 1,
  });

  renderWithProviders(<OperationsDashboard permissions={new Set(["GRADING.VIEW"])} />);
  const table = await screen.findByRole("table", { name: "Hồ sơ đang chờ" });
  const link = await within(table).findByRole("link");
  const row = link.closest("tr")!;
  expect(row).toHaveClass("cursor-pointer", "hover:bg-subtle");
  expect(row).not.toHaveAttribute("tabindex");

  const onLinkClick = vi.fn((event: MouseEvent) => event.preventDefault());
  link.addEventListener("click", onLinkClick);

  fireEvent.click(within(row).getByText("Đề HSA Văn 01"));
  expect(onLinkClick).toHaveBeenCalledTimes(1);

  fireEvent.click(within(row).getByText("Đề HSA Văn 01"), { ctrlKey: true });
  expect(openSpy).toHaveBeenCalledWith("/grading/item-42", "_blank", "noopener,noreferrer");
  expect(onLinkClick).toHaveBeenCalledTimes(1);
});
