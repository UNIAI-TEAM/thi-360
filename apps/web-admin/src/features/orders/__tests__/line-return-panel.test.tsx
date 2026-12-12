import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

import { installContainerWidth, PHONE_CONTENT_WIDTH } from "@/test/container-width";
import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { LineReturnPanel } from "../components/line-return-panel";
import { OrderDetailView } from "../components/order-detail-view";
import {
  makeLineReturn,
  makeMultiLineOrderDetail,
  makeOrderLine,
  renderOrdersUi,
  resetMockNavigation,
} from "./order-fixtures";

vi.mock("@/lib/api/client", async () => {
  const fake = await import("@/test/fake-api");
  return { createBrowserApiClient: fake.fakeBrowserApiClient };
});
vi.mock("next/navigation", async () => {
  const fixtures = await import("./order-fixtures");
  return fixtures.createNextNavigationMock();
});
withRealApi();

const UUID_REGEX = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;

describe("LineReturnPanel (AC-4, AC-5, AC-6)", () => {
  beforeEach(() => {
    fakeApi.reset();
    resetMockNavigation("/orders/DH-261121-0001", "");
  });

  it("hiện đủ trạng thái, không lộ UUID; WAITING_MANUAL có Ghi hoàn tay và Hủy yêu cầu, REVERSED có Khôi phục lượt, mỗi thao tác qua ConfirmDialog (AC-4)", async () => {
    const user = userEvent.setup();
    const onRecordManualRefund = vi.fn();
    let cancelCall: { id?: string; reason?: string } | undefined;
    let restoreCall: { id?: string; reason?: string } | undefined;

    fakeApi.post("/api/v1/admin/line-returns/{id}/cancel", (call) => {
      const path = (call.options?.params as { path?: { id?: string } })?.path;
      const body = call.options?.body as { reason?: string };
      cancelCall = { id: path?.id, reason: body?.reason };
      return ok(makeLineReturn({ id: path?.id, state: "CANCELLED" }));
    });
    fakeApi.post("/api/v1/admin/line-returns/{id}/restore-attempts", (call) => {
      const path = (call.options?.params as { path?: { id?: string } })?.path;
      const body = call.options?.body as { reason?: string };
      restoreCall = { id: path?.id, reason: body?.reason };
      return ok(
        makeLineReturn({
          id: path?.id,
          state: "REVERSED",
          attemptsRestoredAt: "2026-11-21T06:00:00Z",
        }),
      );
    });

    const line = makeOrderLine({
      id: "019a0000-0000-7000-8000-000000000701",
      productCode: "HSA-TOAN-01",
      productName: "Đề HSA Toán 01",
      returns: [
        makeLineReturn({
          id: "019a0000-0000-7000-8000-000000000801",
          ordinals: [3],
          amountVnd: 80000,
          state: "WAITING_MANUAL",
          decisionId: "019a0000-0000-7000-8000-000000000901",
          createdAt: "2026-11-21T05:00:00Z",
        }),
        makeLineReturn({
          id: "019a0000-0000-7000-8000-000000000802",
          ordinals: [2],
          amountVnd: 80000,
          state: "REVERSED",
          createdAt: "2026-11-21T04:00:00Z",
        }),
        makeLineReturn({
          id: "019a0000-0000-7000-8000-000000000803",
          ordinals: [1],
          amountVnd: 80000,
          state: "COMPLETED",
          createdAt: "2026-11-21T03:00:00Z",
        }),
      ],
    });

    const { container } = renderOrdersUi(
      <LineReturnPanel
        orderCode="DH-261121-0001"
        orderState="FULFILLED"
        lines={[line]}
        canRefund
        onRecordManualRefund={onRecordManualRefund}
      />,
    );

    const table = screen.getByRole("table", { name: "Bảng yêu cầu trả lại đơn vị" });
    expect(within(table).getByText("Chờ hoàn tay")).toBeInTheDocument();
    expect(within(table).getByText("Bị đảo giao dịch")).toBeInTheDocument();
    expect(within(table).getByText("Hoàn tất")).toBeInTheDocument();
    expect(container.textContent).not.toMatch(UUID_REGEX);

    // 1. Ghi hoàn tay -> ConfirmDialog -> onRecordManualRefund
    await user.click(within(table).getByRole("button", { name: "Ghi hoàn tay cho Đề HSA Toán 01" }));
    const manualDialog = await screen.findByRole("dialog");
    expect(within(manualDialog).getByText("Chuyển sang ghi nhận hoàn tay?")).toBeInTheDocument();
    expect(manualDialog.textContent).not.toMatch(UUID_REGEX);
    await user.click(within(manualDialog).getByRole("button", { name: "Mở biểu mẫu hoàn tay" }));
    expect(onRecordManualRefund).toHaveBeenCalledTimes(1);
    expect(onRecordManualRefund.mock.calls[0]?.[0]?.id).toBe(
      "019a0000-0000-7000-8000-000000000801",
    );

    // 2. Hủy yêu cầu -> ConfirmDialog yêu cầu lý do -> POST /cancel
    await user.click(
      within(table).getByRole("button", { name: "Hủy yêu cầu trả lại cho Đề HSA Toán 01" }),
    );
    const cancelDialog = await screen.findByRole("dialog");
    await user.click(within(cancelDialog).getByRole("button", { name: "Xác nhận hủy yêu cầu" }));
    expect(cancelCall).toBeUndefined();
    await user.type(
      within(cancelDialog).getByLabelText(/Lý do hủy yêu cầu/),
      "Khách giữ lại lượt thi",
    );
    await user.click(within(cancelDialog).getByRole("button", { name: "Xác nhận hủy yêu cầu" }));
    await waitFor(() => {
      expect(cancelCall).toEqual({
        id: "019a0000-0000-7000-8000-000000000801",
        reason: "Khách giữ lại lượt thi",
      });
    });

    // 3. Khôi phục lượt -> ConfirmDialog yêu cầu lý do -> POST /restore-attempts
    await user.click(
      within(table).getByRole("button", { name: "Khôi phục lượt cho Đề HSA Toán 01" }),
    );
    const restoreDialog = await screen.findByRole("dialog");
    await user.type(
      within(restoreDialog).getByLabelText(/Lý do khôi phục lượt/),
      "Giao dịch hoàn bị VNPAY đảo 09",
    );
    await user.click(within(restoreDialog).getByRole("button", { name: "Xác nhận khôi phục lượt" }));
    await waitFor(() => {
      expect(restoreCall).toEqual({
        id: "019a0000-0000-7000-8000-000000000802",
        reason: "Giao dịch hoàn bị VNPAY đảo 09",
      });
    });
  });

  describe("permission", () => {
    it("ẩn mọi nút trả lại, hủy và khôi phục khi thiếu ORDER.REFUND; hiện đầy đủ cho quản trị viên nền tảng không vai trò (AC-5)", async () => {
      const detail = makeMultiLineOrderDetail({
        lines: [
          makeOrderLine({
            id: "line-perm-1",
            productName: "Đề HSA Toán 01",
            productCode: "HSA-TOAN-01",
            returns: [
              makeLineReturn({
                id: "ret-wait",
                lineId: "line-perm-1",
                state: "WAITING_MANUAL",
                ordinals: [2],
                amountVnd: 80000,
              }),
              makeLineReturn({
                id: "ret-rev",
                lineId: "line-perm-1",
                state: "REVERSED",
                ordinals: [1],
                amountVnd: 80000,
              }),
            ],
          }),
        ],
      });
      fakeApi.get("/api/v1/admin/orders/{code}", () => ok(detail));

      const { unmount } = renderOrdersUi(<OrderDetailView code="DH-261121-0001" />, {
        permissions: ["ORDER.VIEW"],
        realm: "APP",
      });
      await screen.findByText("Đơn hàng DH-261121-0001");
      expect(screen.queryByRole("button", { name: /Trả lại đơn vị/ })).toBeNull();
      expect(screen.queryByRole("button", { name: /Ghi hoàn tay/ })).toBeNull();
      expect(screen.queryByRole("button", { name: /Hủy yêu cầu/ })).toBeNull();
      expect(screen.queryByRole("button", { name: /Khôi phục lượt/ })).toBeNull();
      unmount();

      // Super admin (platform admin) with empty roles/permissions sees all buttons
      renderOrdersUi(<OrderDetailView code="DH-261121-0001" />, {
        permissions: [],
        realm: "MASTER",
      });
      await screen.findByText("Đơn hàng DH-261121-0001");
      expect(screen.getByRole("button", { name: /Trả lại đơn vị/ })).toBeVisible();
      expect(screen.getByRole("button", { name: /Ghi hoàn tay/ })).toBeVisible();
      expect(screen.getByRole("button", { name: /Hủy yêu cầu/ })).toBeVisible();
      expect(screen.getByRole("button", { name: /Khôi phục lượt/ })).toBeVisible();
    });
  });

  describe("serverErrors", () => {
    it.each([
      [
        "REFUND_UNITS_EXCEED_UNUSED",
        "Số đơn vị yêu cầu trả lại vượt quá số lượt thi chưa sử dụng của dòng này.",
      ],
      [
        "REFUND_BLOCKED_BY_LINE_RETURN",
        "Giao dịch đang bị chặn bởi yêu cầu trả lại đơn vị chưa hoàn tất.",
      ],
    ] as const)("hiện đúng câu lỗi qua orders.errors khi máy chủ trả %s (AC-5)", async (code, expected) => {
      const user = userEvent.setup();
      fakeApi.post("/api/v1/admin/line-returns/{id}/cancel", () =>
        fail(409, { code, message: "raw technical message should never appear" }),
      );

      const line = makeOrderLine({
        productName: "Đề HSA Toán 01",
        returns: [
          makeLineReturn({
            id: "ret-err-1",
            state: "WAITING_MANUAL",
            ordinals: [2],
            amountVnd: 80000,
          }),
        ],
      });

      renderOrdersUi(
        <LineReturnPanel
          orderCode="DH-261121-0001"
          orderState="FULFILLED"
          lines={[line]}
          canRefund
        />,
      );

      await user.click(screen.getByRole("button", { name: /Hủy yêu cầu/ }));
      const dialog = await screen.findByRole("dialog");
      await user.type(within(dialog).getByLabelText(/Lý do hủy yêu cầu/), "Thử hủy");
      await user.click(within(dialog).getByRole("button", { name: "Xác nhận hủy yêu cầu" }));

      expect(await within(dialog).findByRole("alert")).toHaveTextContent(expected);
      expect(dialog.textContent).not.toContain("raw technical message");
    });
  });

  it("đủ 4 trạng thái (đang tải, rỗng, lỗi, dữ liệu), song ngữ en và dạng thẻ 390px (AC-6)", async () => {
    const onRetry = vi.fn();
    const { unmount } = renderOrdersUi(
      <LineReturnPanel orderCode="DH-1" orderState="FULFILLED" lines={[]} canRefund isLoading />,
    );
    expect(screen.getByLabelText("Đang tải yêu cầu trả lại đơn vị...")).toHaveAttribute(
      "aria-busy",
      "true",
    );
    unmount();

    const { unmount: unmountEmpty } = renderOrdersUi(
      <LineReturnPanel orderCode="DH-1" orderState="FULFILLED" lines={[]} canRefund />,
    );
    expect(
      screen.getByText("Chưa có yêu cầu trả lại đơn vị nào cho đơn hàng này."),
    ).toBeInTheDocument();
    unmountEmpty();

    const { unmount: unmountErr } = renderOrdersUi(
      <LineReturnPanel
        orderCode="DH-1"
        orderState="FULFILLED"
        lines={[]}
        canRefund
        isError
        error={new TypeError("Failed to fetch")}
        onRetry={onRetry}
      />,
    );
    expect(screen.getByText("Không tải được yêu cầu trả lại")).toBeInTheDocument();
    unmountErr();

    installContainerWidth(PHONE_CONTENT_WIDTH);
    const line = makeOrderLine({
      productName: "HSA Math Test 01",
      productCode: "HSA-MATH-01",
      returns: [makeLineReturn({ state: "WAITING_MANUAL", ordinals: [1], amountVnd: 80000 })],
    });
    renderOrdersUi(
      <LineReturnPanel orderCode="DH-1" orderState="FULFILLED" lines={[line]} canRefund />,
      { locale: "en" },
    );
    const list = screen.getByRole("list", { name: "Unit return requests table" });
    expect(within(list).getByText("Waiting manual refund")).toBeInTheDocument();
    expect(within(list).getByRole("button", { name: /Record manual refund/ })).toBeVisible();
    expect(within(list).getByRole("button", { name: /Cancel return request/ })).toBeVisible();
  });
});
