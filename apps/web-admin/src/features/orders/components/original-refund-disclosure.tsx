"use client";

import { useState } from "react";
import { useLocale, useTranslations } from "next-intl";
import { useQuery } from "@tanstack/react-query";
import { getRefund, readRefundDecisions } from "../api";
import { formatVnd } from "../format";
import { orderKeys } from "../keys";
import { indexDecisionsById } from "../refund-labels";
import type { RefundResponse } from "../types";

export function OriginalRefundDisclosure({ refund }: { refund: RefundResponse }) {
  const t = useTranslations("orders.dialogs.refund");
  const locale = useLocale();
  const [open, setOpen] = useState(false);
  const read = useQuery({
    queryKey: ["orders", "original-refund", refund.orderId, refund.paymentId, refund.id],
    queryFn: ({ signal }) => getRefund(refund.id, signal),
    enabled: open, retry: false, gcTime: 0,
  });
  const decisionsQuery = useQuery({
    queryKey: orderKeys.refundDecisions(refund.orderCode, refund.paymentId),
    queryFn: ({ signal }) => readRefundDecisions(refund.orderCode, refund.paymentId, signal),
    enabled: open && Boolean(refund.decisionId),
    retry: false,
    gcTime: 0,
  });
  const row = read.data;
  const match = row && row.id === refund.id && row.orderId === refund.orderId &&
    row.paymentId === refund.paymentId && row.decisionId === refund.decisionId &&
    row.kind === "API" && row.state === "FAILED" && row.requiresReconciliation &&
    row.reversal?.originalRefundId === refund.id && !!row.reversal.id &&
    !!row.reversal.correctsId && row.reversal.id === refund.reversal?.id &&
    row.reversal.correctsId === refund.reversal?.correctsId && row.reversal.amountVnd != null;
  const decisionIndex =
    row?.decisionId && decisionsQuery.data?.paymentId === refund.paymentId
      ? indexDecisionsById(decisionsQuery.data.decisions ?? []).get(row.decisionId)
      : undefined;
  const waitingDecisionIndex = Boolean(row?.decisionId) && decisionsQuery.isFetching;
  const command = row ? row.vnpRequestId?.trim() || row.paymentTxnRef : "";
  return (
    <details onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary className="cursor-pointer">{t("readReversed")}</summary>
      {open && <div aria-live="polite">
        {read.isFetching || read.isPending || (match && waitingDecisionIndex) ? t("readingReversed") :
          read.isError || !match || row.reversal?.amountVnd == null ? t("originalUnavailable") :
            <p>{decisionIndex != null
              ? t("reversedRecord", {
                  command,
                  decision: t("decisionItem", { index: decisionIndex }),
                  amount: formatVnd(row.reversal.amountVnd, locale),
                })
              : t("reversedRecordWithoutDecision", {
                  command,
                  amount: formatVnd(row.reversal.amountVnd, locale),
                })}</p>}
      </div>}
    </details>
  );
}
