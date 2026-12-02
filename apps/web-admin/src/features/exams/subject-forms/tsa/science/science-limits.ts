import { isSetBlock } from "../../../matrix";
import { configuredCount, configuredSets } from "../../../row-counts";
import type { CountRange, ExamKindStructureRules, ExamScope, ExamSection, QuestionBlock } from "../../../types";
import type { BlockingIssue, FormBlockingRule } from "../../blocking";
import { answerQuotaIssues } from "../answer-quotas/model";
import { readingIssues, setPartition } from "../reading/model";

/**
 * Giới hạn của ba môn Khoa học TSA (R-5, D-19, D-19a) đọc từ `structureRules.sections`, cùng mã, đích và thứ tự với
 * `KindStructureRuleSet` (T6): luật từng dòng (dạng, điểm, điều kiện vị trí, chùm trong khoảng không giới hạn 1–20),
 * rồi danh sách chỉ tiêu dạng (`answer-quotas`, cắm riêng cho năm cặp), rồi giới hạn của môn và số dòng bảng chuyên đề.
 */

export type ScienceRuleCode =
  | "KIND_ANSWER_TYPE_NOT_ALLOWED"
  | "KIND_POINTS_FIXED"
  | "STRUCTURE_FIELD_INVALID"
  | "CHILD_CONDITION_SIZE_FIXED"
  | "CHILD_CONDITION_OUT_OF_SET"
  | "CHILD_TYPE_COVERAGE"
  | "CHILD_DIFFICULTY_COVERAGE"
  | "SET_SHAPE_MIXED"
  | "SET_RANGE_INVALID"
  | "SET_TOTAL_UNSPLITTABLE"
  | "ROW_PERCENT_NOT_ALLOWED"
  | "KIND_SECTION_COUNT_LOCKED"
  | "SET_SHAPE_REQUIRED"
  | "KIND_SET_COUNT"
  | "KIND_SET_SIZE"
  | "TOPIC_MATRIX_LIMIT";

export interface ScienceIssue extends BlockingIssue {
  code: ScienceRuleCode;
  field: string;
  position?: number;
}

const RANGE_CODES = new Set(["SET_SHAPE_MIXED", "SET_RANGE_INVALID", "SET_TOTAL_UNSPLITTABLE", "ROW_PERCENT_NOT_ALLOWED"]);

const span = (range: CountRange) => (range.min === range.max ? String(range.min) : `${range.min}–${range.max}`);

/** Hai cận có, dương và đúng thứ tự; nằm trong `bound` khi có. */
const within = (range: CountRange | null | undefined, bound: CountRange | null) =>
  range != null && range.min != null && range.max != null && range.min >= 1 && range.min <= range.max && (bound === null || (range.min >= bound.min && range.max <= bound.max));

type SetShape = "FIXED" | "RANGED" | "FLEXIBLE";

/** Như `BlockCounts.setForm`: một trong `setCount`, `setSize` là cố định, dù thiếu cận còn lại. */
export function setShapeOf(block: Pick<QuestionBlock, "setCount" | "setSize" | "setCountRange" | "setSizeRange">): SetShape {
  const sets = configuredSets(block);
  if (sets.count !== null || sets.size !== null) return "FIXED";
  return block.setCountRange || block.setSizeRange ? "RANGED" : "FLEXIBLE";
}

/** Số chùm và cỡ chùm của dòng dạng khoảng; cặp cố định là khoảng một giá trị, cận thiếu để `within` báo sai. */
function setRangesOf(block: QuestionBlock, fixed: boolean): { sets: CountRange | undefined; size: CountRange | undefined } {
  if (!fixed) return { sets: block.setCountRange, size: block.setSizeRange };
  const { count, size } = configuredSets(block);
  return { sets: { min: count!, max: count! }, size: { min: size!, max: size! } };
}

/** Giới hạn chùm của môn; `null` khi môn không có giới hạn riêng. */
export function setLimitsOf(rules: ExamKindStructureRules | null, subjectCode: string): { sets: CountRange; size: CountRange } | null {
  const limits = rules?.sections?.[subjectCode];
  if (!limits?.sets || !limits.setSize) return null;
  return { sets: { min: limits.sets[0]!, max: limits.sets[1]! }, size: { min: limits.setSize[0]!, max: limits.setSize[1]! } };
}

/** Khoảng số chùm tổng của môn có thể đạt (Σkᵢ nhỏ nhất, lớn nhất); `null` khi còn dòng chưa chia được. */
export function sectionSetSpan(section: Pick<ExamSection, "blocks">): CountRange | null {
  let min = 0;
  let max = 0;
  for (const block of section.blocks) {
    if (!isSetBlock(block) || block.omitted === true) continue;
    const shape = setShapeOf(block);
    if (shape === "FLEXIBLE") return null;
    const { sets, size } = setRangesOf(block, shape === "FIXED");
    const total = configuredCount(block);
    if (!within(sets, null) || !within(size, null) || total === null) return null;
    const counts = setPartition(sets!, size!, total);
    if (counts === null) return null;
    min += counts.min;
    max += counts.max;
  }
  return { min, max };
}

function rowIssues(section: ExamSection, block: QuestionBlock, rules: ExamKindStructureRules | null, limited: boolean): ScienceIssue[] {
  const own = readingIssues({ ...section, blocks: [block] }, rules).filter((issue) => !RANGE_CODES.has(issue.code)) as ScienceIssue[];
  if (block.omitted === true || (!block.setCountRange && !block.setSizeRange)) return own;
  const add = (code: ScienceRuleCode, field: string, values: Record<string, string | number> = {}): ScienceIssue[] => [
    ...own,
    { code, sectionId: section.id, blockId: block.id, field, message: { key: `science.errors.${code}`, values } },
  ];
  if (!isSetBlock(block) || setShapeOf(block) === "FIXED") return add("SET_SHAPE_MIXED", "setCountRange");
  if (!within(block.setCountRange, limited ? null : { min: 1, max: 20 })) return add("SET_RANGE_INVALID", "setCountRange");
  if (!within(block.setSizeRange, limited ? null : { min: 2, max: 20 })) return add("SET_RANGE_INVALID", "setSizeRange");
  const total = configuredCount(block);
  if (total === null || total < 1 || setPartition(block.setCountRange!, block.setSizeRange!, total) === null) {
    return add("SET_TOTAL_UNSPLITTABLE", "questionCount", { total: total ?? 0, sets: span(block.setCountRange!), size: span(block.setSizeRange!) });
  }
  return own;
}

function limitIssues(section: ExamSection, rules: ExamKindStructureRules | null, scope: ExamScope | undefined): ScienceIssue[] {
  const issues: ScienceIssue[] = [];
  const add = (code: ScienceRuleCode, block: QuestionBlock | null, field: string, values: Record<string, string | number> = {}) =>
    issues.push({ code, sectionId: section.id, blockId: block?.id ?? null, field, message: { key: `science.errors.${code}`, values } });
  const locked = scope ? rules?.sections?.[section.subjectCode]?.lockedCount?.[scope] : undefined;
  if (locked != null && locked !== section.questionCount) add("KIND_SECTION_COUNT_LOCKED", null, "questionCount", { count: locked });
  const limits = setLimitsOf(rules, section.subjectCode);
  if (!limits) return issues;
  const allowed = { sets: span(limits.sets), size: span(limits.size) };
  let min = 0;
  let max = 0;
  for (const block of section.blocks) {
    if (!isSetBlock(block) || block.omitted === true) continue;
    const shape = setShapeOf(block);
    if (shape === "FLEXIBLE") {
      add("SET_SHAPE_REQUIRED", block, "questionCount");
      return issues;
    }
    const fixed = shape === "FIXED";
    const { sets, size } = setRangesOf(block, fixed);
    if (!within(sets, null)) {
      if (fixed) add("KIND_SET_COUNT", block, "setCount", allowed);
      return issues;
    }
    if (!within(size, limits.size)) {
      add("KIND_SET_SIZE", block, fixed ? "setSize" : "setSizeRange", allowed);
      return issues;
    }
    if (sets!.max > limits.sets.max) {
      add("KIND_SET_COUNT", block, fixed ? "setCount" : "setCountRange", allowed);
      return issues;
    }
    const total = configuredCount(block);
    const counts = total === null ? null : setPartition(sets!, size!, total);
    if (counts === null) return issues;
    min += counts.min;
    max += counts.max;
  }
  if (min > limits.sets.max || max < limits.sets.min) add("KIND_SET_COUNT", null, "blocks", { ...allowed, min, max });
  return issues;
}

function topicIssues(section: ExamSection, rules: ExamKindStructureRules | null): ScienceIssue[] {
  const limit = rules?.topicMatrixMaxRows;
  const rows = section.topicMatrix?.length ?? 0;
  return limit != null && rows > limit
    ? [{ code: "TOPIC_MATRIX_LIMIT", sectionId: section.id, blockId: null, field: "topicMatrix", message: { key: "science.errors.TOPIC_MATRIX_LIMIT", values: { limit } } }]
    : [];
}

function rowPart(section: ExamSection, rules: ExamKindStructureRules | null): ScienceIssue[] {
  const limited = setLimitsOf(rules, section.subjectCode) !== null;
  const rows = section.blocks.flatMap((block) => rowIssues(section, block, rules, limited));
  const percent = section.blocks.find((block) => block.questionPercent !== undefined);
  if (percent) {
    rows.push({ code: "ROW_PERCENT_NOT_ALLOWED", sectionId: section.id, blockId: percent.id, field: "questionPercent", message: { key: "reading.errors.ROW_PERCENT_NOT_ALLOWED", values: {} } });
  }
  return rows;
}

/** Lỗi của môn Khoa học trừ danh sách chỉ tiêu dạng (danh sách cắm cho cả năm cặp). */
export function scienceLimitIssues(section: ExamSection, rules: ExamKindStructureRules | null, scope: ExamScope | undefined): ScienceIssue[] {
  return [...rowPart(section, rules), ...limitIssues(section, rules, scope), ...topicIssues(section, rules)];
}

/** Mọi lỗi lưu của môn Khoa học theo thứ tự của máy chủ, gồm danh sách chỉ tiêu dạng. */
export function scienceIssues(section: ExamSection, rules: ExamKindStructureRules | null, scope: ExamScope | undefined): BlockingIssue[] {
  return [...rowPart(section, rules), ...answerQuotaIssues(section, rules, section.questionCount), ...limitIssues(section, rules, scope), ...topicIssues(section, rules)];
}

export const scienceRule: FormBlockingRule = (section, context) => (context.form === "ROWS" ? scienceLimitIssues(section, context.rules ?? null, context.scope) : []);
