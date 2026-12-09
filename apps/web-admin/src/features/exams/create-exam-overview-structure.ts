import { type OverviewRow, omittedRow, overviewDiff, sectionCompetency } from "./create-exam-overview";
import { countOf, isAllOmittedStructurePart, splitEvenly, sum } from "./matrix";
import { configuredCount } from "./row-counts";
import { syncDisplaySegments } from "./structure-rules";
import type { ExamPart, ExamPartOption, ExamSection } from "./types";

export function overviewRowsFromParts(parts: readonly ExamPart[]): OverviewRow[] {
  const text = (value: number | null | undefined) => (value == null ? "" : String(value));
  const rows: OverviewRow[] = [];
  parts.forEach((part, index) => {
    if (isAllOmittedStructurePart(part)) {
      const omittedCount = part.sections.reduce(
        (total, section) => total + section.blocks.reduce((sum, block) => sum + (block.omitted ? (configuredCount(block) ?? 0) : 0), 0),
        0,
      );
      rows.push(omittedRow(index, 0, part.sections[0]?.subjectCode ?? "", { name: part.name, questionCount: omittedCount }, 0));
      return;
    }
    const sections = part.mode === "FIXED" ? part.sections : [];
    const group = sections.length > 1;
    const base = {
      questionCount: part.questionCount,
      durationMinutes: part.durationMinutes ?? null,
      maxPoints: part.maxPoints !== null && part.maxPoints !== undefined && part.maxPoints > 0 ? part.maxPoints : null,
    };
    rows.push({
      key: `p:${index}`,
      kind: "part",
      label: part.name,
      subjectCode: "",
      partIndex: index,
      partId: part.id,
      questionCount: text(base.questionCount),
      durationMinutes: text(base.durationMinutes),
      maxPoints: text(base.maxPoints),
      base,
      choice: part.mode === "CHOICE",
      group,
    });
    if (!group) return;
    sections.forEach((section, sectionIndex) =>
      rows.push({
        key: `p:${index}/s:${sectionIndex}`,
        parentKey: `p:${index}`,
        kind: "section",
        label: section.subjectCode,
        subjectCode: section.subjectCode,
        competencyCode: sectionCompetency(section),
        partId: part.id,
        sectionId: section.id,
        questionCount: text(section.questionCount),
        durationMinutes: "",
        maxPoints: "",
        base: { questionCount: section.questionCount, durationMinutes: null, maxPoints: null },
        choice: false,
        group: false,
      }),
    );
  });
  return rows;
}

export function applyOverviewToParts(parts: readonly ExamPart[], rows: readonly OverviewRow[]): ExamPart[] {
  const changes = overviewDiff(rows);
  return parts.map((part) => {
    const own = changes.filter((change) => change.partId === part.id);
    if (own.length === 0) return part;
    const partChange = own.find((change) => change.sectionId === undefined);
    const sectionCount = (section: ExamSection) => own.find((change) => change.sectionId === section.id)?.questionCount;
    const single = part.sections[0];
    const propagate =
      partChange?.questionCount !== undefined &&
      part.sections.length === 1 &&
      part.options.length === 0 &&
      !part.subjectPool?.length &&
      single !== undefined &&
      sectionCount(single) === undefined;
    const sections = part.sections.map((section) => {
      const edited = sectionCount(section);
      if (edited !== undefined) return { ...section, questionCount: edited };
      return propagate ? { ...section, questionCount: partChange!.questionCount! } : section;
    });
    const choicePart = !part.codeSource && (part.participation?.mode === "CHOICE" || part.mode === "CHOICE");
    const fixed = !part.codeSource && !choicePart;
    const sectionEdited = part.sections.some((section) => sectionCount(section) !== undefined);
    const rollUpGroup =
      partChange?.questionCount === undefined &&
      fixed &&
      part.options.length === 0 &&
      !part.subjectPool?.length &&
      sections.length > 1 &&
      sectionEdited &&
      sections.every((section) => section.questionCount !== null);
    const questionCount =
      partChange?.questionCount ?? (rollUpGroup ? sections.reduce((acc, section) => acc + (section.questionCount ?? 0), 0) : part.questionCount);
    const countChanged = partChange?.questionCount !== undefined || rollUpGroup;
    const commonCount = sum(sections.map(countOf));
    const options: ExamPartOption[] = part.options.map((option) => {
      const anyEdited = option.sections.some((section) => sectionCount(section) !== undefined);
      let updatedSections = option.sections.map((section) => {
        const edited = sectionCount(section);
        return edited !== undefined ? { ...section, questionCount: edited } : section;
      });
      let nextCountsByPick = option.countsByPick;
      if (partChange?.questionCount !== undefined && !anyEdited) {
        const optionTarget = Math.max(0, questionCount - commonCount);
        if (option.kind === "SUBJECT_CHOICE") {
          const k = option.chooseSubjects && option.chooseSubjects > 0 ? option.chooseSubjects : Math.max(1, option.countsByPick?.length ?? 1);
          nextCountsByPick = splitEvenly(optionTarget, k);
          const high = nextCountsByPick.length > 0 ? Math.max(...nextCountsByPick) : 0;
          updatedSections = updatedSections.map((section) => ({ ...section, questionCount: high }));
        } else if (updatedSections.length > 0) {
          const split = splitEvenly(optionTarget, updatedSections.length);
          updatedSections = updatedSections.map((section, index) => ({ ...section, questionCount: split[index] ?? 0 }));
        }
      }
      return { ...option, countsByPick: nextCountsByPick, sections: updatedSections };
    });
    // Khớp ExamOverview.onPaper của backend (UNI-2753): chỉ phần FIXED tăng vượt onPaper kéo theo;
    // phần CHOICE và codeSource giữ nguyên questionCountOnPaper đã lưu.
    const questionCountOnPaper =
      countChanged && fixed ? Math.max(part.questionCountOnPaper, questionCount) : part.questionCountOnPaper;
    // Giữ questionCountRequired khớp số câu vừa sửa ở Tổng quan (cùng quy tắc ExamOverview.required phía backend, UNI-1769).
    const questionCountRequired =
      countChanged && (!part.codeSource || questionCount <= questionCountOnPaper) ? questionCount : part.questionCountRequired;
    return syncDisplaySegments({
      ...part,
      questionCount,
      questionCountOnPaper,
      questionCountRequired,
      durationMinutes: partChange?.durationMinutes ?? part.durationMinutes,
      maxPoints: partChange?.maxPoints ?? part.maxPoints,
      sections,
      options,
    });
  });
}
