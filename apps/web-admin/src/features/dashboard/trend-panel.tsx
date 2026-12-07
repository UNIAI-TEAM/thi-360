"use client";

import { Checkbox, FormField, Select } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useId, useState } from "react";
import { formatVnd } from "@/features/orders/format";
import {
  listHref,
  isSalesMetric,
  metricValue,
  shiftDay,
  type AttemptDay,
  type ReceiptDay,
  type Report,
  type Metric,
} from "./report";
import styles from "./dashboard.module.css";

export function formatMetric(metric: Metric, amount: number | null, locale: string) {
  if (amount === null) return "—";
  if (metric === "receipts") return formatVnd(amount, locale);
  if (metric === "rate")
    return new Intl.NumberFormat(locale, { style: "percent", maximumFractionDigits: 1 }).format(amount / 100);
  return amount.toLocaleString(locale);
}

export function shortDay(day: string, locale: string) {
  return new Intl.DateTimeFormat(locale, { day: "2-digit", month: "2-digit", timeZone: "UTC" }).format(
    new Date(day + "T12:00:00Z"),
  );
}

export function TrendPanel({
  report,
  metric,
  attempts,
  receipts,
}: {
  report: Report;
  metric: Metric;
  attempts: AttemptDay[];
  receipts: ReceiptDay[];
}) {
  const t = useTranslations("opsDashboard"),
    locale = useLocale();
  const fillId = useId();
  const [detailsOpen, setDetailsOpen] = useState(false);
  const [compare, setCompare] = useState(true),
    [selected, select] = useState("");
  const day = report.dates.includes(selected) ? selected : "";
  const series = (n: number) =>
    report.dates.map((d) => metricValue(report.daily.get(shiftDay(d, n))!, metric));
  const values = series(0),
    previous = series(-report.days);
  const rawMax =
    metric === "rate"
      ? 100
      : Math.max(1, ...values.map((v) => v ?? 0), ...(compare ? previous.map((v) => v ?? 0) : []));
  const step = 10 ** Math.floor(Math.log10(rawMax / 2));
  const max = metric === "rate" ? 100 : Math.max(2, Math.ceil(rawMax / (2 * step)) * 2 * step);
  const x = (i: number) => 5 + (i * 590) / (report.days - 1),
    y = (v: number) => 132 - (124 * v) / max;
  function path(seriesValues: (number | null)[]) {
    return seriesValues
      .map((v, i) =>
        v === null ? "" : (i === 0 || seriesValues[i - 1] === null ? "M" : "L") + x(i) + " " + y(v),
      )
      .join(" ");
  }
  const number = (v: number | null) => formatMetric(metric, v, locale);
  const link = (from: string, to: string, extra?: Record<string, string>) =>
    listHref(metric, from, to, extra);
  const entries =
    isSalesMetric(metric)
      ? receipts
          .filter((r) => r.day === day)
          .map((r) => ({
            key: r.productType + ":" + r.productId,
            name: r.productName,
            amount: metric === "orders" ? r.orders : r.amountVnd,
            href: link(day, day, { productId: r.productId }),
          }))
      : attempts
          .filter((r) => r.day === day)
          .map((r) => ({
            key: r.examId + r.kind,
            name: r.examName,
            amount: metricValue({ ...r, orders: 0, receipts: 0 }, metric),
            href: link(day, day, { exam: r.examId, kind: r.kind }),
          }));
  return (
    <div className={styles.trend}>
      <label className={styles.compareToggle}>
        <Checkbox checked={compare} onCheckedChange={(checked) => setCompare(checked === true)} />
        <span aria-hidden="true" /> {t("previous")}
      </label>
      {!(isSalesMetric(metric) ? receipts : attempts).length ? <p className={styles.status}>{t("empty")}</p> :
      <div className={styles.plot}>
        <div className={styles.axisLabels} aria-hidden="true">
          {[max, max / 2, 0].map((v) => <span key={v}>{new Intl.NumberFormat(locale, {
            notation: "compact", maximumFractionDigits: 1,
          }).format(v)}{metric === "rate" && "%"}</span>)}
        </div>
        <svg
        className={styles.chart}
        role="img"
        aria-label={t("trend", { metric: t(metric) }) + ". " + t("chartLabel", { max: number(max) })}
        viewBox="0 0 600 142"
        preserveAspectRatio="none"
        onClick={(e) => {
          const b = e.currentTarget.getBoundingClientRect();
          setDetailsOpen(true);
          select(
            report.dates[
              Math.max(
                0,
                Math.min(report.days - 1, Math.round(((e.clientX - b.left) / b.width) * (report.days - 1))),
              )
            ]!,
          );
        }}
      >
        <defs><linearGradient id={fillId} x1="0" y1="0" x2="0" y2="1">
          <stop stopColor="var(--dashboard-series)" stopOpacity=".22" />
          <stop offset="1" stopColor="var(--dashboard-series)" stopOpacity=".02" />
        </linearGradient></defs>
        {values.every(v => v !== null) && <path
          d={path(values) + " L" + x(values.length - 1) + " 132 H" + x(0) + "Z"}
          fill={`url(#${fillId})`} />}
        {[0, 0.5, 1].map((r) => (
          <line key={r} className={styles.grid} x1="0" x2="600" y1={y(max * r)} y2={y(max * r)} />
        ))}
        {compare && (
          <path
            d={path(previous)}
            fill="none"
            strokeWidth="2"
            vectorEffect="non-scaling-stroke"
            className={styles.compare}
          />
        )}
        <path
          d={path(values)}
          fill="none"
          strokeWidth="3"
          strokeLinejoin="round"
          vectorEffect="non-scaling-stroke"
          className={styles.series}
        />
        {values.map((v, i) =>
          v !== null && (report.days === 7 || report.dates[i] === day) ? (
            <circle key={i} cx={x(i)} cy={y(v)} r="3" fill="var(--dashboard-series)">
              <title>
                {shortDay(report.dates[i]!, locale)} · {number(v)}
              </title>
            </circle>
          ) : null,
        )}
      </svg>
        <div className={styles.dateTicks} aria-hidden="true">
          {[0, 1, 2, 3].map((n) => <span key={n}>{shortDay(report.dates[Math.round((report.days - 1) * n / 3)]!, locale)}</span>)}
        </div>
      </div>}
      <details className={styles.details} open={detailsOpen} onToggle={(event) => setDetailsOpen(event.currentTarget.open)}>
        <summary>{t("dailyTable")}</summary>
      <div className={styles.actionRow}>
        <FormField label={t("chooseDay")} className="min-w-36">
          {(field) => (
            <Select {...field} value={day || "all"} onValueChange={(value) => select(value === "all" ? "" : value)}
              options={[{ value: "all", label: t("allDays") }, ...report.dates.map((d) => ({ value: d, label: shortDay(d, locale) }))]} />
          )}
        </FormField>
        <Link href={link(day || report.first, day || report.end)}>
          {t(isSalesMetric(metric) ? "seeOrders" : "seeAttempts")} →
        </Link>
      </div>
      {day && (
        <div aria-live="polite">
          <h3>
            {shortDay(day, locale)} · {number(values[report.dates.indexOf(day)] ?? null)}
          </h3>
          {entries.length === 0 ? (
            <p className={styles.muted}>{t("empty")}</p>
          ) : (
            <ul className={styles.feed}>
              {entries.map((r) => (
                <li key={r.key} className={styles.line}>
                  <Link href={r.href}>{r.name}</Link>
                  <strong>{number(r.amount)}</strong>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
        <div className={styles.dataTable}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th>{t("day")}</th>
                <th>{t("current")}</th>
                {compare && <th>{t("previous")}</th>}
              </tr>
            </thead>
            <tbody>
              {report.dates.map((d, i) => (
                <tr key={d}>
                  <td>
                    <button className={styles.chartDay} aria-pressed={d === day} onClick={() => select(d)}>
                      {shortDay(d, locale)}
                    </button>
                  </td>
                  <td>{number(values[i] ?? null)}</td>
                  {compare && (
                    <td>
                      {shortDay(shiftDay(d, -report.days), locale)} · {number(previous[i] ?? null)}
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  );
}
