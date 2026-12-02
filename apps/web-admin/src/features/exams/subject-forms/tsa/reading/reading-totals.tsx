"use client";

import { Badge } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { allowedAnswerTypes } from "../../../structure-rules";
import type { KindPanelProps, KindRowBadgesProps } from "../../kind-panel-types";
import { pendingMapping, readingTotals } from "./model";
import { useTypeLabel } from "./type-label";

/** Tổng chỉ đọc ở đầu môn Đọc hiểu (R-4): số dẫn xuất từ điều kiện vị trí nhân số bài đọc, không chặn lưu. */
export function ReadingTotalsPanel({ section, rules, axes, labels }: KindPanelProps) {
  const t = useTranslations("exams.tsa.reading.totals");
  const typeLabel = useTypeLabel();
  const totals = readingTotals(section);
  if (totals.byType.size === 0 && totals.byDifficulty.size === 0) return null;
  const types = allowedAnswerTypes(rules).filter((type) => totals.byType.has(type));
  const extraTypes = [...totals.byType.keys()].filter((type) => !types.includes(type));
  const difficulties = [...axes.difficulties.filter((code) => totals.byDifficulty.has(code)), ...[...totals.byDifficulty.keys()].filter((code) => !axes.difficulties.includes(code))];
  const typeText = [...types, ...extraTypes].map((type) => t("item", { label: typeLabel(type), count: totals.byType.get(type)! })).join(" · ");
  const difficultyText = difficulties.map((code) => t("item", { label: labels.difficulty(code), count: totals.byDifficulty.get(code)! })).join(" · ");

  return (
    <section data-tsa-reading-totals aria-label={t("title")} className="flex flex-col gap-1 rounded-md border border-border bg-subtle px-3 py-2 text-body text-text">
      <h4 className="text-label font-semibold text-text">{t("title")}</h4>
      {typeText && <p data-tsa-reading-totals-type>{t("byType", { items: typeText })}</p>}
      {difficultyText && <p data-tsa-reading-totals-difficulty>{t("byDifficulty", { items: difficultyText })}</p>}
      {totals.untypedChildren > 0 && <p className="text-caption text-text-secondary">{t("untyped", { count: totals.untypedChildren })}</p>}
      {totals.undifficultChildren > 0 && <p className="text-caption text-text-secondary">{t("undifficult", { count: totals.undifficultChildren })}</p>}
      <p className="text-caption text-text-secondary">{t("note")}</p>
    </section>
  );
}

/** Nhãn "Chờ mapping" cạnh tên dòng khi quy tắc nguồn của dòng còn mã chưa giải (R-6). */
export function ReadingRowBadges({ section, block }: KindRowBadgesProps) {
  const t = useTranslations("exams.tsa.reading.mapping");
  const pending = pendingMapping(section, block.id);
  if (!pending) return null;
  return (
    <Badge data-tsa-pending-mapping className="font-medium">
      {t("badge", pending)}
    </Badge>
  );
}
