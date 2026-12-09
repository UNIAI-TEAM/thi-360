"use client";
import {useQuery} from "@tanstack/react-query";
import Link from "next/link";
import {searchSupportQueue} from "@thi360/api-client";
import {Notice,scopeOptions,useDesk} from "./shared";
export function ProfileSupportEntry({accountId}:{accountId:string}){
 const desk=useDesk(),{user,client,t}=desk;
 const q=useQuery({...scopeOptions,queryKey:["desk-profile",user?.realm,user?.id,accountId],
 enabled:!!user&&user.permissions.includes("USER.LEARNING_VIEW"),
 queryFn:()=>searchSupportQueue(client(),{accountId,filterVersion:1,size:1})});
 if(!user||!user.permissions.includes("USER.LEARNING_VIEW"))return null;
 if(!q.data||q.isError)return <Notice desk={desk} error={q.error} reload={()=>void q.refetch()}/>;
 if(!q.data.items?.length)return <p>{t("empty")}</p>;
 return <Link href={"/support?"+new URLSearchParams({accountId})} className="underline">{t("queue")} ({q.data.total})</Link>;
}
