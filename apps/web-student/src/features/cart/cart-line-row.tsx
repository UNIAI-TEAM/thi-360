"use client";

import { Badge, Button, cn, focusRing, QuantityStepper, StatusChip } from "@thi360/ui";
import { Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { coarseTextHitArea } from "@/lib/styles";
import { CART_MAX_QUANTITY, CART_MIN_QUANTITY } from "./cart-store";
import type { CartQuoteLine } from "./use-cart-quote";

export interface CartLinePriceChange {
  previousTotalVnd: number;
  currentTotalVnd: number;
}

const STEPPER_TOUCH_INPUT_CLASS = "[&_input]:max-sm:text-title [&_input]:pointer-coarse:text-title";

export function CartLineRow({
  line,
  quantity,
  disabled = false,
  priceChange,
  onQuantityChange,
  onRequestRemove,
}: {
  line: CartQuoteLine;
  quantity: number;
  disabled?: boolean;
  priceChange?: CartLinePriceChange;
  onQuantityChange: (nextQuantity: number) => void;
  onRequestRemove: () => void;
}) {
  const t = useTranslations("cart");
  const storefront = useTranslations("storefront");

  const isUnavailable = line.status === "UNAVAILABLE";
  const displayName = line.productName?.trim() || line.code;
  const formatPrice = (amount: number) =>
    amount === 0 ? t("free") : storefront("price", { amount });

  const promoSavingsVnd = line.units.reduce(
    (sum, unit) => sum + (unit.promotion?.discountVnd ?? 0),
    0,
  );
  const voucherSavingsVnd = line.units.reduce((sum, unit) => sum + unit.voucherShareVnd, 0);

  return (
    <li
      className={cn(
        "flex flex-col gap-4 rounded-xl border bg-surface p-4 shadow-xs sm:p-5",
        isUnavailable
          ? "border-danger/40 bg-danger-bg/30"
          : priceChange
            ? "border-warning bg-warning-bg/20"
            : "border-border",
      )}
    >
      <div className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between sm:gap-4">
        <div className="flex min-w-0 flex-1 flex-col gap-1.5">
          <div className="flex flex-wrap items-center gap-2">
            {line.productType && (
              <Badge>{t(`productTypes.${line.productType}`)}</Badge>
            )}
            <span className="font-mono text-caption font-medium text-text-muted wrap-anywhere">
              {line.code}
            </span>
            {isUnavailable && (
              <StatusChip tone="danger">{t("unavailableBadge")}</StatusChip>
            )}
            {priceChange && !isUnavailable && (
              <StatusChip tone="warning">{t("priceChangedBadge")}</StatusChip>
            )}
          </div>

          <h2 className="text-title font-semibold text-text wrap-break-word">
            {isUnavailable ? (
              <span data-exam-content>{displayName}</span>
            ) : (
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
            )}
          </h2>

          {line.attemptsPerUnit !== undefined && !isUnavailable && (
            <p className="text-caption text-text-muted tabular-nums">
              {t("attemptsPerUnit", { count: line.attemptsPerUnit })}
            </p>
          )}

          {isUnavailable ? (
            <p role="alert" className="text-field-label text-danger">
              {t("unavailableHint")}
            </p>
          ) : (
            <div className="flex flex-col gap-1 pt-0.5 text-field-label text-text-secondary tabular-nums">
              {line.groups.length > 0 && (
                <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
                  {line.groups.map((group, idx) => (
                    <span key={`${group.promotionId ?? "base"}-${group.priceAfterPromotionVnd}-${idx}`} className="inline-flex flex-wrap items-baseline gap-1.5">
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

        <div className="flex shrink-0 flex-wrap items-center justify-between gap-3 border-t border-border pt-3 sm:flex-col sm:items-end sm:border-t-0 sm:pt-0">
          <div className="text-right tabular-nums">
            <p className={cn("text-h3 font-bold", isUnavailable ? "text-text-muted" : "text-text")}>
              {isUnavailable ? "—" : formatPrice(line.lineTotalVnd)}
            </p>
          </div>

          <div className="flex items-center gap-2">
            <QuantityStepper
              value={quantity}
              min={CART_MIN_QUANTITY}
              max={CART_MAX_QUANTITY}
              disabled={disabled || isUnavailable}
              label={t("quantityLabel", { name: displayName })}
              decrementLabel={t("decreaseQuantity", { name: displayName })}
              incrementLabel={t("increaseQuantity", { name: displayName })}
              onChange={onQuantityChange}
              className={STEPPER_TOUCH_INPUT_CLASS}
            />
            <Button
              type="button"
              variant="secondary"
              size="md"
              disabled={disabled}
              aria-label={t("removeAria", { name: displayName })}
              onClick={onRequestRemove}
              className="shrink-0 text-danger hover:border-danger/40 hover:bg-danger-bg"
            >
              <Trash2 aria-hidden className="size-4" />
              <span>{t("remove")}</span>
            </Button>
          </div>
        </div>
      </div>
    </li>
  );
}
