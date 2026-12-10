import { describe, expect, it } from "vitest";
import { toUpdateRequest } from "../api";
import { parseDecimal } from "../decimal-input";
import {
  applyPartTotalRule,
  draftOf,
  emptyRule,
  evaluateLiveCells,
  evaluateLiveUnits,
  groupUnitsByPart,
  hasInvalidRuleShape,
  isDraftDirty,
  markCellReviewed,
  maxPerQuestion,
  missingValues,
  modesForQuestionType,
  parseChoiceSelection,
  proportionalTables,
  removeOverrideForCell,
  ruleForMode,
  splitExact,
  upsertOverride,
} from "../model";
import type { ExamScoring, ScoringCell, ScoringRule, ScoringUnit } from "../types";

function rule(patch: Partial<ScoringRule>): ScoringRule {
  return { ...emptyRule(), ...patch };
}

const FIXED_025 = rule({ mode: "FIXED_POINTS", points: 0.25, wrongPoints: 0, blankPoints: 0 });
const FIXED_050 = rule({ mode: "FIXED_POINTS", points: 0.5, wrongPoints: 0, blankPoints: 0 });
const TF_BGD = rule({ mode: "COUNT_TABLE", levels: [0, 0.1, 0.25, 0.5, 1], blankPoints: 0 });

function makeCell(patch: Partial<ScoringCell>): ScoringCell {
  return {
    cellKey: "p1|SINGLE_CHOICE",
    unitId: "TOAN",
    partId: "p1",
    partName: "Phần I",
    partOrder: 0,
    subjectCode: "TOAN",
    optionId: null,
    optionCode: null,
    optionName: null,
    blockIds: ["b1"],
    questionType: "SINGLE_CHOICE",
    requiredCount: 12,
    onPaperCount: 12,
    unitsPerQuestion: 1,
    omitted: false,
    fromCluster: false,
    effectiveRule: FIXED_025,
    defaultRule: FIXED_025,
    ruleTemplateCode: null,
    ruleTemplateName: null,
    level: "KIND_DEFAULT",
    inputMode: "PER_QUESTION",
    partTotal: null,
    maxPerQuestion: 0.25,
    cellMax: 3,
    overridden: false,
    needsReview: false,
    fingerprint: null,
    previous: null,
    issues: [],
    ...patch,
  };
}

function makeUnit(patch: Partial<ScoringUnit>): ScoringUnit {
  return {
    unitId: "TOAN",
    unitKind: "SUBJECT",
    name: "Toán học",
    subjectCodes: ["TOAN"],
    questionCount: 22,
    actualTotal: 10,
    targetScale: 10,
    scaleMatch: true,
    hasOverride: true,
    needsReview: false,
    missingRuleCount: 0,
    ...patch,
  };
}

function thptqgMathScoring(): ExamScoring {
  return {
    examId: "e-thptqg-toan",
    revision: 3,
    setupMode: "BY_SUBJECT",
    source: {
      kindCode: "THPTQG",
      kindName: "THPT Quốc gia",
      templateCode: "THPTQG_MATH_2025",
      templateLabel: "THPTQG Toán 2025",
      scope: "SUBJECT",
      partCode: null,
      subjectCode: "TOAN",
      structureYear: 2025,
      migrated: false,
    },
    kindDefaults: [
      {
        questionType: "SINGLE_CHOICE",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
      {
        questionType: "TRUE_FALSE",
        rule: TF_BGD,
        ruleTemplateCode: "TF_STAIRCASE_BGD_2025",
        ruleTemplateName: "Đúng/Sai bậc thang BGD 2025",
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
      {
        questionType: "SHORT_ANSWER",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        usedByUnitCount: 1,
        overriddenUnitCount: 1,
        revision: 1,
      },
    ],
    templates: [
      {
        code: "TF_STAIRCASE_BGD_2025",
        name: "Đúng/Sai bậc thang BGD 2025",
        nameEn: "MOET 2025 True/False staircase",
        questionType: "TRUE_FALSE",
        rule: TF_BGD,
        usedByKinds: ["THPTQG", "SPT"],
        revision: 1,
      },
    ],
    units: [makeUnit({})],
    cells: [
      makeCell({ cellKey: "p1|SINGLE_CHOICE", partId: "p1", partName: "Phần I", questionType: "SINGLE_CHOICE", requiredCount: 12 }),
      makeCell({
        cellKey: "p2|TRUE_FALSE",
        partId: "p2",
        partName: "Phần II",
        partOrder: 1,
        questionType: "TRUE_FALSE",
        requiredCount: 4,
        unitsPerQuestion: 4,
        effectiveRule: TF_BGD,
        defaultRule: TF_BGD,
        ruleTemplateCode: "TF_STAIRCASE_BGD_2025",
        maxPerQuestion: 1,
        cellMax: 4,
      }),
      makeCell({
        cellKey: "p3|SHORT_ANSWER",
        partId: "p3",
        partName: "Phần III",
        partOrder: 2,
        questionType: "SHORT_ANSWER",
        requiredCount: 6,
        effectiveRule: FIXED_050,
        defaultRule: FIXED_025,
        level: "PART_OVERRIDE",
        maxPerQuestion: 0.5,
        cellMax: 3,
        overridden: true,
      }),
    ],
    overrides: [
      {
        scope: "PART",
        partId: "p3",
        subjectCode: "TOAN",
        questionType: "SHORT_ANSWER",
        rule: FIXED_050,
        ruleTemplateCode: null,
        inputMode: "PER_QUESTION",
        partTotal: null,
      },
    ],
    settings: { bands: [] },
    checks: {
      scaleMatched: true,
      questionCountMatched: true,
      allTypesHaveRules: true,
      needsReviewCount: 0,
      canCompleteStep3: true,
      mismatchedUnitIds: [],
    },
    examTotal: 10,
    examTargetScale: 10,
    examComplete: true,
    examRule: null,
    hasOverrides: true,
    blocking: false,
    issues: [],
  };
}

describe("quy tắc nhiều đáp án đúng — chia đều, phân tích lựa chọn và kiểm tra điểm trừ (UNI-1744 v2)", () => {
  const baseTables = {
    2: [0.125, 0.25],
    3: [0.0833, 0.1667, 0.25],
    4: [0.0625, 0.125, 0.1875, 0.25],
  };

  it("phân tích chuỗi lựa chọn mẫu cho chấm thử cả bài", () => {
    expect(parseChoiceSelection("A, C", 2)).toEqual({
      selected: ["A", "C"],
      correctSelected: 1,
      wrongSelected: 1,
      blank: false,
    });
    expect(parseChoiceSelection("A, B, C", 2)).toEqual({
      selected: ["A", "B", "C"],
      correctSelected: 2,
      wrongSelected: 1,
      blank: false,
    });
    expect(parseChoiceSelection("   ", 2)).toEqual({
      selected: [],
      correctSelected: 0,
      wrongSelected: 0,
      blank: true,
    });
  });

  it("nút chia đều theo tỷ lệ sinh đúng bảng cho câu 2, 3, 4 đáp án đúng", () => {
    expect(proportionalTables(0.25)).toEqual({
      2: [0.125, 0.25],
      3: [0.0833, 0.1667, 0.25],
      4: [0.0625, 0.125, 0.1875, 0.25],
    });
  });

  it("chặn mức trừ X <= 0 hoặc X > điểm tối đa một câu trong hasInvalidRuleShape", () => {
    const deductRule = (wrongPenalty: number | null) =>
      rule({
        mode: "MULTI_ANSWER",
        points: 0.25,
        blankPoints: 0,
        multiAnswer: {
          tables: baseTables,
          wrongPolicy: "DEDUCT_PER_WRONG",
          wrongPenalty,
        },
      });
    expect(hasInvalidRuleShape(deductRule(0), 1)).toBe(true);
    expect(hasInvalidRuleShape(deductRule(0.3), 1)).toBe(true);
    expect(hasInvalidRuleShape(deductRule(0.125), 1)).toBe(false);
    expect(hasInvalidRuleShape(deductRule(0.25), 1)).toBe(false);
  });
});

describe("ví dụ THPTQG Toán (mục 6) & kế thừa / ghi đè trực tiếp", () => {
  it("3 + 4 + 3 = 10 khi ghi đè Phần III 0,5; bỏ ghi đè lập tức lệch 8,5 / 10", () => {
    const scoring = thptqgMathScoring();
    const initial = draftOf(scoring);
    expect(isDraftDirty(initial, draftOf(scoring))).toBe(false);

    const liveCells1 = evaluateLiveCells(scoring, initial);
    const liveUnits1 = evaluateLiveUnits(scoring, liveCells1);
    expect(liveUnits1[0]).toMatchObject({ actualTotal: 10, targetScale: 10, scaleMatch: true, hasOverride: true });

    // Bỏ ghi đè Phần III → kế thừa mặc định 0,25 → 12*0,25 + 4*1 + 6*0,25 = 8,5 / 10
    const reverted = removeOverrideForCell(initial, scoring.cells[2]!);
    expect(isDraftDirty(reverted, initial)).toBe(true);
    const liveCells2 = evaluateLiveCells(scoring, reverted);
    const liveUnits2 = evaluateLiveUnits(scoring, liveCells2);
    expect(liveCells2[2]).toMatchObject({ overridden: false, maxPerQuestion: 0.25, cellMax: 1.5 });
    expect(liveUnits2[0]).toMatchObject({ actualTotal: 8.5, targetScale: 10, scaleMatch: false, hasOverride: false });
  });

  it("chế độ Tổng điểm phần (PART_TOTAL) tự chia đều: GDCD 26 câu = 5,2 đ → 0,2 đ/câu", () => {
    const scoring = thptqgMathScoring();
    scoring.cells = [
      makeCell({ cellKey: "p1|SINGLE_CHOICE", partId: "p1", requiredCount: 26, effectiveRule: FIXED_025, defaultRule: FIXED_025 }),
    ];
    scoring.units = [makeUnit({ questionCount: 26, targetScale: 5.2 })];
    scoring.overrides = [];
    const next = upsertOverride(draftOf(scoring), {
      scope: "PART",
      partId: "p1",
      subjectCode: "TOAN",
      questionType: "SINGLE_CHOICE",
      rule: { ...FIXED_025, points: null },
      ruleTemplateCode: null,
      inputMode: "PART_TOTAL",
      partTotal: 5.2,
    });
    const cells = evaluateLiveCells(scoring, next);
    const units = evaluateLiveUnits(scoring, cells);
    expect(cells[0]).toMatchObject({ maxPerQuestion: 0.2, cellMax: 5.2, inputMode: "PART_TOTAL", overridden: true });
    expect(units[0]).toMatchObject({ actualTotal: 5.2, scaleMatch: true });
    expect(splitExact(5.2, 26)).toBe(true);
    expect(splitExact(1, 3)).toBe(false);
  });

  it("H-SCA Tiếng Anh (Lead #7): Nghe (35) và Đọc (40) tách 2 phần riêng, không gộp thang 10", () => {
    const fixed1 = rule({ mode: "FIXED_POINTS", points: 1, wrongPoints: 0, blankPoints: 0 });
    const scoring = thptqgMathScoring();
    scoring.setupMode = "BY_PART";
    scoring.source = {
      kindCode: "HSCA",
      kindName: "H-SCA",
      templateCode: "HSCA_SUBJECT_ANH",
      templateLabel: "H-SCA Tiếng Anh",
      scope: "SUBJECT",
      partCode: null,
      subjectCode: "ANH",
      structureYear: null,
      migrated: false,
    };
    scoring.kindDefaults = [
      {
        questionType: "SINGLE_CHOICE",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        usedByUnitCount: 2,
        overriddenUnitCount: 2,
        revision: 1,
      },
    ];
    scoring.cells = [
      makeCell({
        cellKey: "p-nghe|ANH|SINGLE_CHOICE",
        unitId: "p-nghe",
        partId: "p-nghe",
        partName: "Nghe",
        subjectCode: "ANH",
        requiredCount: 35,
        onPaperCount: 35,
        effectiveRule: fixed1,
        defaultRule: FIXED_025,
        level: "PART_OVERRIDE",
        maxPerQuestion: 1,
        cellMax: 35,
        overridden: true,
      }),
      makeCell({
        cellKey: "p-doc|ANH|SINGLE_CHOICE",
        unitId: "p-doc",
        partId: "p-doc",
        partName: "Đọc",
        partOrder: 1,
        subjectCode: "ANH",
        requiredCount: 40,
        onPaperCount: 40,
        effectiveRule: fixed1,
        defaultRule: FIXED_025,
        level: "PART_OVERRIDE",
        maxPerQuestion: 1,
        cellMax: 40,
        overridden: true,
      }),
    ];
    scoring.units = [
      makeUnit({ unitId: "p-nghe", unitKind: "PART", name: "Nghe", subjectCodes: ["ANH"], questionCount: 35, actualTotal: 35, targetScale: 35 }),
      makeUnit({ unitId: "p-doc", unitKind: "PART", name: "Đọc", subjectCodes: ["ANH"], questionCount: 40, actualTotal: 40, targetScale: 40 }),
    ];
    scoring.overrides = [
      { scope: "PART", partId: "p-nghe", subjectCode: "ANH", questionType: "SINGLE_CHOICE", rule: fixed1, ruleTemplateCode: null, inputMode: "PER_QUESTION", partTotal: null },
      { scope: "PART", partId: "p-doc", subjectCode: "ANH", questionType: "SINGLE_CHOICE", rule: fixed1, ruleTemplateCode: null, inputMode: "PER_QUESTION", partTotal: null },
    ];
    scoring.examTotal = null;
    scoring.examTargetScale = null;

    const liveUnits = evaluateLiveUnits(scoring, evaluateLiveCells(scoring, draftOf(scoring)));
    expect(liveUnits).toHaveLength(2);
    expect(liveUnits[0]).toMatchObject({ name: "Nghe", actualTotal: 35, targetScale: 35, scaleMatch: true });
    expect(liveUnits[1]).toMatchObject({ name: "Đọc", actualTotal: 40, targetScale: 40, scaleMatch: true });
  });

  it("đánh dấu đã kiểm tra (needsReview) và ánh xạ đúng payload toUpdateRequest", () => {
    const scoring = thptqgMathScoring();
    scoring.cells[0]!.needsReview = true;
    const saved = draftOf(scoring);
    const reviewed = markCellReviewed(saved, "p1|SINGLE_CHOICE");
    expect(isDraftDirty(reviewed, saved)).toBe(true);
    const body = toUpdateRequest(reviewed, scoring.revision);
    expect(body.expectedRevision).toBe(3);
    expect(body.reviewedCellKeys).toEqual(["p1|SINGLE_CHOICE"]);
    expect(body.overrides).toHaveLength(1);
    expect(body.overrides?.[0]).toMatchObject({ scope: "PART", partId: "p3", questionType: "SHORT_ANSWER" });
  });

  it("khôi phục ghi đè cấp môn chưa lưu trên bản nháp khi truyền effectiveLevel", () => {
    const scoring = thptqgMathScoring();
    const subjectDraft = upsertOverride(draftOf(scoring), {
      scope: "SUBJECT",
      partId: null,
      subjectCode: "TOAN",
      questionType: "SINGLE_CHOICE",
      rule: FIXED_050,
      ruleTemplateCode: null,
      inputMode: "PER_QUESTION",
      partTotal: null,
    });
    const scCell = scoring.cells.find((c) => c.questionType === "SINGLE_CHOICE")!;
    const live = evaluateLiveCells(scoring, subjectDraft).find((lc) => lc.cell.cellKey === scCell.cellKey)!;
    expect(live.level).toBe("SUBJECT_OVERRIDE");
    const restored = removeOverrideForCell(subjectDraft, scCell, live.level);
    expect(restored.overrides.some((o) => o.scope === "SUBJECT")).toBe(false);
  });
});

describe("công cụ quy tắc và ô nhập thập phân", () => {
  it("kiểm tra giá trị thiếu, phương thức hợp lệ và chuyển đổi phương thức", () => {
    expect(missingValues(null)).toEqual(["mode"]);
    expect(missingValues(FIXED_025)).toEqual([]);
    expect(modesForQuestionType("ESSAY")).toEqual(["MANUAL"]);
    expect(modesForQuestionType("MULTIPLE_CHOICE")).toEqual(["MULTI_ANSWER", "ALL_OR_NOTHING"]);
    expect(modesForQuestionType("SINGLE_CHOICE")).toEqual(["FIXED_POINTS"]);
    expect(modesForQuestionType("SHORT_ANSWER")).toEqual(["FIXED_POINTS"]);
    expect(modesForQuestionType(null)).not.toContain("IRT");
    expect(maxPerQuestion(TF_BGD, 4)).toBe(1);
    expect(ruleForMode("COUNT_TABLE", null, 4).levels).toEqual([0, null, null, null, null]);
  });

  it("nhận phẩy hoặc chấm, tối đa 4 chữ số lẻ; âm chỉ khi cho phép", () => {
    expect(parseDecimal("")).toBeNull();
    expect(parseDecimal("0,25")).toBe(0.25);
    expect(parseDecimal("0.1234")).toBe(0.1234);
    expect(parseDecimal("0.12345")).toBeUndefined();
    expect(parseDecimal("-0,25")).toBeUndefined();
    expect(parseDecimal("-0,25", true)).toBe(-0.25);
  });

  it("PART_TOTAL trên MULTI_ANSWER quy tỷ lệ bảng điểm và hasInvalidRuleShape chặn lỗi hình dạng", () => {
    const hscaMulti = rule({
      mode: "MULTI_ANSWER",
      points: null,
      multiAnswer: {
        tables: { 2: [0.125, 0.25], 3: [0.125, 0, 0.25], 4: [0.125, 0, 0, 0.25] },
        wrongPolicy: "ZERO_QUESTION",
        wrongPenalty: null,
      },
      blankPoints: 0,
    });
    const scaled = applyPartTotalRule(hscaMulti, "PART_TOTAL", 2.5, 5);
    expect(scaled?.points).toBe(0.5);
    expect(scaled?.multiAnswer?.tables[2]).toEqual([0.25, 0.5]);

    expect(hasInvalidRuleShape(rule({ mode: "FIXED_POINTS", points: 0, wrongPoints: 0, blankPoints: 0 }), 1)).toBe(true);
    expect(hasInvalidRuleShape(rule({ mode: "COUNT_TABLE", levels: [0, 0.5, 0.25, 0.5, 1] }), 4)).toBe(true);
    expect(hasInvalidRuleShape(TF_BGD, 4)).toBe(false);
  });

  it("phần có nhánh lựa chọn (optionId hoặc optionCode) chỉ tính điểm 1 nhánh, không cộng dồn", () => {
    const fixed1 = rule({ mode: "FIXED_POINTS", points: 1, wrongPoints: 0, blankPoints: 0 });
    const scoring: ExamScoring = {
      ...thptqgMathScoring(),
      setupMode: "BY_PART",
      kindDefaults: [
        {
          questionType: "SINGLE_CHOICE",
          rule: fixed1,
          ruleTemplateCode: null,
          ruleTemplateName: null,
          usedByUnitCount: 1,
          overriddenUnitCount: 0,
          revision: 1,
        },
      ],
      units: [
        makeUnit({
          unitId: "p3",
          unitKind: "PART",
          name: "Trắc nghiệm tự chọn",
          subjectCodes: ["LY", "HOA", "SINH", "DIA"],
          questionCount: 15,
          actualTotal: 15,
          targetScale: 15,
        }),
      ],
      cells: [
        makeCell({ cellKey: "p3|LY|SINGLE_CHOICE", unitId: "p3", partId: "p3", subjectCode: "LY", optionId: null, optionCode: "CA1", optionName: "CA1", requiredCount: 15, onPaperCount: 15, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 15 }),
        makeCell({ cellKey: "p3|HOA|SINGLE_CHOICE", unitId: "p3", partId: "p3", subjectCode: "HOA", optionId: null, optionCode: "CA2", optionName: "CA2", requiredCount: 15, onPaperCount: 15, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 15 }),
        makeCell({ cellKey: "p3|SINH|SINGLE_CHOICE", unitId: "p3", partId: "p3", subjectCode: "SINH", optionId: null, optionCode: "CA3", optionName: "CA3", requiredCount: 15, onPaperCount: 15, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 15 }),
        makeCell({ cellKey: "p3|DIA|SINGLE_CHOICE", unitId: "p3", partId: "p3", subjectCode: "DIA", optionId: null, optionCode: "CA4", optionName: "CA4", requiredCount: 15, onPaperCount: 15, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 15 }),
      ],
      overrides: [],
    };
    const liveUnits = evaluateLiveUnits(scoring, evaluateLiveCells(scoring, draftOf(scoring)));
    expect(liveUnits[0]).toMatchObject({ actualTotal: 15, targetScale: 15, scaleMatch: true });

    // Nhánh không có cả optionId lẫn optionCode (chỉ có optionName) gom về khóa "opt" thay vì cộng vào shared
    const anonOptionScoring: ExamScoring = {
      ...scoring,
      cells: [
        makeCell({ cellKey: "p3|LY|SINGLE_CHOICE", unitId: "p3", partId: "p3", subjectCode: "LY", optionId: null, optionCode: null, optionName: "Nhánh ẩn danh", requiredCount: 15, onPaperCount: 15, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 15 }),
        makeCell({ cellKey: "p3|HOA|SINGLE_CHOICE", unitId: "p3", partId: "p3", subjectCode: "HOA", optionId: null, optionCode: "CA2", optionName: "CA2", requiredCount: 15, onPaperCount: 15, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 15 }),
      ],
    };
    const anonUnits = evaluateLiveUnits(anonOptionScoring, evaluateLiveCells(anonOptionScoring, draftOf(anonOptionScoring)));
    expect(anonUnits[0]).toMatchObject({ actualTotal: 15, targetScale: 15, scaleMatch: true });
  });

  it("PART_TOTAL giữ nguyên điểm từng khối (Văn THPTQG 0,8/2/4 = 10) và chỉ chia đều khi đổi tổng khác 10", () => {
    const manualShell = rule({ mode: "MANUAL", points: null });
    const blockPoints = [
      { blockId: "b1", blockName: "Đọc hiểu", questionCount: 5, pointsPerQuestion: 0.8 },
      { blockId: "b2", blockName: "Đoạn văn", questionCount: 1, pointsPerQuestion: 2 },
      { blockId: "b3", blockName: "Bài văn", questionCount: 1, pointsPerQuestion: 4 },
    ];
    const litCell = makeCell({
      cellKey: "p1|VAN|ESSAY",
      unitId: "VAN",
      partId: "p1",
      partName: "Ngữ văn",
      subjectCode: "VAN",
      questionType: "ESSAY",
      requiredCount: 7,
      onPaperCount: 7,
      blockIds: ["b1", "b2", "b3"],
      effectiveRule: rule({ mode: "MANUAL", points: 4 }),
      defaultRule: rule({ mode: "MANUAL", points: 1 }),
      level: "PART_OVERRIDE",
      inputMode: "PART_TOTAL",
      partTotal: 10,
      maxPerQuestion: 4,
      cellMax: 10,
      overridden: true,
      blockPoints,
    });
    const scoring: ExamScoring = {
      ...thptqgMathScoring(),
      units: [makeUnit({ unitId: "VAN", name: "Ngữ văn", subjectCodes: ["VAN"], questionCount: 7, actualTotal: 10, targetScale: 10 })],
      cells: [litCell],
      overrides: [
        {
          scope: "PART",
          partId: "p1",
          subjectCode: "VAN",
          questionType: "ESSAY",
          rule: manualShell,
          ruleTemplateCode: null,
          inputMode: "PART_TOTAL",
          partTotal: 10,
        },
      ],
    };

    const liveKeep = evaluateLiveCells(scoring, draftOf(scoring))[0]!;
    expect(liveKeep.cellMax).toBe(10);
    expect(liveKeep.blockPoints).toEqual(blockPoints);
    expect(liveKeep.maxPerQuestion).toBe(4);
    expect(liveKeep.missing).toEqual([]);

    const draft12 = upsertOverride(draftOf(scoring), {
      ...scoring.overrides[0]!,
      partTotal: 12,
    });
    const liveSplit = evaluateLiveCells(scoring, draft12)[0]!;
    expect(liveSplit.cellMax).toBe(12);
    expect(liveSplit.blockPoints).toEqual([]);
    expect(liveSplit.maxPerQuestion).toBeCloseTo(12 / 7, 5);
  });

  it("groupUnitsByPart: nhóm nhẹ môn theo tiêu đề phần cho đề nhiều phần BY_SUBJECT, giữ phẳng cho 1 môn hoặc BY_PART", () => {
    const units = [
      makeUnit({ unitId: "TOAN", name: "Toán học", questionCount: 50, actualTotal: 50, targetScale: 50 }),
      makeUnit({ unitId: "LY", name: "Vật lí", subjectCodes: ["LY"], questionCount: 17, actualTotal: 17, targetScale: 17 }),
      makeUnit({ unitId: "HOA", name: "Hóa học", subjectCodes: ["HOA"], questionCount: 17, actualTotal: 17, targetScale: 17 }),
    ];
    const cells = [
      makeCell({ cellKey: "p1|TOAN|SINGLE_CHOICE", unitId: "TOAN", partId: "p1", partName: "Phần 1: Tư duy định lượng", partOrder: 1, subjectCode: "TOAN" }),
      makeCell({ cellKey: "p3|LY|SINGLE_CHOICE", unitId: "LY", partId: "p3", partName: "Phần 3: Khoa học", partOrder: 3, subjectCode: "LY" }),
      makeCell({ cellKey: "p3|HOA|SINGLE_CHOICE", unitId: "HOA", partId: "p3", partName: "Phần 3: Khoa học", partOrder: 3, subjectCode: "HOA" }),
    ];
    const grouped = groupUnitsByPart("BY_SUBJECT", units, cells);
    expect(grouped).toHaveLength(2);
    expect(grouped[0]).toMatchObject({ partId: "p1", partName: "Phần 1: Tư duy định lượng" });
    expect(grouped[0]!.units.map((u) => u.unitId)).toEqual(["TOAN"]);
    expect(grouped[1]).toMatchObject({ partId: "p3", partName: "Phần 3: Khoa học" });
    expect(grouped[1]!.units.map((u) => u.unitId)).toEqual(["LY", "HOA"]);

    // BY_PART giữ 1 nhóm phẳng không tiêu đề phần
    const flatByPart = groupUnitsByPart("BY_PART", units, cells);
    expect(flatByPart).toHaveLength(1);
    expect(flatByPart[0]!.partName).toBeNull();
  });
});
