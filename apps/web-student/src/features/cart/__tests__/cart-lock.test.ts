import { afterEach, describe, expect, it, vi } from "vitest";
import { addToCart, cartLockName, mutateCart } from "../cart-lock";
import { addLineToCart, readCart } from "../cart-store";

const originalLocks = Object.getOwnPropertyDescriptor(navigator, "locks");

function setNavigatorLocks(value: LockManager | undefined) {
  Object.defineProperty(navigator, "locks", {
    configurable: true,
    value,
  });
}

afterEach(() => {
  window.localStorage.clear();
  if (originalLocks) {
    Object.defineProperty(navigator, "locks", originalLocks);
  } else {
    delete (navigator as { locks?: unknown }).locks;
  }
});

describe("cart-lock (AC-6)", () => {
  it("chạy mọi sửa giỏ trong navigator.locks.request('thi360-cart:<accountId>') và đọc lại bên trong khoá", async () => {
    const requestedNames: string[] = [];
    let releaseFirst!: () => void;
    const firstLockGate = new Promise<void>((resolve) => {
      releaseFirst = resolve;
    });

    let queue = Promise.resolve();
    const fakeLocks = {
      request: vi.fn((name: string, callback: () => Promise<unknown>) => {
        requestedNames.push(name);
        const run = queue.then(() => callback());
        queue = run.then(
          () => undefined,
          () => undefined,
        );
        return run;
      }),
    } as unknown as LockManager;
    setNavigatorLocks(fakeLocks);

    const firstDone = fakeLocks.request(cartLockName("u-1"), async () => {
      await firstLockGate;
      await new Promise<void>((resolve) => setTimeout(resolve, 0));
      const base = readCart("u-1");
      const next = addLineToCart(base, "EXAM-A").state;
      window.localStorage.setItem("thi360:cart:u-1", JSON.stringify(next));
    });

    // Bắt đầu gọi mutateCart khi khoá đang bị giữ: nó phải chờ và đọc lại bản đã có EXAM-A.
    const secondDone = mutateCart("u-1", (current) => addLineToCart(current, "EXAM-B"));

    releaseFirst();
    await Promise.all([firstDone, secondDone]);

    expect(requestedNames).toEqual(["thi360-cart:u-1", "thi360-cart:u-1"]);
    const finalCart = readCart("u-1");
    expect(finalCart.lines.map((l) => l.code)).toEqual(["EXAM-A", "EXAM-B"]);
  });

  it("không có Web Locks vẫn sửa giỏ bình thường", async () => {
    setNavigatorLocks(undefined);

    const first = await addToCart("u-nolock", "EXAM-1");
    expect(first.result).toEqual({ kind: "added", code: "EXAM-1", quantity: 1 });

    const second = await addToCart("u-nolock", "EXAM-1");
    expect(second.result).toEqual({ kind: "incremented", code: "EXAM-1", quantity: 2 });

    expect(readCart("u-nolock").lines).toHaveLength(1);
    expect(readCart("u-nolock").lines[0]!.quantity).toBe(2);
  });
});
