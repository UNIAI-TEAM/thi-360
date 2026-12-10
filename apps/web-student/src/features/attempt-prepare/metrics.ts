import { roundScoreValue } from "@thi360/ui";
import type { AttemptPrepareResponse } from "./api";

export interface SelectedPathMetrics {
  partCount: number;
  questionCount: number | null;
  durationMinutes: number | null;
  maxPoints: number | null;
}

export function resolveSelectedPathMetrics(prepare: AttemptPrepareResponse): SelectedPathMetrics {
  const partCount = prepare.parts.length;
  let questionSum = 0;
  let hasQuestionCount = false;
  let pointsSum = 0;
  let hasMaxPoints = false;
  let durationSum = 0;
  let hasPartDuration = false;

  for (const part of prepare.parts) {
    if (typeof part.questionCount === "number") {
      questionSum += part.questionCount;
      hasQuestionCount = true;
    }
    if (typeof part.maxPoints === "number") {
      pointsSum += part.maxPoints;
      hasMaxPoints = true;
    }
    if (typeof part.durationMinutes === "number") {
      durationSum += part.durationMinutes;
      hasPartDuration = true;
    }
  }

  return {
    partCount,
    questionCount: hasQuestionCount ? questionSum : null,
    durationMinutes:
      typeof prepare.durationMinutes === "number"
        ? prepare.durationMinutes
        : hasPartDuration
          ? durationSum
          : null,
    maxPoints: hasMaxPoints ? roundScoreValue(pointsSum) : null,
  };
}
