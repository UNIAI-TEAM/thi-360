import { focusManager, QueryClient } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { NextIntlClientProvider } from "next-intl";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { addToCart, updateCartQuantity } from "@/features/cart/cart-lock";
import { cartStorageKey } from "@/features/cart/cart-store";
import type { CartQuote } from "@/features/cart/use-cart-quote";
import type { OrderDetail } from "@/features/orders/api";
import type * as SessionApi from "@/features/session/api";
import type { ProductDetail } from "@/features/storefront/types";
import { ApiStatusError } from "@/lib/api/client";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { QueryProvider } from "@/providers/query-provider";
import { renderWithProviders } from "@/test/render";
import { ADMIN_SESSION, FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import {
  type CreateOrderResponse,
  OrderConflictError,
  ProductGoneError,
  ProductUnavailableError,
} from "./api";
import { CheckoutView } from "./checkout-view";

const mocks = vi.hoisted(() => ({
  replace: vi.fn(),
  refreshSession: vi.fn(),
  clearSessionBestEffort: vi.fn(),
}));

const navState = {
  pathname: "/checkout",
  search: "from=cart",
};

vi.mock("next/navigation", () => ({
  usePathname: () => navState.pathname,
  useRouter: () => ({ push: vi.fn(), replace: mocks.replace, refresh: vi.fn() }),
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
    ...FULL_DETAIL,
    code: "HSA-FULL-01",
    name: "Đề thi thử ĐGNL HSA số 1",
    format: "FULL",
    examKind: { code: "HSA", nameVi: "Đánh giá năng lực HSA", nameEn: "HSA Aptitude Exam" },
    buildMode: "STANDARD",
    attemptsGranted: 2,
    listPrice: 300_000,
    price: 250_000,
    versionNo: 2,
    questionCount: { min: 150, max: 150 },
    durationMinutes: { min: 195, max: 195 },
    benefits: { aiExplanation: true, strengthWeakness: true, note: "Ghi chú từ đề" },
    ...overrides,
  };
}

function makeBuyNowQuote(
  overrides: {
    code?: string;
    productName?: string;
    versionNo?: number;
    quantity?: number;
    attemptsPerUnit?: number;
    listPriceVnd?: number;
    promoName?: string;
    promoDiscountVnd?: number;
    voucher?: CartQuote["voucher"];
    amountDueVnd?: number;
    quoteFingerprint?: string;
  } = {},
): CartQuote {
  const code = overrides.code ?? "HSA-FULL-01";
  const productName = overrides.productName ?? "Đề thi thử ĐGNL HSA số 1";
  const versionNo = overrides.versionNo ?? 2;
  const quantity = overrides.quantity ?? 1;
  const attemptsPerUnit = overrides.attemptsPerUnit ?? 2;
  const listPriceVnd = overrides.listPriceVnd ?? 300_000;
  const promoDiscountVnd =
    overrides.promoDiscountVnd !== undefined ? overrides.promoDiscountVnd : 50_000;
  const promoName = overrides.promoName ?? "Ưu đãi tháng 11";
  const voucherDiscount =
    overrides.voucher?.state === "APPLIED" ? overrides.voucher.discountVnd : 0;
  const priceAfterPromo = Math.max(0, listPriceVnd - promoDiscountVnd);
  const amountDueVnd =
    overrides.amountDueVnd ?? Math.max(0, priceAfterPromo * quantity - voucherDiscount);

  return {
    lines: [
      {
        position: 1,
        code,
        productType: "EXAM",
        productName,
        versionNo,
        quantity,
        attemptsPerUnit,
        status: "AVAILABLE",
        units: Array.from({ length: quantity }, (_, idx) => ({
          ordinal: idx + 1,
          listPriceVnd,
          ...(promoDiscountVnd > 0
            ? { promotion: { id: "promo-1", name: promoName, discountVnd: promoDiscountVnd } }
            : {}),
          voucherShareVnd: idx === 0 ? voucherDiscount : 0,
          amountDueVnd:
            idx === 0 ? Math.max(0, priceAfterPromo - voucherDiscount) : priceAfterPromo,
        })),
        groups: [
          {
            count: quantity,
            listPriceVnd,
            ...(promoDiscountVnd > 0 ? { promotionId: "promo-1" } : {}),
            priceAfterPromotionVnd: priceAfterPromo,
          },
        ],
        lineTotalVnd: amountDueVnd,
      },
    ],
    ...(overrides.voucher ? { voucher: overrides.voucher } : {}),
    totals: {
      listVnd: listPriceVnd * quantity,
      promotionVnd: promoDiscountVnd * quantity,
      voucherVnd: voucherDiscount,
      amountDueVnd,
    },
    purchasable: true,
    quoteFingerprint: overrides.quoteFingerprint ?? `fp-${code}-v${versionNo}-q${quantity}`,
  };
}

function makeCartQuote(overrides: Partial<CartQuote> = {}): CartQuote {
  return {
    lines: [
      {
        position: 1,
        code: "EXAM-A",
        productType: "EXAM",
        productName: "Đề HSA Toán A",
        versionNo: 2,
        quantity: 2,
        attemptsPerUnit: 2,
        status: "AVAILABLE",
        units: [
          {
            ordinal: 1,
            listPriceVnd: 100_000,
            promotion: { id: "promo-a", name: "Giảm 20%", discountVnd: 20_000 },
            voucherShareVnd: 0,
            amountDueVnd: 80_000,
          },
          {
            ordinal: 2,
            listPriceVnd: 100_000,
            promotion: { id: "promo-a", name: "Giảm 20%", discountVnd: 20_000 },
            voucherShareVnd: 0,
            amountDueVnd: 80_000,
          },
        ],
        groups: [
          {
            count: 2,
            listPriceVnd: 100_000,
            promotionId: "promo-a",
            priceAfterPromotionVnd: 80_000,
          },
        ],
        lineTotalVnd: 160_000,
      },
      {
        position: 2,
        code: "BUNDLE-B",
        productType: "BUNDLE",
        productName: "Bộ đề HSA B",
        versionNo: 1,
        quantity: 1,
        attemptsPerUnit: 3,
        status: "AVAILABLE",
        units: [
          {
            ordinal: 1,
            listPriceVnd: 300_000,
            voucherShareVnd: 0,
            amountDueVnd: 300_000,
          },
        ],
        groups: [
          {
            count: 1,
            listPriceVnd: 300_000,
            priceAfterPromotionVnd: 300_000,
          },
        ],
        lineTotalVnd: 300_000,
      },
    ],
    totals: {
      listVnd: 500_000,
      promotionVnd: 40_000,
      voucherVnd: 0,
      amountDueVnd: 460_000,
    },
    purchasable: true,
    quoteFingerprint: "fp-cart-1",
    ...overrides,
  };
}

function makeOrderResponse(overrides: Partial<CreateOrderResponse> = {}): CreateOrderResponse {
  return {
    next: "REDIRECT",
    order: {
      id: "ord-uuid-hidden",
      code: "DH261212CART01",
      userId: STUDENT_SESSION.id,
      buyerUsername: STUDENT_SESSION.username,
      buyerFullName: STUDENT_SESSION.fullName,
      productType: "EXAM",
      productCode: "EXAM-A",
      productName: "Đề HSA Toán A +1",
      listPriceVnd: 500_000,
      promotionDiscountVnd: 40_000,
      voucherDiscountVnd: 0,
      discountApplied: "PROMOTION_ONLY",
      amountDueVnd: 460_000,
      attemptsGranted: 7,
      optionCodes: [],
      benefits: {},
      paymentMethod: "VNPAY",
      state: "PENDING_PAYMENT",
      createdAt: "2026-12-12T03:00:00Z",
      updatedAt: "2026-12-12T03:00:00Z",
      items: [],
      payments: [],
      history: [],
    } as OrderDetail,
    paymentUrl: "https://mock.vnpay/pay?order=DH261212CART01",
    ...overrides,
  };
}

describe("CheckoutView (AC-2, AC-8 & hồi quy Mua ngay)", () => {
  beforeEach(() => {
    window.localStorage.clear();
    window.sessionStorage.clear();
    navState.pathname = "/checkout";
    navState.search = "from=cart";
    mocks.replace.mockReset();
    mocks.refreshSession.mockReset();
    mocks.refreshSession.mockResolvedValue(undefined);
    mocks.clearSessionBestEffort.mockReset();
    mocks.clearSessionBestEffort.mockResolvedValue(undefined);
  });

  it("thanh toán từ giỏ gửi đúng thứ tự dòng, quoteFingerprint, expectedAmountDue, Idempotency-Key, ghi CheckoutSession và chống click đúp", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await updateCartQuantity(STUDENT_SESSION.id, "EXAM-A", 2);
    await addToCart(STUDENT_SESSION.id, "BUNDLE-B", () => "gen-b");

    let resolveSubmit!: (val: CreateOrderResponse) => void;
    const submitOrder = vi.fn(
      () =>
        new Promise<CreateOrderResponse>((resolve) => {
          resolveSubmit = resolve;
        }),
    );
    const requestQuote = vi.fn(async () => makeCartQuote());
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeInTheDocument();
    expect(
      screen.getByText(/Sau khi hoàn tất, các bài thi trong đơn sẽ được cấp cho tài khoản/),
    ).toHaveTextContent(STUDENT_SESSION.username);
    expect(await screen.findByText("Đề HSA Toán A")).toBeInTheDocument();
    expect(screen.getByText("Bộ đề HSA B")).toBeInTheDocument();
    expect(screen.getByText("2 × 80.000 đ")).toBeInTheDocument();
    expect(screen.queryByText(STUDENT_SESSION.id)).toBeNull();

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);
    await user.click(payBtn);

    expect(payBtn).toHaveAttribute("aria-busy", "true");
    expect(submitOrder).toHaveBeenCalledTimes(1);
    expect(submitOrder).toHaveBeenCalledWith(
      {
        lines: [
          { code: "EXAM-A", quantity: 2 },
          { code: "BUNDLE-B", quantity: 1 },
        ],
        quoteFingerprint: "fp-cart-1",
        expectedAmountDue: 460_000,
        expectedAccountId: STUDENT_SESSION.id,
      },
      expect.any(String),
    );

    resolveSubmit(makeOrderResponse());
    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith("https://mock.vnpay/pay?order=DH261212CART01"),
    );

    const rawCart = window.localStorage.getItem(cartStorageKey(STUDENT_SESSION.id));
    expect(rawCart).not.toBeNull();
    expect(JSON.parse(rawCart!)).toMatchObject({
      accountId: STUDENT_SESSION.id,
      checkoutSessions: [
        {
          orderCode: "DH261212CART01",
          accountId: STUDENT_SESSION.id,
          source: "CART",
          lines: [
            { code: "EXAM-A", generation: "gen-a", quantity: 2 },
            { code: "BUNDLE-B", generation: "gen-b", quantity: 1 },
          ],
        },
      ],
    });
  });

  it("409 PRICE_CHANGED (D-12) hiện giá mới từng dòng, reset VoucherBox, khoá nút tới khi bấm Đồng ý giá mới rồi gửi dấu mới", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await updateCartQuantity(STUDENT_SESSION.id, "EXAM-A", 2);
    await addToCart(STUDENT_SESSION.id, "BUNDLE-B", () => "gen-b");

    const voucherQuote = makeCartQuote({
      totals: { listVnd: 500_000, promotionVnd: 40_000, voucherVnd: 20_000, amountDueVnd: 440_000 },
      voucher: { code: "GIAM20K", state: "APPLIED", discountVnd: 20_000 },
      quoteFingerprint: "fp-cart-v1-voucher",
    });

    const updatedQuote = makeCartQuote({
      lines: [
        {
          ...makeCartQuote().lines[0]!,
          groups: [{ count: 2, listPriceVnd: 100_000, priceAfterPromotionVnd: 90_000 }],
          lineTotalVnd: 180_000,
        },
        {
          ...makeCartQuote().lines[1]!,
          groups: [{ count: 1, listPriceVnd: 300_000, priceAfterPromotionVnd: 280_000 }],
          lineTotalVnd: 280_000,
        },
      ],
      totals: {
        listVnd: 500_000,
        promotionVnd: 40_000,
        voucherVnd: 0,
        amountDueVnd: 460_000,
      },
      quoteFingerprint: "fp-cart-v2",
    });

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(makeCartQuote())
      .mockResolvedValueOnce(voucherQuote);
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new OrderConflictError("PRICE_CHANGED", "Price changed", updatedQuote))
      .mockResolvedValueOnce(makeOrderResponse({ next: "FULFILLED", paymentUrl: undefined }));
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    const voucherInput = await screen.findByLabelText("Nhập mã giảm giá");
    await user.type(voucherInput, "GIAM20K");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã GIAM20K/)).toBeInTheDocument();

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);

    expect(
      await screen.findByRole("heading", { name: "Giá hoặc khuyến mãi vừa thay đổi" }),
    ).toBeInTheDocument();
    expect(screen.getByText("Giá cũ 160.000 đ → Giá mới 180.000 đ")).toBeInTheDocument();
    expect(screen.getByText("Giá cũ 300.000 đ → Giá mới 280.000 đ")).toBeInTheDocument();
    expect(screen.queryByText(/Đã áp dụng mã GIAM20K/)).toBeNull();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");
    expect(payBtn).toBeDisabled();

    const firstKey = submitOrder.mock.calls[0]![1];
    await user.click(screen.getByRole("button", { name: "Đồng ý giá mới" }));
    expect(payBtn).toBeEnabled();

    await user.click(payBtn);
    await waitFor(() => expect(submitOrder).toHaveBeenCalledTimes(2));
    expect(submitOrder.mock.calls[1]![0]).toMatchObject({
      quoteFingerprint: "fp-cart-v2",
      expectedAmountDue: 460_000,
    });
    expect(submitOrder.mock.calls[1]![1]).not.toBe(firstKey);
    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith("/checkout/result?order=DH261212CART01"),
    );
  });

  it("D-13: 410 PRODUCT_DISCONTINUED và 409 PRODUCT_UNAVAILABLE chỉ ra đúng dòng bị ảnh hưởng và khoá nút thanh toán", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await updateCartQuantity(STUDENT_SESSION.id, "EXAM-A", 2);
    await addToCart(STUDENT_SESSION.id, "BUNDLE-B", () => "gen-b");

    const submitDiscontinued = vi
      .fn()
      .mockRejectedValueOnce(new ProductGoneError({ code: "BUNDLE-B", name: "Bộ đề HSA B" }));

    const view1 = renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async () => makeCartQuote()}
        submitOrder={submitDiscontinued}
        navigate={vi.fn()}
      />,
    );

    const payBtn1 = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn1);

    expect(await screen.findByRole("heading", { name: "Sản phẩm đã ngừng bán" })).toBeInTheDocument();
    expect(screen.getByText(/Bộ đề HSA B \(BUNDLE-B\)/)).toBeInTheDocument();
    const lineB1 = document.querySelector('[data-line-code="BUNDLE-B"]') as HTMLElement;
    expect(within(lineB1).getByText("Ngừng bán")).toBeInTheDocument();
    const lineA1 = document.querySelector('[data-line-code="EXAM-A"]') as HTMLElement;
    expect(within(lineA1).queryByText("Ngừng bán")).toBeNull();
    expect(payBtn1).toBeDisabled();
    view1.unmount();

    const submitUnavailable = vi
      .fn()
      .mockRejectedValueOnce(new ProductUnavailableError("Unavailable", "EXAM-A"));

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async () => makeCartQuote()}
        submitOrder={submitUnavailable}
        navigate={vi.fn()}
      />,
    );

    const payBtn2 = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn2);

    expect(
      await screen.findByRole("heading", { name: "Có sản phẩm hiện không thể mua" }),
    ).toBeInTheDocument();
    expect(screen.getByText(/Đề HSA Toán A \(EXAM-A\)/)).toBeInTheDocument();
    const lineA2 = document.querySelector('[data-line-code="EXAM-A"]') as HTMLElement;
    expect(within(lineA2).getByText("Không thể mua")).toBeInTheDocument();
    expect(payBtn2).toBeDisabled();
  });

  it("giữ Idempotency-Key qua 500, đặt lại khi đổi mã hoặc 422, không gửi voucher NOT_BETTER và đồng bộ thông báo đã áp mã khi tab khác đổi số lượng (R1-5)", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");

    const singleQuote = makeCartQuote({
      lines: [makeCartQuote().lines[0]!],
      totals: { listVnd: 200_000, promotionVnd: 40_000, voucherVnd: 0, amountDueVnd: 160_000 },
    });
    const notBetterQuote = {
      ...singleQuote,
      voucher: { code: "LOW10", state: "NOT_BETTER" as const, discountVnd: 0 },
    };
    const appliedQty1 = {
      ...singleQuote,
      totals: { listVnd: 200_000, promotionVnd: 40_000, voucherVnd: 20_000, amountDueVnd: 140_000 },
      voucher: { code: "GOOD20", state: "APPLIED" as const, discountVnd: 20_000 },
      quoteFingerprint: "fp-good20",
    };
    const appliedQty3 = {
      ...singleQuote,
      lines: [{ ...singleQuote.lines[0]!, quantity: 3, lineTotalVnd: 240_000 }],
      totals: { listVnd: 300_000, promotionVnd: 60_000, voucherVnd: 60_000, amountDueVnd: 180_000 },
      voucher: { code: "GOOD20", state: "APPLIED" as const, discountVnd: 60_000 },
      quoteFingerprint: "fp-good20-q3",
    };

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(singleQuote)
      .mockResolvedValueOnce(notBetterQuote)
      .mockResolvedValueOnce(appliedQty1)
      .mockResolvedValueOnce(appliedQty3);

    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Server boom"))
      .mockResolvedValueOnce(makeOrderResponse())
      .mockResolvedValueOnce(makeOrderResponse());

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
        navigate={vi.fn()}
      />,
    );

    const input = await screen.findByLabelText("Nhập mã giảm giá");
    await user.type(input, "LOW10");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("status")).toHaveTextContent(/không có lợi hơn/);

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);
    expect(await screen.findByText("Không thể tạo đơn hàng. Vui lòng thử lại.")).toBeInTheDocument();
    const keyAfter500 = submitOrder.mock.calls[0]![1];
    expect(submitOrder.mock.calls[0]![0].voucherCode).toBeUndefined();

    await user.click(payBtn);
    await waitFor(() => expect(submitOrder).toHaveBeenCalledTimes(2));
    expect(submitOrder.mock.calls[1]![1]).toBe(keyAfter500);

    await user.clear(input);
    await user.type(input, "GOOD20");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã GOOD20 \(-20\.000 đ\)/)).toBeInTheDocument();

    // R1-5: tab khác đổi số lượng trong localStorage -> báo giá lại với GOOD20 -> thông báo đã áp mã cập nhật theo discountVnd mới
    await act(async () => {
      await updateCartQuantity(STUDENT_SESSION.id, "EXAM-A", 3);
      window.dispatchEvent(
        new StorageEvent("storage", {
          key: cartStorageKey(STUDENT_SESSION.id),
          newValue: window.localStorage.getItem(cartStorageKey(STUDENT_SESSION.id)),
        }),
      );
    });
    expect(await screen.findByText(/Đã áp dụng mã GOOD20 \(-60\.000 đ\)/)).toBeInTheDocument();

    await user.click(payBtn);
    await waitFor(() => expect(submitOrder).toHaveBeenCalledTimes(3));
    expect(submitOrder.mock.calls[2]![0]).toMatchObject({
      lines: [{ code: "EXAM-A", quantity: 3 }],
      voucherCode: "GOOD20",
      quoteFingerprint: "fp-good20-q3",
      expectedAmountDue: 180_000,
    });
    expect(submitOrder.mock.calls[2]![1]).not.toBe(keyAfter500);
  });

  it("cảnh báo ACCOUNT_CHANGED reset VoucherBox + priceChangeState, refetch lỗi chuyển /login và giữ form khi background refetch lỗi (AC-7, R1-3, R1-22, R2-2, R2-4)", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const otherStudent = {
      ...STUDENT_SESSION,
      id: "user-other-2",
      username: "student02",
      fullName: "Học viên 02",
    };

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
          makeBuyNowQuote({ versionNo: 2, amountDueVnd: 280_000, quoteFingerprint: "fp-changed" }),
        ),
      )
      .mockResolvedValueOnce(
        makeOrderResponse({
          order: {
            ...makeOrderResponse().order,
            userId: otherStudent.id,
            buyerUsername: otherStudent.username,
          },
          paymentUrl: "http://mock/pay-2",
        }),
      );

    const view = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={loadCurrentSession}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBuyNowQuote()}
        submitOrder={submitOrder}
        navigate={vi.fn()}
      />,
    );

    await user.type(await screen.findByLabelText("Nhập mã giảm giá"), "OLDCODE");
    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(
      await screen.findByRole("heading", { name: "Giá hoặc khuyến mãi vừa thay đổi" }),
    ).toBeInTheDocument();

    // Đổi tài khoản qua focus refetch khi đang có priceChangeState
    try {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
      expect(
        await screen.findByRole("heading", { name: "Tài khoản đăng nhập đã thay đổi" }),
      ).toBeInTheDocument();
    } finally {
      focusManager.setFocused(undefined);
    }

    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Tiếp tục với student02" }));

    await waitFor(() =>
      expect(screen.queryByRole("heading", { name: "Tài khoản đăng nhập đã thay đổi" })).toBeNull(),
    );
    expect(screen.queryByRole("heading", { name: "Giá hoặc khuyến mãi vừa thay đổi" })).toBeNull();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await waitFor(() => expect(payBtn).toBeEnabled());
    await user.click(payBtn);
    await waitFor(() =>
      expect(submitOrder).toHaveBeenLastCalledWith(
        expect.objectContaining({ expectedAccountId: "user-other-2" }),
        expect.any(String),
      ),
    );
    view.unmount();

    // R1-3 / R1-22: refetch thất bại sau 409 ACCOUNT_CHANGED -> chuyển về /login, không hiện xung đột giả
    const failRefetchSession = vi
      .fn()
      .mockResolvedValueOnce(STUDENT_SESSION)
      .mockRejectedValueOnce(new ApiStatusError(500, "Session error"));
    const navFail = vi.fn();

    const failView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={failRefetchSession}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBuyNowQuote()}
        submitOrder={vi.fn().mockRejectedValueOnce(new OrderConflictError("ACCOUNT_CHANGED", "Changed"))}
        navigate={navFail}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));
    await waitFor(() =>
      expect(navFail).toHaveBeenCalledWith("/login?callbackUrl=%2Fcheckout%2FHSA-FULL-01"),
    );
    expect(screen.queryByText(/nhưng phiên hiện tại đang là student01/)).toBeNull();
    failView.unmount();

    // R2-4: background session refetch (focus) lỗi 500 -> giữ nguyên form checkout và mã đã nhập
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
        requestQuote={async () => makeBuyNowQuote()}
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

  it("AC-8: đủ bốn trạng thái (đang tải, trống, lỗi có Thử lại, có dữ liệu) và song ngữ tiếng Anh không trộn tiếng", async () => {
    const user = userEvent.setup();

    const loadingView = renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={() => new Promise(() => {})}
        requestQuote={vi.fn()}
      />,
    );
    expect(screen.getByRole("status", { name: "Đang tải" })).toHaveAttribute("aria-busy", "true");
    loadingView.unmount();

    const emptyView = renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={vi.fn()}
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Giỏ hàng đang trống" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Xem giỏ hàng" })).toHaveAttribute("href", "/cart");
    emptyView.unmount();

    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    const flakyQuote = vi
      .fn()
      .mockRejectedValueOnce(new Error("network"))
      .mockResolvedValueOnce(makeCartQuote({ lines: [makeCartQuote().lines[0]!] }));

    const errView = renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={flakyQuote}
      />,
    );
    expect(await screen.findAllByRole("alert")).not.toHaveLength(0);
    await user.click(screen.getAllByRole("button", { name: "Thử lại" })[0]!);
    expect(await screen.findByText("Đề HSA Toán A")).toBeInTheDocument();
    errView.unmount();

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async () => makeCartQuote({ lines: [makeCartQuote().lines[0]!] })}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Confirm purchase" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Back to cart" })).toHaveAttribute("href", "/cart");
    expect(await screen.findByRole("button", { name: "Pay with VNPAY" })).toBeInTheDocument();
  });

  it("chế độ Mua ngay xử lý đơn 0 đ voucher (FULFILLED và CHECKING), 0 đ không voucher, 410 ngừng bán và data-exam-content (AC-4, AC-5, AC-10, R1-8, R1-59, R1-63)", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const freeVoucherQuote = makeBuyNowQuote({
      promoDiscountVnd: 0,
      voucher: { code: "FREE100", state: "APPLIED", discountVnd: 300_000 },
      amountDueVnd: 0,
      quoteFingerprint: "fp-free",
    });

    const navigateFree = vi.fn();
    const freeView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => freeVoucherQuote}
        submitOrder={vi.fn(async () =>
          makeOrderResponse({
            next: "FULFILLED",
            order: { ...makeOrderResponse().order, code: "DHFREE01", state: "FULFILLED" },
            paymentUrl: undefined,
          }),
        )}
        navigate={navigateFree}
      />,
    );

    expect(await screen.findByText("Đề thi thử ĐGNL HSA số 1")).toHaveAttribute("data-exam-content");
    expect(
      screen.getByText(/Sau khi hoàn tất, bài thi sẽ được cấp cho tài khoản/),
    ).toHaveTextContent(STUDENT_SESSION.username);
    expect(screen.getByText("Giải thích bằng AI: Có")).toBeInTheDocument();
    expect(screen.getByText("Đánh giá điểm mạnh, điểm yếu: Có")).toBeInTheDocument();
    expect(screen.queryByText(/Ôn luyện bổ sung|Mức xem kết quả/)).toBeNull();
    expect(await screen.findByText("0 đ (đã áp dụng voucher)")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Dùng voucher và nhận bài thi" }));
    await waitFor(() =>
      expect(navigateFree).toHaveBeenCalledWith("/checkout/result?order=DHFREE01"),
    );
    freeView.unmount();

    const navigateChecking = vi.fn();
    const checkingView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => freeVoucherQuote}
        submitOrder={vi.fn(async () =>
          makeOrderResponse({
            next: "CHECKING",
            order: { ...makeOrderResponse().order, code: "DHCHK01", state: "PAID" },
            paymentUrl: undefined,
          }),
        )}
        navigate={navigateChecking}
      />,
    );
    await user.click(await screen.findByRole("button", { name: "Dùng voucher và nhận bài thi" }));
    await waitFor(() =>
      expect(navigateChecking).toHaveBeenCalledWith("/checkout/result?order=DHCHK01&state=checking"),
    );
    checkingView.unmount();

    const freeNoVoucherView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct({ listPrice: 0, price: 0 }) }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () =>
          makeBuyNowQuote({ listPriceVnd: 0, promoDiscountVnd: 0, amountDueVnd: 0 })
        }
      />,
    );
    expect(await screen.findByRole("button", { name: "Nhận bài thi miễn phí" })).toBeInTheDocument();
    expect(screen.queryByText("0 đ (đã áp dụng voucher)")).toBeNull();
    freeNoVoucherView.unmount();

    // 410 ngừng bán khi bấm thanh toán + data-exam-content cho khuyến mãi và tên đề
    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBuyNowQuote()}
        submitOrder={vi
          .fn()
          .mockRejectedValueOnce(new ProductGoneError({ code: "HSA-FULL-01", name: "Đề HSA" }))}
      />,
    );
    expect(await screen.findByText("Ưu đãi tháng 11")).toHaveAttribute("data-exam-content");
    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    expect(
      await screen.findByRole("heading", { level: 1, name: "Bài thi này hiện đã ngừng bán" }),
    ).toBeInTheDocument();
    expect(screen.getByText("Đề HSA")).toHaveAttribute("data-exam-content");
    expect(screen.getByRole("link", { name: "Về danh mục bài thi" })).toHaveAttribute(
      "href",
      "/exams",
    );
  });

  it("hiện banner đang có lượt, khóa mua khi CHECKING / access loading / access error, và xử lý IN_PROGRESS với 0 lượt (AC-9, R1-5, R1-25, R1-27)", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const pendingView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct() }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={() => new Promise(() => {})}
        requestQuote={async () => makeBuyNowQuote()}
      />,
    );
    const pendingPayBtn = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    expect(pendingPayBtn).toBeDisabled();
    expect(pendingPayBtn).toHaveAttribute("aria-busy", "true");
    pendingView.unmount();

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
        requestQuote={async () => makeBuyNowQuote()}
      />,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("Chưa kiểm tra được quyền sử dụng");
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Bạn đang có 2 lượt với bài thi này")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Vào bài thi" })).toHaveAttribute(
      "href",
      "/prepare/ent-1",
    );
    expect(screen.getByRole("button", { name: "Mua thêm lượt" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled();
    errAccessView.unmount();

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
        requestQuote={async () => makeBuyNowQuote()}
      />,
    );
    expect(
      await screen.findByText("Bạn đang có lượt làm dở (0 lượt với bài thi này)"),
    ).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Tiếp tục" })).toHaveAttribute(
      "href",
      "/attempts/att%2F1%3Fx",
    );
    inProgressView.unmount();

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
        requestQuote={async () => makeBuyNowQuote()}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(await screen.findByText("You currently have 1 attempt for this exam")).toBeInTheDocument();
    enSingularView.unmount();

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
        requestQuote={async () => makeBuyNowQuote()}
      />,
    );

    expect(await screen.findByText("Đang kiểm tra đơn DH_CHECKING_9")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Xem trạng thái thanh toán" })).toHaveAttribute(
      "href",
      "/checkout/result?order=DH_CHECKING_9&state=checking",
    );
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
  });

  it("422 VOUCHER_EXHAUSTED reset VoucherBox + báo giá lại, 422 PAYMENT_ATTEMPTS_EXCEEDED, 401 làm mới phiên và access forbidden (R1-20, R2-3, R2-16, R2-18, R2-23)", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const baseQuote = makeBuyNowQuote({ amountDueVnd: 250_000 });
    const voucherQuote = makeBuyNowQuote({
      promoDiscountVnd: 0,
      voucher: { code: "GIAM50K", state: "APPLIED", discountVnd: 50_000 },
      amountDueVnd: 200_000,
      quoteFingerprint: "fp-giam50k",
    });

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(baseQuote)
      .mockResolvedValueOnce(voucherQuote)
      .mockResolvedValueOnce(baseQuote)
      .mockRejectedValueOnce(new ApiStatusError(401, "Unauthorized", { code: "UNAUTHORIZED" }));

    const loadSessionSpy = vi.fn().mockResolvedValue(STUDENT_SESSION);
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(422, "Exhausted", { code: "VOUCHER_EXHAUSTED" }))
      .mockRejectedValueOnce(
        new ApiStatusError(422, "Exceeded", { code: "PAYMENT_ATTEMPTS_EXCEEDED" }),
      )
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

    await user.type(await screen.findByLabelText("Nhập mã giảm giá"), "GIAM50K");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã GIAM50K/)).toBeInTheDocument();
    expect(screen.getByText("200.000 đ")).toBeInTheDocument();

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("Mã giảm giá đã hết lượt sử dụng.");
    expect(screen.queryByText(/Đã áp dụng mã GIAM50K/)).toBeNull();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");
    await waitFor(() => expect(requestQuote).toHaveBeenCalledTimes(3));
    expect(screen.getByText("250.000 đ")).toBeInTheDocument();
    const keyAfterVoucher422 = submitOrder.mock.calls[0]![1];

    await user.click(payBtn);
    expect(submitOrder.mock.calls[1]![1]).not.toBe(keyAfterVoucher422);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Đơn đã vượt quá số lần tạo giao dịch thanh toán",
    );

    const sessionCallsBeforeVoucher401 = loadSessionSpy.mock.calls.length;
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "ANYCODE");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    await waitFor(() =>
      expect(loadSessionSpy.mock.calls.length).toBeGreaterThan(sessionCallsBeforeVoucher401),
    );
    expect(
      await screen.findByText("Không thể áp dụng mã giảm giá. Vui lòng thử lại."),
    ).toBeInTheDocument();

    const sessionCallsBeforeSubmit401 = loadSessionSpy.mock.calls.length;
    await user.click(payBtn);
    await waitFor(() =>
      expect(loadSessionSpy.mock.calls.length).toBeGreaterThan(sessionCallsBeforeSubmit401),
    );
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
        requestQuote={async () => baseQuote}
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

  it("hiện lỗi phiên 500 với initialProduct và cho phép Thử lại (R1-1, R1-23, R1-60)", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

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
        requestQuote={async () => makeBuyNowQuote()}
      />,
    );

    expect(
      await screen.findByRole("heading", { level: 1, name: "Không thể tải thông tin thanh toán" }),
    ).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeInTheDocument();
  });

  it("reset state khi đổi prop code và cô lập cache quote theo người dùng (R1-7, R1-29, R2-14)", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const requestQuote = vi.fn(async (req: { lines: Array<{ code: string; quantity: number }> }) => {
      const targetCode = req.lines[0]!.code;
      return makeBuyNowQuote({
        code: targetCode,
        versionNo: targetCode === "HSA-FULL-01" ? 2 : 5,
      });
    });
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
        initialProduct={{
          status: "ok",
          product: makeProduct({ code: "HSA-FULL-02", name: "Đề HSA số 2", versionNo: 5 }),
        }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
      />,
    );

    await waitFor(() => expect(screen.queryByRole("alert")).toBeNull());
    expect(await screen.findByText("Phiên bản v5")).toBeInTheDocument();
    view.unmount();

    const sharedClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const sharedQuoteLoader = vi.fn(async () => makeBuyNowQuote({ code: "HSA-FULL-01", versionNo: 2 }));
    const otherStudent = {
      ...STUDENT_SESSION,
      id: "user-other-2",
      username: "student02",
      fullName: "Học viên 02",
    };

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
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const navigateRefresh = vi.fn();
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
    expect(
      await screen.findByRole("heading", { level: 1, name: "Tài khoản quản trị" }),
    ).toBeInTheDocument();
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
        requestQuote={async () => makeBuyNowQuote({ code: "HSA-SUBJ-MATH" })}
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
    expect(within(mainEl).getByRole("link", { name: "Back to exam" })).toHaveClass(
      "focus-visible:ring-primary-text",
    );
    expect(within(mainEl).getByRole("link", { name: "Sign in with another account" })).toHaveClass(
      "focus-visible:ring-primary-text",
    );
  });

  it("UNI-3191: sau 409 PRICE_CHANGED đổi phiên bản, nạp lại sản phẩm để hiển thị đúng quyền lợi mới và khóa nút xác nhận khi chưa tải xong", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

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
          makeBuyNowQuote({
            versionNo: 3,
            listPriceVnd: 320_000,
            promoDiscountVnd: 40_000,
            amountDueVnd: 280_000,
            attemptsPerUnit: 4,
            productName: "Đề thi thử ĐGNL HSA số 1 (bản mới)",
            quoteFingerprint: "fp-v3",
          }),
        ),
      )
      .mockResolvedValueOnce(
        makeOrderResponse({
          order: { ...makeOrderResponse().order, amountDueVnd: 280_000, examVersionNo: 3 },
          paymentUrl: "http://mock/pay-v3",
        }),
      );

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
        requestQuote={async () => makeBuyNowQuote({ versionNo: 2, amountDueVnd: 250_000 })}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    expect(await screen.findByText("Giải thích bằng AI: Có")).toBeInTheDocument();
    expect(screen.getByText("Quyền lợi bản cũ v2")).toBeInTheDocument();
    expect(loadProduct).not.toHaveBeenCalled();

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));
    await waitFor(() => expect(loadProduct).toHaveBeenCalledWith("HSA-FULL-01"));

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    expect(payBtn).toBeDisabled();
    expect(payBtn).toHaveAttribute("aria-busy", "true");
    expect(
      screen.getByText(/Đang tải quyền lợi và nội dung của phiên bản v3/),
    ).toBeInTheDocument();
    expect(screen.queryByText("Quyền lợi bản cũ v2")).toBeNull();
    expect(screen.queryByText("Giải thích bằng AI: Có")).toBeNull();

    await user.click(payBtn);
    expect(submitOrder).toHaveBeenCalledTimes(1);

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

    // Vẫn cần đồng ý giá mới trước khi gửi đơn với quoteFingerprint mới
    expect(payBtn).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Đồng ý giá mới" }));
    await waitFor(() => expect(payBtn).toBeEnabled());

    await user.click(payBtn);
    await waitFor(() =>
      expect(submitOrder).toHaveBeenLastCalledWith(
        {
          lines: [{ code: "HSA-FULL-01", quantity: 1 }],
          quoteFingerprint: "fp-v3",
          expectedAmountDue: 280_000,
          expectedAccountId: STUDENT_SESSION.id,
        },
        expect.any(String),
      ),
    );
    expect(navigate).toHaveBeenCalledWith("http://mock/pay-v3");
  });

  it("UNI-3191: nạp lại phiên bản mới thất bại hoặc trả về bản cũ -> giữ khóa xác nhận và cho phép thử lại", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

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
        makeBuyNowQuote({ versionNo: 3, amountDueVnd: 280_000, quoteFingerprint: "fp-v3" }),
      ),
    );

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: makeProduct({ versionNo: 2 }) }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadProduct={loadProduct}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBuyNowQuote({ versionNo: 2, amountDueVnd: 250_000 })}
        submitOrder={submitOrder}
      />,
    );

    await user.click(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" }));

    // Đồng ý giá mới nhưng nạp phiên bản v3 thất bại (500) -> vẫn khóa nút xác nhận
    await user.click(await screen.findByRole("button", { name: "Đồng ý giá mới" }));
    const versionAlertTitle = await screen.findByText(/Chưa tải được thông tin phiên bản v3/);
    const versionAlert = versionAlertTitle.closest('[role="alert"]') as HTMLElement;
    expect(versionAlert).not.toBeNull();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();

    // Lần 2: thử lại nhưng vẫn trả v2 (chưa khớp v3) -> vẫn khóa nút xác nhận
    await user.click(within(versionAlert).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(loadProduct).toHaveBeenCalledTimes(2));
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    expect(screen.queryByText("Vẫn là bản cũ v2")).toBeNull();

    // Lần 3: thử lại trả đúng v3 -> hiện quyền lợi mới và mở nút xác nhận
    const retryAlert = screen
      .getByText(/Chưa tải được thông tin phiên bản v3/)
      .closest('[role="alert"]') as HTMLElement;
    await user.click(within(retryAlert).getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("Quyền lợi v3 sau thử lại")).toBeInTheDocument();
    expect(screen.getByText("Giải thích bằng AI: Không")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeEnabled();
  });
});
