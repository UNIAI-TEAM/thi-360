"use client";
import Link from "next/link";
import {useSearchParams} from "next/navigation";
import {useQuery} from "@tanstack/react-query";
import {getSupportDeskTicket} from "@thi360/api-client";
import {scopeOptions,useDesk} from "./shared";
import {cleanFilter} from "./filters";

export function TicketReturn({kind,sourceKey}:{kind:"ORDER"|"ATTEMPT";sourceKey:string}){
 const search=useSearchParams(), id=search.get("supportTicket");
 if(!id||!/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id))return null;
 return <Verified id={id} kind={kind} sourceKey={sourceKey} filters={cleanFilter(new URLSearchParams(search.get("queue")??"")).toString()}/>;
}
function Verified({id,kind,sourceKey,filters}:{id:string;kind:"ORDER"|"ATTEMPT";sourceKey:string;filters:string}){
 const desk=useDesk(),{client,user,t}=desk;
 const q=useQuery({...scopeOptions,queryKey:["desk-return",user?.realm,user?.id,kind,sourceKey,id],enabled:!!user,
 queryFn:()=>getSupportDeskTicket(client(),id)});
 if(!user||q.isError||!user.permissions.includes(kind==="ORDER"?"ORDER.VIEW":"ATTEMPT.VIEW")||
 q.data?.destination?.kind!==kind||q.data.destination.key!==sourceKey)return null;
 return <Link className="underline" href={"/support/"+id+(filters?"?"+filters:"")}>{t("ticket")}</Link>;
}
