"use client";

import { Button, toast } from "@thi360/ui";
import Link from "next/link";
import type { AddCartItemResult } from "./cart-store";

export type CartToastTranslator = (
  key: "addedToast" | "incrementedToast" | "maxQuantity" | "maxLines" | "viewCart",
  values?: { quantity: number },
) => string;

/**
 * Hiển thị thông báo kết quả thêm vào giỏ dùng chung cho nút Thêm vào giỏ và luồng tự thêm sau đăng nhập.
 * Trả về `true` nếu giỏ có thay đổi (được thêm mới hoặc tăng số lượng).
 */
export function notifyCartAddResult(
  result: AddCartItemResult,
  t: CartToastTranslator,
): boolean {
  if (result.kind === "maxQuantity") {
    toast.warning(t("maxQuantity"));
    return false;
  }
  if (result.kind === "maxLines") {
    toast.warning(t("maxLines"));
    return false;
  }

  const toastId = `cart-added-${result.code}`;
  const action = (
    <Button asChild size="sm" variant="primary" className="ms-auto shrink-0">
      <Link href="/cart" onClick={() => toast.dismiss(toastId)}>
        {t("viewCart")}
      </Link>
    </Button>
  );

  if (result.kind === "incremented" && result.capped) {
    toast.warning(t("maxQuantity"), {
      id: toastId,
      action,
    });
    return true;
  }

  const message =
    result.kind === "incremented"
      ? t("incrementedToast", { quantity: result.quantity })
      : t("addedToast");
  toast.success(message, {
    id: toastId,
    action,
  });
  return true;
}
