import { expect, test } from "@playwright/test";
import { adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  allSections,
  blockingCodes,
  collectIssues,
  continueToReviewInUi,
  createExamInUi,
  examCode,
  expectStructureQuestions,
  fillExamStep1InUi,
  getExam,
  getStructure,
  getStructureSummary,
  openBlockInUi,
  partCardNames,
  renameFirstBlockAndSaveInUi,
  SCENARIO_TIMEOUT_MS,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/**
 * Nghiệm thu V-SAT Ngữ văn (cập nhật theo UNI-3223 R-15):
 * Mẫu có Phần I-III (20 câu, 62 lệnh, 120 điểm) và Phần IV Viết nằm trong đề (1 câu tự luận, 30 điểm), thang 150.
 * Không còn công tắc "Tạm bỏ qua"; kiểm tra đạt với cảnh báo MANUAL_GRADING_REQUIRED.
 */
test("V-SAT Ngữ văn: phần Viết nằm trong đề (21 câu, thang 150) và không còn công tắc Tạm bỏ qua", async ({ context, page }) => {
  await loginAdmin(context, "vi");

  const id = await createExamInUi(page, {
    kind: "VSAT",
    scope: "SUBJECT",
    scopeLabel: /^Cả môn/,
    subject: "VAN",
    overview: { durationMinutes: 60 },
    code: examCode("W2B-VSAT-VAN"),
    name: "V-SAT Ngữ văn thang 150 nghiệm thu 2B",
  });
  const admin = await adminApi();

  const exam = await getExam(admin, id);
  expect(exam.templateCode).toBe("VSAT_SUBJECT_VAN");
  expect(exam.questionCount).toBe(21);
  expect(exam.maxScore).toBe(150);
  expect(exam.durationMinutes).toBe(60);

  // Cấu trúc: Phần I-III như mẫu, Phần IV Viết 1 câu Tự luận 30 điểm nằm trong đề.
  const structure = await getStructure(admin, id);
  expect(structure.parts.map((part) => [part.name, part.questionCount])).toEqual([
    ["Phần I · Đúng/Sai", 9],
    ["Phần II · Trắc nghiệm chọn một", 6],
    ["Phần III · Ghép đôi", 5],
    ["Phần IV · Viết", 1],
  ]);
  const writing = allSections(structure)
    .flatMap((section) => section.blocks ?? [])
    .filter((block) => block.questionType === "ESSAY");
  expect(writing).toHaveLength(1);
  expect(writing[0]!.requiredPointsPerQuestion).toBe(30);
  const summary = await getStructureSummary(admin, id);
  expect(summary.parts.slice(0, 3).reduce((sum, row) => sum + (row.commandCount ?? 0), 0), "số lệnh Phần I-III").toBe(62);
  await expectStructureQuestions(page, /^21(\D|$)/);

  // Nhóm Viết không còn công tắc "Tạm bỏ qua".
  await openBlockInUi(page, id, writing[0]!.id!, writing[0]!.name);
  await expect(page.getByRole("switch", { name: "Tạm bỏ qua" })).toHaveCount(0);

  // Lưu bước 2 qua giao diện bằng một giá trị sửa được (tên nhóm Phần I).
  await renameFirstBlockAndSaveInUi(page, admin, id);

  // Thang 150 khớp đủ 4 phần (120 + 30): kiểm tra đạt kèm cảnh báo MANUAL_GRADING_REQUIRED.
  const baseline = await continueToReviewInUi(page, id);
  expect(baseline.status, `lỗi chặn: ${blockingCodes(baseline).join(", ")}`).toBe("VALID");
  expect(collectIssues(baseline).map((issue) => issue.code)).toContain("MANUAL_GRADING_REQUIRED");
});

test("V-SAT Ngữ văn theo phần: chào đầy đủ cả 4 phần kể cả phần Viết (UNI-3060 / 1769)", async ({ context, page }) => {
  await loginAdmin(context, "vi");

  await fillExamStep1InUi(page, {
    kind: "VSAT",
    scope: "SUBJECT",
    scopeLabel: /^Theo phần/,
    subject: "VAN",
    part: /^Phần I ·/,
    overview: { durationMinutes: 20 },
    code: examCode("W2B-VSAT-VANP"),
    name: "V-SAT Ngữ văn theo phần nghiệm thu 2B",
  });
  const cards = await partCardNames(page);
  expect(cards, `thẻ phần: ${cards.join(" | ")}`).toHaveLength(4);
  expect(cards[0]).toMatch(/^Phần I ·/);
  expect(cards[1]).toMatch(/^Phần II ·/);
  expect(cards[2]).toMatch(/^Phần III ·/);
  expect(cards[3]).toMatch(/Viết/);
  await expect(page.getByText("Phần viết chưa có trong V1 nên không chọn được.")).toHaveCount(0);
});
