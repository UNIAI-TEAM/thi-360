import { ArrowUpRight } from "lucide-react";
import Link from "next/link";
import { useId, type ReactNode } from "react";
import { Table, type TableProps } from "@thi360/ui";
import { cashColumns, type Saved, type Summary, type T } from "./model";

type GridRow = { id: string; cells: ReactNode[] };
const gridCell = ({row, column}: {row: {original:GridRow}; column: {id:string}}) => row.original.cells[Number(column.id)];
function Grid({
  title,
  heads,
  rows,
  breakpoint,
}: {
  title: string;
  heads: string[];
  rows: ReactNode[][];
  breakpoint?: number;
}) {
  const heading=useId();
  const columns:TableProps<GridRow>["columns"]=heads.map((header,i)=>({id:String(i),header,cell:gridCell}));
  return <section className="min-w-0">
    <h3 id={heading} className="pb-2 pt-3 text-h3 font-semibold">{title}</h3>
    <Table aria-label={title} aria-labelledby={heading} columns={columns}
      data={rows.map((cells,i)=>({id:String(i),cells}))} getRowId={row=>row.id} empty={null}
      className="[&_td]:align-top [&_td]:wrap-anywhere"
      cards={{breakpoint, render:row=><dl className="grid gap-2">{row.cells.map((cell,i)=>
        <div key={heads[i]} className="min-w-0 wrap-anywhere"><dt className="font-semibold">{heads[i]}</dt><dd>{cell}</dd></div>)}</dl>}}/>
  </section>;
}
export function MetricTable({
  summary,
  t,
  locale,
  reconcileHref,
  metric,
}: {
  summary: Summary;
  t: T;
  locale: string;
  reconcileHref?: string;
  metric?: string | null;
}) {
  const defs = (summary.dictionary ?? []).filter(d => !metric || d.key === metric);
  const families = [...new Set(defs.map(d => d.family ?? ""))];
  if (!defs.length) return <p role="status">{t("empty")}</p>;
  const number = new Intl.NumberFormat(locale);
  const money = new Intl.NumberFormat(locale,{style:"currency",currency:"VND"});
  return <table role="table" className="report-ledger w-full border-collapse text-start" aria-label={t("applied")}>
    <thead role="rowgroup"><tr role="row">
      <th role="columnheader" scope="col">{t("metric")}</th>
      <th role="columnheader" scope="col" className="text-end">{t("value")}</th>
      <th role="columnheader" scope="col">{t("notes")}</th>
    </tr></thead>
    {families.map((family,index) => {
      const items = defs.filter(d => (d.family ?? "") === family);
      const noMatches = items.every(d => summary.totals?.[d.key ?? ""]?.availability === "NO_MATCH");
      return <tbody key={family} role="rowgroup" aria-label={t(family)}>
        <tr role="row" className="report-family"><th role="rowheader" scope="rowgroup" colSpan={3}>
          <span className="me-2 tabular-nums text-text-muted">{String(index+1).padStart(2,"0")}</span>
          {t(family)}{noMatches && <span className="ms-3 text-label font-normal text-text-muted">{t("NO_MATCH")}</span>}
        </th></tr>
        {items.map(d => {
          const key = d.key ?? "";
          const m = summary.totals?.[key];
          const numeric = m?.availability === "DATA" || m?.availability === "CONFIRMED_ZERO";
          return <tr key={key} role="row" className="report-line">
            <th role="rowheader" scope="row">{reconcileHref && key
              ? <Link id={"metric-"+key} className="text-primary-text underline-offset-4 hover:underline" href={reconcileHref+"&metric="+encodeURIComponent(key)}>
                {t(key)} <ArrowUpRight aria-hidden="true" className="inline size-3 print:hidden" />
              </Link> : t(key)}</th>
            <td role="cell" className="text-end tabular-nums">{numeric && m.value != null
              ? <strong>{(d.unit === "VND" ? money : number).format(m.value)}</strong>
              : noMatches ? "—" : t(d.group === "AI" && m?.availability === "SOURCE_UNAVAILABLE" ? "aiSourceUnavailable" : m?.availability ?? "unavailable")}
              {m?.availability === "CONFIRMED_ZERO" && <small className="block text-text-muted">{t("CONFIRMED_ZERO")}</small>}
            </td>
            <td role="cell" className="report-note text-label text-text-muted"><p>{t("help_" + key)}</p>
      {m?.reason && t(m.reason) !== t("unspecified") && !numeric && !(d.group === "AI" && m.reason === "AI_TASK") && <p>{t(m.reason)}</p>}
      {m?.observed && <p>{t("observed")}: {Object.entries({...m.observed,...m.observed.outcomes}).filter(([,v]) => typeof v === "number").map(([k,v]) => t(k) + ": " + number.format(Number(v))).join(" · ")}</p>}
      {numeric && m.distribution?.map((band,i) => <div key={i}>
        <p>{t("scoreScale")} {i + 1} ({t("maximum")}: {band.scaleMax ?? band.rawMax})</p>
        <ul>{band.buckets?.map((bucket,j) => <li key={j}>{bucket.display} {t("points")}: {bucket.attempts} {t("attempts")}</li>)}</ul>
      </div>)}
            </td>
          </tr>;
        })}
      </tbody>;
    })}
  </table>;
}
export function ReportRows({
  saved,
  t,
  locale,
  reconcileHref,
  metric,
}: {
  saved: Saved;
  t: T;
  locale: string;
  reconcileHref?: string;
  metric?: string | null;
}) {
  if (saved.kind === "totals")
    return (
      <MetricTable
        summary={saved.summary}
        t={t}
        locale={locale}
        reconcileHref={reconcileHref}
        metric={metric}
      />
    );
  if (!saved.rows.length) return <p role="status">{t("empty")}</p>;
  if (saved.kind === "cash")
    return (
      <Grid
        title={t("cash")}
        heads={cashColumns.map(t)}
        rows={saved.rows.map((row) =>
          cashColumns.map((k) =>
            row[k] == null ? "—" : new Intl.NumberFormat(locale).format(row[k]),
          ),
        )}
      />
    );
  return (
    <Grid
      title={t("SUPPORT")}
      heads={[t("metric"), t("businessDate")]}
      rows={saved.rows.map((row) => [
        t(row.metric.toLowerCase()),
        row.businessDate,
      ])}
    />
  );
}
