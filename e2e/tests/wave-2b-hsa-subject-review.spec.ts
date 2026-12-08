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
  renameFirstBlockAndSaveInUi,
  saveStructureInUi,
  SCENARIO_TIMEOUT_MS,
} from "./helpers/wave-2b";

test.setTimeout(SCENARIO_TIMEOUT_MS);
test.use({ actionTimeout: 30_000, navigationTimeout: 45_000 });

/**
 * Nghiệm thu 2B mục 16, kịch bản 2: HSA theo môn và bài ôn HSA. Tạo ở bước 1 → mở và lưu ở bước 2 → kiểm tra → sinh thử,
 * tất cả ở giao diện.
 */
test.describe("HSA theo môn và bài ôn", () => {
  test("HSA theo môn Toán: mẫu môn 50 câu, lưu, kiểm tra, sinh thử", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const id = await createExamInUi(page, {
      kind: "HSA",
      scope: "SUBJECT",
      subject: "TOAN",
      code: examCode("W2B-HSA-TOAN"),
      name: "HSA theo môn Toán nghiệm thu 2B",
    });
    const admin = await adminApi();
    const exam = await getExam(admin, id);
    expect(exam.templateCode).toBe("HSA_SUBJECT_TOAN");
    expect(exam.questionCount).toBe(50);
    expect(exam.maxScore).toBe(50);

    // Bước 2: mở, sửa tên một nhóm, lưu; cấu trúc đọc lại vẫn một phần một môn 50 câu.
    await expectStructureQuestions(page, /^50(\D|$)/);
    await renameFirstBlockAndSaveInUi(page, admin, id);
    const saved = await getStructure(admin, id);
    expect(saved.parts).toHaveLength(1);
    expect(saved.parts[0]!.sections?.map((section) => [section.subjectCode, section.questionCount])).toEqual([["TOAN", 50]]);

    const check = await continueToReviewInUi(page, id);
    expect(check.status, `lỗi chặn: ${blockingCodes(check).join(", ")}`).toBe("VALID");
    await expectValidPaths(page, 1, 1);

    const { request, result, panel } = await generateInUi(page, id);
    expect(request.target).toEqual({ kind: "EXAM" });
    expectWellFormedPaper(result);
    expect(result.paper.totalQuestions).toBe(50);
    expect(result.paper.totalPoints).toBe(50);
    expect(countBySubject(result)).toEqual({ TOAN: 50 });
    await expect(panel.getByText(/^50 câu · 50 điểm/)).toBeVisible();
  });

  test("Bài ôn HSA Toán: đặt số câu, thời lượng ở bước 2, lưu, kiểm tra và sinh thử đúng số câu", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    // Bước 1: "Tự thiết lập bài ôn" không khai cấu trúc, số câu, thời lượng, thang điểm (uniworkos 1771).
    const id = await createExamInUi(page, {
      kind: "HSA",
      scope: "SUBJECT",
      subject: "TOAN",
      review: true,
      code: examCode("W2B-HSA-ON"),
      name: "Bài ôn HSA Toán nghiệm thu 2B",
    });
    const admin = await adminApi();
    const exam = await getExam(admin, id);
    expect(exam.templateCode).toBe("HSA_REVIEW");
    // HSA ôn tính giờ PER_PART nên thời lượng nằm ở phần, durationMinutes cấp đề là null.
    expect((exam as typeof exam & { timing?: string }).timing).toBe("PER_PART");
    expect(exam.durationMinutes ?? null).toBeNull();
    const skeleton = await getStructure(admin, id);
    expect(skeleton.parts).toHaveLength(1);
    expect(skeleton.parts[0]!.sections).toHaveLength(1);
    expect(skeleton.parts[0]!.sections![0]!.subjectCode).toBe("TOAN");
    expect(skeleton.parts[0]!.sections![0]!.blocks).toHaveLength(1);

    // Bước 2: màn ma trận như Toán HSA; đầu màn đặt số câu và thời lượng, dòng trắc nghiệm nhận 10 câu.
    const settings = page.getByTestId("review-settings");
    await settings.getByTestId("subject-target-input").fill("10");
    await settings.getByRole("textbox", { name: "Thời lượng (phút)" }).fill("15");
    await page.getByRole("textbox", { name: /^Số câu của / }).first().fill("10");
    await expect(page.getByText("Có thay đổi chưa lưu")).toBeVisible();
    await saveStructureInUi(page, id);
    const saved = (await getStructure(admin, id)).parts[0]!;
    expect([saved.durationMinutes, saved.sections![0]!.blocks![0]!.questionCount]).toEqual([15, 10]);

    // "Tiếp tục": kiểm tra cả bài như người dùng nhận.
    const check = await continueToReviewInUi(page, id);
    expect(check.status, `lỗi chặn: ${blockingCodes(check).join(", ")}`).toBe("VALID");
    await expectValidPaths(page, 1, 1);

    const { request, result } = await generateInUi(page, id);
    expect(request.target).toEqual({ kind: "EXAM" });
    const questions = expectWellFormedPaper(result);
    expect(result.paper.totalQuestions).toBe(10);
    expect(questions.every((question) => question.subjectCode === "TOAN")).toBe(true);
  });
});
