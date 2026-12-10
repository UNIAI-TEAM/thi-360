import type { StatusTone } from "@thi360/ui";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import type {
  PracticeAnalysisLabel,
  PracticeAnalysisPracticePlan,
  PracticeAnalysisStability,
  PracticeAnalysisTrend,
} from "./api";

export type KnownLabelCode = "NO_DATA" | "NOT_ENOUGH" | "STRENGTH" | "NEEDS_WORK" | "NEUTRAL";
export type KnownPracticeStatus = "PRACTICED" | "NOT_ENOUGH_SAMPLE" | "UNPRACTICED";
export type KnownCompetencyLevelCode =
  | "EXCELLENT"
  | "GOOD"
  | "FAIR"
  | "AVERAGE"
  | "WEAK"
  | "VERY_WEAK"
  | "NOT_ENOUGH";
export type RatedCompetencyLevelCode = Exclude<KnownCompetencyLevelCode, "NOT_ENOUGH">;
export type KnownQuestionTypeCode =
  | "SINGLE_CHOICE"
  | "MULTIPLE_CHOICE"
  | "TRUE_FALSE"
  | "SHORT_ANSWER"
  | "CLOZE"
  | "MATCHING"
  | "ESSAY";
export type KnownDifficultyLevelCode = "NB" | "TH" | "VD" | "VDC" | "UNASSIGNED";
export type KnownStabilityCode = "STEADY" | "VARIABLE" | "ERRATIC" | "NOT_ENOUGH";
export type KnownTrendCode = "IMPROVING" | "DECLINING" | "FLAT" | "NOT_ENOUGH";

export type AnalysisTranslateFn = (key: string, values?: Record<string, string | number>) => string;

export interface LevelChipData {
  code?: string;
  rate?: number;
  wilsonLower?: number;
  wilsonUpper?: number;
}

const SHORT_DATE_FORMAT = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "2-digit",
  timeZone: APP_TIME_ZONE,
});

const FULL_DATE_FORMAT = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  timeZone: APP_TIME_ZONE,
});

export function isKnownLabelCode(code: string | undefined): code is KnownLabelCode {
  return (
    code === "NO_DATA" ||
    code === "NOT_ENOUGH" ||
    code === "STRENGTH" ||
    code === "NEEDS_WORK" ||
    code === "NEUTRAL"
  );
}

export function isKnownPracticeStatus(status: string | undefined): status is KnownPracticeStatus {
  return status === "PRACTICED" || status === "NOT_ENOUGH_SAMPLE" || status === "UNPRACTICED";
}

export function labelTone(code: string | undefined): StatusTone {
  switch (code) {
    case "STRENGTH":
      return "success";
    case "NEEDS_WORK":
      return "warning";
    case "NOT_ENOUGH":
      return "info";
    case "NO_DATA":
    case "NEUTRAL":
    default:
      return "neutral";
  }
}

export function practiceStatusTone(status: string | undefined): StatusTone {
  switch (status) {
    case "PRACTICED":
      return "success";
    case "NOT_ENOUGH_SAMPLE":
      return "info";
    case "UNPRACTICED":
    default:
      return "neutral";
  }
}

export function isEnglishLocale(locale: string): boolean {
  return locale.toLowerCase().startsWith("en");
}

export function formatLocalizedName(
  nameVi: string | undefined,
  nameEn: string | undefined,
  code: string | undefined,
  locale: string,
): string {
  const en = nameEn?.trim();
  const vi = nameVi?.trim();
  if (isEnglishLocale(locale)) {
    return en || vi || code || "—";
  }
  return vi || en || code || "—";
}

export function formatAnalysisPercent(rate: number | null | undefined, locale: string): string {
  if (rate == null || !Number.isFinite(rate)) {
    return "—";
  }
  const pct = Math.round(rate * 1000) / 10;
  const formatted = new Intl.NumberFormat(isEnglishLocale(locale) ? "en-US" : "vi-VN", {
    minimumFractionDigits: Number.isInteger(pct) ? 0 : 1,
    maximumFractionDigits: 1,
  }).format(pct);
  return `${formatted}%`;
}

export function formatShortDate(iso: string | undefined): string {
  if (!iso) return "—";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const parts = Object.fromEntries(
    SHORT_DATE_FORMAT.formatToParts(date).map((part) => [part.type, part.value]),
  );
  return `${parts.day}/${parts.month}`;
}

export function formatFullDate(iso: string | undefined): string {
  if (!iso) return "—";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const parts = Object.fromEntries(
    FULL_DATE_FORMAT.formatToParts(date).map((part) => [part.type, part.value]),
  );
  return `${parts.day}/${parts.month}/${parts.year}`;
}

export interface MissingStrandSummary {
  key: string;
  name: string;
  actual: number;
  required: number;
  missing: number;
  text: string;
}

export interface MissingLabelSummary {
  have: string;
  need: string[];
  needText: string;
  strands: MissingStrandSummary[];
  hasSampleGap: boolean;
}

export function buildMissingLabelSummary(
  label: PracticeAnalysisLabel | undefined,
  t: AnalysisTranslateFn,
): MissingLabelSummary | null {
  if (!label || label.code !== "NOT_ENOUGH") {
    return null;
  }

  const sample = label.sampleQuestions ?? 0;
  const required = label.requiredQuestions ?? 0;
  const attempts = label.sampleAttempts ?? 0;
  const missingQuestions = Math.max(0, label.missingQuestions ?? 0);
  const missingAttempts = Math.max(0, label.missingAttempts ?? 0);

  const strands: MissingStrandSummary[] = (label.missingStrands ?? [])
    .map((strand, index) => {
      const actual = strand.actualCount ?? 0;
      const strandRequired = strand.requiredCount ?? 0;
      const missing =
        strand.missingCount != null
          ? Math.max(0, strand.missingCount)
          : Math.max(0, strandRequired - actual);
      const name = strand.name ?? strand.strandKey ?? "—";
      return {
        key: strand.strandKey ?? `${name}-${index}`,
        name,
        actual,
        required: strandRequired,
        missing,
        text: t("missing.strandItem", {
          name,
          actual,
          required: strandRequired,
          missing,
        }),
      };
    })
    .filter((strand) => strand.missing > 0)
    .sort((a, b) => b.missing - a.missing);

  const hasSampleGap = missingQuestions > 0 || missingAttempts > 0;
  const need: string[] = [];

  if (hasSampleGap) {
    if (missingQuestions > 0) {
      need.push(t("missing.needQuestions", { count: missingQuestions }));
    }
    if (missingAttempts > 0) {
      need.push(t("missing.needAttempts", { count: missingAttempts }));
    }
    if (strands.length > 0) {
      need.push(t("missing.needStrands", { count: strands.length }));
    }
  } else if (label.coverageUnknown) {
    need.push(t("missing.needCoverageUnknown"));
  } else if (strands.length > 0) {
    need.push(t("missing.needStrands", { count: strands.length }));
  }

  return {
    have: t("missing.have", { sample, required, attempts }),
    need,
    needText: need.join(" · "),
    strands,
    hasSampleGap,
  };
}

export function buildReviewItemHref(attemptId: string, itemId: string): string {
  return `/attempts/${encodeURIComponent(attemptId)}/review#item-${encodeURIComponent(itemId)}`;
}

export function isKnownCompetencyLevelCode(code: string | undefined): code is KnownCompetencyLevelCode {
  return (
    code === "EXCELLENT" ||
    code === "GOOD" ||
    code === "FAIR" ||
    code === "AVERAGE" ||
    code === "WEAK" ||
    code === "VERY_WEAK" ||
    code === "NOT_ENOUGH"
  );
}

export function isRatedCompetencyLevelCode(code: string | undefined): code is RatedCompetencyLevelCode {
  return isKnownCompetencyLevelCode(code) && code !== "NOT_ENOUGH";
}

export function isKnownQuestionTypeCode(code: string | undefined): code is KnownQuestionTypeCode {
  return (
    code === "SINGLE_CHOICE" ||
    code === "MULTIPLE_CHOICE" ||
    code === "TRUE_FALSE" ||
    code === "SHORT_ANSWER" ||
    code === "CLOZE" ||
    code === "MATCHING" ||
    code === "ESSAY"
  );
}

export function isKnownDifficultyLevelCode(code: string | undefined): code is KnownDifficultyLevelCode {
  return (
    code === "NB" ||
    code === "TH" ||
    code === "VD" ||
    code === "VDC" ||
    code === "UNASSIGNED"
  );
}

export function isKnownStabilityCode(code: string | undefined): code is KnownStabilityCode {
  return code === "STEADY" || code === "VARIABLE" || code === "ERRATIC" || code === "NOT_ENOUGH";
}

export function isKnownTrendCode(code: string | undefined): code is KnownTrendCode {
  return code === "IMPROVING" || code === "DECLINING" || code === "FLAT" || code === "NOT_ENOUGH";
}

export function formatRoundedPercent(rate: number | null | undefined): string | null {
  if (rate == null || !Number.isFinite(rate)) {
    return null;
  }
  return `${Math.round(rate * 100)}%`;
}

export function formatLevelChipText(
  level: LevelChipData | undefined,
  t: AnalysisTranslateFn,
  options?: { includeRange?: boolean; showNotEnough?: boolean },
): string | null {
  if (!level?.code || !isKnownCompetencyLevelCode(level.code)) {
    return null;
  }
  if (level.code === "NOT_ENOUGH") {
    return options?.showNotEnough ? t("levels.NOT_ENOUGH") : null;
  }
  const label = t(`levels.${level.code}`);
  const rateText = formatRoundedPercent(level.rate);
  if (!rateText) {
    return label;
  }
  const includeRange = options?.includeRange !== false;
  if (
    includeRange &&
    level.wilsonLower != null &&
    Number.isFinite(level.wilsonLower) &&
    level.wilsonUpper != null &&
    Number.isFinite(level.wilsonUpper)
  ) {
    return t("levels.withRange", {
      level: label,
      rate: rateText,
      low: Math.round(level.wilsonLower * 100),
      high: Math.round(level.wilsonUpper * 100),
    });
  }
  return t("levels.withRate", { level: label, rate: rateText });
}

export function formatQuestionTypeLabel(
  questionType: string | undefined,
  t: AnalysisTranslateFn,
): string {
  if (isKnownQuestionTypeCode(questionType)) {
    return t(`questionTypes.${questionType}`);
  }
  return questionType ?? "—";
}

export function formatDifficultyLabel(
  levelCode: string | undefined,
  nameVi: string | undefined,
  nameEn: string | undefined,
  locale: string,
  t: AnalysisTranslateFn,
): string {
  const fallback = isKnownDifficultyLevelCode(levelCode)
    ? t(`difficultyLevels.${levelCode}`)
    : levelCode;
  return formatLocalizedName(nameVi, nameEn, fallback, locale);
}

export function formatPointsNumber(value: number, locale: string): string {
  const rounded = Math.round(value * 10) / 10;
  return new Intl.NumberFormat(isEnglishLocale(locale) ? "en-US" : "vi-VN", {
    minimumFractionDigits: Number.isInteger(rounded) ? 0 : 1,
    maximumFractionDigits: 1,
  }).format(rounded);
}

export function formatSignedDeltaPoints(deltaPoints: number, locale: string): string {
  const rounded = Math.round(deltaPoints * 10) / 10;
  if (rounded > 0) {
    return `+${formatPointsNumber(rounded, locale)}`;
  }
  if (rounded < 0) {
    return `\u2212${formatPointsNumber(Math.abs(rounded), locale)}`;
  }
  return "0";
}

export function formatStabilityText(
  stability: PracticeAnalysisStability | undefined,
  locale: string,
  t: AnalysisTranslateFn,
): string | null {
  if (!stability?.code || !isKnownStabilityCode(stability.code)) {
    return null;
  }
  const status = t(`stability.${stability.code}`);
  if (
    stability.code === "NOT_ENOUGH" ||
    stability.stdDevPoints == null ||
    !Number.isFinite(stability.stdDevPoints)
  ) {
    return status;
  }
  return t("stability.withPoints", {
    status,
    points: formatPointsNumber(stability.stdDevPoints, locale),
  });
}

export function formatTrendText(
  trend: PracticeAnalysisTrend | undefined,
  locale: string,
  t: AnalysisTranslateFn,
): string | null {
  if (!trend?.code || !isKnownTrendCode(trend.code)) {
    return null;
  }
  const status = t(`trend.${trend.code}`);
  if (
    trend.code === "NOT_ENOUGH" ||
    trend.deltaPoints == null ||
    !Number.isFinite(trend.deltaPoints)
  ) {
    return status;
  }
  return t("trend.withPoints", {
    status,
    points: formatSignedDeltaPoints(trend.deltaPoints, locale),
  });
}

export function formatPracticePlanText(
  plan: PracticeAnalysisPracticePlan | undefined,
  t: AnalysisTranslateFn,
): string | null {
  if (plan?.kind !== "PRACTICE") {
    return null;
  }
  const parts: string[] = [];
  if (plan.questionCount != null && plan.questionCount > 0) {
    parts.push(t("practicePlan.questionCount", { count: plan.questionCount }));
  }
  if (plan.levelCode && isKnownDifficultyLevelCode(plan.levelCode)) {
    parts.push(t(`difficultyLevels.${plan.levelCode}`));
  }
  const types = (plan.questionTypes ?? [])
    .map((qt) => formatQuestionTypeLabel(qt, t))
    .filter((label) => label !== "—");
  if (types.length > 0) {
    parts.push(types.join(", "));
  }
  return parts.length > 0 ? parts.join(" · ") : null;
}
