import { randomUUID } from "node:crypto";
import { expect, test, type APIRequestContext, type Browser } from "@playwright/test";
import {
  ADMIN_URL,
  adminApi,
  createKnowledgeTree,
  RUN_ID,
  type AdminApi,
} from "./helpers/editor-qa";
import { ensureExamScoring } from "./helpers/exam-scoring";
import {
  acquireAiConfigLock,
  configureMainCustomAiViaPlatformApi,
  resetAiConfigViaPlatformApi,
  startFakeAiProvider,
  type FakeProviderHandle,
} from "./helpers/fake-ai-provider";
import { createVerifiedAccount, WEB_URL, type SessionCookies } from "./helpers/mail";
import { findEntitlementId, startAttemptToInProgress, submitAndWaitScored } from "./helpers/scored-attempt";
import { getStructure, publishApi, SOLVER_TIMEOUT_MS, type CheckResult } from "./helpers/wave-2b";

test.setTimeout(300_000);

interface AdminListingResponse {
  revision: number;
  minPriceVnd?: number | null;
}

async function buyExamViaCheckout(
  browser: Browser,
  cookies: SessionCookies,
  productCode: string,
): Promise<void> {
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies(cookies);
    const page = await ctx.newPage();
    await page.goto(`${WEB_URL}/checkout/${encodeURIComponent(productCode)}`);
    await expect(page.getByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeVisible();
    const freeSubmit = page.getByRole("button", { name: "Nhận bài thi miễn phí" });
    if (await freeSubmit.isVisible()) {
      await freeSubmit.click();
    } else {
      await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
      await page.waitForURL(/\/mock-vnpay/);
      await page.locator('a[data-mock-action="success"]').click();
    }
    await page.waitForURL(/\/checkout\/result/);
    await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
  } finally {
    await ctx.close();
  }
}

async function createThreeQuestionAiExam(
  admin: AdminApi,
  request: APIRequestContext,
): Promise<{ examId: string; examCode: string }> {
  const { api, headers } = admin;
  const tree = await createKnowledgeTree(admin, "TOAN", "t15ai");

  const prompts = [
    {
      stem: `Câu 1 kiểm thử giải thích AI (${RUN_ID}): 2 + 3 bằng mấy?`,
      solution: "Cộng trực tiếp: 2 + 3 = 5.",
      correctText: "5",
      wrongTexts: ["4", "6", "7"],
    },
    {
      stem: `Câu 2 kiểm thử giải thích AI (${RUN_ID}): 3 × 4 bằng mấy?`,
      solution: "Nhân trực tiếp: 3 × 4 = 12.",
      correctText: "12",
      wrongTexts: ["9", "10", "15"],
    },
    {
      stem: `Câu 3 kiểm thử giải thích AI (${RUN_ID}): Số hạng thứ năm của dãy u1 = 2, d = 3 là bao nhiêu?`,
      solution: "Ta có u5 = 2 + 4 × 3 = 14.",
      correctText: "14",
      wrongTexts: ["11", "17", "20"],
    },
  ];

  for (let idx = 0; idx < prompts.length; idx++) {
    const q = prompts[idx]!;
    const qCreateRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions`, {
      headers: { ...headers, "idempotency-key": randomUUID() },
      data: {
        type: "SINGLE_CHOICE",
        subjectCode: "TOAN",
        gradeCode: "G12",
        difficultyCode: "TH",
        knowledge: [{ nodeId: tree.leafId, primary: true }],
        tagCodes: [],
        content: `<p>${q.stem}</p>`,
        solution: `<p>${q.solution}</p>`,
        commonMistakes: [],
        attachmentIds: [],
        body: {
          type: "SINGLE_CHOICE",
          options: [
            { id: randomUUID(), content: `<p>${q.correctText}</p>`, correct: true },
            ...q.wrongTexts.map((text) => ({ id: randomUUID(), content: `<p>${text}</p>`, correct: false })),
          ],
          shuffleOptions: false,
        },
        sourceCode: `E2E-T15-Q${idx + 1}-${RUN_ID}`.slice(0, 60),
      },
    });
    expect(qCreateRes.status(), `POST /questions #${idx + 1}: ${await qCreateRes.text()}`).toBe(201);
    const qCreated = (await qCreateRes.json()) as { summary: { id: string; revision: number } };
    const readyRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${qCreated.summary.id}/ready`, {
      headers,
      data: { expectedRevision: qCreated.summary.revision },
    });
    expect(readyRes.status(), `POST /questions/${qCreated.summary.id}/ready: ${await readyRes.text()}`).toBe(200);
  }

  const examCode = `E2E-T15-AI-${RUN_ID}`.toUpperCase().slice(0, 30);
  const examCreateRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      kind: "HSA",
      scope: "SUBJECT",
      subjectCode: "TOAN",
      buildMode: "REVIEW",
      code: examCode,
      name: `T15 AI Giải thích ${RUN_ID}`,
      description: `Đề 3 câu kiểm thử giải thích AI T15 ${RUN_ID}`,
    },
  });
  expect(examCreateRes.status(), `POST /exams: ${await examCreateRes.text()}`).toBe(201);
  const createdExam = (await examCreateRes.json()) as { id: string; code: string };
  const examId = createdExam.id;

  const structure = await getStructure(admin, examId);
  const part = structure.parts[0];
  expect(part, `Missing part in ${examCode}`).toBeDefined();
  part!.durationMinutes = 10;
  part!.questionCount = 3;
  const section = part!.sections?.[0];
  expect(section, `Missing section in ${examCode}`).toBeDefined();
  section!.questionCount = 3;
  const block = section!.blocks?.[0];
  expect(block, `Missing block in ${examCode}`).toBeDefined();
  block!.questionType = "SINGLE_CHOICE";
  block!.questionCount = 3;
  block!.knowledgeScope = { nodeIds: [tree.leafId], competencyCodes: [] };

  const structRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/structure`, {
    headers,
    data: {
      parts: structure.parts,
      examQuotas: structure.examQuotas ?? [],
      expectedRevision: structure.revision,
    },
  });
  expect(structRes.status(), `PUT /exams/${examId}/structure: ${await structRes.text()}`).toBe(200);

  const getListingRes = await api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`);
  expect(getListingRes.ok(), `GET listing ${examId}: ${getListingRes.status()}`).toBe(true);
  const listing = (await getListingRes.json()) as AdminListingResponse;

  const putListingRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `Đề 3 câu có quyền lợi AI giải thích ${RUN_ID}`,
      description: `Đề kiểm thử giải thích AI T15 ${RUN_ID}`,
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 10_000),
      attemptsGranted: 5,
      benefitAiExplanation: true,
      benefitStrengthWeakness: false,
    },
  });
  expect(putListingRes.ok(), `PUT listing ${examId}: ${await putListingRes.text()}`).toBe(true);

  await ensureExamScoring(admin, examId);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.ok(), `POST check ${examId}: ${await checkRes.text()}`).toBe(true);
  const checkBody = (await checkRes.json()) as CheckResult & { listingCheck?: { status?: string } };
  expect(checkBody.status).toBe("VALID");
  expect(checkBody.listingCheck?.status).not.toBe("FAIL");
  const pathIds = checkBody.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  expect(pathIds.length).toBeGreaterThan(0);

  const pubRes = await publishApi(admin, examId, pathIds);
  expect(pubRes.ok(), `POST publish ${examId}: ${await pubRes.text()}`).toBe(true);
  const { version } = (await pubRes.json()) as { version: number };

  await expect
    .poll(
      async () => {
        const res = await request.get(
          `${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(createdExam.code)}`,
        );
        if (!res.ok()) return false;
        const body = (await res.json()) as { versionNo?: number };
        return (body.versionNo ?? 0) >= version;
      },
      { message: `storefront sync for ${createdExam.code} v${version}`, timeout: 30_000, intervals: [250, 500, 1000] },
    )
    .toBe(true);

  return { examId, examCode: createdExam.code };
}

function buildValidExplanationJson(promptBody: string): string {
  const isEnglish = promptBody.includes("Write strictly in English.");
  if (promptBody.includes('\\"outcome\\": \\"WRONG\\"') || promptBody.includes('"outcome": "WRONG"')) {
    return JSON.stringify({
      outcome: "WRONG",
      whyCorrect: isEnglish
        ? "There are four steps of 3 from the first term, so the fifth term is 14."
        : "Từ số hạng đầu đến số hạng thứ năm có bốn bước cộng 3 nên đáp án đúng là 14.",
      whyChosenWrong: isEnglish
        ? "Your chosen option adds an extra step of 3."
        : "Phương án bạn chọn đã cộng thừa một lần công sai.",
      contentConflict: { present: false },
    });
  }
  if (promptBody.includes('\\"outcome\\": \\"CORRECT\\"') || promptBody.includes('"outcome": "CORRECT"')) {
    return JSON.stringify({
      outcome: "CORRECT",
      basis: isEnglish
        ? "Applying the arithmetic progression formula directly confirms 14."
        : "Áp dụng công thức cấp số cộng \\(u_5 = 2 + 4 \\times 3 = 14\\) khớp trực tiếp với đáp án.",
      contentConflict: { present: false },
    });
  }
  return JSON.stringify({
    outcome: "BLANK",
    howToStart: isEnglish
      ? "Identify the first term u1 = 2 and common difference d = 3."
      : "Xác định số hạng đầu \\(u_1 = 2\\) và công sai \\(d = 3\\).",
    howToSolve: isEnglish
      ? "Compute u5 = u1 + 4d = 2 + 12 = 14."
      : "Tính \\(u_5 = u_1 + 4d = 2 + 12 = 14\\) để tìm đáp án đúng.",
    contentConflict: { present: false },
  });
}

test.describe("Web học viên: Giải thích AI trong màn xem lại (T15 · UNI-3135)", () => {
  test.describe.serial("Luồng thật với backend T11, worker và HTTP fake AI provider dùng chung", () => {
    let provider: FakeProviderHandle;
    let releaseLock: (() => void) | undefined;
    let createdExamId: string | undefined;
    let createdExamCode: string | undefined;
    let gatePromise: Promise<void> | null = null;
    let releaseGate: (() => void) | null = null;

    const holdNextReply = () => {
      gatePromise = new Promise<void>((resolve) => {
        releaseGate = resolve;
      });
    };

    const releaseHeldReply = () => {
      releaseGate?.();
      releaseGate = null;
      gatePromise = null;
    };

    test.beforeAll(async () => {
      releaseLock = await acquireAiConfigLock();
      await resetAiConfigViaPlatformApi();
      provider = await startFakeAiProvider({
        validKeys: ["sk-test-t15-explain-4c8d"],
        chatReply: async (body) => {
          if (gatePromise) {
            await gatePromise;
          }
          return buildValidExplanationJson(body);
        },
      });
      await configureMainCustomAiViaPlatformApi({
        baseUrl: provider.baseUrl,
        apiKey: "sk-test-t15-explain-4c8d",
        model: "gpt-6.1-terra",
        apiStyle: "CHAT_COMPLETIONS",
        enabled: true,
      });

      const admin = await adminApi();
      try {
        const created = await createThreeQuestionAiExam(admin, admin.api);
        createdExamId = created.examId;
        createdExamCode = created.examCode;
      } finally {
        await admin.api.dispose();
      }
    });

    test.afterAll(async () => {
      releaseHeldReply();
      try {
        if (createdExamId) {
          const admin = await adminApi();
          try {
            await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${createdExamId}/discontinue`, {
              headers: admin.headers,
              data: { reason: "E2E T15 cleanup" },
            });
          } catch {
            // Best-effort cleanup so lock and AI config still reset cleanly.
          } finally {
            await admin.api.dispose();
          }
        }
        await provider?.close();
        await resetAiConfigViaPlatformApi();
      } finally {
        releaseLock?.();
      }
    });

    test("AC-1, AC-4, AC-8, AC-9: nhấn câu 3 chỉ câu 3 AI đang soạn nội dung, chờ trong giây lát…, thu gọn/mở lại và tải lại không POST thêm, ghi đúng 1 view và cuộn neo #item-<id>", async ({
      browser,
      context,
      page,
    }) => {
      expect(createdExamCode).toBeTruthy();

      const learner = await createVerifiedAccount(`t15.ai.${RUN_ID}`);
      await context.addCookies(learner.cookies);
      await buyExamViaCheckout(browser, learner.cookies, createdExamCode!);
      const ent = await findEntitlementId(context.request, createdExamCode!);
      const { attemptId, sessionId } = await startAttemptToInProgress(
        context.request,
        learner.cookies,
        ent.entitlementId,
      );
      await submitAndWaitScored(context.request, learner.cookies, attemptId, sessionId);

      const reviewApiRes = await context.request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}/review`);
      expect(reviewApiRes.ok()).toBe(true);
      const reviewPayload = (await reviewApiRes.json()) as {
        items?: Array<{ itemId?: string; displayNo?: number }>;
      };
      const sortedItems = [...(reviewPayload.items ?? [])].sort(
        (a, b) => (a.displayNo ?? 0) - (b.displayNo ?? 0),
      );
      expect(sortedItems.length).toBe(3);
      const item1Id = sortedItems[0]!.itemId!;
      const item2Id = sortedItems[1]!.itemId!;
      const item3Id = sortedItems[2]!.itemId!;

      const createPosts: string[] = [];
      const viewPosts: string[] = [];
      page.on("request", (req) => {
        if (req.method() !== "POST") return;
        const pathname = new URL(req.url()).pathname;
        if (pathname.includes(`/api/v1/me/attempts/${attemptId}/ai-explanations/`)) {
          createPosts.push(pathname);
        }
        if (pathname.includes("/api/v1/me/ai-outputs/") && pathname.endsWith("/view")) {
          viewPosts.push(pathname);
        }
      });

      await page.goto(`${WEB_URL}/attempts/${attemptId}/review`);
      await expect(page.getByRole("heading", { level: 1, name: "Xem lại bài làm" })).toBeVisible();

      const card1 = page.locator(`#review-item-${item1Id}`);
      const card2 = page.locator(`#review-item-${item2Id}`);
      const card3 = page.locator(`#review-item-${item3Id}`);
      await expect(card1.getByRole("button", { name: "AI giải thích" })).toBeVisible();
      await expect(card2.getByRole("button", { name: "AI giải thích" })).toBeVisible();
      await expect(card3.getByRole("button", { name: "AI giải thích" })).toBeVisible();

      holdNextReply();
      await card3.getByRole("button", { name: "AI giải thích" }).click();

      await expect(card3.getByText("AI đang soạn nội dung, chờ trong giây lát…").first()).toBeVisible();
      await expect(card1.getByText("AI đang soạn nội dung, chờ trong giây lát…")).toHaveCount(0);
      await expect(card2.getByText("AI đang soạn nội dung, chờ trong giây lát…")).toHaveCount(0);

      releaseHeldReply();

      await expect(card3.getByRole("heading", { name: "Giải thích của AI" })).toBeVisible();
      await expect(card3.getByText("Gợi ý bắt đầu")).toBeVisible();
      await expect(card3.getByText("Cách tìm đáp án")).toBeVisible();
      await expect(card3.getByRole("link", { name: "Báo nội dung AI chưa đúng" })).toBeVisible();

      await expect.poll(() => createPosts.length).toBe(1);
      await expect.poll(() => viewPosts.length).toBe(1);

      await card3.getByRole("button", { name: "Thu gọn" }).click();
      await expect(card3.getByText("Gợi ý bắt đầu")).toHaveCount(0);

      await card3.getByRole("button", { name: "AI giải thích" }).click();
      await expect(card3.getByText("Gợi ý bắt đầu")).toBeVisible();
      expect(createPosts).toHaveLength(1);
      expect(viewPosts).toHaveLength(1);

      await page.reload();
      await expect(card3.getByRole("button", { name: "AI giải thích" })).toBeVisible();
      await card3.getByRole("button", { name: "AI giải thích" }).click();
      await expect(card3.getByText("Gợi ý bắt đầu")).toBeVisible();
      await expect(card3.getByText("Cách tìm đáp án")).toBeVisible();
      expect(createPosts).toHaveLength(1);

      await page.goto(`${WEB_URL}/attempts/${attemptId}/review#item-${item3Id}`);
      await expect(page.locator(`#item-${item3Id}`)).toBeAttached();
      await expect(card3).toHaveClass(/border-primary-600/);
      await expect
        .poll(async () =>
          card3.evaluate((el) => {
            const rect = el.getBoundingClientRect();
            return rect.top < window.innerHeight && rect.bottom > 0;
          }),
        )
        .toBe(true);
    });
  });
});
