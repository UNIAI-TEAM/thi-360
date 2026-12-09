import { isAllOmittedPart } from "./omitted-part";
import { configuredCount, configuredSets, resolveCounts } from "./row-counts";
import { allocateSubjectCounts } from "./subject-choice";
import type {
  BlockMatrix,
  ExamPart,
  ExamSection,
  ExamTiming,
  MatrixDimensionValue,
  MatrixMode,
  MatrixUnit,
  QuestionBlock,
} from "./types";

/** Trục của ma trận: mã khối lớp (dòng) và mã độ khó (cột) theo thứ tự hiển thị của danh mục. */
export interface MatrixAxes {
  grades: readonly string[];
  difficulties: readonly string[];
}

export interface Apportionment {
  /** Số câu lý thuyết theo tỷ lệ (`tỷ lệ × số câu / 100`). */
  theoretical: number[];
  /** Số câu nguyên cuối cùng. */
  results: number[];
  /** Ô được cộng một câu từ phần còn thiếu. */
  bonus: boolean[];
  /** Tổng phần nguyên trước khi phân phần còn thiếu. */
  floorTotal: number;
  /** Số câu còn thiếu sau khi lấy phần nguyên. */
  missing: number;
}

const EPSILON = 1e-9;

function roundPrecision(value: number): number {
  return Math.round(value * 1e9) / 1e9;
}

export function sum(values: readonly number[]): number {
  return values.reduce((total, value) => total + value, 0);
}

export function apportionByPercent(percents: readonly number[], total: number): Apportionment {
  const theoretical = percents.map((percent) => roundPrecision((percent * total) / 100));
  const floors = theoretical.map((value) => Math.floor(value + EPSILON));
  const floorTotal = sum(floors);
  const target = Math.round(sum(theoretical));
  const missing = Math.max(0, target - floorTotal);
  const ranked = theoretical
    .map((value, index) => ({ index, fraction: roundPrecision(value - floors[index]!) }))
    .sort((a, b) => b.fraction - a.fraction || a.index - b.index);
  const bonus = percents.map(() => false);
  for (let k = 0; k < Math.min(missing, ranked.length); k += 1) bonus[ranked[k]!.index] = true;
  return {
    theoretical,
    results: floors.map((value, index) => value + (bonus[index] ? 1 : 0)),
    bonus,
    floorTotal,
    missing,
  };
}

/** Chia đều `total` cho `parts` mục theo cùng quy tắc (50 câu, 3 môn: 17–17–16). */
export function splitEvenly(total: number, parts: number): number[] {
  if (parts <= 0) return [];
  return apportionByPercent(Array.from({ length: parts }, () => 100 / parts), total).results;
}

/** Đổi số câu sang tỷ lệ % nguyên có tổng 100 (cùng quy tắc phần dư lớn nhất). */
export function countsToPercents(counts: readonly number[], blockCount: number): number[] {
  if (blockCount <= 0) return counts.map(() => 0);
  return apportionByPercent(
    counts.map((count) => (count * 100) / blockCount),
    100,
  ).results;
}


/** Lưới giá trị đã nhập của chế độ kết hợp: dòng là khối lớp, cột là độ khó. Ô không có trong `cells` là 0. */
export function combinedGrid(matrix: BlockMatrix, axes: MatrixAxes): number[][] {
  return axes.grades.map((grade) =>
    axes.difficulties.map(
      (difficulty) =>
        matrix.cells.find((cell) => cell.gradeCode === grade && cell.difficultyCode === difficulty)?.value ?? 0,
    ),
  );
}

export function gridToCells(grid: readonly (readonly number[])[], axes: MatrixAxes): BlockMatrix["cells"] {
  return axes.grades.flatMap((gradeCode, row) =>
    axes.difficulties.map((difficultyCode, column) => ({ gradeCode, difficultyCode, value: grid[row]?.[column] ?? 0 })),
  );
}

export function dimensionValues(values: readonly MatrixDimensionValue[], codes: readonly string[]): number[] {
  return codes.map((code) => values.find((item) => item.code === code)?.value ?? 0);
}

export function toDimension(values: readonly number[], codes: readonly string[]): MatrixDimensionValue[] {
  return codes.map((code, index) => ({ code, value: values[index] ?? 0 }));
}

export function emptyMatrix(): BlockMatrix {
  return { mode: "COMBINED", unit: "COUNT", cells: [], byGrade: [], byDifficulty: [] };
}

function rowTotals(grid: readonly (readonly number[])[]): number[] {
  return grid.map((row) => sum(row));
}

function columnTotals(grid: readonly (readonly number[])[], columns: number): number[] {
  return Array.from({ length: columns }, (_, column) => sum(grid.map((row) => row[column] ?? 0)));
}

function chunk(values: readonly number[], size: number): number[][] {
  const rows: number[][] = [];
  if (size <= 0) return rows;
  for (let index = 0; index < values.length; index += size) rows.push(values.slice(index, index + size));
  return rows;
}

/** Phân bổ của một khối sau quy đổi: số câu nguyên làm căn cứ sinh đề. */
interface BlockAllocation {
  mode: MatrixMode;
  unit: MatrixUnit;
  /** Chế độ kết hợp: số câu theo ô (dòng khối lớp, cột độ khó). Chế độ riêng: `null`. */
  grid: number[][] | null;
  /** Chế độ kết hợp nhập theo %: quy đổi theo thứ tự ô (hết dòng này sang dòng sau). */
  gridConversion: Apportionment | null;
  /** Chế độ riêng: số câu theo khối lớp và theo độ khó. */
  byGrade: number[];
  byDifficulty: number[];
  gradeConversion: Apportionment | null;
  difficultyConversion: Apportionment | null;
  /** Tổng số câu sau quy đổi theo dòng/cột (kết hợp) hoặc theo từng chiều (riêng). */
  rowTotals: number[];
  columnTotals: number[];
  /** Tổng giá trị đã nhập (số câu hoặc %), theo dòng/cột và toàn bảng. */
  inputRowTotals: number[];
  inputColumnTotals: number[];
  /** Kết hợp: tổng ô. Riêng: tổng theo khối lớp và theo độ khó. */
  inputTotal: number;
  inputGradeTotal: number;
  inputDifficultyTotal: number;
  /** Kết hợp: tổng số câu sau quy đổi. Riêng: tổng theo khối lớp (chiều độ khó có `difficultyTotal`). */
  total: number;
  gradeTotal: number;
  difficultyTotal: number;
  competency: {
    codes: string[];
    input: number[];
    counts: number[];
    conversion: Apportionment | null;
    inputTotal: number;
    total: number;
  } | null;
}

/** Khối có dùng chiều năng lực: `byCompetency` có ít nhất một mã. */
export function hasCompetencyDimension(matrix: BlockMatrix): boolean {
  return (matrix.byCompetency?.length ?? 0) > 0;
}

function competencyAllocation(matrix: BlockMatrix, questionCount: number | null): BlockAllocation["competency"] {
  if (!hasCompetencyDimension(matrix)) return null;
  const values = matrix.byCompetency ?? [];
  const input = values.map((item) => item.value);
  const percent = matrix.unit === "PERCENT";
  const conversion = percent && questionCount !== null ? apportionByPercent(input, questionCount) : null;
  const counts = conversion ? conversion.results : percent ? input.map(() => 0) : input;
  return {
    codes: values.map((item) => item.code),
    input,
    counts,
    conversion,
    inputTotal: sum(input),
    total: sum(counts),
  };
}

export function isSetBlock(block: Pick<QuestionBlock, "questionType">): boolean {
  return block.questionType === "QUESTION_SET" || block.questionType === "CLOZE";
}

export function isFlexibleSet(block: Pick<QuestionBlock, "questionType" | "setCount" | "setSize">): boolean {
  const { count, size } = configuredSets(block);
  return block.questionType === "QUESTION_SET" && count === null && size === null;
}

/** Thứ tự chia phần dư khi hòa: theo trục hiển thị, hoặc theo thứ tự lưu như máy chủ và ngân sách độ khó (TSA, spike S2). */
export type MatrixOrder = "axes" | "stored";

/** Vị trí trên trục theo thứ tự lưu; mã không lưu đứng sau, mã ngoài trục bỏ qua (màn không vẽ ô đó). */
function storedPositions<T>(items: readonly T[], codes: readonly string[], codeOf: (item: T) => string): number[] {
  const stored = items.map((item) => codes.indexOf(codeOf(item))).filter((index, at, all) => index >= 0 && all.indexOf(index) === at);
  return [...stored, ...codes.map((_, index) => index).filter((index) => !stored.includes(index))];
}

/** Chia theo `positions` (bỏ trống: thứ tự trục) rồi trả kết quả về thứ tự trục. */
function apportionInOrder(values: readonly number[], positions: readonly number[] | null, total: number): Apportionment {
  if (!positions) return apportionByPercent(values, total);
  const split = apportionByPercent(positions.map((index) => values[index]!), total);
  const back = <T>(items: readonly T[]) => values.map((_, index) => items[positions.indexOf(index)]!);
  return { ...split, theoretical: back(split.theoretical), results: back(split.results), bonus: back(split.bonus) };
}

export function computeAllocation(
  block: { questionCount: number | null; matrix: BlockMatrix | null },
  axes: MatrixAxes,
  order: MatrixOrder = "axes",
): BlockAllocation {
  const matrix = block.matrix ?? emptyMatrix();
  const { questionCount } = block;
  const convert = (values: readonly number[], stored: readonly number[]) =>
    percent && questionCount !== null ? apportionInOrder(values, order === "stored" ? stored : null, questionCount) : null;
  const percent = matrix.unit === "PERCENT";
  if (matrix.mode === "COMBINED") {
    const input = combinedGrid(matrix, axes);
    const conversion = convert(
      input.flat(),
      storedPositions(
        matrix.cells,
        axes.grades.flatMap((grade) => axes.difficulties.map((difficulty) => `${grade}|${difficulty}`)),
        (cell) => `${cell.gradeCode}|${cell.difficultyCode}`,
      ),
    );
    const grid = conversion ? chunk(conversion.results, axes.difficulties.length) : percent ? input.map((row) => row.map(() => 0)) : input;
    const rows = rowTotals(grid);
    return {
      mode: "COMBINED",
      unit: matrix.unit,
      grid,
      gridConversion: conversion,
      byGrade: rows,
      byDifficulty: columnTotals(grid, axes.difficulties.length),
      gradeConversion: null,
      difficultyConversion: null,
      rowTotals: rows,
      columnTotals: columnTotals(grid, axes.difficulties.length),
      inputRowTotals: rowTotals(input),
      inputColumnTotals: columnTotals(input, axes.difficulties.length),
      inputTotal: sum(input.flat()),
      inputGradeTotal: sum(input.flat()),
      inputDifficultyTotal: sum(input.flat()),
      total: sum(rows),
      gradeTotal: sum(rows),
      difficultyTotal: sum(rows),
      competency: competencyAllocation(matrix, questionCount),
    };
  }
  const gradeInput = dimensionValues(matrix.byGrade, axes.grades);
  const difficultyInput = dimensionValues(matrix.byDifficulty, axes.difficulties);
  const gradeConversion = convert(gradeInput, storedPositions(matrix.byGrade, axes.grades, (item) => item.code));
  const difficultyConversion = convert(difficultyInput, storedPositions(matrix.byDifficulty, axes.difficulties, (item) => item.code));
  const unresolved = (values: readonly number[]) => (percent ? values.map(() => 0) : [...values]);
  const byGrade = gradeConversion ? gradeConversion.results : unresolved(gradeInput);
  const byDifficulty = difficultyConversion ? difficultyConversion.results : unresolved(difficultyInput);
  return {
    mode: "SEPARATE",
    unit: matrix.unit,
    grid: null,
    gridConversion: null,
    byGrade,
    byDifficulty,
    gradeConversion,
    difficultyConversion,
    rowTotals: byGrade,
    columnTotals: byDifficulty,
    inputRowTotals: gradeInput,
    inputColumnTotals: difficultyInput,
    inputTotal: sum(gradeInput),
    inputGradeTotal: sum(gradeInput),
    inputDifficultyTotal: sum(difficultyInput),
    total: sum(byGrade),
    gradeTotal: sum(byGrade),
    difficultyTotal: sum(byDifficulty),
    competency: competencyAllocation(matrix, questionCount),
  };
}


export function convertMatrixMode(matrix: BlockMatrix, mode: MatrixMode, axes: MatrixAxes): BlockMatrix {
  if (matrix.mode === mode) return matrix;
  if (mode === "SEPARATE") {
    const grid = combinedGrid(matrix, axes);
    return {
      ...matrix,
      mode,
      cells: [],
      byGrade: toDimension(rowTotals(grid), axes.grades),
      byDifficulty: toDimension(columnTotals(grid, axes.difficulties.length), axes.difficulties),
    };
  }
  const grades = dimensionValues(matrix.byGrade, axes.grades);
  const difficulties = dimensionValues(matrix.byDifficulty, axes.difficulties);
  return {
    ...matrix,
    mode,
    cells: gridToCells(fillToMarginals(grades, difficulties), axes),
    byGrade: [],
    byDifficulty: [],
  };
}

function fillToMarginals(rows: readonly number[], columns: readonly number[]): number[][] {
  const total = sum(rows);
  const columnTotal = sum(columns);
  const valid = [...rows, ...columns].every((value) => Number.isInteger(value) && value >= 0);
  if (total <= 0 || columnTotal <= 0) return rows.map(() => columns.map(() => 0));
  const theoretical = rows.map((row) => columns.map((column) => (row * column) / columnTotal));
  if (!valid || total !== columnTotal) {
    return chunk(apportionByPercent(theoretical.flat().map((value) => (value * 100) / total), total).results, columns.length);
  }
  const grid = theoretical.map((row) => row.map((value) => Math.floor(value + EPSILON)));
  const rowMissing = rows.map((row, index) => row - sum(grid[index] ?? []));
  const columnMissing = columns.map((column, index) => column - sum(grid.map((row) => row[index] ?? 0)));
  const order = theoretical
    .flatMap((row, i) => row.map((value, j) => ({ i, j, fraction: Math.round((value - Math.floor(value + EPSILON)) * 1e9) })))
    .sort((a, b) => b.fraction - a.fraction || a.i - b.i || a.j - b.j);
  let missing = sum(rowMissing);
  while (missing > 0) {
    let placed = false;
    for (const { i, j } of order) {
      if ((rowMissing[i] ?? 0) > 0 && (columnMissing[j] ?? 0) > 0) {
        grid[i]![j]! += 1;
        rowMissing[i]! -= 1;
        columnMissing[j]! -= 1;
        missing -= 1;
        placed = true;
      }
    }
    if (!placed) break;
  }
  return grid;
}

/** Quy đổi mảng giá trị giữa tỷ lệ % và số câu (% → phần dư lớn nhất, số câu → % nguyên tổng 100). */
export function convertValuesByUnit(values: readonly number[], unit: MatrixUnit, total: number): number[] {
  return unit === "COUNT" ? apportionByPercent(values, total).results : countsToPercents(values, total);
}

/** Đổi đơn vị nhập: % → số câu theo phần dư lớn nhất; số câu → % nguyên tổng 100. */
export function convertMatrixUnit(
  matrix: BlockMatrix,
  unit: MatrixUnit,
  questionCount: number,
  axes: MatrixAxes,
): BlockMatrix {
  if (matrix.unit === unit) return matrix;
  const convert = (values: readonly number[]) => convertValuesByUnit(values, unit, questionCount);
  const competency = hasCompetencyDimension(matrix)
    ? {
        byCompetency: toDimension(
          convert((matrix.byCompetency ?? []).map((item) => item.value)),
          (matrix.byCompetency ?? []).map((item) => item.code),
        ),
      }
    : {};
  if (matrix.mode === "COMBINED") {
    const values = convert(combinedGrid(matrix, axes).flat());
    return { ...matrix, ...competency, unit, cells: gridToCells(chunk(values, axes.difficulties.length), axes) };
  }
  return {
    ...matrix,
    ...competency,
    unit,
    byGrade: toDimension(convert(dimensionValues(matrix.byGrade, axes.grades)), axes.grades),
    byDifficulty: toDimension(convert(dimensionValues(matrix.byDifficulty, axes.difficulties)), axes.difficulties),
  };
}


export type MatrixDimension = "COMBINED" | "GRADE" | "DIFFICULTY" | "COMPETENCY";

export type BlockIssue =
  | { code: "COUNT_NOT_POSITIVE" }
  | { code: "SET_SIZE_MISMATCH"; expected: number; actual: number }
  | { code: "INVALID_VALUE" }
  | { code: "PERCENT_TOTAL"; dimension: MatrixDimension; actual: number }
  | { code: "ALLOCATION_TOTAL"; dimension: MatrixDimension; expected: number; actual: number };

function matrixValues(matrix: BlockMatrix): number[] {
  const base =
    matrix.mode === "COMBINED"
      ? matrix.cells.map((cell) => cell.value)
      : [...matrix.byGrade, ...matrix.byDifficulty].map((item) => item.value);
  return [...base, ...(matrix.byCompetency ?? []).map((item) => item.value)];
}

const PERCENT_TOLERANCE = 1e-6;

function blockConfigIssues(block: QuestionBlock): BlockIssue[] {
  const issues: BlockIssue[] = [];
  // `questionCount = null`: nhóm "lấy phần còn lại" của môn, số câu do môn quyết định.
  if (block.questionCount !== null && (!Number.isInteger(block.questionCount) || block.questionCount <= 0)) {
    issues.push({ code: "COUNT_NOT_POSITIVE" });
  }
  if (isSetBlock(block) && block.questionCount !== null && !isFlexibleSet(block)) {
    const expected = (block.setCount ?? 0) * (block.setSize ?? 0);
    if (expected !== block.questionCount) {
      issues.push({ code: "SET_SIZE_MISMATCH", expected, actual: block.questionCount });
    }
  }
  return issues;
}

/** Lỗi cấu hình của dòng và lỗi ma trận dòng trên `count` câu (dòng tỷ lệ: số đã giải). */
export function validateBlock(block: QuestionBlock, axes: MatrixAxes, count: number | null = configuredCount(block)): BlockIssue[] {
  const issues = blockConfigIssues(block);
  // Chùm lệch cỡ đã có lỗi riêng: ma trận đối chiếu với tổng câu đã khai, không báo thêm lỗi của tích lệch.
  const mismatch = issues.find((issue) => issue.code === "SET_SIZE_MISMATCH");
  return [...issues, ...validateMatrix(block.matrix, mismatch ? mismatch.actual : count, axes)];
}

export function validateMatrix(matrix: BlockMatrix | null, questionCount: number | null, axes: MatrixAxes): BlockIssue[] {
  const issues: BlockIssue[] = [];
  // Chỉ tiêu riêng của nhóm là tùy chọn; chỉ tiêu theo % không cần số câu của nhóm khi nhóm lấy phần còn lại.
  if (!matrix || questionCount === null) return issues;
  const values = matrixValues(matrix);
  if (values.some((value) => value < 0 || !Number.isFinite(value) || (matrix.unit === "COUNT" && !Number.isInteger(value)))) {
    issues.push({ code: "INVALID_VALUE" });
    return issues;
  }
  const allocation = computeAllocation({ questionCount, matrix }, axes);
  const dimensions: Array<{ dimension: MatrixDimension; input: number; total: number }> =
    matrix.mode === "COMBINED"
      ? [{ dimension: "COMBINED", input: allocation.inputTotal, total: allocation.total }]
      : [
          { dimension: "GRADE", input: allocation.inputGradeTotal, total: allocation.gradeTotal },
          { dimension: "DIFFICULTY", input: allocation.inputDifficultyTotal, total: allocation.difficultyTotal },
        ];
  if (allocation.competency) {
    dimensions.push({ dimension: "COMPETENCY", input: allocation.competency.inputTotal, total: allocation.competency.total });
  }
  const questionBasis = (matrix.basis ?? "QUESTION") === "QUESTION";
  for (const { dimension, input, total } of dimensions) {
    // Bảng tham khảo chưa có số (HSA Tiếng Anh khối lớp, chờ chuyên gia): chưa khai, không báo lệch tổng.
    const enforcement =
      dimension === "GRADE" || dimension === "COMBINED"
        ? matrix.gradeEnforcement
        : dimension === "DIFFICULTY"
          ? matrix.difficultyEnforcement
          : undefined;
    if (enforcement === "REFERENCE" && input === 0) continue;
    if (matrix.unit === "PERCENT") {
      if (Math.abs(input - 100) > PERCENT_TOLERANCE) issues.push({ code: "PERCENT_TOTAL", dimension, actual: roundPrecision(input) });
    } else if (questionBasis && total !== questionCount) {
      // Đơn vị lệnh hỏi hoặc điểm (chỉ ở bảng tham khảo, H7) không phải số câu nên không so với số câu.
      issues.push({ code: "ALLOCATION_TOTAL", dimension, expected: questionCount, actual: total });
    }
  }
  return issues;
}


/** Vị trí của một môn: phần, lựa chọn của phần tự chọn (nếu có), môn. Môn chung của phần tự chọn có `optionId` null. */
export interface SectionLocation {
  partId: string;
  optionId: string | null;
  sectionId: string;
}

export type StructureIssue =
  | { code: "PART_COUNT_NOT_POSITIVE"; partId: string }
  | { code: "PART_DURATION_NOT_POSITIVE"; partId: string }
  | { code: "NO_OPTIONS"; partId: string }
  | { code: "PART_PAPER_COUNT"; partId: string; onPaper: number; required: number }
  | { code: "PART_CHOOSE_INVALID"; partId: string; optionId?: string | null; choose: number; options: number }
  | { code: "SECTIONS_TOTAL"; partId: string; optionId: string | null; expected: number; actual: number }
  | { code: "PART_POINTS"; partId: string; optionId: string | null; expected: number; actual: number }
  | { code: "BLOCKS_TOTAL"; location: SectionLocation; expected: number; actual: number }
  | { code: "SUBJECT_COUNT_EXCEEDS_ALLOCATION"; location: SectionLocation; declared: number; allocated: number }
  | { code: "SUBJECT_TRIM_IMPOSSIBLE"; location: SectionLocation; declared: number; allocated: number }
  /** Độ khó của các dòng lệch độ khó của môn (R-16); không chặn lưu nháp. */
  | { code: "ROW_DIFFICULTY_MISMATCH"; location: SectionLocation; difficultyCode: string; required: number; available: number }
  | { code: "BLOCK"; location: SectionLocation; blockId: string; issue: BlockIssue };

export function sectionGroups(part: ExamPart): Array<{ optionId: string | null; sections: ExamSection[] }> {
  if (part.mode !== "CHOICE") return [{ optionId: null, sections: part.sections }];
  const common = part.sections.length ? [{ optionId: null, sections: part.sections }] : [];
  return [...common, ...part.options.map((option) => ({ optionId: option.id, sections: option.sections }))];
}

export function choiceGroups(part: ExamPart): Array<{ optionId: string | null; sections: ExamSection[] }> {
  if (part.mode !== "CHOICE") return [{ optionId: null, sections: part.sections }];
  return part.options.map((option) => ({ optionId: option.id, sections: [...part.sections, ...option.sections] }));
}

export function countOf(item: { questionCount: number | null }): number {
  return item.questionCount ?? 0;
}

function resolvedCountsOf(section: Pick<ExamSection, "questionCount" | "blocks">, countOverride: number | null = null): Array<number | null> {
  const uniqueIds = new Set(section.blocks.map((block) => block.id)).size === section.blocks.length;
  const keyed = uniqueIds ? section : { ...section, blocks: section.blocks.map((block, index) => ({ ...block, id: `${block.id}::${index}` })) };
  const resolved = resolveCounts(keyed, countOverride);
  return keyed.blocks.map((block) => resolved.of(block.id));
}

function activeResolvedCounts(section: Pick<ExamSection, "questionCount" | "blocks">): { blocks: QuestionBlock[]; counts: number[] } {
  const resolved = resolvedCountsOf(section);
  const blocks: QuestionBlock[] = [];
  const counts: number[] = [];
  section.blocks.forEach((block, index) => {
    if (block.omitted) return;
    blocks.push(block);
    counts.push(block.questionPercent !== undefined ? (resolved[index] ?? 0) : (configuredCount(block) ?? 0));
  });
  return { blocks, counts };
}

function trimGroupCounts(section: ExamSection, count: number): { counts: number[]; excess: number } {
  const counts = resolvedCountsOf(section, count).map((value) => value ?? 0);
  let excess = sum(counts) - count;
  for (let index = counts.length - 1; index >= 0 && excess > 0; index--) {
    const block = section.blocks[index]!;
    if ((configuredCount(block) === null && block.questionPercent === undefined) || isSetBlock(block)) continue;
    const drop = Math.min(counts[index]!, excess);
    counts[index] = counts[index]! - drop;
    excess -= drop;
  }
  return { counts, excess };
}

/** Số câu từng nhóm khi môn nhận `count` câu (xem `trimGroupCounts`; phần thừa không bỏ được do `validateStructure` báo). */
export function groupCounts(section: ExamSection, count: number): number[] {
  return trimGroupCounts(section, count).counts;
}

export function activeGroupCounts(section: ExamSection, count: number | null): { blocks: QuestionBlock[]; counts: number[] } {
  if (count === null) return activeResolvedCounts(section);
  const blocks = section.blocks.filter((block) => !block.omitted);
  if (count === 0) return { blocks, counts: blocks.map(() => 0) };
  return { blocks, counts: groupCounts({ ...section, blocks }, count) };
}

function subjectChoiceAllocations(option: ExamPart["options"][number]): Map<number, number> {
  const allocations = new Map<number, number>();
  if (!option.countsByPick) return allocations;
  const choose = option.chooseSubjects ?? option.countsByPick.length;
  const total = option.sections.length;
  const pick: number[] = [];
  const visit = (start: number): boolean => {
    if (pick.length === choose) {
      const found = allocateSubjectCounts(
        pick.map((index) => option.sections[index]!.choiceGroup),
        option.countsByPick!,
      );
      if (found.length === 0) return false;
      pick.forEach((sectionIndex, position) => allocations.set(sectionIndex, found[0]![position]!));
      return true;
    }
    for (let index = start; index <= total - (choose - pick.length); index++) {
      pick.push(index);
      if (visit(index + 1)) return true;
      pick.pop();
    }
    return false;
  };
  visit(0);
  return allocations;
}

export function subjectChoiceCounts(option: ExamPart["options"][number]): Map<number, number> {
  const allocations = subjectChoiceAllocations(option);
  const counts = new Map<number, number>();
  if (allocations.size === 0) return counts;
  // Môn không được chọn tính 0 câu: học viên chọn một cách chia, không làm cả năm môn.
  option.sections.forEach((section, index) => {
    const allocated = allocations.get(index);
    counts.set(index, allocated === undefined ? 0 : Math.min(section.questionCount ?? allocated, allocated));
  });
  return counts;
}

const DEFAULT_POINTS_PER_QUESTION = 1;

/** Điểm mỗi câu của khối: điểm mỗi câu yêu cầu nếu có, không thì mặc định 1 (điểm thật lấy từ phiên bản câu khi sinh đề). */
export function blockPointsEach(block: Pick<QuestionBlock, "requiredPointsPerQuestion">): number {
  return block.requiredPointsPerQuestion ?? DEFAULT_POINTS_PER_QUESTION;
}

/** Tổng điểm các khối đang tính của một nhóm môn (số câu × điểm mỗi câu; không gồm nhóm `omitted`). */
export function sectionsPoints(sections: readonly ExamSection[]): number {
  return roundPrecision(
    sum(
      sections.flatMap((section) => {
        const { blocks, counts } = activeResolvedCounts(section);
        return blocks.map((block, index) => counts[index]! * blockPointsEach(block));
      }),
    ),
  );
}

/** Điểm riêng của phần (BCA 25 / 60 / 15); `null` khi phần không chia điểm. */
export function partPoints(part: ExamPart): number | null {
  return part.maxPoints ?? null;
}

export function isAllOmittedStructurePart(part: ExamPart): boolean {
  if (part.mode !== "FIXED" || part.options.length > 0 || (part.subjectPool?.length ?? 0) > 0) return false;
  return isAllOmittedPart(
    part.sections.map((section) => ({ blockCount: section.blocks.length, omittedCount: section.blocks.filter((block) => block.omitted).length })),
  );
}

export interface ValidateStructureOptions {
  /** `PER_PART`: phần phải có thời lượng dương. `SHARED`: phần không có thời lượng riêng. Bỏ trống: chỉ kiểm khi có. */
  timing?: ExamTiming;
}

export function validateStructure(
  parts: readonly ExamPart[],
  axes: MatrixAxes,
  options: ValidateStructureOptions = {},
): StructureIssue[] {
  const issues: StructureIssue[] = [];
  for (const part of parts) {
    const allOmitted = isAllOmittedStructurePart(part);
    if (!allOmitted && (!Number.isInteger(part.questionCount) || part.questionCount <= 0)) {
      issues.push({ code: "PART_COUNT_NOT_POSITIVE", partId: part.id });
    }
    // Thời lượng `null`: bài dùng thời lượng chung (BCA, V-ACT), phần không có thời lượng riêng.
    const missing = options.timing === "PER_PART" && part.durationMinutes === null;
    const notPositive = part.durationMinutes !== null && !(part.durationMinutes > 0);
    if (options.timing !== "SHARED" && (missing || notPositive)) {
      issues.push({ code: "PART_DURATION_NOT_POSITIVE", partId: part.id });
    }
    if (part.mode === "CHOICE" && part.options.length === 0) issues.push({ code: "NO_OPTIONS", partId: part.id });
    // Số câu trên đề phải đủ cho số câu học viên làm (PBI-04 mục 5.2).
    if (!(part.questionCountOnPaper >= part.questionCountRequired)) {
      issues.push({
        code: "PART_PAPER_COUNT",
        partId: part.id,
        onPaper: part.questionCountOnPaper,
        required: part.questionCountRequired,
      });
    }
    if (part.mode === "CHOICE" && part.options.length > 0) {
      const choose = part.participation.choose ?? 1;
      if (!Number.isInteger(choose) || choose < 1 || choose > part.options.length) {
        issues.push({ code: "PART_CHOOSE_INVALID", partId: part.id, choose, options: part.options.length });
      }
      for (const option of part.options) {
        if (option.kind !== "SUBJECT_CHOICE") continue;
        const chooseSubjects = option.chooseSubjects ?? 0;
        if (!Number.isInteger(chooseSubjects) || chooseSubjects < 1 || chooseSubjects > option.sections.length) {
          issues.push({
            code: "PART_CHOOSE_INVALID",
            partId: part.id,
            optionId: option.id,
            choose: chooseSubjects,
            options: option.sections.length,
          });
        }
      }
    }
    const expectedPoints = partPoints(part);
    for (const group of choiceGroups(part)) {
      const option = part.options.find((item) => item.id === group.optionId);
      const sectionsTotal =
        option?.kind === "SUBJECT_CHOICE"
          ? sum(option.countsByPick ?? []) + sum(part.sections.map(countOf))
          : sum(group.sections.map(countOf));
      if (sectionsTotal !== part.questionCount) {
        issues.push({
          code: "SECTIONS_TOTAL",
          partId: part.id,
          optionId: group.optionId,
          expected: part.questionCount,
          actual: sectionsTotal,
        });
      }
      if (expectedPoints !== null && option?.kind !== "SUBJECT_CHOICE") {
        const actual = sectionsPoints(group.sections);
        if (Math.abs(actual - expectedPoints) > PERCENT_TOLERANCE) {
          issues.push({ code: "PART_POINTS", partId: part.id, optionId: group.optionId, expected: expectedPoints, actual });
        }
      }
    }
    for (const group of sectionGroups(part)) {
      for (const section of group.sections) {
        const location = { partId: part.id, optionId: group.optionId, sectionId: section.id };
        if (section.questionCount !== null) {
          // Nhóm `omitted` không có câu trên đề nên không vào tổng nhóm (SPT: 4 câu + Tự luận bỏ qua vẫn là 4).
          const blocksTotal = sum(activeResolvedCounts(section).counts);
          if (blocksTotal !== section.questionCount) {
            issues.push({ code: "BLOCKS_TOTAL", location, expected: section.questionCount, actual: blocksTotal });
          }
        }
        const subjectChoice = part.options.find((item) => item.id === group.optionId);
        if (subjectChoice?.kind === "SUBJECT_CHOICE") {
          const allocated = subjectChoiceAllocations(subjectChoice).get(subjectChoice.sections.indexOf(section));
          const declared = section.questionCount;
          // Chỉ môn được chọn có cách chia; môn không được chọn hoặc dữ liệu cũ `null` không có gì để đối chiếu.
          if (allocated !== undefined && declared !== null && declared > allocated) {
            if (declared - allocated > 1) {
              // Máy chủ chỉ bỏ được tối đa một câu mỗi môn (`PaperSolver`: counts below max by at most one).
              issues.push({ code: "SUBJECT_COUNT_EXCEEDS_ALLOCATION", location, declared, allocated });
            } else if (trimGroupCounts(section, allocated).excess > 0) {
              // Không còn câu đơn để bỏ (cả môn là chùm, hoặc nhóm câu đơn rỗng): máy chủ trả `NO_JOINT_SOLUTION`.
              issues.push({ code: "SUBJECT_TRIM_IMPOSSIBLE", location, declared, allocated });
            }
          }
        }
        const counts = resolveCounts(section);
        for (const block of section.blocks) {
          const count = block.questionPercent !== undefined ? counts.of(block.id) : configuredCount(block);
          for (const issue of validateBlock(block, axes, count)) {
            issues.push({ code: "BLOCK", location, blockId: block.id, issue });
          }
        }
      }
    }
  }
  return issues;
}

export interface StructureTotals {
  partCount: number;
  /** Số câu học viên làm (mỗi phần tự chọn tính một lựa chọn). */
  totalQuestions: number;
  printedQuestions: number;
  /** Bài dùng thời lượng chung: thời lượng chung; không thì tổng thời lượng các phần. */
  totalMinutes: number;
  /** Tổng điểm theo số câu × điểm mỗi câu; phần tự chọn tính theo lựa chọn đầu tiên (cộng môn chung). */
  totalPoints: number;
  /** Số câu đã phân bổ vào khối; phần tự chọn lấy lựa chọn ít câu nhất (đường thiếu nhiều nhất). */
  allocated: number;
  missing: number;
}

export interface StructureTotalsOptions {
  /** Thời lượng chung của bài (`timing = SHARED`); `null` hoặc bỏ trống: cộng thời lượng các phần. */
  sharedDuration?: number | null;
}

/** Số câu in trên đề của một phần (xem `StructureTotals.printedQuestions`). */
export function printedPartQuestions(part: ExamPart): number {
  if (part.mode !== "CHOICE" || !part.options.some((option) => option.kind === "BRANCH")) return part.questionCount;
  return sum([...part.sections, ...part.options.flatMap((option) => option.sections)].map(countOf));
}

export function structureTotals(parts: readonly ExamPart[], options: StructureTotalsOptions = {}): StructureTotals {
  let allocated = 0;
  let totalPoints = 0;
  for (const part of parts) {
    const groups = choiceGroups(part);
    const counts = groups.map((group) => {
      const option = part.options.find((item) => item.id === group.optionId);
      if (option?.kind === "SUBJECT_CHOICE")
        return sum(option.countsByPick ?? []) + sum(part.sections.map((section) => sum(activeGroupCounts(section, null).counts)));
      return sum(group.sections.map((section) => sum(activeGroupCounts(section, null).counts)));
    });
    allocated += counts.length ? Math.min(...counts) : 0;
    const first = groups[0];
    // G1: nhóm "lấy phần còn lại" nhận phần chênh của môn (cùng cách chia với kiểm tra), không tính 0 điểm; môn của
    // `SUBJECT_CHOICE` nhận số câu trên đề theo `subjectChoiceCounts` (HSA 17 − 1: môn được bỏ câu tính 16). Nhóm
    // `omitted` bị lọc trước khi chia, cùng quy tắc với `pointsRows`.
    const option = part.options.find((item) => item.id === first?.optionId);
    const subjectCounts = option?.kind === "SUBJECT_CHOICE" ? subjectChoiceCounts(option) : null;
    totalPoints += sum(
      (first?.sections ?? []).flatMap((section, index) => {
        const count = subjectCounts?.get(index - part.sections.length) ?? section.questionCount ?? null;
        const { blocks, counts: perGroup } = activeGroupCounts(section, count);
        return blocks.map((block, blockIndex) => perGroup[blockIndex]! * blockPointsEach(block));
      }),
    );
  }
  const totalQuestions = sum(parts.map((part) => part.questionCount));
  return {
    partCount: parts.length,
    totalQuestions,
    printedQuestions: sum(parts.map((part) => Math.max(printedPartQuestions(part), part.questionCountOnPaper))),
    totalMinutes: options.sharedDuration ?? sum(parts.map((part) => part.durationMinutes ?? 0)),
    totalPoints: roundPrecision(totalPoints),
    allocated,
    missing: Math.max(0, totalQuestions - allocated),
  };
}
