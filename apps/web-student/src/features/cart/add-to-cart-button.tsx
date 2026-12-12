"use client";

import { Button, cn, toast } from "@thi360/ui";
import { ShoppingCart } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { useCart } from "./use-cart";

export function AddToCartButton({
  code,
  size = "lg",
  className,
}: {
  code: string;
  size?: "md" | "lg" | "xl";
  className?: string;
}) {
  const t = useTranslations("cart");
  const { accountId, addItem } = useCart();
  const [pending, setPending] = useState(false);

  if (!accountId) return null;

  async function handleAdd() {
    if (pending) return;
    setPending(true);
    try {
      const result = await addItem(code);
      if (!result) return;
      if (result.kind === "maxQuantity") {
        toast.warning(t("maxQuantity"));
        return;
      }
      if (result.kind === "maxLines") {
        toast.warning(t("maxLines"));
        return;
      }
      const toastId = `cart-added-${code}`;
      const message =
        result.kind === "incremented"
          ? t("incrementedToast", { quantity: result.quantity })
          : t("addedToast");
      toast.success(message, {
        id: toastId,
        action: (
          <Button asChild size="sm" variant="primary" className="ms-auto shrink-0">
            <Link href="/cart" onClick={() => toast.dismiss(toastId)}>
              {t("viewCart")}
            </Link>
          </Button>
        ),
      });
    } finally {
      setPending(false);
    }
  }

  return (
    <Button
      type="button"
      variant="outline"
      size={size}
      loading={pending}
      onClick={() => void handleAdd()}
      className={cn("w-full", className)}
    >
      <ShoppingCart aria-hidden />
      {t("addToCart")}
    </Button>
  );
}
