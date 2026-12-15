import { expect, test, type Page } from "@playwright/test";
import { writeFile } from "node:fs/promises";
import { join } from "node:path";
import { ADMIN_URL } from "../../tests/helpers/editor-qa";
import { login } from "../../tests/helpers/prepare-login";
import { gradingPrincipal, submitPreview, type Preview } from "../../tests/helpers/correction-handoff";

const path = "/api/v1/admin/grading/corrections";
async function open(page: Page) {
  await page.context().addCookies([{ name: "thi360_locale", value: "en", url: ADMIN_URL }]);
  await page.goto(ADMIN_URL + "/grading");
  await page.locator("summary").filter({ hasText: "Published score corrections" }).click();
}
async function confirm(page: Page, name: string, route: string) {
  await page.getByRole("button", { name, exact: true }).click();
  const reply = page.waitForResponse(r => r.request().method() === "POST" && new URL(r.url()).pathname === route);
  await page.getByRole("dialog").getByRole("button", { name, exact: true }).click();
  return reply;
}

test("a grader without GRADING.MANAGE cannot approve the previewed score change", async ({ browser }) => {
  expect(new URL(ADMIN_URL).hostname).toBe("localhost");
  const maker = await login(browser, "MAKER");
  try {
    const p = await maker.newPage();
    await open(p);
    await p.locator("summary").filter({ hasText: "Create correction case" }).click();
    for (const [field, value] of Object.entries({
      questionId: process.env.EXAM_QUESTION!, evidenceId: process.env.EXAM_EVIDENCE!, issuedVersion: "1", ruleVersion: "2",
    })) await p.locator('input[name="' + field + '"]').fill(value);
    const created = p.waitForResponse(r => r.request().method() === "POST" && new URL(r.url()).pathname === path);
    await p.getByRole("button", { name: "Create correction case", exact: true }).click();
    const draft = await created;
    expect(draft.status()).toBe(200);
    const { id } = await draft.json();
    const preview = await confirm(p, "Preview and submit for review", path + "/" + id + "/preview");
    expect(preview.status()).toBe(200);
    const view: Preview = await preview.json();
    expect(view.id).toBe(id);
    await expect(p.getByRole("rowheader", { name: process.env.EXAM_EXCLUDED!, exact: true })).toHaveCount(0);
    await expect(p.getByRole("button", { name: "Approve this scope" })).toHaveCount(0);
    const reviewer = await login(browser, "REVIEWER");
    try {
      const dir = process.env.EXAM_BOX!;
      await submitPreview(dir, view, await gradingPrincipal(maker), await gradingPrincipal(reviewer), process.env.EXAM_TARGETS!.split(","));
      const q = await reviewer.newPage();
      await open(q);
      await q.getByLabel("Correction case ID").fill(id);
      await q.getByRole("button", { name: "Open or reload case" }).click();
      for (const target of process.env.EXAM_TARGETS!.split(",")) {
        await expect(q.getByRole("rowheader", { name: target, exact: true })).toBeVisible();
      }
      await expect(q.getByRole("button", { name: "Approve this scope" })).toHaveCount(0);
      const xsrf = (await reviewer.cookies(ADMIN_URL)).find(c => c.name === "thi360_xsrf")?.value;
      expect(xsrf).toBeTruthy();
      const denied = await reviewer.request.post(ADMIN_URL + path + "/" + id + "/approval", {
        headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf! },
        data: { version: view.version, attemptIds: process.env.EXAM_TARGETS!.split(","), decision: "APPROVE" },
      });
      expect(denied.status()).toBe(403);
      expect(await denied.json()).toMatchObject({ code: "FORBIDDEN" });
      await expect(q.getByRole("button", { name: "Publish remaining results" })).toHaveCount(0);
      await writeFile(join(process.env.EXAM_BOX!, "case.json"), JSON.stringify({ id }), { flag: "wx" });
    } finally { await reviewer.close(); }
  } finally { await maker.close(); }
});
