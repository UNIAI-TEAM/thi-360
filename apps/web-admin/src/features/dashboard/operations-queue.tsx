"use client";

import { useQuery } from "@tanstack/react-query";
import { Button } from "@thi360/ui";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import { ChevronRight, Clock3, Inbox, KeyRound, PenLine, ReceiptText, ScanSearch } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { getGradingItemCounts, GRADING_QUERY_KEYS, listGradingItems } from "@/features/grading/api";
import { getAdminOrderAttentionSummary } from "@/features/orders/api";
import { orderKeys } from "@/features/orders/keys";
import s from "./operations-side.module.css";

const REFRESH_MS = 60_000;
const oldestWaiting = { state: "WAITING", page: 0, size: 1 } as const;

export function useOperationsQueue(orders: boolean, grading: boolean) {
  const attention = useQuery({
    queryKey: orderKeys.attention(),
    queryFn: ({ signal }) => getAdminOrderAttentionSummary(signal),
    enabled: orders, refetchInterval: REFRESH_MS, retry: false,
  });
  const grades = useQuery({
    queryKey: GRADING_QUERY_KEYS.counts({}),
    queryFn: ({ signal }) => getGradingItemCounts({}, signal),
    enabled: grading, refetchInterval: REFRESH_MS,
  });
  // The grading API sorts waiting items by submission time ascending.
  const oldestGrade = useQuery({
    queryKey: GRADING_QUERY_KEYS.list(oldestWaiting),
    queryFn: ({ signal }) => listGradingItems(oldestWaiting, signal),
    enabled: grading && (grades.data?.waiting ?? 0) > 0, refetchInterval: REFRESH_MS,
  });
  return { attention, grades, oldestGrade };
}

export function OperationsQueue({ queue, orders, grading }: {
  queue: ReturnType<typeof useOperationsQueue>; orders: boolean; grading: boolean;
}) {
  const t = useTranslations("opsDashboard"), common = useTranslations("common"),
    attentionLabel = useTranslations("orders.attention.kinds"), locale = useLocale();
  const { attention, grades, oldestGrade } = queue, summary = attention.data, since = summary?.oldestWaitingSince;
  const last = Math.max(orders ? attention.dataUpdatedAt : 0, grading ? grades.dataUpdatedAt : 0);
  const waitLabel = (iso: string | undefined, snapshot: number) => {
    if (!iso || !snapshot) return null;
    const minutes = Math.max(0, Math.floor((snapshot - Date.parse(iso)) / REFRESH_MS));
    if (!Number.isFinite(minutes)) return null;
    const age = minutes < 60 ? t("ageMinutes", { n: minutes })
      : minutes < 1440 ? t("ageHours", { n: Math.floor(minutes / 60) })
      : t("ageDays", { n: Math.floor(minutes / 1440) });
    return t("oldestAge", { age });
  };
  const rows = [
    ...(orders ? [{ title: t("grant"), hint: t("grantHint"), icon: KeyRound, n: summary?.paidUnfulfilled,
      href: "/orders?attention=PAID_UNFULFILLED", oldest: since?.paidUnfulfilled, snapshot: attention.dataUpdatedAt }] : []),
    ...(grading ? [{ title: t("grade"), hint: t("gradeHint"), icon: PenLine, n: grades.data?.waiting,
      href: "/grading?state=WAITING", oldest: oldestGrade.data?.items[0]?.submittedAt, snapshot: oldestGrade.dataUpdatedAt }] : []),
    ...(orders ? [
      { title: attentionLabel("PAYMENT_UNKNOWN_OVER_24H"), hint: t("unknownHint"), icon: Clock3, n: summary?.paymentUnknownOver24h,
        href: "/orders?attention=PAYMENT_UNKNOWN_OVER_24H", oldest: since?.paymentUnknownOver24h, snapshot: attention.dataUpdatedAt },
      { title: attentionLabel("DUPLICATE_UNREFUNDED"), hint: t("duplicateHint"), icon: ReceiptText, n: summary?.duplicateUnrefunded,
        href: "/orders?attention=DUPLICATE_UNREFUNDED", oldest: since?.duplicateUnrefunded, snapshot: attention.dataUpdatedAt },
      { title: attentionLabel("REFUND_UNKNOWN"), hint: t("refundHint"), icon: ReceiptText, n: summary?.refundUnknown,
        href: "/orders?attention=REFUND_UNKNOWN", oldest: since?.refundUnknown, snapshot: attention.dataUpdatedAt },
      { title: t("reconcile"), hint: t("reconcileHint"), icon: Clock3, n: summary?.lateSuccessPending,
        href: "/orders?attention=LATE_SUCCESS_PENDING", oldest: since?.lateSuccessPending, snapshot: attention.dataUpdatedAt },
      { title: attentionLabel("NEEDS_REVIEW"), hint: t("reviewHint"), icon: ScanSearch, n: summary?.needsReview,
        href: "/orders?attention=NEEDS_REVIEW", oldest: undefined, snapshot: attention.dataUpdatedAt },
    ] : []),
  ].filter(row => (row.n ?? 0) > 0);
  const pending = (orders && attention.isPending) || (grading && grades.isPending);
  const error = (orders && attention.isError) || (grading && grades.isError);
  return <section className={s.card} aria-label={t("queue")}>
    <div className={s.heading}><h2>{t("queue")}</h2><Inbox size={18} aria-hidden /></div>
    {last > 0 && <p className={s.subtitle}>{t("queueStamp", { time: new Date(last).toLocaleTimeString(locale, {
      timeZone: APP_TIME_ZONE, hour: "2-digit", minute: "2-digit",
    }) })}</p>}
    {pending && <p role="status" className={s.loading}>{common("loading")}</p>}
    <div className={s.queue}>
      {rows.map(({ title, hint, icon: Icon, n, href, oldest, snapshot }) => {
        const wait = waitLabel(oldest, snapshot);
        return <Link className={s.queueLink} key={href} href={href}>
          <span className={s.queueIcon} aria-hidden><Icon /></span>
          <span><strong className={s.queueTitle}>{title}</strong><small className={s.hint}>{hint}{wait && <> · {wait}</>}</small></span>
          <b className={s.count}>{n?.toLocaleString(locale)}</b><ChevronRight aria-hidden />
        </Link>;
      })}
    </div>
    {error && <div role="alert" className={s.error}>{t("loadFailed")} <Button size="sm" variant="link" onClick={() => {
      if (orders && attention.isError) void attention.refetch();
      if (grading && grades.isError) void grades.refetch();
    }}>{common("retry")}</Button></div>}
    {!pending && !error && !rows.length && <p className={s.empty}>{t("queueClear")}</p>}
  </section>;
}
