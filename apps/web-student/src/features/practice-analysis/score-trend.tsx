"use client";

import {
  Card,
  CardList,
  CardListItem,
  ListCard,
  Select,
  cn,
  focusRingInset,
  formatDate,
  useCardMode,
} from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { useInlineOverflow } from "@/features/attempt-result/use-inline-overflow";
import type {
  PracticeAnalysisMilestone,
  PracticeAnalysisProgressPoint,
  PracticeAnalysisStability,
  PracticeAnalysisTopicRow,
  PracticeAnalysisTrend,
} from "./api";
import { TrendCommentaryNote } from "./commentary-content";
import {
  formatAnalysisPercent,
  formatLocalizedName,
  formatStabilityText,
  formatTrendText,
  isKnownLabelCode,
} from "./format";

const PROGRESS_CARD_BREAKPOINT = 540;
const SUBJECT_MILESTONE_SENTINEL = "__SUBJECT__";

export interface ProgressPlotPoint {
  attemptId: string;
  dateLabel: string;
  scope: string;
  accuracyRate: number;
  rateLabel: string;
  x: number;
  y: number;
  milestones: readonly PracticeAnalysisMilestone[];
}

export interface ProgressRowModel {
  attemptId: string;
  dateLabel: string;
  scope: string;
  rateLabel: string;
  noAnsweredItems: boolean;
  milestones: readonly PracticeAnalysisMilestone[];
}

export interface ProgressChartModel {
  rows: ProgressRowModel[];
  plotted: ProgressPlotPoint[];
  milestoneEvents: Array<{
    attemptId: string;
    dateLabel: string;
    milestone: PracticeAnalysisMilestone;
  }>;
  noAnsweredDates: string[];
}

export function selectMilestonesForPoint(
  point: PracticeAnalysisProgressPoint,
  selectedTopicId: string | null,
): readonly PracticeAnalysisMilestone[] {
  if (selectedTopicId) {
    return (point.topicMilestones ?? []).filter((m) => m.targetId === selectedTopicId);
  }
  return point.milestones ?? [];
}

export function buildProgressChartModel(
  points: readonly PracticeAnalysisProgressPoint[],
  locale: string,
  selectedTopicId: string | null = null,
): ProgressChartModel {
  const ordered = [...points].sort((a, b) => {
    const timeDiff = Date.parse(a.finishedAt ?? "") - Date.parse(b.finishedAt ?? "");
    if (Number.isFinite(timeDiff) && timeDiff !== 0) return timeDiff;
    return (a.attemptId ?? "").localeCompare(b.attemptId ?? "");
  });

  const rows: ProgressRowModel[] = [];
  const milestoneEvents: ProgressChartModel["milestoneEvents"] = [];
  const noAnsweredDates: string[] = [];

  const totalCount = ordered.length;
  const xForIndex = (index: number) =>
    totalCount <= 1 ? 260 : 44 + (index * 432) / (totalCount - 1);

  const plotted: ProgressPlotPoint[] = [];

  ordered.forEach((point, index) => {
    const attemptId = point.attemptId ?? `attempt-${index}`;
    const dateLabel = formatDate(point.finishedAt, { fallback: "—" });
    const scope = point.attemptScope ?? "FULL";
    const milestones = selectMilestonesForPoint(point, selectedTopicId);
    const noAnswered = point.noAnsweredItems === true || point.accuracyRate == null;
    const rateLabel = noAnswered ? "—" : formatAnalysisPercent(point.accuracyRate, locale);

    rows.push({
      attemptId,
      dateLabel,
      scope,
      rateLabel,
      noAnsweredItems: noAnswered,
      milestones,
    });

    for (const milestone of milestones) {
      milestoneEvents.push({ attemptId, dateLabel, milestone });
    }

    if (noAnswered) {
      noAnsweredDates.push(dateLabel);
      return;
    }

    const clamped = Math.max(0, Math.min(1, point.accuracyRate!));
    plotted.push({
      attemptId,
      dateLabel,
      scope,
      accuracyRate: clamped,
      rateLabel,
      x: xForIndex(index),
      y: 144 - 116 * clamped,
      milestones,
    });
  });

  return { rows, plotted, milestoneEvents, noAnsweredDates };
}

export function ScoreTrend({
  points,
  topics,
  isSubjectScope,
  stability,
  trend,
  trendCommentary,
}: {
  points: readonly PracticeAnalysisProgressPoint[];
  topics?: readonly PracticeAnalysisTopicRow[];
  isSubjectScope: boolean;
  stability?: PracticeAnalysisStability;
  trend?: PracticeAnalysisTrend;
  trendCommentary?: string;
}) {
  const t = useTranslations("analysis.progress");
  const analysisT = useTranslations("analysis");
  const labelT = useTranslations("analysis.labels");
  const locale = useLocale();
  const [selectedTopicId, setSelectedTopicId] = useState<string>(SUBJECT_MILESTONE_SENTINEL);
  const stabilityText = formatStabilityText(stability, locale, analysisT);
  const trendText = formatTrendText(trend, locale, analysisT);

  const activeTopicId = useMemo(() => {
    if (!isSubjectScope || selectedTopicId === SUBJECT_MILESTONE_SENTINEL) return null;
    const exists = (topics ?? []).some((row) => row.topicItemId === selectedTopicId);
    return exists ? selectedTopicId : null;
  }, [isSubjectScope, selectedTopicId, topics]);

  const model = useMemo(
    () => buildProgressChartModel(points, locale, activeTopicId),
    [points, locale, activeTopicId],
  );

  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(
    model.rows.length > 0,
    PROGRESS_CARD_BREAKPOINT,
  );
  const [tableScrollerRef, tableOverflows] = useInlineOverflow(model.rows.length > 0 && !cardMode);

  const topicOptions = useMemo(() => {
    if (!isSubjectScope || !topics || topics.length === 0) return [];
    return [
      { value: SUBJECT_MILESTONE_SENTINEL, label: t("topicFilterSubject") },
      ...topics
        .filter((row) => Boolean(row.topicItemId))
        .map((row) => ({
          value: row.topicItemId!,
          label: formatLocalizedName(row.topicNameVi, row.topicNameEn, row.topicCode, locale),
        })),
    ];
  }, [isSubjectScope, topics, locale, t]);

  const resolveScopeText = (scope: string) => {
    if (scope === "FULL" || scope === "PART" || scope === "SUBJECT") {
      return t(`attemptScopes.${scope}`);
    }
    return scope;
  };

  const resolveLabelText = (code: string | undefined) => {
    if (isKnownLabelCode(code)) {
      return labelT(code);
    }
    return code ?? "—";
  };

  return (
    <Card padding="md" className="flex min-w-0 flex-col gap-4 border-border bg-surface">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
          <h2 className="text-h3 font-bold text-text">{t("title")}</h2>
        </div>
        {topicOptions.length > 1 && (
          <div className="flex min-w-0 items-center gap-2">
            <label
              htmlFor="analysis-progress-topic"
              className="text-caption font-medium whitespace-nowrap text-text-secondary"
            >
              {t("topicFilterLabel")}
            </label>
            <div className="w-48 max-w-full">
              <Select
                id="analysis-progress-topic"
                size="md"
                options={topicOptions}
                value={activeTopicId ?? SUBJECT_MILESTONE_SENTINEL}
                onValueChange={setSelectedTopicId}
              />
            </div>
          </div>
        )}
      </div>

      {(stabilityText || trendText) && (
        <dl className="flex flex-col gap-1 rounded-xl border border-border bg-subtle px-4 py-3 text-body tabular-nums">
          {stabilityText && (
            <div className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
              <dt className="text-caption font-semibold text-text-secondary">
                {analysisT("stability.label")}:
              </dt>
              <dd className="text-text">{stabilityText}</dd>
            </div>
          )}
          {trendText && (
            <div className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
              <dt className="text-caption font-semibold text-text-secondary">
                {analysisT("trend.label")}:
              </dt>
              <dd className="text-text">{trendText}</dd>
            </div>
          )}
        </dl>
      )}

      {trendCommentary?.trim() && <TrendCommentaryNote trend={trendCommentary} />}

      {model.rows.length === 0 ? (
        <p className="text-body text-text-muted">{t("empty")}</p>
      ) : (
        <>
          <figure className="flex min-w-0 flex-col gap-2 rounded-xl border border-border bg-subtle p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <figcaption className="text-label font-semibold text-text">
                {t("chartHeading")}
              </figcaption>
              {model.milestoneEvents.length > 0 && (
                <span className="inline-flex items-center gap-1.5 text-caption font-medium text-warning">
                  <span aria-hidden className="size-2.5 rounded-full bg-warning" />
                  {t("milestoneLegend")}
                </span>
              )}
            </div>

            {model.plotted.length > 0 && (
              <svg
                role="img"
                aria-label={t("chartLabel")}
                viewBox="0 0 520 176"
                className="h-44 w-full text-primary-600"
              >
                {[0, 0.5, 1].map((tick) => {
                  const y = 144 - 116 * tick;
                  return (
                    <g key={tick}>
                      <line
                        x1={40}
                        x2={492}
                        y1={y}
                        y2={y}
                        stroke="currentColor"
                        strokeOpacity={0.18}
                        strokeDasharray="3 4"
                      />
                      <text
                        x={34}
                        y={y + 4}
                        textAnchor="end"
                        fontSize="11"
                        fill="currentColor"
                        opacity={0.7}
                      >
                        {`${Math.round(tick * 100)}%`}
                      </text>
                    </g>
                  );
                })}

                {model.plotted.length > 1 && (
                  <polyline
                    points={model.plotted.map((point) => `${point.x},${point.y}`).join(" ")}
                    fill="none"
                    stroke="currentColor"
                    strokeWidth="2.5"
                    strokeLinecap="round"
                    strokeLinejoin="round"
                  />
                )}

                {model.plotted.map((point) => {
                  const hasMilestone = point.milestones.length > 0;
                  return (
                    <g key={point.attemptId}>
                      {hasMilestone && (
                        <line
                          x1={point.x}
                          x2={point.x}
                          y1={24}
                          y2={144}
                          stroke="var(--color-warning)"
                          strokeWidth="1.5"
                          strokeDasharray="3 3"
                        />
                      )}
                      <circle
                        cx={point.x}
                        cy={point.y}
                        r={hasMilestone ? 6 : 4.5}
                        fill={hasMilestone ? "var(--color-warning)" : "currentColor"}
                        stroke="var(--color-surface)"
                        strokeWidth="2"
                      >
                        <title>{`${point.dateLabel}: ${point.rateLabel}`}</title>
                      </circle>
                      <text
                        x={point.x}
                        y={164}
                        textAnchor="middle"
                        fontSize="11"
                        fill="currentColor"
                        opacity={0.75}
                      >
                        {point.dateLabel}
                      </text>
                    </g>
                  );
                })}
              </svg>
            )}

            <ol className="sr-only">
              {model.rows.map((row) => (
                <li key={row.attemptId}>
                  {t("srPoint", {
                    date: row.dateLabel,
                    rate: row.noAnsweredItems ? t("noAnsweredRowNote") : row.rateLabel,
                  })}
                </li>
              ))}
            </ol>
          </figure>

          <div ref={containerRef} className="min-w-0">
            {cardMode ? (
              <CardList aria-label={t("tableLabel")} className="rounded-xl border border-border bg-surface">
                {model.rows.map((row) => (
                  <CardListItem key={row.attemptId}>
                    <div className="min-w-0 flex-1">
                      <ListCard
                        title={<span className="tabular-nums">{row.dateLabel}</span>}
                        meta={[
                          { label: t("columns.scope"), value: resolveScopeText(row.scope) },
                          {
                            label: t("columns.accuracy"),
                            value: row.noAnsweredItems ? "—" : row.rateLabel,
                          },
                        ]}
                      />
                    </div>
                  </CardListItem>
                ))}
              </CardList>
            ) : (
              <div
                ref={tableScrollerRef}
                role={tableOverflows ? "region" : undefined}
                aria-label={tableOverflows ? t("tableLabel") : undefined}
                tabIndex={tableOverflows ? 0 : undefined}
                className={cn("overflow-x-auto rounded-xl border border-border", focusRingInset)}
              >
                <table
                  aria-label={t("tableLabel")}
                  className="w-full border-collapse text-left tabular-nums"
                >
                  <thead>
                    <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                      <th scope="col" className="px-4 py-2.5">
                        {t("columns.date")}
                      </th>
                      <th scope="col" className="px-3 py-2.5">
                        {t("columns.scope")}
                      </th>
                      <th scope="col" className="px-4 py-2.5 text-right">
                        {t("columns.accuracy")}
                      </th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-border">
                    {model.rows.map((row) => (
                      <tr key={row.attemptId}>
                        <td className="px-4 py-2.5 font-medium text-text">{row.dateLabel}</td>
                        <td className="px-3 py-2.5 text-text-secondary">
                          {resolveScopeText(row.scope)}
                        </td>
                        <td className="px-4 py-2.5 text-right font-semibold text-text">
                          {row.rateLabel}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>

          {model.milestoneEvents.length > 0 && (
            <ul className="flex flex-col gap-1 text-body text-text-secondary">
              {model.milestoneEvents.map((event, idx) => (
                <li key={`${event.attemptId}-${event.milestone.targetId ?? idx}`}>
                  {t("milestoneChange", {
                    date: event.dateLabel,
                    target: formatLocalizedName(
                      event.milestone.targetNameVi,
                      event.milestone.targetNameEn,
                      event.milestone.targetCode,
                      locale,
                    ),
                    from: resolveLabelText(event.milestone.fromLabel),
                    to: resolveLabelText(event.milestone.toLabel),
                  })}
                </li>
              ))}
            </ul>
          )}

          {model.noAnsweredDates.length > 0 && (
            <p className="text-caption text-text-muted">
              {t("noAnsweredFootnote", { dates: model.noAnsweredDates.join(", ") })}
            </p>
          )}
        </>
      )}
    </Card>
  );
}
