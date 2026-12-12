"use client";

import { useQuery } from "@tanstack/react-query";
import {
  Button,
  Checkbox,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  Skeleton,
  Textarea,
  cn,
  notify,
  randomUuid,
} from "@thi360/ui";
import { AlertCircle, Info, ShieldAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useId, useMemo, useRef, useState } from "react";
import {
  ATTEMPT_REVIEW_QUERY_KEY,
  loadAttemptReview,
  type AttemptReviewItem,
  type AttemptReviewLoader,
} from "@/features/attempt-review/api";
import { ApiStatusError } from "@/lib/api/client";
import { submitAttemptAppeal, type AttemptAppealSubmitter } from "./api";
import { formatScoreValue } from "./format";

export const APPEAL_REASON_MIN_LENGTH = 20;
export const APPEAL_REASON_MAX_LENGTH = 1000;

export interface AppealEssayOption {
  itemId: string;
  displayNo: number | null;
  earnedPoints: number | null;
  pointsMax: number | null;
}

function extractEligibleEssayOptions(items: readonly AttemptReviewItem[] | undefined): AppealEssayOption[] {
  if (!items) return [];
  return items
    .filter(
      (item): item is AttemptReviewItem & { itemId: string } =>
        Boolean(item.itemId) &&
        item.questionType === "ESSAY" &&
        item.outcome != null &&
        item.outcome !== "BLANK" &&
        item.outcome !== "PENDING_REVIEW",
    )
    .sort((a, b) => {
      const noDiff = (a.displayNo ?? Number.MAX_SAFE_INTEGER) - (b.displayNo ?? Number.MAX_SAFE_INTEGER);
      if (noDiff !== 0) return noDiff;
      return (a.ord ?? Number.MAX_SAFE_INTEGER) - (b.ord ?? Number.MAX_SAFE_INTEGER);
    })
    .map((item) => ({
      itemId: item.itemId,
      displayNo: item.displayNo ?? null,
      earnedPoints: item.earnedPoints ?? null,
      pointsMax: item.pointsMax ?? null,
    }));
}

const KNOWN_APPEAL_ERROR_CODES = new Set([
  "APPEAL_WINDOW_CLOSED",
  "APPEAL_LIMIT_REACHED",
  "REGRADE_ALREADY_OPEN",
  "REGRADE_NOT_ALLOWED",
  "APPEAL_ITEM_INVALID",
]);

type KnownAppealErrorCode =
  | "APPEAL_WINDOW_CLOSED"
  | "APPEAL_LIMIT_REACHED"
  | "REGRADE_ALREADY_OPEN"
  | "REGRADE_NOT_ALLOWED"
  | "APPEAL_ITEM_INVALID";

function isKnownAppealErrorCode(code: string | undefined): code is KnownAppealErrorCode {
  return Boolean(code && KNOWN_APPEAL_ERROR_CODES.has(code));
}

export function AppealDialog({
  open,
  onOpenChange,
  attemptId,
  userId,
  locale,
  essayItems,
  loadReview = loadAttemptReview,
  submitAppeal = submitAttemptAppeal,
  onSubmitted,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  attemptId: string;
  userId: string | null;
  locale: string;
  essayItems?: readonly AppealEssayOption[];
  loadReview?: AttemptReviewLoader;
  submitAppeal?: AttemptAppealSubmitter;
  onSubmitted: () => void;
}) {
  const t = useTranslations("result.appeal.dialog");
  const common = useTranslations("common");
  const reasonId = useId();
  const reasonHelpId = useId();

  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => randomUuid());
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [reason, setReason] = useState("");
  const [itemsError, setItemsError] = useState<string | null>(null);
  const [reasonError, setReasonError] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const prevOpenRef = useRef(open);
  useEffect(() => {
    if (open && !prevOpenRef.current) {
      setIdempotencyKey(randomUuid());
      setSelectedIds([]);
      setReason("");
      setItemsError(null);
      setReasonError(null);
      setSubmitError(null);
      setSubmitting(false);
    }
    prevOpenRef.current = open;
  }, [open]);

  const reviewQuery = useQuery({
    queryKey: ATTEMPT_REVIEW_QUERY_KEY(attemptId, userId),
    queryFn: () => loadReview(attemptId),
    enabled: open && essayItems === undefined,
    retry: false,
  });

  const options = useMemo<readonly AppealEssayOption[]>(
    () => (essayItems !== undefined ? essayItems : extractEligibleEssayOptions(reviewQuery.data?.items)),
    [essayItems, reviewQuery.data?.items],
  );

  const trimmedLength = reason.trim().length;

  function toggleItem(itemId: string, checked: boolean) {
    setSelectedIds((prev) => {
      if (checked) {
        return prev.includes(itemId) ? prev : [...prev, itemId];
      }
      return prev.filter((id) => id !== itemId);
    });
    setItemsError(null);
    setSubmitError(null);
  }

  async function handleSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting) return;

    let hasError = false;
    if (selectedIds.length === 0) {
      setItemsError(t("errors.itemsRequired"));
      hasError = true;
    } else {
      setItemsError(null);
    }

    const trimmedReason = reason.trim();
    if (trimmedReason.length < APPEAL_REASON_MIN_LENGTH) {
      setReasonError(t("errors.reasonTooShort", { min: APPEAL_REASON_MIN_LENGTH }));
      hasError = true;
    } else if (trimmedReason.length > APPEAL_REASON_MAX_LENGTH) {
      setReasonError(t("errors.reasonTooLong", { max: APPEAL_REASON_MAX_LENGTH }));
      hasError = true;
    } else {
      setReasonError(null);
    }

    if (hasError) return;

    setSubmitting(true);
    setSubmitError(null);
    try {
      await submitAppeal(
        attemptId,
        { itemIds: selectedIds, reason: trimmedReason },
        idempotencyKey,
      );
      notify.success(t("submitSuccess"));
      onOpenChange(false);
      onSubmitted();
    } catch (err) {
      if (err instanceof ApiStatusError && isKnownAppealErrorCode(err.code)) {
        setSubmitError(t(`errors.${err.code}`));
      } else {
        setSubmitError(t("errors.generic"));
      }
    } finally {
      setSubmitting(false);
    }
  }

  const isLoadingItems = essayItems === undefined && reviewQuery.isLoading;
  const isErrorItems = essayItems === undefined && reviewQuery.isError && !reviewQuery.data;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle>{t("title")}</DialogTitle>
          <DialogDescription>{t("description")}</DialogDescription>
        </DialogHeader>

        <form onSubmit={handleSubmit} noValidate className="flex flex-col gap-4">
          <div className="flex flex-col gap-2">
            <p className="text-label font-semibold text-text">{t("selectItemsLabel")}</p>

            {isLoadingItems && (
              <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-2">
                <Skeleton className="h-12 w-full rounded-xl" />
                <Skeleton className="h-12 w-full rounded-xl" />
              </div>
            )}

            {isErrorItems && (
              <div
                role="alert"
                className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-danger/40 bg-danger-bg px-3.5 py-3 text-body text-danger"
              >
                <span>{t("itemsLoadError")}</span>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => void reviewQuery.refetch()}
                >
                  {common("retry")}
                </Button>
              </div>
            )}

            {!isLoadingItems && !isErrorItems && options.length === 0 && (
              <p className="rounded-xl border border-border bg-subtle px-3.5 py-3 text-body text-text-secondary">
                {t("noEligibleItems")}
              </p>
            )}

            {!isLoadingItems && !isErrorItems && options.length > 0 && (
              <div className="flex flex-col gap-2" role="group" aria-label={t("selectItemsLabel")}>
                {options.map((option, index) => {
                  const checked = selectedIds.includes(option.itemId);
                  const questionLabel =
                    option.displayNo != null
                      ? t("questionOption", { no: option.displayNo })
                      : t("questionFallback", { index: index + 1 });
                  const scoreLabel =
                    option.earnedPoints != null && option.pointsMax != null
                      ? t("currentScoreWithMax", {
                          points: formatScoreValue(option.earnedPoints, locale),
                          max: formatScoreValue(option.pointsMax, locale),
                        })
                      : option.earnedPoints != null
                        ? t("currentScoreOnly", {
                            points: formatScoreValue(option.earnedPoints, locale),
                          })
                        : null;

                  return (
                    <label
                      key={option.itemId}
                      className={cn(
                        "flex min-h-11 cursor-pointer items-center justify-between gap-3 rounded-xl border px-3.5 py-2.5 transition-colors duration-(--duration-fast) ease-(--ease-out)",
                        checked
                          ? "border-primary-600 bg-primary-50"
                          : "border-border bg-surface hover:bg-subtle",
                      )}
                    >
                      <span className="flex items-center gap-2.5 text-body font-medium text-text">
                        <Checkbox
                          checked={checked}
                          onCheckedChange={(value) => toggleItem(option.itemId, value === true)}
                        />
                        <span>{questionLabel}</span>
                      </span>
                      {scoreLabel && (
                        <span className="text-caption font-semibold text-text-secondary tabular-nums">
                          {scoreLabel}
                        </span>
                      )}
                    </label>
                  );
                })}
              </div>
            )}

            {itemsError && (
              <p role="alert" className="text-caption font-medium text-danger">
                {itemsError}
              </p>
            )}
          </div>

          <div className="flex flex-col gap-1.5">
            <div className="flex items-center justify-between gap-2">
              <label htmlFor={reasonId} className="text-label font-semibold text-text">
                {t("reasonLabel")}
              </label>
              <span className="text-caption text-text-muted tabular-nums">
                {t("reasonCounter", { count: trimmedLength, max: APPEAL_REASON_MAX_LENGTH })}
              </span>
            </div>
            <Textarea
              id={reasonId}
              rows={4}
              maxLength={APPEAL_REASON_MAX_LENGTH}
              value={reason}
              placeholder={t("reasonPlaceholder")}
              aria-invalid={reasonError ? "true" : undefined}
              aria-describedby={reasonHelpId}
              onChange={(event) => {
                setReason(event.target.value);
                if (reasonError) setReasonError(null);
                if (submitError) setSubmitError(null);
              }}
            />
            <p id={reasonHelpId} className="text-caption text-text-muted">
              {t("reasonHint", { min: APPEAL_REASON_MIN_LENGTH, max: APPEAL_REASON_MAX_LENGTH })}
            </p>
            {reasonError && (
              <p role="alert" className="text-caption font-medium text-danger">
                {reasonError}
              </p>
            )}
          </div>

          <div className="flex flex-col gap-2 rounded-xl border border-warning/50 bg-warning-bg px-3.5 py-3 text-caption text-text-secondary">
            <p className="flex items-start gap-2">
              <ShieldAlert aria-hidden className="mt-0.5 size-4 shrink-0 text-warning" />
              <span>{t("reminderScoreChange")}</span>
            </p>
            <p className="flex items-start gap-2">
              <Info aria-hidden className="mt-0.5 size-4 shrink-0 text-warning" />
              <span>{t("reminderAnonymous")}</span>
            </p>
          </div>

          {submitError && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-xl border border-danger/40 bg-danger-bg px-3.5 py-3 text-body text-danger"
            >
              <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
              <span>{submitError}</span>
            </div>
          )}

          <DialogFooter>
            <Button
              type="button"
              variant="secondary"
              disabled={submitting}
              onClick={() => onOpenChange(false)}
            >
              {t("cancelButton")}
            </Button>
            <Button
              type="submit"
              loading={submitting}
              disabled={isLoadingItems || isErrorItems || options.length === 0}
            >
              {t("submitButton")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
