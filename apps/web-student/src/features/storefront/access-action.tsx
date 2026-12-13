"use client";

import { Button, cn, Skeleton, StatusChip } from "@thi360/ui";
import { RefreshCw } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { withCallbackUrl } from "@/features/account/account-links";
import { AddToCartButton } from "@/features/cart/add-to-cart-button";
import type { AccessView, ExamAccessRow } from "./exam-access";

export interface AccessProduct {
  code: string;
  versionNo?: number;
  price?: number;
  isBundle?: boolean;
}

export function checkoutPath(product: Pick<AccessProduct, "code">): string {
  return `/checkout/${encodeURIComponent(product.code)}`;
}

/** Người xem đang sở hữu quyền dùng (còn lượt hoặc đang làm dở) để hiển thị nhãn ở hàng thông tin chân thẻ. */
export function isOwnedAccess(view: AccessView): view is { kind: "ready"; row: ExamAccessRow } {
  return view.kind === "ready" && (view.row.state === "CAN_START" || view.row.state === "IN_PROGRESS");
}

/** Nhãn trạng thái đã mua / đang làm dở cho chân thẻ cửa hàng (tách số lượt khỏi nút hành động). */
export function AccessStatus({ view }: { view: AccessView }) {
  const t = useTranslations("storefront.access");
  if (!isOwnedAccess(view)) return null;
  const { row } = view;
  if (row.state === "IN_PROGRESS") {
    return (
      <StatusChip tone="info" className="h-auto min-h-6 max-w-full py-0.5 whitespace-normal tabular-nums">
        {row.attemptsLeft > 0
          ? t("inProgressAttemptsLeft", { count: row.attemptsLeft })
          : t("inProgress")}
      </StatusChip>
    );
  }
  return (
    <StatusChip tone="success" className="h-auto min-h-6 max-w-full py-0.5 whitespace-normal tabular-nums">
      {t("ownedAttemptsLeft", { count: row.attemptsLeft })}
    </StatusChip>
  );
}

/**
 * Nút hành động của thẻ và trang chi tiết theo quyền của người xem (bảng TM 11.3). Chưa biết quyền thì giữ chỗ cố
 * định, không hiện nút Mua; quản trị viên không có nút chính.
 */
export function AccessAction({
  product,
  view,
  onReload,
  variant,
}: {
  product: AccessProduct;
  view: AccessView;
  onReload: () => void;
  /** Thẻ xếp tối đa hai nút cùng hàng chia đều khi đủ chỗ; trang chi tiết xếp dọc kèm dòng ghi chú riêng. */
  variant: "card" | "detail";
}) {
  const t = useTranslations("storefront.access");
  const isCard = variant === "card";
  const primarySize = isCard ? "md" : "xl";
  const primaryHeight = isCard ? "h-11" : "h-13";
  const cardBtnClass = "h-auto min-h-11 w-full min-w-0 px-2.5 py-2 text-center leading-tight whitespace-normal";
  const checkout = checkoutPath(product);
  const buyLabel = product.isBundle ? t("buyBundle") : t("buy");

  const buy = (href: string, label = buyLabel) => (
    <Button
      asChild
      variant={isCard ? "outline" : "primary"}
      size={primarySize}
      className={cn(
        "motion-safe:animate-content-in w-full",
        isCard &&
          cn(
            cardBtnClass,
            "rounded-sm border-border bg-primary-50 text-primary-text hover:border-primary-text",
          ),
      )}
    >
      <Link href={href} prefetch={false}>{label}</Link>
    </Button>
  );
  const wrapper = isCard ? "motion-safe:animate-content-in flex flex-col gap-2" : "motion-safe:animate-content-in flex flex-col gap-3";
  const cardRow = "grid grid-cols-[repeat(auto-fit,minmax(min(9.75rem,100%),1fr))] gap-2";
  const cardBuyWithCart = "grid grid-cols-[minmax(0,1fr)_auto] items-stretch gap-2";
  const grow = "w-full";
  const cardCartButton = (viewer: "student" | "guest", roundedClass?: string) => (
    <AddToCartButton
      code={product.code}
      size="md"
      iconOnly
      viewer={viewer}
      className={roundedClass}
    />
  );
  if (view.kind === "loading") {
    return (
      <div role="status" aria-busy="true" aria-label={t("loading")}>
        <Skeleton className={cn("w-full rounded-lg", primaryHeight)} />
      </div>
    );
  }

  if (view.kind === "error") {
    return (
      <div className={wrapper}>
        <p role="alert" className="w-full text-field-label text-danger">
          {t("loadError")}
        </p>
        <Button
          variant="secondary"
          size={primarySize}
          className={isCard ? cardBtnClass : cn(grow, primaryHeight)}
          onClick={onReload}
        >
          <RefreshCw aria-hidden />
          {t("reload")}
        </Button>
      </div>
    );
  }

  if (view.kind === "admin") {
    return !isCard ? <p className="text-field-label text-text-muted">{t("adminNote")}</p> : null;
  }
  if (view.kind === "guest") {
    const buyButton = buy(withCallbackUrl("/login", checkout));
    return isCard ? (
      <div className={cardBuyWithCart}>
        {buyButton}
        {cardCartButton("guest", "rounded-sm")}
      </div>
    ) : (
      buyButton
    );
  }

  const { row } = view;
  const buyMore = !row.hasPendingFulfillment && (
    <Button
      asChild
      variant="outline"
      size="md"
      className={isCard ? cardBtnClass : cn("h-11", grow)}
    >
      <Link href={checkout} prefetch={false}>{t("buyMore")}</Link>
    </Button>
  );
  const cardBuyMoreWithCart = buyMore && (
    <div className={cardBuyWithCart}>
      {buyMore}
      {cardCartButton("student")}
    </div>
  );
  // Còn lượt mà đơn mua thêm đang kẹt (TM 10.2): không đề nghị thanh toán lại, ghi mã đơn đang kiểm tra.
  const pendingNote = row.hasPendingFulfillment && (
    <p className="w-full text-field-label text-warning">
      {t("pendingTopUp", { orderCode: row.pendingOrderCode ?? "" })}
    </p>
  );
  const attemptsNote = (
    <p className="w-full text-field-label text-text-secondary">{t("attemptsLeft", { count: row.attemptsLeft })}</p>
  );

  switch (row.state) {
    case "IN_PROGRESS": {
      const continueButton = (
        <Button
          asChild
          variant="primary"
          size={primarySize}
          className={isCard ? cardBtnClass : grow}
        >
          <Link href={row.activeAttemptId ? `/attempts/${row.activeAttemptId}` : "/home"} prefetch={false}>
            {t("continue")}
          </Link>
        </Button>
      );
      return (
        <div className={wrapper}>
          {!isCard && <p className="w-full text-field-label text-text-secondary">{t("continueNote")}</p>}
          {isCard ? (
            <div className={cardRow}>
              {continueButton}
              {cardBuyMoreWithCart}
            </div>
          ) : (
            <>
              {continueButton}
              {buyMore}
            </>
          )}
          {pendingNote}
        </div>
      );
    }
    case "CAN_START": {
      const enterButton = (
        <Button
          asChild
          variant="primary"
          size={primarySize}
          className={isCard ? cardBtnClass : grow}
        >
          <Link href={row.entitlementId ? `/prepare/${row.entitlementId}` : "/home"} prefetch={false}>
            {t("enter")}
          </Link>
        </Button>
      );
      return (
        <div className={wrapper}>
          {!isCard && attemptsNote}
          {isCard ? (
            <div className={cardRow}>
              {enterButton}
              {cardBuyMoreWithCart}
            </div>
          ) : (
            <>
              {enterButton}
              {buyMore}
            </>
          )}
          {pendingNote}
        </div>
      );
    }
    case "EXHAUSTED":
      return isCard ? (
        <div className={cardBuyWithCart}>
          {buy(checkout)}
          {cardCartButton("student", "rounded-sm")}
        </div>
      ) : (
        <div className={wrapper}>
          <p className="w-full text-field-label text-text-secondary">{t("exhaustedNote")}</p>
          {buy(checkout, t("buyAgain"))}
        </div>
      );
    case "CHECKING":
      return (
        <div className={wrapper}>
          <Button
            variant="secondary"
            size={primarySize}
            className={cn(isCard ? cardBtnClass : grow, "border-warning bg-warning-bg text-warning")}
            disabled
            aria-disabled="true"
          >
            {t("checking")}
          </Button>
          {row.pendingOrderCode && (
            <p className="w-full text-field-label text-text-secondary">
              {t("checkingNote", { orderCode: row.pendingOrderCode })}
            </p>
          )}
        </div>
      );
    case "NONE":
      return isCard ? (
        <div className={cardBuyWithCart}>
          {buy(checkout)}
          {cardCartButton("student", "rounded-sm")}
        </div>
      ) : (
        buy(checkout)
      );
  }
}
