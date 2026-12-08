"use client";
import { useId, useState, useEffect, useRef } from "react";
import { useQuery } from "@tanstack/react-query";
import { getReportDictionary } from "@thi360/api-client";
import { Button, Card, EmptyState, DetailHeader, NavTabs, NavTab, PageHeader } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { ChartColumn, ChevronDown, ChevronUp, SlidersHorizontal } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useSession } from "@/features/session/session-provider";
import { createBrowserApiClient } from "@/lib/api/client";
import {
  apply,
  failure,
  reopen,
  reportLabels,
  type Filter,
  type Group,
  type Mode,
  type T,
} from "./model";
import { ReportRows } from "./metric-table";
import { AppliedScope } from "./applied-scope";
import { ExportDialog } from "./export-dialog";

import { FilterInput, FilterSelect } from "@/components/list-filter/filter-fields";
import { FILTER_FORM } from "@/features/users/components/list-filters";

const zone = "Asia/Ho_Chi_Minh";
type GroupDraft = {mode?: Mode; dimension?: string; extra?: Record<string,string>};
function ReturnLink(props: React.ComponentProps<typeof Link>) {
  return <Link {...props} scroll={false} />;
}
export function Board({ reconcile = false }: { reconcile?: boolean }) {
  const session = useSession(),
    locale = useLocale(),
    t = reportLabels(useTranslations("reports"));
  const params = useSearchParams();
  if (
    session.status !== "ready" ||
    !session.session.permissions.includes("REPORT.VIEW")
  )
    return (
      <p role="status">
        {t(session.status === "loading" ? "loading" : "denied")}
      </p>
    );
  const { id, permissions, realm } = session.session;
  const owner = [realm, id, ...[...permissions].sort()].join(":");
  const mode = params.get("mode"),
    snapshot = params.get("snapshot");
  if (mode && !["cash", "received", "resolved", "totals"].includes(mode))
    return <p role="alert">{t("error")}</p>;
  const selected = (mode ?? "totals") as Mode;
  if (
    selected !== "totals" &&
    !permissions.includes(selected === "cash" ? "ORDER.VIEW" : "SUPPORT.VIEW")
  )
    return <p role="alert">{t("denied")}</p>;
  return (
    <BoardContent
      key={JSON.stringify([owner, snapshot, selected])}
      {...{
        owner,
        permissions,
        t,
        locale,
        reconcile,
        snapshot,
        selected,
        requestedGroup: params.get("group"),
        metric: params.get("metric"),
      }}
    />
  );
}
function BoardContent({
  owner,
  permissions,
  t,
  locale,
  reconcile,
  snapshot,
  selected,
  requestedGroup,
  metric,
}: {
  owner: string;
  permissions: string[];
  t: T;
  locale: string;
  reconcile: boolean;
  snapshot: string | null;
  selected: Mode;
  requestedGroup: string | null;
  metric: string | null;
}) {
  const [client] = useState(createBrowserApiClient);
  const dict = useQuery({
    queryKey: ["board-dictionary", owner],
    queryFn: () => getReportDictionary(client),
    retry: false,
    gcTime: 0,
  });
  const [today] = useState(() =>
    new Intl.DateTimeFormat("en-CA", {
      timeZone: zone,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
    }).format(new Date()),
  );
  const [draftFrom, setFrom] = useState<string>(),
    [draftTo, setTo] = useState<string>();
  const advancedId = useId();
  const [advancedOpen,setAdvancedOpen] = useState(false);
  const [drafts, setDrafts] = useState<Partial<Record<Group,GroupDraft>>>({});
  const [busy, setBusy] = useState(false),
    [issue, setIssue] = useState("");
  const [cursor, setCursor] = useState<string>(),
    [filterVersion, setVersion] = useState(0);
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);
  const groups = Array.from(
    new Set(dict.data?.flatMap((d) => (d.group ? [d.group] : []))),
  );
  const saved = useQuery({
    queryKey: [
      "board-snapshot",
      owner,
      snapshot,
      selected,
      cursor,
      filterVersion,
    ],
    queryFn: () => reopen(client, snapshot!, selected, cursor),
    retry: false,
    gcTime: 0,
    enabled: !!snapshot && !busy && !issue,
  });
  const filter = saved.data?.summary.filter;
  const group = requestedGroup===null ? filter?.group ?? groups[0] : groups.find(g=>g===requestedGroup);
  const draft = group ? drafts[group] : undefined;
  const initial = group===filter?.group ? filter : undefined;
  function edit(change:GroupDraft) {
    if(group)setDrafts(previous=>({...previous,[group]:{...previous[group],...change}}));
  }
  const from = draftFrom ?? filter?.fromDate ?? today;
  const to = draftTo ?? filter?.toDate ?? today;
  const mode = draft?.mode ?? (initial ? selected : "totals");
  const dimension = draft?.dimension ?? initial?.platform ?? initial?.feature ?? "";
  const extra: Record<string, string> = draft?.extra ?? {
    ...initial?.dimensions,
    voucherId: initial?.voucherId ?? "",
    productId: initial?.product?.id ?? "",
    productType: initial?.product?.type ?? "EXAM",
  };
  const setMode=(mode:Mode)=>edit({mode});
  const setDimension=(dimension:string)=>edit({dimension});
  const setExtra=(extra:Record<string,string>)=>edit({extra});
  const denied = (e: unknown) => setIssue(failure(e));
  const go = (id: string, m: Mode) =>
    "/reports?snapshot=" + encodeURIComponent(id) + "&mode=" + m;
  const applyDraft = async () => {
    if (!group || busy) return;
    setBusy(true);
    setIssue("");
    try {
      const filter: Filter = { group, fromDate: from, toDate: to, zone };
      if (group === "COMMERCE" && dimension)
        filter.platform = dimension as Filter["platform"];
      if (group === "AI" && dimension)
        filter.feature = dimension as Filter["feature"];
      if (group === "COMMERCE" && extra.voucherId)
        filter.voucherId = extra.voucherId;
      if (group === "COMMERCE" && extra.productId)
        filter.product = {
          id: extra.productId,
          type: extra.productType === "BUNDLE" ? "BUNDLE" : "EXAM",
        };
      if (group === "EXAM_LEARNING" || group === "COMMERCE") {
        const dims = Object.fromEntries(
          Object.entries(extra).filter(
            ([k, v]) =>
              [
                "examId",
                "productVersionId",
                "form",
                "subjectId",
                "status",
              ].includes(k) && v,
          ),
        );
        if (Object.keys(dims).length) filter.dimensions = dims;
      }
      const id = await apply(client, filter, mode);
      if (alive.current) {
        setCursor(undefined);
        window.history.pushState(null, "", go(id, mode));
        setVersion((v) => v + 1);
      }
    } catch (e) {
      if (alive.current) denied(e);
    } finally {
      if (alive.current) setBusy(false);
    }
  };
  const result = saved.data;
  const returnMetric =
    metric && result?.summary.dictionary?.some((d) => d.key === metric)
      ? metric
      : null;
  const returnedFocus = useRef(false);
  const showingRows = !!result && !busy && !issue && !saved.isFetching &&
    !saved.isError && !dict.isLoading && !dict.isError;
  useEffect(() => {
    if (reconcile || !showingRows || !location.hash.startsWith("#metric-")) return;
    // A cached summary can arrive while the row links are still unmounted.
    const target = document.getElementById(location.hash.slice(1));
    if (!target) return;
    const frame = requestAnimationFrame(() => {
      if (!returnedFocus.current || document.activeElement === document.body) {
        target.focus();
        returnedFocus.current = true;
      }
    });
    return () => cancelAnimationFrame(frame);
  }, [reconcile, showingRows, snapshot]);
  const url = snapshot ? go(snapshot, selected) : "/reports";
  return (
    <section className="flex w-full min-w-0 flex-col gap-5 text-text">
      {reconcile ? <DetailHeader title={t("details")} linkComponent={ReturnLink}
        back={{label:t("back"),href:url+(returnMetric ? "#metric-"+returnMetric : "#report-result")}}/>
        : <PageHeader title={t("title")} description={t("intro")}/>}
      {!reconcile && (
        <Card padding="md" className="@container">
          <form aria-label={t("filters")} className="flex flex-col gap-3" onSubmit={event=>{event.preventDefault();void applyDraft();}}>
            {groups.length > 0 && <NavTabs aria-label={t("group")} className="w-fit max-w-full rounded-lg bg-subtle p-1 [&_ul]:m-0 [&_ul]:flex-wrap [&_ul]:overflow-visible [&_ul]:p-0">
              {groups.map(g => <NavTab key={g} asChild current={g===group} className="px-3.5 aria-[current=page]:bg-surface aria-[current=page]:shadow-sm">
                <Link scroll={false} href={url+(snapshot ? "&" : "?")+"group="+encodeURIComponent(g)}>{t(g)}</Link>
              </NavTab>)}
            </NavTabs>}
            {requestedGroup!==null && dict.isSuccess && !group && <p role="alert">{t("denied")}</p>}
            <div className={FILTER_FORM}>
              <FilterInput label={t("from")} type="date" required value={from} max={to} onChange={e=>setFrom(e.target.value)}/>
              <FilterInput label={t("to")} type="date" required value={to} min={from} onChange={e=>setTo(e.target.value)}/>
              {(group==="COMMERCE"||group==="AI")&&<FilterSelect label={t(group==="AI"?"feature":"platform")}
                value={dimension} onChange={setDimension} options={[{value:"",label:t("all")},
                  ...(group==="AI"?["EXPLANATION","PRACTICE","STRENGTH_WEAKNESS"]:["WEB","APP","UNKNOWN"]).map(value=>({value,label:t(value)}))]}/>}
              <FilterSelect label={t("level")} value={mode} onChange={v=>setMode(v as Mode)}
                options={["totals",...(group==="COMMERCE"&&permissions.includes("ORDER.VIEW")?["cash"]:[]),
                  ...(group==="SUPPORT"&&permissions.includes("SUPPORT.VIEW")?["received","resolved"]:[])].map(value=>({value,label:t(value)}))}/>
              <Button disabled={busy||!group||dict.isError} type="submit">{t("apply")}</Button>
              {(group==="EXAM_LEARNING" || group==="COMMERCE") && (
                <Button type="button" variant="secondary" aria-expanded={advancedOpen} aria-controls={advancedId}
                  onClick={() => setAdvancedOpen(open => !open)}>
                  <SlidersHorizontal aria-hidden="true" />{t("dimensions")}
                  {advancedOpen ? <ChevronUp aria-hidden="true"/> : <ChevronDown aria-hidden="true"/>}
                </Button>
              )}
            </div>
            {(group==="EXAM_LEARNING"||group==="COMMERCE")&&
              <div id={advancedId} hidden={!advancedOpen} className="border-t border-border">
                <div className={FILTER_FORM+" mt-3"}>
                  {(group==="COMMERCE"?["voucherId","productId","productVersionId","examId","subjectId"]:["productVersionId","examId","subjectId"]).map(k=>
                    <FilterInput key={k} label={t(k)} value={extra[k]??""} pattern="[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"
                      onChange={e=>setExtra({...extra,[k]:e.target.value})}/>)}
                  {group==="COMMERCE"&&<FilterSelect label={t("productType")} value={extra.productType??"EXAM"}
                    onChange={v=>setExtra({...extra,productType:v})} options={["EXAM","BUNDLE"].map(value=>({value,label:t(value)}))}/>}
                  <FilterSelect label={t("form")} value={extra.form??""} onChange={v=>setExtra({...extra,form:v})}
                    options={[{value:"",label:t("all")},...["FULL","SECTION","SUBJECT","TOPIC"].map(value=>({value,label:t(value)}))]}/>
                  <FilterInput label={t("status")} value={extra.status??""} pattern="[A-Z][A-Z0-9_]{0,39}" onChange={e=>setExtra({...extra,status:e.target.value})}/>
                </div>
              </div>}
          </form>
        </Card>
      )}
      <Card id="report-result" tabIndex={-1} padding="md" className="min-w-0 space-y-5 sm:p-6">
        <header className="flex flex-wrap items-center justify-between gap-3 border-b border-border pb-4">
          <h2 className="text-h2 font-semibold">{t("applied")}</h2>
          {snapshot &&
            permissions.includes("REPORT.EXPORT") &&
            !saved.isError &&
            !dict.isError &&
            !issue && (
              <ExportDialog
                key={snapshot + ":" + selected}
                client={client}
                saved={saved.isFetching || busy ? undefined : result}
                mode={selected}
                locale={locale}
                t={t}
                onFailure={denied}
              />
            )}
        </header>
        {issue || saved.isError || dict.isError ? (
          <p role="alert">{t(issue || failure(saved.error ?? dict.error))}</p>
        ) : busy || (snapshot && saved.isFetching) || dict.isLoading ? (
          <p role="status">{t("loading")}</p>
        ) : !result || !snapshot ? (
          <div role="status"><EmptyState icon={<ChartColumn />} headingLevel={3} title={t(groups.length ? "choosePeriod" : "empty")} description={groups.length ? t("waiting") : undefined} /></div>
        ) : (
          <>
            <AppliedScope saved={result} mode={selected} locale={locale} t={t} />
            <ReportRows
              saved={result}
              t={t}
              locale={locale}
              reconcileHref={
                reconcile
                  ? undefined
                  : url.replace("/reports?", "/reports/reconcile?")
              }
              metric={reconcile ? returnMetric : undefined}
            />
            {result.kind !== "totals" && result.next && (
              <Button onClick={() => setCursor(result.next!)}>
                {t("next")}
              </Button>
            )}
            <div className="flex flex-wrap gap-4">
              {!reconcile && (
                <Link className="font-medium text-primary-text underline underline-offset-4" href={url.replace("/reports?", "/reports/reconcile?")}>
                  {t("details")}
                </Link>
              )}
            </div>
          </>
        )}
      </Card>
    </section>
  );
}
