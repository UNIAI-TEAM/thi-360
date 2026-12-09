import { expect, test, type Browser, type Page, type TestInfo } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { purchaseExamViaUi } from "./helpers/attempt-fixtures";
import { ADMIN_URL, adminApi, createKnowledgeTree, RUN_ID, type AdminApi } from "./helpers/editor-qa";
import { createVerifiedAccount, WEB_URL, type SessionCookies } from "./helpers/mail";
import {
  applyMatrixCookies,
  auditContrast,
  auditElementOverflow,
  auditHorizontalOverflow,
  auditHtmlLang,
  auditMixedLanguage,
  auditThemeApplied,
  cellLabel,
  launchMatrixBrowser,
  matrixCells,
  openMatrixContext,
  type MatrixCell,
} from "./helpers/visual-matrix";
import { getExam, getStructure, publishApi, SOLVER_TIMEOUT_MS, type CheckResult } from "./helpers/wave-2b";
import { ensureExamScoring } from "./helpers/exam-scoring";

const HERE = dirname(fileURLToPath(import.meta.url));
const SHOTS_DIR = resolve(HERE, "../shots/tsa-start-failure");
const PART_NAME_MATH = "Tư duy Toán học";
const RETIRED_POSITION = 2;
const INITIAL_ATTEMPTS = 2;

type MatrixScenario = "shortage" | "timeout" | "generic-failed";

interface AttemptStartRecord {
  status: number;
  idempotencyKey: string;
  attemptId: string;
  state: string;
}

interface TsaFixtureState {
  admin: AdminApi;
  examId: string | null;
  entitlementId: string;
}

function expectedShortageText(lang: MatrixCell["lang"]): string {
  return lang === "en"
    ? `This exam is short of questions at ${PART_NAME_MATH} · position ${RETIRED_POSITION}. Your attempt was not deducted.`
    : `Đề chưa đủ câu ở ${PART_NAME_MATH} · vị trí ${RETIRED_POSITION}. Lượt của bạn không bị trừ.`;
}

function alertReasonName(lang: MatrixCell["lang"]): string {
  return lang === "en" ? "Reason exam could not be prepared" : "Lý do chưa chuẩn bị được đề";
}

function startButtonName(lang: MatrixCell["lang"]): string {
  return lang === "en" ? "Start exam" : "Bắt đầu bài thi";
}

function retryButtonName(lang: MatrixCell["lang"]): string {
  return lang === "en" ? "Try again" : "Thử lại";
}

async function captureShot(page: Page, testInfo: TestInfo, fileName: string): Promise<void> {
  mkdirSync(SHOTS_DIR, { recursive: true });
  const buffer = await page.screenshot({ path: testInfo.outputPath(fileName), fullPage: true });
  writeFileSync(resolve(SHOTS_DIR, fileName), buffer);
  await testInfo.attach(fileName, { body: buffer, contentType: "image/png" });
}

async function readPrepareAttemptsLeft(page: Page, entitlementId: string): Promise<number> {
  const res = await page.request.get(
    `${WEB_URL}/api/v1/me/entitlements/${encodeURIComponent(entitlementId)}/prepare`,
  );
  expect(res.status(), `GET /prepare: ${await res.text()}`).toBe(200);
  const body = (await res.json()) as { attemptsLeft: number };
  return body.attemptsLeft;
}

function trackAttemptNetwork(page: Page): {
  starts: AttemptStartRecord[];
  abortedIds: Set<string>;
} {
  const starts: AttemptStartRecord[] = [];
  const abortedIds = new Set<string>();
  page.on("response", async (res) => {
    try {
      const pathname = new URL(res.url()).pathname;
      if (res.request().method() === "POST" && pathname === "/api/v1/me/attempts") {
        const payload = (await res.json()) as { attemptId?: string; state?: string };
        starts.push({
          status: res.status(),
          idempotencyKey: res.request().headers()["idempotency-key"] ?? "",
          attemptId: payload.attemptId ?? "",
          state: payload.state ?? "",
        });
      } else if (
        res.request().method() === "GET" &&
        /^\/api\/v1\/me\/attempts\/[0-9a-f-]+$/i.test(pathname) &&
        res.status() === 200
      ) {
        const payload = (await res.json()) as { attemptId?: string; state?: string };
        if (payload.state === "ABORTED" && payload.attemptId) {
          abortedIds.add(payload.attemptId);
        }
      }
    } catch {
      // Ignore reads on responses aborted by page teardown.
    }
  });
  return { starts, abortedIds };
}

async function auditVisualCell(page: Page, cell: MatrixCell, tag: string): Promise<void> {
  expect(await auditHtmlLang(page), `${tag}: html lang`).toBe(cell.lang);
  const theme = await auditThemeApplied(page);
  if (cell.mode === "dark") {
    expect(theme.luminance, `${tag}: nền tối (${theme.theme})`).toBeLessThan(0.2);
  } else {
    expect(theme.luminance, `${tag}: nền sáng (${theme.theme})`).toBeGreaterThan(0.6);
  }
  const overflow = await auditHorizontalOverflow(page);
  expect(overflow.scrollWidth, `${tag}: tràn ngang ${overflow.offenders.join("; ")}`).toBeLessThanOrEqual(
    overflow.clientWidth,
  );
  expect(await auditElementOverflow(page, { allowAccessibleScroller: true }), `${tag}: cắt chữ`).toEqual([]);
  expect(await auditContrast(page, { min: 4.5 }), `${tag}: tương phản < 4.5`).toEqual([]);
  expect(await auditMixedLanguage(page, cell.lang), `${tag}: lẫn ngôn ngữ`).toEqual([]);
}

async function setupPublishedTsaWithRetiredPosition(
  browser: Browser,
  admin: AdminApi,
  studentCookies: SessionCookies,
  onExamCreated: (examId: string) => void,
): Promise<{ entitlementId: string }> {
  const { api, headers } = admin;
  const leafIds: string[] = [];
  let retiredTarget: { id: string; revision: number } | undefined;

  for (const pos of [1, 2, 3]) {
    const tree = await createKnowledgeTree(admin, "TOAN", `t12p${pos}`);
    leafIds.push(tree.leafId);

    const createQuestionRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions`, {
      headers: { ...headers, "idempotency-key": randomUUID() },
      data: {
        type: "SINGLE_CHOICE",
        subjectCode: "TOAN",
        gradeCode: "G12",
        difficultyCode: "TH",
        knowledge: [{ nodeId: tree.leafId, primary: true }],
        tagCodes: [],
        content: `<p>Câu TSA Toán vị trí ${pos} (${RUN_ID}).</p>`,
        solution: "<p>Lời giải mẫu.</p>",
        commonMistakes: [],
        attachmentIds: [],
        body: {
          type: "SINGLE_CHOICE",
          options: [
            { id: randomUUID(), content: "<p>Phương án A</p>", correct: true },
            { id: randomUUID(), content: "<p>Phương án B</p>", correct: false },
            { id: randomUUID(), content: "<p>Phương án C</p>", correct: false },
            { id: randomUUID(), content: "<p>Phương án D</p>", correct: false },
          ],
          shuffleOptions: false,
        },
        sourceCode: `E2E-T12-P${pos}-${RUN_ID}`.slice(0, 60),
      },
    });
    expect(createQuestionRes.status(), await createQuestionRes.text()).toBe(201);
    const createdQuestion = (await createQuestionRes.json()) as {
      summary: { id: string; revision: number };
    };

    const readyRes = await api.post(
      `${ADMIN_URL}/api/v1/admin/questions/${createdQuestion.summary.id}/ready`,
      {
        headers,
        data: { expectedRevision: createdQuestion.summary.revision },
      },
    );
    expect(readyRes.status(), await readyRes.text()).toBe(200);
    const readySummary = (await readyRes.json()) as { id: string; revision: number };
    if (pos === RETIRED_POSITION) {
      retiredTarget = readySummary;
    }
  }

  expect(retiredTarget).toBeDefined();

  const examCode = `TSA-T12-${RUN_ID}`.toUpperCase().slice(0, 30);
  const createExamRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams`, {
    headers: { ...headers, "idempotency-key": randomUUID() },
    data: {
      code: examCode,
      name: `Đề TSA Toán ${RUN_ID}`,
      kind: "TSA",
      scope: "PART",
      partCode: "MATH",
      buildMode: "STANDARD",
      durationMinutes: null,
      maxScore: 3,
    },
  });
  expect(createExamRes.status(), await createExamRes.text()).toBe(201);
  const { id: examId } = (await createExamRes.json()) as { id: string };
  onExamCreated(examId);

  const currentStructure = await getStructure(admin, examId);
  const blocks = [1, 2, 3].map((pos) => ({
    id: `pos-${pos}`,
    name: `Vị trí ${pos}`,
    questionType: "SINGLE_CHOICE",
    questionCount: 1,
    positionRow: true,
    topicLabel: `Chủ đề ${pos}`,
    itemShape: { optionsIn: [4] },
    matrix: {
      mode: "SEPARATE",
      unit: "COUNT",
      basis: "QUESTION",
      cells: [],
      byGrade: [{ code: "G12", value: 1 }],
      byDifficulty: [{ code: "TH", value: 1 }],
      gradeEnforcement: "REQUIRED",
      difficultyEnforcement: "REQUIRED",
    },
  }));
  const mapidRules = [1, 2, 3].map((pos, index) => ({
    id: `src-pos-${pos}`,
    type: "SOURCE",
    groupId: `pos-${pos}`,
    nodeIds: [leafIds[index]!],
  }));

  const putStructureRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/structure`, {
    headers,
    data: {
      parts: [
        {
          id: "tsa-part-math",
          order: 1,
          name: PART_NAME_MATH,
          durationMinutes: 15,
          questionCount: 3,
          questionCountOnPaper: 3,
          questionCountRequired: 3,
          maxPoints: 3,
          participation: { mode: "ALL" },
          options: [],
          sections: [
            {
              id: "tsa-toan",
              subjectCode: "TOAN",
              questionCount: 3,
              layoutMode: "POSITION",
              // Mẫu TSA Toán là ma trận từ UNI-3060: bản lưu dòng theo vị trí giữ độ khó môn bao các dòng (FTM R-16).
              matrix: {
                mode: "SEPARATE",
                unit: "COUNT",
                basis: "QUESTION",
                cells: [],
                byGrade: [{ code: "G12", value: 3 }],
                byDifficulty: [{ code: "TH", value: 3 }],
                gradeEnforcement: "REFERENCE",
                difficultyEnforcement: "REFERENCE",
              },
              mapidMode: "MATRIX",
              mapidRules,
              blocks,
            },
          ],
        },
      ],
      examQuotas: currentStructure.examQuotas ?? [],
      expectedRevision: currentStructure.revision,
    },
  });
  expect(putStructureRes.status(), await putStructureRes.text()).toBe(200);

  const getListingRes = await api.get(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, { headers });
  expect(getListingRes.status(), await getListingRes.text()).toBe(200);
  const listing = (await getListingRes.json()) as { revision: number; minPriceVnd?: number | null };

  const putListingRes = await api.put(`${ADMIN_URL}/api/v1/admin/exams/${examId}/listing`, {
    headers,
    data: {
      expectedRevision: listing.revision,
      summary: `Đề TSA Toán 3 vị trí E2E ${RUN_ID}`,
      description: `Đề TSA Toán kiểm thử thiếu nguồn vị trí ${RETIRED_POSITION} (${RUN_ID}).`,
      listPriceVnd: Math.max(10_000, listing.minPriceVnd ?? 10_000),
      attemptsGranted: INITIAL_ATTEMPTS,
      benefitAiExplanation: false,
      benefitStrengthWeakness: false,
    },
  });
  expect(putListingRes.status(), await putListingRes.text()).toBe(200);

  // UNI-3061: câu không còn mang điểm; biểu điểm của bài phải đủ quy tắc trước khi kiểm tra và công bố.
  await ensureExamScoring(admin, examId);

  const checkRes = await api.post(`${ADMIN_URL}/api/v1/admin/exams/${examId}/check`, {
    headers,
    data: {},
    timeout: SOLVER_TIMEOUT_MS,
  });
  expect(checkRes.status(), await checkRes.text()).toBe(200);
  const checkBody = (await checkRes.json()) as CheckResult & { listingCheck?: { status?: string } };
  expect(checkBody.status, JSON.stringify(checkBody)).toBe("VALID");
  expect(checkBody.listingCheck?.status).not.toBe("FAIL");
  const validPathIds = checkBody.paths.filter((p) => p.result === "VALID").map((p) => p.pathId);
  expect(validPathIds.length).toBeGreaterThan(0);

  const publishRes = await publishApi(admin, examId, validPathIds);
  expect(publishRes.status(), await publishRes.text()).toBe(200);

  await expect
    .poll(
      async () => {
        const res = await api.get(`${WEB_URL}/api/v1/public/storefront/products/${encodeURIComponent(examCode)}`);
        return res.status();
      },
      { message: `chờ storefront đồng bộ đề ${examCode}`, timeout: 30_000, intervals: [250, 500, 1000] },
    )
    .toBe(200);

  let entitlementId: string;
  const purchaseCtx = await browser.newContext();
  try {
    await purchaseCtx.addCookies([
      ...studentCookies,
      { name: "thi360_locale", value: "vi", url: WEB_URL },
    ]);
    const purchasePage = await purchaseCtx.newPage();
    const purchased = await purchaseExamViaUi(purchasePage, examCode);
    entitlementId = purchased.entitlementId;
    expect(await readPrepareAttemptsLeft(purchasePage, entitlementId)).toBe(INITIAL_ATTEMPTS);
  } finally {
    await purchaseCtx.close();
  }

  const retireRes = await api.post(`${ADMIN_URL}/api/v1/admin/questions/${retiredTarget!.id}/retire`, {
    headers,
    data: { expectedRevision: retiredTarget!.revision },
  });
  expect(retireRes.status(), await retireRes.text()).toBe(200);
  const retired = (await retireRes.json()) as { status: string };
  expect(retired.status).toBe("RETIRED");

  return { entitlementId };
}

async function runRealShortageInCell(
  page: Page,
  cell: MatrixCell,
  entitlementId: string,
  testInfo: TestInfo,
  options: { audit: boolean; shotFile: string },
): Promise<string> {
  expect(await readPrepareAttemptsLeft(page, entitlementId)).toBe(INITIAL_ATTEMPTS);

  const tracker = trackAttemptNetwork(page);
  await page.goto(`${WEB_URL}/prepare/${encodeURIComponent(entitlementId)}`);
  const startBtn = page.getByRole("button", { name: startButtonName(cell.lang) });
  await expect(startBtn).toBeVisible({ timeout: 20_000 });
  await startBtn.click();

  const alertBox = page.getByRole("alert", { name: alertReasonName(cell.lang) });
  await expect(alertBox).toBeVisible({ timeout: 25_000 });

  const alertText = (await alertBox.innerText()).replace(/\s+/g, " ").trim();
  expect(alertText).toBe(expectedShortageText(cell.lang));

  await expect.poll(() => tracker.starts.length, { timeout: 10_000 }).toBe(1);
  const firstStart = tracker.starts[0]!;
  expect(firstStart.status).toBe(202);
  expect(firstStart.state).toBe("STARTING");
  expect(firstStart.attemptId).toBeTruthy();
  expect(firstStart.idempotencyKey).toBeTruthy();
  expect(await readPrepareAttemptsLeft(page, entitlementId)).toBe(INITIAL_ATTEMPTS);

  if (options.audit) {
    await auditVisualCell(page, cell, `shortage ${cellLabel(cell)}`);
  }
  await captureShot(page, testInfo, options.shotFile);

  const retryBtn = page.getByRole("button", { name: retryButtonName(cell.lang) });
  await expect(retryBtn).toBeEnabled();
  await retryBtn.click();

  await expect.poll(() => tracker.starts.length, { timeout: 15_000 }).toBe(2);
  const secondStart = tracker.starts[1]!;
  expect(secondStart.status).toBe(202);
  expect(secondStart.idempotencyKey).toBeTruthy();
  expect(secondStart.idempotencyKey).not.toBe(firstStart.idempotencyKey);
  expect(secondStart.attemptId).toBeTruthy();
  expect(secondStart.attemptId).not.toBe(firstStart.attemptId);

  await expect
    .poll(() => tracker.abortedIds.has(secondStart.attemptId) || secondStart.state === "ABORTED", {
      timeout: 25_000,
    })
    .toBe(true);
  await expect(alertBox).toBeVisible({ timeout: 10_000 });
  expect((await alertBox.innerText()).replace(/\s+/g, " ").trim()).toBe(expectedShortageText(cell.lang));
  expect(await readPrepareAttemptsLeft(page, entitlementId)).toBe(INITIAL_ATTEMPTS);

  return alertText;
}

async function runFaultInjectedScenarioInCell(
  page: Page,
  cell: MatrixCell,
  entitlementId: string,
  scenario: Exclude<MatrixScenario, "shortage">,
  scenarioIndex: number,
  testInfo: TestInfo,
): Promise<string> {
  const suffix = scenarioIndex.toString(16).padStart(2, "0");
  const firstAttemptId = `00000000-0000-4000-8000-0000000a${suffix}01`;
  const retryAttemptId = `00000000-0000-4000-8000-0000000a${suffix}02`;
  const startKeys: string[] = [];

  // Trình duyệt không có cổng tạo GENERATION_TIMEOUT hoặc lỗi hạ tầng từ backend nên chỉ giả lập /attempts cho hai ca này.
  await page.route("**/api/v1/me/attempts", async (route) => {
    if (route.request().method() !== "POST") {
      await route.continue();
      return;
    }
    startKeys.push(route.request().headers()["idempotency-key"] ?? "");
    const attemptId = startKeys.length === 1 ? firstAttemptId : retryAttemptId;
    await route.fulfill({
      status: 202,
      contentType: "application/json",
      body: JSON.stringify({
        attemptId,
        state: "STARTING",
        resumed: false,
        retryable: false,
      }),
    });
  });

  await page.route("**/api/v1/me/attempts/*", async (route) => {
    if (route.request().method() !== "GET") {
      await route.continue();
      return;
    }
    if (route.request().url().endsWith(`/${firstAttemptId}`)) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({
          attemptId: firstAttemptId,
          state: "ABORTED",
          abortReason: scenario === "timeout" ? "GENERATION_TIMEOUT" : "GENERATION_FAILED",
          retryable: true,
          serverNow: "2026-12-02T10:00:01Z",
        }),
      });
      return;
    }
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        attemptId: retryAttemptId,
        state: "STARTING",
        serverNow: "2026-12-02T10:00:05Z",
      }),
    });
  });

  await page.goto(`${WEB_URL}/prepare/${encodeURIComponent(entitlementId)}`);
  const startBtn = page.getByRole("button", { name: startButtonName(cell.lang) });
  await expect(startBtn).toBeVisible({ timeout: 20_000 });
  await startBtn.click();

  const alertBox = page.getByRole("alert", { name: alertReasonName(cell.lang) });
  await expect(alertBox).toBeVisible({ timeout: 20_000 });

  const alertText = (await alertBox.innerText()).replace(/\s+/g, " ").trim();
  if (scenario === "timeout") {
    expect(alertText).toContain(
      cell.lang === "en" ? "Exam generation took longer than allowed." : "Tạo đề quá thời gian cho phép.",
    );
  } else {
    expect(alertText).toContain(
      cell.lang === "en"
        ? "Could not generate the question set for this exam."
        : "Chưa tạo được bộ câu hỏi cho đề này.",
    );
  }
  expect(alertText).toContain(
    cell.lang === "en"
      ? "Your attempt credit has been returned, so no attempt was lost."
      : "Lượt đã được trả lại, bạn chưa mất lượt nào.",
  );
  expect(alertText).not.toMatch(/thiếu câu|chưa đủ câu|short of questions|vị trí|position/i);

  await auditVisualCell(page, cell, `${scenario} ${cellLabel(cell)}`);
  await captureShot(page, testInfo, `tsa-start-${scenario}-${cellLabel(cell)}.png`);

  const retryBtn = page.getByRole("button", { name: retryButtonName(cell.lang) });
  await expect(retryBtn).toBeEnabled();
  await retryBtn.click();

  await expect.poll(() => startKeys.length, { timeout: 10_000 }).toBe(2);
  expect(startKeys[0]).toBeTruthy();
  expect(startKeys[1]).toBeTruthy();
  expect(startKeys[1]).not.toBe(startKeys[0]);
  await expect(
    page.getByRole("heading", {
      level: 1,
      name: cell.lang === "en" ? "Preparing your exam" : "Đang chuẩn bị đề",
    }),
  ).toBeVisible({ timeout: 10_000 });

  return alertText;
}

test.describe("Màn chuẩn bị TSA khi bắt đầu lượt thất bại (R-11, AC-57, AC-6)", () => {
  test.setTimeout(180_000);

  let browser: Browser;
  let studentCookies: SessionCookies;
  let fixture: TsaFixtureState | undefined;

  test.beforeAll(async () => {
    const account = await createVerifiedAccount("tsa.start.fail");
    studentCookies = account.cookies;
    browser = await launchMatrixBrowser();
    const admin = await adminApi();
    fixture = { admin, examId: null, entitlementId: "" };
    const created = await setupPublishedTsaWithRetiredPosition(browser, admin, studentCookies, (examId) => {
      fixture!.examId = examId;
    });
    fixture.entitlementId = created.entitlementId;
  });

  test.afterAll(async () => {
    try {
      if (fixture?.examId) {
        try {
          const latest = await getExam(fixture.admin, fixture.examId);
          if (latest.status === "PUBLISHED") {
            await fixture.admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${fixture.examId}/discontinue`, {
              headers: { ...fixture.admin.headers, "idempotency-key": randomUUID() },
              data: { expectedRevision: latest.revision },
            });
          }
        } catch {
          // Best-effort cleanup of temporary E2E exam.
        }
      }
      await fixture?.admin.api.dispose();
    } finally {
      await browser?.close();
    }
  });

  test("backend thật: rút nguồn vị trí 2 -> hiện nhãn chỗ thiếu, không trừ lượt (đọc API), Thử lại gửi start mới", async ({}, testInfo) => {
    const entitlementId = fixture!.entitlementId;
    const cell: MatrixCell = { width: 1280, height: 900, mode: "light", lang: "vi" };
    const context = await openMatrixContext(browser, cell, WEB_URL);
    await context.addCookies(studentCookies);
    await applyMatrixCookies(context, cell, WEB_URL);

    try {
      const page = await context.newPage();
      page.setDefaultTimeout(20_000);
      await page.emulateMedia({ reducedMotion: "reduce" });
      await runRealShortageInCell(page, cell, entitlementId, testInfo, {
        audit: false,
        shotFile: "tsa-start-real-shortage-1280-light-vi.png",
      });
    } finally {
      await context.close();
    }
  });

  for (const cell of matrixCells()) {
    test(`${cellLabel(cell)}: 3 thông điệp tách biệt (shortage backend thật, timeout & lỗi hạ tầng), tương phản >= 4.5 và nút thử lại`, async ({}, testInfo) => {
      const entitlementId = fixture!.entitlementId;
      const context = await openMatrixContext(browser, cell, WEB_URL);
      await context.addCookies(studentCookies);
      await applyMatrixCookies(context, cell, WEB_URL);

      try {
        const messages: Partial<Record<MatrixScenario, string>> = {};
        const scenarios: MatrixScenario[] = ["shortage", "timeout", "generic-failed"];

        for (const [index, scenario] of scenarios.entries()) {
          const page = await context.newPage();
          page.setDefaultTimeout(20_000);
          await page.emulateMedia({ reducedMotion: "reduce" });
          try {
            if (scenario === "shortage") {
              messages[scenario] = await runRealShortageInCell(page, cell, entitlementId, testInfo, {
                audit: true,
                shotFile: `tsa-start-shortage-${cellLabel(cell)}.png`,
              });
            } else {
              messages[scenario] = await runFaultInjectedScenarioInCell(
                page,
                cell,
                entitlementId,
                scenario,
                index + 1,
                testInfo,
              );
            }
          } finally {
            await page.close();
          }
        }

        const distinctTriplet = [messages.shortage, messages.timeout, messages["generic-failed"]];
        expect(new Set(distinctTriplet).size).toBe(3);
      } finally {
        await context.close();
      }
    });
  }
});
