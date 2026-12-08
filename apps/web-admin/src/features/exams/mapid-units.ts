import { isSetBlock } from "./matrix";
import { configuredCount, configuredSets } from "./row-counts";
import type { ExamSection, QuestionBlock } from "./types";

/**
 * Số đơn vị MAPID của một khối câu chùm (UNI-1790): mỗi câu chùm hoặc điền khuyết tính là 1 câu,
 * không nhân theo số câu con. Chùm cố định trả `setCount`; chùm theo khoảng có `min === max` trả `min`;
 * chùm linh hoạt hoặc khoảng biến thiên chưa biết trước số chùm nên trả `null`.
 */
export function setMapidUnitCount(block: QuestionBlock): number | null {
  const { count, size } = configuredSets(block);
  if (count !== null || size !== null) return count !== null && size !== null ? count : null;
  if (block.setCountRange && block.setCountRange.min === block.setCountRange.max) return block.setCountRange.min;
  return null;
}

/**
 * Số đơn vị MAPID của cả môn (UNI-1790): số câu của môn trừ phần câu con thừa của mỗi khối chùm
 * (`children - sets`), để mỗi câu chùm tính là 1 câu. Trả `null` khi chưa biết số câu của môn,
 * khi có khối chùm chưa xác định số chùm, hoặc hiệu âm.
 */
export function subjectMapidUnits(
  section: Pick<ExamSection, "questionCount" | "blocks">,
  countOverride: number | null = null,
): number | null {
  const total = countOverride ?? section.questionCount;
  if (total === null) return null;
  let excess = 0;
  for (const block of section.blocks) {
    if (block.omitted === true || !isSetBlock(block)) continue;
    const sets = setMapidUnitCount(block);
    const children = configuredCount(block);
    if (sets === null || children === null) return null;
    excess += children - sets;
  }
  const units = total - excess;
  return units < 0 ? null : units;
}

/**
 * Cận trên an toàn số đơn vị MAPID của môn khi chặn lưu (cùng quy tắc với `BlockCounts.mapidMaxUnits` ở máy chủ):
 * trừ phần câu con thừa của các khối chùm đã biết số chùm, không chặn oan khi có chùm linh hoạt hoặc cấu trúc đang sửa dở.
 */
export function subjectMaxMapidUnits(
  section: Pick<ExamSection, "questionCount" | "blocks">,
  choiceUnits: number | null = null,
): number | null {
  const total = section.questionCount ?? choiceUnits;
  if (total === null) return null;
  let excess = 0;
  for (const block of section.blocks) {
    if (block.omitted === true || !isSetBlock(block)) continue;
    const sets = setMapidUnitCount(block);
    const children = configuredCount(block);
    if (sets === null || children === null) continue;
    excess += children - sets;
  }
  const units = total - excess;
  return units < 0 ? total : units;
}
