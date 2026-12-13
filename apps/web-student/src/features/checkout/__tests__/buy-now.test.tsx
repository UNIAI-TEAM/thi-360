import { Toaster, toast } from "@thi360/ui";
import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { addToCart, updateCartQuantity } from "@/features/cart/cart-lock";
import { CART_MAX_LINES, CART_MAX_QUANTITY, readCart } from "@/features/cart/cart-store";
import type { CartQuote } from "@/features/cart/use-cart-quote";
import type { OrderDetail } from "@/features/orders/api";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { accessRow, FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { CreateOrderResponse } from "../api";
import { settleCheckout } from "../checkout-session";
import { CheckoutView } from "../checkout-view";

vi.mock("next/navigation", () => ({
  usePathname: () => "/checkout/EXAM-C",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

function makeQuoteForC(quantity: number): CartQuote {
  const unitPrice = 150_000;
  return {
    lines: [
      {
        position: 1,
        code: "EXAM-C",
        productType: "EXAM",
        productName: "Đề thi C",
        versionNo: 2,
        quantity,
        attemptsPerUnit: 2,
        status: "AVAILABLE",
        units: Array.from({ length: quantity }, (_, idx) => ({
          ordinal: idx + 1,
          listPriceVnd: unitPrice,
          voucherShareVnd: 0,
          amountDueVnd: unitPrice,
        })),
        groups: [
          {
            count: quantity,
            listPriceVnd: unitPrice,
            priceAfterPromotionVnd: unitPrice,
          },
        ],
        lineTotalVnd: unitPrice * quantity,
      },
    ],
    totals: {
      listVnd: unitPrice * quantity,
      promotionVnd: 0,
      voucherVnd: 0,
      amountDueVnd: unitPrice * quantity,
    },
    purchasable: true,
    quoteFingerprint: `fp-c-${quantity}`,
  };
}

describe("Buy Now checkout (AC-1 · ĐT 12)", () => {
  beforeEach(() => {
    window.localStorage.clear();
    toast.dismiss();
  });

  afterEach(() => {
    toast.dismiss();
    window.localStorage.clear();
  });

  it("giỏ có A, B; Mua ngay C chỉ báo giá và tạo đơn với C, đổi được số lượng và không đụng tới giỏ", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-A", () => "gen-a");
    await addToCart(STUDENT_SESSION.id, "EXAM-B", () => "gen-b");
    await updateCartQuantity(STUDENT_SESSION.id, "EXAM-B", 2);

    const requestQuote = vi.fn(async (req: { lines: Array<{ code: string; quantity: number }> }) =>
      makeQuoteForC(req.lines[0]!.quantity),
    );
    const submitOrder = vi.fn(
      async (): Promise<CreateOrderResponse> => ({
        next: "REDIRECT",
        order: { code: "DH-BUYNOW-C" } as OrderDetail,
        paymentUrl: "https://mock.vnpay/pay?order=DH-BUYNOW-C",
      }),
    );
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        code="EXAM-C"
        initialProduct={{
          status: "ok",
          product: {
            ...FULL_DETAIL,
            code: "EXAM-C",
            name: "Đề thi C",
            versionNo: 2,
            attemptsGranted: 2,
            listPrice: 150_000,
            price: 150_000,
          },
        }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeInTheDocument();
    await waitFor(() =>
      expect(requestQuote).toHaveBeenCalledWith({
        lines: [{ code: "EXAM-C", quantity: 1 }],
      }),
    );

    const increaseBtn = screen.getByRole("button", { name: "Tăng số lượng Đề thi C" });
    expect(increaseBtn.closest("[data-exam-content]")).not.toBeNull();
    await user.click(increaseBtn);
    await waitFor(() =>
      expect(requestQuote).toHaveBeenCalledWith({
        lines: [{ code: "EXAM-C", quantity: 2 }],
      }),
    );
    expect(screen.getByText("4 lượt thi")).toBeInTheDocument();

    const decreaseBtn = screen.getByRole("button", { name: "Giảm số lượng Đề thi C" });
    await user.click(decreaseBtn);
    await waitFor(() => expect(screen.getByText("2 lượt thi")).toBeInTheDocument());

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));

    await waitFor(() => expect(submitOrder).toHaveBeenCalledTimes(1));
    expect(submitOrder).toHaveBeenCalledWith(
      {
        lines: [{ code: "EXAM-C", quantity: 1 }],
        quoteFingerprint: "fp-c-1",
        expectedAmountDue: 150_000,
        expectedAccountId: STUDENT_SESSION.id,
      },
      expect.any(String),
    );
    await waitFor(() => expect(navigate).toHaveBeenCalledWith("https://mock.vnpay/pay?order=DH-BUYNOW-C"));

    expect(await settleCheckout(STUDENT_SESSION.id, "DH-BUYNOW-C", "FULFILLED")).toEqual({
      status: "not_cart",
    });
    expect(readCart(STUDENT_SESSION.id).lines).toEqual([
      { code: "EXAM-A", quantity: 1, generation: "gen-a" },
      { code: "EXAM-B", quantity: 2, generation: "gen-b" },
    ]);
  });

  it("UNI-3291: nút Chọn thêm bài thi khác ở trang Xác nhận mua cộng dồn đúng số lượng đang chọn, hiện toast kèm Xem giỏ và chuyển tới /exams", async () => {
    const user = userEvent.setup();
    await addToCart(STUDENT_SESSION.id, "EXAM-C", { quantity: 2, generateId: () => "gen-c" });
    const navigate = vi.fn();

    renderWithProviders(
      <>
        <CheckoutView
          code="EXAM-C"
          initialProduct={{
            status: "ok",
            product: {
              ...FULL_DETAIL,
              code: "EXAM-C",
              name: "Đề thi C",
              versionNo: 2,
              attemptsGranted: 2,
              listPrice: 150_000,
              price: 150_000,
            },
          }}
          loadCurrentSession={async () => STUDENT_SESSION}
          loadAccess={async () => ({ kind: "rows", rows: [] })}
          requestQuote={async (req) => makeQuoteForC(req.lines[0]!.quantity)}
          navigate={navigate}
        />
        <Toaster />
      </>,
    );

    const increaseBtn = await screen.findByRole("button", { name: "Tăng số lượng Đề thi C" });
    await user.click(increaseBtn);
    await user.click(increaseBtn);
    await waitFor(() => expect(screen.getByText("6 lượt thi")).toBeInTheDocument());

    const addCartBtn = screen.getByRole("button", { name: "Chọn thêm bài thi khác" });
    await user.click(addCartBtn);

    await waitFor(() => expect(navigate).toHaveBeenCalledWith("/exams"));
    expect(readCart(STUDENT_SESSION.id).lines).toEqual([
      { code: "EXAM-C", quantity: 5, generation: "gen-c" },
    ]);
    expect(await screen.findByText("Đã tăng số lượng trong giỏ lên 5.")).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "Xem giỏ" })).toHaveAttribute("href", "/cart");
  });

  it("UNI-3291: tôn trọng giới hạn 10/dòng và 20 dòng trên trang Xác nhận mua; không hiện nút ở chế độ giỏ hoặc khi đơn đang kiểm tra", async () => {
    const user = userEvent.setup();
    const navigate = vi.fn();

    // Đã có 10 đơn vị -> báo "Tối đa 10" và không chuyển trang.
    await addToCart(STUDENT_SESSION.id, "EXAM-C", { quantity: CART_MAX_QUANTITY, generateId: () => "gen-max" });
    const maxQtyView = renderWithProviders(
      <>
        <CheckoutView
          code="EXAM-C"
          initialProduct={{
            status: "ok",
            product: { ...FULL_DETAIL, code: "EXAM-C", name: "Đề thi C", versionNo: 2 },
          }}
          loadCurrentSession={async () => STUDENT_SESSION}
          loadAccess={async () => ({ kind: "rows", rows: [] })}
          requestQuote={async (req) => makeQuoteForC(req.lines[0]!.quantity)}
          navigate={navigate}
        />
        <Toaster />
      </>,
    );

    await user.click(await screen.findByRole("button", { name: "Chọn thêm bài thi khác" }));
    expect(await screen.findByText("Tối đa 10")).toBeInTheDocument();
    expect(navigate).not.toHaveBeenCalled();
    maxQtyView.unmount();

    // Đã có 20 dòng khác -> báo "Giỏ tối đa 20 sản phẩm" và không chuyển trang.
    window.localStorage.clear();
    toast.dismiss();
    for (let i = 1; i <= CART_MAX_LINES; i += 1) {
      await addToCart(STUDENT_SESSION.id, `OTHER-${i}`);
    }
    const maxLinesView = renderWithProviders(
      <>
        <CheckoutView
          code="EXAM-C"
          initialProduct={{
            status: "ok",
            product: { ...FULL_DETAIL, code: "EXAM-C", name: "Đề thi C", versionNo: 2 },
          }}
          loadCurrentSession={async () => STUDENT_SESSION}
          loadAccess={async () => ({ kind: "rows", rows: [] })}
          requestQuote={async (req) => makeQuoteForC(req.lines[0]!.quantity)}
          navigate={navigate}
        />
        <Toaster />
      </>,
      { locale: "en", messages: enMessages },
    );

    await user.click(await screen.findByRole("button", { name: "Add more exams" }));
    expect(await screen.findByText("Cart supports up to 20 products")).toBeInTheDocument();
    expect(navigate).not.toHaveBeenCalled();
    maxLinesView.unmount();

    // Đang kiểm tra đơn (CHECKING) -> ẩn nút Chọn thêm bài thi khác.
    const checkingView = renderWithProviders(
      <CheckoutView
        code="EXAM-C"
        initialProduct={{
          status: "ok",
          product: { ...FULL_DETAIL, code: "EXAM-C", name: "Đề thi C", versionNo: 2 },
        }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({
          kind: "rows",
          rows: [accessRow({ code: "EXAM-C", state: "CHECKING", pendingOrderCode: "DH-CHK" })],
        })}
        requestQuote={async (req) => makeQuoteForC(req.lines[0]!.quantity)}
        navigate={navigate}
      />,
    );
    expect(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    expect(screen.queryByRole("button", { name: "Chọn thêm bài thi khác" })).toBeNull();
    checkingView.unmount();

    // Chế độ giỏ (/checkout) -> không có nút Chọn thêm bài thi khác.
    const cartModeView = renderWithProviders(
      <CheckoutView
        mode="cart"
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async () => makeQuoteForC(1)}
        navigate={navigate}
      />,
    );
    expect(await screen.findByRole("button", { name: "Thanh toán qua VNPAY" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Chọn thêm bài thi khác" })).toBeNull();
    cartModeView.unmount();
  });
});
