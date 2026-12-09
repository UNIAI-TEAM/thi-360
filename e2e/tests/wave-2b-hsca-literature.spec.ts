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
  saveStructureInUi,
  SCENARIO_TIMEOUT_MS,
  writingOmittedSwitch,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/**
 * Nghiệm thu bổ sung H-SCA/V-SAT: H-SCA Ngữ văn (cập nhật theo UNI-3060 / 1769).
 * Bài cả môn mặc định có 20 câu Đọc hiểu (ba chùm 5 + 7 + 8) và hai phần Viết mặc định tạm bỏ qua (`omitted`).
 * Công tắc "Tạm bỏ qua" luôn gạt được (không còn khóa mẫu), bật lại nhóm Viết không bị chặn bởi mã khóa, và ở bước 1
 * phạm vi "Theo phần" chào đầy đủ cả ba phần.
 */
test("H-SCA Ngữ văn: công bố bài Đọc hiểu; phần Viết gạt Tạm bỏ qua tự do", async ({ context, page }) => {
  await loginAdmin(context, "vi");

  const id = await createExamInUi(page, {
    kind: "HSCA",
    scope: "SUBJECT",
    scopeLabel: /^Theo môn/,
    subject: "VAN",
    // Mẫu để trống thời lượng (Q-35): nhập khi tạo.
    overview: { durationMinutes: 90 },
    code: examCode("W2B-HSCA-VAN"),
    name: "H-SCA Ngữ văn nghiệm thu 2B",
  });
  const admin = await adminApi();

  const exam = await getExam(admin, id);
  expect(exam.templateCode).toBe("HSCA_SUBJECT_VAN");
  expect(exam.questionCount).toBe(20);
  expect(exam.maxScore).toBe(20);
  expect(exam.durationMinutes).toBe(90);
  expect(exam.timing).toBe("SHARED");

  // Cấu trúc: Đọc hiểu 5 + 7 + 8 câu; hai phần Viết 0 câu, mỗi phần một nhóm Tự luận mặc định tạm bỏ qua.
  const structure = await getStructure(admin, id);
  expect(structure.parts.map((part) => [part.name, part.questionCount])).toEqual([
    ["Phần 1 · Đọc hiểu", 20],
    ["Phần 2 · Viết đoạn văn", 0],
    ["Phần 3 · Viết bài văn", 0],
  ]);
  const reading = allSections(structure).flatMap((section) => section.blocks ?? []).filter((block) => block.omitted !== true);
  expect(reading.map((block) => block.questionCount)).toEqual([5, 7, 8]);
  const writing = allSections(structure)
    .flatMap((section) => section.blocks ?? [])
    .filter((block) => block.questionType === "ESSAY");
  expect(writing.map((block) => block.omitted)).toEqual([true, true]);
  await expectStructureQuestions(page, /^20(\D|$)/);

  // Mỗi nhóm Viết mở ra ở trạng thái "Tạm bỏ qua" bật sẵn và gạt được tự do (UNI-3060 / 1769).
  for (const block of writing) {
    await openBlockInUi(page, id, block.id!, block.name);
    const omit = writingOmittedSwitch(page);
    await expect(omit).toBeVisible();
    await expect(omit).toBeEnabled();
    await expect(omit).toBeChecked();
  }

  // Bật lại nhóm Viết đầu tiên trong giao diện, lưu thành công và kiểm tra không báo lỗi khóa theo mẫu.
  await openBlockInUi(page, id, writing[0]!.id!, writing[0]!.name);
  await writingOmittedSwitch(page).click();
  await expect(writingOmittedSwitch(page)).not.toBeChecked();
  await saveStructureInUi(page, id);
  const reenabledCheck = await continueToReviewInUi(page, id);
  expect(collectIssues(reenabledCheck).map((issue) => issue.code)).not.toContain("OMITTED_BLOCK_LOCKED");

  // Trả nhóm Viết về tạm bỏ qua rồi đổi tên nhóm Đọc hiểu đầu tiên, kiểm tra đạt, sinh thử và công bố.
  await openBlockInUi(page, id, writing[0]!.id!, writing[0]!.name);
  await writingOmittedSwitch(page).click();
  await expect(writingOmittedSwitch(page)).toBeChecked();
  await saveStructureInUi(page, id);
  await renameFirstBlockAndSaveInUi(page, admin, id);

  await page.goto(`${ADMIN_URL}/exams/${id}/structure`);
  await expectStructureQuestions(page, /^20(\D|$)/);
  const fixed = await continueToReviewInUi(page, id);
  expect(fixed.status, `lỗi chặn: ${blockingCodes(fixed).join(", ")}`).toBe("VALID");
  await expectValidPaths(page, 1, 1);

  // Sinh thử: 20 câu · 20 điểm, tất cả ở phần Đọc hiểu; Viết không vào đề.
  const { request, result, panel } = await generateInUi(page, id);
  expect(request.target).toEqual({ kind: "EXAM" });
  const questions = expectWellFormedPaper(result);
  expect(result.paper.totalQuestions).toBe(20);
  expect(result.paper.totalPoints).toBe(20);
  expect(countBySubject(result)).toEqual({ VAN: 20 });
  expect(questions.every((question) => question.partIndex === 0), "có câu ngoài phần Đọc hiểu").toBe(true);
  await expect(panel.getByText(/^20 câu · 20 điểm · 90 phút/)).toBeVisible();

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
