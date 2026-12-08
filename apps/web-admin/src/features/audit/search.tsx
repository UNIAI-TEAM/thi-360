"use client";
import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { listAuditEvents } from "@thi360/api-client";
import { Button, Card, DetailHeader, ListCard, PageHeader, Table, type TableProps } from "@thi360/ui";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { FilterInput, QuerySelect } from "@/components/list-filter/filter-fields";
import { FILTER_FORM } from "@/features/users/components/list-filters";
import { useEffect, useMemo, useRef } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { apiQuery, fields, readFilters, listParams } from "./query";
import { Gate, Notice, auditOptions } from "./shared";
import { useReturnPath } from "./return-link";
import { getErrorStatus } from "@/lib/api/query-client";
import { EventTime } from "./event-time";
import { vietnamDate } from "@/features/support/filters";

export function Search({ search }: { search: string }) {
  return <Gate>{(scope) => <Results scope={scope} search={search} />}</Gate>;
}
type EventRow=Awaited<ReturnType<typeof listAuditEvents>>["items"][number];
function EventLink({row,query,scope}:{row:EventRow;query:string;scope:string}) {
  const ref=useRef<HTMLAnchorElement>(null);
  const id="event-"+row.id;
  useEffect(()=>{
    const selected=history.state?.journalRow;
    const target=selected?.scope===scope?selected.id:location.hash.slice(1);
    if(target===id && document.activeElement===document.body)ref.current?.focus();
  },[id,scope]);
  return <a ref={ref} id={id} className="underline wrap-anywhere"
    href={"/audit/events/"+encodeURIComponent(row.id)+"?"+query}
    onClick={()=>history.replaceState({...history.state,journalRow:{scope,id}},"")}>{row.action}</a>;
}
function EventRows({items,query,scope}:{items:EventRow[];query:string;scope:string}) {
  const t=useTranslations("journal");
  const columns=useMemo<TableProps<EventRow>["columns"]>(()=>[
    {id:"occurredAt",header:t("occurredAt"),cell:({row})=><EventTime value={row.original.occurredAt}/>},
    {id:"actorType",header:t("actorType"),accessorFn:row=>t(row.actorType)},
    {id:"action",header:t("action"),cell:({row})=><EventLink row={row.original} query={query} scope={scope}/>},
    {id:"targetId",header:t("targetId"),accessorFn:row=>row.targetId??"—"},
    {id:"outcome",header:t("outcome"),accessorFn:row=>t(row.outcome)},
  ],[query,scope,t]);
  return <Table aria-label={t("title")} columns={columns} data={items} getRowId={row=>row.id}
    empty={<p role="status">{t("empty")}</p>} className="[&_td]:wrap-anywhere"
    cards={{render:row=><ListCard title={<EventLink row={row} query={query} scope={scope}/>}
      status={t(row.outcome)} meta={[{label:t("actorType"),value:t(row.actorType)},
        {label:t("targetId"),value:row.targetId??"—"},{label:t("occurredAt"),value:<EventTime value={row.occurredAt}/>}]} />}}/>;
}
function Results({ scope, search }: { scope: string; search: string }) {
  const t = useTranslations("journal"),
    params = new URLSearchParams(search),
    q = readFilters(params);
  const source = useReturnPath(params.get("returnTo"), scope);
  const result = useQuery({
    queryKey: ["journal", scope, "list", q],
    enabled: !!q,
    queryFn: () => listAuditEvents(createBrowserApiClient(), apiQuery(q!)),
    ...auditOptions,
  });
  const pageHref = (page: number) => {
    const next = listParams({ ...q, page });
    if (source) next.set("returnTo", source);
    return "/audit?" + next;
  };
  const outcome=q?.outcome??null;
  const otherFields=fields.filter(k=>k!=="targetId"&&k!=="action");
  const reset=source?"/audit?"+new URLSearchParams({returnTo:source}):"/audit";
  if (
    result.isError &&
    [401, 403, 404].includes(getErrorStatus(result.error) ?? 0)
  )
    return <Notice error={result.error} retry={() => void result.refetch()} />;
  return (
    <div className="flex min-w-0 flex-col gap-5">
      {source?<DetailHeader title={t("title")} back={{href:source,label:t("back")}}/>:<PageHeader title={t("title")}/>}
      <Card padding="md" className="@container space-y-3">
      <StatusFilterTabs legend={t("outcome")} value={outcome} options={[{value:null,label:t("all")},{value:"SUCCESS",label:t("SUCCESS")},{value:"FAILURE",label:t("FAILURE")}]}
        onChange={value=>{const next=new URLSearchParams(params);next.delete("page");next.delete("returnTo");if(source)next.set("returnTo",source);if(value)next.set("outcome",value);else next.delete("outcome");location.assign("/audit?"+next);}}/>
      <form key={search} action="/audit" className="space-y-3">
        {source && <input type="hidden" name="returnTo" value={source} />}
        {outcome&&<input type="hidden" name="outcome" value={outcome}/>}
        <div className={FILTER_FORM}>
          <FilterInput search name="targetId" label={t("targetId")} defaultValue={params.get("targetId")??""}/>
          <FilterInput name="action" label={t("action")} defaultValue={params.get("action")??""}/>
          <QuerySelect name="actorType" label={t("actorType")} initial={q?.actorType??""}
            options={[{value:"",label:t("all")},...(["USER","PLATFORM","SYSTEM"] as const).map(value=>({value,label:t(value)}))]}/>
          <div className="col-span-full flex flex-wrap items-center gap-2"><Button type="submit">{t("find")}</Button>
          <Button asChild variant="secondary"><a href={reset}>{t("clearFilters")}</a></Button></div>
        </div>
        <details open={otherFields.some(k=>Boolean(params.get(k)))} className="border-t border-border pt-3">
          <summary className="cursor-pointer text-label font-medium">{t("moreFilters")}</summary>
          <div className={FILTER_FORM+" mt-3"}>{otherFields.map(k=>{
            const day=k==="from"||k==="to";
            return <FilterInput key={k} name={k} label={t(k)} type={day?"date":"text"}
              defaultValue={day?vietnamDate(params.get(k)??""):params.get(k)??""}/>;
          })}</div>
        </details>
      </form></Card>
      {!q ? (
        <p role="alert">{t("bad")}</p>
      ) : result.isError ? (
        <Notice error={result.error} retry={() => void result.refetch()} />
      ) : !result.data ? (
        <p role="status">{t("loading")}</p>
      ) : (
        <>
          <p>
            {t("total")}: {result.data.totalItems}
          </p>
          {result.data.items.length===0 ? <p role="status">{t("empty")}</p>
            : <EventRows items={result.data.items} query={listParams(q).toString()} scope={scope}/>}
          <nav aria-label={t("title")} className="flex gap-4">
            {result.data.page > 0 && (
              <a href={pageHref(result.data.page - 1)}>{t("prev")}</a>
            )}
            {(result.data.page + 1) * result.data.size <
              result.data.totalItems && (
              <a href={pageHref(result.data.page + 1)}>{t("next")}</a>
            )}
          </nav>
        </>
      )}
    </div>
  );
}
