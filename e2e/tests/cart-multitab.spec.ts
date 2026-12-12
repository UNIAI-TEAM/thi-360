import { expect, test, type BrowserContext, type Page } from "@playwright/test";
import { loginAdmin } from "./helpers/editor-qa";
import { createVerifiedAccount, WEB_URL } from "./helpers/mail";
import { allExams, publishedExamSet, waitForPublishedExamSet } from "./helpers/published-exam-set";

interface StoredCart {
  v: number;
  accountId: string;
  lines: Array<{ code: string; quantity: number; generation: string }>;
  settled: string[];
}

interface StoredCheckoutSessions {
  v: number;
  accountId: string;
  sessions: Array<{
    orderCode: string;
    accountId: string;
    source: "CART" | "BUY_NOW";
    lines: Array<{ code: string; generation: string; quantity: number }>;
  }>;
}

async function readCartStorage(page: Page, accountId: string): Promise<StoredCart | null> {
  return page.evaluate((key) => {
    const raw = window.localStorage.getItem(key);
    return raw ? (JSON.parse(raw) as StoredCart) : null;
  }, `thi360:cart:${accountId}`);
}

async function holdCartLock(page: Page, accountId: string): Promise<void> {
  const lockName = `thi360-cart:${accountId}`;
  await page.evaluate((name) => {
    const win = window as unknown as {
      __t11LockHeld?: boolean;
      __t11ReleaseLock?: () => void;
    };
    win.__t11LockHeld = false;
    void navigator.locks.request(name, () => {
      win.__t11LockHeld = true;
      return new Promise<void>((resolve) => {
        win.__t11ReleaseLock = resolve;
      });
    });
  }, lockName);

  await expect
    .poll(async () =>
      page.evaluate(() => Boolean((window as unknown as { __t11LockHeld?: boolean }).__t11LockHeld)),
    )
    .toBe(true);
}

async function releaseCartLock(page: Page): Promise<void> {
  await page.evaluate(() => {
    (window as unknown as { __t11ReleaseLock?: () => void }).__t11ReleaseLock?.();
  });
}

async function waitForPendingLocks(page: Page, accountId: string, minPending: number): Promise<void> {
  const lockName = `thi360-cart:${accountId}`;
  await expect
    .poll(async () =>
      page.evaluate(async (name) => {
        const snap = await navigator.locks.query();
        return (snap.pending ?? []).filter((entry) => entry.name === name).length;
      }, lockName),
    )
    .toBeGreaterThanOrEqual(minPending);
}

async function createFulfilledOrderViaUi(
  context: BrowserContext,
  productCode: string,
): Promise<string> {
  const page = await context.newPage();
  try {
    await page.goto(`${WEB_URL}/checkout/${encodeURIComponent(productCode)}`);
    await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
    await page.waitForURL(/\/mock-vnpay/);
    await page.locator('a[data-mock-action="success"]').click();
    await page.waitForURL(/\/checkout\/result/);
    await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
    const detailHref = await page.getByRole("link", { name: "Xem chi tiết đơn" }).getAttribute("href");
    const orderCode = decodeURIComponent((detailHref ?? "").split("/").pop() ?? "");
    expect(orderCode).toMatch(/^DH/i);
    return orderCode;
  } finally {
    await page.close();
  }
}

async function seedCartAndSessions(
  page: Page,
  accountId: string,
  cart: StoredCart,
  sessions: StoredCheckoutSessions["sessions"],
): Promise<void> {
  await page.evaluate(
    ({ accId, cartData, sessionList }) => {
      window.localStorage.setItem(`thi360:cart:${accId}`, JSON.stringify(cartData));
      window.localStorage.setItem(
        `thi360:checkout-sessions:${accId}`,
        JSON.stringify({ v: 1, accountId: accId, sessions: sessionList }),
      );
    },
    { accId: accountId, cartData: cart, sessionList: sessions },
  );
}

test.beforeAll(async ({ browser }) => {
  test.setTimeout(300_000);
  const context = await browser.newContext();
  try {
    await loginAdmin(context, "vi");
    await waitForPublishedExamSet(context.request, { timeoutMs: 240_000 });
  } finally {
    await context.close();
  }
});

test.describe("T11 AC-10 · Dọn giỏ đa tab thật qua Web Locks và storage (ĐT 75, 76, 77)", () => {
  test.setTimeout(180_000);

  test("ĐT 75 & ĐT 76: hai tab cùng mở kết quả chỉ trừ một lần; tab ba thêm hàng rồi tab hai dọn muộn không trừ lần hai", async ({
    browser,
  }) => {
    const discontinued = publishedExamSet().discontinuedExam;
    const examA = allExams().find((exam) => exam.code !== discontinued) ?? allExams()[0]!;
    const { cookies } = await createVerifiedAccount("mt.7576");

    const context = await browser.newContext();
    try {
      await context.addCookies(cookies);
      const meRes = await context.request.get(`${WEB_URL}/api/v1/me`);
      expect(meRes.status()).toBe(200);
      const { id: accountId } = (await meRes.json()) as { id: string };

      const orderX = await createFulfilledOrderViaUi(context, examA.productCode);

      const tab3 = await context.newPage();
      await tab3.goto(`${WEB_URL}/cart`);
      await seedCartAndSessions(
        tab3,
        accountId,
        {
          v: 1,
          accountId,
          lines: [{ code: examA.productCode, quantity: 3, generation: "gen-a-75" }],
          settled: [],
        },
        [
          {
            orderCode: orderX,
            accountId,
            source: "CART",
            lines: [{ code: examA.productCode, generation: "gen-a-75", quantity: 1 }],
          },
        ],
      );
      await tab3.reload();
      await expect(tab3.getByText("1 sản phẩm · 3 đơn vị")).toBeVisible();

      await holdCartLock(tab3, accountId);

      const tab1 = await context.newPage();
      const tab2 = await context.newPage();
      await Promise.all([
        tab1.goto(`${WEB_URL}/checkout/result?order=${encodeURIComponent(orderX)}`),
        tab2.goto(`${WEB_URL}/checkout/result?order=${encodeURIComponent(orderX)}`),
      ]);
      await expect(tab1.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
      await expect(tab2.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();

      await waitForPendingLocks(tab3, accountId, 2);
      await releaseCartLock(tab3);

      await expect
        .poll(async () => readCartStorage(tab3, accountId))
        .toEqual({
          v: 1,
          accountId,
          lines: [{ code: examA.productCode, quantity: 2, generation: "gen-a-75" }],
          settled: [orderX],
        });
      await expect(tab3.getByText("1 sản phẩm · 2 đơn vị")).toBeVisible();

      await tab3.getByRole("button", { name: new RegExp(`Tăng số lượng`) }).click();
      await expect(tab3.getByText("1 sản phẩm · 3 đơn vị")).toBeVisible();

      await tab2.reload();
      await expect(tab2.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();

      const afterLateTab2 = await readCartStorage(tab3, accountId);
      expect(afterLateTab2).toEqual({
        v: 1,
        accountId,
        lines: [{ code: examA.productCode, quantity: 3, generation: "gen-a-75" }],
        settled: [orderX],
      });
      await expect(tab3.getByText("1 sản phẩm · 3 đơn vị")).toBeVisible();
    } finally {
      await context.close();
    }
  });

  test("ĐT 77: hai đơn X và Y về kết quả cùng lúc ở hai tab đều được dọn và giữ cả hai dấu settled", async ({
    browser,
  }) => {
    const discontinued = publishedExamSet().discontinuedExam;
    const saleExams = allExams().filter((exam) => exam.code !== discontinued);
    expect(saleExams.length).toBeGreaterThanOrEqual(2);
    const examA = saleExams[0]!;
    const examB = saleExams[1]!;

    const { cookies } = await createVerifiedAccount("mt.77");
    const context = await browser.newContext();
    try {
      await context.addCookies(cookies);
      const meRes = await context.request.get(`${WEB_URL}/api/v1/me`);
      expect(meRes.status()).toBe(200);
      const { id: accountId } = (await meRes.json()) as { id: string };

      const orderX = await createFulfilledOrderViaUi(context, examA.productCode);
      const orderY = await createFulfilledOrderViaUi(context, examB.productCode);

      const tabObserver = await context.newPage();
      await tabObserver.goto(`${WEB_URL}/cart`);
      await seedCartAndSessions(
        tabObserver,
        accountId,
        {
          v: 1,
          accountId,
          lines: [
            { code: examA.productCode, quantity: 1, generation: "gen-a-77" },
            { code: examB.productCode, quantity: 1, generation: "gen-b-77" },
          ],
          settled: [],
        },
        [
          {
            orderCode: orderX,
            accountId,
            source: "CART",
            lines: [{ code: examA.productCode, generation: "gen-a-77", quantity: 1 }],
          },
          {
            orderCode: orderY,
            accountId,
            source: "CART",
            lines: [{ code: examB.productCode, generation: "gen-b-77", quantity: 1 }],
          },
        ],
      );
      await tabObserver.reload();
      await expect(tabObserver.getByText("2 sản phẩm · 2 đơn vị")).toBeVisible();

      await holdCartLock(tabObserver, accountId);

      const tabX = await context.newPage();
      const tabY = await context.newPage();
      await Promise.all([
        tabX.goto(`${WEB_URL}/checkout/result?order=${encodeURIComponent(orderX)}`),
        tabY.goto(`${WEB_URL}/checkout/result?order=${encodeURIComponent(orderY)}`),
      ]);
      await expect(tabX.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
      await expect(tabY.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();

      await waitForPendingLocks(tabObserver, accountId, 2);
      await releaseCartLock(tabObserver);

      await expect
        .poll(async () => {
          const stored = await readCartStorage(tabObserver, accountId);
          return stored
            ? { lines: stored.lines, settled: [...stored.settled].sort() }
            : null;
        })
        .toEqual({
          lines: [],
          settled: [orderX, orderY].sort(),
        });

      await expect(
        tabObserver.getByRole("heading", { level: 2, name: "Giỏ hàng đang trống" }),
      ).toBeVisible();
    } finally {
      await context.close();
    }
  });
});
