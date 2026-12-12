import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { CartQuote, CartQuoteVoucher } from "@/features/cart/use-cart-quote";
import { ApiStatusError } from "@/lib/api/client";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { VoucherBox } from "./voucher-box";

vi.mock("next/navigation", () => ({
  usePathname: () => "/checkout",
}));

function makeQuote(overrides: Partial<CartQuote> = {}): CartQuote {
  return {
    lines: [
      {
        position: 1,
        code: "HSA-FULL-01",
        productType: "EXAM",
        productName: "Đề thi thử ĐGNL HSA số 1",
        versionNo: 1,
        quantity: 2,
        attemptsPerUnit: 2,
        status: "AVAILABLE",
        units: [
          { ordinal: 1, listPriceVnd: 100000, voucherShareVnd: 0, amountDueVnd: 100000 },
          { ordinal: 2, listPriceVnd: 100000, voucherShareVnd: 0, amountDueVnd: 100000 },
        ],
        groups: [{ count: 2, listPriceVnd: 100000, priceAfterPromotionVnd: 100000 }],
        lineTotalVnd: 200000,
      },
    ],
    totals: {
      listVnd: 200000,
      promotionVnd: 0,
      voucherVnd: 0,
      amountDueVnd: 200000,
    },
    purchasable: true,
    quoteFingerprint: "fp-base",
    ...overrides,
  };
}

const DEFAULT_LINES = [{ code: "HSA-FULL-01", quantity: 2 }];

describe("VoucherBox (AC-2 · CartQuote voucher.state)", () => {
  it("kiểm tra nhập trống, APPLIED, kết hợp, thay thế KM tự động, NOT_BETTER (không coi là đã áp) và gỡ mã", async () => {
    const user = userEvent.setup();
    const onQuoteApplied = vi.fn();

    const appliedQuote = makeQuote({
      totals: { listVnd: 200000, promotionVnd: 0, voucherVnd: 40000, amountDueVnd: 160000 },
      voucher: { code: "GIAM20", state: "APPLIED", discountVnd: 40000 },
    });
    const combinedQuote = makeQuote({
      totals: { listVnd: 200000, promotionVnd: 20000, voucherVnd: 30000, amountDueVnd: 150000 },
      voucher: { code: "THEM30K", state: "APPLIED", discountVnd: 30000 },
    });
    const notBetterQuote = makeQuote({
      totals: { listVnd: 200000, promotionVnd: 40000, voucherVnd: 0, amountDueVnd: 160000 },
      voucher: { code: "NHO10", state: "NOT_BETTER", discountVnd: 0 },
    });
    const cleanQuote = makeQuote();

    const requestQuote = vi
      .fn()
      .mockResolvedValueOnce(appliedQuote)
      .mockResolvedValueOnce(combinedQuote)
      .mockResolvedValueOnce(notBetterQuote)
      .mockResolvedValueOnce(cleanQuote);

    const view = renderWithProviders(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={makeQuote()}
        requestQuote={requestQuote}
        onQuoteApplied={onQuoteApplied}
      />,
    );

    const input = screen.getByLabelText("Nhập mã giảm giá");
    expect(input).toHaveClass("h-12", "max-sm:text-title", "pointer-coarse:text-title");

    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    const emptyAlert = screen.getByRole("alert");
    expect(emptyAlert).toHaveTextContent("Vui lòng nhập mã giảm giá.");
    expect(input).toHaveAttribute("aria-invalid", "true");
    expect(input).toHaveFocus();
    expect(requestQuote).not.toHaveBeenCalled();

    await user.type(input, "  GIAM20  ");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(requestQuote).toHaveBeenNthCalledWith(1, {
      lines: DEFAULT_LINES,
      voucherCode: "GIAM20",
    });
    expect(await screen.findByRole("status")).toHaveTextContent("Đã áp dụng mã GIAM20 (-40.000 đ).");

    view.rerender(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={appliedQuote}
        requestQuote={requestQuote}
        onQuoteApplied={onQuoteApplied}
      />,
    );
    expect(screen.getByRole("button", { name: "Gỡ mã" })).toBeInTheDocument();

    await user.clear(input);
    await user.type(input, "THEM30K");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("status")).toHaveTextContent(
      "Đã áp dụng mã THEM30K (-30.000 đ) cùng ưu đãi tự động.",
    );

    await user.clear(input);
    await user.type(input, "NHO10");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("status")).toHaveTextContent(
      "Mã NHO10 không có lợi hơn ưu đãi tự động hiện tại nên không được áp dụng.",
    );
    view.rerender(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={notBetterQuote}
        requestQuote={requestQuote}
        onQuoteApplied={onQuoteApplied}
      />,
    );
    expect(screen.queryByRole("button", { name: "Gỡ mã" })).toBeNull();

    view.rerender(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={appliedQuote}
        requestQuote={requestQuote}
        onQuoteApplied={onQuoteApplied}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Gỡ mã" }));
    expect(requestQuote).toHaveBeenNthCalledWith(4, { lines: DEFAULT_LINES });
    expect(onQuoteApplied).toHaveBeenLastCalledWith(cleanQuote, { action: "remove" });
    expect(input).toHaveValue("");
  });

  it("hiện thông báo riêng cho từng voucher.state lỗi kể cả MIN_SUBTOTAL (còn thiếu …)", async () => {
    const user = userEvent.setup();
    const cases: Array<{ voucher: CartQuoteVoucher; expected: string }> = [
      {
        voucher: { code: "BAD", state: "INVALID", discountVnd: 0 },
        expected: "Mã giảm giá không tồn tại hoặc không hợp lệ.",
      },
      {
        voucher: { code: "OLD", state: "EXPIRED", discountVnd: 0 },
        expected: "Mã giảm giá đã hết hạn sử dụng.",
      },
      {
        voucher: { code: "OUT", state: "EXHAUSTED", discountVnd: 0 },
        expected: "Mã giảm giá đã hết lượt sử dụng.",
      },
      {
        voucher: { code: "MAX", state: "USER_LIMIT", discountVnd: 0 },
        expected: "Bạn đã dùng hết số lượt cho phép của mã giảm giá này.",
      },
      {
        voucher: { code: "SCOPE", state: "NOT_APPLICABLE", discountVnd: 0 },
        expected: "Mã giảm giá không áp dụng cho sản phẩm trong giỏ.",
      },
      {
        voucher: { code: "AUD", state: "NOT_ELIGIBLE", discountVnd: 0 },
        expected: "Tài khoản của bạn chưa đủ điều kiện sử dụng mã này.",
      },
      {
        voucher: { code: "MIN200", state: "MIN_SUBTOTAL", discountVnd: 0, shortfallVnd: 120000 },
        expected: "Đơn chưa đạt giá trị tối thiểu, còn thiếu 120.000 đ.",
      },
    ];

    const seenMessages = new Set<string>();
    const requestQuote = vi.fn();
    for (const c of cases) {
      requestQuote.mockResolvedValueOnce(makeQuote({ voucher: c.voucher }));
    }

    renderWithProviders(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={makeQuote()}
        requestQuote={requestQuote}
        onQuoteApplied={vi.fn()}
      />,
    );

    const input = screen.getByLabelText("Nhập mã giảm giá");
    for (const c of cases) {
      await user.clear(input);
      await user.type(input, c.voucher.code);
      await user.click(screen.getByRole("button", { name: "Áp dụng" }));

      const alert = await screen.findByRole("alert");
      expect(alert).toHaveTextContent(c.expected);
      expect(input).toHaveAttribute("aria-invalid", "true");
      expect(input).toHaveFocus();
      seenMessages.add(c.expected);
    }
    expect(seenMessages.size).toBe(cases.length);
  });

  it("xử lý 429 RATE_LIMITED, 401 onUnauthorized, giữ tĩnh nhãn nút khi loading và hỗ trợ tiếng Anh", async () => {
    const user = userEvent.setup();
    let resolveQuote!: (q: CartQuote) => void;
    const onUnauthorized = vi.fn().mockResolvedValueOnce(true);
    const requestQuote = vi
      .fn()
      .mockImplementationOnce(
        () =>
          new Promise<CartQuote>((resolve) => {
            resolveQuote = resolve;
          }),
      )
      .mockRejectedValueOnce(new ApiStatusError(429, "Rate limited", { code: "RATE_LIMITED" }))
      .mockRejectedValueOnce(new ApiStatusError(401, "Unauthorized"));

    const view = renderWithProviders(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={makeQuote()}
        requestQuote={requestQuote}
        onQuoteApplied={vi.fn()}
        onUnauthorized={onUnauthorized}
      />,
    );

    const input = screen.getByLabelText("Nhập mã giảm giá");
    await user.type(input, "SLOW");
    const applyBtn = screen.getByRole("button", { name: "Áp dụng" });
    await user.click(applyBtn);
    expect(applyBtn).toHaveAttribute("aria-busy", "true");
    expect(applyBtn).toHaveTextContent("Áp dụng");

    resolveQuote(makeQuote({ voucher: { code: "SLOW", state: "APPLIED", discountVnd: 10000 } }));
    await waitFor(() => expect(applyBtn).not.toHaveAttribute("aria-busy", "true"));

    await user.clear(input);
    await user.type(input, "FAST");
    await user.click(applyBtn);
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Bạn kiểm tra mã quá nhanh. Vui lòng thử lại sau ít phút.",
    );

    await user.clear(input);
    await user.type(input, "AUTH");
    await user.click(applyBtn);
    await waitFor(() => expect(onUnauthorized).toHaveBeenCalledTimes(1));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Không thể áp dụng mã giảm giá. Vui lòng thử lại.",
    );
    view.unmount();

    const enQuote = vi
      .fn()
      .mockResolvedValueOnce(
        makeQuote({
          voucher: { code: "MIN200", state: "MIN_SUBTOTAL", discountVnd: 0, shortfallVnd: 120000 },
        }),
      )
      .mockResolvedValueOnce(
        makeQuote({
          voucher: { code: "LOW10", state: "NOT_BETTER", discountVnd: 0 },
        }),
      );
    renderWithProviders(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={makeQuote()}
        requestQuote={enQuote}
        onQuoteApplied={vi.fn()}
      />,
      { locale: "en", messages: enMessages },
    );

    const enInput = screen.getByLabelText("Enter voucher code");
    await user.type(enInput, "MIN200");
    await user.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      "Minimum order not met; 120,000 VND more needed.",
    );

    await user.clear(enInput);
    await user.type(enInput, "LOW10");
    await user.click(screen.getByRole("button", { name: "Apply" }));
    expect(await screen.findByRole("status")).toHaveTextContent(
      "Code LOW10 is not better than active automatic promotions and was not applied.",
    );
  });

  it("R1-5: đồng bộ thông báo đã áp mã với quote.voucher mới khi số lượng đổi từ tab khác", async () => {
    const user = userEvent.setup();
    const initialQuote = makeQuote();
    const appliedQty2 = makeQuote({
      totals: { listVnd: 200000, promotionVnd: 0, voucherVnd: 40000, amountDueVnd: 160000 },
      voucher: { code: "GIAM20", state: "APPLIED", discountVnd: 40000 },
    });
    const appliedQty4 = makeQuote({
      totals: { listVnd: 400000, promotionVnd: 0, voucherVnd: 80000, amountDueVnd: 320000 },
      voucher: { code: "GIAM20", state: "APPLIED", discountVnd: 80000 },
      quoteFingerprint: "fp-qty-4",
    });
    const minSubtotalQty1 = makeQuote({
      totals: { listVnd: 100000, promotionVnd: 0, voucherVnd: 0, amountDueVnd: 100000 },
      voucher: { code: "GIAM20", state: "MIN_SUBTOTAL", discountVnd: 0, shortfallVnd: 50000 },
      quoteFingerprint: "fp-qty-1",
    });

    const requestQuote = vi.fn().mockResolvedValueOnce(appliedQty2);
    const view = renderWithProviders(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={initialQuote}
        requestQuote={requestQuote}
        onQuoteApplied={vi.fn()}
      />,
    );

    await user.type(screen.getByLabelText("Nhập mã giảm giá"), "GIAM20");
    await user.click(screen.getByRole("button", { name: "Áp dụng" }));
    expect(await screen.findByRole("status")).toHaveTextContent("Đã áp dụng mã GIAM20 (-40.000 đ).");

    view.rerender(
      <VoucherBox
        lines={DEFAULT_LINES}
        quote={appliedQty2}
        requestQuote={requestQuote}
        onQuoteApplied={vi.fn()}
      />,
    );
    expect(screen.getByRole("status")).toHaveTextContent("Đã áp dụng mã GIAM20 (-40.000 đ).");

    view.rerender(
      <VoucherBox
        lines={[{ code: "HSA-FULL-01", quantity: 4 }]}
        quote={appliedQty4}
        requestQuote={requestQuote}
        onQuoteApplied={vi.fn()}
      />,
    );
    expect(screen.getByRole("status")).toHaveTextContent("Đã áp dụng mã GIAM20 (-80.000 đ).");

    view.rerender(
      <VoucherBox
        lines={[{ code: "HSA-FULL-01", quantity: 1 }]}
        quote={minSubtotalQty1}
        requestQuote={requestQuote}
        onQuoteApplied={vi.fn()}
      />,
    );
    expect(screen.getByRole("alert")).toHaveTextContent("còn thiếu 50.000 đ.");
    expect(screen.queryByRole("status")).toBeNull();
  });
});
