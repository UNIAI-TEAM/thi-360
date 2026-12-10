import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import type { Mode, Saved, T } from "./model";

export function ReportTime({ iso, locale, t }: { iso: string; locale: string; t: T }) {
  return (
    <time dateTime={iso}>
      {new Intl.DateTimeFormat(locale, {
        dateStyle: "medium",
        timeStyle: "medium",
        timeZone: APP_TIME_ZONE,
      }).format(new Date(iso))} ({t("vietnamTime")})
    </time>
  );
}

function SourceCuts({ saved, mode, locale, t }: {
  saved: Saved; mode: Mode; locale: string; t: T;
}) {
  const selected = mode === "cash" ? "commerce" : mode === "received" ? "TICKET_RECEIVED"
    : mode === "resolved" ? "TICKET_RESOLVED" : null;
  const sources = Object.entries(saved.summary.watermarks ?? {}).filter(([key]) =>
    !selected || key === selected || key.startsWith(selected + ":"));
  return <section aria-label={t("sourceCuts")} className="space-y-1">

    {sources.length ? <dl className="grid gap-1">
      {sources.map(([key, cut]) => {
        const [feed, ordinal] = key.split(":");
        const name = feed === "commerce" ? t("cashSource") : feed === "TICKET_RECEIVED" ? t("ticketIntake")
          : feed === "TICKET_RESOLVED" ? t("ticketClosure") : feed === "AI_TASK" ? t("AI_TASK") : t("otherSource");
        return <div key={key} className="flex flex-wrap gap-x-2">
          <dt className="text-text-muted">{name}{ordinal && /^\d+$/.test(ordinal) ? " · " + ordinal : ""}</dt>
          <dd className="flex flex-wrap gap-x-2">
            {cut.watermark != null && <span>{t("sourceVersion")}: {cut.watermark}</span>}
            {cut.asOf ? <ReportTime iso={cut.asOf} locale={locale} t={t} />
              : (cut.watermark == null || feed === "commerce") && <span>{t("noSourceCut")}</span>}
          </dd>
        </div>;
      })}
    </dl> : <p>{t("noSourceCut")}</p>}
  </section>;
}

/** Both the result and its export preview describe the retained filter. */
export function AppliedScope({ saved, mode, locale, t }: {
  saved: Saved;
  mode: Mode;
  locale: string;
  t: T;
}) {
  const { filter, asOf } = saved.summary;
  const dimensions = Object.entries({
    platform: filter?.platform, feature: filter?.feature, teamId: filter?.teamId,
    productType: filter?.product?.type, productId: filter?.product?.id,
    voucherId: filter?.voucherId, ...filter?.dimensions,
  }).filter(([, value]) => value != null && value !== "");
  return (
    <div className="grid gap-2 rounded-lg bg-subtle p-4 wrap-anywhere">
      <p className="font-semibold">{t(saved.group)} · {filter?.fromDate} — {filter?.toDate}</p>
      <p>{t("level")}: {mode === "totals" ? t(mode) : t("detailRows") + " · " + t(mode)}</p>
      {dimensions.length > 0 && <dl className="flex flex-wrap gap-x-4 gap-y-1">
        {dimensions.map(([key, value]) => (
          <div key={key} className="min-w-0">
            <dt className="text-text-muted">{t(key)}</dt>
            <dd>{key.endsWith("Id") || key === "status"
              ? <details><summary className="cursor-pointer text-primary-text">{t("showFilterValue")}</summary>{value}</details>
              : t(String(value))}</dd>
          </div>
        ))}
      </dl>}
      {asOf && <p>{t("cut")}: <ReportTime iso={asOf} locale={locale} t={t} /></p>}
      <details><summary className="cursor-pointer text-label font-medium text-primary-text">{t("sourceCuts")}</summary><SourceCuts saved={saved} mode={mode} locale={locale} t={t} /></details>
    </div>
  );
}
