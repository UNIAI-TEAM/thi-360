"use client";

import { Card, Skeleton, StatusChip, cn, focusRingInset } from "@thi360/ui";
import Link from "next/link";
import { useFormatter, useTranslations } from "next-intl";
import { useId } from "react";
import { formatDisplayScore } from "../display-number";
import { examTabHref, withFromReview } from "../editor-tabs";
import { useLookup } from "../components/exam-review-shared";
import { unitDisplayName } from "./model";
import { useExamScoring } from "./queries";

/**
 * Bản tổng hợp điểm ở bước 4 Xem lại (UNI-1744 v2 mục 2 & 7): tổng điểm từng môn/phần so với thang, số ghi đè,
 * trạng thái khớp thang, ghi nhận quy tắc đang ở trạng thái Quy ước / Chưa xác định và liên kết về bước 3.
 */
export function ScoringReviewSummary({ examId }: { examId: string }) {
  const t = useTranslations("exams.scoring.review");
  const tScoring = useTranslations("exams.scoring");
  const format = useFormatter();
  const headingId = useId();
  const n = (value: number) => formatDisplayScore(format, value);
  const query = useExamScoring(examId);
  const subjectName = useLookup().subject;

  if (query.isPending) return <Skeleton className="h-24" aria-label={t("loading")} />;
  if (query.isError) {
    return (
      <Card className="text-body text-text-secondary" role="status">
        {t("error")}
      </Card>
    );
  }

  const scoring = query.data;
  const { checks, units } = scoring;

  return (
    <Card className="flex flex-col gap-3" data-testid="scoring-review-summary">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id={headingId} className="text-title font-semibold text-text-primary">{t("title")}</h2>
        <div className="flex flex-wrap items-center gap-1.5">
          {!checks.scaleMatched ? (
            <StatusChip tone="danger">{t("scaleMismatch", { count: checks.mismatchedUnitIds.length })}</StatusChip>
          ) : scoring.blocking ? (
            <StatusChip tone="danger">{t("blocking")}</StatusChip>
          ) : (
            <StatusChip tone="success">{t("ready")}</StatusChip>
          )}
          {checks.needsReviewCount > 0 ? (
            <StatusChip tone="danger">{t("review", { count: checks.needsReviewCount })}</StatusChip>
          ) : null}
          {checks.conventionRuleCount > 0 ? (
            <StatusChip tone="warning">{t("conventionCount", { count: checks.conventionRuleCount })}</StatusChip>
          ) : null}
          {checks.undefinedRuleCount > 0 ? (
            <StatusChip tone="danger">{t("undefinedCount", { count: checks.undefinedRuleCount })}</StatusChip>
          ) : null}
        </div>
      </div>

      {units.length > 0 ? (
        <div
          role="region"
          aria-labelledby={headingId}
          tabIndex={0}
          className={cn("overflow-x-auto rounded-lg border border-border", focusRingInset)}
        >
          <table className="w-full min-w-[460px] text-left text-body">
            <thead className="bg-subtle text-caption text-text-muted">
              <tr>
                <th scope="col" className="px-3 py-2 font-medium">
                  {scoring.setupMode === "BY_PART" ? t("colPart") : t("colSubject")}
                </th>
                <th scope="col" className="px-3 py-2 text-right font-medium">{t("colQuestions")}</th>
                <th scope="col" className="px-3 py-2 text-right font-medium">{t("colScoreScale")}</th>
                <th scope="col" className="px-3 py-2 font-medium">{t("colStatus")}</th>
              </tr>
            </thead>
            <tbody>
              {units.map((unit) => (
                <tr key={unit.unitId} className="border-t border-border">
                  <td className="px-3 py-2 font-medium text-text-primary">
                    <span data-exam-content>{unitDisplayName(unit, subjectName)}</span>
                    {unit.hasOverride ? (
                      <span className="ml-2 text-caption font-normal text-primary-text">
                        ({tScoring("left.hasOverride")})
                      </span>
                    ) : null}
                  </td>
                  <td className="px-3 py-2 text-right tabular-nums">{unit.questionCount}</td>
                  <td className="px-3 py-2 text-right tabular-nums">
                    {unit.irt
                      ? unit.targetScale !== null
                        ? `${n(unit.targetScale)} (IRT)`
                        : "IRT"
                      : unit.targetScale !== null
                        ? `${unit.actualTotal === null ? "—" : n(unit.actualTotal)} / ${n(unit.targetScale)}`
                        : unit.actualTotal === null
                          ? t("notSet")
                          : n(unit.actualTotal)}
                  </td>
                  <td className="px-3 py-2">
                    {unit.irt ? (
                      <StatusChip tone="info">IRT</StatusChip>
                    ) : unit.scaleMatch ? (
                      <StatusChip tone="success">{t("matched")}</StatusChip>
                    ) : (
                      <StatusChip tone="danger">{tScoring("left.mismatch")}</StatusChip>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : null}

      {checks.conventionRuleCount > 0 || checks.undefinedRuleCount > 0 ? (
        <p className="text-caption text-text-secondary">
          {t("unverifiedNote", {
            convention: checks.conventionRuleCount,
            undefined: checks.undefinedRuleCount,
          })}
        </p>
      ) : null}

      <Link
        href={withFromReview(examTabHref(examId, "scoring"))}
        className="w-fit rounded-sm font-medium text-primary-text hover:underline"
      >
        {t("open")}
      </Link>
    </Card>
  );
}
