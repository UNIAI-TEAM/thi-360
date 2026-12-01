import type { QuestionType } from "@/features/content/types";
import { apportion, mixedCounts, percentSum } from "./percentages";
import type { AnswerFormat, AnswerQuota, AnswerQuotaOperator, AnswerQuotas, MatrixUnit } from "./types";

/** Bản TypeScript của `AnswerQuotaRoute`, `AnswerQuotaPlan` và `AnswerTerm` (plan B1); cùng bộ ca `answer-quotas.json`. */

export interface AnswerQuotaRoute {
  /** Có mục "ít nhất" hoặc mục khai tập định dạng. */
  hasTerms: boolean;
  /** Danh sách phải quy đổi bằng `resolveAnswerQuotas`; không thì giữ phép quy đổi số nguyên của `resolveQuotaCounts`. */
  needsNewResolution: boolean;
}

const formatsOf = (item: AnswerQuota): readonly AnswerFormat[] => item.answerFormats ?? [];
const isAtLeast = (item: AnswerQuota): boolean => item.operator === "AT_LEAST";

export function answerQuotaRoute(quotas: AnswerQuotas | null, kindHasRules: boolean): AnswerQuotaRoute {
  const items = quotas?.items ?? [];
  const hasTerms = items.some((item) => isAtLeast(item) || formatsOf(item).length > 0);
  const fractional = kindHasRules && quotas?.unit === "PERCENT" && items.some((item) => !Number.isInteger(item.value));
  return { hasTerms, needsNewResolution: hasTerms || fractional };
}

/** Khóa của mục: mã dạng, kèm tập định dạng xếp theo tên khi có, ví dụ `SHORT_ANSWER{DECIMAL,INTEGER}`. */
export function answerQuotaKey(item: Pick<AnswerQuota, "answerType" | "answerFormats">): string {
  const formats = item.answerFormats ?? [];
  return formats.length === 0 ? item.answerType : `${item.answerType}{${[...formats].sort().join(",")}}`;
}

/** Cùng dạng và tập định dạng giao nhau; tập trống là mọi định dạng. */
function overlap(left: AnswerQuota, right: AnswerQuota): boolean {
  if (left.answerType !== right.answerType) return false;
  const [a, b] = [formatsOf(left), formatsOf(right)];
  return a.length === 0 || b.length === 0 || a.some((format) => b.includes(format));
}

export interface ResolvedAnswerQuota {
  index: number;
  key: string;
  answerType: QuestionType;
  answerFormats: readonly AnswerFormat[];
  operator: AnswerQuotaOperator;
  required: number;
}

export type AnswerQuotaError =
  | { code: "ANSWER_QUOTA_DUPLICATE" }
  | { code: "PERCENT_TOTAL_INVALID" | "ANSWER_QUOTA_TOTAL_MISMATCH"; required: number; available: number };

export interface AnswerQuotaResolution {
  /** Theo thứ tự danh sách; trống khi danh sách sai trước lúc quy đổi. */
  items: ResolvedAnswerQuota[];
  error: AnswerQuotaError | null;
}

export function resolveAnswerQuotas(items: readonly AnswerQuota[], unit: MatrixUnit | null, count: number): AnswerQuotaResolution {
  if (items.some((item, index) => items.slice(index + 1).some((other) => overlap(item, other)))) {
    return { items: [], error: { code: "ANSWER_QUOTA_DUPLICATE" } };
  }
  const values = items.map((item) => item.value);
  const mixed = items.some(isAtLeast);
  const total = (counts: readonly number[]) => counts.reduce((sum, value) => sum + value, 0);
  let required: number[];
  if (unit === "PERCENT") {
    const available = percentSum(items.filter((item) => !isAtLeast(item)).map((item) => item.value));
    const converted = mixed
      ? mixedCounts(items.map((item) => ({ percent: item.value, atLeast: isAtLeast(item) })), count)
      : available === 100
        ? apportion(values, count)
        : null;
    if (converted === null) return { items: [], error: { code: "PERCENT_TOTAL_INVALID", required: 100, available } };
    required = converted;
  } else {
    if (!mixed && total(values) !== count) {
      return { items: [], error: { code: "ANSWER_QUOTA_TOTAL_MISMATCH", required: count, available: total(values) } };
    }
    required = values;
  }
  const available = total(required);
  return {
    items: items.map((item, index) => ({
      index,
      key: answerQuotaKey(item),
      answerType: item.answerType,
      answerFormats: formatsOf(item),
      operator: item.operator ?? "EXACT",
      required: required[index]!,
    })),
    error: mixed && available > count ? { code: "ANSWER_QUOTA_TOTAL_MISMATCH", required: count, available } : null,
  };
}

/** Một câu đánh số có thuộc mục không: đúng dạng, và định dạng nằm trong tập (tập trống nhận mọi định dạng). */
export function answerTermMatches(item: Pick<AnswerQuota, "answerType" | "answerFormats">, unit: { quotaType: QuestionType; format: AnswerFormat | null }): boolean {
  const formats = item.answerFormats ?? [];
  return item.answerType === unit.quotaType && (formats.length === 0 || (unit.format !== null && formats.includes(unit.format)));
}
