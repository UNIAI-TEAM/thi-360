import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { addToCart, updateCartQuantity } from "@/features/cart/cart-lock";
import { readCart } from "@/features/cart/cart-store";
import type { CartQuote } from "@/features/cart/use-cart-quote";
import type { OrderDetail } from "@/features/orders/api";
import { renderWithProviders } from "@/test/render";
import { FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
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
});
