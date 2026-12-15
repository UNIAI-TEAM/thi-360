import { QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { addToCart, updateCartQuantity } from "@/features/cart/cart-lock";
import { readCart } from "@/features/cart/cart-store";
import { MY_ORDER_DETAIL_QUERY_KEY, type OrderDetail } from "@/features/orders/api";
import { PRINCIPAL_HEADER_NAME } from "@thi360/api-client";
import { loadSession } from "@/features/session/api";
import { ApiStatusError, studentPrincipalGuard } from "@/lib/api/client";
import { verifyVnpayReturn } from "./api";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { recordCheckoutSession } from "./checkout-session";
import { CheckoutResultView } from "./checkout-result-view";

const navState = {
  pathname: "/checkout/result",
  search: "",
};

vi.mock("next/navigation", () => ({
  usePathname: () => navState.pathname,
  useSearchParams: () => new URLSearchParams(navState.search),
}));

function makeOrder(overrides: Partial<OrderDetail> = {}): OrderDetail {
  return {
    id: "ord-1",
    code: "DH261121RES1",
    userId: STUDENT_SESSION.id,
    buyerUsername: STUDENT_SESSION.username,
    buyerFullName: STUDENT_SESSION.fullName,
    productType: "EXAM",
    examId: "exam-1",
    examVersionNo: 2,
    optionCodes: [],
    productCode: "HSA-FULL-01",
    productName: "Đề thi thử ĐGNL HSA số 1",
    listPriceVnd: 300000,
    promotionDiscountVnd: 0,
    voucherDiscountVnd: 0,
    discountApplied: "NONE",
    amountDueVnd: 300000,
    attemptsGranted: 2,
    benefits: { aiExplanation: true, strengthWeakness: true } as unknown as OrderDetail["benefits"],
    paymentMethod: "VNPAY",
    state: "FULFILLED",
    fulfilledAt: "2026-11-21T03:05:00Z",
    createdAt: "2026-11-21T03:00:00Z",
    updatedAt: "2026-11-21T03:05:00Z",
    items: [],
    payments: [],
    history: [],
    ...overrides,
  };
}

describe("CheckoutResultView", () => {
  beforeEach(() => {
    navState.pathname = "/checkout/result";
    navState.search = "";
  });

  it("hiện Đã cấp bài thi sau VNPAY thành công và hỗ trợ đơn 0 đ voucher (AC-1, AC-4)", async () => {
    navState.search = "vnp_TxnRef=DH261121RES101&vnp_ResponseCode=00&vnp_SecureHash=valid";

    const vnpView = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        verifyReturn={async () => ({ orderCode: "DH261121RES1", paymentState: "SUCCEEDED" })}
        loadOrderDetail={async () => makeOrder()}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
    expect(screen.getByText("Đề thi thử ĐGNL HSA số 1")).toHaveAttribute("data-exam-content");
    expect(screen.getByRole("link", { name: "Vào Bài thi của tôi" })).toHaveAttribute("href", "/home");
    expect(screen.getByRole("link", { name: "Xem chi tiết đơn" })).toHaveAttribute(
      "href",
      "/account/orders/DH261121RES1",
    );
    vnpView.unmount();

    navState.search = "order=DHFREE01";
    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadOrderDetail={async () =>
          makeOrder({
            code: "DHFREE01",
            amountDueVnd: 0,
            voucherDiscountVnd: 300000,
            discountApplied: "VOUCHER_ONLY",
          })
        }
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
    expect(screen.getByText("0 đ (đã áp dụng voucher)")).toBeInTheDocument();
  });

  it("hiện Thanh toán chưa thành công kèm lý do, Thanh toán lại giữ Idempotency-Key qua 500 và giữ tĩnh nhãn nút (AC-2, R1-32, R1-65)", async () => {
    const user = userEvent.setup();
    navState.search = "vnp_TxnRef=DHFAIL0101&vnp_ResponseCode=24&vnp_SecureHash=valid";
    let resolveSecondPay!: (val: { paymentUrl: string }) => void;
    const payOrder = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Server error"))
      .mockImplementationOnce(
        () =>
          new Promise((resolve) => {
            resolveSecondPay = resolve;
          }),
      );
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        verifyReturn={async () => ({ orderCode: "DHFAIL01", paymentState: "FAILED" })}
        loadOrderDetail={async () =>
          makeOrder({
            code: "DHFAIL01",
            state: "PENDING_PAYMENT",
            fulfilledAt: undefined,
            payments: [
              {
                id: "pay-1",
                attemptSeq: 1,
                txnRef: "DHFAIL0101",
                amountVnd: 300000,
                state: "FAILED",
                responseCode: "24",
                duplicate: false,
                createdAt: "2026-11-21T03:01:00Z",
              },
            ],
          })
        }
        payOrder={payOrder}
        navigate={navigate}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Thanh toán chưa thành công" })).toBeInTheDocument();
    expect(screen.getByText("Bạn đã hủy giao dịch trên VNPAY.")).toBeInTheDocument();

    const retryBtn = screen.getByRole("button", { name: "Thanh toán lại" });
    await user.click(retryBtn);
    const firstKey = payOrder.mock.calls[0]![1];
    expect(await screen.findByText("Không thực hiện được thao tác. Vui lòng thử lại hoặc tạo đơn mới.")).toBeInTheDocument();

    await user.click(retryBtn);
    // R1-65: giữ nguyên nhãn nút khi loading
    expect(retryBtn).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByRole("button", { name: "Đang chuyển tới VNPAY..." })).toBeNull();
    // R1-32: retry sau 500 dùng lại đúng Idempotency-Key
    expect(payOrder.mock.calls[1]![1]).toBe(firstKey);

    resolveSecondPay({ paymentUrl: "http://mock-vnpay/retry02" });
    await act(async () => {
      await Promise.resolve();
    });
    expect(navigate).toHaveBeenCalledWith("http://mock-vnpay/retry02");
  });

  it("xử lý verifyReturn FAILED ngay cả khi latestPayment còn CREATED do trễ IPN (R1-11)", async () => {
    navState.search = "vnp_TxnRef=DHLAG0101&vnp_ResponseCode=24&vnp_SecureHash=valid";

    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        verifyReturn={async () => ({ orderCode: "DHLAG01", paymentState: "FAILED" })}
        loadOrderDetail={async () =>
          makeOrder({
            code: "DHLAG01",
            state: "PENDING_PAYMENT",
            fulfilledAt: undefined,
            payments: [
              {
                id: "pay-1",
                attemptSeq: 1,
                txnRef: "DHLAG0101",
                amountVnd: 300000,
                state: "CREATED",
                duplicate: false,
                createdAt: "2026-11-21T03:01:00Z",
              },
            ],
          })
        }
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Thanh toán chưa thành công" })).toBeInTheDocument();
    expect(screen.getByText("Bạn đã hủy giao dịch trên VNPAY.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán lại" })).toBeInTheDocument();
  });

  it("poll mỗi 2 giây, hỗ trợ order.state=PAID (0 đ CHECKING AC-5), giữ card khi poll lỗi tạm thời và reset khi đổi verifiedOrderCode (AC-3, AC-5, R1-9, R1-31, R1-35, R1-48)", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
    try {
      // Phần A: PAID (0 đ CHECKING AC-5) poll 2s -> FULFILLED
      navState.search = "order=DHPAID0&state=checking";
      const loadPaid = vi
        .fn()
        .mockResolvedValueOnce(
          makeOrder({
            code: "DHPAID0",
            state: "PAID",
            paymentMethod: "FREE",
            amountDueVnd: 0,
            fulfilledAt: undefined,
            payments: [],
          }),
        )
        .mockResolvedValueOnce(
          makeOrder({
            code: "DHPAID0",
            state: "FULFILLED",
            paymentMethod: "FREE",
            amountDueVnd: 0,
            voucherDiscountVnd: 300000,
          }),
        );

      const paidView = renderWithProviders(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadPaid} />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
      expect(screen.getByText("Đang kiểm tra")).toBeInTheDocument();
      expect(screen.getAllByText(/DHPAID0/).length).toBeGreaterThan(0);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(screen.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
      paidView.unmount();

      // Phần B: Lỗi poll tạm thời giữ checking card và tự phục hồi (R1-9)
      navState.search = "order=DHFLAKY&state=checking";
      const loadFlaky = vi
        .fn()
        .mockResolvedValueOnce(makeOrder({ code: "DHFLAKY", state: "PENDING_PAYMENT", fulfilledAt: undefined }))
        .mockRejectedValueOnce(new ApiStatusError(500, "Transient blip"))
        .mockResolvedValueOnce(makeOrder({ code: "DHFLAKY", state: "FULFILLED" }));

      const flakyView = renderWithProviders(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadFlaky} />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      // Vẫn giữ màn checking, hiện cảnh báo không phá hủy
      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
      expect(screen.getByRole("alert")).toHaveTextContent("Tạm thời không kiểm tra được trạng thái mới nhất");

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(screen.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
      flakyView.unmount();

      // Phần C: Timeout 60s dừng poll và đổi verifiedOrderCode reset timedOut (AC-3, R1-31)
      navState.search = "order=DHPEND60&state=checking";
      const loadOrderDetail = vi.fn(async () =>
        makeOrder({
          code: navState.search.includes("DHNEW02") ? "DHNEW02" : "DHPEND60",
          state: "PENDING_PAYMENT",
          fulfilledAt: undefined,
          payments: [
            {
              id: "pay-1",
              attemptSeq: 1,
              txnRef: "DHPEND6001",
              amountVnd: 300000,
              state: "CREATED",
              duplicate: false,
              createdAt: "2026-11-21T03:01:00Z",
            },
          ],
        }),
      );

      const timeoutView = renderWithProviders(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadOrderDetail} />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }

      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
      expect(loadOrderDetail).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(loadOrderDetail).toHaveBeenCalledTimes(2);

      for (let i = 0; i < 29; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(2000);
        });
      }

      expect(screen.getByRole("heading", { level: 1, name: "Đang kiểm tra thanh toán" })).toBeInTheDocument();
      expect(screen.getByText(/Đã quá 60 giây.*DHPEND60/)).toBeInTheDocument();
      expect(screen.getByText(/liên hệ hỗ trợ.*DHPEND60/)).toBeInTheDocument();
      const countAtTimeout = loadOrderDetail.mock.calls.length;

      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadOrderDetail).toHaveBeenCalledTimes(countAtTimeout);

      await act(async () => {
        fireEvent.click(screen.getByRole("button", { name: "Kiểm tra lại ngay" }));
        await vi.advanceTimersByTimeAsync(1);
      });
      expect(loadOrderDetail).toHaveBeenCalledTimes(countAtTimeout + 1);

      // R1-31: đổi sang order khác phải reset timedOut
      navState.search = "order=DHNEW02&state=checking";
      timeoutView.rerender(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadOrderDetail} />,
      );
      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });

  it("chạy ở chế độ khách khi chưa đăng nhập, hiện link Đăng nhập/Đăng ký ở header và lời nhắc trung lập cho ?order= (AC-13, R1-10, R1-66)", async () => {
    navState.search = "vnp_TxnRef=DHGUEST01&vnp_ResponseCode=00&vnp_SecureHash=valid";
    const loadOrderDetail = vi.fn();

    const okGuest = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => null}
        verifyReturn={async () => ({ orderCode: "DHGUEST01", paymentState: "SUCCEEDED" })}
        loadOrderDetail={loadOrderDetail}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Thanh toán thành công" })).toBeInTheDocument();
    const banner = screen.getByRole("banner");
    expect(within(banner).getByRole("link", { name: "Đăng nhập" })).toBeInTheDocument();
    expect(within(banner).getByRole("link", { name: "Đăng ký" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Đăng nhập để xem bài thi" })).toHaveAttribute(
      "href",
      "/login?callbackUrl=%2Fcheckout%2Fresult%3Forder%3DDHGUEST01",
    );
    expect(loadOrderDetail).not.toHaveBeenCalled();
    okGuest.unmount();

    // R1-10: ?order= không có vnp_* -> lời nhắc trung lập, KHÔNG có chip "Đang kiểm tra"
    navState.search = "order=DHBOOKMARK1";
    const bookmarkGuest = renderWithProviders(
      <CheckoutResultView loadCurrentSession={async () => null} loadOrderDetail={loadOrderDetail} />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Đăng nhập để xem trạng thái đơn hàng" })).toBeInTheDocument();
    expect(screen.getByText("Đăng nhập để xem kết quả đơn DHBOOKMARK1.")).toBeInTheDocument();
    expect(screen.queryByText("Đang kiểm tra")).toBeNull();
    expect(screen.getByRole("link", { name: "Đăng nhập để kiểm tra đơn" })).toHaveAttribute(
      "href",
      "/login?callbackUrl=%2Fcheckout%2Fresult%3Forder%3DDHBOOKMARK1",
    );
    bookmarkGuest.unmount();

    navState.search = "vnp_TxnRef=DHGUEST02&vnp_ResponseCode=24&vnp_SecureHash=valid";
    const failedGuest = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => null}
        verifyReturn={async () => ({ orderCode: "DHGUEST02", paymentState: "FAILED" })}
        loadOrderDetail={loadOrderDetail}
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Thanh toán chưa thành công" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Đăng nhập để kiểm tra đơn" })).toHaveAttribute(
      "href",
      "/login?callbackUrl=%2Fcheckout%2Fresult%3Forder%3DDHGUEST02",
    );
    expect(loadOrderDetail).not.toHaveBeenCalled();
    failedGuest.unmount();

    navState.search = "";
    renderWithProviders(<CheckoutResultView loadCurrentSession={async () => null} loadOrderDetail={loadOrderDetail} />);
    expect(await screen.findByRole("heading", { level: 1, name: "Thiếu thông tin giao dịch" })).toBeInTheDocument();
    expect(within(screen.getByRole("main")).getByRole("link", { name: "Đăng nhập" })).toHaveAttribute(
      "href",
      "/login?callbackUrl=%2Fcheckout%2Fresult",
    );
    expect(loadOrderDetail).not.toHaveBeenCalled();
  });

  it("xử lý lỗi sessionQuery 500 với nút Thử lại và verifyReturn 404 ORDER_NOT_FOUND không hiện Thử lại (R1-33, R1-34)", async () => {
    const user = userEvent.setup();
    navState.search = "order=DH123";
    const loadSession = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Session error"))
      .mockResolvedValueOnce(STUDENT_SESSION);

    const errView = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={loadSession}
        loadOrderDetail={async () => makeOrder({ code: "DH123", state: "FULFILLED" })}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Không thể kiểm tra kết quả thanh toán" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Đăng nhập để kiểm tra đơn" })).toBeNull();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
    errView.unmount();

    // R1-34: verifyReturn 404 ORDER_NOT_FOUND -> trạng thái terminal không có nút Thử lại
    navState.search = "vnp_TxnRef=DHMISSING01&vnp_ResponseCode=00&vnp_SecureHash=valid";
    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        verifyReturn={vi.fn().mockRejectedValueOnce(new ApiStatusError(404, "Not found", { code: "ORDER_NOT_FOUND" }))}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Không tìm thấy đơn hàng" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Xem đơn của tôi" })).toHaveAttribute("href", "/account/orders");
    expect(screen.queryByRole("button", { name: "Thử lại" })).toBeNull();
  });

  it("xử lý 404 đơn thuộc tài khoản khác trên /checkout/result (AC-14)", async () => {
    navState.search = "order=DHOTHER99";

    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadOrderDetail={async () => {
          throw new ApiStatusError(404, "Not found", { code: "ORDER_NOT_FOUND" });
        }}
      />,
    );

    expect(
      await screen.findByRole("heading", { level: 1, name: "Không tìm thấy đơn trong tài khoản đang đăng nhập" }),
    ).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Đăng nhập bằng tài khoản khác" })).toHaveAttribute(
      "href",
      "/login?callbackUrl=%2Fcheckout%2Fresult%3Forder%3DDHOTHER99",
    );
    expect(screen.getByRole("link", { name: "Xem đơn của tôi" })).toHaveAttribute("href", "/account/orders");
  });

  it("không dừng poll vì vnp_TxnRef cũ đã FAILED khi đã tạo lần thanh toán mới (R2-5) và chờ session khi verifyReturn 404 (R2-25)", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
    try {
      navState.search = "vnp_TxnRef=DH0101&vnp_ResponseCode=24&vnp_SecureHash=valid";
      const loadOrderDetail = vi.fn().mockResolvedValue(
        makeOrder({
          code: "DH01",
          state: "PENDING_PAYMENT",
          fulfilledAt: undefined,
          payments: [
            {
              id: "pay-1",
              attemptSeq: 1,
              txnRef: "DH0101",
              amountVnd: 300000,
              state: "FAILED",
              responseCode: "24",
              duplicate: false,
              createdAt: "2026-11-21T03:01:00Z",
            },
            {
              id: "pay-2",
              attemptSeq: 2,
              txnRef: "DH0102",
              amountVnd: 300000,
              state: "CREATED",
              duplicate: false,
              createdAt: "2026-11-21T03:02:00Z",
            },
          ],
        }),
      );

      const staleTxnView = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          verifyReturn={async () => ({ orderCode: "DH01", paymentState: "FAILED" })}
          loadOrderDetail={loadOrderDetail}
        />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }

      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
      expect(screen.queryByRole("heading", { level: 1, name: "Thanh toán chưa thành công" })).toBeNull();
      expect(loadOrderDetail).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(loadOrderDetail).toHaveBeenCalledTimes(2);
      staleTxnView.unmount();
    } finally {
      vi.useRealTimers();
    }

    // R2-25: verifyReturn 404 khi sessionQuery đang tải -> giữ skeleton, không nháy CTA khách
    navState.search = "vnp_TxnRef=DH404WAIT&vnp_ResponseCode=00&vnp_SecureHash=valid";
    let resolveSession!: (session: typeof STUDENT_SESSION | null) => void;
    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={() =>
          new Promise((resolve) => {
            resolveSession = resolve;
          })
        }
        verifyReturn={vi.fn().mockRejectedValueOnce(new ApiStatusError(404, "Not found", { code: "ORDER_NOT_FOUND" }))}
      />,
    );

    const loadingStatus = await screen.findByRole("status", { name: "Đang tải" });
    expect(loadingStatus).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByRole("link", { name: "Đăng nhập" })).toBeNull();

    await act(async () => {
      resolveSession(STUDENT_SESSION);
    });
    expect(await screen.findByRole("heading", { level: 1, name: "Không tìm thấy đơn hàng" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Xem đơn của tôi" })).toHaveAttribute("href", "/account/orders");
  });

  it("poll trả 404 ORDER_NOT_FOUND ẩn đơn cũ và dừng poll (R2-6), lỗi sau timeout 60s không hứa tự thử lại (R2-26)", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
    try {
      // R2-6: PENDING_PAYMENT -> poll 404 ORDER_NOT_FOUND
      navState.search = "order=DHSWITCH404&state=checking";
      const loadSwitchingOrder = vi
        .fn()
        .mockResolvedValueOnce(makeOrder({ code: "DHSWITCH404", state: "PENDING_PAYMENT", fulfilledAt: undefined }))
        .mockRejectedValueOnce(new ApiStatusError(404, "Not found", { code: "ORDER_NOT_FOUND" }));

      const switchView = renderWithProviders(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadSwitchingOrder} />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(
        screen.getByRole("heading", { level: 1, name: "Không tìm thấy đơn trong tài khoản đang đăng nhập" }),
      ).toBeInTheDocument();
      expect(screen.queryByText("Đề thi thử ĐGNL HSA số 1")).toBeNull();
      const callsAfter404 = loadSwitchingOrder.mock.calls.length;

      await act(async () => {
        await vi.advanceTimersByTimeAsync(6000);
      });
      expect(loadSwitchingOrder).toHaveBeenCalledTimes(callsAfter404);
      switchView.unmount();

      // R2-26: poll cuối trước timeout 60s lỗi -> khi timeout dừng poll, alert không hứa hệ thống vẫn tự thử lại
      navState.search = "order=DHTIMEOUTERR&state=checking";
      let pollCount = 0;
      const loadTimeoutThenErr = vi.fn(async () => {
        pollCount += 1;
        if (pollCount >= 30) {
          throw new ApiStatusError(500, "Still down");
        }
        return makeOrder({ code: "DHTIMEOUTERR", state: "PENDING_PAYMENT", fulfilledAt: undefined });
      });

      renderWithProviders(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadTimeoutThenErr} />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      for (let i = 0; i < 30; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(2000);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang kiểm tra thanh toán" })).toBeInTheDocument();

      const alert = screen.getByRole("alert");
      expect(alert).toHaveTextContent(
        "Không kiểm tra lại được trạng thái đơn lúc này. Hãy bấm Kiểm tra lại ngay hoặc liên hệ hỗ trợ.",
      );
      expect(alert).not.toHaveTextContent("Hệ thống vẫn đang tiếp tục thử lại.");

      const callsAtTimeout = loadTimeoutThenErr.mock.calls.length;
      await act(async () => {
        await vi.advanceTimersByTimeAsync(6000);
      });
      expect(loadTimeoutThenErr).toHaveBeenCalledTimes(callsAtTimeout);
    } finally {
      vi.useRealTimers();
    }
  });

  it("UNI-3191: lần 1 còn chờ (CREATED hoặc UNKNOWN) và lần 2 FAILED -> không hiện Thanh toán lại, giữ Đang kiểm tra và tiếp tục poll; tất cả FAILED -> hiện Thanh toán lại", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
    try {
      // Ca 1: Lần 1 CREATED (PENDING), lần 2 FAILED -> không hiện Thanh toán lại, vẫn poll
      navState.search = "vnp_TxnRef=DHMIX0102&vnp_ResponseCode=24&vnp_SecureHash=valid";
      const loadCreatedThenFailed = vi.fn().mockResolvedValue(
        makeOrder({
          code: "DHMIX01",
          state: "PENDING_PAYMENT",
          fulfilledAt: undefined,
          payments: [
            {
              id: "pay-1",
              attemptSeq: 1,
              txnRef: "DHMIX0101",
              amountVnd: 300000,
              state: "CREATED",
              duplicate: false,
              createdAt: "2026-11-21T03:01:00Z",
            },
            {
              id: "pay-2",
              attemptSeq: 2,
              txnRef: "DHMIX0102",
              amountVnd: 300000,
              state: "FAILED",
              responseCode: "24",
              duplicate: false,
              createdAt: "2026-11-21T03:02:00Z",
            },
          ],
        }),
      );

      const createdFailedView = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          verifyReturn={async () => ({ orderCode: "DHMIX01", paymentState: "FAILED" })}
          loadOrderDetail={loadCreatedThenFailed}
        />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }

      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
      expect(screen.getByText("Đang kiểm tra")).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Thanh toán lại" })).toBeNull();
      expect(loadCreatedThenFailed).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(loadCreatedThenFailed).toHaveBeenCalledTimes(2);
      createdFailedView.unmount();

      // Ca 2: Lần 1 UNKNOWN, lần 2 FAILED -> không hiện Thanh toán lại, vẫn poll
      navState.search = "vnp_TxnRef=DHMIX0202&vnp_ResponseCode=24&vnp_SecureHash=valid";
      const loadUnknownThenFailed = vi.fn().mockResolvedValue(
        makeOrder({
          code: "DHMIX02",
          state: "PENDING_PAYMENT",
          fulfilledAt: undefined,
          payments: [
            {
              id: "pay-1",
              attemptSeq: 1,
              txnRef: "DHMIX0201",
              amountVnd: 300000,
              state: "UNKNOWN",
              responseCode: "07",
              duplicate: false,
              createdAt: "2026-11-21T03:01:00Z",
            },
            {
              id: "pay-2",
              attemptSeq: 2,
              txnRef: "DHMIX0202",
              amountVnd: 300000,
              state: "FAILED",
              responseCode: "24",
              duplicate: false,
              createdAt: "2026-11-21T03:02:00Z",
            },
          ],
        }),
      );

      const unknownFailedView = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          verifyReturn={async () => ({ orderCode: "DHMIX02", paymentState: "FAILED" })}
          loadOrderDetail={loadUnknownThenFailed}
        />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }

      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Thanh toán lại" })).toBeNull();
      expect(loadUnknownThenFailed).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(loadUnknownThenFailed).toHaveBeenCalledTimes(2);
      unknownFailedView.unmount();

      // Ca 3: Tất cả các lần đều FAILED -> hiện Thanh toán lại và dừng poll
      navState.search = "vnp_TxnRef=DHALLF02&vnp_ResponseCode=51&vnp_SecureHash=valid";
      const loadAllFailed = vi.fn().mockResolvedValue(
        makeOrder({
          code: "DHALLF",
          state: "PENDING_PAYMENT",
          fulfilledAt: undefined,
          payments: [
            {
              id: "pay-1",
              attemptSeq: 1,
              txnRef: "DHALLF01",
              amountVnd: 300000,
              state: "FAILED",
              responseCode: "24",
              duplicate: false,
              createdAt: "2026-11-21T03:01:00Z",
            },
            {
              id: "pay-2",
              attemptSeq: 2,
              txnRef: "DHALLF02",
              amountVnd: 300000,
              state: "FAILED",
              responseCode: "51",
              duplicate: false,
              createdAt: "2026-11-21T03:02:00Z",
            },
          ],
        }),
      );

      const allFailedView = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          verifyReturn={async () => ({ orderCode: "DHALLF", paymentState: "FAILED" })}
          loadOrderDetail={loadAllFailed}
        />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }

      expect(screen.getByRole("heading", { level: 1, name: "Thanh toán chưa thành công" })).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Thanh toán lại" })).toBeInTheDocument();
      expect(loadAllFailed).toHaveBeenCalledTimes(1);

      await act(async () => {
        await vi.advanceTimersByTimeAsync(6000);
      });
      expect(loadAllFailed).toHaveBeenCalledTimes(1);
      allFailedView.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("AC-6: thanh toán thất bại/huỷ giữ nguyên giỏ; đơn 0 đ FULFILLED ngay vẫn dọn giỏ và không trừ lặp", async () => {
    window.localStorage.clear();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await updateCartQuantity(STUDENT_SESSION.id, "EXAM-A", 2);
    await addToCart(STUDENT_SESSION.id, "EXAM-B", () => "gen-b");

    await recordCheckoutSession({
      orderCode: "DH-FAIL-CART",
      accountId: STUDENT_SESSION.id,
      source: "CART",
      lines: [
        { code: "EXAM-A", generation: "gen-a", quantity: 1 },
        { code: "EXAM-B", generation: "gen-b", quantity: 1 },
      ],
    });
    navState.search = "vnp_TxnRef=DHFAILCART01&vnp_ResponseCode=24&vnp_SecureHash=valid";
    const failView = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        verifyReturn={async () => ({ orderCode: "DH-FAIL-CART", paymentState: "FAILED" })}
        loadOrderDetail={async () =>
          makeOrder({
            code: "DH-FAIL-CART",
            state: "PENDING_PAYMENT",
            fulfilledAt: undefined,
            payments: [
              {
                id: "pay-fail",
                attemptSeq: 1,
                txnRef: "DHFAILCART01",
                amountVnd: 200000,
                state: "FAILED",
                responseCode: "24",
                duplicate: false,
                createdAt: "2026-12-12T03:01:00Z",
              },
            ],
          })
        }
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Thanh toán chưa thành công" })).toBeInTheDocument();
    expect(readCart(STUDENT_SESSION.id).lines).toEqual([
      { code: "EXAM-A", quantity: 2, generation: "gen-a" },
      { code: "EXAM-B", quantity: 1, generation: "gen-b" },
    ]);
    expect(readCart(STUDENT_SESSION.id).settled).toEqual([]);
    failView.unmount();

    navState.search = "order=DH-FAIL-CART";
    const cancelledView = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadOrderDetail={async () => makeOrder({ code: "DH-FAIL-CART", state: "CANCELLED" })}
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Đơn hàng đã đóng" })).toBeInTheDocument();
    expect(readCart(STUDENT_SESSION.id).lines).toHaveLength(2);
    cancelledView.unmount();

    await recordCheckoutSession({
      orderCode: "DH-FREE-CART",
      accountId: STUDENT_SESSION.id,
      source: "CART",
      lines: [
        { code: "EXAM-A", generation: "gen-a", quantity: 1 },
        { code: "EXAM-B", generation: "gen-b", quantity: 1 },
      ],
    });
    navState.search = "order=DH-FREE-CART";
    const freeView = renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadOrderDetail={async () =>
          makeOrder({
            code: "DH-FREE-CART",
            state: "FULFILLED",
            paymentMethod: "FREE",
            amountDueVnd: 0,
            voucherDiscountVnd: 300000,
            productName: "Đề A +1",
            lines: [
              {
                id: "line-1",
                position: 1,
                productType: "EXAM",
                productCode: "EXAM-A",
                productName: "Đề A",
                versionNo: 1,
                quantity: 1,
                attemptsPerUnit: 1,
                benefits: {},
                optionCodes: [],
                unitGroups: [
                  {
                    count: 1,
                    listPriceVnd: 150000,
                    promotionDiscountVnd: 0,
                    voucherDiscountVnd: 150000,
                    amountDueVnd: 0,
                  },
                ],
                returnedUnits: 0,
                lineTotalVnd: 0,
                items: [],
              },
              {
                id: "line-2",
                position: 2,
                productType: "EXAM",
                productCode: "EXAM-B",
                productName: "Đề B",
                versionNo: 1,
                quantity: 1,
                attemptsPerUnit: 1,
                benefits: {},
                optionCodes: [],
                unitGroups: [
                  {
                    count: 1,
                    listPriceVnd: 150000,
                    promotionDiscountVnd: 0,
                    voucherDiscountVnd: 150000,
                    amountDueVnd: 0,
                  },
                ],
                returnedUnits: 0,
                lineTotalVnd: 0,
                items: [],
              },
            ],
          })
        }
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
    expect(screen.getByText("Đề A +1 sản phẩm khác")).toBeInTheDocument();
    await waitFor(() =>
      expect(readCart(STUDENT_SESSION.id)).toMatchObject({
        lines: [{ code: "EXAM-A", quantity: 1, generation: "gen-a" }],
        settled: ["DH-FREE-CART"],
      }),
    );
    freeView.unmount();

    renderWithProviders(
      <CheckoutResultView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadOrderDetail={async () =>
          makeOrder({
            code: "DH-FREE-CART",
            state: "FULFILLED",
            paymentMethod: "FREE",
            amountDueVnd: 0,
            voucherDiscountVnd: 300000,
          })
        }
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
    expect(readCart(STUDENT_SESSION.id).lines).toEqual([
      { code: "EXAM-A", quantity: 1, generation: "gen-a" },
    ]);
  });

  it("AC-2 (#21): kênh khỏe vẫn giữ nhịp 2s/60s; tín hiệu order.status đến khi GET cuối đang chạy kích thêm đúng một lượt đọc bù; không tín hiệu thì không đọc thêm ở 60s", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
    try {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      navState.search = "order=DHSSE21&state=checking";

      let resolveInFlight!: (order: OrderDetail) => void;
      let callCount = 0;
      const loadOrderDetail = vi.fn<() => Promise<OrderDetail>>(() => {
        callCount += 1;
        // Call 29 is the last in-flight GET right before 60s
        if (callCount === 29) {
          return new Promise<OrderDetail>((resolve) => {
            resolveInFlight = resolve;
          });
        }
        if (callCount === 30) {
          return Promise.resolve(makeOrder({ code: "DHSSE21", state: "FULFILLED" }));
        }
        return Promise.resolve(makeOrder({ code: "DHSSE21", state: "PENDING_PAYMENT", fulfilledAt: undefined }));
      });

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadOrderDetail} />
        </RealtimeProvider>,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      expect(loadOrderDetail).toHaveBeenCalledTimes(1);

      // Healthy channel MUST keep 2s cadence (not stretch to 60s!)
      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(loadOrderDetail).toHaveBeenCalledTimes(2);

      // Advance to the 29th poll right before 60s, leaving call #29 in flight
      let ticks = 0;
      while (callCount < 29 && ticks < 35) {
        ticks += 1;
        await act(async () => {
          await vi.advanceTimersByTimeAsync(2000);
        });
      }
      expect(callCount).toBe(29);

      // Signal arrives while call #29 is still in flight; time crosses 60s
      await act(async () => {
        hub.emit("order.status", "DHSSE21");
        await vi.advanceTimersByTimeAsync(4500);
      });

      // Call #29 resolves with PENDING_PAYMENT -> triggers EXACTLY ONE catch-up GET (#30) which applies FULFILLED!
      await act(async () => {
        resolveInFlight(makeOrder({ code: "DHSSE21", state: "PENDING_PAYMENT", fulfilledAt: undefined }));
        await Promise.resolve();
      });
      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }

      expect(loadOrderDetail).toHaveBeenCalledTimes(30);
      expect(screen.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
      view.unmount();

      // Without signal: hitting 60s stops cleanly with NO extra catch-up GET
      navState.search = "order=DHNOSIG&state=checking";
      const loadNoSignal = vi.fn(async () =>
        makeOrder({ code: "DHNOSIG", state: "PENDING_PAYMENT", fulfilledAt: undefined }),
      );
      const noSigView = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadNoSignal} />
        </RealtimeProvider>,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      for (let i = 0; i < 30; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(2000);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang kiểm tra thanh toán" })).toBeInTheDocument();
      const countAt60s = loadNoSignal.mock.calls.length;
      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadNoSignal).toHaveBeenCalledTimes(countAt60s);
      noSigView.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("AC-8 (#21): 200 -> 403 tài nguyên ẩn đơn cũ và hiện khối từ chối tại chỗ không có nút đăng nhập bằng tài khoản khác", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "Date"] });
    try {
      navState.search = "order=DHFORB403&state=checking";
      const loadOrderDetail = vi
        .fn()
        .mockResolvedValueOnce(
          makeOrder({
            code: "DHFORB403",
            productName: "Đề cần ẩn khi 403",
            state: "PENDING_PAYMENT",
            fulfilledAt: undefined,
          }),
        )
        .mockRejectedValueOnce(new ApiStatusError(403, "Forbidden", { code: "ORDER_FORBIDDEN" }));

      const view = renderWithProviders(
        <CheckoutResultView loadCurrentSession={async () => STUDENT_SESSION} loadOrderDetail={loadOrderDetail} />,
      );

      for (let i = 0; i < 6; i += 1) {
        await act(async () => {
          await vi.advanceTimersByTimeAsync(1);
        });
      }
      expect(screen.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" })).toBeInTheDocument();

      await act(async () => {
        await vi.advanceTimersByTimeAsync(2000);
      });
      expect(screen.queryByText("Đề cần ẩn khi 403")).toBeNull();
      expect(screen.queryByRole("link", { name: "Đăng nhập bằng tài khoản khác" })).toBeNull();
      expect(screen.getByRole("heading", { level: 1, name: "Bạn không có quyền xem đơn hàng này" })).toBeInTheDocument();
      expect(screen.getByRole("link", { name: "Xem đơn của tôi" })).toHaveAttribute("href", "/account/orders");
      view.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("T-1: hai GET song song (/me và verifyVnpayReturn), /me về trước gắn chủ lần đầu, kết quả VNPAY vẫn hiện", async () => {
    studentPrincipalGuard.reset();
    let resolveVnpay!: (res: Response) => void;
    const vnpayDeferred = new Promise<Response>((resolve) => {
      resolveVnpay = resolve;
    });
    let resolveMe!: (res: Response) => void;
    const meDeferred = new Promise<Response>((resolve) => {
      resolveMe = resolve;
    });

    const fetchSpy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
      if (url.includes("/api/v1/me")) {
        return meDeferred;
      }
      if (url.includes("/api/v1/public/payments/vnpay/return")) {
        return vnpayDeferred;
      }
      return new Response("{}", { status: 404, headers: { "content-type": "application/json" } });
    });

    try {
      navState.search = "vnp_TxnRef=DHVNPAY01&vnp_ResponseCode=00&vnp_SecureHash=valid";
      const view = renderWithProviders(
        <CheckoutResultView
          loadCurrentSession={loadSession}
          verifyReturn={verifyVnpayReturn}
          loadOrderDetail={async () => makeOrder({ code: "DHVNPAY01", state: "FULFILLED" })}
        />,
      );

      // Wait until both /me and /api/v1/public/payments/vnpay/return are in flight
      await waitFor(() => expect(fetchSpy).toHaveBeenCalledTimes(2));

      // /me resolves FIRST and binds principal (epoch increments)
      await act(async () => {
        resolveMe(
          new Response(JSON.stringify(STUDENT_SESSION), {
            status: 200,
            headers: {
              "content-type": "application/json",
              [PRINCIPAL_HEADER_NAME]: "principal-vnpay-A",
            },
          }),
        );
        await Promise.resolve();
      });
      await waitFor(() => expect(studentPrincipalGuard.current()).toBe("principal-vnpay-A"));

      // /api/v1/public/payments/vnpay/return resolves SECOND -> MUST succeed and render fulfilled heading
      await act(async () => {
        resolveVnpay(
          new Response(JSON.stringify({ orderCode: "DHVNPAY01", paymentState: "SUCCEEDED" }), {
            status: 200,
            headers: { "content-type": "application/json" },
          }),
        );
        await Promise.resolve();
      });

      expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeInTheDocument();
      view.unmount();
    } finally {
      fetchSpy.mockRestore();
      studentPrincipalGuard.reset();
    }
  });

  it("R1-7 & R1-10 (#21): 200 -> 403 -> 503 -> 200 muộn -> 200 mới và đăng ký nghe trước khi GET đầu kết thúc", async () => {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    navState.search = "order=DHR1710&state=checking";
    let resolveFirst!: (val: OrderDetail) => void;
    let resolveStale!: (val: OrderDetail) => void;
    let call = 0;
    const loadOrderDetail = vi.fn((): Promise<OrderDetail> => {
      call += 1;
      if (call === 1) return new Promise((r) => { resolveFirst = r; });
      if (call === 2) return Promise.resolve(makeOrder({ code: "DHR1710", productName: "Đề R1-10 sau tín hiệu sớm", state: "PENDING_PAYMENT", fulfilledAt: undefined }));
      if (call === 3) return new Promise((r) => { resolveStale = r; });
      if (call === 4) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "ORDER_FORBIDDEN" }));
      if (call === 5) return Promise.reject(new ApiStatusError(503, "Unavailable"));
      return Promise.resolve(makeOrder({ code: "DHR1710", productName: "Đề R1-7 hồi phục", state: "FULFILLED" }));
    });

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          loadOrderDetail={loadOrderDetail}
        />
      </RealtimeProvider>,
    );

    // R1-10: Already subscribed to order.status while initial GET #1 is still in flight
    await waitFor(() => expect(call).toBe(1));
    expect(hub.subscriberCount("order.status")).toBe(1);
    act(() => hub.emit("order.status", "DHR1710"));

    await act(async () => {
      resolveFirst(makeOrder({ code: "DHR1710", productName: "Đề ban đầu #21", state: "PENDING_PAYMENT", fulfilledAt: undefined }));
      await Promise.resolve();
    });
    // Signal received during GET #1 triggers immediate catch-up GET #2
    expect(await screen.findByText("Đề R1-10 sau tín hiệu sớm")).toBeVisible();

    // R1-7: overlapping stale GET #3 -> 403 (#4) -> 503 (#5) -> resolve stale #3 -> fresh 200 (#6)
    const orderKey = MY_ORDER_DETAIL_QUERY_KEY("DHR1710", STUDENT_SESSION.id);
    void view.client.refetchQueries({ queryKey: orderKey });
    await waitFor(() => expect(call).toBe(3));
    await act(async () => {
      await view.client.refetchQueries({ queryKey: orderKey });
    });
    expect(screen.queryByText("Đề R1-10 sau tín hiệu sớm")).toBeNull();
    expect(screen.getByRole("heading", { level: 1, name: "Bạn không có quyền xem đơn hàng này" })).toBeVisible();

    await act(async () => {
      await view.client.refetchQueries({ queryKey: orderKey });
    });
    expect(screen.queryByText("Đề R1-10 sau tín hiệu sớm")).toBeNull();

    await act(async () => {
      resolveStale(makeOrder({ code: "DHR1710", productName: "Đề cũ bị bỏ #21", state: "FULFILLED" }));
      await Promise.resolve();
    });
    expect(screen.queryByText("Đề cũ bị bỏ #21")).toBeNull();

    await act(async () => {
      await view.client.refetchQueries({ queryKey: orderKey });
    });
    expect(await screen.findByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
    view.unmount();
  });

  it("R2-5 (#21): đổi ?order= tại chỗ khi hub giữ healthy vẫn gọi attachToHealthy(true) cho cache PENDING_PAYMENT của đơn mới", async () => {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 60_000 } },
    });
    client.setQueryData(
      MY_ORDER_DETAIL_QUERY_KEY("DHR25A", STUDENT_SESSION.id),
      makeOrder({ code: "DHR25A", state: "PENDING_PAYMENT", fulfilledAt: undefined }),
    );
    client.setQueryData(
      MY_ORDER_DETAIL_QUERY_KEY("DHR25B", STUDENT_SESSION.id),
      makeOrder({ code: "DHR25B", state: "PENDING_PAYMENT", fulfilledAt: undefined }),
    );
    const loadOrderDetail = vi.fn(async (code: string) =>
      makeOrder({ code, state: "PENDING_PAYMENT", fulfilledAt: undefined }),
    );

    navState.search = "order=DHR25A";
    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          loadOrderDetail={loadOrderDetail}
        />
      </RealtimeProvider>,
      { client },
    );

    await waitFor(() => expect(loadOrderDetail).toHaveBeenCalledWith("DHR25A"));

    navState.search = "order=DHR25B";
    view.rerender(
      <RealtimeProvider hub={hub}>
        <CheckoutResultView
          loadCurrentSession={async () => STUDENT_SESSION}
          loadOrderDetail={loadOrderDetail}
        />
      </RealtimeProvider>,
    );
    await act(async () => {
      await new Promise((r) => setTimeout(r, 50));
    });

    expect(loadOrderDetail).toHaveBeenCalledWith("DHR25B");
    view.unmount();
  });
});
