"use client";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { getSupportDeskTicket } from "@thi360/api-client";
import { useGatedQuery } from "@/lib/api/gated-query";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { scopeOptions, useDesk } from "./shared";
import { cleanFilter } from "./filters";

export function TicketReturn({ kind, sourceKey }: { kind: "ORDER" | "ATTEMPT"; sourceKey: string }) {
  const search = useSearchParams();
  const id = search.get("supportTicket");
  if (!id || !/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id)) return null;
  return (
    <Verified
      id={id}
      kind={kind}
      sourceKey={sourceKey}
      filters={cleanFilter(new URLSearchParams(search.get("queue") ?? "")).toString()}
    />
  );
}

function Verified({
  id,
  kind,
  sourceKey,
  filters,
}: {
  id: string;
  kind: "ORDER" | "ATTEMPT";
  sourceKey: string;
  filters: string;
}) {
  const desk = useDesk();
  const { client, user, t } = desk;
  const q = useGatedQuery({
    ...scopeOptions,
    source: REALTIME_SOURCES.deskTicketReturn.source(id),
    spec: REALTIME_SOURCES.deskTicketReturn,
    queryKey: ["desk-return", user?.realm, user?.id, kind, sourceKey, id],
    enabled: !!user,
    queryFn: () => getSupportDeskTicket(client(), id),
  });
  if (
    !user ||
    q.denied ||
    q.isError ||
    !user.permissions.includes(kind === "ORDER" ? "ORDER.VIEW" : "ATTEMPT.VIEW") ||
    q.data?.destination?.kind !== kind ||
    q.data.destination.key !== sourceKey
  ) {
    return null;
  }
  return (
    <Link className="underline" href={"/support/" + id + (filters ? "?" + filters : "")}>
      {t("ticket")}
    </Link>
  );
}
