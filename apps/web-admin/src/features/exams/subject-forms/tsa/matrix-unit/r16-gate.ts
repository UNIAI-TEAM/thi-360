import { apportion, percentSum } from "../../../percentages";
import { resolveCounts } from "../../../row-counts";
import type { BlockMatrix, ExamPart, ExamSection } from "../../../types";

/**
 * FTM R-16 khi lưu (plan P-1), bản TypeScript của `RowDifficultyGate` và phép ghép mục của `KindStructureRuleSet`:
 * một thay đổi không được bỏ trần độ khó môn đang bảo vệ phần các dòng đã chia, cũng không làm tăng mức vượt của
 * mức nào; dữ liệu đã lệch sửa giảm dần được. Cùng bộ ca với máy chủ (`r16-unit.json`).
 */

export interface R16Breach {
  sectionId: string;
  difficultyCode: string;
  /** Trần của môn sau thay đổi; 0 khi trần bị bỏ. */
  cap: number;
  /** Tổng các dòng đã chia ở mức này. */
  rows: number;
}

/** Một mục của cấu trúc cùng mẫu số của nó (số câu của môn, hoặc số lớn nhất của tổ hợp môn chọn). */
export interface LocatedSection {
  section: ExamSection;
  count: number | null;
}

type Doc = Pick<ExamPart, "sections" | "options" | "subjectPool">;

export function locateSections(parts: readonly Doc[]): LocatedSection[] {
  const found: LocatedSection[] = [];
  for (const part of parts) {
    for (const section of [...part.sections, ...(part.subjectPool ?? [])]) found.push({ section, count: section.questionCount });
    for (const option of part.options) {
      const largest = option.countsByPick && option.countsByPick.length > 0 ? Math.max(...option.countsByPick) : null;
      for (const section of option.sections) found.push({ section, count: section.questionCount ?? largest });
    }
  }
  return found;
}

function declared(matrix: BlockMatrix | null | undefined): Array<{ code: string; value: number }> {
  if (!matrix || (matrix.basis ?? "QUESTION") !== "QUESTION") return [];
  return matrix.mode === "COMBINED" ? matrix.cells.map((cell) => ({ code: cell.difficultyCode, value: cell.value })) : matrix.byDifficulty;
}

/** Số câu theo mức; rỗng khi chưa khai hoặc tỷ lệ chưa quy đổi được. Tỷ lệ chia theo thứ tự lưu như máy chủ. */
function levels(matrix: BlockMatrix | null | undefined, count: number | null): Map<string, number> {
  const values = declared(matrix);
  const total = percentSum(values.map((item) => item.value));
  const result = new Map<string, number>();
  if (total === 0) return result;
  const percent = matrix?.unit === "PERCENT";
  if (percent && (count === null || count <= 0 || total !== 100)) return result;
  const counts = percent ? apportion(values.map((item) => item.value), count!) : values.map((item) => item.value);
  values.forEach((item, index) => result.set(item.code, (result.get(item.code) ?? 0) + counts[index]!));
  return result;
}

export function enteredLevels(section: Pick<ExamSection, "matrix">): Set<string> {
  return new Set(declared(section.matrix).filter((item) => item.value > 0).map((item) => item.code));
}

interface Budget {
  caps: Map<string, number>;
  full: boolean;
  entered: Set<string>;
  taken: Map<string, number>;
}

const EMPTY: Budget = { caps: new Map(), full: false, entered: new Set(), taken: new Map() };

function budget({ section, count }: LocatedSection): Budget {
  const subject = levels(section.matrix, count);
  const caps = new Map([...subject].filter(([, value]) => value > 0));
  const total = [...subject.values()].reduce((sum, value) => sum + value, 0);
  const counts = resolveCounts(section, count);
  const taken = new Map<string, number>();
  for (const block of section.blocks) {
    if (block.omitted === true) continue;
    for (const [code, value] of levels(block.matrix, counts.of(block.id))) taken.set(code, (taken.get(code) ?? 0) + value);
  }
  return { caps, full: subject.size > 0 && count !== null && total === count, entered: enteredLevels(section), taken };
}

const capOf = (budget: Budget, level: string): number | null => budget.caps.get(level) ?? (budget.full ? 0 : null);

function excess(budget: Budget, level: string): number {
  const cap = capOf(budget, level);
  return cap === null ? 0 : Math.max(0, (budget.taken.get(level) ?? 0) - cap);
}

/** Phép so một mục: `subjectDropped`, `subjectStored` là mức môn đã bỏ và đã khai ở mọi mục cùng môn của bản lưu. */
export function sectionBreaches(
  stored: LocatedSection | null,
  effective: LocatedSection,
  subjectDropped: ReadonlySet<string> = new Set(),
  subjectStored: ReadonlySet<string> = new Set(),
): R16Breach[] {
  const before = stored ? budget(stored) : EMPTY;
  const after = budget(effective);
  const found: R16Breach[] = [];
  for (const [code, rows] of after.taken) {
    const dropped =
      !after.entered.has(code) && (before.entered.has(code) || subjectDropped.has(code) || (subjectStored.has(code) && rows > (before.taken.get(code) ?? 0)));
    if (rows > 0 && dropped) found.push({ sectionId: effective.section.id, difficultyCode: code, cap: 0, rows });
    else if (excess(after, code) > excess(before, code)) found.push({ sectionId: effective.section.id, difficultyCode: code, cap: capOf(after, code)!, rows });
  }
  return found;
}

/** Ghép một-một: cùng ID và môn trước, rồi môn chỉ còn đúng một mục chưa ghép ở cả hai phía. */
function pair(before: readonly LocatedSection[], after: readonly LocatedSection[]): Array<LocatedSection | null> {
  const paired: Array<LocatedSection | null> = after.map(() => null);
  const used = before.map(() => false);
  after.forEach(({ section }, i) => {
    const j = before.findIndex((prev, index) => !used[index] && prev.section.id === section.id && prev.section.subjectCode === section.subjectCode);
    if (j >= 0) {
      paired[i] = before[j]!;
      used[j] = true;
    }
  });
  after.forEach(({ section }, i) => {
    if (paired[i]) return;
    const open = after.filter((item, k) => !paired[k] && item.section.subjectCode === section.subjectCode);
    if (open.length !== 1) return;
    const candidates = before.map((prev, j) => ({ prev, j })).filter(({ prev, j }) => !used[j] && prev.section.subjectCode === section.subjectCode);
    if (candidates.length === 1) {
      paired[i] = candidates[0]!.prev;
      used[candidates[0]!.j] = true;
    }
  });
  return paired;
}

/** Cổng R-16 của `PUT` cho kỳ có `rowDifficultyGateOnSave`; `stored` `null` là bài chưa có cấu trúc lưu. */
export function rowDifficultyGate(stored: readonly Doc[] | null, sent: readonly Doc[]): R16Breach[] {
  const before = stored ? locateSections(stored) : [];
  const after = locateSections(sent);
  const paired = pair(before, after);
  const storedBySubject = new Map<string, Set<string>>();
  const droppedBySubject = new Map<string, Set<string>>();
  const add = (map: Map<string, Set<string>>, subject: string, code: string) => map.set(subject, (map.get(subject) ?? new Set()).add(code));
  for (const prev of before) {
    const entered = enteredLevels(prev.section);
    if (entered.size === 0) continue;
    const index = paired.indexOf(prev);
    const kept = index >= 0 ? enteredLevels(after[index]!.section) : new Set<string>();
    for (const code of entered) {
      add(storedBySubject, prev.section.subjectCode, code);
      if (!kept.has(code)) add(droppedBySubject, prev.section.subjectCode, code);
    }
  }
  return after.flatMap((located, i) =>
    sectionBreaches(paired[i] ?? null, located, droppedBySubject.get(located.section.subjectCode), storedBySubject.get(located.section.subjectCode)),
  );
}
