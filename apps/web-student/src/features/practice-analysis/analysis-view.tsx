"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  CardList,
  CardListItem,
  EmptyState,
  ListCard,
  ListCardTag,
  Select,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
  focusRingInset,
  formatDate,
  useCardMode,
} from "@thi360/ui";
import {
  ArrowUpRight,
  Info,
  SearchX,
  ShieldCheck,
  TriangleAlert,
  WifiOff,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo } from "react";
import { displayedAiOutput } from "@/features/ai";
import { formatScoreValue } from "@/features/attempt-result/format";
import { useInlineOverflow } from "@/features/attempt-result/use-inline-overflow";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";
import { adminUrl } from "@/lib/env";
import { useRecordListReturn } from "@/lib/list-return";
import {
  ANALYSIS_RANGES,
  buildAnalysisHref,
  parseAnalysisSearchParams,
  resolveSubjectItemId,
  toAnalysisSearchString,
  updateAnalysisFilters,
  type AnalysisFilterState,
} from "./analysis-query";
import {
  type AnalysisRange,
  type CommentaryLoader,
  type CommentaryRequester,
  type CommentaryScopeParams,
  type PracticeAnalysisDifficultyStat,
  type PracticeAnalysisLoader,
  type PracticeAnalysisNotice,
  type PracticeAnalysisQuestionTypeStat,
  type PracticeAnalysisResponse,
  type PracticeAnalysisSubjectRow,
  type PracticeAnalysisTopicRow,
  loadPracticeAnalysis,
  loadPracticeCommentary,
  PRACTICE_ANALYSIS_QUERY_KEY,
  requestPracticeCommentary,
} from "./api";
import { matchStrengthCommentary, StrengthCommentaryNote } from "./commentary-content";
import { FocusList } from "./focus-list";
import {
  buildMissingLabelSummary,
  buildReviewItemHref,
  formatAnalysisPercent,
  formatDifficultyLabel,
  formatLocalizedName,
  formatQuestionTypeLabel,
  formatRoundedPercent,
  isEnglishLocale,
  isKnownLabelCode,
  isKnownPracticeStatus,
  isRatedCompetencyLevelCode,
  labelTone,
  practiceStatusTone,
  type MissingLabelSummary,
} from "./format";
import { LevelChip } from "./level-chip";
import { ScoreTrend } from "./score-trend";
import { type AiOutputViewRecorder, useCommentary } from "./use-commentary";

const WHOLE_EXAM_SENTINEL = "__ALL__";
const STATS_CARD_BREAKPOINT = 680;

function readStringArrayParam(
  notice: PracticeAnalysisNotice,
  key: string,
): string[] {
  const raw = (notice.params as Record<string, unknown> | undefined)?.[key];
  if (!Array.isArray(raw)) return [];
  return raw.filter((item): item is string => typeof item === "string" && item.trim().length > 0);
}

function readStringParam(notice: PracticeAnalysisNotice, key: string): string {
  const raw = (notice.params as Record<string, unknown> | undefined)?.[key];
  return typeof raw === "string" ? raw.trim() : "";
}

function MissingSummaryInline({
  summary,
  needPrefix,
}: {
  summary: MissingLabelSummary;
  needPrefix: string;
}) {
  return (
    <div className="flex flex-col gap-0.5 text-caption tabular-nums">
      <span className="text-text-secondary">{summary.have}</span>
      {summary.need.length > 0 && (
        <span className="text-text-muted">
          {summary.hasSampleGap ? (
            <>
              <span className="font-medium text-text-secondary">{needPrefix}: </span>
              <span>{summary.needText}</span>
            </>
          ) : (
            <span>{summary.needText}</span>
          )}
        </span>
      )}
    </div>
  );
}

function SubjectStatsSection({
  rows,
  fullExamScores,
  selectedKind,
  selectedRange,
  onSelectSubject,
}: {
  rows: readonly PracticeAnalysisSubjectRow[];
  fullExamScores: PracticeAnalysisResponse["fullExamScores"];
  selectedKind: string;
  selectedRange: AnalysisRange;
  onSelectSubject: (subjectItemId: string) => void;
}) {
  const t = useTranslations("analysis");
  const locale = useLocale();
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    rows.length > 0,
    STATS_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(rows.length > 0 && !cardMode);
  const hasLevels = rows.some((row) => Boolean(row.level?.code));

  const renderLabelChip = (row: PracticeAnalysisSubjectRow) => {
    if (row.practiceStatus === "UNPRACTICED") {
      return (
        <StatusChip tone={practiceStatusTone("UNPRACTICED")}>
          {t("practiceStatus.UNPRACTICED")}
        </StatusChip>
      );
    }
    const code = row.label?.code;
    return (
      <StatusChip tone={labelTone(code)}>
        {isKnownLabelCode(code) ? t(`labels.${code}`) : (code ?? "—")}
      </StatusChip>
    );
  };

  return (
    <Card padding="md" className="flex min-w-0 flex-col gap-4 border-border bg-surface">
      <div className="flex items-center gap-3">
        <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
        <h2 className="text-h3 font-bold text-text">{t("stats.title")}</h2>
      </div>

      {rows.length === 0 ? (
        <p className="text-body text-text-muted">{t("stats.empty")}</p>
      ) : (
        <div ref={containerRef} className="min-w-0">
          {cardMode ? (
            <CardList
              aria-label={t("stats.subjectTableLabel")}
              className="rounded-xl border border-border bg-surface"
            >
              {rows.map((row, idx) => {
                const name = formatLocalizedName(
                  row.subjectNameVi,
                  row.subjectNameEn,
                  row.subjectCode,
                  locale,
                );
                const statusKey = isKnownPracticeStatus(row.practiceStatus)
                  ? row.practiceStatus
                  : undefined;
                const missingSummary =
                  row.practiceStatus !== "UNPRACTICED"
                    ? buildMissingLabelSummary(row.label, t)
                    : null;
                return (
                  <CardListItem key={row.subjectItemId ?? row.subjectCode ?? idx}>
                    <div className="min-w-0 flex-1">
                      <ListCard
                        title={
                          row.subjectItemId && (row.attemptCount ?? 0) > 0 ? (
                            <Link
                              href={buildAnalysisHref({
                                kind: selectedKind,
                                subject: row.subjectItemId,
                                range: selectedRange,
                              })}
                              onClick={(e) => {
                                if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || e.button !== 0) {
                                  return;
                                }
                                e.preventDefault();
                                onSelectSubject(row.subjectItemId!);
                              }}
                              className={cn(
                                "rounded-sm font-semibold text-primary-text hover:underline",
                                focusRing,
                              )}
                            >
                              {name}
                            </Link>
                          ) : (
                            name
                          )
                        }
                        status={renderLabelChip(row)}
                        tags={
                          (statusKey && statusKey !== "UNPRACTICED") || row.level ? (
                            <>
                              {row.level && (
                                <LevelChip
                                  level={row.level}
                                  showNotEnough={row.practiceStatus !== "UNPRACTICED"}
                                />
                              )}
                              {statusKey && statusKey !== "UNPRACTICED" && (
                                <ListCardTag>{t(`practiceStatus.${statusKey}`)}</ListCardTag>
                              )}
                            </>
                          ) : undefined
                        }
                        meta={[
                          { label: t("stats.subjectColumns.attempts"), value: row.attemptCount ?? 0 },
                          { label: t("stats.subjectColumns.answered"), value: row.answeredCount ?? 0 },
                          { label: t("stats.subjectColumns.blank"), value: row.blankCount ?? 0 },
                          { label: t("stats.subjectColumns.partial"), value: row.partialCount ?? 0 },
                          {
                            label: t("stats.subjectColumns.accuracy"),
                            value: formatAnalysisPercent(row.accuracyRate, locale),
                          },
                        ]}
                      >
                        {missingSummary && (
                          <MissingSummaryInline
                            summary={missingSummary}
                            needPrefix={t("missing.needPrefix")}
                          />
                        )}
                      </ListCard>
                    </div>
                  </CardListItem>
                );
              })}
            </CardList>
          ) : (
            <div
              ref={tableScrollerRef}
              role={tableOverflows ? "region" : undefined}
              aria-label={tableOverflows ? t("stats.subjectTableLabel") : undefined}
              tabIndex={tableOverflows ? 0 : undefined}
              className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
            >
              <table
                aria-label={t("stats.subjectTableLabel")}
                className="w-full border-collapse text-left tabular-nums"
              >
                <thead>
                  <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                    <th scope="col" className="px-4 py-3">
                      {t("stats.subjectColumns.subject")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.subjectColumns.attempts")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.subjectColumns.answered")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.subjectColumns.blank")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.subjectColumns.partial")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.subjectColumns.accuracy")}
                    </th>
                    {hasLevels && (
                      <th scope="col" className="px-3 py-3">
                        {t("stats.subjectColumns.level")}
                      </th>
                    )}
                    <th scope="col" className="px-4 py-3">
                      {t("stats.subjectColumns.label")}
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {rows.map((row, idx) => {
                    const name = formatLocalizedName(
                      row.subjectNameVi,
                      row.subjectNameEn,
                      row.subjectCode,
                      locale,
                    );
                    const missingSummary =
                      row.practiceStatus !== "UNPRACTICED"
                        ? buildMissingLabelSummary(row.label, t)
                        : null;
                    return (
                      <tr key={row.subjectItemId ?? row.subjectCode ?? idx}>
                        <th scope="row" className="px-4 py-3 font-semibold text-text">
                          {row.subjectItemId && (row.attemptCount ?? 0) > 0 ? (
                            <Link
                              href={buildAnalysisHref({
                                kind: selectedKind,
                                subject: row.subjectItemId,
                                range: selectedRange,
                              })}
                              onClick={(e) => {
                                if (e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || e.button !== 0) {
                                  return;
                                }
                                e.preventDefault();
                                onSelectSubject(row.subjectItemId!);
                              }}
                              className={cn(
                                "rounded-sm text-primary-text hover:underline",
                                focusRing,
                              )}
                            >
                              {name}
                            </Link>
                          ) : (
                            name
                          )}
                        </th>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.attemptCount ?? 0}
                        </td>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.answeredCount ?? 0}
                        </td>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.blankCount ?? 0}
                        </td>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.partialCount ?? 0}
                        </td>
                        <td className="px-3 py-3 text-right font-semibold text-text">
                          {formatAnalysisPercent(row.accuracyRate, locale)}
                        </td>
                        {hasLevels && (
                          <td className="px-3 py-3">
                            {row.level && row.practiceStatus !== "UNPRACTICED" ? (
                              <LevelChip level={row.level} showNotEnough />
                            ) : (
                              <span className="text-text-muted">—</span>
                            )}
                          </td>
                        )}
                        <td className="px-4 py-3">
                          <div className="flex flex-col items-start gap-1">
                            {renderLabelChip(row)}
                            {missingSummary && (
                              <MissingSummaryInline
                                summary={missingSummary}
                                needPrefix={t("missing.needPrefix")}
                              />
                            )}
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </div>
      )}

      {fullExamScores && fullExamScores.length > 0 && (
        <div className="flex flex-col gap-2 border-t border-border pt-3">
          <h3 className="text-label font-semibold text-text">{t("stats.fullScoresTitle")}</h3>
          <ul className="flex flex-wrap gap-2 tabular-nums">
            {fullExamScores.map((item, idx) => (
              <li
                key={item.attemptId ?? idx}
                className="inline-flex items-center gap-2 rounded-lg border border-border bg-subtle px-3 py-1.5 text-caption text-text"
              >
                <span className="text-text-secondary">{formatDate(item.finishedAt, { fallback: "—" })}</span>
                {item.examName && (
                  <span data-exam-content className="font-medium">
                    {item.examName}
                  </span>
                )}
                {item.displayScore != null && (
                  <strong className="font-bold text-primary-text">
                    {formatScoreValue(item.displayScore, locale)}
                    {item.scaleMax != null ? `/${formatScoreValue(item.scaleMax, locale)}` : ""}
                  </strong>
                )}
              </li>
            ))}
          </ul>
        </div>
      )}

      <p className="text-caption text-text-muted">{t("stats.sharedFullFootnote")}</p>
    </Card>
  );
}

function TopicStatsSection({ rows }: { rows: readonly PracticeAnalysisTopicRow[] }) {
  const t = useTranslations("analysis");
  const locale = useLocale();
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    rows.length > 0,
    STATS_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(rows.length > 0 && !cardMode);
  const hasLevels = rows.some((row) => Boolean(row.level?.code));

  const renderLabelChip = (row: PracticeAnalysisTopicRow) => {
    const code = row.label?.code;
    return (
      <StatusChip tone={labelTone(code)}>
        {isKnownLabelCode(code) ? t(`labels.${code}`) : (code ?? "—")}
      </StatusChip>
    );
  };

  return (
    <Card padding="md" className="flex min-w-0 flex-col gap-4 border-border bg-surface">
      <div className="flex items-center gap-3">
        <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
        <h2 className="text-h3 font-bold text-text">{t("stats.title")}</h2>
      </div>

      {rows.length === 0 ? (
        <p className="text-body text-text-muted">{t("stats.empty")}</p>
      ) : (
        <div ref={containerRef} className="min-w-0">
          {cardMode ? (
            <CardList
              aria-label={t("stats.topicTableLabel")}
              className="rounded-xl border border-border bg-surface"
            >
              {rows.map((row, idx) => {
                const name = formatLocalizedName(
                  row.topicNameVi,
                  row.topicNameEn,
                  row.topicCode,
                  locale,
                );
                const basis = (row.basisItems ?? []).find((b) => Boolean(b.attemptId && b.itemId));
                const missingSummary = buildMissingLabelSummary(row.label, t);
                return (
                  <CardListItem key={row.topicItemId ?? row.topicCode ?? idx}>
                    <div className="min-w-0 flex-1">
                      <ListCard
                        title={name}
                        status={renderLabelChip(row)}
                        tags={row.level ? <LevelChip level={row.level} showNotEnough /> : undefined}
                        meta={[
                          {
                            label: t("stats.topicColumns.sample"),
                            value: row.sampleQuestionCount ?? 0,
                          },
                          {
                            label: t("stats.topicColumns.correct"),
                            value: `${row.correctCount ?? 0}/${row.answeredCount ?? 0}`,
                          },
                          { label: t("stats.topicColumns.partial"), value: row.partialCount ?? 0 },
                          { label: t("stats.topicColumns.blank"), value: row.blankCount ?? 0 },
                        ]}
                      >
                        {missingSummary && (
                          <MissingSummaryInline
                            summary={missingSummary}
                            needPrefix={t("missing.needPrefix")}
                          />
                        )}
                        {basis?.attemptId && basis.itemId && (
                          <div className="pt-1">
                            <Link
                              href={buildReviewItemHref(basis.attemptId, basis.itemId)}
                              className={cn(
                                "inline-flex min-h-11 items-center gap-1 rounded-sm text-label font-semibold text-primary-text hover:underline",
                                focusRing,
                              )}
                            >
                              {t("focus.relatedQuestion")}
                              <ArrowUpRight aria-hidden className="size-4 shrink-0" />
                            </Link>
                          </div>
                        )}
                      </ListCard>
                    </div>
                  </CardListItem>
                );
              })}
            </CardList>
          ) : (
            <div
              ref={tableScrollerRef}
              role={tableOverflows ? "region" : undefined}
              aria-label={tableOverflows ? t("stats.topicTableLabel") : undefined}
              tabIndex={tableOverflows ? 0 : undefined}
              className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
            >
              <table
                aria-label={t("stats.topicTableLabel")}
                className="w-full border-collapse text-left tabular-nums"
              >
                <thead>
                  <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                    <th scope="col" className="px-4 py-3">
                      {t("stats.topicColumns.topic")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.topicColumns.sample")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.topicColumns.correct")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.topicColumns.partial")}
                    </th>
                    <th scope="col" className="px-3 py-3 text-right">
                      {t("stats.topicColumns.blank")}
                    </th>
                    {hasLevels && (
                      <th scope="col" className="px-3 py-3">
                        {t("stats.topicColumns.level")}
                      </th>
                    )}
                    <th scope="col" className="px-3 py-3">
                      {t("stats.topicColumns.label")}
                    </th>
                    <th scope="col" className="px-4 py-3 text-right">
                      {t("stats.topicColumns.basis")}
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-border">
                  {rows.map((row, idx) => {
                    const name = formatLocalizedName(
                      row.topicNameVi,
                      row.topicNameEn,
                      row.topicCode,
                      locale,
                    );
                    const basis = (row.basisItems ?? []).find((b) => Boolean(b.attemptId && b.itemId));
                    const missingSummary = buildMissingLabelSummary(row.label, t);
                    return (
                      <tr key={row.topicItemId ?? row.topicCode ?? idx}>
                        <th scope="row" className="px-4 py-3 font-semibold text-text">
                          {name}
                        </th>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.sampleQuestionCount ?? 0}
                        </td>
                        <td className="px-3 py-3 text-right font-semibold text-text">
                          {`${row.correctCount ?? 0}/${row.answeredCount ?? 0}`}
                        </td>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.partialCount ?? 0}
                        </td>
                        <td className="px-3 py-3 text-right text-text-secondary">
                          {row.blankCount ?? 0}
                        </td>
                        {hasLevels && (
                          <td className="px-3 py-3">
                            {row.level ? (
                              <LevelChip level={row.level} showNotEnough />
                            ) : (
                              <span className="text-text-muted">—</span>
                            )}
                          </td>
                        )}
                        <td className="px-3 py-3">
                          <div className="flex flex-col items-start gap-1">
                            {renderLabelChip(row)}
                            {missingSummary && (
                              <MissingSummaryInline
                                summary={missingSummary}
                                needPrefix={t("missing.needPrefix")}
                              />
                            )}
                          </div>
                        </td>
                        <td className="px-4 py-3 text-right whitespace-nowrap">
                          {basis?.attemptId && basis.itemId ? (
                            <Link
                              href={buildReviewItemHref(basis.attemptId, basis.itemId)}
                              className={cn(
                                "inline-flex min-h-10 items-center gap-1 rounded-sm text-label font-semibold text-primary-text hover:underline",
                                focusRing,
                              )}
                            >
                              {t("focus.relatedQuestion")}
                              <ArrowUpRight aria-hidden className="size-3.5 shrink-0" />
                            </Link>
                          ) : (
                            "—"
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
      )}
    </Card>
  );
}

function QuestionTypeStatsSection({
  rows,
}: {
  rows: readonly PracticeAnalysisQuestionTypeStat[];
}) {
  const t = useTranslations("analysis");
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    rows.length > 0,
    STATS_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(rows.length > 0 && !cardMode);

  if (rows.length === 0) return null;

  const renderLabelChip = (row: PracticeAnalysisQuestionTypeStat) => {
    const code = row.label?.code ?? (row.level?.code === "NOT_ENOUGH" ? "NOT_ENOUGH" : undefined);
    if (!code) return null;
    return (
      <StatusChip tone={labelTone(code)}>
        {isKnownLabelCode(code) ? t(`labels.${code}`) : code}
      </StatusChip>
    );
  };

  return (
    <Card padding="md" className="flex min-w-0 flex-col gap-4 border-border bg-surface">
      <div className="flex items-center gap-3">
        <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
        <h2 className="text-h3 font-bold text-text">{t("questionTypeStats.title")}</h2>
      </div>

      <div ref={containerRef} className="min-w-0">
        {cardMode ? (
          <CardList
            aria-label={t("questionTypeStats.tableLabel")}
            className="rounded-xl border border-border bg-surface"
          >
            {rows.map((row, idx) => {
              const name = formatQuestionTypeLabel(row.questionType, t);
              const rateText = formatRoundedPercent(row.rate) ?? "—";
              const missing = row.missingQuestions ?? 0;
              return (
                <CardListItem key={row.questionType ?? idx}>
                  <div className="min-w-0 flex-1">
                    <ListCard
                      title={name}
                      status={renderLabelChip(row)}
                      tags={
                        isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} />
                        ) : undefined
                      }
                      meta={[
                        { label: t("questionTypeStats.columns.sample"), value: row.sampleQuestions ?? 0 },
                        { label: t("questionTypeStats.columns.correct"), value: row.correct ?? 0 },
                        { label: t("questionTypeStats.columns.partial"), value: row.partial ?? 0 },
                        { label: t("questionTypeStats.columns.wrong"), value: row.wrong ?? 0 },
                        { label: t("questionTypeStats.columns.rate"), value: rateText },
                      ]}
                    >
                      {missing > 0 && (
                        <p className="text-caption text-text-muted tabular-nums">
                          {t("questionTypeStats.needMore", { count: missing })}
                        </p>
                      )}
                    </ListCard>
                  </div>
                </CardListItem>
              );
            })}
          </CardList>
        ) : (
          <div
            ref={tableScrollerRef}
            role={tableOverflows ? "region" : undefined}
            aria-label={tableOverflows ? t("questionTypeStats.tableLabel") : undefined}
            tabIndex={tableOverflows ? 0 : undefined}
            className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
          >
            <table
              aria-label={t("questionTypeStats.tableLabel")}
              className="w-full border-collapse text-left tabular-nums"
            >
              <thead>
                <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                  <th scope="col" className="px-4 py-3">
                    {t("questionTypeStats.columns.questionType")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("questionTypeStats.columns.sample")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("questionTypeStats.columns.correct")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("questionTypeStats.columns.partial")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("questionTypeStats.columns.wrong")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("questionTypeStats.columns.rate")}
                  </th>
                  <th scope="col" className="px-3 py-3">
                    {t("questionTypeStats.columns.level")}
                  </th>
                  <th scope="col" className="px-4 py-3">
                    {t("questionTypeStats.columns.label")}
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((row, idx) => {
                  const name = formatQuestionTypeLabel(row.questionType, t);
                  const rateText = formatRoundedPercent(row.rate) ?? "—";
                  const missing = row.missingQuestions ?? 0;
                  return (
                    <tr key={row.questionType ?? idx}>
                      <th scope="row" className="px-4 py-3 font-semibold text-text">
                        {name}
                      </th>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.sampleQuestions ?? 0}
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
                      <td className="px-3 py-3 text-right font-semibold text-text">
                        {rateText}
                      </td>
                      <td className="px-3 py-3">
                        {isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} />
                        ) : (
                          <span className="text-text-muted">—</span>
                        )}
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex flex-col items-start gap-1">
                          {renderLabelChip(row)}
                          {missing > 0 && (
                            <span className="text-caption text-text-muted tabular-nums">
                              {t("questionTypeStats.needMore", { count: missing })}
                            </span>
                          )}
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </Card>
  );
}

function DifficultyStatsSection({
  rows,
}: {
  rows: readonly PracticeAnalysisDifficultyStat[];
}) {
  const t = useTranslations("analysis");
  const locale = useLocale();
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    rows.length > 0,
    STATS_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(rows.length > 0 && !cardMode);

  if (rows.length === 0) return null;

  return (
    <Card padding="md" className="flex min-w-0 flex-col gap-4 border-border bg-surface">
      <div className="flex items-center gap-3">
        <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
        <h2 className="text-h3 font-bold text-text">{t("difficultyStats.title")}</h2>
      </div>

      <div ref={containerRef} className="min-w-0">
        {cardMode ? (
          <CardList
            aria-label={t("difficultyStats.tableLabel")}
            className="rounded-xl border border-border bg-surface"
          >
            {rows.map((row, idx) => {
              const name = formatDifficultyLabel(
                row.levelCode,
                row.nameVi,
                row.nameEn,
                locale,
                t,
              );
              const rateText = formatRoundedPercent(row.rate) ?? "—";
              return (
                <CardListItem key={row.levelItemId ?? row.levelCode ?? idx}>
                  <div className="min-w-0 flex-1">
                    <ListCard
                      title={name}
                      tags={
                        isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} />
                        ) : undefined
                      }
                      meta={[
                        { label: t("difficultyStats.columns.sample"), value: row.sampleQuestions ?? 0 },
                        { label: t("difficultyStats.columns.correct"), value: row.correct ?? 0 },
                        { label: t("difficultyStats.columns.rate"), value: rateText },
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
            aria-label={tableOverflows ? t("difficultyStats.tableLabel") : undefined}
            tabIndex={tableOverflows ? 0 : undefined}
            className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
          >
            <table
              aria-label={t("difficultyStats.tableLabel")}
              className="w-full border-collapse text-left tabular-nums"
            >
              <thead>
                <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                  <th scope="col" className="px-4 py-3">
                    {t("difficultyStats.columns.difficulty")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("difficultyStats.columns.sample")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("difficultyStats.columns.correct")}
                  </th>
                  <th scope="col" className="px-3 py-3 text-right">
                    {t("difficultyStats.columns.rate")}
                  </th>
                  <th scope="col" className="px-4 py-3">
                    {t("difficultyStats.columns.level")}
                  </th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {rows.map((row, idx) => {
                  const name = formatDifficultyLabel(
                    row.levelCode,
                    row.nameVi,
                    row.nameEn,
                    locale,
                    t,
                  );
                  const rateText = formatRoundedPercent(row.rate) ?? "—";
                  return (
                    <tr key={row.levelItemId ?? row.levelCode ?? idx}>
                      <th scope="row" className="px-4 py-3 font-semibold text-text">
                        {name}
                      </th>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.sampleQuestions ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right text-text-secondary">
                        {row.correct ?? 0}
                      </td>
                      <td className="px-3 py-3 text-right font-semibold text-text">
                        {rateText}
                      </td>
                      <td className="px-4 py-3">
                        {isRatedCompetencyLevelCode(row.level?.code) ? (
                          <LevelChip level={row.level} />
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
    </Card>
  );
}

export interface PracticeAnalysisViewProps {
  loadCurrentSession?: SessionLoader;
  loadAnalysis?: PracticeAnalysisLoader;
  loadCommentary?: CommentaryLoader;
  requestCommentary?: CommentaryRequester;
  recordView?: AiOutputViewRecorder;
  commentaryPollIntervalMs?: number;
}

export function PracticeAnalysisView({
  loadCurrentSession = loadSession,
  loadAnalysis = loadPracticeAnalysis,
  loadCommentary = loadPracticeCommentary,
  requestCommentary = requestPracticeCommentary,
  recordView,
  commentaryPollIntervalMs,
}: PracticeAnalysisViewProps = {}) {
  const t = useTranslations("analysis");
  const common = useTranslations("common");
  const locale = useLocale();
  const router = useRouter();
  const searchParams = useSearchParams();
  const queryClient = useQueryClient();

  const searchParamsKey = searchParams.toString();
  const filterState = useMemo(
    () => parseAnalysisSearchParams(new URLSearchParams(searchParamsKey)),
    [searchParamsKey],
  );

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const userId = sessionQuery.data?.id ?? null;
  const isStudent = sessionQuery.data?.access === "EXAM";

  const initialSubjectUuid = useMemo(
    () => resolveSubjectItemId(filterState.subject, undefined),
    [filterState.subject],
  );

  const apiParams = useMemo(
    () => ({
      ...(filterState.kind ? { kind: filterState.kind } : {}),
      ...(initialSubjectUuid ? { subjectItemId: initialSubjectUuid } : {}),
      range: filterState.range,
    }),
    [filterState.kind, initialSubjectUuid, filterState.range],
  );

  const analysisQuery = useQuery({
    queryKey: PRACTICE_ANALYSIS_QUERY_KEY(apiParams, userId),
    queryFn: () => loadAnalysis(apiParams),
    enabled: isStudent,
    retry: false,
  });

  const data = analysisQuery.data;

  const replaceFilters = useCallback(
    (next: AnalysisFilterState, seedData?: PracticeAnalysisResponse) => {
      if (seedData) {
        const nextSubjectUuid = resolveSubjectItemId(next.subject, seedData.filters?.availableSubjects);
        const nextParams = {
          ...(next.kind ? { kind: next.kind } : {}),
          ...(nextSubjectUuid ? { subjectItemId: nextSubjectUuid } : {}),
          range: next.range,
        };
        queryClient.setQueryData(PRACTICE_ANALYSIS_QUERY_KEY(nextParams, userId), seedData);
      }
      const qs = toAnalysisSearchString(next);
      router.replace(`/history/analysis?${qs}`, { scroll: false });
    },
    [queryClient, router, userId],
  );

  const resolvedSubjectFromCode = useMemo(
    () =>
      filterState.subject && !initialSubjectUuid
        ? resolveSubjectItemId(filterState.subject, data?.filters?.availableSubjects)
        : undefined,
    [data?.filters?.availableSubjects, filterState.subject, initialSubjectUuid],
  );

  useEffect(() => {
    if (!data?.filters?.selectedKindCode) return;
    const resolvedKind = data.filters.selectedKindCode;

    if (!filterState.kind) {
      replaceFilters(
        {
          kind: resolvedKind,
          subject: data.filters.selectedSubjectItemId ?? "",
          range: filterState.range,
        },
        data,
      );
      return;
    }

    if (resolvedSubjectFromCode) {
      replaceFilters({
        kind: filterState.kind,
        subject: resolvedSubjectFromCode,
        range: filterState.range,
      });
    }
  }, [data, filterState, resolvedSubjectFromCode, replaceFilters]);

  const effectiveKind = data?.filters?.selectedKindCode ?? filterState.kind;
  const effectiveSubjectId = data?.filters?.selectedSubjectItemId ?? initialSubjectUuid;
  const effectiveRange = filterState.range;
  const hasScoredAttempts = (data?.summary?.attemptCount ?? 0) > 0;

  const commentaryScope = useMemo<CommentaryScopeParams | null>(() => {
    if (!isStudent || !data || !effectiveKind || !hasScoredAttempts || resolvedSubjectFromCode) {
      return null;
    }
    return {
      kind: effectiveKind,
      ...(effectiveSubjectId ? { subjectItemId: effectiveSubjectId } : {}),
      range: effectiveRange,
    };
  }, [
    isStudent,
    data,
    effectiveKind,
    effectiveSubjectId,
    effectiveRange,
    hasScoredAttempts,
    resolvedSubjectFromCode,
  ]);

  const commentary = useCommentary(commentaryScope, {
    enabled: Boolean(commentaryScope),
    userId,
    locale,
    loadCommentary,
    requestCommentary,
    ...(recordView ? { recordView } : {}),
    ...(commentaryPollIntervalMs != null ? { pollIntervalMs: commentaryPollIntervalMs } : {}),
  });

  const displayedCommentaryOutput = displayedAiOutput(commentary.state);

  const isSessionOffline = sessionQuery.isPaused && !sessionQuery.data;
  const isAnalysisOffline = isStudent && analysisQuery.isPaused && !data;

  const availableKinds = useMemo(
    () => data?.filters?.availableKinds ?? [],
    [data?.filters?.availableKinds],
  );
  const availableSubjects = useMemo(
    () => data?.filters?.availableSubjects ?? [],
    [data?.filters?.availableSubjects],
  );

  const kindOptions = useMemo(
    () =>
      availableKinds
        .filter((item) => Boolean(item.code))
        .map((item) => ({
          value: item.code!,
          label: formatLocalizedName(item.nameVi, item.nameEn, item.code, locale),
        })),
    [availableKinds, locale],
  );

  const subjectOptions = useMemo(
    () => [
      { value: WHOLE_EXAM_SENTINEL, label: t("filters.wholeExam") },
      ...availableSubjects
        .filter((item) => Boolean(item.subjectItemId))
        .map((item) => ({
          value: item.subjectItemId!,
          label: formatLocalizedName(item.nameVi, item.nameEn, item.code, locale),
        })),
    ],
    [availableSubjects, locale, t],
  );

  const rangeOptions = useMemo(
    () =>
      ANALYSIS_RANGES.map((range) => ({
        value: range,
        label: t(`filters.ranges.${range}`),
      })),
    [t],
  );

  const selectedKindOption = availableKinds.find((item) => item.code === effectiveKind);
  const selectedKindName = selectedKindOption
    ? formatLocalizedName(
        selectedKindOption.nameVi,
        selectedKindOption.nameEn,
        selectedKindOption.code,
        locale,
      )
    : effectiveKind;

  const selectedSubjectOption = availableSubjects.find(
    (item) => item.subjectItemId === effectiveSubjectId,
  );
  const selectedSubjectName = selectedSubjectOption
    ? formatLocalizedName(
        selectedSubjectOption.nameVi,
        selectedSubjectOption.nameEn,
        selectedSubjectOption.code,
        locale,
      )
    : "";

  const isSubjectScope = Boolean(effectiveSubjectId);
  const currentHref = buildAnalysisHref({
    kind: effectiveKind || undefined,
    subject: effectiveSubjectId || undefined,
    range: effectiveRange,
  });
  useRecordListReturn("/history/analysis", currentHref);

  const notices = data?.notices ?? [];
  const partialNotice = notices.find((n) => n.code === "PARTIAL_SUBJECTS_PRACTICED");
  const hasNotEnoughDataNotice = notices.some((n) => n.code === "NOT_ENOUGH_DATA");

  const unpracticedMandatoryRows = useMemo(
    () => (data?.subjectStats ?? []).filter((row) => row.practiceStatus === "UNPRACTICED"),
    [data?.subjectStats],
  );

  const handleKindChange = (nextKind: string) => {
    replaceFilters(updateAnalysisFilters(filterState, { kind: nextKind }));
  };

  const handleSubjectChange = (nextSubject: string) => {
    replaceFilters(
      updateAnalysisFilters(
        { ...filterState, kind: effectiveKind || filterState.kind },
        { subject: nextSubject === WHOLE_EXAM_SENTINEL ? "" : nextSubject },
      ),
    );
  };

  const handleRangeChange = (nextRange: string) => {
    if (nextRange !== "D30" && nextRange !== "D90" && nextRange !== "ALL") return;
    replaceFilters(
      updateAnalysisFilters(
        { ...filterState, kind: effectiveKind || filterState.kind },
        { range: nextRange },
      ),
    );
  };

  return (
    <>
      <header className="flex flex-col gap-3">
        <div className="flex flex-col gap-1.5">
          <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
          <p className="text-body text-text-secondary">{t("subtitle")}</p>
        </div>
      </header>

      {sessionQuery.isLoading && !sessionQuery.isPaused && (
        <div
          role="status"
          aria-busy="true"
          aria-label={common("loading")}
          className="flex flex-col gap-4"
        >
          <Skeleton className="h-24 w-full rounded-2xl" />
          <Skeleton className="h-64 w-full rounded-2xl" />
        </div>
      )}

      {isSessionOffline && (
        <div className="rounded-2xl border border-border bg-surface p-6">
          <EmptyState
            headingLevel={2}
            icon={<WifiOff />}
            title={common("offline.title")}
            description={common("offline.description")}
            action={
              <Button
                type="button"
                variant="secondary"
                className="h-11"
                onClick={() => void sessionQuery.refetch()}
              >
                {common("retry")}
              </Button>
            }
          />
        </div>
      )}

      {sessionQuery.isError && !sessionQuery.isPaused && !sessionQuery.data && (
        <div className="rounded-2xl border border-border bg-surface p-6">
          <EmptyState
            headingLevel={2}
            icon={<TriangleAlert />}
            title={t("error.title")}
            description={t("error.description")}
            action={
              <Button
                type="button"
                variant="secondary"
                className="h-11"
                onClick={() => void sessionQuery.refetch()}
              >
                {common("retry")}
              </Button>
            }
          />
        </div>
      )}

      {sessionQuery.data && sessionQuery.data.access === "MANAGE" && (
        <div className="rounded-2xl border border-border bg-surface p-6">
          <EmptyState
            headingLevel={2}
            icon={<ShieldCheck />}
            title={t("adminNotice.title")}
            description={t("adminNotice.description")}
            action={
              <Button asChild className="h-11">
                <a href={adminUrl()}>{t("adminNotice.cta")}</a>
              </Button>
            }
          />
        </div>
      )}

      {isStudent && isAnalysisOffline && (
        <div className="rounded-2xl border border-border bg-surface p-6">
          <EmptyState
            headingLevel={2}
            icon={<WifiOff />}
            title={common("offline.title")}
            description={common("offline.description")}
            action={
              <Button
                type="button"
                variant="secondary"
                className="h-11"
                onClick={() => void analysisQuery.refetch()}
              >
                {common("retry")}
              </Button>
            }
          />
        </div>
      )}

      {isStudent && !isAnalysisOffline && analysisQuery.isLoading && !data && (
        <div
          role="status"
          aria-busy="true"
          aria-label={t("loading")}
          className="flex flex-col gap-4 rounded-2xl border border-border bg-surface p-5"
        >
          <Skeleton className="h-12 w-full" />
          <Skeleton className="h-36 w-full" />
          <Skeleton className="h-44 w-full" />
          <p className="text-caption text-text-muted">{t("loading")}</p>
        </div>
      )}

      {isStudent && !isAnalysisOffline && analysisQuery.isError && !data && (
        <div
          role="alert"
          className="flex flex-col items-center gap-3 rounded-2xl border border-border bg-surface px-6 py-12 text-center"
        >
          <span
            aria-hidden
            className="grid size-12 place-items-center rounded-xl bg-danger-bg text-danger [&_svg]:size-6"
          >
            <TriangleAlert />
          </span>
          <h2 className="text-title font-semibold text-text">{t("error.title")}</h2>
          <p className="max-w-sm text-body text-text-muted">{t("error.description")}</p>
          <Button
            type="button"
            variant="secondary"
            className="h-11"
            onClick={() => void analysisQuery.refetch()}
          >
            {common("retry")}
          </Button>
        </div>
      )}

      {isStudent && !isAnalysisOffline && data && (
        <div className="flex min-w-0 flex-col gap-5">
          {kindOptions.length > 0 && (
            <section
              aria-label={t("filters.label")}
              className="flex flex-wrap items-end gap-3 rounded-2xl border border-border bg-surface p-4 sm:p-5"
            >
              <div className="flex min-w-0 flex-[1_1_11rem] flex-col gap-1">
                <label
                  htmlFor="analysis-kind"
                  className="text-caption font-medium text-text-secondary"
                >
                  {t("filters.kind")}
                </label>
                <Select
                  id="analysis-kind"
                  size="lg"
                  options={kindOptions}
                  value={effectiveKind}
                  onValueChange={handleKindChange}
                />
              </div>

              <div className="flex min-w-0 flex-[1_1_13rem] flex-col gap-1">
                <label
                  htmlFor="analysis-scope"
                  className="text-caption font-medium text-text-secondary"
                >
                  {t("filters.scope")}
                </label>
                <Select
                  id="analysis-scope"
                  size="lg"
                  options={subjectOptions}
                  value={effectiveSubjectId ?? WHOLE_EXAM_SENTINEL}
                  onValueChange={handleSubjectChange}
                />
              </div>

              <div className="flex min-w-0 flex-[1_1_11rem] flex-col gap-1">
                <label
                  htmlFor="analysis-range"
                  className="text-caption font-medium text-text-secondary"
                >
                  {t("filters.range")}
                </label>
                <Select
                  id="analysis-range"
                  size="lg"
                  options={rangeOptions}
                  value={effectiveRange}
                  onValueChange={handleRangeChange}
                />
              </div>
            </section>
          )}

          {!hasScoredAttempts ? (
            <div className="rounded-2xl border border-border bg-surface p-6">
              <EmptyState
                headingLevel={2}
                icon={<SearchX />}
                title={t("empty.title")}
                description={t("empty.description")}
                action={
                  kindOptions.length === 0 ? (
                    <Button asChild className="h-11">
                      <Link href="/home">{t("empty.toMyExams")}</Link>
                    </Button>
                  ) : undefined
                }
              />
            </div>
          ) : (
            <>
              <div className="flex flex-col gap-2 rounded-xl border border-border bg-subtle px-4 py-3 text-body text-text-secondary tabular-nums">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                    <strong className="font-semibold text-text">
                      {isSubjectScope && selectedSubjectName
                        ? t("summary.attemptsSubject", {
                            count: data.summary?.attemptCount ?? 0,
                            subject: selectedSubjectName,
                          })
                        : t("summary.attemptsOnly", { count: data.summary?.attemptCount ?? 0 })}
                    </strong>
                    <span>·</span>
                    <span>
                      {t("summary.completion", {
                        answered: data.summary?.answeredCount ?? 0,
                        countable: data.summary?.countableCount ?? 0,
                        rate: formatAnalysisPercent(data.summary?.completionRate, locale),
                      })}
                    </span>
                  </div>
                  <span className="text-caption font-medium text-text-secondary">
                    {data.summary?.answeredCount
                      ? t("summary.accuracy", {
                          rate: formatAnalysisPercent(data.summary.accuracyRate, locale),
                        })
                      : `— (${t("summary.noAnswered")})`}
                  </span>
                </div>

                {isSubjectScope && data.level && (
                  <div className="flex flex-wrap items-center gap-2 border-t border-border/60 pt-2">
                    <LevelChip level={data.level} showNotEnough />
                  </div>
                )}

                {!isSubjectScope && data.examLevel && (
                  <div className="flex flex-wrap items-center gap-2 border-t border-border/60 pt-2">
                    {isRatedCompetencyLevelCode(data.examLevel.level?.code) ? (
                      <>
                        <span className="text-caption font-semibold text-text-secondary">
                          {t("examLevel.label")}:
                        </span>
                        <LevelChip level={data.examLevel.level} />
                      </>
                    ) : (
                      <p className="text-caption text-text-secondary">
                        <span className="font-semibold text-text">{t("examLevel.notEnough")}</span>
                        {(data.examLevel.missingSubjects ?? []).length > 0 && (
                          <>
                            {" · "}
                            {t("examLevel.missingSubjects", {
                              subjects: (data.examLevel.missingSubjects ?? [])
                                .map((s) => formatLocalizedName(s.nameVi, s.nameEn, s.code, locale))
                                .join(", "),
                            })}
                          </>
                        )}
                      </p>
                    )}
                  </div>
                )}
              </div>

              {partialNotice && (
                <div
                  role="status"
                  className="flex flex-col gap-2 rounded-xl border border-info/30 bg-info-bg px-4 py-3 text-body text-text"
                >
                  <div className="flex items-start gap-2.5">
                    <Info aria-hidden className="mt-0.5 size-4.5 shrink-0 text-info" />
                    <div className="flex min-w-0 flex-col gap-1">
                      <strong className="font-semibold text-info">
                        {t("notices.partialSubjectsTitle")}
                      </strong>
                      <p className="text-text-secondary">
                        {t("notices.partialSubjects", {
                          subjects: (isEnglishLocale(locale)
                            ? readStringArrayParam(partialNotice, "practicedSubjectNamesEn")
                            : readStringArrayParam(partialNotice, "practicedSubjectNamesVi")
                          ).join(", ") || readStringArrayParam(partialNotice, "practicedSubjectCodes").join(", "),
                          examKind:
                            selectedKindName || readStringParam(partialNotice, "examKindCode"),
                        })}
                      </p>
                    </div>
                  </div>
                  {unpracticedMandatoryRows.length > 0 && (
                    <div className="flex flex-wrap gap-2 pl-7">
                      {unpracticedMandatoryRows.map((row) => (
                        <StatusChip
                          key={row.subjectItemId ?? row.subjectCode}
                          tone={practiceStatusTone("UNPRACTICED")}
                        >
                          {t("notices.unpracticedTag", {
                            subject: formatLocalizedName(
                              row.subjectNameVi,
                              row.subjectNameEn,
                              row.subjectCode,
                              locale,
                            ),
                          })}
                        </StatusChip>
                      ))}
                    </div>
                  )}
                </div>
              )}

              <FocusList
                selectedKind={effectiveKind}
                selectedSubjectId={effectiveSubjectId}
                selectedRange={effectiveRange}
                isSubjectScope={isSubjectScope}
                crossSubjectPriorityEnabled={data.crossSubjectPriorityEnabled === true}
                focusItems={data.focusItems ?? []}
                scopeLabel={data.scopeLabel}
                subjectStats={data.subjectStats}
                hasNotEnoughDataNotice={hasNotEnoughDataNotice}
                commentaryState={commentary.state}
                currentHref={currentHref}
                onSelectSubject={handleSubjectChange}
                onCreateCommentary={commentary.requestNow}
                onRetryCommentary={commentary.retry}
                onMarkCommentaryViewed={commentary.markViewed}
              />

              <section aria-labelledby="analysis-strengths-heading" className="flex min-w-0 flex-col gap-3.5">
                <div className="flex items-center gap-3">
                  <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-success" />
                  <h2 id="analysis-strengths-heading" className="text-h3 font-bold text-text">
                    {t("strengths.title")}
                  </h2>
                </div>

                {(data.strengthItems ?? []).length === 0 ? (
                  <Card padding="md" className="border-border bg-surface">
                    <p className="text-body text-text-secondary">{t("strengths.empty")}</p>
                  </Card>
                ) : (
                  <div className="grid grid-cols-[repeat(auto-fit,minmax(min(18rem,100%),1fr))] gap-3.5">
                    {(data.strengthItems ?? []).map((item, idx) => {
                      const subjectName = formatLocalizedName(
                        item.subjectNameVi,
                        item.subjectNameEn,
                        item.subjectCode,
                        locale,
                      );
                      const topicName = formatLocalizedName(
                        item.topicNameVi,
                        item.topicNameEn,
                        item.topicCode,
                        locale,
                      );
                      const title =
                        item.kind === "TOPIC"
                          ? isSubjectScope
                            ? topicName
                            : `${subjectName} · ${topicName}`
                          : subjectName;
                      const aiNote = matchStrengthCommentary(
                        displayedCommentaryOutput?.content,
                        item.kind,
                        item.subjectItemId,
                        item.topicItemId,
                      );
                      return (
                        <Card
                          key={`${item.kind}-${item.subjectItemId ?? ""}-${item.topicItemId ?? idx}`}
                          padding="md"
                          className="flex min-w-0 flex-col gap-2.5 border-border bg-surface"
                        >
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <h3 className="text-title font-bold wrap-break-word text-text">
                              {title}
                            </h3>
                            <div className="flex flex-wrap items-center gap-1.5">
                              <StatusChip tone={labelTone("STRENGTH")}>
                                {t("labels.STRENGTH")}
                              </StatusChip>
                              <LevelChip level={item.level} />
                            </div>
                          </div>
                          <p className="text-body text-text-secondary tabular-nums">
                            {t("focus.evidence", {
                              correct: item.correctCount ?? 0,
                              total: item.sampleQuestionCount ?? 0,
                              attempts: item.sampleAttemptCount ?? 0,
                            })}
                          </p>
                          {aiNote && <StrengthCommentaryNote item={aiNote} />}
                        </Card>
                      );
                    })}
                  </div>
                )}
              </section>

              <ScoreTrend
                points={data.progress ?? []}
                topics={data.topicStats}
                isSubjectScope={isSubjectScope}
                stability={data.stability}
                trend={data.trend}
                trendCommentary={displayedCommentaryOutput?.content?.trend}
              />

              {isSubjectScope ? (
                <>
                  <QuestionTypeStatsSection rows={data.questionTypeStats ?? []} />
                  <DifficultyStatsSection rows={data.difficultyStats ?? []} />
                  <TopicStatsSection rows={data.topicStats ?? []} />
                </>
              ) : (
                <SubjectStatsSection
                  rows={data.subjectStats ?? []}
                  fullExamScores={data.fullExamScores}
                  selectedKind={effectiveKind}
                  selectedRange={effectiveRange}
                  onSelectSubject={handleSubjectChange}
                />
              )}
            </>
          )}
        </div>
      )}
    </>
  );
}
