import { apportion, percentSum } from "./percentages";
import type { BlockMatrix, ExamSection, QuestionBlock } from "./types";

/**
 * Nơi duy nhất đọc số câu của dòng (plan B5), bản TypeScript của `BlockCounts`. Dòng bỏ qua 0 câu; chùm có số chùm và
 * cỡ chùm lấy tích, chùm khác lấy tổng câu con; dòng tỷ lệ chia mục tiêu khi tổng tỷ lệ là 100 %; dòng không khai số
 * lấy phần còn lại. Ngữ văn giữ cách đếm riêng (`literature-rows.ts`, P-16).
 */

export type RowForm = "COUNT" | "PERCENT" | "REMAINDER";

export interface ResolvedCounts {
  /** Số câu của dòng; `null`: chưa xác định. */
  of: (blockId: string) => number | null;
  /** Tổng mọi dòng; `null` khi có dòng chưa xác định. */
  allocated: number | null;
  form: RowForm;
  /** Tổng tỷ lệ của các dòng tỷ lệ; `null` khi môn không có dòng tỷ lệ. */
  percentTotal: number | null;
}

type CountedSection = Pick<ExamSection, "questionCount" | "blocks">;
type CountedBlock = Pick<QuestionBlock, "questionType" | "questionCount" | "setCount" | "setSize">;

const isSet = (block: Pick<QuestionBlock, "questionType">): boolean => block.questionType === "QUESTION_SET" || block.questionType === "CLOZE";

/** Số câu khai ở dòng, kể cả dòng bỏ qua; `null`: không khai hoặc chùm khai thiếu. Dùng cho ô nhập và chỗ cần cấu hình. */
export function configuredCount(block: CountedBlock): number | null {
  if (isSet(block) && (block.setCount !== null || block.setSize !== null)) {
    return block.setCount === null || block.setSize === null ? null : block.setCount * block.setSize;
  }
  return block.questionCount;
}

/** Số chùm và cỡ chùm khai ở dòng, đúng như đã nhập. */
export function configuredSets(block: Pick<QuestionBlock, "setCount" | "setSize">): { count: number | null; size: number | null } {
  return { count: block.setCount, size: block.setSize };
}

/** Số câu từng dòng trên `countOverride`, bỏ trống thì trên số câu của môn. */
export function resolveCounts(section: CountedSection, countOverride: number | null = null): ResolvedCounts {
  const total = countOverride ?? section.questionCount;
  const active = section.blocks.filter((block) => block.omitted !== true);
  const formOf = (block: QuestionBlock): RowForm =>
    isSet(block) ? "COUNT" : block.questionPercent != null ? "PERCENT" : block.questionCount !== null ? "COUNT" : "REMAINDER";
  const percentRows = active.filter((block) => formOf(block) === "PERCENT");
  const remainderRows = active.filter((block) => formOf(block) === "REMAINDER");
  const percentTotal = percentRows.length > 0 ? percentSum(percentRows.map((block) => block.questionPercent!)) : null;
  const shares = percentTotal === 100 && total !== null ? apportion(percentRows.map((block) => block.questionPercent!), total) : null;

  const remainder = (): number | null => {
    if (total === null || remainderRows.length !== 1) return null;
    let left = total;
    for (const block of active) {
      if (block === remainderRows[0]) continue;
      const count = configuredCount(block);
      if (count === null) return null;
      left -= count;
    }
    return left < 0 ? null : left;
  };

  const countOf = (block: QuestionBlock): number | null => {
    if (block.omitted === true) return 0;
    const form = formOf(block);
    if (form === "PERCENT") return shares?.[percentRows.indexOf(block)] ?? null;
    return form === "REMAINDER" ? remainder() : configuredCount(block);
  };
  const values = section.blocks.map(countOf);
  const counts = new Map(section.blocks.map((block, index) => [block.id, values[index]!] as const));
  return {
    of: (blockId) => counts.get(blockId) ?? null,
    allocated: values.includes(null) ? null : values.reduce<number>((sum, count) => sum + (count ?? 0), 0),
    form: percentRows.length > 0 ? "PERCENT" : remainderRows.length > 0 ? "REMAINDER" : "COUNT",
    percentTotal,
  };
}

/** Nhóm lấy phần còn lại của môn theo cách đếm của màn cấu trúc; chùm khai thiếu số chùm hay cỡ không phải nhóm này. */
export function takesRemainder(block: QuestionBlock): boolean {
  if (block.questionPercent !== undefined || configuredCount(block) !== null) return false;
  const { count, size } = configuredSets(block);
  return !isSet(block) || (count === null && size === null);
}

export type MatrixEditorBlock = Omit<QuestionBlock, "matrix" | "questionCount"> & { matrix: BlockMatrix; questionCount: number | null };

/** Ma trận dòng: mẫu số là số câu đã giải của dòng (`null`: chưa xác định); dòng tạm bỏ qua giữ số đã khai. */
export function rowMatrixBlock(block: QuestionBlock, matrix: BlockMatrix, counts: ResolvedCounts): MatrixEditorBlock {
  return { ...block, matrix, questionCount: block.omitted === true ? configuredCount(block) : counts.of(block.id) };
}

/** Ma trận môn: mẫu số là số câu của môn. */
export function subjectMatrixBlock(block: QuestionBlock, matrix: BlockMatrix, sectionCount: number | null): MatrixEditorBlock {
  return { ...block, matrix, questionCount: sectionCount };
}
