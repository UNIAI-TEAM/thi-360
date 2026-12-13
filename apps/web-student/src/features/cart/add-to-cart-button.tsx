"use client";

import { Button, cn } from "@thi360/ui";
import { ShoppingCart } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useOptionalSession } from "@/features/session/use-optional-session";
import { notifyCartAddResult } from "./cart-toast";
import { buildGuestAddToCartLoginUrl } from "./pending-cart-add";
import { useCartForAccount } from "./use-cart";

export interface AddToCartButtonProps {
  code: string;
  quantity?: number;
  size?: "md" | "lg" | "xl";
  /** Biến thể chỉ biểu tượng (thẻ sản phẩm): giữ vùng chạm >= 44px và aria-label đầy đủ. */
  iconOnly?: boolean;
  /** Quyền người xem nếu màn cha đã biết (tránh gọi trùng phiên); bỏ trống thì tự đọc từ phiên. */
  viewer?: "student" | "guest";
  /** Id học viên nếu màn cha đã có sẵn (vd. CheckoutView); bỏ trống thì lấy từ phiên. */
  accountId?: string | null;
  /** Nhãn tuỳ chỉnh thay cho "Thêm vào giỏ" (vd. "Chọn thêm bài thi khác" ở trang Xác nhận mua). */
  label?: string;
  /** Đích quay về sau khi khách đăng nhập xong thay cho trang hiện tại (vd. `/exams` từ trang Xác nhận mua). */
  guestReturnPath?: string;
  disabled?: boolean;
  onAdded?: () => void;
  navigate?: (url: string) => void;
  className?: string;
}

export function AddToCartButton({
  code,
  quantity = 1,
  size = "lg",
  iconOnly = false,
  viewer,
  accountId: accountIdProp,
  label,
  guestReturnPath,
  disabled = false,
  onAdded,
  navigate = (url: string) => window.location.assign(url),
  className,
}: AddToCartButtonProps) {
  const t = useTranslations("cart");
  const shouldReadSession = viewer !== "guest" && accountIdProp === undefined;
  const session = useOptionalSession(undefined, { enabled: shouldReadSession });
  const resolvedAccountId =
    accountIdProp !== undefined
      ? accountIdProp
      : session.data?.access === "EXAM"
        ? session.data.id
        : null;
  const { addItem } = useCartForAccount(resolvedAccountId);
  const [pending, setPending] = useState(false);

  const isGuestMode =
    viewer === "guest" ||
    (viewer === undefined && accountIdProp === undefined && !session.isLoading && !session.isError && session.data === null);

  if (viewer === undefined && accountIdProp === undefined) {
    if (session.isLoading || session.isError) return null;
    if (session.data && session.data.access !== "EXAM") return null;
  }

  const buttonLabel = label ?? t("addToCart");

  function redirectGuestToLogin() {
    const pathname =
      guestReturnPath ?? (typeof window !== "undefined" ? window.location.pathname : "/");
    const search =
      guestReturnPath !== undefined
        ? ""
        : typeof window !== "undefined"
          ? window.location.search
          : "";
    navigate(buildGuestAddToCartLoginUrl(pathname, search, code, quantity));
  }

  async function handleAdd() {
    if (pending || disabled) return;
    if (isGuestMode || !resolvedAccountId) {
      redirectGuestToLogin();
      return;
    }

    setPending(true);
    try {
      const result = await addItem(code, quantity);
      if (!result) return;
      const didChange = notifyCartAddResult(result, t);
      if (didChange) {
        onAdded?.();
      }
    } finally {
      setPending(false);
    }
  }

  if (iconOnly) {
    return (
      <Button
        type="button"
        variant="outline"
        size={size}
        disabled={disabled}
        loading={pending}
        aria-label={buttonLabel}
        title={buttonLabel}
        onClick={() => void handleAdd()}
        className={cn("h-auto min-h-11 min-w-11 shrink-0 px-0", className)}
      >
        <ShoppingCart aria-hidden />
      </Button>
    );
  }

  return (
    <Button
      type="button"
      variant="outline"
      size={size}
      disabled={disabled}
      loading={pending}
      onClick={() => void handleAdd()}
      className={cn("w-full", className)}
    >
      <ShoppingCart aria-hidden />
      {buttonLabel}
    </Button>
  );
}
