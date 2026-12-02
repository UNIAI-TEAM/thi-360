import type { MatrixAxes } from "../../../matrix";
import { apportion, percentSum } from "../../../percentages";
import { resolveCounts } from "../../../row-counts";
import type { BlockMatrix, ExamSection, MatrixDimensionValue, MatrixUnit } from "../../../types";
import { parseTenthPercent } from "../../percent";
import { type R16Breach, sectionBreaches } from "./r16-gate";

/**
 * Vùng soạn đơn vị ma trận (R-3 "Nhập theo tỷ lệ", D-22, B9 W12): bản nháp riêng của một ma trận lớp × độ khó, mức
 * môn hoặc mức dòng. Bản đang soạn của bước chỉ đổi khi Áp dụng đạt mọi phép kiểm, kể cả hai phép kiểm R-16.
 */

export type MatrixTarget = { kind: "SUBJECT" } | { kind: "ROW"; blockId: string };
export type MatrixDimension = "GRADE" | "DIFFICULTY";

export interface MatrixUnitDraft {
  target: MatrixTarget;
  /** Đơn vị mới; vùng mở trống theo đơn vị này. */
  unit: MatrixUnit;
  /** Chữ đã gõ theo mã mức; ô không gõ không có khóa. */
  grades: Readonly<Record<string, string>>;
  difficulties: Readonly<Record<string, string>>;
}

export type CellProblem = "format" | "decimals" | "range";

export interface DraftCell {
  code: string;
  text: string;
  /** `null`: ô trống hoặc gõ sai. */
  value: number | null;
  problem: CellProblem | null;
  /** Số câu sau quy đổi; `null`: chưa quy đổi được (tỷ lệ chưa đủ 100 %, chưa có mẫu số, ô sai). */
  converted: number | null;
}

export interface DraftDimension {
  dimension: MatrixDimension;
  cells: DraftCell[];
  /** Tổng số đã gõ hợp lệ. */
  entered: number;
  /** Tỷ lệ đã gõ mà tổng khác 100 %: lỗi tại chiều, chặn Áp dụng. */
  percentTotalInvalid: boolean;
}

export interface DraftReading {
  /** Mẫu số: mục tiêu môn cho ma trận môn, số câu sau quy đổi của dòng cho ma trận dòng; `null` khi chưa biết. */
  denominator: number | null;
  dimensions: [DraftDimension, DraftDimension];
  /** Ma trận sẽ thay vào bản đang soạn; `null` khi không chiều nào có số. */
  matrix: BlockMatrix | null;
  /** Mức R-16 không đạt, kèm các dòng đã chia mức đó. */
  breaches: Array<R16Breach & { blockIds: string[] }>;
  canApply: boolean;
}

export function currentMatrix(section: ExamSection, target: MatrixTarget): BlockMatrix | null {
  return target.kind === "SUBJECT" ? section.matrix : (section.blocks.find((block) => block.id === target.blockId)?.matrix ?? null);
}

/** Mở vùng soạn sau hộp xác nhận: đơn vị đảo, mọi ô trống. */
export function openDraft(section: ExamSection, target: MatrixTarget): MatrixUnitDraft {
  const unit = currentMatrix(section, target)?.unit === "PERCENT" ? "COUNT" : "PERCENT";
  return { target, unit, grades: {}, difficulties: {} };
}

export function typeCell(draft: MatrixUnitDraft, dimension: MatrixDimension, code: string, text: string): MatrixUnitDraft {
  const key = dimension === "GRADE" ? "grades" : "difficulties";
  const next = { ...draft[key] };
  if (text.trim() === "") delete next[code];
  else next[code] = text;
  return { ...draft, [key]: next };
}

const INTEGER = /^\d+$/;

function parseCell(text: string, unit: MatrixUnit): { value: number | null; problem: CellProblem | null } {
  if (unit === "PERCENT") {
    const parsed = parseTenthPercent(text);
    return parsed.ok ? { value: parsed.value, problem: null } : { value: null, problem: parsed.reason };
  }
  const trimmed = text.trim();
  return INTEGER.test(trimmed) ? { value: Number(trimmed), problem: null } : { value: null, problem: "format" };
}

function readDimension(dimension: MatrixDimension, codes: readonly string[], texts: Readonly<Record<string, string>>, unit: MatrixUnit, denominator: number | null): DraftDimension {
  const typed = codes.filter((code) => texts[code] !== undefined).map((code) => ({ code, text: texts[code]!, ...parseCell(texts[code]!, unit) }));
  const valid = typed.every((cell) => cell.problem === null);
  const values = typed.map((cell) => cell.value ?? 0);
  const percent = unit === "PERCENT";
  const total = percent ? percentSum(values) : values.reduce((sum, value) => sum + value, 0);
  const percentTotalInvalid = percent && valid && typed.length > 0 && total !== 100;
  const converted = !valid ? null : percent ? (percentTotalInvalid || denominator === null || denominator <= 0 ? null : apportion(values, denominator)) : values;
  const cells = codes.map((code): DraftCell => {
    const index = typed.findIndex((cell) => cell.code === code);
    if (index < 0) return { code, text: "", value: null, problem: null, converted: null };
    const cell = typed[index]!;
    return { code, text: cell.text, value: cell.value, problem: cell.problem, converted: converted?.[index] ?? null };
  });
  return { dimension, cells, entered: total, percentTotalInvalid };
}

function buildMatrix(base: BlockMatrix | null, unit: MatrixUnit, grades: DraftDimension, difficulties: DraftDimension): BlockMatrix | null {
  const values = (dimension: DraftDimension): MatrixDimensionValue[] =>
    dimension.cells.flatMap((cell) => (cell.value === null ? [] : [{ code: cell.code, value: cell.value }]));
  const byGrade = values(grades);
  const byDifficulty = values(difficulties);
  if (byGrade.length === 0 && byDifficulty.length === 0) return null;
  return {
    mode: "SEPARATE",
    cells: [],
    gradeEnforcement: base?.gradeEnforcement ?? "REQUIRED",
    difficultyEnforcement: base?.difficultyEnforcement ?? "REQUIRED",
    basis: base?.basis ?? "QUESTION",
    ...(base?.byCompetency ? { byCompetency: base.byCompetency } : {}),
    unit,
    byGrade,
    byDifficulty,
  };
}

export function withMatrix(section: ExamSection, target: MatrixTarget, matrix: BlockMatrix | null): ExamSection {
  if (target.kind === "SUBJECT") return { ...section, matrix };
  return { ...section, blocks: section.blocks.map((block) => (block.id === target.blockId ? { ...block, matrix } : block)) };
}

/** Mẫu số của ma trận đích: mục tiêu của môn hoặc số câu sau quy đổi của dòng. */
export function targetDenominator(section: ExamSection, target: MatrixTarget, count: number | null): number | null {
  return target.kind === "SUBJECT" ? count : resolveCounts(section, count).of(target.blockId);
}

/** `count`: mục tiêu của môn (môn nhiều trường hợp: số lớn nhất). */
export function readDraft(draft: MatrixUnitDraft, section: ExamSection, count: number | null, axes: MatrixAxes): DraftReading {
  const denominator = targetDenominator(section, draft.target, count);
  const grades = readDimension("GRADE", axes.grades, draft.grades, draft.unit, denominator);
  const difficulties = readDimension("DIFFICULTY", axes.difficulties, draft.difficulties, draft.unit, denominator);
  const matrix = buildMatrix(currentMatrix(section, draft.target), draft.unit, grades, difficulties);
  const applied = withMatrix(section, draft.target, matrix);
  const after = resolveCounts(applied, count);
  const breaches = sectionBreaches({ section, count }, { section: applied, count }).map((breach) => ({
    ...breach,
    blockIds: applied.blocks
      .filter((block) => block.omitted !== true && takes(block.matrix, after.of(block.id), breach.difficultyCode))
      .map((block) => block.id),
  }));
  const hasDenominator = denominator !== null && denominator > 0;
  const cellsValid = [grades, difficulties].every((dimension) => !dimension.percentTotalInvalid && dimension.cells.every((cell) => cell.problem === null));
  return { denominator, dimensions: [grades, difficulties], matrix, breaches, canApply: hasDenominator && cellsValid && breaches.length === 0 };
}

function takes(matrix: BlockMatrix | null, count: number | null, code: string): boolean {
  if (!matrix || (matrix.basis ?? "QUESTION") !== "QUESTION") return false;
  const values = matrix.mode === "COMBINED" ? matrix.cells.map((cell) => ({ code: cell.difficultyCode, value: cell.value })) : matrix.byDifficulty;
  if (matrix.unit !== "PERCENT") return values.some((item) => item.code === code && item.value > 0);
  if (count === null || percentSum(values.map((item) => item.value)) !== 100) return false;
  const counts = apportion(values.map((item) => item.value), count);
  return values.some((item, index) => item.code === code && counts[index]! > 0);
}

/** Áp dụng: thay ma trận đích bằng ma trận của bản nháp. Chỉ gọi khi `reading.canApply`. */
export function applyDraft(section: ExamSection, draft: MatrixUnitDraft, reading: DraftReading): ExamSection {
  if (!reading.canApply) throw new Error("matrix unit draft does not pass its checks");
  return withMatrix(section, draft.target, reading.matrix);
}
