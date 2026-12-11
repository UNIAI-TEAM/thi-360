import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { OrderDetailView } from "../components/order-detail-view";
import { orderKeys } from "../keys";
import {
  makeOrderDetail,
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

describe("Order review resolve flow (UNI-3216)", () => {
  beforeEach(() => {
    fakeApi.reset();
    resetMockNavigation("/orders/DH-261121-0001", "");
  });

  it("hiện nút Đã xử lý xong khi đơn có cờ, bắt buộc nhập lý do + chứng từ, gửi API và làm mới chi tiết + bộ đếm Cần xử lý", async () => {
    const user = userEvent.setup();
    const sentBodies: Array<Record<string, unknown>> = [];
    let resolved = false;

    const resolvedDetail = makeOrderDetail({
      needsReview: false,
      reviewReason: undefined,
      attentionTypes: [],
      orderHistory: [
        {
          id: "h-resolve-1",
          fromState: "FULFILLED",
          toState: "FULFILLED",
          actor: "ops.recover",
          reason: "ORDER_REVIEW_RESOLVED:VNPAY_IPN_RESPONSE_07:RECON-1211-01",
          at: "2026-12-11T05:00:00Z",
        },
      ],
      auditEvents: [
        {
          id: "a-resolve-1",
          action: "ORDER_REVIEW_RESOLVED",
          actorType: "USER",
          actorUsername: "ops.recover",
          actorRoles: ["ADMIN"],
          module: "commerce",
          outcome: "SUCCESS",
          occurredAt: "2026-12-11T05:00:00Z",
          reason: "Đã kiểm tra sao kê VNPAY khớp giao dịch",
        },
      ],
    });

    fakeApi.get("/api/v1/admin/orders/{code}", () =>
      ok(
        resolved
          ? resolvedDetail
          : makeOrderDetail({
              needsReview: true,
              reviewReason: "VNPAY_IPN_RESPONSE_07",
              attentionTypes: ["NEEDS_REVIEW"],
            }),
      ),
    );
    fakeApi.post("/api/v1/admin/orders/{code}/review/resolve", (call) => {
      sentBodies.push((call.options?.body as Record<string, unknown>) ?? {});
      resolved = true;
      return ok(resolvedDetail);
    });

    const { client } = renderOrdersUi(<OrderDetailView code="DH-261121-0001" />);
    const invalidateSpy = vi.spyOn(client, "invalidateQueries");

    const openBtn = await screen.findByRole("button", { name: "Đã xử lý xong" });
    await user.click(openBtn);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Xác nhận đã xử lý xong")).toBeInTheDocument();

    // Không cho gửi khi để trống chứng từ hoặc lý do.
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận đã xử lý" }));
    expect(within(dialog).getByText("Vui lòng nhập mã đối soát hoặc chứng từ.")).toBeInTheDocument();
    expect(sentBodies).toHaveLength(0);

    await user.type(within(dialog).getByLabelText(/Mã đối soát \/ Chứng từ/), "RECON-1211-01");
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận đã xử lý" }));
    expect(within(dialog).getByText("Vui lòng nhập lý do xử lý.")).toBeInTheDocument();
    expect(sentBodies).toHaveLength(0);

    await user.type(
      within(dialog).getByLabelText(/Lý do xử lý/),
      "Đã kiểm tra sao kê VNPAY khớp giao dịch",
    );
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận đã xử lý" }));

    await waitFor(() => {
      expect(sentBodies).toEqual([
        {
          evidenceRef: "RECON-1211-01",
          reason: "Đã kiểm tra sao kê VNPAY khớp giao dịch",
        },
      ]);
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    // Khối cờ biến mất sau khi giải quyết, và làm mới detail + attention + lists.
    expect(screen.queryByRole("button", { name: "Đã xử lý xong" })).not.toBeInTheDocument();
    expect(screen.queryByText("Đơn hàng cần rà soát")).not.toBeInTheDocument();
    expect(screen.getByText("Xác nhận đã xử lý cờ cần rà soát")).toBeInTheDocument();
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: orderKeys.detail("DH-261121-0001") });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: orderKeys.attention() });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: orderKeys.lists() });
  });

  it("ẩn nút Đã xử lý xong khi thiếu quyền ORDER.RECOVER hoặc khi đơn không có cờ", async () => {
    fakeApi.get("/api/v1/admin/orders/{code}", () =>
      ok(
        makeOrderDetail({
          needsReview: true,
          reviewReason: "DOUBLE_CHARGE_REPLACED_ORDER",
          attentionTypes: ["NEEDS_REVIEW"],
        }),
      ),
    );

    const { unmount } = renderOrdersUi(<OrderDetailView code="DH-261121-0001" />, {
      permissions: ["ORDER.VIEW", "ORDER.REFUND"],
    });

    expect(await screen.findByText("Đơn hàng cần rà soát")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Đã xử lý xong" })).not.toBeInTheDocument();
    unmount();

    fakeApi.reset();
    fakeApi.get("/api/v1/admin/orders/{code}", () =>
      ok(makeOrderDetail({ needsReview: false, reviewReason: undefined, attentionTypes: [] })),
    );
    renderOrdersUi(<OrderDetailView code="DH-261121-0001" />);
    expect(await screen.findByText("Đơn hàng DH-261121-0001")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Đã xử lý xong" })).not.toBeInTheDocument();
  });

  it("xử lý 409 ORDER_REVIEW_NOT_FLAGGED: hiện lỗi dịch, tải lại chi tiết và khóa nút gửi", async () => {
    const user = userEvent.setup();
    let needsReview = true;
    let detailCalls = 0;

    fakeApi.get("/api/v1/admin/orders/{code}", () => {
      detailCalls += 1;
      return ok(
        makeOrderDetail({
          needsReview,
          reviewReason: needsReview ? "VNPAY_IPN_RESPONSE_99" : undefined,
          attentionTypes: needsReview ? ["NEEDS_REVIEW"] : [],
        }),
      );
    });
    fakeApi.post("/api/v1/admin/orders/{code}/review/resolve", () => {
      needsReview = false;
      return fail(409, { code: "ORDER_REVIEW_NOT_FLAGGED", message: "raw conflict" });
    });

    renderOrdersUi(<OrderDetailView code="DH-261121-0001" />);
    await user.click(await screen.findByRole("button", { name: "Đã xử lý xong" }));

    const dialog = await screen.findByRole("dialog");
    const callsBefore409 = detailCalls;
    await user.type(within(dialog).getByLabelText(/Mã đối soát \/ Chứng từ/), "RECON-409");
    await user.type(within(dialog).getByLabelText(/Lý do xử lý/), "Đã kiểm tra xong");
    await user.click(within(dialog).getByRole("button", { name: "Xác nhận đã xử lý" }));

    expect(
      await within(dialog).findByText(
        "Cờ cần rà soát của đơn hàng này đã được xử lý trước đó. Dữ liệu đã được làm mới.",
      ),
    ).toBeInTheDocument();
    expect(dialog.textContent).not.toContain("raw conflict");

    await waitFor(() => {
      expect(detailCalls).toBeGreaterThan(callsBefore409);
      expect(within(dialog).getByRole("button", { name: "Xác nhận đã xử lý" })).toBeDisabled();
    });
  });

  it("chế độ en: hiện nhãn tiếng Anh cho nút và hộp thoại bỏ cờ cần rà soát", async () => {
    const user = userEvent.setup();
    fakeApi.get("/api/v1/admin/orders/{code}", () =>
      ok(
        makeOrderDetail({
          needsReview: true,
          reviewReason: "VNPAY_IPN_RESPONSE_07",
          attentionTypes: ["NEEDS_REVIEW"],
        }),
      ),
    );

    renderOrdersUi(<OrderDetailView code="DH-261121-0001" />, { locale: "en" });
    await user.click(await screen.findByRole("button", { name: "Mark as resolved" }));

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Mark review as resolved")).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/Reconciliation \/ evidence ref/)).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/Resolution reason/)).toBeInTheDocument();
  });
});
