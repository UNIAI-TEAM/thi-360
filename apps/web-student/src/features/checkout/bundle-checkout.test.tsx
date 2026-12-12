import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { OrderDetail } from "@/features/orders/api";
import type { ProductDetail } from "@/features/storefront/types";
import { renderWithProviders } from "@/test/render";
import { FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import { type CartQuote, type CreateOrderResponse, ProductUnavailableError } from "./api";
import { CheckoutView } from "./checkout-view";

vi.mock("next/navigation", () => ({
  usePathname: () => "/checkout/BO-SP2E-001",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

const BUNDLE_PRODUCT: ProductDetail = {
  ...FULL_DETAIL,
  productType: "BUNDLE",
  code: "BO-SP2E-001",
  name: "Bộ đề SP2E Toán + Văn",
  examKind: { code: "SP2E", nameVi: "Đánh giá năng lực SP2E", nameEn: "SP2E" },
  format: "BUNDLE",
  scopeLabel: { nameVi: "Bộ đề", nameEn: "Bundle" },
  buildMode: "STANDARD",
  versionNo: 2,
  listPrice: 500_000,
  price: 420_000,
  attemptsGranted: 3,
  benefits: { aiExplanation: true, strengthWeakness: true },
  items: [
    {
      examId: "exam-a",
      code: "SP2E-TOAN-01",
      name: "Đề SP2E Toán 01",
      scope: "FULL",
      attemptsGranted: 3,
      buildMode: "STANDARD",
      benefits: { aiExplanation: true, strengthWeakness: true },
    },
    {
      examId: "exam-b",
      code: "SP2E-VAN-01",
      name: "Đề SP2E Văn 01",
      scope: "FULL",
      attemptsGranted: 3,
      buildMode: "STANDARD",
      benefits: { aiExplanation: true, strengthWeakness: true },
    },
  ],
};

function makeBundleQuote(quantity = 1, overrides: Partial<CartQuote> = {}): CartQuote {
  return {
    lines: [
      {
        position: 1,
        code: "BO-SP2E-001",
        productType: "BUNDLE",
        productName: "Bộ đề SP2E Toán + Văn",
        versionNo: 2,
        quantity,
        attemptsPerUnit: 3,
        status: "AVAILABLE",
        units: Array.from({ length: quantity }, (_, idx) => ({
          ordinal: idx + 1,
          listPriceVnd: 500_000,
          promotion: { id: "promo-b", name: "Ưu đãi bộ đề", discountVnd: 80_000 },
          voucherShareVnd: 0,
          amountDueVnd: 420_000,
        })),
        groups: [
          {
            count: quantity,
            listPriceVnd: 500_000,
            promotionId: "promo-b",
            priceAfterPromotionVnd: 420_000,
          },
        ],
        lineTotalVnd: 420_000 * quantity,
      },
    ],
    totals: {
      listVnd: 500_000 * quantity,
      promotionVnd: 80_000 * quantity,
      voucherVnd: 0,
      amountDueVnd: 420_000 * quantity,
    },
    purchasable: true,
    quoteFingerprint: `fp-bundle-${quantity}`,
    ...overrides,
  };
}

describe("Bundle CheckoutView (Mua ngay bộ đề)", () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it("hiện danh sách bài trong bộ, lượt đã có từ accessRow.items, đổi số lượng và tạo đơn theo thân mới", async () => {
    const user = userEvent.setup();
    const requestQuote = vi.fn(async (req: { lines: Array<{ code: string; quantity: number }> }) =>
      makeBundleQuote(req.lines[0]!.quantity),
    );
    const submitOrder = vi.fn(
      async (): Promise<CreateOrderResponse> => ({
        next: "REDIRECT",
        order: { code: "DH-BUNDLE-01" } as OrderDetail,
        paymentUrl: "https://mock.vnpay/bundle",
      }),
    );
    const navigate = vi.fn();

    renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({
          kind: "rows",
          rows: [
            {
              code: "BO-SP2E-001",
              state: "NONE",
              attemptsLeft: 0,
              hasPendingFulfillment: false,
              items: [
                {
                  examId: "exam-a",
                  code: "SP2E-TOAN-01",
                  name: "Đề SP2E Toán 01",
                  state: "CAN_START",
                  attemptsLeft: 2,
                  hasPendingFulfillment: false,
                },
              ],
            },
          ],
        })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
        navigate={navigate}
      />,
    );

    const list = await screen.findByRole("list", { name: "Các bài trong bộ và quyền nhận được" });
    expect(within(list).getByText("Đề SP2E Toán 01")).toBeInTheDocument();
    expect(within(list).getByText("Đề SP2E Văn 01")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Tăng số lượng Bộ đề SP2E Toán + Văn" }));
    await waitFor(() =>
      expect(requestQuote).toHaveBeenCalledWith({
        lines: [{ code: "BO-SP2E-001", quantity: 2 }],
      }),
    );

    await user.click(screen.getByRole("button", { name: "Thanh toán qua VNPAY" }));
    await waitFor(() => expect(submitOrder).toHaveBeenCalledTimes(1));
    expect(submitOrder).toHaveBeenCalledWith(
      {
        lines: [{ code: "BO-SP2E-001", quantity: 2 }],
        quoteFingerprint: "fp-bundle-2",
        expectedAmountDue: 840_000,
        expectedAccountId: STUDENT_SESSION.id,
      },
      expect.any(String),
    );
    await waitFor(() => expect(navigate).toHaveBeenCalledWith("https://mock.vnpay/bundle"));
  });

  it("hiện thông báo lỗi voucher riêng của bộ đề và khoá nút thanh toán khi 409 PRODUCT_UNAVAILABLE", async () => {
    const user = userEvent.setup();
    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(makeBundleQuote(1))
      .mockResolvedValueOnce(
        makeBundleQuote(1, {
          voucher: { code: "ONLYEXAM", state: "NOT_APPLICABLE", discountVnd: 0 },
        }),
      );
    const submitOrder = vi
      .fn()
      .mockRejectedValueOnce(new ProductUnavailableError("Unavailable", "BO-SP2E-001"));

    renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuote}
        submitOrder={submitOrder}
        navigate={vi.fn()}
      />,
    );

    const voucherInput = await screen.findByLabelText("Nhập mã giảm giá");
    await user.type(voucherInput, "ONLYEXAM");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Mã này chỉ áp cho một số bài thi, không áp cho bộ đề.",
    );

    const payBtn = screen.getByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);
    expect(await screen.findByText(/BO-SP2E-001/)).toBeInTheDocument();
    expect(payBtn).toBeDisabled();
  });
});
