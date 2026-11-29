import { beforeEach, describe, expect, it } from "vitest";
import {
  carryAutoRetryChain,
  clearCarriedAutoRetryChain,
  NEW_AUTO_RETRY_CHAIN,
  nextAutoRetry,
  readCarriedAutoRetryChain,
} from "./auto-retry";

const noJitter = () => 0.5;

describe("nextAutoRetry", () => {
  it("GENERATION_BUSY: chờ 2, 4, 8 giây rồi bỏ cuộc sau lần thứ 3 (AC-13, AC-15)", () => {
    const first = nextAutoRetry(NEW_AUTO_RETRY_CHAIN, "GENERATION_BUSY", noJitter);
    expect(first).toEqual({ kind: "retry", delayMs: 2000, chain: { used: 1 } });
    if (first.kind !== "retry") throw new Error("expected retry");

    const second = nextAutoRetry(first.chain, "GENERATION_BUSY", noJitter);
    expect(second).toEqual({ kind: "retry", delayMs: 4000, chain: { used: 2 } });
    if (second.kind !== "retry") throw new Error("expected retry");

    const third = nextAutoRetry(second.chain, "GENERATION_BUSY", noJitter);
    expect(third).toEqual({ kind: "retry", delayMs: 8000, chain: { used: 3 } });
    if (third.kind !== "retry") throw new Error("expected retry");

    expect(nextAutoRetry(third.chain, "GENERATION_BUSY", noJitter)).toEqual({ kind: "give-up" });
  });

  it("lệch ngẫu nhiên tối đa 20% quanh mỗi mức chờ (AC-13)", () => {
    const cases = [
      { chain: { used: 0 as const }, base: 2000 },
      { chain: { used: 1 as const }, base: 4000 },
      { chain: { used: 2 as const }, base: 8000 },
    ];
    for (const { chain, base } of cases) {
      expect(nextAutoRetry(chain, "GENERATION_BUSY", () => 0)).toMatchObject({ delayMs: base * 0.8 });
      const high = nextAutoRetry(chain, "GENERATION_BUSY", () => 0.999_999);
      if (high.kind !== "retry") throw new Error("expected retry");
      expect(high.delayMs).toBeLessThanOrEqual(base * 1.2);
      expect(high.delayMs).toBeGreaterThan(base * 1.19);
    }
  });

  it.each([
    "GENERATION_TIMEOUT",
    "GENERATION_FAILED",
    "STALE_STARTING",
    "AUDIO_ASSET_MISSING",
    "AUDIO_ASSET_INVALID",
    null,
    undefined,
  ] as const)("lý do %s không tự thử lại, kể cả giữa chuỗi (AC-16)", (reason) => {
    expect(nextAutoRetry(NEW_AUTO_RETRY_CHAIN, reason, noJitter)).toEqual({ kind: "not-eligible" });
    expect(nextAutoRetry({ used: 2 }, reason, noJitter)).toEqual({ kind: "not-eligible" });
  });
});

describe("chuỗi mang qua lần tải lại trang", () => {
  beforeEach(() => {
    window.sessionStorage.clear();
    window.localStorage.clear();
  });

  it("ghi theo người dùng và mã lượt mới, chỉ trong sessionStorage, xóa được", () => {
    carryAutoRetryChain("user-1", "att-2", { used: 2 });

    expect(readCarriedAutoRetryChain("user-1", "att-2")).toEqual({ used: 2 });
    expect(readCarriedAutoRetryChain("user-2", "att-2")).toBeNull();
    expect(readCarriedAutoRetryChain("user-1", "att-1")).toBeNull();
    expect(window.localStorage.length).toBe(0);

    clearCarriedAutoRetryChain("user-1", "att-2");
    expect(readCarriedAutoRetryChain("user-1", "att-2")).toBeNull();
  });

  it.each(['{"used":4}', '{"used":-1}', '{"used":"1"}', "{}", "not-json", "null"])(
    "bỏ qua giá trị hỏng %s",
    (raw) => {
      window.sessionStorage.setItem("thi360:attempt-retry-chain:user-1:att-2", raw);
      expect(readCarriedAutoRetryChain("user-1", "att-2")).toBeNull();
    },
  );
});
