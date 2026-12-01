import { QUESTION_TYPES, type QuestionType } from "@/features/content/types";
import type { ExamKindStructureRules, ExamPart, ExamScope } from "./types";

/** Số câu bị khóa của môn theo phạm vi bài; `null`: mục tiêu sửa được. */
export function lockedCount(rules: ExamKindStructureRules | null, subjectCode: string, scope: ExamScope): number | null {
  return rules?.sections?.[subjectCode]?.lockedCount?.[scope] ?? null;
}

/** Dạng câu được khai ở dòng và câu con; kỳ không có luật dùng mọi dạng. */
export function allowedAnswerTypes(rules: ExamKindStructureRules | null): readonly QuestionType[] {
  const allowed = rules?.answerTypes;
  return allowed?.length ? QUESTION_TYPES.filter((type) => allowed.includes(type)) : QUESTION_TYPES;
}

/** Số dòng tối đa của một phần khi kỳ không đặt riêng. */
const DEFAULT_MAX_PART_ROWS = 30;

export const maxPartRows = (rules: ExamKindStructureRules | null): number => rules?.maxBlocksPerPart ?? DEFAULT_MAX_PART_ROWS;

/** Mục tiêu môn đổi: số câu của phần là tổng mục tiêu các môn (D-14). Điểm và thang khai ở bước 1 nên không đổi (D-7). */
export function withSectionTarget(part: ExamPart, sectionId: string, target: number): ExamPart {
  const sections = part.sections.map((section) => (section.id === sectionId ? { ...section, questionCount: target } : section));
  const total = sections.reduce((sum, section) => sum + (section.questionCount ?? 0), 0);
  return { ...part, sections, questionCount: total, questionCountOnPaper: total, questionCountRequired: total };
}
