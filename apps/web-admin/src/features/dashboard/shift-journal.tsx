"use client";
import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";
import { formatOrderDateTime, vnDateStartToIso } from "@/features/orders/format";
import s from "./dashboard.module.css";

export function ShiftJournal({ today, permissions }: { today: string; permissions: ReadonlySet<string> }) {
  const t = useTranslations("opsDashboard"),
    common = useTranslations("common"),
    actions = useTranslations("users.auditActions"),
    locale = useLocale();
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
    <section className={s.panel}>
      <div className={s.head}>
        <div>
          <h2>{t("journal")}</h2>
          <p className={s.sub}>{t("journalDesc")}</p>
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            filter(String(new FormData(e.currentTarget).get("action") ?? "").trim());
            setPage(0);
          }}
        >
          <label className="sr-only" htmlFor="audit-action">
            {t("actionCode")}
          </label>
          <input
            id="audit-action"
            type="search"
            name="action"
            maxLength={100}
            placeholder={t("actionCode")}
          />{" "}
          <button className={s.link}>{t("filter")}</button>
        </form>
      </div>
      {query.isPending ? (
        <p>{common("loading")}</p>
      ) : query.isError ? (
        <button className={s.link} onClick={() => void query.refetch()}>
          {t("loadFailed")} · {common("retry")}
        </button>
      ) : (
        <>
          {query.data.items.length === 0 && <p>{t("noEvents")}</p>}
          <ol className={s.feed}>
            {query.data.items.map((e) => {
              const id = e.targetId,
                href =
                  id && e.targetType === "ATTEMPT" && permissions.has("ATTEMPT.VIEW")
                    ? "/attempts/" + encodeURIComponent(id)
                    : id && e.targetType === "ATTEMPT_ITEM" && permissions.has("GRADING.VIEW")
                      ? "/grading/" + encodeURIComponent(id)
                      : e.targetLabel && e.targetType === "PURCHASE_ORDER" && permissions.has("ORDER.VIEW")
                        ? "/orders/" + encodeURIComponent(e.targetLabel)
                        : id && e.targetType === "USER" && permissions.has("USER.VIEW")
                          ? "/users/" + encodeURIComponent(id)
                          : null;
              return (
                <li key={e.id}>
                  <div className={s.line}>
                    <strong>{actions.has(e.action) ? actions(e.action) : e.action}</strong>
                    <time className={s.muted} dateTime={e.occurredAt}>
                      {formatOrderDateTime(e.occurredAt, locale)}
                    </time>
                  </div>
                  <small>
                    {e.actorUsername ?? e.actorType} ·{" "}
                    {href ? <Link href={href}>{e.targetLabel || id}</Link> : e.targetLabel || id || e.module}
                  </small>
                  {e.reason && <p className={s.muted}>{e.reason}</p>}
                </li>
              );
            })}
          </ol>
          {(page > 0 || page + 1 < query.data.totalPages) && (
            <div className={s.actionRow}>
              <button disabled={!page} onClick={() => setPage(page - 1)}>
                {t("prevPage")}
              </button>
              <span>
                {page + 1} / {query.data.totalPages}
              </span>
              <button disabled={page + 1 >= query.data.totalPages} onClick={() => setPage(page + 1)}>
                {t("nextPage")}
              </button>
            </div>
          )}
        </>
      )}
    </section>
  );
}
