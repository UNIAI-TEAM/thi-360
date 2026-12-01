"use client";

import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { formatVnd } from "@/features/orders/format";
import {
  listHref,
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
  const [compare, setCompare] = useState(true),
    [selected, select] = useState("");
  const day = report.dates.includes(selected) ? selected : "";
  const series = (n: number) =>
    report.dates.map((d) => metricValue(report.daily.get(shiftDay(d, n))!, metric));
  const values = series(0),
    previous = series(-report.days);
  const max =
    metric === "rate"
      ? 100
      : Math.max(1, ...values.map((v) => v ?? 0), ...(compare ? previous.map((v) => v ?? 0) : []));
  const x = (i: number) => 4 + (i * 592) / (report.days - 1),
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
    metric === "receipts"
      ? receipts
          .filter((r) => r.day === day)
          .map((r) => ({
            key: r.productId,
            name: r.productName,
            amount: r.amountVnd,
            href: link(day, day, { productId: r.productId }),
          }))
      : attempts
          .filter((r) => r.day === day)
          .map((r) => ({
            key: r.examId + r.kind,
            name: r.examName,
            amount: metricValue({ ...r, receipts: 0 }, metric),
            href: link(day, day, { exam: r.examId, kind: r.kind }),
          }));
  return (
    <section className={styles.panel}>
      <h2>{t("trend", { metric: t(metric) })}</h2>
      <p className={styles.sub}>{t("daily")}</p>
      <div className={styles.legend}>
        <strong>{t("current")}</strong>
        <label>
          <input type="checkbox" checked={compare} onChange={(e) => setCompare(e.target.checked)} />
          {t("previous")}
        </label>
      </div>
      <svg
        className={styles.chart}
        role="img"
        aria-label={t("chartLabel", { max: number(max) })}
        viewBox="0 0 600 142"
        preserveAspectRatio="none"
        onClick={(e) => {
          const b = e.currentTarget.getBoundingClientRect();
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
            <circle key={i} cx={x(i)} cy={y(v)} r="3" fill="var(--color-primary-text)">
              <title>
                {shortDay(report.dates[i]!, locale)} · {number(v)}
              </title>
            </circle>
          ) : null,
        )}
      </svg>
      <div className={styles.line}>
        <small>{shortDay(report.first, locale)}</small>
        <small>{t("axis", { max: number(max) })}</small>
        <small>{shortDay(report.end, locale)}</small>
      </div>
      <div className={styles.actionRow}>
        <label>
          {t("chooseDay")}{" "}
          <select aria-label={t("chooseDay")} value={day} onChange={(e) => select(e.target.value)}>
            <option value="">{t("allDays")}</option>
            {report.dates.map((d) => (
              <option key={d} value={d}>
                {shortDay(d, locale)}
              </option>
            ))}
          </select>
        </label>
        <Link href={link(day || report.first, day || report.end)}>
          {t(metric === "receipts" ? "seeOrders" : "seeAttempts")} →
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
      <details className={styles.details}>
        <summary>{t("dailyTable")}</summary>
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
    </section>
  );
}
