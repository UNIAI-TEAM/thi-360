import { expect, test, type Page, type Response } from "@playwright/test";
import { createVerifiedAccount } from "./helpers/mail";

const WEB_URL = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");

/**
 * Dấu hiệu chuỗi ổn định của `@dnd-kit/core` (đều có trong cả bản dev và `core.cjs.production.min.js`):
 * - `DndLiveRegion` / `DndDescribedBy`: tiền tố ID vùng trợ năng của `DndContext`.
 * - `To pick up a draggable item`: văn bản hướng dẫn mặc định gắn trong nhân `Accessibility`.
 */
const DND_KIT_SIGNATURE = /DndLiveRegion|DndDescribedBy|To pick up a draggable item/;

async function collectScripts(page: Page, route: string): Promise<{ url: string; body: string }[]> {
  const pending: Promise<{ url: string; body: string } | null>[] = [];
  const onResponse = (response: Response) => {
    const type = response.headers()["content-type"] ?? "";
    if (!/javascript/.test(type)) return;
    pending.push(
      response
        .text()
        .then((body) => ({ url: response.url(), body }))
        .catch(() => null),
    );
  };
  page.on("response", onResponse);
  await page.goto(`${WEB_URL}${route}`, { waitUntil: "networkidle" });
  page.off("response", onResponse);
  return (await Promise.all(pending)).filter((item): item is { url: string; body: string } => item !== null);
}

for (const route of ["/", "/login"]) {
  test(`JS của ${route} không chứa @dnd-kit/core`, async ({ page }) => {
    const scripts = await collectScripts(page, route);
    expect(scripts.length, "đã tải được JS của trang").toBeGreaterThan(0);
    const offenders = scripts.filter((script) => DND_KIT_SIGNATURE.test(script.body)).map((script) => script.url);
    expect(offenders).toEqual([]);
  });
}

test("JS của /home (sau đăng nhập học viên) không chứa @dnd-kit/core", async ({ browser }) => {
  const context = await browser.newContext();
  try {
    const { cookies } = await createVerifiedAccount("dnd.bundle");
    await context.addCookies(cookies);
    const page = await context.newPage();
    const scripts = await collectScripts(page, "/home");
    expect(new URL(page.url()).pathname).toBe("/home");
    expect(scripts.length, "đã tải được JS của /home").toBeGreaterThan(0);
    const offenders = scripts.filter((script) => DND_KIT_SIGNATURE.test(script.body)).map((script) => script.url);
    expect(offenders).toEqual([]);
  } finally {
    await context.close();
  }
});
