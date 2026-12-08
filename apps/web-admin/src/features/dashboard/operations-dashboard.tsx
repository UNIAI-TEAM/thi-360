"use client";

import { useQuery } from "@tanstack/react-query";
import { Button, Select } from "@thi360/ui";
import Link from "next/link";
import { NAVIGATION, shortcutItems, type OperationId } from "@/lib/navigation";
import { ArrowUpRight, CalendarDays } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useMemo, useState } from "react";
import { ExamActivity } from "./exam-activity";
import { OperationsQueue, useOperationsQueue } from "./operations-queue";
import { buildReport, isSalesMetric, metricChange, metricValue, shiftDay, vnDay, type Metric, type Period } from "./report";
import { attemptReport, receiptReport } from "./report-api";
import { SubmissionTable, DailyReceipts } from "./monitor-tables";
import { PendingCases } from "./pending-cases";
import { TopProducts } from "./top-products";
import { ShiftJournal } from "./shift-journal";
import { formatMetric, TrendPanel } from "./trend-panel";
import s from "./dashboard.module.css";

export function OperationsDashboard({ permissions, entries }: {
  permissions: ReadonlySet<string>;
  entries?: ReadonlySet<OperationId>;
}) {
  const nav = useTranslations("nav");
  // The audit log stays in the System menu; the overview keeps only the Support and Reports shortcuts.
  const destinations = shortcutItems(NAVIGATION, permissions, entries).filter(
    (item) => item.scoped && item.id !== "journal",
  );
  const t = useTranslations("opsDashboard"), common = useTranslations("common"), locale = useLocale();
  const canViewAttempts = permissions.has("ATTEMPT.VIEW"), canViewOrders = permissions.has("ORDER.VIEW"),
    canGrade = permissions.has("GRADING.VIEW"), canAudit = permissions.has("AUDIT.VIEW");
  const [days, setDays] = useState<Period>(7), [choice, choose] = useState<Metric>("starts");
  const [today, setToday] = useState(() => vnDay(Date.now()));
  useEffect(() => {
    const updateDay = () => setToday(vnDay(Date.now()));
    const timer = window.setInterval(updateDay, 60_000);
    window.addEventListener("focus", updateDay);
    return () => { window.clearInterval(timer); window.removeEventListener("focus", updateDay); };
  }, []);
  // Compare two completed civil periods. The queue and today's journal remain live.
  const end = shiftDay(today, -1);
  const attempts = useQuery({
    queryKey: ["attempts", "activity-report", end, days], queryFn: ({ signal }) => attemptReport(end, days, signal),
    enabled: canViewAttempts,
  });
  const receipts = useQuery({
    queryKey: ["orders", "receipts-report", end, days], queryFn: ({ signal }) => receiptReport(end, days, signal),
    enabled: canViewOrders,
  });
  const queue = useOperationsQueue(canViewOrders, canGrade);
  const report = useMemo(() => buildReport(end, days, attempts.data ?? [], receipts.data ?? []),
    [end, days, attempts.data, receipts.data]);
  const metrics: Metric[] = [
    ...(canViewAttempts ? (["starts", "rate"] as const) : []),
    ...(canViewOrders ? (["orders", "receipts"] as const) : []),
  ];
  const metric = metrics.includes(choice) ? choice : metrics[0];
  const source = metric && isSalesMetric(metric) ? receipts : attempts;
  const date = (day: string) => new Date(day + "T12:00:00Z");
  const shortDate = new Intl.DateTimeFormat(locale, { day: "2-digit", month: "2-digit", year: "numeric", timeZone: "UTC" });
  const value = metric ? metricValue(report.current, metric) : null;
  const delta = metric ? metricChange(value, metricValue(report.previous, metric), metric) : null;
  const signed = new Intl.NumberFormat(locale, { signDisplay: "exceptZero", maximumFractionDigits: 1 });
  const hasSide = canViewOrders || canGrade || canAudit;
  return (
    <div className={s.board}>
      <header className={s.heading}>
        <div>
          <p className={s.today}><CalendarDays aria-hidden size={15} /><time dateTime={today}>
            {new Intl.DateTimeFormat(locale, { dateStyle: "full", timeZone: "UTC" }).format(date(today))}
          </time></p>
          <h1>{t("title")}</h1>
        </div>
        {!!metric && <div className={s.period}>
          <label htmlFor="dashboard-period">{t("period")}</label>
          <Select id="dashboard-period" value={String(days)} onValueChange={(v) => setDays(v === "30" ? 30 : 7)}
            options={[7, 30].map((n) => ({ value: String(n), label: t("days", { n }) }))} />
        </div>}
      </header>
      {destinations.length > 0 && (
        <nav aria-label={nav("groups.operations")} className="flex flex-wrap gap-2">
          {destinations.map((item) => (
            <Button key={item.id} asChild variant="outline" className="min-h-11">
              <Link href={item.href}>{nav(`items.${item.id}.label`)}</Link>
            </Button>
          ))}
        </nav>
      )}
      <div className={metric && hasSide ? s.columns : s.single}>
        {metric && <div className={s.column}>
          <section className={s.report} aria-labelledby="report-title">
            <div className={s.reportHead}><h2 id="report-title" tabIndex={-1}>{t("reportTitle")}</h2>
              <span>{shortDate.formatRange(date(report.first), date(report.end))}</span>
            </div>
            <div className={s.heroMetric} aria-live="polite">
              <span>{t(metric)}</span>
              <div><strong>{source.isSuccess ? formatMetric(metric, value, locale) : "—"}</strong>
                {source.isSuccess && (delta === null ? <small>{t("noBaseline")}</small> :
                  <span className={delta < 0 ? s.deltaDown : s.deltaUp}
                    title={t(metric === "rate" ? "pointsChange" : "percentChange", { n: signed.format(delta) })}>
                    {metric === "rate" ? t("points", { n: signed.format(delta) }) : signed.format(delta) + "%"}
                  </span>)}
              </div>
            </div>
            {source.isSuccess ? (
              <TrendPanel key={metric + days} report={report} metric={metric} attempts={attempts.data ?? []}
                receipts={receipts.data ?? []} />
            ) : <p role="status" className={s.status}>{source.isError ? (
              <button className={s.link} onClick={() => void source.refetch()}>{t("loadFailed")} · {common("retry")}</button>
            ) : common("loading")}</p>}
            <div className={s.metricOptions} role="group" aria-label={t("indicators")}>
              {metrics.filter((m) => m !== metric).map((m) => {
                const q = isSalesMetric(m) ? receipts : attempts;
                return <button key={m} type="button" onClick={() => { choose(m); document.getElementById("report-title")?.focus({ preventScroll: true }); }}>
                  <span>{t(m)} <ArrowUpRight aria-hidden size={13} /></span>
                  <b>{q.isSuccess ? formatMetric(m, metricValue(report.current, m), locale) : "—"}</b>
                </button>;
              })}
            </div>
          </section>
          {canViewAttempts && (attempts.isSuccess ? (
            <ExamActivity key={days} report={report} receipts={canViewOrders ? receipts.data : undefined} />
          ) : <section className={s.panel}><h2>{t("byExam")}</h2><p role="status">{attempts.isError ? (
            <button className={s.link} onClick={() => void attempts.refetch()}>{t("loadFailed")} · {common("retry")}</button>
          ) : common("loading")}</p></section>)}
        </div>}
        {hasSide && <div className={s.column}>
          {(canViewOrders || canGrade) && <div className={s.liveQueue}><OperationsQueue queue={queue} orders={canViewOrders} grading={canGrade} /></div>}
          {canViewOrders && <TopProducts receipts={receipts.data} first={report.first} end={report.end}
            isError={receipts.isError} retry={() => void receipts.refetch()} />}
          {canAudit && <ShiftJournal today={today} permissions={permissions} />}
        </div>}
      </div>
      {(canViewAttempts || canViewOrders || canGrade) && <section aria-labelledby="monitor-title" className="grid min-w-0 gap-4">
        <h2 id="monitor-title" className="text-h2 font-semibold">{t("monitorTitle")}</h2>
        <div className="grid min-w-0 gap-4 [grid-template-columns:repeat(auto-fit,minmax(min(100%,28rem),1fr))]">
          {(canViewOrders || canGrade) && <PendingCases orders={canViewOrders} grading={canGrade} />}
          {canViewAttempts && <SubmissionTable report={report} status={attempts.status} retry={() => void attempts.refetch()} />}
        </div>
        {canViewOrders && <DailyReceipts key={report.first} report={report} status={receipts.status} retry={() => void receipts.refetch()} />}
      </section>}
    </div>
  );
}
