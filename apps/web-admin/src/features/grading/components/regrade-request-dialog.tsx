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
  FormField,
  notify,
  Textarea,
} from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import { useId, useMemo, useRef, useState } from "react";
import { formatDisplayScore } from "@/features/exams/display-number";
import {
  defaultGradingApiDeps,
  GRADING_QUERY_KEYS,
  resolveGradingErrorMessage,
  type GradingApiDeps,
} from "../api";
import { useCreateRegradeRequest } from "../queries";
import { shortAttemptCode } from "../status";
import {
  REGRADE_REASON_MAX,
  REGRADE_REASON_MIN,
  type GradingItemDetailResponse,
  type GradingQueueItemView,
} from "../types";

async function fetchAttemptFinalizedItems(
  attemptId: string,
  listGradingItems: GradingApiDeps["listGradingItems"],
  signal?: AbortSignal,
): Promise<GradingQueueItemView[]> {
  const firstPage = await listGradingItems(
    { state: "DONE", attempt: attemptId, page: 0 },
    signal,
  );
  const allItems = [...firstPage.items];
  const totalPages = firstPage.totalPages ?? 1;
  for (let page = 1; page < totalPages; page += 1) {
    if (signal?.aborted) break;
    const nextPage = await listGradingItems(
      { state: "DONE", attempt: attemptId, page },
      signal,
    );
    if (nextPage.items.length === 0) break;
    allItems.push(...nextPage.items);
  }
  return allItems;
}

interface SelectableAttemptEssay {
  itemId: string;
  displayNo: number;
  points?: number;
  pointsMax?: number;
}

export interface RegradeRequestDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  detail: GradingItemDetailResponse;
  onSubmitted?: () => void;
  deps?: Pick<GradingApiDeps, "createRegradeRequest" | "listGradingItems">;
}

export function RegradeRequestDialog({
  open,
  onOpenChange,
  detail,
  onSubmitted,
  deps = defaultGradingApiDeps,
}: RegradeRequestDialogProps) {
  const t = useTranslations("grading.detail.regradeRequest");
  const tErrors = useTranslations("grading.errors");
  const format = useFormatter();
  const itemsFieldId = useId();
  const reasonRef = useRef<HTMLTextAreaElement>(null);

  const itemId = detail.itemId ?? "";
  const attemptId = detail.attemptId ?? "";

  const createMutation = useCreateRegradeRequest(itemId, deps);

  const [prevOpen, setPrevOpen] = useState(open);
  const [selectedIds, setSelectedIds] = useState<string[]>(() => (itemId ? [itemId] : []));
  const [reason, setReason] = useState("");
  const [itemsError, setItemsError] = useState<string | null>(null);
  const [reasonError, setReasonError] = useState<string | null>(null);
  const [serverError, setServerError] = useState<string | null>(null);

  if (open !== prevOpen) {
    setPrevOpen(open);
    if (open) {
      setSelectedIds(itemId ? [itemId] : []);
      setReason("");
      setItemsError(null);
      setReasonError(null);
      setServerError(null);
    }
  }

  const siblingQuery = useQuery({
    queryKey: GRADING_QUERY_KEYS.attemptFinalizedItems(attemptId),
    queryFn: ({ signal }) => fetchAttemptFinalizedItems(attemptId, deps.listGradingItems, signal),
    enabled: open && Boolean(attemptId),
    retry: false,
    staleTime: 30_000,
  });

  const selectableItems = useMemo<SelectableAttemptEssay[]>(() => {
    const byId = new Map<string, SelectableAttemptEssay>();
    if (itemId) {
      byId.set(itemId, {
        itemId,
        displayNo: detail.displayNo ?? 0,
        points: detail.activeGrade?.points,
        pointsMax: detail.pointsMax,
      });
    }
    for (const candidate of siblingQuery.data ?? []) {
      if (candidate.itemId && !byId.has(candidate.itemId)) {
        byId.set(candidate.itemId, {
          itemId: candidate.itemId,
          displayNo: candidate.displayNo ?? 0,
          points: candidate.earnedPoints,
          pointsMax: candidate.pointsMax,
        });
      }
    }
    return Array.from(byId.values()).sort((a, b) => a.displayNo - b.displayNo);
  }, [detail.activeGrade?.points, detail.displayNo, detail.pointsMax, itemId, siblingQuery.data]);

  function toggleItem(targetId: string, checked: boolean) {
    setItemsError(null);
    setServerError(null);
    setSelectedIds((prev) => {
      if (checked) {
        return prev.includes(targetId) ? prev : [...prev, targetId];
      }
      return prev.filter((id) => id !== targetId);
    });
  }

  const trimmedReason = reason.trim();

  async function handleSubmit() {
    setServerError(null);

    if (selectedIds.length === 0) {
      setItemsError(t("itemsRequired"));
      return;
    }
    setItemsError(null);

    if (trimmedReason.length < REGRADE_REASON_MIN) {
      setReasonError(t("reasonTooShort", { min: REGRADE_REASON_MIN }));
      reasonRef.current?.focus();
      return;
    }
    if (trimmedReason.length > REGRADE_REASON_MAX) {
      setReasonError(t("reasonTooLong", { max: REGRADE_REASON_MAX }));
      reasonRef.current?.focus();
      return;
    }
    setReasonError(null);

    if (!attemptId) return;

    try {
      await createMutation.mutateAsync({
        attemptId,
        itemIds: selectedIds,
        reason: trimmedReason,
      });
      onOpenChange(false);
      notify.success(t("done"));
      onSubmitted?.();
    } catch (error) {
      setServerError(resolveGradingErrorMessage(error, tErrors));
    }
  }

  const attemptCode = shortAttemptCode(attemptId);

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => (createMutation.isPending && !next ? undefined : onOpenChange(next))}
    >
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{t("title")}</DialogTitle>
          <DialogDescription>{t("description", { code: attemptCode })}</DialogDescription>
        </DialogHeader>

        <div className="flex flex-col gap-4 py-1">
          <fieldset
            aria-describedby={itemsError ? `${itemsFieldId}-error` : undefined}
            className="m-0 flex flex-col gap-2 border-0 p-0"
          >
            <legend className="mb-1 text-label font-medium text-text">
              {t("itemsLabel")}
              <span aria-hidden className="ml-0.5 text-danger">
                *
              </span>
            </legend>
            <ul className="m-0 flex list-none flex-col gap-2 rounded-lg border border-border bg-subtle/40 p-3">
              {selectableItems.map((entry) => {
                const checkboxId = `${itemsFieldId}-${entry.itemId}`;
                const checked = selectedIds.includes(entry.itemId);
                return (
                  <li key={entry.itemId} className="flex items-center justify-between gap-3">
                    <label
                      htmlFor={checkboxId}
                      className="flex cursor-pointer items-center gap-2.5 text-body text-text"
                    >
                      <Checkbox
                        id={checkboxId}
                        checked={checked}
                        disabled={createMutation.isPending}
                        onCheckedChange={(state) => toggleItem(entry.itemId, state === true)}
                      />
                      <span className="font-medium">
                        {t("questionOption", { number: entry.displayNo })}
                      </span>
                    </label>
                    <span className="text-caption text-text-muted tabular-nums">
                      {entry.points != null && entry.pointsMax != null
                        ? `${formatDisplayScore(format, entry.points)} / ${formatDisplayScore(format, entry.pointsMax)}`
                        : entry.points != null
                          ? formatDisplayScore(format, entry.points)
                          : "—"}
                    </span>
                  </li>
                );
              })}
            </ul>
            {itemsError && (
              <p id={`${itemsFieldId}-error`} role="alert" className="text-caption text-danger">
                {itemsError}
              </p>
            )}
          </fieldset>

          <FormField
            label={t("reasonLabel")}
            required
            hint={t("reasonHint", {
              min: REGRADE_REASON_MIN,
              max: REGRADE_REASON_MAX,
              count: trimmedReason.length,
            })}
            error={reasonError ?? undefined}
          >
            {(field) => (
              <Textarea
                {...field}
                ref={reasonRef}
                rows={4}
                value={reason}
                disabled={createMutation.isPending}
                onChange={(event) => {
                  setReason(event.target.value);
                  if (reasonError) setReasonError(null);
                  if (serverError) setServerError(null);
                }}
              />
            )}
          </FormField>

          {serverError && (
            <div
              role="alert"
              className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
            >
              {serverError}
            </div>
          )}
        </div>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            disabled={createMutation.isPending}
            onClick={() => onOpenChange(false)}
          >
            {t("cancel")}
          </Button>
          <Button
            type="button"
            loading={createMutation.isPending}
            onClick={() => void handleSubmit()}
          >
            {t("confirm")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
