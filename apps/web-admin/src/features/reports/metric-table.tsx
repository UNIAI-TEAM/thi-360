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
}: {
  title: string;
  heads: string[];
  rows: ReactNode[][];
}) {
  const heading=useId();
  const columns:TableProps<GridRow>["columns"]=heads.map((header,i)=>({id:String(i),header,cell:gridCell}));
  return <section className="min-w-0">
    <h3 id={heading} className="pb-2 pt-3 text-h3 font-semibold">{title}</h3>
    <Table aria-label={title} aria-labelledby={heading} columns={columns}
      data={rows.map((cells,i)=>({id:String(i),cells}))} getRowId={row=>row.id} empty={null}
      className="[&_td]:align-top [&_td]:wrap-anywhere"
      cards={{render:row=><dl className="grid gap-2">{row.cells.map((cell,i)=>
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
  const defs = (summary.dictionary ?? []).filter(
    (d) => !metric || d.key === metric,
  );
  return (
    <>
      {Array.from(new Set(defs.map((d) => d.family))).map((family) => (
        <Grid
          key={family}
          title={t(family ?? "")}
          heads={[t("metric"), t("value"), t("definition")]}
          rows={defs
            .filter((d) => d.family === family)
            .map((d) => {
              const m = summary.totals?.[d.key ?? ""];
              const numeric =
                m?.availability === "DATA" ||
                m?.availability === "CONFIRMED_ZERO";
              return [
                reconcileHref && d.key ? (
                  <Link
                    className="font-medium text-primary-text underline underline-offset-4"
                    id={"metric-" + d.key}
                    href={
                      reconcileHref + "&metric=" + encodeURIComponent(d.key)
                    }
                  >
                    {t(d.key)}
                  </Link>
                ) : (
                  t(d.key ?? "")
                ),
                <div key="measure">
                  {numeric && m.value != null && (
                    <strong className="text-h3 tabular-nums">
                      {new Intl.NumberFormat(
                        locale,
                        d.unit === "VND"
                          ? { style: "currency", currency: "VND" }
                          : {},
                      ).format(m.value)}{" "}
                    </strong>
                  )}
                  {m?.availability !== "DATA" && t(d.group === "AI" && m?.availability === "SOURCE_UNAVAILABLE"
                    ? "aiSourceUnavailable" : m?.availability ?? "unavailable")}
                  {m?.reason && !numeric && !(d.group === "AI" && m.reason === "AI_TASK") && <p>{t(m.reason)}</p>}
                  {m?.observed && (
                    <p>
                      {t("observed")}:{" "}
                      {Object.entries({ ...m.observed, ...m.observed.outcomes })
                        .filter(([, v]) => typeof v === "number")
                        .map(([k, v]) => t(k) + ": " + new Intl.NumberFormat(locale).format(Number(v)))
                        .join(" · ")}
                    </p>
                  )}
                  {numeric &&
                    m.distribution?.map((b, i) => (
                      <p key={i}>
                        {t("scoreScale")} {i + 1} ({t("maximum")}: {b.scaleMax ?? b.rawMax}):{" "}
                        {b.buckets?.map(v => v.display + " " + t("points") + ": " + v.attempts + " " + t("attempts")).join(" · ")}
                      </p>
                    ))}
                </div>,
                t("help_" + d.key),
              ];
            })}
        />
      ))}
    </>
  );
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
