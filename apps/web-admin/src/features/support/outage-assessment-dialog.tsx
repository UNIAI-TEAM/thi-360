"use client";

import * as api from "@thi360/api-client";
import { useQuery } from "@tanstack/react-query";
import {
  Badge,
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
  Select,
  Skeleton,
  StatusChip,
  cn,
  focusRing,
  toast,
  type SelectOption,
} from "@thi360/ui";
import { AlertTriangle, CheckCircle2, ExternalLink, Info } from "lucide-react";
import Link from "next/link";
import { useMemo, useRef, useState } from "react";
import { formatEventTime } from "@/features/audit/event-time";
import { getErrorStatus, isAccessDeniedStatus } from "@/lib/api/query-client";
import type { Desk } from "./shared";

type OutageDecision = NonNullable<
  Awaited<ReturnType<typeof api.assessTicketOutageEntitlement>>["decision"]
>;
type OutageGrantOption = Awaited<
  ReturnType<typeof api.listTicketOutageGrants>
>["grants"][number];

const OUTAGE_REASON_KEYS = {
  PLATFORM_OUTAGE: "outageReasonPLATFORM_OUTAGE",
  INSUFFICIENT_EVIDENCE: "outageReasonINSUFFICIENT_EVIDENCE",
  OTHER_CAUSE: "outageReasonOTHER_CAUSE",
  BELOW_THRESHOLD: "outageReasonBELOW_THRESHOLD",
  UNBOUNDED: "outageReasonUNBOUNDED",
  OTHER_SCOPE: "outageReasonOTHER_SCOPE",
  NOT_ACTIVE_AT_LOSS: "outageReasonNOT_ACTIVE_AT_LOSS",
  REVOKED: "outageReasonREVOKED",
  NO_UNUSED_ATTEMPTS: "outageReasonNO_UNUSED_ATTEMPTS",
} as const;

type OutageReasonCode = keyof typeof OUTAGE_REASON_KEYS;

export function isKnownOutageReason(reason: string | undefined | null): reason is OutageReasonCode {
  return Boolean(reason && Object.hasOwn(OUTAGE_REASON_KEYS, reason));
}

export function translateOutageReason(
  t: Desk["t"],
  reason: string | undefined | null,
): string {
  if (isKnownOutageReason(reason)) {
    return t(OUTAGE_REASON_KEYS[reason]);
  }
  return t("outageReasonUnknown");
}

export function formatHistoryReason(
  t: Desk["t"],
  action: string | undefined,
  reason: string,
): string {
  if (action === "INVESTIGATE" && isKnownOutageReason(reason)) {
    return t(OUTAGE_REASON_KEYS[reason]);
  }
  return reason;
}

function formatDeadline(iso: string | undefined | null): string | null {
  if (!iso) return null;
  return formatEventTime(iso) ?? iso;
}

export function formatOutageDecisionMessage(
  t: Desk["t"],
  decision: OutageDecision,
): string {
  const previous = formatDeadline(decision.previousDeadline);
  const effective = formatDeadline(decision.effectiveDeadline);

  if (decision.status === "APPLIED") {
    if (previous && effective) {
      return t("outageResultAppliedRange", { previous, effective });
    }
    if (effective) {
      return t("outageResultAppliedUntil", { effective });
    }
    return t("outageResultApplied");
  }

  if (decision.status === "ALREADY_APPLIED") {
    if (previous && effective) {
      return t("outageResultAlreadyAppliedRange", { previous, effective });
    }
    if (effective) {
      return t("outageResultAlreadyAppliedUntil", { effective });
    }
    return t("outageResultAlreadyApplied");
  }

  return t("outageResultUnchanged", {
    reason: translateOutageReason(t, decision.reason),
  });
}

function formatGrantSource(t: Desk["t"], grant: OutageGrantOption): string | null {
  switch (grant.sourceKind) {
    case "CLASS":
      return t("outageGrantSourceClass");
    case "PURCHASE":
      return grant.orderCode
        ? t("outageGrantSourcePurchaseOrder", { code: grant.orderCode })
        : t("outageGrantSourcePurchase");
    case "COMPENSATION":
      return t("outageGrantSourceCompensation");
    default:
      return null;
  }
}

function formatGrantDeadlineText(t: Desk["t"], grant: OutageGrantOption): string {
  if (grant.deadlineKind === "LIMITED" && grant.currentDeadline) {
    const formatted = formatDeadline(grant.currentDeadline);
    if (formatted) {
      return t("outageGrantDeadline", { time: formatted });
    }
  }
  if (grant.deadlineKind === "UNBOUNDED") {
    return t("outageGrantUnbounded");
  }
  return t("outageGrantUnverified");
}

type OutageDialogProps = {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  desk: Desk;
  ticketId: string;
  ticketVersion: number;
  subtitle: string;
  incident: { incidentId: string; code: string; title: string } | undefined;
  readonly: boolean;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
};

export function OutageAssessmentDialog(props: OutageDialogProps) {
  if (!props.open) return null;
  return <OutageAssessmentDialogBody {...props} />;
}

function OutageAssessmentDialogBody({
  open,
  onOpenChange,
  desk,
  ticketId,
  ticketVersion,
  subtitle,
  incident,
  readonly,
  onLost,
  reload,
}: OutageDialogProps) {
  const { client, t, user } = desk;
  const [baseVersion, setBaseVersion] = useState<number | null>(ticketVersion);
  const [selectedGrantId, setSelectedGrantId] = useState("");
  const [pending, setPending] = useState(false);
  const [decision, setDecision] = useState<OutageDecision | null>(null);
  const [errorKind, setErrorKind] = useState<"conflict" | "uncertain" | null>(null);
  const submitLock = useRef(false);

  const grantsQuery = useQuery({
    queryKey: ["desk-ticket-outage-grants", user?.realm, user?.id, ticketId, incident?.incidentId],
    enabled: open && !!user && !readonly && Boolean(incident),
    retry: false,
    queryFn: () => api.listTicketOutageGrants(client(), ticketId),
  });

  const grants = useMemo(() => grantsQuery.data?.grants ?? [], [grantsQuery.data]);

  const suggestedGrantId = useMemo(
    () => grants.find((item) => item.suggested && item.grantId)?.grantId ?? "",
    [grants],
  );
  const effectiveGrantId = selectedGrantId || suggestedGrantId;

  const grantSelectOptions = useMemo<SelectOption[]>(
    () =>
      grants
        .filter((grant): grant is OutageGrantOption & { grantId: string } => Boolean(grant.grantId))
        .map((grant) => {
          const examName = grant.examName?.trim() || t("outageGrantExamFallback");
          const examCode = grant.examCode?.trim() || "";
          const sourceText = formatGrantSource(t, grant);
          const deadlineText = formatGrantDeadlineText(t, grant);
          const attemptsText =
            !grant.revoked && grant.attemptsTotal != null && grant.attemptsRemaining != null
              ? t("outageGrantAttempts", {
                  remaining: grant.attemptsRemaining,
                  total: grant.attemptsTotal,
                })
              : null;
          const secondaryParts = [sourceText, deadlineText, attemptsText].filter(Boolean);
          return {
            value: grant.grantId,
            textValue: [examName, examCode, grant.orderCode, deadlineText]
              .filter(Boolean)
              .join(" "),
            label: (
              <span className="flex min-w-0 flex-1 flex-col gap-0.5 py-0.5">
                <span className="flex flex-wrap items-center gap-1.5">
                  <span className="font-medium text-text">{examName}</span>
                  {examCode && (
                    <span className="text-caption text-text-muted tabular-nums">{examCode}</span>
                  )}
                  {grant.suggested && (
                    <Badge className="px-1.5 py-0">{t("outageSuggestedBadge")}</Badge>
                  )}
                  {grant.alreadyApplied && (
                    <Badge className="px-1.5 py-0">{t("outageAlreadyAppliedBadge")}</Badge>
                  )}
                  {grant.revoked && (
                    <Badge className="px-1.5 py-0">{t("outageRevokedBadge")}</Badge>
                  )}
                </span>
                {secondaryParts.length > 0 && (
                  <span className="text-caption text-text-muted tabular-nums">
                    {secondaryParts.join(" · ")}
                  </span>
                )}
              </span>
            ),
          };
        }),
    [grants, t],
  );

  const versionToSubmit = errorKind === "conflict" || baseVersion === null ? ticketVersion : baseVersion;
  const versionDrifted =
    !decision &&
    errorKind !== "conflict" &&
    baseVersion !== null &&
    baseVersion !== ticketVersion;

  const canSubmit =
    !pending &&
    !readonly &&
    !versionDrifted &&
    !grantsQuery.isPending &&
    !grantsQuery.isError &&
    Boolean(incident?.incidentId) &&
    Boolean(effectiveGrantId);

  const lostAt = decision?.lostAt ?? grantsQuery.data?.incidentLostAt;
  const restoredAt = decision?.restoredAt ?? grantsQuery.data?.incidentRestoredAt;
  const incidentCreatedAt = grantsQuery.data?.incidentCreatedAt;
  const formattedLostAt = formatDeadline(lostAt);
  const formattedRestoredAt = formatDeadline(restoredAt);
  const formattedCreatedAt = formatDeadline(incidentCreatedAt);

  const incidentFaultConfirmed = grantsQuery.data?.incidentPlatformFaultConfirmed;
  const incidentScopeCount = grantsQuery.data?.incidentScopeCount ?? 0;
  const incidentConfirmedAt = formatDeadline(grantsQuery.data?.incidentPlatformFaultConfirmedAt);
  const missingConfirmationParts: string[] = [];
  if (grantsQuery.data && !incidentFaultConfirmed) {
    if (!grantsQuery.data.incidentLostAt || !grantsQuery.data.incidentRestoredAt) {
      missingConfirmationParts.push(t("outageIncidentMissingWindow"));
    }
    if (incidentScopeCount < 1) {
      missingConfirmationParts.push(t("outageIncidentMissingScopes"));
    }
  }
  const incidentHref = incident
    ? "/support/incidents/" + encodeURIComponent(incident.incidentId)
    : null;

  const incidentTimeText =
    formattedLostAt && formattedRestoredAt
      ? t("outageIncidentWindow", { from: formattedLostAt, to: formattedRestoredAt })
      : formattedLostAt
        ? t("outageIncidentStarted", { from: formattedLostAt })
        : formattedCreatedAt
          ? t("outageIncidentCreated", { time: formattedCreatedAt })
          : null;

  async function reloadTicketState() {
    try {
      setBaseVersion(null);
      await reload();
      void grantsQuery.refetch();
      setErrorKind(null);
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) {
        onOpenChange(false);
        onLost(e);
      } else {
        setErrorKind("uncertain");
      }
    }
  }

  async function handleSubmit() {
    if (!incident?.incidentId || !effectiveGrantId || !canSubmit || submitLock.current) return;
    submitLock.current = true;
    setPending(true);
    setErrorKind(null);
    try {
      const receipt = await api.assessTicketOutageEntitlement(
        client(),
        ticketId,
        incident.incidentId,
        effectiveGrantId,
        versionToSubmit,
      );
      if (receipt.decision) {
        setDecision(receipt.decision);
        const summary = formatOutageDecisionMessage(t, receipt.decision);
        if (receipt.decision.status === "APPLIED") {
          toast.success(summary);
        } else {
          toast.info(summary);
        }
      }
      if (receipt.ticketVersion != null) {
        setBaseVersion(receipt.ticketVersion);
      }
      await reload();
      void grantsQuery.refetch();
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) {
        onOpenChange(false);
        onLost(e);
      } else if (getErrorStatus(e) === 409) {
        setErrorKind("conflict");
        setBaseVersion(null);
        try {
          await reload();
          void grantsQuery.refetch();
        } catch (reloadError) {
          if (isAccessDeniedStatus(getErrorStatus(reloadError))) {
            onOpenChange(false);
            onLost(reloadError);
          }
        }
      } else {
        setErrorKind("uncertain");
      }
    } finally {
      submitLock.current = false;
      setPending(false);
    }
  }

  const decisionSummary = decision ? formatOutageDecisionMessage(t, decision) : null;
  const decisionDeadlineText =
    decision?.status === "UNCHANGED" && decision.effectiveDeadline
      ? formatDeadline(decision.effectiveDeadline)
      : null;

  return (
    <Dialog
      open={open}
      onOpenChange={(nextOpen) => {
        if (!nextOpen && !pending) onOpenChange(false);
      }}
    >
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle>{t("outageAssessment")}</DialogTitle>
          <DialogDescription>{subtitle}</DialogDescription>
        </DialogHeader>

        <div className="flex flex-col gap-4">
          {incident && (
            <div className="space-y-1.5 rounded-lg border border-border bg-subtle/60 px-3.5 py-2.5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-caption font-medium text-text-muted">
                  {t("outageLinkedIncident")}
                </span>
                {incidentFaultConfirmed === true && (
                  <StatusChip tone="success">{t("incidentFaultConfirmed")}</StatusChip>
                )}
                {incidentFaultConfirmed === false && (
                  <StatusChip tone="warning">{t("incidentFaultUnconfirmed")}</StatusChip>
                )}
              </div>
              <div className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5 text-body">
                {incidentHref ? (
                  <Link
                    href={incidentHref}
                    className={cn(
                      "inline-flex items-center gap-1 rounded-sm font-medium text-primary-text tabular-nums hover:underline",
                      focusRing,
                    )}
                  >
                    <span>{incident.code}</span>
                    <ExternalLink aria-hidden className="size-3.5" />
                  </Link>
                ) : (
                  <span className="font-medium text-text tabular-nums">{incident.code}</span>
                )}
                <span className="font-medium text-text">{incident.title}</span>
              </div>
              {incidentTimeText && (
                <p className="text-caption text-text-secondary tabular-nums">{incidentTimeText}</p>
              )}
              {incidentFaultConfirmed === true && incidentConfirmedAt && (
                <p className="text-caption text-text-muted tabular-nums">
                  {t("incidentFaultConfirmed")} · {incidentConfirmedAt}
                </p>
              )}
            </div>
          )}

          {incident && incidentFaultConfirmed === false && (
            <div
              role="note"
              className="flex items-start gap-2.5 rounded-lg border border-warning/40 bg-warning-bg px-3.5 py-2.5 text-caption text-warning"
            >
              <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
              <div className="space-y-1">
                <p className="font-medium">{t("outageIncidentUnconfirmedWarning")}</p>
                {missingConfirmationParts.length > 0 && (
                  <p>
                    {t("outageIncidentMissingDetailsHint", {
                      missing: missingConfirmationParts.join(", "),
                    })}
                  </p>
                )}
                {incidentHref && (
                  <Link
                    href={incidentHref}
                    className={cn(
                      "inline-flex items-center gap-1 rounded-sm font-semibold underline underline-offset-2",
                      focusRing,
                    )}
                  >
                    <span>{t("outageOpenIncidentPage")}</span>
                    <ExternalLink aria-hidden className="size-3.5" />
                  </Link>
                )}
              </div>
            </div>
          )}

          {grantsQuery.isPending ? (
            <div
              role="status"
              aria-busy="true"
              aria-label={t("outageGrantsLoading")}
              className="space-y-2"
            >
              <Skeleton className="h-4 w-40" />
              <Skeleton className="h-10 w-full" />
            </div>
          ) : grantsQuery.isError ? (
            <div
              role="alert"
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-2.5 text-caption text-danger"
            >
              <span>{t("outageGrantsError")}</span>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => void grantsQuery.refetch()}
              >
                {t("retry")}
              </Button>
            </div>
          ) : grantSelectOptions.length === 0 ? (
            <p className="rounded-lg border border-border bg-subtle/40 px-3.5 py-3 text-body text-text-muted">
              {t("outageGrantsEmpty")}
            </p>
          ) : (
            <FormField label={t("outageSelectGrant")}>
              {(fieldProps) => (
                <Select
                  {...fieldProps}
                  searchable
                  disabled={pending}
                  value={effectiveGrantId || undefined}
                  placeholder={t("outageSelectGrantPlaceholder")}
                  options={grantSelectOptions}
                  onValueChange={(nextValue) => {
                    setSelectedGrantId(nextValue);
                    setDecision(null);
                    setErrorKind(null);
                  }}
                />
              )}
            </FormField>
          )}

          {decision && decisionSummary && (
            <div
              role="status"
              className={
                decision.status === "APPLIED"
                  ? "flex items-start gap-2.5 rounded-lg border border-success/30 bg-success-bg px-3.5 py-3 text-body text-success"
                  : decision.status === "ALREADY_APPLIED"
                    ? "flex items-start gap-2.5 rounded-lg border border-info/30 bg-info-bg px-3.5 py-3 text-body text-info"
                    : "flex items-start gap-2.5 rounded-lg border border-warning/40 bg-warning-bg px-3.5 py-3 text-body text-warning"
              }
            >
              {decision.status === "APPLIED" ? (
                <CheckCircle2 aria-hidden className="mt-0.5 size-4 shrink-0" />
              ) : decision.status === "ALREADY_APPLIED" ? (
                <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
              ) : (
                <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
              )}
              <div className="space-y-1">
                <p className="font-medium tabular-nums">{decisionSummary}</p>
                {decision.status !== "UNCHANGED" && decision.reason && (
                  <p className="text-caption opacity-90">
                    {translateOutageReason(t, decision.reason)}
                  </p>
                )}
                {decisionDeadlineText && (
                  <p className="text-caption tabular-nums opacity-90">
                    {t("outageGrantDeadline", { time: decisionDeadlineText })}
                  </p>
                )}
              </div>
            </div>
          )}

          {(errorKind === "conflict" || versionDrifted) && (
            <div
              role="alert"
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3.5 py-2.5 text-caption text-warning"
            >
              <span>
                {errorKind === "conflict" ? t("outageConflictReloaded") : t("conflict")}
              </span>
              {versionDrifted && (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => void reloadTicketState()}
                >
                  {t("retry")}
                </Button>
              )}
            </div>
          )}

          {errorKind === "uncertain" && (
            <div
              role="alert"
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-2.5 text-caption text-danger"
            >
              <span>{t("outageSubmitError")}</span>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => void reloadTicketState()}
              >
                {t("retry")}
              </Button>
            </div>
          )}
        </div>

        <DialogFooter>
          <Button
            type="button"
            variant="secondary"
            disabled={pending}
            onClick={() => onOpenChange(false)}
          >
            {decision ? t("outageCloseDialog") : t("cancel")}
          </Button>
          {!decision && (
            <Button
              type="button"
              disabled={!canSubmit}
              loading={pending}
              onClick={() => void handleSubmit()}
            >
              {t("outageSubmit")}
            </Button>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
