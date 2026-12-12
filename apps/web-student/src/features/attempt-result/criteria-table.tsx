"use client";

import { cn, focusRingInset } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { formatScoreValue } from "./format";
import { useInlineOverflow } from "./use-inline-overflow";

export interface CriteriaTableRow {
  key: string | number;
  label?: string | null;
  points?: number | null;
  max?: number | null;
  note?: string | null;
}

export function CriteriaTable({
  rows,
  locale,
  noteColumnHeader,
  labelledBy,
}: {
  rows: readonly CriteriaTableRow[];
  locale: string;
  noteColumnHeader: string;
  labelledBy?: string;
}) {
  const t = useTranslations("review.essayCriteria");
  const [scrollerRef, overflows] = useInlineOverflow(rows.length > 0);
  if (rows.length === 0) return null;

  const fallbackAriaLabel = labelledBy ? undefined : t("title");

  return (
    <div
      ref={scrollerRef}
      role={overflows ? "region" : undefined}
      aria-labelledby={overflows && labelledBy ? labelledBy : undefined}
      aria-label={overflows && !labelledBy ? fallbackAriaLabel : undefined}
      tabIndex={overflows ? 0 : undefined}
      className={cn("overflow-x-auto rounded-lg border border-border bg-surface", focusRingInset)}
    >
      <table
        aria-labelledby={labelledBy}
        aria-label={fallbackAriaLabel}
        className="w-full border-collapse text-left text-body"
      >
        <thead>
          <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
            <th scope="col" className="px-3.5 py-2.5">
              {t("criterionCol")}
            </th>
            <th scope="col" className="px-3.5 py-2.5 text-right whitespace-nowrap">
              {t("pointsCol")}
            </th>
            <th scope="col" className="px-3.5 py-2.5">
              {noteColumnHeader}
            </th>
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {rows.map((row, index) => {
            const label = row.label?.trim();
            const pointsDisplay =
              row.points != null
                ? row.max != null
                  ? t("pointsWithMax", {
                      points: formatScoreValue(row.points, locale),
                      max: formatScoreValue(row.max, locale),
                    })
                  : t("pointsValue", { points: formatScoreValue(row.points, locale) })
                : "—";
            return (
              <tr key={row.key}>
                <th scope="row" className="px-3.5 py-2.5 font-medium text-text">
                  {label ? (
                    <span data-exam-content>{label}</span>
                  ) : (
                    <span>{t("criterionFallback", { index: index + 1 })}</span>
                  )}
                </th>
                <td className="px-3.5 py-2.5 text-right font-semibold whitespace-nowrap text-text tabular-nums">
                  {pointsDisplay}
                </td>
                <td className="px-3.5 py-2.5 text-text-secondary">
                  {row.note ? <span data-exam-content>{row.note}</span> : "—"}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
