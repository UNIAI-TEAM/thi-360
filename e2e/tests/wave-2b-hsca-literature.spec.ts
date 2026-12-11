import { expect, test } from "@playwright/test";
import { ADMIN_URL, adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  allSections,
  blockingCodes,
  collectIssues,
  continueToReviewInUi,
  countBySubject,
  createExamInUi,
  examCode,
  expectStructureQuestions,
  expectValidPaths,
  expectWellFormedPaper,
  fillExamStep1InUi,
  generateInUi,
  getExam,
  getStructure,
  openBlockInUi,
  publishInUi,
  renameFirstBlockAndSaveInUi,
  SCENARIO_TIMEOUT_MS,
  setMaxScoreInGeneralTab,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/**
 * Nghiệm thu H-SCA Ngữ văn (cập nhật theo UNI-3223 R-15):
 * Bài cả môn có 20 câu Đọc hiểu (ba chùm 5 + 7 + 8) và hai phần Viết tự luận nằm trong đề (mỗi phần 1 câu, mặc định 1 điểm).
 * Không còn công tắc "Tạm bỏ qua"; bước 1 phạm vi "Theo phần" chào đầy đủ cả ba phần.
 */
test("H-SCA Ngữ văn: phần Viết nằm trong đề, không còn công tắc Tạm bỏ qua, sinh thử và công bố", async ({ context, page }) => {
  await loginAdmin(context, "vi");

  const id = await createExamInUi(page, {
    kind: "HSCA",
    scope: "SUBJECT",
    scopeLabel: /^Theo môn/,
    subject: "VAN",
    overview: { durationMinutes: 90 },
    code: examCode("W2B-HSCA-VAN"),
    name: "H-SCA Ngữ văn nghiệm thu 2B",
  });
  const admin = await adminApi();

  const exam = await getExam(admin, id);
  expect(exam.templateCode).toBe("HSCA_SUBJECT_VAN");
  expect(exam.questionCount).toBe(22);
  expect(exam.maxScore).toBe(20);
  expect(exam.durationMinutes).toBe(90);
  expect(exam.timing).toBe("SHARED");

  // Cấu trúc: Đọc hiểu 5 + 7 + 8 câu; hai phần Viết mỗi phần 1 câu Tự luận nằm trong đề.
  const structure = await getStructure(admin, id);
  expect(structure.parts.map((part) => [part.name, part.questionCount])).toEqual([
    ["Phần 1 · Đọc hiểu", 20],
    ["Phần 2 · Viết đoạn văn", 1],
    ["Phần 3 · Viết bài văn", 1],
  ]);
  const reading = allSections(structure).flatMap((section) => section.blocks ?? []).filter((block) => block.questionType !== "ESSAY");
  expect(reading.map((block) => block.questionCount)).toEqual([5, 7, 8]);
  const writing = allSections(structure)
    .flatMap((section) => section.blocks ?? [])
    .filter((block) => block.questionType === "ESSAY");
  expect(writing).toHaveLength(2);
  await expectStructureQuestions(page, /^22(\D|$)/);

  // Mỗi nhóm Viết không còn công tắc "Tạm bỏ qua".
  for (const block of writing) {
    await openBlockInUi(page, id, block.id!, block.name);
    await expect(page.getByRole("switch", { name: "Tạm bỏ qua" })).toHaveCount(0);
  }

  // Đặt thang 22 khớp 20 Đọc hiểu + 2 Tự luận (mặc định 1 điểm/câu), đổi tên nhóm Đọc hiểu đầu tiên, kiểm tra, sinh thử và công bố.
  await setMaxScoreInGeneralTab(page, admin, id, 22);
  await renameFirstBlockAndSaveInUi(page, admin, id);

  await page.goto(`${ADMIN_URL}/exams/${id}/structure`);
  await expectStructureQuestions(page, /^22(\D|$)/);
  const fixed = await continueToReviewInUi(page, id);
  expect(fixed.status, `lỗi chặn: ${blockingCodes(fixed).join(", ")}`).toBe("VALID");
  expect(collectIssues(fixed).map((issue) => issue.code)).toContain("MANUAL_GRADING_REQUIRED");
  await expectValidPaths(page, 1, 1);

  const { request, result, panel } = await generateInUi(page, id);
  expect(request.target).toEqual({ kind: "EXAM" });
  expectWellFormedPaper(result);
  expect(result.paper.totalQuestions).toBe(22);
  expect(result.paper.totalPoints).toBe(22);
  expect(result.paper.hasManualGrading).toBe(true);
  expect(countBySubject(result)).toEqual({ VAN: 22 });
  await expect(panel.getByText(/^22 câu · 22 điểm · 90 phút/)).toBeVisible();

  const published = await publishInUi(page, id);
  expect(published.version).toBe(1);
  expect((await getExam(admin, id)).servingVersion).toBe(1);
});

test("H-SCA Ngữ văn theo phần: chào đầy đủ cả ba phần kể cả phần Viết (UNI-3060 / 1769)", async ({ context, page }) => {
  await loginAdmin(context, "vi");

  // Bước 1 đến hết bảng tổng quan; không bấm "Lưu và tiếp tục" vì chỉ xét danh sách phần.
  await fillExamStep1InUi(page, {
    kind: "HSCA",
    scope: "SUBJECT",
    scopeLabel: /^Theo phần/,
    subject: "VAN",
    part: /Đọc hiểu/,
    overview: { durationMinutes: 45 },
    code: examCode("W2B-HSCA-VANP"),
    name: "H-SCA Ngữ văn theo phần nghiệm thu 2B",
  });
  const parts = page.getByRole("group", { name: /^Phần thi/ });
  await expect(parts.getByRole("checkbox")).toHaveCount(3);
  await expect(parts.getByRole("checkbox", { name: /Đọc hiểu/ })).toBeChecked();
  await expect(parts.getByRole("checkbox", { name: /Viết đoạn/ })).toBeEnabled();
  await expect(parts.getByRole("checkbox", { name: /Viết bài/ })).toBeEnabled();
  await expect(page.getByText("Phần viết chưa có trong V1 nên không chọn được.")).toHaveCount(0);
});
