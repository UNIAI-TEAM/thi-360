import { expect, test } from "@playwright/test";
import { adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  blockingCodes,
  collectIssues,
  continueToReviewInUi,
  countBySubject,
  createExamInUi,
  examCode,
  expectStructureQuestions,
  expectValidPaths,
  expectWellFormedPaper,
  generateInUi,
  getExam,
  renameFirstBlockAndSaveInUi,
  SCENARIO_TIMEOUT_MS,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/**
 * Nghiệm thu SP2E Ngữ văn theo môn, mẫu mặc định "Đề minh họa cũ" (SP2E_VAN_OLD, cập nhật theo UNI-3223 R-15):
 * Đọc hiểu 30 câu (6 điểm) + Viết 1 câu tự luận (4 điểm), tổng 31 câu, thang 10 điểm, có cảnh báo chấm tay.
 */
test("SP2E Ngữ văn theo môn, mẫu mặc định: 31 câu, thang 10 điểm, có cảnh báo chấm tay", async ({ context, page }) => {
  await loginAdmin(context, "vi");
  const id = await createExamInUi(page, {
    kind: "SP2E",
    scope: "SUBJECT",
    subject: "VAN",
    code: examCode("W2B-SP2E-VAN"),
    name: "SP2E Ngữ văn nghiệm thu 2B",
    overview: { durationMinutes: 60 },
  });
  const admin = await adminApi();
  const exam = await getExam(admin, id);
  expect(exam.templateCode).toBe("SP2E_VAN_OLD");
  expect(exam.questionCount).toBe(31);
  expect(exam.maxScore).toBe(10);

  await expectStructureQuestions(page, /^31(\D|$)/);
  await renameFirstBlockAndSaveInUi(page, admin, id);

  const check = await continueToReviewInUi(page, id);
  expect(check.status, `lỗi chặn: ${blockingCodes(check).join(", ")}`).toBe("VALID");
  expect(collectIssues(check).map((issue) => issue.code)).toContain("MANUAL_GRADING_REQUIRED");

  await expectValidPaths(page, 1, 1);

  const { result, panel } = await generateInUi(page, id);
  expectWellFormedPaper(result);
  expect(result.paper.totalQuestions).toBe(31);
  expect(result.paper.totalPoints).toBeCloseTo(10, 5);
  expect(result.paper.hasManualGrading).toBe(true);
  expect(countBySubject(result)).toEqual({ VAN: 31 });
  expect(result.paper.parts.flatMap((part) => part.blocks ?? []).filter((block) => block.manualGrading)).toHaveLength(1);
  await expect(panel.getByText(/^31 câu · 10 điểm/)).toBeVisible();
});
