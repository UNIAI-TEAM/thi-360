"use client";

import {
  Button,
  Card,
  DateTimeField,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  formatDateTime,
  FormField,
  isoToVietnamDateTimeLocal,
  notify,
  StatusChip,
  vietnamDateTimeLocalToIso,
} from "@thi360/ui";
import { CalendarClock, UserCog } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useState } from "react";
import { getErrorStatus } from "@/lib/api/query-client";
import {
  defaultGradingApiDeps,
  gradingErrorCode,
  resolveGradingErrorMessage,
  type GradingApiDeps,
} from "../api";
import { useUpdateGradingItemDue } from "../queries";
import type { GradingItemDetailResponse } from "../types";
import { AssignGradingDialog } from "./assign-grading-dialog";

const KNOWN_ROUNDS = new Set(["FIRST", "STAFF_REGRADE", "APPEAL"]);

export interface GradingAssignmentCardProps {
  detail: GradingItemDetailResponse;
  canManage: boolean;
  finalized: boolean;
  onRefetchDetail: () => Promise<unknown>;
  deps?: Pick<
    GradingApiDeps,
    "listEligibleGraders" | "assignGradingItems" | "updateGradingItemDue"
  >;
}

export function GradingAssignmentCard({
  detail,
  canManage,
  finalized,
  onRefetchDetail,
  deps = defaultGradingApiDeps,
}: GradingAssignmentCardProps) {
  const t = useTranslations("grading.detail.assignment");
  const tErrors = useTranslations("grading.errors");
  const headingId = useId();
  const itemId = detail.itemId ?? "";
  const assignment = detail.assignment;

  const updateDueMutation = useUpdateGradingItemDue(itemId, deps);
  const [assignOpen, setAssignOpen] = useState(false);
  const [dueOpen, setDueOpen] = useState(false);
  const [dueLocal, setDueLocal] = useState("");
  const [dueError, setDueError] = useState<string | null>(null);

  const openDueDialog = () => {
    setDueLocal(assignment?.dueAt ? isoToVietnamDateTimeLocal(assignment.dueAt) : "");
    setDueError(null);
    setDueOpen(true);
  };

  async function handleSaveDue() {
    setDueError(null);
    const iso = vietnamDateTimeLocalToIso(dueLocal);
    if (!iso) {
      setDueError(t("invalidDue"));
      return;
    }
    try {
      await updateDueMutation.mutateAsync({
        dueAt: iso,
        version: assignment?.version ?? 0,
      });
      setDueOpen(false);
      notify.success(t("dueUpdated"));
    } catch (error) {
      const code = gradingErrorCode(error);
      const status = getErrorStatus(error);
      const message = resolveGradingErrorMessage(error, tErrors);
      setDueError(message);
      if (code === "VERSION_CONFLICT" || status === 409 || status === 412) {
        void onRefetchDetail();
      }
    }
  }

  if (!assignment && !canManage) return null;

  const roundKey = assignment?.round && KNOWN_ROUNDS.has(assignment.round) ? assignment.round : null;

  return (
    <section aria-labelledby={headingId} className="min-w-0" data-testid="grading-assignment-card">
      <Card padding="none" className="flex flex-col gap-3 p-4 sm:p-5">
        <header className="flex flex-wrap items-center justify-between gap-2">
          <h2 id={headingId} className="text-title font-semibold text-text">
            {t("title")}
          </h2>
          {assignment?.overdue && <StatusChip tone="warning">{t("overdue")}</StatusChip>}
        </header>

        <dl className="m-0 flex flex-col gap-2 text-body">
          <div className="flex flex-wrap items-baseline justify-between gap-2">
            <dt className="text-caption text-text-muted">{t("assigneeLabel")}</dt>
            <dd className="m-0 text-right">
              {assignment?.assignee?.fullName || assignment?.assignee?.email ? (
                <div className="flex flex-col items-end">
                  {assignment.assignee.fullName && (
                    <span className="font-medium text-text">{assignment.assignee.fullName}</span>
                  )}
                  {assignment.assignee.email && (
                    <span className="text-caption text-text-muted">{assignment.assignee.email}</span>
                  )}
                </div>
              ) : (
                <span className="text-text-muted">{t("unassigned")}</span>
              )}
            </dd>
          </div>

          {roundKey && (
            <div className="flex flex-wrap items-baseline justify-between gap-2">
              <dt className="text-caption text-text-muted">{t("roundLabel")}</dt>
              <dd className="m-0 font-medium text-text">{t(`rounds.${roundKey}`)}</dd>
            </div>
          )}

          <div className="flex flex-wrap items-baseline justify-between gap-2">
            <dt className="text-caption text-text-muted">{t("dueLabel")}</dt>
            <dd className="m-0 font-medium text-text tabular-nums">
              {assignment?.dueAt ? formatDateTime(assignment.dueAt, { fallback: "—" }) : "—"}
            </dd>
          </div>
        </dl>

        {canManage && !finalized && (
          <div className="flex flex-wrap justify-end gap-2 border-t border-border pt-3">
            <Button type="button" variant="secondary" size="sm" onClick={() => setAssignOpen(true)}>
              <UserCog />
              <span>{t("assignAction")}</span>
            </Button>
            <Button type="button" variant="secondary" size="sm" onClick={openDueDialog}>
              <CalendarClock />
              <span>{t("changeDueAction")}</span>
            </Button>
          </div>
        )}
      </Card>

      {canManage && (
        <AssignGradingDialog
          open={assignOpen}
          onOpenChange={setAssignOpen}
          itemIds={itemId ? [itemId] : []}
          initialAssignee={assignment?.assignee ?? null}
          initialDueAt={assignment?.dueAt ?? null}
          onCompleted={() => void onRefetchDetail()}
          deps={deps}
        />
      )}

      {canManage && (
        <Dialog open={dueOpen} onOpenChange={setDueOpen}>
          <DialogContent className="sm:max-w-md">
            <DialogHeader>
              <DialogTitle>{t("dueDialogTitle")}</DialogTitle>
              <DialogDescription>{t("dueDialogDescription")}</DialogDescription>
            </DialogHeader>

            <div className="flex flex-col gap-3 py-2">
              <FormField label={t("dueFieldLabel")} error={dueError ?? undefined}>
                {(controlProps) => (
                  <DateTimeField
                    {...controlProps}
                    value={dueLocal}
                    onChange={(next) => {
                      setDueLocal(next);
                      setDueError(null);
                    }}
                    disabled={updateDueMutation.isPending}
                  />
                )}
              </FormField>
            </div>

            <DialogFooter className="flex flex-wrap justify-end gap-2">
              <Button
                type="button"
                variant="secondary"
                disabled={updateDueMutation.isPending}
                onClick={() => setDueOpen(false)}
              >
                {t("cancel")}
              </Button>
              <Button
                type="button"
                loading={updateDueMutation.isPending}
                onClick={() => void handleSaveDue()}
              >
                {t("saveDueAction")}
              </Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
      )}
    </section>
  );
}
