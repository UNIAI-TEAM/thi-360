"use client";

import { useQuery } from "@tanstack/react-query";
import {
  Button,
  ConfirmDialog,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
} from "@thi360/ui";
import { AlertTriangle } from "lucide-react";
import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { defaultGradingApiDeps, type GradingApiDeps } from "../api";
import type {
  GraderOptionView,
  GradingAssigneeRef,
  GradingItemDetailResponse,
  RegradeCaseItemView,
} from "../types";
import { GraderPicker } from "./grader-picker";
import { REGRADE_REASON_MAX } from "./regrade-request-dialog";

export type DecisionMode = "APPROVE" | "REJECT";
export type DecisionKind = "staff" | "appeal";

export interface DecisionDialogTarget {
  id: string;
  attemptCode: string;
  examName: string;
  items: readonly RegradeCaseItemView[];
  version: number;
}

interface PreviousGraderRef {
  graderId?: string;
  graderName?: string;
}

interface DecisionApprovalContext {
  defaultGrader: GraderOptionView | null;
  previousGraders: PreviousGraderRef[];
}

function findMatchedPreviousGrader(
  grader: GraderOptionView | null,
  previousGraders: readonly PreviousGraderRef[] | undefined,
): string | null {
  if (!grader || !previousGraders) return null;
  for (const prev of previousGraders) {
    if (prev.graderId && prev.graderId === grader.userId) {
      return prev.graderName?.trim() || grader.fullName;
    }
    if (
      !prev.graderId &&
      prev.graderName &&
      prev.graderName.trim().toLowerCase() === grader.fullName.trim().toLowerCase()
    ) {
      return prev.graderName.trim();
    }
  }
  return null;
}

function matchEligibleGrader(
  ref: GradingAssigneeRef,
  candidates: readonly GraderOptionView[],
): GraderOptionView | null {
  const email = ref.email?.trim().toLowerCase();
  if (email) {
    const byEmail = candidates.find((item) => item.email?.trim().toLowerCase() === email);
    if (byEmail) return byEmail;
  }
  const fullName = ref.fullName?.trim().toLowerCase();
  if (fullName) {
    const matches = candidates.filter((item) => item.fullName?.trim().toLowerCase() === fullName);
    if (matches.length === 1) return matches[0] ?? null;
  }
  return null;
}

async function resolveApprovalContext(
  itemIds: readonly string[],
  deps: Pick<GradingApiDeps, "getGradingItemDetail" | "listEligibleGraders">,
  signal?: AbortSignal,
): Promise<DecisionApprovalContext> {
  const settled = await Promise.allSettled(
    itemIds.map((itemId) => deps.getGradingItemDetail(itemId, signal)),
  );
  const details = settled
    .filter(
      (entry): entry is PromiseFulfilledResult<GradingItemDetailResponse> =>
        entry.status === "fulfilled",
    )
    .map((entry) => entry.value);

  const previousGraders: PreviousGraderRef[] = [];
  let recentAssignee: GradingAssigneeRef | null = null;

  for (const detail of details) {
    if (detail.activeGrade?.graderId || detail.activeGrade?.graderName) {
      previousGraders.push({
        graderId: detail.activeGrade.graderId,
        graderName: detail.activeGrade.graderName,
      });
    }
    if (!recentAssignee && (detail.assignment?.assignee?.email || detail.assignment?.assignee?.fullName)) {
      recentAssignee = detail.assignment.assignee;
    }
  }

  let defaultGrader: GraderOptionView | null = null;
  if (recentAssignee) {
    const searchKey = recentAssignee.email?.trim() || recentAssignee.fullName?.trim() || "";
    try {
      const targeted = await deps.listEligibleGraders(searchKey, signal);
      defaultGrader = matchEligibleGrader(recentAssignee, targeted);
      if (!defaultGrader && searchKey !== "") {
        const allCandidates = await deps.listEligibleGraders("", signal);
        defaultGrader = matchEligibleGrader(recentAssignee, allCandidates);
      }
    } catch {
      defaultGrader = null;
    }
  }

  return { defaultGrader, previousGraders };
}

export interface DecisionDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  kind: DecisionKind;
  mode: DecisionMode;
  target: DecisionDialogTarget | null;
  loading: boolean;
  error: string | null;
  onClearError: () => void;
  onApprove: (regraderId: string) => void;
  onReject: (reason: string) => void;
  deps?: Pick<GradingApiDeps, "getGradingItemDetail" | "listEligibleGraders">;
}

export function DecisionDialog({
  open,
  onOpenChange,
  kind,
  mode,
  target,
  loading,
  error,
  onClearError,
  onApprove,
  onReject,
  deps = defaultGradingApiDeps,
}: DecisionDialogProps) {
  const t = useTranslations("grading.regradeDecision");

  const targetKey = `${open ? "1" : "0"}:${mode}:${target?.id ?? ""}`;
  const [prevKey, setPrevKey] = useState(targetKey);
  const [pickedGrader, setPickedGrader] = useState<GraderOptionView | null>(null);
  const [userTouchedGrader, setUserTouchedGrader] = useState(false);
  const [graderMissingError, setGraderMissingError] = useState(false);
  const [rejectReasonError, setRejectReasonError] = useState<string | null>(null);

  if (targetKey !== prevKey) {
    setPrevKey(targetKey);
    setPickedGrader(null);
    setUserTouchedGrader(false);
    setGraderMissingError(false);
    setRejectReasonError(null);
  }

  const itemIds = useMemo(
    () =>
      Array.from(
        new Set(
          (target?.items ?? [])
            .map((entry) => entry.itemId)
            .filter((id): id is string => Boolean(id)),
        ),
      ),
    [target],
  );

  const contextQuery = useQuery({
    queryKey: ["grading", "decision-context", target?.id ?? "", ...itemIds] as const,
    queryFn: ({ signal }) => resolveApprovalContext(itemIds, deps, signal),
    enabled: open && mode === "APPROVE" && itemIds.length > 0,
    retry: false,
    staleTime: 15_000,
  });

  const activeGrader = userTouchedGrader
    ? pickedGrader
    : (pickedGrader ?? contextQuery.data?.defaultGrader ?? null);

  const matchedPreviousGrader = findMatchedPreviousGrader(
    activeGrader,
    contextQuery.data?.previousGraders,
  );

  const attemptCode = target?.attemptCode ?? "";
  const itemCount = target?.items.length ?? 0;

  if (mode === "REJECT") {
    return (
      <ConfirmDialog
        open={open && Boolean(target)}
        onOpenChange={(next) => {
          if (!next) {
            setRejectReasonError(null);
            onClearError();
          }
          onOpenChange(next);
        }}
        title={t(`${kind}.rejectTitle`)}
        description={t(`${kind}.rejectDescription`, { code: attemptCode, count: itemCount })}
        reasonLabel={t("rejectReasonLabel", { max: REGRADE_REASON_MAX })}
        requireReason
        confirmLabel={t("rejectConfirm")}
        cancelLabel={t("cancel")}
        tone="danger"
        loading={loading}
        error={rejectReasonError ?? error}
        onConfirm={(reason) => {
          if (reason.length > REGRADE_REASON_MAX) {
            setRejectReasonError(t("rejectReasonTooLong", { max: REGRADE_REASON_MAX }));
            return;
          }
          setRejectReasonError(null);
          onReject(reason);
        }}
      />
    );
  }

  function handleApproveConfirm() {
    if (!activeGrader) {
      setGraderMissingError(true);
      return;
    }
    setGraderMissingError(false);
    onApprove(activeGrader.userId);
  }

  return (
    <Dialog
      open={open && Boolean(target)}
      onOpenChange={(next) => {
        if (loading && !next) return;
        if (!next) onClearError();
        onOpenChange(next);
      }}
    >
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{t(`${kind}.approveTitle`)}</DialogTitle>
          <DialogDescription>
            {t(`${kind}.approveDescription`, { code: attemptCode, count: itemCount })}
          </DialogDescription>
        </DialogHeader>

        <div className="flex flex-col gap-3 py-1">
          <FormField
            label={t("regraderLabel")}
            required
            hint={t("regraderHint")}
            error={graderMissingError && !activeGrader ? t("regraderRequired") : undefined}
          >
            {(controlProps) => (
              <GraderPicker
                id={controlProps.id}
                value={activeGrader?.userId ?? null}
                selectedGrader={activeGrader}
                onChange={(grader) => {
                  setUserTouchedGrader(true);
                  setPickedGrader(grader);
                  setGraderMissingError(false);
                  onClearError();
                }}
                disabled={loading}
                aria-invalid={controlProps["aria-invalid"]}
                aria-describedby={controlProps["aria-describedby"]}
                deps={deps}
              />
            )}
          </FormField>

          {matchedPreviousGrader && (
            <div
              role="status"
              data-testid="same-grader-warning"
              className="flex items-start gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption text-warning"
            >
              <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
              <span>{t("sameGraderWarning", { name: matchedPreviousGrader })}</span>
            </div>
          )}

          {error && (
            <div
              role="alert"
              className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
            >
              {error}
            </div>
          )}
        </div>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            disabled={loading}
            onClick={() => {
              onClearError();
              onOpenChange(false);
            }}
          >
            {t("cancel")}
          </Button>
          <Button type="button" loading={loading} onClick={handleApproveConfirm}>
            {t("approveConfirm")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
