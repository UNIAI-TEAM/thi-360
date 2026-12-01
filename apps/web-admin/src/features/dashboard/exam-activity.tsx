"use client";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@thi360/ui";
import { useState } from "react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { listHref, type AttemptDay, type ReceiptDay, type Report } from "./report";
import { formatMetric } from "./trend-panel";
import s from "./dashboard.module.css";

export function ExamActivity({
  report,
  attempts,
  receipts,
}: {
  report: Report;
  attempts: AttemptDay[];
  receipts?: ReceiptDay[];
}) {
  const t = useTranslations("opsDashboard"),
    locale = useLocale();
  const [kind, setKind] = useState(""),
    [limit, setLimit] = useState(10);
  const [exam, setExam] = useState<AttemptDay | null>(null);
  const prior = attempts
    .filter((row) => row.day < report.first && row.examId === exam?.examId && row.kind === exam?.kind)
    .reduce((sum, row) => ({ starts: sum.starts + row.starts, submitted: sum.submitted + row.submitted }), {
      starts: 0,
      submitted: 0,
    });
  const money = receipts
    ?.filter((row) => row.day >= report.first && row.productType === "EXAM" && row.productId === exam?.examId)
    .reduce((sum, row) => sum + row.amountVnd, 0);
  const rows = report.exams.filter((x) => !kind || x.kind === kind);
  const total = report.current,
    percent = (a: number, b: number) => formatMetric("rate", b ? (a * 100) / b : null, locale);
  const low = report.exams.reduce<(typeof rows)[number] | undefined>(
    (a, b) => (!a || a.submitted / a.starts > b.submitted / b.starts ? b : a),
    undefined,
  );
  return (
    <>
      <div className={s.cols}>
        <section className={s.panel}>
          <h2>{t("byKind")}</h2>
          <p className={s.sub}>{t("kindIntro")}</p>
          {report.kinds.length === 0 && <p>{t("empty")}</p>}
          {report.kinds.map(([code, v]) => (
            <div className={s.bar} key={code}>
              <Link href={listHref("starts", report.first, report.end, { kind: code })}>{code}</Link>
              <i
                style={{
                  width:
                    (report.kinds[0]![1].current ? (100 * v.current) / report.kinds[0]![1].current : 0) + "%",
                }}
              />
              <b>{v.current.toLocaleString(locale)}</b>
              <small>
                {v.previous
                  ? new Intl.NumberFormat(locale, {
                      style: "percent",
                      signDisplay: "exceptZero",
                      maximumFractionDigits: 1,
                    }).format(v.current / v.previous - 1)
                  : "—"}
              </small>
            </div>
          ))}
        </section>
        <section className={s.panel}>
          <h2>{t("submission")}</h2>
          <p className={s.sub}>{t("cohort")}</p>
          <strong>{percent(total.submitted, total.starts)}</strong>
          <div className={s.progress}>
            <i style={{ width: (total.starts ? (100 * total.submitted) / total.starts : 0) + "%" }} />
          </div>
          <div className={s.line}>
            <Link href={listHref("submitted", report.first, report.end)}>
              {t("submittedCount", { n: total.submitted })}
            </Link>
            <Link href={listHref("starts", report.first, report.end, { submitted: "false" })}>
              {t("outstandingCount", { n: total.starts - total.submitted })}
            </Link>
          </div>
          {low && (
            <p className={s.sub}>
              {t("lowest")}{" "}
              <Link href={listHref("starts", report.first, report.end, { exam: low.examId, kind: low.kind })}>
                {low.examName} · {percent(low.submitted, low.starts)}
              </Link>
            </p>
          )}
        </section>
      </div>
      <section className={s.panel}>
        <div className={s.head}>
          <div>
            <h2>{t("byExam")}</h2>
            <p className={s.sub}>{t("examIntro")}</p>
          </div>
          <select
            aria-label={t("filterKind")}
            value={kind}
            onChange={(e) => {
              setKind(e.target.value);
              setLimit(10);
            }}
          >
            <option value="">{t("allKinds")}</option>
            {report.kinds.map(([k]) => (
              <option key={k}>{k}</option>
            ))}
          </select>
        </div>
        {!rows.length ? (
          <p>{t("empty")}</p>
        ) : (
          <table className={s.table + " " + s.stack}>
            <thead>
              <tr>
                {(["exam", "starts", "submitted", "rate"] as const).map((k) => (
                  <th key={k}>{t(k)}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.slice(0, limit).map((r) => (
                <tr key={r.examId + r.kind}>
                  <td data-label={t("exam")}>
                    <div>
                      <button className={s.link} onClick={() => setExam(r)}>
                        {r.examName}
                      </button>
                      <small>{r.kind}</small>
                    </div>
                  </td>
                  <td data-label={t("starts")}>{r.starts.toLocaleString(locale)}</td>
                  <td data-label={t("submitted")}>
                    <Link
                      href={listHref("submitted", report.first, report.end, { exam: r.examId, kind: r.kind })}
                    >
                      {r.submitted.toLocaleString(locale)}
                    </Link>
                  </td>
                  <td data-label={t("rate")}>{percent(r.submitted, r.starts)}</td>
                </tr>
              ))}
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
                [t("previous"), percent(prior.submitted, prior.starts)],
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
