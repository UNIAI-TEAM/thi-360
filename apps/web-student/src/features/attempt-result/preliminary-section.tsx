"use client";

import { cn, focusRingInset } from "@thi360/ui";
import { Sparkles } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId } from "react";
import type { AttemptPreliminaryItem, AttemptResultResponse } from "./api";
import { formatScoreValue } from "./format";
import { useInlineOverflow } from "./use-inline-overflow";

export function AiPreliminaryBadge({ className }: { className?: string }) {
  const t = useTranslations("result.preliminary");
  return (
    <span
      className={cn(
        "inline-flex h-6 items-center gap-1.5 rounded-full border border-info bg-info-bg px-2.5 text-caption font-semibold whitespace-nowrap text-info",
        className,
      )}
    >
      <Sparkles aria-hidden className="size-3.5 shrink-0" />
      {t("aiBadge")}
    </span>
  );
}

export function PreliminaryEssayItemCard({
  item,
  locale,
  headingLabel,
  showQuestionHeading = false,
}: {
  item: AttemptPreliminaryItem;
  locale: string;
  headingLabel?: string;
  showQuestionHeading?: boolean;
}) {
  const t = useTranslations("result.preliminary");
  const headingId = useId();
  const criteria = item.criteria ?? [];
  const [scrollerRef, overflows] = useInlineOverflow(criteria.length > 0);

  const scoreText =
    item.points != null && item.max != null
      ? t("itemScoreWithMax", {
          points: formatScoreValue(item.points, locale),
          max: formatScoreValue(item.max, locale),
        })
      : item.points != null
        ? t("itemScoreOnly", { points: formatScoreValue(item.points, locale) })
        : null;

  const resolvedHeading =
    headingLabel ??
    (showQuestionHeading && item.number != null ? t("questionHeading", { no: item.number }) : null);

  return (
    <div className="flex flex-col gap-3 rounded-xl border border-info/40 bg-subtle p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          {resolvedHeading && (
            <h3 id={headingId} className="text-title font-semibold text-text">
              {resolvedHeading}
            </h3>
          )}
          <AiPreliminaryBadge />
        </div>
        {scoreText && (
          <span className="text-title font-bold text-text tabular-nums">{scoreText}</span>
        )}
      </div>

      <p className="text-caption text-text-secondary">{t("disclaimer")}</p>

      {criteria.length > 0 && (
        <div
          ref={scrollerRef}
          role={overflows ? "region" : undefined}
          aria-labelledby={overflows && resolvedHeading ? headingId : undefined}
          tabIndex={overflows ? 0 : undefined}
          className={cn("overflow-x-auto rounded-lg border border-border bg-surface", focusRingInset)}
        >
          <table className="w-full border-collapse text-left text-body">
            <thead>
              <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
                <th scope="col" className="px-3.5 py-2.5">
                  {t("criterionCol")}
                </th>
                <th scope="col" className="px-3.5 py-2.5 text-right whitespace-nowrap">
                  {t("pointsCol")}
                </th>
                <th scope="col" className="px-3.5 py-2.5">
                  {t("reasonCol")}
                </th>
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {criteria.map((criterion, index) => {
                const label = criterion.name?.trim() || criterion.id?.trim();
                const pointsDisplay =
                  criterion.points != null && criterion.max != null
                    ? t("criterionScoreWithMax", {
                        points: formatScoreValue(criterion.points, locale),
                        max: formatScoreValue(criterion.max, locale),
                      })
                    : criterion.points != null
                      ? formatScoreValue(criterion.points, locale)
                      : "—";
                return (
                  <tr key={criterion.id ?? index}>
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
                      {criterion.reason ? <span data-exam-content>{criterion.reason}</span> : "—"}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}

      {item.summary && (
        <div className="rounded-lg border border-border bg-surface px-3.5 py-3">
          <p className="mb-1 text-caption font-semibold text-text-secondary">{t("summaryLabel")}</p>
          <p data-exam-content className="text-body wrap-break-word text-text">
            {item.summary}
          </p>
        </div>
      )}
    </div>
  );
}

export function PreliminaryResultSection({
  result,
  locale,
}: {
  result: AttemptResultResponse;
  locale: string;
}) {
  const t = useTranslations("result.preliminary");
  const items = result.preliminary?.items ?? [];

  if (result.state !== "PENDING_REVIEW" || result.regrading || items.length === 0) {
    return null;
  }

  return (
    <section
      aria-labelledby="result-preliminary-title"
      className="flex flex-col gap-4 rounded-2xl border border-border bg-surface p-5 sm:p-6"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-3">
          <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
          <h2 id="result-preliminary-title" className="text-h3 font-bold text-text">
            {t("sectionTitle")}
          </h2>
        </div>
        <AiPreliminaryBadge />
      </div>

      <div className="flex flex-col gap-4">
        {items.map((item, index) => (
          <PreliminaryEssayItemCard
            key={item.itemId ?? index}
            item={item}
            locale={locale}
            showQuestionHeading
          />
        ))}
      </div>
    </section>
  );
}
