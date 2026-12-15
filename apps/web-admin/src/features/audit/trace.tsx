"use client";
import { useTranslations } from "next-intl";
import {
  openAuditEventChain,
  type AuditChain,
  type AuditChainQuery,
  type AuditTerminal,
} from "@thi360/api-client";
import { Button, Card, Chip, DetailHeader, Skeleton, StatusChip } from "@thi360/ui";
import { ChevronRight, ExternalLink } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useRef, useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { useGatedQuery } from "@/lib/api/gated-query";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { usePermissions } from "@/features/session/session-provider";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import {
  resolveAuditTargetTypeLabel,
  resolveReadableTargetLabel,
  resolveTraceRelationDescription,
  resolveTraceRelationTitle,
  useAuditActionLabels,
  useAuditTargetLabels,
  useAuditTraceRelationDescriptions,
  useAuditTraceRelationTitles,
} from "@/lib/audit-labels";
import { auditFeedOptions, Back, Gate, Notice, recordAuditNavigation } from "./shared";
import { listParams, readFilters } from "./query";
import { EventTime } from "./event-time";

function TerminalCard({ state }: { state: AuditTerminal["state"] }) {
  const t = useTranslations("journal");
  return (
    <Card padding="md" className="flex flex-col gap-2">
      <div>
        <StatusChip tone="neutral">{t(state)}</StatusChip>
      </div>
      <p className="text-body text-text-secondary">{t(`stateDescriptions.${state}`)}</p>
    </Card>
  );
}

function isUnavailableBranch(node: AuditChain): boolean {
  return !("branches" in node) && node.state !== "PRESENT";
}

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
  const t = useTranslations("journal");
  const { can } = usePermissions();
  const actionLabels = useAuditActionLabels();
  const targetLabels = useAuditTargetLabels();
  const relationTitles = useAuditTraceRelationTitles();
  const relationDescriptions = useAuditTraceRelationDescriptions();

  if ("branches" in node) {
    if (!node.branches.length) {
      return (
        <Card padding="md">
          <p className="text-body text-text-muted">{t("empty")}</p>
        </Card>
      );
    }
    const ordered = [
      ...node.branches.filter((b) => !isUnavailableBranch(b)),
      ...node.branches.filter((b) => isUnavailableBranch(b)),
    ];
    return (
      <ol role="list" className="space-y-3">
        {ordered.map((b, i) => (
          <li key={i}>
            <Branch node={b} query={query} step={step} onOpen={onOpen} />
          </li>
        ))}
      </ol>
    );
  }

  if (node.state !== "PRESENT") {
    return <TerminalCard state={node.state} />;
  }

  const kind = node.targets[0]?.kind;
  return (
    <div className="space-y-3">
      <ol role="list" className="space-y-3">
        {node.edges.map((edge, i) => {
          const dest = edge.to;
          if (!dest?.id || !dest.kind || !edge.evidenceId) return null;
          if (
            (dest.kind === "ATTEMPT" && !can("ATTEMPT.VIEW")) ||
            (dest.kind === "ORDER" && !can("ORDER.VIEW"))
          ) {
            return (
              <li key={i}>
                <TerminalCard state="RESTRICTED" />
              </li>
            );
          }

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

          const linkId =
            "journal-link:" +
            [edge.from?.id, edge.relation, edge.evidenceId, dest.kind, dest.id, dest.version].join(":");

          const stepTitle = resolveTraceRelationTitle(
            edge.relation,
            dest.kind,
            relationTitles,
            actionLabels,
            targetLabels,
          );
          const relationSentence = resolveTraceRelationDescription(
            edge.relation,
            dest.kind,
            relationDescriptions,
          );
          const targetTypeLabel = resolveAuditTargetTypeLabel(dest.kind, targetLabels);
          const businessLabel = resolveReadableTargetLabel(
            dest.kind,
            edge.targetLabel ?? edge.destinationOrderCode,
          );

          return (
            <li key={i}>
              <Card padding="md" className="flex flex-col gap-3">
                <div className="flex flex-wrap items-start justify-between gap-2">
                  <div className="min-w-0 flex-1 space-y-1">
                    <h2 className="text-title font-semibold wrap-anywhere text-text">
                      {stepTitle}
                    </h2>
                    {relationSentence && (
                      <p className="text-body text-text-secondary">{relationSentence}</p>
                    )}
                  </div>
                  <StatusChip tone="info">{t("PRESENT")}</StatusChip>
                </div>

                <div className="flex flex-wrap items-center gap-2 text-body">
                  {targetTypeLabel && <Chip variant="tag">{targetTypeLabel}</Chip>}
                  {businessLabel && (
                    <span className="font-medium wrap-anywhere text-text">{businessLabel}</span>
                  )}
                  {dest.version !== undefined && (
                    <Chip variant="tag">{`${t("version")} ${dest.version}`}</Chip>
                  )}
                </div>

                {edge.evidenceOccurredAt && (
                  <p className="text-caption text-text-muted">
                    {t("linkTime")}: <EventTime value={edge.evidenceOccurredAt} />
                  </p>
                )}

                {(url || (dest.kind !== "AUDIT_EVENT" && (query.via?.length ?? 0) < 8)) && (
                  <div className="flex flex-wrap items-center gap-2">
                    {url && (
                      <Button asChild variant="secondary" size="sm">
                        <Link
                          href={url}
                          id={linkId}
                          onClick={(e) => {
                            if (
                              e.button === 0 &&
                              !e.ctrlKey &&
                              !e.metaKey &&
                              !e.shiftKey &&
                              !e.altKey
                            ) {
                              onOpen?.(e.currentTarget.id);
                              recordAuditNavigation(url);
                            }
                          }}
                        >
                          {t("open")}
                          <ExternalLink aria-hidden="true" />
                        </Link>
                      </Button>
                    )}
                    {dest.kind !== "AUDIT_EVENT" && (query.via?.length ?? 0) < 8 && (
                      <Button
                        type="button"
                        variant="secondary"
                        size="sm"
                        onClick={() =>
                          step({
                            direction: query.direction,
                            via: [...(query.via ?? []), path],
                          })
                        }
                      >
                        {t("more")}
                        <ChevronRight aria-hidden="true" />
                      </Button>
                    )}
                  </div>
                )}

                <details className="rounded-md border border-border bg-subtle/50 px-3 py-2 text-caption">
                  <summary className="cursor-pointer font-medium text-text-secondary select-none">
                    {t("technicalDetails")}
                  </summary>
                  <dl className="mt-2 grid grid-cols-1 gap-2 sm:grid-cols-2">
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-text-muted">{t("targetId")}</dt>
                      <dd className="wrap-anywhere text-text-secondary tabular-nums">{dest.id}</dd>
                    </div>
                    <div className="flex flex-col gap-0.5">
                      <dt className="text-text-muted">{t("evidenceId")}</dt>
                      <dd className="wrap-anywhere text-text-secondary tabular-nums">
                        {edge.evidenceId}
                      </dd>
                    </div>
                    {dest.version !== undefined && (
                      <div className="flex flex-col gap-0.5">
                        <dt className="text-text-muted">{t("version")}</dt>
                        <dd className="text-text-secondary tabular-nums">v{dest.version}</dd>
                      </div>
                    )}
                  </dl>
                </details>
              </Card>
            </li>
          );
        })}
      </ol>
      {node.unavailable?.map((v, i) => (
        <TerminalCard key={i} state={v.state} />
      ))}
      {node.nextAfter && kind && (
        <div>
          <Button
            type="button"
            variant="secondary"
            onClick={() =>
              step({ ...query, requestedKind: kind, after: node.nextAfter })
            }
          >
            {t("next")}
          </Button>
        </div>
      )}
    </div>
  );
}

export function Trace({ search }: { search: string }) {
  return <Gate>{(scope) => <Graph scope={scope} search={search} />}</Gate>;
}

function Graph({ scope, search }: { scope: string; search: string }) {
  const t = useTranslations("journal"),
    p = new URLSearchParams(search),
    id = p.get("eventId") ?? "";
  useSetBreadcrumbLeaf(t("trace"));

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
  const direction = q.direction === "REVERSE" ? "REVERSE" : "FORWARD";
  const chainResource = useMemo(() => JSON.stringify([id, q]), [id, q]);
  const chainSource = useMemo(
    () => REALTIME_SOURCES.auditChain.source(chainResource),
    [chainResource],
  );
  const req = useGatedQuery({
    source: chainSource,
    spec: REALTIME_SOURCES.auditChain,
    queryKey: ["journal", scope, "chain", id, q],
    enabled: !!id,
    queryFn: () => openAuditEventChain(createBrowserApiClient(), id, q),
    ...auditFeedOptions,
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
      const state = { ...history.state };
      delete state.journalLink;
      history.replaceState(state, "");
    }
    if (firstResult.current) {
      firstResult.current = false;
      restore();
    }
    const onShow = (event: PageTransitionEvent) => {
      if (event.persisted) restore();
    };
    window.addEventListener("pageshow", onShow);
    return () => window.removeEventListener("pageshow", onShow);
  }, [scope, id, req.data]);

  if (!id) return <p role="alert">{t("bad")}</p>;
  if (req.denied || (req.isError && !req.data))
    return <Notice error={req.denied ?? req.error} retry={() => void req.refetch()} />;
  const back =
    "/audit/events/" +
    encodeURIComponent(id) +
    "?" +
    listParams(readFilters(p) ?? {});

  return (
    <div className="@container flex min-w-0 flex-col gap-5">
      {req.isError && <Notice error={req.error} retry={() => void req.refetch()} />}
      <DetailHeader
        title={t("trace")}
        back={{ href: back, label: t("backToDetail") }}
        linkComponent={Back}
      />
      <div className="flex flex-col gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <StatusFilterTabs
            legend={t("direction")}
            value={direction}
            options={
              [
                { value: "FORWARD", label: t("FORWARD") },
                { value: "REVERSE", label: t("REVERSE") },
              ] as const
            }
            onChange={(nextDirection) => setStack([{ direction: nextDirection }])}
          />
          {stack.length > 1 && (
            <Button
              type="button"
              variant="secondary"
              onClick={() => setStack(stack.slice(0, -1))}
            >
              {t("back")}
            </Button>
          )}
          {stack.length > 2 && (
            <Button
              type="button"
              variant="secondary"
              onClick={() => setStack([{ direction }])}
            >
              {t("chainStart")}
            </Button>
          )}
        </div>
        <p className="text-body text-text-secondary">{t(`directionHelp.${direction}`)}</p>
      </div>
      {req.data ? (
        <Branch
          node={req.data}
          query={q}
          step={(next) => setStack([...stack, next])}
          onOpen={(link) =>
            history.replaceState({ ...history.state, journalLink: { scope, event: id, link } }, "")
          }
        />
      ) : (
        <div role="status" aria-busy="true" className="space-y-3">
          <span className="sr-only">{t("loading")}</span>
          <Card padding="md" className="space-y-3">
            <Skeleton className="h-5 w-48" />
            <Skeleton className="h-4 w-72" />
            <Skeleton className="h-8 w-32" />
          </Card>
        </div>
      )}
    </div>
  );
}
