import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { addToCart, removeFromCart, updateCartQuantity } from "@/features/cart/cart-lock";
import { cartStorageKey, readCart } from "@/features/cart/cart-store";
import { recordCheckoutSession, settleCheckout } from "../checkout-session";

function installSerializedWebLocks() {
  const queues = new Map<string, Promise<void>>();
  const request = vi.fn(async <T,>(name: string, callback: () => Promise<T> | T): Promise<T> => {
    const prev = queues.get(name) ?? Promise.resolve();
    let release!: () => void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    queues.set(
      name,
      prev.then(() => gate),
    );
    await prev;
    try {
      return await callback();
    } finally {
      release();
    }
  });
  Object.defineProperty(navigator, "locks", {
    configurable: true,
    value: { request },
  });
  return request;
}

describe("settleCheckout (R-14)", () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
    Reflect.deleteProperty(navigator, "locks");
  });

  it("quantities (AC-3 · ĐT 69, 73, 74): trừ theo cùng mã và thế hệ, không âm, giữ dòng xoá rồi thêm lại", async () => {
    const accountId = "acc-qty";

    await addToCart(accountId, "EXAM-A", () => "gen-a-1");
    await recordCheckoutSession({
      orderCode: "DH-69",
      accountId,
      source: "CART",
      lines: [{ code: "EXAM-A", generation: "gen-a-1", quantity: 1 }],
    });
    await updateCartQuantity(accountId, "EXAM-A", 3);

    const res69 = await settleCheckout(accountId, "DH-69", "FULFILLED");
    expect(res69).toEqual({ status: "settled", deductedUnits: 1 });
    expect(readCart(accountId).lines).toEqual([
      { code: "EXAM-A", quantity: 2, generation: "gen-a-1" },
    ]);
    expect(readCart(accountId).settled).toEqual(["DH-69"]);

    await addToCart(accountId, "EXAM-B", () => "gen-b-1");
    await updateCartQuantity(accountId, "EXAM-B", 2);
    await recordCheckoutSession({
      orderCode: "DH-73",
      accountId,
      source: "CART",
      lines: [{ code: "EXAM-B", generation: "gen-b-1", quantity: 2 }],
    });
    await updateCartQuantity(accountId, "EXAM-B", 1);

    const res73 = await settleCheckout(accountId, "DH-73", "PAID");
    expect(res73).toEqual({ status: "settled", deductedUnits: 1 });
    expect(readCart(accountId).lines).toEqual([
      { code: "EXAM-A", quantity: 2, generation: "gen-a-1" },
    ]);
    expect(readCart(accountId).settled).toEqual(["DH-69", "DH-73"]);

    await addToCart(accountId, "EXAM-C", () => "gen-c-old");
    await recordCheckoutSession({
      orderCode: "DH-74",
      accountId,
      source: "CART",
      lines: [{ code: "EXAM-C", generation: "gen-c-old", quantity: 1 }],
    });
    await removeFromCart(accountId, "EXAM-C");
    await addToCart(accountId, "EXAM-C", () => "gen-c-new");

    const res74 = await settleCheckout(accountId, "DH-74", "FULFILLED");
    expect(res74).toEqual({ status: "settled", deductedUnits: 0 });
    expect(readCart(accountId).lines).toEqual([
      { code: "EXAM-A", quantity: 2, generation: "gen-a-1" },
      { code: "EXAM-C", quantity: 1, generation: "gen-c-new" },
    ]);
    expect(readCart(accountId).settled).toEqual(["DH-69", "DH-73", "DH-74"]);
  });

  it("onceAcrossTabs (AC-4 · ĐT 70, 75, 76, 77): chỉ trừ một lần qua nhiều tab và giữ đủ dấu cho hai đơn song song", async () => {
    const locksSpy = installSerializedWebLocks();
    const accountId = "acc-tabs";

    await addToCart(accountId, "EXAM-A", () => "gen-a-1");
    await updateCartQuantity(accountId, "EXAM-A", 3);
    await recordCheckoutSession({
      orderCode: "DH-75",
      accountId,
      source: "CART",
      lines: [{ code: "EXAM-A", generation: "gen-a-1", quantity: 1 }],
    });

    const [first, second] = await Promise.all([
      settleCheckout(accountId, "DH-75", "FULFILLED"),
      settleCheckout(accountId, "DH-75", "FULFILLED"),
    ]);
    expect([first.status, second.status].sort()).toEqual(["already_settled", "settled"]);
    expect(readCart(accountId).lines).toEqual([
      { code: "EXAM-A", quantity: 2, generation: "gen-a-1" },
    ]);

    const reopen = await settleCheckout(accountId, "DH-75", "FULFILLED");
    expect(reopen).toEqual({ status: "already_settled" });
    expect(readCart(accountId).lines).toEqual([
      { code: "EXAM-A", quantity: 2, generation: "gen-a-1" },
    ]);

    await addToCart(accountId, "EXAM-A");
    expect(readCart(accountId).lines[0]?.quantity).toBe(3);
    const lateTab2 = await settleCheckout(accountId, "DH-75", "FULFILLED");
    expect(lateTab2).toEqual({ status: "already_settled" });
    expect(readCart(accountId).lines).toEqual([
      { code: "EXAM-A", quantity: 3, generation: "gen-a-1" },
    ]);

    window.localStorage.clear();
    await addToCart(accountId, "EXAM-A", () => "gen-a");
    await addToCart(accountId, "EXAM-B", () => "gen-b");
    await recordCheckoutSession({
      orderCode: "DH-X",
      accountId,
      source: "CART",
      lines: [{ code: "EXAM-A", generation: "gen-a", quantity: 1 }],
    });
    await recordCheckoutSession({
      orderCode: "DH-Y",
      accountId,
      source: "CART",
      lines: [{ code: "EXAM-B", generation: "gen-b", quantity: 1 }],
    });

    const [resX, resY] = await Promise.all([
      settleCheckout(accountId, "DH-X", "FULFILLED"),
      settleCheckout(accountId, "DH-Y", "FULFILLED"),
    ]);
    expect(resX).toEqual({ status: "settled", deductedUnits: 1 });
    expect(resY).toEqual({ status: "settled", deductedUnits: 1 });
    const finalCart = readCart(accountId);
    expect(finalCart.lines).toEqual([]);
    expect(finalCart.settled).toEqual(["DH-X", "DH-Y"]);
    expect(locksSpy).toHaveBeenCalled();

    const raw = window.localStorage.getItem(cartStorageKey(accountId));
    expect(raw).not.toBeNull();
    expect(JSON.parse(raw!)).toEqual({
      v: 1,
      accountId,
      lines: [],
      settled: ["DH-X", "DH-Y"],
      checkoutSessions: [],
    });
    expect(Object.keys(window.localStorage)).toEqual([cartStorageKey(accountId)]);
  });

  it("sourceAndAccount (AC-5 · ĐT 71, 72): Mua ngay giữ nguyên giỏ, đổi tài khoản và đơn chưa trả không trừ giỏ", async () => {
    const accountA = "acc-a";
    const accountB = "acc-b";

    await addToCart(accountA, "EXAM-C", () => "gen-c");
    await updateCartQuantity(accountA, "EXAM-C", 2);
    await recordCheckoutSession({
      orderCode: "DH-BUY-NOW",
      accountId: accountA,
      source: "BUY_NOW",
      lines: [{ code: "EXAM-C", generation: "", quantity: 1 }],
    });

    const buyNowRes = await settleCheckout(accountA, "DH-BUY-NOW", "FULFILLED");
    expect(buyNowRes).toEqual({ status: "not_cart" });
    expect(readCart(accountA).lines).toEqual([
      { code: "EXAM-C", quantity: 2, generation: "gen-c" },
    ]);

    await recordCheckoutSession({
      orderCode: "DH-FROM-A",
      accountId: accountA,
      source: "CART",
      lines: [{ code: "EXAM-C", generation: "gen-c", quantity: 2 }],
    });
    await addToCart(accountB, "EXAM-C", () => "gen-c");
    await updateCartQuantity(accountB, "EXAM-C", 2);

    const wrongAccountRes = await settleCheckout(accountB, "DH-FROM-A", "FULFILLED");
    expect(wrongAccountRes).toEqual({ status: "no_session" });
    expect(readCart(accountB).lines).toEqual([
      { code: "EXAM-C", quantity: 2, generation: "gen-c" },
    ]);

    expect(await settleCheckout(accountA, "DH-FROM-A", "PENDING_PAYMENT")).toEqual({
      status: "not_paid",
    });
    expect(await settleCheckout(accountA, "DH-FROM-A", "CANCELLED")).toEqual({
      status: "not_paid",
    });
    expect(readCart(accountA).lines).toEqual([
      { code: "EXAM-C", quantity: 2, generation: "gen-c" },
    ]);

    window.localStorage.setItem(cartStorageKey(accountA), "{corrupt-json");
    expect(await settleCheckout(accountA, "DH-FROM-A", "FULFILLED")).toEqual({
      status: "no_session",
    });
  });
});
