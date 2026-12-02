import type { QuestionType } from "@/features/content/types";
import { apportion } from "../../../percentages";
import { configuredCount, resolveCounts } from "../../../row-counts";
import type { BlockMatrix, ExamSection, LayoutMode, MapidRule, MatrixDimensionValue, QuestionBlock } from "../../../types";

/** Thứ tự dòng khi gộp theo dạng (R-3, mẫu `TSA_SUBJECT_TOAN`): Một lựa chọn, Điền đáp án, Đúng/Sai, Kéo thả. */
const TYPE_ORDER: readonly QuestionType[] = ["SINGLE_CHOICE", "SHORT_ANSWER", "TRUE_FALSE", "MATCHING"];

/** Cách thiết lập của Toán TSA; dữ liệu cũ không ghi trường thì đọc từ dòng: có dòng vị trí là "Theo vị trí". */
export function layoutOf(section: Pick<ExamSection, "layoutMode" | "blocks">): LayoutMode {
  return section.layoutMode ?? (section.blocks.some((block) => block.positionRow === true) ? "POSITION" : "CUSTOM");
}

export interface Tally {
  code: string;
  count: number;
}

/** Tổng dẫn xuất từ các dòng vị trí, chỉ đọc (R-3): mỗi dòng góp số câu của nó vào dạng, lớp và độ khó đã khai. */
export interface PositionTotals {
  types: Tally[];
  grades: Tally[];
  difficulties: Tally[];
}

function tally(order: readonly string[], entries: ReadonlyArray<readonly [string, number]>): Tally[] {
  const counts = new Map<string, number>();
  for (const [code, count] of entries) counts.set(code, (counts.get(code) ?? 0) + count);
  const known = order.map((code) => ({ code, count: counts.get(code) ?? 0 }));
  const extra = [...counts.keys()].filter((code) => !order.includes(code)).map((code) => ({ code, count: counts.get(code)! }));
  return [...known, ...extra];
}

function dimension(matrix: BlockMatrix | null, key: "byGrade" | "byDifficulty"): readonly MatrixDimensionValue[] {
  if (!matrix || matrix.unit !== "COUNT") return [];
  return matrix.mode === "COMBINED"
    ? matrix.cells.map((cell) => ({ code: key === "byGrade" ? cell.gradeCode : cell.difficultyCode, value: cell.value }))
    : matrix[key];
}

/** `axes`: thứ tự cột lớp và độ khó của môn; mức không dòng nào chia vẫn có cột với số 0 (lớp 6/15/19/0). */
export function positionTotals(blocks: readonly QuestionBlock[], axes: { grades: readonly string[]; difficulties: readonly string[] }): PositionTotals {
  const rows = blocks.filter((block) => block.omitted !== true);
  const counts = resolveCounts({ questionCount: null, blocks: rows });
  const count = (block: QuestionBlock) => counts.of(block.id) ?? 0;
  return {
    types: tally(TYPE_ORDER, rows.flatMap((block) => (block.questionType ? [[block.questionType, count(block)] as const] : []))),
    grades: tally(axes.grades, rows.flatMap((block) => dimension(block.matrix, "byGrade").map((value) => [value.code, value.value] as const))),
    difficulties: tally(axes.difficulties, rows.flatMap((block) => dimension(block.matrix, "byDifficulty").map((value) => [value.code, value.value] as const))),
  };
}

/** Quy tắc MAPID riêng của một dòng đang có trong môn (nguồn, số lượng, chỉ ở nhóm này). */
export function rowRules(section: Pick<ExamSection, "blocks" | "mapidRules">): MapidRule[] {
  const ids = new Set(section.blocks.map((block) => block.id));
  return (section.mapidRules ?? []).filter((rule) => rule.groupId != null && ids.has(rule.groupId));
}

const subjectRules = (section: Pick<ExamSection, "mapidRules">): MapidRule[] => (section.mapidRules ?? []).filter((rule) => rule.groupId == null);

export interface CustomLayoutPlan {
  kind: "TO_CUSTOM";
  /** Dòng mới theo dạng, chỉ dạng có ít nhất một câu. */
  rows: Array<{ questionType: QuestionType; count: number }>;
  /** Quy tắc của dòng vị trí sẽ bị bỏ; không nâng thành quy tắc môn. */
  droppedRules: MapidRule[];
  section: ExamSection;
}

export interface PositionLayoutPlan {
  kind: "TO_POSITION";
  /** Dòng đang có sẽ bị thay. */
  replacedRows: QuestionBlock[];
  droppedRules: MapidRule[];
  section: ExamSection;
}

export type LayoutPlan = CustomLayoutPlan | PositionLayoutPlan;

export interface CustomLayoutOptions {
  /** Tên dòng mới theo dạng (chuỗi theo ngôn ngữ đang chọn). */
  rowName: (type: QuestionType) => string;
  newId: () => string;
  axes: { grades: readonly string[]; difficulties: readonly string[] };
}

/**
 * "Theo vị trí" → "Tùy chỉnh" (R-3, TSA AC 12, 77): một dòng mỗi dạng có câu, số câu là tổng theo dạng; lớp và độ khó
 * mức môn là tổng tính được, Bắt buộc; quy tắc môn giữ, quy tắc dòng bỏ; mục tiêu giữ.
 */
export function planCustomLayout(section: ExamSection, { rowName, newId, axes }: CustomLayoutOptions): CustomLayoutPlan {
  const totals = positionTotals(section.blocks, axes);
  const rows = totals.types.filter((item) => item.count > 0).map((item) => ({ questionType: item.code as QuestionType, count: item.count }));
  const blocks = rows.map(({ questionType, count }): QuestionBlock => {
    // Hình dạng đáp án (ví dụ Một lựa chọn 4 phương án) lấy theo dòng vị trí đầu tiên cùng dạng.
    const sample = section.blocks.find((block) => block.questionType === questionType && block.omitted !== true);
    return {
      id: newId(),
      name: rowName(questionType),
      questionType,
      questionCount: count,
      setCount: null,
      setSize: null,
      requiredPointsPerQuestion: sample?.requiredPointsPerQuestion ?? 1,
      knowledgeScope: null,
      tagCodes: [],
      matrix: null,
      childAnswerType: null,
      templateGroupCode: null,
      answerTypeLocked: false,
      ...(sample?.itemShape ? { itemShape: sample.itemShape } : {}),
    };
  });
  const declared = (items: Tally[]): MatrixDimensionValue[] => items.filter((item) => item.count > 0).map((item) => ({ code: item.code, value: item.count }));
  const byGrade = declared(totals.grades);
  const byDifficulty = declared(totals.difficulties);
  const matrix: BlockMatrix | null =
    byGrade.length === 0 && byDifficulty.length === 0
      ? null
      : {
          mode: "SEPARATE",
          unit: "COUNT",
          basis: "QUESTION",
          cells: [],
          byGrade,
          byDifficulty,
          gradeEnforcement: "REQUIRED",
          difficultyEnforcement: "REQUIRED",
        };
  return {
    kind: "TO_CUSTOM",
    rows,
    droppedRules: rowRules(section),
    section: { ...section, layoutMode: "CUSTOM", blocks, matrix, mapidRules: subjectRules(section) },
  };
}

/**
 * "Tùy chỉnh" → "Theo vị trí" (R-3, TSA AC 12): nạp lại các dòng vị trí của mẫu cùng quy tắc riêng của chúng, quy tắc
 * môn giữ, lớp và độ khó mức môn bỏ, mục tiêu giữ. `source`: môn Toán "Theo vị trí" của mẫu (ID nút đã giải ở máy chủ).
 * Dòng và quy tắc nạp lại nhận ID mới để không trùng ID còn giữ ở bản nháp hay quy tắc môn.
 */
export function planPositionLayout(section: ExamSection, source: Pick<ExamSection, "blocks" | "mapidRules">, newId: () => string): PositionLayoutPlan {
  const ids = new Map(source.blocks.map((block) => [block.id, newId()]));
  const blocks = source.blocks.map((block) => ({ ...block, id: ids.get(block.id)!, positionRange: null }));
  const reloaded = rowRules(source).map((rule) => ({ ...rule, id: newId(), groupId: ids.get(rule.groupId!)! }));
  return {
    kind: "TO_POSITION",
    replacedRows: section.blocks,
    droppedRules: rowRules(section),
    section: { ...section, layoutMode: "POSITION", blocks, matrix: null, mapidRules: [...subjectRules(section), ...reloaded] },
  };
}

/** Mã chưa giải của một dòng (R-6): `pending` trên `total` mã của các quy tắc riêng của dòng. `null`: dòng không chờ. */
export function pendingMapping(section: Pick<ExamSection, "mapidRules">, blockId: string): { pending: number; total: number } | null {
  const rules = (section.mapidRules ?? []).filter((rule) => rule.groupId === blockId);
  const pending = rules.reduce((sum, rule) => sum + (rule.unresolved?.length ?? 0), 0);
  if (pending === 0) return null;
  return { pending, total: pending + rules.reduce((sum, rule) => sum + rule.nodeIds.length, 0) };
}

export type RowUnit = "COUNT" | "PERCENT";

/** Đơn vị số câu của các dòng Toán tùy chỉnh (D-26): mọi dòng cùng một đơn vị, nên dòng tỷ lệ nào cũng quyết cả môn. */
export function rowUnitOf(section: Pick<ExamSection, "blocks">): RowUnit {
  return section.blocks.some((block) => block.questionPercent !== undefined) ? "PERCENT" : "COUNT";
}

export const isConvertibleRow = (block: QuestionBlock) => block.omitted !== true && block.questionType !== "QUESTION_SET" && block.questionType !== "CLOZE";

/**
 * Đổi đơn vị số câu của các dòng (D-107, Q-T13-1 cách 2): quy đổi giữ số, không hỏi, không xóa. Số câu → tỷ lệ: số chia
 * mục tiêu, làm tròn một chữ số thập phân (20/11/7/2 trên 40 → 50/27,5/17,5/5); tỷ lệ → số câu: phần dư lớn nhất như
 * `row-counts.ts` và máy chủ (60/30/10 % của 10 → 6/3/1). Tổng lệch do làm tròn không bù vào dòng nào: đầu môn báo
 * Thiếu/Vượt. Dòng trống giữ trống. `target`: mục tiêu của môn, phải dương.
 */
export function switchRowUnit(section: ExamSection, unit: RowUnit, target: number): ExamSection {
  if (unit === "PERCENT") {
    const blocks = section.blocks.map((block) => {
      if (!isConvertibleRow(block) || block.questionPercent !== undefined) return block;
      const count = configuredCount(block);
      if (count === null) return block;
      return { ...block, questionCount: null, questionPercent: Math.round((count * 1000) / target) / 10 };
    });
    return { ...section, blocks };
  }
  const rows = section.blocks.filter((block) => isConvertibleRow(block) && block.questionPercent !== undefined);
  const shares = apportion(rows.map((row) => row.questionPercent!), target);
  const counts = new Map(rows.map((block, index) => [block.id, shares[index]!]));
  const blocks = section.blocks.map((block) => {
    const count = counts.get(block.id);
    if (count === undefined) return block;
    const counted = { ...block, questionCount: count };
    delete counted.questionPercent;
    return counted;
  });
  return { ...section, blocks };
}
