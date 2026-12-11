"use client";

import { useQueryClient } from "@tanstack/react-query";
import { AlertCircle } from "lucide-react";
import { useTranslations } from "next-intl";
import { type FormEvent, useRef, useState } from "react";

import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
  Input,
  Textarea,
  notify,
} from "@thi360/ui";

import { orderErrorCode, orderFieldErrors, resolveOrderErrorMessage } from "../errors";
import { orderKeys } from "../keys";
import { useResolveOrderReviewMutation } from "../queries";
import type { AdminOrderDetailResponse } from "../types";

type SubmitErrorState =
  | { kind: "key"; key: "alreadyResolvedError" }
  | { kind: "api"; error: unknown };

export interface ResolveReviewDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  order: AdminOrderDetailResponse;
  reviewReasonLabel?: string | null;
  reviewReasonIsRaw?: boolean;
}

function ResolveReviewDialogBody({
  order,
  reviewReasonLabel,
  reviewReasonIsRaw,
  onClose,
  onBusyChange,
}: {
  order: AdminOrderDetailResponse;
  reviewReasonLabel?: string | null;
  reviewReasonIsRaw?: boolean;
  onClose: () => void;
  onBusyChange: (busy: boolean) => void;
}) {
  const t = useTranslations("orders.dialogs.resolveReview");
  const tDialogs = useTranslations("orders.dialogs");
  const tErrors = useTranslations("orders.errors");
  const queryClient = useQueryClient();

  const isAlreadyCleared = !order.needsReview;

  const [evidenceRef, setEvidenceRef] = useState("");
  const [reason, setReason] = useState("");
  const [evidenceErrorKey, setEvidenceErrorKey] = useState<"evidenceRequired" | null>(null);
  const [reasonErrorKey, setReasonErrorKey] = useState<"reasonRequired" | null>(null);
  const [submitError, setSubmitError] = useState<SubmitErrorState | null>(null);

  const evidenceInputRef = useRef<HTMLInputElement>(null);
  const reasonInputRef = useRef<HTMLTextAreaElement>(null);
  const submittingRef = useRef(false);

  const mutation = useResolveOrderReviewMutation(order.code);

  const evidenceError = evidenceErrorKey ? t(evidenceErrorKey) : undefined;
  const reasonError = reasonErrorKey ? t(reasonErrorKey) : undefined;
  const submitErrorMessage = submitError
    ? submitError.kind === "key"
      ? t(submitError.key)
      : resolveOrderErrorMessage(submitError.error, tErrors)
    : undefined;

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (isAlreadyCleared || submittingRef.current || mutation.isPending) return;

    const trimmedEvidence = evidenceRef.trim();
    const trimmedReason = reason.trim();

    if (!trimmedEvidence) {
      setEvidenceErrorKey("evidenceRequired");
      evidenceInputRef.current?.focus();
      return;
    }
    if (!trimmedReason) {
      setReasonErrorKey("reasonRequired");
      reasonInputRef.current?.focus();
      return;
    }

    setEvidenceErrorKey(null);
    setReasonErrorKey(null);
    setSubmitError(null);
    submittingRef.current = true;
    onBusyChange(true);

    try {
      await mutation.mutateAsync({
        evidenceRef: trimmedEvidence,
        reason: trimmedReason,
      });
      notify.success(t("successToast", { code: order.code }));
      onClose();
    } catch (error) {
      const code = orderErrorCode(error);
      if (code === "ORDER_REVIEW_NOT_FLAGGED") {
        setSubmitError({ kind: "key", key: "alreadyResolvedError" });
        void queryClient.invalidateQueries({ queryKey: orderKeys.detail(order.code) });
        void queryClient.invalidateQueries({ queryKey: orderKeys.lists() });
        void queryClient.invalidateQueries({ queryKey: orderKeys.attention() });
      } else {
        const fields = orderFieldErrors(error);
        let focused = false;
        if (fields.some((f) => f.field === "evidenceRef")) {
          setEvidenceErrorKey("evidenceRequired");
          evidenceInputRef.current?.focus();
          focused = true;
        }
        if (fields.some((f) => f.field === "reason")) {
          setReasonErrorKey("reasonRequired");
          if (!focused) reasonInputRef.current?.focus();
        }
        setSubmitError({ kind: "api", error });
      }
    } finally {
      submittingRef.current = false;
      onBusyChange(false);
    }
  };

  return (
    <form onSubmit={(e) => void handleSubmit(e)} noValidate className="flex flex-col gap-4">
      <DialogHeader>
        <DialogTitle>{t("title")}</DialogTitle>
        <DialogDescription>{t("description", { code: order.code })}</DialogDescription>
      </DialogHeader>

      {reviewReasonLabel ? (
        <div
          className="rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-sm font-medium wrap-anywhere text-text"
          data-exam-content={reviewReasonIsRaw || undefined}
        >
          {t("currentReasonLabel", { reason: reviewReasonLabel })}
        </div>
      ) : null}

      {isAlreadyCleared ? (
        <div
          role="status"
          className="rounded-lg border border-border bg-subtle px-3 py-2.5 text-sm text-text"
        >
          {t("resolvedNotice")}
        </div>
      ) : null}

      {submitErrorMessage ? (
        <div
          role="alert"
          className="flex items-start gap-2 rounded-lg border border-danger/40 bg-danger-bg px-3 py-2.5 text-sm text-danger"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{submitErrorMessage}</span>
        </div>
      ) : null}

      <FormField label={t("evidenceLabel")} required error={evidenceError}>
        {({ id, ...a11y }) => (
          <Input
            {...a11y}
            id={id}
            ref={evidenceInputRef}
            disabled={isAlreadyCleared}
            maxLength={200}
            value={evidenceRef}
            onChange={(e) => {
              setEvidenceRef(e.target.value);
              if (evidenceErrorKey) setEvidenceErrorKey(null);
            }}
            placeholder={t("evidencePlaceholder")}
          />
        )}
      </FormField>

      <FormField label={t("reasonLabel")} required error={reasonError}>
        {({ id, ...a11y }) => (
          <Textarea
            {...a11y}
            id={id}
            ref={reasonInputRef}
            disabled={isAlreadyCleared}
            rows={3}
            maxLength={1000}
            value={reason}
            onChange={(e) => {
              setReason(e.target.value);
              if (reasonErrorKey) setReasonErrorKey(null);
            }}
            placeholder={t("reasonPlaceholder")}
          />
        )}
      </FormField>

      <DialogFooter>
        <Button type="button" variant="secondary" disabled={mutation.isPending} onClick={onClose}>
          {isAlreadyCleared ? tDialogs("close") : tDialogs("cancel")}
        </Button>
        <Button
          type="submit"
          variant="primary"
          disabled={isAlreadyCleared}
          loading={mutation.isPending}
        >
          {t("confirm")}
        </Button>
      </DialogFooter>
    </form>
  );
}

export function ResolveReviewDialog({
  open,
  onOpenChange,
  order,
  reviewReasonLabel,
  reviewReasonIsRaw,
}: ResolveReviewDialogProps) {
  const [busy, setBusy] = useState(false);

  return (
    <Dialog open={open} onOpenChange={(next) => !busy && onOpenChange(next)}>
      <DialogContent>
        {open ? (
          <ResolveReviewDialogBody
            order={order}
            reviewReasonLabel={reviewReasonLabel}
            reviewReasonIsRaw={reviewReasonIsRaw}
            onClose={() => onOpenChange(false)}
            onBusyChange={setBusy}
          />
        ) : null}
      </DialogContent>
    </Dialog>
  );
}
