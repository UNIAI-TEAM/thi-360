import { describe, expect, it } from "vitest";
import { overviewRowsFromTemplate } from "../create-exam-overview";
import { overviewRowsFromParts } from "../create-exam-overview-structure";
import { addLiteratureRow, isLiteratureSection, newLiteratureRow, removeLiteratureRow, rowLimitReached, scaleChange, syncLiterature } from "../literature-rows";
import { listSubjectFormPairs, subjectFormFor } from "../subject-forms/registry";
import type { ExamDetail, ExamPart, ExamPartOption, ExamSection, QuestionBlock } from "../types";
import { block, part, section, setBlock } from "./subject-form-builders";

/** R-17 (UNI-2915 AC-B1..B6): mô hình thêm, xóa dòng Ngữ văn. */
const points = (value: number, over: Partial<QuestionBlock> = {}): Partial<QuestionBlock> => ({ requiredPointsPerQuestion: value, ...over });
const range = (from: number, to: number) => ({ positionRange: { from, to } });
const van = (): ExamSection =>
  section("van", "VAN", [
    block("r1", points(1, { questionCount: 5, templateGroupCode: "T1", ...range(1, 5) })),
    block("r2", points(1, { questionCount: 45, templateGroupCode: "T2", ...range(6, 50) })),
  ]);
const english = () => section("anh", "ANH", [block("a1", points(1, range(51, 60)))]);
const onVan = (parts: ExamPart[], update: (value: ExamSection) => ExamSection) =>
  syncLiterature(
    "HSA",
    parts,
    parts.map((item) => ({ ...item, sections: item.sections.map((value) => (value.subjectCode === "VAN" ? update(value) : value)) })),
  );
const add = (parts: ExamPart[]) => onVan(parts, (value) => addLiteratureRow(value, newLiteratureRow(value, "Dòng 3")));
const remove = (parts: ExamPart[], id: string) => onVan(parts, (value) => removeLiteratureRow(value, id));
const editRow = (value: ExamSection, id: string, patch: Partial<QuestionBlock>) => ({ ...value, blocks: value.blocks.map((row) => (row.id === id ? { ...row, ...patch } : row)) });
const edit = (parts: ExamPart[], id: string, patch: Partial<QuestionBlock>) => onVan(parts, (value) => editRow(value, id, patch));
const ranges = (value: ExamPart | undefined) => value!.sections.flatMap((item) => item.blocks.map((row) => (row.positionRange ? [row.positionRange.from, row.positionRange.to] : null)));

describe("AC-B1 môn được thêm, xóa dòng", () => {
  it.each(["HSA", "QDA", "BCA", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT"])("%s Ngữ văn", (kind) => {
    expect(subjectFormFor(kind, "VAN")!.rowsEditable).toBe("ADD_AND_REMOVE");
    expect(isLiteratureSection(kind, "VAN")).toBe(true);
  });

  it("không môn nào khác, kể cả Tiếng Việt V-ACT", () => {
    const others = listSubjectFormPairs().filter(({ entry, subjectCode }) => entry.rowsEditable === "ADD_AND_REMOVE" && subjectCode !== "VAN");
    expect(others).toEqual([]);
    expect(isLiteratureSection("VACT", "VIETNAMESE")).toBe(false);
  });
});

describe("AC-B2 dòng mới", () => {
  it("cuối mục, câu đơn một đáp án 1 câu, không mã mẫu, điểm mỗi câu của dòng đang tính cuối", () => {
    const base = section("van", "VAN", [block("r1", points(0.8)), block("r2", points(4)), block("r3", points(2, { questionType: "ESSAY", omitted: true }))]);
    const row = newLiteratureRow(base, "Dòng 4");
    expect(row).toMatchObject({ name: "Dòng 4", questionType: "SINGLE_CHOICE", questionCount: 1, requiredPointsPerQuestion: 4, templateGroupCode: null, answerTypeLocked: false, matrix: null });
    expect(row.id).toContain("draft");
    expect(addLiteratureRow(base, row).blocks.map((item) => item.id)).toEqual(["r1", "r2", "r3", row.id]);
  });

  it("phần đủ 30 nhóm thì không thêm được; đếm cả kho môn và phương án", () => {
    const rows = (count: number, id: string) => section(id, "ANH", Array.from({ length: count }, (_, index) => block(`${id}${index}`)));
    const option = { id: "o", kind: "SUBJECT", code: "X", sections: [rows(8, "o")] } as unknown as ExamPartOption;
    const full = part("p", [van(), rows(10, "a")], { subjectPool: [rows(10, "b")], options: [option] });
    expect(rowLimitReached(full)).toBe(true);
    expect(rowLimitReached({ ...full, options: [] })).toBe(false);
  });
});

describe("AC-B3 số câu và thứ tự câu tự cập nhật", () => {
  const parts = () => [part("p", [van(), english()], { maxPoints: 60 })];

  it("thêm dòng: số câu của môn, của phần, điểm của phần tăng đúng phần chênh, câu đánh lại", () => {
    const [next] = add(parts());
    expect(next!.sections[0]!.questionCount).toBe(51);
    expect(next).toMatchObject({ questionCount: 61, questionCountOnPaper: 61, questionCountRequired: 61, maxPoints: 61 });
    expect(ranges(next)).toEqual([[1, 5], [6, 50], [51, 51], [52, 61]]);
  });

  it("xóa dòng, đổi sang chùm đều cập nhật; trả lại số cũ thì về đúng bản cũ", () => {
    const [removed] = remove(parts(), "r1");
    expect(removed).toMatchObject({ questionCount: 55, maxPoints: 55 });
    expect(ranges(removed)).toEqual([[1, 45], [46, 55]]);
    const changed = edit(parts(), "r1", { questionType: "QUESTION_SET", setCount: 2, setSize: 4, questionCount: 8 });
    expect(changed[0]).toMatchObject({ questionCount: 63, maxPoints: 63 });
    expect(edit(edit(parts(), "r1", { questionCount: 6 }), "r1", { questionCount: 5 })).toEqual(parts());
  });

  it("số câu trên đề và số câu phải làm cộng phần chênh, không bị gán bằng tổng", () => {
    const [next] = add([part("p", [van()], { questionCount: 50, questionCountOnPaper: 70, questionCountRequired: 40 })]);
    expect(next).toMatchObject({ questionCount: 51, questionCountOnPaper: 71, questionCountRequired: 41 });
  });

  it("đổi tên không đụng tới số câu đã lệch từ trước", () => {
    const stale = [part("p", [{ ...van(), questionCount: 48 }])];
    expect(edit(stale, "r1", { name: "Tên mới" })[0]).toMatchObject({ questionCount: 48, sections: [{ questionCount: 48 }] });
  });

  it("dòng tạm bỏ qua không tính câu, không có số thứ tự; mục trộn lẫn vẫn đẩy bộ đếm", () => {
    const tail = section("su", "SU", [block("s1", range(61, 70))]);
    const writing = block("w", { questionType: "ESSAY", questionCount: 2, omitted: true });
    const base = [part("p", [section("van", "VAN", [...van().blocks, writing], { questionCount: 50 }), { ...english(), mixBlocks: true }, tail])];
    const [next] = add(base);
    expect(next!.sections[0]!.questionCount).toBe(51);
    expect(ranges(next)).toEqual([[1, 5], [6, 50], null, [51, 51], null, [62, 71]]);
  });

  it("mục ở phương án không đổi số câu của phần, câu đếm tiếp từ phần chung", () => {
    const option = { id: "o", kind: "SUBJECT", code: "VAN", sections: [van()], blocks: [] } as unknown as ExamPartOption;
    const base = [part("p", [english()], { options: [option], questionCount: 60, questionCountOnPaper: 60, questionCountRequired: 60 })];
    const next = syncLiterature(
      "HSA",
      base,
      base.map((item) => ({ ...item, options: [{ ...option, sections: [addLiteratureRow(van(), newLiteratureRow(van(), "Dòng 3"))] }] })),
    );
    expect(next[0]).toMatchObject({ questionCount: 60, questionCountOnPaper: 60, questionCountRequired: 60 });
    const added = next[0]!.options[0]!.sections[0]!;
    expect(added.questionCount).toBe(51);
    expect(added.blocks.map((row) => row.positionRange)).toEqual([{ from: 11, to: 15 }, { from: 16, to: 60 }, { from: 61, to: 61 }]);
  });

  it("mục ở kho môn không đổi số câu của phần", () => {
    const base = [part("p", [], { subjectPool: [van()], questionCount: 50 })];
    const next = syncLiterature("QDA", base, [{ ...base[0]!, subjectPool: [removeLiteratureRow(van(), "r1")] }]);
    expect(next[0]).toMatchObject({ questionCount: 50, subjectPool: [{ questionCount: 45, blocks: [{ positionRange: { from: 1, to: 45 } }] }] });
  });

  it("môn khác và kỳ không có Ngữ văn thêm dòng giữ nguyên", () => {
    const base = parts();
    const changed = syncLiterature("HSA", base, [{ ...base[0]!, sections: [van(), editRow(english(), "a1", { questionCount: 12 })] }]);
    expect(changed[0]).toMatchObject({ questionCount: 60, sections: [{ questionCount: 50 }, { questionCount: 10 }] });
    const next = [{ ...base[0]!, sections: [removeLiteratureRow(van(), "r1"), english()] }];
    expect(syncLiterature("VACT", base, next)).toBe(next);
  });
});

describe("AC-B4 xóa dòng", () => {
  it("không xóa dòng đang tính cuối cùng và dòng tạm bỏ qua", () => {
    const only = section("van", "VAN", [block("r1"), block("w", { questionType: "ESSAY", omitted: true })]);
    expect(removeLiteratureRow(only, "r1")).toBe(only);
    expect(removeLiteratureRow(only, "w")).toBe(only);
    expect(removeLiteratureRow(van(), "r1").blocks.map((item) => item.id)).toEqual(["r2"]);
  });

  it("bỏ mã dòng khỏi chỉ tiêu cấp môn; chỉ tiêu chỉ của dòng bị xóa thì bỏ, không thành chỉ tiêu cả môn", () => {
    const quota = (id: string, groupIds?: string[]) => ({ id, nodeIds: ["n"], count: 1, groupIds }) as unknown as NonNullable<ExamSection["topicQuotas"]>[number];
    const value = { ...van(), topicQuotas: [quota("q1", ["r1", "r2"]), quota("q2", ["r1"]), quota("q3")] };
    expect(removeLiteratureRow(value, "r1").topicQuotas!.map((item) => item.groupIds)).toEqual([["r2"], undefined]);
  });

  it("quy tắc MAPID của dòng bị xóa thành quy tắc của nhóm đã xóa", () => {
    const rules = [{ id: "m1", groupId: "r1" }, { id: "m2" }] as unknown as NonNullable<ExamSection["mapidRules"]>;
    expect(removeLiteratureRow({ ...van(), mapidRules: rules }, "r1").mapidRules).toEqual([{ id: "m1", groupId: "r1", deletedGroupName: "r1" }, { id: "m2" }]);
  });
});

describe("AC-B5 không khóa số câu theo mẫu ở Ngữ văn", () => {
  const template = {
    kind: "HSA",
    fixedCounts: true,
    parts: [
      {
        name: "P",
        questionCount: 60,
        durationMinutes: null,
        mode: "FIXED",
        sections: [
          { subjectCode: "VAN", questionCount: 50, blocks: [] },
          { subjectCode: "ANH", questionCount: 10, blocks: [] },
        ],
      },
    ],
  } as never;

  it("bước 1: dòng Ngữ văn không khóa, môn khác và phần vẫn khóa", () => {
    const rows = overviewRowsFromParts([part("p", [van(), english()])], { fixedCounts: true, countsLocked: true, kind: "HSA" });
    expect(rows.map((row) => row.lockedCount)).toEqual([true, false, true]);
    expect(overviewRowsFromTemplate(template, "FULL").map((row) => row.lockedCount)).toEqual([true, false, true]);
  });

  it("bước 1: phần chỉ có Ngữ văn không khóa", () => {
    const rows = overviewRowsFromParts([part("p", [van()])], { fixedCounts: false, countsLocked: true, kind: "VSAT" });
    expect(rows.map((row) => row.lockedCount)).toEqual([false]);
  });
});

describe("AC-B6 thang điểm đổi theo dòng Ngữ văn", () => {
  const exam = (over: Partial<ExamDetail> = {}) => ({ kind: "HSA", buildMode: "STANDARD", practiceScoring: "RAW", maxScore: 60, referenceMax: null, ...over }) as ExamDetail;
  const base = [part("p", [van(), english()])];
  const change = (draft: ExamPart[], value = exam(), baseline = base) => scaleChange(value, baseline, draft, []);

  it("thêm, xóa, đổi số câu, đổi điểm", () => {
    expect(change(add(base))).toEqual({ from: 60, to: 61 });
    expect(change(remove(base, "r1"))).toEqual({ from: 60, to: 55 });
    expect(change(edit(base, "r1", { questionCount: 8 }))).toEqual({ from: 60, to: 63 });
    expect(change(edit(base, "r1", { requiredPointsPerQuestion: 2 }))).toEqual({ from: 60, to: 65 });
  });

  it("trả về số cũ thì không còn thông báo; sửa môn khác không đổi thang", () => {
    expect(change(edit(edit(base, "r1", { questionCount: 8 }), "r1", { questionCount: 5 }))).toBeNull();
    expect(change([{ ...base[0]!, sections: [van(), editRow(english(), "a1", { questionCount: 12 })] }])).toBeNull();
  });

  it("thang đang lệch, chưa có thang, thiếu điểm mỗi câu, bài ôn: thang không đổi", () => {
    expect(change(add(base), exam({ maxScore: 70 }))).toBeNull();
    expect(change(add(base), exam({ maxScore: null }))).toBeNull();
    expect(change(add(base), exam({ buildMode: "REVIEW" }))).toBeNull();
    const unset = [part("p", [van(), section("anh", "ANH", [block("a1")])])];
    expect(change(add(unset), exam(), unset)).toBeNull();
  });

  it("LINEAR so và đổi theo referenceMax; điểm lẻ không sai số", () => {
    expect(change(add(base), exam({ practiceScoring: "LINEAR", referenceMax: 60, maxScore: 100 }))).toEqual({ from: 60, to: 61 });
    expect(change(add(base), exam({ practiceScoring: "LINEAR", referenceMax: 100, maxScore: 60 }))).toBeNull();
    const decimal = [part("p", [section("van", "VAN", [block("r1", points(0.2, { questionCount: 30 }))])])];
    expect(change(add(decimal), exam({ maxScore: 6 }), decimal)).toEqual({ from: 6, to: 6.2 });
  });

  it("câu chùm: điểm tính theo từng câu con", () => {
    const sets = [part("p", [section("van", "VAN", [setBlock("s", 5, 5, points(1))])])];
    expect(change(edit(sets, "s", { setCount: 6, questionCount: 30 }), exam({ maxScore: 25 }), sets)).toEqual({ from: 25, to: 30 });
  });
});
