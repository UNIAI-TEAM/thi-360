import { expect, test } from "@playwright/test";
import { writeFile } from "node:fs/promises";
import { submitLoginForm, WEB_URL } from "../../tests/helpers/mail";
import { examByCode, publishedExamSet } from "../../tests/helpers/published-exam-set";
import { findEntitlementId, startAttemptToInProgress, submitAndWaitScored } from "../../tests/helpers/scored-attempt";

// The iOS return-to-origin test needs a real purchase and a published score for
// this learner. Do not seed a support ticket: opening three drafts must not send one.
test("prepare the W5 learner's own order and scored attempt", async ({ page }, info) => {
  expect(WEB_URL).toBe("http://127.0.0.1:23104");
  expect(process.env.COMPOSE_PROJECT_NAME).toBe("uni3030-web-positive-r1");
  const user = process.env.HT_A_USER ?? "";
  const password = process.env.HT_A_PASSWORD;
  expect(user).toMatch(/^support-a\.[a-f0-9]{12}$/);
  if (!password) throw new Error("Missing W5 test account");
  await page.goto(WEB_URL + "/login");
  await submitLoginForm(page, user, password);
  await page.waitForURL(/\/home/);
  const api = page.context().request;
  const meResponse = await api.get(WEB_URL + "/api/v1/me");
  expect(meResponse.status()).toBe(200);
  const { id: ownerId } = await meResponse.json();
  const sample = examByCode(publishedExamSet().scoreOnlyExam);
  expect(sample.listing.resultView).toBe("SCORE");
  await page.goto(WEB_URL + "/checkout/" + encodeURIComponent(sample.productCode));
  await page.getByRole("button", { name: sample.listing.priceVnd ? "Thanh toán qua VNPAY" : "Nhận bài thi miễn phí" }).click();
  if (sample.listing.priceVnd) await page.locator('a[data-mock-action="success"]').click();
  await page.waitForURL(/\/checkout\/result/);
  const link = page.locator('main a[href^="/account/orders/"]').first();
  await expect(link).toBeVisible();
  const href = await link.getAttribute("href");
  expect(href).toMatch(/^\/account\/orders\/[a-zA-Z0-9_-]+$/);
  const orderCode = href!.split("/").pop()!;
  const { entitlementId } = await findEntitlementId(api, sample.code);
  const cookies = await page.context().cookies();
  const { attemptId, sessionId } = await startAttemptToInProgress(api, cookies, entitlementId);
  await submitAndWaitScored(api, cookies, attemptId, sessionId);
  const response = await api.get(WEB_URL + "/api/v1/me/attempts/" + attemptId + "/result");
  expect(response.status()).toBe(200);
  const result = await response.json();
  expect(result).toMatchObject({ attemptId, state: "SCORED", resultView: "SCORE", reviewAvailable: false });
  expect(result.officialRevisionId).toMatch(/^[a-f0-9-]{36}$/i);
  // Keep the reference used in the route distinct from the revision shown on the result.
  expect(result.officialRevisionId).not.toBe(attemptId);
  await writeFile(info.outputPath("w5-origins.json"), JSON.stringify({
    ownerId, orderCode, attemptId, revisionId: result.officialRevisionId,
  }), { flag: "wx" });
});
