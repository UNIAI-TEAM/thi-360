import type { QuestionType } from "@/features/content/types";
import { answerQuotaRoute, resolveAnswerQuotas } from "../../../answer-quota-plan";
import { ceilPercent, percentSum } from "../../../percentages";
import type { AnswerFormat, AnswerQuota, AnswerQuotaOperator, AnswerQuotas, ExamKindStructureRules, ExamSection, MatrixUnit } from "../../../types";
import type { BlockingIssue, FormBlockingRule } from "../../blocking";
import { parseTenthPercent } from "../../percent";

/**
 * Luật lưu của danh sách chỉ tiêu dạng ở năm cặp TSA (D-127), cùng mã, đích và thứ tự với máy chủ:
 * `ExamStructureValidator.validateAnswerQuotas` (giá trị từng mục) rồi `KindStructureRuleSet.answerQuotas`
 * (dạng được phép, quy đổi danh sách, mục câu số của môn có `numericAnswerMin`).
 */

export const ANSWER_QUOTAS_FIELD = "answerQuotas";
export const NUMERIC_FORMATS: readonly AnswerFormat[] = ["INTEGER", "DECIMAL", "FRACTION"];

export type AnswerQuotaRuleCode =
  | "STRUCTURE_FIELD_INVALID"
  | "KIND_ANSWER_TYPE_NOT_ALLOWED"
  | "ANSWER_QUOTA_DUPLICATE"
  | "PERCENT_TOTAL_INVALID"
  | "ANSWER_QUOTA_TOTAL_MISMATCH"
  | "NUMERIC_ANSWER_REQUIRED";

export interface AnswerQuotaIssue extends BlockingIssue {
  code: AnswerQuotaRuleCode;
  blockId: null;
  field: typeof ANSWER_QUOTAS_FIELD;
  /** Mục gây lỗi khi lỗi thuộc một mục (giá trị, dạng). */
  index?: number;
}

const tenths = (value: number) => Math.abs(Math.round(value * 10) - value * 10) < 1e-9;

/** Lỗi giá trị của một mục như validator của máy chủ; `null`: hợp lệ. */
function valueProblem(value: number, unit: MatrixUnit): "negative" | "percent" | "integer" | "zero" | null {
  if (value < 0) return "negative";
  if (unit === "PERCENT") return value > 100 || !tenths(value) ? "percent" : null;
  if (!Number.isInteger(value)) return "integer";
  return value === 0 ? "zero" : null;
}

/** Mục "Điền định lượng" (R-5): Trả lời ngắn, Ít nhất, tập định dạng không trống chỉ gồm định dạng số. */
export function isNumericTerm(item: Pick<AnswerQuota, "answerType" | "operator" | "answerFormats">): boolean {
  const formats = item.answerFormats ?? [];
  return item.answerType === "SHORT_ANSWER" && item.operator === "AT_LEAST" && formats.length > 0 && formats.every((format) => NUMERIC_FORMATS.includes(format));
}

function isNumericItem(item: AnswerQuota, unit: MatrixUnit, count: number | null, minimum: number): boolean {
  if (!isNumericTerm(item)) return false;
  if (unit === "PERCENT" && count === null) return item.value > 0;
  return (unit === "PERCENT" ? ceilPercent(item.value, count ?? 0) : item.value) >= minimum;
}

/** Danh sách chỉ có mục "Đúng" nguyên, kiểm như hôm nay không qua bảng quy đổi mới (D-49). */
function exactError(quotas: AnswerQuotas, count: number | null): { code: AnswerQuotaRuleCode; values: Record<string, string | number> } | null {
  const types = new Set(quotas.items.map((item) => item.answerType));
  if (types.size !== quotas.items.length) return { code: "ANSWER_QUOTA_DUPLICATE", values: {} };
  const values = quotas.items.map((item) => item.value);
  if (quotas.unit === "PERCENT") {
    const sum = percentSum(values);
    return sum === 100 ? null : { code: "PERCENT_TOTAL_INVALID", values: { required: 100, available: sum } };
  }
  const sum = values.reduce((total, value) => total + value, 0);
  return count === null || sum === count ? null : { code: "ANSWER_QUOTA_TOTAL_MISMATCH", values: { required: count, available: sum } };
}

/** `count`: số câu của môn (`null` khi chưa đặt; máy chủ khi đó bỏ qua lỗi tổng vượt). */
export function answerQuotaIssues(section: Pick<ExamSection, "id" | "subjectCode" | "answerQuotas">, rules: ExamKindStructureRules | null, count: number | null): AnswerQuotaIssue[] {
  const quotas = section.answerQuotas;
  const items = quotas?.items ?? [];
  const issue = (code: AnswerQuotaRuleCode, values: Record<string, string | number> = {}, index?: number): AnswerQuotaIssue[] => [
    { code, sectionId: section.id, blockId: null, field: ANSWER_QUOTAS_FIELD, ...(index !== undefined ? { index } : {}), message: { key: `science.quotas.errors.${code}`, values } },
  ];
  if (quotas) {
    for (const [index, item] of items.entries()) {
      const problem = valueProblem(item.value, quotas.unit);
      if (problem) return issue("STRUCTURE_FIELD_INVALID", { problem }, index);
    }
  }
  const allowed = rules?.answerTypes ?? [];
  for (const [index, item] of items.entries()) {
    if (!allowed.includes(item.answerType)) return issue("KIND_ANSWER_TYPE_NOT_ALLOWED", { type: item.answerType }, index);
  }
  if (quotas && items.length > 0) {
    if (answerQuotaRoute(quotas, true).needsNewResolution) {
      const { error } = resolveAnswerQuotas(items, quotas.unit, count ?? 0);
      if (error && !(count === null && error.code === "ANSWER_QUOTA_TOTAL_MISMATCH")) {
        return issue(error.code, error.code === "ANSWER_QUOTA_DUPLICATE" ? {} : { required: error.required, available: error.available });
      }
    } else {
      const error = exactError(quotas, count);
      if (error) return issue(error.code, error.values);
    }
  }
  const minimum = rules?.sections?.[section.subjectCode]?.numericAnswerMin;
  if (minimum != null && !items.some((item) => isNumericItem(item, quotas!.unit, count, minimum))) {
    return issue("NUMERIC_ANSWER_REQUIRED", { minimum });
  }
  return [];
}

/** Luật cắm của cả năm cặp TSA (D-127). */
export const answerQuotaRule: FormBlockingRule = (section, context) =>
  context.form === "ROWS" ? answerQuotaIssues(section, context.rules ?? null, section.questionCount) : [];

/** Ô giá trị của một mục: số nguyên với Số câu, tỷ lệ 0–100 tối đa một chữ số thập phân với Tỷ lệ % (B9 W3). */
export type ValueReading = { ok: true; value: number } | { ok: false; reason: "empty" | "format" | "decimals" | "range" };

const INTEGER = /^\d+$/;

export function readValue(text: string, unit: MatrixUnit): ValueReading {
  const trimmed = text.trim();
  if (trimmed === "") return { ok: false, reason: "empty" };
  if (unit === "PERCENT") return parseTenthPercent(trimmed);
  return INTEGER.test(trimmed) ? { ok: true, value: Number(trimmed) } : { ok: false, reason: "format" };
}

/** Mục mới của danh sách: dạng đầu tiên chưa có mục, "Đúng", giá trị trống được giữ bằng số gõ dở của màn. */
export function newItem(items: readonly AnswerQuota[], types: readonly QuestionType[]): AnswerQuota {
  const used = new Set(items.map((item) => item.answerType));
  return { answerType: types.find((type) => !used.has(type)) ?? types[0]!, value: 0, operator: "EXACT" };
}

export function withItems(section: ExamSection, items: AnswerQuota[], unit: MatrixUnit): ExamSection {
  return { ...section, answerQuotas: items.length === 0 ? null : { unit, items } };
}

/** Đổi dạng: tập định dạng chỉ có ý nghĩa với Trả lời ngắn nên bỏ khi chuyển sang dạng khác. */
export function withType(item: AnswerQuota, answerType: QuestionType): AnswerQuota {
  const next: AnswerQuota = { ...item, answerType };
  if (answerType !== "SHORT_ANSWER") delete next.answerFormats;
  return next;
}

export function withFormats(item: AnswerQuota, formats: readonly AnswerFormat[]): AnswerQuota {
  const next: AnswerQuota = { ...item };
  if (formats.length === 0) delete next.answerFormats;
  else next.answerFormats = [...formats];
  return next;
}

/** Bản nháp riêng của vùng soạn đổi đơn vị danh sách (P10-4): chỉ ghi vào bản đang soạn khi Áp dụng. */
export interface AnswerQuotaUnitDraft {
  unit: MatrixUnit;
  items: Array<{ answerType: QuestionType; answerFormats: AnswerFormat[]; operator: AnswerQuotaOperator; value: number | null }>;
}

/** Mở vùng soạn: dạng, tập định dạng, toán tử giữ; vùng giá trị trống theo đơn vị mới. */
export function openUnitDraft(quotas: AnswerQuotas): AnswerQuotaUnitDraft {
  return {
    unit: quotas.unit === "PERCENT" ? "COUNT" : "PERCENT",
    items: quotas.items.map((item) => ({ answerType: item.answerType, answerFormats: [...(item.answerFormats ?? [])], operator: item.operator ?? "EXACT", value: null })),
  };
}

const draftItems = (draft: AnswerQuotaUnitDraft, values: readonly number[]): AnswerQuota[] =>
  draft.items.map((item, index) => ({
    answerType: item.answerType,
    value: values[index]!,
    operator: item.operator,
    ...(item.answerFormats.length > 0 ? { answerFormats: [...item.answerFormats] } : {}),
  }));

export interface UnitDraftReading {
  /** Số câu sau quy đổi của từng mục; `null` khi chưa tính được. */
  converted: Array<number | null>;
  issue: AnswerQuotaIssue | null;
  canApply: boolean;
}

/** Đọc bản nháp trên bản đang soạn: Áp dụng chỉ khi mọi ô có số và luật danh sách đạt, cùng ca `save-rules.json`. */
export function readUnitDraft(draft: AnswerQuotaUnitDraft, section: ExamSection, rules: ExamKindStructureRules | null, count: number | null): UnitDraftReading {
  const values = draft.items.map((item) => item.value);
  if (values.some((value) => value === null)) return { converted: values.map(() => null), issue: null, canApply: false };
  const items = draftItems(draft, values as number[]);
  const issue = answerQuotaIssues({ ...section, answerQuotas: { unit: draft.unit, items } }, rules, count)[0] ?? null;
  const resolved = count === null ? null : resolveAnswerQuotas(items, draft.unit, count);
  const converted = items.map((item, index) => (draft.unit === "COUNT" ? item.value : resolved?.error === null ? (resolved.items[index]?.required ?? null) : null));
  return { converted, issue, canApply: issue === null };
}

/** Áp dụng: đổi `unit` và `items` một lần; trả bản cũ khi bản nháp chưa đạt. */
export function applyUnitDraft(section: ExamSection, draft: AnswerQuotaUnitDraft, rules: ExamKindStructureRules | null, count: number | null): ExamSection {
  if (!readUnitDraft(draft, section, rules, count).canApply) return section;
  return { ...section, answerQuotas: { unit: draft.unit, items: draftItems(draft, draft.items.map((item) => item.value!)) } };
}
