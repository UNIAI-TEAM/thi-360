"use client";

import {
  Button,
  cn,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@thi360/ui";
import { CircleCheck, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";

export interface FinishPartDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  partName?: string;
  missingCount: number;
  partialCount: number;
  totalCount: number;
  nextPartState?: string | null;
  status: "idle" | "submitting" | "unconfirmed" | "reconciling";
  onConfirm: () => Promise<void> | void;
  onReconcile: () => Promise<void> | void;
}

export function FinishPartDialog({
  open,
  onOpenChange,
  partName,
  missingCount,
  partialCount,
  totalCount,
  nextPartState = null,
  status,
  onConfirm,
  onReconcile,
}: FinishPartDialogProps) {
  const t = useTranslations("attempt.dialogs.finishPart");
  const dialogT = useTranslations("attempt.dialogs");
  const isBusy = status === "submitting" || status === "reconciling";
  const isUnconfirmed = status === "unconfirmed" || status === "reconciling";
  // Đã trả lời đủ (không còn câu trống hay dở dang) thì báo màu thành công, không dùng màu cảnh báo (uniworkos 1807).
  const allAnswered = missingCount === 0 && partialCount === 0;

  return (
    <Dialog open={open} onOpenChange={(next) => { if (!isBusy) onOpenChange(next); }}>
      <DialogContent size="md" closeLabel={dialogT("closeLabel")}>
        <DialogHeader>
          <DialogTitle>{isUnconfirmed ? t("unconfirmedTitle") : t("title")}</DialogTitle>
          <DialogDescription>
            {isUnconfirmed ? t("unconfirmedDesc") : t("warningIrreversible")}
          </DialogDescription>
        </DialogHeader>

        {partName ? (
          <p className="text-caption font-semibold text-text-secondary" data-exam-content="">
            {partName}
          </p>
        ) : null}

        {!isUnconfirmed ? (
          <div
            className={cn(
              "space-y-2 rounded-xl border p-3.5 text-caption",
              allAnswered ? "border-success bg-success-bg text-success" : "border-warning bg-warning-bg text-warning",
            )}
          >
            <div className="flex items-start gap-2">
              {allAnswered ? (
                <CircleCheck className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
              ) : (
                <TriangleAlert className="mt-0.5 size-4 shrink-0" aria-hidden="true" />
              )}
              <div className="space-y-1">
                {allAnswered ? (
                  <p className="font-medium">{t("allAnsweredSummary", { total: totalCount })}</p>
                ) : null}
                {missingCount > 0 ? (
                  <p className="font-medium">
                    {t("missingSummary", { missing: missingCount, total: totalCount })}
                  </p>
                ) : null}
                {partialCount > 0 ? (
                  <p className={missingCount === 0 ? "font-medium" : undefined}>
                    {t("partialSummary", { partial: partialCount })}
                  </p>
                ) : null}
                {nextPartState === "AWAITING_CHOICE" ? (
                  <p>{t("nextPartChoiceNote")}</p>
                ) : (
                  <p>{t("nextPartOpensNote")}</p>
                )}
              </div>
            </div>
          </div>
        ) : null}

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            disabled={isBusy}
            onClick={() => onOpenChange(false)}
          >
            {t("cancel")}
          </Button>
          {isUnconfirmed ? (
            <Button
              type="button"
              variant="primary"
              loading={status === "reconciling"}
              onClick={() => void onReconcile()}
            >
              {t("reconcile")}
            </Button>
          ) : (
            <Button
              type="button"
              variant="primary"
              loading={status === "submitting"}
              onClick={() => void onConfirm()}
            >
              {t("confirm")}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
