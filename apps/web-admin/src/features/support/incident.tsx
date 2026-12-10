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
  formatTicketCode,
  Notice,
  scopeOptions,
  ticketStateTone,
  useDesk,
} from "./shared";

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

  if (!user || q.isError || !q.data) {
    return <Notice desk={desk} error={q.error} reload={() => void q.refetch()} />;
  }

  const incident = q.data.incident;
  const tickets = q.data.tickets ?? [];

  return (
    <section className="grid min-w-0 gap-5">
      <DetailHeader
        back={{ href: "/support", label: t("back") }}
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
                  label={t("copyId", { target: t("incident") })}
                  copiedLabel={t("copied")}
                />
              </span>
            )}
            {incident?.createdAt && (
              <>
                {incident.code && <span aria-hidden>·</span>}
                <span>
                  {t("received")}: <EventTime value={incident.createdAt} />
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
