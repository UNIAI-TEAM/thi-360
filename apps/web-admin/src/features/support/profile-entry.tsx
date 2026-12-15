"use client";
import Link from "next/link";
import { searchSupportQueue } from "@thi360/api-client";
import { useGatedQuery } from "@/lib/api/gated-query";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { Notice, scopeOptions, useDesk } from "./shared";

export function ProfileSupportEntry({ accountId }: { accountId: string }) {
  const desk = useDesk();
  const { user, client, t } = desk;
  const enabled = Boolean(user && user.permissions.includes("USER.LEARNING_VIEW"));
  const q = useGatedQuery({
    ...scopeOptions,
    source: REALTIME_SOURCES.deskProfile.source(accountId),
    spec: REALTIME_SOURCES.deskProfile,
    queryKey: ["desk-profile", user?.realm, user?.id, accountId],
    enabled,
    queryFn: () => searchSupportQueue(client(), { accountId, filterVersion: 1, size: 1 }),
  });
  if (!enabled) return null;
  if (q.denied || !q.data || q.isError) {
    return <Notice desk={desk} error={q.denied ?? q.error} reload={() => void q.refetch()} />;
  }
  if (!q.data.items?.length) return <p>{t("empty")}</p>;
  return (
    <Link href={"/support?" + new URLSearchParams({ accountId })} className="underline">
      {t("queue")} ({q.data.total})
    </Link>
  );
}
