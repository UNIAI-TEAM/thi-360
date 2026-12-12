import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { CartQuote } from "@/features/cart/use-cart-quote";
import type { OrderDetail } from "@/features/orders/api";
import type { ProductDetail } from "@/features/storefront/types";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { FULL_DETAIL, STUDENT_SESSION } from "@/test/storefront-fixtures";
import {
  type CreateOrderResponse,
  loadProductForCheckout,
  ProductUnavailableError,
} from "./api";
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
      scope: "SUBJECT",
      subjectName: { nameVi: "Toán học", nameEn: "Mathematics" },
      questionCount: { min: 40, max: 40 },
      durationMinutes: { min: 90, max: 90 },
      maxPoints: { min: 10, max: 10 },
      attemptsGranted: 3,
      buildMode: "STANDARD",
      benefits: { aiExplanation: true, strengthWeakness: true },
    },
    {
      examId: "exam-b",
      code: "SP2E-VAN-01",
      name: "Đề SP2E Văn 01",
      scope: "SUBJECT",
      subjectName: { nameVi: "Vật lí", nameEn: "" },
      questionCount: { min: 28, max: 28 },
      durationMinutes: { min: 60, max: 60 },
      maxPoints: { min: 10, max: 10 },
      attemptsGranted: 3,
      buildMode: "REVIEW",
      benefits: { aiExplanation: true, strengthWeakness: true },
    },
  ],
};

function makeBundleQuote(
  quantity = 1,
  overrides: Partial<CartQuote> & { attemptsPerUnit?: number; code?: string } = {},
): CartQuote {
  const { attemptsPerUnit = 3, code = "BO-SP2E-001", ...quoteOverrides } = overrides;
  return {
    lines: [
      {
        position: 1,
        code,
        productType: "BUNDLE",
        productName: "Bộ đề SP2E Toán + Văn",
        versionNo: 2,
        quantity,
        attemptsPerUnit,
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
    ...quoteOverrides,
  };
}

describe("Bundle CheckoutView (Mua ngay bộ đề · AC-13)", () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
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

    expect(await screen.findByText("Bộ đề SP2E Toán + Văn")).toHaveAttribute("data-exam-content");
    expect(
      screen.getByText(/Sau khi hoàn tất, toàn bộ 2 bài thi trong bộ sẽ được cấp cho tài khoản/),
    ).toHaveTextContent(STUDENT_SESSION.username);
    expect(screen.getByRole("link", { name: "Quay lại chi tiết bộ đề" })).toHaveAttribute(
      "href",
      "/exams/BO-SP2E-001",
    );

    const list = screen.getByRole("list", { name: "Các bài trong bộ và quyền nhận được" });
    expect(screen.queryByRole("table", { name: "Các bài trong bộ và quyền nhận được" })).toBeNull();
    expect(within(list).getByText("Đề SP2E Toán 01")).toHaveAttribute("data-exam-content");
    expect(within(list).getByText("Đề SP2E Văn 01")).toHaveAttribute("data-exam-content");
    expect(within(list).getByText("Bài ôn")).toBeInTheDocument();
    expect(within(list).getByText("Toán học")).toBeInTheDocument();
    expect(within(list).getByText("40 câu")).toBeInTheDocument();
    expect(within(list).getByText("90 phút")).toBeInTheDocument();
    expect(within(list).getAllByText("10 điểm")).toHaveLength(2);
    expect(within(list).getAllByText("3 lượt")).toHaveLength(2);
    expect(within(list).queryByText(/Giải thích bằng AI|Đánh giá điểm mạnh|Thời điểm xem kết quả/)).toBeNull();
    expect(await within(list).findByText("Còn 2 lượt")).toBeInTheDocument();
    expect(await screen.findByText(/Bạn đã có 2 lượt bài/)).toHaveTextContent(
      "Bạn đã có 2 lượt bài Đề SP2E Toán 01; mua bộ sẽ cộng thêm lượt",
    );

    await user.click(screen.getByRole("button", { name: "Tăng số lượng Bộ đề SP2E Toán + Văn" }));
    await waitFor(() =>
      expect(requestQuote).toHaveBeenCalledWith({
        lines: [{ code: "BO-SP2E-001", quantity: 2 }],
      }),
    );
    expect(within(list).getAllByText("6 lượt")).toHaveLength(2);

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

  it("hiện thông báo lỗi voucher riêng của bộ đề ở cả vi và en", async () => {
    const user = userEvent.setup();
    const requestQuoteVi = vi
      .fn()
      .mockResolvedValueOnce(makeBundleQuote(1))
      .mockResolvedValueOnce(
        makeBundleQuote(1, {
          voucher: { code: "ONLYEXAM", state: "NOT_APPLICABLE", discountVnd: 0 },
        }),
      );

    const viView = renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuoteVi}
        navigate={vi.fn()}
      />,
    );

    await user.type(await screen.findByLabelText("Nhập mã giảm giá"), "ONLYEXAM");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Mã này chỉ áp cho một số bài thi, không áp cho bộ đề.",
    );
    viView.unmount();

    const requestQuoteEn = vi
      .fn()
      .mockResolvedValueOnce(makeBundleQuote(1))
      .mockResolvedValueOnce(
        makeBundleQuote(1, {
          voucher: { code: "ONLYEXAM", state: "NOT_APPLICABLE", discountVnd: 0 },
        }),
      );

    renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={requestQuoteEn}
        navigate={vi.fn()}
      />,
      { locale: "en", messages: enMessages },
    );

    await user.type(await screen.findByLabelText("Enter voucher code"), "ONLYEXAM");
    await user.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "This voucher code only applies to selected exams, not to exam bundles.",
    );
  });

  it("xử lý PRODUCT_UNAVAILABLE từ createOrder, CartQuote, initialProduct không kèm detail và 409 stub (R1-4, R1-6, R1-45)", async () => {
    const user = userEvent.setup();

    // 1. Khi createOrder trả 409 PRODUCT_UNAVAILABLE
    const submitUnavailable = vi
      .fn()
      .mockRejectedValueOnce(new ProductUnavailableError("Unavailable", "BO-SP2E-001"));
    const onSubmitView = renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBundleQuote(1)}
        submitOrder={submitUnavailable}
      />,
    );
    const payBtn = await screen.findByRole("button", { name: "Thanh toán qua VNPAY" });
    await user.click(payBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent("Bộ đề tạm thời chưa bán được.");
    expect(screen.getByText(/BO-SP2E-001/)).toBeInTheDocument();
    expect(payBtn).toBeDisabled();
    onSubmitView.unmount();

    // 2. Khi CartQuote trả dòng UNAVAILABLE
    const unavailableQuote = makeBundleQuote(1, {
      lines: [
        {
          ...makeBundleQuote(1).lines[0]!,
          status: "UNAVAILABLE",
          units: [],
          groups: [],
          lineTotalVnd: 0,
        },
      ],
      purchasable: false,
    });
    const quoteUnavailableView = renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => unavailableQuote}
      />,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("Bộ đề tạm thời chưa bán được.");
    expect(screen.getByLabelText("Nhập mã giảm giá")).toBeDisabled();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
    quoteUnavailableView.unmount();

    // 3. Khi initialProduct ở trạng thái unavailable không kèm detail (R1-45)
    const unavailNoProductView = renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "unavailable" }}
        loadCurrentSession={async () => STUDENT_SESSION}
      />,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("Bộ đề tạm thời chưa bán được.");
    expect(screen.getByRole("link", { name: "Quay lại chi tiết bộ đề" })).toHaveAttribute(
      "href",
      "/exams/BO-SP2E-001",
    );
    expect(screen.queryByRole("link", { name: "Quay lại bài thi" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Thanh toán qua VNPAY" })).toBeNull();
    unavailNoProductView.unmount();

    // 4. loadProductForCheckout nhận 409 PRODUCT_UNAVAILABLE kèm stub { code, name } -> dựng fallback an toàn
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValueOnce(
        new Response(
          JSON.stringify({
            code: "PRODUCT_UNAVAILABLE",
            product: { code: "BO-SP2E-001", name: "Bộ đề" },
          }),
          {
            status: 409,
            headers: { "content-type": "application/json" },
          },
        ),
      ),
    );
    renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        loadProduct={loadProductForCheckout}
        loadCurrentSession={async () => STUDENT_SESSION}
      />,
    );
    expect(await screen.findByRole("alert")).toHaveTextContent("Bộ đề tạm thời chưa bán được.");
    expect(screen.getByRole("link", { name: "Về chi tiết bộ đề" })).toHaveAttribute(
      "href",
      "/exams/BO-SP2E-001",
    );
  });

  it("R1-25 & R1-42..44: không hiện '0 lượt' cho bài IN_PROGRESS lượt cuối và vẫn hiện banner CHECKING của bộ khi có accessRow.items", async () => {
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
              state: "CHECKING",
              attemptsLeft: 0,
              hasPendingFulfillment: true,
              pendingOrderCode: "DH_BUNDLE_CHK",
              items: [
                {
                  examId: "exam-a",
                  code: "SP2E-TOAN-01",
                  name: "Đề SP2E Toán 01",
                  state: "IN_PROGRESS",
                  attemptsLeft: 0,
                  activeAttemptId: "att-1",
                  hasPendingFulfillment: false,
                },
              ],
            },
          ],
        })}
        requestQuote={async () => makeBundleQuote(1)}
      />,
    );

    expect(await screen.findByText("Đang kiểm tra đơn DH_BUNDLE_CHK")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Xem trạng thái thanh toán" })).toHaveAttribute(
      "href",
      "/checkout/result?order=DH_BUNDLE_CHK&state=checking",
    );
    expect(screen.queryByText(/Bạn đã có 0 lượt/)).toBeNull();
    expect(screen.getByRole("button", { name: "Thanh toán qua VNPAY" })).toBeDisabled();
  });

  it("R1-50: các dòng bài trong bộ ưu tiên attemptsPerUnit từ CartQuote và bài lẻ định dạng số theo locale", async () => {
    const bundleView = renderWithProviders(
      <CheckoutView
        code="BO-SP2E-001"
        initialProduct={{ status: "ok", product: BUNDLE_PRODUCT }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBundleQuote(1, { attemptsPerUnit: 5 })}
      />,
    );

    const itemsList = await screen.findByRole("list", {
      name: "Các bài trong bộ và quyền nhận được",
    });
    await waitFor(() => expect(within(itemsList).getAllByText("5 lượt")).toHaveLength(2));
    bundleView.unmount();

    const standaloneDecimal: ProductDetail = {
      ...BUNDLE_PRODUCT,
      code: "HSA-FULL-99",
      name: "Đề HSA lẻ",
      productType: "EXAM",
      format: "FULL",
      items: undefined,
      questionCount: { min: 1200, max: 1200 },
      durationMinutes: { min: 9.5, max: 9.5 },
    };

    const viStandalone = renderWithProviders(
      <CheckoutView
        code="HSA-FULL-99"
        initialProduct={{ status: "ok", product: standaloneDecimal }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBundleQuote(1, { code: "HSA-FULL-99" })}
      />,
    );
    expect(await screen.findByText("1.200 câu")).toBeInTheDocument();
    expect(screen.getByText("9,5 phút")).toBeInTheDocument();
    viStandalone.unmount();

    renderWithProviders(
      <CheckoutView
        code="HSA-FULL-99"
        initialProduct={{ status: "ok", product: standaloneDecimal }}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAccess={async () => ({ kind: "rows", rows: [] })}
        requestQuote={async () => makeBundleQuote(1, { code: "HSA-FULL-99" })}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(await screen.findByText("1,200 questions")).toBeInTheDocument();
    expect(screen.getByText("9.5 minutes")).toBeInTheDocument();
  });
});
