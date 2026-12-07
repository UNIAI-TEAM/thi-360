"use client";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle, Select } from "@thi360/ui";
import { useState } from "react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { listHref, metricChange, type AttemptDay, type ReceiptDay, type Report } from "./report";
import { formatMetric } from "./trend-panel";
import s from "./dashboard.module.css";

export function ExamActivity({
  report,
  receipts,
}: {
  report: Report;
  receipts?: ReceiptDay[];
}) {
  const t = useTranslations("opsDashboard"),
    locale = useLocale();
  const [kind, setKind] = useState(""),
    [limit, setLimit] = useState(10);
  const [exam, setExam] = useState<AttemptDay | null>(null);
  const prior = exam ? report.priorExams.get(exam.examId + ":" + exam.kind) : undefined;
  const money = receipts
    ?.filter((row) => row.day >= report.first && row.productType === "EXAM" && row.productId === exam?.examId)
    .reduce((sum, row) => sum + row.amountVnd, 0);
  const rows = report.exams.filter((x) => !kind || x.kind === kind);
  const percent = (a: number, b: number) => formatMetric("rate", b ? (a * 100) / b : null, locale);
  const signed = new Intl.NumberFormat(locale, { signDisplay: "exceptZero", maximumFractionDigits: 1 });
  return (
    <>
      <section className={s.panel}>
        <div className={s.head}>
          <div>
            <h2>{t("byExam")}</h2>
            <p className={s.sub}>{t("examIntro")}</p>
          </div>
          <Select aria-label={t("filterKind")} className="w-auto max-w-full" value={kind || "all"} onValueChange={(value) => {
            setKind(value === "all" ? "" : value);
            setLimit(10);
          }} options={[{ value: "all", label: t("allKinds") }, ...report.kinds.map(([k]) => ({ value: k, label: k }))]} />
        </div>
        {!rows.length ? (
          <p>{t("empty")}</p>
        ) : (
          <table className={s.table + " " + s.examTable}>
            <thead>
              <tr>
                {(["exam", "starts", "rate", "vsPrevious"] as const).map((k) => (
                  <th key={k}>{t(k)}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.slice(0, limit).map((r) => {
                const prev = report.priorExams.get(r.examId + ":" + r.kind);
                const rate = r.starts ? (100 * r.submitted) / r.starts : null;
                const oldRate = prev?.starts ? (100 * prev.submitted) / prev.starts : null;
                const change = metricChange(rate, oldRate, "rate");
                return <tr key={r.examId + r.kind}>
                  <td data-label={t("exam")}>
                    <div>
                      <button className={s.examLink} onClick={() => setExam(r)}>
                        {r.examName}
                      </button>
                      <small>{r.kind}</small>
                    </div>
                  </td>
                  <td data-label={t("starts")}>{r.starts.toLocaleString(locale)}</td>
                  <td data-label={t("rate")}><span className={s.rateCell}>
                    {rate !== null && <meter min={0} max={100} value={rate} aria-hidden="true" />}
                    {formatMetric("rate", rate, locale)}</span></td>
                  <td data-label={t("vsPrevious")} className={change === null ? s.muted : change < 0 ? s.negative : s.positive}>
                    {change === null ? "—" : t("points", { n: signed.format(change) })}
                  </td>
                </tr>;
              })}
            </tbody>
          </table>
        )}
        {rows.length > limit && (
          <button className={s.link} onClick={() => setLimit((v) => v + 10)}>
            {t("more")}
          </button>
        )}
      </section>
      <Dialog
        open={!!exam}
        onOpenChange={(open) => {
          if (!open) setExam(null);
        }}
      >
        {exam && (
          <DialogContent>
            <DialogHeader>
              <DialogTitle>{exam.examName}</DialogTitle>
              <DialogDescription>
                {exam.kind} · {report.first} – {report.end}
              </DialogDescription>
            </DialogHeader>
            <dl className="grid grid-cols-2 gap-3">
              {[
                [t("starts"), exam.starts.toLocaleString(locale)],
                [t("submitted"), exam.submitted.toLocaleString(locale)],
                [t("rate"), percent(exam.submitted, exam.starts)],
                [t("previous"), percent(prior?.submitted ?? 0, prior?.starts ?? 0)],
                ...(money === undefined ? [] : [[t("receipts"), formatMetric("receipts", money, locale)]]),
              ].map(([label, value]) => (
                <div key={label}>
                  <dt className="text-caption text-text-muted">{label}</dt>
                  <dd className="font-semibold">{value}</dd>
                </div>
              ))}
            </dl>
            <div className="flex flex-wrap gap-3 text-primary-text underline">
              <Link
                href={listHref("starts", report.first, report.end, { exam: exam.examId, kind: exam.kind })}
              >
                {t("seeAttempts")}
              </Link>
              <Link href={listHref("submitted", report.first, report.end, { exam: exam.examId, kind: exam.kind })}>
                {t("submittedCount", { n: exam.submitted })}
              </Link>
              <Link
                href={listHref("starts", report.first, report.end, {
                  exam: exam.examId,
                  kind: exam.kind,
                  submitted: "false",
                })}
              >
                {t("outstandingCount", { n: exam.starts - exam.submitted })}
              </Link>
              {money !== undefined && (
                <Link href={listHref("receipts", report.first, report.end, { productId: exam.examId })}>
                  {t("seeOrders")}
                </Link>
              )}
            </div>
          </DialogContent>
        )}
      </Dialog>
    </>
  );
}
