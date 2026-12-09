import { expect, test } from "@playwright/test";
import { adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  collectIssues,
  continueToReviewInUi,
  createExamInUi,
  examCode,
  expectStructureQuestions,
  getExam,
  getStructure,
  renameFirstBlockAndSaveInUi,
  SCENARIO_TIMEOUT_MS,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/**
 * THPTQG Ngữ văn (cập nhật theo UNI-3060 / 1769): không còn khóa công bố theo mẫu (`TEMPLATE_NOT_PUBLISHABLE`),
 * bước 1 không hiện cảnh báo chỉ lưu nháp, lưu cấu trúc và kiểm tra bình thường.
 */
test("THPTQG Ngữ văn: tạo, lưu được và kiểm tra không còn báo khóa mẫu chưa công bố được", async ({ context, page }) => {
  await loginAdmin(context, "vi");

  const id = await createExamInUi(page, {
    kind: "THPTQG",
    scope: "SUBJECT",
    subject: "VAN",
    code: examCode("W2B-TQG-VAN"),
    name: "THPTQG Ngữ văn nghiệm thu 2B",
  });
  const admin = await adminApi();
  const exam = await getExam(admin, id);
  expect(exam.templateCode).toBe("THPTQG_LITERATURE_2025");
  expect(exam.questionCount).toBe(7);
  expect(exam.maxScore).toBe(10);

  // Bước 2: lưu thành công (PUT 200 ở giao diện) và cấu trúc giữ nguyên: một phần, 7 câu.
  await expectStructureQuestions(page, /^7(\D|$)/);
  await renameFirstBlockAndSaveInUi(page, admin, id);
  const saved = await getStructure(admin, id);
  expect(saved.parts).toHaveLength(1);
  expect(saved.parts[0]!.questionCount).toBe(7);

  // Kiểm tra: không còn mã lỗi TEMPLATE_NOT_PUBLISHABLE.
  const check = await continueToReviewInUi(page, id);
  expect(collectIssues(check).map((issue) => issue.code)).not.toContain("TEMPLATE_NOT_PUBLISHABLE");
});
