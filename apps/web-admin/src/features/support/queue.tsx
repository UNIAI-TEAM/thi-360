"use client";
import {useQuery} from "@tanstack/react-query";
import {searchSupportQueue} from "@thi360/api-client";
import {Button, Card, ListCard, PageHeader, StatusChip, Table, type TableProps} from "@thi360/ui";
import {StatusFilterTabs} from "@/components/list-filter/status-filter-tabs";
import {FilterInput,QuerySelect} from "@/components/list-filter/filter-fields";
import {FILTER_FORM,FILTER_TOGGLES} from "@/features/users/components/list-filters";
import {useRouter,useSearchParams} from "next/navigation";
import Link from "next/link";
import {useEffect,useMemo,useRef} from "react";
import {EventTime} from "@/features/audit/event-time";
import {categories,cleanFilter,listHref,queueQuery,states} from "./filters";
import {denied,scopeOptions,useDesk,Notice,type Desk} from "./shared";

type Item=NonNullable<Awaited<ReturnType<typeof searchSupportQueue>>["items"]>[number];
type Row=Item & {ticketId:string};

function TicketLink({id,filters}:{id:string;filters:string}){
 const ref=useRef<HTMLAnchorElement>(null);
 useEffect(()=>{
   if(location.hash==="#ticket-"+id && document.activeElement===document.body)ref.current?.focus();
 },[id]);
 return <a ref={ref} className="wrap-anywhere underline" id={"ticket-"+id}
   href={"/support/"+encodeURIComponent(id)+(filters?"?"+filters:"")}>{id}</a>;
}

function who(row:Row,t:Desk["t"]){
 return row.assignee ? t(row.assignee.realm)+" · "+row.assignee.id : t("unassigned");
}
function status(row:Row,t:Desk["t"]){
 return row.state ? <StatusChip tone={row.state==="RESOLVED"?"success":row.state==="IN_PROGRESS"?"info":"neutral"}>{t(row.state)}</StatusChip> : t("unknown");
}
function received(row:Row,t:Desk["t"]){
 return row.receivedAt ? <EventTime value={row.receivedAt}/> : t("unknown");
}
function QueueRows({items,filters,t}:{items:Item[];filters:string;t:Desk["t"]}){
 const data=useMemo(()=>items.filter((row):row is Row=>!!row.ticketId),[items]);
 const columns=useMemo<TableProps<Row>["columns"]>(()=>[
   {id:"ticket",header:t("code"),cell:({row})=><TicketLink id={row.original.ticketId} filters={filters}/>},
   {id:"category",header:t("category"),accessorFn:(row:Row)=>row.category?t(row.category):t("unknown")},
   {id:"account",header:t("account"),accessorFn:(row:Row)=>row.accountId??t("unknown")},
   {id:"assignee",header:t("assignee"),accessorFn:row=>who(row,t)},
   {id:"state",header:t("state"),cell:({row})=>status(row.original,t)},
   {id:"received",header:t("received"),cell:({row})=>received(row.original,t)},
 ],[filters,t]);
 return <Table columns={columns} data={data} getRowId={row=>row.ticketId} aria-label={t("queue")} className="[&_td]:wrap-anywhere"
   empty={<p>{t("empty")}</p>} cards={{render:row=><ListCard
     title={<TicketLink id={row.ticketId} filters={filters}/>} caption={row.category && t(row.category)}
     status={status(row,t)} meta={[{label:t("account"),value:row.accountId??t("unknown")},
       {label:t("assignee"),value:who(row,t)},{label:t("received"),value:received(row,t)}]}/>}}/>;
}

export function Queue(){
 const desk=useDesk(), {t,client,user}=desk;
 const router=useRouter();
 const params=cleanFilter(new URLSearchParams(useSearchParams().toString())), filters=params.toString();
 const query=useQuery({...scopeOptions,queryKey:["desk-queue",user?.realm,user?.id,filters],enabled:!!user,queryFn:()=>searchSupportQueue(client(),queueQuery(params))});
 const items=query.data?.items;
 if(!user) return <Notice desk={desk}/>;
 const next=new URLSearchParams(filters);if(query.data?.nextCursor) next.set("cursor",query.data.nextCursor);
 const state=states.find(v=>v===params.get("state"))??null;
 return <section className="flex w-full min-w-0 flex-col gap-5 break-words"><PageHeader title={t("queue")}/>
 <Card padding="md" className="@container space-y-3">
 <StatusFilterTabs legend={t("state")} value={state} options={[{value:null,label:t("all")},...states.map(v=>({value:v,label:t(v)}))]}
   onChange={v=>{const p=new URLSearchParams(filters);p.delete("cursor");if(v)p.set("state",v);else p.delete("state");router.replace(listHref(p.toString()),{scroll:false});}}/>
 <form key={filters} action="/support" className="space-y-3">
 {state&&<input type="hidden" name="state" value={state}/>}
 <div className={FILTER_FORM}>
 <FilterInput label={t("code")} name="code" search defaultValue={params.get("code")??""}/>
 <QuerySelect name="category" initial={params.get("category")??""} label={t("category")} options={[{value:"",label:t("all")},...categories.map(v=>({value:v,label:t(v)}))]}/>
 <div className="col-span-full flex flex-wrap items-center gap-2"><Button type="submit">{t("apply")}</Button>
 <Button asChild variant="secondary"><Link href="/support">{t("clearFilters")}</Link></Button></div></div>
 <details open={["accountId","assigneeId","from","until","unassigned","oldestFirst"].some(k=>Boolean(params.get(k)))} className="border-t border-border pt-3">
 <summary className="cursor-pointer text-label font-medium">{t("moreFilters")}</summary>
 <div className={FILTER_FORM+" mt-3"}>
 {(["accountId","assigneeId","from","until"] as const).map(key=><FilterInput key={key} name={key} label={t(key==="accountId"?"account":key==="assigneeId"?"assignee":key)} defaultValue={params.get(key)??""} type={key==="from"||key==="until"?"date":"text"}/>)}
 <QuerySelect name="assigneeRealm" initial={params.get("assigneeRealm")??"APP"} label={t("realm")} options={(["APP","MASTER"] as const).map(v=>({value:v,label:t(v)}))}/>
 <div className={FILTER_TOGGLES}>{(["unassigned","oldestFirst"] as const).map(key=><label className="inline-flex items-center gap-2 text-label" key={key}><input name={key} type="checkbox" value="1" defaultChecked={params.get(key)==="1"}/>{t(key==="oldestFirst"?"oldest":key)}</label>)}</div>
 </div></details></form></Card>
 {!items||(query.isError&&denied(query.error))?<Notice desk={desk} error={query.error} reload={()=>void query.refetch()}/>:<>
 {query.isError&&<Notice desk={desk} error={query.error} reload={()=>void query.refetch()}/>}
 <p role="status">{t("total")}: {query.data?.total} · {t(params.get("oldestFirst")==="1"?"oldest":"latest")}</p>
 <QueueRows items={items} filters={filters} t={t}/>
 {query.data?.nextCursor&&<a href={listHref(next.toString())}>{t("next")}</a>}</>}
 </section>;
}
