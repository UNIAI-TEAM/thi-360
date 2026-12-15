"use client";

import { AlertCircle, AlertTriangle, ArrowLeft, ExternalLink, RefreshCw } from "lucide-react";
import Link from "next/link";
import { useLocale, useTranslations } from "next-intl";
import { type ComponentProps, useId, useMemo, useState } from "react";

import {
  Badge,
  Button,
  Card,
  CollapsibleChevron,
  DetailHeader,
  EmptyState,
  ListCard,
  ListCardTag,
  Skeleton,
  Table,
  cn,
  focusRing,
  formatDateTime,
} from "@thi360/ui";

import { usePermissions, useSession } from "@/features/session/session-provider";
import { SourceJournalEntry } from "@/features/support/journal-entry";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { useListBackHref } from "@/lib/list-return";

import {
  formatStructuredOrderReason,
  resolveOrderActorLabel,
  resolveOrderAuditActionLabel,
} from "../audit-labels";
import { OrderApiError, resolveOrderErrorMessage } from "../errors";
import {
  formatAttemptSeq,
  formatNumber,
  formatVnd,
  formatVnpayPayDate,
} from "../format";
import { useAdminOrderDetailQuery } from "../queries";
import { formatCreditRefundLabel, sortByRequestedAtAsc } from "../refund-labels";
import type {
  AdminOrderDetailResponse,
  AdminOrderLineView,
  GrantView,
  LineReturnView,
  OrderItemView,
  PaymentDetailView,
  RefundResponse,
} from "../types";
import { ContinueFulfillDialog } from "./continue-fulfill-dialog";
import { LineReturnPanel } from "./line-return-panel";
import { RefundCreditConfirmation } from "./refund-credit-confirmation";
import { LateSuccessDialog } from "./late-success-dialog";
import {
  GrantStateChip,
  KNOWN_ORDER_STATES,
  OrderPaymentStatusChip,
  OrderRefundStatusChip,
  OrderStateChip,
  PaymentAttemptStateChip,
  PaymentClassificationChip,
  RefundRowStateChip,
} from "./order-status-chips";
import { OriginalRefundDisclosure } from "./original-refund-disclosure";
import { RefundDialog, type RefundDialogMode } from "./refund-dialog";
import { ResolveReviewDialog } from "./resolve-review-dialog";

const KNOWN_REVIEW_REASONS = new Set([
  "FULFILLMENT_EXHAUSTED",
  "PAYMENT_UNKNOWN_OVER_24H",
  "REFUND_UNKNOWN",
  "LATE_SUCCESS_PENDING",
  "DUPLICATE_UNREFUNDED",
  "PAYMENT_NOT_RECONCILED",
]);

const KNOWN_PAYMENT_METHODS = new Set(["VNPAY", "FREE"]);
const KNOWN_REFUND_KINDS = new Set(["API", "MANUAL"]);
const KNOWN_LATE_SUCCESS_RESOLUTIONS = new Set([
  "ACCEPTED",
  "AUTO_EXCESS",
  "PENDING",
  "REJECTED",
]);

type TimelineTone = "success" | "warning" | "danger" | "info" | "neutral";

const TIMELINE_DOT_CLASS: Record<TimelineTone, string> = {
  success: "bg-success ring-success",
  warning: "bg-warning ring-warning",
  danger: "bg-danger ring-danger",
  info: "bg-info ring-info",
  neutral: "bg-neutral ring-neutral",
};

interface TimelineEntry {
  id: string;
  at: string;
  orderIndex: number;
  source: "ORDER" | "AUDIT";
  actorLabel: string;
  actorIsRawUsername: boolean;
  actionLabel: string;
  localizedReason: string | null;
  rawReason: string | null;
  dotClass: string;
}

interface RefundRowItem {
  refund: RefundResponse;
  payment: PaymentDetailView;
}

interface GrantExamLabel {
  examName: string;
  examCode: string;
}

type RefundModalState =
  | { mode: "AMOUNT"; paymentId: string; decisionId?: string }
  | { mode: "LINE_RETURN"; lineId?: string; paymentId?: string };

export function canContinueFulfill(order: AdminOrderDetailResponse): boolean {
  if (order.state !== "PAID") return false;
  if (order.paymentMethod === "FREE") return order.amountDueVnd === 0;
  const counted = order.payments.find((p) => p.state === "SUCCEEDED" && !p.duplicate);
  if (!counted) return false;
  const hasActiveRefund = counted.refunds.some(
    (r) => r.state === "PROCESSING" || r.state === "UNKNOWN",
  );
  return !hasActiveRefund && counted.refundedAmountVnd === 0 &&
    counted.inProgressRefundAmountVnd === 0 && counted.amountVnd > 0 &&
    counted.refundableAmountVnd === counted.amountVnd;
}

function selectPrimaryRefundCandidate(
  payments: readonly PaymentDetailView[],
): PaymentDetailView | undefined {
  const succeeded = payments.filter((p) => p.state === "SUCCEEDED");
  const isExcess = (p: PaymentDetailView) => p.duplicate || Boolean(p.excessReason);
  const hasActive = (p: PaymentDetailView) =>
    p.refunds.some((r) => r.state === "UNKNOWN" || r.state === "PROCESSING");

  const refundableExcess = succeeded.filter(
    (p) => isExcess(p) && p.refundableAmountVnd > 0 && !hasActive(p),
  );
  if (refundableExcess.length > 0) return refundableExcess[0];

  const unknownExcess = succeeded.find(
    (p) => isExcess(p) && p.refunds.some((r) => r.state === "UNKNOWN"),
  );
  if (unknownExcess) return unknownExcess;

  const refundableCounted = succeeded.filter(
    (p) => !isExcess(p) && p.refundableAmountVnd > 0 && !hasActive(p),
  );
  if (refundableCounted.length > 0) return refundableCounted[0];

  return succeeded.find((p) => hasActive(p));
}

function refundGatewayMessageClass(state: string): string {
  if (state === "FAILED") return "text-danger";
  if (state === "UNKNOWN") return "text-warning";
  return "text-text-secondary";
}

function historyDotTone(toState: string, reason: string | null | undefined): TimelineTone {
  const code = reason?.split(":")[0] ?? "";
  if (toState === "FULFILLED" || code === "PAYMENT_SUCCEEDED" || code === "ORDER_REVIEW_RESOLVED") {
    return "success";
  }
  if (code.includes("REJECTED") || code.includes("FAILED") || code.includes("MISMATCH")) {
    return "danger";
  }
  if (toState === "REFUNDED" || code.startsWith("REFUND_")) return "info";
  if (
    toState === "PAID" ||
    code.includes("LATE_") ||
    code.includes("EXCESS") ||
    code.includes("DOUBLE_CHARGE")
  ) {
    return "warning";
  }
  return "neutral";
}

function auditDotTone(action: string, outcome: string): TimelineTone {
  if (outcome === "FAILURE" || action === "REFUND_FAILED") return "danger";
  if (
    action === "ENTITLEMENT_GRANTED" ||
    action === "ORDER_FULFILLED_MANUALLY" ||
    action === "ORDER_REVIEW_RESOLVED" ||
    action === "PAYMENT_SUCCEEDED" ||
    action === "REFUND_SUCCEEDED"
  ) {
    return "success";
  }
  if (
    action.includes("EXCESS") ||
    action.includes("DOUBLE_CHARGE") ||
    action.includes("LATE_SUCCESS") ||
    action === "PAYMENT_NEEDS_REVIEW"
  ) {
    return "warning";
  }
  if (action.includes("REFUND")) return "info";
  return "neutral";
}

export function OrderDetailView({ code }: { code: string }) {
  const t = useTranslations("orders");
  const tCommon = useTranslations("common");
  const tStates = useTranslations("orders.states");
  const tFallback = useTranslations("orders.statusFallback");
  const tErrors = useTranslations("orders.errors");
  const tHistory = useTranslations("orders.detail.history");
  const tAuditActions = useTranslations("orders.auditActions");
  const tHistoryReasons = useTranslations("orders.historyReasons");
  const tReviewReasons = useTranslations("orders.reviewReasons");
  const tLines = useTranslations("orders.lines");
  const linesTableId = useId();
  const locale = useLocale();
  const permissions = usePermissions();
  const sessionState = useSession();

  useSetBreadcrumbLeaf(code);
  const backHref = useListBackHref("/orders");

  const detailQuery = useAdminOrderDetailQuery(code);

  const [fulfillOpen, setFulfillOpen] = useState(false);
  const [resolveReviewOpen, setResolveReviewOpen] = useState(false);
  const [lateSuccessPaymentId, setLateSuccessPaymentId] = useState<string | null>(null);
  const [refundModal, setRefundModal] = useState<RefundModalState | null>(null);

  const isPlatformAdmin =
    sessionState.status === "ready" && sessionState.session.realm === "MASTER";
  const canRecover = !permissions.isLoading && (isPlatformAdmin || permissions.can("ORDER.RECOVER"));
  const canRefund = !permissions.isLoading && (isPlatformAdmin || permissions.can("ORDER.REFUND"));
  const canViewExam = !permissions.isLoading && (isPlatformAdmin || permissions.can("EXAM.VIEW"));

  const order = detailQuery.data;
  const orderLines = useMemo<readonly AdminOrderLineView[]>(
    () => order?.lines ?? [],
    [order],
  );
  const isSingleBundleOrder = order?.productType === "BUNDLE" && orderLines.length === 1;

  const sortedBundleItems = useMemo<OrderItemView[]>(
    () =>
      isSingleBundleOrder && order
        ? [...order.items].sort((a, b) => a.position - b.position)
        : [],
    [isSingleBundleOrder, order],
  );
  const grantExamByExamId = useMemo(() => {
    const map = new Map<string, GrantExamLabel>();
    if (!order) return map;
    const register = (
      examId: string | undefined,
      examName: string | undefined,
      examCode: string | undefined,
    ) => {
      if (!examId || map.has(examId)) return;
      const trimmedName = examName?.trim();
      if (!trimmedName) return;
      map.set(examId, { examName: trimmedName, examCode: examCode?.trim() ?? "" });
    };
    for (const item of order.items) {
      register(item.examId, item.examName, item.examCode);
    }
    for (const line of orderLines) {
      for (const item of line.items) {
        register(item.examId, item.examName, item.examCode);
      }
      if (line.productType === "EXAM") {
        register(line.examId, line.productName, line.productCode);
      }
    }
    if (order.productType === "EXAM") {
      register(order.examId, order.productName, order.productCode);
    }
    return map;
  }, [order, orderLines]);

  const activeLateSuccessPayment: PaymentDetailView | undefined = useMemo(() => {
    if (!order || !lateSuccessPaymentId) return undefined;
    return order.payments.find((p) => p.id === lateSuccessPaymentId);
  }, [order, lateSuccessPaymentId]);

  const activeRefundPayment: PaymentDetailView | undefined = useMemo(() => {
    if (!order || !refundModal?.paymentId) return undefined;
    return order.payments.find((p) => p.id === refundModal.paymentId);
  }, [order, refundModal]);

  const timelineEntries = useMemo<TimelineEntry[]>(() => {
    if (!order) return [];
    const items: TimelineEntry[] = [];

    for (const h of order.orderHistory) {
      const formatted = formatStructuredOrderReason(h.reason, tHistoryReasons);
      const actorResolved = resolveOrderActorLabel(h.actor, undefined, tHistory);
      const fromLabel = !h.fromState
        ? "—"
        : KNOWN_ORDER_STATES.has(h.fromState)
          ? tStates(h.fromState)
          : tFallback("unknown");
      const toLabel = KNOWN_ORDER_STATES.has(h.toState)
        ? tStates(h.toState)
        : tFallback("unknown");
      items.push({
        id: `history-${h.id}`,
        at: h.at,
        orderIndex: items.length,
        source: "ORDER",
        actorLabel: actorResolved.label,
        actorIsRawUsername: actorResolved.isRawUsername,
        actionLabel: t("detail.history.stateTransition", { from: fromLabel, to: toLabel }),
        localizedReason: formatted.localized,
        rawReason: formatted.rawText,
        dotClass: TIMELINE_DOT_CLASS[historyDotTone(h.toState, h.reason)],
      });
    }

    for (const a of order.auditEvents) {
      const formatted = formatStructuredOrderReason(a.reason, tHistoryReasons);
      const actorResolved = resolveOrderActorLabel(a.actorUsername, a.actorType, tHistory);
      items.push({
        id: `audit-${a.id}`,
        at: a.occurredAt,
        orderIndex: items.length,
        source: "AUDIT",
        actorLabel: actorResolved.label,
        actorIsRawUsername: actorResolved.isRawUsername,
        actionLabel: resolveOrderAuditActionLabel(a.action, tAuditActions),
        localizedReason: formatted.localized,
        rawReason: formatted.rawText,
        dotClass: TIMELINE_DOT_CLASS[auditDotTone(a.action, a.outcome)],
      });
    }

    items.sort((a, b) => {
      const ta = Date.parse(a.at);
      const tb = Date.parse(b.at);
      const aValid = !Number.isNaN(ta);
      const bValid = !Number.isNaN(tb);
      if (aValid !== bValid) return bValid ? 1 : -1;
      if (aValid && bValid && tb !== ta) return tb - ta;
      return b.orderIndex - a.orderIndex;
    });
    return items;
  }, [order, t, tStates, tFallback, tHistory, tAuditActions, tHistoryReasons]);

  const bundleItemColumns: ComponentProps<typeof Table<OrderItemView>>["columns"] = useMemo(
    () => [
      {
        id: "position",
        header: t("detail.bundleItems.position"),
        cell: ({ row }) => (
          <span className="text-text-secondary tabular-nums">
            {formatNumber(row.original.position, locale)}
          </span>
        ),
      },
      {
        id: "exam",
        header: t("detail.bundleItems.exam"),
        cell: ({ row }) => (
          <div className="flex min-w-44 flex-col gap-0.5">
            <span className="text-sm font-medium text-text" data-exam-content>
              {row.original.examName}
            </span>
            <span className="text-xs text-text-secondary tabular-nums" data-exam-content>
              {row.original.examCode}
            </span>
          </div>
        ),
      },
      {
        id: "version",
        header: t("detail.bundleItems.version"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text-secondary tabular-nums">
            {t("detail.bundleItems.versionValue", { version: row.original.examVersionNo })}
          </span>
        ),
      },
      {
        id: "attemptsGranted",
        header: () => <span className="block text-right">{t("detail.bundleItems.attempts")}</span>,
        cell: ({ row }) => (
          <span className="block text-right text-text tabular-nums">
            {formatNumber(row.original.attemptsGranted, locale)}
          </span>
        ),
      },
    ],
    [locale, t],
  );

  const grantColumns: ComponentProps<typeof Table<GrantView>>["columns"] = useMemo(
    () => [
      {
        id: "exam",
        header: t("detail.grants.exam"),
        cell: ({ row }) => {
          const exam = grantExamByExamId.get(row.original.examId);
          if (!exam) {
            return <span className="text-sm text-text-secondary">{t("detail.grants.unknownExam")}</span>;
          }
          return (
            <div className="flex min-w-44 flex-col gap-0.5">
              <span className="text-sm font-medium text-text" data-exam-content>
                {exam.examName}
              </span>
              {exam.examCode ? (
                <span className="text-xs text-text-secondary tabular-nums" data-exam-content>
                  {exam.examCode}
                </span>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "remaining",
        header: t("detail.grants.remaining"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text tabular-nums">
            {formatNumber(row.original.attemptsLeft, locale)} /{" "}
            {formatNumber(row.original.attempts, locale)}
          </span>
        ),
      },
      {
        id: "status",
        header: t("detail.grants.status"),
        cell: ({ row }) => <GrantStateChip grant={row.original} />,
      },
      {
        id: "grantedAt",
        header: t("detail.grants.createdAt"),
        cell: ({ row }) => {
          const grant = row.original;
          return (
            <div className="flex flex-col gap-0.5 text-caption text-text-secondary tabular-nums">
              <span className="whitespace-nowrap">{formatDateTime(grant.grantedAt)}</span>
              {grant.revokedAt ? (
                <span className="text-caption">
                  {t("detail.grants.revokedAt")}: {formatDateTime(grant.revokedAt)}
                </span>
              ) : null}
            </div>
          );
        },
      },
    ],
    [grantExamByExamId, locale, t],
  );

  const paymentColumns: ComponentProps<typeof Table<PaymentDetailView>>["columns"] = useMemo(
    () => [
      {
        id: "lookupCode",
        header: t("dialogs.refund.lookupCode"),
        cell: ({ row }) => {
          const payment = row.original;
          const bankMeta = [payment.bankCode, payment.cardType].filter(Boolean).join(" · ");
          return (
            <div className="flex max-w-[190px] min-w-0 flex-col gap-0.5">
              <span className="text-xs font-semibold wrap-anywhere text-text tabular-nums">
                #{formatAttemptSeq(payment.attemptSeq)} · {payment.lookupCode ?? t("dialogs.refund.lookupUnavailable")}
              </span>
              {payment.vnpTransactionNo ? (
                <span className="text-caption wrap-anywhere text-text-secondary">
                  {t("detail.payments.vnpayTxnNo")}:{" "}
                  <span className="tabular-nums">{payment.vnpTransactionNo}</span>
                </span>
              ) : null}
              {bankMeta ? <span className="text-caption text-text-secondary">{bankMeta}</span> : null}
            </div>
          );
        },
      },
      {
        id: "amount",
        header: () => <span className="block text-right">{t("detail.payments.amount")}</span>,
        cell: ({ row }) => (
          <div className="text-right font-semibold whitespace-nowrap text-text tabular-nums">
            {formatVnd(row.original.amountVnd, locale)}
          </div>
        ),
      },
      {
        id: "status",
        header: t("detail.payments.status"),
        cell: ({ row }) => {
          const payment = row.original;
          const resolutionLabel = payment.lateSuccessReview
            ? KNOWN_LATE_SUCCESS_RESOLUTIONS.has(payment.lateSuccessReview)
              ? t(`lateSuccessResolutions.${payment.lateSuccessReview}`)
              : tFallback("unknown")
            : null;
          return (
            <div className="flex flex-col gap-1">
              <PaymentAttemptStateChip
                state={payment.state}
                lateSuccessAt={payment.lateSuccessAt}
              />
              {resolutionLabel ? (
                <span className="text-caption text-text-secondary">{resolutionLabel}</span>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "classification",
        header: t("detail.payments.classification"),
        cell: ({ row }) => <PaymentClassificationChip payment={row.original} />,
      },
      {
        id: "payDate",
        header: t("detail.payments.payDate"),
        cell: ({ row }) => (
          <span className="text-caption whitespace-nowrap text-text-secondary tabular-nums">
            {row.original.payDate ? formatVnpayPayDate(row.original.payDate) : "—"}
          </span>
        ),
      },
      {
        id: "action",
        header: () => <span className="block text-right">{t("detail.payments.action")}</span>,
        cell: ({ row }) => {
          const payment = row.original;
          const showLateBtn = canRecover && payment.lateSuccessReview === "PENDING";
          const showRefundBtn = canRefund && payment.state === "SUCCEEDED";
          if (!showLateBtn && !showRefundBtn) {
            return <span className="block text-right text-xs text-text-secondary">—</span>;
          }
          return (
            <div className="flex flex-col items-end gap-1.5">
              {showLateBtn ? (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  aria-label={t("detail.actions.reviewLateSuccessAria", {
                    seq: formatAttemptSeq(payment.attemptSeq),
                    txnRef: payment.txnRef,
                  })}
                  onClick={() => setLateSuccessPaymentId(payment.id)}
                >
                  {t("detail.actions.reviewLateSuccess")}
                </Button>
              ) : null}
              {showRefundBtn ? (
                <PaymentRefundActionButton
                  payment={payment}
                  context="row"
                  onOpen={() => setRefundModal({ mode: "AMOUNT", paymentId: payment.id })}
                />
              ) : null}
            </div>
          );
        },
      },
    ],
    [canRecover, canRefund, locale, t, tFallback],
  );

  const refundColumns: ComponentProps<typeof Table<RefundRowItem>>["columns"] = useMemo(
    () => [
      {
        id: "paymentRef",
        header: t("detail.refunds.paymentRef"),
        cell: ({ row }) => {
          const { refund } = row.original;
          return (
            <div className="flex max-w-[165px] min-w-0 flex-col gap-0.5 text-xs text-text tabular-nums">
              <span className="wrap-anywhere">{refund.paymentTxnRef}</span>
              {refund.externalRef ? (
                <span className="text-caption wrap-anywhere text-text-secondary">
                  {refund.externalRef}
                </span>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "kind",
        header: t("detail.refunds.kind"),
        cell: ({ row }) => {
          const kind = row.original.refund.kind;
          return (
            <span className="text-xs text-text-secondary">
              {KNOWN_REFUND_KINDS.has(kind) ? t(`refundKinds.${kind}`) : tFallback("unknown")}
            </span>
          );
        },
      },
      {
        id: "amount",
        header: () => <span className="block text-right">{t("detail.refunds.amount")}</span>,
        cell: ({ row }) => (
          <div className="text-right font-semibold whitespace-nowrap text-text tabular-nums">
            {formatVnd(row.original.refund.amountVnd, locale)}
          </div>
        ),
      },
      {
        id: "status",
        header: t("detail.refunds.status"),
        cell: ({ row }) => <RefundRowStateChip state={row.original.refund.state} />,
      },
      {
        id: "reason",
        header: t("detail.refunds.reason"),
        cell: ({ row }) => {
          const { refund } = row.original;
          return (
            <div className="flex min-w-36 max-w-[240px] flex-col gap-0.5 text-xs text-text">
              <p className="wrap-anywhere" data-exam-content>
                {refund.reason}
              </p>
              {refund.gatewayMessage ? (
                <p
                  className={cn("wrap-anywhere", refundGatewayMessageClass(refund.state))}
                  data-exam-content
                >
                  {refund.gatewayMessage}
                </p>
              ) : null}
              {refund.markFailedReason ? (
                <p className="text-text-secondary wrap-anywhere" data-exam-content>
                  {refund.markFailedReason}
                </p>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "createdAt",
        header: t("detail.refunds.createdAt"),
        cell: ({ row }) => (
          <span className="text-caption whitespace-nowrap text-text-secondary tabular-nums">
            {formatDateTime(row.original.refund.requestedAt)}
          </span>
        ),
      },
      {
        id: "action",
        header: () => <span className="block text-right">{t("detail.refunds.action")}</span>,
        cell: ({ row }) => {
          const { refund, payment } = row.original;
          const canQueryRefund =
            canRefund &&
            refund.kind === "API" &&
            (refund.state === "UNKNOWN" || refund.state === "PROCESSING");
          if (refund.kind === "API" && refund.state === "FAILED" && refund.requiresReconciliation && refund.reversal?.originalRefundId === refund.id) return <OriginalRefundDisclosure refund={refund} />;
          if (!canQueryRefund) {
            return <span className="block text-right text-xs text-text-secondary">—</span>;
          }
          return (
            <div className="flex justify-end">
              <Button
                type="button"
                variant="outline"
                size="sm"
                aria-label={t("detail.actions.queryRefundAria", {
                  seq: formatAttemptSeq(payment.attemptSeq),
                  txnRef: payment.txnRef,
                })}
                onClick={() => setRefundModal({ mode: "AMOUNT", paymentId: payment.id })}
              >
                {t("detail.actions.queryRefund")}
              </Button>
            </div>
          );
        },
      },
    ],
    [canRefund, locale, t, tFallback],
  );

  const orderLineColumns: ComponentProps<typeof Table<AdminOrderLineView>>["columns"] = useMemo(() => {
    const showLineAction = canRefund && order?.state === "FULFILLED";
    const countedPayment = order?.payments.find((p) => p.state === "SUCCEEDED" && !p.duplicate);
    const cols: ComponentProps<typeof Table<AdminOrderLineView>>["columns"] = [
      {
        id: "product",
        header: tLines("colProduct"),
        cell: ({ row }) => {
          const line = row.original;
          const isBundleLine = line.productType === "BUNDLE";
          const hasBundleItems = isBundleLine && line.items.length > 0;
          return (
            <div className="flex min-w-48 flex-col gap-1">
              <div className="flex flex-wrap items-center gap-1.5">
                <span
                  id={`${linesTableId}-line-${row.index}-name`}
                  className="text-sm font-medium text-text"
                  data-exam-content
                >
                  {line.productName}
                </span>
                {isBundleLine ? <Badge>{t("bundle.badge")}</Badge> : null}
              </div>
              <span className="text-caption text-text-secondary tabular-nums">
                <span className="tabular-nums" data-exam-content>
                  {line.productCode}
                </span>
                {line.versionNo != null ? ` · v${line.versionNo}` : ""}
              </span>
              {hasBundleItems ? <BundleLineExamsDisclosure items={line.items} /> : null}
            </div>
          );
        },
      },
      {
        id: "quantity",
        header: () => <span className="block text-right">{tLines("colQuantity")}</span>,
        cell: ({ row }) => (
          <span className="block text-right text-sm font-medium text-text tabular-nums">
            {formatNumber(row.original.quantity, locale)}
          </span>
        ),
      },
      {
        id: "unitGroups",
        header: tLines("colUnitGroups"),
        cell: ({ row }) => {
          const groups = row.original.unitGroups ?? [];
          if (groups.length === 0) {
            return <span className="text-xs text-text-secondary">—</span>;
          }
          return (
            <div className="flex min-w-32 flex-col gap-0.5 text-xs text-text tabular-nums">
              {groups.map((g, idx) => (
                <span key={idx} className="whitespace-nowrap">
                  {formatNumber(g.count, locale)} ×{" "}
                  {g.amountDueVnd === 0 ? tLines("free") : formatVnd(g.amountDueVnd, locale)}
                </span>
              ))}
            </div>
          );
        },
      },
      {
        id: "promotion",
        header: () => <span className="block text-right">{tLines("colPromotion")}</span>,
        cell: ({ row }) => {
          const totalPromo = row.original.units.reduce((sum, u) => sum + u.promotionDiscountVnd, 0);
          const promoNames = Array.from(
            new Set(
              row.original.units
                .map((u) => u.promotionName)
                .filter((name): name is string => Boolean(name)),
            ),
          );
          if (totalPromo <= 0) {
            return <span className="block text-right text-xs text-text-secondary">—</span>;
          }
          return (
            <div className="flex flex-col items-end gap-0.5 text-right">
              <span className="whitespace-nowrap text-xs text-text tabular-nums">
                {"\u2212"}
                {formatVnd(totalPromo, locale)}
              </span>
              {promoNames.length > 0 ? (
                <span className="text-caption text-text-secondary" data-exam-content>
                  {promoNames.join(", ")}
                </span>
              ) : null}
            </div>
          );
        },
      },
      {
        id: "voucher",
        header: () => <span className="block text-right">{tLines("colVoucher")}</span>,
        cell: ({ row }) => {
          const totalVoucher = row.original.units.reduce((sum, u) => sum + u.voucherDiscountVnd, 0);
          if (totalVoucher <= 0) {
            return <span className="block text-right text-xs text-text-secondary">—</span>;
          }
          return (
            <span className="block text-right whitespace-nowrap text-xs text-text tabular-nums">
              {"\u2212"}
              {formatVnd(totalVoucher, locale)}
            </span>
          );
        },
      },
      {
        id: "lineTotal",
        header: () => <span className="block text-right">{tLines("colLineTotal")}</span>,
        cell: ({ row }) => (
          <span className="block text-right font-semibold whitespace-nowrap text-text tabular-nums">
            {formatVnd(row.original.lineTotalVnd, locale)}
          </span>
        ),
      },
      {
        id: "returned",
        header: tLines("colReturned"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-xs text-text-secondary tabular-nums">
            {tLines("returnedProgress", {
              returned: row.original.returnedUnits,
              total: row.original.quantity,
            })}
          </span>
        ),
      },
    ];

    if (showLineAction) {
      cols.push({
        id: "action",
        header: () => <span className="block text-right">{tLines("colAction")}</span>,
        cell: ({ row }) => {
          const line = row.original;
          const productNameId = `${linesTableId}-line-${row.index}-name`;
          const actionLabelId = `${linesTableId}-line-${row.index}-return`;
          return (
            <div className="flex justify-end">
              <Button
                type="button"
                variant="outline"
                size="sm"
                aria-labelledby={`${actionLabelId} ${productNameId}`}
                onClick={() =>
                  setRefundModal({
                    mode: "LINE_RETURN",
                    lineId: line.id,
                    paymentId: countedPayment?.id,
                  })
                }
              >
                <span id={actionLabelId}>{tLines("returnUnitsAction")}</span>
              </Button>
            </div>
          );
        },
      });
    }
    return cols;
  }, [canRefund, linesTableId, locale, order, t, tLines]);

  const isOffline = detailQuery.fetchStatus === "paused" && detailQuery.isPending;

  if (isOffline) {
    return (
      <div className="flex flex-col gap-5">
        <DetailHeader
          back={{ href: backHref, label: tCommon("backTo.orders") }}
          linkComponent={Link}
          title={t("detail.title", { code })}
        />
        <EmptyState
          headingLevel={2}
          icon={<AlertCircle className="h-6 w-6" />}
          title={t("detail.offlineTitle")}
          description={t("detail.offlineDescription")}
          action={
            <Button type="button" variant="secondary" onClick={() => void detailQuery.refetch()}>
              {t("detail.retry")}
            </Button>
          }
        />
      </div>
    );
  }

  if (detailQuery.isPending) {
    return (
      <div className="flex flex-col gap-5" aria-busy="true" aria-label={t("detail.loading")}>
        <Skeleton className="h-10 w-72" />
        <Skeleton className="h-44 w-full" />
        <Skeleton className="h-44 w-full" />
        <Skeleton className="h-44 w-full" />
      </div>
    );
  }

  if (detailQuery.isError || !order) {
    const isNotFound =
      detailQuery.error instanceof OrderApiError && detailQuery.error.status === 404;
    return (
      <div className="flex flex-col gap-5">
        <DetailHeader
          back={{ href: backHref, label: tCommon("backTo.orders") }}
          linkComponent={Link}
          title={t("detail.title", { code })}
        />
        <EmptyState
          headingLevel={2}
          icon={<AlertCircle className="h-6 w-6" />}
          title={isNotFound ? t("detail.notFoundTitle") : t("detail.errorTitle")}
          description={
            isNotFound
              ? t("detail.notFoundDescription")
              : resolveOrderErrorMessage(detailQuery.error, tErrors)
          }
          action={
            <div className="flex flex-wrap gap-2">
              <Button asChild variant="secondary">
                <Link href={backHref}>
                  <ArrowLeft aria-hidden="true" />
                  <span>{t("nav.backToOrders")}</span>
                </Link>
              </Button>
              {!isNotFound ? (
                <Button type="button" variant="outline" onClick={() => void detailQuery.refetch()}>
                  {t("detail.retry")}
                </Button>
              ) : null}
            </div>
          }
        />
      </div>
    );
  }

  const showContinueFulfill = canContinueFulfill(order);
  const pendingLatePayments = order.payments.filter((p) => p.lateSuccessReview === "PENDING");
  const primaryRefundCandidate = selectPrimaryRefundCandidate(order.payments);
  const allRefunds: RefundRowItem[] = order.payments.flatMap((payment) =>
    payment.refunds.map((refund) => ({ refund, payment })),
  );
  const creditConfirmationRefunds = sortByRequestedAtAsc(
    allRefunds.filter(
      (item): item is RefundRowItem & { refund: RefundResponse & { decisionId: string } } =>
        Boolean(item.refund.decisionId),
    ),
    (item) => item.refund,
  );

  let reviewReasonFormatted: string | null | undefined = order.reviewReason;
  let reviewReasonIsRaw = false;
  if (order.reviewReason) {
    if (KNOWN_REVIEW_REASONS.has(order.reviewReason)) {
      reviewReasonFormatted = tReviewReasons(order.reviewReason);
    } else {
      const structured = formatStructuredOrderReason(order.reviewReason, tHistoryReasons);
      if (structured.localized) {
        reviewReasonFormatted = structured.localized;
      } else {
        reviewReasonFormatted = structured.rawText;
        reviewReasonIsRaw = true;
      }
    }
  }

  const paymentMethodLabel = KNOWN_PAYMENT_METHODS.has(order.paymentMethod)
    ? t(`paymentMethods.${order.paymentMethod}`)
    : tFallback("unknown");

  return (
    <div className="@container flex flex-col gap-5">
      <DetailHeader
        back={{ href: backHref, label: tCommon("backTo.orders") }}
        linkComponent={Link}
        title={t("detail.title", { code: order.code })}
        chips={
          <>
            <OrderStateChip state={order.state} />
            <OrderPaymentStatusChip status={order.paymentStatus} />
            <OrderRefundStatusChip status={order.refundStatus} />
          </>
        }
        description={[
          `${t("detail.snapshot.createdAt")}: ${formatDateTime(order.createdAt)}`,
          `${t("detail.snapshot.totalDue")}: ${formatVnd(order.amountDueVnd, locale)}`,
        ].join(" · ")}
        actions={
          <>
            <SourceJournalEntry source={{kind:"order",code:order.code}}/>
            <Button asChild variant="secondary">
              <Link href={`/orders?q=${encodeURIComponent(order.buyer.username)}`}>
                <span>{t("detail.actions.viewBuyerOrders")}</span>
              </Link>
            </Button>

            {canViewExam && order.examId ? (
              <Button asChild variant="outline">
                <Link href={`/exams/${encodeURIComponent(order.examId)}`}>
                  <span>{t("nav.openExam")}</span>
                  <ExternalLink aria-hidden="true" />
                </Link>
              </Button>
            ) : null}

            {canViewExam && order.productType === "BUNDLE" && order.bundleId ? (
              <Button asChild variant="outline">
                <Link href={`/bundles/${encodeURIComponent(order.bundleId)}`}>
                  <span>{t("nav.openBundle")}</span>
                  <ExternalLink aria-hidden="true" />
                </Link>
              </Button>
            ) : null}

            {canRecover && pendingLatePayments.length > 0 ? (
              <Button
                type="button"
                variant="outline"
                onClick={() => setLateSuccessPaymentId(pendingLatePayments[0]!.id)}
              >
                {t("detail.actions.reviewLateSuccess")}
              </Button>
            ) : null}

            {canRefund && primaryRefundCandidate ? (
              <PaymentRefundActionButton
                payment={primaryRefundCandidate}
                context="header"
                onOpen={() =>
                  setRefundModal({ mode: "AMOUNT", paymentId: primaryRefundCandidate.id })
                }
              />
            ) : null}

            {canRecover && showContinueFulfill ? (
              <Button type="button" variant="primary" onClick={() => setFulfillOpen(true)}>
                {t("detail.actions.continueFulfill")}
              </Button>
            ) : null}
          </>
        }
      />

      {order.replacedByOrderCode ? (
        <div
          role="status"
          className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-subtle px-4 py-3 text-sm text-text"
        >
          <span>{t("detail.banners.replacedByOrder", { code: order.replacedByOrderCode })}</span>
          <Link
            href={`/orders/${encodeURIComponent(order.replacedByOrderCode)}`}
            className={cn("text-sm font-semibold text-primary-text tabular-nums hover:underline", focusRing)}
          >
            {order.replacedByOrderCode}
          </Link>
        </div>
      ) : null}

      {showContinueFulfill ? (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/40 bg-warning-bg px-4 py-3 text-sm text-text"
        >
          <div className="flex flex-col gap-0.5">
            <span className="font-semibold">{t("detail.banners.paidUnfulfilledTitle")}</span>
            <span className="text-xs text-text-secondary">{t("detail.banners.paidUnfulfilledBody")}</span>
          </div>
          {canRecover ? (
            <Button type="button" variant="primary" size="sm" onClick={() => setFulfillOpen(true)}>
              {t("detail.actions.continueFulfill")}
            </Button>
          ) : null}
        </div>
      ) : null}

      {pendingLatePayments.length > 0 ? (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/40 bg-warning-bg px-4 py-3 text-sm text-text"
        >
          <div className="flex flex-col gap-0.5">
            <span className="font-semibold">{t("detail.banners.lateSuccessPendingTitle")}</span>
            <span className="text-xs text-text-secondary">
              {t("detail.banners.lateSuccessPendingBody", { count: pendingLatePayments.length })}
            </span>
          </div>
          {canRecover ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setLateSuccessPaymentId(pendingLatePayments[0]!.id)}
            >
              {t("detail.actions.reviewLateSuccess")}
            </Button>
          ) : null}
        </div>
      ) : null}

      {order.needsReview ? (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/40 bg-warning-bg px-4 py-3 text-sm text-text"
        >
          <div className="flex items-start gap-2.5">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-warning" aria-hidden="true" />
            <div className="flex flex-col gap-0.5">
              <span className="font-semibold">{t("detail.banners.needsReviewTitle")}</span>
              <span
                className="text-xs text-text-secondary"
                data-exam-content={reviewReasonIsRaw || undefined}
              >
                {reviewReasonFormatted
                  ? t("detail.banners.needsReviewBody", { reason: reviewReasonFormatted })
                  : t("detail.banners.needsReviewTitle")}
              </span>
            </div>
          </div>
          {canRecover ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setResolveReviewOpen(true)}
            >
              {t("detail.actions.resolveReview")}
            </Button>
          ) : null}
        </div>
      ) : null}

      {/* Block 1: Snapshot */}
      <Card className="p-5">
        <div className="flex flex-col gap-4">
          <div className="flex items-center justify-between gap-2">
            <h2 className="text-base font-semibold text-text">{t("detail.snapshot.title")}</h2>
            <Button
              type="button"
              variant="secondary"
              size="sm"
              onClick={() => void detailQuery.refetch()}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              <span>{t("filters.refresh")}</span>
            </Button>
          </div>

          <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            <div>
              <dt className="text-xs text-text-secondary">{t("detail.snapshot.buyer")}</dt>
              <dd className="mt-1 text-sm font-medium text-text" data-exam-content>
                {order.buyer.fullName}
              </dd>
              <dd className="text-caption text-text-secondary">{order.buyer.username}</dd>
            </div>

            <div>
              <dt className="text-xs text-text-secondary">{t("detail.snapshot.attemptsGranted")}</dt>
              <dd className="mt-1 text-sm font-semibold text-text tabular-nums">
                {formatNumber(order.attemptsGranted, locale)}
              </dd>
              <dd className="text-xs text-text-secondary">
                {t("detail.snapshot.paymentMethod")}: {paymentMethodLabel}
              </dd>
            </div>

            <div>
              <dt className="text-xs text-text-secondary">{t("detail.snapshot.pricing")}</dt>
              <dd className="mt-1 flex flex-col gap-0.5 text-xs text-text-secondary">
                <span>
                  {t("detail.snapshot.listPrice")}:{" "}
                  <span className="text-text tabular-nums">{formatVnd(order.listPriceVnd, locale)}</span>
                </span>
                {order.promotionDiscountVnd > 0 ? (
                  <span>
                    {t("detail.snapshot.promotionDiscount")}:{" "}
                    <span className="text-text tabular-nums">
                      -{formatVnd(order.promotionDiscountVnd, locale)}
                    </span>
                  </span>
                ) : null}
                {order.voucherDiscountVnd > 0 ? (
                  <span>
                    {t("detail.snapshot.voucherDiscount")}
                    {order.voucherCode ? ` (${order.voucherCode})` : ""}:{" "}
                    <span className="text-text tabular-nums">
                      -{formatVnd(order.voucherDiscountVnd, locale)}
                    </span>
                  </span>
                ) : null}
                <span className="font-semibold text-text">
                  {t("detail.snapshot.totalDue")}:{" "}
                  <span className="tabular-nums">{formatVnd(order.amountDueVnd, locale)}</span>
                </span>
              </dd>
            </div>

            <div>
              <dt className="text-xs text-text-secondary">{t("detail.snapshot.createdAt")}</dt>
              <dd className="mt-1 text-sm text-text tabular-nums">
                {formatDateTime(order.createdAt)}
              </dd>
              {order.expiresAt ? (
                <dd className="mt-0.5 text-caption text-text-secondary">
                  {t("detail.snapshot.expiresAt")}:{" "}
                  <span className="tabular-nums">{formatDateTime(order.expiresAt)}</span>
                </dd>
              ) : null}
            </div>

            <div>
              <dt className="text-xs text-text-secondary">{t("detail.snapshot.paidAt")}</dt>
              <dd className="mt-1 text-sm text-text tabular-nums">
                {order.paidAt ? formatDateTime(order.paidAt) : "—"}
              </dd>
              {order.fulfilledAt ? (
                <dd className="mt-0.5 text-caption text-text-secondary">
                  {t("detail.snapshot.fulfilledAt")}:{" "}
                  <span className="tabular-nums">{formatDateTime(order.fulfilledAt)}</span>
                </dd>
              ) : null}
            </div>
          </dl>

          {order.fulfillmentError ? (
            <div className="rounded-lg border border-danger/30 bg-danger-bg px-3 py-2 text-xs text-danger">
              <span className="font-semibold">{t("detail.snapshot.fulfillmentError")}: </span>
              <span data-exam-content>{order.fulfillmentError}</span>
              {" · "}
              <span>
                {t("detail.snapshot.fulfillmentTries")}: {order.fulfillmentTries}
              </span>
            </div>
          ) : null}
        </div>
      </Card>

      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-5 py-4">
          <h2 className="text-base font-semibold text-text">{tLines("title")}</h2>
        </div>
        <Table
          aria-label={tLines("tableLabel")}
          columns={orderLineColumns}
          data={[...orderLines]}
          getRowId={(line) => line.id}
          className="[&_:is(th,td)]:px-3 [&_:is(th,td):first-child]:ps-5 [&_:is(th,td):last-child]:pe-5"
          empty={null}
          cards={{
              render: (line, index) => {
                const isBundleLine = line.productType === "BUNDLE";
                const hasBundleItems = isBundleLine && line.items.length > 0;
                const totalPromo = line.units.reduce((sum, u) => sum + u.promotionDiscountVnd, 0);
                const totalVoucher = line.units.reduce((sum, u) => sum + u.voucherDiscountVnd, 0);
                const countedPayment = order.payments.find(
                  (p) => p.state === "SUCCEEDED" && !p.duplicate,
                );
                const productNameId = `${linesTableId}-card-${index}-name`;
                const actionLabelId = `${linesTableId}-card-${index}-return`;
                return (
                  <ListCard
                    title={
                      <span id={productNameId} data-exam-content>
                        {line.productName}
                      </span>
                    }
                    caption={
                      <span className="tabular-nums">
                        <span className="tabular-nums" data-exam-content>
                          {line.productCode}
                        </span>
                        {line.versionNo != null ? ` · v${line.versionNo}` : ""}
                      </span>
                    }
                    tags={
                      <>
                        {isBundleLine ? <ListCardTag>{t("bundle.badge")}</ListCardTag> : null}
                        <ListCardTag>
                          {tLines("returnedProgress", {
                            returned: line.returnedUnits,
                            total: line.quantity,
                          })}
                        </ListCardTag>
                      </>
                    }
                    meta={[
                      {
                        label: tLines("colQuantity"),
                        value: formatNumber(line.quantity, locale),
                      },
                      {
                        label: tLines("colLineTotal"),
                        value: (
                          <span className="font-semibold text-text tabular-nums">
                            {formatVnd(line.lineTotalVnd, locale)}
                          </span>
                        ),
                      },
                      totalPromo > 0 && {
                        label: tLines("colPromotion"),
                        value: `\u2212${formatVnd(totalPromo, locale)}`,
                      },
                      totalVoucher > 0 && {
                        label: tLines("colVoucher"),
                        value: `\u2212${formatVnd(totalVoucher, locale)}`,
                      },
                    ]}
                  >
                    {line.unitGroups.length > 0 ? (
                      <div className="flex flex-wrap gap-x-3 gap-y-0.5 text-caption text-text-secondary tabular-nums">
                        {line.unitGroups.map((g, idx) => (
                          <span key={idx}>
                            {formatNumber(g.count, locale)} ×{" "}
                            {g.amountDueVnd === 0 ? tLines("free") : formatVnd(g.amountDueVnd, locale)}
                          </span>
                        ))}
                      </div>
                    ) : null}
                    {hasBundleItems ? (
                      <div className="relative z-1 pt-1">
                        <BundleLineExamsDisclosure items={line.items} />
                      </div>
                    ) : null}
                    {canRefund && order.state === "FULFILLED" ? (
                      <div className="relative z-1 flex flex-wrap gap-2 pt-1">
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          aria-labelledby={`${actionLabelId} ${productNameId}`}
                          onClick={() =>
                            setRefundModal({
                              mode: "LINE_RETURN",
                              lineId: line.id,
                              paymentId: countedPayment?.id,
                            })
                          }
                        >
                          <span id={actionLabelId}>{tLines("returnUnitsAction")}</span>
                        </Button>
                      </div>
                    ) : null}
                  </ListCard>
                );
              },
            }}
          />
      </Card>

      {/* Block 1B: Bundle Items */}
      {isSingleBundleOrder ? (
        <Card padding="none" className="overflow-hidden">
          <div className="border-b border-border px-5 py-4">
            <h2 className="text-base font-semibold text-text">
              {t("detail.bundleItems.title")}
            </h2>
          </div>
          {sortedBundleItems.length === 0 ? (
            <p className="px-5 py-4 text-sm text-text-secondary">
              {t("detail.bundleItems.empty")}
            </p>
          ) : (
            <Table
              aria-label={t("detail.bundleItems.title")}
              columns={bundleItemColumns}
              data={sortedBundleItems}
              getRowId={(item) => item.id}
              className="[&_:is(th,td)]:px-3 [&_:is(th,td):first-child]:ps-5 [&_:is(th,td):last-child]:pe-5"
              empty={
                <p className="px-5 py-4 text-sm text-text-secondary">
                  {t("detail.bundleItems.empty")}
                </p>
              }
              cards={{
                render: (item) => (
                  <ListCard
                    title={<span data-exam-content>{item.examName}</span>}
                    caption={
                      <span data-exam-content className="tabular-nums">
                        {item.examCode}
                      </span>
                    }
                    tags={
                      <ListCardTag>
                        {t("detail.bundleItems.versionValue", { version: item.examVersionNo })}
                      </ListCardTag>
                    }
                    meta={[
                      {
                        label: t("detail.bundleItems.position"),
                        value: formatNumber(item.position, locale),
                      },
                      {
                        label: t("detail.bundleItems.attempts"),
                        value: formatNumber(item.attemptsGranted, locale),
                      },
                    ]}
                  />
                ),
              }}
            />
          )}
        </Card>
      ) : null}

      {/* Block 2: Grants */}
      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-5 py-4">
          <h2 className="text-base font-semibold text-text">{t("detail.grants.title")}</h2>
        </div>
        {order.grants.length === 0 ? (
          <p className="px-5 py-4 text-sm text-text-secondary">{t("detail.grants.empty")}</p>
        ) : (
          <Table
            aria-label={t("detail.grants.title")}
            columns={grantColumns}
            data={order.grants}
            getRowId={(grant) => grant.grantId}
            empty={<p className="px-5 py-4 text-sm text-text-secondary">{t("detail.grants.empty")}</p>}
            cards={{
              render: (grant) => {
                const exam = grantExamByExamId.get(grant.examId);
                return (
                  <ListCard
                    title={
                      exam ? (
                        <span data-exam-content>{exam.examName}</span>
                      ) : (
                        <span className="text-text-secondary">{t("detail.grants.unknownExam")}</span>
                      )
                    }
                    caption={
                      exam?.examCode ? (
                        <span data-exam-content className="tabular-nums">
                          {exam.examCode}
                        </span>
                      ) : undefined
                    }
                    status={<GrantStateChip grant={grant} />}
                    meta={[
                      {
                        label: t("detail.grants.remaining"),
                        value: `${formatNumber(grant.attemptsLeft, locale)} / ${formatNumber(grant.attempts, locale)}`,
                      },
                      {
                        label: t("detail.grants.createdAt"),
                        value: formatDateTime(grant.grantedAt),
                      },
                      Boolean(grant.revokedAt) && {
                        label: t("detail.grants.revokedAt"),
                        value: formatDateTime(grant.revokedAt),
                      },
                    ]}
                  />
                );
              },
            }}
          />
        )}
      </Card>

      {/* Block 3A: Payments */}
      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-5 py-4">
          <h2 className="text-base font-semibold text-text">{t("detail.payments.title")}</h2>
        </div>
        {order.payments.length === 0 ? (
          <p className="px-5 py-4 text-sm text-text-secondary">{t("detail.payments.empty")}</p>
        ) : (
          <Table
            aria-label={t("detail.payments.title")}
            columns={paymentColumns}
            data={order.payments}
            getRowId={(payment) => payment.id}
            className="[&_:is(th,td)]:px-3 [&_:is(th,td):first-child]:ps-5 [&_:is(th,td):last-child]:pe-5"
            empty={
              <p className="px-5 py-4 text-sm text-text-secondary">{t("detail.payments.empty")}</p>
            }
            cards={{
              render: (payment) => {
                const showLateBtn = canRecover && payment.lateSuccessReview === "PENDING";
                const showRefundBtn = canRefund && payment.state === "SUCCEEDED";
                const bankMeta = [payment.bankCode, payment.cardType].filter(Boolean).join(" · ");
                const resolutionLabel = payment.lateSuccessReview
                  ? KNOWN_LATE_SUCCESS_RESOLUTIONS.has(payment.lateSuccessReview)
                    ? t(`lateSuccessResolutions.${payment.lateSuccessReview}`)
                    : tFallback("unknown")
                  : null;
                return (
                  <ListCard
                    title={
                      <span className="text-xs font-semibold wrap-anywhere tabular-nums">
                        #{formatAttemptSeq(payment.attemptSeq)} · {payment.lookupCode ?? t("dialogs.refund.lookupUnavailable")}
                      </span>
                    }
                    caption={
                      [
                        payment.vnpTransactionNo
                          ? `${t("detail.payments.vnpayTxnNo")}: ${payment.vnpTransactionNo}`
                          : null,
                        bankMeta || null,
                      ]
                        .filter(Boolean)
                        .join(" · ") || undefined
                    }
                    status={
                      <PaymentAttemptStateChip
                        state={payment.state}
                        lateSuccessAt={payment.lateSuccessAt}
                      />
                    }
                    tags={<PaymentClassificationChip payment={payment} />}
                    meta={[
                      {
                        label: t("detail.payments.amount"),
                        value: (
                          <span className="font-semibold text-text tabular-nums">
                            {formatVnd(payment.amountVnd, locale)}
                          </span>
                        ),
                      },
                      {
                        label: t("detail.payments.payDate"),
                        value: payment.payDate
                          ? formatVnpayPayDate(payment.payDate)
                          : "—",
                      },
                      Boolean(resolutionLabel) && {
                        label: t("detail.payments.lateSuccessResolution"),
                        value: resolutionLabel,
                      },
                    ]}
                  >
                    {showLateBtn || showRefundBtn ? (
                      <div className="relative z-1 flex flex-wrap gap-2 pt-1">
                        {showLateBtn ? (
                          <Button
                            type="button"
                            variant="outline"
                            size="sm"
                            aria-label={t("detail.actions.reviewLateSuccessAria", {
                              seq: formatAttemptSeq(payment.attemptSeq),
                              txnRef: payment.txnRef,
                            })}
                            onClick={() => setLateSuccessPaymentId(payment.id)}
                          >
                            {t("detail.actions.reviewLateSuccess")}
                          </Button>
                        ) : null}
                        {showRefundBtn ? (
                          <PaymentRefundActionButton
                            payment={payment}
                            context="row"
                            onOpen={() =>
                              setRefundModal({ mode: "AMOUNT", paymentId: payment.id })
                            }
                          />
                        ) : null}
                      </div>
                    ) : null}
                  </ListCard>
                );
              },
            }}
          />
        )}
      </Card>

      {/* Block 3B: Refund History */}
      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-5 py-4">
          <h2 className="text-base font-semibold text-text">{t("detail.refunds.title")}</h2>
        </div>
        {allRefunds.length === 0 ? (
          <p className="px-5 py-4 text-sm text-text-secondary">{t("detail.refunds.empty")}</p>
        ) : (
          <Table
            aria-label={t("detail.refunds.title")}
            columns={refundColumns}
            data={allRefunds}
            getRowId={(item) => item.refund.id}
            className="[&_:is(th,td)]:px-3 [&_:is(th,td):first-child]:ps-5 [&_:is(th,td):last-child]:pe-5"
            empty={
              <p className="px-5 py-4 text-sm text-text-secondary">{t("detail.refunds.empty")}</p>
            }
            cards={{
              render: ({ refund, payment }) => {
                const kindLabel = KNOWN_REFUND_KINDS.has(refund.kind)
                  ? t(`refundKinds.${refund.kind}`)
                  : tFallback("unknown");
                const canQueryRefund =
                  canRefund &&
                  refund.kind === "API" &&
                  (refund.state === "UNKNOWN" || refund.state === "PROCESSING");
                return (
                  <ListCard
                    title={
                      <span className="text-xs font-semibold wrap-anywhere tabular-nums">
                        {refund.paymentTxnRef}
                      </span>
                    }
                    caption={
                      refund.externalRef
                        ? `${kindLabel} · ${refund.externalRef}`
                        : kindLabel
                    }
                    status={<RefundRowStateChip state={refund.state} />}
                    meta={[
                      {
                        label: t("detail.refunds.amount"),
                        value: (
                          <span className="font-semibold text-text tabular-nums">
                            {formatVnd(refund.amountVnd, locale)}
                          </span>
                        ),
                      },
                      {
                        label: t("detail.refunds.createdAt"),
                        value: formatDateTime(refund.requestedAt),
                      },
                    ]}
                  >
                    <div className="flex flex-col gap-1 text-xs">
                      <p className="wrap-anywhere text-text" data-exam-content>
                        {refund.reason}
                      </p>
                      {refund.gatewayMessage ? (
                        <p
                          className={cn("wrap-anywhere", refundGatewayMessageClass(refund.state))}
                          data-exam-content
                        >
                          {refund.gatewayMessage}
                        </p>
                      ) : null}
                      {refund.markFailedReason ? (
                        <p className="text-text-secondary wrap-anywhere" data-exam-content>
                          {refund.markFailedReason}
                        </p>
                      ) : null}
                    </div>
                    {refund.kind === "API" && refund.state === "FAILED" && refund.requiresReconciliation && refund.reversal?.originalRefundId === refund.id ? <OriginalRefundDisclosure refund={refund} /> : canQueryRefund ? (
                      <div className="relative z-1 flex flex-wrap gap-2 pt-1">
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          aria-label={t("detail.actions.queryRefundAria", {
                            seq: formatAttemptSeq(payment.attemptSeq),
                            txnRef: payment.txnRef,
                          })}
                          onClick={() =>
                            setRefundModal({ mode: "AMOUNT", paymentId: payment.id })
                          }
                        >
                          {t("detail.actions.queryRefund")}
                        </Button>
                      </div>
                    ) : null}
                  </ListCard>
                );
              },
            }}
          />
        )}
      </Card>

      {/* Block 3C: Line Return Requests */}
      <LineReturnPanel
        orderCode={order.code}
        orderState={order.state}
        lines={orderLines}
        canRefund={canRefund}
        onRecordManualRefund={(lineReturn: LineReturnView) => {
          const matchingPayment =
            (lineReturn.decisionId
              ? order.payments.find((p) =>
                  p.refunds.some((r) => r.decisionId === lineReturn.decisionId),
                )
              : undefined) ??
            order.payments.find((p) => p.state === "SUCCEEDED" && !p.duplicate) ??
            primaryRefundCandidate;
          if (!matchingPayment) return;
          setRefundModal({
            mode: "AMOUNT",
            paymentId: matchingPayment.id,
            decisionId: lineReturn.decisionId ?? undefined,
          });
        }}
      />

      {canRefund && creditConfirmationRefunds.map(({ refund, payment }, index) => (
        <RefundCreditConfirmation
          key={refund.id}
          orderId={refund.orderId}
          paymentId={payment.id}
          decisionId={refund.decisionId}
          refundId={refund.id}
          refundLabel={formatCreditRefundLabel({
            refund,
            index: index + 1,
            total: creditConfirmationRefunds.length,
            locale,
          })}
        />
      ))}

      {/* Block 4: Order History & Audit Log Timeline */}
      <Card className="p-5">
        <h2 className="text-base font-semibold text-text">{t("detail.history.title")}</h2>
        {timelineEntries.length === 0 ? (
          <p className="mt-3 text-sm text-text-secondary">{t("detail.history.empty")}</p>
        ) : (
          <ol className="mt-4 flex flex-col">
            {timelineEntries.map((entry) => (
              <li
                key={entry.id}
                className="grid grid-cols-[1.25rem_minmax(0,1fr)] gap-x-3 sm:grid-cols-[9rem_1.25rem_minmax(0,1fr)]"
              >
                <time
                  dateTime={entry.at}
                  className="hidden py-2 text-caption whitespace-nowrap text-text-secondary tabular-nums sm:block"
                >
                  {formatDateTime(entry.at)}
                </time>
                <span aria-hidden="true" className="relative flex justify-center">
                  <span className="absolute inset-y-0 w-px bg-border" />
                  <span
                    className={cn(
                      "relative mt-3 size-2.5 shrink-0 rounded-full border-2 border-surface ring-1",
                      entry.dotClass,
                    )}
                  />
                </span>
                <div className="flex min-w-0 flex-col gap-1 py-2 pb-4">
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                    <span className="text-sm font-semibold text-text">{entry.actionLabel}</span>
                    <ListCardTag>
                      {entry.source === "ORDER"
                        ? t("detail.history.sourceOrder")
                        : t("detail.history.sourceAudit")}
                    </ListCardTag>
                  </div>
                  <div className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-caption text-text-secondary">
                    <time dateTime={entry.at} className="tabular-nums sm:hidden">
                      {formatDateTime(entry.at)}
                    </time>
                    <span data-exam-content={entry.actorIsRawUsername || undefined}>
                      {entry.actorLabel}
                    </span>
                  </div>
                  {entry.localizedReason ? (
                    <p className="text-xs text-text-secondary">{entry.localizedReason}</p>
                  ) : null}
                  {entry.rawReason ? (
                    <p className="text-xs wrap-anywhere text-text-secondary" data-exam-content>
                      {entry.rawReason}
                    </p>
                  ) : null}
                </div>
              </li>
            ))}
          </ol>
        )}
      </Card>

      {canRecover && showContinueFulfill ? (
        <ContinueFulfillDialog
          open={fulfillOpen}
          onOpenChange={setFulfillOpen}
          order={order}
        />
      ) : null}

      {canRecover && (order.needsReview || resolveReviewOpen) ? (
        <ResolveReviewDialog
          open={resolveReviewOpen}
          onOpenChange={setResolveReviewOpen}
          order={order}
          reviewReasonLabel={reviewReasonFormatted}
          reviewReasonIsRaw={reviewReasonIsRaw}
        />
      ) : null}

      {canRecover && activeLateSuccessPayment ? (
        <LateSuccessDialog
          open={Boolean(activeLateSuccessPayment)}
          onOpenChange={(next) => {
            if (!next) setLateSuccessPaymentId(null);
          }}
          order={order}
          payment={activeLateSuccessPayment}
        />
      ) : null}

      {canRefund && refundModal ? (
        <RefundDialog
          open
          onOpenChange={(next) => {
            if (!next) setRefundModal(null);
          }}
          order={order}
          payment={activeRefundPayment}
          initialMode={refundModal.mode as RefundDialogMode}
          initialLineId={refundModal.mode === "LINE_RETURN" ? refundModal.lineId : undefined}
          initialDecisionId={refundModal.mode === "AMOUNT" ? refundModal.decisionId : undefined}
        />
      ) : null}
    </div>
  );
}

function BundleLineExamsDisclosure({ items }: { items: readonly OrderItemView[] }) {
  const tLines = useTranslations("orders.lines");
  const [expanded, setExpanded] = useState(false);

  return (
    <div className="mt-1 flex flex-col gap-1.5">
      <button
        type="button"
        aria-expanded={expanded}
        onClick={() => setExpanded((prev) => !prev)}
        className={cn(
          "inline-flex w-fit items-center gap-1 rounded text-caption font-medium text-primary-text hover:underline",
          focusRing,
        )}
      >
        <CollapsibleChevron open={expanded} className="h-3.5 w-3.5" />
        <span>
          {expanded
            ? tLines("collapseBundleExams", { count: items.length })
            : tLines("expandBundleExams", { count: items.length })}
        </span>
      </button>
      {expanded ? (
        <ul className="flex flex-col gap-1 rounded-md border border-border bg-subtle px-3 py-2 text-xs">
          {items.map((item) => (
            <li key={item.id} className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-text">
                <span data-exam-content>{item.examName}</span>{" "}
                <span className="text-text-secondary tabular-nums" data-exam-content>
                  ({item.examCode} · v{item.examVersionNo})
                </span>
              </span>
              <span className="text-text-secondary tabular-nums">
                {tLines("bundleExamAttempts", { count: item.attemptsGranted })}
              </span>
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

function PaymentRefundActionButton({
  payment,
  onOpen,
  context,
}: {
  payment: PaymentDetailView;
  onOpen: () => void;
  context: "header" | "row";
}) {
  const t = useTranslations("orders.detail.actions");
  const size = context === "header" ? undefined : "sm";
  const hasActiveRefund = payment.refunds.some(
    (r) => r.state === "UNKNOWN" || r.state === "PROCESSING",
  );
  const ariaLabel = t("refundAria", {
    seq: formatAttemptSeq(payment.attemptSeq),
    txnRef: payment.txnRef,
  });

  if (hasActiveRefund) {
    const reasonId = `refund-lock-${context}-${payment.id}`;
    return (
      <div className="inline-flex flex-wrap items-center justify-end gap-2">
        <Button
          type="button"
          variant="outline"
          size={size}
          disabled
          aria-label={ariaLabel}
          aria-describedby={reasonId}
        >
          {t("refund")}
        </Button>
        <span id={reasonId} className="text-caption text-text-secondary">
          {t("refundPendingTooltip")}
        </span>
      </div>
    );
  }

  if (payment.refundableAmountVnd <= 0) {
    return null;
  }

  return (
    <Button type="button" variant="outline" size={size} aria-label={ariaLabel} onClick={onOpen}>
      {t("refund")}
    </Button>
  );
}

// Keep unused type export silenced if any
export type { AdminOrderDetailResponse };
