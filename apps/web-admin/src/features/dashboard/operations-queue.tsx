"use client";

import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { getGradingItemCounts, GRADING_QUERY_KEYS } from "@/features/grading/api";
import { listAdminOrders } from "@/features/orders/api";
import { formatOrderDateTime, formatVnd } from "@/features/orders/format";
import { orderKeys } from "@/features/orders/keys";
import { useAdminOrderAttentionQuery } from "@/features/orders/queries";
import type { OrdersListQueryParams } from "@/features/orders/types";
import s from "./dashboard.module.css";

const firstPaid: OrdersListQueryParams = {
  q: "",
  examId: "",
  fromDate: "",
  toDate: "",
  paymentStatus: "ALL",
  refundStatus: "ALL",
  paymentMethod: "ALL",
  attention: "PAID_UNFULFILLED",
  page: 0,
  size: 1,
  sort: "paidAt,asc",
};
export function useOperationsQueue(orders: boolean, grading: boolean) {
  const attention = useAdminOrderAttentionQuery(orders);
  const grades = useQuery({
    queryKey: GRADING_QUERY_KEYS.counts({}),
    queryFn: ({ signal }) => getGradingItemCounts({}, signal),
    enabled: grading,
  });
  const priority = useQuery({
    queryKey: orderKeys.list(firstPaid),
    queryFn: ({ signal }) => listAdminOrders(firstPaid, signal),
    enabled: orders && (attention.data?.paidUnfulfilled ?? 0) > 0,
  });
  return { attention, grades, priority };
}
type Queue = ReturnType<typeof useOperationsQueue>;
export function PriorityOrder({ queue }: { queue: Queue }) {
  const t = useTranslations("opsDashboard"),
    locale = useLocale();
  if (!queue.attention.data?.paidUnfulfilled) return null;
  const order = queue.priority.data?.items[0];
  return (
    <aside className={s.priority}>
      <div>
        <strong>{t("priority", { n: queue.attention.data.paidUnfulfilled })}</strong>
        {order && (
          <p>
            {t("oldest")} · {order.code} · {formatVnd(order.amountDueVnd, locale)}
            {order.paidAt ? " · " + formatOrderDateTime(order.paidAt, locale) : ""}
          </p>
        )}
      </div>
      <Link href={order ? "/orders/" + encodeURIComponent(order.code) : "/orders?attention=PAID_UNFULFILLED"}>
        {t("openCase")} →
      </Link>
    </aside>
  );
}
export function OperationsQueue({
  queue,
  orders,
  grading,
}: {
  queue: Queue;
  orders: boolean;
  grading: boolean;
}) {
  const t = useTranslations("opsDashboard"),
    common = useTranslations("common"),
    locale = useLocale();
  const { attention, grades } = queue;
  const rows = [
    ...(orders
      ? [
          {
            k: "grant" as const,
            href: "/orders?attention=PAID_UNFULFILLED",
            n: attention.data?.paidUnfulfilled,
          },
          {
            k: "reconcile" as const,
            href: "/orders?attention=LATE_SUCCESS_PENDING",
            n: attention.data?.lateSuccessPending,
          },
        ]
      : []),
    ...(grading ? [{ k: "grade" as const, href: "/grading?state=WAITING", n: grades.data?.waiting }] : []),
  ];
  const last = Math.max(orders ? attention.dataUpdatedAt : 0, grading ? grades.dataUpdatedAt : 0);
  return (
    <section className={s.panel + " " + s.queue}>
      <h2>{t("queue")}</h2>
      <p className={s.sub}>
        {last
          ? t("asOf", {
              time: new Date(last).toLocaleTimeString(locale, {
                timeZone: "Asia/Ho_Chi_Minh",
                hour: "2-digit",
                minute: "2-digit",
              }),
            })
          : common("loading")}
      </p>
      {rows.map((r) => (
        <Link className={s.queueLink} key={r.k} href={r.href}>
          <span>
            {t(r.k)}
            <small>{t((r.k + "Hint") as "grantHint" | "reconcileHint" | "gradeHint")}</small>
          </span>
          <b>{r.n?.toLocaleString(locale) ?? "—"} ›</b>
        </Link>
      ))}
      {((orders && attention.isError) || (grading && grades.isError)) && (
        <button
          className={s.link}
          onClick={() => {
            if (orders) void attention.refetch();
            if (grading) void grades.refetch();
          }}
        >
          {t("loadFailed")} · {common("retry")}
        </button>
      )}
    </section>
  );
}
