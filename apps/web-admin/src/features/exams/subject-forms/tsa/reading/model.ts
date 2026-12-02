import type { QuestionType } from "@/features/content/types";
import { isSetBlock } from "../../../matrix";
import { configuredCount, configuredSets } from "../../../row-counts";
import type { ChildCondition, CountRange, ExamKindStructureRules, ExamSection, ItemShape, QuestionBlock } from "../../../types";
import type { BlockingIssue, FormBlockingRule } from "../../blocking";
import { readSetFields, setFieldsToBlockPatch, type SetFieldsValue } from "../set-fields";

/** Cách khai chùm của dòng: cặp cố định, chỉ tổng câu con, hoặc chùm trong khoảng (R-5). */
export type SetForm = "FIXED" | "FLEXIBLE" | "RANGED";

/** Giới hạn chung của chùm trong khoảng ở môn không có giới hạn riêng (`KindStructureRuleSet.ANY_SETS`, `ANY_SIZE`). */
const SET_COUNT_BOUND: CountRange = { min: 1, max: 20 };
const SET_SIZE_BOUND: CountRange = { min: 2, max: 20 };

type SetShape = Pick<QuestionBlock, "setCount" | "setSize" | "setCountRange" | "setSizeRange">;

export function setFormOf(block: SetShape): SetForm {
  if (block.setCountRange || block.setSizeRange) return "RANGED";
  const sets = configuredSets(block);
  if (sets.count !== null || sets.size !== null) return "FIXED";
  return "FLEXIBLE";
}

/** Bản vá khi đổi cách khai chùm. Không bao giờ đụng `childConditions` hay `slots`: lỗi vị trí báo tại ô, người dùng tự xóa. */
export function setFormPatch(block: QuestionBlock, form: SetForm): Partial<QuestionBlock> {
  const fields = readSetFields(block);
  const total = configuredCount(block);
  switch (form) {
    case "FLEXIBLE":
      return { setCount: null, setSize: null, setCountRange: undefined, setSizeRange: undefined, questionCount: total };
    case "FIXED": {
      const setCount = fields.setCountMin ?? 1;
      const setSize = fields.setSizeMin ?? Math.max(total ?? 1, 1);
      return { setCount, setSize, questionCount: setCount * setSize, setCountRange: undefined, setSizeRange: undefined };
    }
    case "RANGED": {
      const count = fields.setCountMin ?? 1;
      const size = fields.setSizeMin ?? Math.max(total ?? SET_SIZE_BOUND.min, SET_SIZE_BOUND.min);
      return {
        setCount: null,
        setSize: null,
        setCountRange: { min: count, max: fields.setCountMax ?? count },
        setSizeRange: { min: size, max: fields.setSizeMax ?? size },
        questionCount: total ?? count * size,
      };
    }
  }
}

/**
 * Bản vá từ ô chùm (`tsa/set-fields`). Cỡ cố định giữ đúng cách ghi của T9 (`setCount`/`setSize` khi cả hai chiều cố định);
 * chùm trong khoảng luôn ghi khoảng, kể cả khi `min = max`, để dạng đã chọn không tự đổi. Ô bỏ trống giữ cận cũ:
 * khoảng không có cận rỗng, ô trống được màn giữ như số gõ dở.
 */
export function setFieldsPatch(block: QuestionBlock, form: SetForm, value: SetFieldsValue): Partial<QuestionBlock> {
  if (form !== "RANGED") return setFieldsToBlockPatch(value);
  const count = block.setCountRange ?? { min: 1, max: 1 };
  const size = block.setSizeRange ?? { min: SET_SIZE_BOUND.min, max: SET_SIZE_BOUND.min };
  return {
    setCount: null,
    setSize: null,
    setCountRange: { min: value.setCountMin ?? count.min, max: value.setCountMax ?? count.max },
    setSizeRange: { min: value.setSizeMin ?? size.min, max: value.setSizeMax ?? size.max },
    questionCount: value.questionCount ?? configuredCount(block),
  };
}

/** Một vị trí câu con của bảng vị trí: điều kiện phủ vị trí đó theo từng chiều. */
export interface PositionCell {
  position: number;
  /** Điều kiện phủ vị trí này; nhiều hơn một là chồng. */
  conditions: readonly ChildCondition[];
  answerType: QuestionType | null;
  difficultyCode: string | null;
  label: string | null;
  nodeIds: readonly string[];
  /** Vị trí vượt cỡ chùm cố định hiện tại. */
  outside: boolean;
}

const covers = (condition: ChildCondition, position: number) => condition.from <= position && position <= condition.to;

/** Bảng vị trí: 1 đến cỡ chùm cố định, kéo dài tới vị trí cuối có điều kiện để thấy điều kiện ngoài cỡ. */
export function positionCells(block: Pick<QuestionBlock, "childConditions" | "setCount" | "setSize">): PositionCell[] {
  const conditions = block.childConditions ?? [];
  const size = configuredSets(block).size ?? 0;
  const last = conditions.reduce((max, condition) => Math.max(max, condition.from, condition.to), size);
  return Array.from({ length: last }, (_, offset) => {
    const position = offset + 1;
    const here = conditions.filter((condition) => covers(condition, position));
    const first = <K extends keyof ChildCondition>(key: K) => here.find((condition) => condition[key] !== undefined)?.[key];
    return {
      position,
      conditions: here,
      answerType: first("answerType") ?? null,
      difficultyCode: first("difficultyCode") ?? null,
      label: first("label") ?? null,
      nodeIds: here.flatMap((condition) => condition.nodeIds),
      outside: position > size,
    };
  });
}

/** Tách dải có chứa `position` để vị trí đó có điều kiện riêng; các vị trí còn lại của dải giữ nguyên điều kiện. */
function isolate(conditions: readonly ChildCondition[], position: number): ChildCondition[] {
  return conditions.flatMap((condition) => {
    if (!covers(condition, position) || condition.from === condition.to) return [condition];
    const parts: ChildCondition[] = [];
    if (condition.from < position) parts.push({ ...condition, to: position - 1 });
    parts.push({ ...condition, from: position, to: position });
    if (position < condition.to) parts.push({ ...condition, from: position + 1 });
    return parts;
  });
}

export type PositionChange =
  | { field: "answerType"; value: QuestionType | null }
  | { field: "difficultyCode"; value: string | null }
  | { field: "label"; value: string | null }
  | { field: "nodeIds"; value: readonly string[] };

const hasContent = (condition: ChildCondition) =>
  condition.answerType !== undefined || condition.difficultyCode !== undefined || condition.nodeIds.length > 0 || condition.label !== undefined;

/** Hình dạng mặc định của dạng theo luật kỳ (`unitShapes`): Một lựa chọn 4 phương án, Đúng/Sai 3 hoặc 4 mệnh đề. */
function shapeOf(type: QuestionType, rules: ExamKindStructureRules | null): ItemShape | undefined {
  const shape = rules?.unitShapes?.[type];
  if (shape?.options?.length) return { optionsIn: shape.options };
  if (shape?.statements?.length) return { statementsIn: shape.statements };
  return undefined;
}

/** Gộp mọi điều kiện ở đúng một vị trí thành một: dạng (kèm hình dạng), độ khó, nhãn đầu tiên, MAPID gộp không trùng. */
function mergeAt(conditions: readonly ChildCondition[], position: number): ChildCondition {
  const merged: ChildCondition = { from: position, to: position, nodeIds: [...new Set(conditions.flatMap((condition) => condition.nodeIds))] };
  const typed = conditions.find((condition) => condition.answerType !== undefined);
  if (typed) {
    merged.answerType = typed.answerType;
    if (typed.itemShape) merged.itemShape = typed.itemShape;
  }
  const difficultyCode = conditions.find((condition) => condition.difficultyCode !== undefined)?.difficultyCode;
  if (difficultyCode !== undefined) merged.difficultyCode = difficultyCode;
  const label = conditions.find((condition) => condition.label !== undefined)?.label;
  if (label !== undefined) merged.label = label;
  return merged;
}

/**
 * Sửa một ô của bảng vị trí. Vị trí nằm trong một dải thì dải được tách; các điều kiện cùng phủ vị trí đó (ví dụ một dải
 * dạng và độ khó cùng một điều kiện chỉ MAPID) gộp thành một điều kiện của vị trí rồi mới sửa, nên ô sửa đúng thứ người
 * dùng thấy. Điều kiện không còn dạng, độ khó, MAPID hay nhãn kỹ năng thì bị bỏ.
 */
export function editPosition(
  conditions: readonly ChildCondition[] | undefined,
  position: number,
  change: PositionChange,
  rules: ExamKindStructureRules | null,
): ChildCondition[] | undefined {
  const split = isolate(conditions ?? [], position);
  const next = mergeAt(split.filter((condition) => covers(condition, position)), position);
  switch (change.field) {
    case "answerType": {
      delete next.answerType;
      delete next.itemShape;
      if (change.value) {
        next.answerType = change.value;
        const shape = shapeOf(change.value, rules);
        if (shape) next.itemShape = shape;
      }
      break;
    }
    case "difficultyCode":
      delete next.difficultyCode;
      if (change.value) next.difficultyCode = change.value;
      break;
    case "label":
      delete next.label;
      if (change.value?.trim()) next.label = change.value;
      break;
    case "nodeIds":
      next.nodeIds = [...change.value];
      break;
  }
  const result = [...split.filter((condition) => !covers(condition, position)), ...(hasContent(next) ? [next] : [])];
  result.sort((a, b) => a.from - b.from || a.to - b.to);
  return result.length > 0 ? result : undefined;
}

/** Xóa mọi điều kiện ở một vị trí (tách dải nếu cần). */
export function removePosition(conditions: readonly ChildCondition[] | undefined, position: number): ChildCondition[] | undefined {
  const result = isolate(conditions ?? [], position).filter((condition) => !covers(condition, position));
  return result.length > 0 ? result : undefined;
}

/** Tổng chỉ đọc ở đầu môn (R-4): số câu theo dạng và theo độ khó, tính từ điều kiện vị trí nhân số chùm. */
export interface ReadingTotals {
  byType: ReadonlyMap<QuestionType, number>;
  byDifficulty: ReadonlyMap<string, number>;
  /** Câu con của dòng chùm cố định chưa có điều kiện dạng / độ khó. */
  untypedChildren: number;
  undifficultChildren: number;
}

export function readingTotals(section: Pick<ExamSection, "blocks">): ReadingTotals {
  const byType = new Map<QuestionType, number>();
  const byDifficulty = new Map<string, number>();
  let untypedChildren = 0;
  let undifficultChildren = 0;
  for (const block of section.blocks) {
    if (block.omitted === true || !isSetBlock(block)) continue;
    const sets = configuredSets(block).count;
    if (sets === null || configuredSets(block).size === null) continue;
    for (const cell of positionCells(block)) {
      if (cell.outside) continue;
      if (cell.answerType) byType.set(cell.answerType, (byType.get(cell.answerType) ?? 0) + sets);
      else untypedChildren += sets;
      if (cell.difficultyCode) byDifficulty.set(cell.difficultyCode, (byDifficulty.get(cell.difficultyCode) ?? 0) + sets);
      else undifficultChildren += sets;
    }
  }
  return { byType, byDifficulty, untypedChildren, undifficultChildren };
}

/** Mã MAPID chưa giải của quy tắc nguồn gắn với dòng (R-6): `pending` mã chờ trên `total` mã của các quy tắc đó. */
export function pendingMapping(section: Pick<ExamSection, "mapidRules">, blockId: string): { pending: number; total: number } | null {
  const rules = (section.mapidRules ?? []).filter((rule) => rule.groupId === blockId && (rule.unresolved?.length ?? 0) > 0);
  if (rules.length === 0) return null;
  const pending = rules.reduce((sum, rule) => sum + rule.unresolved!.length, 0);
  return { pending, total: pending + rules.reduce((sum, rule) => sum + rule.nodeIds.length, 0) };
}

const span = (first: number, last: number) => (first === last ? String(first) : `${first}–${last}`);

/**
 * Dải vị trí 1..size không được đúng một điều kiện phủ, xét theo đầu mút các dải như
 * `KindStructureRuleSet.notCoveredOnce`, nên không phụ thuộc độ lớn của `size`.
 */
export function notCoveredOnce(conditions: readonly ChildCondition[], size: number): string[] {
  const starts = [...new Set([1, size + 1, ...conditions.flatMap((condition) => [condition.from, condition.to + 1])])].sort((a, b) => a - b);
  const wrong: string[] = [];
  let open: number | null = null;
  for (const start of starts) {
    const once = start > size || conditions.filter((condition) => covers(condition, start)).length === 1;
    if (!once && open === null) open = start;
    if (once && open !== null) {
      wrong.push(span(open, start - 1));
      open = null;
    }
  }
  return wrong;
}

export type ReadingRuleCode =
  | "KIND_ANSWER_TYPE_NOT_ALLOWED"
  | "KIND_POINTS_FIXED"
  | "CHILD_CONDITION_SIZE_FIXED"
  | "CHILD_CONDITION_OUT_OF_SET"
  | "CHILD_TYPE_COVERAGE"
  | "CHILD_DIFFICULTY_COVERAGE"
  | "SET_SHAPE_MIXED"
  | "SET_RANGE_INVALID"
  | "SET_TOTAL_UNSPLITTABLE"
  | "ROW_PERCENT_NOT_ALLOWED"
  | "STRUCTURE_FIELD_INVALID";

export interface ReadingIssue extends BlockingIssue {
  code: ReadingRuleCode;
  blockId: string;
  /** Đúng tên trường đích của máy chủ (`KindStructureRuleSet`); màn đặt `data-form-field` cùng tên ở ô tương ứng. */
  field: string;
  /** Vị trí câu con khi lỗi thuộc một điều kiện vị trí. */
  position?: number;
}

const within = (range: CountRange | undefined, bound: CountRange) =>
  range !== undefined && range.min >= bound.min && range.min <= range.max && range.max <= bound.max;

const rangeText = (range: CountRange) => span(range.min, range.max);

/** Cận của khoảng mà lỗi `SET_RANGE_INVALID` chỉ tới: cận trên khi chỉ cận trên vượt giới hạn, còn lại cận dưới. */
export function rangeErrorEnd(range: CountRange | undefined, field: "setCountRange" | "setSizeRange"): "min" | "max" {
  const bound = field === "setCountRange" ? SET_COUNT_BOUND : SET_SIZE_BOUND;
  return range !== undefined && range.min >= bound.min && range.min <= range.max && range.max > bound.max ? "max" : "min";
}

/** Số chùm nguyên k trong khoảng chia được `total` thành k chùm có cỡ trong khoảng (`SetPartition.counts`); `null`: không có. */
export function setPartition(sets: CountRange, size: CountRange, total: number): CountRange | null {
  const min = Math.max(sets.min, Math.ceil(total / size.max));
  const max = Math.min(sets.max, Math.floor(total / size.min));
  return min > max ? null : { min, max };
}

/**
 * Luật lưu của dòng Đọc hiểu TSA trên bản đang soạn, cùng mã, đích và thứ tự với máy chủ: trước hết lỗi của validator
 * (dòng chùm trộn dạng phải để trống dạng câu con, `ExamStructureValidator.validateTypedChildConditions`), rồi
 * `KindStructureRuleSet.section` cho từng dòng: dạng được phép, điểm, điều kiện vị trí, chùm trong khoảng; sau cùng là dòng tỷ lệ.
 */
export function readingIssues(section: ExamSection, rules: ExamKindStructureRules | null): ReadingIssue[] {
  const issues: ReadingIssue[] = [];
  const add = (block: QuestionBlock, code: ReadingRuleCode, field: string, values: Record<string, string | number> = {}, position?: number, messageCode: string = code) =>
    issues.push({
      code,
      sectionId: section.id,
      blockId: block.id,
      field,
      ...(position !== undefined ? { position } : {}),
      message: { key: `reading.errors.${messageCode}`, values },
    });
  const mixed = section.blocks.find((block) => block.childAnswerType && (block.childConditions ?? []).some((condition) => condition.answerType !== undefined));
  if (mixed) add(mixed, "STRUCTURE_FIELD_INVALID", "blocks.childAnswerType", {}, undefined, "CHILD_ANSWER_TYPE_MIXED");
  const allowed = rules?.answerTypes;
  for (const block of section.blocks) {
    if (allowed) {
      if (block.questionType && block.questionType !== "QUESTION_SET" && !allowed.includes(block.questionType)) {
        add(block, "KIND_ANSWER_TYPE_NOT_ALLOWED", "questionType", { type: block.questionType });
      }
      if (block.childAnswerType && !allowed.includes(block.childAnswerType)) {
        add(block, "KIND_ANSWER_TYPE_NOT_ALLOWED", "childAnswerType", { type: block.childAnswerType });
      }
      for (const condition of block.childConditions ?? []) {
        if (condition.answerType && !allowed.includes(condition.answerType)) {
          add(block, "KIND_ANSWER_TYPE_NOT_ALLOWED", "childConditions.answerType", { type: condition.answerType, position: condition.from }, condition.from);
        }
      }
    }
    const points = rules?.pointsPerQuestion;
    if (points !== undefined && block.requiredPointsPerQuestion != null && block.requiredPointsPerQuestion !== points) {
      add(block, "KIND_POINTS_FIXED", "requiredPointsPerQuestion", { points });
    }
    const conditions = block.childConditions ?? [];
    const declared = configuredSets(block);
    if (conditions.length > 0) {
      if (declared.size === null) {
        add(block, "CHILD_CONDITION_SIZE_FIXED", "childConditions");
      } else {
        const size = declared.size;
        const last = conditions.reduce((max, condition) => Math.max(max, condition.from, condition.to), 0);
        if (last > size) add(block, "CHILD_CONDITION_OUT_OF_SET", "setSize", { positions: span(size + 1, last), size });
        if (rules?.childDifficultyFullCoverage) {
          const typed = conditions.filter((condition) => condition.answerType !== undefined);
          const typeGaps = typed.length > 0 ? notCoveredOnce(typed, size) : [];
          if (typeGaps.length > 0) add(block, "CHILD_TYPE_COVERAGE", "childConditions.answerType", { positions: typeGaps.join(", ") });
          const rated = conditions.filter((condition) => condition.difficultyCode !== undefined);
          const rateGaps = rated.length > 0 ? notCoveredOnce(rated, size) : [];
          if (rateGaps.length > 0) add(block, "CHILD_DIFFICULTY_COVERAGE", "childConditions.difficultyCode", { positions: rateGaps.join(", ") });
        }
      }
    }
    if (block.omitted !== true && (block.setCountRange || block.setSizeRange)) {
      if (!isSetBlock(block) || declared.count !== null || declared.size !== null) {
        add(block, "SET_SHAPE_MIXED", "setCountRange");
      } else if (!within(block.setCountRange, SET_COUNT_BOUND)) {
        add(block, "SET_RANGE_INVALID", "setCountRange", { min: SET_COUNT_BOUND.min, max: SET_COUNT_BOUND.max });
      } else if (!within(block.setSizeRange, SET_SIZE_BOUND)) {
        add(block, "SET_RANGE_INVALID", "setSizeRange", { min: SET_SIZE_BOUND.min, max: SET_SIZE_BOUND.max });
      } else {
        const sets = block.setCountRange!;
        const size = block.setSizeRange!;
        const total = configuredCount(block);
        if (total === null || total < 1 || setPartition(sets, size, total) === null) {
          const most = sets.max * size.max;
          const least = sets.min * size.min;
          const reason = total !== null && total > most ? "over" : total !== null && total >= 1 && total < least ? "under" : "gap";
          add(block, "SET_TOTAL_UNSPLITTABLE", "questionCount", {
            reason,
            total: total ?? 0,
            sets: rangeText(sets),
            size: rangeText(size),
            maxSets: sets.max,
            maxSize: size.max,
            minSets: sets.min,
            minSize: size.min,
            most,
            least,
          });
        }
      }
    }
  }
  const percent = section.blocks.find((block) => block.questionPercent !== undefined);
  if (percent) add(percent, "ROW_PERCENT_NOT_ALLOWED", "questionPercent");
  return issues;
}

/** Luật cắm của cặp `TSA:VAN` (D-25): chặn lưu trên bản đang soạn với cùng kết luận như máy chủ. */
export const readingRule: FormBlockingRule = (section, context) => (context.form === "ROWS" ? readingIssues(section, context.rules ?? null) : []);
