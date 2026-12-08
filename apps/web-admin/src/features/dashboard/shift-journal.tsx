"use client";
import { useQuery } from "@tanstack/react-query";
import { Button, Select } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { resolveAuditActionLabel, useAuditActionLabels } from "@/lib/audit-labels";
import { ApiStatusError } from "@/lib/api/query-client";
import { vnDateStartToIso } from "@/features/orders/format";
import { JournalEntry } from "./journal-entry";
import s from "./operations-side.module.css";

export function ShiftJournal({ today, permissions }: { today: string; permissions: ReadonlySet<string> }) {
  const t = useTranslations("opsDashboard"),
    common = useTranslations("common"),
    locale = useLocale();
  const actions = useAuditActionLabels();
  const options = useMemo(() => {
    const sorted = Array.from(actions, ([value, label]) => ({ value, label }))
      .sort((a, b) => a.label.localeCompare(b.label, locale));
    return [{ value: "all", label: t("allActions") }, ...sorted];
  }, [actions, locale, t]);
  const [page, setPage] = useState(0),
    [action, filter] = useState("");
  const query = useQuery({
    queryKey: ["audit", "dashboard", today, page, action],
    queryFn: async ({ signal }) => {
      const { data, response } = await createBrowserApiClient().GET("/api/v1/admin/audit-events", {
        params: {
          query: {
            from: vnDateStartToIso(today),
            page,
            size: 6,
            sort: "occurredAt,desc",
            ...(action ? { action } : {}),
          },
        },
        signal,
      });
      if (!data) throw new ApiStatusError(response.status);
      return data;
    },
  });
  return (
    <section className={s.card} aria-label={t("journal")}>
      <div className={s.heading}>
        <h2>{t("journal")}</h2>
        <Select aria-label={t("actionFilter")} className={s.journalSelect}
          value={action || "all"} options={options} onValueChange={(value) => {
            filter(actions.has(value) ? value : "");
            setPage(0);
          }} />
      </div>
      {query.isPending ? (
        <p className={s.loading} role="status">{common("loading")}</p>
      ) : query.isError ? (
        <Button size="sm" variant="link" onClick={() => void query.refetch()}>
          {t("loadFailed")} · {common("retry")}
        </Button>
      ) : (
        <>
          {query.data.items.length === 0 && <p className={s.empty}>{t("noEvents")}</p>}
          <ol className={s.timeline}>
            {query.data.items.map((event) => (
              <JournalEntry key={event.id} event={event} permissions={permissions}
                actionLabel={resolveAuditActionLabel(event.action, actions, t("otherActivity"))} />
            ))}
          </ol>
          {(page > 0 || page + 1 < query.data.totalPages) && (
            <div className={s.pages}>
              <Button size="sm" variant="secondary" disabled={!page} onClick={() => setPage(page - 1)}>
                {t("prevPage")}
              </Button>
              <span>
                {page + 1} / {query.data.totalPages}
              </span>
              <Button size="sm" variant="secondary" disabled={page + 1 >= query.data.totalPages} onClick={() => setPage(page + 1)}>
                {t("nextPage")}
              </Button>
            </div>
          )}
        </>
      )}
    </section>
  );
}
