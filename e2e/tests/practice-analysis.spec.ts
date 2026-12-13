import { createHmac, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { expect, request as playwrightRequest, test, type APIRequestContext, type Browser } from "@playwright/test";
import { resetTestClock } from "./helpers/attempt-fixtures";
import {
  ADMIN_URL,
  adminApi,
  GRADE_G12_ITEM_ID,
  KNOWLEDGE_GROUP_ID,
  RUN_ID,
  SUBJECT_ITEM_ID,
  type AdminApi,
} from "./helpers/editor-qa";
import { ensureExamScoring } from "./helpers/exam-scoring";
import {
  acquireAiConfigLock,
  configureMainCustomAiViaPlatformApi,
  resetAiConfigViaPlatformApi,
  startFakeAiProvider,
  type ChatCompletionParsedBody,
  type FakeProviderHandle,
} from "./helpers/fake-ai-provider";
import { createVerifiedAccount, WEB_URL, type SessionCookies } from "./helpers/mail";
import { findEntitlementId, startAttemptToInProgress, submitAndWaitScored } from "./helpers/scored-attempt";
import { getStructure, publishApi, SOLVER_TIMEOUT_MS, type CheckResult } from "./helpers/wave-2b";

test.setTimeout(360_000);

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");

interface AdminListingResponse {
  revision: number;
  minPriceVnd?: number | null;
}

interface PromptPayload {
  locale?: string;
  range?: string;
  scopeLabel?: { code?: string };
  requiresNotEnoughDataNote?: boolean;
  requiresTrend?: boolean;
  focusTargets?: Array<{
    targetKind?: string;
    targetId?: string;
    subjectName?: string;
    topicName?: string;
    sampleQuestionCount?: number;
    sampleAttemptCount?: number;
    correctCount?: number;
    partialCount?: number;
    practicePlan?: {
      kind?: string;
      questionCount?: number | null;
      levelCode?: string | null;
      levelName?: string | null;
      questionTypes?: Array<{ code?: string; name?: string }>;
    } | null;
  }>;
  strengthTargets?: Array<{
    targetKind?: string;
    targetId?: string;
    subjectName?: string;
    topicName?: string;
    sampleQuestionCount?: number;
    sampleAttemptCount?: number;
    correctCount?: number;
  }>;
}

async function setTestClockAt(iso: string): Promise<void> {
  const api = await playwrightRequest.newContext({ baseURL: API_URL });
  try {
    const res = await api.post("/api/v1/test/clock", { data: { at: iso } });
    expect(res.status(), `POST /api/v1/test/clock at ${iso}: ${await res.text()}`).toBe(200);
  } finally {
    await api.dispose();
  }
}

async function getClockNowIso(): Promise<string> {
  const api = await playwrightRequest.newContext({ baseURL: API_URL });
  try {
    const res = await api.get("/api/v1/test/clock");
    expect(res.status(), `GET /api/v1/test/clock: ${await res.text()}`).toBe(200);
    return ((await res.json()) as { serverNow: string }).serverNow;
  } finally {
    await api.dispose();
  }
}

async function createKnowledgeNode(
  { api, headers }: AdminApi,
  parentId: string | null,
  code: string,
  nameVi: string,
  nameEn: string,
  refItemIds: string[],
): Promise<string> {
  const res = await api.post(`${ADMIN_URL}/api/v1/admin/catalog/groups/${KNOWLEDGE_GROUP_ID}/items`, {
    headers,
    data: {
      code,
      nameVi,
      nameEn,
      ...(parentId ? { parentId } : {}),
      ...(refItemIds.length ? { refItemIds } : {}),
    },
  });
  expect(res.status(), `create knowledge node ${code}: ${await res.text()}`).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

async function createReadyQuestions(
  admin: AdminApi,
  subjectCode: string,
  leafId: string,
  prefix: string,
  count: number,
): Promise<void> {
  const { api, headers } = admin;
  const concurrency = 5;
  for (let start = 0; start < count; start += concurrency) {
    const batch = Array.from({ length: Math.min(concurrency, count - start) }, (_, offset) => start + offset);
    await Promise.all(
      batch.map(async (idx) => {
        const qRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions`, {
          headers: { ...headers, "idempotency-key": randomUUID() },
          data: {
            type: "SINGLE_CHOICE",
            subjectCode,
            gradeCode: "G12",
            difficultyCode: "TH",
            knowledge: [{ nodeId: leafId, primary: true }],
            tagCodes: [],
            content: `<p>${prefix} #${idx + 1} (${RUN_ID}): Chọn đáp án đúng.</p>`,
            solution: `<p>Đáp án chuẩn của câu ${idx + 1}.</p>`,
            commonMistakes: [],
            attachmentIds: [],
            body: {
              type: "SINGLE_CHOICE",
              options: [
                { id: randomUUID(), content: `<p>Đáp án đúng ${idx + 1}</p>`, correct: true },
                { id: randomUUID(), content: `<p>Phương án sai A</p>`, correct: false },
                { id: randomUUID(), content: `<p>Phương án sai B</p>`, correct: false },
                { id: randomUUID(), content: `<p>Phương án sai C</p>`, correct: false },
              ],
              shuffleOptions: false,
            },
            sourceCode: `E2E-T21-${prefix}-${idx + 1}-${RUN_ID}`.slice(0, 60),
          },
        });
        expect(qRes.status(), `POST /questions ${prefix}#${idx + 1}: ${await qRes.text()}`).toBe(201);
        const created = (await qRes.json()) as { summary: { id: string; revision: number } };
        const readyRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${created.summary.id}/ready`, {
          headers,
          data: { expectedRevision: created.summary.revision },
        });
        expect(readyRes.status(), `POST /questions ready ${prefix}#${idx + 1}: ${await readyRes.text()}`).toBe(200);
      }),
    );
  }
}

interface BlockSpec {
  leafId: string;
  count: number;
  requiredQuotaName?: string;
}

async function createAndPublishReviewExam(
  admin: AdminApi,
  request: APIRequestContext,
  opts: {
    kind: "HSA" | "QDA";
    subjectCode: "TOAN" | "VAN";
    code: string;
    name: string;
    blocks: BlockSpec[];
    benefitStrengthWeakness: boolean;
  },
): Promise<{ examId: string; examCode: string }> {
  const { api, headers } = admin;
  const createRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      kind: opts.kind,
      scope: "SUBJECT",
      subjectCode: opts.subjectCode,
      buildMode: "REVIEW",
      code: opts.code,
      name: opts.name,
      description: `E2E T21 ${opts.name}`,
    },
  });
  expect(createRes.status(), `POST /exams ${opts.code}: ${await createRes.text()}`).toBe(201);
  const created = (await createRes.json()) as { id: string; code: string };
  const examId = created.id;

  const structure = await getStructure(admin, examId);
  const totalCount = opts.blocks.reduce((sum, b) => sum + b.count, 0);
  const part = structure.parts[0]!;
  part.durationMinutes = 30;
  part.questionCount = totalCount;
  const section = part.sections![0]!;
  section.questionCount = totalCount;
  const templateBlock = section.blocks![0]!;

  section.blocks = opts.blocks.map((spec, idx) => ({
    ...templateBlock,
    id: idx === 0 ? templateBlock.id : randomUUID(),
    code: `${templateBlock.code ?? "B"}-${idx + 1}`,
    questionType: "SINGLE_CHOICE",
    questionCount: spec.count,
    knowledgeScope: { nodeIds: [spec.leafId], competencyCodes: [] },
    ...(spec.requiredQuotaName
      ? {
          topicQuotas: [
            {
              id: randomUUID(),
              name: spec.requiredQuotaName,
              nodeIds: [spec.leafId],
              count: spec.count,
              basis: "QUESTION",
              enforcement: "REQUIRED",
              gradeCodes: [],
              difficultyCodes: [],
              groupIds: [],
            },
          ],
        }
      : { topicQuotas: [] }),
  })) as typeof section.blocks;

  const structRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/structure`, {
    headers,
    data: {
      parts: structure.parts,
      examQuotas: structure.examQuotas ?? [],
      expectedRevision: structure.revision,
    },
  });
  expect(structRes.status(), `PUT /structure ${opts.code}: ${await structRes.text()}`).toBe(200);

  const listingRes = await api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`);
  expect(listingRes.ok(), `GET listing ${opts.code}: ${listingRes.status()}`).toBe(true);
  const listing = (await listingRes.json()) as AdminListingResponse;

  const putListingRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `T21 ${opts.name}`,
      description: `E2E T21 ${opts.name}`,
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 10_000),
      attemptsGranted: 10,
      benefitAiExplanation: false,
      benefitStrengthWeakness: opts.benefitStrengthWeakness,
    },
  });
  expect(putListingRes.ok(), `PUT listing ${opts.code}: ${await putListingRes.text()}`).toBe(true);

  await ensureExamScoring(admin, examId);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.ok(), `POST check ${opts.code}: ${await checkRes.text()}`).toBe(true);
  const checkBody = (await checkRes.json()) as CheckResult & { listingCheck?: { status?: string } };
  expect(checkBody.status).toBe("VALID");
  expect(checkBody.listingCheck?.status).not.toBe("FAIL");
  const pathIds = checkBody.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  expect(pathIds.length).toBeGreaterThan(0);

  const pubRes = await publishApi(admin, examId, pathIds);
  expect(pubRes.ok(), `POST publish ${opts.code}: ${await pubRes.text()}`).toBe(true);
  const { version } = (await pubRes.json()) as { version: number };

  await expect
    .poll(
      async () => {
        const res = await request.get(
          `${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(created.code)}`,
        );
        if (!res.ok()) return false;
        const body = (await res.json()) as { versionNo?: number };
        return (body.versionNo ?? 0) >= version;
      },
      { message: `storefront sync ${created.code} v${version}`, timeout: 30_000, intervals: [250, 500, 1000] },
    )
    .toBe(true);

  return { examId, examCode: created.code };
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

interface AttemptContentItem {
  itemId: string;
  displayNo: number;
  content?: string;
  questionBody?: {
    options?: Array<{ id: string; content?: string }>;
  };
}

async function completeAttemptWithPattern(
  request: APIRequestContext,
  cookies: SessionCookies,
  entitlementId: string,
  correctCountByPrefix: Record<string, number>,
): Promise<string> {
  const { attemptId, sessionId } = await startAttemptToInProgress(request, cookies, entitlementId);
  const xsrf = cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";

  if (Object.keys(correctCountByPrefix).length > 0) {
    const contentRes = await request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}`, {
      headers: { "X-Attempt-Session": sessionId },
    });
    expect(contentRes.ok(), `GET attempt ${attemptId}: ${contentRes.status()}`).toBe(true);
    const contentBody = (await contentRes.json()) as {
      parts?: Array<{ items?: AttemptContentItem[] }>;
    };
    const allItems = (contentBody.parts ?? [])
      .flatMap((p) => p.items ?? [])
      .sort((a, b) => a.displayNo - b.displayNo);

    const remainingCorrect = { ...correctCountByPrefix };
    const changes: Array<{
      itemId: string;
      seq: number;
      answer: { type: "SINGLE_CHOICE"; optionId: string };
    }> = [];

    for (const item of allItems) {
      const options = item.questionBody?.options ?? [];
      if (options.length < 2) continue;
      const correctOpt = options.find((o) => (o.content ?? "").includes("Đáp án đúng")) ?? options[0]!;
      const wrongOpt = options.find((o) => o.id !== correctOpt.id) ?? options[1]!;

      const matchedPrefix = Object.keys(remainingCorrect).find((prefix) =>
        (item.content ?? "").includes(prefix),
      );
      if (!matchedPrefix) continue;
      const left = remainingCorrect[matchedPrefix] ?? 0;
      const chooseCorrect = left > 0;
      if (chooseCorrect) {
        remainingCorrect[matchedPrefix] = left - 1;
      }
      changes.push({
        itemId: item.itemId,
        seq: 1,
        answer: {
          type: "SINGLE_CHOICE",
          optionId: chooseCorrect ? correctOpt.id : wrongOpt.id,
        },
      });
    }

    if (changes.length > 0) {
      const saveRes = await request.put(`${WEB_URL}/api/v1/me/attempts/${attemptId}/answers`, {
        headers: {
          origin: WEB_URL,
          "x-xsrf-token": xsrf,
          "X-Attempt-Session": sessionId,
        },
        data: { changes },
      });
      expect(saveRes.ok(), `PUT answers ${attemptId}: ${saveRes.status()} ${await saveRes.text()}`).toBe(true);
    }
  }

  await submitAndWaitScored(request, cookies, attemptId, sessionId);
  return attemptId;
}

function buildValidCommentaryReply(_rawBody: string, parsed: ChatCompletionParsedBody): string {
  const userMessage = parsed.messages?.find((m) => m.role === "user");
  const payloadText = typeof userMessage?.content === "string" ? userMessage.content : "{}";
  const payload = JSON.parse(payloadText) as PromptPayload;
  const isEn = payload.locale === "en";
  const rangeDays = payload.range === "D30" ? 30 : payload.range === "D90" ? 90 : null;

  const priorities = (payload.focusTargets ?? []).map((t) => {
    const correct = t.correctCount ?? 0;
    const total = t.sampleQuestionCount ?? 0;
    const attempts = t.sampleAttemptCount ?? 0;
    const label = t.topicName || t.subjectName || "Topic";
    return {
      targetKind: t.targetKind ?? "TOPIC",
      targetId: t.targetId,
      focus: isEn ? `Review ${label}` : `Tập trung ôn ${label}`,
      evidence: isEn
        ? `${correct}/${total} correct across ${attempts} attempts${rangeDays ? ` in ${rangeDays} days` : ""}.`
        : `${correct}/${total} câu đúng qua ${attempts} lượt${rangeDays ? ` trong ${rangeDays} ngày` : ""}.`,
      observation: isEn
        ? "Repeated incorrect selections appear on core formula items."
        : "Xuất hiện nhiều câu chọn sai ở dạng công thức cơ bản.",
      whyPriority: isEn
        ? "This area is marked Needs work in the selected scope."
        : "Đây là mục đang mang nhãn Cần củng cố trong phạm vi đang xem.",
      nextAction: isEn
        ? "Review \\(u_n = u_1 + (n-1)d\\) before solving new questions."
        : "Ôn lại công thức \\(u_n = u_1 + (n-1)d\\) trước khi làm lượt tiếp theo.",
      selfCheck: isEn
        ? "Check whether the step count equals n minus 1."
        : "Tự kiểm tra số bước công sai có đúng bằng n trừ 1 hay không.",
      ...(t.practicePlan
        ? {
            practicePlan:
              t.practicePlan.questionCount != null
                ? isEn
                  ? `Practice ${t.practicePlan.questionCount} more questions in this topic.`
                  : `Luyện thêm ${t.practicePlan.questionCount} câu mới ở chủ đề này.`
                : isEn
                  ? "Review the core concepts of this topic."
                  : "Ôn lại kiến thức trọng tâm của chủ đề này.",
          }
        : {}),
    };
  });

  const strengths = (payload.strengthTargets ?? []).map((s) => {
    const correct = s.correctCount ?? 0;
    const total = s.sampleQuestionCount ?? 0;
    const attempts = s.sampleAttemptCount ?? 0;
    const label = s.topicName || s.subjectName || "Topic";
    return {
      targetKind: s.targetKind ?? "TOPIC",
      targetId: s.targetId,
      focus: isEn ? `Strong mastery in ${label}` : `Nắm vững phần ${label}`,
      evidence: isEn
        ? `${correct}/${total} correct across ${attempts} attempts.`
        : `${correct}/${total} câu đúng qua ${attempts} lượt.`,
      keepUpAction: isEn
        ? "Keep practicing one short set weekly."
        : "Duy trì một đề luyện ngắn mỗi tuần.",
    };
  });

  return JSON.stringify({
    summary: isEn
      ? "Summary of your practice performance in the selected scope."
      : "Tổng hợp nhận xét luyện thi theo phạm vi đang chọn.",
    priorities,
    strengths,
    ...(payload.requiresNotEnoughDataNote ||
    (priorities.length === 0 && payload.scopeLabel?.code === "NOT_ENOUGH")
      ? {
          notEnoughData: {
            whatIsMissing: isEn
              ? "More distinct questions and attempts are needed."
              : "Cần thêm câu mới và lượt đóng góp để đủ mẫu.",
            recommendedNextStep: isEn
              ? "Complete another practice exam in this scope."
              : "Làm thêm một đề luyện tập trong phạm vi này.",
          },
        }
      : {}),
    ...(payload.requiresTrend
      ? {
          trend: isEn
            ? "Recent attempts show the current practice trend."
            : "Xu hướng kết quả được ghi nhận qua các lượt làm gần đây.",
        }
      : {}),
  });
}

test.describe("Web học viên: Tab Phân tích luyện thi và liên kết từ kết quả (T21 · UNI-3140)", () => {
  test.describe.serial("Luồng thật 6 lượt D-08 với testapi clock, T18/T19/T20 và fake AI provider", () => {
    let provider: FakeProviderHandle;
    let releaseLock: (() => void) | undefined;
    const createdExamIds: string[] = [];
    let hsaMath1Code = "";
    let hsaMath2Code = "";
    let hsaMath3Code = "";
    let hsaVanCode = "";
    let qdaMathCode = "";

    test.beforeAll(async () => {
      releaseLock = await acquireAiConfigLock();
      await resetTestClock();
      await resetAiConfigViaPlatformApi();

      provider = await startFakeAiProvider({
        validKeys: ["sk-test-t21-analysis-9a2f"],
        chatReply: (rawBody, parsed) => buildValidCommentaryReply(rawBody, parsed),
      });
      await configureMainCustomAiViaPlatformApi({
        baseUrl: provider.baseUrl,
        apiKey: "sk-test-t21-analysis-9a2f",
        model: "gpt-6.1-terra",
        apiStyle: "CHAT_COMPLETIONS",
        enabled: true,
      });

      const admin = await adminApi();
      try {
        const tag = `T21-${RUN_ID}`.toUpperCase();
        const mathChapter = await createKnowledgeNode(
          admin,
          null,
          `${tag}-MC`,
          `Chương Dãy số ${RUN_ID}`,
          `Sequences Chapter ${RUN_ID}`,
          [SUBJECT_ITEM_ID.TOAN!, GRADE_G12_ITEM_ID],
        );
        const lessonCsc = await createKnowledgeNode(
          admin,
          mathChapter,
          `${tag}-CSC`,
          "Cấp số cộng",
          "Arithmetic progression",
          [],
        );
        const leafCsc1 = await createKnowledgeNode(admin, lessonCsc, `${tag}-CSC1`, "CSC Nhóm 1", "AP Group 1", []);
        const leafCsc2 = await createKnowledgeNode(admin, lessonCsc, `${tag}-CSC2`, "CSC Nhóm 2", "AP Group 2", []);
        const leafCsc3 = await createKnowledgeNode(admin, lessonCsc, `${tag}-CSC3`, "CSC Nhóm 3", "AP Group 3", []);

        const lessonHs = await createKnowledgeNode(
          admin,
          mathChapter,
          `${tag}-HS`,
          "Hàm số",
          "Functions",
          [],
        );
        const leafHs1 = await createKnowledgeNode(admin, lessonHs, `${tag}-HS1`, "HS Nhóm 1", "Fn Group 1", []);
        const leafHs2 = await createKnowledgeNode(admin, lessonHs, `${tag}-HS2`, "HS Nhóm 2", "Fn Group 2", []);
        const leafHs3 = await createKnowledgeNode(admin, lessonHs, `${tag}-HS3`, "HS Nhóm 3", "Fn Group 3", []);

        const vanChapter = await createKnowledgeNode(
          admin,
          null,
          `${tag}-VC`,
          `Chương Đọc hiểu ${RUN_ID}`,
          `Reading Chapter ${RUN_ID}`,
          [SUBJECT_ITEM_ID.VAN!, GRADE_G12_ITEM_ID],
        );
        const lessonVan = await createKnowledgeNode(admin, vanChapter, `${tag}-VL`, "Đọc hiểu", "Reading comprehension", []);
        const leafVan = await createKnowledgeNode(admin, lessonVan, `${tag}-VK`, "Ngữ liệu", "Passage analysis", []);

        await createReadyQuestions(admin, "TOAN", leafCsc1, "CSC1", 9);
        await createReadyQuestions(admin, "TOAN", leafCsc2, "CSC2", 8);
        await createReadyQuestions(admin, "TOAN", leafCsc3, "CSC3", 8);
        await createReadyQuestions(admin, "TOAN", leafHs1, "HS1", 9);
        await createReadyQuestions(admin, "TOAN", leafHs2, "HS2", 8);
        await createReadyQuestions(admin, "TOAN", leafHs3, "HS3", 8);
        await createReadyQuestions(admin, "VAN", leafVan, "VAN1", 10);

        const math1 = await createAndPublishReviewExam(admin, admin.api, {
          kind: "HSA",
          subjectCode: "TOAN",
          code: `E2E-T21-HM1-${RUN_ID}`.toUpperCase().slice(0, 30),
          name: `HSA Toán · Cấp số cộng 01 (${RUN_ID})`,
          blocks: [
            { leafId: leafCsc1, count: 9, requiredQuotaName: "Cấp số cộng" },
            { leafId: leafHs1, count: 9 },
          ],
          benefitStrengthWeakness: true,
        });
        createdExamIds.push(math1.examId);
        hsaMath1Code = math1.examCode;

        const math2 = await createAndPublishReviewExam(admin, admin.api, {
          kind: "HSA",
          subjectCode: "TOAN",
          code: `E2E-T21-HM2-${RUN_ID}`.toUpperCase().slice(0, 30),
          name: `HSA Toán · Dãy số 02 (${RUN_ID})`,
          blocks: [
            { leafId: leafCsc2, count: 8 },
            { leafId: leafHs2, count: 8 },
          ],
          benefitStrengthWeakness: true,
        });
        createdExamIds.push(math2.examId);
        hsaMath2Code = math2.examCode;

        const math3 = await createAndPublishReviewExam(admin, admin.api, {
          kind: "HSA",
          subjectCode: "TOAN",
          code: `E2E-T21-HM3-${RUN_ID}`.toUpperCase().slice(0, 30),
          name: `HSA Toán · Tổng hợp 03 (${RUN_ID})`,
          blocks: [
            { leafId: leafCsc3, count: 8 },
            { leafId: leafHs3, count: 8 },
          ],
          benefitStrengthWeakness: true,
        });
        createdExamIds.push(math3.examId);
        hsaMath3Code = math3.examCode;

        const van1 = await createAndPublishReviewExam(admin, admin.api, {
          kind: "HSA",
          subjectCode: "VAN",
          code: `E2E-T21-HV1-${RUN_ID}`.toUpperCase().slice(0, 30),
          name: `HSA Văn · Đọc hiểu 01 (${RUN_ID})`,
          blocks: [{ leafId: leafVan, count: 10 }],
          benefitStrengthWeakness: true,
        });
        createdExamIds.push(van1.examId);
        hsaVanCode = van1.examCode;

        const qda1 = await createAndPublishReviewExam(admin, admin.api, {
          kind: "QDA",
          subjectCode: "TOAN",
          code: `E2E-T21-QM1-${RUN_ID}`.toUpperCase().slice(0, 30),
          name: `QDA Toán 01 (${RUN_ID})`,
          blocks: [{ leafId: leafCsc1, count: 5 }],
          benefitStrengthWeakness: false,
        });
        createdExamIds.push(qda1.examId);
        qdaMathCode = qda1.examCode;
      } finally {
        await admin.api.dispose();
      }
    });

    test.afterAll(async () => {
      try {
        await resetTestClock();
        if (createdExamIds.length > 0) {
          const admin = await adminApi();
          try {
            for (const examId of createdExamIds) {
              await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/discontinue`, {
                headers: admin.headers,
                data: { reason: "E2E T21 cleanup" },
              });
            }
          } catch {
            // Best-effort cleanup so lock, clock, and AI config still reset cleanly.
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

    test("AC-1, AC-2, AC-6, AC-7, AC-9: 6 lượt HSA như D-08 + QDA cũ hơn, nhận xét AI 1 POST, mở câu liên quan, mở chuẩn bị không tạo lượt, và liên kết từ kết quả", async ({
      browser,
      context,
      page,
    }) => {
      const learner = await createVerifiedAccount(`t21.analysis.${RUN_ID}`);
      await context.addCookies(learner.cookies);

      await buyExamViaCheckout(browser, learner.cookies, hsaMath1Code);
      await buyExamViaCheckout(browser, learner.cookies, hsaMath2Code);
      await buyExamViaCheckout(browser, learner.cookies, hsaMath3Code);
      await buyExamViaCheckout(browser, learner.cookies, hsaVanCode);
      await buyExamViaCheckout(browser, learner.cookies, qdaMathCode);

      const entHsaMath1 = await findEntitlementId(context.request, hsaMath1Code);
      const entHsaMath2 = await findEntitlementId(context.request, hsaMath2Code);
      const entHsaMath3 = await findEntitlementId(context.request, hsaMath3Code);
      const entHsaVan = await findEntitlementId(context.request, hsaVanCode);
      const entQdaMath = await findEntitlementId(context.request, qdaMathCode);

      const baseMs = Date.parse(await getClockNowIso());
      const dayMs = 24 * 60 * 60 * 1000;
      const isoAtDay = (days: number) => new Date(baseMs + days * dayMs).toISOString();

      await setTestClockAt(isoAtDay(1));
      await completeAttemptWithPattern(context.request, learner.cookies, entHsaMath1.entitlementId, {
        CSC1: 4,
        HS1: 8,
      });

      await setTestClockAt(isoAtDay(10));
      await completeAttemptWithPattern(context.request, learner.cookies, entHsaVan.entitlementId, {
        VAN1: 3,
      });

      await setTestClockAt(isoAtDay(25));
      await completeAttemptWithPattern(context.request, learner.cookies, entHsaMath2.entitlementId, {
        CSC2: 3,
        HS2: 7,
      });

      await setTestClockAt(isoAtDay(50));
      await completeAttemptWithPattern(context.request, learner.cookies, entQdaMath.entitlementId, {
        CSC1: 3,
      });

      await setTestClockAt(isoAtDay(55));
      await completeAttemptWithPattern(context.request, learner.cookies, entHsaMath1.entitlementId, {});

      await setTestClockAt(isoAtDay(58));
      await completeAttemptWithPattern(context.request, learner.cookies, entHsaVan.entitlementId, {
        VAN1: 4,
      });

      await setTestClockAt(isoAtDay(60));
      const latestMathAttemptId = await completeAttemptWithPattern(
        context.request,
        learner.cookies,
        entHsaMath3.entitlementId,
        { CSC3: 3, HS3: 7 },
      );

      await setTestClockAt(isoAtDay(61));

      const commentaryPosts: string[] = [];
      const viewPosts: string[] = [];
      const attemptStartPosts: string[] = [];
      page.on("request", (req) => {
        if (req.method() !== "POST") return;
        const pathname = new URL(req.url()).pathname;
        if (pathname === "/api/v1/me/practice-analysis/commentary") {
          commentaryPosts.push(req.url());
        }
        if (pathname.includes("/api/v1/me/ai-outputs/") && pathname.endsWith("/view")) {
          viewPosts.push(pathname);
        }
        if (pathname === "/api/v1/me/attempts") {
          attemptStartPosts.push(pathname);
        }
      });

      await page.goto(`${WEB_URL}/history/analysis`);
      await expect(page.getByRole("heading", { level: 1, name: "Phân tích luyện thi" })).toBeVisible();
      await expect(page.getByText("Tổng hợp từ 6 lượt")).toBeVisible();
      await expect(page).toHaveURL(/\/history\/analysis\?.*kind=HSA.*range=D90/);

      await expect(page.getByRole("heading", { level: 3, name: "Cấp số cộng" })).toBeVisible();
      await expect(page.getByText("10/25 câu đúng · 3 lượt")).toBeVisible();
      await expect(page.getByText(/Hàm số/)).toBeVisible();
      await expect(page.getByText("22/25 câu đúng · 3 lượt")).toBeVisible();
      await expect(page.getByText(/chưa có câu đã trả lời; không vẽ điểm\./)).toBeVisible();
      await expect(page.getByText(/Toán học: Chưa đủ dữ liệu → Chưa có điểm nổi bật\./)).toBeVisible();

      await expect(page.getByText("Tập trung ôn Cấp số cộng")).toBeVisible({ timeout: 30_000 });
      await expect(page.getByText("Nắm vững phần Hàm số")).toBeVisible();
      await expect(page.getByRole("link", { name: "Báo nội dung AI chưa đúng" })).toBeVisible();
      await expect.poll(() => commentaryPosts.length).toBe(1);
      await expect.poll(() => viewPosts.length).toBe(1);

      await page.reload();
      await expect(page.getByText("Tập trung ôn Cấp số cộng")).toBeVisible();
      expect(commentaryPosts).toHaveLength(1);

      const relatedLink = page.getByRole("link", { name: "Xem câu liên quan" }).first();
      const relatedHref = await relatedLink.getAttribute("href");
      expect(relatedHref).toMatch(/^\/attempts\/[0-9a-f-]+\/review#item-[0-9a-f-]+$/);
      const targetItemId = relatedHref!.split("#item-")[1]!;
      await relatedLink.click();
      await page.waitForURL(/\/attempts\/[0-9a-f-]+\/review#item-/);
      await expect(page.getByRole("heading", { level: 1, name: "Xem lại bài làm" })).toBeVisible();
      await expect(page.locator(`#item-${targetItemId}`)).toBeAttached();
      await expect(page.locator(`#review-item-${targetItemId}`)).toHaveClass(/border-primary-600/);

      await page.goto(`${WEB_URL}/history/analysis?kind=HSA&range=D90`);
      await expect(page.getByText("Tổng hợp từ 6 lượt")).toBeVisible();
      const beforeExams = await findEntitlementId(context.request, hsaMath1Code);
      const historyBeforeRes = await context.request.get(`${WEB_URL}/api/v1/me/attempts?size=50`);
      const historyBefore = (await historyBeforeRes.json()) as { totalItems: number };

      const startPracticeLink = page.getByRole("link", { name: "Làm bài", exact: true }).first();
      await expect(startPracticeLink).toHaveAttribute(
        "href",
        `/prepare/${encodeURIComponent(entHsaMath1.entitlementId)}`,
      );
      await startPracticeLink.click();
      await page.waitForURL(new RegExp(`/prepare/${entHsaMath1.entitlementId}`));
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();

      expect(attemptStartPosts).toHaveLength(0);
      const afterExams = await findEntitlementId(context.request, hsaMath1Code);
      expect(afterExams.attemptsLeft).toBe(beforeExams.attemptsLeft);
      const historyAfterRes = await context.request.get(`${WEB_URL}/api/v1/me/attempts?size=50`);
      const historyAfter = (await historyAfterRes.json()) as { totalItems: number };
      expect(historyAfter.totalItems).toBe(historyBefore.totalItems);

      await page.goto(`${WEB_URL}/attempts/${latestMathAttemptId}/result`);
      const subjectAnalysisLink = page.getByRole("link", { name: "Xem phân tích môn Toán học" });
      await expect(subjectAnalysisLink).toBeVisible();
      await subjectAnalysisLink.click();
      await page.waitForURL(/\/history\/analysis\?.*kind=HSA.*subject=/);
      await expect(page.getByText("Tổng hợp từ 4 lượt")).toBeVisible();
      await expect(page.getByRole("table", { name: "Bảng chi tiết thống kê theo chủ đề" })).toBeVisible();
    });
  });
});

test.describe("Web học viên: CR1-T4 (UNI-3156) mức năng lực, khối mới, đánh giá lượt và AI v2", () => {
  const CR1_FIXTURES_DIR = path.resolve(
    path.dirname(fileURLToPath(import.meta.url)),
    "../../contracts/fixtures/cr1",
  );
  const DEV_CTX_SECRET = process.env.THI360_CTX_SECRET ?? "ctx-dev-only-change-me-32-bytes!!";
  const MOCK_USER_ID = "01a25f00-0000-7000-8000-000000000001";

  function readCr1Fixture(name: string): string {
    return readFileSync(path.join(CR1_FIXTURES_DIR, name), "utf8");
  }

  function signDevSessionCookie(): string {
    const expiresAt = Math.floor(Date.now() / 1000) + 3600;
    const payload = `${MOCK_USER_ID}.APP.EXAM.1.${expiresAt}`;
    const sig = createHmac("sha256", DEV_CTX_SECRET).update(payload).digest("base64url");
    return `${payload}.${sig}`;
  }

  test("AC-1..AC-8: hiển thị đủ khối CR-1 từ JSON mẫu trên tab phân tích và màn kết quả lượt", async ({
    context,
    page,
  }) => {
    const subjectFixture = readCr1Fixture("subject-enough.json");
    const commentaryV2 = JSON.parse(readCr1Fixture("commentary-v2.json")) as Record<string, unknown>;
    const evalFullFixture = readCr1Fixture("result-evaluation-full.json");
    const evalPendingFixture = readCr1Fixture("result-evaluation-pending.json");

    await context.addCookies([
      { name: "thi360_ctx", value: signDevSessionCookie(), url: WEB_URL },
      { name: "thi360_locale", value: "vi", url: WEB_URL },
    ]);

    await page.route("**/api/v1/**", async (route) => {
      const reqUrl = new URL(route.request().url());
      const p = reqUrl.pathname;
      if (p === "/api/v1/me") {
        return route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({
            id: MOCK_USER_ID,
            username: "cr1.learner",
            fullName: "Học viên CR-1",
            email: "cr1.learner@thi360.vn",
            realm: "APP",
            access: "EXAM",
            permissions: [],
          }),
        });
      }
      if (p === "/api/v1/me/practice-analysis") {
        return route.fulfill({ status: 200, contentType: "application/json", body: subjectFixture });
      }
      if (p === "/api/v1/me/practice-analysis/commentary") {
        return route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({
            fingerprint: "fp-cr1-e2e",
            locale: "vi",
            state: {
              kind: "Ready",
              output: {
                id: "out-cr1-e2e",
                createdAt: "2026-12-10T03:05:00Z",
                underReview: false,
                content: commentaryV2,
              },
            },
          }),
        });
      }
      if (p.includes("/api/v1/me/ai-outputs/") && p.endsWith("/view")) {
        return route.fulfill({ status: 204, body: "" });
      }
      if (p === "/api/v1/me/attempts/01a25f00-0008-7000-8000-000000000001/result") {
        return route.fulfill({ status: 200, contentType: "application/json", body: evalFullFixture });
      }
      if (p === "/api/v1/me/attempts/01a25f00-0009-7000-8000-000000000001/result") {
        return route.fulfill({ status: 200, contentType: "application/json", body: evalPendingFixture });
      }
      if (p === "/api/v1/catalog/options") {
        const group = reqUrl.searchParams.get("group");
        const options =
          group === "EXAM"
            ? [{ id: "ek-hsa", code: "HSA", nameVi: "HSA", nameEn: "HSA", displayOrder: 1, value: 1 }]
            : [{ id: "00000000-0000-7000-8200-000000000201", code: "TOAN", nameVi: "Toán học", nameEn: "Mathematics", displayOrder: 1, value: 1 }];
        return route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify(options) });
      }
      if (p === "/api/v1/me/notifications/unread-count") {
        return route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify({ count: 0 }) });
      }
      if (p === "/api/v1/me/notifications") {
        return route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({ items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 }),
        });
      }
      if (p.startsWith("/api/v1/me/")) {
        return route.fulfill({ status: 200, contentType: "application/json", body: "{}" });
      }
      return route.continue();
    });

    await page.goto(`${WEB_URL}/history/analysis?kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90`);
    await expect(page.getByText("Khá · 72% (khoảng 52–86%)")).toBeVisible();
    await expect(page.getByRole("table", { name: "Bảng thống kê theo dạng câu" })).toBeVisible();
    await expect(page.getByRole("table", { name: "Bảng thống kê theo mức độ khó" })).toBeVisible();
    await expect(page.getByText("Dao động · lệch 11,2 điểm %")).toBeVisible();
    await expect(page.getByText("Tiến bộ · +20 điểm % so với nửa đầu")).toBeVisible();
    await expect(page.getByText("10 câu · Thông hiểu · Trả lời ngắn")).toBeVisible();
    await expect(
      page.getByText("Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn."),
    ).toBeVisible();
    await expect(
      page.getByText("Qua 4 lượt làm, kết quả còn dao động (lệch 11,2 điểm %) nhưng xu hướng tiến bộ rõ với +20,0 điểm % so với nửa đầu."),
    ).toBeVisible();

    await page.goto(`${WEB_URL}/attempts/01a25f00-0008-7000-8000-000000000001/result`);
    await expect(page.getByRole("region", { name: "Đánh giá lượt này" })).toBeVisible();
    await expect(page.getByText("Rất yếu · 6%")).toBeVisible();

    await page.goto(`${WEB_URL}/attempts/01a25f00-0009-7000-8000-000000000001/result`);
    await expect(page.getByText("Khá · 67%")).toBeVisible();
    await expect(page.getByText("Tạm tính, còn 2 câu chờ chấm")).toBeVisible();
  });

  test("CR1-T7 (R-23): Toàn kỳ thi 5 môn gọn, bấm dòng Toán mở trang môn giữ kỳ thi/khoảng và mở danh sách 16 mạch xếp giảm dần", async ({
    context,
    page,
  }) => {
    const SUBJ_TOAN = "00000000-0000-7000-8200-000000000201";
    const mathStrands = [
      { strandKey: "M01", name: "Hàm số bậc hai và đồ thị", actualCount: 4, requiredCount: 5, missingCount: 1 },
      { strandKey: "M02", name: "Đại số tổ hợp", actualCount: 2, requiredCount: 5, missingCount: 3 },
      { strandKey: "M03", name: "Xác suất", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M04", name: "Hàm số lượng giác và phương trình lượng giác", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M05", name: "Giới hạn. Hàm số liên tục", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M06", name: "Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M07", name: "Hàm số mũ và hàm số lôgarít", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M08", name: "Đạo hàm", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M09", name: "Đường thẳng, mặt phẳng. Quan hệ song song trong không gian", actualCount: 2, requiredCount: 5, missingCount: 3 },
      { strandKey: "M10", name: "Quan hệ vuông góc trong không gian", actualCount: 2, requiredCount: 5, missingCount: 3 },
      { strandKey: "M11", name: "Ứng dụng đạo hàm để khảo sát hàm số", actualCount: 3, requiredCount: 5, missingCount: 2 },
      { strandKey: "M12", name: "Nguyên hàm, tích phân và ứng dụng", actualCount: 3, requiredCount: 5, missingCount: 2 },
      { strandKey: "M13", name: "Một số yếu tố xác suất", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M14", name: "Tọa độ của véc-tơ trong không gian", actualCount: 1, requiredCount: 5, missingCount: 4 },
      { strandKey: "M15", name: "Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz", actualCount: 3, requiredCount: 5, missingCount: 2 },
      { strandKey: "M16", name: "Hình nón, trụ, cầu", actualCount: 1, requiredCount: 5, missingCount: 4 },
    ];
    const makeRow = (
      id: string,
      code: string,
      nameVi: string,
      sample: number,
      strands: typeof mathStrands,
    ) => ({
      subjectItemId: id,
      subjectCode: code,
      subjectNameVi: nameVi,
      subjectNameEn: code,
      mandatory: true,
      practiceStatus: "NOT_ENOUGH_SAMPLE",
      attemptCount: 1,
      countableCount: sample,
      answeredCount: sample,
      correctCount: Math.round(sample * 0.65),
      partialCount: 0,
      wrongCount: sample - Math.round(sample * 0.65),
      blankCount: 0,
      completionRate: 1,
      accuracyRate: 0.65,
      sampleQuestionCount: sample,
      sampleAttemptCount: 1,
      label: {
        code: "NOT_ENOUGH",
        sampleQuestions: sample,
        requiredQuestions: 45,
        sampleAttempts: 1,
        requiredAttempts: 3,
        missingQuestions: 45 - sample,
        missingAttempts: 2,
        missingStrands: strands,
        coverageUnknown: false,
      },
      level: { code: "NOT_ENOUGH" },
      practicePlan: { kind: "FILL_GAP", missingQuestions: 45 - sample, missingAttempts: 2, coverageUnknown: false },
    });

    const subjects = [
      makeRow(SUBJ_TOAN, "TOAN", "Toán học", 40, mathStrands),
      makeRow("00000000-0000-7000-8200-000000000202", "VAN", "Ngữ văn", 20, [
        { strandKey: "V01", name: "Tiếng Việt", actualCount: 2, requiredCount: 5, missingCount: 3 },
      ]),
      makeRow("00000000-0000-7000-8200-000000000203", "LY", "Vật lí", 14, [
        { strandKey: "L01", name: "Vật lí nhiệt", actualCount: 3, requiredCount: 5, missingCount: 2 },
      ]),
      makeRow("00000000-0000-7000-8200-000000000204", "HOA", "Hoá học", 13, [
        { strandKey: "H01", name: "Nguyên tố nhóm IA và IIA", actualCount: 2, requiredCount: 5, missingCount: 3 },
      ]),
      makeRow("00000000-0000-7000-8200-000000000205", "SINH", "Sinh học", 13, [
        { strandKey: "S01", name: "Di truyền Nhiễm sắc thể", actualCount: 3, requiredCount: 5, missingCount: 2 },
      ]),
    ];

    const basePayload = {
      analysisRunId: "01a25f00-r23e-7000-8000-000000000001",
      ruleVersion: 2,
      computedAt: "2026-12-10T04:00:00Z",
      filters: {
        selectedKindCode: "HSA",
        selectedRange: "D90",
        availableKinds: [{ code: "HSA", nameVi: "HSA", nameEn: "HSA", latestFinishedAt: "2026-12-10T03:00:00Z" }],
        availableSubjects: subjects.map((s) => ({
          subjectItemId: s.subjectItemId,
          code: s.subjectCode,
          nameVi: s.subjectNameVi,
          nameEn: s.subjectNameEn,
        })),
      },
      summary: { attemptCount: 1, countableCount: 100, answeredCount: 100, correctCount: 65, partialCount: 0, wrongCount: 35, blankCount: 0, completionRate: 1, accuracyRate: 0.65 },
      crossSubjectPriorityEnabled: false,
      focusItems: [],
      strengthItems: [],
      progress: [],
      fullExamScores: [],
      subjectStats: subjects,
      topicStats: [],
      notices: [{ code: "NOT_ENOUGH_DATA", params: {} }],
      examLevel: { level: { code: "NOT_ENOUGH" }, missingSubjects: [] },
      stability: { code: "NOT_ENOUGH", attemptCount: 1 },
      trend: { code: "NOT_ENOUGH", attemptCount: 1 },
    };

    const mathPayload = {
      ...basePayload,
      filters: { ...basePayload.filters, selectedSubjectItemId: SUBJ_TOAN },
      summary: { attemptCount: 1, countableCount: 40, answeredCount: 40, correctCount: 28, partialCount: 0, wrongCount: 12, blankCount: 0, completionRate: 1, accuracyRate: 0.7 },
      scopeLabel: subjects[0]!.label,
      level: { code: "NOT_ENOUGH" },
      examLevel: undefined,
      practicePlan: subjects[0]!.practicePlan,
    };

    await context.addCookies([
      { name: "thi360_ctx", value: signDevSessionCookie(), url: WEB_URL },
      { name: "thi360_locale", value: "vi", url: WEB_URL },
    ]);

    await page.route("**/api/v1/**", async (route) => {
      const reqUrl = new URL(route.request().url());
      const p = reqUrl.pathname;
      if (p === "/api/v1/me") {
        return route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({
            id: MOCK_USER_ID,
            username: "cr1.r23",
            fullName: "Học viên R-23",
            email: "r23@thi360.vn",
            realm: "APP",
            access: "EXAM",
            permissions: [],
          }),
        });
      }
      if (p === "/api/v1/me/practice-analysis") {
        const subjectId = reqUrl.searchParams.get("subjectItemId");
        return route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify(subjectId === SUBJ_TOAN ? mathPayload : basePayload),
        });
      }
      if (p === "/api/v1/me/practice-analysis/commentary") {
        return route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({ fingerprint: "fp-r23-e2e", locale: "vi", state: { kind: "NoBenefit" } }),
        });
      }
      return route.fulfill({ status: 200, contentType: "application/json", body: "[]" });
    });

    await page.goto(`${WEB_URL}/history/analysis?kind=HSA&range=D90`);
    const focusSection = page.getByRole("region", { name: "Nên ôn gì trước?" });
    await expect(
      focusSection.getByText("Cần làm thêm trước khi hệ thống chọn được phần cần ôn"),
    ).toBeVisible();
    await expect(focusSection.getByRole("link")).toHaveCount(5);
    await expect(focusSection.getByText("40/45 câu · 1 lượt làm")).toBeVisible();
    await expect(focusSection.getByText("5 câu mới · 2 lượt làm · 16 mạch chưa đủ")).toBeVisible();
    await expect(focusSection.getByText("Hàm số bậc hai và đồ thị")).toHaveCount(0);

    await focusSection.getByRole("link").first().click();
    await expect(page).toHaveURL(new RegExp(`kind=HSA&subject=${SUBJ_TOAN}&range=D90`));

    const toggleButton = page.getByRole("button", { name: "Xem 16 mạch chưa đủ" });
    await expect(toggleButton).toHaveAttribute("aria-expanded", "false");
    await expect(page.getByText("Xác suất: 1/5 câu, cần thêm 4", { exact: true })).toHaveCount(0);

    await toggleButton.click();
    const strandItems = focusSection.getByRole("listitem");
    await expect(strandItems).toHaveCount(16);
    await expect(strandItems.nth(0)).toHaveText("Xác suất: 1/5 câu, cần thêm 4");
    await expect(strandItems.nth(9)).toHaveText("Đại số tổ hợp: 2/5 câu, cần thêm 3");
    await expect(strandItems.nth(12)).toHaveText("Ứng dụng đạo hàm để khảo sát hàm số: 3/5 câu, cần thêm 2");
    await expect(strandItems.nth(15)).toHaveText("Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1");
  });
});
