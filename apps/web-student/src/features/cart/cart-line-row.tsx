"use client";

import { Button, QuantityStepper } from "@thi360/ui";
import { Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import {
  type CartLinePriceChange,
  CartLineSummary,
  STEPPER_TOUCH_INPUT_CLASS,
} from "./cart-line-summary";
import { CART_MAX_QUANTITY, CART_MIN_QUANTITY } from "./cart-store";
import type { CartQuoteLine } from "./use-cart-quote";

export type { CartLinePriceChange };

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
  const isUnavailable = line.status === "UNAVAILABLE";
  const displayName = line.productName?.trim() || line.code;

  return (
    <CartLineSummary
      line={line}
      priceChange={priceChange}
      blocked={isUnavailable}
      headingLevel={2}
      linkToProduct
      className="gap-4 shadow-xs"
      controls={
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
      }
    />
  );
}
