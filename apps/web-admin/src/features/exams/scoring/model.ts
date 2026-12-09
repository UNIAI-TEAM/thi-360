import type {
  ExamScoring,
  InputMode,
  MultiAnswerConfig,
  OverrideScope,
  ScoringBlockPoint,
  ScoringCell,
  ScoringDraft,
  ScoringMode,
  ScoringOverride,
  ScoringRule,
  ScoringStatus,
  ScoringUnit,
} from "./types";

/**
 * Logic thuần phía giao diện cho bước 3 "Thiết lập điểm" (UNI-1744 v2): tính toán tức thì điểm câu/phần,
 * chia đều nhiều đáp án theo tỷ lệ, phân tích chuỗi lựa chọn xem thử ("A, C") và mô phỏng cùng công thức chấm
 * với `ScoringRules.apply` ở backend.
 */

export function emptyRule(mode: ScoringMode | null = null): ScoringRule {
  return {
    mode,
    points: null,
    unitPoints: null,
    levels: null,
    multiAnswer: null,
    partMaxPoints: null,
    wrongPoints: null,
    blankPoints: null,
  };
}

export function roundPoints(value: number): number {
  return Math.round(value * 1_000_000) / 1_000_000;
}

export function round4(value: number): number {
  return Math.round(value * 10_000) / 10_000;
}

/** Sinh bảng điểm chia đều theo tỷ lệ cho câu có 2, 3, 4 đáp án đúng: điểm tối đa × k ÷ N. */
export function proportionalTables(maxPoints: number | null): Record<number, (number | null)[]> {
  const out: Record<number, (number | null)[]> = {};
  for (const n of [2, 3, 4]) {
    if (maxPoints === null || maxPoints <= 0) {
      out[n] = Array.from({ length: n }, () => null);
    } else {
      out[n] = Array.from({ length: n }, (_, idx) => {
        const k = idx + 1;
        return k === n ? roundPoints(maxPoints) : round4((maxPoints * k) / n);
      });
    }
  }
  return out;
}

export function emptyMultiAnswerTables(): Record<number, (number | null)[]> {
  return {
    2: [null, null],
    3: [null, null, null],
    4: [null, null, null, null],
  };
}

/** Khởi tạo quy tắc mới khi đổi phương thức chấm, giữ lại điểm tối đa nếu có. */
export function ruleForMode(mode: ScoringMode, previous: ScoringRule | null, units: number | null): ScoringRule {
  const points = previous ? maxPerQuestion(previous, units) : null;
  switch (mode) {
    case "FIXED_POINTS":
    case "ALL_OR_NOTHING":
      return { ...emptyRule(mode), points, wrongPoints: 0, blankPoints: 0 };
    case "PER_UNIT": {
      const unitPts = points !== null && units && units > 0 ? round4(points / units) : null;
      return { ...emptyRule(mode), unitPoints: unitPts, points: unitPts === null ? points : null, blankPoints: 0 };
    }
    case "COUNT_TABLE": {
      const size = Math.max(2, units ?? 4) + 1;
      return {
        ...emptyRule(mode),
        levels: Array.from({ length: size }, (_, idx) => (idx === 0 ? 0 : idx === size - 1 ? points : null)),
        blankPoints: 0,
      };
    }
    case "MULTI_ANSWER": {
      const tables = emptyMultiAnswerTables();
      if (points !== null) {
        tables[2] = [null, points];
        tables[3] = [null, null, points];
        tables[4] = [null, null, null, points];
      }
      return {
        ...emptyRule(mode),
        points,
        multiAnswer: { tables, wrongPolicy: "ZERO_QUESTION", wrongPenalty: null, nonNegative: true },
        blankPoints: 0,
      };
    }
    case "IRT":
      return { ...emptyRule(mode), partMaxPoints: previous?.partMaxPoints ?? 300, blankPoints: 0 };
    case "MANUAL":
      return { ...emptyRule(mode), points };
    case "QUESTION_POINTS":
      return { ...emptyRule(mode), points };
  }
}

/** Số ý tối đa người soạn chọn cho bảng bậc thang khi cấu trúc đề chưa quyết định số ý. */
export const MAX_LEVEL_UNITS = 10;

/** Đổi bảng bậc thang sang `units` ý (`units + 1` mức Đúng 0…units ý), giữ điểm các mức còn lại, mức mới để trống. */
export function resizeLevels(levels: readonly (number | null)[] | null, units: number): (number | null)[] {
  return Array.from({ length: units + 1 }, (_, idx) => levels?.[idx] ?? (idx === 0 ? 0 : null));
}

/** Các phương thức chấm hợp lệ cho từng dạng câu hỏi (UNI-1744 v2 mục 3). */
export function modesForQuestionType(questionType: string | null, current?: ScoringMode | null): ScoringMode[] {
  let modes: ScoringMode[];
  switch (questionType) {
    case "ESSAY":
      modes = ["MANUAL"];
      break;
    case "MULTIPLE_CHOICE":
      modes = ["MULTI_ANSWER", "ALL_OR_NOTHING"];
      break;
    case "TRUE_FALSE":
    case "MATCHING":
    case "CLOZE":
      modes = ["COUNT_TABLE", "PER_UNIT", "ALL_OR_NOTHING"];
      break;
    case "SINGLE_CHOICE":
    case "SHORT_ANSWER":
      modes = ["FIXED_POINTS", "IRT"];
      break;
    default:
      modes = ["FIXED_POINTS", "COUNT_TABLE", "PER_UNIT", "ALL_OR_NOTHING", "IRT", "MULTI_ANSWER", "MANUAL"];
      break;
  }
  if (current === "QUESTION_POINTS" && !modes.includes("QUESTION_POINTS")) {
    modes = [...modes, "QUESTION_POINTS"];
  }
  return modes;
}

export function maxPerQuestion(rule: ScoringRule | null, units: number | null): number | null {
  if (!rule?.mode) return null;
  switch (rule.mode) {
    case "FIXED_POINTS":
    case "ALL_OR_NOTHING":
    case "MANUAL":
    case "QUESTION_POINTS":
      return rule.points;
    case "MULTI_ANSWER":
      return rule.points;
    case "PER_UNIT":
      if (rule.unitPoints !== null) return units === null ? null : roundPoints(rule.unitPoints * units);
      return rule.points;
    case "COUNT_TABLE": {
      const vals = (rule.levels ?? []).filter((v): v is number => v !== null);
      return vals.length ? Math.max(...vals) : null;
    }
    case "IRT":
      return null;
  }
}

export function missingValues(rule: ScoringRule | null): string[] {
  if (!rule?.mode) return ["mode"];
  const missing: string[] = [];
  switch (rule.mode) {
    case "FIXED_POINTS":
    case "ALL_OR_NOTHING":
      if (rule.points === null) missing.push("points");
      if (rule.wrongPoints === null) missing.push("wrongPoints");
      if (rule.blankPoints === null) missing.push("blankPoints");
      break;
    case "PER_UNIT":
      if (rule.points === null && rule.unitPoints === null) missing.push("unitPoints");
      break;
    case "COUNT_TABLE":
      if (!rule.levels?.length || rule.levels.some((v) => v === null)) missing.push("levels");
      break;
    case "MULTI_ANSWER": {
      if (rule.points === null) missing.push("points");
      const ma = rule.multiAnswer;
      const entries = Object.entries(ma?.tables ?? {});
      const badTables =
        !entries.length ||
        entries.some(([k, row]) => {
          const n = Number(k);
          return !Number.isInteger(n) || n < 2 || row.length !== n || row.some((v) => v === null);
        });
      if (badTables) missing.push("multiAnswer.tables");
      if (!ma?.wrongPolicy) missing.push("multiAnswer.wrongPolicy");
      else if (ma.wrongPolicy === "DEDUCT_PER_WRONG" && ma.wrongPenalty === null) {
        missing.push("multiAnswer.wrongPenalty");
      }
      break;
    }
    case "IRT":
      if (rule.partMaxPoints === null || rule.partMaxPoints <= 0) missing.push("partMaxPoints");
      break;
    case "MANUAL":
      if (rule.points === null) missing.push("points");
      break;
    case "QUESTION_POINTS":
      break;
  }
  return missing;
}

export function supportsPartTotal(mode: ScoringMode | null | undefined): boolean {
  return (
    mode === "FIXED_POINTS" ||
    mode === "ALL_OR_NOTHING" ||
    mode === "MULTI_ANSWER" ||
    mode === "MANUAL" ||
    mode === "PER_UNIT"
  );
}

function maxMultiAnswerTables(config: MultiAnswerConfig | null): number | null {
  if (!config?.tables) return null;
  let best: number | null = null;
  for (const row of Object.values(config.tables)) {
    for (const v of row) {
      if (v !== null && (best === null || v > best)) best = v;
    }
  }
  return best;
}

/** Kiểm tra ô PART_TOTAL có giữ nguyên điểm khác nhau từng khối khớp tổng hiện tại hay không (vd. Văn THPTQG 0,8/2/4 = 10). */
export function hasPreservedBlockPoints(
  cell: Pick<ScoringCell, "blockPoints"> | null | undefined,
  inputMode: InputMode,
  partTotal: number | null,
): boolean {
  const bps = cell?.blockPoints ?? [];
  if (inputMode !== "PART_TOTAL" || partTotal === null || bps.length < 2) return false;
  const distinct = new Set(bps.map((bp) => roundPoints(bp.pointsPerQuestion)));
  if (distinct.size < 2) return false;
  const sum = bps.reduce((acc, bp) => acc + bp.pointsPerQuestion * bp.questionCount, 0);
  return Math.abs(sum - partTotal) <= 1e-6;
}

/** Áp dụng một mức điểm mỗi câu cụ thể vào quy tắc (dùng cho ô PART_TOTAL giữ nguyên điểm từng khối). */
export function applyBlockPointsRule(baseRule: ScoringRule | null, points: number | null): ScoringRule | null {
  if (!baseRule || points === null) return baseRule;
  const value = roundPoints(points);
  if (baseRule.mode === "PER_UNIT") {
    return { ...baseRule, points: value, unitPoints: null };
  }
  if (baseRule.mode === "MULTI_ANSWER" && baseRule.multiAnswer) {
    const oldMax = baseRule.points ?? maxMultiAnswerTables(baseRule.multiAnswer);
    const tablesEntries = Object.entries(baseRule.multiAnswer.tables);
    if (tablesEntries.length > 0 && oldMax !== null && oldMax > 0 && value > 0 && Math.abs(oldMax - value) > 1e-9) {
      const scaledTables: Record<number, (number | null)[]> = {};
      for (const [k, row] of tablesEntries) {
        const n = Number(k);
        scaledTables[n] = row.map((v, idx) => {
          if (v === null) return null;
          if (idx === n - 1 && Math.abs(v - oldMax) <= 1e-9) return value;
          return roundPoints((v * value) / oldMax);
        });
      }
      return {
        ...baseRule,
        points: value,
        multiAnswer: { ...baseRule.multiAnswer, tables: scaledTables },
      };
    }
  }
  return { ...baseRule, points: value };
}

/** Áp dụng chế độ Tổng điểm phần vào quy tắc (khớp `ScoringEvaluation.applyPartTotal` ở backend, kể cả quy tỷ lệ bảng nhiều đáp án). */
export function applyPartTotalRule(
  baseRule: ScoringRule | null,
  inputMode: InputMode,
  partTotal: number | null,
  requiredCount: number,
): ScoringRule | null {
  if (!baseRule || inputMode !== "PART_TOTAL" || partTotal === null || requiredCount <= 0 || !supportsPartTotal(baseRule.mode)) {
    return baseRule;
  }
  const each = roundPoints(partTotal / requiredCount);
  if (baseRule.mode === "PER_UNIT") {
    return { ...baseRule, points: each, unitPoints: null };
  }
  if (baseRule.mode === "MULTI_ANSWER" && baseRule.multiAnswer) {
    const oldMax = baseRule.points ?? maxMultiAnswerTables(baseRule.multiAnswer);
    const tablesEntries = Object.entries(baseRule.multiAnswer.tables);
    if (tablesEntries.length > 0 && oldMax !== null && oldMax > 0 && each > 0 && Math.abs(oldMax - each) > 1e-9) {
      const scaledTables: Record<number, (number | null)[]> = {};
      for (const [k, row] of tablesEntries) {
        const n = Number(k);
        scaledTables[n] = row.map((v, idx) => {
          if (v === null) return null;
          if (idx === n - 1 && Math.abs(v - oldMax) <= 1e-9) return each;
          return roundPoints((v * each) / oldMax);
        });
      }
      return {
        ...baseRule,
        points: each,
        multiAnswer: { ...baseRule.multiAnswer, tables: scaledTables },
      };
    }
  }
  return { ...baseRule, points: each };
}

/** Kiểm tra lỗi hình dạng quy tắc chặn hoàn tất bước 3 (khớp `ScoringEvaluation.cellIssues`). */
export function hasInvalidRuleShape(rule: ScoringRule | null, units: number | null): boolean {
  if (!rule?.mode) return true;
  if (rule.mode === "IRT") {
    return rule.partMaxPoints !== null && rule.partMaxPoints <= 0;
  }
  if (rule.mode !== "QUESTION_POINTS") {
    const max = maxPerQuestion(rule, units);
    if (max !== null && max <= 0) return true;
  }
  if (rule.mode === "COUNT_TABLE" && rule.levels) {
    if (units !== null && rule.levels.length !== units + 1) return true;
    for (let i = 1; i < rule.levels.length; i++) {
      const prev = rule.levels[i - 1];
      const cur = rule.levels[i];
      if (prev !== null && prev !== undefined && cur !== null && cur !== undefined && cur < prev) return true;
    }
  }
  return false;
}

export function splitExact(total: number, count: number): boolean {
  if (count <= 0) return true;
  const each = roundPoints(total / count);
  return Math.abs(each * count - total) < 1e-9;
}

/** Phân tích chuỗi lựa chọn mẫu ở ô xem thử câu nhiều đáp án, ví dụ `"A, C"` với đáp án đúng 2 phương án `["A", "B"]`. */
export function parseChoiceSelection(
  input: string,
  totalCorrect: number,
): { selected: string[]; correctSelected: number; wrongSelected: number; blank: boolean } {
  const letters = ["A", "B", "C", "D", "E", "F"];
  const correctSet = new Set(letters.slice(0, Math.max(1, Math.min(totalCorrect, letters.length))));
  const tokens = input
    .toUpperCase()
    .split(/[\s,;+/]+/)
    .map((s) => s.trim())
    .filter((s) => /^[A-F]$/.test(s));
  const unique = [...new Set(tokens)];
  if (unique.length === 0) return { selected: [], correctSelected: 0, wrongSelected: 0, blank: true };
  let correctSelected = 0;
  let wrongSelected = 0;
  for (const ch of unique) {
    if (correctSet.has(ch)) correctSelected++;
    else wrongSelected++;
  }
  return { selected: unique, correctSelected, wrongSelected, blank: false };
}

export interface LocalPreviewResult {
  earned: number | null;
  max: number | null;
  outcome: "CORRECT" | "PARTIAL" | "WRONG" | "BLANK" | "PENDING_REVIEW" | "INCOMPLETE";
}

/** Tính điểm xem thử tức thì trong Ngăn sửa quy tắc (khớp công thức `ScoringRules.apply` ở backend). */
export function previewRuleScore(
  rule: ScoringRule | null,
  input: {
    units?: number;
    correctUnits?: number;
    blank?: boolean;
    correctSelected?: number;
    wrongSelected?: number;
    totalCorrect?: number;
  },
): LocalPreviewResult {
  if (!rule?.mode) return { earned: null, max: null, outcome: "INCOMPLETE" };
  const units = Math.max(1, input.units ?? 1);
  if (rule.mode === "IRT") {
    if (input.blank) return { earned: 0, max: 1, outcome: "BLANK" };
    const ok = (input.correctUnits ?? 0) >= units;
    return { earned: ok ? 1 : 0, max: 1, outcome: ok ? "CORRECT" : "WRONG" };
  }
  const max = maxPerQuestion(rule, units);
  if (rule.mode === "MANUAL") {
    return { earned: 0, max, outcome: input.blank ? "BLANK" : "PENDING_REVIEW" };
  }
  if (input.blank) {
    return { earned: rule.blankPoints ?? 0, max, outcome: "BLANK" };
  }
  switch (rule.mode) {
    case "FIXED_POINTS":
    case "ALL_OR_NOTHING": {
      const ok = (input.correctUnits ?? 0) >= units;
      if (ok) return rule.points === null ? { earned: null, max, outcome: "INCOMPLETE" } : { earned: rule.points, max, outcome: "CORRECT" };
      if (rule.wrongPoints === null) return { earned: null, max, outcome: "INCOMPLETE" };
      return { earned: rule.wrongPoints, max, outcome: "WRONG" };
    }
    case "PER_UNIT": {
      const correct = Math.max(0, Math.min(units, input.correctUnits ?? 0));
      let earned: number | null = null;
      if (rule.unitPoints !== null) earned = roundPoints(rule.unitPoints * correct);
      else if (rule.points !== null) earned = roundPoints((rule.points * correct) / units);
      if (earned === null) return { earned: null, max, outcome: "INCOMPLETE" };
      const outcome = correct >= units ? "CORRECT" : earned > 0 ? "PARTIAL" : "WRONG";
      return { earned, max, outcome };
    }
    case "COUNT_TABLE": {
      const levels = rule.levels ?? [];
      const correct = Math.max(0, Math.min(levels.length - 1, input.correctUnits ?? 0));
      const val = levels[correct] ?? null;
      if (val === null) return { earned: null, max, outcome: "INCOMPLETE" };
      const outcome = correct >= units ? "CORRECT" : val > 0 ? "PARTIAL" : "WRONG";
      return { earned: val, max, outcome };
    }
    case "MULTI_ANSWER": {
      const cfg: MultiAnswerConfig | null = rule.multiAnswer;
      if (!cfg?.wrongPolicy) return { earned: null, max, outcome: "INCOMPLETE" };
      const totalCorrect = Math.max(1, input.totalCorrect ?? 2);
      const correctSelected = Math.max(0, Math.min(totalCorrect, input.correctSelected ?? 0));
      const rawWrong = Math.max(0, input.wrongSelected ?? 0);
      const excess = Math.max(0, correctSelected + rawWrong - totalCorrect);
      const effectiveWrong = Math.max(rawWrong, excess);

      let base: number | null;
      if (correctSelected === 0) {
        base = 0;
      } else if (totalCorrect === 1) {
        base = rule.points;
      } else {
        const table = cfg.tables[totalCorrect];
        base = table?.[correctSelected - 1] ?? null;
      }
      if (base === null) return { earned: null, max, outcome: "INCOMPLETE" };

      let earned: number;
      if (effectiveWrong > 0) {
        if (cfg.wrongPolicy === "IGNORE") earned = base;
        else if (cfg.wrongPolicy === "ZERO_QUESTION") earned = 0;
        else {
          if (cfg.wrongPenalty === null) return { earned: null, max, outcome: "INCOMPLETE" };
          earned = roundPoints(base - cfg.wrongPenalty * effectiveWrong);
        }
      } else {
        earned = base;
      }
      if (cfg.nonNegative !== false && earned < 0) earned = 0;
      const outcome =
        effectiveWrong === 0 && correctSelected >= totalCorrect && (max === null || earned >= max)
          ? "CORRECT"
          : earned > 0
            ? "PARTIAL"
            : "WRONG";
      return { earned, max, outcome };
    }
    case "QUESTION_POINTS":
      return { earned: rule.points, max, outcome: "CORRECT" };
  }
}

export function overrideKey(scope: OverrideScope, partId: string | null, subjectCode: string | null, questionType: string): string {
  return `${scope}|${partId ?? ""}|${subjectCode ?? ""}|${questionType}`;
}

export function draftOf(scoring: ExamScoring): ScoringDraft {
  return {
    examRule: scoring.examRule,
    overrides: scoring.overrides.map((ov) => ({ ...ov })),
    reviewedCellKeys: [],
    settings: { bands: scoring.settings.bands.map((b) => ({ ...b })) },
  };
}

export function isDraftDirty(draft: ScoringDraft, saved: ScoringDraft): boolean {
  return JSON.stringify(normalizeDraft(draft)) !== JSON.stringify(normalizeDraft(saved));
}

function normalizeDraft(draft: ScoringDraft) {
  return {
    examRule: draft.examRule,
    overrides: [...draft.overrides].sort((a, b) =>
      overrideKey(a.scope, a.partId, a.subjectCode, a.questionType).localeCompare(
        overrideKey(b.scope, b.partId, b.subjectCode, b.questionType),
      ),
    ),
    reviewedCellKeys: [...new Set(draft.reviewedCellKeys)].sort(),
    settings: draft.settings,
  };
}

export function upsertOverride(draft: ScoringDraft, next: ScoringOverride): ScoringDraft {
  const key = overrideKey(next.scope, next.partId, next.subjectCode, next.questionType);
  const rest = draft.overrides.filter((ov) => overrideKey(ov.scope, ov.partId, ov.subjectCode, ov.questionType) !== key);
  return { ...draft, overrides: [...rest, next] };
}

export function removeOverrideForCell(
  draft: ScoringDraft,
  cell: ScoringCell,
  effectiveLevel: ScoringCell["level"] = cell.level,
): ScoringDraft {
  return {
    ...draft,
    overrides: draft.overrides.filter((ov) => {
      if (ov.questionType !== cell.questionType) return true;
      if (ov.scope === "PART" && ov.partId === cell.partId && (ov.subjectCode === null || ov.subjectCode === cell.subjectCode)) {
        return false;
      }
      if (effectiveLevel === "SUBJECT_OVERRIDE" && ov.scope === "SUBJECT" && ov.subjectCode === cell.subjectCode) {
        return false;
      }
      return true;
    }),
  };
}

export function markCellReviewed(draft: ScoringDraft, cellKey: string): ScoringDraft {
  if (draft.reviewedCellKeys.includes(cellKey)) return draft;
  return { ...draft, reviewedCellKeys: [...draft.reviewedCellKeys, cellKey] };
}

export interface LiveCell {
  cell: ScoringCell;
  rule: ScoringRule | null;
  level: ScoringCell["level"];
  ruleTemplateCode: string | null;
  inputMode: InputMode;
  partTotal: number | null;
  maxPerQuestion: number | null;
  cellMax: number | null;
  status: ScoringStatus | null;
  source: string | null;
  overridden: boolean;
  needsReview: boolean;
  missing: string[];
  blockPoints: ScoringBlockPoint[];
}

export function evaluateLiveCells(scoring: ExamScoring, draft: ScoringDraft): LiveCell[] {
  const tplByCode = new Map(scoring.templates.map((t) => [t.code, t]));
  const defByType = new Map(scoring.kindDefaults.map((d) => [d.questionType, d]));
  const reviewedSet = new Set(draft.reviewedCellKeys);

  return scoring.cells.map((cell) => {
    const partSub = cell.subjectCode
      ? draft.overrides.find(
          (o) => o.scope === "PART" && o.partId === cell.partId && o.subjectCode === cell.subjectCode && o.questionType === cell.questionType,
        )
      : undefined;
    const partWide = draft.overrides.find(
      (o) => o.scope === "PART" && o.partId === cell.partId && o.subjectCode === null && o.questionType === cell.questionType,
    );
    const subOv = cell.subjectCode
      ? draft.overrides.find((o) => o.scope === "SUBJECT" && o.subjectCode === cell.subjectCode && o.questionType === cell.questionType)
      : undefined;
    const chosen = partSub ?? partWide ?? subOv ?? null;
    const kindDef = defByType.get(cell.questionType) ?? null;

    let baseRule: ScoringRule | null = null;
    let level: ScoringCell["level"] = null;
    let ruleTemplateCode: string | null = null;
    let status: ScoringStatus | null = null;
    let source: string | null = null;
    let inputMode: InputMode = "PER_QUESTION";
    let partTotal: number | null = null;

    if (chosen) {
      level = chosen.scope === "PART" ? "PART_OVERRIDE" : "SUBJECT_OVERRIDE";
      const tpl = chosen.ruleTemplateCode ? tplByCode.get(chosen.ruleTemplateCode) : undefined;
      ruleTemplateCode = tpl ? tpl.code : null;
      baseRule = tpl ? tpl.rule : chosen.rule;
      status = chosen.status ?? tpl?.status ?? "CONVENTION";
      source = chosen.source ?? tpl?.source ?? null;
      inputMode = chosen.inputMode;
      partTotal = inputMode === "PART_TOTAL" ? chosen.partTotal : null;
    } else if (kindDef?.rule) {
      baseRule = kindDef.rule;
      level = "KIND_DEFAULT";
      ruleTemplateCode = kindDef.ruleTemplateCode;
      status = kindDef.status;
      source = kindDef.source;
    } else if (draft.examRule) {
      baseRule = draft.examRule;
      level = "EXAM_FALLBACK";
      status = "CONVENTION";
    }

    const preserved = hasPreservedBlockPoints(cell, inputMode, partTotal);
    const preservedList = preserved ? (cell.blockPoints ?? []) : [];
    const effectiveRule = preserved
      ? applyBlockPointsRule(
          baseRule,
          Math.max(...preservedList.map((bp) => bp.pointsPerQuestion)),
        )
      : applyPartTotalRule(baseRule, inputMode, partTotal, cell.requiredCount);

    const maxPerQ = maxPerQuestion(effectiveRule, cell.unitsPerQuestion);
    let cellMax: number | null;
    if (cell.omitted) cellMax = null;
    else if (effectiveRule?.mode === "IRT") cellMax = effectiveRule.partMaxPoints;
    else if (inputMode === "PART_TOTAL" && partTotal !== null) cellMax = roundPoints(partTotal);
    else if (maxPerQ !== null) cellMax = roundPoints(maxPerQ * cell.requiredCount);
    else cellMax = null;

    return {
      cell,
      rule: effectiveRule,
      level,
      ruleTemplateCode,
      inputMode,
      partTotal,
      maxPerQuestion: maxPerQ,
      cellMax,
      status,
      source,
      overridden: level === "PART_OVERRIDE" || level === "SUBJECT_OVERRIDE",
      needsReview: cell.needsReview && !reviewedSet.has(cell.cellKey),
      missing: effectiveRule ? missingValues(effectiveRule) : ["mode"],
      blockPoints: preservedList,
    };
  });
}

/** Tên hiển thị của đơn vị: đơn vị theo môn mang mã môn (`unitId`) nên tra tên trong danh mục; đơn vị theo phần giữ tên phần. */
export function unitDisplayName(unit: ScoringUnit, subjectName: (code: string) => string): string {
  return unit.unitKind === "SUBJECT" ? subjectName(unit.unitId) : unit.name;
}

export function evaluateLiveUnits(scoring: ExamScoring, liveCells: readonly LiveCell[]): ScoringUnit[] {
  return scoring.units.map((unit) => {
    const unitCells = liveCells.filter((lc) => lc.cell.unitId === unit.unitId && !lc.cell.omitted);
    const irt = unitCells.length > 0 && unitCells.every((lc) => lc.rule?.mode === "IRT");
    const hasOverride = unitCells.some((lc) => lc.overridden);
    const needsReview = unitCells.some((lc) => lc.needsReview);
    const missingRuleCount = unitCells.filter((lc) => lc.missing.length > 0).length;

    let actualTotal: number | null = null;
    if (!irt) {
      const byPart = new Map<string, LiveCell[]>();
      for (const lc of unitCells) {
        byPart.set(lc.cell.partId, [...(byPart.get(lc.cell.partId) ?? []), lc]);
      }
      let sum = 0;
      let complete = true;
      for (const partCells of byPart.values()) {
        let shared = 0;
        const byOpt = new Map<string, number>();
        for (const lc of partCells) {
          if (lc.cellMax === null) {
            complete = false;
            continue;
          }
          if (!lc.cell.optionId) shared += lc.cellMax;
          else byOpt.set(lc.cell.optionId, (byOpt.get(lc.cell.optionId) ?? 0) + lc.cellMax);
        }
        sum += shared + (byOpt.size ? Math.max(...byOpt.values()) : 0);
      }
      actualTotal = complete ? roundPoints(sum) : null;
    }

    const scaleMatch =
      irt || unit.targetScale === null
        ? true
        : actualTotal !== null && Math.abs(actualTotal - unit.targetScale) <= 0.0001;

    return {
      ...unit,
      actualTotal,
      irt,
      scaleMatch,
      hasOverride,
      needsReview,
      missingRuleCount,
    };
  });
}
