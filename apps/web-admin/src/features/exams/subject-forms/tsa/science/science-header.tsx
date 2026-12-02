"use client";

import { useTranslations } from "next-intl";
import type { KindPanelProps } from "../../kind-panel-types";
import { scienceLimitIssues, sectionSetSpan, setLimitsOf } from "./science-limits";

/** Đầu bảng dòng của môn Khoa học TSA (R-5): giới hạn của môn, tổng số chùm các dòng đang có và lỗi giới hạn cả môn. */
export function ScienceSectionHeader({ section, rules, scope }: KindPanelProps) {
  const t = useTranslations("exams.tsa.science.header");
  const tTsa = useTranslations("exams.tsa");
  const limits = setLimitsOf(rules, section.subjectCode);
  if (!limits) return null;
  const numeric = rules?.sections?.[section.subjectCode]?.numericAnswerMin;
  const span = sectionSetSpan(section);
  const issue = scienceLimitIssues(section, rules, scope).find((item) => item.blockId === null && item.field === "blocks");
  const range = (min: number, max: number) => (min === max ? String(min) : `${min}–${max}`);
  return (
    <div className="flex min-w-0 flex-col gap-1" data-tsa-science-header data-form-field="blocks">
      <p className="text-caption text-text-secondary">
        {t("limits", { sets: range(limits.sets.min, limits.sets.max), size: range(limits.size.min, limits.size.max), numeric: numeric ?? 0 })}
      </p>
      <p className="text-body text-text" data-testid="science-set-span">
        {span === null ? t("spanUnknown") : t("span", { sets: range(span.min, span.max) })}
      </p>
      {issue?.message && (
        <p role="alert" className="text-caption text-danger">
          {tTsa(issue.message.key, issue.message.values)}
        </p>
      )}
    </div>
  );
}
