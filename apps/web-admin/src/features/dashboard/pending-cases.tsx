"use client";

import { useQuery } from "@tanstack/react-query";
import { getClickableRowProps, Pagination, Select, formatDateTime } from "@thi360/ui";
import Link from "next/link";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { GRADING_QUERY_KEYS, listGradingItems } from "@/features/grading/api";
import { gradingItemHref, shortAttemptCode } from "@/features/grading/status";
import { listAdminOrders } from "@/features/orders/api";
import { orderKeys } from "@/features/orders/keys";
import type { OrderAttentionType, OrdersListQueryParams } from "@/features/orders/types";
import s from "./dashboard.module.css";

const categories = [
  "PAID_UNFULFILLED", "LATE_SUCCESS_PENDING", "PAYMENT_UNKNOWN_OVER_24H",
  "DUPLICATE_UNREFUNDED", "REFUND_UNKNOWN", "NEEDS_REVIEW",
] as const;
type Category = OrderAttentionType | "grading";

export function PendingCases({ orders, grading }: { orders: boolean; grading: boolean }) {
  const t = useTranslations("opsDashboard"), common = useTranslations("common");
  const attention = useTranslations("orders.attention.kinds");
  const options = [
    ...(orders ? categories.map(value => ({ value, label: attention(value) })) : []),
    ...(grading ? [{ value: "grading" as const, label: t("grade") }] : []),
  ];
  const [choice, choose] = useState<Category>(orders ? "PAID_UNFULFILLED" : "grading");
  const type = options.find(o => o.value === choice)?.value ?? options[0]!.value;
  const [page, setPage] = useState(1), size = 5;
  const gradeParams = { state: "WAITING" as const, page: page - 1, size };
  const orderParams: OrdersListQueryParams = {
    attention: type === "grading" ? "" : type, page: page - 1, size,
    q: "", examId: "", fromDate: "", toDate: "", paymentStatus: "ALL", refundStatus: "ALL", paymentMethod: "ALL",
    sort: type === "PAID_UNFULFILLED" ? "paidAt,asc" : "createdAt,asc",
  };
  const grade = useQuery({ queryKey: GRADING_QUERY_KEYS.list(gradeParams), queryFn: ({ signal }) => listGradingItems(gradeParams, signal),
    enabled: grading && type === "grading", refetchInterval: 60_000 });
  const order = useQuery({ queryKey: orderKeys.list(orderParams), queryFn: ({ signal }) => listAdminOrders(orderParams, signal),
    enabled: orders && type !== "grading", refetchInterval: 60_000 });
  const query = type === "grading" ? grade : order;
  const items = type === "grading" ? (grade.data?.items ?? []).map(item => ({
    id: item.itemId ?? "", href: item.itemId ? gradingItemHref(item.itemId) : null, label: shortAttemptCode(item.attemptId),
    title: item.examName ?? "—", time: item.submittedAt,
  })) : (order.data?.items ?? []).map(item => ({
    id: item.orderId, href: "/orders/" + encodeURIComponent(item.code), label: item.code,
    title: item.productName, time: type === "PAID_UNFULFILLED" ? item.paidAt : item.createdAt,
  }));
  return <section className={s.panel} aria-labelledby="case-title">
    <div className={s.head}><div><h2 id="case-title">{t("casesTitle")}</h2><p className={s.sub}>{t("casesHint")}</p></div>
      {options.length > 1 && <Select className="max-w-full" aria-label={t("caseType")} options={options}
        value={type} onValueChange={v => { choose(v as Category); setPage(1); }} />}</div>
    {query.isError ? <button className={s.link} onClick={() => void query.refetch()}>{t("loadFailed")} · {common("retry")}</button>
      : query.isPending ? <p role="status">{common("loading")}</p>
      : !items.length ? <p>{t("noCases")}</p>
      : <table className={s.table} aria-labelledby="case-title"><thead><tr><th>{t("caseId")}</th><th>{t("caseContent")}</th>
        <th>{t(type === "grading" ? "submittedAt" : type === "PAID_UNFULFILLED" ? "paidAt" : "createdAt")}</th></tr></thead>
        <tbody>{items.map(item => <tr
          key={item.id}
          {...getClickableRowProps(item.href)}
          className={item.href ? "cursor-pointer transition-colors duration-150 hover:bg-subtle motion-reduce:transition-none" : undefined}
        ><td>{item.href ? <Link href={item.href}>{item.label}</Link> : item.label}</td>
          <td>{item.title}</td><td>{item.time ? formatDateTime(item.time) : "—"}</td></tr>)}</tbody></table>}
    {query.isSuccess && !items.length && page > 1 && <button className={s.link} onClick={() => setPage(1)}>{t("firstCasePage")}</button>}
    {query.isSuccess && !!items.length && query.data.totalItems > size && <Pagination className="mt-3" page={page}
      pageSize={size} total={query.data.totalItems} onPageChange={setPage} labels={{ nav: t("casesTitle") }} />}
  </section>;
}
