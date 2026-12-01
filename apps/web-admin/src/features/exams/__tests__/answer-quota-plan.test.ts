import { describe, expect, it } from "vitest";
import cases from "../../../../../../contracts/exam-structure/cases/answer-quotas.json";
import { answerQuotaRoute, answerTermMatches, resolveAnswerQuotas } from "../answer-quota-plan";
import type { AnswerFormat, AnswerQuota, AnswerQuotas, MatrixUnit } from "../types";
import type { QuestionType } from "@/features/content/types";

describe("answer-quotas.json", () => {
  it.each(cases.route)("route: $name", ({ answerQuotas, kindHasRules, expected }) => {
    expect(answerQuotaRoute(answerQuotas as AnswerQuotas, kindHasRules)).toEqual(expected);
  });

  it.each(cases.resolve)("resolve: $name", ({ items, unit, count, expected }) => {
    const result = resolveAnswerQuotas(items as AnswerQuota[], unit as MatrixUnit | null, count);
    expect(result.items.map(({ key, operator, required }) => ({ key, operator, required }))).toEqual(expected.items);
    expect(result.error).toEqual(expected.error);
  });

  it.each(cases.matches)("matches: $name", ({ item, units, expectedCount }) => {
    const matched = units.filter((unit) =>
      answerTermMatches(item as AnswerQuota, { quotaType: unit.quotaType as QuestionType, format: unit.format as AnswerFormat | null }),
    );
    expect(matched).toHaveLength(expectedCount);
  });
});
