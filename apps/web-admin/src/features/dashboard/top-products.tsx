"use client";

import { Button } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useMemo } from "react";
import { formatVnd } from "@/features/orders/format";
import { listHref, type ReceiptDay } from "./report";
import { summarizeProducts } from "./product-totals";
import s from "./operations-side.module.css";

export function TopProducts({ receipts, first, end, isError = false, retry }: {
  receipts?: readonly ReceiptDay[];
  first: string;
  end: string;
  isError?: boolean;
  retry?: () => void;
}) {
  const t = useTranslations("opsDashboard"), common = useTranslations("common"), locale = useLocale();
  const summary = useMemo(() => summarizeProducts(receipts ?? [], first, end), [receipts, first, end]);
  return (
    <section className={s.card} aria-label={t("topProducts")}>
      <h2>{t("topProducts")}</h2>
      <p className={s.subtitle}>{t("productsDesc")}</p>
      {isError ? (
        <p role="alert">{t("loadFailed")} {retry && <Button size="sm" variant="link" onClick={retry}>{common("retry")}</Button>}</p>
      ) : !receipts ? (
        <p role="status">{common("loading")}</p>
      ) : !summary.products.length ? (
        <p className={s.empty}>{t("noSales")}</p>
      ) : (
        <>
          <ol className={s.products} aria-label={t("topProducts")}>
            {summary.products.map((row) => (
              <li key={row.type + ":" + row.id}>
                <div className={s.productLine}>
                  <div>
                    <Link className={s.productName} href={listHref("receipts", first, end, { productId: row.id })}>
                      {row.name}
                    </Link>
                    <small>{t(row.type === "EXAM" ? "productExam" : row.type === "BUNDLE" ? "productBundle" : "productOther")} · {t("ordersCount", { n: row.orders })}</small>
                  </div>
                  <strong>{formatVnd(row.amount, locale)}</strong>
                </div>
                <span aria-hidden className={s.bar}><i style={{ width: (row.amount / summary.total * 100) + "%" }} /></span>
              </li>
            ))}
          </ol>
          <p className={s.average}>{t("averageOrder")} <b>{formatVnd(summary.average, locale)}</b></p>
        </>
      )}
    </section>
  );
}
