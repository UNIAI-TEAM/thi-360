"use client";

import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
  Textarea,
} from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useRef, useState, type ReactNode } from "react";

export const REASON_MAX_LENGTH = 500;

export interface ReasonDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  description: ReactNode;
  confirmLabel: string;
  cancelLabel?: string;
  closeLabel?: string;
  reasonLabel?: string;
  reasonHint?: string;
  reasonPlaceholder?: string;
  requireReason?: boolean;
  maxLength?: number;
  tone?: "danger" | "primary";
  loading?: boolean;
  refreshing?: boolean;
  confirmDisabled?: boolean;
  error?: ReactNode;
  onConfirm: (reason: string) => void;
}

type ValidationError = "required" | "tooLong" | null;

interface ReasonDialogBodyProps {
  confirmLabel: string;
  cancelLabel: string;
  reasonLabel: string;
  reasonHint?: string;
  reasonPlaceholder?: string;
  requireReason: boolean;
  maxLength: number;
  tone: "danger" | "primary";
  loading: boolean;
  refreshing: boolean;
  confirmDisabled: boolean;
  error?: ReactNode;
  onCancel: () => void;
  onConfirm: (reason: string) => void;
}

function ReasonDialogBody({
  confirmLabel,
  cancelLabel,
  reasonLabel,
  reasonHint,
  reasonPlaceholder,
  requireReason,
  maxLength,
  tone,
  loading,
  refreshing,
  confirmDisabled,
  error,
  onCancel,
  onConfirm,
}: ReasonDialogBodyProps) {
  const t = useTranslations("supportGroups.reasonDialog");
  const [reason, setReason] = useState("");
  const [validationError, setValidationError] = useState<ValidationError>(null);
  const reasonRef = useRef<HTMLTextAreaElement>(null);
  const confirmLoading = loading || refreshing;

  const fieldError =
    validationError === "required"
      ? t("required")
      : validationError === "tooLong"
        ? t("tooLong", { max: maxLength })
        : undefined;

  const handleChange = (nextValue: string) => {
    setReason(nextValue);
    const trimmed = nextValue.trim();
    if (validationError === "required" && trimmed.length > 0) {
      setValidationError(null);
    } else if (validationError === "tooLong" && trimmed.length <= maxLength) {
      setValidationError(null);
    }
  };

  // Không đặt maxLength HTML lên textarea và không khóa nút xác nhận (D-7 / AC-23)
  // để lý do trống hoặc vượt quá giới hạn luôn báo lỗi ngay tại ô và đưa focus về ô.
  const handleConfirm = () => {
    if (confirmDisabled || confirmLoading) return;
    const trimmed = reason.trim();
    if (requireReason && trimmed.length === 0) {
      setValidationError("required");
      reasonRef.current?.focus();
      return;
    }
    if (trimmed.length > maxLength) {
      setValidationError("tooLong");
      reasonRef.current?.focus();
      return;
    }
    setValidationError(null);
    onConfirm(trimmed);
  };

  return (
    <>
      <FormField
        label={reasonLabel}
        required={requireReason}
        hint={reasonHint}
        error={fieldError}
      >
        {(field) => (
          <Textarea
            {...field}
            ref={reasonRef}
            value={reason}
            disabled={loading}
            placeholder={reasonPlaceholder}
            onChange={(event) => handleChange(event.target.value)}
          />
        )}
      </FormField>
      {error ? (
        <div
          role="alert"
          className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger motion-safe:animate-content-in"
        >
          {error}
        </div>
      ) : null}
      <DialogFooter>
        <Button type="button" variant="secondary" disabled={loading} onClick={onCancel}>
          {cancelLabel}
        </Button>
        <Button
          type="button"
          variant={tone}
          loading={confirmLoading}
          disabled={confirmDisabled}
          onClick={handleConfirm}
        >
          {confirmLabel}
        </Button>
      </DialogFooter>
    </>
  );
}

export function ReasonDialog({
  open,
  onOpenChange,
  title,
  description,
  confirmLabel,
  cancelLabel,
  closeLabel,
  reasonLabel,
  reasonHint,
  reasonPlaceholder,
  requireReason = true,
  maxLength = REASON_MAX_LENGTH,
  tone = "danger",
  loading = false,
  refreshing = false,
  confirmDisabled = false,
  error,
  onConfirm,
}: ReasonDialogProps) {
  const t = useTranslations("supportGroups.reasonDialog");
  const resolvedLabel = reasonLabel ?? t(requireReason ? "label" : "optionalLabel");
  const resolvedHint =
    reasonHint === undefined ? t("hint", { max: maxLength }) : reasonHint || undefined;

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => (loading && !next ? undefined : onOpenChange(next))}
    >
      <DialogContent closeLabel={closeLabel ?? t("close")}>
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription>{description}</DialogDescription>
        </DialogHeader>
        {open ? (
          <ReasonDialogBody
            confirmLabel={confirmLabel}
            cancelLabel={cancelLabel ?? t("cancel")}
            reasonLabel={resolvedLabel}
            reasonHint={resolvedHint}
            reasonPlaceholder={reasonPlaceholder}
            requireReason={requireReason}
            maxLength={maxLength}
            tone={tone}
            loading={loading}
            refreshing={refreshing}
            confirmDisabled={confirmDisabled}
            error={error}
            onCancel={() => onOpenChange(false)}
            onConfirm={onConfirm}
          />
        ) : null}
      </DialogContent>
    </Dialog>
  );
}
