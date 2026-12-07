"use client";

import { Pagination } from "@thi360/ui";
import Link from "next/link";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { formatVnd } from "@/features/orders/format";
import { listHref, metricChange, shiftDay, type Report } from "./report";
import { formatMetric, shortDay } from "./trend-panel";
import s from "./dashboard.module.css";

type ReportProps = { report: Report; status: "error" | "pending" | "success"; retry: () => void };

function ReportStatus({ status, retry }: Pick<ReportProps, "status" | "retry">) {
  const t = useTranslations("opsDashboard"), common = useTranslations("common");
  return <p role="status">{status === "pending" ? common("loading") : <button className={s.link}
    onClick={retry}>{t("loadFailed")} · {common("retry")}</button>}</p>;
}

export function SubmissionTable({ report, status, retry }: ReportProps) {
  const t = useTranslations("opsDashboard"), locale = useLocale();
  const tally = (exams: Iterable<{ kind: string; starts: number; submitted: number }>) => {
    const sums = new Map<string, { starts: number; submitted: number }>();
    for (const exam of exams) {
      const item = sums.get(exam.kind) ?? { starts: 0, submitted: 0 };
      item.starts += exam.starts;
      item.submitted += exam.submitted;
      sums.set(exam.kind, item);
    }
    return sums;
  };
  const prior = tally(report.priorExams.values());
  const rate = (v?: { starts: number; submitted: number }) => v?.starts ? 100 * v.submitted / v.starts : null;
  const rows = [...tally(report.exams)].sort(([, a], [, b]) => (rate(a) ?? Infinity) - (rate(b) ?? Infinity));
  const signed = new Intl.NumberFormat(locale, { signDisplay: "exceptZero", maximumFractionDigits: 1 });
  return <section className={s.panel} aria-labelledby="submission-title">
    <h2 id="submission-title">{t("kindTitle")}</h2><p className={s.sub}>{t("kindHint")}</p>
    {status !== "success" ? <ReportStatus status={status} retry={retry} /> : rows.length === 0 ? <p>{t("empty")}</p> : <table className={s.table} aria-labelledby="submission-title">
      <thead><tr>{(["kind", "outstanding", "rate", "vsPrevious"] as const).map(k => <th scope="col" key={k}>{t(k)}</th>)}</tr></thead>
      <tbody>{rows.map(([kind, v]) => {
        const change = metricChange(rate(v), rate(prior.get(kind)), "rate");
        return <tr key={kind}><td>{kind}</td>
          <td><Link aria-label={kind + ": " + t("outstandingCount", { n: v.starts - v.submitted })}
            href={listHref("starts", report.first, report.end, { kind, submitted: "false" })}>{(v.starts - v.submitted).toLocaleString(locale)}</Link></td>
          <td>{formatMetric("rate", rate(v), locale)}</td>
          <td>{change === null ? "—" : t("points", { n: signed.format(change) })}</td></tr>;
      })}</tbody></table>}
  </section>;
}

export function DailyReceipts({ report, status, retry }: ReportProps) {
  const t = useTranslations("opsDashboard"), locale = useLocale();
  const [page, setPage] = useState(1), size = 5;
  const days = [...report.dates].reverse().slice((page - 1) * size, page * size);
  return <section className={s.panel} aria-labelledby="daily-receipts-title">
    <div className={s.head}><div><h2 id="daily-receipts-title">{t("dailyReceipts")}</h2>
      <p className={s.sub}>{t("dailyHint")}</p></div>
      <div className="text-end"><small className="block text-text-muted">{t("totalCollected")}</small>
        <strong>{status === "success" ? formatVnd(report.current.receipts, locale) : "—"}</strong></div></div>
    {status !== "success" ? <ReportStatus status={status} retry={retry} /> : !report.current.orders && !report.previous.orders ? <p>{t("empty")}</p> : <>
      <table className={s.table} aria-labelledby="daily-receipts-title"><thead><tr>
        {(["day", "orders", "receipts", "difference"] as const).map(k => <th scope="col" key={k}>{t(k)}</th>)}
      </tr></thead><tbody>{days.map(day => {
        const previousDay = shiftDay(day, -1);
        const current = report.daily.get(day)!.receipts, previous = report.daily.get(previousDay)!.receipts;
        return <tr key={day}><td><Link href={listHref("orders", day, day)}>{shortDay(day, locale)}</Link></td>
          <td>{report.daily.get(day)!.orders.toLocaleString(locale)}</td><td>{formatVnd(current, locale)}</td>
          <td>{current > previous ? "+" : ""}{formatVnd(current - previous, locale)}</td></tr>;
      })}</tbody></table>
      <Pagination className="mt-3" page={page} total={report.days} pageSize={size} onPageChange={setPage} labels={{ nav: t("dailyReceipts") }} />
    </>}
  </section>;
}
