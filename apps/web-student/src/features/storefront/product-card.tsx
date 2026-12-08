"use client";

import { cn, focusRing } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { ArrowUpRight } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import type { ReactNode } from "react";
import { formatScoreValue } from "@/features/attempt-result/format";
import { discountPercent, formatLocaleNumber, isBundleProduct, REVIEW_BUILD_MODE, rangeText } from "./format";
import { ProductCover } from "./product-cover";
import { ProductPrice } from "./product-price";
import styles from "./product-card.module.css";
import type { ProductCard as ProductCardData } from "./types";

export function FormatChip({
  format,
  scopeLabel,
  plain = false,
}: {
  format: string;
  scopeLabel?: ProductCardData["scopeLabel"];
  plain?: boolean;
}) {
  const t = useTranslations("storefront.format");
  const locale = useLocale();
  const scopeName = scopeLabel && pickName(scopeLabel, locale);
  const className = plain ? undefined : "inline-flex min-h-6 items-center rounded-full bg-subtle px-2.5 py-0.5 text-caption font-medium text-text-secondary";
  return (
    <>
      <span className={className}>{t.has(format) ? t(format) : format}</span>
      {scopeName && (
        <span data-exam-content={format === "PART" ? "" : undefined} className={className}>
          {scopeName}
        </span>
      )}
    </>
  );
}

export function ProductCard({
  product,
  action,
  status,
}: {
  product: ProductCardData;
  action: ReactNode;
  /** Nhãn quyền sử dụng (vd. Đã mua · Còn N lượt) thay cho giá ở hàng thông tin của thẻ đã mua. */
  status?: ReactNode;
}) {
  const t = useTranslations("storefront");
  const locale = useLocale();
  const href = `/exams/${encodeURIComponent(product.code)}`;
  const questions = rangeText(product.questionCount, locale);
  const minutes = rangeText(product.durationMinutes, locale);
  const meta = [
    questions !== null && t("units.questions", { value: questions, count: product.questionCount?.max ?? 0 }),
    minutes !== null && t("units.minutes", { value: minutes, count: product.durationMinutes?.max ?? 0 }),
    product.maxPoints != null && t("cardDetails.maxPoints", { value: formatScoreValue(product.maxPoints, locale) }),
    isBundleProduct(product)
      ? t("units.attemptsPerExam", { count: product.attemptsGranted })
      : t("units.attempts", { count: product.attemptsGranted }),
  ].filter(Boolean);
  const percent = product.promotion ? discountPercent(product.listPrice, product.price) : null;

  return (
    <article className={styles.card}>
      <Link href={href} tabIndex={-1} aria-hidden="true" className={styles.coverLink}>
        <ProductCover product={product} />
        {percent !== null && <span className={styles.discount}>-{percent}%</span>}
      </Link>
      <div className={styles.body}>
        <div className={styles.labels}>
          <span>{product.examKind.code}</span>
          <FormatChip format={product.format} scopeLabel={product.scopeLabel} plain />
          {product.buildMode === REVIEW_BUILD_MODE && <span>{t("review")}</span>}
        </div>
        <h3 className={styles.title}>
          <Link href={href} data-exam-content className={focusRing}>{product.name}</Link>
        </h3>
        <p className={styles.stats}>{meta.join(" · ")}</p>
        {product.parts && product.parts.length > 0 && (
          <ul aria-label={t("cardDetails.partsLabel")} className={cn(styles.parts, "flex flex-col gap-1 text-caption text-text-secondary")}>
            {product.parts.map((part, index) => (
              <li key={index} className="flex flex-wrap gap-x-1.5 tabular-nums">
                {/* Tên phần là nội dung đề do quản trị viên đặt (DESIGN mục 8). */}
                <span data-exam-content className="font-semibold text-text">
                  {part.name}
                </span>
                {part.questionCount != null && (
                  <span>· {t("units.questions", { value: formatLocaleNumber(part.questionCount, locale) })}</span>
                )}
                {part.durationMinutes != null && (
                  <span>· {t("units.minutes", { value: formatLocaleNumber(part.durationMinutes, locale) })}</span>
                )}
              </li>
            ))}
          </ul>
        )}
        <footer className={styles.footer}>
          <div className={styles.infoRow}>
            <div className={styles.meta}>
              {status ?? (
                <ProductPrice variant="card" listPrice={product.listPrice} price={product.price} promotion={product.promotion} />
              )}
            </div>
            <Link href={href} className={cn(styles.details, focusRing)}>
              {t("access.viewDetail")} <ArrowUpRight aria-hidden="true" size={15} />
            </Link>
          </div>
          <div className={styles.action}>{action}</div>
        </footer>
      </div>
    </article>
  );
}
