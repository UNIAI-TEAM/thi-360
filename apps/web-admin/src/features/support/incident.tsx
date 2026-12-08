"use client";
import {getSupportIncident} from "@thi360/api-client";
import {CardList,CardListItem,DetailHeader,ListCard,ListCardTitleLink} from "@thi360/ui";
import {useQuery} from "@tanstack/react-query";
import Link from "next/link";
import {Notice,scopeOptions,useDesk} from "./shared";
export function Incident({id}:{id:string}){
 const desk=useDesk(),{client,user,t}=desk;
 const q=useQuery({...scopeOptions,queryKey:["desk-incident",user?.id,user?.realm,id],enabled:!!user,queryFn:()=>getSupportIncident(client(),id)});
 if(!user||q.isError||!q.data)return <Notice desk={desk} error={q.error} reload={()=>void q.refetch()}/>;
 return <section className="grid min-w-0 gap-4">
   <DetailHeader back={{href:"/support",label:t("back")}} linkComponent={Link} title={q.data.incident?.title??t("incident")}/>
   <h2 className="text-title font-semibold">{t("ticket")}</h2>
   {q.data.ticketIds?.length?<CardList aria-label={t("ticket")}>{q.data.ticketIds.map(v=><CardListItem key={v}>
     <ListCard title={<ListCardTitleLink href={"/support/"+encodeURIComponent(v)}>{v}</ListCardTitleLink>}/>
   </CardListItem>)}</CardList>:<p>{t("empty")}</p>}
 </section>;
}
