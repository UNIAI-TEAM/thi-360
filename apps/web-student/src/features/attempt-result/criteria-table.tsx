"use client";

import { CardList, cn, focusRingInset, useCardMode } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { formatScoreValue } from "./format";
import { useInlineOverflow } from "./use-inline-overflow";

const CRITERIA_CARD_BREAKPOINT = 480;

export interface CriteriaTableRow {
  key: string | number;
  label?: string | null;
  points?: number | null;
  max?: number | null;
  note?: string | null;
}

function formatCriterionPoints(
  row: CriteriaTableRow,
  locale: string,
  t: ReturnType<typeof useTranslations<"review.essayCriteria">>,
): string {
  if (row.points == null) return "—";
  const points = formatScoreValue(row.points, locale);
  if (row.max != null) {
    return t("pointsWithMax", {
      points,
      max: formatScoreValue(row.max, locale),
    });
  }
  return t("pointsValue", { points });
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
  const [containerRef, cardMode] = useCardMode<HTMLDivElement>(rows.length > 0, CRITERIA_CARD_BREAKPOINT);
  const [scrollerRef, overflows] = useInlineOverflow(rows.length > 0 && !cardMode);
  if (rows.length === 0) return null;

  const fallbackAriaLabel = labelledBy ? undefined : t("title");

  return (
    <div ref={containerRef} className="min-w-0">
      {cardMode ? (
        <CardList
          aria-labelledby={labelledBy}
          aria-label={fallbackAriaLabel}
          className="rounded-lg border border-border bg-surface"
        >
          {rows.map((row, index) => {
            const label = row.label?.trim();
            const note = row.note?.trim();
            const pointsDisplay = formatCriterionPoints(row, locale, t);
            return (
              <li key={row.key} className="flex flex-col gap-1.5 px-3.5 py-3">
                <div className="flex items-start justify-between gap-3">
                  <span className="min-w-0 flex-1 text-body font-medium wrap-break-word text-text">
                    {label ? (
                      <span data-exam-content>{label}</span>
                    ) : (
                      <span>{t("criterionFallback", { index: index + 1 })}</span>
                    )}
                  </span>
                  <span className="shrink-0 text-body font-semibold whitespace-nowrap text-text tabular-nums">
                    <span className="sr-only">{t("pointsCol")}: </span>
                    <span>{pointsDisplay}</span>
                  </span>
                </div>
                {note && (
                  <p className="text-body wrap-break-word text-text-secondary">
                    <span className="sr-only">{noteColumnHeader}: </span>
                    <span data-exam-content>{note}</span>
                  </p>
                )}
              </li>
            );
          })}
        </CardList>
      ) : (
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
                const pointsDisplay = formatCriterionPoints(row, locale, t);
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
      )}
    </div>
  );
}
