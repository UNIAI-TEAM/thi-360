import { randomUUID } from "node:crypto";
import { expect, test, type APIRequestContext, type Browser, type CDPSession } from "@playwright/test";
import { getAttemptStateApi, resolveActiveDeadlineIso } from "./helpers/attempt-fixtures";
import { ADMIN_URL, adminApi, createKnowledgeTree, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { createVerifiedAccount, solidPng, WEB_URL, type SessionCookies } from "./helpers/mail";
import { waitForPublishedExamSet } from "./helpers/published-exam-set";
import { getExam, getStructure, publishApi, SOLVER_TIMEOUT_MS, type CheckResult } from "./helpers/wave-2b";

/**
 * PERF-3B (UNI-2898), spec R-5 / D-7: ảnh đề của lượt đang làm đi qua proxy web với
 * `Cache-Control: private, max-age=S` (S không quá hạn hiệu lực, tối đa 3600), nên trình duyệt không tải
 * lại ảnh từ mạng khi người thi chuyển sang câu khác rồi quay lại, kể cả khi mở lại trang làm bài.
 * Đếm ở tầng mạng qua CDP (chỉ Chromium): tải từ bộ đệm HTTP không tính là request tới máy chủ.
 */
test.setTimeout(420_000);

interface AdminListingResponse {
  revision: number;
  minPriceVnd?: number | null;
}

interface AssetNetwork {
  fetchedFromServer: number;
  cacheControls: string[];
}

async function createReadyQuestion(admin: AdminApi, leafId: string, content: string, tag: string): Promise<void> {
  const { api, headers } = admin;
  const created = await api.post(`${ADMIN_URL}/api/v1/admin/questions`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      type: "SINGLE_CHOICE",
      subjectCode: "TOAN",
      gradeCode: "G12",
      difficultyCode: "TH",
      points: 1,
      knowledge: [{ nodeId: leafId, primary: true }],
      tagCodes: [],
      content,
      solution: null,
      commonMistakes: [],
      attachmentIds: [],
      body: {
        type: "SINGLE_CHOICE",
        options: [
          { id: randomUUID(), content: "<p>Đáp án A</p>", correct: true },
          { id: randomUUID(), content: "<p>Đáp án B</p>", correct: false },
        ],
        shuffleOptions: false,
      },
      sourceCode: `E2E-P3B-${tag}-${RUN_ID}`.slice(0, 60),
    },
  });
  expect(created.status(), `POST /questions: ${await created.text()}`).toBe(201);
  const body = (await created.json()) as { summary: { id: string; revision: number } };
  const ready = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${body.summary.id}/ready`, {
    headers,
    data: { expectedRevision: body.summary.revision },
  });
  expect(ready.status(), `POST /questions/ready: ${await ready.text()}`).toBe(200);
}

/** Đề ôn một phần hai câu: một câu có ảnh trong đề, một câu không có ảnh. */
async function createImageExam(admin: AdminApi): Promise<{ examId: string; examCode: string; imageAssetId: string }> {
  const { api, headers } = admin;
  const tree = await createKnowledgeTree(admin, "TOAN", "p3bimg");

  const upload = await api.post(`${ADMIN_URL}/api/v1/admin/question-assets`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    multipart: { kind: "IMAGE", file: { name: "prompt-diagram.png", mimeType: "image/png", buffer: solidPng(64) } },
  });
  expect(upload.status(), `POST /question-assets: ${await upload.text()}`).toBe(201);
  const uploaded: { id: string } = await upload.json();
  const imageAssetId = uploaded.id;

  await createReadyQuestion(
    admin,
    tree.leafId,
    `<p>Câu có hình ${RUN_ID}.</p><figure class="image" data-width="medium"><img data-asset-id="${imageAssetId}" src="/api/v1/admin/question-assets/${imageAssetId}" alt="Hình minh họa đề" /></figure>`,
    "IMG",
  );
  await createReadyQuestion(admin, tree.leafId, `<p>Câu không có hình ${RUN_ID}.</p>`, "TXT");

  const examCode = `E2E-P3B-IMG-${RUN_ID}`.toUpperCase().slice(0, 30);
  const examRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      kind: "HSA",
      scope: "SUBJECT",
      subjectCode: "TOAN",
      buildMode: "REVIEW",
      code: examCode,
      name: `PERF-3B ảnh đề ${RUN_ID}`,
      description: `Đề ôn kiểm thử bộ đệm ảnh ${RUN_ID}`,
    },
  });
  expect(examRes.status(), `POST /exams: ${await examRes.text()}`).toBe(201);
  const exam = (await examRes.json()) as { id: string; code: string };

  const structure = await getStructure(admin, exam.id);
  const part = structure.parts[0]!;
  part.durationMinutes = 30;
  part.questionCount = 2;
  const section = part.sections![0]!;
  section.questionCount = 2;
  const block = section.blocks![0]!;
  block.questionType = "SINGLE_CHOICE";
  block.questionCount = 2;
  block.knowledgeScope = { nodeIds: [tree.leafId], competencyCodes: [] };
  const structRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${exam.id}/structure`, {
    headers,
    data: { parts: structure.parts, examQuotas: structure.examQuotas ?? [], expectedRevision: structure.revision },
  });
  expect(structRes.status(), `PUT /structure: ${await structRes.text()}`).toBe(200);

  return { examId: exam.id, examCode: exam.code, imageAssetId };
}

async function publishListing(admin: AdminApi, request: APIRequestContext, examId: string, productCode: string): Promise<void> {
  const { api, headers } = admin;
  const listing: AdminListingResponse = await (await api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`)).json();
  const putRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `Đề ôn hai câu có ảnh ${RUN_ID}`,
      description: `Đề ôn kiểm thử bộ đệm ảnh ${RUN_ID}`,
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 10_000),
      attemptsGranted: 2,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
      benefitPractice: false,
      resultView: "SCORE_AND_ANSWERS",
    },
  });
  expect(putRes.ok(), `PUT listing: ${await putRes.text()}`).toBe(true);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.ok(), `POST check: ${await checkRes.text()}`).toBe(true);
  const check = (await checkRes.json()) as CheckResult;
  expect(check.status).toBe("VALID");
  const pathIds = check.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  const pubRes = await publishApi(admin, examId, pathIds);
  expect(pubRes.ok(), `POST publish: ${await pubRes.text()}`).toBe(true);

  await expect
    .poll(async () => (await request.get(`${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(productCode)}`)).ok(), {
      timeout: 30_000,
    })
    .toBe(true);
}

async function buyViaCheckout(browser: Browser, cookies: SessionCookies, productCode: string): Promise<void> {
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies(cookies);
    const page = await ctx.newPage();
    await page.goto(`${WEB_URL}/checkout/${encodeURIComponent(productCode)}`);
    await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
    await page.waitForURL(/\/mock-vnpay/);
    await page.locator('a[data-mock-action="success"]').click();
    await page.waitForURL(/\/checkout\/result/);
    await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
  } finally {
    await ctx.close();
  }
}

async function startToInProgress(request: APIRequestContext, cookies: SessionCookies, examCode: string): Promise<string> {
  const exams: { items: Array<{ entitlementId?: string | null; code: string }> } = await (
    await request.get(`${WEB_URL}/api/v1/me/exams`)
  ).json();
  const entitlementId = exams.items.find((item) => item.code === examCode)?.entitlementId;
  expect(entitlementId, `entitlement for ${examCode}`).toBeTruthy();

  const startRes = await request.post(`${WEB_URL}/api/v1/me/attempts`, {
    headers: {
      origin: WEB_URL,
      "x-xsrf-token": cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "",
      "Idempotency-Key": randomUUID(),
    },
    data: { entitlementId },
  });
  expect(startRes.ok(), `POST /attempts: ${await startRes.text()}`).toBe(true);
  const { attemptId } = (await startRes.json()) as { attemptId: string };
  await expect
    .poll(
      async () => {
        const state: { state: string } = await (await request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}`)).json();
        return state.state;
      },
      { timeout: 60_000 },
    )
    .toBe("IN_PROGRESS");
  return attemptId;
}

/** Counts responses for the asset that came from the server, not from the browser HTTP cache. */
async function watchAsset(cdp: CDPSession, assetPath: string): Promise<AssetNetwork> {
  const network: AssetNetwork = { fetchedFromServer: 0, cacheControls: [] };
  const servedFromCache = new Set<string>();
  cdp.on("Network.requestServedFromCache", (event) => servedFromCache.add(event.requestId));
  cdp.on("Network.responseReceived", (event) => {
    if (!event.response.url.includes(assetPath)) return;
    if (event.response.fromDiskCache || event.response.fromServiceWorker || servedFromCache.has(event.requestId)) return;
    network.fetchedFromServer += 1;
    const headers = Object.fromEntries(Object.entries(event.response.headers).map(([k, v]) => [k.toLowerCase(), v]));
    network.cacheControls.push(String(headers["cache-control"] ?? ""));
  });
  await cdp.send("Network.enable");
  return network;
}

test.describe("PERF-3B bộ đệm ảnh đề trên trình duyệt", () => {
  test.beforeAll(async ({ browser }) => {
    const context = await browser.newContext();
    try {
      await loginAdmin(context, "vi");
      await waitForPublishedExamSet(context.request, { timeoutMs: 240_000 });
    } finally {
      await context.close();
    }
  });

  test("ảnh đề không tải lại từ mạng khi chuyển câu rồi quay lại, hạn cache không quá hạn hiệu lực", async ({
    browser,
    browserName,
    context,
    page,
  }) => {
    test.skip(browserName !== "chromium", "Đếm tải từ bộ đệm HTTP qua CDP chỉ có ở Chromium");
    const admin = await adminApi();
    let examId: string | null = null;
    try {
      const created = await createImageExam(admin);
      examId = created.examId;
      await publishListing(admin, context.request, created.examId, created.examCode);

      const student = await createVerifiedAccount(`p3b.img.${RUN_ID}`);
      await context.addCookies(student.cookies);
      await buyViaCheckout(browser, student.cookies, created.examCode);
      const attemptId = await startToInProgress(context.request, student.cookies, created.examCode);
      const assetPath = `/api/v1/me/attempts/${attemptId}/assets/${created.imageAssetId}`;

      // Read before the image is served: max-age is computed later, so it can never exceed this.
      const state = await getAttemptStateApi(context.request, attemptId);
      const deadlineIso = resolveActiveDeadlineIso(state);
      const secondsLeft = deadlineIso
        ? Math.floor((Date.parse(deadlineIso) - Date.parse(state.serverNow)) / 1000)
        : 3600;

      const cdp = await context.newCDPSession(page);
      const network = await watchAsset(cdp, assetPath);
      const image = page.locator(`main img[src*="${assetPath}"]`);
      const questionButtons = page.locator('aside[aria-label="Danh sách câu hỏi"] button');

      await page.goto(`${WEB_URL}/attempts/${attemptId}`);
      await expect(questionButtons).toHaveCount(2, { timeout: 45_000 });
      let imageIndex = 0;
      if ((await image.count()) === 0) {
        imageIndex = 1;
        await questionButtons.nth(1).click();
      }
      await expect.poll(() => image.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true);
      expect(network.fetchedFromServer).toBe(1);

      const maxAge = Number(/^private, max-age=(\d+)$/.exec(network.cacheControls[0] ?? "")?.[1]);
      expect(maxAge, `Cache-Control: ${network.cacheControls[0]}`).toBeGreaterThanOrEqual(1);
      expect(maxAge).toBeLessThanOrEqual(Math.min(3600, secondsLeft));

      await questionButtons.nth(1 - imageIndex).click();
      await expect(image).toHaveCount(0);
      await questionButtons.nth(imageIndex).click();
      await expect.poll(() => image.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true);

      await page.goto(`${WEB_URL}/attempts/${attemptId}`);
      await expect(questionButtons).toHaveCount(2, { timeout: 45_000 });
      if ((await image.count()) === 0) {
        await questionButtons.nth(imageIndex).click();
      }
      await expect.poll(() => image.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth > 0)).toBe(true);

      expect(network.fetchedFromServer, "ảnh chỉ được tải từ máy chủ một lần").toBe(1);
    } finally {
      if (examId) {
        try {
          const latest = await getExam(admin, examId);
          if (latest.status === "PUBLISHED") {
            await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/discontinue`, {
              headers: { ...admin.headers, "idempotency-key": randomUUID() },
              data: { expectedRevision: latest.revision },
            });
          }
        } catch {
          // Dọn đề tạm theo khả năng, không làm hỏng kết quả test
        }
      }
      await admin.api.dispose();
    }
  });
});
