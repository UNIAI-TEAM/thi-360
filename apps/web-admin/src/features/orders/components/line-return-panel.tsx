"use client";

import { AlertCircle } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { type ComponentProps, useCallback, useMemo, useState } from "react";

import {
  Button,
  Card,
  ConfirmDialog,
  EmptyState,
  ListCard,
  Skeleton,
  Table,
  formatDateTime,
  notify,
} from "@thi360/ui";

import { resolveOrderErrorMessage } from "../errors";
import { formatVnd } from "../format";
import {
  useCancelLineReturnMutation,
  useRestoreLineReturnAttemptsMutation,
} from "../queries";
import type { AdminOrderLineView, LineReturnView, OrderState } from "../types";
import { LineReturnStateChip } from "./order-status-chips";

interface LineReturnRow {
  lineReturn: LineReturnView;
  line: AdminOrderLineView;
}

type PendingAction =
  | { kind: "cancel"; row: LineReturnRow }
  | { kind: "restore"; row: LineReturnRow }
  | { kind: "manual"; row: LineReturnRow };

export interface LineReturnPanelProps {
  orderCode: string;
  orderState: OrderState;
  lines: readonly AdminOrderLineView[];
  canRefund: boolean;
  onRecordManualRefund?: (lineReturn: LineReturnView, line: AdminOrderLineView) => void;
  isLoading?: boolean;
  isError?: boolean;
  error?: unknown;
  onRetry?: () => void;
}

function formatOrdinals(ordinals: readonly number[]): string {
  return ordinals.map((n) => `#${n}`).join(", ");
}

export function LineReturnPanel({
  orderCode,
  orderState,
  lines,
  canRefund,
  onRecordManualRefund,
  isLoading = false,
  isError = false,
  error,
  onRetry,
}: LineReturnPanelProps) {
  const tLines = useTranslations("orders.lines");
  const tDialog = useTranslations("orders.dialogs.lineReturn");
  const tErrors = useTranslations("orders.errors");
  const tDetail = useTranslations("orders.detail");
  const locale = useLocale();

  const cancelMutation = useCancelLineReturnMutation(orderCode);
  const restoreMutation = useRestoreLineReturnAttemptsMutation(orderCode);

  const [pendingAction, setPendingAction] = useState<PendingAction | null>(null);
  const [actionError, setActionError] = useState<unknown>(null);

  const rows = useMemo<LineReturnRow[]>(() => {
    const items: LineReturnRow[] = [];
    for (const line of lines) {
      for (const lineReturn of line.returns ?? []) {
        items.push({ lineReturn, line });
      }
    }
    items.sort((a, b) => Date.parse(b.lineReturn.createdAt) - Date.parse(a.lineReturn.createdAt));
    return items;
  }, [lines]);

  const isMutating = cancelMutation.isPending || restoreMutation.isPending;

  const openAction = useCallback((action: PendingAction) => {
    setActionError(null);
    setPendingAction(action);
  }, []);

  const closeAction = (nextOpen: boolean) => {
    if (!nextOpen && !isMutating) {
      setPendingAction(null);
      setActionError(null);
    }
  };

  const handleConfirm = async (reason: string) => {
    if (!pendingAction || isMutating) return;
    setActionError(null);
    if (pendingAction.kind === "manual") {
      const { lineReturn, line } = pendingAction.row;
      setPendingAction(null);
      onRecordManualRefund?.(lineReturn, line);
      return;
    }
    try {
      if (pendingAction.kind === "cancel") {
        await cancelMutation.mutateAsync({
          returnId: pendingAction.row.lineReturn.id,
          body: { reason },
        });
        notify.success(tDialog("cancelSuccessToast"));
      } else {
        await restoreMutation.mutateAsync({
          returnId: pendingAction.row.lineReturn.id,
          body: { reason },
        });
        notify.success(tDialog("restoreSuccessToast"));
      }
      setPendingAction(null);
    } catch (err) {
      setActionError(err);
    }
  };

  const renderActions = useCallback(
    (row: LineReturnRow) => {
      if (!canRefund) return null;
      const { lineReturn, line } = row;
      const canManualAndCancel = lineReturn.state === "WAITING_MANUAL";
      const canRestore =
        lineReturn.state === "REVERSED" &&
        !lineReturn.attemptsRestoredAt &&
        orderState !== "REFUNDED";

      if (!canManualAndCancel && !canRestore) return null;

      return (
        <div className="relative z-1 flex flex-wrap justify-end gap-2">
          {canManualAndCancel ? (
            <>
              <Button
                type="button"
                variant="outline"
                size="sm"
                aria-label={tLines("actions.recordManualAria", { product: line.productName })}
                onClick={() => openAction({ kind: "manual", row })}
              >
                {tLines("actions.recordManual")}
              </Button>
              <Button
                type="button"
                variant="danger"
                size="sm"
                aria-label={tLines("actions.cancelReturnAria", { product: line.productName })}
                onClick={() => openAction({ kind: "cancel", row })}
              >
                {tLines("actions.cancelReturn")}
              </Button>
            </>
          ) : null}
          {canRestore ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              aria-label={tLines("actions.restoreAttemptsAria", { product: line.productName })}
              onClick={() => openAction({ kind: "restore", row })}
            >
              {tLines("actions.restoreAttempts")}
            </Button>
          ) : null}
        </div>
      );
    },
    [canRefund, openAction, orderState, tLines],
  );

  const columns: ComponentProps<typeof Table<LineReturnRow>>["columns"] = useMemo(
    () => [
      {
        id: "line",
        header: tLines("returnsColLine"),
        cell: ({ row }) => (
          <div className="flex min-w-36 flex-col gap-0.5">
            <span className="text-sm font-medium text-text" data-exam-content>
              {row.original.line.productName}
            </span>
            <span className="text-caption text-text-secondary tabular-nums" data-exam-content>
              {row.original.line.productCode}
            </span>
          </div>
        ),
      },
      {
        id: "units",
        header: tLines("returnsColUnits"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-sm text-text tabular-nums">
            {tLines("returnOrdinals", {
              ordinals: formatOrdinals(row.original.lineReturn.ordinals),
            })}
          </span>
        ),
      },
      {
        id: "amount",
        header: () => <span className="block text-right">{tLines("returnsColAmount")}</span>,
        cell: ({ row }) => (
          <div className="text-right font-semibold whitespace-nowrap text-text tabular-nums">
            {formatVnd(row.original.lineReturn.amountVnd, locale)}
          </div>
        ),
      },
      {
        id: "status",
        header: tLines("returnsColStatus"),
        cell: ({ row }) => (
          <div className="flex flex-col gap-1">
            <LineReturnStateChip state={row.original.lineReturn.state} />
            {row.original.lineReturn.attemptsRestoredAt ? (
              <span className="text-caption text-text-secondary tabular-nums">
                {tLines("restoredAt", {
                  date: formatDateTime(row.original.lineReturn.attemptsRestoredAt),
                })}
              </span>
            ) : null}
          </div>
        ),
      },
      {
        id: "createdAt",
        header: tLines("returnsColCreatedAt"),
        cell: ({ row }) => (
          <span className="text-caption whitespace-nowrap text-text-secondary tabular-nums">
            {formatDateTime(row.original.lineReturn.createdAt)}
          </span>
        ),
      },
      {
        id: "action",
        header: () => <span className="block text-right">{tLines("returnsColAction")}</span>,
        cell: ({ row }) => {
          const controls = renderActions(row.original);
          if (!controls) {
            return <span className="block text-right text-xs text-text-secondary">—</span>;
          }
          return controls;
        },
      },
    ],
    [locale, renderActions, tLines],
  );

  const actionErrorMessage = actionError
    ? resolveOrderErrorMessage(actionError, tErrors)
    : undefined;

  return (
    <Card padding="none" className="overflow-hidden">
      <div className="border-b border-border px-5 py-4">
        <h2 className="text-base font-semibold text-text">{tLines("returnsTitle")}</h2>
      </div>

      {isLoading ? (
        <div
          className="flex flex-col gap-3 p-5"
          aria-busy="true"
          aria-label={tLines("returnsLoading")}
        >
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : isError ? (
        <div className="p-5">
          <EmptyState
            headingLevel={3}
            icon={<AlertCircle className="h-6 w-6" />}
            title={tLines("returnsErrorTitle")}
            description={resolveOrderErrorMessage(error, tErrors)}
            action={
              onRetry ? (
                <Button type="button" variant="secondary" size="sm" onClick={onRetry}>
                  {tDetail("retry")}
                </Button>
              ) : undefined
            }
          />
        </div>
      ) : rows.length === 0 ? (
        <p className="px-5 py-4 text-sm text-text-secondary">{tLines("returnsEmpty")}</p>
      ) : (
        <Table
          aria-label={tLines("returnsTableLabel")}
          columns={columns}
          data={rows}
          getRowId={(item) => item.lineReturn.id}
          className="[&_:is(th,td)]:px-3 [&_:is(th,td):first-child]:ps-5 [&_:is(th,td):last-child]:pe-5"
          empty={<p className="px-5 py-4 text-sm text-text-secondary">{tLines("returnsEmpty")}</p>}
          cards={{
            render: (row) => {
              const controls = renderActions(row);
              return (
                <ListCard
                  title={<span data-exam-content>{row.line.productName}</span>}
                  caption={
                    <span className="tabular-nums" data-exam-content>
                      {row.line.productCode} ·{" "}
                      {tLines("returnOrdinals", {
                        ordinals: formatOrdinals(row.lineReturn.ordinals),
                      })}
                    </span>
                  }
                  status={<LineReturnStateChip state={row.lineReturn.state} />}
                  meta={[
                    {
                      label: tLines("returnsColAmount"),
                      value: (
                        <span className="font-semibold text-text tabular-nums">
                          {formatVnd(row.lineReturn.amountVnd, locale)}
                        </span>
                      ),
                    },
                    {
                      label: tLines("returnsColCreatedAt"),
                      value: formatDateTime(row.lineReturn.createdAt),
                    },
                  ]}
                >
                  {row.lineReturn.attemptsRestoredAt ? (
                    <p className="text-caption text-text-secondary tabular-nums">
                      {tLines("restoredAt", {
                        date: formatDateTime(row.lineReturn.attemptsRestoredAt),
                      })}
                    </p>
                  ) : null}
                  {controls ? <div className="pt-1">{controls}</div> : null}
                </ListCard>
              );
            },
          }}
        />
      )}

      {pendingAction?.kind === "cancel" ? (
        <ConfirmDialog
          open
          onOpenChange={closeAction}
          title={tDialog("cancelDialogTitle")}
          description={tDialog("cancelDialogDescription", {
            product: pendingAction.row.line.productName,
            amount: formatVnd(pendingAction.row.lineReturn.amountVnd, locale),
          })}
          confirmLabel={tDialog("cancelDialogConfirm")}
          reasonLabel={tDialog("cancelDialogReasonLabel")}
          requireReason
          tone="danger"
          loading={cancelMutation.isPending}
          error={actionErrorMessage}
          onConfirm={(reason) => void handleConfirm(reason)}
        />
      ) : null}

      {pendingAction?.kind === "restore" ? (
        <ConfirmDialog
          open
          onOpenChange={closeAction}
          title={tDialog("restoreDialogTitle")}
          description={tDialog("restoreDialogDescription", {
            product: pendingAction.row.line.productName,
            amount: formatVnd(pendingAction.row.lineReturn.amountVnd, locale),
          })}
          confirmLabel={tDialog("restoreDialogConfirm")}
          reasonLabel={tDialog("restoreDialogReasonLabel")}
          requireReason
          tone="primary"
          loading={restoreMutation.isPending}
          error={actionErrorMessage}
          onConfirm={(reason) => void handleConfirm(reason)}
        />
      ) : null}

      {pendingAction?.kind === "manual" ? (
        <ConfirmDialog
          open
          onOpenChange={closeAction}
          title={tDialog("manualDialogTitle")}
          description={tDialog("manualDialogDescription", {
            product: pendingAction.row.line.productName,
            amount: formatVnd(pendingAction.row.lineReturn.amountVnd, locale),
          })}
          confirmLabel={tDialog("manualDialogConfirm")}
          tone="primary"
          onConfirm={() => void handleConfirm("")}
        />
      ) : null}
    </Card>
  );
}
