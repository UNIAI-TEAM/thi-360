"use client";

import {
  Button,
  DateTimeField,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
  isoToVietnamDateTimeLocal,
  notify,
  vietnamDateTimeLocalToIso,
} from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useState } from "react";
import {
  defaultGradingApiDeps,
  resolveGradingErrorMessage,
  type GradingApiDeps,
} from "../api";
import { useAssignGradingItems } from "../queries";
import type {
  AssignGradingItemsResponse,
  GraderOptionView,
  GradingAssigneeRef,
} from "../types";
import { formatGraderLabel, GraderPicker } from "./grader-picker";

export const MAX_BULK_ASSIGN_ITEMS = 100;

export interface AssignGradingDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  itemIds: readonly string[];
  initialAssignee?: GradingAssigneeRef | null;
  initialDueAt?: string | null;
  onCompleted?: (response: AssignGradingItemsResponse) => void;
  deps?: Pick<GradingApiDeps, "listEligibleGraders" | "assignGradingItems">;
}

export function AssignGradingDialog({
  open,
  onOpenChange,
  itemIds,
  initialAssignee = null,
  initialDueAt = null,
  onCompleted,
  deps = defaultGradingApiDeps,
}: AssignGradingDialogProps) {
  const t = useTranslations("grading.assign");
  const tErrors = useTranslations("grading.errors");
  const assignMutation = useAssignGradingItems(deps);

  const [selectedGrader, setSelectedGrader] = useState<GraderOptionView | null>(null);
  const [dueLocal, setDueLocal] = useState<string>(() =>
    initialDueAt ? isoToVietnamDateTimeLocal(initialDueAt) : "",
  );
  const [prevOpen, setPrevOpen] = useState(open);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  if (open !== prevOpen) {
    setPrevOpen(open);
    if (open) {
      setSelectedGrader(null);
      setDueLocal(initialDueAt ? isoToVietnamDateTimeLocal(initialDueAt) : "");
      setErrorMessage(null);
    }
  }

  const overLimit = itemIds.length > MAX_BULK_ASSIGN_ITEMS;
  const currentAssigneeLabel =
    itemIds.length === 1 ? formatGraderLabel(initialAssignee) : "";

  async function submitAssignment(unassign: boolean) {
    setErrorMessage(null);
    if (itemIds.length === 0 || overLimit) return;
    if (!unassign && !selectedGrader) {
      setErrorMessage(t("graderRequired"));
      return;
    }

    let dueIso: string | undefined;
    if (!unassign && dueLocal.trim() !== "") {
      const converted = vietnamDateTimeLocalToIso(dueLocal);
      if (!converted) {
        setErrorMessage(t("invalidDue"));
        return;
      }
      dueIso = converted;
    }

    try {
      const result = await assignMutation.mutateAsync({
        itemIds: [...itemIds],
        ...(unassign ? {} : { assigneeId: selectedGrader!.userId }),
        ...(dueIso ? { dueAt: dueIso } : {}),
      });
      const assigned = result.results.filter(
        (r) => r.outcome === "ASSIGNED" || r.outcome === "UNASSIGNED",
      ).length;
      const skipped = result.results.length - assigned;
      if (skipped > 0) {
        notify.info(t("partialSuccess", { assigned, skipped }));
      } else {
        notify.success(
          unassign
            ? t("unassignedSuccess", { count: assigned })
            : t("assignedSuccess", { count: assigned }),
        );
      }
      onOpenChange(false);
      onCompleted?.(result);
    } catch (error) {
      setErrorMessage(resolveGradingErrorMessage(error, tErrors));
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>
            {itemIds.length > 1 ? t("bulkTitle", { count: itemIds.length }) : t("singleTitle")}
          </DialogTitle>
          <DialogDescription>
            {itemIds.length > 1
              ? t("bulkDescription", { count: itemIds.length, max: MAX_BULK_ASSIGN_ITEMS })
              : currentAssigneeLabel
                ? t("singleDescriptionAssigned", { name: currentAssigneeLabel })
                : t("singleDescription")}
          </DialogDescription>
        </DialogHeader>

        <div className="flex flex-col gap-4 py-2">
          {overLimit && (
            <p
              role="alert"
              className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
            >
              {t("limitExceeded", { max: MAX_BULK_ASSIGN_ITEMS })}
            </p>
          )}

          <FormField label={t("graderLabel")}>
            {(controlProps) => (
              <GraderPicker
                id={controlProps.id}
                value={selectedGrader?.userId ?? null}
                selectedGrader={selectedGrader}
                onChange={(grader) => {
                  setSelectedGrader(grader);
                  setErrorMessage(null);
                }}
                disabled={assignMutation.isPending}
                aria-describedby={controlProps["aria-describedby"]}
                deps={deps}
              />
            )}
          </FormField>

          <FormField label={t("dueLabel")} hint={t("dueHint")}>
            {(controlProps) => (
              <DateTimeField
                {...controlProps}
                value={dueLocal}
                onChange={(next) => {
                  setDueLocal(next);
                  setErrorMessage(null);
                }}
                disabled={assignMutation.isPending}
              />
            )}
          </FormField>

          {errorMessage && (
            <p
              role="alert"
              className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
            >
              {errorMessage}
            </p>
          )}
        </div>

        <DialogFooter className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <Button
              type="button"
              variant="secondary"
              disabled={assignMutation.isPending || overLimit || itemIds.length === 0}
              onClick={() => void submitAssignment(true)}
            >
              {t("unassignAction")}
            </Button>
          </div>
          <div className="flex flex-wrap gap-2">
            <Button
              type="button"
              variant="secondary"
              disabled={assignMutation.isPending}
              onClick={() => onOpenChange(false)}
            >
              {t("cancel")}
            </Button>
            <Button
              type="button"
              loading={assignMutation.isPending}
              disabled={overLimit || itemIds.length === 0}
              onClick={() => void submitAssignment(false)}
            >
              {t("confirm")}
            </Button>
          </div>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
