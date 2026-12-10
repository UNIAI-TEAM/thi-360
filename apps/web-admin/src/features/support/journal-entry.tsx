"use client";
import {useTranslations} from "next-intl";
import {Button} from "@thi360/ui";
import {History} from "lucide-react";
import Link from "next/link";
import {rememberReturnSourceOnClick} from "@/features/audit/return-link";
import {usePermissions} from "@/features/session/session-provider";
import {useSearchParams} from "next/navigation";
import {ticketContext} from "./filters";

type Source = {kind:"order";code:string}|{kind:"attempt";id:string|undefined};

export function SourceJournalEntry({source}:{source:Source}){
 const {can}=usePermissions();
 const t=useTranslations("nav.items.journal");
 const params=useSearchParams();
 const context=can("SUPPORT.VIEW") ? ticketContext(params) : "";
 if(!can("AUDIT.VIEW"))return null;
 const query=new URLSearchParams();
 let returnTo:string;
 if(source.kind==="order"){
  if(!can("ORDER.VIEW")||!source.code)return null;
  returnTo="/orders/"+encodeURIComponent(source.code)+context;
  query.set("orderCode",source.code);
  query.set("returnTo",returnTo);
 }else{
  if(!can("ATTEMPT.VIEW")||!source.id)return null;
  returnTo="/attempts/"+encodeURIComponent(source.id)+context;
  query.set("targetType","ATTEMPT");query.set("targetId",source.id);
  query.set("returnTo",returnTo);
 }
 return (
  <Button asChild variant="outline">
   <Link href={"/audit?"+query} onClick={e=>rememberReturnSourceOnClick(e,returnTo)}>
    <History aria-hidden="true" className="size-4"/>
    <span>{t("label")}</span>
   </Link>
  </Button>
 );
}
