import { expect, test } from "@playwright/test";
import { ensureDsReady, extractAttemptId, purchaseExamViaUi } from "./helpers/attempt-fixtures";
import { createVerifiedAccount, WEB_URL } from "./helpers/mail";

/**
 * R-3 / AC-20: the backend is never forced to be busy; only this browser's `start` and `state`
 * calls are intercepted with `page.route`, so the shared e2e backend config stays untouched.
 */
const BUSY_ATTEMPT_IDS = ["00000000-0000-4000-8000-0000000b5501", "00000000-0000-4000-8000-0000000b5502"];

test.describe("Sinh đề bận: web tự bắt đầu lại (R-3)", () => {
  test.setTimeout(180_000);

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(300_000);
    await ensureDsReady(browser);
  });

  test("AC-20: bận, bận, thành công — đúng 3 lời gọi bắt đầu với 3 Idempotency-Key khác nhau", async ({
    context,
    page,
  }) => {
    const { cookies } = await createVerifiedAccount("busy.ac20");
    await context.addCookies(cookies);
    const { entitlementId } = await purchaseExamViaUi(page, "DS-HSA-PART-MATH-MINI");

    const idempotencyKeys: string[] = [];
    await page.route("**/api/v1/me/attempts", async (route) => {
      const request = route.request();
      if (request.method() !== "POST") {
        await route.continue();
        return;
      }
      idempotencyKeys.push(request.headers()["idempotency-key"] ?? "");
      const busyAttemptId = BUSY_ATTEMPT_IDS[idempotencyKeys.length - 1];
      if (!busyAttemptId) {
        await route.continue();
        return;
      }
      await route.fulfill({
        status: 201,
        contentType: "application/json",
        body: JSON.stringify({ attemptId: busyAttemptId, state: "STARTING", resumed: false, retryable: false }),
      });
    });
    for (const attemptId of BUSY_ATTEMPT_IDS) {
      await page.route(`**/api/v1/me/attempts/${attemptId}`, (route) =>
        route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({
            attemptId,
            state: "ABORTED",
            abortReason: "GENERATION_BUSY",
            retryable: true,
            serverNow: new Date().toISOString(),
          }),
        }),
      );
    }

    await page.goto(`${WEB_URL}/prepare/${encodeURIComponent(entitlementId)}`);
    const startButton = page.getByRole("button", { name: "Bắt đầu bài thi" });
    await expect(startButton).toBeEnabled({ timeout: 20_000 });
    await startButton.click();

    await expect(page.getByRole("heading", { level: 1, name: "Đang chuẩn bị đề" })).toBeVisible();
    await page.waitForURL(/\/attempts\/[0-9a-f-]+$/i, { timeout: 45_000 });
    await expect(
      page.getByRole("button", { name: "Nộp bài" }).or(page.getByRole("button", { name: "Hoàn thành phần" })),
    ).toBeVisible({ timeout: 45_000 });

    expect(idempotencyKeys).toHaveLength(3);
    expect(idempotencyKeys.every((key) => key.length > 0)).toBe(true);
    expect(new Set(idempotencyKeys).size).toBe(3);
    expect(BUSY_ATTEMPT_IDS).not.toContain(extractAttemptId(page.url()));
  });
});
