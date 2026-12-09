import { QUESTION_TYPES, type QuestionType } from "@/features/content/types";
import { countOf, printedPartQuestions, splitEvenly, sum } from "./matrix";
import type { ExamKindStructureRules, ExamPart, ExamPartOption } from "./types";

/** Dạng câu được khai ở dòng và câu con; kỳ không có luật dùng mọi dạng. */
export function allowedAnswerTypes(rules: ExamKindStructureRules | null): readonly QuestionType[] {
  const allowed = rules?.answerTypes;
  return allowed?.length ? QUESTION_TYPES.filter((type) => allowed.includes(type)) : QUESTION_TYPES;
}

/**
 * Dạng câu được khai ở dòng ma trận: các dạng trả lời cho phép của kỳ cộng thêm `QUESTION_SET`
 * (máy chủ `KindStructureRuleSet.answerTypes` luôn cho phép `QUESTION_SET` trên dòng, kể cả TSA Đọc hiểu / Khoa học).
 */
export function allowedMatrixBlockTypes(rules: ExamKindStructureRules | null): readonly QuestionType[] {
  const allowed = rules?.answerTypes;
  if (!allowed?.length) return QUESTION_TYPES;
  return QUESTION_TYPES.filter((type) => type === "QUESTION_SET" || allowed.includes(type));
}

/** Số dòng tối đa của một phần khi kỳ không đặt riêng. */
const DEFAULT_MAX_PART_ROWS = 30;

export const maxPartRows = (rules: ExamKindStructureRules | null): number => rules?.maxBlocksPerPart ?? DEFAULT_MAX_PART_ROWS;

/** Bỏ `displaySegments` mẫu khi số câu hoặc điểm tối đa của phần không còn khớp phân đoạn (UNI-1769). */
export function syncDisplaySegments(part: ExamPart): ExamPart {
  const segments = part.displaySegments;
  if (!segments || segments.length === 0) return part;
  const last = segments.at(-1);
  const totalPoints = segments.reduce((sum, segment) => sum + segment.maxPoints, 0);
  const countMatches = last !== undefined && last.toPosition === part.questionCount;
  const pointsMatches = part.maxPoints != null && Math.abs(totalPoints - part.maxPoints) < 1e-6;
  if (countMatches && pointsMatches) return part;
  const next = { ...part };
  delete next.displaySegments;
  return next;
}

function optionQuestionTotal(option: ExamPartOption): number {
  if (option.kind === "SUBJECT_CHOICE") return sum(option.countsByPick ?? []);
  return sum(option.sections.map(countOf));
}

/**
 * Đồng bộ `questionCount`, `questionCountOnPaper`, `questionCountRequired` của phần tự chọn sau khi sửa số câu môn
 * hoặc `countsByPick`: khi mọi phương án có cùng tổng câu, phần kéo theo tổng mới; phần có nhánh `BRANCH` luôn cập nhật
 * số câu in trên đề để không phát sinh lỗi `PART_PAPER_COUNT`.
 */
export function syncChoicePartCounts(part: ExamPart): ExamPart {
  if (part.options.length === 0) return syncDisplaySegments(part);
  const common = sum(part.sections.map(countOf));
  const totals = part.options.map(optionQuestionTotal);
  const allAgree = totals.every((value) => value === totals[0]);
  const questionCount = allAgree ? common + totals[0]! : part.questionCount;
  const hasBranch = part.options.some((option) => option.kind === "BRANCH");
  const withCount: ExamPart = { ...part, questionCount };
  const printed = printedPartQuestions(withCount);
  const questionCountOnPaper = hasBranch
    ? Math.max(questionCount, printed)
    : allAgree
      ? questionCount
      : Math.max(part.questionCountOnPaper, questionCount);
  const questionCountRequired = allAgree ? questionCount : part.questionCountRequired;
  return syncDisplaySegments({
    ...part,
    questionCount,
    questionCountOnPaper,
    questionCountRequired,
  });
}

/** Mục tiêu môn đổi: cập nhật số câu của môn (phần cố định, môn chung hoặc môn trong phương án tự chọn) và đồng bộ tổng phần. */
export function withSectionTarget(part: ExamPart, sectionId: string, target: number): ExamPart {
  if (part.sections.some((section) => section.id === sectionId)) {
    const sections = part.sections.map((section) => (section.id === sectionId ? { ...section, questionCount: target } : section));
    if (part.mode === "CHOICE" && part.options.length > 0) {
      return syncChoicePartCounts({ ...part, sections });
    }
    const total = sections.reduce((acc, section) => acc + (section.questionCount ?? 0), 0);
    return syncDisplaySegments({ ...part, sections, questionCount: total, questionCountOnPaper: total, questionCountRequired: total });
  }
  const hasInOptions = part.options.some((option) => option.sections.some((section) => section.id === sectionId));
  if (!hasInOptions) return part;
  const options = part.options.map((option) => {
    if (!option.sections.some((section) => section.id === sectionId)) return option;
    if (option.kind === "SUBJECT_CHOICE") {
      const k = Math.max(1, option.chooseSubjects ?? option.countsByPick?.length ?? 1);
      return {
        ...option,
        countsByPick: Array.from({ length: k }, () => target),
        sections: option.sections.map((section) => ({ ...section, questionCount: target })),
      };
    }
    return {
      ...option,
      sections: option.sections.map((section) => (section.id === sectionId ? { ...section, questionCount: target } : section)),
    };
  });
  return syncChoicePartCounts({ ...part, options });
}

/** Đổi số môn học viên chọn (`chooseSubjects`) của phương án `SUBJECT_CHOICE` và chia đều lại `countsByPick` theo tổng hiện tại. */
export function setSubjectChoiceChoose(part: ExamPart, optionId: string, choose: number): ExamPart {
  const options = part.options.map((option) => {
    if (option.id !== optionId || option.kind !== "SUBJECT_CHOICE") return option;
    if (!Number.isInteger(choose) || choose < 1 || choose > option.sections.length) {
      return { ...option, chooseSubjects: choose };
    }
    const common = sum(part.sections.map(countOf));
    const currentTotal = sum(option.countsByPick ?? []) || Math.max(part.questionCount - common, 0);
    const targetTotal = currentTotal >= choose ? currentTotal : choose;
    const nextCounts = splitEvenly(targetTotal, choose);
    const high = nextCounts.length > 0 ? Math.max(...nextCounts) : 0;
    return {
      ...option,
      chooseSubjects: choose,
      countsByPick: nextCounts,
      sections: option.sections.map((section) => ({ ...section, questionCount: high })),
    };
  });
  return syncChoicePartCounts({ ...part, options });
}

/** Đổi số câu của một lượt chọn (`countsByPick[pickIndex]`) trong phương án `SUBJECT_CHOICE` và đồng bộ số câu các môn theo mức cao nhất. */
export function setSubjectChoicePickCount(part: ExamPart, optionId: string, pickIndex: number, count: number): ExamPart {
  const options = part.options.map((option) => {
    if (option.id !== optionId || option.kind !== "SUBJECT_CHOICE") return option;
    const base = option.countsByPick ?? Array.from({ length: Math.max(1, option.chooseSubjects ?? 1) }, () => 0);
    if (pickIndex < 0 || pickIndex >= base.length) return option;
    const nextCounts = base.map((value, index) => (index === pickIndex ? count : value));
    const high = nextCounts.length > 0 ? Math.max(...nextCounts) : 0;
    return {
      ...option,
      countsByPick: nextCounts,
      sections: option.sections.map((section) => ({ ...section, questionCount: high })),
    };
  });
  return syncChoicePartCounts({ ...part, options });
}
