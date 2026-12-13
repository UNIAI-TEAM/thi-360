import { expect, request as playwrightRequest, type Page, test } from "@playwright/test";
import { loginAdmin } from "./helpers/editor-qa";
import { waitForPublishedExamSet } from "./helpers/published-exam-set";

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const WEB_URL = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");
const DEV_PASSWORD = process.env.THI360_DEV_PASSWORD ?? "Thi360@dev";

interface CatalogItem {
  code: string;
  name: string;
  format: string;
}

interface StoredCart {
  v: number;
  accountId: string;
  lines: Array<{ code: string; quantity: number; generation: string }>;
  settled: string[];
}

async function readOnSaleExams(): Promise<CatalogItem[]> {
  const api = await playwrightRequest.newContext();
  try {
    const response = await api.get(`${API_URL}/api/v1/public/storefront/products?size=48`);
    expect(response.status()).toBe(200);
    const body = (await response.json()) as { items: CatalogItem[] };
    return body.items.filter((item) => item.format !== "BUNDLE");
  } finally {
    await api.dispose();
  }
}

async function signInStudent(page: Page, username: string): Promise<string> {
  await page.goto(`${WEB_URL}/login`);
  await page.getByLabel(/Tên đăng nhập hoặc email/).fill(username);
  await page.getByLabel(/Mật khẩu/).fill(DEV_PASSWORD);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await page.waitForURL(`${WEB_URL}/home`);

  const meRes = await page.request.get(`${WEB_URL}/api/v1/me`);
  expect(meRes.status()).toBe(200);
  const me = (await meRes.json()) as { id: string };
  return me.id;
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

test.describe("T10 · Giỏ hàng trên trình duyệt, Web Locks và đồng bộ đa tab", () => {
  test("AC-1, AC-2: bấm Thêm vào giỏ cập nhật localStorage, biểu tượng giỏ, toast Xem giỏ và mở /cart", async ({
    browser,
  }) => {
    const exams = await readOnSaleExams();
    expect(exams.length).toBeGreaterThanOrEqual(2);
    const examA = exams[0]!;
    const examB = exams[1]!;

    const context = await browser.newContext();
    try {
      const page = await context.newPage();
      const accountId = await signInStudent(page, "student01");
      const storageKey = `thi360:cart:${accountId}`;
      await page.evaluate((key) => window.localStorage.removeItem(key), storageKey);

      await page.goto(`${WEB_URL}/exams/${encodeURIComponent(examA.code)}`);
      const addButton = page.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      await expect(addButton).toBeVisible();

      await addButton.click();
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" })).toBeVisible();
      await expect(page.getByRole("link", { name: "Xem giỏ" })).toHaveAttribute("href", "/cart");

      const afterFirst = await page.evaluate((key) => {
        const raw = window.localStorage.getItem(key);
        return raw ? (JSON.parse(raw) as StoredCart) : null;
      }, storageKey);
      expect(afterFirst?.lines).toHaveLength(1);
      expect(afterFirst?.lines[0]?.code).toBe(examA.code);
      expect(afterFirst?.lines[0]?.quantity).toBe(1);
      const firstGeneration = afterFirst?.lines[0]?.generation;
      expect(firstGeneration).toBeTruthy();

      // Thêm lại cùng sản phẩm: tăng số lượng thành 2, giữ nguyên thế hệ và số dòng trên biểu tượng vẫn là 1.
      await addButton.click();
      await expect
        .poll(async () =>
          page.evaluate((key) => {
            const raw = window.localStorage.getItem(key);
            return raw ? (JSON.parse(raw) as StoredCart).lines[0]?.quantity ?? 0 : 0;
          }, storageKey),
        )
        .toBe(2);
      const afterSecond = await page.evaluate((key) => {
        const raw = window.localStorage.getItem(key);
        return raw ? (JSON.parse(raw) as StoredCart) : null;
      }, storageKey);
      expect(afterSecond?.lines[0]?.generation).toBe(firstGeneration);
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" })).toBeVisible();

      // Thêm sản phẩm thứ hai -> biểu tượng giỏ hiện 2; bấm Xem giỏ tới /cart.
      await page.goto(`${WEB_URL}/exams/${encodeURIComponent(examB.code)}`);
      const addSecond = page.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      await expect(addSecond).toBeVisible();
      await addSecond.click();
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (2 sản phẩm)" })).toBeVisible();

      await page.getByRole("link", { name: "Xem giỏ" }).click();
      await expect(page).toHaveURL(`${WEB_URL}/cart`);
      await expect(page.getByRole("heading", { level: 1, name: "Giỏ hàng" })).toBeVisible();
      await expect(page.getByText("2 sản phẩm · 3 đơn vị")).toBeVisible();
    } finally {
      await context.close();
    }
  });

  test("AC-6: hai tab cùng ngữ cảnh thêm hàng xen kẽ qua Web Locks không mất cập nhật và đồng bộ qua sự kiện storage", async ({
    browser,
  }) => {
    const exams = await readOnSaleExams();
    expect(exams.length).toBeGreaterThanOrEqual(3);
    const examA = exams[0]!;
    const examB = exams[1]!;
    const examC = exams[2]!;

    const context = await browser.newContext();
    try {
      const page1 = await context.newPage();
      const accountId = await signInStudent(page1, "student01");
      const storageKey = `thi360:cart:${accountId}`;
      const lockName = `thi360-cart:${accountId}`;
      await page1.evaluate((key) => window.localStorage.removeItem(key), storageKey);

      const page2 = await context.newPage();

      await page1.goto(`${WEB_URL}/exams/${encodeURIComponent(examA.code)}`);
      await page2.goto(`${WEB_URL}/exams/${encodeURIComponent(examB.code)}`);

      const add1 = page1.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      const add2 = page2.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      await expect(add1).toBeVisible();
      await expect(add2).toBeVisible();

      // Giữ khoá Web Locks từ page1 để ép hai thao tác thêm từ hai tab xếp hàng chờ đúng cùng một khoá.
      await page1.evaluate((name) => {
        const win = window as unknown as {
          __cartLockHeld?: boolean;
          __releaseCartLock?: () => void;
        };
        win.__cartLockHeld = false;
        void navigator.locks.request(name, () => {
          win.__cartLockHeld = true;
          return new Promise<void>((resolve) => {
            win.__releaseCartLock = resolve;
          });
        });
      }, lockName);

      await expect
        .poll(async () =>
          page1.evaluate(() => Boolean((window as unknown as { __cartLockHeld?: boolean }).__cartLockHeld)),
        )
        .toBe(true);

      // Bấm thêm ở cả hai tab trong lúc khoá đang giữ -> chưa có ghi sớm vào localStorage.
      await add2.click();
      await add1.click();

      const pendingCount = await page1.evaluate(async (name) => {
        const snapshot = await navigator.locks.query();
        return (snapshot.pending ?? []).filter((entry) => entry.name === name).length;
      }, lockName);
      expect(pendingCount).toBeGreaterThanOrEqual(2);

      const beforeRelease = await page1.evaluate((key) => window.localStorage.getItem(key), storageKey);
      expect(beforeRelease).toBeNull();

      // Nhả khoá: cả hai thao tác chạy tuần tự, đọc lại giỏ bên trong khoá, không ghi đè mất nhau.
      await page1.evaluate(() => {
        (window as unknown as { __releaseCartLock?: () => void }).__releaseCartLock?.();
      });

      await expect
        .poll(async () =>
          page1.evaluate((key) => {
            const raw = window.localStorage.getItem(key);
            if (!raw) return [];
            return (JSON.parse(raw) as StoredCart).lines.map((line) => line.code).sort();
          }, storageKey),
        )
        .toEqual([examA.code, examB.code].sort());

      // Cả hai tab đều nhận số dòng mới = 2 qua sự kiện storage.
      await expect(page1.getByRole("banner").getByRole("link", { name: "Giỏ hàng (2 sản phẩm)" })).toBeVisible();
      await expect(page2.getByRole("banner").getByRole("link", { name: "Giỏ hàng (2 sản phẩm)" })).toBeVisible();

      // Tab 2 thêm tiếp sản phẩm thứ 3 -> Tab 1 tự cập nhật thành 3 qua sự kiện storage mà không tải lại.
      await page2.goto(`${WEB_URL}/exams/${encodeURIComponent(examC.code)}`);
      const add3 = page2.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      await expect(add3).toBeVisible();
      await add3.click();

      await expect(page2.getByRole("banner").getByRole("link", { name: "Giỏ hàng (3 sản phẩm)" })).toBeVisible();
      await expect(page1.getByRole("banner").getByRole("link", { name: "Giỏ hàng (3 sản phẩm)" })).toBeVisible();
    } finally {
      await context.close();
    }
  });

  test("UNI-3291 (AC-6a, AC-6b, AC-6c): thêm vào giỏ từ thẻ danh mục, từ trang Xác nhận mua theo số lượng, và luồng khách đăng nhập rồi tự thêm một lần", async ({
    browser,
  }) => {
    const exams = await readOnSaleExams();
    expect(exams.length).toBeGreaterThanOrEqual(2);
    const examA = exams[0]!;
    const examB = exams[1]!;

    const context = await browser.newContext();
    try {
      const page = await context.newPage();

      // 1) Khách: thanh đầu trang hiện biểu tượng giỏ trỏ tới /login?callbackUrl=%2Fcart; thẻ có nút Thêm vào giỏ.
      await page.goto(`${WEB_URL}/exams`);
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng" })).toHaveAttribute(
        "href",
        "/login?callbackUrl=%2Fcart",
      );

      const cardA = page.locator("article", { hasText: examA.name }).first();
      await expect(cardA).toBeVisible();
      await cardA.getByRole("button", { name: "Thêm vào giỏ" }).click();

      // Sang trang đăng nhập mang callbackUrl về /exams kèm addToCart.
      await page.waitForURL((url) => url.pathname === "/login");
      await page.getByLabel(/Tên đăng nhập hoặc email/).fill("student01");
      await page.getByLabel(/Mật khẩu/).fill(DEV_PASSWORD);
      await page.getByRole("button", { name: "Đăng nhập" }).click();

      // Quay lại /exams, tự thêm đúng 1 lần, hiện toast + Xem giỏ và gỡ tham số URL.
      await page.waitForURL((url) => url.pathname === "/exams" && !url.searchParams.has("addToCart"));
      const meRes = await page.request.get(`${WEB_URL}/api/v1/me`);
      expect(meRes.status()).toBe(200);
      const me = (await meRes.json()) as { id: string };
      const storageKey = `thi360:cart:${me.id}`;

      await expect(page.getByRole("link", { name: "Xem giỏ" })).toBeVisible();
      await expect
        .poll(async () =>
          page.evaluate(
            ([key, code]) => {
              const raw = window.localStorage.getItem(key!);
              if (!raw) return 0;
              const parsed = JSON.parse(raw) as StoredCart;
              return parsed.lines.find((l) => l.code === code)?.quantity ?? 0;
            },
            [storageKey, examA.code],
          ),
        )
        .toBeGreaterThanOrEqual(1);

      const qtyBeforeReload = await page.evaluate(
        ([key, code]) => {
          const raw = window.localStorage.getItem(key!);
          if (!raw) return 0;
          return (JSON.parse(raw) as StoredCart).lines.find((l) => l.code === code)?.quantity ?? 0;
        },
        [storageKey, examA.code],
      );

      // Tải lại trang: không thêm lần hai.
      await page.reload();
      await page.waitForLoadState("networkidle");
      const qtyAfterReload = await page.evaluate(
        ([key, code]) => {
          const raw = window.localStorage.getItem(key!);
          if (!raw) return 0;
          return (JSON.parse(raw) as StoredCart).lines.find((l) => l.code === code)?.quantity ?? 0;
        },
        [storageKey, examA.code],
      );
      expect(qtyAfterReload).toBe(qtyBeforeReload);

      // 2) Học viên đã đăng nhập: bấm icon giỏ ngay trên thẻ sản phẩm ở /exams.
      await page.evaluate((key) => window.localStorage.removeItem(key), storageKey);
      await page.reload();
      const cardB = page.locator("article", { hasText: examB.name }).first();
      await expect(cardB).toBeVisible();
      await cardB.getByRole("button", { name: "Thêm vào giỏ" }).click();
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" })).toBeVisible();

      // 3) Trang Xác nhận mua (mua ngay): chọn số lượng 3 rồi bấm "Chọn thêm bài thi khác" -> cộng dồn vào giỏ, về /exams kèm toast "Xem giỏ".
      await page.goto(`${WEB_URL}/checkout/${encodeURIComponent(examB.code)}`);
      const incBtn = page.getByRole("button", { name: new RegExp(`Tăng số lượng`) });
      await expect(incBtn).toBeVisible();
      await incBtn.click();
      await incBtn.click();
      await page.getByRole("button", { name: "Chọn thêm bài thi khác" }).click();
      await expect(page).toHaveURL(`${WEB_URL}/exams`);
      await expect(page.getByRole("link", { name: "Xem giỏ" })).toHaveAttribute("href", "/cart");
      await page.getByRole("link", { name: "Xem giỏ" }).click();
      await expect(page).toHaveURL(`${WEB_URL}/cart`);
      await expect(page.getByText("1 sản phẩm · 4 đơn vị")).toBeVisible();
    } finally {
      await context.close();
    }
  });
});
