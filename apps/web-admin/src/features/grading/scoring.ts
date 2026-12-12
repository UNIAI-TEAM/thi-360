import { roundScoreForDisplay, SCORE_DISPLAY_DECIMALS, SCORE_DISPLAY_FORMAT } from "@/features/exams/display-number";
import type { GradingRubricCriterionView } from "./types";

export const SCORE_DECIMALS = SCORE_DISPLAY_DECIMALS;
export const COMMENT_MAX = 2000;
export const SCORE_NUMBER_FORMAT = SCORE_DISPLAY_FORMAT;

const SCORE_PATTERN = new RegExp(`^\\d+([.,]\\d{1,${SCORE_DECIMALS}})?$`);

export type ScoreUnit = 0.01 | 0.0001;

export function parseScore(value: string): number {
  const trimmed = value.trim();
  if (!SCORE_PATTERN.test(trimmed)) return Number.NaN;
  return Number(trimmed.replace(",", "."));
}

export function roundScore(value: number): number {
  return roundScoreForDisplay(value);
}

export function sumScores(values: ReadonlyArray<number | null | undefined>): number {
  return roundScore(values.reduce<number>((total, value) => total + (value ?? 0), 0));
}

/** R-6: step unit is 0.01 when pointsMax is a multiple of 0.01, otherwise 0.0001. */
export function scoreUnitOf(pointsMax: number): ScoreUnit {
  if (!Number.isFinite(pointsMax) || pointsMax <= 0) return 0.01;
  const scaled = Math.round(pointsMax * 10_000);
  return scaled % 100 === 0 ? 0.01 : 0.0001;
}

export function isMultipleOfUnit(value: number, unit: ScoreUnit): boolean {
  if (!Number.isFinite(value)) return false;
  const scaled = Math.round(value * 10_000);
  if (Math.abs(value * 10_000 - scaled) > 1e-6) return false;
  return scaled % (unit === 0.01 ? 100 : 1) === 0;
}

/** Scaled criterion max from the attempt (R-6); falls back to legacy `points` when `max` is omitted. */
export function criterionMaxOf(
  criterion: Pick<GradingRubricCriterionView, "max" | "points">,
  fallbackPointsMax: number,
): number {
  return criterion.max ?? criterion.points ?? fallbackPointsMax;
}

export type ScoreIssue = "invalid" | "tooHigh" | "required" | "invalidStep";

export function checkScoreInput(
  value: string,
  max: number,
  required: boolean,
  unit?: ScoreUnit,
): ScoreIssue | null {
  if (value.trim() === "") return required ? "required" : null;
  const score = parseScore(value);
  if (!Number.isFinite(score)) return "invalid";
  if (score > max) return "tooHigh";
  if (unit !== undefined && !isMultipleOfUnit(score, unit)) return "invalidStep";
  return null;
}

export function formatScoreInput(score: number | null | undefined, decimalSeparator: string): string {
  if (score === null || score === undefined || !Number.isFinite(score)) return "";
  return String(roundScore(score)).replace(".", decimalSeparator);
}

export function isValidCalendarDate(dateStr: string): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateStr.trim());
  if (!match) return false;
  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const check = new Date(Date.UTC(year, month - 1, day));
  return (
    !Number.isNaN(check.getTime()) &&
    check.getUTCFullYear() === year &&
    check.getUTCMonth() === month - 1 &&
    check.getUTCDate() === day
  );
}
