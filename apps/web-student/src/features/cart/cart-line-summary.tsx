"use client";

import { Badge, cn, focusRing, StatusChip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import type { ReactNode } from "react";
import { coarseTextHitArea } from "@/lib/styles";
import type { CartQuote, CartQuoteLine } from "./use-cart-quote";

export interface CartLinePriceChange {
  previousTotalVnd: number;
  currentTotalVnd: number;
}

export const STEPPER_TOUCH_INPUT_CLASS =
  "[&_input]:max-sm:text-title [&_input]:pointer-coarse:text-title";

export function diffLineTotals(
  previous: CartQuote,
  next: CartQuote,
): Map<string, CartLinePriceChange> {
  const diffs = new Map<string, CartLinePriceChange>();
  const prevByCode = new Map(
    previous.lines.map((line) => [line.code.trim().toLowerCase(), line]),
  );

  for (const line of next.lines) {
    const key = line.code.trim().toLowerCase();
    const prev = prevByCode.get(key);
    if (
      prev &&
      prev.status === "AVAILABLE" &&
      line.status === "AVAILABLE" &&
      prev.lineTotalVnd !== line.lineTotalVnd
    ) {
      diffs.set(key, {
        previousTotalVnd: prev.lineTotalVnd,
        currentTotalVnd: line.lineTotalVnd,
      });
    }
  }

  return diffs;
}

export function CartLineSummary({
  line,
  priceChange,
  blocked,
  blockedBadge,
  blockedHint,
  extraBadges,
  headingLevel = 2,
  linkToProduct = false,
  controls,
  className,
}: {
  line: CartQuoteLine;
  priceChange?: CartLinePriceChange;
  blocked?: boolean;
  blockedBadge?: string;
  blockedHint?: string;
  extraBadges?: ReactNode;
  headingLevel?: 2 | 3;
  linkToProduct?: boolean;
  controls?: ReactNode;
  className?: string;
}) {
  const t = useTranslations("cart");
  const storefront = useTranslations("storefront");

  const isBlocked = blocked ?? line.status === "UNAVAILABLE";
  const displayName = line.productName?.trim() || line.code;
  const formatPrice = (amount: number) =>
    amount === 0 ? t("free") : storefront("price", { amount });

  const promoSavingsVnd = line.units.reduce(
    (sum, unit) => sum + (unit.promotion?.discountVnd ?? 0),
    0,
  );
  const voucherSavingsVnd = line.units.reduce((sum, unit) => sum + unit.voucherShareVnd, 0);

  const HeadingTag = headingLevel === 3 ? "h3" : "h2";

  return (
    <li
      data-line-code={line.code}
      className={cn(
        "flex flex-col gap-3 rounded-xl border bg-surface p-4 sm:p-5",
        isBlocked
          ? "border-danger/40 bg-danger-bg/30"
          : priceChange
            ? "border-warning bg-warning-bg/20"
            : "border-border",
        className,
      )}
    >
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between sm:gap-4">
        <div className="flex min-w-0 flex-1 flex-col gap-1.5">
          <div className="flex flex-wrap items-center gap-2">
            {line.productType && <Badge>{t(`productTypes.${line.productType}`)}</Badge>}
            <span className="text-caption font-medium text-text-muted tabular-nums wrap-anywhere">
              {line.code}
            </span>
            {extraBadges}
            {isBlocked && (
              <StatusChip tone="danger">{blockedBadge ?? t("unavailableBadge")}</StatusChip>
            )}
            {priceChange && !isBlocked && (
              <StatusChip tone="warning">{t("priceChangedBadge")}</StatusChip>
            )}
          </div>

          <HeadingTag className="text-title font-semibold text-text wrap-break-word">
            {linkToProduct && !isBlocked ? (
              <Link
                href={`/exams/${encodeURIComponent(line.code)}`}
                data-exam-content
                className={cn(
                  "rounded-sm hover:text-primary-text hover:underline",
                  focusRing,
                  coarseTextHitArea,
                )}
              >
                {displayName}
              </Link>
            ) : (
              <span data-exam-content>{displayName}</span>
            )}
          </HeadingTag>

          {line.attemptsPerUnit !== undefined && !isBlocked && (
            <p className="text-caption text-text-muted tabular-nums">
              {t("attemptsPerUnit", { count: line.attemptsPerUnit })}
            </p>
          )}

          {isBlocked ? (
            <p role="alert" className="text-field-label text-danger">
              {blockedHint ?? t("unavailableHint")}
            </p>
          ) : (
            <div className="flex flex-col gap-1 pt-0.5 text-field-label text-text-secondary tabular-nums">
              {line.groups.length > 0 && (
                <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                  {line.groups.map((group, idx) => (
                    <span
                      key={`${group.promotionId ?? "base"}-${group.priceAfterPromotionVnd}-${idx}`}
                      className="inline-flex flex-wrap items-baseline gap-1.5"
                    >
                      <span className="font-medium text-text">
                        {t("unitGroup", {
                          count: group.count,
                          price: formatPrice(group.priceAfterPromotionVnd),
                        })}
                      </span>
                      {group.listPriceVnd > group.priceAfterPromotionVnd && (
                        <s className="text-caption text-text-muted">
                          {storefront("price", { amount: group.listPriceVnd })}
                        </s>
                      )}
                    </span>
                  ))}
                </div>
              )}

              {promoSavingsVnd > 0 && (
                <p className="text-caption font-medium text-success">
                  {t("linePromoDiscount", {
                    amount: storefront("price", { amount: promoSavingsVnd }),
                  })}
                </p>
              )}

              {voucherSavingsVnd > 0 && (
                <p className="text-caption font-medium text-primary-text">
                  {t("lineVoucherDiscount", {
                    amount: storefront("price", { amount: voucherSavingsVnd }),
                  })}
                </p>
              )}

              {priceChange && (
                <p role="status" className="text-caption font-medium text-warning">
                  {t("priceChangedLine", {
                    oldPrice: formatPrice(priceChange.previousTotalVnd),
                    newPrice: formatPrice(priceChange.currentTotalVnd),
                  })}
                </p>
              )}
            </div>
          )}
        </div>

        {controls ? (
          <div className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-t border-border pt-3 sm:flex-col sm:items-end sm:border-t-0 sm:pt-0">
            <div className="text-right tabular-nums">
              <p className={cn("text-h3 font-bold", isBlocked ? "text-text-muted" : "text-text")}>
                {isBlocked ? "—" : formatPrice(line.lineTotalVnd)}
              </p>
            </div>
            {controls}
          </div>
        ) : (
          <div className="shrink-0 text-left tabular-nums sm:text-right">
            <p className={cn("text-h3 font-bold", isBlocked ? "text-text-muted" : "text-text")}>
              {isBlocked ? "—" : formatPrice(line.lineTotalVnd)}
            </p>
          </div>
        )}
      </div>
    </li>
  );
}
