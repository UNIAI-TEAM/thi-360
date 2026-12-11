"use client";

import { useQuery } from "@tanstack/react-query";
import {
  Button,
  Card,
  EmptyState,
  SectionTitle,
  Select,
  Skeleton,
  StatusChip,
  type StatusTone,
  cn,
} from "@thi360/ui";
import { Award, TrendingDown, TrendingUp, TriangleAlert } from "lucide-react";
import { useFormatter, useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { formatDisplayScore } from "@/features/exams/display-number";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import {
  type StudentPracticeAnalysis,
  type UsersApiDeps,
  USERS_QUERY_KEYS,
} from "../api";

const MAX_HIGHLIGHT_ITEMS = 5;
const MAX_RECENT_PROGRESS_ITEMS = 5;

const LEVEL_TONES: Record<string, StatusTone> = {
  EXCELLENT: "success",
  GOOD: "success",
  FAIR: "info",
  AVERAGE: "neutral",
  WEAK: "warning",
  VERY_WEAK: "danger",
  NOT_ENOUGH: "neutral",
};

const TREND_TONES: Record<string, StatusTone> = {
  IMPROVING: "success",
  DECLINING: "danger",
  FLAT: "neutral",
};

type FocusItem = NonNullable<StudentPracticeAnalysis["focusItems"]>[number];
type StrengthItem = NonNullable<StudentPracticeAnalysis["strengthItems"]>[number];
type FullScoreItem = NonNullable<StudentPracticeAnalysis["fullExamScores"]>[number];
type ProgressItem = NonNullable<StudentPracticeAnalysis["progress"]>[number];

function pickLocalizedName(
  nameVi: string | null | undefined,
  nameEn: string | null | undefined,
  fallback: string | null | undefined,
  locale: string,
): { label: string; isFallbackOnly: boolean } {
  const isEn = locale.toLowerCase().startsWith("en");
  const primary = isEn ? nameEn : nameVi;
  const secondary = isEn ? nameVi : nameEn;
  if (primary && primary.trim()) {
    return { label: primary.trim(), isFallbackOnly: false };
  }
  if (secondary && secondary.trim()) {
    return { label: secondary.trim(), isFallbackOnly: isEn && Boolean(nameVi?.trim()) };
  }
  return { label: fallback?.trim() || "—", isFallbackOnly: false };
}

function formatScorePair(
  score: number | null | undefined,
  scaleMax: number | null | undefined,
  format: ReturnType<typeof useFormatter>,
): string {
  if (score == null || !Number.isFinite(score)) return "—";
  const scoreText = formatDisplayScore(format, score);
  if (scaleMax != null && Number.isFinite(scaleMax) && scaleMax > 0) {
    return `${scoreText} / ${formatDisplayScore(format, scaleMax)}`;
  }
  return scoreText;
}

function formatPercent(rate: number | null | undefined, format: ReturnType<typeof useFormatter>): string {
  if (rate == null || !Number.isFinite(rate)) return "—";
  return `${format.number(Math.round(rate * 100))}%`;
}

function formatShortDate(iso: string | null | undefined, format: ReturnType<typeof useFormatter>): string {
  if (!iso) return "—";
  const parsed = new Date(iso);
  if (Number.isNaN(parsed.getTime())) return "—";
  return format.dateTime(parsed, "date");
}

function resolveScoreSummary(scores: readonly FullScoreItem[] | undefined): {
  latest: FullScoreItem | null;
  highest: FullScoreItem | null;
} {
  if (!scores || scores.length === 0) {
    return { latest: null, highest: null };
  }
  const valid = scores.filter(
    (item) => item.displayScore != null && Number.isFinite(item.displayScore),
  );
  if (valid.length === 0) {
    return { latest: null, highest: null };
  }
  let latest = valid[0]!;
  let highest = valid[0]!;
  for (const item of valid.slice(1)) {
    const itemTime = Date.parse(item.finishedAt ?? "");
    const latestTime = Date.parse(latest.finishedAt ?? "");
    if (Number.isFinite(itemTime) && (!Number.isFinite(latestTime) || itemTime > latestTime)) {
      latest = item;
    }
    const itemRatio =
      item.scaleMax && item.scaleMax > 0 ? item.displayScore! / item.scaleMax : item.displayScore!;
    const bestRatio =
      highest.scaleMax && highest.scaleMax > 0
        ? highest.displayScore! / highest.scaleMax
        : highest.displayScore!;
    if (itemRatio > bestRatio) {
      highest = item;
    }
  }
  return { latest, highest };
}

function resolveItemTitleAndSubtitle(
  item: FocusItem | StrengthItem,
  locale: string,
): { title: string; titleExamContent: boolean; subtitle: string | null; subtitleExamContent: boolean } {
  const isTopic = item.kind === "TOPIC" && (item.topicNameVi || item.topicNameEn || item.topicCode);
  const subject = pickLocalizedName(item.subjectNameVi, item.subjectNameEn, item.subjectCode, locale);
  if (isTopic) {
    const topic = pickLocalizedName(item.topicNameVi, item.topicNameEn, item.topicCode, locale);
    return {
      title: topic.label,
      titleExamContent: topic.isFallbackOnly,
      subtitle: subject.label !== "—" ? subject.label : null,
      subtitleExamContent: subject.isFallbackOnly,
    };
  }
  return {
    title: subject.label,
    titleExamContent: subject.isFallbackOnly,
    subtitle: null,
    subtitleExamContent: false,
  };
}

function resolveItemAccuracyRate(item: FocusItem | StrengthItem): number | null {
  if (item.level?.rate != null && Number.isFinite(item.level.rate)) {
    return item.level.rate;
  }
  if (item.sampleQuestionCount && item.sampleQuestionCount > 0 && item.correctCount != null) {
    return item.correctCount / item.sampleQuestionCount;
  }
  return null;
}

interface SparklinePoint {
  key: string;
  dateLabel: string;
  rate: number;
  rateLabel: string;
  x: number;
  y: number;
}

function buildSparklinePoints(
  progress: readonly ProgressItem[],
  format: ReturnType<typeof useFormatter>,
): { ordered: ProgressItem[]; plotted: SparklinePoint[] } {
  const ordered = [...progress].sort((a, b) => {
    const diff = Date.parse(a.finishedAt ?? "") - Date.parse(b.finishedAt ?? "");
    if (Number.isFinite(diff) && diff !== 0) return diff;
    return (a.attemptId ?? "").localeCompare(b.attemptId ?? "");
  });
  const total = ordered.length;
  const xForIndex = (index: number) =>
    total <= 1 ? 210 : 38 + (index * 364) / (total - 1);

  const plotted: SparklinePoint[] = [];
  ordered.forEach((point, index) => {
    if (point.noAnsweredItems || point.accuracyRate == null || !Number.isFinite(point.accuracyRate)) {
      return;
    }
    const clamped = Math.max(0, Math.min(1, point.accuracyRate));
    plotted.push({
      key: point.attemptId ?? `pt-${index}`,
      dateLabel: formatShortDate(point.finishedAt, format),
      rate: clamped,
      rateLabel: formatPercent(clamped, format),
      x: xForIndex(index),
      y: 78 - 62 * clamped,
    });
  });
  return { ordered, plotted };
}

export interface CompetencyAssessmentCardProps {
  userId: string;
  enabled: boolean;
  getUserPracticeAnalysis: UsersApiDeps["getUserPracticeAnalysis"];
}

export function CompetencyAssessmentCard({
  userId,
  enabled,
  getUserPracticeAnalysis,
}: CompetencyAssessmentCardProps) {
  const t = useTranslations("users");
  const common = useTranslations("common");
  const format = useFormatter();
  const locale = useLocale();
  const [selectedKind, setSelectedKind] = useState<string | undefined>(undefined);

  const queryKey = USERS_QUERY_KEYS.practiceAnalysis(userId, selectedKind);
  const analysisQuery = useQuery({
    queryKey,
    queryFn: () => getUserPracticeAnalysis(userId, selectedKind ? { kind: selectedKind } : undefined),
    enabled,
    placeholderData: keepPreviousWhileSameScope(queryKey),
  });

  const data = analysisQuery.data;
  const availableKinds = useMemo(() => data?.filters?.availableKinds ?? [], [data?.filters?.availableKinds]);
  const activeKindCode = selectedKind ?? data?.filters?.selectedKindCode ?? undefined;

  const kindOptions = useMemo(
    () =>
      availableKinds
        .filter((k): k is typeof k & { code: string } => Boolean(k.code))
        .map((kind) => ({
          value: kind.code,
          label: pickLocalizedName(kind.nameVi, kind.nameEn, kind.code, locale).label,
        })),
    [availableKinds, locale],
  );

  const scoreSummary = useMemo(
    () => resolveScoreSummary(data?.fullExamScores),
    [data?.fullExamScores],
  );

  const strengths = useMemo(
    () => (data?.strengthItems ?? []).slice(0, MAX_HIGHLIGHT_ITEMS),
    [data?.strengthItems],
  );

  const focusItems = useMemo(
    () => (data?.focusItems ?? []).slice(0, MAX_HIGHLIGHT_ITEMS),
    [data?.focusItems],
  );

  const progressModel = useMemo(
    () => buildSparklinePoints(data?.progress ?? [], format),
    [data?.progress, format],
  );

  const recentProgress = useMemo(
    () => [...progressModel.ordered].reverse().slice(0, MAX_RECENT_PROGRESS_ITEMS),
    [progressModel.ordered],
  );

  const overallLevelCode = data?.examLevel?.level?.code ?? data?.level?.code ?? null;
  const trendCode = data?.trend?.code ?? null;
  const trendTone = trendCode && Object.hasOwn(TREND_TONES, trendCode) ? TREND_TONES[trendCode] : undefined;

  const hasData = Boolean(
    data &&
      availableKinds.length > 0 &&
      (data.filters?.selectedKindCode != null || (data.summary?.attemptCount ?? 0) > 0),
  );

  const renderLevelChip = (code: string | null | undefined) => {
    const tone = code && Object.hasOwn(LEVEL_TONES, code) ? LEVEL_TONES[code] : undefined;
    if (!code || !tone) return null;
    return (
      <StatusChip tone={tone}>
        {t(`learning.assessment.levels.${code}`)}
      </StatusChip>
    );
  };

  return (
    <Card
      data-slot="learning-profile-block"
      data-block="assessments"
      padding="none"
      className="flex flex-col overflow-hidden @2xl:col-span-2"
    >
      <div
        className={cn(
          "flex flex-wrap items-center justify-between gap-3",
          hasData ? "border-b border-border px-4 py-3" : "px-6 pt-6 pb-2",
        )}
      >
        <SectionTitle
          title={t("learning.blocks.assessments.title")}
          count={hasData && data?.summary?.attemptCount ? format.number(data.summary.attemptCount) : undefined}
        />
        {hasData && kindOptions.length > 0 && activeKindCode && (
          <div className="flex min-w-0 items-center gap-2">
            <label
              htmlFor={`assessment-kind-${userId}`}
              className="text-caption font-medium whitespace-nowrap text-text-secondary"
            >
              {t("learning.assessment.examKindLabel")}
            </label>
            <div className="w-80 max-w-full">
              <Select
                id={`assessment-kind-${userId}`}
                size="md"
                className="[&>span:first-child]:truncate"
                searchable={false}
                options={kindOptions}
                value={activeKindCode}
                onValueChange={(next) => setSelectedKind(next)}
              />
            </div>
          </div>
        )}
      </div>

      {analysisQuery.isLoading ? (
        <div
          role="status"
          aria-label={common("loading")}
          className="flex flex-col gap-4 p-4"
        >
          <div className="grid grid-cols-2 gap-3 @xl:grid-cols-4">
            <Skeleton className="h-18 w-full" />
            <Skeleton className="h-18 w-full" />
            <Skeleton className="h-18 w-full" />
            <Skeleton className="h-18 w-full" />
          </div>
          <div className="grid grid-cols-1 gap-4 @xl:grid-cols-2">
            <Skeleton className="h-28 w-full" />
            <Skeleton className="h-28 w-full" />
          </div>
        </div>
      ) : analysisQuery.isError ? (
        <EmptyState
          icon={<TriangleAlert />}
          headingLevel={3}
          title={t("learning.assessment.errorTitle")}
          description={t("learning.assessment.errorDescription")}
          action={
            <Button
              variant="secondary"
              loading={analysisQuery.isFetching}
              onClick={() => void analysisQuery.refetch()}
            >
              {common("retry")}
            </Button>
          }
          className="py-8"
        />
      ) : !hasData || !data ? (
        <EmptyState
          icon={<Award />}
          headingLevel={3}
          title={t("learning.emptyTitle")}
          description={t("learning.blocks.assessments.description")}
          className="py-8"
        />
      ) : (
        <div
          aria-busy={analysisQuery.isFetching || undefined}
          className={cn(
            "flex flex-col gap-4 p-4 transition-opacity",
            analysisQuery.isFetching && "opacity-65",
          )}
        >
          <dl className="grid grid-cols-2 gap-3 @xl:grid-cols-4">
            <div className="flex flex-col gap-1 rounded-xl border border-border bg-subtle px-3.5 py-3">
              <dt className="text-caption font-medium text-text-muted">
                {t("learning.assessment.latestScore")}
              </dt>
              <dd className="text-title font-semibold text-text tabular-nums">
                {formatScorePair(scoreSummary.latest?.displayScore, scoreSummary.latest?.scaleMax, format)}
              </dd>
              {scoreSummary.latest?.finishedAt && (
                <span className="text-caption text-text-muted tabular-nums">
                  {formatShortDate(scoreSummary.latest.finishedAt, format)}
                </span>
              )}
            </div>

            <div className="flex flex-col gap-1 rounded-xl border border-border bg-subtle px-3.5 py-3">
              <dt className="text-caption font-medium text-text-muted">
                {t("learning.assessment.highestScore")}
              </dt>
              <dd className="text-title font-semibold text-text tabular-nums">
                {formatScorePair(scoreSummary.highest?.displayScore, scoreSummary.highest?.scaleMax, format)}
              </dd>
              {scoreSummary.highest?.finishedAt && (
                <span className="text-caption text-text-muted tabular-nums">
                  {formatShortDate(scoreSummary.highest.finishedAt, format)}
                </span>
              )}
            </div>

            <div className="flex flex-col gap-1 rounded-xl border border-border bg-subtle px-3.5 py-3">
              <dt className="text-caption font-medium text-text-muted">
                {t("learning.assessment.accuracyRate")}
              </dt>
              <dd className="flex flex-wrap items-center gap-2">
                <span className="text-title font-semibold text-text tabular-nums">
                  {formatPercent(data.summary?.accuracyRate, format)}
                </span>
                {renderLevelChip(overallLevelCode)}
              </dd>
            </div>

            <div className="flex flex-col gap-1 rounded-xl border border-border bg-subtle px-3.5 py-3">
              <dt className="text-caption font-medium text-text-muted">
                {t("learning.assessment.analyzedAttempts")}
              </dt>
              <dd className="flex flex-wrap items-center gap-2">
                <span className="text-title font-semibold text-text tabular-nums">
                  {format.number(data.summary?.attemptCount ?? 0)}
                </span>
                {trendCode && trendTone && (
                  <StatusChip tone={trendTone}>
                    {t(`learning.assessment.trends.${trendCode}`)}
                  </StatusChip>
                )}
              </dd>
            </div>
          </dl>

          <div className="grid grid-cols-1 gap-4 @xl:grid-cols-2">
            <section
              aria-label={t("learning.assessment.strengthsTitle")}
              className="flex flex-col gap-2.5 rounded-xl border border-border bg-surface p-3.5"
            >
              <div className="flex items-center justify-between gap-2">
                <h4 className="flex items-center gap-1.5 text-label font-semibold text-text">
                  <TrendingUp aria-hidden className="size-4 text-success" />
                  <span>{t("learning.assessment.strengthsTitle")}</span>
                </h4>
                {strengths.length > 0 && (
                  <span className="text-caption text-text-muted tabular-nums">
                    {format.number(strengths.length)}
                  </span>
                )}
              </div>
              {strengths.length === 0 ? (
                <p className="text-caption text-text-muted">{t("learning.assessment.strengthsEmpty")}</p>
              ) : (
                <ul className="divide-y divide-border">
                  {strengths.map((item, idx) => {
                    const { title, titleExamContent, subtitle, subtitleExamContent } =
                      resolveItemTitleAndSubtitle(item, locale);
                    const rate = resolveItemAccuracyRate(item);
                    const key = item.topicItemId ?? item.subjectItemId ?? `str-${idx}`;
                    return (
                      <li key={key} className="flex items-center justify-between gap-3 py-2 first:pt-0 last:pb-0">
                        <div className="flex min-w-0 flex-col">
                          <span
                            data-exam-content={titleExamContent ? "" : undefined}
                            className="truncate text-body font-medium text-text"
                          >
                            {title}
                          </span>
                          {subtitle && (
                            <span
                              data-exam-content={subtitleExamContent ? "" : undefined}
                              className="truncate text-caption text-text-muted"
                            >
                              {subtitle}
                            </span>
                          )}
                        </div>
                        <div className="flex shrink-0 items-center gap-2">
                          <span className="text-body font-semibold text-success tabular-nums">
                            {formatPercent(rate, format)}
                          </span>
                          {renderLevelChip(item.level?.code)}
                        </div>
                      </li>
                    );
                  })}
                </ul>
              )}
            </section>

            <section
              aria-label={t("learning.assessment.needsWorkTitle")}
              className="flex flex-col gap-2.5 rounded-xl border border-border bg-surface p-3.5"
            >
              <div className="flex items-center justify-between gap-2">
                <h4 className="flex items-center gap-1.5 text-label font-semibold text-text">
                  <TrendingDown aria-hidden className="size-4 text-warning" />
                  <span>{t("learning.assessment.needsWorkTitle")}</span>
                </h4>
                {focusItems.length > 0 && (
                  <span className="text-caption text-text-muted tabular-nums">
                    {format.number(focusItems.length)}
                  </span>
                )}
              </div>
              {focusItems.length === 0 ? (
                <p className="text-caption text-text-muted">{t("learning.assessment.needsWorkEmpty")}</p>
              ) : (
                <ul className="divide-y divide-border">
                  {focusItems.map((item, idx) => {
                    const { title, titleExamContent, subtitle, subtitleExamContent } =
                      resolveItemTitleAndSubtitle(item, locale);
                    const rate = resolveItemAccuracyRate(item);
                    const key = item.topicItemId ?? item.subjectItemId ?? `focus-${idx}`;
                    return (
                      <li key={key} className="flex items-center justify-between gap-3 py-2 first:pt-0 last:pb-0">
                        <div className="flex min-w-0 flex-col">
                          <span
                            data-exam-content={titleExamContent ? "" : undefined}
                            className="truncate text-body font-medium text-text"
                          >
                            {title}
                          </span>
                          {subtitle && (
                            <span
                              data-exam-content={subtitleExamContent ? "" : undefined}
                              className="truncate text-caption text-text-muted"
                            >
                              {subtitle}
                            </span>
                          )}
                        </div>
                        <div className="flex shrink-0 items-center gap-2">
                          <span className="text-body font-semibold text-warning tabular-nums">
                            {formatPercent(rate, format)}
                          </span>
                          {renderLevelChip(item.level?.code)}
                        </div>
                      </li>
                    );
                  })}
                </ul>
              )}
            </section>
          </div>

          {progressModel.ordered.length > 0 && (
            <section
              aria-label={t("learning.assessment.progressTitle")}
              className="flex flex-col gap-3 rounded-xl border border-border bg-subtle p-3.5"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h4 className="text-label font-semibold text-text">
                  {t("learning.assessment.progressTitle")}
                </h4>
                <span className="text-caption text-text-muted tabular-nums">
                  {t("learning.assessment.progressCount", {
                    count: format.number(progressModel.ordered.length),
                  })}
                </span>
              </div>

              {progressModel.plotted.length > 0 && (
                <figure className="flex min-w-0 flex-col">
                  <svg
                    role="img"
                    aria-label={t("learning.assessment.sparklineAriaLabel")}
                    viewBox="0 0 420 96"
                    className="h-24 w-full text-primary-600"
                  >
                    {[0, 0.5, 1].map((tick) => {
                      const y = 78 - 62 * tick;
                      return (
                        <g key={tick}>
                          <line
                            x1={34}
                            x2={406}
                            y1={y}
                            y2={y}
                            stroke="currentColor"
                            strokeOpacity={0.18}
                            strokeDasharray="3 4"
                          />
                          <text
                            x={28}
                            y={y + 3.5}
                            textAnchor="end"
                            fontSize="10"
                            fill="currentColor"
                            opacity={0.7}
                          >
                            {`${Math.round(tick * 100)}%`}
                          </text>
                        </g>
                      );
                    })}
                    {progressModel.plotted.length > 1 && (
                      <polyline
                        points={progressModel.plotted.map((p) => `${p.x},${p.y}`).join(" ")}
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2.25"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                      />
                    )}
                    {progressModel.plotted.map((p) => (
                      <g key={p.key}>
                        <circle
                          cx={p.x}
                          cy={p.y}
                          r={4}
                          fill="currentColor"
                          stroke="var(--color-surface)"
                          strokeWidth="1.75"
                        >
                          <title>{`${p.dateLabel}: ${p.rateLabel}`}</title>
                        </circle>
                      </g>
                    ))}
                  </svg>
                  <ol className="sr-only">
                    {progressModel.plotted.map((p) => (
                      <li key={p.key}>{`${p.dateLabel}: ${p.rateLabel}`}</li>
                    ))}
                  </ol>
                </figure>
              )}

              <ul className="divide-y divide-border rounded-lg border border-border bg-surface px-3">
                {recentProgress.map((point, idx) => {
                  const hasFullScore =
                    point.fullExamScore != null && Number.isFinite(point.fullExamScore);
                  return (
                    <li
                      key={point.attemptId ?? `recent-${idx}`}
                      className="flex items-center justify-between gap-3 py-2 text-caption"
                    >
                      <div className="flex min-w-0 items-center gap-2.5">
                        <span className="shrink-0 font-medium text-text-muted tabular-nums">
                          {formatShortDate(point.finishedAt, format)}
                        </span>
                        <span
                          data-exam-content=""
                          className="truncate font-medium text-text"
                        >
                          {point.examName?.trim() || "—"}
                        </span>
                      </div>
                      <span className="shrink-0 font-semibold text-text tabular-nums">
                        {hasFullScore
                          ? formatScorePair(point.fullExamScore, point.fullExamScaleMax, format)
                          : formatPercent(point.accuracyRate, format)}
                      </span>
                    </li>
                  );
                })}
              </ul>
            </section>
          )}
        </div>
      )}
    </Card>
  );
}
