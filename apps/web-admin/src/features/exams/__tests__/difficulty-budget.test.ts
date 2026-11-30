import { describe, expect, it } from "vitest";
import { validateDraft } from "../components/exam-structure-draft";
import { budgetViolation, difficultyBudget, difficultyMismatches } from "../difficulty-budget";
import type { MatrixAxes } from "../matrix";
import { sectionCaseCounts } from "../subject-matrix";
import { fitsForm } from "../subject-forms/fit";
import { subjectFormFor } from "../subject-forms/registry";
import type { BlockMatrix, ExamPart, ExamSection } from "../types";
import { block, part, section, setBlock, standardFixtureTemplates } from "./subject-form-builders";

/** R-16 (UNI-2915 AC-A1..A6): ngân sách độ khó của môn và các dòng, cùng luật với máy chủ. */
const axes: MatrixAxes = { grades: ["G11", "G12"], difficulties: ["NB", "TH", "VD", "VDC"] };

const separate = (values: Record<string, number>, over: Partial<BlockMatrix> = {}): BlockMatrix => ({
  mode: "SEPARATE",
  unit: "COUNT",
  cells: [],
  byGrade: [],
  byDifficulty: Object.entries(values).map(([code, value]) => ({ code, value })),
  ...over,
});
const combined = (cells: Array<[string, string, number]>): BlockMatrix => ({
  mode: "COMBINED",
  unit: "COUNT",
  byGrade: [],
  byDifficulty: [],
  cells: cells.map(([gradeCode, difficultyCode, value]) => ({ gradeCode, difficultyCode, value })),
});
const row = (id: string, count: number, matrix: BlockMatrix | null = null, over = {}) => block(id, { questionCount: count, matrix, ...over });
const van = (matrix: BlockMatrix | null, rows: ExamSection["blocks"], over: Partial<ExamSection> = {}) =>
  section("sec", "VAN", rows, { matrix, questionCount: rows.reduce((total, item) => total + (item.questionCount ?? 0), 0), ...over });
const mismatches = (value: ExamSection, count = value.questionCount) => difficultyMismatches(difficultyBudget(value, count, axes));
const draftIssues = (parts: ExamPart[]) =>
  validateDraft(parts, axes).filter((issue) => (issue.code as string) === "ROW_DIFFICULTY_MISMATCH") as unknown as Array<Record<string, unknown>>;

describe("AC-A1, A2 phép sửa làm mức vượt thêm bị từ chối", () => {
  const before = van(separate({ NB: 10, TH: 10 }), [row("r1", 10, separate({ NB: 6 })), row("r2", 10, separate({ NB: 4 }))]);
  const violation = (after: ExamSection, from = before) => budgetViolation(difficultyBudget(from, 20, axes), difficultyBudget(after, 20, axes));

  it("AC-A1 dòng vượt số còn lại: nêu mức, số của môn, số đã chia", () => {
    expect(violation({ ...before, blocks: [row("r1", 10, separate({ NB: 7 })), before.blocks[1]!] })).toEqual({ code: "NB", cap: 10, allocated: 11 });
    expect(violation({ ...before, blocks: [row("r1", 10, separate({ NB: 5 })), before.blocks[1]!] })).toBeNull();
  });

  it("AC-A2 số của môn nhỏ hơn tổng các dòng; môn vừa đủ mẫu số biến mức trống thành trần 0", () => {
    expect(violation({ ...before, matrix: separate({ NB: 9, TH: 10 }) })).toEqual({ code: "NB", cap: 9, allocated: 10 });
    const partial = van(null, [row("r1", 10, separate({ NB: 5 })), row("r2", 10)]);
    expect(violation({ ...partial, matrix: separate({ VDC: 20 }) }, partial)).toEqual({ code: "NB", cap: 0, allocated: 5 });
    expect(violation({ ...partial, matrix: separate({ VDC: 19, NB: 0 }) }, partial)).toBeNull();
  });

  it("AC-A2 dữ liệu cũ đang vượt được sửa giảm dần, không được tăng thêm", () => {
    const over = van(separate({ NB: 5, TH: 15 }), [row("r1", 10, separate({ NB: 10 })), row("r2", 10)]);
    expect(violation({ ...over, blocks: [row("r1", 10, separate({ NB: 8 })), over.blocks[1]!] }, over)).toBeNull();
    expect(violation({ ...over, blocks: [over.blocks[0]!, row("r2", 10, separate({ NB: 1 }))] }, over)).toEqual({ code: "NB", cap: 5, allocated: 11 });
  });

  it("AC-A1 nhập theo tỷ lệ: đủ 100% được quy ra số câu bằng phần dư lớn nhất", () => {
    const percent = van(separate({ NB: 50, TH: 50 }, { unit: "PERCENT" }), [row("r1", 10), row("r2", 10)]);
    const first = row("r1", 10, separate({ NB: 100 }, { unit: "PERCENT" }));
    expect(violation({ ...percent, blocks: [first, row("r2", 10, separate({ NB: 1 }))] }, percent)).toEqual({ code: "NB", cap: 10, allocated: 11 });
    expect(violation({ ...percent, blocks: [first, row("r2", 10)] }, percent)).toBeNull();
  });
});

describe("AC-A2 ô của môn đang có số không về 0 khi các dòng đã chia", () => {
  const rows = [row("r1", 10, separate({ NB: 5 })), row("r2", 10)];
  const violation = (from: BlockMatrix, to: BlockMatrix | null, blocks = rows) =>
    budgetViolation(difficultyBudget(van(from, blocks), 20, axes), difficultyBudget(van(to, blocks), 20, axes));

  it.each<[string, BlockMatrix, BlockMatrix]>([
    ["đưa về 0, môn khai chưa đủ", separate({ NB: 5 }), separate({ NB: 0 })],
    ["xóa trống, môn khai chưa đủ", separate({ NB: 5, TH: 5 }), separate({ TH: 5 })],
    ["môn khai đủ", separate({ NB: 5, TH: 15 }), separate({ NB: 0, TH: 15 })],
    ["dữ liệu cũ đang vượt", separate({ NB: 3 }), separate({ NB: 0 })],
    ["tỷ lệ chưa đủ 100%", separate({ NB: 40 }, { unit: "PERCENT" }), separate({ NB: 0 }, { unit: "PERCENT" })],
    ["kết hợp: ô cuối của cột", combined([["G11", "NB", 5]]), combined([["G11", "NB", 0]])],
  ])("%s", (_name, from, to) => {
    expect(violation(from, to)).toEqual({ code: "NB", cap: 0, allocated: 5 });
  });

  it("được phép khi dòng chưa chia mức đó, khi mức vốn trống, khi cột kết hợp còn số", () => {
    expect(violation(separate({ NB: 5, TH: 5 }), separate({ NB: 5 }))).toBeNull();
    expect(violation(separate({ TH: 5 }), separate({ NB: 0, TH: 5 }))).toBeNull();
    expect(violation(combined([["G11", "NB", 5], ["G12", "NB", 5]]), combined([["G11", "NB", 0], ["G12", "NB", 5]]))).toBeNull();
    expect(violation(separate({ NB: 5 }), separate({ NB: 0 }), [row("r1", 20)])).toBeNull();
  });
});

describe("AC-A3 mọi dòng đều khai thì tổng phải bằng số của môn", () => {
  it("thiếu ở một mức có trần là lỗi; còn dòng chưa khai thì không", () => {
    const subject = separate({ NB: 10, TH: 10 });
    const first = row("r1", 10, separate({ NB: 4, TH: 6 }));
    expect(mismatches(van(subject, [first, row("r2", 10, separate({ NB: 5, TH: 4 }))]))).toEqual([{ code: "NB", cap: 10, allocated: 9 }]);
    expect(mismatches(van(subject, [first, row("r2", 10)]))).toEqual([]);
  });

  it("môn khai chưa đủ, mọi dòng đã khai: so bằng ở mọi mức, mức trống của môn tính 0", () => {
    const partial = separate({ NB: 8, TH: 0, VD: 0, VDC: 0 });
    expect(mismatches(van(partial, [row("r1", 10, separate({ NB: 8, TH: 2 })), row("r2", 10, separate({ VD: 10 }))]))).toEqual([
      { code: "TH", cap: 0, allocated: 2 },
      { code: "VD", cap: 0, allocated: 10 },
    ]);
    expect(mismatches(van(separate({ NB: 8 }), [row("r1", 10, separate({ NB: 8, TH: 2 }))]))).toEqual([{ code: "TH", cap: 0, allocated: 2 }]);
  });

  it("môn khai chưa đủ, còn dòng chưa khai: mức 0 không có trần; mức có số vẫn so", () => {
    const partial = separate({ NB: 8, TH: 0 });
    expect(mismatches(van(partial, [row("r1", 10, separate({ NB: 8, TH: 2 })), row("r2", 10)]))).toEqual([]);
    expect(mismatches(van(partial, [row("r1", 10, separate({ NB: 9, TH: 1 })), row("r2", 10)]))).toEqual([{ code: "NB", cap: 8, allocated: 9 }]);
  });
});

describe("AC-A4 dữ liệu đã lưu lệch thành lỗi cần xử lý", () => {
  it("ca của BA: Văn HSA dòng NB 5, môn VDC 50", () => {
    const value = van(separate({ VDC: 50 }), [row("r1", 5, separate({ NB: 5 })), row("r2", 45)], { questionCount: 50 });
    expect(draftIssues([part("p", [value])])).toEqual([
      { code: "ROW_DIFFICULTY_MISMATCH", location: { partId: "p", optionId: null, sectionId: "sec" }, difficultyCode: "NB", required: 0, available: 5 },
    ]);
  });

  it("ca của BA: SP2E Văn cũ 8/8/7/7 mọi dòng NB, môn VDC 30: một lỗi mỗi mức", () => {
    const rows = [8, 8, 7, 7].map((size, index) => setBlock(`r${index}`, 1, size, { matrix: separate({ NB: size }) }));
    const value = van(separate({ VDC: 30 }), rows, { questionCount: 30 });
    expect(draftIssues([part("p", [value])]).map((issue) => [issue.difficultyCode, issue.required, issue.available])).toEqual([["NB", 0, 30], ["VDC", 30, 0]]);
  });

  it("kết hợp dùng tổng cột độ khó; tỷ lệ của môn quy ra số câu", () => {
    const cells = combined([["G11", "NB", 3], ["G12", "NB", 3], ["G11", "TH", 4]]);
    expect(mismatches(van(cells, [row("r1", 10, separate({ NB: 7, TH: 3 }))]))).toEqual([{ code: "NB", cap: 6, allocated: 7 }, { code: "TH", cap: 4, allocated: 3 }]);
    const percent = separate({ NB: 33, TH: 33, VD: 34 }, { unit: "PERCENT" });
    expect(mismatches(van(percent, [row("r1", 10, separate({ NB: 4, TH: 3, VD: 3 }))]))).toEqual([{ code: "NB", cap: 3, allocated: 4 }, { code: "VD", cap: 4, allocated: 3 }]);
  });

  it("tỷ lệ hòa phần dư: câu thừa về mức khai trước, như máy chủ", () => {
    const half = separate({ VD: 50, NB: 50 }, { unit: "PERCENT" });
    expect(mismatches(van(half, [row("r1", 5, separate({ NB: 2, VD: 3 }))]))).toEqual([]);
    expect(mismatches(van(separate({ VD: 3, NB: 2 }), [row("r1", 5, half)]))).toEqual([]);
    const cells = { ...combined([["G12", "VD", 50], ["G11", "NB", 50]]), unit: "PERCENT" as const };
    expect(mismatches(van(cells, [row("r1", 5, separate({ NB: 2, VD: 3 }))]))).toEqual([]);
  });

  it("đi hết subjectPool và môn của phương án", () => {
    const value = van(separate({ VDC: 10 }), [row("r1", 10, separate({ NB: 10 }))]);
    const pool = { ...part("pool", []), codeSource: "COMBINATION", subjectPool: [value] } as unknown as ExamPart;
    expect(draftIssues([pool])).toHaveLength(2);
    const choice = { ...part("choice", []), mode: "CHOICE", options: [{ id: "o1", kind: "SUBJECT", code: "VAN", sections: [value] }] } as unknown as ExamPart;
    expect(draftIssues([choice]).map((issue) => (issue.location as { optionId: string }).optionId)).toEqual(["o1", "o1"]);
  });
});

describe("AC-A5 một bên chưa khai thì không lỗi", () => {
  it.each<[string, ExamSection]>([
    ["môn không khai", van(null, [row("r1", 10, separate({ NB: 10 }))])],
    ["môn toàn 0", van(separate({ NB: 0, TH: 0 }), [row("r1", 10, separate({ NB: 10 }))])],
    ["dòng không khai", van(separate({ NB: 10 }), [row("r1", 10)])],
    ["dòng toàn 0", van(separate({ NB: 10 }), [row("r1", 10, separate({ NB: 0 }))])],
    ["tỷ lệ chưa đủ 100%", van(separate({ NB: 50 }, { unit: "PERCENT" }), [row("r1", 10, separate({ TH: 10 }))])],
    ["tính theo lệnh hỏi", van(separate({ NB: 10 }, { basis: "PROMPT" }), [row("r1", 10, separate({ TH: 10 }))])],
    ["dòng tạm bỏ qua", van(separate({ NB: 10 }), [row("r1", 10), row("r2", 5, separate({ TH: 5 }), { omitted: true })], { questionCount: 10 })],
  ])("%s", (_name, value) => {
    expect(mismatches(value)).toEqual([]);
  });
});

describe("AC-A6 mọi dạng đề", () => {
  it("mẫu mặc định của mọi kỳ không sinh lỗi mới", () => {
    const templates = standardFixtureTemplates();
    expect(templates.length).toBeGreaterThan(20);
    for (const template of templates) expect(draftIssues(template.parts)).toEqual([]);
  });

  it("Chỉ đối chiếu không đổi quy tắc", () => {
    const value = van(separate({ NB: 10 }, { difficultyEnforcement: "REFERENCE" }), [row("r1", 10, separate({ TH: 10 }))]);
    expect(mismatches(value).map((item) => item.code)).toEqual(["NB", "TH"]);
  });

  it("môn MT có dòng khai ma trận riêng đi theo MD và vẫn được kiểm", () => {
    const value = { ...van(separate({ NB: 10 }), [row("r1", 10, separate({ TH: 10 }))]), subjectCode: "TOAN" };
    expect(fitsForm(value, subjectFormFor("HSA", "TOAN")!, { kindCode: "HSA", subjectCode: "TOAN" }).fits).toBe(false);
    expect(draftIssues([part("p", [value])])).toHaveLength(2);
  });

  it("môn nhiều trường hợp số câu dùng số lớn nhất", () => {
    const option = { id: "o1", kind: "SUBJECT_CHOICE", code: "KH", countsByPick: [17, 17, 16], chooseSubjects: 3, sections: [] };
    const varying = { ...van(separate({ NB: 17 }), [row("r1", 16, separate({ NB: 16 })), row("r2", 1, separate({ TH: 1 }))]), questionCount: null };
    expect(sectionCaseCounts(varying, option as never).at(-1)).toBe(17);
    expect(mismatches(varying, 17).map((item) => item.code)).toEqual(["NB", "TH"]);
  });
});
