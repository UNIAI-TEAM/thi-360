"use client";

import { getSupportIncident } from "@thi360/api-client";
import {
  Badge,
  Card,
  CardList,
  CardListItem,
  DetailHeader,
  EmptyState,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  SectionTitle,
  Skeleton,
  StatusChip,
} from "@thi360/ui";
import { useQuery } from "@tanstack/react-query";
import { Inbox } from "lucide-react";
import Link from "next/link";
import { EventTime } from "@/features/audit/event-time";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import {
  categoryLabel,
  CopyIdButton,
  DeskDetailError,
  formatQueueLabel,
  formatTicketCode,
  scopeOptions,
  ticketStateTone,
  useDesk,
} from "./shared";

function IncidentSkeleton({ labelText }: { labelText: string }) {
  return (
    <div role="status" aria-busy="true" aria-label={labelText} className="grid gap-5">
      <div className="space-y-2">
        <Skeleton className="h-4 w-36" />
        <Skeleton className="h-8 w-2/3 max-w-lg" />
        <Skeleton className="h-4 w-1/2 max-w-md" />
      </div>
      <Card padding="md" className="space-y-3">
        <Skeleton className="h-5 w-40" />
        <Skeleton className="h-14 w-full" />
        <Skeleton className="h-14 w-full" />
      </Card>
    </div>
  );
}

export function Incident({ id }: { id: string }) {
  const desk = useDesk();
  const { client, user, t } = desk;
  const q = useQuery({
    ...scopeOptions,
    queryKey: ["desk-incident", user?.id, user?.realm, id],
    enabled: !!user,
    queryFn: () => getSupportIncident(client(), id),
  });

  const incidentCode = q.data?.incident?.code ?? null;
  useSetBreadcrumbLeaf(incidentCode);

  if (desk.loading || (user && q.isPending && !q.data)) {
    return <IncidentSkeleton labelText={t("loading")} />;
  }

  if (!user || q.isError || !q.data) {
    return (
      <DeskDetailError
        desk={desk}
        error={q.error}
        backHref="/support/incidents"
        backLabel={t("backToIncidents")}
        reload={() => void q.refetch()}
      />
    );
  }

  const incident = q.data.incident;
  const tickets = q.data.tickets ?? [];
  const teamText =
    incident?.queueCode || incident?.defaultIntakeQueue
      ? formatQueueLabel(incident.queueCode, incident.defaultIntakeQueue, t)
      : null;
  const creatorText = incident?.creatorName?.trim() || incident?.creatorUsername?.trim() || null;

  return (
    <section className="grid min-w-0 gap-5">
      <DetailHeader
        back={{ href: "/support/incidents", label: t("backToIncidents") }}
        linkComponent={Link}
        title={incident?.title ?? t("incident")}
        chips={incident?.code ? <Badge className="font-mono">{incident.code}</Badge> : undefined}
        description={
          <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-body text-text-secondary">
            {incident?.code && (
              <span className="inline-flex items-center gap-1">
                <span className="font-mono text-text">{incident.code}</span>
                <CopyIdButton
                  value={incident.code}
                  label={t("copyId", { target: t("incidentId") })}
                  copiedLabel={t("copied")}
                />
              </span>
            )}
            {teamText && (
              <>
                {incident?.code && <span aria-hidden>·</span>}
                <span>
                  {t("teamLabel")}: <span className="text-text">{teamText}</span>
                </span>
              </>
            )}
            {creatorText && (
              <>
                {(incident?.code || teamText) && <span aria-hidden>·</span>}
                <span>
                  {t("creatorColumn")}: <span className="text-text">{creatorText}</span>
                </span>
              </>
            )}
            {incident?.createdAt && (
              <>
                {(incident?.code || teamText || creatorText) && <span aria-hidden>·</span>}
                <span>
                  {t("createdAtColumn")}: <EventTime value={incident.createdAt} />
                </span>
              </>
            )}
          </div>
        }
      />

      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-4 py-3">
          <SectionTitle title={t("linkedTickets")} count={String(tickets.length)} />
        </div>
        {tickets.length > 0 ? (
          <CardList aria-label={t("linkedTickets")}>
            {tickets.map((row) => {
              const code = formatTicketCode(row.code, row.ticketId ?? "");
              const title =
                row.summary?.trim() ||
                t("fallbackTitle", {
                  category: categoryLabel(row.category, desk),
                  code,
                });
              return (
                <CardListItem key={row.ticketId}>
                  <ListCard
                    title={
                      <ListCardTitleLink
                        href={"/support/" + encodeURIComponent(row.ticketId ?? "")}
                        linkComponent={Link}
                      >
                        {title}
                      </ListCardTitleLink>
                    }
                    caption={
                      <span className="font-mono">{code}</span>
                    }
                    status={
                      row.state ? (
                        <StatusChip tone={ticketStateTone(row.state)}>{t(row.state)}</StatusChip>
                      ) : undefined
                    }
                    tags={
                      row.category ? (
                        <ListCardTag>{categoryLabel(row.category, desk)}</ListCardTag>
                      ) : undefined
                    }
                  />
                </CardListItem>
              );
            })}
          </CardList>
        ) : (
          <EmptyState headingLevel={2} icon={<Inbox />} title={t("empty")} />
        )}
      </Card>
    </section>
  );
}
