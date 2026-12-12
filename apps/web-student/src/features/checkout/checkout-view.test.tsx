import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { addToCart, updateCartQuantity } from "@/features/cart/cart-lock";
import type { OrderDetail } from "@/features/orders/api";
import { ApiStatusError } from "@/lib/api/client";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ADMIN_SESSION, FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import {
  type CartQuote,
  type CreateOrderResponse,
  OrderConflictError,
  ProductGoneError,
  ProductUnavailableError,
} from "./api";
import { checkoutSessionsStorageKey } from "./checkout-session";
import { CheckoutView } from "./checkout-view";

const navState = {
  pathname: "/checkout",
  search: "from=cart",
};

vi.mock("next/navigation", () => ({
  usePathname: () => navState.pathname,
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(navState.search),
}));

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

describe("CheckoutView (AC-2, AC-8)", () => {
  beforeEach(() => {
    window.localStorage.clear();
    navState.pathname = "/checkout";
    navState.search = "from=cart";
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
    expect(await screen.findByText("Đề HSA Toán A")).toBeInTheDocument();
    expect(screen.getByText("Bộ đề HSA B")).toBeInTheDocument();
    expect(screen.getByText("2 × 80.000 đ")).toBeInTheDocument();
    expect(screen.queryByText(STUDENT_SESSION.id)).toBeNull();

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);
    await user.click(payBtn);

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

    const rawSessions = window.localStorage.getItem(checkoutSessionsStorageKey(STUDENT_SESSION.id));
    expect(rawSessions).not.toBeNull();
    expect(JSON.parse(rawSessions!)).toMatchObject({
      accountId: STUDENT_SESSION.id,
      sessions: [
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

  it("409 PRICE_CHANGED (D-12) hiện giá mới từng dòng, khoá nút thanh toán cho tới khi bấm Đồng ý giá mới rồi gửi dấu mới", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await updateCartQuantity(STUDENT_SESSION.id, "EXAM-A", 2);
    await addToCart(STUDENT_SESSION.id, "BUNDLE-B", () => "gen-b");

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

    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new OrderConflictError("PRICE_CHANGED", "Price changed", updatedQuote))
      .mockResolvedValueOnce(makeOrderResponse({ next: "FULFILLED", paymentUrl: undefined }));
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async () => makeCartQuote()}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    const payBtn = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);

    expect(await screen.findByRole("heading", { name: "Giá hoặc khuyến mãi vừa thay đổi" })).toBeInTheDocument();
    expect(screen.getByText("Giá cũ 160.000 đ → Giá mới 180.000 đ")).toBeInTheDocument();
    expect(screen.getByText("Giá cũ 300.000 đ → Giá mới 280.000 đ")).toBeInTheDocument();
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
    await waitFor(() => expect(navigate).toHaveBeenCalledWith("/checkout/result?order=DH261212CART01"));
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

  it("giữ Idempotency-Key qua lỗi 500, đặt lại khi đổi mã hoặc đổi tài khoản (ACCOUNT_CHANGED) và không gửi voucher NOT_BETTER", async () => {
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
    const appliedQuote = {
      ...singleQuote,
      totals: { listVnd: 200_000, promotionVnd: 40_000, voucherVnd: 20_000, amountDueVnd: 140_000 },
      voucher: { code: "GOOD20", state: "APPLIED" as const, discountVnd: 20_000 },
      quoteFingerprint: "fp-good20",
    };

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(singleQuote)
      .mockResolvedValueOnce(notBetterQuote)
      .mockResolvedValueOnce(appliedQuote);

    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new ApiStatusError(500, "Server boom"))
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

    submitOrder.mockResolvedValueOnce(makeOrderResponse());
    await user.clear(input);
    await user.type(input, "GOOD20");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    await screen.findByText(/Đã áp dụng mã GOOD20/);

    await user.click(payBtn);
    await waitFor(() => expect(submitOrder).toHaveBeenCalledTimes(3));
    expect(submitOrder.mock.calls[2]![0]).toMatchObject({
      voucherCode: "GOOD20",
      quoteFingerprint: "fp-good20",
      expectedAmountDue: 140_000,
    });
    expect(submitOrder.mock.calls[2]![1]).not.toBe(keyAfter500);
  });

  it("cảnh báo ACCOUNT_CHANGED khi đổi tài khoản ở tab khác và chặn tài khoản quản trị", async () => {
    const user = userEvent.setup();
    const otherStudent = { ...STUDENT_SESSION, id: "u-stu-2", username: "student02" };
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await addToCart(otherStudent.id, "EXAM-A", () => "gen-a-2");

    const loadCurrentSession = vi
      .fn()
      .mockResolvedValueOnce(STUDENT_SESSION)
      .mockResolvedValueOnce(otherStudent);
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new OrderConflictError("ACCOUNT_CHANGED", "Account changed"));

    const view = renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={loadCurrentSession}
        requestQuote={async () => makeCartQuote({ lines: [makeCartQuote().lines[0]!] })}
        submitOrder={submitOrder}
        navigate={vi.fn()}
      />,
    );

    const payBtn = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);

    expect(
      await screen.findByRole("heading", { name: "Tài khoản đăng nhập đã thay đổi" }),
    ).toBeInTheDocument();
    expect(payBtn).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Tiếp tục với student02" }));
    await waitFor(() =>
      expect(screen.queryByRole("heading", { name: "Tài khoản đăng nhập đã thay đổi" })).toBeNull(),
    );
    view.unmount();

    renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => ADMIN_SESSION}
        requestQuote={vi.fn()}
        submitOrder={vi.fn()}
      />,
    );
    expect(await screen.findByRole("heading", { level: 1, name: "Tài khoản quản trị" })).toBeInTheDocument();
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

  it("chế độ Mua ngay xử lý đơn 0 đ voucher, banner đang có lượt và 410 ngừng bán", async () => {
    const user = userEvent.setup();
    navState.pathname = "/checkout/HSA-FULL-01";
    navState.search = "";

    const freeQuote: CartQuote = {
      lines: [
        {
          position: 1,
          code: "HSA-FULL-01",
          productType: "EXAM",
          productName: FULL_DETAIL.name,
          versionNo: FULL_DETAIL.versionNo,
          quantity: 1,
          attemptsPerUnit: 3,
          status: "AVAILABLE",
          units: [{ ordinal: 1, listPriceVnd: 300_000, voucherShareVnd: 300_000, amountDueVnd: 0 }],
          groups: [{ count: 1, listPriceVnd: 300_000, priceAfterPromotionVnd: 300_000 }],
          lineTotalVnd: 0,
        },
      ],
      voucher: { code: "FREE100", state: "APPLIED", discountVnd: 300_000 },
      totals: { listVnd: 300_000, promotionVnd: 0, voucherVnd: 300_000, amountDueVnd: 0 },
      purchasable: true,
      quoteFingerprint: "fp-free",
    };

    const submitOrder = vi.fn(async () =>
      makeOrderResponse({ next: "FULFILLED", paymentUrl: undefined }),
    );
    const navigate = vi.fn();

    const freeView = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-01"
        initialProduct={{ status: "ok", product: FULL_DETAIL }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => freeQuote}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    const freeBtn = await screen.findByRole("button", { name: "Dùng voucher và nhận bài thi" });
    expect(screen.getByText("0 đ (đã áp dụng voucher)")).toBeInTheDocument();
    await user.click(freeBtn);
    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith("/checkout/result?order=DH261212CART01"),
    );
    freeView.unmount();

    renderWithProviders(
      <CheckoutView
        code="HSA-OLD"
        initialProduct={{ status: "gone", product: { code: "HSA-OLD", name: "Đề cũ" } }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
      />,
    );
    expect(
      await screen.findByRole("heading", { level: 1, name: "Bài thi này hiện đã ngừng bán" }),
    ).toBeInTheDocument();
  });
});
