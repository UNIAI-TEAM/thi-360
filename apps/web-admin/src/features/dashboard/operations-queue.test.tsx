import { screen, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import * as orderApi from "@/features/orders/api";
import * as gradingApi from "@/features/grading/api";
import { OperationsQueue, useOperationsQueue } from "./operations-queue";

const clear = { paidUnfulfilled: 0, lateSuccessPending: 0, paymentUnknownOver24h: 0, duplicateUnrefunded: 0,
  needsReview: 0, refundUnknown: 0, totalAttentionOrders: 0 };
function Queue({ grading = false }: { grading?: boolean }) {
  const queue = useOperationsQueue(true, grading);
  return <OperationsQueue queue={queue} orders grading={grading} />;
}
afterEach(() => vi.restoreAllMocks());

it("shows just actionable orders, with the elapsed time since the actual oldest qualifying payment, not order creation", async () => {
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue({ ...clear, paymentUnknownOver24h: 2, totalAttentionOrders: 2,
    oldestWaitingSince: { paymentUnknownOver24h: new Date(Date.now() - 50 * 3600000).toISOString() } });
  const grades = vi.spyOn(gradingApi, "getGradingItemCounts");
  renderWithProviders(<Queue />);
  const row = await screen.findByRole("link", { name: /Giao dịch treo quá 24 giờ/ });
  expect(row).toHaveAttribute("href", "/orders?attention=PAYMENT_UNKNOWN_OVER_24H");
  expect(row).toHaveTextContent("Chờ lâu nhất 2 ngày");
  expect(screen.getAllByRole("link")).toHaveLength(1);
  expect(grades).not.toHaveBeenCalled();
});

it("shows an empty state only after every permitted source has returned", async () => {
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue(clear);
  vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({ waiting: 0, inProgress: 0, done: 0, total: 0 });
  const list = vi.spyOn(gradingApi, "listGradingItems");
  renderWithProviders(<Queue grading />);
  expect(await screen.findByText("Không có việc đang chờ xử lý.")).toBeVisible();
  expect(list).not.toHaveBeenCalled();
});

it("does not report all clear on a partial failure; keeps available grading work and its filtered destination", async () => {
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockRejectedValue(new Error("service unavailable"));
  vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({ waiting: 3, inProgress: 0, done: 0, total: 3 });
  vi.spyOn(gradingApi, "listGradingItems").mockResolvedValue({
    items: [{ submittedAt: new Date(Date.now() - 12 * 60000).toISOString() }], page: 0, size: 1, totalItems: 3, totalPages: 3,
  });
  renderWithProviders(<Queue grading />);
  const link = await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*12 phút/ });
  expect(link).toHaveAttribute("href", "/grading?state=WAITING");
  expect(within(await screen.findByRole("alert")).getByRole("button")).toBeVisible();
  expect(screen.queryByText("Không có việc đang chờ xử lý.")).toBeNull();
});

it("AC-6: hiển thị số câu tự luận trễ hạn trên ô hàng chờ chấm ở bảng điều khiển", async () => {
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue(clear);
  vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({
    waiting: 3,
    inProgress: 1,
    done: 0,
    total: 4,
    overdue: 1,
    myOverdue: 1,
  });
  vi.spyOn(gradingApi, "listGradingItems").mockResolvedValue({
    items: [{ submittedAt: new Date(Date.now() - 20 * 60000).toISOString() }],
    page: 0,
    size: 1,
    totalItems: 3,
    totalPages: 3,
  });
  renderWithProviders(<Queue grading />);
  const link = await screen.findByRole("link", { name: /Câu tự luận chờ chấm/ });
  expect(link).toHaveAttribute("href", "/grading?state=WAITING");
  expect(within(link).getByText("1 trễ hạn")).toBeInTheDocument();
});

it("AC-6: khi waiting = 0 nhưng vẫn có câu trễ hạn, vẫn hiện dòng dẫn tới /grading?overdue=true", async () => {
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue(clear);
  vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({
    waiting: 0,
    inProgress: 2,
    done: 0,
    total: 2,
    overdue: 2,
    myOverdue: 1,
  });
  renderWithProviders(<Queue grading />);
  const link = await screen.findByRole("link", { name: /Câu tự luận chờ chấm/ });
  expect(link).toHaveAttribute("href", "/grading?overdue=true");
  expect(within(link).getByText("2 trễ hạn")).toBeInTheDocument();
});
