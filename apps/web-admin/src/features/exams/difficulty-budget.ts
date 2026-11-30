import { computeAllocation, type MatrixAxes, sum } from "./matrix";
import type { BlockMatrix, ExamSection, QuestionBlock } from "./types";

/** Mã nhập thô của giá trị vượt ngân sách độ khó (R-16). */
export const OVER_BUDGET = "overBudget";
export const DIFFICULTY_FIELD = "DIFFICULTY:";

/** Ngân sách độ khó của một mức (R-16). */
export interface LevelBudget {
  code: string;
  /** Số câu của môn ở mức này; `null`: mức không có trần. */
  cap: number | null;
  /** Tổng các dòng đã khai. */
  allocated: number;
  /** Vượt trần (R-16a); 0 khi không vượt. */
  excess: number;
}

export interface DifficultyBudget {
  levels: LevelBudget[];
  /** Số dòng đã khai độ khó. */
  declaredRows: number;
  /** Mọi dòng đang tính đều khai: tổng phải bằng số của môn (R-16b). */
  complete: boolean;
}

export interface BudgetViolation {
  code: string;
  cap: number;
  allocated: number;
}

/** Số câu từng mức; `null`: bảng không tham gia (chưa khai, tỷ lệ chưa đủ 100%, không tính theo câu). */
function levelCounts(matrix: BlockMatrix | null, count: number, axes: MatrixAxes): number[] | null {
  if (!matrix || (matrix.basis ?? "QUESTION") !== "QUESTION") return null;
  const allocation = computeAllocation({ questionCount: count, matrix }, axes);
  const input = allocation.inputDifficultyTotal;
  if (!(input > 0)) return null;
  if (matrix.unit === "PERCENT" && (!(count > 0) || Math.abs(input - 100) > 1e-6)) return null;
  return allocation.columnTotals;
}

function rowCount(block: QuestionBlock, rows: readonly QuestionBlock[], count: number | null): number {
  if (block.questionCount !== null) return block.questionCount;
  return Math.max(0, (count ?? 0) - sum(rows.map((row) => row.questionCount ?? 0)));
}

/** `count`: số câu của môn (môn nhiều trường hợp: số lớn nhất); `null`: chưa biết. */
export function difficultyBudget(section: Pick<ExamSection, "matrix" | "blocks">, count: number | null, axes: MatrixAxes): DifficultyBudget {
  const rows = section.blocks.filter((block) => block.omitted !== true);
  const rowLevels = rows.map((block) => levelCounts(block.matrix, rowCount(block, rows, count), axes)).filter((levels) => levels !== null);
  const subject = levelCounts(section.matrix, count ?? 0, axes);
  // Môn khai đủ mẫu số: mức trống hoặc 0 là trần 0. Khai thiếu thì mức đó chưa định, không có trần.
  const full = subject !== null && sum(subject) === count;
  const levels = axes.difficulties.map((code, index): LevelBudget => {
    const value = subject?.[index] ?? 0;
    const cap = subject !== null && (full || value > 0) ? value : null;
    const allocated = sum(rowLevels.map((row) => row[index] ?? 0));
    return { code, cap, allocated, excess: cap === null ? 0 : Math.max(0, allocated - cap) };
  });
  return { levels, declaredRows: rowLevels.length, complete: rows.length > 0 && rowLevels.length === rows.length };
}

/** Mức lệch với môn (R-16a, R-16b). */
export function difficultyMismatches(budget: DifficultyBudget): BudgetViolation[] {
  if (budget.declaredRows === 0) return [];
  return budget.levels.flatMap(({ code, cap, allocated, excess }) =>
    cap !== null && (excess > 0 || (budget.complete && allocated !== cap)) ? [{ code, cap, allocated }] : [],
  );
}

/** Mức bị phép sửa làm vượt thêm. Dữ liệu cũ đang vượt vẫn sửa giảm dần được. */
export function budgetViolation(before: DifficultyBudget, after: DifficultyBudget): BudgetViolation | null {
  for (const level of after.levels) {
    const previous = before.levels.find((item) => item.code === level.code)?.excess ?? 0;
    if (level.cap !== null && level.excess > previous) return { code: level.code, cap: level.cap, allocated: level.allocated };
  }
  return null;
}
