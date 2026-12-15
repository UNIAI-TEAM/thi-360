import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { afterEach, expect, it, vi } from "vitest";
import { getPrincipalGuard } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";
import { createControllableRealtimeHub } from "@/lib/api/realtime-test-helpers";
import { SessionProvider } from "@/features/session/session-provider";
import { AppShell } from "@/features/shell/app-shell";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import * as orderApi from "@/features/orders/api";
import { orderKeys } from "@/features/orders/keys";
import { useAdminOrderAttentionQuery, useAdminOrdersListQuery } from "@/features/orders/queries";
import type { OrdersListQueryParams } from "@/features/orders/types";
import * as gradingApi from "@/features/grading/api";
import { GRADING_QUERY_KEYS } from "@/features/grading/api";
import { useGradingCounts, useGradingItems } from "@/features/grading/queries";
import { DashboardView } from "./dashboard-view";
import { OperationsQueue, useOperationsQueue } from "./operations-queue";
import { PendingCases } from "./pending-cases";

vi.mock("next/navigation", () => ({
  usePathname: () => "/",
}));

const clear = { paidUnfulfilled: 0, lateSuccessPending: 0, paymentUnknownOver24h: 0, duplicateUnrefunded: 0,
  needsReview: 0, refundUnknown: 0, totalAttentionOrders: 0 };
function Queue({ grading = false }: { grading?: boolean }) {
  const queue = useOperationsQueue(true, grading);
  return <OperationsQueue queue={queue} orders grading={grading} />;
}
afterEach(() => {
  vi.restoreAllMocks();
  getPrincipalGuard().reset();
});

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

it("AC-1 & AC-4: tín hiệu ops.queues cập nhật OperationsQueue; 403 phần đơn ẩn số liệu/liên kết đơn hàng và hiện ô từ chối trong khi chấm tự luận vẫn cập nhật; đối chứng 200 -> 503 giữ dữ liệu", async () => {
  const hub = createControllableRealtimeHub("healthy");
  const ordersSpy = vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue({
    ...clear,
    paidUnfulfilled: 4,
    totalAttentionOrders: 4,
  });
  const gradingSpy = vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({
    waiting: 2,
    inProgress: 0,
    done: 0,
    total: 2,
  });
  vi.spyOn(gradingApi, "listGradingItems").mockResolvedValue({
    items: [{ submittedAt: new Date(Date.now() - 10 * 60_000).toISOString() }],
    page: 0,
    size: 1,
    totalItems: 2,
    totalPages: 2,
  });

  renderWithProviders(
    <RealtimeProvider hub={hub}>
      <Queue grading />
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("link", { name: /Đơn chờ cấp quyền.*4/ })).toBeVisible();
  expect(await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*2/ })).toBeVisible();
  expect(hub.listenerCount("ops.queues")).toBeGreaterThanOrEqual(2);

  // Đối chứng 200 -> 503: giữ nguyên dữ liệu đơn hàng cũ và hiện cảnh báo lỗi tải.
  ordersSpy.mockRejectedValueOnce(new ApiStatusError(503));
  act(() => {
    hub.emit("ops.queues");
  });
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(screen.getByRole("link", { name: /Đơn chờ cấp quyền.*4/ })).toBeVisible();

  // 403 trên nguồn đơn hàng: ẩn dòng/số liệu/liên kết đơn hàng, hiện ô từ chối tại chỗ, phần chấm tự luận vẫn cập nhật theo tín hiệu.
  ordersSpy.mockRejectedValue(new ApiStatusError(403, "forbidden", "FORBIDDEN"));
  gradingSpy.mockResolvedValue({ waiting: 7, inProgress: 0, done: 0, total: 7 });
  act(() => {
    hub.emit("ops.queues");
  });
  await waitFor(() => expect(screen.queryByRole("link", { name: /Đơn chờ cấp quyền/ })).toBeNull());
  expect(await screen.findByText("Phần đơn hàng không nằm trong phạm vi quyền")).toBeVisible();
  expect(await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*7/ })).toBeVisible();

  // Lượt sau 503 trên đơn hàng vẫn giữ ẩn đơn hàng.
  ordersSpy.mockRejectedValueOnce(new ApiStatusError(503));
  act(() => {
    hub.emit("ops.queues");
  });
  expect(screen.queryByRole("link", { name: /Đơn chờ cấp quyền/ })).toBeNull();
});

it("AC-1 & AC-4: PendingCases nghe tín hiệu ops.queues và ẩn bảng tại chỗ khi nhận 403", async () => {
  const hub = createControllableRealtimeHub("healthy");
  const listOrdersSpy = vi.spyOn(orderApi, "listAdminOrders").mockResolvedValue({
    items: [
      {
        orderId: "ord-1",
        code: "DH-20261214-001",
        productName: "Gói luyện HSA",
        paidAt: "2026-12-14T01:00:00Z",
        createdAt: "2026-12-14T00:50:00Z",
      },
    ],
    page: 0,
    size: 5,
    totalItems: 1,
    totalPages: 1,
  } as Awaited<ReturnType<typeof orderApi.listAdminOrders>>);

  renderWithProviders(
    <RealtimeProvider hub={hub}>
      <PendingCases orders grading={false} />
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("link", { name: "DH-20261214-001" })).toBeVisible();
  expect(hub.listenerCount("ops.queues")).toBe(1);

  listOrdersSpy.mockResolvedValue({
    items: [
      {
        orderId: "ord-2",
        code: "DH-20261214-002",
        productName: "Gói luyện TSA",
        paidAt: "2026-12-14T02:00:00Z",
        createdAt: "2026-12-14T01:50:00Z",
      },
    ],
    page: 0,
    size: 5,
    totalItems: 1,
    totalPages: 1,
  } as Awaited<ReturnType<typeof orderApi.listAdminOrders>>);
  act(() => {
    hub.emit("ops.queues");
  });
  expect(await screen.findByRole("link", { name: "DH-20261214-002" })).toBeVisible();

  // 403 ẩn bảng & liên kết đơn hàng cũ tại chỗ
  listOrdersSpy.mockRejectedValueOnce(new ApiStatusError(403, "forbidden", "FORBIDDEN"));
  act(() => {
    hub.emit("ops.queues");
  });
  await waitFor(() => expect(screen.queryByRole("link", { name: "DH-20261214-002" })).toBeNull());
  expect(await screen.findByText("Không có quyền xem danh sách việc này")).toBeVisible();
});

it("R1-5 (red-first): oldestGrade 403 rồi grades hồi phục về waiting=0 không bị kẹt thẻ từ chối vĩnh viễn", async () => {
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue(clear);
  const gradesSpy = vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({
    waiting: 2,
    inProgress: 0,
    done: 0,
    total: 2,
  });
  vi.spyOn(gradingApi, "listGradingItems").mockRejectedValue(
    new ApiStatusError(403, "forbidden", "FORBIDDEN"),
  );

  renderWithProviders(<Queue grading />);

  expect(await screen.findByText("Phần chấm tự luận không nằm trong phạm vi quyền")).toBeVisible();

  gradesSpy.mockResolvedValue({
    waiting: 0,
    inProgress: 0,
    done: 0,
    total: 0,
  });
  fireEvent.click(screen.getByRole("button", { name: "Tải lại" }));

  await waitFor(() => expect(gradesSpy).toHaveBeenCalledTimes(2));
  await waitFor(() =>
    expect(screen.queryByText("Phần chấm tự luận không nằm trong phạm vi quyền")).toBeNull(),
  );
  expect(await screen.findByText("Không có việc đang chờ xử lý.")).toBeVisible();
});

it("R1-4: OperationsQueue grading counts 200 -> 403 -> 503 -> 200 ẩn phần chấm độc lập với orders; PendingCases grading 200 -> 403 -> 503 -> 200", async () => {
  const hub = createControllableRealtimeHub("healthy");
  let mode: "ok1" | "403" | "503" | "ok2" = "ok1";
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockResolvedValue({
    ...clear,
    paidUnfulfilled: 2,
    totalAttentionOrders: 2,
  });
  vi.spyOn(gradingApi, "getGradingItemCounts").mockImplementation(async () => {
    if (mode === "403") throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
    if (mode === "503") throw new ApiStatusError(503);
    const waiting = mode === "ok1" ? 4 : 6;
    return { waiting, inProgress: 0, done: 0, total: waiting };
  });
  vi.spyOn(gradingApi, "listGradingItems").mockImplementation(async () => {
    if (mode === "403") throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
    if (mode === "503") throw new ApiStatusError(503);
    const label = mode === "ok1" ? "Đề tự luận 1" : "Đề tự luận 2";
    const total = mode === "ok1" ? 4 : 6;
    return {
      items: [
        {
          itemId: mode === "ok1" ? "g-1" : "g-2",
          examName: label,
          submittedAt: new Date(Date.now() - 10 * 60000).toISOString(),
        },
      ],
      page: 0,
      size: 5,
      totalItems: total,
      totalPages: 1,
    };
  });

  renderWithProviders(
    <RealtimeProvider hub={hub}>
      <Queue grading />
      <PendingCases orders={false} grading />
    </RealtimeProvider>,
  );

  expect(await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*4/ })).toBeVisible();
  expect(await screen.findByText("Đề tự luận 1")).toBeVisible();
  expect(await screen.findByRole("link", { name: /Đơn chờ cấp quyền.*2/ })).toBeVisible();

  // 403 trên cả dashGradingCounts và dashGradingList -> ẩn phần chấm, orders vẫn hiện.
  mode = "403";
  act(() => {
    hub.emit("ops.queues");
  });
  await waitFor(() => expect(screen.queryByRole("link", { name: /Câu tự luận chờ chấm/ })).toBeNull());
  await waitFor(() => expect(screen.queryByText("Đề tự luận 1")).toBeNull());
  expect(await screen.findByText("Phần chấm tự luận không nằm trong phạm vi quyền")).toBeVisible();
  expect(screen.getByRole("link", { name: /Đơn chờ cấp quyền.*2/ })).toBeVisible();

  // 503 kế tiếp vẫn giữ ẩn phần chấm.
  mode = "503";
  act(() => {
    hub.emit("ops.queues");
  });
  await act(async () => {
    await new Promise((r) => setTimeout(r, 15));
  });
  expect(screen.queryByRole("link", { name: /Câu tự luận chờ chấm/ })).toBeNull();
  expect(screen.queryByText("Đề tự luận 1")).toBeNull();

  // 200 mới mở lại phần chấm.
  mode = "ok2";
  act(() => {
    hub.emit("ops.queues");
  });
  expect(await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*6/ })).toBeVisible();
  expect(await screen.findByText("Đề tự luận 2")).toBeVisible();
});

it("R2-2 (red-first): PendingCases Page 1 (200) -> Page 2 (200) -> Page 2 (403) -> quay lại Page 1 (503) vẫn giữ ẩn", async () => {
  let page0Mode: "200" | "503" = "200";
  let page1Mode: "200" | "403" = "200";
  const listOrdersSpy = vi.spyOn(orderApi, "listAdminOrders").mockImplementation(async (params) => {
    if (params.page === 1) {
      if (page1Mode === "403") throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
      return {
        items: [
          {
            orderId: "ord-p2",
            code: "ORD-PAGE-2",
            productName: "Đơn trang 2",
            paidAt: "2026-12-15T01:05:00Z",
            createdAt: "2026-12-15T01:05:00Z",
          },
        ],
        page: 1,
        size: 5,
        totalItems: 8,
        totalPages: 2,
      } as never;
    }
    if (page0Mode === "503") throw new ApiStatusError(503);
    return {
      items: [
        {
          orderId: "ord-p1",
          code: "ORD-PAGE-1-SECRET",
          productName: "Đơn bí mật trang 1",
          paidAt: "2026-12-15T01:00:00Z",
          createdAt: "2026-12-15T01:00:00Z",
        },
      ],
      page: 0,
      size: 5,
      totalItems: 8,
      totalPages: 2,
    } as never;
  });

  vi.spyOn(gradingApi, "listGradingItems").mockResolvedValue({
    items: [],
    page: 0,
    size: 5,
    totalItems: 0,
    totalPages: 0,
  });

  const { client } = renderWithProviders(<PendingCases orders grading />);
  expect(await screen.findByText("ORD-PAGE-1-SECRET")).toBeVisible();

  fireEvent.click(screen.getByRole("button", { name: "Trang 2" }));
  expect(await screen.findByText("ORD-PAGE-2")).toBeVisible();

  page1Mode = "403";
  await act(async () => {
    await client.refetchQueries({ queryKey: ["orders", "list"] });
  });
  await waitFor(() => expect(screen.queryByText("ORD-PAGE-2")).toBeNull());
  expect(await screen.findByText("Không có quyền xem danh sách việc này")).toBeVisible();

  // Quay lại trang 1 của cùng bộ lọc khi GET trả 503 (qua đổi chọn loại hồ sơ rồi quay lại) không được lộ ORD-PAGE-1-SECRET.
  page0Mode = "503";
  fireEvent.click(screen.getByRole("combobox", { name: "Loại hồ sơ" }));
  fireEvent.click(await screen.findByRole("option", { name: "Câu tự luận chờ chấm" }));
  fireEvent.click(screen.getByRole("combobox", { name: "Loại hồ sơ" }));
  fireEvent.click(await screen.findByRole("option", { name: "Đã thu tiền chưa cấp quyền" }));
  await act(async () => {
    await new Promise((r) => setTimeout(r, 20));
  });
  expect(screen.queryByText("ORD-PAGE-1-SECRET")).toBeNull();
  expect(screen.getByText("Không có quyền xem danh sách việc này")).toBeVisible();
  expect(
    client
      .getQueryCache()
      .findAll({ queryKey: ["orders", "list"] })
      .every((q) => q.state.data === undefined),
  ).toBe(true);
  expect(listOrdersSpy).toHaveBeenCalled();
});

it("R3-1 (red-first): mở thẳng / trong <AppShell> thật (Sidebar + DashboardView) vẫn hiện dòng chờ chấm tự luận và làm mới cả hai khóa khi invalidate theo tiền tố", async () => {
  const hub = createControllableRealtimeHub("healthy");
  getPrincipalGuard().reset();

  const countsSpy = vi.spyOn(gradingApi, "getGradingItemCounts").mockResolvedValue({
    waiting: 5,
    inProgress: 0,
    done: 0,
    total: 5,
  });
  vi.spyOn(gradingApi, "listGradingItems").mockResolvedValue({
    items: [
      {
        itemId: "item-shell-1",
        attemptId: "00000000-0000-4000-8000-000000000051",
        examName: "Đề tự luận Shell",
        submittedAt: new Date(Date.now() - 15 * 60_000).toISOString(),
      },
    ],
    page: 0,
    size: 5,
    totalItems: 5,
    totalPages: 1,
  });

  const { client } = renderWithProviders(
    <RealtimeProvider hub={hub}>
      <SessionProvider
        loadSession={async () => ({
          ...TEST_ADMIN_SESSION,
          permissions: ["GRADING.VIEW"],
        })}
      >
        <AppShell>
          <DashboardView />
        </AppShell>
      </SessionProvider>
    </RealtimeProvider>,
  );

  const main = screen.getByRole("main");
  const nav = screen.getByRole("navigation", { name: "Menu chính" });
  expect(await within(main).findByRole("link", { name: /Câu tự luận chờ chấm.*5/ })).toBeVisible();
  expect(within(main).queryByText("Không có việc đang chờ xử lý.")).toBeNull();
  expect(await within(nav).findByText("5")).toBeVisible();

  // invalidateQueries theo tiền tố chung phải làm mới cả Sidebar (useQuery thường) lẫn Dashboard (useGatedQuery).
  countsSpy.mockResolvedValue({ waiting: 8, inProgress: 0, done: 0, total: 8 });
  await act(async () => {
    await client.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
  });
  expect(await within(main).findByRole("link", { name: /Câu tự luận chờ chấm.*8/ })).toBeVisible();
  expect(await within(nav).findByText("8")).toBeVisible();

  // Tín hiệu ops.queues tiếp tục cập nhật OperationsQueue trên Dashboard.
  countsSpy.mockResolvedValue({ waiting: 9, inProgress: 0, done: 0, total: 9 });
  act(() => {
    hub.emit("ops.queues");
  });
  expect(await within(main).findByRole("link", { name: /Câu tự luận chờ chấm.*9/ })).toBeVisible();
});

it("R3-1 (red-first): ghé / rồi gặp 403 hoặc đổi epoch sau đó sang /orders và /grading (useQuery thường) vẫn giữ nguyên dữ liệu 200 OK", async () => {
  const guard = getPrincipalGuard();
  guard.reset();
  guard.bind("APP:staff-r3-1-A");

  const orderListParams: OrdersListQueryParams = {
    attention: "PAID_UNFULFILLED",
    page: 0,
    size: 5,
    q: "",
    examId: "",
    fromDate: "",
    toDate: "",
    paymentStatus: "ALL",
    refundStatus: "ALL",
    paymentMethod: "ALL",
    sort: "paidAt,asc",
  };
  const gradeListParams = { state: "WAITING" as const, page: 0, size: 5 };

  let failDashboard = false;
  vi.spyOn(orderApi, "getAdminOrderAttentionSummary").mockImplementation(async () => {
    if (failDashboard) throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
    return { ...clear, paidUnfulfilled: 3, totalAttentionOrders: 3 };
  });
  vi.spyOn(orderApi, "listAdminOrders").mockImplementation(async () => {
    if (failDashboard) throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
    return {
      items: [
        {
          orderId: "ord-r3-1",
          code: "ORD-R3-1-OK",
          productName: "Gói luyện HSA",
          paidAt: "2026-12-15T01:00:00Z",
          createdAt: "2026-12-15T00:50:00Z",
        },
      ],
      page: 0,
      size: 5,
      totalItems: 1,
      totalPages: 1,
    } as never;
  });
  vi.spyOn(gradingApi, "getGradingItemCounts").mockImplementation(async () => {
    if (failDashboard) throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
    return { waiting: 4, inProgress: 0, done: 0, total: 4 };
  });
  vi.spyOn(gradingApi, "listGradingItems").mockImplementation(async () => {
    if (failDashboard) throw new ApiStatusError(403, "forbidden", "FORBIDDEN");
    return {
      items: [
        {
          itemId: "grade-r3-1",
          attemptId: "00000000-0000-4000-8000-000000000091",
          examName: "Bài chấm R3-1",
          submittedAt: "2026-12-15T01:00:00Z",
        },
      ],
      page: 0,
      size: 5,
      totalItems: 1,
      totalPages: 1,
    };
  });

  function PlainOrdersAndGradingPages() {
    const attention = useAdminOrderAttentionQuery(true);
    const ordersList = useAdminOrdersListQuery(orderListParams);
    const gradingCounts = useGradingCounts({}, { getGradingItemCounts: gradingApi.getGradingItemCounts });
    const gradingList = useGradingItems(gradeListParams, { listGradingItems: gradingApi.listGradingItems });
    return (
      <div>
        <span data-testid="plain-orders-attention">{attention.data?.paidUnfulfilled ?? "MISSING"}</span>
        <span data-testid="plain-orders-list">{ordersList.data?.items[0]?.code ?? "MISSING"}</span>
        <span data-testid="plain-grading-counts">{gradingCounts.data?.waiting ?? "MISSING"}</span>
        <span data-testid="plain-grading-list">{gradingList.data?.items[0]?.examName ?? "MISSING"}</span>
      </div>
    );
  }

  const { client, rerender } = renderWithProviders(
    <>
      <Queue grading />
      <PendingCases orders grading />
    </>,
  );

  expect(await screen.findByRole("link", { name: /Đơn chờ cấp quyền.*3/ })).toBeVisible();
  expect(await screen.findByRole("link", { name: /Câu tự luận chờ chấm.*4/ })).toBeVisible();
  expect(await screen.findByText("ORD-R3-1-OK")).toBeVisible();

  // Kịch bản A: 403 trên Dashboard rồi phục hồi quyền và chuyển sang /orders, /grading dùng useQuery thường.
  failDashboard = true;
  await act(async () => {
    await client.refetchQueries({ queryKey: orderKeys.all });
    await client.refetchQueries({ queryKey: GRADING_QUERY_KEYS.all });
  });
  await waitFor(() => expect(screen.queryByRole("link", { name: /Đơn chờ cấp quyền/ })).toBeNull());
  await waitFor(() => expect(screen.queryByRole("link", { name: /Câu tự luận chờ chấm/ })).toBeNull());

  failDashboard = false;
  rerender(<PlainOrdersAndGradingPages />);
  await waitFor(() => expect(screen.getByTestId("plain-orders-attention")).toHaveTextContent("3"));
  expect(screen.getByTestId("plain-orders-list")).toHaveTextContent("ORD-R3-1-OK");
  expect(screen.getByTestId("plain-grading-counts")).toHaveTextContent("4");
  expect(screen.getByTestId("plain-grading-list")).toHaveTextContent("Bài chấm R3-1");
  expect(client.getQueryData(orderKeys.attention())).toBeDefined();
  expect(client.getQueryData(orderKeys.list(orderListParams))).toBeDefined();
  expect(client.getQueryData(GRADING_QUERY_KEYS.counts({}))).toBeDefined();
  expect(client.getQueryData(GRADING_QUERY_KEYS.list(gradeListParams))).toBeDefined();

  // Kịch bản B: Đổi epoch (bind phiên mới) sau khi đã ghé Dashboard -> /orders & /grading thường trả 200 vẫn không bị xóa trắng.
  act(() => {
    guard.bind("APP:staff-r3-1-B");
  });
  await act(async () => {
    await client.refetchQueries({ queryKey: orderKeys.all });
    await client.refetchQueries({ queryKey: GRADING_QUERY_KEYS.all });
  });
  expect(screen.getByTestId("plain-orders-attention")).toHaveTextContent("3");
  expect(screen.getByTestId("plain-orders-list")).toHaveTextContent("ORD-R3-1-OK");
  expect(screen.getByTestId("plain-grading-counts")).toHaveTextContent("4");
  expect(screen.getByTestId("plain-grading-list")).toHaveTextContent("Bài chấm R3-1");

  // Kịch bản C: invalidateQueries theo tiền tố làm mới cả khóa thường lẫn khóa gated trên Dashboard.
  rerender(
    <>
      <Queue grading />
      <PendingCases orders grading />
      <PlainOrdersAndGradingPages />
    </>,
  );
  await waitFor(() => expect(screen.getByRole("link", { name: /Đơn chờ cấp quyền.*3/ })).toBeVisible());
  await waitFor(() => expect(screen.getByRole("link", { name: /Câu tự luận chờ chấm.*4/ })).toBeVisible());
  const attentionCallsBefore = vi.mocked(orderApi.getAdminOrderAttentionSummary).mock.calls.length;
  const orderListCallsBefore = vi.mocked(orderApi.listAdminOrders).mock.calls.length;
  const gradingListCallsBefore = vi.mocked(gradingApi.listGradingItems).mock.calls.length;
  await act(async () => {
    await client.invalidateQueries({ queryKey: orderKeys.attention() });
    await client.invalidateQueries({ queryKey: orderKeys.lists() });
    await client.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
  });
  expect(vi.mocked(orderApi.getAdminOrderAttentionSummary).mock.calls.length).toBe(
    attentionCallsBefore + 2,
  );
  expect(vi.mocked(orderApi.listAdminOrders).mock.calls.length).toBe(orderListCallsBefore + 2);
  expect(vi.mocked(gradingApi.listGradingItems).mock.calls.length).toBe(
    gradingListCallsBefore + 2,
  );
});
