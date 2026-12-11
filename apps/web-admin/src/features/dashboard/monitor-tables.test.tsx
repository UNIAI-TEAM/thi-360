import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { DailyReceipts, SubmissionTable } from "./monitor-tables";
import { buildReport, type AttemptDay, type ReceiptDay } from "./report";

it("weights different exams by starts and links to the unsubmitted cohort", () => {
  const exam = (day: string, examId: string, starts: number, submitted: number): AttemptDay => ({
    day, examId, examName: examId, kind: "HSA", starts, submitted,
  });
  const report = buildReport("2026-12-06", 7, [
    exam("2026-12-06", "A", 90, 45), exam("2026-12-03", "B", 10, 10), exam("2026-11-29", "A", 20, 10),
  ], []);
  renderWithProviders(<SubmissionTable status="success" report={report} retry={vi.fn()} />);
  const row = screen.getByRole("row", { name: /HSA/ });
  expect(row).toHaveTextContent("55%");
  expect(row).toHaveTextContent("+5 điểm");
  expect(within(row).getByRole("link")).toHaveAttribute("href",
    "/attempts?from=2026-11-30&to=2026-12-06&kind=HSA&submitted=false");
});

it("compares receipts to the previous calendar day and keeps the period total across pages", async () => {
  const sale = (day: string, amountVnd: number): ReceiptDay =>
    ({ day, productId: "A", productName: "Product", productType: "EXAM", orders: 1, amountVnd });
  const report = buildReport("2026-12-06", 7, [], [sale("2026-12-06", 3000), sale("2026-12-05", 5000), sale("2026-11-30", 4000)]);
  renderWithProviders(<DailyReceipts status="success" report={report} retry={vi.fn()} />);
  expect(screen.getByText("12.000 đ")).toBeVisible();
  expect(screen.getByRole("row", { name: /06\/12\/2026/ })).toHaveTextContent("-2.000 đ");
  await userEvent.click(screen.getByRole("button", { name: /Trang 2/i }));
  expect(screen.getByText("12.000 đ")).toBeVisible();
  expect(screen.getByRole("link", { name: "30/11/2026" })).toHaveAttribute("href",
    "/orders?from=2026-11-30&to=2026-11-30&collected=true&sort=paidAt%2Cdesc");
});
