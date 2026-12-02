import { expect, test, type Browser, type BrowserContext, type Page } from "@playwright/test";
import { WEB_URL, createVerifiedAccount, type SessionCookies } from "./helpers/mail";
import {
  applyMatrixCookies,
  cellLabel,
  expectMatrixClean,
  launchMatrixBrowser,
  matrixCells,
  openMatrixContext,
  type MatrixCell,
  type MatrixLang,
} from "./helpers/visual-matrix";

test.setTimeout(120_000);

const MOCK_TSA_ATTEMPT_ID = "00000000-0000-4000-8000-0000000075a1";
const MOCK_TSA_EXAM_ID = "00000000-0000-4000-8000-00000000e75a";

const TSA_SCORING_PRESENTATION = {
  wholeItem: ["TRUE_FALSE", "MATCHING"],
  matchingLabel: "DRAG_DROP",
} as const;

let browser: Browser;
let studentCookies: SessionCookies;

async function openCell(
  cell: MatrixCell,
  accountCookies: SessionCookies,
): Promise<{ context: BrowserContext; page: Page }> {
  const context = await openMatrixContext(browser, cell, WEB_URL);
  await context.addCookies(accountCookies);
  await applyMatrixCookies(context, cell, WEB_URL);
  const page = await context.newPage();
  page.setDefaultTimeout(20_000);
  await page.emulateMedia({ reducedMotion: "reduce" });
  return { context, page };
}

async function ensureActivePlayerSession(page: Page, lang: MatrixLang): Promise<void> {
  const readyAction = page.getByRole("button", {
    name: lang === "en" ? /^(Submit exam|Finish section)$/ : /^(Nộp bài|Hoàn thành phần)$/,
  });
  await expect(readyAction.and(page.locator(":enabled"))).toBeVisible({ timeout: 25_000 });
}

function makeTsaStateFixture() {
  const nowMs = Date.now();
  const serverNow = new Date(nowMs).toISOString();
  const deadlineAt = new Date(nowMs + 60 * 60_000).toISOString();

  return {
    attemptId: MOCK_TSA_ATTEMPT_ID,
    attemptNo: 1,
    examId: MOCK_TSA_EXAM_ID,
    examKindCode: "TSA",
    examName: "Đánh giá tư duy TSA · Đề minh họa",
    examVersionNo: 1,
    scope: "FULL",
    state: "IN_PROGRESS",
    timing: "PER_PART",
    navigationMode: "SEQUENTIAL",
    serverNow,
    scoringPresentation: TSA_SCORING_PRESENTATION,
    parts: [
      {
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        partName: "Tư duy Toán học",
        ord: 1,
        state: "OPEN",
        durationMinutes: 60,
        deadlineAt,
        questionCount: 4,
        items: [
          {
            itemId: "tsa-st-tf-1",
            displayNo: 1,
            unitCount: 1,
            points: 1,
            questionType: "TRUE_FALSE",
            content: "<p>Xét các khẳng định về hàm số $f(x) = x^2 - 4x + 3$ trên $\\mathbb{R}$.</p>",
            questionBody: {
              type: "TRUE_FALSE",
              statements: [
                { id: "tf-1-a", content: "<p>Đồ thị hàm số có đỉnh $I(2; -1)$.</p>" },
                { id: "tf-1-b", content: "<p>Hàm số đồng biến trên khoảng $(2; +\\infty)$.</p>" },
                { id: "tf-1-c", content: "<p>Phương trình $f(x) = 0$ có hai nghiệm phân biệt.</p>" },
                { id: "tf-1-d", content: "<p>Giá trị lớn nhất của $f(x)$ trên $[0; 3]$ là $0$.</p>" },
              ],
            },
          },
          {
            itemId: "tsa-st-match-2",
            displayNo: 2,
            unitCount: 1,
            points: 1,
            questionType: "MATCHING",
            content: "<p>Kéo biểu thức ở khay thả vào đúng tính chất tương ứng.</p>",
            optionOrder: ["r2", "r1", "r3", "r4"],
            questionBody: {
              type: "MATCHING",
              reuseRight: false,
              left: [
                { id: "l1", content: "<p>Tổng các nghiệm của $x^2 - 5x + 6 = 0$</p>" },
                { id: "l2", content: "<p>Tích các nghiệm của $x^2 - 5x + 6 = 0$</p>" },
                { id: "l3", content: "<p>Đạo hàm cấp một của $x^3$ tại $x = 1$</p>" },
              ],
              right: [
                { id: "r1", content: "<p>5</p>" },
                { id: "r2", content: "<p>6</p>" },
                { id: "r3", content: "<p>3</p>" },
                { id: "r4", content: "<p>2</p>" },
              ],
            },
          },
          {
            itemId: "tsa-st-set",
            displayNo: 3,
            unitCount: 2,
            points: 2,
            questionType: "QUESTION_SET",
            questionBody: {
              type: "QUESTION_SET",
              passage: "<p>Cho hình chóp $S.ABCD$ có đáy là hình vuông cạnh $a$ và $SA \\perp (ABCD)$.</p>",
            },
          },
          {
            itemId: "tsa-st-set-tf",
            parentItemId: "tsa-st-set",
            displayNo: 3,
            unitCount: 1,
            points: 1,
            questionType: "TRUE_FALSE",
            content: "<p>Đánh giá tính đúng sai của các quan hệ vuông góc sau:</p>",
            questionBody: {
              type: "TRUE_FALSE",
              statements: [
                { id: "stf-a", content: "<p>$BC \\perp (SAB)$</p>" },
                { id: "stf-b", content: "<p>$BD \\perp (SAC)$</p>" },
                { id: "stf-c", content: "<p>$CD \\perp SD$</p>" },
              ],
            },
          },
          {
            itemId: "tsa-st-set-match",
            parentItemId: "tsa-st-set",
            displayNo: 4,
            unitCount: 1,
            points: 1,
            questionType: "MATCHING",
            content: "<p>Ghép mỗi đại lượng hình học với biểu thức đúng.</p>",
            optionOrder: ["sr1", "sr2", "sr3"],
            questionBody: {
              type: "MATCHING",
              reuseRight: false,
              left: [
                { id: "sl1", content: "<p>Diện tích đáy $ABCD$</p>" },
                { id: "sl2", content: "<p>Độ dài đường chéo $AC$</p>" },
              ],
              right: [
                { id: "sr1", content: "<p>$a^2$</p>" },
                { id: "sr2", content: "<p>$a\\sqrt{2}$</p>" },
                { id: "sr3", content: "<p>$a^3$</p>" },
              ],
            },
          },
        ],
      },
      {
        partId: "part-tsa-reading",
        partCode: "TSA_READING",
        partName: "Tư duy Đọc hiểu",
        ord: 2,
        state: "PENDING",
        durationMinutes: 30,
        questionCount: 20,
      },
      {
        partId: "part-tsa-science",
        partCode: "TSA_SCIENCE",
        partName: "Tư duy Khoa học",
        ord: 3,
        state: "PENDING",
        durationMinutes: 60,
        questionCount: 40,
      },
    ],
  };
}

function makeTsaResultFixture() {
  return {
    attemptId: MOCK_TSA_ATTEMPT_ID,
    attemptNo: 1,
    examId: MOCK_TSA_EXAM_ID,
    examVersionNo: 1,
    examName: "Đánh giá tư duy TSA · Đề minh họa",
    examCode: "TSA-VISUAL-01",
    examKindCode: "TSA",
    scope: "FULL",
    state: "SCORED",
    resultView: "FULL_SOLUTION",
    reviewAvailable: true,
    startedAt: "2026-12-01T08:00:00.000Z",
    finishedAt: "2026-12-01T09:10:00.000Z",
    gradedAt: "2026-12-01T09:10:05.000Z",
    endReason: "SUBMITTED",
    rawScore: 2,
    displayScore: 2,
    rawMaxScore: 4,
    scoringPresentation: TSA_SCORING_PRESENTATION,
    statistics: {
      correctCount: 2,
      partialCount: 0,
      wrongCount: 2,
      blankCount: 0,
      pendingReviewCount: 0,
      totalCount: 4,
    },
    parts: [
      {
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        partName: "Tư duy Toán học",
        ord: 1,
        score: 2,
        maxScore: 4,
        pendingReview: false,
        skipped: false,
      },
    ],
  };
}

function makeTsaReviewFixture() {
  return {
    attemptId: MOCK_TSA_ATTEMPT_ID,
    state: "SCORED",
    resultView: "FULL_SOLUTION",
    selectedPartCode: "TSA_MATH",
    scoringPresentation: TSA_SCORING_PRESENTATION,
    parts: [
      {
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        partName: "Tư duy Toán học",
        ord: 1,
        score: 2,
        maxScore: 4,
        state: "CLOSED",
      },
      {
        partId: "part-tsa-reading",
        partCode: "TSA_READING",
        partName: "Tư duy Đọc hiểu",
        ord: 2,
        score: 0,
        maxScore: 20,
        state: "CLOSED",
      },
    ],
    items: [
      {
        itemId: "tsa-ri-tf",
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        parentItemId: null,
        displayNo: 1,
        ord: 1,
        unitCount: 1,
        questionType: "TRUE_FALSE",
        content: "<p>Xét các khẳng định về hàm số $f(x) = x^2 - 4x + 3$ trên $\\mathbb{R}$.</p>",
        attachments: [],
        body: {
          statements: [
            { id: "tf-1-a", content: "<p>Đỉnh $I(2; -1)$.</p>" },
            { id: "tf-1-b", content: "<p>Đồng biến trên $(2; +\\infty)$.</p>" },
            { id: "tf-1-c", content: "<p>Có hai nghiệm phân biệt.</p>" },
            { id: "tf-1-d", content: "<p>Giá trị lớn nhất trên $[0; 3]$ là $0$.</p>" },
          ],
        },
        studentAnswer: {
          type: "TRUE_FALSE",
          statements: {
            "tf-1-a": true,
            "tf-1-b": true,
            "tf-1-c": false,
          },
        },
        pointsMax: 1,
        earnedPoints: 0,
        outcome: "WRONG",
        flagged: false,
        gradingDetail: {
          itemType: "TRUE_FALSE",
          matchedCount: 2,
          statementCount: 4,
          statementResults: [
            { id: "tf-1-a", answered: true, matched: true },
            { id: "tf-1-b", answered: true, matched: true },
            { id: "tf-1-c", answered: true, matched: false },
            { id: "tf-1-d", answered: false, matched: false },
          ],
        },
        expectedAnswer: {
          trueFalseKeys: [
            { statementId: "tf-1-a", expected: true },
            { statementId: "tf-1-b", expected: true },
            { statementId: "tf-1-c", expected: true },
            { statementId: "tf-1-d", expected: false },
          ],
        },
      },
      {
        itemId: "tsa-ri-match",
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        parentItemId: null,
        displayNo: 2,
        ord: 2,
        unitCount: 1,
        questionType: "MATCHING",
        content: "<p>Kéo biểu thức vào đúng tính chất tương ứng.</p>",
        attachments: [],
        optionOrder: ["r2", "r1", "r3", "r4"],
        body: {
          reuseRight: false,
          left: [
            { id: "l1", content: "<p>Tổng hai nghiệm của $x^2 - 5x + 6 = 0$</p>" },
            { id: "l2", content: "<p>Tích hai nghiệm của $x^2 - 5x + 6 = 0$</p>" },
            { id: "l3", content: "<p>Đạo hàm của $x^3$ tại $x = 1$</p>" },
          ],
          right: [
            { id: "r1", content: "<p>5</p>" },
            { id: "r2", content: "<p>6</p>" },
            { id: "r3", content: "<p>3</p>" },
            { id: "r4", content: "<p>2</p>" },
          ],
        },
        studentAnswer: {
          type: "MATCHING",
          pairs: { l1: "r1", l2: "r2", l3: "r3" },
        },
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT",
        flagged: false,
        gradingDetail: {
          itemType: "MATCHING",
          reuseRight: false,
          pairCount: 3,
          matchedCount: 3,
          pairResults: [
            { leftId: "l1", matched: true },
            { leftId: "l2", matched: true },
            { leftId: "l3", matched: true },
          ],
        },
        expectedAnswer: {
          matchingKeys: [
            { leftId: "l1", rightId: "r1" },
            { leftId: "l2", rightId: "r2" },
            { leftId: "l3", rightId: "r3" },
          ],
        },
      },
      {
        itemId: "tsa-ri-set",
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        parentItemId: null,
        displayNo: 3,
        ord: 3,
        unitCount: 2,
        questionType: "QUESTION_SET",
        pointsMax: 2,
        earnedPoints: 1,
        outcome: "PARTIAL",
        body: {
          passage: "<p>Cho hình chóp $S.ABCD$ có đáy là hình vuông cạnh $a$ và $SA \\perp (ABCD)$.</p>",
        },
      },
      {
        itemId: "tsa-ri-set-tf",
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        parentItemId: "tsa-ri-set",
        displayNo: 3,
        ord: 3,
        unitCount: 1,
        questionType: "TRUE_FALSE",
        content: "<p>Đánh giá tính đúng sai của các quan hệ vuông góc sau:</p>",
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT",
        body: {
          statements: [
            { id: "stf-a", content: "<p>$BC \\perp (SAB)$</p>" },
            { id: "stf-b", content: "<p>$BD \\perp (SAC)$</p>" },
            { id: "stf-c", content: "<p>$CD \\perp SD$</p>" },
          ],
        },
        studentAnswer: {
          type: "TRUE_FALSE",
          statements: { "stf-a": true, "stf-b": true, "stf-c": false },
        },
        gradingDetail: {
          itemType: "TRUE_FALSE",
          matchedCount: 3,
          statementCount: 3,
          statementResults: [
            { id: "stf-a", answered: true, matched: true },
            { id: "stf-b", answered: true, matched: true },
            { id: "stf-c", answered: true, matched: true },
          ],
        },
        expectedAnswer: {
          trueFalseKeys: [
            { statementId: "stf-a", expected: true },
            { statementId: "stf-b", expected: true },
            { statementId: "stf-c", expected: false },
          ],
        },
      },
      {
        itemId: "tsa-ri-set-match",
        partId: "part-tsa-math",
        partCode: "TSA_MATH",
        parentItemId: "tsa-ri-set",
        displayNo: 4,
        ord: 4,
        unitCount: 1,
        questionType: "MATCHING",
        content: "<p>Ghép mỗi đại lượng hình học với biểu thức đúng.</p>",
        pointsMax: 1,
        earnedPoints: 0,
        outcome: "WRONG",
        optionOrder: ["sr1", "sr2", "sr3"],
        body: {
          reuseRight: false,
          left: [
            { id: "sl1", content: "<p>Diện tích đáy $ABCD$</p>" },
            { id: "sl2", content: "<p>Độ dài đường chéo $AC$</p>" },
          ],
          right: [
            { id: "sr1", content: "<p>$a^2$</p>" },
            { id: "sr2", content: "<p>$a\\sqrt{2}$</p>" },
            { id: "sr3", content: "<p>$a^3$</p>" },
          ],
        },
        studentAnswer: {
          type: "MATCHING",
          pairs: { sl1: "sr3" },
        },
        gradingDetail: {
          itemType: "MATCHING",
          reuseRight: false,
          pairCount: 2,
          matchedCount: 0,
          pairResults: [
            { leftId: "sl1", matched: false },
            { leftId: "sl2", matched: false },
          ],
        },
        expectedAnswer: {
          matchingKeys: [
            { leftId: "sl1", rightId: "sr1" },
            { leftId: "sl2", rightId: "sr2" },
          ],
        },
      },
    ],
  };
}

async function installTsaAttemptRoutes(page: Page): Promise<void> {
  const attemptPattern = new RegExp(`/api/v1/me/attempts/${MOCK_TSA_ATTEMPT_ID}(?:/[^?]*)?(?:\\?.*)?$`);
  await page.route(attemptPattern, async (route) => {
    const request = route.request();
    const url = request.url();
    const method = request.method();
    const serverNow = new Date().toISOString();

    if (method === "POST" && url.endsWith("/session")) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ sessionId: "tsa-visual-sess-1", serverNow }),
      });
      return;
    }
    if (method === "POST" && url.endsWith("/heartbeat")) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ serverNow, state: "IN_PROGRESS" }),
      });
      return;
    }
    if (method === "PUT" && url.endsWith("/answers")) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify({ results: [], serverNow }),
      });
      return;
    }
    if (method === "GET" && url.endsWith("/result")) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify(makeTsaResultFixture()),
      });
      return;
    }
    if (method === "GET" && url.endsWith("/review")) {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify(makeTsaReviewFixture()),
      });
      return;
    }
    if (method === "GET") {
      await route.fulfill({
        status: 200,
        contentType: "application/json",
        body: JSON.stringify(makeTsaStateFixture()),
      });
      return;
    }
    await route.continue();
  });
}

test.describe("Ma trận giao diện TSA (AC-5: làm bài và xem lại × 8 ô)", () => {
  test.beforeAll(async () => {
    browser = await launchMatrixBrowser();
    const account = await createVerifiedAccount("vistsa");
    studentCookies = account.cookies;
  });

  test.afterAll(async () => {
    await browser?.close();
  });

  for (const cell of matrixCells()) {
    test(`AC-5 ô ${cellLabel(cell)}: màn làm bài và xem lại TSA sạch tràn ngang, tương phản, ngôn ngữ và theme`, async () => {
      const strictOverflowOpts = { elementOverflow: { allowAccessibleScroller: true } } as const;
      const playerOverflowOpts = {
        elementOverflow: {
          allowAccessibleScroller: true,
          ignore: "pre,input,textarea,select,.katex-display,nav.overflow-x-auto",
        },
      } as const;

      const dragLabel = cell.lang === "en" ? "Drag and drop" : "Kéo thả";
      const wholeItemNote =
        cell.lang === "en"
          ? "Full credit only when every part is correct"
          : "Đúng trọn câu mới được điểm";
      const pointsCol = cell.lang === "en" ? "Points" : "Điểm";

      const { context, page } = await openCell(cell, studentCookies);
      try {
        await installTsaAttemptRoutes(page);

        await page.goto(`${WEB_URL}/attempts/${MOCK_TSA_ATTEMPT_ID}`);
        await ensureActivePlayerSession(page, cell.lang);
        await expect(page.locator("[data-matching-slot]").first()).toBeVisible({ timeout: 20_000 });
        await expect(page.getByText(dragLabel, { exact: true }).first()).toBeVisible();
        await expect(page.getByText(wholeItemNote, { exact: true }).first()).toBeVisible();
        await expectMatrixClean(page, "tsa-player", cell, playerOverflowOpts);

        await page.goto(`${WEB_URL}/attempts/${MOCK_TSA_ATTEMPT_ID}/review`);
        await expect(page.locator("#review-item-tsa-ri-tf")).toBeVisible({ timeout: 20_000 });
        await expect(page.locator("#review-item-tsa-ri-match")).toBeVisible({ timeout: 20_000 });
        await expect(page.getByText(dragLabel, { exact: true }).first()).toBeVisible();
        await expect(page.getByText(wholeItemNote, { exact: true }).first()).toBeVisible();
        await expect(page.getByRole("columnheader", { name: pointsCol })).toHaveCount(0);
        await expectMatrixClean(page, "tsa-review", cell, strictOverflowOpts);
      } finally {
        await context.close();
      }
    });
  }
});
