import { act, screen, waitFor } from "@testing-library/react";
import { useState } from "react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";

import { fail, fakeApi, ok, withRealApi } from "@/test/fake-api";

import { RefundDialog } from "../components/refund-dialog";
import {
  makeLineReturn,
  makeMultiLineOrderDetail,
  makeOrderDetail,
  makePayment,
  makeRefund,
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

const decisionPath = "/api/v1/admin/orders/{code}/payments/{paymentId}/refund-decisions";
const source = {
  id: "019a0000-0000-7000-8000-000000000801",
  sourceType: "VERIFIED_SYSTEM_FAULT",
  sourceCaseId: "019a0000-0000-7000-8000-000000000802",
  ceilingVnd: 299000,
};
const recorded = {
  id: "019a0000-0000-7000-8000-000000000803",
  verifiedClaimId: source.id,
  amountVnd: 299000,
};
async function chooseClaim(user: ReturnType<typeof userEvent.setup>, trigger: HTMLElement) {
  await user.click(trigger);
  await user.click(await screen.findByRole("option", { name: /#1 · Lỗi hệ thống đã xác minh/ }));
}
function verifiedSources(withDecision = false) {
  fakeApi.get(decisionPath, () => ok({
    paymentId: makePayment().id, collectedAmountVnd: 299000, availableAmountVnd: 299000,
    heldAmountVnd: 0, refundedAmountVnd: 0, requiresReconciliation: false,
    claims: [source], decisions: withDecision ? [recorded] : [],
  }));
  fakeApi.post(decisionPath, (call) => ok({
    ...recorded, amountVnd: (call.options?.body as {amountVnd: number}).amountVnd,
  }));
}

describe("RefundDialog (AC-11, AC-12, AC-13, AC-14, AC-16)", () => {
  beforeEach(() => {
    fakeApi.reset();
    verifiedSources();
    resetMockNavigation("/orders/DH-261121-0001", "");
  });

  it("chặn vượt số còn hoàn ở client và xử lý 409 REFUND_AMOUNT_EXCEEDED từ server giữ nguyên dialog (AC-11 vượt số còn hoàn)", async () => {
    const user = userEvent.setup();
    const order = makeOrderDetail();
    const payment = makePayment({
      amountVnd: 300000,
      refundedAmountVnd: 100000,
      refundableAmountVnd: 200000,
    });

    const onOpenChange = vi.fn();
    renderOrdersUi(
      <RefundDialog open onOpenChange={onOpenChange} order={order} payment={payment} />,
    );

    const amountInput = await screen.findByLabelText(/Số tiền hoàn/);
    await user.clear(amountInput);
    await user.type(amountInput, "250000");
    await user.type(screen.getByLabelText("Mã chứng từ nguồn"), "verified-source");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan vuot muc");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));

    expect(
      await screen.findByText("Số tiền hoàn vượt quá số tiền còn có thể hoàn trên giao dịch này."),
    ).toBeInTheDocument();
    expect(onOpenChange).not.toHaveBeenCalledWith(false);

    // Server 409 case
    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", () =>
      fail(409, { code: "REFUND_AMOUNT_EXCEEDED", message: "exceeded" }),
    );
    await user.clear(amountInput);
    await user.type(amountInput, "200000");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    await user.click(screen.getByRole("button", { name: "Gửi yêu cầu hoàn tiền" }));

    expect(
      await screen.findByText("Số tiền hoàn vượt quá hạn mức còn lại có thể hoàn."),
    ).toBeInTheDocument();
    expect(onOpenChange).not.toHaveBeenCalledWith(false);
  });

  it("hiện chế độ UNKNOWN cho phép Tra cứu lại trên VNPAY khi refund UNKNOWN (AC-12 UNKNOWN, R1-22, R1-23, R1-53)", async () => {
    const user = userEvent.setup();
    const queriedIds: string[] = [];
    const unknownRefund = makeRefund({ id: "ref-unknown-1", state: "UNKNOWN" });
    const failedPrior = makeRefund({ id: "ref-failed-prior", kind: "API", state: "FAILED" });
    const payment = makePayment({ refunds: [unknownRefund, failedPrior], refundableAmountVnd: 0 });
    const order = makeOrderDetail({ payments: [payment] });

    fakeApi.post("/api/v1/admin/refunds/{id}/query", (call) => {
      const params = call.options?.params as { path?: { id?: string } } | undefined;
      if (params?.path?.id) queriedIds.push(params.path.id);
      return ok(makeRefund({ id: "ref-unknown-1", state: "SUCCEEDED" }));
    });

    const onOpenChange = vi.fn();
    renderOrdersUi(
      <RefundDialog open onOpenChange={onOpenChange} order={order} payment={payment} />,
    );

    expect(
      await screen.findByText("Xử lý giao dịch hoàn chưa rõ kết quả"),
    ).toBeInTheDocument();
    // AC-12 negative: UNKNOWN must NOT show manual refund radio even when prior FAILED API exists (R1-53)
    expect(screen.queryByRole("radio", { name: /Ghi nhận hoàn tiền thủ công/ })).toBeNull();
    // DialogDescription must exist (R1-66)
    const dialog = screen.getByRole("dialog");
    expect(dialog.getAttribute("aria-describedby")).toBeTruthy();

    await user.click(screen.getByRole("button", { name: "Tra cứu lại trên VNPAY" }));

    await waitFor(() => {
      expect(queriedIds).toEqual(["ref-unknown-1"]);
      expect(onOpenChange).toHaveBeenCalledWith(false);
    });
  });

  it("chống bấm đúp Tra cứu lại VNPAY (chỉ gửi 1 POST) và invalidate chi tiết khi 409 (R1-22, R1-23)", async () => {
    const user = userEvent.setup();
    let queryCalls = 0;
    let releaseQuery: (() => void) | undefined;
    const unknownRefund = makeRefund({ id: "ref-unk-dbl", kind: "API", state: "UNKNOWN" });
    const payment = makePayment({ refunds: [unknownRefund], refundableAmountVnd: 0 });
    const order = makeOrderDetail({ payments: [payment] });

    fakeApi.post("/api/v1/admin/refunds/{id}/query", async () => {
      queryCalls += 1;
      await new Promise<void>((resolve) => {
        releaseQuery = resolve;
      });
      return fail(409, { code: "REFUND_QUERY_NOT_ALLOWED", message: "already resolved" });
    });

    renderOrdersUi(<RefundDialog open onOpenChange={vi.fn()} order={order} payment={payment} />);
    const queryBtn = await screen.findByRole("button", { name: "Tra cứu lại trên VNPAY" });
    await user.click(queryBtn);
    await user.click(queryBtn);
    expect(queryCalls).toBe(1);

    releaseQuery?.();
    expect(
      await screen.findByText("Không thể tra cứu lại yêu cầu hoàn tiền ở trạng thái hiện tại."),
    ).toBeInTheDocument();
  });

  it("mở khóa radio Ghi nhận hoàn thủ công và amountInput từ 0 sau khi đánh dấu thất bại giao dịch UNKNOWN và bắt xác nhận 2 bước (AC-13, AC-14, R1-20, R1-21, R1-53)", async () => {
    const user = userEvent.setup();
    const order = makeOrderDetail();
    const unknownRefund = makeRefund({ id: "ref-unk-2", kind: "API", state: "UNKNOWN" });
    const paymentWithUnknown = makePayment({
      refunds: [unknownRefund],
      refundableAmountVnd: 0,
    });

    let markFailedCalls = 0;
    let markedPayload: Record<string, unknown> | undefined;
    let createPayload: Record<string, unknown> | undefined;

    fakeApi.post("/api/v1/admin/refunds/{id}/mark-failed", (call) => {
      markFailedCalls += 1;
      markedPayload = call.options?.body as Record<string, unknown>;
      return ok(makeRefund({ id: "ref-unk-2", kind: "API", state: "FAILED" }));
    });
    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", (call) => {
      createPayload = call.options?.body as Record<string, unknown>;
      return ok(makeRefund({ id: "ref-man-1", kind: "MANUAL", state: "SUCCEEDED" }));
    });

    const { rerender } = renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={order} payment={paymentWithUnknown} />,
    );

    await user.click(await screen.findByRole("button", { name: "Đánh dấu thất bại thủ công" }));
    // Negative AC-13: blank evidenceRef/reason must block POST /mark-failed (R1-53)
    await user.click(screen.getByRole("button", { name: "Xác nhận đánh dấu thất bại" }));
    expect(screen.getByText("Vui lòng nhập mã đối soát hoặc chứng từ.")).toBeInTheDocument();
    expect(markFailedCalls).toBe(0);

    await user.type(screen.getByLabelText(/Mã đối soát \/ Chứng từ/), "BANK-ERR-01");
    await user.click(screen.getByRole("button", { name: "Xác nhận đánh dấu thất bại" }));
    expect(screen.getByText("Vui lòng nhập lý do hoàn tiền.")).toBeInTheDocument();
    expect(markFailedCalls).toBe(0);

    await user.type(screen.getByLabelText(/Lý do xác nhận thất bại/), "Merchant portal báo lỗi 99");
    await user.click(screen.getByRole("button", { name: "Xác nhận đánh dấu thất bại" }));

    await waitFor(() => {
      expect(markedPayload).toEqual({
        evidenceRef: "BANK-ERR-01",
        reason: "Merchant portal báo lỗi 99",
      });
    });

    // Simulate invalidated query returning payment with FAILED API refund and unlocked refundableAmountVnd (R1-20, R1-21)
    const paymentAfterMarkFailed = makePayment({
      refunds: [Object.assign(makeRefund({ id: "ref-unk-2", kind: "API", state: "FAILED", decisionId: recorded.id }), { verifiedGatewayDecline: true })],
      refundableAmountVnd: 299000,
    });
    verifiedSources(true);
    rerender(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={{ ...order, payments: [paymentAfterMarkFailed] }}
        payment={paymentAfterMarkFailed}
      />,
    );

    const amountInput = await screen.findByLabelText(/Số tiền hoàn/);
    expect(amountInput).toHaveValue("299000");

    const manualRadio = await screen.findByRole("radio", { name: /Ghi nhận hoàn tiền thủ công/ });
    expect(manualRadio).toBeDisabled();
    await chooseClaim(user, screen.getByLabelText("Căn cứ đã đối chiếu"));
    expect(manualRadio).toBeEnabled();
    await user.click(manualRadio);

    // Negative AC-14: blank externalRef blocks Step 2 (R1-53)
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Chuyen khoan thu cong cho khach");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    expect(
      screen.getByText("Vui lòng nhập mã chứng từ hoặc mã tham chiếu chuyển khoản."),
    ).toBeInTheDocument();
    expect(screen.queryByText("Xác nhận lại thao tác ghi nhận hoàn thủ công")).toBeNull();

    await user.type(screen.getByLabelText(/Mã tham chiếu giao dịch hoàn ngoài hệ thống/), "VCB-889900");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));

    const step2Heading = await screen.findByText("Xác nhận lại thao tác ghi nhận hoàn thủ công");
    expect(step2Heading).toBeInTheDocument();
    expect(document.activeElement).toBe(step2Heading);

    await user.click(screen.getByRole("button", { name: "Xác nhận ghi nhận hoàn thủ công" }));

    await waitFor(() => {
      expect(createPayload).toMatchObject({
        amountVnd: 299000,
        kind: "MANUAL",
        decisionId: recorded.id,
        confirmManualSettlement: true,
        externalRef: "VCB-889900",
        reason: "Chuyen khoan thu cong cho khach",
      });
    });
  });

  it("chặn API khi chưa có căn cứ xác minh với 0 lệnh hoàn, và quay lại Step 1 khi Step 2 trả 422 (R1-8, R1-9, R1-37, R1-40, R1-53, R1-66)", async () => {
    const user = userEvent.setup();
    let postCalls = 0;
    const paymentWithFailedApi = makePayment({
      refunds: [Object.assign(makeRefund({ id: "ref-fail-1", kind: "API", state: "FAILED", decisionId: recorded.id }), { verifiedGatewayDecline: true })],
      refundableAmountVnd: 299000,
    });

    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", () => {
      postCalls += 1;
      return fail(422, { code: "REFUND_SYSTEM_ERROR_NOT_VERIFIED", message: "not verified" });
    });

    verifiedSources(true);
    // First verify manual radio is disabled when no FAILED API refund exists (AC-14 negative)
    const { unmount } = renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail()}
        payment={makePayment({ refunds: [], refundableAmountVnd: 299000 })}
      />,
    );
    expect(
      await screen.findByRole("radio", { name: /Ghi nhận hoàn tiền thủ công/ }),
    ).toBeDisabled();
    unmount();

    renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [paymentWithFailedApi] })}
        payment={paymentWithFailedApi}
      />,
    );

    const dialog = await screen.findByRole("dialog");
    expect(dialog.getAttribute("aria-describedby")).toBeTruthy();

    // An operator confirmation alone cannot replace a verified source.
    await user.type(await screen.findByLabelText(/Lý do hoàn tiền/), "Loi he thong");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    expect(
      screen.getByText("Chọn căn cứ hoặc nhập mã chứng từ đã đối chiếu."),
    ).toBeInTheDocument();
    expect(postCalls).toBe(0);
    expect(document.activeElement).toBe(screen.getByLabelText("Căn cứ đã đối chiếu"));
    await chooseClaim(user, screen.getByLabelText("Căn cứ đã đối chiếu"));

    // ArrowRight radio keyboard navigation moves focus to MANUAL radio (R1-37, R1-38, R1-40)
    const apiRadio = screen.getByRole("radio", { name: /Hoàn tiền tự động qua VNPAY/ });
    const manualRadio = screen.getByRole("radio", { name: /Ghi nhận hoàn tiền thủ công/ });
    expect(apiRadio.querySelector("svg")).not.toBeNull();
    apiRadio.focus();
    await user.keyboard("{ArrowRight}");
    expect(document.activeElement).toBe(manualRadio);
    expect(manualRadio).toHaveAttribute("aria-checked", "true");
    expect(manualRadio.querySelector("svg")).not.toBeNull();

    // The selected decision still needs an external reference for MANUAL.
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    expect(screen.queryByText("Xác nhận lại thao tác ghi nhận hoàn thủ công")).toBeNull();
    expect(postCalls).toBe(0);
    await user.type(screen.getByLabelText(/Mã tham chiếu giao dịch hoàn ngoài hệ thống/), "VCB-01");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    expect(
      await screen.findByText("Xác nhận lại thao tác ghi nhận hoàn thủ công"),
    ).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Xác nhận ghi nhận hoàn thủ công" }));
    expect(
      await screen.findByText("Cần quyết định hoàn tiền đã duyệt từ căn cứ đã kiểm chứng trước khi hoàn tiền."),
    ).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Kiểm tra quyết định" })).toBeInTheDocument();
    expect(screen.getByText("Chọn căn cứ hoặc nhập mã chứng từ đã đối chiếu.")).toBeInTheDocument();
    await waitFor(() => expect(document.activeElement).toBe(screen.getByLabelText("Căn cứ đã đối chiếu")));
    expect(postCalls).toBe(1);
  });

  async function reviewDocument(user: ReturnType<typeof userEvent.setup>, amount?: string) {
    renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={makeOrderDetail()}
        payment={makePayment({ refunds: [], refundableAmountVnd: 299000 })} />,
    );
    const amountInput = await screen.findByLabelText(/Số tiền hoàn/);
    if (amount) {
      await user.clear(amountInput);
      await user.type(amountInput, amount);
    }
    await user.type(screen.getByLabelText("Mã chứng từ nguồn"), "verified-source");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan do loi he thong");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
  }

  it.each([
    ["REFUND_CLAIM_NOT_VERIFIED", "Căn cứ hoặc chứng từ chưa được xác minh cho lần thu này.", "Căn cứ đã đối chiếu", "Chọn căn cứ hoặc nhập mã chứng từ đã đối chiếu."],
    ["REFUND_DECISION_MISMATCH", "Căn cứ này đã có quyết định với số tiền hoặc quyết định trước khác. Dữ liệu đã được làm mới.", /Số tiền hoàn/, "Số tiền khác với quyết định đã ghi cho căn cứ này."],
    ["REFUND_PREVIOUS_DECISION_REQUIRED", "Cần chọn đúng quyết định trước của lần thu này.", "Quyết định trước của lần thu", "Chọn quyết định trước đã hoàn tất của lần thu này."],
    ["REFUND_PREVIOUS_DECISION_UNSETTLED", "Quyết định trước chưa có lệnh hoàn thành công hoặc bị từ chối đã xác minh.", "Quyết định trước của lần thu", "Chọn quyết định trước đã hoàn tất của lần thu này."],
  ] as const)("lỗi duyệt quyết định %s đánh dấu và focus đúng trường", async (code, message, field, fieldError) => {
    const user = userEvent.setup();
    verifiedSources(true);
    fakeApi.post(decisionPath, () => fail(409, { code, message: "raw" }));
    await reviewDocument(user);

    expect(await screen.findByText(message)).toBeInTheDocument();
    expect(screen.getByText(fieldError)).toBeInTheDocument();
    await waitFor(() => expect(document.activeElement).toBe(screen.getByLabelText(field)));
    expect(screen.queryByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeNull();
  });

  it("lỗi quyết định trước khi chưa có ô chọn quyết định trước thì đánh dấu căn cứ", async () => {
    const user = userEvent.setup();
    fakeApi.post(decisionPath, () => fail(409, { code: "REFUND_PREVIOUS_DECISION_REQUIRED", message: "raw" }));
    await reviewDocument(user);

    expect(await screen.findByText("Cần chọn đúng quyết định trước của lần thu này.")).toBeInTheDocument();
    expect(screen.queryByLabelText("Quyết định trước của lần thu")).toBeNull();
    expect(screen.getByText("Chọn căn cứ hoặc nhập mã chứng từ đã đối chiếu.")).toBeInTheDocument();
    await waitFor(() => expect(document.activeElement).toBe(screen.getByLabelText("Căn cứ đã đối chiếu")));
  });

  it("vẫn gửi đúng quyết định đã duyệt khi đọc lại căn cứ sau duyệt bị lỗi", async () => {
    const user = userEvent.setup();
    let reads = 0;
    let createPayload: Record<string, unknown> | undefined;
    fakeApi.get(decisionPath, () => {
      reads += 1;
      return reads === 1 ? ok({
        paymentId: makePayment().id, availableAmountVnd: 299000, heldAmountVnd: 0,
        requiresReconciliation: false, claims: [source], decisions: [],
      }) : fail(500, { code: "INTERNAL_ERROR", message: "down" });
    });
    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", (call) => {
      createPayload = call.options?.body as Record<string, unknown>;
      return ok(makeRefund());
    });
    await reviewDocument(user, "150000");
    await waitFor(() => expect(reads).toBe(2));

    // Step 1 would only show the unavailable panel, so Back stays off until the source reads again.
    expect(screen.getByRole("button", { name: "Quay lại" })).toBeDisabled();
    await user.click(await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" }));
    await waitFor(() => expect(createPayload).toMatchObject({
      amountVnd: 150000, kind: "API", decisionId: recorded.id, reason: "Hoan do loi he thong",
    }));
  });

  it("cho thử đọc lại căn cứ ngay trên bước xác nhận khi lần đọc lại sau duyệt lỗi", async () => {
    const user = userEvent.setup();
    let reads = 0;
    fakeApi.get(decisionPath, () => {
      reads += 1;
      return reads === 2 ? fail(500, { code: "INTERNAL_ERROR", message: "down" }) : ok({
        paymentId: makePayment().id, availableAmountVnd: 299000, heldAmountVnd: 0,
        requiresReconciliation: false, claims: [source], decisions: [],
      });
    });
    await reviewDocument(user);
    expect(await screen.findByText("Chưa đọc lại được căn cứ. Quyết định đã duyệt vẫn được giữ.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Quay lại" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeEnabled();

    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(screen.queryByText("Chưa đọc lại được căn cứ. Quyết định đã duyệt vẫn được giữ.")).toBeNull());
    expect(reads).toBe(3);
    expect(screen.getByRole("button", { name: "Quay lại" })).toBeEnabled();
  });

  it("bỏ quyết định đã duyệt khi số còn hoàn giảm hoặc giao dịch bị chặn rồi mở lại", async () => {
    const user = userEvent.setup();
    const order = makeOrderDetail();
    let setRefundable: (value: number) => void = () => {};
    function Harness() {
      const [refundableAmountVnd, set] = useState(299000);
      setRefundable = set;
      return <RefundDialog open onOpenChange={vi.fn()} order={order} payment={makePayment({ refunds: [], refundableAmountVnd })} />;
    }
    renderOrdersUi(<Harness />);
    const refundable = (value: number) => act(() => setRefundable(value));
    const fill = async () => {
      await user.type(await screen.findByLabelText("Mã chứng từ nguồn"), "verified-source");
      await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan do loi he thong");
      await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
      await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" });
    };
    await fill();

    // Another admin refunded part of it: the approved 299000 no longer fits.
    await refundable(100000);
    expect(await screen.findByText("Số tiền hoàn vượt quá số tiền còn có thể hoàn trên giao dịch này.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeNull();
    await waitFor(() => expect(document.activeElement).toBe(screen.getByLabelText(/Số tiền hoàn/)));

    // Blocked and then unblocked again: the old approval must not come back.
    await refundable(299000);
    await user.clear(screen.getByLabelText(/Số tiền hoàn/));
    await user.type(screen.getByLabelText(/Số tiền hoàn/), "299000");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" });
    await refundable(0);
    expect(await screen.findByText("Giao dịch không còn số dư để hoàn")).toBeInTheDocument();
    await refundable(299000);
    expect(await screen.findByRole("button", { name: "Kiểm tra quyết định" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeNull();
  });

  it("chặn bước xác nhận khi dữ liệu đọc lại sau duyệt báo cần đối soát", async () => {
    const user = userEvent.setup();
    let reads = 0;
    fakeApi.get(decisionPath, () => {
      reads += 1;
      return ok({
        paymentId: makePayment().id, availableAmountVnd: 299000, heldAmountVnd: 0,
        requiresReconciliation: reads > 1, claims: [source], decisions: [],
      });
    });
    await reviewDocument(user);
    expect(await screen.findByText("Đang đối soát lần thu. Chỉ tra các lệnh đã có.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeNull();
  });

  it.each([
    ["REFUND_RECONCILIATION_REQUIRED", "Lần thu đang cần đối soát nguồn. Chưa thể duyệt quyết định hoàn tiền."],
    ["REFUND_CLAIM_AMBIGUOUS", "Chứng từ trỏ tới căn cứ có số liệu không thống nhất. Cần đối soát trước khi hoàn tiền."],
  ] as const)("lỗi duyệt quyết định %s hiện thông báo riêng", async (code, message) => {
    const user = userEvent.setup();
    fakeApi.post(decisionPath, () => fail(409, { code, message: "raw" }));
    await reviewDocument(user);
    expect(await screen.findByText(message)).toBeInTheDocument();
  });

  it("đọc lại căn cứ sau khi duyệt quyết định để quay lại không gửi lệch quyết định đã ghi", async () => {
    const user = userEvent.setup();
    let reads = 0;
    fakeApi.get(decisionPath, () => {
      reads += 1;
      return ok({
        paymentId: makePayment().id, availableAmountVnd: 299000, heldAmountVnd: 0,
        requiresReconciliation: false, claims: [source], decisions: reads > 1 ? [recorded] : [],
      });
    });
    renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={makeOrderDetail()}
        payment={makePayment({ refunds: [], refundableAmountVnd: 299000 })} />,
    );
    await chooseClaim(user, await screen.findByLabelText("Căn cứ đã đối chiếu"));
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan do loi he thong");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" });
    await waitFor(() => expect(reads).toBe(2));

    await user.click(screen.getByRole("button", { name: "Quay lại" }));
    expect(await screen.findByLabelText(/Số tiền hoàn/)).toHaveAttribute("readonly");
  });

  it("coi availableAmountVnd thiếu là chưa rõ và dùng số còn hoàn của giao dịch", async () => {
    const user = userEvent.setup();
    fakeApi.get(decisionPath, () => ok({
      paymentId: makePayment().id, heldAmountVnd: 0, requiresReconciliation: false,
      claims: [source], decisions: [],
    }));
    renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={makeOrderDetail()}
        payment={makePayment({ refunds: [], refundableAmountVnd: 299000 })} />,
    );
    await chooseClaim(user, await screen.findByLabelText("Căn cứ đã đối chiếu"));
    expect(screen.getByLabelText(/Số tiền hoàn/)).toHaveValue("299000");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan do loi he thong");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    expect(await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeInTheDocument();
    expect(screen.queryByText("Số tiền hoàn vượt quá số tiền còn có thể hoàn trên giao dịch này.")).toBeNull();
  });

  it("hiện chế độ PROCESSING chỉ cho Tra cứu lại VNPAY (không Đánh dấu thất bại, không form hoàn) và chặn khi số còn hoàn = 0 (R1-7, R1-24)", async () => {
    const user = userEvent.setup();
    let queriedId = "";
    fakeApi.post("/api/v1/admin/refunds/{id}/query", (call) => {
      const params = call.options?.params as { path?: { id?: string } } | undefined;
      queriedId = params?.path?.id ?? "";
      return ok(makeRefund({ id: "ref-proc-1", state: "PROCESSING" }));
    });

    const procPayment = makePayment({
      refunds: [makeRefund({ id: "ref-proc-1", kind: "API", state: "PROCESSING" })],
      refundableAmountVnd: 0,
    });
    const { unmount } = renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [procPayment] })}
        payment={procPayment}
      />,
    );

    expect(await screen.findByText("Theo dõi yêu cầu hoàn tiền đang xử lý")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Đánh dấu thất bại thủ công" })).toBeNull();
    expect(screen.queryByLabelText(/Số tiền hoàn/)).toBeNull();

    await user.click(screen.getByRole("button", { name: "Tra cứu lại trên VNPAY" }));
    await waitFor(() => {
      expect(queriedId).toBe("ref-proc-1");
    });
    unmount();

    // refundableAmountVnd === 0 with no active refund must show non-submittable notice
    const zeroPayment = makePayment({ refunds: [], refundableAmountVnd: 0, refundedAmountVnd: 299000 });
    renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [zeroPayment] })}
        payment={zeroPayment}
      />,
    );
    expect(await screen.findByText("Giao dịch không còn số dư để hoàn")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeNull();
  });

  it("chỉ gửi 1 request khi bấm đúp nhanh và giữ cùng khóa Idempotency-Key khi thử lại cùng nội dung (AC-16 một khóa idempotency)", async () => {
    const user = userEvent.setup();
    const capturedKeys: string[] = [];
    let releaseFirst: (() => void) | undefined;

    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", async (call) => {
      const params = call.options?.params as { header?: Record<string, string> } | undefined;
      capturedKeys.push(params?.header?.["Idempotency-Key"] ?? "");
      if (capturedKeys.length === 1) {
        await new Promise<void>((resolve) => {
          releaseFirst = resolve;
        });
        return fail(500, { code: "INTERNAL_ERROR", message: "transient" });
      }
      return ok(makeRefund());
    });

    const onOpenChange = vi.fn();
    renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={onOpenChange}
        order={makeOrderDetail()}
        payment={makePayment({ refundableAmountVnd: 299000 })}
      />,
    );

    await user.type(await screen.findByLabelText("Mã chứng từ nguồn"), "verified-source");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan do loi he thong");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    const submitBtn = screen.getByRole("button", { name: "Gửi yêu cầu hoàn tiền" });

    // Rapid double click while first request is still in-flight must only send once
    await user.click(submitBtn);
    await user.click(submitBtn);
    expect(capturedKeys).toHaveLength(1);

    releaseFirst?.();
    await screen.findByText(/Hệ thống gặp sự cố tạm thời/);

    // Retry with identical payload must reuse exact same Idempotency-Key
    await user.click(submitBtn);

    await waitFor(() => {
      expect(capturedKeys).toHaveLength(2);
      expect(capturedKeys[0]).toBeTruthy();
      expect(capturedKeys[0]).toBe(capturedKeys[1]);
    });
  });

  it("hiển thị số đang giữ 30.000 và khả dụng 0 khi đã duyệt quyết định chưa gửi lệnh nhưng vẫn cho gửi lệnh cho quyết định đó", async () => {
    const user = userEvent.setup();
    const claim30k = {
      id: "019a0000-0000-7000-8000-000000000831",
      sourceType: "EXCESS_COLLECTION",
      sourceCaseId: "019a0000-0000-7000-8000-000000000832",
      ceilingVnd: 30000,
    };
    const claim20k = {
      id: "019a0000-0000-7000-8000-000000000833",
      sourceType: "VERIFIED_SYSTEM_FAULT",
      sourceCaseId: "019a0000-0000-7000-8000-000000000834",
      ceilingVnd: 20000,
    };
    const decision30k = {
      id: "019a0000-0000-7000-8000-000000000835",
      verifiedClaimId: claim30k.id,
      amountVnd: 30000,
    };
    let createdPayload: Record<string, unknown> | undefined;

    fakeApi.get(decisionPath, () =>
      ok({
        paymentId: makePayment().id,
        collectedAmountVnd: 120000,
        refundedAmountVnd: 0,
        heldAmountVnd: 30000,
        availableAmountVnd: 0,
        requiresReconciliation: false,
        claims: [claim30k, claim20k],
        decisions: [decision30k],
      }),
    );
    fakeApi.post(decisionPath, () => ok(decision30k));
    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", (call) => {
      createdPayload = call.options?.body as Record<string, unknown>;
      return ok(makeRefund({ amountVnd: 30000, decisionId: decision30k.id }));
    });

    const payment = makePayment({
      amountVnd: 120000,
      refundedAmountVnd: 0,
      refundableAmountVnd: 120000,
    });
    renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={makeOrderDetail({ payments: [payment] })} payment={payment} />,
    );

    expect(await screen.findByText(/Đang giữ:\s*30\.000/)).toBeInTheDocument();
    expect(screen.getByText("Còn có thể hoàn").nextElementSibling).toHaveTextContent(/0\s*đ/);

    // Chọn đúng căn cứ đã duyệt 30.000 -> vẫn cho qua bước 2 và gửi lệnh hoàn cho quyết định đã duyệt.
    await user.click(screen.getByLabelText("Căn cứ đã đối chiếu"));
    await user.click(await screen.findByRole("option", { name: /#1 · Thu thừa · 30\.000 đ/ }));
    expect(screen.getByLabelText(/Số tiền hoàn/)).toHaveValue("30000");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Gui lenh cho quyet dinh da duyet");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));
    await user.click(await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" }));

    await waitFor(() => {
      expect(createdPayload).toMatchObject({
        amountVnd: 30000,
        kind: "API",
        decisionId: decision30k.id,
      });
    });
  });

  it("khi đang giữ 30.000, khả dụng 0 và đã có decisions: nhập mã chứng từ với số tiền 30.000 vẫn gửi POST refund-decisions (T12 R1-6)", async () => {
    const user = userEvent.setup();
    const decision30k = { id: "decision-30k", verifiedClaimId: "claim-30k", amountVnd: 30000 };
    let decisionPayload: Record<string, unknown> | undefined;

    fakeApi.get(decisionPath, () =>
      ok({
        paymentId: makePayment().id,
        collectedAmountVnd: 120000,
        refundedAmountVnd: 0,
        heldAmountVnd: 30000,
        availableAmountVnd: 0,
        requiresReconciliation: false,
        claims: [],
        decisions: [decision30k],
      }),
    );
    fakeApi.post(decisionPath, (call) => {
      decisionPayload = call.options?.body as Record<string, unknown>;
      return ok(decision30k);
    });

    const payment = makePayment({
      amountVnd: 120000,
      refundedAmountVnd: 0,
      refundableAmountVnd: 120000,
    });
    renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={makeOrderDetail({ payments: [payment] })} payment={payment} />,
    );

    const documentInput = await screen.findByLabelText("Mã chứng từ nguồn");
    const amountInput = screen.getByLabelText(/Số tiền hoàn/);
    await user.clear(amountInput);
    await user.type(amountInput, "30000");
    await user.type(documentInput, "DOC-SHARED-30K");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Đối chiếu quyết định đang giữ qua mã chứng từ");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));

    await waitFor(() => {
      expect(decisionPayload).toMatchObject({
        sourceCaseId: "DOC-SHARED-30K",
        amountVnd: 30000,
        reason: "Đối chiếu quyết định đang giữ qua mã chứng từ",
      });
    });
  });

  it("khi không có decisions và khả dụng 0: nhập mã chứng từ vẫn báo amountExceeded và không gửi POST refund-decisions (T12 R1-6)", async () => {
    const user = userEvent.setup();
    let postCalls = 0;

    fakeApi.get(decisionPath, () =>
      ok({
        paymentId: makePayment().id,
        collectedAmountVnd: 120000,
        refundedAmountVnd: 0,
        heldAmountVnd: 0,
        availableAmountVnd: 0,
        requiresReconciliation: false,
        claims: [],
        decisions: [],
      }),
    );
    fakeApi.post(decisionPath, () => {
      postCalls += 1;
      return ok({ id: "should-not-happen", amountVnd: 30000 });
    });

    const payment = makePayment({
      amountVnd: 120000,
      refundedAmountVnd: 0,
      refundableAmountVnd: 120000,
    });
    renderOrdersUi(
      <RefundDialog open onOpenChange={vi.fn()} order={makeOrderDetail({ payments: [payment] })} payment={payment} />,
    );

    const documentInput = await screen.findByLabelText("Mã chứng từ nguồn");
    const amountInput = screen.getByLabelText(/Số tiền hoàn/);
    await user.clear(amountInput);
    await user.type(amountInput, "30000");
    await user.type(documentInput, "DOC-NEW-30K");
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Thử gửi khi không còn hạn mức khả dụng");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));

    expect(
      await screen.findByText("Số tiền hoàn vượt quá số tiền còn có thể hoàn trên giao dịch này."),
    ).toBeInTheDocument();
    expect(postCalls).toBe(0);
  });

  describe("lineReturn", () => {
    it("chọn dòng, dùng QuantityStepper, lấy báo giá từ return-quote, bắt buộc lý do và gửi kèm Idempotency-Key (T12 AC-3)", async () => {
      const user = userEvent.setup();
      const order = makeMultiLineOrderDetail();
      const lineA = order.lines[0]!;
      const payment = order.payments[0]!;

      fakeApi.get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote", (call) => {
        const query = (call.options?.params as { query?: { units?: number } })?.query;
        const units = query?.units ?? 1;
        return ok({
          maxUnits: 2,
          ordinals: units === 2 ? [2, 1] : [2],
          amountVnd: units === 2 ? 149565 : 74783,
          blockedBy: null,
        });
      });

      let postCalls = 0;
      let lastBody: Record<string, unknown> | undefined;
      let lastIdempotencyKey: string | undefined;
      fakeApi.post("/api/v1/admin/orders/{code}/lines/{lineId}/returns", (call) => {
        postCalls += 1;
        lastBody = call.options?.body as Record<string, unknown>;
        const headers = (call.options?.params as { header?: Record<string, string> })?.header;
        lastIdempotencyKey = headers?.["Idempotency-Key"];
        return ok(
          makeLineReturn({
            lineId: lineA.id,
            ordinals: [2, 1],
            amountVnd: 149565,
            state: "COMPLETED",
          }),
        );
      });

      const onOpenChange = vi.fn();
      renderOrdersUi(
        <RefundDialog
          open
          onOpenChange={onOpenChange}
          order={order}
          payment={payment}
          initialMode="LINE_RETURN"
          initialLineId={lineA.id}
        />,
      );

      expect(await screen.findByText("Có thể trả tối đa 2")).toBeInTheDocument();
      expect(screen.getByText("74.783 đ")).toBeInTheDocument();

      await user.click(screen.getByRole("button", { name: "Tăng số lượng" }));
      expect(await screen.findByText("149.565 đ")).toBeInTheDocument();

      // Blank reason must block POST and show validation error
      await user.click(screen.getByRole("button", { name: "Xác nhận trả lại" }));
      expect(await screen.findByText("Vui lòng nhập lý do trả lại.")).toBeInTheDocument();
      expect(postCalls).toBe(0);

      await user.type(screen.getByLabelText(/Lý do trả lại/), "Học viên chưa dùng lượt, hoàn 2 đơn vị");
      await user.click(screen.getByRole("button", { name: "Xác nhận trả lại" }));

      await waitFor(() => {
        expect(postCalls).toBe(1);
        expect(lastBody).toEqual({
          units: 2,
          reason: "Học viên chưa dùng lượt, hoàn 2 đơn vị",
        });
        expect(lastIdempotencyKey).toBeTruthy();
        expect(onOpenChange).toHaveBeenCalledWith(false);
      });
    });

    it("ĐT 41: khi return-quote trả maxUnits = 0 thì hiện 'Có thể trả tối đa 0' và khóa nút xác nhận (T12 AC-3)", async () => {
      const order = makeMultiLineOrderDetail();
      const lineA = order.lines[0]!;

      fakeApi.get("/api/v1/admin/orders/{code}/lines/{lineId}/return-quote", () =>
        ok({
          maxUnits: 0,
          ordinals: [],
          amountVnd: 0,
          blockedBy: "REFUND_UNITS_EXCEED_UNUSED",
        }),
      );

      renderOrdersUi(
        <RefundDialog
          open
          onOpenChange={vi.fn()}
          order={order}
          payment={order.payments[0]}
          initialMode="LINE_RETURN"
          initialLineId={lineA.id}
        />,
      );

      expect(await screen.findByText("Có thể trả tối đa 0")).toBeInTheDocument();
      expect(
        screen.getByText(
          "Số lượng yêu cầu trả lại vượt quá số lượt thi chưa sử dụng của dòng này.",
        ),
      ).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Xác nhận trả lại" })).toBeDisabled();
    });
  });

  it("không hiện UUID của refund hay decision trong hộp thoại hoàn tiền (UNI-3380)", async () => {
    const user = userEvent.setup();
    const uuidPattern = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
    const unknownUuid = "019a0000-0000-7000-8000-000000000411";
    const decisionUuid = "019a0000-0000-7000-8000-000000000422";
    const refundUuid = "019a0000-0000-7000-8000-000000000433";

    const unknownRefund = makeRefund({
      id: unknownUuid,
      state: "UNKNOWN",
      paymentTxnRef: "TXN-UNK-01",
    });
    const paymentWithUnknown = makePayment({
      refunds: [unknownRefund],
      refundableAmountVnd: 0,
    });

    const { unmount } = renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [paymentWithUnknown] })}
        payment={paymentWithUnknown}
      />,
    );

    const unknownDialog = await screen.findByRole("dialog");
    expect(unknownDialog.textContent).not.toMatch(uuidPattern);
    expect(unknownDialog.textContent).toContain("TXN-UNK-01");
    unmount();

    const claim = {
      id: "019a0000-0000-7000-8000-000000000444",
      sourceType: "VERIFIED_SYSTEM_FAULT",
      sourceCaseId: "019a0000-0000-7000-8000-000000000445",
      ceilingVnd: 299000,
    };
    const decision = { id: decisionUuid, verifiedClaimId: claim.id, amountVnd: 299000 };
    const failedRefund = Object.assign(
      makeRefund({ id: refundUuid, kind: "API", state: "FAILED", decisionId: decisionUuid }),
      { verifiedGatewayDecline: true },
    );
    const paymentWithDecision = makePayment({
      refunds: [failedRefund],
      refundableAmountVnd: 299000,
    });
    fakeApi.get(decisionPath, () =>
      ok({
        paymentId: paymentWithDecision.id,
        collectedAmountVnd: 299000,
        availableAmountVnd: 299000,
        heldAmountVnd: 0,
        refundedAmountVnd: 0,
        requiresReconciliation: false,
        claims: [claim],
        decisions: [decision],
      }),
    );
    fakeApi.post(decisionPath, () => ok(decision));

    renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [paymentWithDecision] })}
        payment={paymentWithDecision}
      />,
    );

    const dialog = await screen.findByRole("dialog");
    expect((await screen.findAllByText(/Quyết định #1/)).length).toBeGreaterThanOrEqual(1);
    expect(dialog.textContent).not.toMatch(uuidPattern);

    await user.click(screen.getByLabelText("Căn cứ đã đối chiếu"));
    await user.click(await screen.findByRole("option", { name: /#1 · Lỗi hệ thống đã xác minh/ }));
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan tien kiem thu");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));

    expect(await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" })).toBeInTheDocument();
    expect(dialog.textContent).toContain("Quyết định #1");
    expect(dialog.textContent).not.toMatch(uuidPattern);
  });

  it("R1-4: trạng thái UNKNOWN/PROCESSING thiếu hoặc rỗng mã lệnh hoàn hiện Giao dịch gốc thay vì gán nhầm Mã yêu cầu hoàn tiền (UNI-3380-R1)", async () => {
    const uuidPattern = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
    const unknownNoRef = makeRefund({
      id: "019a0000-0000-7000-8000-000000000471",
      state: "UNKNOWN",
      paymentTxnRef: "TXN-ORIG-01",
      vnpRequestId: "",
      externalRef: "   ",
      requestedAt: "2026-11-21T03:00:00Z",
    });
    const payUnknown = makePayment({ refunds: [unknownNoRef], refundableAmountVnd: 0 });
    const first = renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [payUnknown] })}
        payment={payUnknown}
      />,
    );
    const unkDialog = await screen.findByRole("dialog");
    expect(unkDialog.textContent).not.toMatch(uuidPattern);
    expect(unkDialog.textContent).not.toContain("Mã yêu cầu hoàn tiền:");
    expect(unkDialog.textContent).toContain("Giao dịch gốc: TXN-ORIG-01");
    first.unmount();

    const processingWithRef = makeRefund({
      id: "019a0000-0000-7000-8000-000000000472",
      state: "PROCESSING",
      paymentTxnRef: "TXN-ORIG-02",
      vnpRequestId: "VNPREQ202612160001",
      requestedAt: "2026-11-21T03:30:00Z",
    });
    const payProcessing = makePayment({ refunds: [processingWithRef], refundableAmountVnd: 0 });
    renderOrdersUi(
      <RefundDialog
        open
        onOpenChange={vi.fn()}
        order={makeOrderDetail({ payments: [payProcessing] })}
        payment={payProcessing}
      />,
    );
    const procDialog = await screen.findByRole("dialog");
    expect(procDialog.textContent).not.toMatch(uuidPattern);
    expect(procDialog.textContent).toContain("Mã yêu cầu hoàn tiền: VNPREQ202612160001");
  });

  it("R1-1 & R1-3: căn cứ dùng UUID thật hiện loại nguồn thân thiện, lệnh hoàn xếp tăng dần theo thời gian và bước 2 hiện đúng Quyết định #N (UNI-3380-R1)", async () => {
    const user = userEvent.setup();
    const uuidPattern = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;

    const lineReturnUuid = "019a0000-0000-7000-8000-000000000811";
    const claim1 = {
      id: "019a0000-0000-7000-8000-000000000951",
      sourceType: "EXCESS_COLLECTION",
      sourceCaseId: "019a0000-0000-7000-8000-000000000961",
      ceilingVnd: 100000,
    };
    const claim2 = {
      id: "019a0000-0000-7000-8000-000000000952",
      sourceType: "EXCESS_COLLECTION",
      sourceCaseId: "019a0000-0000-7000-8000-000000000962",
      ceilingVnd: 100000,
    };
    const claim3 = {
      id: "019a0000-0000-7000-8000-000000000953",
      sourceType: "LINE_RETURN",
      sourceCaseId: lineReturnUuid,
      ceilingVnd: 74783,
    };
    const decision1 = {
      id: "019a0000-0000-7000-8000-000000000971",
      verifiedClaimId: claim1.id,
      amountVnd: 100000,
    };
    const decision2 = {
      id: "019a0000-0000-7000-8000-000000000972",
      verifiedClaimId: claim2.id,
      amountVnd: 100000,
      previousId: decision1.id,
    };
    const refundLater = makeRefund({
      id: "019a0000-0000-7000-8000-000000000482",
      kind: "MANUAL",
      state: "SUCCEEDED",
      decisionId: decision1.id,
      amountVnd: 100000,
      vnpRequestId: "",
      externalRef: "",
      requestedAt: "2026-11-21T04:30:00Z",
    });
    const refundEarlier = Object.assign(
      makeRefund({
        id: "019a0000-0000-7000-8000-000000000481",
        kind: "API",
        state: "FAILED",
        decisionId: decision1.id,
        amountVnd: 100000,
        vnpRequestId: "",
        externalRef: "",
        requestedAt: "2026-11-21T03:15:00Z",
      }),
      { verifiedGatewayDecline: true },
    );

    const payment = makePayment({
      refunds: [refundLater, refundEarlier],
      refundableAmountVnd: 200000,
    });
    const order = makeMultiLineOrderDetail({ payments: [payment] });
    let capturedClaimId: string | undefined;
    let capturedDecisionId: string | undefined;

    fakeApi.get(decisionPath, () =>
      ok({
        paymentId: payment.id,
        collectedAmountVnd: 299000,
        availableAmountVnd: 200000,
        heldAmountVnd: 0,
        refundedAmountVnd: 100000,
        requiresReconciliation: false,
        claims: [claim1, claim2, claim3],
        decisions: [decision1, decision2],
      }),
    );
    fakeApi.post(decisionPath, (call) => {
      capturedClaimId = (call.options?.body as { verifiedClaimId?: string })?.verifiedClaimId;
      return ok(decision2);
    });
    fakeApi.post("/api/v1/admin/orders/{code}/payments/{paymentId}/refunds", (call) => {
      capturedDecisionId = (call.options?.body as { decisionId?: string })?.decisionId;
      return ok(makeRefund({ id: "019a0000-0000-7000-8000-000000000483", decisionId: decision2.id }));
    });

    renderOrdersUi(<RefundDialog open onOpenChange={vi.fn()} order={order} payment={payment} />);

    const dialog = await screen.findByRole("dialog");
    expect((await screen.findAllByText(/Quyết định #1/)).length).toBeGreaterThanOrEqual(1);
    expect(dialog.textContent).not.toMatch(uuidPattern);

    // Lệnh hoàn dưới Quyết định #1 sắp tăng dần theo requestedAt và có hình thức + thời điểm (không sụp thành chip trống)
    const recordedSection = screen.getByRole("region", { name: "Quyết định và lệnh đã ghi nhận" });
    const firstLi = recordedSection.querySelectorAll("li")[0]!;
    const firstLiText = firstLi.textContent ?? "";
    expect(firstLiText).toContain("Tự động (cổng VNPAY)");
    expect(firstLiText).toContain("Ghi nhận thủ công");
    expect(firstLiText.indexOf("Tự động (cổng VNPAY)")).toBeLessThan(
      firstLiText.indexOf("Ghi nhận thủ công"),
    );

    // Mở ô chọn Căn cứ đã đối chiếu: không lộ UUID, phân biệt #1/#2 cho 2 căn cứ trùng loại/số tiền, gắn tên sản phẩm + #2 cho LINE_RETURN
    await user.click(screen.getByLabelText("Căn cứ đã đối chiếu"));
    expect(await screen.findByRole("option", { name: /#1 · Thu thừa · 100\.000 đ/ })).toBeInTheDocument();
    const opt2 = screen.getByRole("option", { name: /#2 · Thu thừa · 100\.000 đ/ });
    expect(opt2).toBeInTheDocument();
    expect(
      screen.getByRole("option", { name: /#3 · Trả lại theo số lượng · Đề HSA Toán 01 \(#2\)/ }),
    ).toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(uuidPattern);

    // Chọn căn cứ #2 (đã gắn Quyết định #2) -> qua bước 2 phải hiện rõ "Quyết định #2" và giữ nguyên UUID gửi API
    await user.click(opt2);
    await user.type(screen.getByLabelText(/Lý do hoàn tiền/), "Hoan cho quyet dinh 2");
    await user.click(screen.getByRole("button", { name: "Kiểm tra quyết định" }));

    const submitBtn = await screen.findByRole("button", { name: "Gửi yêu cầu hoàn tiền" });
    expect(dialog.textContent).toContain("Quyết định #2");
    expect(dialog.textContent).not.toMatch(uuidPattern);

    await user.click(submitBtn);
    await waitFor(() => {
      expect(capturedClaimId).toBe(claim2.id);
      expect(capturedDecisionId).toBe(decision2.id);
    });
  });
});
