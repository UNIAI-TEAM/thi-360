"use client";

import { CardList, CardListItem, ListCard, cn, focusRingInset, useCardMode } from "@thi360/ui";
import { Clock } from "lucide-react";
import { useTranslations } from "next-intl";
import {
  formatDifficultyLabel,
  formatQuestionTypeLabel,
  formatRoundedPercent,
  isRatedCompetencyLevelCode,
} from "@/features/practice-analysis/format";
import { LevelChip } from "@/features/practice-analysis/level-chip";
import type {
  AttemptEvaluation,
  AttemptEvaluationDifficultyStat,
  AttemptEvaluationQuestionTypeStat,
} from "./api";
import { formatScoreValue } from "./format";
import { useInlineOverflow } from "./use-inline-overflow";

const EVAL_TABLE_CARD_BREAKPOINT = 680;

function EvaluationQuestionTypesTable({
  rows,
}: {
  rows: readonly AttemptEvaluationQuestionTypeStat[];
}) {
  const t = useTranslations("result.evaluation");
  const analysisT = useTranslations("analysis");
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    rows.length > 0,
    EVAL_TABLE_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(rows.length > 0 && !cardMode);

  if (rows.length === 0) return null;

  return (
    <div className="flex flex-col gap-2.5">
      <h3 id="result-eval-qtypes-title" className="text-label font-semibold text-text">
        {t("questionTypesTitle")}
      </h3>
      <div ref={containerRef} className="min-w-0">
        {cardMode ? (
          <CardList
            aria-label={t("questionTypesTitle")}
            className="rounded-xl border border-border bg-surface"
          >
            {rows.map((row, index) => {
              const name = formatQuestionTypeLabel(row.questionType, analysisT);
              const rateText = formatRoundedPercent(row.rate) ?? "—";
              return (
                <CardListItem key={row.questionType ?? index}>
                  <div className="min-w-0 flex-1">
                    <ListCard
                      title={name}
                      tags={
                        isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} includeRange={false} />
                        ) : undefined
                      }
                      meta={[
                        { label: t("columns.total"), value: row.total ?? 0 },
                        { label: t("columns.correct"), value: row.correct ?? 0 },
                        { label: t("columns.partial"), value: row.partial ?? 0 },
                        { label: t("columns.wrong"), value: row.wrong ?? 0 },
                        { label: t("columns.blank"), value: row.blank ?? 0 },
                        { label: t("columns.rate"), value: rateText },
                      ]}
                    />
                  </div>
                </CardListItem>
              );
            })}
          </CardList>
        ) : (
          <div
            ref={tableScrollerRef}
            role={tableOverflows ? "region" : undefined}
            aria-label={tableOverflows ? t("questionTypesTitle") : undefined}
            tabIndex={tableOverflows ? 0 : undefined}
            className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
          >
            <table
              aria-labelledby="result-eval-qtypes-title"
              className="w-full border-collapse text-left tabular-nums"
            >
              <thead>
                <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                  <th scope="col" className="px-4 py-3">
                    {t("columns.questionType")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.total")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.correct")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.partial")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.wrong")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.blank")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.rate")}
                  </th>
                  <th scope="col" className="px-4 py-3">
                    {t("columns.level")}
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((row, index) => {
                  const name = formatQuestionTypeLabel(row.questionType, analysisT);
                  const rateText = formatRoundedPercent(row.rate) ?? "—";
                  return (
                    <tr key={row.questionType ?? index}>
                      <th scope="row" className="px-4 py-3 font-semibold text-text">
                        {name}
                      </th>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.total ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.correct ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.partial ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.wrong ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.blank ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right font-semibold text-text">
                        {rateText}
                      </td>
                      <td className="px-4 py-3">
                        {isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} includeRange={false} />
                        ) : (
                          <span className="text-text-muted">—</span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
}

function EvaluationDifficultyTable({
  rows,
  locale,
}: {
  rows: readonly AttemptEvaluationDifficultyStat[];
  locale: string;
}) {
  const t = useTranslations("result.evaluation");
  const analysisT = useTranslations("analysis");
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    rows.length > 0,
    EVAL_TABLE_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(rows.length > 0 && !cardMode);

  if (rows.length === 0) return null;

  return (
    <div className="flex flex-col gap-2.5">
      <h3 id="result-eval-difficulty-title" className="text-label font-semibold text-text">
        {t("difficultyTitle")}
      </h3>
      <div ref={containerRef} className="min-w-0">
        {cardMode ? (
          <CardList
            aria-label={t("difficultyTitle")}
            className="rounded-xl border border-border bg-surface"
          >
            {rows.map((row, index) => {
              const name = formatDifficultyLabel(
                row.levelCode,
                row.nameVi,
                row.nameEn,
                locale,
                analysisT,
              );
              const rateText = formatRoundedPercent(row.rate) ?? "—";
              return (
                <CardListItem key={row.levelItemId ?? row.levelCode ?? index}>
                  <div className="min-w-0 flex-1">
                    <ListCard
                      title={name}
                      tags={
                        isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} includeRange={false} />
                        ) : undefined
                      }
                      meta={[
                        { label: t("columns.total"), value: row.total ?? 0 },
                        { label: t("columns.correct"), value: row.correct ?? 0 },
                        { label: t("columns.partial"), value: row.partial ?? 0 },
                        { label: t("columns.wrong"), value: row.wrong ?? 0 },
                        { label: t("columns.blank"), value: row.blank ?? 0 },
                        { label: t("columns.rate"), value: rateText },
                      ]}
                    />
                  </div>
                </CardListItem>
              );
            })}
          </CardList>
        ) : (
          <div
            ref={tableScrollerRef}
            role={tableOverflows ? "region" : undefined}
            aria-label={tableOverflows ? t("difficultyTitle") : undefined}
            tabIndex={tableOverflows ? 0 : undefined}
            className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
          >
            <table
              aria-labelledby="result-eval-difficulty-title"
              className="w-full border-collapse text-left tabular-nums"
            >
              <thead>
                <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                  <th scope="col" className="px-4 py-3">
                    {t("columns.difficulty")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.total")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.correct")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.partial")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.wrong")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.blank")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("columns.rate")}
                  </th>
                  <th scope="col" className="px-4 py-3">
                    {t("columns.level")}
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((row, index) => {
                  const name = formatDifficultyLabel(
                    row.levelCode,
                    row.nameVi,
                    row.nameEn,
                    locale,
                    analysisT,
                  );
                  const rateText = formatRoundedPercent(row.rate) ?? "—";
                  return (
                    <tr key={row.levelItemId ?? row.levelCode ?? index}>
                      <th scope="row" className="px-4 py-3 font-semibold text-text">
                        {name}
                      </th>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.total ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.correct ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.partial ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.wrong ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.blank ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right font-semibold text-text">
                        {rateText}
                      </td>
                      <td className="px-4 py-3">
                        {isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} includeRange={false} />
                        ) : (
                          <span className="text-text-muted">—</span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  );
}

export function AttemptEvaluationSection({
  evaluation,
  locale,
}: {
  evaluation: AttemptEvaluation;
  locale: string;
}) {
  const t = useTranslations("result.evaluation");
  const statsT = useTranslations("result.stats");

  const pendingReview = evaluation.pendingReview ?? 0;
  const counts = [
    { key: "correct", label: statsT("correct"), count: evaluation.correct ?? 0, dot: "bg-success" },
    { key: "partial", label: statsT("partial"), count: evaluation.partial ?? 0, dot: "bg-warning" },
    { key: "wrong", label: statsT("wrong"), count: evaluation.wrong ?? 0, dot: "border border-danger/40 bg-danger/30" },
    { key: "blank", label: statsT("blank"), count: evaluation.blank ?? 0, dot: "border border-border-strong bg-subtle" },
  ];

  return (
    <section
      aria-labelledby="result-evaluation-title"
      className="flex flex-col gap-5 rounded-2xl border border-border bg-surface p-5 sm:p-6"
    >
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex flex-wrap items-center gap-3">
          <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
          <h2 id="result-evaluation-title" className="text-h3 font-bold text-text">
            {t("title")}
          </h2>
          <LevelChip level={evaluation.level} includeRange={false} />
        </div>

        {pendingReview > 0 && (
          <span
            role="status"
            className="inline-flex items-center gap-1.5 rounded-full border border-warning/40 bg-warning-bg px-3 py-1 text-caption font-medium text-warning tabular-nums"
          >
            <Clock aria-hidden className="size-3.5 shrink-0" />
            {t("provisional", { count: pendingReview })}
          </span>
        )}
      </div>

      <ul className="grid grid-cols-2 gap-2.5 sm:grid-cols-4 tabular-nums">
        {counts.map((item) => (
          <li
            key={item.key}
            className="flex items-center justify-between gap-2 rounded-xl border border-border bg-subtle px-3.5 py-2.5"
          >
            <span className="inline-flex items-center gap-1.5 text-caption font-medium text-text-secondary">
              <span aria-hidden className={cn("size-2.5 shrink-0 rounded-sm", item.dot)} />
              {item.label}
            </span>
            <strong className="text-title font-bold text-text">
              {formatScoreValue(item.count, locale)}
            </strong>
          </li>
        ))}
      </ul>

      <EvaluationQuestionTypesTable rows={evaluation.questionTypeStats ?? []} />
      <EvaluationDifficultyTable rows={evaluation.difficultyStats ?? []} locale={locale} />
    </section>
  );
}
