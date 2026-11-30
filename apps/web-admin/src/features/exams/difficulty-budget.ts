import { apportionByPercent, type MatrixAxes, sum } from "./matrix";
import type { BlockMatrix, ExamSection, QuestionBlock } from "./types";

/** Mã nhập thô của giá trị vượt ngân sách độ khó (R-16). */
export const OVER_BUDGET = "overBudget";
export const DIFFICULTY_FIELD = "DIFFICULTY:";

/** Ngân sách độ khó của một mức (R-16). */
export interface LevelBudget {
  code: string;
  /** Số câu của môn ở mức này; `null`: mức không có trần. */
  cap: number | null;
  /** Số câu của môn để so bằng (R-16b): mức trống là 0; `null`: môn chưa khai. */
  subject: number | null;
  /** Môn đang khai mức này lớn hơn 0, kể cả tỷ lệ chưa đủ 100%. */
  entered: boolean;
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

/** Giá trị đã nhập theo thứ tự khai báo; rỗng khi bảng không tính theo câu. */
function declaredValues(matrix: BlockMatrix | null): Array<{ code: string; value: number }> {
  if (!matrix || (matrix.basis ?? "QUESTION") !== "QUESTION") return [];
  return matrix.mode === "COMBINED" ? matrix.cells.map((cell) => ({ code: cell.difficultyCode, value: cell.value })) : matrix.byDifficulty;
}

/** Số câu từng mức; `null`: bảng không tham gia (chưa khai, tỷ lệ chưa đủ 100%, không tính theo câu). */
function levelCounts(matrix: BlockMatrix | null, count: number): Map<string, number> | null {
  const declared = declaredValues(matrix);
  const values = declared.map((item) => item.value);
  const input = sum(values);
  if (!(input > 0)) return null;
  const percent = matrix?.unit === "PERCENT";
  if (percent && (!(count > 0) || Math.abs(input - 100) > 1e-6)) return null;
  // Phần dư bằng nhau thì máy chủ cộng cho ô khai trước, nên quy đổi trước khi gộp theo mức.
  const counts = percent ? apportionByPercent(values, count).results : values;
  const levels = new Map<string, number>();
  declared.forEach(({ code }, index) => levels.set(code, (levels.get(code) ?? 0) + counts[index]!));
  return levels;
}

function rowCount(block: QuestionBlock, rows: readonly QuestionBlock[], count: number | null): number {
  if (block.questionCount !== null) return block.questionCount;
  return Math.max(0, (count ?? 0) - sum(rows.map((row) => row.questionCount ?? 0)));
}

/** `count`: số câu của môn (môn nhiều trường hợp: số lớn nhất); `null`: chưa biết. */
export function difficultyBudget(section: Pick<ExamSection, "matrix" | "blocks">, count: number | null, axes: MatrixAxes): DifficultyBudget {
  const rows = section.blocks.filter((block) => block.omitted !== true);
  const rowLevels = rows.map((block) => levelCounts(block.matrix, rowCount(block, rows, count))).filter((levels) => levels !== null);
  const subject = levelCounts(section.matrix, count ?? 0);
  // Môn khai đủ mẫu số: mức trống hoặc 0 là trần 0. Khai thiếu thì mức đó chưa định, không có trần.
  const full = subject !== null && sum([...subject.values()]) === count;
  const entered = new Set(declaredValues(section.matrix).filter((item) => item.value > 0).map((item) => item.code));
  const levels = axes.difficulties.map((code): LevelBudget => {
    const value = subject?.get(code) ?? 0;
    const cap = subject !== null && (full || value > 0) ? value : null;
    const allocated = sum(rowLevels.map((row) => row.get(code) ?? 0));
    return { code, cap, subject: subject && value, entered: entered.has(code), allocated, excess: cap === null ? 0 : Math.max(0, allocated - cap) };
  });
  return { levels, declaredRows: rowLevels.length, complete: rows.length > 0 && rowLevels.length === rows.length };
}

/** Mức lệch với môn (R-16a, R-16b). */
export function difficultyMismatches(budget: DifficultyBudget): BudgetViolation[] {
  if (budget.declaredRows === 0) return [];
  return budget.levels.flatMap(({ code, cap, subject, allocated }) => {
    const required = budget.complete ? subject : cap;
    const wrong = required !== null && (budget.complete ? allocated !== required : allocated > required);
    return wrong ? [{ code, cap: required, allocated }] : [];
  });
}

/** Mức bị phép sửa làm vượt thêm. Dữ liệu cũ đang vượt vẫn sửa giảm dần được. */
export function budgetViolation(before: DifficultyBudget, after: DifficultyBudget): BudgetViolation | null {
  for (const level of after.levels) {
    const previous = before.levels.find((item) => item.code === level.code);
    // Môn bỏ khai một mức các dòng đã chia thì phải bỏ ở dòng trước.
    if (previous?.entered && !level.entered && level.allocated > 0) return { code: level.code, cap: 0, allocated: level.allocated };
    if (level.cap !== null && level.excess > (previous?.excess ?? 0)) return { code: level.code, cap: level.cap, allocated: level.allocated };
  }
  return null;
}
