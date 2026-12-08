"use client";
import { useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { listAuditEvents, type components } from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";
import { auditOptions, Notice } from "./shared";

type Event = components["schemas"]["AuditEventSummary"];
export function EventFields({ row, scope }: { row: Event; scope: string }) {
  const t = useTranslations("journal");
  const q = useQuery({
    queryKey: ["journal", scope, "published-fields", row.id],
    enabled: !!(row.id && row.occurredAt && row.targetType && row.targetId),
    queryFn: async ({signal}) => {
      const client = createBrowserApiClient();
      const query = {
        targetType: row.targetType,
        targetId: row.targetId,
        action: row.action,
        from: row.occurredAt,
        to: row.occurredAt,
        size: 100,
        sort: "occurredAt,asc",
      };
      // A single timestamp can contain more than one page. Keep only this receipt's fields.
      let limit = 1;
      for (let page = 0; page < limit; page++) {
        signal.throwIfAborted();
        const result = await listAuditEvents(client, {...query,page});
        const found = result.items.find(item => item.id === row.id);
        if (found) return found;
        if (!result.items.length || result.page !== page) break;
        limit = page === 0 ? result.totalPages : Math.min(limit,result.totalPages);
      }
      return null;
    },
    ...auditOptions,
  });
  if (q.isError)
    return <Notice error={q.error} retry={() => void q.refetch()} />;
  const matched = q.data;
  if (!matched) return null;
  return (
    <dl>
      {(["before", "after"] as const).map((k) => {
        const state = matched[k];
        const version: unknown =
          state?.workingVersionNo ?? state?.currentVersionNo;
        const revision: unknown = state?.versionId;
        const revisionId =
          typeof revision === "string" &&
          /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(revision)
            ? revision
            : undefined;
        const versionNo =
          typeof version === "number" && Number.isSafeInteger(version)
            ? version
            : undefined;
        return revisionId || versionNo !== undefined ? (
          <div key={k}>
            <dt>{t(k)}</dt>
            <dd>
              {versionNo !== undefined && <span>{versionNo}</span>}{" "}
              {revisionId && <code>{revisionId}</code>}
            </dd>
          </div>
        ) : null;
      })}
      {matched.reason && (
        <div>
          <dt>{t("reason")}</dt>
          <dd>{matched.reason}</dd>
        </div>
      )}
      {matched.errorCode && (
        <div>
          <dt>{t("errorCode")}</dt>
          <dd>{matched.errorCode}</dd>
        </div>
      )}
    </dl>
  );
}
