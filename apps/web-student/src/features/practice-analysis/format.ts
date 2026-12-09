import type { StatusTone } from "@thi360/ui";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import type { PracticeAnalysisLabel } from "./api";

export type KnownLabelCode = "NO_DATA" | "NOT_ENOUGH" | "STRENGTH" | "NEEDS_WORK" | "NEUTRAL";
export type KnownPracticeStatus = "PRACTICED" | "NOT_ENOUGH_SAMPLE" | "UNPRACTICED";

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

export function buildMissingLabelLines(
  label: PracticeAnalysisLabel | undefined,
  t: (key: string, values?: Record<string, string | number>) => string,
): string[] {
  if (!label || label.code !== "NOT_ENOUGH") {
    return [];
  }
  const lines: string[] = [];
  const sample = label.sampleQuestions ?? 0;
  const required = label.requiredQuestions ?? 0;
  const attempts = label.sampleAttempts ?? 0;
  const missingQuestions = label.missingQuestions ?? 0;
  const missingAttempts = label.missingAttempts ?? 0;

  if (missingQuestions > 0 && missingAttempts > 0) {
    lines.push(
      t("missing.questionsAndAttempts", {
        sample,
        required,
        attempts,
        missingQuestions,
        missingAttempts,
      }),
    );
  } else if (missingQuestions > 0) {
    lines.push(
      t("missing.questionsOnly", {
        sample,
        required,
        attempts,
        missingQuestions,
      }),
    );
  } else if (missingAttempts > 0) {
    lines.push(
      t("missing.attemptsOnly", {
        sample,
        required,
        attempts,
        missingAttempts,
      }),
    );
  }

  for (const strand of label.missingStrands ?? []) {
    lines.push(
      t("missing.strand", {
        name: strand.name ?? strand.strandKey ?? "—",
        actual: strand.actualCount ?? 0,
        required: strand.requiredCount ?? 0,
        missing: strand.missingCount ?? 0,
      }),
    );
  }

  if (label.coverageUnknown) {
    lines.push(t("missing.coverageUnknown"));
  }

  return lines;
}

export function buildReviewItemHref(attemptId: string, itemId: string): string {
  return `/attempts/${encodeURIComponent(attemptId)}/review#item-${encodeURIComponent(itemId)}`;
}
