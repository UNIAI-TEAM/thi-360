"use client";

import { AlertCircle, CheckCircle2, RefreshCw } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";

import { Button, Skeleton } from "@thi360/ui";

import { formatNumber, formatOrderDate, formatOrderDateTime } from "../format";
import { useLatestReconciliationReportQuery } from "../queries";

/**
 * Kết quả đối soát thanh toán cuối ngày, gọn một dòng ở góc khối "Đơn cần xử lý" (UNI-3161):
 * chỉ nêu mục lệch, hoặc "khớp" khi mọi số đếm bằng 0.
 */
export function ReconciliationStatus() {
  const t = useTranslations("orders.reconciliation");
  const locale = useLocale();
  const query = useLatestReconciliationReportQuery();

  const offline = query.fetchStatus === "paused" && query.isPending;
  if (offline || query.isError) {
    return (
      <div role="alert" className="flex flex-wrap items-center gap-2 text-xs text-danger">
        <AlertCircle className="size-3.5 shrink-0" aria-hidden="true" />
        <span>{t(offline ? "offlineError" : "unavailableError")}</span>
        <Button
          type="button"
          variant="link"
          size="sm"
          className="h-7 px-2 pointer-coarse:min-h-11"
          onClick={() => void query.refetch()}
        >
          <RefreshCw className="size-3.5" aria-hidden="true" />
          {t("retry")}
        </Button>
      </div>
    );
  }

  if (query.isPending) return <Skeleton className="h-4 w-64" />;

  const report = query.data?.available ? query.data.report : undefined;
  if (!report) return <p className="text-xs text-text-muted">{t("notRunYet")}</p>;

  const mismatches = (
    [
      ["paidUnfulfilled", report.paidUnfulfilledCount],
      ["unknownPayment", report.unknownPaymentCount],
      ["unrefundedExcess", report.unrefundedExcessCount],
      ["pendingLateSuccess", report.pendingLateSuccessCount],
    ] as const
  ).filter(([, count]) => count > 0);

  return (
    <p className="flex flex-wrap items-center gap-x-1.5 gap-y-1 text-xs text-text-secondary">
      {mismatches.length === 0 ? (
        <CheckCircle2 className="size-3.5 shrink-0 text-success" aria-hidden="true" />
      ) : (
        <AlertCircle className="size-3.5 shrink-0 text-warning" aria-hidden="true" />
      )}
      <span>
        {t("summary", {
          date: formatOrderDate(report.reportDate, locale),
          time: formatOrderDateTime(report.generatedAt, locale),
        })}
      </span>
      <span aria-hidden="true">·</span>
      {mismatches.length === 0 ? (
        <span className="text-success">{t("matched")}</span>
      ) : (
        <span className="font-medium text-warning">
          {mismatches.map(([key, count]) => `${t(key)}: ${formatNumber(count, locale)}`).join(" · ")}
        </span>
      )}
    </p>
  );
}
