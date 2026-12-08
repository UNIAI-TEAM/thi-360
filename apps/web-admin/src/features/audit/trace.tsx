"use client";
import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import {
  openAuditEventChain,
  type AuditChain,
  type AuditChainQuery,
} from "@thi360/api-client";
import { Button, DetailHeader, ListCard, StatusChip } from "@thi360/ui";
import { useEffect, useRef, useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { usePermissions } from "@/features/session/session-provider";
import { Gate, Back, Notice, auditOptions } from "./shared";
import { listParams, readFilters } from "./query";
import { EventTime } from "./event-time";

export function Branch({
  node,
  query,
  step,
  onOpen,
}: {
  node: AuditChain;
  query: AuditChainQuery;
  step: (q: AuditChainQuery) => void;
  onOpen?: (link: string) => void;
}) {
  const t = useTranslations("journal"),
    { can } = usePermissions();
  if ("branches" in node)
    return node.branches.length ? (
      <ol role="list">
        {node.branches.map((b, i) => (
          <li key={i}>
            <Branch node={b} query={query} step={step} onOpen={onOpen} />
          </li>
        ))}
      </ol>
    ) : (
      <p>{t("empty")}</p>
    );
  if (node.state !== "PRESENT") return <StatusChip tone="neutral">{t(node.state)}</StatusChip>;
  const kind = node.targets[0]?.kind;
  return (
    <>
      <ol role="list">
        {node.edges.map((edge, i) => {
          const dest = edge.to;
          if (!dest?.id || !dest.kind || !edge.evidenceId) return null;
          if ((dest.kind === "ATTEMPT" && !can("ATTEMPT.VIEW")) ||
              (dest.kind === "ORDER" && !can("ORDER.VIEW")))
            return <li key={i}><StatusChip tone="neutral">{t("RESTRICTED")}</StatusChip></li>;
          const path = [dest.kind, edge.evidenceId, dest.id, query.after]
            .filter(Boolean)
            .join(":");
          const url =
            dest.kind === "AUDIT_EVENT"
              ? "/audit/events/" + encodeURIComponent(dest.id)
              : dest.kind === "ORDER" && edge.destinationOrderCode
                ? "/orders/" + encodeURIComponent(edge.destinationOrderCode)
              : dest.kind === "ATTEMPT"
                ? "/attempts/" + encodeURIComponent(dest.id)
                : undefined;
          return (
            <li key={i} className="my-2 space-y-2 rounded-lg border p-3">
              <ListCard
                title={edge.relation ?? dest.kind}
                status={<StatusChip tone="info">{t("PRESENT")}</StatusChip>}
                meta={edge.evidenceOccurredAt ? [{label:t("linkTime"),value:<EventTime value={edge.evidenceOccurredAt}/>}]:undefined}
              >
                <p className="wrap-anywhere">
                  {dest.kind} · {dest.id}
                  {dest.version !== undefined && " · v" + dest.version}
                </p>
                <div className="flex flex-wrap items-center gap-2">
                  {url && (
                    <a className="underline" href={url}
                      id={"journal-link:"+[edge.from?.id,edge.relation,edge.evidenceId,dest.kind,dest.id,dest.version].join(":")}
                      onClick={e => {
                        if (e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.altKey) onOpen?.(e.currentTarget.id);
                      }}>
                      {t("open")}
                    </a>
                  )}
                  {dest.kind !== "AUDIT_EVENT" && (query.via?.length ?? 0) < 8 && (
                    <Button onClick={() => step({ direction: query.direction, via: [...(query.via ?? []), path] })}>
                      {t("more")}
                    </Button>
                  )}
                </div>
              </ListCard>
            </li>
          );
        })}
      </ol>
      {node.unavailable?.map((v, i) => (
        <StatusChip key={i} tone="neutral">{t(v.state)}</StatusChip>
      ))}
      {node.nextAfter && kind && (
        <Button
          onClick={() =>
            step({ ...query, requestedKind: kind, after: node.nextAfter })
          }
        >
          {t("next")}
        </Button>
      )}
    </>
  );
}
export function Trace({ search }: { search: string }) {
  return <Gate>{(scope) => <Graph scope={scope} search={search} />}</Gate>;
}
function Graph({ scope, search }: { scope: string; search: string }) {
  const t = useTranslations("journal"),
    p = new URLSearchParams(search),
    id = p.get("eventId") ?? "";
  const [stack, updateStack] = useState<AuditChainQuery[]>(() => {
    const saved = typeof window !== "undefined" && history.state?.journalTrace;
    return saved?.scope === scope &&
      saved?.id === id &&
      Array.isArray(saved.stack) &&
      saved.stack.length
      ? saved.stack
      : [
          {
            direction: p.get("direction") === "REVERSE" ? "REVERSE" : "FORWARD",
          },
        ];
  });
  const setStack = (next: AuditChainQuery[]) => {
    history.replaceState(
      { ...history.state, journalTrace: { scope, id, stack: next } },
      "",
    );
    updateStack(next);
  };
  const q = stack[stack.length - 1]!;
  const req = useQuery({
    queryKey: ["journal", scope, "chain", id, q],
    enabled: !!id,
    queryFn: () => openAuditEventChain(createBrowserApiClient(), id, q),
    ...auditOptions,
  });
  // Only restore after the same viewer's current chain has rendered the link again.
  const firstResult = useRef(true);
  useEffect(() => {
    if (!req.data) return;
    function restore() {
      const marker = history.state?.journalLink;
      if (!marker || marker.scope !== scope || marker.event !== id) return;
      const link = document.getElementById(marker.link);
      if (link instanceof HTMLAnchorElement && link.id.startsWith("journal-link:")) link.focus();
      const state = {...history.state};
      delete state.journalLink;
      history.replaceState(state,"");
    }
    if (firstResult.current) {
      firstResult.current = false;
      restore();
    }
    const onShow = (event:PageTransitionEvent) => { if (event.persisted) restore(); };
    window.addEventListener("pageshow",onShow);
    return () => window.removeEventListener("pageshow",onShow);
  },[scope,id,req.data]);
  if (!id) return <p role="alert">{t("bad")}</p>;
  if (req.isError)
    return <Notice error={req.error} retry={() => void req.refetch()} />;
  const back =
    "/audit/events/" +
    encodeURIComponent(id) +
    "?" +
    listParams(readFilters(p) ?? {});
  return (
    <>
      <DetailHeader title={t("trace")} back={{href:back,label:t("back")}} linkComponent={Back}/>
      <div className="flex flex-wrap items-center gap-2">
        <StatusFilterTabs
          legend={t("direction")}
          value={q.direction ?? "FORWARD"}
          options={[
            { value: "FORWARD", label: t("FORWARD") },
            { value: "REVERSE", label: t("REVERSE") },
          ] as const}
          onChange={(direction) => setStack([{ direction }])}
        />
        {stack.length > 1 && (
          <Button onClick={() => setStack(stack.slice(0, -1))}>{t("back")}</Button>
        )}
        {stack.length > 2 && (
          <Button variant="outline" onClick={() => setStack([{ direction: q.direction }])}>{t("chainStart")}</Button>
        )}
      </div>
      {req.data ? (
        <Branch
          node={req.data}
          query={q}
          step={(next) => setStack([...stack, next])}
          onOpen={link => history.replaceState({...history.state,journalLink:{scope,event:id,link}},"")}
        />
      ) : (
        <p role="status">{t("loading")}</p>
      )}
    </>
  );
}
