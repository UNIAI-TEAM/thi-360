"use client";

import { useQuery } from "@tanstack/react-query";
import { PageHeader } from "@thi360/ui";
import { BadgePercent, Banknote, CheckCheck, Timer } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useMemo, useState } from "react";
import { ExamActivity } from "./exam-activity";
import { OperationsQueue, PriorityOrder, useOperationsQueue } from "./operations-queue";
import { buildReport, metricValue, shiftDay, vnDay, type Metric, type Period } from "./report";
import { attemptReport, receiptReport } from "./report-api";
import { ShiftJournal } from "./shift-journal";
import { formatMetric, shortDay, TrendPanel } from "./trend-panel";
import s from "./dashboard.module.css";

const icons = { starts: Timer, submitted: CheckCheck, rate: BadgePercent, receipts: Banknote };
function Sparkline({ values }: { values: (number | null)[] }) {
  const numbers = values.filter((v): v is number => v !== null);
  if (numbers.length < 2) return null;
  const min = Math.min(...numbers),
    span = Math.max(...numbers) - min || 1;
  const path = values
    .map((v, i) =>
      v === null
        ? ""
        : (i === 0 || values[i - 1] === null ? "M" : "L") +
          (i * 64) / (values.length - 1) +
          " " +
          (22 - (20 * (v - min)) / span),
    )
    .join(" ");
  return (
    <svg aria-hidden="true" viewBox="0 0 66 24" width="52" height="22">
      <path d={path} fill="none" stroke="currentColor" strokeWidth="1.8" />
    </svg>
  );
}

export function OperationsDashboard({ permissions }: { permissions: ReadonlySet<string> }) {
  const t = useTranslations("opsDashboard"),
    common = useTranslations("common"),
    locale = useLocale();
  const canViewAttempts = permissions.has("ATTEMPT.VIEW"),
    canViewOrders = permissions.has("ORDER.VIEW"),
    canGrade = permissions.has("GRADING.VIEW");
  const [days, setDays] = useState<Period>(7),
    [choice, choose] = useState<Metric>(canViewAttempts ? "starts" : "receipts");
  // Exclude today's partial civil day so the two periods are comparable. The live queue is separate.
  const [today, setToday] = useState(() => vnDay(Date.now()));
  useEffect(() => {
    const updateDay = () => setToday(vnDay(Date.now()));
    const timer = window.setInterval(updateDay, 60_000);
    window.addEventListener("focus", updateDay);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("focus", updateDay);
    };
  }, []);
  const end = shiftDay(today, -1);
  const attempts = useQuery({
    queryKey: ["attempts", "activity-report", end, days],
    queryFn: ({ signal }) => attemptReport(end, days, signal),
    enabled: canViewAttempts,
  });
  const receipts = useQuery({
    queryKey: ["orders", "receipts-report", end, days],
    queryFn: ({ signal }) => receiptReport(end, days, signal),
    enabled: canViewOrders,
  });
  const queue = useOperationsQueue(canViewOrders, canGrade);
  const report = useMemo(
    () => buildReport(end, days, attempts.data ?? [], receipts.data ?? []),
    [end, days, attempts.data, receipts.data],
  );
  const metrics: Metric[] = [
    ...(canViewAttempts ? (["starts", "submitted", "rate"] as const) : []),
    ...(canViewOrders ? (["receipts"] as const) : []),
  ];
  const metric = metrics.includes(choice) ? choice : metrics[0];
  const q = metric === "receipts" ? receipts : attempts;
  const queueBlock =
    canViewOrders || canGrade ? (
      <OperationsQueue queue={queue} orders={canViewOrders} grading={canGrade} />
    ) : null;
  return (
    <div className={s.board}>
      <PageHeader
        title={t("title")}
        description={
          metrics.length ? t("range", { from: shortDay(report.first, locale), to: report.end }) : t("queue")
        }
        actions={
          metrics.length ? (
            <label>
              {t("period")}{" "}
              <select value={days} onChange={(e) => setDays(Number(e.target.value) as Period)}>
                {[7, 30].map((n) => (
                  <option key={n} value={n}>
                    {t("days", { n })}
                  </option>
                ))}
              </select>
            </label>
          ) : undefined
        }
      />
      {!!metrics.length && (
        <section className={s.stats} aria-label={t("indicators")}>
          {metrics.map((m) => {
            const data = m === "receipts" ? receipts : attempts,
              current = metricValue(report.current, m),
              prev = metricValue(report.previous, m);
            const diff =
                current !== null && prev !== null && (m === "rate" || prev !== 0)
                  ? m === "rate"
                    ? current - prev
                    : (current / prev - 1) * 100
                  : null,
              Icon = icons[m];
            return (
              <button key={m} aria-pressed={metric === m} onClick={() => choose(m)}>
                <span className={s.kpiLabel}>
                  <Icon size={16} aria-hidden />
                  {t(m)}
                </span>
                <span className={s.metricLine}>
                  <b>{data.isSuccess ? formatMetric(m, current, locale) : "—"}</b>
                  {data.isSuccess && (
                    <Sparkline values={report.dates.map((day) => metricValue(report.daily.get(day)!, m))} />
                  )}
                </span>
                <small>
                  {!data.isSuccess
                    ? data.isError
                      ? t("loadFailed")
                      : common("loading")
                    : diff === null
                      ? t("noBaseline")
                      : t(m === "rate" ? "pointsChange" : "percentChange", {
                          n: new Intl.NumberFormat(locale, {
                            signDisplay: "exceptZero",
                            maximumFractionDigits: 1,
                          }).format(diff),
                        })}
                </small>
              </button>
            );
          })}
        </section>
      )}
      {canViewOrders && <PriorityOrder queue={queue} />}
      <div className={metric && queueBlock ? s.cols : undefined}>
        {metric &&
          (q.isSuccess ? (
            <TrendPanel
              key={metric + days}
              report={report}
              metric={metric}
              attempts={attempts.data ?? []}
              receipts={receipts.data ?? []}
            />
          ) : (
            <section className={s.panel} role="status">
              <h2>{t("trend", { metric: t(metric) })}</h2>
              {q.isError ? (
                <button className={s.link} onClick={() => void q.refetch()}>
                  {t("loadFailed")} · {common("retry")}
                </button>
              ) : (
                common("loading")
              )}
            </section>
          ))}
        {queueBlock}
      </div>
      {canViewAttempts && attempts.isSuccess && (
        <ExamActivity
          key={days}
          report={report}
          attempts={attempts.data}
          receipts={canViewOrders ? receipts.data : undefined}
        />
      )}
      {permissions.has("AUDIT.VIEW") && <ShiftJournal today={today} permissions={permissions} />}
    </div>
  );
}
