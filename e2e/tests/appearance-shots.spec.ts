import { mkdirSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { expect, type Page, test } from "@playwright/test";

/**
 * UNI-2966 · D-62: chỉ chụp màn Tùy chỉnh giao diện để Reviewer so với tệp thiết kế cùng kích thước; không so ảnh chuẩn.
 * Ảnh ghi vào `e2e/shots/appearance-<viewport>-<ngôn ngữ>-<chế độ>-<tab>.png`.
 */
const WEB_URL = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");
const ADMIN_URL = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");
const DEV_PASSWORD = process.env.THI360_DEV_PASSWORD ?? "Thi360@dev";
const SHOTS_DIR = resolve(dirname(fileURLToPath(import.meta.url)), "../shots");

const VIEWPORTS = [
  { name: "1440x900", width: 1440, height: 900 },
  { name: "390x844", width: 390, height: 844 },
] as const;
const LANGS = ["vi", "en"] as const;
const MODES = ["light", "dark"] as const;
const MODE_LABEL = { vi: { light: "Sáng", dark: "Tối" }, en: { light: "Light", dark: "Dark" } } as const;

async function login(page: Page) {
  await page.goto(`${WEB_URL}/login`);
  await page.getByLabel(/Tên đăng nhập hoặc email/).fill("sys.admin");
  await page.getByLabel(/Mật khẩu/).fill(DEV_PASSWORD);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await expect(page).toHaveURL(new RegExp(`^${ADMIN_URL}/?$`));
}

test.describe("Tùy chỉnh giao diện · ảnh so thiết kế", () => {
  test.setTimeout(180_000);

  for (const viewport of VIEWPORTS) {
    test(`chụp /appearance ở ${viewport.name}, vi/en × Sáng/Tối, tab mặc định và Tất cả (18)`, async ({ browser }) => {
      mkdirSync(SHOTS_DIR, { recursive: true });
      const context = await browser.newContext({
        viewport: { width: viewport.width, height: viewport.height },
        deviceScaleFactor: 1,
      });
      const page = await context.newPage();
      try {
        await login(page);
        for (const lang of LANGS) {
          for (const mode of MODES) {
            await context.addCookies([
              { name: "thi360_locale", value: lang, url: ADMIN_URL },
              { name: "thi360_theme", value: mode, url: ADMIN_URL },
            ]);
            await page.goto(`${ADMIN_URL}/appearance`);
            await expect(page.locator("main h1")).toBeVisible();
            await expect(page.locator("html")).toHaveAttribute("data-theme", mode);
            // Bản nháp cùng chế độ với vỏ trang để vùng xem trước khớp trạng thái của tệp thiết kế.
            await page.getByRole("radio", { name: MODE_LABEL[lang][mode], exact: true }).check();
            await page.waitForLoadState("networkidle");

            const tabs = page.getByRole("tab");
            await tabs.first().click();
            await page.screenshot({ path: `${SHOTS_DIR}/appearance-${viewport.name}-${lang}-${mode}-balanced.png`, fullPage: true });

            await page.getByRole("tab", { name: /\(18\)/ }).click();
            await page.screenshot({ path: `${SHOTS_DIR}/appearance-${viewport.name}-${lang}-${mode}-all.png`, fullPage: true });
          }
        }
      } finally {
        await context.close();
      }
    });
  }
});
