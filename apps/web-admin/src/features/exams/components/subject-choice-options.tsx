"use client";

import { Badge, Button, cn, focusRing, StatusChip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useId } from "react";
import { sectionHow } from "../coded-part";
import { roundForDisplay } from "../display-number";
import { computeAllocation, sum, type MatrixAxes } from "../matrix";
import type { ChoiceGroup, ExamPartOption, ExamSection, ExamSectionState } from "../types";
import { allocateSubjectCounts } from "../subject-choice";
import { BlockNumberInput } from "./block-number-input";
import type { MatrixLabels } from "./block-matrix-editor";
import type { StructureNames } from "./exam-structure-issues";
import { SECTION_STATE_TONES } from "./exam-structure-list";

interface SubjectChoiceOptionsProps {
  option: ExamPartOption;
  names: StructureNames;
  axes: MatrixAxes;
  labels: MatrixLabels;
  onSelectSection: (sectionId: string) => void;
  onChooseSubjects?: (choose: number) => void;
  onPickCount?: (pickIndex: number, count: number) => void;
  onSectionCount?: (sectionId: string, count: number) => void;
  sectionStates?: readonly ExamSectionState[] | null;
}

const EXAMPLES: ChoiceGroup[][] = [
  ["NATURAL", "NATURAL", "SOCIAL"],
  ["NATURAL", "SOCIAL", "SOCIAL"],
  ["NATURAL", "NATURAL", "NATURAL"],
];

export function SubjectChoiceOptions({
  option,
  names,
  axes,
  labels,
  sectionStates,
  onSelectSection,
  onChooseSubjects,
  onPickCount,
  onSectionCount,
}: SubjectChoiceOptionsProps) {
  const t = useTranslations("exams.subjectChoice");
  const listT = useTranslations("exams.structure.list");
  const headingId = useId();
  const picks = option.chooseSubjects ?? 0;
  const counts = option.countsByPick ?? [];
  const totalCount = sum(counts);
  const high = counts.length ? Math.max(...counts) : 0;
  const low = counts.length ? Math.min(...counts) : 0;
  const chooseInvalid = !Number.isInteger(picks) || picks < 1 || picks > option.sections.length;
  const countsInvalid =
    counts.length !== picks || counts.some((value) => !Number.isInteger(value) || value <= 0) || (counts.length > 0 && high - low > 1);
  const examples =
    picks === 3 && counts.length === 3 && high !== low && high - low === 1
      ? EXAMPLES.map((groups) => ({ groups, cases: allocateSubjectCounts(groups, counts) })).filter((item) => item.cases.length > 0)
      : [];

  /** Ma trận lớp, độ khó của môn đã quy ra số câu ("5/6/6"); `—` khi môn chưa khai ma trận. */
  const distribution = (section: ExamSection, key: "byGrade" | "byDifficulty") => {
    if (!section.matrix) return "—";
    return computeAllocation({ questionCount: section.questionCount ?? 0, matrix: section.matrix }, axes)[key].join("/");
  };
  return (
    <section aria-labelledby={headingId} className="flex flex-col gap-3 rounded-md border border-border p-4">
      <div className="flex flex-col gap-1.5">
        <h3 id={headingId} className="text-title font-semibold text-text">
          {t("title", { name: option.name ?? names.subject(option.code) })}
        </h3>
        <div className="flex flex-wrap items-center gap-2 text-body font-medium text-text">
          <span>{t("pickPrefix")}</span>
          <BlockNumberInput
            className="h-9 w-20"
            value={picks}
            min={1}
            aria-label={t("chooseAria")}
            aria-invalid={chooseInvalid || undefined}
            onValueChange={(value) => onChooseSubjects?.(value)}
          />
          <span>{t("pickSuffix", { total: option.sections.length })}</span>
        </div>
        {chooseInvalid && (
          <p role="alert" className="text-caption text-danger">
            {t("chooseInvalid", { total: option.sections.length })}
          </p>
        )}
        <p className="text-caption text-text-muted">{t("editOnce")}</p>
      </div>

      <div className="flex flex-col gap-2 rounded-md bg-subtle px-3 py-2.5">
        <p className="text-label font-semibold text-text">{t("ruleTitle")}</p>
        {counts.length > 0 && (
          <div className="flex flex-wrap items-center gap-2">
            {counts.map((count, index) => (
              <label
                key={index}
                className="flex items-center gap-1.5 rounded-md border border-border bg-surface py-1 pr-1 pl-2.5 text-caption text-text-secondary"
              >
                <span className="whitespace-nowrap">{t("pickSlot", { index: index + 1 })}</span>
                <BlockNumberInput
                  className="h-8 w-16 px-2"
                  value={count}
                  min={1}
                  aria-label={t("pickSlotAria", { index: index + 1 })}
                  aria-invalid={countsInvalid || undefined}
                  onValueChange={(value) => onPickCount?.(index, value)}
                />
              </label>
            ))}
            <output className="text-body font-semibold text-text tabular-nums">{t("pickTotal", { total: totalCount })}</output>
          </div>
        )}
        {countsInvalid && (
          <p role="alert" className="text-caption text-danger">
            {t("countsInvalid")}
          </p>
        )}
        <p className="text-body text-text-secondary">
          {high === low
            ? t("ruleUniform", { count: high, total: totalCount })
            : picks === 3 && counts.length === 3
              ? t("rule", { high, low })
              : t("ruleGeneral", { high, low, total: totalCount })}
        </p>
        {examples.length > 0 && (
          <ul className="flex flex-col gap-0.5 text-caption text-text-muted">
            {examples.map(({ groups, cases }) => (
              <li key={groups.join()}>
                {t("example", {
                  groups: groups.map((group) => t(`choiceGroupShort.${group}`)).join(" + "),
                  cases: cases.map((values) => values.join(" + ")).join(` ${t("or")} `),
                })}
              </li>
            ))}
          </ul>
        )}
      </div>

      <div role="region" tabIndex={0} aria-label={t("caption")} className={cn("relative overflow-x-auto rounded-md border border-border", focusRing)}>
        <table className="w-full min-w-184 border-separate border-spacing-0 text-body [&_tbody_tr:last-child>*]:border-b-0">
          <caption className="sr-only">{t("caption")}</caption>
          <thead>
            <tr className="text-left text-caption text-text-muted">
              <th scope="col" className="min-w-28 border-b border-border bg-subtle px-3 py-2 font-semibold">{t("subject")}</th>
              <th scope="col" className="border-b border-border bg-subtle px-2 py-2 font-semibold whitespace-nowrap">{t("group")}</th>
              <th scope="col" className="border-b border-border bg-subtle px-2 py-2 text-right font-semibold whitespace-nowrap">{t("count")}</th>
              <th scope="col" className="border-b border-border bg-subtle px-2 py-2 font-semibold whitespace-nowrap">{axes.grades.map(labels.grade).join("/")}</th>
              <th scope="col" className="border-b border-border bg-subtle px-2 py-2 font-semibold whitespace-nowrap">{axes.difficulties.map(labels.difficulty).join("/")}</th>
              <th scope="col" className="min-w-48 border-b border-border bg-subtle px-2.5 py-2 text-right font-semibold">{t("groups")}</th>
              {sectionStates && <th scope="col" className="border-b border-border bg-subtle px-2 py-2 font-semibold whitespace-nowrap">{t("status")}</th>}
              <th scope="col" className="sticky right-0 z-1 border-b border-l border-border bg-subtle px-3 py-2 text-right font-semibold"><span className="sr-only">{t("actions")}</span></th>
            </tr>
          </thead>
          <tbody>
            {option.sections.map((section) => {
              const subject = names.subject(section.subjectCode);
              // Máy chủ đã trả trạng thái nhưng môn chưa có dòng nào: môn chưa thiết lập nhóm lấy câu thì "Chưa hoàn tất".
              const state = sectionStates
                ? (sectionStates.find((item) => item.sectionId === section.id)?.state ??
                  (section.blocks.length === 0 ? "INCOMPLETE" : null))
                : null;
              return (
                <tr key={section.id} className="hover:bg-subtle/30">
                  <th scope="row" className="min-w-28 border-b border-border px-3 py-2.5 text-left font-medium text-text">{subject}</th>
                  <td className="border-b border-border px-2 py-2.5 whitespace-nowrap">
                    {section.choiceGroup ? <Badge className="font-medium">{t(`choiceGroup.${section.choiceGroup}`)}</Badge> : "—"}
                  </td>
                  <td className="border-b border-border px-2 py-1.5 text-right whitespace-nowrap tabular-nums">
                    <BlockNumberInput
                      className="ml-auto h-9 w-20"
                      value={section.questionCount ?? high}
                      min={1}
                      aria-label={t("subjectCountAria", { subject })}
                      onValueChange={(count) => onSectionCount?.(section.id, count)}
                    />
                  </td>
                  <td className="border-b border-border px-2 py-2.5 whitespace-nowrap tabular-nums">{distribution(section, "byGrade")}</td>
                  <td className="border-b border-border px-2 py-2.5 whitespace-nowrap tabular-nums">{distribution(section, "byDifficulty")}</td>
                  <td className="min-w-48 border-b border-border px-2.5 py-2.5 text-right leading-snug tabular-nums">
                    {section.blocks.length}
                    <span className="block text-caption font-normal text-text-muted">
                      {section.blocks.length === 0
                        ? t("noGroups")
                        : sectionHow(section)
                            .map((how) =>
                              how.kind === "set"
                                ? t("howSet", { sets: roundForDisplay(how.sets), size: roundForDisplay(how.size) })
                                : t("howSingle", { count: roundForDisplay(how.count) }),
                            )
                            .join(", ")}
                    </span>
                  </td>
                  {sectionStates && (
                    <td className="border-b border-border px-2 py-2.5 whitespace-nowrap">
                      {state ? <StatusChip tone={SECTION_STATE_TONES[state]}>{listT(`state.${state}`)}</StatusChip> : "—"}
                    </td>
                  )}
                  <td className="sticky right-0 z-1 border-b border-l border-border bg-surface px-3 py-1.5 text-right whitespace-nowrap">
                    <Button type="button" variant="secondary" size="sm" aria-label={t("editSubject", { subject })} onClick={() => onSelectSection(section.id)}>
                      {t("edit")}
                    </Button>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </section>
  );
}
