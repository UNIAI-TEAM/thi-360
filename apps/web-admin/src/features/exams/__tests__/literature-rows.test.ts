import { describe, expect, it } from "vitest";
import { overviewRowsFromTemplate } from "../create-exam-overview";
import { overviewRowsFromParts } from "../create-exam-overview-structure";
import { addLiteratureRow, isLiteratureSection, newLiteratureRow, removeLiteratureRow, rowCount, rowLimitReached, scaleChange, syncLiterature } from "../literature-rows";
import { listSubjectFormPairs, subjectFormFor } from "../subject-forms/registry";
import type { ExamDetail, ExamPart, ExamPartOption, ExamSection, QuestionBlock, StructureCombination } from "../types";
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
const onVan = (parts: ExamPart[], update: (value: ExamSection) => ExamSection, saved?: ExamPart[]) =>
  syncLiterature(
    "HSA",
    parts,
    parts.map((item) => ({ ...item, sections: item.sections.map((value) => (value.subjectCode === "VAN" ? update(value) : value)) })),
    saved,
  );
const add = (parts: ExamPart[]) => onVan(parts, (value) => addLiteratureRow(value, newLiteratureRow(value, "Dòng 3")));
const remove = (parts: ExamPart[], id: string) => onVan(parts, (value) => removeLiteratureRow(value, id));
const editRow = (value: ExamSection, id: string, patch: Partial<QuestionBlock>) => ({ ...value, blocks: value.blocks.map((row) => (row.id === id ? { ...row, ...patch } : row)) });
const edit = (parts: ExamPart[], id: string, patch: Partial<QuestionBlock>) => onVan(parts, (value) => editRow(value, id, patch));
const ranges = (value: ExamPart | undefined) => value!.sections.flatMap((item) => item.blocks.map((row) => (row.positionRange ? [row.positionRange.from, row.positionRange.to] : null)));

describe("AC-B1 môn có đồng bộ thang điểm Ngữ văn", () => {
  it.each(["HSA", "QDA", "BCA", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT"])("%s Ngữ văn", (kind) => {
    expect(subjectFormFor(kind, "VAN")!.literatureSync).toBe(true);
    expect(isLiteratureSection(kind, "VAN")).toBe(true);
  });

  it("không môn nào khác, kể cả Tiếng Việt V-ACT", () => {
    const others = listSubjectFormPairs().filter(({ entry, subjectCode }) => entry.literatureSync === true && subjectCode !== "VAN");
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

  it("SP2E, SPT, THPTQG, H-SCA (uniworkos 1759, 1761): dòng mới không mang điều kiện nào, kể cả điểm mỗi câu", () => {
    const base = section("van", "VAN", [block("r1", points(0.8, { tagCodes: ["VAN_THO"] })), block("r2", points(4))]);
    const row = newLiteratureRow(base, "Dòng 3", true);
    expect(row).toMatchObject({ questionType: "SINGLE_CHOICE", questionCount: 1, requiredPointsPerQuestion: null, tagCodes: [], knowledgeScope: null, matrix: null });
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

describe("AC-B3 môn có dòng lấy phần còn lại giữ số câu của môn", () => {
  const rest = () =>
    [part("p", [section("van", "VAN", [block("r1", points(1)), block("r2", points(1)), block("w", points(2, { questionCount: null }))], { questionCount: 50 })], { maxPoints: 80 })];

  it("sửa, thêm, xóa dòng khác: số câu của môn và phần không đổi, điểm theo phần còn lại", () => {
    expect(edit(rest(), "r1", { questionCount: 11 })[0]).toMatchObject({ questionCount: 50, maxPoints: 79, sections: [{ questionCount: 50 }] });
    expect(remove(rest(), "r1")[0]).toMatchObject({ questionCount: 50, maxPoints: 90, sections: [{ questionCount: 50 }] });
    expect(add(rest())[0]).toMatchObject({ questionCount: 50, maxPoints: 80, sections: [{ questionCount: 50 }] });
  });

  it("bật lấy phần còn lại giữ số câu của môn; tắt với đúng số còn lại không đổi gì", () => {
    const fixed = edit(rest(), "w", { questionCount: 30 });
    expect(fixed[0]).toMatchObject({ questionCount: 50, maxPoints: 80, sections: [{ questionCount: 50 }] });
    expect(edit(fixed, "w", { questionCount: null })[0]).toMatchObject({ questionCount: 50, maxPoints: 80, sections: [{ questionCount: 50 }] });
  });

  it("R2-7: dòng khác vượt số câu của môn (dòng lấy phần còn lại không rõ số câu): điểm của phần theo bản đã lưu, như máy chủ", () => {
    const saved = rest();
    const step = (parts: ExamPart[], id: string, patch: Partial<QuestionBlock>) => onVan(parts, (value) => editRow(value, id, patch), saved);
    // r1 45 + r2 10 > 50: phần còn lại âm, LiteratureScale.sum trả null nên máy chủ không đổi thang; web không cộng điểm.
    const over = step(saved, "r1", { questionCount: 45 });
    expect(over[0]).toMatchObject({ questionCount: 50, maxPoints: 80, sections: [{ questionCount: 50 }] });
    // Sửa về số hợp lệ: so với bản đã lưu (80) là r1 11 + r2 10 + w 29 × 2 = 79, như máy chủ.
    expect(step(over, "r1", { questionCount: 11 })[0]).toMatchObject({ questionCount: 50, maxPoints: 79 });
    // Xóa dòng lấy phần còn lại khi đang vượt: 45 + 10 = 55 câu, 55 điểm; máy chủ: 55 - 80 = -25.
    const removed = onVan(over, (value) => removeLiteratureRow(value, "w"), saved);
    expect(removed[0]).toMatchObject({ questionCount: 55, maxPoints: 55 });
  });
});

describe("AC-B3 chỉ tiêu dạng trả lời cấp môn theo các dòng", () => {
  type Quotas = NonNullable<ExamSection["answerQuotas"]>;
  const single = (value: number) => ({ answerType: "SINGLE_CHOICE" as const, value });
  const withQuotas = (items: Quotas["items"], unit: Quotas["unit"] = "COUNT") => [part("p", [{ ...van(), answerQuotas: { unit, items } }])];
  const items = (parts: ExamPart[]) => parts[0]!.sections[0]!.answerQuotas?.items.map((item) => [item.answerType, item.value]);

  it("thêm, sửa số câu, xóa dòng: cộng đúng phần chênh của dạng; thêm rồi xóa về đúng bản cũ", () => {
    const added = add(withQuotas([single(50)]));
    expect(items(added)).toEqual([["SINGLE_CHOICE", 51]]);
    const newId = added[0]!.sections[0]!.blocks.at(-1)!.id;
    expect(items(remove(added, newId))).toEqual([["SINGLE_CHOICE", 50]]);
    expect(items(edit(withQuotas([single(50)]), "r1", { questionCount: 7 }))).toEqual([["SINGLE_CHOICE", 52]]);
  });

  it("đổi dạng của dòng chuyển số câu sang dạng mới, kể cả dạng chưa có chỉ tiêu", () => {
    expect(items(edit(withQuotas([single(50)]), "r1", { questionType: "TRUE_FALSE" }))).toEqual([["SINGLE_CHOICE", 45], ["TRUE_FALSE", 5]]);
    expect(items(edit(withQuotas([single(50)]), "r1", { questionType: "ESSAY" }))).toEqual([["SINGLE_CHOICE", 45], ["ESSAY", 5]]);
  });

  it("xóa dòng khi môn có dòng dạng khác ba dạng chuẩn không làm mất chỉ tiêu", () => {
    const essay = edit(withQuotas([single(50)]), "r1", { questionType: "ESSAY" });
    const added = add(essay);
    expect(items(remove(added, added[0]!.sections[0]!.blocks.at(-1)!.id))).toEqual([["SINGLE_CHOICE", 45], ["ESSAY", 5]]);
  });

  it("câu chùm: theo dạng câu con; môn có chỉ tiêu Bộ câu hỏi thì vào chỉ tiêu đó", () => {
    const set = { questionType: "QUESTION_SET" as const, setCount: 2, setSize: 4, questionCount: 8, childAnswerType: "SINGLE_CHOICE" as const };
    expect(items(edit(withQuotas([single(50)]), "r1", set))).toEqual([["SINGLE_CHOICE", 53]]);
    expect(items(edit(withQuotas([single(50), { answerType: "QUESTION_SET", value: 0 }]), "r1", set))).toEqual([["SINGLE_CHOICE", 45], ["QUESTION_SET", 8]]);
  });

  it("tỷ lệ: vẫn đủ 100%", () => {
    const changed = edit(withQuotas([single(90), { answerType: "TRUE_FALSE", value: 10 }], "PERCENT"), "r2", { questionCount: 95 });
    expect(items(changed)).toEqual([["SINGLE_CHOICE", 95], ["TRUE_FALSE", 5]]);
  });

  it("sửa khác không đụng chỉ tiêu đã lệch; môn không có chỉ tiêu vẫn không có", () => {
    expect(items(edit(withQuotas([single(40)]), "r1", { name: "Tên mới" }))).toEqual([["SINGLE_CHOICE", 40]]);
    expect(items(add([part("p", [van()])]))).toBeUndefined();
  });
});

describe("AC-B4 xóa dòng", () => {
  it("không xóa dòng đang tính cuối cùng, vẫn xóa được dòng tạm bỏ qua", () => {
    const only = section("van", "VAN", [block("r1"), block("w", { questionType: "ESSAY", omitted: true })]);
    expect(removeLiteratureRow(only, "r1")).toBe(only);
    expect(removeLiteratureRow(only, "w").blocks.map((item) => item.id)).toEqual(["r1"]);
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

  it("bước 1: không khóa số câu của bất kỳ phần hay môn nào", () => {
    const rows = overviewRowsFromParts([part("p", [van(), english()])]);
    expect(rows.map((row) => row.key)).toEqual(["p:0", "p:0/s:0", "p:0/s:1"]);
    expect(overviewRowsFromTemplate(template, "FULL").map((row) => row.key)).toEqual(["p:0", "p:0/s:0", "p:0/s:1"]);
  });

  it("bước 1: phần chỉ có một môn Ngữ văn hiện một dòng phần", () => {
    const rows = overviewRowsFromParts([part("p", [van()])]);
    expect(rows.map((row) => row.key)).toEqual(["p:0"]);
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

  it("uniworkos 1759: dòng mới chưa có điểm mỗi câu thì thang không đổi cho tới khi người soạn thêm điểm", () => {
    const unpriced = onVan(base, (value) => addLiteratureRow(value, newLiteratureRow(value, "Dòng 3", true)));
    expect(change(unpriced)).toBeNull();
    expect(unpriced[0]!.questionCount).toBe(base[0]!.questionCount + 1);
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

describe("AC-B6 thang điểm khớp với LiteratureScale của máy chủ", () => {
  const exam = (maxScore: number) => ({ kind: "HSA", buildMode: "STANDARD", practiceScoring: "RAW", maxScore, referenceMax: null }) as ExamDetail;
  const option = (id: string, sections: ExamSection[], over: Partial<ExamPartOption> = {}): ExamPartOption => ({ id, kind: "SUBJECT", code: id, sections, chooseSubjects: null, countsByPick: null, ...over });
  const sized = (id: string, subjectCode: string, questionCount: number | null, each: number | null = 1) => section(id, subjectCode, [block(`${id}1`, { questionCount, requiredPointsPerQuestion: each })]);
  const choice = (options: ExamPartOption[], choose: number | null = 1) => part("c", [], { mode: "CHOICE", participation: { mode: "CHOICE", choose }, options });
  const fixed = () => part("p", [van()]);
  const pool = (...sections: ExamSection[]) => part("k", [], { codeSource: { source: "GLOBAL_LIST", branch: null }, subjectPool: sections });
  const combination = (code: string, partId: string, ...subjectCodes: string[]): StructureCombination => ({ code, examCode: null, partId, subjectCodes, missingSubjects: [], nameVi: null, nameEn: null });
  /** Thêm một dòng Ngữ văn 1 điểm vào phần chung. */
  const change = (parts: ExamPart[], maxScore: number, combinations: StructureCombination[] = []) => scaleChange(exam(maxScore), parts, add(parts), combinations);

  it("phần chênh chỉ tính Ngữ văn ở môn chung: không tính phương án, kho môn", () => {
    const optional = [fixed(), choice([option("o", [sized("v", "VAN", 10)])])];
    expect(scaleChange(exam(60), optional, [optional[0]!, choice([option("o", [sized("v", "VAN", 12)])])], [])).toBeNull();
    const pooled = [fixed(), pool(sized("v", "VAN", 10))];
    const combinations = [combination("A", "k", "VAN")];
    const edited = pool(sized("v", "VAN", 12));
    expect(scaleChange(exam(60), pooled, [pooled[0]!, edited], combinations)).toBeNull();
    expect(scaleChange(exam(60), pooled, [add([fixed()])[0]!, edited], combinations)).toEqual({ from: 60, to: 61 });
  });

  it("phương án chọn 1: mọi phương án phải khớp thang", () => {
    const second = (...counts: [number, number | null]) => [fixed(), choice([option("a", [sized("a", "LY", 10)]), option("b", [sized("b", "HOA", ...counts)])])];
    expect(change(second(5, 2), 60)).toEqual({ from: 60, to: 61 });
    expect(change(second(12, 1), 60)).toBeNull();
    expect(change(second(10, null), 60)).toBeNull();
  });

  it("hai phần chọn: lộ trình là mọi cách ghép", () => {
    const second = (count: number) => ({ ...choice([option("c", [sized("c", "SU", 5)]), option("d", [sized("d", "DIA", count)])]), id: "c2" });
    const first = choice([option("a", [sized("a", "LY", 5)]), option("b", [sized("b", "HOA", 5)])]);
    expect(change([fixed(), first, second(5)], 60)).toEqual({ from: 60, to: 61 });
    expect(change([fixed(), first, second(6)], 60)).toBeNull();
  });

  it("phương án chọn khác 1, hoặc không có phương án: không đổi thang", () => {
    const options = [option("a", [sized("a", "LY", 10)]), option("b", [sized("b", "HOA", 10)])];
    expect(change([fixed(), choice(options, 2)], 60)).toBeNull();
    expect(change([fixed(), choice(options, null)], 60)).toBeNull();
    expect(change([fixed(), choice([])], 50)).toBeNull();
  });

  it("nhóm nằm thẳng trong phương án cũng tính điểm", () => {
    const direct = option("a", [sized("a", "LY", 6)], { blocks: [block("d", points(1, { questionCount: 4 }))] });
    expect(change([fixed(), choice([direct])], 60)).toEqual({ from: 60, to: 61 });
    expect(change([fixed(), choice([direct])], 56)).toBeNull();
  });

  it("SUBJECT_CHOICE: điểm = số câu các lượt chọn × điểm mỗi câu chung", () => {
    const subjects = (...each: Array<number | null>) => each.map((value, index) => sized(`s${index}`, `S${index}`, 17, value));
    const pick = (sections: ExamSection[], countsByPick: number[] | null = [17, 17, 16]) => [fixed(), choice([option("sc", sections, { kind: "SUBJECT_CHOICE", chooseSubjects: 3, countsByPick })])];
    expect(change(pick(subjects(1, 1, 1, 1)), 100)).toEqual({ from: 100, to: 101 });
    expect(change(pick(subjects(1, 1, 1, 1)), 101)).toBeNull();
    expect(change(pick(subjects(1, 1, 1, 2)), 100)).toBeNull();
    expect(change(pick(subjects(1, 1, 1, null)), 100)).toBeNull();
    expect(change(pick(subjects(null, null, null)), 100)).toBeNull();
    expect(change(pick(subjects(1, 1, 1), null), 101)).toBeNull();
  });

  it("codeSource: mọi tổ hợp của phần phải khớp thang, không có tổ hợp thì không đổi", () => {
    const parts = [fixed(), pool(sized("l", "LY", 10), sized("h", "HOA", 10), sized("s", "SINH", 12))];
    const first = combination("A", "k", "LY", "HOA");
    expect(change(parts, 70, [first])).toEqual({ from: 70, to: 71 });
    expect(change(parts, 70, [first, combination("B", "k", "LY", "SINH")])).toBeNull();
    expect(change(parts, 70, [combination("X", "other", "LY"), first])).toEqual({ from: 70, to: 71 });
    expect(change(parts, 50)).toBeNull();
  });

  it("chỉ môn trong kho được chọn mới cần đủ điểm", () => {
    const parts = [fixed(), pool(sized("l", "LY", 10), sized("u", "SU", 10, null))];
    expect(change(parts, 60, [combination("A", "k", "LY")])).toEqual({ from: 60, to: 61 });
    expect(change(parts, 60, [combination("A", "k", "LY", "SU")])).toBeNull();
  });

  it("bản lưu có dòng đang tính 0 câu: không đổi; dòng tạm bỏ qua không ảnh hưởng", () => {
    expect(change([part("p", [van(), sized("z", "ANH", 0)])], 50)).toBeNull();
    const skipped = section("z", "ANH", [block("z1", { questionCount: 0, omitted: true })]);
    expect(change([part("p", [van(), skipped])], 50)).toEqual({ from: 50, to: 51 });
  });

  it("nhóm lấy phần còn lại và nhóm chùm tính số câu như máy chủ", () => {
    const rest = section("r", "ANH", [block("r3", points(1, { questionCount: 4 })), block("r4", points(1, { questionCount: null }))], { questionCount: 10 });
    expect(change([part("p", [van(), rest])], 60)).toEqual({ from: 60, to: 61 });
    expect(change([part("p", [van(), { ...rest, questionCount: 4 }])], 54)).toBeNull();
    expect(change([part("p", [van(), { ...rest, questionCount: null }])], 54)).toBeNull();
    const set = section("s", "ANH", [setBlock("s1", 2, 5, points(1, { questionCount: 3 }))]);
    expect(change([part("p", [van(), set])], 60)).toEqual({ from: 60, to: 61 });
    const incomplete = section("s", "ANH", [setBlock("s1", 2, 5, points(1, { setSize: null }))]);
    expect(change([part("p", [van(), incomplete])], 60)).toBeNull();
  });

  it("bản nháp có dòng Ngữ văn đang tính 0 câu hoặc thiếu điểm: không báo; tạm bỏ qua cũng không báo (ES-D-10)", () => {
    const base = [fixed()];
    const draft = (patch: Partial<QuestionBlock>) => scaleChange(exam(50), base, edit(base, "r1", patch), []);
    expect(draft({ questionCount: 0 })).toBeNull();
    expect(draft({ requiredPointsPerQuestion: null })).toBeNull();
    expect(draft({ requiredPointsPerQuestion: null, omitted: true })).toBeNull();
  });

  it("bản nháp của môn khác thiếu điểm không chặn thông báo", () => {
    const base = [part("p", [van(), english()])];
    const [next] = add(base);
    const draft = [{ ...next!, sections: [next!.sections[0]!, editRow(next!.sections[1]!, "a1", { requiredPointsPerQuestion: null })] }];
    expect(scaleChange(exam(60), base, draft, [])).toEqual({ from: 60, to: 61 });
  });
});

describe("R2-8, ES-D-9 điểm của phần không tự về 0", () => {
  // BCA: Phần 1 chỉ có Văn một dòng tự luận 1 câu × 25 điểm, phần 25 điểm.
  const bca = () => [part("p1", [section("van", "VAN", [block("e", points(25, { questionType: "ESSAY", questionCount: 1 }))], { questionCount: 1 })], { maxPoints: 25 })];
  const toggle = (parts: ExamPart[], omitted: boolean, saved?: ExamPart[]) =>
    syncLiterature(
      "BCA",
      parts,
      parts.map((item) => ({ ...item, sections: item.sections.map((value) => ({ ...value, blocks: value.blocks.map((row) => ({ ...row, omitted })) })) })),
      saved,
    );

  it.each([["so với bước trước", false], ["so với bản đã lưu", true]])("%s: bật Tạm bỏ qua giữ 25 (không gửi 0), tắt lại vẫn 25", (_label, withSaved) => {
    const saved = bca();
    const off = toggle(saved, true, withSaved ? saved : undefined);
    expect(off[0]!.maxPoints).toBe(25);
    const on = toggle(off, false, withSaved ? saved : undefined);
    expect(on[0]!.maxPoints).toBe(25);
  });

  it("T-1: không báo thang đổi về 0", () => {
    const saved = bca();
    const exam = { kind: "BCA", buildMode: "STANDARD", practiceScoring: "RAW", maxScore: 25, referenceMax: null } as ExamDetail;
    expect(scaleChange(exam, saved, toggle(saved, true, saved), [])).toBeNull();
  });

  // ES-D-10 (R2-14): phần hai dòng 25 điểm, phần và thang 50; bật, tắt theo thứ tự nào, lưu lúc nào cũng giữ 50. Cùng chuỗi
  // với LiteratureScaleTest.
  describe("phần hai dòng, lược cả hai rồi bật lại", () => {
    const two = () => [part("p1", [section("van", "VAN", [block("a", points(25, { questionType: "ESSAY", questionCount: 1 })), block("b", points(25, { questionType: "ESSAY", questionCount: 1 }))], { questionCount: 2 })], { maxPoints: 50 })];
    const set = (parts: ExamPart[], id: string, omitted: boolean, saved: ExamPart[]) =>
      syncLiterature(
        "BCA",
        parts,
        parts.map((item) => ({ ...item, sections: item.sections.map((value) => ({ ...value, blocks: value.blocks.map((row) => (row.id === id ? { ...row, omitted } : row)) })) })),
        saved,
      );
    const run = (steps: Array<[string, boolean]>, saveEachStep: boolean) => {
      let saved = two();
      let parts = saved;
      const seen: number[] = [];
      for (const [id, omitted] of steps) {
        parts = set(parts, id, omitted, saved);
        seen.push(parts[0]!.maxPoints!);
        if (saveEachStep) saved = parts;
      }
      return seen;
    };

    it.each([
      ["lưu từng bước, bật lại A rồi B", true, [["a", true], ["b", true], ["a", false], ["b", false]], [50, 50, 50, 50]],
      ["lưu từng bước, bật lại B rồi A", true, [["a", true], ["b", true], ["b", false], ["a", false]], [50, 50, 50, 50]],
      ["một lần lưu, bật lại A rồi B", false, [["a", true], ["b", true], ["a", false], ["b", false]], [50, 50, 50, 50]],
      ["một lần lưu, bật lại B rồi A", false, [["a", true], ["b", true], ["b", false], ["a", false]], [50, 50, 50, 50]],
    ] as const)("%s", (_label, saveEachStep, steps, expected) => {
      expect(run(steps.map(([id, omitted]) => [id, omitted] as [string, boolean]), saveEachStep)).toEqual(expected);
    });
  });
});

describe("R2-9 Văn nhiều phần: không tính được điểm thì xét cả bài như máy chủ", () => {
  // Như SPT_VAN_2025: Phần 1 Đọc 10 câu × 0,3; Phần 2 dòng Viết đã bật lại nhưng chưa có điểm mỗi câu.
  const spt = (wPoints: number | null) => [
    part("p1", [section("van1", "VAN", [block("a", points(0.3, { questionCount: 10 }))], { questionCount: 10 })], { maxPoints: 3 }),
    part("p2", [section("van2", "VAN", [block("w", { questionType: "ESSAY", questionCount: 1, requiredPointsPerQuestion: wPoints })], { questionCount: 1 })], { maxPoints: 7 }),
  ];
  const addToFirst = (parts: ExamPart[], saved?: ExamPart[]) =>
    syncLiterature(
      "SPT",
      parts,
      parts.map((item) => (item.id === "p1" ? { ...item, sections: item.sections.map((value) => addLiteratureRow(value, newLiteratureRow(value, "Dòng 2"))) } : item)),
      saved,
    );

  it.each([["so với bước trước", false], ["so với bản đã lưu", true]])("%s: một mục không rõ điểm thì phần 1 giữ 3", (_label, withSaved) => {
    const saved = spt(null);
    expect(addToFirst(saved, withSaved ? saved : undefined)[0]).toMatchObject({ questionCount: 11, maxPoints: 3 });
  });

  it("mọi mục rõ điểm thì phần 1 cộng 0,3", () => {
    const saved = spt(7);
    expect(addToFirst(saved, saved)[0]).toMatchObject({ questionCount: 11, maxPoints: 3.3 });
  });
});

describe("R2-10 Văn nhiều phần: phần không sửa cũng theo khi điểm cả bài thành không tính được", () => {
  // Bản đã lưu: Phần 1 Đọc 10 × 0,3 (3 điểm); Phần 2 Viết đang tạm bỏ qua, chưa có điểm mỗi câu (cả bài tính được).
  const saved = () => [
    part("p1", [section("van1", "VAN", [block("a", points(0.3, { questionCount: 10 }))], { questionCount: 10 })], { maxPoints: 3 }),
    part("p2", [section("van2", "VAN", [block("w", { questionType: "ESSAY", questionCount: 1, requiredPointsPerQuestion: null, omitted: true })], { questionCount: 0 })], { maxPoints: 7 }),
  ];
  const addToFirst = (parts: ExamPart[], base: ExamPart[]) =>
    syncLiterature(
      "SPT",
      parts,
      parts.map((item) => (item.id === "p1" ? { ...item, sections: item.sections.map((value) => addLiteratureRow(value, newLiteratureRow(value, "Dòng 2"))) } : item)),
      base,
    );
  const turnOnWriting = (parts: ExamPart[], base: ExamPart[]) =>
    syncLiterature(
      "SPT",
      parts,
      parts.map((item) => (item.id === "p2" ? { ...item, sections: item.sections.map((value) => ({ ...value, blocks: value.blocks.map((row) => ({ ...row, omitted: false })) })) } : item)),
      base,
    );

  it("ES-D-10: thêm dòng ở Phần 1 (3,3) rồi bật lại Viết điểm trống: Phần 1 giữ 3,3 như máy chủ", () => {
    const base = saved();
    const added = addToFirst(base, base);
    expect(added[0]!.maxPoints).toBe(3.3);
    expect(turnOnWriting(added, base)[0]!.maxPoints).toBe(3.3);
  });

  it("ES-D-10: bật lại Viết điểm trống rồi thêm dòng ở Phần 1: Phần 1 cộng 0,3", () => {
    const base = saved();
    expect(addToFirst(turnOnWriting(base, base), base)[0]!.maxPoints).toBe(3.3);
  });

  it("xóa điểm của dòng Viết đang tính: Phần 1 không sửa về 3; gõ lại điểm: Phần 1 trở lại 3,3", () => {
    const setPoints = (parts: ExamPart[], value: number | null, base: ExamPart[]) =>
      syncLiterature("SPT", parts, parts.map((item) => (item.id === "p2" ? { ...item, sections: item.sections.map((row) => editRow(row, "w", { requiredPointsPerQuestion: value })) } : item)), base);
    const base = saved().map((item) =>
      item.id === "p2" ? { ...item, sections: item.sections.map((row) => ({ ...editRow(row, "w", { requiredPointsPerQuestion: 7, omitted: false }), questionCount: 1 })) } : item,
    );
    const added = addToFirst(base, base);
    const cleared = setPoints(added, null, base);
    expect(cleared.map((item) => item.maxPoints)).toEqual([3, 7]);
    expect(setPoints(cleared, 7, base).map((item) => item.maxPoints)).toEqual([3.3, 7]);
  });

  it("bật lại Viết rồi tắt: Phần 1 trở lại 3,3", () => {
    const base = saved();
    const added = addToFirst(base, base);
    const on = turnOnWriting(added, base);
    const off = syncLiterature("SPT", on, on.map((item) => (item.id === "p2" ? { ...item, sections: item.sections.map((value) => ({ ...value, blocks: value.blocks.map((row) => ({ ...row, omitted: true })) })) } : item)), base);
    expect(off[0]!.maxPoints).toBe(3.3);
  });
});

describe("T-2 (ES-D-8) bài cũ: phần lệch điểm từ trước thì maxPoints không đổi theo dòng", () => {
  const turnOn = (kind: string, parts: ExamPart[], saved: ExamPart[]) =>
    syncLiterature(
      kind,
      parts,
      parts.map((item) => ({ ...item, sections: item.sections.map((value) => ({ ...value, blocks: value.blocks.map((row) => ({ ...row, omitted: false })) })) })),
      saved,
    );

  it("BCA lưu bằng giao diện nền: dòng tự luận 25 điểm đang lược, phần 25 → bật lại vẫn 25", () => {
    const saved = [part("p1", [section("van", "VAN", [block("e", points(25, { questionType: "ESSAY", questionCount: 1, omitted: true }))], { questionCount: 1 })], { maxPoints: 25 })];
    expect(turnOn("BCA", saved, saved)[0]!.maxPoints).toBe(25);
  });

  it("THPTQG Văn lược Viết bài văn: phần 10 (dòng đang tính 6 điểm) → bật lại vẫn 10", () => {
    const saved = [
      part("p1", [
        section("van", "VAN", [
          block("r", points(0.8, { questionCount: 5 })),
          block("n", points(2, { questionType: "ESSAY", questionCount: 1 })),
          block("v", points(4, { questionType: "ESSAY", questionCount: 1, omitted: true })),
        ], { questionCount: 6 }),
      ], { maxPoints: 10 }),
    ];
    expect(turnOn("THPTQG", saved, saved)[0]!.maxPoints).toBe(10);
  });

  it("phần đang khớp thì vẫn đổi theo dòng (R-17): thêm dòng 0,8 điểm, 10 thành 10,8", () => {
    const saved = [part("p1", [section("van", "VAN", [block("r", points(0.8, { questionCount: 5 })), block("n", points(6, { questionType: "ESSAY", questionCount: 1 }))], { questionCount: 6 })], { maxPoints: 10 })];
    const added = syncLiterature(
      "THPTQG",
      saved,
      saved.map((item) => ({ ...item, sections: item.sections.map((value) => addLiteratureRow(value, { ...newLiteratureRow(value, "Dòng 3"), requiredPointsPerQuestion: 0.8 })) })),
      saved,
    );
    expect(added[0]!.maxPoints).toBe(10.8);
  });
});

describe("R2-12 đã sửa tay điểm của phần trong bản nháp: lược, xóa dòng không đổi số người dùng gõ", () => {
  const rows = (count: number, each: number) => Array.from({ length: count }, (_, index) => block(`v${index + 1}`, points(each, { questionCount: each === 25 ? 1 : 10 })));
  const exam = (count: number, each: number, maxPoints: number) => [
    part("p1", [section("van", "VAN", rows(count, each), { questionCount: count * (each === 25 ? 1 : 10) })], { maxPoints }),
  ];
  const typed = (parts: ExamPart[], maxPoints: number) => parts.map((item) => ({ ...item, maxPoints }));
  const edit = (kind: string, parts: ExamPart[], saved: ExamPart[], change: (value: ExamSection) => ExamSection) =>
    syncLiterature(kind, parts, parts.map((item) => ({ ...item, sections: item.sections.map(change) })), saved);
  const omit = (parts: ExamPart[], saved: ExamPart[], id: string, omitted: boolean) =>
    edit("BCA", parts, saved, (value) => ({ ...value, blocks: value.blocks.map((row) => (row.id === id ? { ...row, omitted } : row)) }));

  it.each([20, 25])("BCA hai dòng 25: gõ phần %i, lược V1 rồi bật lại, phần giữ số đã gõ", (value) => {
    const saved = exam(2, 25, 50);
    const off = omit(typed(saved, value), saved, "v1", true);
    expect.soft(off[0]!.maxPoints).toBe(value);
    expect(omit(off, saved, "v1", false)[0]!.maxPoints).toBe(value);
  });

  it("HSA năm dòng 10 câu × 1 điểm: gõ phần 20, xóa ba dòng, phần giữ 20", () => {
    const saved = exam(5, 1, 50);
    const seen: Array<number | null | undefined> = [];
    let parts: ExamPart[] = typed(saved, 20);
    for (const id of ["v1", "v2", "v3"]) {
      parts = edit("HSA", parts, saved, (value) => removeLiteratureRow(value, id));
      seen.push(parts[0]!.maxPoints);
    }
    expect(parts[0]!.sections[0]!.blocks).toHaveLength(2);
    expect(seen).toEqual([20, 20, 20]);
  });

  it("HSA: gõ phần 20, sửa số câu hay điểm của dòng, phần giữ 20; chưa gõ thì vẫn theo dòng", () => {
    const saved = exam(5, 1, 50);
    for (const change of [{ questionCount: 5 }, { questionCount: 15 }, { requiredPointsPerQuestion: 2 }]) {
      const patched = (parts: ExamPart[]) => edit("HSA", parts, saved, (value) => editRow(value, "v1", change))[0]!.maxPoints;
      expect.soft(patched(typed(saved, 20))).toBe(20);
      expect(patched(saved)).not.toBe(50);
    }
  });
});

describe("ES-D-10, ES-D-11 Tạm bỏ qua không đổi điểm của phần hay thang", () => {
  const row = (id: string, over: Partial<QuestionBlock> = {}) => block(id, points(25, { questionType: "ESSAY", questionCount: 1, ...over }));
  const exam = (rows: QuestionBlock[], maxPoints: number, count = rows.filter((item) => item.omitted !== true).length) => [
    part("p1", [section("van", "VAN", rows, { questionCount: count })], { maxPoints }),
  ];
  const sync = (kind: string, parts: ExamPart[], saved: ExamPart[], change: (value: ExamSection) => ExamSection) =>
    syncLiterature(kind, parts, parts.map((item) => ({ ...item, sections: item.sections.map(change) })), saved);
  const patch = (parts: ExamPart[], saved: ExamPart[], id: string, over: Partial<QuestionBlock>, kind = "BCA") => sync(kind, parts, saved, (value) => editRow(value, id, over));
  const omit = (parts: ExamPart[], saved: ExamPart[], id: string, omitted = true, kind = "BCA") => patch(parts, saved, id, { omitted }, kind);
  const append = (parts: ExamPart[], saved: ExamPart[], id: string, each = 25) => sync("BCA", parts, saved, (value) => addLiteratureRow(value, row(id, { requiredPointsPerQuestion: each })));
  const drop = (parts: ExamPart[], saved: ExamPart[], id: string) => sync("BCA", parts, saved, (value) => removeLiteratureRow(value, id));
  const max = (parts: ExamPart[]) => parts[0]!.maxPoints;
  const scale = (maxScore: number, saved: ExamPart[], draft: ExamPart[], kind = "BCA") =>
    scaleChange({ kind, buildMode: "STANDARD", practiceScoring: "RAW", maxScore, referenceMax: null } as ExamDetail, saved, draft, [])?.to ?? maxScore;
  const two = () => exam([row("a"), row("b")], 50);

  it("lược một trong hai dòng: phần và thang giữ 50, số câu của môn và phần vẫn theo dòng", () => {
    const saved = two();
    const off = omit(saved, saved, "a");
    expect(off[0]).toMatchObject({ maxPoints: 50, questionCount: 1, sections: [{ questionCount: 1 }] });
    expect(scale(50, saved, off)).toBe(50);
  });

  it("SPT bật lại Viết đang nằm ngoài thang 3 điểm: phần và thang không tự cộng", () => {
    const saved = exam([block("r", points(0.3, { questionCount: 10 })), row("w", { requiredPointsPerQuestion: 7, omitted: true })], 3, 10);
    const on = omit(saved, saved, "w", false, "SPT");
    expect(on[0]).toMatchObject({ maxPoints: 3, questionCount: 11 });
    expect(scale(3, saved, on, "SPT")).toBe(3);
    // Sửa điểm của dòng vừa bật lại vẫn chưa tính.
    const edited = patch(on, saved, "w", { requiredPointsPerQuestion: 8 }, "SPT");
    expect([max(edited), scale(3, saved, edited, "SPT")]).toEqual([3, 3]);
  });

  it("trong một lần lưu: lược A và thêm, xóa, sửa dòng khác thì chỉ dòng khác đổi điểm, thứ tự nào cũng vậy", () => {
    const saved = exam([row("a"), row("b"), row("c")], 75);
    const added = [append(omit(saved, saved, "a"), saved, "d", 30), omit(append(saved, saved, "d", 30), saved, "a")];
    for (const draft of added) expect([max(draft), scale(75, saved, draft)]).toEqual([105, 105]);
    const removed = [drop(omit(saved, saved, "a"), saved, "b"), omit(drop(saved, saved, "b"), saved, "a")];
    for (const draft of removed) expect([max(draft), scale(75, saved, draft)]).toEqual([50, 50]);
    const edited = [patch(omit(saved, saved, "a"), saved, "b", { requiredPointsPerQuestion: 20 }), omit(patch(saved, saved, "b", { requiredPointsPerQuestion: 20 }), saved, "a")];
    for (const draft of edited) expect([max(draft), scale(75, saved, draft)]).toEqual([70, 70]);
  });

  it("dòng vừa sửa điểm hoặc vừa thêm mà lược trước khi lưu thì phần sửa của dòng đó chưa tính; bật lại thì tính", () => {
    const saved = two();
    const edited = patch(saved, saved, "a", { requiredPointsPerQuestion: 30 });
    const off = omit(edited, saved, "a");
    expect([edited, off, omit(off, saved, "a", false)].map(max)).toEqual([55, 50, 55]);
    expect([edited, off, omit(off, saved, "a", false)].map((draft) => scale(50, saved, draft))).toEqual([55, 50, 55]);
    const added = append(saved, saved, "n");
    const hidden = omit(added, saved, "n");
    expect([added, hidden, omit(hidden, saved, "n", false)].map(max)).toEqual([75, 50, 75]);
  });

  it("dòng lấy phần còn lại nhận thêm câu của dòng bị lược: phần và thang vẫn không đổi; sửa dòng khác thì đổi", () => {
    const saved = exam([block("r1", points(1, { questionCount: 10 })), block("r2", points(1, { questionCount: 10 })), block("w", points(2, { questionCount: null }))], 80, 50);
    const off = omit(saved, saved, "r1", true, "HSA");
    expect([max(off), scale(80, saved, off, "HSA")]).toEqual([80, 80]);
    const edited = patch(off, saved, "r2", { questionCount: 11 }, "HSA");
    expect([max(edited), scale(80, saved, edited, "HSA")]).toEqual([79, 79]);
    const restOff = omit(saved, saved, "w", true, "HSA");
    expect([max(restOff), scale(80, saved, restOff, "HSA")]).toEqual([80, 80]);
  });

  describe("T-6 THPTQG Văn: Viết đoạn văn đổi sang lấy phần còn lại và lược Viết bài văn trong cùng bản nháp", () => {
    const thptqg = () =>
      exam([setBlock("a", 1, 5, points(0.8)), row("p", { requiredPointsPerQuestion: 2 }), row("v", { requiredPointsPerQuestion: 4 })], 10, 7);
    const rest = (parts: ExamPart[], saved: ExamPart[]) => patch(parts, saved, "p", { questionCount: null }, "THPTQG");
    const hide = (parts: ExamPart[], saved: ExamPart[], omitted = true) => omit(parts, saved, "v", omitted, "THPTQG");
    const numbers = (saved: ExamPart[], draft: ExamPart[]) => [max(draft), scale(10, saved, draft, "THPTQG")];

    it("đặt phần còn lại rồi lược, rồi bật lại: 10/10 ở mọi bước", () => {
      const saved = thptqg();
      const first = rest(saved, saved);
      const second = hide(first, saved);
      expect([first, second, hide(second, saved, false)].map((draft) => numbers(saved, draft))).toEqual([[10, 10], [10, 10], [10, 10]]);
    });

    it("lược rồi đặt phần còn lại: 10/10 ở mọi bước", () => {
      const saved = thptqg();
      const first = hide(saved, saved);
      expect([first, rest(first, saved)].map((draft) => numbers(saved, draft))).toEqual([[10, 10], [10, 10]]);
    });

    it("lưu bản vừa lược rồi bật lại ở lần lưu sau: 10/10, khớp điểm", () => {
      const saved = thptqg();
      const draft = hide(rest(saved, saved), saved);
      const next = hide(draft, draft, false);
      expect(numbers(draft, next)).toEqual([10, 10]);
    });

    it("ES-D-11: lược Viết bài văn thì môn và phần 7 còn 6 câu, dòng phần còn lại vẫn 1 câu; bật lại về 7", () => {
      const saved = thptqg();
      const off = hide(rest(saved, saved), saved);
      const on = hide(off, saved, false);
      expect([off, on].map((draft) => counts(draft, "p"))).toEqual([[6, 6, 1], [7, 7, 1]]);
      expect(off[0]).toMatchObject({ questionCountOnPaper: 6, questionCountRequired: 6 });
    });
  });

  /** Môn, phần, dòng `id`. */
  const counts = (parts: ExamPart[], id: string) => {
    const van = parts[0]!.sections[0]!;
    return [van.questionCount, parts[0]!.questionCount, rowCount(van, van.blocks.find((item) => item.id === id)!)];
  };

  describe("ES-D-11 gạt Tạm bỏ qua khi có dòng lấy phần còn lại", () => {
    /** Chùm 5 × 0,8; b 3 × 1; p 1 × 2; v 1 × 4: môn 10 câu, phần và thang 13. */
    const base = (over: { p?: Partial<QuestionBlock>; v?: Partial<QuestionBlock> } = {}, max = 13, count = 10) =>
      exam(
        [setBlock("a", 1, 5, points(0.8)), block("b", points(1, { questionCount: 3 })), block("p", points(2, { questionCount: 1, ...over.p })), row("v", { requiredPointsPerQuestion: 4, ...over.v })],
        max,
        count,
      );
    type Step = { id: string; patch: Partial<QuestionBlock> };
    const rest: Step = { id: "p", patch: { questionCount: null } };
    const fixed: Step = { id: "p", patch: { questionCount: 1 } };
    const off: Step = { id: "v", patch: { omitted: true } };
    const on: Step = { id: "v", patch: { omitted: false } };
    const two: Step = { id: "b", patch: { questionCount: 2 } };
    const run = (saved: ExamPart[], ...steps: Step[]) => {
      let draft = saved;
      const from = max(saved)!;
      return steps.map((step) => {
        draft = patch(draft, saved, step.id, step.patch, "THPTQG");
        return [max(draft), scale(from, saved, draft, "THPTQG"), ...counts(draft, "p")];
      });
    };

    it("X: sửa b 3 thành 2, đặt phần còn lại, lược v: 12, cú gạt không đổi điểm", () => {
      expect(run(base(), two, rest, off)).toEqual([[12, 12, 9, 9, 1], [12, 12, 9, 9, 1], [12, 12, 8, 8, 1]]);
    });

    it("Y: lược v, đặt phần còn lại, sửa b 3 thành 2: 14 vì p nhận thêm một câu thật", () => {
      expect(run(base(), off, rest, two)).toEqual([[13, 13, 9, 9, 1], [13, 13, 9, 9, 1], [14, 14, 9, 9, 2]]);
    });

    it("bản lưu có dòng lấy phần còn lại, bỏ ô đó rồi lược: 13 giữ 13", () => {
      expect(run(base({ p: { questionCount: null } }), fixed, off, on)).toEqual([[13, 13, 10, 10, 1], [13, 13, 9, 9, 1], [13, 13, 10, 10, 1]]);
    });

    it("bản lưu đang lược, bật rồi đặt phần còn lại, lược lại: 9 giữ 9", () => {
      expect(run(base({ v: { omitted: true } }, 9, 9), on, rest, off)).toEqual([[9, 9, 10, 10, 1], [9, 9, 10, 10, 1], [9, 9, 9, 9, 1]]);
    });

    it("bản lưu đang lược, đặt phần còn lại rồi bật: p vẫn 1 câu, 9 giữ 9", () => {
      expect(run(base({ v: { omitted: true } }, 9, 9), rest, on)).toEqual([[9, 9, 9, 9, 1], [9, 9, 10, 10, 1]]);
    });

    it("số câu chùm và dòng tự luận nhiều câu: trừ đúng số câu của dòng bị gạt", () => {
      expect(run(base({ v: { questionCount: 2 } }, 17, 11), rest, off, on)).toEqual([[17, 17, 11, 11, 1], [17, 17, 9, 9, 1], [17, 17, 11, 11, 1]]);
    });

    it("dòng khác vượt số câu của môn: số câu không xuống dưới 0", () => {
      const saved = base({ p: { questionCount: null } });
      const over = patch(saved, saved, "v", { questionCount: 20 }, "THPTQG");
      expect(counts(omit(over, saved, "v", true, "THPTQG"), "p").slice(0, 2)).toEqual([10, 10]);
    });

    it("giới hạn đã biết: bài lưu trước ES-D-11 (lược, môn vẫn 10 câu), bật lại thì môn 11 câu và lệch điểm", () => {
      const saved = base({ p: { questionCount: null }, v: { omitted: true } }, 13, 10);
      const draft = omit(saved, saved, "v", false, "THPTQG");
      expect([...counts(draft, "p"), max(draft), scale(13, saved, draft, "THPTQG")]).toEqual([11, 11, 2, 13, 13]);
    });

    describe("R2-21 gạt chính dòng lấy phần còn lại: môn giữ số câu, bật lại dòng về đúng số câu cũ", () => {
      const hidden: Step = { id: "p", patch: { omitted: true } };
      const shown: Step = { id: "p", patch: { omitted: false } };
      const restP = () => base({ p: { questionCount: null } });
      /** Như `run`, lưu sau mỗi thao tác: bản vừa sửa và thang của nó thành bản đã lưu. */
      const runSaved = (start: ExamPart[], ...steps: Step[]) => {
        let saved = start;
        let total = max(start)!;
        return steps.map((step) => {
          const draft = patch(saved, saved, step.id, step.patch, "THPTQG");
          total = scale(total, saved, draft, "THPTQG");
          saved = draft;
          return [max(draft), total, ...counts(draft, "p")];
        });
      };
      const same = [13, 13, 10, 10, 1];

      it("BCA hai dòng 25: đặt phần còn lại, lược, bật: môn 2 câu, 50/50, đúng bài lúc đầu", () => {
        const saved = exam([row("a"), row("b")], 50);
        const first = patch(saved, saved, "a", { questionCount: null });
        const second = omit(omit(first, saved, "a"), saved, "a", false);
        expect(second[0]).toMatchObject({ questionCount: 2, questionCountOnPaper: 2, questionCountRequired: 2, maxPoints: 50 });
        expect([...counts(second, "a"), scale(50, saved, second)]).toEqual([2, 2, 1, 50]);
        expect(second[0]!.sections[0]!.blocks.map((item) => [item.id, item.questionCount, item.omitted === true])).toEqual([["a", null, false], ["b", 1, false]]);
      });

      it("trong một bản nháp", () => {
        expect(run(restP(), hidden, shown)).toEqual([same, same]);
      });

      it("lưu sau mỗi thao tác, gạt nhiều lần", () => {
        expect(runSaved(restP(), hidden, shown, hidden, shown)).toEqual([same, same, same, same]);
        expect(runSaved(base(), rest, hidden, shown)).toEqual([same, same, same]);
      });

      it("gạt thêm dòng khác ở giữa, theo hai thứ tự, có và không lưu", () => {
        const less = [13, 13, 9, 9, 1];
        for (const go of [run, runSaved]) {
          expect(go(restP(), hidden, off, shown, on)).toEqual([same, less, less, same]);
          expect(go(restP(), off, hidden, on, shown)).toEqual([less, less, same, same]);
          expect(go(restP(), hidden, off, on, shown)).toEqual([same, less, same, same]);
        }
      });

      it("đặt phần còn lại khi dòng đang lược rồi bật: 10 câu như lúc đầu", () => {
        for (const go of [run, runSaved]) {
          expect(go(base(), hidden, rest, shown)).toEqual([[13, 13, 9, 9, 1], same, same]);
        }
      });

      it("bỏ ô phần còn lại khi dòng đang lược: môn bằng tổng các dòng đang tính, bật lại đủ câu", () => {
        for (const go of [run, runSaved]) {
          expect(go(restP(), hidden, fixed, shown)).toEqual([same, [13, 13, 9, 9, 1], same]);
        }
      });

      it("bản nháp có sửa dòng khác: 14 giữ 14 khi lược và bật, kể cả lưu ở giữa (trước đây 14, 12, 13)", () => {
        const more = [14, 14, 10, 10, 2];
        expect(run(restP(), two, hidden, shown)).toEqual([more, more, more]);
        expect(runSaved(restP(), two, hidden, shown)).toEqual([more, more, more]);
        // Sửa và lược trong cùng bản nháp, lưu, rồi bật ở bản nháp sau: các dòng cộng đúng 14.
        const saved = restP();
        const draft = patch(patch(saved, saved, "b", { questionCount: 2 }, "THPTQG"), saved, "p", { omitted: true }, "THPTQG");
        const next = patch(draft, draft, "p", { omitted: false }, "THPTQG");
        expect([max(draft), scale(13, saved, draft, "THPTQG"), max(next), scale(14, draft, next, "THPTQG"), ...counts(next, "p")]).toEqual([14, 14, 14, 14, 10, 10, 2]);
      });

      it("sửa dòng khác khi dòng lấy phần còn lại đang lược: dòng đó giữ số câu, chỉ phần sửa đổi điểm", () => {
        expect(run(restP(), hidden, two, shown)).toEqual([same, [12, 12, 9, 9, 1], [12, 12, 9, 9, 1]]);
      });

      it("thêm, xóa dòng khác khi dòng lấy phần còn lại đang lược rồi bật: chỉ dòng thêm, xóa đổi điểm", () => {
        const saved = restP();
        const off1 = patch(saved, saved, "p", { omitted: true }, "THPTQG");
        const added = sync("THPTQG", off1, saved, (value) => addLiteratureRow(value, block("n", points(0.5, { questionCount: 2 }))));
        const dropped = sync("THPTQG", added, saved, (value) => removeLiteratureRow(value, "b"));
        const back = patch(dropped, saved, "p", { omitted: false }, "THPTQG");
        expect([added, dropped, back].map((draft) => [max(draft), scale(13, saved, draft, "THPTQG"), ...counts(draft, "p")])).toEqual([[14, 14, 12, 12, 1], [11, 11, 9, 9, 1], [11, 11, 9, 9, 1]]);
      });

      it("sửa điểm của dòng lấy phần còn lại đang lược: phần sửa đổi điểm, gạt thì không", () => {
        const more: Step = { id: "p", patch: { requiredPointsPerQuestion: 5 } };
        expect(run(restP(), hidden, more, shown)).toEqual([same, [16, 16, 10, 10, 1], [16, 16, 10, 10, 1]]);
        expect(run(restP(), more, hidden, shown)).toEqual([[16, 16, 10, 10, 1], [16, 16, 10, 10, 1], [16, 16, 10, 10, 1]]);
      });

      it.each([
        ["PERCENT", 71, 29],
        ["COUNT", 5, 2],
      ] as const)("R2-22: chỉ tiêu dạng trả lời (%s) giữ nguyên khi lược và bật, trong một bản nháp và qua lưu", (unit, set, essay) => {
        const items = [{ answerType: "QUESTION_SET" as const, value: set }, { answerType: "ESSAY" as const, value: essay }];
        const rows = [
          block("a", points(0.8, { questionType: "QUESTION_SET", questionCount: 5, setCount: 1, setSize: 5, childAnswerType: "ESSAY" })),
          block("p", points(2, { questionType: "ESSAY", questionCount: null })),
          block("b", points(4, { questionType: "ESSAY", questionCount: 1 })),
        ];
        const start = exam(rows, 10, 7).map((item) => ({ ...item, sections: item.sections.map((value) => ({ ...value, answerQuotas: { unit, items } })) }));
        for (const keep of [false, true]) {
          let draft: ExamPart[] = start;
          for (const omitted of [true, false, true, false]) {
            draft = patch(draft, keep ? draft : start, "p", { omitted }, "THPTQG");
            expect(draft[0]!.sections[0]!.answerQuotas!.items).toEqual(items);
          }
        }
      });

      it("điểm của phần đã gõ tay được giữ", () => {
        const saved = restP();
        const typed = saved.map((item) => ({ ...item, maxPoints: 20 }));
        const draft = patch(patch(typed, saved, "p", { omitted: true }, "THPTQG"), saved, "p", { omitted: false }, "THPTQG");
        expect([max(draft), scale(13, saved, draft, "THPTQG"), ...counts(draft, "p")]).toEqual([20, 13, 10, 10, 1]);
      });

      it("bài develop đã lưu khi lược dòng lấy phần còn lại (môn giữ 10 câu): bật lại đủ câu, khớp 13", () => {
        const saved = base({ p: { questionCount: null, omitted: true } });
        expect(run(saved, shown)).toEqual([same]);
      });

      it("dòng khác đang vượt số câu của môn: lược và bật dòng lấy phần còn lại không đổi gì", () => {
        const over: Step = { id: "b", patch: { questionCount: 20 } };
        expect(run(restP(), over, hidden, shown).map((item) => item.slice(0, 4))).toEqual([[13, 13, 10, 10], [13, 13, 10, 10], [13, 13, 10, 10]]);
      });

      it("dòng lược để trống số câu mà môn không giữ chỗ cho nó: số câu và điểm vẫn theo các dòng đang tính", () => {
        const saved = exam([block("a", points(1, { questionCount: 5 })), row("p", { questionCount: null, omitted: true })], 5, 5);
        const draft = patch(saved, saved, "a", { questionCount: 6 }, "HSA");
        expect(draft[0]).toMatchObject({ questionCount: 6, maxPoints: 6 });
        expect(scale(5, saved, draft, "HSA")).toBe(6);
      });
    });
  });

  it("ES-D-8 sau khi lưu bản lược (phần 50, dòng tính điểm 25): thêm, xóa, sửa dòng khác không tự đổi tới khi sửa khớp", () => {
    const saved = omit(two(), two(), "a");
    expect(max(saved)).toBe(50);
    const added = append(saved, saved, "c", 30);
    expect([max(added), scale(50, saved, added)]).toEqual([50, 50]);
    const edited = patch(saved, saved, "b", { requiredPointsPerQuestion: 20 });
    expect([max(edited), scale(50, saved, edited)]).toEqual([50, 50]);
    const three = exam([row("a"), row("b"), row("c")], 75);
    const savedThree = omit(three, three, "a");
    const removed = drop(savedThree, savedThree, "b");
    expect([max(removed), scale(75, savedThree, removed)]).toEqual([75, 75]);
    // Sửa tay phần và thang thành 55 (25 + 30), lưu, rồi thêm 10 điểm: lại tự đổi.
    const fixed = added.map((item) => ({ ...item, maxPoints: 55 }));
    const again = append(fixed, fixed, "d", 10);
    expect([max(again), scale(55, fixed, again)]).toEqual([65, 65]);
    // Bật lại dòng đã lược cũng là khớp lại (50 = 25 + 25).
    const on = omit(saved, saved, "a", false);
    const next = append(on, on, "d", 10);
    expect([max(on), max(next), scale(50, on, next)]).toEqual([50, 60, 60]);
  });

  it("hai số trùng hợp bằng nhau thì cũng là khớp: lược A 25, lưu, thêm C 25, lưu (50 = 25 + 25), thêm D 10 thành 60", () => {
    const saved = omit(two(), two(), "a");
    const added = append(saved, saved, "c", 25);
    expect(max(added)).toBe(50);
    const next = append(added, added, "d", 10);
    expect([max(next), scale(50, added, next)]).toEqual([60, 60]);
  });

  it("ES-D-9 còn đúng: bật lại dòng đang lược rồi xóa dòng tính điểm duy nhất, phần và thang không về 0", () => {
    const saved = exam([row("a"), row("w", { omitted: true })], 25, 1);
    const draft = drop(omit(saved, saved, "w", false), saved, "a");
    expect(draft[0]!.sections[0]!.blocks).toHaveLength(1);
    expect([max(draft), scale(25, saved, draft)]).toEqual([25, 25]);
  });

  it("R2-15: ba câu 0,333333 bị lược thì thang giữ 1, không về 0", () => {
    const saved = exam([row("a", { questionCount: 3, requiredPointsPerQuestion: 0.333333 })], 1, 3);
    const off = omit(saved, saved, "a");
    expect([max(off), scale(1, saved, off)]).toEqual([1, 1]);
  });
});
