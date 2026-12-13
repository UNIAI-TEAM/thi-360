import { afterEach, describe, expect, it } from "vitest";
import { clearAllAttemptDrafts } from "@/features/attempt-draft";
import {
  addLineToCart,
  CART_MAX_LINES,
  CART_MAX_QUANTITY,
  CART_MIN_QUANTITY,
  cartStorageKey,
  emptyCart,
  readCart,
  removeLineFromCart,
  setLineQuantityInCart,
  writeCart,
} from "../cart-store";

afterEach(() => {
  window.localStorage.clear();
  window.sessionStorage.clear();
});

describe("cart-store", () => {
  it("perAccount: giỏ tách biệt theo tài khoản và không bị xoá khi dọn bản nháp lúc đăng xuất (AC-3, ĐT 3)", async () => {
    let cartA = emptyCart("acc-A");
    cartA = addLineToCart(cartA, "EXAM-A").state;
    cartA = addLineToCart(cartA, "EXAM-B").state;
    writeCart(cartA);

    await clearAllAttemptDrafts();

    const cartB = readCart("acc-B");
    expect(cartB.lines).toEqual([]);
    expect(cartB.accountId).toBe("acc-B");

    const reloadedA = readCart("acc-A");
    expect(reloadedA.lines.map((l) => [l.code, l.quantity])).toEqual([
      ["EXAM-A", 1],
      ["EXAM-B", 1],
    ]);
  });

  it("corrupt: dữ liệu hỏng hoặc sai định dạng trả về giỏ trống, ghi đè kho lưu trữ và không ném lỗi (AC-4, ĐT 6)", () => {
    const key = cartStorageKey("acc-corrupt");
    const badPayloads = [
      "{not-json",
      JSON.stringify({ v: 2, accountId: "acc-corrupt", lines: [], settled: [] }),
      JSON.stringify({ v: 1, accountId: "other-acc", lines: [], settled: [] }),
      JSON.stringify({
        v: 1,
        accountId: "acc-corrupt",
        lines: [{ code: "A", quantity: 11, generation: "g1" }],
        settled: [],
      }),
      JSON.stringify({
        v: 1,
        accountId: "acc-corrupt",
        lines: [{ code: "A", quantity: 0, generation: "g1" }],
        settled: [],
      }),
      JSON.stringify({
        v: 1,
        accountId: "acc-corrupt",
        lines: [
          { code: "A", quantity: 1, generation: "g1" },
          { code: "a", quantity: 2, generation: "g2" },
        ],
        settled: [],
      }),
    ];

    for (const raw of badPayloads) {
      window.localStorage.setItem(key, raw);
      const state = readCart("acc-corrupt");
      expect(state).toEqual(emptyCart("acc-corrupt"));
      expect(JSON.parse(window.localStorage.getItem(key)!)).toEqual(emptyCart("acc-corrupt"));
    }
  });

  it("generation: sinh khi tạo, giữ nguyên khi đổi số lượng, đổi khi xoá rồi thêm lại, giữ thứ tự thêm (AC-5)", () => {
    let seq = 0;
    const nextGen = () => `gen-${++seq}`;

    let state = emptyCart("acc-gen");
    state = addLineToCart(state, "FIRST", nextGen).state;
    state = addLineToCart(state, "SECOND", nextGen).state;

    expect(state.lines.map((l) => [l.code, l.generation])).toEqual([
      ["FIRST", "gen-1"],
      ["SECOND", "gen-2"],
    ]);

    state = addLineToCart(state, "FIRST", nextGen).state;
    expect(state.lines[0]).toEqual({ code: "FIRST", quantity: 2, generation: "gen-1" });

    state = setLineQuantityInCart(state, "FIRST", 5);
    expect(state.lines[0]).toEqual({ code: "FIRST", quantity: 5, generation: "gen-1" });

    state = removeLineFromCart(state, "FIRST");
    expect(state.lines.map((l) => l.code)).toEqual(["SECOND"]);

    state = addLineToCart(state, "FIRST", nextGen).state;
    expect(state.lines.map((l) => [l.code, l.quantity, l.generation])).toEqual([
      ["SECOND", 1, "gen-2"],
      ["FIRST", 1, "gen-3"],
    ]);
  });

  it("giới hạn số lượng 1–10 và tối đa 20 dòng sản phẩm (AC-2, ĐT 2, 4, 5)", () => {
    let state = emptyCart("acc-limit");

    for (let i = 1; i <= CART_MAX_QUANTITY; i += 1) {
      const out = addLineToCart(state, "EXAM-1");
      state = out.state;
      expect(out.result.kind).toBe(i === 1 ? "added" : "incremented");
      expect(state.lines[0]!.quantity).toBe(i);
    }

    const overflowQty = addLineToCart(state, "EXAM-1");
    expect(overflowQty.result).toEqual({
      kind: "maxQuantity",
      code: "EXAM-1",
      quantity: CART_MAX_QUANTITY,
    });
    expect(overflowQty.state).toBe(state);
    expect(overflowQty.state.lines[0]!.quantity).toBe(CART_MAX_QUANTITY);

    expect(setLineQuantityInCart(state, "EXAM-1", 0).lines[0]!.quantity).toBe(CART_MIN_QUANTITY);
    expect(setLineQuantityInCart(state, "EXAM-1", 99).lines[0]!.quantity).toBe(CART_MAX_QUANTITY);

    for (let i = 2; i <= CART_MAX_LINES; i += 1) {
      const out = addLineToCart(state, `EXAM-${i}`);
      state = out.state;
      expect(out.result.kind).toBe("added");
    }
    expect(state.lines).toHaveLength(CART_MAX_LINES);

    const overflowLine = addLineToCart(state, "EXAM-21");
    expect(overflowLine.result).toEqual({ kind: "maxLines" });
    expect(overflowLine.state).toBe(state);
    expect(overflowLine.state.lines).toHaveLength(CART_MAX_LINES);
  });

  it("checkoutSessions: đọc được dữ liệu cũ thiếu trường với mặc định rỗng và giữ nguyên phiên qua các thao tác sửa giỏ", () => {
    const key = cartStorageKey("acc-legacy");
    window.localStorage.setItem(
      key,
      JSON.stringify({
        v: 1,
        accountId: "acc-legacy",
        lines: [{ code: "EXAM-1", quantity: 2, generation: "gen-1" }],
        settled: ["DH-OLD"],
      }),
    );

    const legacy = readCart("acc-legacy");
    expect(legacy).toEqual({
      v: 1,
      accountId: "acc-legacy",
      lines: [{ code: "EXAM-1", quantity: 2, generation: "gen-1" }],
      settled: ["DH-OLD"],
      checkoutSessions: [],
    });

    const withSession = {
      ...legacy,
      checkoutSessions: [
        {
          orderCode: "DH-NEW",
          accountId: "acc-legacy",
          source: "CART" as const,
          lines: [{ code: "EXAM-1", generation: "gen-1", quantity: 2 }],
        },
      ],
    };
    writeCart(withSession);

    const afterAdd = addLineToCart(readCart("acc-legacy"), "EXAM-2", () => "gen-2").state;
    const afterQty = setLineQuantityInCart(afterAdd, "EXAM-1", 4);
    const afterRemove = removeLineFromCart(afterQty, "EXAM-2");
    expect(afterRemove.checkoutSessions).toEqual(withSession.checkoutSessions);

    window.localStorage.setItem(
      key,
      JSON.stringify({
        v: 1,
        accountId: "acc-legacy",
        lines: [],
        settled: [],
        checkoutSessions: "corrupt",
      }),
    );
    expect(readCart("acc-legacy")).toEqual(emptyCart("acc-legacy"));
  });

  it("UNI-3291: thêm với số lượng > 1, cộng dồn giữ mã thế hệ và kẹp tối đa 10/dòng", () => {
    let state = emptyCart("acc-qty");
    const first = addLineToCart(state, "EXAM-Q", { quantity: 3, generateId: () => "gen-q" });
    state = first.state;
    expect(first.result).toEqual({ kind: "added", code: "EXAM-Q", quantity: 3 });
    expect(state.lines[0]).toEqual({ code: "EXAM-Q", quantity: 3, generation: "gen-q" });

    const second = addLineToCart(state, "EXAM-Q", { quantity: 4, generateId: () => "gen-other" });
    state = second.state;
    expect(second.result).toEqual({ kind: "incremented", code: "EXAM-Q", quantity: 7 });
    expect(state.lines[0]).toEqual({ code: "EXAM-Q", quantity: 7, generation: "gen-q" });

    const capped = addLineToCart(state, "EXAM-Q", { quantity: 5 });
    state = capped.state;
    expect(capped.result).toEqual({ kind: "incremented", code: "EXAM-Q", quantity: 10, capped: true });
    expect(state.lines[0]).toEqual({ code: "EXAM-Q", quantity: 10, generation: "gen-q" });

    const alreadyMax = addLineToCart(state, "EXAM-Q", { quantity: 2 });
    expect(alreadyMax.result).toEqual({ kind: "maxQuantity", code: "EXAM-Q", quantity: 10 });
    expect(alreadyMax.state).toBe(state);
  });
});
