import { expect, test } from "@playwright/test";
import { adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  blockingCodes,
  continueToReviewInUi,
  countBySubject,
  createExamInUi,
  examCode,
  expectStructureQuestions,
  expectValidPaths,
  expectWellFormedPaper,
  generateInUi,
  getExam,
  getStructure,
  openEditorTab,
  pathWithChoice,
  renameFirstBlockAndSaveInUi,
  SCENARIO_TIMEOUT_MS,
  SOLVER_TIMEOUT_MS,
  switchPathInUi,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/** Hai nhánh của mẫu: mã nhánh và tên hiện ở ô "Đường lựa chọn" của tab Đề xem trước. */
const BRANCHES = [
  { code: "CS", label: /Khoa học máy tính/ },
  { code: "ICT", label: /Tin học ứng dụng/ },
] as const;

/**
 * Nghiệm thu 2B mục 16, kịch bản 4: SPT Tin học, hai nhánh (K2, cập nhật theo UNI-3223 R-15). Mẫu có 20 câu trắc nghiệm chung,
 * 1 câu Đúng/Sai chung, 3 câu tự luận chung (mặc định 1 điểm/câu) và 1 câu Đúng/Sai riêng mỗi nhánh (Khoa học máy tính,
 * Tin học ứng dụng). Mỗi nhánh 25 câu, 10 điểm.
 */
test("SPT Tin học: sinh thử cả hai nhánh, mỗi nhánh 25 câu (có tự luận)", async ({ context, page }) => {
  await loginAdmin(context, "vi");
  const id = await createExamInUi(page, {
    kind: "SPT",
    scope: "SUBJECT",
    subject: "INFORMATICS",
    code: examCode("W2B-SPT-TIN"),
    name: "SPT Tin học nghiệm thu 2B",
  });
  const admin = await adminApi();
  const exam = await getExam(admin, id);
  expect(exam.templateCode).toBe("SPT_INFORMATICS_2025");
  expect(exam.maxScore).toBe(7);

  // Mẫu in cả câu của hai nhánh nên tổng ở bước 2 có thể ghi "câu làm (đề ghi …)": chỉ cần có số.
  await expectStructureQuestions(page, /^\d+(\D|$)/);
  await renameFirstBlockAndSaveInUi(page, admin, id);

  // Mẫu giữ thang 7 / Phần II 2 điểm (D-13) trong khi 3 câu tự luận nâng tổng mỗi nhánh lên 10 điểm (Phần II = 5).
  await openEditorTab(page, "Thông tin chung", /\/exams\/[^/]+$/);
  const part2Points = page.getByRole("textbox", { name: /^Điểm của Phần II/ });
  await expect(part2Points).toBeVisible();
  await expect(part2Points).toHaveValue("2");
  await part2Points.fill("5");
  await expect(page.getByRole("textbox", { name: /^Điểm tối đa$/ })).toHaveValue("10");
  const [structureSaved, infoSaved] = await Promise.all([
    page.waitForResponse((item) => item.url().endsWith(`/exams/${id}/structure`) && item.request().method() === "PUT", {
      timeout: SOLVER_TIMEOUT_MS,
    }),
    page.waitForResponse((item) => item.url().endsWith(`/exams/${id}`) && item.request().method() === "PATCH", {
      timeout: SOLVER_TIMEOUT_MS,
    }),
    page.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận", exact: true }).click(),
  ]);
  expect(structureSaved.status(), await structureSaved.text()).toBe(200);
  expect(infoSaved.status(), await infoSaved.text()).toBe(200);
  await page.waitForURL(/\/exams\/[^/]+\/structure$/, { timeout: 30_000 });
  expect((await getExam(admin, id)).maxScore).toBe(10);
  expect((await getStructure(admin, id)).parts[1]?.maxPoints).toBe(5);

  const check = await continueToReviewInUi(page, id);
  expect(check.status, `lỗi chặn: ${blockingCodes(check).join(", ")}`).toBe("VALID");
  expect(check.paths).toHaveLength(2);
  expect(check.paths.every((path) => path.totalQuestions === 25)).toBe(true);
  await expectValidPaths(page, 2, 2);

  // Nhánh đầu: chọn rồi "Sinh đề xem trước"; nhánh sau: đổi nhánh trên cùng tab rồi "Sinh đề thử mới".
  const first = await generateInUi(page, id, BRANCHES[0].label);
  const second = await switchPathInUi(page, id, first.panel, BRANCHES[1].label, /^Sinh đề thử mới$/);
  for (const [branch, { request, result }] of [
    [BRANCHES[0], first],
    [BRANCHES[1], second],
  ] as const) {
    const path = pathWithChoice(check, branch.code);
    expect(request.target, `nhánh ${branch.code}`).toEqual({ kind: "PATH", pathId: path.pathId });
    const questions = expectWellFormedPaper(result);
    // Mẫu in cả câu của hai nhánh, nhưng đề của một nhánh chỉ có câu của nhánh đó.
    expect(result.paper.totalQuestions, `nhánh ${branch.code}`).toBe(25);
    expect(result.paper.totalPoints, `nhánh ${branch.code}`).toBe(10);
    expect(result.paper.parts, `nhánh ${branch.code}`).toHaveLength(2);
    expect(questions.filter((question) => question.partIndex === 0), `nhánh ${branch.code}: phần I`).toHaveLength(20);
    expect(questions.filter((question) => question.partIndex === 1), `nhánh ${branch.code}: phần II`).toHaveLength(5);
    expect(countBySubject(result), `nhánh ${branch.code}`).toEqual({ INFORMATICS: 25 });
    expect(result.paper.hasManualGrading, `nhánh ${branch.code}: có phần tự luận trong đề`).toBe(true);
    expect(result.path?.choices?.map((choice) => choice.code), `nhánh ${branch.code}`).toContain(branch.code);
  }
});
