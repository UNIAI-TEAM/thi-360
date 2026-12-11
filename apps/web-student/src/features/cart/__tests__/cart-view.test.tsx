import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { ApiStatusError } from "@/lib/api/client";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { addLineToCart, emptyCart, readCart, writeCart } from "../cart-store";
import { CartView } from "../cart-view";
import type { CartQuote, CartQuoteAction } from "../use-cart-quote";

vi.mock("next/navigation", () => ({ usePathname: () => "/cart" }));

function seedCart(entries: Array<[string, number]>) {
  let state = emptyCart(STUDENT_SESSION.id);
  for (const [code, qty] of entries) {
    for (let i = 0; i < qty; i += 1) {
      state = addLineToCart(state, code).state;
    }
  }
  writeCart(state);
  return state;
}

const QUOTE_AC7: CartQuote = {
  lines: [
    {
      position: 1,
      code: "EXAM-A",
      productType: "EXAM",
      productName: "De thi thu A",
      versionNo: 1,
      quantity: 2,
      attemptsPerUnit: 2,
      status: "AVAILABLE",
      units: [
        {
          ordinal: 1,
          listPriceVnd: 100_000,
          promotion: { id: "promo-1", name: "Giam 20%", discountVnd: 20_000 },
          voucherShareVnd: 0,
          amountDueVnd: 80_000,
        },
        {
          ordinal: 2,
          listPriceVnd: 100_000,
          promotion: { id: "promo-1", name: "Giam 20%", discountVnd: 20_000 },
          voucherShareVnd: 0,
          amountDueVnd: 80_000,
        },
      ],
      groups: [
        {
          count: 2,
          listPriceVnd: 100_000,
          promotionId: "promo-1",
          priceAfterPromotionVnd: 80_000,
        },
      ],
      lineTotalVnd: 160_000,
    },
    {
      position: 2,
      code: "BUNDLE-B",
      productType: "BUNDLE",
      productName: "Bo de B",
      versionNo: 1,
      quantity: 1,
      attemptsPerUnit: 1,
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
  quoteFingerprint: "fp-initial",
};

const QUOTE_AC9_CHANGED: CartQuote = {
  ...QUOTE_AC7,
  lines: [
    {
      ...QUOTE_AC7.lines[0]!,
      groups: [
        {
          count: 2,
          listPriceVnd: 100_000,
          promotionId: "promo-10",
          priceAfterPromotionVnd: 90_000,
        },
      ],
      lineTotalVnd: 180_000,
    },
    {
      ...QUOTE_AC7.lines[1]!,
      groups: [
        {
          count: 1,
          listPriceVnd: 300_000,
          promotionId: "promo-b",
          priceAfterPromotionVnd: 280_000,
        },
      ],
      lineTotalVnd: 280_000,
    },
  ],
  totals: {
    listVnd: 500_000,
    promotionVnd: 40_000,
    voucherVnd: 0,
    amountDueVnd: 460_000,
  },
  purchasable: true,
  quoteFingerprint: "fp-changed-same-total",
};

afterEach(() => {
  window.localStorage.clear();
});

describe("CartView", () => {
  it("quoteStates: hiện nhóm đơn vị (ĐT 7), dòng ngừng bán khoá Thanh toán (ĐT 8), dấu đổi dù tổng không đổi hiện Giá đã thay đổi và đòi Đồng ý giá mới (ĐT 9)", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    const requestQuote = vi.fn<CartQuoteAction>().mockResolvedValueOnce(QUOTE_AC7);
    const { client } = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
    );

    // ĐT 7: nhóm đơn vị "2 × 80.000 đ", khuyến mãi 40.000 đ, tổng 460.000 đ, Thanh toán dẫn tới /checkout?from=cart
    expect(await screen.findByText("2 × 80.000 đ")).toBeInTheDocument();
    expect(screen.getByText("Khuyến mãi giảm 40.000 đ")).toBeInTheDocument();
    expect(screen.getByText("160.000 đ")).toBeInTheDocument();
    expect(screen.getAllByText("300.000 đ").length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText("460.000 đ")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute(
      "href",
      "/checkout?from=cart",
    );

    // ĐT 9: báo giá lại cho cùng giỏ nhưng dấu đổi (tổng vẫn 460.000 đ) -> cả A và B hiện "Giá đã thay đổi" giá cũ & giá mới; Thanh toán bị khoá tới khi bấm "Đồng ý giá mới".
    requestQuote.mockResolvedValueOnce(QUOTE_AC9_CHANGED);
    await client.invalidateQueries({ queryKey: ["cart", "quote"] });

    await waitFor(() => {
      expect(screen.getAllByText("Giá đã thay đổi")).toHaveLength(2);
    });
    expect(screen.getByText("Giá cũ 160.000 đ → Giá mới 180.000 đ")).toBeInTheDocument();
    expect(screen.getByText("Giá cũ 300.000 đ → Giá mới 280.000 đ")).toBeInTheDocument();

    const lockedCheckout = screen.getByRole("button", { name: "Thanh toán" });
    expect(lockedCheckout).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Đồng ý giá mới" }));
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute(
      "href",
      "/checkout?from=cart",
    );

    // ĐT 8: sản phẩm ngừng bán -> hiện "Ngừng bán", nhắc xoá và khoá Thanh toán.
    requestQuote.mockResolvedValueOnce({
      ...QUOTE_AC7,
      lines: [
        { ...QUOTE_AC7.lines[0]!, status: "UNAVAILABLE", groups: [], units: [], lineTotalVnd: 0 },
        QUOTE_AC7.lines[1]!,
      ],
      totals: { listVnd: 300_000, promotionVnd: 0, voucherVnd: 0, amountDueVnd: 300_000 },
      purchasable: false,
      quoteFingerprint: "fp-unavail",
    });
    await client.invalidateQueries({ queryKey: ["cart", "quote"] });

    expect(await screen.findByText("Ngừng bán")).toBeInTheDocument();
    expect(screen.getByText(/Vui lòng xoá dòng ngừng bán trước khi thanh toán/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();
  });

  it("hỗ trợ đổi số lượng (1–10), xoá qua ConfirmDialog và áp/gỡ mã giảm giá gồm MIN_SUBTOTAL, NOT_BETTER, 429 (AC-2, R-2)", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    const requestQuote = vi.fn<CartQuoteAction>().mockImplementation(async (req) => {
      if (req.voucherCode === "MIN200") {
        return {
          ...QUOTE_AC7,
          voucher: { code: "MIN200", state: "MIN_SUBTOTAL", discountVnd: 0, shortfallVnd: 120_000 },
          quoteFingerprint: "fp-min",
        };
      }
      if (req.voucherCode === "NOTBETTER") {
        return {
          ...QUOTE_AC7,
          voucher: { code: "NOTBETTER", state: "NOT_BETTER", discountVnd: 0 },
          quoteFingerprint: "fp-nb",
        };
      }
      if (req.voucherCode === "FAST") {
        throw new ApiStatusError(429, "Too many requests", { code: "RATE_LIMITED" });
      }
      if (req.voucherCode === "SAVE50") {
        return {
          ...QUOTE_AC7,
          voucher: { code: "SAVE50", state: "APPLIED", discountVnd: 50_000 },
          totals: { listVnd: 500_000, promotionVnd: 40_000, voucherVnd: 50_000, amountDueVnd: 410_000 },
          quoteFingerprint: "fp-save50",
        };
      }
      return {
        ...QUOTE_AC7,
        lines: req.lines.map((line, index) => {
          const base = QUOTE_AC7.lines.find((l) => l.code === line.code) ?? QUOTE_AC7.lines[0]!;
          return { ...base, position: index + 1, quantity: line.quantity };
        }),
      };
    });

    renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
    );

    expect(await screen.findByText("De thi thu A")).toBeInTheDocument();

    // Đổi số lượng bằng QuantityStepper (1..10)
    const incrementA = screen.getByRole("button", { name: "Tăng số lượng De thi thu A" });
    await user.click(incrementA);
    await waitFor(() => {
      expect(readCart(STUDENT_SESSION.id).lines[0]!.quantity).toBe(3);
    });

    // Áp mã thiếu đơn tối thiểu
    const voucherInput = screen.getByLabelText("Nhập mã giảm giá");
    await user.type(voucherInput, "MIN200");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/còn thiếu 120\.000 đ/)).toBeInTheDocument();

    // Mã không có lợi hơn
    await user.clear(voucherInput);
    await user.type(voucherInput, "NOTBETTER");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/các sản phẩm đã có khuyến mãi tốt hơn/)).toBeInTheDocument();

    // 429 RATE_LIMITED vẫn giữ nguyên giỏ và hiện thông báo lỗi mã
    await user.clear(voucherInput);
    await user.type(voucherInput, "FAST");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/quá nhanh/)).toBeInTheDocument();
    expect(screen.getByText("De thi thu A")).toBeInTheDocument();

    // Áp mã thành công rồi gỡ
    await user.clear(voucherInput);
    await user.type(voucherInput, "SAVE50");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã SAVE50/)).toBeInTheDocument();
    expect(screen.getByText("410.000 đ")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Gỡ mã" }));
    await waitFor(() => {
      expect(screen.queryByText(/Đã áp dụng mã SAVE50/)).toBeNull();
    });

    // Xoá dòng mở ConfirmDialog (không window.confirm)
    const confirmSpy = vi.spyOn(window, "confirm");
    await user.click(screen.getByRole("button", { name: "Xoá De thi thu A" }));
    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("Xoá sản phẩm khỏi giỏ?")).toBeInTheDocument();
    expect(confirmSpy).not.toHaveBeenCalled();

    // Huỷ giữ nguyên dòng
    await user.click(within(dialog).getByRole("button", { name: "Huỷ" }));
    expect(readCart(STUDENT_SESSION.id).lines).toHaveLength(2);

    // Xác nhận xoá bỏ dòng khỏi giỏ
    await user.click(screen.getByRole("button", { name: "Xoá De thi thu A" }));
    const dialog2 = await screen.findByRole("dialog");
    await user.click(within(dialog2).getByRole("button", { name: "Xoá" }));

    await waitFor(() => {
      expect(readCart(STUDENT_SESSION.id).lines.map((l) => l.code)).toEqual(["BUNDLE-B"]);
    });
    confirmSpy.mockRestore();
  });

  it("fourStates: đủ bốn trạng thái tải, trống, lỗi có Thử lại, có dữ liệu ở cả vi và en (AC-8, ĐT 10)", async () => {
    const user = userEvent.setup();

    // 1. Trạng thái đang tải (chờ phiên)
    const loadingView = renderWithProviders(
      <CartView loadCurrentSession={() => new Promise(() => {})} requestQuote={vi.fn()} />,
    );
    expect(screen.getByRole("status", { name: "Đang tải giỏ hàng" })).toHaveAttribute("aria-busy", "true");
    loadingView.unmount();

    // 2. Trạng thái trống
    const emptyView = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={vi.fn()} />,
    );
    expect(await screen.findByRole("heading", { level: 2, name: "Giỏ hàng đang trống" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Khám phá bài thi" })).toHaveAttribute("href", "/exams");
    emptyView.unmount();

    // 3. Trạng thái lỗi -> bấm Thử lại -> chuyển sang trạng thái có dữ liệu
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    const retryQuote = vi
      .fn<CartQuoteAction>()
      .mockRejectedValueOnce(new ApiStatusError(500, "Server error", { code: "INTERNAL" }))
      .mockResolvedValueOnce(QUOTE_AC7);

    const recoverView = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={retryQuote} />,
    );
    expect(await screen.findByRole("heading", { level: 2, name: "Không tải được báo giá giỏ hàng" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("2 × 80.000 đ")).toBeInTheDocument();
    recoverView.unmount();

    // 4. Giao diện tiếng Anh đầy đủ, không trộn tiếng Việt ngoài [data-exam-content]
    const dealQuote: CartQuote = {
      ...QUOTE_AC7,
      lines: [
        {
          ...QUOTE_AC7.lines[0]!,
          quantity: 3,
          groups: [
            { count: 1, listPriceVnd: 50_000, promotionId: "deal-free", priceAfterPromotionVnd: 0 },
            { count: 2, listPriceVnd: 50_000, priceAfterPromotionVnd: 50_000 },
          ],
          lineTotalVnd: 100_000,
        },
      ],
      totals: { listVnd: 150_000, promotionVnd: 50_000, voucherVnd: 0, amountDueVnd: 100_000 },
      quoteFingerprint: "fp-en-deal",
    };

    const { container } = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={async () => dealQuote} />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Cart" })).toBeInTheDocument();
    expect(await screen.findByText("1 × Free")).toBeInTheDocument();
    expect(screen.getByText("2 × 50,000 VND")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Checkout" })).toHaveAttribute("href", "/checkout?from=cart");

    const clone = container.cloneNode(true) as HTMLElement;
    clone.querySelectorAll("[data-exam-content]").forEach((node) => node.remove());
    expect(clone.textContent).not.toMatch(/[ăâđêôơưàáạảãèéẹẻẽìíịỉĩòóọỏõùúụủũỳýỵỷỹ]/i);
  });
});
