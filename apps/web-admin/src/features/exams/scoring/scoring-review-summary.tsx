"use client";

import { Card, Skeleton, StatusChip } from "@thi360/ui";
import Link from "next/link";
import { useFormatter, useTranslations } from "next-intl";
import { ExamName, richNodes } from "../components/exam-review-shared";
import { formatDisplayScore } from "../display-number";
import { examTabHref, withFromReview } from "../editor-tabs";
import { useExamScoring } from "./queries";

/**
 * Tóm tắt biểu điểm ở bước Kiểm tra (đặc tả: "thang toàn bài, thang phần, điểm tối đa theo nhánh"): tổng điểm tối
 * đa của bài và từng phần, số dòng chặn công bố, liên kết sang bước Thiết lập điểm.
 */
export function ScoringReviewSummary({ examId }: { examId: string }) {
  const t = useTranslations("exams.scoring.review");
  const format = useFormatter();
  const n = (value: number) => formatDisplayScore(format, value);
  const query = useExamScoring(examId);

  if (query.isPending) return <Skeleton className="h-24" aria-label={t("loading")} />;
  if (query.isError) {
    return (
      <Card className="text-body text-text-secondary" role="status">
        {t("error")}
      </Card>
    );
  }

  const scoring = query.data;
  const blocking = scoring.rows.filter((row) => row.issues.some((issue) => issue.blocking)).length;
  const review = scoring.rows.filter((row) => !row.omitted && row.needsReview).length;
  const parts = [...new Map(scoring.rows.map((row) => [row.partId, row.partName])).entries()];
  const options = [...new Map(scoring.rows.filter((row) => row.optionId).map((row) => [row.optionId ?? "", row.optionName ?? row.optionCode ?? ""])).entries()];

  return (
    <Card className="flex flex-col gap-3" data-testid="scoring-review-summary">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-h4 font-semibold text-text-primary">{t("title")}</h2>
        <div className="flex flex-wrap items-center gap-2">
          {blocking > 0 ? (
            <StatusChip tone="danger">{t("blocking", { count: blocking })}</StatusChip>
          ) : (
            <StatusChip tone="success">{t("ready")}</StatusChip>
          )}
          {review > 0 ? <StatusChip tone="danger">{t("review", { count: review })}</StatusChip> : null}
        </div>
      </div>
      <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        <div className="flex flex-col gap-0.5">
          <dt className="text-caption text-text-muted">{t("examTotal")}</dt>
          <dd className="font-semibold tabular-nums">
            {scoring.totals.exam !== null ? n(scoring.totals.exam) : options.length > 0 ? t("byOption") : t("incomplete")}
          </dd>
        </div>
        {parts.map(([partId, name]) => (
          <div key={partId} className="flex flex-col gap-0.5">
            <dt className="text-caption text-text-muted">
              <ExamName>{name}</ExamName>
            </dt>
            <dd className="tabular-nums">{scoring.totals.parts[partId] === undefined ? t("notSet") : n(scoring.totals.parts[partId])}</dd>
          </div>
        ))}
        {options.map(([optionId, name]) => (
          <div key={optionId} className="flex flex-col gap-0.5">
            <dt className="text-caption text-text-muted">{richNodes(t, "option", { name: <ExamName>{name}</ExamName> })}</dt>
            <dd className="tabular-nums">{scoring.totals.options[optionId] === undefined ? t("notSet") : n(scoring.totals.options[optionId])}</dd>
          </div>
        ))}
      </dl>
      <Link href={withFromReview(examTabHref(examId, "scoring"))} className="w-fit rounded-sm font-medium text-primary-text hover:underline">
        {t("open")}
      </Link>
    </Card>
  );
}
