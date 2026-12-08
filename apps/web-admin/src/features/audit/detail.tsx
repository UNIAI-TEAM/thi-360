"use client";
import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { getAuditTraceEventDetail } from "@thi360/api-client";
import { Button, DetailHeader, StatusChip } from "@thi360/ui";
import { useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { Gate, Back, Notice, auditOptions } from "./shared";
import { readFilters, listParams } from "./query";
import { EventFields } from "./event-fields";
import { EventTime } from "./event-time";

export function Detail({ id, search }: { id: string; search: string }) {
  return (
    <Gate>{(scope) => <Receipt key={id} id={id} search={search} scope={scope} />}</Gate>
  );
}
function Receipt({
  id,
  search,
  scope,
}: {
  id: string;
  search: string;
  scope: string;
}) {
  const t = useTranslations("journal"),
    [copy, setCopy] = useState("");
  const req = useQuery({
    queryKey: ["journal", scope, "detail", id],
    queryFn: () => getAuditTraceEventDetail(createBrowserApiClient(), id),
    ...auditOptions,
  });
  if (req.isError)
    return <Notice error={req.error} retry={() => void req.refetch()} />;
  if (!req.data) return <p role="status">{t("loading")}</p>;
  const row = req.data,
    params = listParams(readFilters(new URLSearchParams(search)) ?? {});
  const back = "/audit?" + params + "#event-" + encodeURIComponent(id);
  params.set("eventId", id);
  return (
    <article className="ms-auto w-full max-w-3xl space-y-4">
      <DetailHeader title={t("detail")} back={{href:back,label:t("back")}} linkComponent={Back} />
      <dl>
        {(
          [
            "action",
            "id",
            "occurredAt",
            "module",
            "actorType",
            "actorId",
            "outcome",
            "targetType",
            "targetId",
            "traceId",
          ] as const
        ).map(
          (k) =>
            (row[k] || (k === "actorId" && row.actorType === "SYSTEM")) && (
              <div key={k}>
                <dt>{t(k)}</dt>
                <dd className="wrap-anywhere">
                  {k === "occurredAt" && row.occurredAt
                    ? <EventTime value={row.occurredAt} inDefinition />
                    : k === "outcome" && row.outcome
                    ? <StatusChip tone={row.outcome==="SUCCESS" ? "success" : "danger"}>{t(row.outcome)}</StatusChip>
                    : k === "actorType" && row.actorType
                      ? t(row.actorType)
                      : row[k] ?? t("NOT_APPLICABLE")}
                </dd>
              </div>
            ),
        )}
      </dl>
      <EventFields row={row} scope={scope} />
      {row.traceId && (
        <Button
          onClick={async () => {
            try {
              await navigator.clipboard.writeText(row.traceId!);
              setCopy(t("copied"));
            } catch {
              setCopy(t("copyError"));
            }
          }}
        >
          {t("copy")}
        </Button>
      )}
      <span role="status">{copy}</span>
      <a className="underline" href={"/audit/trace?" + params}>
        {t("trace")}
      </a>
    </article>
  );
}
