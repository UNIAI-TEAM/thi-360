import { expect, test, type Browser, type Page, type TestInfo } from "@playwright/test";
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

const MOCK_ENTITLEMENT_ID = "00000000-0000-4000-8000-000000007512";

const TSA_PREPARE_PAYLOAD = {
  entitlementId: MOCK_ENTITLEMENT_ID,
  examId: "00000000-0000-4000-8000-00000000e5a1",
  examCode: "TSA-FULL-01",
  examName: "Đề thi thử Đánh giá tư duy (TSA)",
  examKind: {
    id: "00000000-0000-4000-8000-00000000c5a1",
    code: "TSA",
    nameVi: "Đánh giá tư duy (TSA)",
    nameEn: "TSA",
  },
  scope: "FULL",
  buildMode: "STANDARD",
  timing: "PER_PART",
  durationMinutes: 150,
  navigationMode: "SEQUENTIAL",
  attemptsLeft: 1,
  servingStatus: "PUBLISHED",
  omittedGroups: [],
  parts: [
    {
      partCode: "TOAN",
      ord: 0,
      name: "Tư duy Toán học",
      required: true,
      choiceTiming: "NONE",
      durationMinutes: 60,
      questionCount: 40,
      maxPoints: 40,
    },
    {
      partCode: "DOC_HIEU",
      ord: 1,
      name: "Tư duy Đọc hiểu",
      required: true,
      choiceTiming: "NONE",
      durationMinutes: 30,
      questionCount: 20,
      maxPoints: 20,
    },
    {
      partCode: "KHOA_HOC",
      ord: 2,
      name: "Tư duy Khoa học / Giải quyết vấn đề",
      required: true,
      choiceTiming: "NONE",
      durationMinutes: 60,
      questionCount: 40,
      maxPoints: 40,
    },
  ],
  afterStartChoices: [],
  answerFormats: ["SINGLE_CHOICE", "MULTIPLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE", "MATCHING"],
};

type FailureScenario = "shortage-start" | "shortage-poll" | "timeout" | "generic-failed";

interface ShortagePayload {
  partName: string;
  subjectName?: string;
  rowNo?: number;
  position?: number;
}

function buildScenarioResponses(scenario: FailureScenario, firstAttemptId: string): {
  startBody: Record<string, unknown>;
  pollBody?: Record<string, unknown>;
} {
  switch (scenario) {
    case "shortage-start":
      return {
        startBody: {
          attemptId: firstAttemptId,
          state: "ABORTED",
          abortReason: "GENERATION_FAILED",
          resumed: false,
          retryable: true,
          shortage: {
            partName: "Tư duy Toán học",
            rowNo: 26,
            position: 26,
          } satisfies ShortagePayload,
        },
      };
    case "shortage-poll":
      return {
        startBody: {
          attemptId: firstAttemptId,
          state: "STARTING",
          resumed: false,
          retryable: false,
        },
        pollBody: {
          attemptId: firstAttemptId,
          state: "ABORTED",
          abortReason: "GENERATION_FAILED",
          retryable: true,
          serverNow: "2026-12-02T10:00:01Z",
          shortage: {
            partName: "Tư duy Khoa học / Giải quyết vấn đề",
            subjectName: "Hóa học",
            rowNo: 3,
          } satisfies ShortagePayload,
        },
      };
    case "timeout":
      return {
        startBody: {
          attemptId: firstAttemptId,
          state: "ABORTED",
          abortReason: "GENERATION_TIMEOUT",
          resumed: false,
          retryable: true,
        },
      };
    case "generic-failed":
      return {
        startBody: {
          attemptId: firstAttemptId,
          state: "ABORTED",
          abortReason: "GENERATION_FAILED",
          resumed: false,
          retryable: true,
        },
      };
  }
}

async function runScenarioInCell(
  page: Page,
  cell: MatrixCell,
  scenario: FailureScenario,
  scenarioIndex: number,
  testInfo: TestInfo,
): Promise<string> {
  const suffix = scenarioIndex.toString(16).padStart(2, "0");
  const firstAttemptId = `00000000-0000-4000-8000-0000000a${suffix}01`;
  const retryAttemptId = `00000000-0000-4000-8000-0000000a${suffix}02`;
  const { startBody, pollBody } = buildScenarioResponses(scenario, firstAttemptId);
  const startKeys: string[] = [];

  await page.route(`**/api/v1/me/entitlements/${MOCK_ENTITLEMENT_ID}/prepare`, async (route) => {
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(TSA_PREPARE_PAYLOAD),
    });
  });

  await page.route("**/api/v1/me/attempts", async (route) => {
    if (route.request().method() !== "POST") {
      await route.continue();
      return;
    }
    const idempotencyKey = route.request().headers()["idempotency-key"] ?? "";
    startKeys.push(idempotencyKey);
    const body =
      startKeys.length === 1
        ? startBody
        : {
            attemptId: retryAttemptId,
            state: "STARTING",
            resumed: false,
            retryable: false,
          };
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(body),
    });
  });

  await page.route("**/api/v1/me/attempts/*", async (route) => {
    if (route.request().method() !== "GET") {
      await route.continue();
      return;
    }
    const url = route.request().url();
    if (url.endsWith(`/${firstAttemptId}`) && pollBody) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify(pollBody),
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

  await page.goto(`${WEB_URL}/prepare/${MOCK_ENTITLEMENT_ID}`);
  const startBtn = page.getByRole("button", {
    name: cell.lang === "en" ? "Start exam" : "Bắt đầu bài thi",
  });
  await expect(startBtn).toBeVisible({ timeout: 20_000 });
  await startBtn.click();

  const alertName =
    cell.lang === "en" ? "Reason exam could not be prepared" : "Lý do chưa chuẩn bị được đề";
  const alertBox = page.getByRole("alert", { name: alertName });
  await expect(alertBox).toBeVisible({ timeout: 20_000 });

  const alertText = (await alertBox.innerText()).replace(/\s+/g, " ").trim();
  if (scenario === "shortage-start") {
    expect(alertText).toBe(
      cell.lang === "en"
        ? "This exam is short of questions at Tư duy Toán học · position 26. Your attempt was not deducted."
        : "Đề chưa đủ câu ở Tư duy Toán học · vị trí 26. Lượt của bạn không bị trừ.",
    );
  } else if (scenario === "shortage-poll") {
    expect(alertText).toBe(
      cell.lang === "en"
        ? "This exam is short of questions at Tư duy Khoa học / Giải quyết vấn đề · Hóa học · row 3. Your attempt was not deducted."
        : "Đề chưa đủ câu ở Tư duy Khoa học / Giải quyết vấn đề · Hóa học · dòng 3. Lượt của bạn không bị trừ.",
    );
  } else if (scenario === "timeout") {
    expect(alertText).toContain(
      cell.lang === "en"
        ? "Exam generation took longer than allowed."
        : "Tạo đề quá thời gian cho phép.",
    );
    expect(alertText).toContain(
      cell.lang === "en"
        ? "Your attempt credit has been returned, so no attempt was lost."
        : "Lượt đã được trả lại, bạn chưa mất lượt nào.",
    );
    expect(alertText).not.toMatch(/thiếu câu|chưa đủ câu|short of questions|vị trí|position/i);
  } else {
    expect(alertText).toContain(
      cell.lang === "en"
        ? "Could not generate the question set for this exam."
        : "Chưa tạo được bộ câu hỏi cho đề này.",
    );
    expect(alertText).toContain(
      cell.lang === "en"
        ? "Your attempt credit has been returned, so no attempt was lost."
        : "Lượt đã được trả lại, bạn chưa mất lượt nào.",
    );
    expect(alertText).not.toMatch(/thiếu câu|chưa đủ câu|short of questions|vị trí|position/i);
  }

  const tag = `${scenario} ${cellLabel(cell)}`;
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

  await page.screenshot({
    path: testInfo.outputPath(`tsa-start-${scenario}-${cellLabel(cell)}.png`),
    fullPage: true,
  });

  const retryBtn = page.getByRole("button", {
    name: cell.lang === "en" ? "Try again" : "Thử lại",
  });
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

const MOBILE_MATRIX_CELLS = matrixCells().filter((cell) => cell.width === 390);

test.describe("Màn chuẩn bị TSA khi bắt đầu lượt thất bại (R-11, AC-57, AC-6)", () => {
  test.setTimeout(120_000);

  let browser: Browser;
  let studentCookies: SessionCookies;

  test.beforeAll(async () => {
    const account = await createVerifiedAccount("tsa.start.fail");
    studentCookies = account.cookies;
    browser = await launchMatrixBrowser();
  });

  test.afterAll(async () => {
    await browser?.close();
  });

  for (const cell of MOBILE_MATRIX_CELLS) {
    test(`390px ${cellLabel(cell)}: 3 thông điệp tách biệt, nhãn start & poll, tương phản >= 4.5 và nút thử lại`, async (
      _fixtures,
      testInfo,
    ) => {
      const context = await openMatrixContext(browser, cell, WEB_URL);
      await context.addCookies(studentCookies);
      await applyMatrixCookies(context, cell, WEB_URL);

      try {
        const scenarios: FailureScenario[] = [
          "shortage-start",
          "shortage-poll",
          "timeout",
          "generic-failed",
        ];
        const messagesByScenario: Partial<Record<FailureScenario, string>> = {};

        for (const [index, scenario] of scenarios.entries()) {
          const page = await context.newPage();
          page.setDefaultTimeout(20_000);
          await page.emulateMedia({ reducedMotion: "reduce" });
          try {
            messagesByScenario[scenario] = await runScenarioInCell(
              page,
              cell,
              scenario,
              index + 1,
              testInfo,
            );
          } finally {
            await page.close();
          }
        }

        const distinctTriplet = [
          messagesByScenario["shortage-start"],
          messagesByScenario.timeout,
          messagesByScenario["generic-failed"],
        ];
        expect(new Set(distinctTriplet).size).toBe(3);
      } finally {
        await context.close();
      }
    });
  }
});
