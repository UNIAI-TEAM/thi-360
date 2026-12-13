import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { ApiStatusError } from "@/lib/api/client";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { StudentSession } from "@/features/session/api";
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
      units: QUOTE_AC7.lines[0]!.units.map((unit) => ({
        ...unit,
        promotion: { id: "promo-10", name: "Giam 10%", discountVnd: 10_000 },
        amountDueVnd: 90_000,
      })),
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
      units: QUOTE_AC7.lines[1]!.units.map((unit) => ({
        ...unit,
        promotion: { id: "promo-b", name: "Giam 20k", discountVnd: 20_000 },
        amountDueVnd: 280_000,
      })),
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
        };
      }
      if (req.voucherCode === "NOTBETTER") {
        return {
          ...QUOTE_AC7,
          voucher: { code: "NOTBETTER", state: "NOT_BETTER", discountVnd: 0 },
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
          const unitTemplate = base.units[0]!;
          return {
            ...base,
            position: index + 1,
            quantity: line.quantity,
            units: Array.from({ length: line.quantity }, (_, unitIdx) => ({
              ...unitTemplate,
              ordinal: unitIdx + 1,
            })),
            groups: base.groups.map((g) => ({ ...g, count: line.quantity })),
            lineTotalVnd: unitTemplate.amountDueVnd * line.quantity,
          };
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

  it("đổi số lượng: giữ trang và báo giá trước trong lúc báo giá lại, làm mờ tổng tiền và khoá Thanh toán, không hiện khung chờ cả trang", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    let releaseRequote: (() => void) | null = null;
    const requestQuote = vi.fn<CartQuoteAction>().mockImplementation(async (req) => {
      if (requestQuote.mock.calls.length > 1) {
        await new Promise<void>((resolve) => {
          releaseRequote = resolve;
        });
      }
      return { ...QUOTE_AC7, lines: QUOTE_AC7.lines.map((line) => ({ ...line, quantity: req.lines.find((l) => l.code === line.code)?.quantity ?? line.quantity })) };
    });

    renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
    );
    expect(await screen.findByText("De thi thu A")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Tăng số lượng De thi thu A" }));
    await waitFor(() => expect(requestQuote).toHaveBeenCalledTimes(2));

    expect(screen.queryByRole("status", { name: "Đang tải giỏ hàng" })).toBeNull();
    expect(screen.getByText("De thi thu A")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();
    expect(document.querySelector('dl[aria-busy="true"]')).toHaveClass("opacity-60");

    releaseRequote!();
    expect(await screen.findByRole("link", { name: "Thanh toán" })).toBeInTheDocument();
    expect(document.querySelector('dl[aria-busy="true"]')).toBeNull();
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

  it("D-12: đổi đầu vào (nhập mã INVALID/NOT_BETTER, gỡ mã, đổi số lượng) lấy báo giá mới làm mốc, không cảnh báo đổi giá và CTA vẫn mở", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    const invalidView = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) =>
          req.voucherCode
            ? { ...QUOTE_AC9_CHANGED, voucher: { code: req.voucherCode, state: "INVALID", discountVnd: 0 } }
            : QUOTE_AC7
        }
      />,
    );
    await screen.findByText("2 × 80.000 đ");
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "INVALID-CODE");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));

    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.getByText("180.000 đ")).toBeInTheDocument();
    expect(screen.getAllByText("280.000 đ").length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    invalidView.unmount();

    const notBetterView = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) =>
          req.voucherCode
            ? { ...QUOTE_AC9_CHANGED, voucher: { code: req.voucherCode, state: "NOT_BETTER", discountVnd: 0 } }
            : QUOTE_AC7
        }
      />,
    );
    await screen.findByText("2 × 80.000 đ");
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "NB-CODE");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));

    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    notBetterView.unmount();

    let removedStage = false;
    const removeVoucherView = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) => {
          if (req.voucherCode === "SAVE50") {
            removedStage = true;
            return {
              ...QUOTE_AC7,
              voucher: { code: "SAVE50", state: "APPLIED", discountVnd: 50_000 },
              totals: { listVnd: 500_000, promotionVnd: 40_000, voucherVnd: 50_000, amountDueVnd: 410_000 },
              quoteFingerprint: "fp-save50",
            };
          }
          return removedStage ? QUOTE_AC9_CHANGED : QUOTE_AC7;
        }}
      />,
    );
    await screen.findByText("2 × 80.000 đ");
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "SAVE50");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    await screen.findByText(/Đã áp dụng mã SAVE50/);

    await user.click(screen.getByRole("button", { name: "Gỡ mã" }));
    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    removeVoucherView.unmount();

    const qtyChangeView = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) => {
          const qtyA = req.lines[0]!.quantity;
          if (qtyA === 2) return QUOTE_AC7;
          return {
            ...QUOTE_AC7,
            lines: [
              {
                ...QUOTE_AC7.lines[0]!,
                quantity: qtyA,
                units: Array.from({ length: qtyA }, (_, idx) => ({
                  ordinal: idx + 1,
                  listPriceVnd: 100_000,
                  promotion: { id: "promo-1", name: "Giam 20%", discountVnd: 20_000 },
                  voucherShareVnd: 0,
                  amountDueVnd: 80_000,
                })),
                groups: [{ count: qtyA, listPriceVnd: 100_000, promotionId: "promo-1", priceAfterPromotionVnd: 80_000 }],
                lineTotalVnd: qtyA * 80_000,
              },
              QUOTE_AC9_CHANGED.lines[1]!,
            ],
            totals: { listVnd: qtyA * 100_000 + 300_000, promotionVnd: qtyA * 20_000 + 20_000, voucherVnd: 0, amountDueVnd: qtyA * 80_000 + 280_000 },
            quoteFingerprint: "fp-qty3-b-changed",
          };
        }}
      />,
    );
    await screen.findByText("2 × 80.000 đ");
    await user.click(screen.getByRole("button", { name: "Tăng số lượng De thi thu A" }));
    expect(await screen.findByText("520.000 đ")).toBeInTheDocument();
    expect(screen.getByText("3 × 80.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    qtyChangeView.unmount();
  });

  it("R1-2: không dùng báo giá cũ cho giỏ đã đổi khi gặp 429; khoá Thanh toán khi báo giá hiện tại lỗi và phục hồi bằng Gỡ mã", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    const quoteOnlyB: CartQuote = {
      lines: [QUOTE_AC7.lines[1]!],
      totals: { listVnd: 300_000, promotionVnd: 0, voucherVnd: 0, amountDueVnd: 300_000 },
      purchasable: true,
      quoteFingerprint: "fp-only-b",
    };

    const view1 = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) => {
          if (req.voucherCode === "FAST") {
            throw new ApiStatusError(429, "Rate limited", { code: "RATE_LIMITED" });
          }
          return req.lines.length === 1 ? quoteOnlyB : QUOTE_AC7;
        }}
      />,
    );

    await screen.findByText("2 × 80.000 đ");
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "FAST");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/quá nhanh/)).toBeInTheDocument();
    // 429 trên mã hiện tại -> CTA Thanh toán phải bị khoá (không còn báo giá hợp lệ cho snapshot hiện tại).
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();
    expect(screen.queryByRole("link", { name: "Thanh toán" })).toBeNull();

    // Xoá A -> giỏ chỉ còn B, báo giá cho B + FAST tiếp tục 429 -> không được hiện A hay tổng 460.000 đ cũ.
    await user.click(screen.getByRole("button", { name: "Xoá De thi thu A" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Xoá" }));

    await waitFor(() => expect(readCart(STUDENT_SESSION.id).lines).toHaveLength(1));
    expect(await screen.findByRole("heading", { level: 2, name: "Không tải được báo giá giỏ hàng" })).toBeInTheDocument();
    expect(screen.queryByText("De thi thu A")).toBeNull();
    expect(screen.queryByText("460.000 đ")).toBeNull();
    expect(screen.queryByRole("link", { name: "Thanh toán" })).toBeNull();

    // Gỡ mã từ màn lỗi -> gọi báo giá không mã cho B và phục hồi CTA Thanh toán.
    await user.click(screen.getByRole("button", { name: "Gỡ mã" }));
    expect(await screen.findByText("Bo de B")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    view1.unmount();

    // Đang áp SAVE50 rồi đổi sang FAST bị 429 -> ẩn thông báo SAVE50, khoá CTA tới khi gỡ mã.
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) => {
          if (req.voucherCode === "SAVE50") {
            return {
              ...QUOTE_AC7,
              voucher: { code: "SAVE50", state: "APPLIED", discountVnd: 50_000 },
              totals: { listVnd: 500_000, promotionVnd: 40_000, voucherVnd: 50_000, amountDueVnd: 410_000 },
              quoteFingerprint: "fp-save50",
            };
          }
          if (req.voucherCode === "FAST") {
            throw new ApiStatusError(429, "Rate limited", { code: "RATE_LIMITED" });
          }
          return QUOTE_AC7;
        }}
      />,
    );
    await screen.findByText("2 × 80.000 đ");
    const voucherInput = screen.getByLabelText("Nhập mã giảm giá");
    await user.type(voucherInput, "SAVE50");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/Đã áp dụng mã SAVE50/)).toBeInTheDocument();

    await user.clear(voucherInput);
    await user.type(voucherInput, "FAST");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText(/quá nhanh/)).toBeInTheDocument();
    expect(screen.queryByText(/Đã áp dụng mã SAVE50/)).toBeNull();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Gỡ mã" }));
    expect(await screen.findByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
  });

  it("R1-3: đổi tài khoản A -> B và A -> khách/lỗi -> B cô lập hoàn toàn state, không lộ dữ liệu giỏ A ở bất kỳ frame nào", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    const sessionB: StudentSession = { ...STUDENT_SESSION, id: "account-B", username: "student02" };
    writeCart(addLineToCart(emptyCart(sessionB.id), "PRIVATE-B").state);

    let resolveQuoteB!: (quote: CartQuote) => void;
    const requestQuote = vi.fn<CartQuoteAction>((req) => {
      if (req.lines[0]?.code === "PRIVATE-B") {
        return new Promise<CartQuote>((resolve) => {
          resolveQuoteB = resolve;
        });
      }
      return Promise.resolve(QUOTE_AC7);
    });

    let currentSession: StudentSession | Error = STUDENT_SESSION;
    const { client } = renderWithProviders(
      <CartView
        loadCurrentSession={async () => {
          if (currentSession instanceof Error) throw currentSession;
          return currentSession;
        }}
        requestQuote={requestQuote}
      />,
    );

    await screen.findByText("De thi thu A");
    // Nhập mã và mở ConfirmDialog ở tài khoản A trước khi đổi phiên
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "VOUCHER-A");
    await user.click(screen.getByRole("button", { name: "Xoá De thi thu A" }));
    expect(await screen.findByRole("dialog")).toBeInTheDocument();

    // Đổi thẳng A -> B trong lúc báo giá B đang pending
    currentSession = sessionB;
    await act(async () => {
      await client.refetchQueries({ queryKey: ["session", "me"] });
    });

    await waitFor(() => {
      expect(requestQuote).toHaveBeenCalledWith({ lines: [{ code: "PRIVATE-B", quantity: 1 }] });
    });
    expect(screen.queryByText("De thi thu A")).toBeNull();
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(screen.getByRole("status", { name: "Đang tải giỏ hàng" })).toBeInTheDocument();

    resolveQuoteB({
      lines: [
        {
          position: 1,
          code: "PRIVATE-B",
          productType: "EXAM",
          productName: "De rieng cua B",
          versionNo: 1,
          quantity: 1,
          attemptsPerUnit: 1,
          status: "AVAILABLE",
          units: [{ ordinal: 1, listPriceVnd: 120_000, voucherShareVnd: 0, amountDueVnd: 120_000 }],
          groups: [{ count: 1, listPriceVnd: 120_000, priceAfterPromotionVnd: 120_000 }],
          lineTotalVnd: 120_000,
        },
      ],
      totals: { listVnd: 120_000, promotionVnd: 0, voucherVnd: 0, amountDueVnd: 120_000 },
      purchasable: true,
      quoteFingerprint: "fp-b",
    });

    expect(await screen.findByText("De rieng cua B")).toBeInTheDocument();
    expect(screen.getByLabelText("Nhập mã giảm giá")).toHaveValue("");
    expect(screen.queryByText("De thi thu A")).toBeNull();

    // A -> lỗi phiên (mất phiên) -> B cùng mã sản phẩm EXAM-A với A: không lộ dữ liệu A, không sửa nhầm giỏ A.
    currentSession = new Error("unauthorized");
    await act(async () => {
      await client.refetchQueries({ queryKey: ["session", "me"] });
    });
    expect(await screen.findByRole("heading", { level: 2, name: "Không tải được báo giá giỏ hàng" })).toBeInTheDocument();
    expect(screen.queryByText("De rieng cua B")).toBeNull();

    writeCart(addLineToCart(emptyCart(sessionB.id), "EXAM-A").state);
    currentSession = sessionB;
    await act(async () => {
      await client.refetchQueries({ queryKey: ["session", "me"] });
    });
    expect(await screen.findByText("De thi thu A")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Xoá De thi thu A" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Xoá" }));

    await waitFor(() => expect(readCart(sessionB.id).lines).toHaveLength(0));
    expect(readCart(STUDENT_SESSION.id).lines.map((l) => l.code)).toEqual(["EXAM-A", "BUNDLE-B"]);
  });

  it("R1-4: bấm Áp dụng lại cùng mã sau 429 hoặc INVALID sẽ gọi lại API và chặn trùng khi đang gửi", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    let fastAttempts = 0;
    let promoActive = false;
    let releaseSlow!: (quote: CartQuote) => void;
    const requestQuote = vi.fn<CartQuoteAction>(async (req) => {
      if (req.voucherCode === "FAST") {
        fastAttempts += 1;
        if (fastAttempts === 1) {
          throw new ApiStatusError(429, "Rate limited", { code: "RATE_LIMITED" });
        }
        return {
          ...QUOTE_AC7,
          voucher: { code: "FAST", state: "APPLIED", discountVnd: 30_000 },
          totals: { listVnd: 500_000, promotionVnd: 40_000, voucherVnd: 30_000, amountDueVnd: 430_000 },
          quoteFingerprint: "fp-fast-ok",
        };
      }
      if (req.voucherCode === "LATER") {
        if (!promoActive) {
          return {
            ...QUOTE_AC7,
            voucher: { code: "LATER", state: "INVALID", discountVnd: 0 },
          };
        }
        return new Promise<CartQuote>((resolve) => {
          releaseSlow = resolve;
        });
      }
      return QUOTE_AC7;
    });

    renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
    );

    await screen.findByText("De thi thu A");
    const voucherInput = screen.getByLabelText("Nhập mã giảm giá");
    const applyBtn = screen.getByRole("button", { name: "Áp dụng" });

    // 1. Gặp 429 rồi bấm Áp dụng lại cùng mã -> gọi lại API và thành công khi hết giới hạn.
    await user.type(voucherInput, "FAST");
    await user.click(applyBtn);
    expect(await screen.findByText(/quá nhanh/)).toBeInTheDocument();
    const callsAfter429 = requestQuote.mock.calls.length;

    await user.click(applyBtn);
    expect(await screen.findByText(/Đã áp dụng mã FAST/)).toBeInTheDocument();
    expect(requestQuote.mock.calls.length).toBe(callsAfter429 + 1);
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    // 2. Gặp INVALID rồi mã được kích hoạt -> bấm Áp dụng lại cùng mã gửi lại API; bấm lặp khi đang gửi không tạo request trùng.
    await user.clear(voucherInput);
    await user.type(voucherInput, "LATER");
    await user.click(applyBtn);
    expect(await screen.findByText(/không tồn tại hoặc không hợp lệ/)).toBeInTheDocument();

    promoActive = true;
    const callsBeforeRetry = requestQuote.mock.calls.length;
    await user.click(applyBtn);
    await waitFor(() => expect(requestQuote.mock.calls.length).toBe(callsBeforeRetry + 1));

    // Đang gửi -> nút Áp dụng bị khoá, không sinh thêm request.
    expect(applyBtn).toBeDisabled();
    await user.click(applyBtn);
    expect(requestQuote.mock.calls.length).toBe(callsBeforeRetry + 1);

    releaseSlow({
      ...QUOTE_AC7,
      voucher: { code: "LATER", state: "APPLIED", discountVnd: 40_000 },
      totals: { listVnd: 500_000, promotionVnd: 40_000, voucherVnd: 40_000, amountDueVnd: 420_000 },
      quoteFingerprint: "fp-later-ok",
    });
    expect(await screen.findByText(/Đã áp dụng mã LATER/)).toBeInTheDocument();
  });

  it("D-12: đổi số lượng A khi phần giảm mã trên B đổi hoặc mã hết hạn không cảnh báo; cùng đầu vào refetch (mở lại / Thử lại) khi mã đổi phải cảnh báo đúng thành tiền dòng", async () => {
    const user = userEvent.setup();
    function buildScopedVoucherQuote(
      qtyA: number,
      discountVnd: number,
      voucherState: "NONE" | "APPLIED" | "EXPIRED",
    ): CartQuote {
      const first = QUOTE_AC7.lines[0]!;
      const second = QUOTE_AC7.lines[1]!;
      const appliedDiscount = voucherState === "APPLIED" ? discountVnd : 0;
      return {
        lines: [
          {
            ...first,
            quantity: qtyA,
            units: Array.from({ length: qtyA }, (_, index) => ({
              ...first.units[0]!,
              ordinal: index + 1,
            })),
            groups: [{ ...first.groups[0]!, count: qtyA }],
            lineTotalVnd: 80_000 * qtyA,
          },
          {
            ...second,
            units: [
              {
                ...second.units[0]!,
                voucherShareVnd: appliedDiscount,
                amountDueVnd: 300_000 - appliedDiscount,
              },
            ],
            lineTotalVnd: 300_000 - appliedDiscount,
          },
        ],
        ...(voucherState !== "NONE"
          ? {
              voucher: {
                code: "SAVE50",
                state: voucherState,
                discountVnd: appliedDiscount,
              },
            }
          : {}),
        totals: {
          listVnd: 100_000 * qtyA + 300_000,
          promotionVnd: 20_000 * qtyA,
          voucherVnd: appliedDiscount,
          amountDueVnd: 80_000 * qtyA + 300_000 - appliedDiscount,
        },
        purchasable: true,
        quoteFingerprint: `qty-${qtyA}-voucher-${voucherState}-${appliedDiscount}`,
      };
    }

    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    let benefit = 50_000;
    let voucherState: "APPLIED" | "EXPIRED" = "APPLIED";
    const viewInputChange = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) =>
          buildScopedVoucherQuote(
            req.lines[0]!.quantity,
            req.voucherCode ? benefit : 0,
            req.voucherCode ? voucherState : "NONE",
          )
        }
      />,
    );

    await screen.findByText("2 × 80.000 đ");
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "SAVE50");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText("410.000 đ")).toBeInTheDocument();
    expect(screen.getByText("250.000 đ")).toBeInTheDocument();

    benefit = 10_000;
    await user.click(screen.getByRole("button", { name: "Tăng số lượng De thi thu A" }));
    expect(await screen.findByText("530.000 đ")).toBeInTheDocument();
    expect(screen.getByText("290.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    benefit = 5_000;
    await user.click(screen.getByRole("button", { name: "Giảm số lượng De thi thu A" }));
    expect(await screen.findByText("455.000 đ")).toBeInTheDocument();
    expect(screen.getByText("295.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    voucherState = "EXPIRED";
    await user.click(screen.getByRole("button", { name: "Tăng số lượng De thi thu A" }));
    expect(await screen.findByText("540.000 đ")).toBeInTheDocument();
    expect(screen.getByText("300.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    viewInputChange.unmount();

    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    benefit = 50_000;
    voucherState = "APPLIED";
    let failNextQuote = false;
    const { client } = renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) => {
          if (failNextQuote) {
            failNextQuote = false;
            throw new ApiStatusError(500, "Server error", { code: "INTERNAL" });
          }
          return buildScopedVoucherQuote(
            req.lines[0]!.quantity,
            req.voucherCode ? benefit : 0,
            req.voucherCode ? voucherState : "NONE",
          );
        }}
      />,
    );
    await screen.findByText("2 × 80.000 đ");
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "SAVE50");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByText("410.000 đ")).toBeInTheDocument();

    benefit = 10_000;
    await act(async () => {
      await client.invalidateQueries({ queryKey: ["cart", "quote"] });
    });
    expect(await screen.findByText("450.000 đ")).toBeInTheDocument();
    expect(screen.getAllByText("Giá đã thay đổi")).toHaveLength(1);
    expect(screen.getByText("Giá cũ 250.000 đ → Giá mới 290.000 đ")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Đồng ý giá mới" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Đồng ý giá mới" }));
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    await act(async () => {
      await client.invalidateQueries({ queryKey: ["cart", "quote"] });
    });
    await waitFor(() => {
      expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    });
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    failNextQuote = true;
    await act(async () => {
      await client.invalidateQueries({ queryKey: ["cart", "quote"] });
    });
    expect(await screen.findByRole("heading", { level: 2, name: "Không tải được báo giá giỏ hàng" })).toBeInTheDocument();

    benefit = 5_000;
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText("455.000 đ")).toBeInTheDocument();
    expect(screen.getAllByText("Giá đã thay đổi")).toHaveLength(1);
    expect(screen.getByText("Giá cũ 290.000 đ → Giá mới 295.000 đ")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Đồng ý giá mới" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Đồng ý giá mới" }));
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
  });

  it.each([
    [2, 3],
    [3, 2],
  ])(
    "AC-9a (R3-1): đổi số lượng A (%i → %i) với mã cố định chia lại phần mã không cảnh báo đổi giá và CTA vẫn mở",
    async (fromQty, toQty) => {
      const user = userEvent.setup();
      function buildAllocatedQuote(qty: number, voucherCode?: string): CartQuote {
        const discount = voucherCode === "SAVE50" ? 50_000 : 0;
        const floorShare = Math.floor(discount / qty);
        const remainder = discount - floorShare * qty;
        const template = QUOTE_AC7.lines[0]!;
        const units = Array.from({ length: qty }, (_, idx) => {
          const share = floorShare + (idx < remainder ? 1 : 0);
          return {
            ordinal: idx + 1,
            listPriceVnd: 100_000,
            voucherShareVnd: share,
            amountDueVnd: 100_000 - share,
          };
        });
        return {
          lines: [
            {
              ...template,
              quantity: qty,
              units,
              groups: [{ count: qty, listPriceVnd: 100_000, priceAfterPromotionVnd: 100_000 }],
              lineTotalVnd: qty * 100_000 - discount,
            },
          ],
          ...(voucherCode ? { voucher: { code: voucherCode, state: "APPLIED" as const, discountVnd: discount } } : {}),
          totals: {
            listVnd: qty * 100_000,
            promotionVnd: 0,
            voucherVnd: discount,
            amountDueVnd: qty * 100_000 - discount,
          },
          purchasable: true,
          quoteFingerprint: `alloc-${qty}-${voucherCode ?? "none"}`,
        };
      }

      seedCart([["EXAM-A", fromQty]]);
      renderWithProviders(
        <CartView
          loadCurrentSession={async () => STUDENT_SESSION}
          requestQuote={async (req) => buildAllocatedQuote(req.lines[0]!.quantity, req.voucherCode)}
        />,
      );

      expect(await screen.findByText(`${fromQty} × 100.000 đ`)).toBeInTheDocument();
      await user.type(screen.getByLabelText("Nhập mã giảm giá"), "SAVE50");
      await user.click(screen.getByRole("button", { name: "Áp dụng" }));
      expect(await screen.findByText(/Đã áp dụng mã SAVE50/)).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();

      await user.click(
        screen.getByRole("button", {
          name: `${toQty > fromQty ? "Tăng" : "Giảm"} số lượng De thi thu A`,
        }),
      );

      const expectedTotal = `${new Intl.NumberFormat("vi-VN").format(toQty * 100_000 - 50_000)} đ`;
      expect((await screen.findAllByText(expectedTotal)).length).toBeGreaterThanOrEqual(1);
      expect(readCart(STUDENT_SESSION.id).lines[0]!.quantity).toBe(toQty);
      expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
      expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
      expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    },
  );

  it("AC-9a (R3-2): áp rồi gỡ mã 50% ALL không gộp trên giỏ AC-7 (bỏ rồi phục hồi khuyến mãi tự động theo R-5) không cảnh báo và CTA vẫn mở", async () => {
    const user = userEvent.setup();
    const halfNonCombinableQuote: CartQuote = {
      lines: QUOTE_AC7.lines.map((line) => ({
        ...line,
        units: line.units.map((unit) => ({
          ordinal: unit.ordinal,
          listPriceVnd: unit.listPriceVnd,
          voucherShareVnd: unit.listPriceVnd / 2,
          amountDueVnd: unit.listPriceVnd / 2,
        })),
        groups: [
          {
            count: line.quantity,
            listPriceVnd: line.units[0]!.listPriceVnd,
            priceAfterPromotionVnd: line.units[0]!.listPriceVnd,
          },
        ],
        lineTotalVnd: (line.quantity * line.units[0]!.listPriceVnd) / 2,
      })),
      voucher: { code: "HALF", state: "APPLIED", discountVnd: 250_000 },
      totals: { listVnd: 500_000, promotionVnd: 0, voucherVnd: 250_000, amountDueVnd: 250_000 },
      purchasable: true,
      quoteFingerprint: "noncombinable-half",
    };

    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    renderWithProviders(
      <CartView
        loadCurrentSession={async () => STUDENT_SESSION}
        requestQuote={async (req) => (req.voucherCode === "HALF" ? halfNonCombinableQuote : QUOTE_AC7)}
      />,
    );

    expect(await screen.findByText("2 × 80.000 đ")).toBeInTheDocument();
    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "HALF");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));

    expect(await screen.findByText("250.000 đ")).toBeInTheDocument();
    expect(screen.getByText("100.000 đ")).toBeInTheDocument();
    expect(screen.getByText("150.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    await user.click(screen.getByRole("button", { name: "Gỡ mã" }));
    expect(await screen.findByText("460.000 đ")).toBeInTheDocument();
    expect(screen.getByText("2 × 80.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
  });

  it("R4-1 (RV4-reopen): mở lại /cart cùng QueryClient và cùng đầu vào cảnh báo khi giá đổi, không cảnh báo khi giá không đổi", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    let phase: "initial" | "changed" | "unchanged" = "initial";
    let releaseReopen!: (quote: CartQuote) => void;
    const requestQuote = vi.fn<CartQuoteAction>(() => {
      if (phase === "changed") {
        return new Promise<CartQuote>((resolve) => {
          releaseReopen = resolve;
        });
      }
      return Promise.resolve(phase === "unchanged" ? QUOTE_AC9_CHANGED : QUOTE_AC7);
    });

    const initial = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
    );
    expect(await screen.findByText("2 × 80.000 đ")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    const sharedClient = initial.client;
    initial.unmount();

    phase = "changed";
    const reopenedChanged = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
      { client: sharedClient },
    );
    await waitFor(() => expect(requestQuote).toHaveBeenCalledTimes(2));
    expect(screen.getByText("2 × 80.000 đ")).toBeInTheDocument();

    await act(async () => {
      releaseReopen(QUOTE_AC9_CHANGED);
    });
    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.getAllByText("Giá đã thay đổi")).toHaveLength(2);
    expect(screen.getByText("Giá cũ 160.000 đ → Giá mới 180.000 đ")).toBeInTheDocument();
    expect(screen.getByText("Giá cũ 300.000 đ → Giá mới 280.000 đ")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Đồng ý giá mới" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Đồng ý giá mới" }));
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    reopenedChanged.unmount();

    phase = "unchanged";
    renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
      { client: sharedClient },
    );
    await waitFor(() => expect(requestQuote).toHaveBeenCalledTimes(3));
    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
  });

  it("R4-1 (RV4-return-key): đổi số lượng 2 → 3 → 2 quay lại đầu vào đã có cache không cảnh báo sai, sau đó refetch cùng đầu vào đổi giá phải cảnh báo", async () => {
    const user = userEvent.setup();
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);

    const first = QUOTE_AC7.lines[0]!;
    const qty3Quote: CartQuote = {
      ...QUOTE_AC7,
      lines: [
        {
          ...first,
          quantity: 3,
          units: Array.from({ length: 3 }, (_, idx) => ({ ...first.units[0]!, ordinal: idx + 1 })),
          groups: [{ ...first.groups[0]!, count: 3 }],
          lineTotalVnd: 240_000,
        },
        QUOTE_AC7.lines[1]!,
      ],
      totals: { listVnd: 600_000, promotionVnd: 60_000, voucherVnd: 0, amountDueVnd: 540_000 },
      quoteFingerprint: "fp-qty3-normal",
    };
    const sameQty2ChangedAgain: CartQuote = {
      ...QUOTE_AC9_CHANGED,
      lines: [
        QUOTE_AC9_CHANGED.lines[0]!,
        {
          ...QUOTE_AC9_CHANGED.lines[1]!,
          units: [
            {
              ...QUOTE_AC9_CHANGED.lines[1]!.units[0]!,
              promotion: { id: "promo-b-40k", name: "Giam 40k", discountVnd: 40_000 },
              amountDueVnd: 260_000,
            },
          ],
          groups: [{ count: 1, listPriceVnd: 300_000, promotionId: "promo-b-40k", priceAfterPromotionVnd: 260_000 }],
          lineTotalVnd: 260_000,
        },
      ],
      totals: { listVnd: 500_000, promotionVnd: 60_000, voucherVnd: 0, amountDueVnd: 440_000 },
      quoteFingerprint: "fp-qty2-b-260k",
    };

    let phase: "initial" | "return" | "refetch" = "initial";
    let releaseReturn!: (quote: CartQuote) => void;
    const requestQuote = vi.fn<CartQuoteAction>((req) => {
      if (req.lines[0]!.quantity === 3) return Promise.resolve(qty3Quote);
      if (phase === "return") {
        return new Promise<CartQuote>((resolve) => {
          releaseReturn = resolve;
        });
      }
      return Promise.resolve(phase === "refetch" ? sameQty2ChangedAgain : QUOTE_AC7);
    });

    const { client } = renderWithProviders(
      <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
    );
    expect(await screen.findByText("2 × 80.000 đ")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Tăng số lượng De thi thu A" }));
    expect(await screen.findByText("3 × 80.000 đ")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();

    phase = "return";
    await user.click(screen.getByRole("button", { name: "Giảm số lượng De thi thu A" }));
    await waitFor(() => expect(requestQuote).toHaveBeenCalledTimes(3));
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();

    await act(async () => {
      releaseReturn(QUOTE_AC9_CHANGED);
    });
    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

    phase = "refetch";
    await act(async () => {
      await client.invalidateQueries({ queryKey: ["cart", "quote"] });
    });
    expect(await screen.findByText("440.000 đ")).toBeInTheDocument();
    expect(screen.getAllByText("Giá đã thay đổi")).toHaveLength(1);
    expect(screen.getByText("Giá cũ 280.000 đ → Giá mới 260.000 đ")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();
  });

  it("R4-1 (cô lập tài khoản): đổi tài khoản trên cùng QueryClient với cùng mã sản phẩm không mang mốc đổi giá của tài khoản trước", async () => {
    seedCart([
      ["EXAM-A", 2],
      ["BUNDLE-B", 1],
    ]);
    const sessionB: StudentSession = { ...STUDENT_SESSION, id: "account-B", username: "student02" };
    let cartB = emptyCart(sessionB.id);
    cartB = addLineToCart(cartB, "EXAM-A").state;
    cartB = addLineToCart(cartB, "EXAM-A").state;
    cartB = addLineToCart(cartB, "BUNDLE-B").state;
    writeCart(cartB);

    let activeSession: StudentSession = STUDENT_SESSION;
    const requestQuote = vi.fn<CartQuoteAction>(async () =>
      activeSession.id === sessionB.id ? QUOTE_AC9_CHANGED : QUOTE_AC7,
    );

    const viewA = renderWithProviders(
      <CartView loadCurrentSession={async () => activeSession} requestQuote={requestQuote} />,
    );
    expect(await screen.findByText("2 × 80.000 đ")).toBeInTheDocument();
    const sharedClient = viewA.client;
    viewA.unmount();

    activeSession = sessionB;
    sharedClient.setQueryData(["session", "me"], sessionB);
    renderWithProviders(
      <CartView loadCurrentSession={async () => activeSession} requestQuote={requestQuote} />,
      { client: sharedClient },
    );

    expect(await screen.findByText("2 × 90.000 đ")).toBeInTheDocument();
    expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
    expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
    expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
    expect(sharedClient.getQueryData(["cart", "acknowledged", STUDENT_SESSION.id])).toBeUndefined();
  });

  it("R5-1 (RV5-gc): giữ trang mở quá 300000 ms rồi remount cùng đầu vào cảnh báo khi giá đổi và không cảnh báo khi giá không đổi", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    const runReopenAfterFiveMinutes = async (reopenQuote: CartQuote) => {
      seedCart([
        ["EXAM-A", 2],
        ["BUNDLE-B", 1],
      ]);
      let current = QUOTE_AC7;
      const requestQuote = vi.fn<CartQuoteAction>(async () => current);
      let initial: ReturnType<typeof renderWithProviders> | undefined;
      let reopened: ReturnType<typeof renderWithProviders> | undefined;

      try {
        await act(async () => {
          initial = renderWithProviders(
            <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
          );
          await vi.advanceTimersByTimeAsync(50);
        });
        for (let i = 0; i < 10 && !screen.queryByText("2 × 80.000 đ"); i += 1) {
          await act(async () => {
            await vi.advanceTimersByTimeAsync(50);
          });
        }
        expect(screen.getByText("2 × 80.000 đ")).toBeInTheDocument();
        expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");

        const sharedClient = initial!.client;
        const baselineKey = ["cart", "acknowledged", STUDENT_SESSION.id] as const;
        const baselineEntry = sharedClient.getQueryCache().find({ queryKey: baselineKey, exact: true });
        expect(baselineEntry?.gcTime).toBe(Number.POSITIVE_INFINITY);

        await act(async () => {
          await vi.advanceTimersByTimeAsync(300_001);
        });
        expect(sharedClient.getQueryData(baselineKey)).toBeDefined();

        initial!.unmount();
        current = reopenQuote;
        await act(async () => {
          reopened = renderWithProviders(
            <CartView loadCurrentSession={async () => STUDENT_SESSION} requestQuote={requestQuote} />,
            { client: sharedClient },
          );
          await vi.advanceTimersByTimeAsync(50);
        });
        for (let i = 0; i < 10 && requestQuote.mock.calls.length < 2; i += 1) {
          await act(async () => {
            await vi.advanceTimersByTimeAsync(50);
          });
        }
        await act(async () => {
          await vi.advanceTimersByTimeAsync(50);
        });

        expect(requestQuote).toHaveBeenCalledTimes(2);
        expect(requestQuote.mock.calls[1]).toEqual(requestQuote.mock.calls[0]);
        if (reopenQuote === QUOTE_AC9_CHANGED) {
          expect(screen.getByText("2 × 90.000 đ")).toBeInTheDocument();
          expect(screen.getAllByText("Giá đã thay đổi")).toHaveLength(2);
          expect(screen.getByText("Giá cũ 160.000 đ → Giá mới 180.000 đ")).toBeInTheDocument();
          expect(screen.getByText("Giá cũ 300.000 đ → Giá mới 280.000 đ")).toBeInTheDocument();
          expect(screen.getByRole("button", { name: "Đồng ý giá mới" })).toBeInTheDocument();
          expect(screen.getByRole("button", { name: "Thanh toán" })).toBeDisabled();
        } else {
          expect(screen.getByText("2 × 80.000 đ")).toBeInTheDocument();
          expect(screen.queryByText("Giá đã thay đổi")).toBeNull();
          expect(screen.queryByRole("button", { name: "Đồng ý giá mới" })).toBeNull();
          expect(screen.getByRole("link", { name: "Thanh toán" })).toHaveAttribute("href", "/checkout?from=cart");
        }
      } finally {
        reopened?.unmount();
        initial?.unmount();
        initial?.client.clear();
      }
    };

    try {
      await runReopenAfterFiveMinutes(QUOTE_AC9_CHANGED);
      await runReopenAfterFiveMinutes(QUOTE_AC7);
    } finally {
      vi.useRealTimers();
    }
  });
});
