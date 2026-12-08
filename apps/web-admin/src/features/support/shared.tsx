"use client";
import {useTranslations} from "next-intl";
import {DeskHttpError} from "@thi360/api-client";
import {Button} from "@thi360/ui";
import {useRef} from "react";
import {useSession} from "@/features/session/session-provider";
import {createBrowserApiClient} from "@/lib/api/client";

export function useDesk(){const session=useSession(), store=useRef<ReturnType<typeof createBrowserApiClient>|null>(null);
  const client=()=>store.current??=createBrowserApiClient();
  const user=session.status==="ready"&&session.session.permissions.includes("SUPPORT.VIEW")?session.session:null;
  const t=useTranslations("desk");
  return {client,user,loading:session.status==="loading",t};
}
export type Desk=ReturnType<typeof useDesk>;
export const scopeOptions={retry:false,refetchInterval:4000,refetchOnWindowFocus:"always" as const,gcTime:0};
export function denied(error:unknown){return error instanceof DeskHttpError && [401,403,404].includes(error.status);}
export function Notice({desk,error,reload}:{desk:Desk;error?:unknown;reload?:()=>void}){
  const {t,user,loading}=desk;
  return <div role={error?"alert":"status"}>{loading?t("loading"):!user||denied(error)?t("denied"):error?t("error"):t("loading")} {error&&reload?<Button onClick={reload}>{t("retry")}</Button>:null}</div>;
}
