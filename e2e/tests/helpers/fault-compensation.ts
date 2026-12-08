import { expect, type Browser, type BrowserContext, type Page } from "@playwright/test";
import { readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { randomUUID } from "node:crypto";
import { ADMIN_URL, WEB_URL } from "./editor-qa";
import { login } from "./prepare-login";
import { approveRefundDocument } from "./verified-refund-claim";
import { getMyExams } from "./attempt-fixtures";
import { applyMatrixCookies, expectMatrixClean, launchMatrixBrowser, matrixCells, openMatrixContext } from "./visual-matrix";

type Fault = { attempt: string; evidence: string; grant: string; entitlement: string };
type Inputs = { a: Fault; b: Fault; payment: { id: string; code: string; amount: number }; document: string };

async function checkCompensatedDetail(ops: BrowserContext, attempt: string) {
  const browser = await launchMatrixBrowser(), cookies = await ops.cookies();
  try {
    for (const cell of matrixCells()) {
      const ctx = await openMatrixContext(browser, cell, ADMIN_URL);
      try {
        await ctx.addCookies(cookies); await applyMatrixCookies(ctx, cell, ADMIN_URL);
        const page = await ctx.newPage();
        await page.goto(ADMIN_URL + "/attempts/" + attempt);
        await expect(page.getByRole("heading",{level:1,name:new RegExp("(?:Lượt|Attempt) " + attempt.slice(0,8).toUpperCase())})).toBeVisible();
        await expect(page.getByRole("heading",{name:/Dòng sự kiện|Event timeline/})).toBeVisible();
        await expect(page.getByRole("alert").filter({hasText:/Lượt đã đánh dấu hỏng và đã cấp bù 1 lượt|Attempt marked as system fault and 1 attempt compensated/i})).toBeVisible();
        await expect(page.locator('[aria-busy="true"],.animate-pulse')).toHaveCount(0);
        await page.evaluate(() => document.fonts.ready);
        await expectMatrixClean(page, "fa4-attempt-detail", cell, {allowLanguage:[/^FA4/i,/^fa4\./i,/^#[0-9A-F]{8}/,/^[0-9A-F]{8}$/],
          elementOverflow:{scope:"main", allowAccessibleScroller:true}});
      } finally { await ctx.close(); }
    }
  } finally { await browser.close(); }
}

async function closeFault(page: Page, f: Fault) {
  const url = "/api/v1/admin/attempts/" + f.attempt;
  const loaded = page.waitForResponse(r => r.request().method() === "GET" && new URL(r.url()).pathname === url);
  await page.goto(ADMIN_URL + "/attempts/" + f.attempt);
  const detail = await loaded;
  expect(detail.status()).toBe(200);
  expect(await detail.json()).toMatchObject({ attemptId: f.attempt, faultEvidenceId: f.evidence, grantId: f.grant });
  await expect(page.getByRole("heading", {level:1,name:new RegExp("Lượt " + f.attempt.slice(0,8).toUpperCase())})).toBeVisible();
  await expect(page.getByRole("button", { name: "Cấp bù 1 lượt" })).toHaveCount(0);
  await page.getByRole("button", { name: "Đánh dấu hỏng" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByText(f.evidence, { exact: true })).toBeVisible();
  const confirm = dialog.getByRole("button", { name: "Đánh dấu hỏng" });
  await confirm.click();
  await expect(dialog.getByText("Nhập lý do đánh dấu lượt hỏng.")).toBeVisible();
  await dialog.getByLabel(/Lý do/).fill("Máy chủ không sinh được phần thi sau các lần thử lại");
  const saved = page.waitForResponse(r => r.request().method() === "POST" && new URL(r.url()).pathname === url + "/fault");
  await confirm.click();
  const reply = await saved;
  expect(reply.request().postDataJSON().evidenceId).toBe(f.evidence);
  expect(reply.status()).toBe(200);
  await expect(page.getByRole("alert").filter({ hasText: "Lượt đã được đánh dấu hỏng do lỗi hệ thống." })).toBeVisible();
}

async function compensate(page: Page, f: Fault, reason: string) {
  await page.getByRole("button", { name: "Cấp bù 1 lượt" }).click();
  const dialog = page.getByRole("dialog"), confirm = dialog.getByRole("button", { name: "Cấp bù 1 lượt" });
  await confirm.click();
  await expect(dialog.getByText("Nhập lý do cấp bù lượt.")).toBeVisible();
  await dialog.getByLabel(/Lý do/).fill(reason);
  const reply = page.waitForResponse(r => r.request().method() === "POST" &&
    new URL(r.url()).pathname === "/api/v1/admin/attempts/" + f.attempt + "/compensate");
  await confirm.click();
  return reply;
}

export async function faultCompensation(browser: Browser) {
  const box = process.env.EXAM_BOX!;
  const f: Inputs = JSON.parse(await readFile(join(box, "fault.json"), "utf8"));
  expect(f.a.attempt).not.toBe(f.b.attempt); expect(f.a.evidence).not.toBe(f.b.evidence);
  for (const url of [ADMIN_URL, WEB_URL]) expect(new URL(url).hostname).toBe("localhost");
  const ops = await login(browser, "OPERATOR");
  try {
    const learner = await login(browser, "BUYER");
    try {
      await ops.addCookies([{ name:"thi360_locale", value:"vi", url:ADMIN_URL }]);
      await learner.addCookies([{ name:"thi360_locale", value:"vi", url:WEB_URL }]);
      const staff = await ops.newPage(), student = await learner.newPage();
      const xsrf = (await ops.cookies(ADMIN_URL)).find(c => c.name === "thi360_xsrf")?.value;
      expect(xsrf).toBeTruthy();
      const headers = { origin: ADMIN_URL, "x-xsrf-token": xsrf! };
      const remaining = async () => {
        const r = await learner.request.get(WEB_URL + "/api/v1/me/entitlements/" + f.a.entitlement + "/prepare");
        expect(r.status()).toBe(200);
        return (await r.json()).attemptsLeft as number;
      };
      const before = await remaining();
      const cardLeft = async () => (await getMyExams(student)).find(e => e.entitlementId === f.a.entitlement)?.attemptsLeft;
      expect(await cardLeft()).toBe(before);
      await closeFault(staff, f.a);
      const reason = "Cấp bù sau lỗi sinh phần thi";
      const granted = await compensate(staff, f.a, reason);
      expect(granted.status()).toBe(200);
      const key = granted.request().headers()["idempotency-key"]; expect(key).toBeTruthy();
      const body = await granted.json(); expect(body.grantId).toBeTruthy();
      await expect(staff.getByRole("alert").filter({hasText:"Lượt đã đánh dấu hỏng và đã cấp bù 1 lượt."})).toBeVisible();
      await expect(staff.getByRole("complementary").getByText("Đã cấp bù 1 lượt").first()).toBeVisible();
      const url = ADMIN_URL + "/api/v1/admin/attempts/" + f.a.attempt + "/compensate";
      const replay = await ops.request.post(url, { headers:{ ...headers, "idempotency-key": key! }, data:{reason} });
      expect(replay.status()).toBe(200); expect((await replay.json()).grantId).toBe(body.grantId);
      const again = await ops.request.post(url, { headers:{ ...headers, "idempotency-key":randomUUID() }, data:{reason} });
      expect(again.status()).toBe(409);
      expect((await again.json()).code).toBe("ALREADY_COMPENSATED");
      await expect.poll(remaining).toBe(before + 1);
      await expect.poll(cardLeft).toBe(before + 1);
      await expect(staff.getByRole("button", { name:"Cấp bù 1 lượt" })).toHaveCount(0);
      for (const path of ["/attempts/" + f.a.attempt + "/result", "/history"]) {
        await student.goto(WEB_URL + path);
        await expect(student.getByText("Lượt bị ảnh hưởng bởi lỗi hệ thống, đã cấp bù 1 lượt").first()).toBeVisible();
      }
      await closeFault(staff, f.b);
      const { code, id, amount } = f.payment;
      const decisionId = await approveRefundDocument(ops.request, headers, code, id, f.document, amount);
      const refund = await ops.request.post(ADMIN_URL + "/api/v1/admin/orders/" + code + "/payments/" + id + "/refunds", {
        headers: { ...headers, "idempotency-key":randomUUID() }, data:{amountVnd:amount,kind:"API",reason:"Hoàn đủ đơn nguồn",decisionId}
      });
      expect(refund.status()).toBe(201);
      expect(await refund.json()).toMatchObject({state:"SUCCEEDED", decisionId, paymentId:id, amountVnd:amount});
      const blocked = await compensate(staff, f.b, "Kiểm tra nguồn đã hoàn");
      expect(blocked.status()).toBe(409); expect((await blocked.json()).code).toBe("GRANT_REFUNDED");
      await expect(staff.getByRole("dialog").getByText("Không cấp bù được: lần cấp mà lượt này đã dùng đã được hoàn tiền hết.")).toBeVisible();
      await checkCompensatedDetail(ops, f.a.attempt);
      await writeFile(join(box,"asserted.json"), JSON.stringify({ attemptA:f.a.attempt, granted:body.grantId, refunded:id, attemptB:f.b.attempt }), {flag:"wx"});
    } finally { await learner.close(); }
  } finally { await ops.close(); }
}
