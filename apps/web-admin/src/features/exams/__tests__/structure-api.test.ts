import { beforeEach, describe, expect, it } from "vitest";
import {
  type AudioCountQuery,
  countAvailableQuestions,
  countSubjectAvailableQuestions,
  createExam,
  discontinueExam,
  duplicateExam,
  getExam,
  getExamStructure,
  listExams,
  suggestExamCode,
  updateExamInfo,
  updateExamStructure,
} from "../api";
import { ExamsApiError } from "../errors";
import type { AvailableQuestionsQuery, CreateExamRequest } from "../types";
import { ExamsBackend } from "./fake-exams-backend";

let backend: ExamsBackend;

beforeEach(() => {
  backend = new ExamsBackend();
  backend.install();
});

const NEW_EXAM: CreateExamRequest = {
  name: "Đề HSA thử",
  code: "hsa-f-003",
  kind: "HSA",
  scope: "FULL",
  description: "  ",
};

/** Nhóm câu đơn Toán chọn một đáp án, chưa giới hạn phạm vi; các test đặt `knowledgeScope` riêng. */
const MATH_SINGLE: AvailableQuestionsQuery = {
  subjectCode: "MATH",
  questionType: "SINGLE_CHOICE",
  answerTypes: [],
  childAnswerType: null,
  knowledgeScope: null,
};

async function rejectsWith(promise: Promise<unknown>, status: number, code: string) {
  const error = await promise.then(
    () => undefined,
    (caught: unknown) => caught,
  );
  expect(error).toBeInstanceOf(ExamsApiError);
  expect(error).toMatchObject({ status, code });
}

describe("tạo bài thi", () => {
  it("gợi ý mã tiếp theo chưa dùng", async () => {
    expect(await suggestExamCode({ kind: "HSA", scope: "FULL" })).toBe("HSA-F-003");
    expect(await suggestExamCode({ kind: "QDA", scope: "PART" })).toBe("QDA-P-001");
  });

  it("tạo bài Nháp theo mẫu, mã viết hoa, cấu trúc 3 phần với khối để trống", async () => {
    const exam = await createExam(NEW_EXAM);
    expect(exam).toMatchObject({
      code: "HSA-F-003",
      status: "DRAFT",
      servingVersion: null,
      hasUnpublishedChanges: true,
      description: null,
      check: { status: "UNCHECKED" },
    });
    expect(exam.parts.map((part) => part.mode)).toEqual(["FIXED", "FIXED", "CHOICE"]);
    expect(exam.parts[2]!.options.map((option) => option.code)).toEqual(["ENGLISH", "SCIENCE"]);
    const science = exam.parts[2]!.options[1]!;
    expect(science).toMatchObject({ kind: "SUBJECT_CHOICE", chooseSubjects: 3, countsByPick: [17, 17, 16] });
    expect(science).not.toHaveProperty("expertConfirmed");
    expect(science.sections.map((section) => section.choiceGroup)).toEqual(["NATURAL", "NATURAL", "NATURAL", "SOCIAL", "SOCIAL"]);
    expect(science.sections.map((section) => section.questionCount)).toEqual([null, null, null, null, null]);
    expect(exam.combinationCount).toBe(0);
    expect(exam.versions.map((version) => version.state)).toEqual(["WORKING"]);
    expect((await getExamStructure(exam.id)).parts).toHaveLength(3);
  });

  it("mã gợi ý của bài lẻ có đoạn môn", async () => {
    expect(await suggestExamCode({ kind: "HSA", scope: "PART", partCodes: ["MATH"] })).toBe("HSA-P-TOAN-001");
    expect(await suggestExamCode({ kind: "QDA", scope: "PART", partCodes: ["SCIENCE"] })).toBe("QDA-P-KH-001");
  });

  it("chặn mã trùng và phạm vi không hợp lệ", async () => {
    await rejectsWith(createExam({ ...NEW_EXAM, code: "HSA-F-001" }), 409, "EXAM_CODE_TAKEN");
    await rejectsWith(createExam({ ...NEW_EXAM, kind: "VACT", scope: "SUBJECT" }), 422, "EXAM_SCOPE_NOT_ALLOWED");
    await rejectsWith(createExam({ ...NEW_EXAM, scope: "PART", partCodes: null }), 422, "EXAM_PART_OR_SUBJECT_REQUIRED");
  });
});

describe("sửa bài thi", () => {
  it("lưu cấu trúc lệch revision bị từ chối 412 EXAM_REVISION_CONFLICT và không đổi bài", async () => {
    const before = await getExam("ex-qda-f-001");
    await rejectsWith(
      updateExamStructure(before.id, { parts: before.parts, expectedRevision: before.revision + 1 }),
      412,
      "EXAM_REVISION_CONFLICT",
    );
    expect((await getExam(before.id)).revision).toBe(before.revision);
    const saved = await updateExamStructure(before.id, { parts: before.parts, expectedRevision: before.revision });
    expect(saved.revision).toBe(before.revision + 1);
  });

  it("lưu cấu trúc: có bản sửa chưa công bố, bài đã kiểm tra chuyển Cần kiểm tra lại", async () => {
    const before = await getExam("ex-qda-f-001");
    expect(before.check.status).toBe("VALID");
    const parts = structuredClone(before.parts);
    parts[0]!.durationMinutes = (parts[0]!.durationMinutes ?? 0) + 5;
    const saved = await updateExamStructure("ex-qda-f-001", { parts, expectedRevision: before.revision });
    expect(saved.hasUnpublishedChanges).toBe(true);
    expect(saved.check.status).toBe("NEEDS_RECHECK");
    expect(saved.durationMinutes).toBe(before.durationMinutes + 5);
    const filtered = await listExams({ hasUnpublishedChanges: true, size: 50 });
    expect(filtered.content.map((exam) => exam.id)).toContain("ex-qda-f-001");
  });

  it("bài chưa kiểm tra vẫn giữ Chưa kiểm tra sau khi lưu", async () => {
    const draft = await getExam("ex-hsa-f-002");
    const saved = await updateExamStructure(draft.id, { parts: draft.parts, expectedRevision: draft.revision });
    expect(saved.check.status).toBe("UNCHECKED");
  });

  it("đã công bố thì không đổi được kỳ thi, phạm vi; tên và mã vẫn sửa được", async () => {
    const exam = await getExam("ex-hsa-f-001");
    const info = {
      name: "Đề HSA đổi tên",
      code: exam.code,
      kind: exam.kind,
      scope: exam.scope,
      partCodes: exam.partCodes,
      description: null,
      expectedRevision: exam.revision,
    };
    await rejectsWith(updateExamInfo(exam.id, { ...info, kind: "QDA" }), 409, "EXAM_SCOPE_LOCKED");
    const renamed = await updateExamInfo(exam.id, info);
    expect(renamed.name).toBe("Đề HSA đổi tên");
    expect(renamed.parts).toEqual(exam.parts);
  });

  it("PATCH từng phần xác nhận năm không làm mất mô tả và tên hiện có của bài thi (S2-2)", async () => {
    const created = await createExam({ ...NEW_EXAM, code: "HSA-F-099", description: "Mô tả quan trọng" });
    expect(created.description).toBe("Mô tả quan trọng");
    const confirmed = await updateExamInfo(created.id, { yearsConfirmed: true, expectedRevision: created.revision });
    expect(confirmed).toMatchObject({
      name: created.name,
      code: "HSA-F-099",
      description: "Mô tả quan trọng",
      yearsConfirmed: true,
      revision: created.revision + 1,
    });
  });

  it("bài chưa công bố đổi kỳ thi thì nạp lại cấu trúc theo mẫu mới", async () => {
    const exam = await getExam("ex-hsa-f-002");
    const changed = await updateExamInfo(exam.id, {
      name: exam.name,
      code: exam.code,
      kind: "QDA",
      scope: "FULL",
      description: null,
      expectedRevision: exam.revision,
    });
    expect(changed.kind).toBe("QDA");
    expect(changed.parts.map((part) => [part.questionCount, part.durationMinutes, part.mode])).toEqual([
      [50, 80, "FIXED"],
      [50, 55, "FIXED"],
      [50, 60, "CHOICE"],
    ]);
    expect(changed.parts[2]!.options.map((option) => option.code)).toEqual(["ENGLISH", "QD01", "QD02", "QD03", "QD04"]);
    expect(changed.parts[2]!.options[1]!.sections.map((section) => section.questionCount)).toEqual([25, 25]);
  });
});

describe("mẫu QDA theo UniNote mục 5.1", () => {
  it("QDA FULL: Toán 50/80, Văn 50/55, Khoa học hoặc Tiếng Anh 50/60; bài mẫu đủ 150 câu, 195 phút", async () => {
    const exam = await getExam("ex-qda-f-001");
    expect(exam).toMatchObject({ totalQuestions: 150, durationMinutes: 195, combinationCount: 2 });
    expect(exam.choiceParts).toHaveLength(1);
    expect(exam.choiceParts[0]!.options).toEqual([
      { kind: "SUBJECT", code: "ENGLISH", nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: null },
      { kind: "COMBINATION", code: null, nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: 2 },
    ]);
    expect(exam.parts.map((part) => [part.questionCount, part.durationMinutes, part.mode])).toEqual([
      [50, 80, "FIXED"],
      [50, 55, "FIXED"],
      [50, 60, "CHOICE"],
    ]);
    expect(exam.parts[2]!.options.map((option) => option.code)).toEqual(["ENGLISH", "QD01", "QD04"]);
  });
});

describe("sao chép và ngừng bán", () => {
  it("sao chép thành bài Nháp mới, mã -COPY rồi -COPY-2, mã định danh mới", async () => {
    const source = await getExam("ex-hsa-f-001");
    const first = await duplicateExam(source.id, { name: "Bản sao" });
    const second = await duplicateExam(source.id, { name: "Bản sao 2" });
    expect(first.code).toBe("HSA-F-001-COPY");
    expect(second.code).toBe("HSA-F-001-COPY-2");
    expect(first).toMatchObject({ status: "DRAFT", servingVersion: null, check: { status: "UNCHECKED" } });
    expect(first.totalQuestions).toBe(source.totalQuestions);
    const sourceIds = new Set(source.parts.map((part) => part.id));
    expect(first.parts.some((part) => sourceIds.has(part.id))).toBe(false);
  });

  it("chỉ ngừng bán được bài Đang bán; revision cũ của nơi gọi thì máy chủ trả 412", async () => {
    const published = await getExam("ex-qda-f-001");
    await rejectsWith(
      discontinueExam({ examId: published.id, expectedRevision: published.revision + 4, idempotencyKey: "disc-1" }),
      412,
      "EXAM_REVISION_CONFLICT",
    );

    // Nơi gọi gửi revision của bản đang xem: không đọc lại chi tiết, POST mang revision cũ.
    const posts = backend.calls("POST", "/api/v1/admin/exams/ex-qda-f-001/discontinue");
    expect(posts[0]!.body).toMatchObject({ expectedRevision: published.revision + 4 });
    expect(posts[0]!.headers.get("Idempotency-Key")).toBe("disc-1");
    expect(backend.calls("GET", "/api/v1/admin/exams/ex-qda-f-001")).toHaveLength(1);

    expect(
      (await discontinueExam({ examId: published.id, expectedRevision: published.revision, idempotencyKey: "disc-2" }))
        .status,
    ).toBe("DISCONTINUED");
    const draft = await getExam("ex-hsa-f-002");
    await rejectsWith(
      discontinueExam({ examId: draft.id, expectedRevision: draft.revision, idempotencyKey: "disc-3" }),
      409,
      "EXAM_NOT_PUBLISHED",
    );
  });
});

describe("nguồn câu hỏi của khối", () => {
  it("đếm nguồn gửi đúng lọc theo môn, dạng và phạm vi kiến thức", async () => {
    backend.seedCounts("count", { status: 200, body: { total: 3, cells: [{ gradeCode: "GRADE_10", value: 3 }] } });
    const counted = await countAvailableQuestions({
      ...MATH_SINGLE,
      knowledgeScope: { nodeIds: ["kn-1D4"] },
    });
    expect(counted.total).toBe(3);
    const [call] = backend.calls("POST", "/api/v1/admin/exams/available-questions/count");
    expect(call?.body).toMatchObject({
      subjectCode: "MATH",
      questionType: "SINGLE_CHOICE",
      knowledgeScope: { nodeIds: ["kn-1D4"] },
    });
    expect(JSON.stringify(call?.body)).not.toContain('"match"');
  });

  it("countSubjectAvailableQuestions gửi nhóm và ánh xạ byAnswerType", async () => {
    backend.seedCounts("count-subject", {
      status: 200,
      body: {
        total: 12,
        cells: [{ gradeCode: "GRADE_10", value: 12 }],
        byAnswerType: [
          { answerType: "SINGLE_CHOICE", value: 8 },
          { answerType: "SHORT_ANSWER", value: 4 },
        ],
      },
    });
    const counted = await countSubjectAvailableQuestions({
      subjectCode: "MATH",
      groups: [
        { ...MATH_SINGLE, knowledgeScope: { nodeIds: ["kn-1D4"] } },
        { ...MATH_SINGLE, questionType: null, answerTypes: ["SHORT_ANSWER"], knowledgeScope: null },
      ],
    });
    expect(counted.total).toBe(12);
    expect(counted.byAnswerType.map((item) => item.answerType)).toEqual(["SINGLE_CHOICE", "SHORT_ANSWER"]);
    const [call] = backend.calls("POST", "/api/v1/admin/exams/available-questions/count-subject");
    expect(call?.body).toMatchObject({
      subjectCode: "MATH",
      groups: [
        { knowledgeScope: { nodeIds: ["kn-1D4"] }, questionType: "SINGLE_CHOICE" },
        { answerTypes: ["SHORT_ANSWER"] },
      ],
    });
    expect(JSON.stringify(call?.body)).not.toContain('"match"');
  });

  it("đếm nguồn gửi điều kiện hình dạng, định dạng đáp án và theo vị trí câu con; điều kiện chưa đặt thì bỏ khỏi thân", async () => {
    backend.seedCounts("count", { status: 200, body: { total: 5, cells: [{ gradeCode: "GRADE_10", value: 5 }] } });
    const counted = await countAvailableQuestions({
      ...MATH_SINGLE,
      questionType: "QUESTION_SET",
      itemShape: { leftItems: 4, rightItems: 6 },
      answerFormats: ["INTEGER", "FRACTION"],
      childConditions: [{ from: 1, to: 3, nodeIds: ["kn-1D4"] }],
    });
    expect(counted.total).toBe(5);
    const [call] = backend.calls("POST", "/api/v1/admin/exams/available-questions/count");
    expect(call?.body).toMatchObject({
      subjectCode: "MATH",
      questionType: "QUESTION_SET",
      itemShape: { leftItems: 4, rightItems: 6 },
      answerFormats: ["INTEGER", "FRACTION"],
      childConditions: [{ from: 1, to: 3, nodeIds: ["kn-1D4"] }],
    });

    backend.seedCounts("count", { status: 200, body: { total: 0, cells: [] } });
    await countAvailableQuestions({ ...MATH_SINGLE });
    const [bare] = backend.calls("POST", "/api/v1/admin/exams/available-questions/count").slice(-1);
    for (const key of ["itemShape", "answerFormats", "childConditions", "tagCodes", "competencyCodes", "requiredPointsPerQuestion"]) {
      expect(bare?.body).not.toHaveProperty(key);
    }
  });

  it("dòng 2: đếm nguồn gửi audioRequirement của phần; kỳ thi cũ và ANY không có khóa", async () => {
    const countBodies = async (extra: Partial<AudioCountQuery>) => {
      backend.seedCounts("count", { status: 200, body: { total: 4, cells: [] } });
      await countAvailableQuestions({ ...MATH_SINGLE, ...extra });
      return backend.calls("POST", "/api/v1/admin/exams/available-questions/count").slice(-1)[0]?.body;
    };
    expect(await countBodies({ audioRequirement: "REQUIRED" })).toMatchObject({ audioRequirement: "REQUIRED" });
    expect(await countBodies({ audioRequirement: "FORBIDDEN" })).toMatchObject({ audioRequirement: "FORBIDDEN" });
    expect(await countBodies({})).not.toHaveProperty("audioRequirement");
    expect(await countBodies({ audioRequirement: "ANY" })).not.toHaveProperty("audioRequirement");
  });

  it("dòng 2: đếm nguồn cả môn gửi audioRequirement ở từng nhóm", async () => {
    backend.seedCounts("count-subject", { status: 200, body: { total: 6, cells: [] } });
    await countSubjectAvailableQuestions({
      subjectCode: "MATH",
      groups: [
        { ...MATH_SINGLE, audioRequirement: "REQUIRED" },
        { ...MATH_SINGLE, audioRequirement: "FORBIDDEN" },
        { ...MATH_SINGLE },
      ],
    });
    const [call] = backend.calls("POST", "/api/v1/admin/exams/available-questions/count-subject");
    const groups = (call?.body as { groups: Record<string, unknown>[] }).groups;
    expect(groups[0]).toMatchObject({ audioRequirement: "REQUIRED" });
    expect(groups[1]).toMatchObject({ audioRequirement: "FORBIDDEN" });
    expect(groups[2]).not.toHaveProperty("audioRequirement");
  });
});
