"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  ConfirmDialog,
  DateField,
  FormField,
  Input,
  StatusChip,
  formatDateTime,
  formatDisplayDateFromIso,
  getVietnamTodayIso,
} from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useState, type FormEvent } from "react";
import {
  confirmRefundCredit,
  readRefundCredit,
  type ConfirmRefundCreditPayload,
  type CreditPath,
} from "../credit-api";
import { OrderApiError } from "../errors";

const DOCUMENT_ID_PATTERN = /^(?=.*[A-Za-z0-9])[A-Za-z0-9._/-]{1,128}$/;
const hidden = (e: unknown) => e instanceof OrderApiError && [401, 403, 404].includes(e.status);

function toVietnamIsoDate(isoTimestamp: string | null | undefined): string | undefined {
  if (!isoTimestamp) return undefined;
  const date = new Date(isoTimestamp);
  if (Number.isNaN(date.getTime())) return undefined;
  return new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Ho_Chi_Minh",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(date);
}

function statusChipTone(status: string | undefined): "success" | "warning" | "danger" | "neutral" {
  switch (status) {
    case "VERIFIED":
      return "success";
    case "RECONCILIATION_REQUIRED":
      return "danger";
    case "AWAITING_CREDIT":
    case "DUE_UNCONFIRMED":
      return "warning";
    default:
      return "neutral";
  }
}

interface RefundCreditConfirmationProps {
  readonly orderId: string;
  readonly paymentId: string;
  readonly decisionId: string;
  readonly refundId: string;
  readonly refundLabel?: string;
}

export function RefundCreditConfirmation({
  orderId,
  paymentId,
  decisionId,
  refundId,
  refundLabel,
}: RefundCreditConfirmationProps) {
  const t = useTranslations("orders.credit");
  const [open, setOpen] = useState(false);
  const heading = refundLabel ? t("title", { label: refundLabel }) : t("titleSimple");
  return (
    <details
      className="rounded-xl border border-border bg-surface p-4 sm:p-5"
      onToggle={(e) => setOpen(e.currentTarget.open)}
    >
      <summary className="cursor-pointer break-words font-semibold text-text">{heading}</summary>
      {open && (
        <CreditDetail path={{ order: orderId, payment: paymentId, decision: decisionId, refund: refundId }} />
      )}
    </details>
  );
}

function CreditDetail({ path }: { path: CreditPath }) {
  const t = useTranslations("orders.credit");
  const client = useQueryClient();
  const key = ["orders", "refund-credit", path.order, path.payment, path.decision, path.refund] as const;

  const [documentId, setDocumentId] = useState("");
  const [effectiveDate, setEffectiveDate] = useState("");
  const [documentError, setDocumentError] = useState<string | undefined>();
  const [dateFieldError, setDateFieldError] = useState<string | null>(null);
  const [dateTouched, setDateTouched] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [dialogError, setDialogError] = useState<string | undefined>();
  const [conflictNotice, setConflictNotice] = useState<string | undefined>();

  const query = useQuery({
    queryKey: key,
    queryFn: ({ signal }) => readRefundCredit(path, signal),
    gcTime: 0,
    staleTime: 0,
    retry: false,
    refetchOnMount: "always",
    refetchOnWindowFocus: false,
  });

  const save = useMutation({
    mutationFn: (payload: ConfirmRefundCreditPayload) => confirmRefundCredit(path, payload),
    retry: false,
    onSuccess: (result) => {
      client.setQueryData(key, result);
      setDocumentId("");
      setEffectiveDate("");
      setDocumentError(undefined);
      setDateFieldError(null);
      setDateTouched(false);
      setDialogError(undefined);
      setConflictNotice(undefined);
      setConfirmOpen(false);
    },
    onError: (err) => {
      if (hidden(err)) {
        setConfirmOpen(false);
        return;
      }
      const isAlreadyVerified =
        err instanceof OrderApiError && err.code === "REFUND_CREDIT_ALREADY_VERIFIED";
      if (err instanceof OrderApiError) {
        if (isAlreadyVerified) {
          setDialogError(t("alreadyVerified"));
        } else if (err.code === "REFUND_CREDIT_DATE_OUT_OF_RANGE") {
          setDialogError(t("dateOutOfRange"));
        } else if (err.code === "REFUND_CREDIT_DOCUMENT_INVALID") {
          setDialogError(t("documentInvalid"));
        } else {
          setDialogError(t("saveError"));
        }
      } else {
        setDialogError(t("saveError"));
      }
      void query.refetch().then((refreshed) => {
        if (refreshed.data && !refreshed.data.canConfirm) {
          setConfirmOpen(false);
          setDialogError(undefined);
          setConflictNotice(isAlreadyVerified ? t("alreadyVerifiedSynced") : t("saveError"));
        }
      });
    },
  });

  if (hidden(query.error) || hidden(save.error)) {
    return (
      <p role="status" className="mt-3 text-body text-text-secondary">
        {t("unavailable")}
      </p>
    );
  }
  if (query.isError) {
    return (
      <div role="alert" className="mt-3 flex flex-wrap items-center gap-3 text-body text-danger">
        <span>{t("loadError")}</span>
        <Button type="button" variant="secondary" size="sm" onClick={() => void query.refetch()}>
          {t("reload")}
        </Button>
      </div>
    );
  }
  if (!query.data) {
    return (
      <p role="status" className="mt-3 text-body text-text-secondary">
        {t("loading")}
      </p>
    );
  }

  const summary = query.data;
  const approvedDateVn = toVietnamIsoDate(summary.approvedAt);
  const todayVn = getVietnamTodayIso();
  const when = (v: string | null | undefined) => (v ? formatDateTime(v) : t("unknown"));
  const statusLabel = summary.status ? t(`states.${summary.status}`) : t("unknown");

  const currentDateError =
    dateFieldError ??
    (!effectiveDate
      ? t("dateRequired")
      : (approvedDateVn && effectiveDate < approvedDateVn) || effectiveDate > todayVn
        ? t("dateOutOfRange")
        : undefined);
  const visibleDateError = dateTouched ? currentDateError : undefined;

  function validateForm(): ConfirmRefundCreditPayload | null {
    const trimmedDoc = documentId.trim();
    let nextDocError: string | undefined;
    if (!trimmedDoc) {
      nextDocError = t("documentRequired");
    } else if (!DOCUMENT_ID_PATTERN.test(trimmedDoc)) {
      nextDocError = t("documentInvalid");
    }

    setDocumentError(nextDocError);
    setDateTouched(true);
    if (nextDocError || currentDateError) return null;
    return { documentId: trimmedDoc, effectiveDate };
  }

  function handleSubmit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!summary.canConfirm || save.isPending) return;
    if (validateForm()) {
      setConflictNotice(undefined);
      setDialogError(undefined);
      setConfirmOpen(true);
    }
  }

  const verification = summary.verification;
  const verifierDisplay = verification?.verifierName?.trim() || t("verifierFallback");
  const trimmedDocument = documentId.trim();

  return (
    <div className="mt-4 grid gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <StatusChip tone={statusChipTone(summary.status)} role="status">
          {statusLabel}
        </StatusChip>
      </div>

      {conflictNotice && (
        <p
          role="alert"
          className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
        >
          {conflictNotice}
        </p>
      )}

      <dl className="grid grid-cols-1 gap-3 text-body sm:grid-cols-2">
        <div className="min-w-0">
          <dt className="text-caption text-text-secondary">{t("approvedAt")}</dt>
          <dd className="text-text tabular-nums">{when(summary.approvedAt)}</dd>
        </div>
        <div className="min-w-0">
          <dt className="text-caption text-text-secondary">{t("dueAt")}</dt>
          <dd className="text-text tabular-nums">{when(summary.dueAt)}</dd>
        </div>
        <div className="min-w-0">
          <dt className="text-caption text-text-secondary">{t("recordedAt")}</dt>
          <dd className="text-text tabular-nums">{when(summary.recordedAt)}</dd>
        </div>
        {verification && (
          <>
            <div className="min-w-0">
              <dt className="text-caption text-text-secondary">{t("effectiveDate")}</dt>
              <dd className="text-text tabular-nums">
                {verification.effectiveDate
                  ? formatDisplayDateFromIso(verification.effectiveDate)
                  : t("unknown")}
              </dd>
            </div>
            <div className="min-w-0">
              <dt className="text-caption text-text-secondary">{t("verifiedAt")}</dt>
              <dd className="text-text tabular-nums">{when(verification.verifiedAt)}</dd>
            </div>
            <div className="min-w-0">
              <dt className="text-caption text-text-secondary">{t("document")}</dt>
              <dd className="break-words font-medium text-text">{verification.documentId}</dd>
            </div>
            <div className="min-w-0">
              <dt className="text-caption text-text-secondary">{t("verifier")}</dt>
              <dd className="break-words text-text">{verifierDisplay}</dd>
            </div>
          </>
        )}
      </dl>

      {!summary.canConfirm && !verification && summary.status !== "RECONCILIATION_REQUIRED" && (
        <p className="text-body text-text-secondary">{t("notReady")}</p>
      )}

      {summary.canConfirm && (
        <form onSubmit={handleSubmit} noValidate className="grid gap-4 rounded-lg border border-border bg-subtle/40 p-4">
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <FormField
              label={t("document")}
              hint={t("documentHint")}
              required
              error={documentError}
            >
              {(field) => (
                <Input
                  {...field}
                  value={documentId}
                  maxLength={128}
                  placeholder={t("documentPlaceholder")}
                  autoComplete="off"
                  aria-invalid={Boolean(documentError)}
                  onChange={(e) => {
                    setDocumentId(e.target.value);
                    if (documentError) setDocumentError(undefined);
                  }}
                />
              )}
            </FormField>

            <FormField
              label={t("effectiveDate")}
              hint={t("dateHint")}
              required
              error={visibleDateError}
            >
              {(field) => (
                <DateField
                  {...field}
                  value={effectiveDate}
                  min={approvedDateVn}
                  max={todayVn}
                  hideInlineError
                  onValidityChange={setDateFieldError}
                  onBlur={() => {
                    if (dateFieldError) setDateTouched(true);
                  }}
                  onChange={setEffectiveDate}
                />
              )}
            </FormField>
          </div>

          <div>
            <Button type="submit" disabled={save.isPending}>
              {t("confirm")}
            </Button>
          </div>
        </form>
      )}

      <ConfirmDialog
        open={confirmOpen && Boolean(summary.canConfirm)}
        onOpenChange={(next) => {
          if (!next && !save.isPending) {
            setConfirmOpen(false);
            setDialogError(undefined);
          }
        }}
        tone="primary"
        title={t("confirmTitle")}
        description={t("confirmDescription")}
        confirmLabel={t("confirmButton")}
        loading={save.isPending}
        error={dialogError}
        details={
          <dl className="grid gap-2 rounded-lg border border-border bg-subtle/60 p-3 text-body">
            <div className="flex flex-wrap justify-between gap-2">
              <dt className="text-text-secondary">{t("document")}</dt>
              <dd className="break-words font-medium text-text">{trimmedDocument}</dd>
            </div>
            <div className="flex flex-wrap justify-between gap-2">
              <dt className="text-text-secondary">{t("effectiveDate")}</dt>
              <dd className="font-medium text-text tabular-nums">
                {effectiveDate ? formatDisplayDateFromIso(effectiveDate) : "—"}
              </dd>
            </div>
          </dl>
        }
        onConfirm={() => {
          if (save.isPending || !summary.canConfirm) return;
          setDialogError(undefined);
          save.mutate({ documentId: trimmedDocument, effectiveDate });
        }}
      />
    </div>
  );
}
