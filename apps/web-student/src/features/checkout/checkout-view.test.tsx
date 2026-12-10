import { focusManager, QueryClient } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { NextIntlClientProvider } from "next-intl";
import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  CHECKOUT_QUOTE_QUERY_KEY,
  type CreateOrderResponse,
  OrderConflictError,
  type PriceQuote,
  ProductGoneError,
} from "@/features/checkout/api";
import type { OrderDetail } from "@/features/orders/api";
import type * as SessionApi from "@/features/session/api";
import type { ProductDetail } from "@/features/storefront/types";
import { ApiStatusError } from "@/lib/api/client";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { QueryProvider } from "@/providers/query-provider";
import { renderWithProviders } from "@/test/render";
import { ADMIN_SESSION, STUDENT_SESSION } from "@/test/storefront-fixtures";
import { CheckoutView } from "./checkout-view";

const mocks = vi.hoisted(() => ({
  replace: vi.fn(),
  refreshSession: vi.fn(),
  clearSessionBestEffort: vi.fn(),
}));

const navState = {
  pathname: "/checkout/HSA-FULL-01",
  search: "",
};

vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: mocks.replace }),
  usePathname: () => navState.pathname,
  useSearchParams: () => new URLSearchParams(navState.search),
}));

vi.mock("@/features/session/api", async (importOriginal) => {
  const actual = await importOriginal<typeof SessionApi>();
  return {
    ...actual,
    refreshSession: mocks.refreshSession,
    clearSessionBestEffort: mocks.clearSessionBestEffort,
  };
});

function makeProduct(overrides: Partial<ProductDetail> = {}): ProductDetail {
  return {
    code: "HSA-FULL-01",
    name: "Đề thi thử ĐGNL HSA số 1",
    format: "FULL",
    examKind: { code: "HSA", nameVi: "Đánh giá năng lực HSA", nameEn: "HSA Aptitude Exam" },
    buildMode: "STANDARD",
    attemptsGranted: 2,
    listPrice: 300000,
    price: 250000,
    versionNo: 2,
    questionCount: { min: 150, max: 150 },
    durationMinutes: { min: 195, max: 195 },
    benefits: { aiExplanation: true, strengthWeakness: true, note: "Ghi chú từ đề" },
    choices: [],
    omittedEssayGroups: [],
    parts: [],
    scoring: { maxScore: 150 },
    ...overrides,
  };
}

function makeQuote(overrides: Partial<PriceQuote> = {}): PriceQuote {
  return {
    productCode: "HSA-FULL-01",
    productName: "Đề thi thử ĐGNL HSA số 1",
    listPrice: 300000,
    finalPrice: 250000,
    attemptsGranted: 2,
    discountApplied: "PROMOTION_ONLY",
    versionNo: 2,
    changed: false,
    voucherNotBetter: false,
    promotion: {
      id: "promo-1",
      name: "Ưu đãi tháng 11",
      discountType: "AMOUNT",
      discountValue: 50000,
      discountVnd: 50000,
      endsAt: "2026-12-01T00:00:00Z",
    },
    ...overrides,
  };
}

function makeOrderDetail(overrides: Partial<OrderDetail> = {}): OrderDetail {
  return {
    id: "ord-1",
    code: "DH261121NEW",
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
    promotionDiscountVnd: 50000,
    voucherDiscountVnd: 0,
    discountApplied: "PROMOTION_ONLY",
    amountDueVnd: 250000,
    attemptsGranted: 2,
    benefits: { aiExplanation: true, strengthWeakness: true } as unknown as OrderDetail["benefits"],
    paymentMethod: "VNPAY",
    state: "PENDING_PAYMENT",
    createdAt: "2026-11-21T03:00:00Z",
    updatedAt: "2026-11-21T03:00:00Z",
    items: [],
    payments: [],
    history: [],
    ...overrides,
  };
}

describe("CheckoutView", () => {
  beforeEach(() => {
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";
    mocks.replace.mockReset();
    mocks.refreshSession.mockReset();
    mocks.refreshSession.mockResolvedValue(undefined);
    mocks.clearSessionBestEffort.mockReset();
    mocks.clearSessionBestEffort.mockResolvedValue(undefined);
    window.sessionStorage.clear();
  });

  it("tạo đơn VNPAY và chuyển tới paymentUrl với đúng Idempotency-Key + chống click đúp (AC-11)", async () => {
    const user = userEvent.setup();
    let resolveOrder!: (value: CreateOrderResponse) => void;
    const submitOrder = vi.fn(
      () =>
        new Promise<CreateOrderResponse>((resolve) => {
          resolveOrder = resolve;
        }),
    );
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeInTheDocument();
    expect(screen.getByText("Đề thi thử ĐGNL HSA số 1")).toHaveAttribute("data-exam-content");
    expect(screen.getByText(/Sau khi hoàn tất, bài thi sẽ được cấp cho tài khoản/)).toHaveTextContent(
      STUDENT_SESSION.username,
    );
    // R1-63: quyền lợi hiển thị rõ Có / Không cho trình đọc màn hình
    expect(screen.getByText("Giải thích bằng AI: Có")).toBeInTheDocument();
    expect(screen.getByText("Đánh giá điểm mạnh, điểm yếu: Có")).toBeInTheDocument();
    expect(screen.queryByText(/Ôn luyện bổ sung|Mức xem kết quả/)).toBeNull();

    const payButton = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.dblClick(payButton);

    // R1-65: giữ nguyên nhãn nút khi loading
    expect(payButton).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByRole("button", { name: "Đang tạo đơn hàng..." })).toBeNull();

    expect(submitOrder).toHaveBeenCalledTimes(1);
    expect(submitOrder).toHaveBeenCalledWith(
      {
        code: "HSA-FULL-01",
        expectedAccountId: STUDENT_SESSION.id,
        expectedAmountDue: 250000,
        expectedVersionNo: 2,
      },
      expect.any(String),
    );

    resolveOrder({
      next: "REDIRECT",
      order: makeOrderDetail(),
      paymentUrl: "http://localhost:8080/mock-vnpay?vnp_TxnRef=DH261121NEW01",
    });

    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith("http://localhost:8080/mock-vnpay?vnp_TxnRef=DH261121NEW01"),
    );
  });

  it("chuyển sang /checkout/result khi đơn 0 đ voucher (FULFILLED), next=CHECKING với 0 đ voucher, hoặc 0 đ không voucher (AC-4, AC-5, R1-8, R1-48)", async () => {
    const user = userEvent.setup();
    const navigateFree = vi.fn();

    const freeVoucherQuote = makeQuote({
      finalPrice: 0,
      discountApplied: "VOUCHER_ONLY",
      promotion: undefined,
      voucher: {
        id: "v-free",
        code: "MIENPHI",
        name: "100%",
        discountType: "PERCENT",
        discountValue: 100,
        discountVnd: 300000,
        combinable: false,
      },
    });

    const freeView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => freeVoucherQuote}
        submitOrder={vi.fn().mockResolvedValue({
          next: "FULFILLED",
          order: makeOrderDetail({ code: "DHFREE01", state: "FULFILLED", amountDueVnd: 0, voucherDiscountVnd: 300000 }),
        })}
        navigate={navigateFree}
      />,
    );

    expect(await screen.findByText("0 đ (đã áp dụng voucher)")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Dùng voucher và nhận bài thi" }));
    await waitFor(() => expect(navigateFree).toHaveBeenCalledWith("/checkout/result?order=DHFREE01"));
    freeView.unmount();

    // AC-5: 0 đ voucher trả next=CHECKING
    const navigateChecking = vi.fn();
    const checkingView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => freeVoucherQuote}
        submitOrder={vi.fn().mockResolvedValue({
          next: "CHECKING",
          order: makeOrderDetail({ code: "DHCHK01", state: "PAID", paymentMethod: "FREE", amountDueVnd: 0 }),
        })}
        navigate={navigateChecking}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Dùng voucher và nhận bài thi" }));
    await waitFor(() =>
      expect(navigateChecking).toHaveBeenCalledWith("/checkout/result?order=DHCHK01&state=checking"),
    );
    checkingView.unmount();

    // R1-8: đơn 0 đ KHÔNG có voucher hiện nhãn trung lập
    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct({ listPrice: 0, price: 0 }) }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () =>
          makeQuote({
            listPrice: 0,
            finalPrice: 0,
            discountApplied: "NONE",
            promotion: undefined,
            voucher: undefined,
          })
        }
      />,
    );

    expect(await screen.findByRole("button", { name: "Nhận bài thi miễn phí" })).toBeInTheDocument();
    expect(screen.queryByText("0 đ (đã áp dụng voucher)")).toBeNull();
  });

  it("hiện banner giá thay đổi khi lệch ?v/&p và sau 409 PRICE_CHANGED (AC-8)", async () => {
    const user = userEvent.setup();
    navState.search = "v=1&p=200000";

    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(
        new OrderConflictError(
          "PRICE_CHANGED",
          "Giá thay đổi",
          makeQuote({ finalPrice: 280000, versionNo: 3, changed: true }),
        ),
      )
      .mockResolvedValueOnce({
        next: "REDIRECT",
        order: makeOrderDetail({ amountDueVnd: 280000 }),
        paymentUrl: "http://mock/pay",
      });

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={async () => ({ status: "ok", product: makeProduct({ versionNo: 3 }) })}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote({ versionNo: 2, finalPrice: 250000, changed: true })}
        submitOrder={submitOrder}
        navigate={vi.fn()}
      />,
    );

    await screen.findByRole("heading", { name: "Giá hoặc quyền lợi đã thay đổi" });
    const statusBanner = screen.getByRole("heading", { name: "Giá hoặc quyền lợi đã thay đổi" }).closest('[role="status"]');
    expect(statusBanner).not.toBeNull();
    expect(statusBanner).toHaveTextContent("250.000 đ");
    expect(statusBanner).toHaveTextContent("200.000 đ");

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    await waitFor(() => expect(screen.getAllByText(/280\.000 đ/).length).toBeGreaterThan(0));
    await waitFor(() => expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled());

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(submitOrder).toHaveBeenLastCalledWith(
      expect.objectContaining({
        expectedAmountDue: 280000,
        expectedVersionNo: 3,
      }),
      expect.any(String),
    );
  });

  it("409 PRICE_CHANGED không cần ?v/&p vẫn hiện giá cũ và giá mới trong role=status và reset VoucherBox (R1-4, R1-28, R1-49)", async () => {
    const user = userEvent.setup();
    navState.search = "";

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(makeQuote({ versionNo: 2, finalPrice: 250000, changed: false }))
      .mockResolvedValueOnce(
        makeQuote({
          versionNo: 2,
          finalPrice: 200000,
          discountApplied: "VOUCHER_ONLY",
          promotion: undefined,
          voucher: {
            id: "v-1",
            code: "GIAM50K",
            name: "50k",
            discountType: "AMOUNT",
            discountValue: 50000,
            discountVnd: 50000,
            combinable: false,
          },
        }),
      );

    const submitOrder = vi.fn().mockRejectedValueOnce(
      new OrderConflictError(
        "PRICE_CHANGED",
        "Price changed",
        makeQuote({ finalPrice: 280000, versionNo: 3, changed: false, voucher: undefined }),
      ),
    );

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={async () => ({ status: "ok", product: makeProduct({ versionNo: 3 }) })}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
      />,
    );

    await user.type(await screen.findByLabelText("Nhập mã giảm giá"), "GIAM50K");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã GIAM50K/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));

    const statusBanner = await screen.findByRole("status");
    expect(statusBanner).toHaveTextContent("Giá hoặc quyền lợi đã thay đổi");
    expect(statusBanner).toHaveTextContent("200.000 đ");
    expect(statusBanner).toHaveTextContent("280.000 đ");
    // R1-4 / R1-28: VoucherBox phải xóa input và banner voucher cũ
    expect(screen.queryByText(/Đã áp dụng mã GIAM50K/)).toBeNull();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");
  });

  it("VoucherBox trả changed:true / lệch versionNo kích hoạt hasBaselineMismatch (R1-26)", async () => {
    const user = userEvent.setup();
    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(makeQuote({ versionNo: 2, finalPrice: 250000, changed: false }))
      .mockResolvedValueOnce(
        makeQuote({
          versionNo: 3,
          finalPrice: 260000,
          changed: true,
        }),
      );

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={async () => ({ status: "ok", product: makeProduct({ versionNo: 3 }) })}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
      />,
    );

    await user.type(await screen.findByLabelText("Nhập mã giảm giá"), "TESTCODE");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));

    const statusBanner = await screen.findByRole("status");
    expect(statusBanner).toHaveTextContent("Giá hoặc quyền lợi đã thay đổi");
    expect(statusBanner).toHaveTextContent("260.000 đ");
  });

  it("giữ Idempotency-Key khi lỗi 500 và tạo khóa mới khi 409/422; xử lý 422 VOUCHER_*, PAYMENT_ATTEMPTS_EXCEEDED và 401 (R1-2, R1-19, R1-20, R1-21, R1-51)", async () => {
    const user = userEvent.setup();
    const loadCurrentSession = vi.fn().mockResolvedValue(STUDENT_SESSION);
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Server error"))
      .mockRejectedValueOnce(new ApiStatusError(422, "Exhausted", { code: "VOUCHER_EXHAUSTED" }))
      .mockRejectedValueOnce(new ApiStatusError(422, "Exceeded", { code: "PAYMENT_ATTEMPTS_EXCEEDED" }))
      .mockRejectedValueOnce(new ApiStatusError(401, "Unauthorized"));

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={loadCurrentSession}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
        submitOrder={submitOrder}
      />,
    );

    const payBtn = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });

    // Lần 1: 500 -> giữ key
    await user.click(payBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("Không thể tạo đơn hàng");
    const firstKey = submitOrder.mock.calls[0]![1];

    // Lần 2: retry sau 500 phải dùng CÙNG Idempotency-Key, lần 2 trả 422 VOUCHER_EXHAUSTED -> xóa key
    await user.click(payBtn);
    expect(submitOrder.mock.calls[1]![1]).toBe(firstKey);
    expect(await screen.findByRole("alert")).toHaveTextContent("Mã giảm giá đã hết lượt sử dụng.");

    // Lần 3: sau 422 phải tạo key MỚI, trả 422 PAYMENT_ATTEMPTS_EXCEEDED
    await user.click(payBtn);
    const thirdKey = submitOrder.mock.calls[2]![1];
    expect(thirdKey).not.toBe(firstKey);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Đơn đã vượt quá số lần tạo giao dịch thanh toán",
    );

    // Lần 4: 401 trên submitOrder kích hoạt sessionQuery.refetch()
    const callsBefore = loadCurrentSession.mock.calls.length;
    await user.click(payBtn);
    await waitFor(() => expect(loadCurrentSession.mock.calls.length).toBeGreaterThan(callsBefore));
  });

  it("cảnh báo ACCOUNT_CHANGED khi đổi tài khoản tab khác, reset VoucherBox và không fallback về phiên cũ khi refetch lỗi (AC-7, R1-3, R1-22)", async () => {
    const user = userEvent.setup();
    const otherStudent = { ...STUDENT_SESSION, id: "user-other-2", username: "student02", fullName: "Học viên 02" };
    const loadCurrentSession = vi
      .fn()
      .mockResolvedValueOnce(STUDENT_SESSION)
      .mockResolvedValue(otherStudent);

    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new OrderConflictError("ACCOUNT_CHANGED", "Account changed"))
      .mockResolvedValueOnce({
        next: "REDIRECT",
        order: makeOrderDetail({ userId: otherStudent.id, buyerUsername: otherStudent.username }),
        paymentUrl: "http://mock/pay-2",
      });

    const firstAccountView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={loadCurrentSession}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
        submitOrder={submitOrder}
        navigate={vi.fn()}
      />,
    );

    await user.type(await screen.findByLabelText("Nhập mã giảm giá"), "OLDCODE");
    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Tài khoản đăng nhập đã thay đổi");
    expect(alert).toHaveTextContent("student02");
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Tiếp tục với student02" }));
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    expect(payBtn).toBeEnabled();
    await user.click(payBtn);

    expect(submitOrder).toHaveBeenLastCalledWith(
      expect.objectContaining({
        expectedAccountId: "user-other-2",
      }),
      expect.any(String),
    );
    firstAccountView.unmount();

    // R1-3 / R1-22: nếu refetch thất bại sau 409 ACCOUNT_CHANGED thì chuyển về /login, không hiện xung đột giả student01 -> student01
    const failRefetchSession = vi
      .fn()
      .mockResolvedValueOnce(STUDENT_SESSION)
      .mockRejectedValueOnce(new ApiStatusError(500, "Session error"));
    const navFail = vi.fn();

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={failRefetchSession}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
        submitOrder={vi.fn().mockRejectedValueOnce(new OrderConflictError("ACCOUNT_CHANGED", "Changed"))}
        navigate={navFail}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));

    await waitFor(() =>
      expect(navFail).toHaveBeenCalledWith("/login?callbackUrl=%2Fcheckout%2FHSA-FULL-01"),
    );
    expect(screen.queryByText(/nhưng phiên hiện tại đang là student01/)).toBeNull();
  });

  it("hiện banner đang có lượt, khóa mua khi checking / access loading / access error, và xử lý IN_PROGRESS với 0 lượt (AC-9, R1-5, R1-25, R1-27)", async () => {
    const user = userEvent.setup();

    // R1-25: accessQuery đang loading -> nút mua bị khóa và có aria-busy
    const pendingView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={() => new Promise(() => {})}
        requestQuote={async () => makeQuote()}
      />,
    );
    const pendingPayBtn = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    expect(pendingPayBtn).toBeDisabled();
    expect(pendingPayBtn).toHaveAttribute("aria-busy", "true");
    pendingView.unmount();

    // R1-25: accessQuery lỗi -> nút mua bị khóa + có alert và nút Thử lại
    const loadAccessFail = vi
      .fn()
      .mockRejectedValueOnce(new Error("network"))
      .mockResolvedValueOnce({
        kind: "rows",
        rows: [
          {
            code: "HSA-FULL-01",
            state: "CAN_START",
            attemptsLeft: 2,
            entitlementId: "ent-1",
            hasPendingFulfillment: false,
          },
        ],
      });
    const errAccessView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={loadAccessFail}
        requestQuote={async () => makeQuote()}
      />,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa kiểm tra được quyền sử dụng");
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Bạn đang có 2 lượt với bài thi này")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Vào bài thi" })).toHaveAttribute("href", "/prepare/ent-1");
    expect(screen.getByRole("button", { name: "Mua thêm lượt" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled();
    errAccessView.unmount();

    // R1-5 / R1-27: IN_PROGRESS với attemptsLeft: 0 dùng existingInProgressTitle và encodeURIComponent
    const inProgressView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({
          kind: "rows",
          rows: [
            {
              code: "HSA-FULL-01",
              state: "IN_PROGRESS",
              attemptsLeft: 0,
              activeAttemptId: "att/1?x",
              hasPendingFulfillment: false,
            },
          ],
        })}
        requestQuote={async () => makeQuote()}
      />,
    );
    expect(await screen.findByText("Bạn đang có lượt làm dở (0 lượt với bài thi này)")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Tiếp tục" })).toHaveAttribute("href", "/attempts/att%2F1%3Fx");
    inProgressView.unmount();

    // R1-5: số ít trong tiếng Anh ("1 attempt")
    const enSingularView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({
          kind: "rows",
          rows: [
            {
              code: "HSA-FULL-01",
              state: "CAN_START",
              attemptsLeft: 1,
              entitlementId: "ent-1",
              hasPendingFulfillment: false,
            },
          ],
        })}
        requestQuote={async () => makeQuote()}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(await screen.findByText("You currently have 1 attempt for this exam")).toBeInTheDocument();
    enSingularView.unmount();

    // CHECKING banner khóa mua
    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({
          kind: "rows",
          rows: [
            {
              code: "HSA-FULL-01",
              state: "CHECKING",
              attemptsLeft: 0,
              hasPendingFulfillment: true,
              pendingOrderCode: "DH_CHECKING_9",
            },
          ],
        })}
        requestQuote={async () => makeQuote()}
      />,
    );

    expect(await screen.findByText("Đang kiểm tra đơn DH_CHECKING_9")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Xem trạng thái thanh toán" })).toHaveAttribute(
      "href",
      "/checkout/result?order=DH_CHECKING_9&state=checking",
    );
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
  });

  it("hiện lỗi phiên 500 với initialProduct và cho phép Thử lại (R1-1, R1-23, R1-60)", async () => {
    const user = userEvent.setup();
    const loadCurrentSession = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Session down"))
      .mockResolvedValueOnce(STUDENT_SESSION);

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={loadCurrentSession}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Không thể tải thông tin thanh toán" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeInTheDocument();
  });

  it("hiển thị 410 ngừng bán khi load hoặc khi bấm thanh toán trả 410 và bọc data-exam-content cho gone/promotion (AC-10, R1-59)", async () => {
    const user = userEvent.setup();
    const goneView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
        submitOrder={vi.fn().mockRejectedValueOnce(new ProductGoneError({ code: "HSA-FULL-01", name: "Đề HSA" }))}
      />,
    );

    expect(await screen.findByText("Ưu đãi tháng 11")).toHaveAttribute("data-exam-content");
    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(await screen.findByRole("heading", { level: 1, name: "Bài thi này hiện đã ngừng bán" })).toBeInTheDocument();
    expect(screen.getByText("Đề HSA")).toHaveAttribute("data-exam-content");
    expect(screen.getByRole("link", { name: "Về danh mục bài thi" })).toHaveAttribute("href", "/exams");
    goneView.unmount();
  });

  it("reset state khi đổi prop code và cô lập cache quote theo userId (R1-7, R1-29, R2-14)", async () => {
    expect(CHECKOUT_QUOTE_QUERY_KEY("HSA-FULL-01", 2, 250000, "stu-a")).not.toEqual(
      CHECKOUT_QUOTE_QUERY_KEY("HSA-FULL-01", 2, 250000, "stu-b"),
    );

    const user = userEvent.setup();
    const requestQuote = vi.fn(async ({ code }: { code: string }) =>
      makeQuote({ productCode: code, versionNo: code === "HSA-FULL-01" ? 2 : 5 }),
    );
    const submitOrder = vi.fn().mockRejectedValue(new ApiStatusError(500, "Server down"));

    const view = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct({ code: "HSA-FULL-01" }) }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(await screen.findByRole("alert")).toBeInTheDocument();

    view.rerender(
      <CheckoutView
        code="HSA-FULL-02"
        initialProduct={{ status: "ok", product: makeProduct({ code: "HSA-FULL-02", name: "Đề HSA số 2", versionNo: 5 }) }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
      />,
    );

    await waitFor(() => expect(screen.queryByRole("alert")).toBeNull());
    expect(await screen.findByText("Phiên bản v5")).toBeInTheDocument();
    view.unmount();

    // R2-14: dùng chung QueryClient giữa 2 tài khoản -> user B phải gọi requestQuote mới
    const sharedClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const sharedQuoteLoader = vi.fn(async () => makeQuote({ productCode: "HSA-FULL-01", versionNo: 2 }));
    const otherStudent = { ...STUDENT_SESSION, id: "user-other-2", username: "student02", fullName: "Học viên 02" };

    const viewA = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={sharedQuoteLoader}
      />,
      { client: sharedClient },
    );
    expect(await screen.findByText("Phiên bản v2")).toBeInTheDocument();
    expect(sharedQuoteLoader).toHaveBeenCalledTimes(1);
    viewA.unmount();

    sharedClient.removeQueries({ queryKey: ["session"] });
    const viewB = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => otherStudent}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={sharedQuoteLoader}
      />,
      { client: sharedClient },
    );
    expect(await within(screen.getByRole("main")).findByText("student02")).toBeInTheDocument();
    await waitFor(() => expect(sharedQuoteLoader).toHaveBeenCalledTimes(2));
    viewB.unmount();
  });

  it("401 qua QueryProvider làm mới phiên trước khi đẩy về /login, chặn admin và tuân thủ song ngữ en (AC-12, R1-24, R1-59, R1-63)", async () => {
    const navigateRefresh = vi.fn();
    navState.search = "v=2&p=250000";

    // 401 khi refreshSession thành công -> giữ skeleton và reload URL hiện tại, không đẩy /login
    const refreshView = render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={navigateRefresh}>
          <CheckoutView
            code="HSA-FULL-01"
            loadCurrentSession={vi
              .fn()
              .mockRejectedValue(new ApiStatusError(401, "Unauthorized", { code: "UNAUTHORIZED" }))}
          />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    expect(screen.getByRole("status", { name: "Đang tải" })).toHaveAttribute("aria-busy", "true");
    await waitFor(() => expect(mocks.refreshSession).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(navigateRefresh).toHaveBeenCalledWith(window.location.href));
    refreshView.unmount();

    // 401 khi refreshSession cũng 401 -> QueryProvider chuyển về /login kèm callbackUrl
    mocks.refreshSession.mockRejectedValueOnce(new ApiStatusError(401, "Expired"));
    const navigateGuest = vi.fn();
    const guestView = render(
      <NextIntlClientProvider locale="vi" messages={viMessages} timeZone="Asia/Ho_Chi_Minh">
        <QueryProvider navigate={navigateGuest}>
          <CheckoutView
            code="HSA-FULL-01"
            loadCurrentSession={vi
              .fn()
              .mockRejectedValue(new ApiStatusError(401, "Unauthorized", { code: "UNAUTHORIZED" }))}
          />
        </QueryProvider>
      </NextIntlClientProvider>,
    );

    await waitFor(() =>
      expect(navigateGuest).toHaveBeenCalledWith(
        `http://localhost:3000/login?callbackUrl=${encodeURIComponent(window.location.href)}`,
      ),
    );
    guestView.unmount();

    const adminView = renderWithProviders(
      <CheckoutView code="HSA-FULL-01" loadCurrentSession={async () => ADMIN_SESSION} />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Tài khoản quản trị" })).toBeInTheDocument();
    adminView.unmount();

    renderWithProviders(
      <CheckoutView
        code="HSA-SUBJ-MATH"
        initialProduct={{
          status: "ok",
          product: makeProduct({
            code: "HSA-SUBJ-MATH",
            format: "SUBJECT",
            scopeLabel: { nameVi: "Toán học", nameEn: "Mathematics" },
          }),
        }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote({ productCode: "HSA-SUBJ-MATH" })}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Confirm purchase" })).toBeInTheDocument();
    expect(screen.getByText("HSA Aptitude Exam")).not.toHaveAttribute("data-exam-content");
    expect(screen.getByText("Đề thi thử ĐGNL HSA số 1")).toHaveAttribute("data-exam-content");
    expect(await screen.findByText("Ưu đãi tháng 11")).toHaveAttribute("data-exam-content");
    expect(screen.getByText("AI explanations: Yes")).toBeInTheDocument();
    expect(screen.getByText("Strengths and weaknesses report: Yes")).toBeInTheDocument();
    expect(screen.queryByText(/Extra practice|Result detail/)).toBeNull();

    const mainEl = screen.getByRole("main");
    expect(mainEl).toHaveClass("max-w-[1440px]");
    expect(within(mainEl).getByRole("link", { name: "Back to exam" })).toHaveClass("focus-visible:ring-primary-text");
    expect(within(mainEl).getByRole("link", { name: "Sign in with another account" })).toHaveClass(
      "focus-visible:ring-primary-text",
    );
  });

  it("áp dụng voucher hợp lệ trên ?v=&p= không hiện cảnh báo sai giá nhưng đổi versionNo vẫn cảnh báo (R2-1)", async () => {
    const user = userEvent.setup();
    navState.search = "v=2&p=250000";

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(makeQuote({ versionNo: 2, finalPrice: 250000, changed: false }))
      .mockResolvedValueOnce(
        makeQuote({
          versionNo: 2,
          finalPrice: 200000,
          discountApplied: "VOUCHER_ONLY",
          promotion: undefined,
          voucher: {
            id: "v-1",
            code: "GIAM50K",
            name: "Giam 50K",
            discountType: "AMOUNT",
            discountValue: 50000,
            discountVnd: 50000,
            combinable: false,
          },
          changed: true,
        }),
      )
      .mockResolvedValueOnce(
        makeQuote({
          versionNo: 3,
          finalPrice: 220000,
          discountApplied: "VOUCHER_ONLY",
          promotion: undefined,
          voucher: {
            id: "v-2",
            code: "GIAM50K",
            name: "Giam 50K",
            discountType: "AMOUNT",
            discountValue: 50000,
            discountVnd: 50000,
            combinable: false,
          },
          changed: true,
        }),
      );

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={async () => ({ status: "ok", product: makeProduct({ versionNo: 3 }) })}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
      />,
    );

    const input = await screen.findByLabelText("Nhập mã giảm giá");
    await user.type(input, "GIAM50K");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));

    expect(await screen.findByText(/Đã áp dụng mã GIAM50K/)).toBeInTheDocument();
    expect(requestQuote).toHaveBeenNthCalledWith(2, {
      code: "HSA-FULL-01",
      voucherCode: "GIAM50K",
      seenVersionNo: 2,
    });
    expect(requestQuote.mock.calls[1]![0]).not.toHaveProperty("seenPrice");
    expect(screen.queryByRole("heading", { name: "Giá hoặc quyền lợi đã thay đổi" })).toBeNull();

    // Khi response voucher tăng versionNo -> vẫn phải hiện banner cảnh báo thay đổi giá/phiên bản
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("heading", { name: "Giá hoặc quyền lợi đã thay đổi" })).toBeInTheDocument();
  });

  it("xóa priceChangedSeen khi xác nhận đổi tài khoản (R2-2) và giữ form khi background session refetch lỗi (R2-4)", async () => {
    const user = userEvent.setup();
    const otherStudent = { ...STUDENT_SESSION, id: "user-other-2", username: "student02", fullName: "Học viên 02" };
    const loadCurrentSession = vi
      .fn()
      .mockResolvedValueOnce(STUDENT_SESSION)
      .mockResolvedValue(otherStudent);
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(
        new OrderConflictError(
          "PRICE_CHANGED",
          "Price changed",
          makeQuote({ finalPrice: 280000, versionNo: 3, changed: false }),
        ),
      )
      .mockRejectedValueOnce(new OrderConflictError("ACCOUNT_CHANGED", "Account changed"));

    const ackView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={loadCurrentSession}
        loadProduct={async () => ({ status: "ok", product: makeProduct({ versionNo: 3 }) })}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote({ versionNo: 2, finalPrice: 250000, changed: false })}
        submitOrder={submitOrder}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(await screen.findByRole("heading", { name: "Giá hoặc quyền lợi đã thay đổi" })).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled());

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(await screen.findByRole("heading", { name: "Tài khoản đăng nhập đã thay đổi" })).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Tiếp tục với student02" }));
    await waitFor(() =>
      expect(screen.queryByRole("heading", { name: "Giá hoặc quyền lợi đã thay đổi" })).toBeNull(),
    );
    ackView.unmount();

    // R2-4: background sessionQuery refetch (focus) lỗi 500 -> giữ nguyên form checkout và mã đã nhập
    const bgSessionLoader = vi
      .fn()
      .mockResolvedValueOnce(STUDENT_SESSION)
      .mockRejectedValueOnce(new ApiStatusError(500, "Transient session blip"));

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={bgSessionLoader}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote()}
      />,
    );

    const voucherInput = await screen.findByLabelText("Nhập mã giảm giá");
    await user.type(voucherInput, "KEEPME");

    try {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
      await waitFor(() => expect(bgSessionLoader).toHaveBeenCalledTimes(2));
    } finally {
      focusManager.setFocused(undefined);
    }

    expect(screen.getByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Không thể tải thông tin thanh toán" })).toBeNull();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("KEEPME");
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled();
  });

  it("xử lý requestQuote 410 ngừng bán (R2-17), 422 VOUCHER_EXHAUSTED reset VoucherBox + refetch quote (R2-18), VoucherBox 401 refetch session (R2-3, R2-16) và access forbidden (R2-23)", async () => {
    const user = userEvent.setup();

    // R2-17: requestQuote ban đầu trả 410 ProductGoneError
    const goneView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={vi.fn().mockRejectedValueOnce(new ProductGoneError({ code: "HSA-FULL-01", name: "Đề HSA ngừng bán" }))}
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Bài thi này hiện đã ngừng bán" })).toBeInTheDocument();
    expect(screen.getByText("Đề HSA ngừng bán")).toHaveAttribute("data-exam-content");
    goneView.unmount();

    // R2-18 + R2-3 + R2-16: áp dụng voucher trước -> submitOrder 422 VOUCHER_EXHAUSTED xóa overrideQuote, reset VoucherBox & refetch baseQuoteQuery;
    // VoucherBox 401 gọi sessionQuery.refetch() và hiện lỗi chung khi session vẫn sống
    const baseAfterExhausted = makeQuote({ finalPrice: 250000, voucher: undefined });
    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(makeQuote({ finalPrice: 250000, voucher: undefined }))
      .mockResolvedValueOnce(
        makeQuote({
          finalPrice: 200000,
          discountApplied: "VOUCHER_ONLY",
          promotion: undefined,
          voucher: {
            id: "v-1",
            code: "GIAM50K",
            name: "Giam 50K",
            discountType: "AMOUNT",
            discountValue: 50000,
            discountVnd: 50000,
            combinable: false,
          },
        }),
      )
      .mockResolvedValueOnce(baseAfterExhausted)
      .mockRejectedValueOnce(new ApiStatusError(401, "Unauthorized", { code: "UNAUTHORIZED" }));

    const loadSessionSpy = vi.fn().mockResolvedValue(STUDENT_SESSION);
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(422, "Exhausted", { code: "VOUCHER_EXHAUSTED" }))
      .mockRejectedValueOnce(new ApiStatusError(401, "Unauthorized", { code: "UNAUTHORIZED" }));

    const voucherResetView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={loadSessionSpy}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
      />,
    );

    const voucherInput = await screen.findByLabelText("Nhập mã giảm giá");
    await user.type(voucherInput, "GIAM50K");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã GIAM50K/)).toBeInTheDocument();
    expect(screen.getByText("200.000 đ")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("Mã giảm giá đã hết lượt sử dụng.");
    expect(screen.queryByText(/Đã áp dụng mã GIAM50K/)).toBeNull();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");
    await waitFor(() => expect(requestQuote).toHaveBeenCalledTimes(3));
    expect(screen.getByText("250.000 đ")).toBeInTheDocument();

    // R2-3 + R2-16: VoucherBox 401 -> refetch session, session vẫn sống -> hiện lỗi chung ở VoucherBox
    const sessionCallsBeforeVoucher401 = loadSessionSpy.mock.calls.length;
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "ANYCODE");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    await waitFor(() => expect(loadSessionSpy.mock.calls.length).toBeGreaterThan(sessionCallsBeforeVoucher401));
    expect(await screen.findByText("Không thể áp dụng mã giảm giá. Vui lòng thử lại.")).toBeInTheDocument();

    // R2-3: submitOrder 401 -> refetch session, session vẫn sống -> hiện lỗi chung ở Summary
    const sessionCallsBeforeSubmit401 = loadSessionSpy.mock.calls.length;
    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    await waitFor(() => expect(loadSessionSpy.mock.calls.length).toBeGreaterThan(sessionCallsBeforeSubmit401));
    expect(await screen.findByText("Không thể tạo đơn hàng. Vui lòng thử lại.")).toBeInTheDocument();
    voucherResetView.unmount();

    // R2-23: accessQuery trả { kind: "forbidden" } -> tự refetch session và hiện alert kèm nút Thử lại
    const forbiddenSessionLoader = vi.fn().mockResolvedValue(STUDENT_SESSION);
    const forbiddenAccessLoader = vi
      .fn()
      .mockResolvedValueOnce({ kind: "forbidden" })
      .mockResolvedValueOnce({ kind: "rows", rows: [] });

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={forbiddenSessionLoader}
        loadAccess={forbiddenAccessLoader}
        requestQuote={async () => makeQuote()}
      />,
    );

    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa kiểm tra được quyền sử dụng");
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    await waitFor(() => expect(forbiddenSessionLoader).toHaveBeenCalledTimes(2));

    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(forbiddenAccessLoader).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(forbiddenSessionLoader).toHaveBeenCalledTimes(3));
    expect(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled();
  });

  it("UNI-3191: sau 409 PRICE_CHANGED đổi phiên bản, nạp lại sản phẩm để hiển thị đúng quyền lợi mới và khóa nút xác nhận khi chưa tải xong", async () => {
    const user = userEvent.setup();
    let resolveUpdatedProduct!: (value: { status: "ok"; product: ProductDetail }) => void;
    const loadProduct = vi.fn(
      () =>
        new Promise<{ status: "ok"; product: ProductDetail }>((resolve) => {
          resolveUpdatedProduct = resolve;
        }),
    );

    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(
        new OrderConflictError(
          "PRICE_CHANGED",
          "Giá hoặc phiên bản đã thay đổi",
          makeQuote({
            versionNo: 3,
            finalPrice: 280000,
            listPrice: 320000,
            attemptsGranted: 4,
            productName: "Đề thi thử ĐGNL HSA số 1 (bản mới)",
            changed: true,
          }),
        ),
      )
      .mockResolvedValueOnce({
        next: "REDIRECT",
        order: makeOrderDetail({ amountDueVnd: 280000, examVersionNo: 3 }),
        paymentUrl: "http://mock/pay-v3",
      });

    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{
          status: "ok",
          product: makeProduct({
            versionNo: 2,
            benefits: { aiExplanation: true, strengthWeakness: true, note: "Quyền lợi bản cũ v2" },
          }),
        }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={loadProduct}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote({ versionNo: 2, finalPrice: 250000, changed: false })}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    expect(await screen.findByText("Giải thích bằng AI: Có")).toBeInTheDocument();
    expect(screen.getByText("Quyền lợi bản cũ v2")).toBeInTheDocument();
    expect(loadProduct).not.toHaveBeenCalled();

    // Bấm thanh toán -> 409 PRICE_CHANGED sang v3
    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));

    await waitFor(() => expect(loadProduct).toHaveBeenCalledWith("HSA-FULL-01"));

    // Khi dữ liệu v3 chưa tải xong: khóa nút xác nhận và không hiển thị quyền lợi v2 như thể là v3
    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    expect(payBtn).toBeDisabled();
    expect(payBtn).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByText("Quyền lợi bản cũ v2")).toBeNull();
    expect(screen.queryByText("Giải thích bằng AI: Có")).toBeNull();

    // Bấm lại lúc đang tải không gửi đơn
    await user.click(payBtn);
    expect(submitOrder).toHaveBeenCalledTimes(1);

    // Tải xong sản phẩm v3 -> hiển thị đúng quyền lợi mới và mở lại nút xác nhận
    resolveUpdatedProduct({
      status: "ok",
      product: makeProduct({
        versionNo: 3,
        name: "Đề thi thử ĐGNL HSA số 1 (bản mới)",
        attemptsGranted: 4,
        benefits: { aiExplanation: false, strengthWeakness: false, note: "Quyền lợi bản mới v3" },
      }),
    });

    expect(await screen.findByText("Giải thích bằng AI: Không")).toBeInTheDocument();
    expect(screen.getByText("Đánh giá điểm mạnh, điểm yếu: Không")).toBeInTheDocument();
    expect(screen.getByText("Quyền lợi bản mới v3")).toBeInTheDocument();
    expect(screen.getByText("Đề thi thử ĐGNL HSA số 1 (bản mới)")).toBeInTheDocument();
    expect(screen.queryByText("Quyền lợi bản cũ v2")).toBeNull();

    await waitFor(() => expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled());

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    await waitFor(() =>
      expect(submitOrder).toHaveBeenLastCalledWith(
        expect.objectContaining({
          expectedVersionNo: 3,
          expectedAmountDue: 280000,
        }),
        expect.any(String),
      ),
    );
    expect(navigate).toHaveBeenCalledWith("http://mock/pay-v3");
  });

  it("UNI-3191: nạp lại phiên bản mới thất bại hoặc trả về bản cũ -> giữ khóa xác nhận và cho phép thử lại", async () => {
    const user = userEvent.setup();
    const loadProduct = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Server error"))
      .mockResolvedValueOnce({
        status: "ok",
        product: makeProduct({
          versionNo: 2,
          benefits: { aiExplanation: true, strengthWeakness: true, note: "Vẫn là bản cũ v2" },
        }),
      })
      .mockResolvedValueOnce({
        status: "ok",
        product: makeProduct({
          versionNo: 3,
          benefits: { aiExplanation: false, strengthWeakness: true, note: "Quyền lợi v3 sau thử lại" },
        }),
      });

    const submitOrder = vi.fn().mockRejectedValueOnce(
      new OrderConflictError(
        "PRICE_CHANGED",
        "Giá thay đổi",
        makeQuote({ versionNo: 3, finalPrice: 280000, changed: true }),
      ),
    );

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct({ versionNo: 2 }) }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={loadProduct}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeQuote({ versionNo: 2, finalPrice: 250000, changed: false })}
        submitOrder={submitOrder}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));

    // Lần 1: 500 -> khóa nút xác nhận và hiện alert có nút Thử lại
    const productAlert = await screen.findByRole("alert");
    expect(productAlert).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();

    // Lần 2: thử lại nhưng vẫn trả v2 (chưa khớp v3) -> vẫn khóa nút xác nhận
    await user.click(within(productAlert).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(loadProduct).toHaveBeenCalledTimes(2));
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    expect(screen.queryByText("Vẫn là bản cũ v2")).toBeNull();

    // Lần 3: thử lại trả đúng v3 -> hiện quyền lợi mới và mở nút xác nhận
    await user.click(within(screen.getByRole("alert")).getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Quyền lợi v3 sau thử lại")).toBeInTheDocument();
    expect(screen.getByText("Giải thích bằng AI: Không")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled();
  });
});
