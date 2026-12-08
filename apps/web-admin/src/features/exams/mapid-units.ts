import { isSetBlock } from "./matrix";
import { configuredCount, configuredSets } from "./row-counts";
import type { ExamSection, QuestionBlock } from "./types";

/**
 * Số đơn vị MAPID của một khối câu chùm (UNI-1790):
 * - Chùm có số chùm cố định (`setCount × setSize`, hoặc `setCountRange` có `min === max`): mỗi chùm tính là 1 đơn vị.
 * - Chùm cỡ linh hoạt hoặc khoảng biến thiên (`min !== max`): đếm theo câu con như trước (`configuredCount`).
 * - Chùm cố định nhập dở (thiếu `setCount` hoặc `setSize`) hay chưa có số câu: trả `null`.
 */
export function setMapidUnitCount(block: QuestionBlock): number | null {
  const { count, size } = configuredSets(block);
  if (count !== null || size !== null) return count !== null && size !== null ? count : null;
  if (block.setCountRange && block.setCountRange.min === block.setCountRange.max) return block.setCountRange.min;
  return configuredCount(block);
}

/**
 * Phần câu con thừa (`children - sets`) của một khối chùm có số chùm cố định; chùm linh hoạt hoặc khoảng biến thiên
 * (`min !== max`) đếm theo câu con nên trả `0`; chùm cố định nhập dở trả `null`.
 */
function fixedSetExcess(block: QuestionBlock): number | null {
  const { count, size } = configuredSets(block);
  if (count !== null || size !== null) {
    if (count === null || size === null) return null;
    const children = configuredCount(block);
    return children === null ? null : children - count;
  }
  if (block.setCountRange && block.setCountRange.min === block.setCountRange.max) {
    const children = configuredCount(block);
    return children === null ? null : children - block.setCountRange.min;
  }
  return 0;
}

/**
 * Số đơn vị MAPID của cả môn (UNI-1790): số câu của môn trừ phần câu con thừa của các khối chùm có số chùm cố định
 * (`children - sets`), còn chùm linh hoạt và khoảng biến thiên đếm theo câu con (0 thừa). Trả `null` khi chưa biết số
 * câu của môn, có khối chùm cố định đang nhập dở, hoặc hiệu âm.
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
    const blockExcess = fixedSetExcess(block);
    if (blockExcess === null) return null;
    excess += blockExcess;
  }
  const units = total - excess;
  return units < 0 ? null : units;
}

/**
 * Cận trên an toàn số đơn vị MAPID của môn khi chặn lưu (cùng quy tắc với `BlockCounts.mapidMaxUnits` ở máy chủ):
 * trừ phần câu con thừa của các khối chùm cố định đã đủ số liệu; chùm linh hoạt giữ nguyên số câu con; không chặn oan
 * khi cấu trúc đang sửa dở.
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
    const blockExcess = fixedSetExcess(block);
    if (blockExcess === null) continue;
    excess += blockExcess;
  }
  const units = total - excess;
  return units < 0 ? total : units;
}
