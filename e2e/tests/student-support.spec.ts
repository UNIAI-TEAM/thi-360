import { expect, test } from "@playwright/test";
import { resolve } from "node:path";
import { readFile } from "node:fs/promises";
import { examByCode, publishedExamSet } from "./helpers/published-exam-set";
import { createVerifiedAccount, submitLoginForm, WEB_URL } from "./helpers/mail";

test.setTimeout(180_000);
const sample = (name: string) => resolve(process.cwd(), "../contracts/mobile/evidence", name);

test("@open order submission recovers one receipt in two sessions; other learners cannot recover it or the files", async ({ browser }) => {
  const fixtureCode = process.env.SUPPORT_ORDER_PRODUCT;
  async function learner(who: "A" | "B") {
    if (!fixtureCode) return (await createVerifiedAccount("support-" + who.toLowerCase())).account;
    expect(new URL(WEB_URL).hostname).toBe("localhost");
    const username = process.env["HT_" + who + "_USER"], password = process.env["HT_" + who + "_PASSWORD"];
    if (!username || !password || !/^intake\.[0-9a-f-]+$/.test(username)) throw Error("Missing enrolled learner " + who);
    return {username, password};
  }
  const first = await learner("A"), second = await learner("B");
  expect(first.username).not.toBe(second.username);
  const context = await browser.newContext({ viewport: { width: 320, height: 800 } });
  const secondOwner = await browser.newContext();
  try {
    for (const [session, account] of [[context, first], [secondOwner, second]] as const) {
      const login = await session.newPage();
      await login.goto(WEB_URL + "/login");
      await submitLoginForm(login, account.username, account.password);
      await login.waitForURL(/\/home/);
      await login.close();
      const gate = await session.request.get(WEB_URL + "/api/v1/me/support/intake-state");
      expect(gate.status()).toBe(200);
      expect(await gate.json()).toEqual({ intakeAllowed: true });
    }
    const page = await context.newPage();
    const product = fixtureCode ? {productCode: fixtureCode, listing: {priceVnd: 29000}} : examByCode(publishedExamSet().scoreOnlyExam);
    await page.goto(WEB_URL + "/checkout/" + encodeURIComponent(product.productCode));
    const buy = page.getByRole("button", { name: product.listing.priceVnd ? "Thanh toán qua VNPAY" : "Nhận bài thi miễn phí" });
    await buy.click();
    if (product.listing.priceVnd) await page.locator('a[data-mock-action="success"]').click();
    await page.waitForURL(/\/checkout\/result/);
    const orderLink = page.locator('main a[href^="/account/orders/"]').first();
    await expect(orderLink).toBeVisible();
    const orderPath = await orderLink.getAttribute("href");
    expect(orderPath).toMatch(/^\/account\/orders\/[^/?#]+$/);
    const orderCode = decodeURIComponent(orderPath!.split("/").pop()!);
    await orderLink.click();
    await page.getByRole("link", { name: "Hỗ trợ đơn này" }).click();
    const text = "Hỗ trợ kiểm tra quyền " + crypto.randomUUID();
    await expect(page.getByLabel("Loại vấn đề")).toHaveValue("ORDER");
    const sourceId = new URL(page.url()).searchParams.get("source");
    expect(sourceId).toMatch(/^[0-9a-f-]{36}$/i);
    let reply: { status: number; body: string } | undefined;
    const requestKeys: string[] = [];
    await page.route("**/api/v1/me/support/tickets", async route => {
      if (route.request().method() !== "POST") return route.continue();
      requestKeys.push(route.request().postDataJSON().requestKey);
      const result = await route.fetch();
      reply = { status: result.status(), body: await result.text() };
      await result.dispose();
      await route.abort("connectionreset");
    });
    await page.getByLabel("Mô tả").fill(text);
    await page.getByRole("button", { name: "Gửi yêu cầu", exact: true }).click();
    await expect(page.getByRole("button", { name: "Kiểm tra lần gửi" })).toBeVisible();
    await expect.poll(() => reply, { message: "ticket committed before simulating loss of the response" }).toBeTruthy();
    expect(reply!.status, reply!.body).toBe(200);
    const receipt = JSON.parse(reply!.body) as { result: string; ticketId: string };
    expect(receipt.result).toBe("RECORDED");
    expect(receipt.ticketId).toMatch(/^[0-9a-f-]{36}$/i);
    const committed = receipt.ticketId;
    await expect(page.getByRole("button", { name: "Kiểm tra lần gửi" })).toBeEnabled();
    await expect(page.getByText(committed, { exact: true })).toHaveCount(0);
    await page.reload();
    await page.getByRole("button", { name: "Kiểm tra lần gửi" }).press("Enter");
    await expect(page.getByRole("heading", { name: "Trao đổi" })).toBeVisible();
    expect(requestKeys).toHaveLength(1);
    await expect(page.getByRole("link", { name: "Quay lại nơi vừa mở" })).toHaveAttribute("href", "/account/orders/" + orderCode);
    const detail = new URL(page.url());
    const id = detail.pathname.split("/").pop()!;
    expect(id).toBe(committed);
    const ticket = WEB_URL + "/api/v1/me/support/tickets/";
    const metadata = await context.request.get(ticket + id);
    expect(metadata.status()).toBe(200);
    const meta = await metadata.json() as {
      source: { kind?: string; id?: string; label?: string } | null;
      code?: string;
    };
    expect(meta.source).toEqual({ kind: "ORDER", id: sourceId, label: orderCode });
    expect(meta.source?.label).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i);
    // UNI-3178: biên nhận ghi mã ngắn HT… khi phiếu có mã, chưa có mã thì 8 ký tự đầu của id.
    const shownCode = meta.code?.trim() || id.slice(0, 8);
    await page.getByLabel("Nội dung bổ sung").fill(text + "-file");
    for (const [i, name] of ["sample.pdf","sample.png"].entries()) {
      await page.getByLabel("Minh chứng").setInputFiles(sample(name));
      await expect(page.getByText("Sẵn sàng gửi")).toHaveCount(i + 1);
    }
    await page.getByRole("button", { name: "Gửi bổ sung" }).click();
    const file = page.getByRole("button", { name: /\.pdf/i }).first();
    await expect(file).toBeVisible();
    const messages = await context.request.get(ticket + id + "/messages");
    expect(messages.status()).toBe(200);
    const rows = (await messages.json()).items as { text: string; files: { id: string; name: string }[] }[];
    expect(rows.filter(row => row.text === text + "-file")).toHaveLength(1);
    expect(rows.filter(row => row.text === text)).toHaveLength(1);
    const bound = rows.find(row => row.text === text + "-file")!.files;
    expect(bound).toHaveLength(2);
    for (const name of ["sample.pdf", "sample.png"]) {
      const extension = name.slice(name.lastIndexOf("."));
      const stored = bound.find(item => item.name.toLowerCase().endsWith(extension));
      expect(stored).toBeTruthy();
      const url = WEB_URL + "/api/v1/me/support/files/" + stored!.id + "/content";
      const download = await context.request.get(url);
      expect(download.status()).toBe(200);
      expect(await download.body()).toEqual(await readFile(sample(name)));
      expect((await secondOwner.request.get(url)).status()).toBe(404);
    }
    const attached = bound.find(f => f.name.endsWith(".pdf"))!;
    const secondSession = await browser.newContext();
    try {
      const other = await secondSession.newPage();
      await other.goto(WEB_URL + "/login");
      await submitLoginForm(other, first.username, first.password);
      await other.waitForURL(/\/home/);
      await other.goto(WEB_URL + "/account/support?view=receipts");
      const receiptLink = other.locator("#request-" + id).getByRole("link", {
        name: "Biên nhận #" + shownCode,
        exact: true,
      });
      await expect(receiptLink).toHaveCount(1);
      await expect(receiptLink).toHaveAttribute("href", new RegExp("^/account/support/" + id + "\\?"));
      await receiptLink.click();
      await expect(other.getByText(text + "-file", { exact: true })).toBeVisible();
      expect((await (await secondSession.request.get(WEB_URL + "/api/v1/me/support/receipts/" + requestKeys[0])).json()).ticketId).toBe(id);
    } finally { await secondSession.close(); }
    await file.focus(); await file.press("Enter");
    const preview = page.getByRole("dialog");
    await expect(preview).toBeVisible();
    const downloaded = page.waitForEvent("download");
    await preview.locator("header").getByRole("button", { name: "Tải về", exact: true }).click();
    expect((await downloaded).suggestedFilename()).toBe(attached.name);
    await preview.locator("header").getByRole("button", { name: "Đóng", exact: true }).click();
    await expect(preview).toBeHidden();
    const original = WEB_URL + "/api/v1/me/support/files/" + attached.id + "/content";
    expect((await context.request.get(original)).status()).toBe(200);
    await page.goto(WEB_URL + "/account/support");
    await context.clearCookies();
    await context.addCookies(await secondOwner.cookies());
    await page.goBack();
    await expect(page.getByRole("heading", { name: "Không thể xem yêu cầu hỗ trợ này" })).toBeVisible();
    await expect(page.getByText(text, { exact: true })).toHaveCount(0);
    await expect(page.getByText(attached.name, { exact: true })).toHaveCount(0);
    for (const url of [ticket + id, ticket + crypto.randomUUID(), ticket + id + "/messages", original]) {
      const res = await context.request.get(url);
      expect(res.status()).toBe(404);
      expect(await res.text()).not.toContain(attached.name);
    }
  } finally { await secondOwner.close(); await context.close(); }
});

test("@legacy account keeps public help and never opens the file picker", async ({ page, context }) => {
  await page.goto(WEB_URL + "/account/support/new");
  await expect(page.locator('input[type="file"]')).toHaveCount(0);
  await expect(page.locator('a[href="/#support"]').last()).toBeVisible();
  await context.addCookies((await createVerifiedAccount("support-legacy")).cookies);
  await page.goto(WEB_URL + "/account/support/new");
  await expect(page.getByRole("link", { name: "Xem kênh liên hệ công khai" })).toBeVisible();
  await expect(page.locator("textarea,input[type=file]")).toHaveCount(0);
  for (const [width, locale, theme] of [[320, "vi", "dark"], [1280, "en", "light"]] as const) {
    await page.setViewportSize({ width, height: 800 });
    await context.addCookies([{ name: "thi360_locale", value: locale, url: WEB_URL }, { name: "thi360_theme", value: theme, url: WEB_URL }]);
    await page.goto(WEB_URL + "/account/support");
    await expect(page.getByText(locale === "vi" ? "Bạn chưa gửi yêu cầu hỗ trợ nào." : "You haven’t sent a support request yet.")).toBeVisible();
    await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  }
});
