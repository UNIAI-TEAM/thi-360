import { afterEach, describe, expect, it, vi } from "vitest";
import type { CartQuote } from "@/features/cart/use-cart-quote";
import { ApiStatusError } from "@/lib/api/client";
import {
  createOrder,
  loadProductForCheckout,
  OrderConflictError,
  ProductGoneError,
  ProductUnavailableError,
  verifyVnpayReturn,
} from "./api";

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json" },
  });
}

const SAMPLE_CART_QUOTE: CartQuote = {
  lines: [
    {
      position: 1,
      code: "HSA-FULL-01",
      productType: "EXAM",
      productName: "Đề HSA",
      versionNo: 2,
      quantity: 2,
      attemptsPerUnit: 2,
      status: "AVAILABLE",
      units: [
        { ordinal: 1, listPriceVnd: 100000, voucherShareVnd: 0, amountDueVnd: 90000 },
        { ordinal: 2, listPriceVnd: 100000, voucherShareVnd: 0, amountDueVnd: 90000 },
      ],
      groups: [{ count: 2, listPriceVnd: 100000, priceAfterPromotionVnd: 90000 }],
      lineTotalVnd: 180000,
    },
  ],
  totals: { listVnd: 200000, promotionVnd: 20000, voucherVnd: 0, amountDueVnd: 180000 },
  purchasable: true,
  quoteFingerprint: "fp-new",
};

describe("checkout/api", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("loadProductForCheckout xử lý 200 ok, 404 notFound, 410 gone, 409 unavailable và lỗi 5xx", async () => {
    const fullBundle = {
      code: "BO-FULL",
      name: "Bộ đề SP2E",
      productType: "BUNDLE",
      format: "BUNDLE",
      examKind: { code: "SP2E", nameVi: "SP2E", nameEn: "SP2E" },
      benefits: { aiExplanation: true, strengthWeakness: false },
      listPrice: 300000,
      price: 250000,
    };

    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(200, { code: "HSA-FULL-01", name: "Đề HSA" }))
      .mockResolvedValueOnce(
        jsonResponse(404, { code: "PRODUCT_NOT_FOUND", message: "Missing", fieldErrors: [] }),
      )
      .mockResolvedValueOnce(
        jsonResponse(410, {
          code: "PRODUCT_DISCONTINUED",
          message: "Gone",
          fieldErrors: [],
          product: { code: "HSA-OLD", name: "Đề cũ" },
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse(409, {
          code: "PRODUCT_UNAVAILABLE",
          message: "Unavailable",
          product: { code: "BO-STUB", name: "Stub only" },
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse(409, {
          code: "PRODUCT_UNAVAILABLE",
          message: "Unavailable",
          product: fullBundle,
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse(200, { ...fullBundle, code: "BO-200", saleState: "UNAVAILABLE" }),
      )
      .mockResolvedValueOnce(
        jsonResponse(500, { code: "INTERNAL_ERROR", message: "Boom", fieldErrors: [] }),
      );
    vi.stubGlobal("fetch", fetchMock);

    await expect(loadProductForCheckout("HSA-FULL-01")).resolves.toEqual({
      status: "ok",
      product: { code: "HSA-FULL-01", name: "Đề HSA" },
    });
    expect((fetchMock.mock.calls[0]![0] as Request).cache).toBe("no-cache");
    await expect(loadProductForCheckout("MISSING")).resolves.toEqual({ status: "notFound" });
    await expect(loadProductForCheckout("HSA-OLD")).resolves.toEqual({
      status: "gone",
      product: { code: "HSA-OLD", name: "Đề cũ" },
    });
    await expect(loadProductForCheckout("BO-STUB")).resolves.toEqual({
      status: "unavailable",
      product: undefined,
    });
    await expect(loadProductForCheckout("BO-FULL")).resolves.toEqual({
      status: "unavailable",
      product: fullBundle,
    });
    await expect(loadProductForCheckout("BO-200")).resolves.toMatchObject({
      status: "unavailable",
      product: { code: "BO-200", saleState: "UNAVAILABLE" },
    });
    await expect(loadProductForCheckout("ERR")).rejects.toMatchObject({
      status: 500,
      code: "INTERNAL_ERROR",
    });
  });

  it("createOrder gửi thân B1.3 + Idempotency-Key và dịch 409 PRICE_CHANGED, 409 PRODUCT_UNAVAILABLE, 410 PRODUCT_DISCONTINUED, 422 VOUCHER_*", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(201, { next: "REDIRECT", order: { code: "DH01" }, paymentUrl: "https://pay" }),
      )
      .mockResolvedValueOnce(
        jsonResponse(409, {
          code: "PRICE_CHANGED",
          message: "Price changed",
          fieldErrors: [],
          quote: SAMPLE_CART_QUOTE,
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse(409, {
          code: "PRODUCT_UNAVAILABLE",
          message: "Unavailable",
          productCode: "BO-01",
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse(410, {
          code: "PRODUCT_DISCONTINUED",
          message: "Gone",
          fieldErrors: [],
          product: { code: "HSA-FULL-01", name: "Đề HSA" },
        }),
      )
      .mockResolvedValueOnce(
        jsonResponse(422, { code: "VOUCHER_MIN_SUBTOTAL", message: "Min subtotal", fieldErrors: [] }),
      );
    vi.stubGlobal("fetch", fetchMock);

    const payload = {
      lines: [
        { code: "HSA-FULL-01", quantity: 2 },
        { code: "BO-01", quantity: 1 },
      ],
      quoteFingerprint: "fp-old",
      expectedAmountDue: 460000,
      expectedAccountId: "u-1",
    };

    const res = await createOrder(payload, "idem-key-123");
    expect(res.next).toBe("REDIRECT");
    const firstReq = fetchMock.mock.calls[0]![0] as Request;
    expect(firstReq.headers.get("Idempotency-Key")).toBe("idem-key-123");
    expect(await firstReq.clone().json()).toEqual(payload);

    const priceChanged = await createOrder(payload, "idem-key-2").catch((err: unknown) => err);
    expect(priceChanged).toBeInstanceOf(OrderConflictError);
    expect((priceChanged as OrderConflictError).code).toBe("PRICE_CHANGED");
    expect((priceChanged as OrderConflictError).quote?.quoteFingerprint).toBe("fp-new");

    const unavailable = await createOrder(payload, "idem-key-3").catch((err: unknown) => err);
    expect(unavailable).toBeInstanceOf(ProductUnavailableError);
    expect((unavailable as ProductUnavailableError).productCode).toBe("BO-01");

    const gone = await createOrder(payload, "idem-key-4").catch((err: unknown) => err);
    expect(gone).toBeInstanceOf(ProductGoneError);
    expect((gone as ProductGoneError).product).toEqual({ code: "HSA-FULL-01", name: "Đề HSA" });

    const voucherErr = await createOrder(payload, "idem-key-5").catch((err: unknown) => err);
    expect(voucherErr).toBeInstanceOf(ApiStatusError);
    expect((voucherErr as ApiStatusError).status).toBe(422);
    expect((voucherErr as ApiStatusError).code).toBe("VOUCHER_MIN_SUBTOTAL");
  });

  it("verifyVnpayReturn tuần tự hóa phẳng các tham số vnp_* và dịch lỗi 422 / 404", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse(200, { orderCode: "DH01", paymentState: "SUCCEEDED" }))
      .mockResolvedValueOnce(
        jsonResponse(422, {
          code: "VNPAY_SIGNATURE_INVALID",
          message: "Invalid signature",
          fieldErrors: [],
        }),
      );
    vi.stubGlobal("fetch", fetchMock);

    const verified = await verifyVnpayReturn({
      vnp_TxnRef: "DH0101",
      vnp_ResponseCode: "00",
      vnp_SecureHash: "abc123",
    });
    expect(verified).toEqual({ orderCode: "DH01", paymentState: "SUCCEEDED" });

    const req = fetchMock.mock.calls[0]![0] as Request;
    const url = new URL(req.url);
    expect(url.pathname).toBe("/api/v1/public/payments/vnpay/return");
    expect(url.searchParams.get("vnp_TxnRef")).toBe("DH0101");
    expect(url.searchParams.get("vnp_ResponseCode")).toBe("00");
    expect(url.searchParams.get("vnp_SecureHash")).toBe("abc123");
    expect(url.searchParams.has("params")).toBe(false);

    await expect(
      verifyVnpayReturn({ vnp_TxnRef: "DH0101", vnp_SecureHash: "bad" }),
    ).rejects.toMatchObject({
      status: 422,
      code: "VNPAY_SIGNATURE_INVALID",
    });
  });
});
