import { describe, expect, it } from "vitest";
import { setPartPoints } from "../components/exam-structure-draft";
import { updateRowCell } from "../create-exam-overview";
import { applyOverviewToParts, overviewRowsFromParts } from "../create-exam-overview-structure";
import { validateStructure } from "../matrix";
import { setSubjectChoiceChoose, setSubjectChoicePickCount, withSectionTarget } from "../structure-rules";
import type { ExamPart, ExamPartOption, ExamSection, QuestionBlock } from "../types";

/** applyOverviewToParts: chỉ đổi số câu, thời lượng, điểm của phần và số câu của môn; không đụng nhóm lấy câu (UNI-2751). */

const block = (id: string, count: number): QuestionBlock => ({
  id,
  name: id,
  questionType: "SINGLE_CHOICE",
  questionCount: count,
  setCount: null,
  setSize: null,
  requiredPointsPerQuestion: 1,
  knowledgeScope: null,
  tagCodes: [],
  matrix: null,
  childAnswerType: null,
  templateGroupCode: null,
  answerTypeLocked: false,
});

const section = (id: string, subjectCode: string, count: number): ExamSection => ({
  id,
  subjectCode,
  questionCount: count,
  knowledgeScope: null,
  answerQuotas: null,
  matrix: null,
  choiceGroup: null,
  blocks: [block(`${id}-blk`, count)],
});

const part = (id: string, count: number, sections: ExamSection[], extra: Partial<ExamPart> = {}): ExamPart => ({
  id,
  order: 1,
  name: id,
  durationMinutes: 60,
  questionCount: count,
  questionCountOnPaper: count,
  questionCountRequired: count,
  participation: { mode: "ALL", choose: null },
  mode: "FIXED",
  sections,
  options: [],
  ...extra,
});

const branch: ExamPartOption = { id: "opt", kind: "BRANCH", code: "ICT", name: null, sections: [], chooseSubjects: null, countsByPick: null };

/** Dựng dòng từ cấu trúc, gõ các ô `edits` (khóa dòng → ô → chữ), rồi áp vào cấu trúc. */
function apply(
  parts: ExamPart[],
  edits: Record<string, Partial<Record<"questionCount" | "durationMinutes" | "maxPoints", string>>>,
): ExamPart[] {
  let rows = overviewRowsFromParts(parts);
  for (const [key, fields] of Object.entries(edits)) {
    for (const [field, text] of Object.entries(fields)) {
      rows = updateRowCell(rows, key, field as "questionCount" | "durationMinutes" | "maxPoints", text);
    }
  }
  return applyOverviewToParts(parts, rows);
}

describe("applyOverviewToParts", () => {
  it("phần cố định hai môn: sửa một môn cập nhật môn đó và tổng số câu phần; môn kia và nhóm lấy câu giữ nguyên", () => {
    const parts = [part("p1", 50, [section("s1", "MATH", 20), section("s2", "PHYSICS", 30)])];
    const [next] = apply(parts, { "p:0/s:1": { questionCount: "25" } });
    expect(next!.questionCount).toBe(45);
    expect(next!.questionCountRequired).toBe(45);
    expect(next!.sections.map((item) => item.questionCount)).toEqual([20, 25]);
    expect(next!.sections[0]).toBe(parts[0]!.sections[0]);
    expect(next!.sections[1]!.blocks).toEqual(parts[0]!.sections[1]!.blocks);
    expect(next!.questionCountOnPaper).toBe(50);

    // Tăng số câu môn con vượt onPaper cũ: phần kéo cả questionCount, questionCountOnPaper và questionCountRequired.
    const [grown] = apply(parts, { "p:0/s:1": { questionCount: "40" } });
    expect(grown!.questionCount).toBe(60);
    expect(grown!.questionCountOnPaper).toBe(60);
    expect(grown!.questionCountRequired).toBe(60);
  });

  it("phần cố định một môn: số câu phần kéo theo số câu môn, nhóm lấy câu không đổi", () => {
    const parts = [part("p1", 45, [section("s1", "MATH", 45)])];
    const [next] = apply(parts, { "p:0": { questionCount: "40" } });
    expect(next!.questionCount).toBe(40);
    expect(next!.sections[0]!.questionCount).toBe(40);
    expect(next!.sections[0]!.blocks[0]!.questionCount).toBe(45);
  });

  it("phần tự chọn (có phương án): đổi số câu phần lan xuống phương án, môn chung không đổi", () => {
    const branchWithSection: ExamPartOption = { ...branch, sections: [section("s-br", "ICT", 2)] };
    const parts = [part("p1", 30, [section("s1", "ICT_COMMON", 28)], { mode: "CHOICE", options: [branchWithSection], participation: { mode: "CHOICE", choose: 1 } })];
    const [next] = apply(parts, { "p:0": { questionCount: "32" } });
    expect(next!.questionCount).toBe(32);
    expect(next!.sections).toEqual(parts[0]!.sections);
    expect(next!.options[0]!.sections[0]!.questionCount).toBe(4);
    expect(next!.questionCountOnPaper).toBe(32);
    expect(next!.questionCountRequired).toBe(32);
    expect(validateStructure([next!], { grades: [], difficulties: [] }).filter((issue) => issue.code === "PART_PAPER_COUNT")).toEqual([]);
  });

  it("phần tự chọn HSA (SUBJECT_CHOICE + SUBJECT): đổi số câu phần lan xuống countsByPick và từng môn phương án", () => {
    const science: ExamPartOption = {
      id: "opt-sci",
      kind: "SUBJECT_CHOICE",
      code: "SCIENCE",
      name: "Khoa học",
      chooseSubjects: 3,
      countsByPick: [17, 17, 16],
      sections: [
        section("s-ly", "LY", 17),
        section("s-hoa", "HOA", 17),
        section("s-sinh", "SINH", 17),
        section("s-su", "SU", 17),
        section("s-dia", "DIA", 17),
      ],
    };
    const english: ExamPartOption = {
      id: "opt-anh",
      kind: "SUBJECT",
      code: "ANH",
      name: "Tiếng Anh",
      chooseSubjects: null,
      countsByPick: null,
      sections: [section("s-anh", "ANH", 50)],
    };
    const parts = [
      part("p3", 50, [], { mode: "CHOICE", options: [science, english], participation: { mode: "CHOICE", choose: 1 } }),
    ];
    const [next] = apply(parts, { "p:0": { questionCount: "45" } });
    expect(next!.questionCount).toBe(45);
    expect(next!.questionCountOnPaper).toBe(45);
    expect(next!.questionCountRequired).toBe(45);
    expect(next!.options[0]!.countsByPick).toEqual([15, 15, 15]);
    expect(next!.options[0]!.sections.map((s) => s.questionCount)).toEqual([15, 15, 15, 15, 15]);
    expect(next!.options[1]!.sections[0]!.questionCount).toBe(45);

    // Sửa đồng thời số câu phần và số câu một phương án: khớp ExamOverview.java — không lan số câu phần sang phương án khác, giữ số câu người dùng nhập và onPaper = max(onPaper, count).
    const rowsWithAnh = (partCount: string, anhCount: string) => [
      ...updateRowCell(overviewRowsFromParts(parts), "p:0", "questionCount", partCount),
      {
        key: "p:0/s:anh",
        parentKey: "p:0",
        kind: "section" as const,
        label: "ANH",
        subjectCode: "ANH",
        partId: "p3",
        sectionId: "s-anh",
        questionCount: anhCount,
        durationMinutes: "",
        maxPoints: "",
        base: { questionCount: 50, durationMinutes: null, maxPoints: null },
        choice: false,
        group: false,
      },
    ];
    const [grownMismatch] = applyOverviewToParts(parts, rowsWithAnh("60", "45"));
    expect(grownMismatch!.questionCount).toBe(60);
    expect(grownMismatch!.questionCountOnPaper).toBe(60);
    expect(grownMismatch!.questionCountRequired).toBe(60);
    expect(grownMismatch!.options[0]!.countsByPick).toEqual([17, 17, 16]);
    expect(grownMismatch!.options[1]!.sections[0]!.questionCount).toBe(45);

    const [shrunkMismatch] = applyOverviewToParts(parts, rowsWithAnh("40", "45"));
    expect(shrunkMismatch!.questionCount).toBe(40);
    expect(shrunkMismatch!.questionCountOnPaper).toBe(50);
    expect(shrunkMismatch!.questionCountRequired).toBe(40);
    expect(shrunkMismatch!.options[0]!.countsByPick).toEqual([17, 17, 16]);
    expect(shrunkMismatch!.options[1]!.sections[0]!.questionCount).toBe(45);
  });

  it("withSectionTarget, setSubjectChoiceChoose và setSubjectChoicePickCount đồng bộ tổng phần tự chọn", () => {
    const science: ExamPartOption = {
      id: "opt-sci",
      kind: "SUBJECT_CHOICE",
      code: "SCIENCE",
      name: "Khoa học",
      chooseSubjects: 3,
      countsByPick: [17, 17, 16],
      sections: [
        section("s-ly", "LY", 17),
        section("s-hoa", "HOA", 17),
        section("s-sinh", "SINH", 17),
        section("s-su", "SU", 17),
        section("s-dia", "DIA", 17),
      ],
    };
    const sciPart = part("p-sci", 50, [], { mode: "CHOICE", options: [science], participation: { mode: "CHOICE", choose: 1 } });

    const choose2 = setSubjectChoiceChoose(sciPart, "opt-sci", 2);
    expect(choose2.options[0]!.chooseSubjects).toBe(2);
    expect(choose2.options[0]!.countsByPick).toEqual([25, 25]);
    expect(choose2.options[0]!.sections.every((s) => s.questionCount === 25)).toBe(true);
    expect(choose2.questionCount).toBe(50);

    const editedPick = setSubjectChoicePickCount(choose2, "opt-sci", 1, 24);
    expect(editedPick.options[0]!.countsByPick).toEqual([25, 24]);
    expect(editedPick.questionCount).toBe(49);
    expect(editedPick.questionCountRequired).toBe(49);

    // SUBJECT_CHOICE sửa qua countsByPick; withSectionTarget không ghi đè đều mọi môn từ 1 môn.
    const unchangedSubjectChoice = withSectionTarget(sciPart, "s-ly", 20);
    expect(unchangedSubjectChoice.options[0]!.countsByPick).toEqual([17, 17, 16]);
    expect(unchangedSubjectChoice.questionCount).toBe(50);

    // Phần nhánh (BRANCH): sửa cả hai nhánh cùng tăng từ 2 -> 3 thì tổng phần tăng từ 4 -> 5 và onPaper = 2 + 3 + 3 = 8.
    const branchPart = part("p-br", 4, [section("s-common", "INFORMATICS", 2)], {
      mode: "CHOICE",
      questionCountOnPaper: 6,
      participation: { mode: "CHOICE", choose: 1 },
      options: [
        { ...branch, id: "opt-cs", code: "CS", sections: [section("s-cs", "INFORMATICS", 2)] },
        { ...branch, id: "opt-ict", code: "ICT", sections: [section("s-ict", "INFORMATICS", 2)] },
      ],
    });
    const afterCs = withSectionTarget(branchPart, "s-cs", 3);
    expect(afterCs.questionCount).toBe(4);
    expect(afterCs.questionCountOnPaper).toBe(7);
    const afterBoth = withSectionTarget(afterCs, "s-ict", 3);
    expect(afterBoth.questionCount).toBe(5);
    expect(afterBoth.questionCountRequired).toBe(5);
    expect(afterBoth.questionCountOnPaper).toBe(8);
  });

  it("thời lượng và điểm của phần đổi, số câu và các phần khác giữ nguyên", () => {
    const parts = [part("p1", 45, [section("s1", "MATH", 45)]), part("p2", 50, [section("s2", "LITERATURE", 50)])];
    const [first, second] = apply(parts, { "p:0": { durationMinutes: "90", maxPoints: "7.5" } });
    expect(first).toMatchObject({ questionCount: 45, durationMinutes: 90, maxPoints: 7.5 });
    expect(first!.sections[0]!.questionCount).toBe(45);
    expect(second).toBe(parts[1]);
  });

  it("không ô nào đổi: trả lại đúng từng phần cũ", () => {
    const parts = [part("p1", 45, [section("s1", "MATH", 45)])];
    const next = apply(parts, {});
    expect(next[0]).toBe(parts[0]);
  });

  it("AC-12 (R-08.2): đồng bộ questionCountOnPaper khớp ExamOverview.onPaper khi questionCount tăng ở phần FIXED không mã", () => {
    // Bài ôn (từ 0 lên 30) hoặc bài chuẩn tăng từ 45 lên 60: questionCountOnPaper tăng theo questionCount mới.
    const reviewParts = [part("p-rev", 0, [section("s-rev", "MATH", 0)], { questionCountOnPaper: 0 })];
    const [nextReview] = apply(reviewParts, { "p:0": { questionCount: "30" } });
    expect(nextReview!.questionCount).toBe(30);
    expect(nextReview!.questionCountOnPaper).toBe(30);
    expect(nextReview!.questionCountRequired).toBe(30);

    const grownParts = [part("p-std", 45, [section("s-std", "MATH", 45)], { questionCountOnPaper: 45 })];
    const [nextGrown] = apply(grownParts, { "p:0": { questionCount: "60" } });
    expect(nextGrown!.questionCount).toBe(60);
    expect(nextGrown!.questionCountOnPaper).toBe(60);
    expect(nextGrown!.questionCountRequired).toBe(60);

    // Giảm số câu (45 -> 40 khi onPaper = 50): giữ nguyên onPaper 50, kéo questionCountRequired về 40.
    const shrunkParts = [part("p-shrunk", 45, [section("s-shrunk", "MATH", 45)], { questionCountOnPaper: 50 })];
    const [nextShrunk] = apply(shrunkParts, { "p:0": { questionCount: "40" } });
    expect(nextShrunk!.questionCountOnPaper).toBe(50);
    expect(nextShrunk!.questionCountRequired).toBe(40);

    // Phần có codeSource (QDA/BCA): không tự kéo questionCountOnPaper và không chia số xuống phương án.
    const codedParts = [
      part("p-coded", 50, [section("s-coded", "PHYSICS", 17)], {
        codeSource: { source: "GLOBAL_LIST", branch: null },
        questionCountOnPaper: 17,
      }),
    ];
    const [nextCoded] = apply(codedParts, { "p:0": { questionCount: "60" } });
    expect(nextCoded!.questionCountOnPaper).toBe(17);

    // Phần CHOICE không mã: gọi syncChoicePartCounts để questionCountOnPaper >= questionCountRequired (không báo PART_PAPER_COUNT).
    const choiceParts = [
      part("p-choice", 30, [section("s-choice", "ICT_COMMON", 28)], {
        mode: "CHOICE",
        options: [{ ...branch, sections: [section("s-br", "ICT", 2)] }],
        participation: { mode: "CHOICE", choose: 1 },
        questionCountOnPaper: 30,
      }),
    ];
    const [nextChoice] = apply(choiceParts, { "p:0": { questionCount: "35" } });
    expect(nextChoice!.questionCountOnPaper).toBe(35);
    expect(nextChoice!.questionCountRequired).toBe(35);
    expect(nextChoice!.options[0]!.sections[0]!.questionCount).toBe(7);
    expect(validateStructure([nextChoice!], { grades: [], difficulties: [] }).filter((issue) => issue.code === "PART_PAPER_COUNT")).toEqual([]);
  });

  it("VSAT Tiếng Anh có displaySegments: đổi số câu hoặc thang điểm thì bỏ displaySegments cũ, đổi thời lượng thì giữ", () => {
    const segments = [
      { code: "I", name: "Phần I", fromPosition: 1, toPosition: 10, commandCount: 10, maxPoints: 60 },
      { code: "II", name: "Phần II", fromPosition: 11, toPosition: 25, commandCount: 15, maxPoints: 90 },
    ];
    const vsatEng = [part("p-eng", 25, [section("s-eng", "ENGLISH", 25)], { maxPoints: 150, displaySegments: segments })];

    const [durationOnly] = apply(vsatEng, { "p:0": { durationMinutes: "45" } });
    expect(durationOnly!.displaySegments).toEqual(segments);

    const [countEdited] = apply(vsatEng, { "p:0": { questionCount: "20" } });
    expect(countEdited!.questionCount).toBe(20);
    expect(countEdited!.displaySegments).toBeUndefined();

    const [pointsEdited] = apply(vsatEng, { "p:0": { maxPoints: "100" } });
    expect(pointsEdited!.maxPoints).toBe(100);
    expect(pointsEdited!.displaySegments).toBeUndefined();

    // Bước 2: sửa mục tiêu số câu của môn hoặc điểm tối đa của phần cũng bỏ displaySegments cũ không còn khớp.
    const step2Count = withSectionTarget(vsatEng[0]!, "s-eng", 20);
    expect(step2Count.questionCount).toBe(20);
    expect(step2Count.displaySegments).toBeUndefined();

    const [step2Points] = setPartPoints(vsatEng, "p-eng", 100);
    expect(step2Points!.maxPoints).toBe(100);
    expect(step2Points!.displaySegments).toBeUndefined();
  });
});

