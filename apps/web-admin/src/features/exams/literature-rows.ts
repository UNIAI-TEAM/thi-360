import { draftId, draftTotals } from "./components/exam-structure-draft";
import { blockPointsEach, countOf, sectionsPoints, sum } from "./matrix";
import { commitBlocks } from "./subject-forms/matrix-form-model";
import { subjectFormFor } from "./subject-forms/registry";
import type { ExamDetail, ExamPart, ExamSection, QuestionBlock, StructureCombination } from "./types";

/** Số nhóm nhiều nhất của một phần (cùng giới hạn với `ExamStructureValidator`). */
export const MAX_PART_ROWS = 30;

const round = (value: number) => Math.round(value * 1e9) / 1e9;
const activeBlocks = (section: ExamSection) => section.blocks.filter((block) => block.omitted !== true);

/** Ngữ văn thêm, xóa được dòng (R-17): số câu theo mẫu không khóa, tổng tự cập nhật. */
export function isLiteratureSection(kindCode: string, subjectCode: string): boolean {
  return subjectFormFor(kindCode, subjectCode)?.rowsEditable === "ADD_AND_REMOVE";
}

const allSections = (part: ExamPart): ExamSection[] => [...part.sections, ...(part.subjectPool ?? []), ...part.options.flatMap((option) => option.sections)];

export function rowLimitReached(part: ExamPart): boolean {
  return sum(allSections(part).map((section) => section.blocks.length)) >= MAX_PART_ROWS;
}

export function newLiteratureRow(section: ExamSection, name: string): QuestionBlock {
  return {
    id: draftId("blk"),
    name,
    questionType: "SINGLE_CHOICE",
    questionCount: 1,
    setCount: null,
    setSize: null,
    requiredPointsPerQuestion: activeBlocks(section).at(-1)?.requiredPointsPerQuestion ?? null,
    knowledgeScope: null,
    tagCodes: [],
    matrix: null,
    childAnswerType: null,
    templateGroupCode: null,
    answerTypeLocked: false,
  };
}

export function addLiteratureRow(section: ExamSection, row: QuestionBlock): ExamSection {
  return { ...section, blocks: [...section.blocks, row] };
}

export function removableRow(section: ExamSection, blockId: string): boolean {
  const active = activeBlocks(section);
  return active.length > 1 && active.some((block) => block.id === blockId);
}

export function removeLiteratureRow(section: ExamSection, blockId: string): ExamSection {
  if (!removableRow(section, blockId)) return section;
  const next = commitBlocks(
    section,
    section.blocks.filter((block) => block.id !== blockId),
  );
  if (!section.topicQuotas?.some((quota) => quota.groupIds?.includes(blockId))) return next;
  return {
    ...next,
    topicQuotas: section.topicQuotas.flatMap((quota) => {
      if (!quota.groupIds?.includes(blockId)) return [quota];
      const groupIds = quota.groupIds.filter((id) => id !== blockId);
      // `groupIds` rỗng nghĩa là cả môn: chỉ tiêu chỉ của dòng bị xóa thì bỏ hẳn.
      return groupIds.length > 0 ? [{ ...quota, groupIds }] : [];
    }),
  };
}

/** Những gì của dòng làm đổi tổng và thứ tự câu. */
const countsOf = (section: ExamSection) => JSON.stringify(section.blocks.map((block) => [block.id, block.questionCount, block.setCount, block.setSize, block.omitted === true]));

/** Đánh lại số thứ tự câu của phần, cùng cách với `ExamStructurePresentation`. */
function numbered(part: ExamPart): ExamPart {
  let next = 1;
  const number = (section: ExamSection): ExamSection => ({
    ...section,
    blocks: section.blocks.map((block) => {
      if (block.omitted === true) return block;
      const count = block.questionCount ?? (block.setCount ?? 0) * (block.setSize ?? 0);
      const from = next;
      next += Math.max(0, count);
      const shown = section.mixBlocks !== true && count > 0;
      if (!shown && !block.positionRange) return block;
      return { ...block, positionRange: shown ? { from, to: next - 1 } : undefined };
    }),
  });
  const sections = part.sections.map(number);
  const start = next;
  const restart = (group: readonly ExamSection[]) => {
    next = start;
    return group.map(number);
  };
  return {
    ...part,
    sections,
    ...(part.subjectPool ? { subjectPool: part.subjectPool.map((section) => restart([section])[0]!) } : {}),
    options: part.options.map((option) => ({ ...option, sections: restart(option.sections) })),
  };
}

/** Sau một lần sửa bản nháp: số câu của mục Ngữ văn bằng tổng các dòng đang tính, phần cộng đúng phần chênh. Mục không đổi dòng giữ nguyên. */
export function syncLiterature(kindCode: string, before: readonly ExamPart[], after: ExamPart[]): ExamPart[] {
  let changed = false;
  const parts = after.map((part) => {
    const old = before.find((item) => item.id === part.id);
    if (!old || old === part) return part;
    const previous = new Map(allSections(old).map((section) => [section.id, section]));
    let touched = false;
    const sync = (section: ExamSection): ExamSection => {
      const last = previous.get(section.id);
      if (!last || last === section || !isLiteratureSection(kindCode, section.subjectCode) || countsOf(last) === countsOf(section)) return section;
      touched = true;
      return { ...section, questionCount: sum(activeBlocks(section).map(countOf)) };
    };
    const sections = part.sections.map(sync);
    const literature = sections.filter((section) => isLiteratureSection(kindCode, section.subjectCode) && previous.has(section.id));
    const questions = sum(literature.map((section) => (section.questionCount ?? 0) - (previous.get(section.id)!.questionCount ?? 0)));
    const points = round(sum(literature.map((section) => sectionsPoints([section]) - sectionsPoints([previous.get(section.id)!]))));
    const subjectPool = part.subjectPool?.map(sync);
    const options = part.options.map((option) => ({ ...option, sections: option.sections.map(sync) }));
    if (!touched && points === 0) return part;
    changed = true;
    const next: ExamPart = {
      ...part,
      sections,
      ...(subjectPool ? { subjectPool } : {}),
      options,
      questionCount: part.questionCount + questions,
      questionCountOnPaper: part.questionCountOnPaper + questions,
      questionCountRequired: part.questionCountRequired + questions,
      ...(part.maxPoints ? { maxPoints: round(part.maxPoints + points) } : {}),
    };
    return touched ? numbered(next) : next;
  });
  return changed ? parts : after;
}

/**
 * Thang của bài sau khi lưu, cùng công thức với máy chủ: cộng phần chênh điểm của Ngữ văn khi tổng điểm trước khi sửa đang khớp thang.
 * `null`: thang không đổi.
 */
export function scaleChange(
  exam: Pick<ExamDetail, "kind" | "buildMode" | "practiceScoring" | "maxScore" | "referenceMax">,
  baseline: readonly ExamPart[],
  draft: readonly ExamPart[],
  combinations: readonly StructureCombination[],
): { from: number; to: number } | null {
  const from = exam.practiceScoring === "LINEAR" ? exam.referenceMax : exam.maxScore;
  if (from === null || exam.buildMode === "REVIEW") return null;
  const sections = (parts: readonly ExamPart[]) => parts.flatMap(allSections);
  if (sections(baseline).some((section) => activeBlocks(section).some((block) => block.requiredPointsPerQuestion === null))) return null;
  if (Math.abs(draftTotals(baseline, { combinations }).totalPoints - from) > 1e-6) return null;
  const literaturePoints = (parts: readonly ExamPart[]) =>
    sum(sections(parts).filter((section) => isLiteratureSection(exam.kind, section.subjectCode)).flatMap(activeBlocks).map((block) => countOf(block) * blockPointsEach(block)));
  const delta = round(literaturePoints(draft) - literaturePoints(baseline));
  return delta === 0 ? null : { from, to: round(from + delta) };
}
