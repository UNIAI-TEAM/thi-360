"use client";

import * as api from "@thi360/api-client";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Badge,
  Button,
  Card,
  CardList,
  CardListItem,
  Chip,
  ComboboxMenu,
  ConfirmDialog,
  DateTimeField,
  DetailHeader,
  EmptyState,
  FormField,
  Input,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  SectionTitle,
  Skeleton,
  StatusChip,
  Tooltip,
  cn,
  focusRing,
  isoToVietnamDateTimeLocal,
  toast,
  vietnamDateTimeLocalToIso,
  type ComboboxOption,
} from "@thi360/ui";
import {
  AlertTriangle,
  CheckCircle2,
  Clock,
  History as HistoryIcon,
  Inbox,
  Lock,
  Plus,
  RotateCcw,
  Save,
  ShieldAlert,
  ShieldCheck,
  Sparkles,
  Unlock,
  X,
} from "lucide-react";
import Link from "next/link";
import { useMemo, useState } from "react";
import { EventTime, formatEventTime } from "@/features/audit/event-time";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { setGatedQueryData, useGatedQuery, useGatedStore } from "@/lib/api/gated-query";
import { getErrorStatus, isAccessDeniedStatus } from "@/lib/api/query-client";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { useListBackHref } from "@/lib/list-return";
import { translateOutageReason } from "./outage-assessment-dialog";
import {
  CopyIdButton,
  canModifySupport,
  categoryLabel,
  DeskDetailError,
  formatIncidentDuration,
  formatIncidentWindowText,
  formatQueueLabel,
  formatTicketCode,
  incidentStatusTone,
  Notice,
  scopeOptions,
  ticketStateTone,
  useDesk,
  type Desk,
} from "./shared";

type IncidentDetailData = Awaited<ReturnType<typeof api.getSupportIncident>>;
type IncidentScopeItem = NonNullable<IncidentDetailData["scopes"]>[number];
type IncidentChangeItem = NonNullable<IncidentDetailData["history"]>[number];
type BatchResult = Awaited<ReturnType<typeof api.assessIncidentOutageEntitlements>>;

type DraftScope = {
  scopeId: string;
  code?: string;
  name?: string;
  active: boolean;
  deleted: boolean;
};

type ConfirmAction =
  | "confirmFault"
  | "unconfirmFault"
  | "close"
  | "reopen"
  | "batchAssess"
  | null;

const CHANGE_ACTION_KEYS = {
  CREATED: "incidentChangeCREATED",
  UPDATED: "incidentChangeUPDATED",
  PLATFORM_FAULT_CONFIRMED: "incidentChangePLATFORM_FAULT_CONFIRMED",
  PLATFORM_FAULT_UNCONFIRMED: "incidentChangePLATFORM_FAULT_UNCONFIRMED",
  CLOSED: "incidentChangeCLOSED",
  REOPENED: "incidentChangeREOPENED",
  BATCH_ASSESSED: "incidentChangeBATCH_ASSESSED",
} as const;

function formatScopeDisplay(scope: { code?: string; name?: string }, fallback: string): string {
  const code = scope.code?.trim();
  const name = scope.name?.trim();
  if (code && name) return `${code} · ${name}`;
  return name || code || fallback;
}

function formatActor(
  actor: { name?: string; username?: string; realm?: string },
  t: Desk["t"],
): string {
  const name = actor.name?.trim();
  const username = actor.username?.trim();
  if (name && username && name !== username) return `${name} (${username})`;
  if (name) return name;
  if (username) return username;
  if (actor.realm === "MASTER") return t("platformAdminBadge");
  return t("unknownAccount");
}

function extractScopeList(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const labels: string[] = [];
  for (const entry of raw) {
    if (entry && typeof entry === "object") {
      const rec = entry as Record<string, unknown>;
      const code = typeof rec.code === "string" ? rec.code.trim() : "";
      const name = typeof rec.name === "string" ? rec.name.trim() : "";
      const label = code && name ? `${code} · ${name}` : name || code;
      if (label) labels.push(label);
    }
  }
  return labels;
}

function renderChangeDetails(change: IncidentChangeItem, t: Desk["t"]): string[] {
  const details = (change.details ?? {}) as Record<string, unknown>;
  const lines: string[] = [];

  if (change.action === "UPDATED") {
    if (typeof details.newTitle === "string" && details.newTitle.trim()) {
      lines.push(t("incidentHistoryTitleChanged", { title: details.newTitle.trim() }));
    }
    if (details.windowChanged === true) {
      const lostAt = typeof details.newLostAt === "string" ? details.newLostAt : null;
      const restoredAt = typeof details.newRestoredAt === "string" ? details.newRestoredAt : null;
      const winText = formatIncidentWindowText(lostAt, restoredAt, t) ?? t("incidentWindowUnset");
      lines.push(t("incidentHistoryWindowChanged", { window: winText }));
    }
    const added = extractScopeList(details.addedScopes);
    if (added.length > 0) {
      lines.push(t("incidentHistoryScopesAdded", { scopes: added.join(", ") }));
    }
    const removed = extractScopeList(details.removedScopes);
    if (removed.length > 0) {
      lines.push(t("incidentHistoryScopesRemoved", { scopes: removed.join(", ") }));
    }
  } else if (change.action === "BATCH_ASSESSED") {
    const applied = typeof details.appliedCount === "number" ? details.appliedCount : 0;
    const already = typeof details.alreadyAppliedCount === "number" ? details.alreadyAppliedCount : 0;
    const unchanged = typeof details.unchangedCount === "number" ? details.unchangedCount : 0;
    lines.push(t("incidentHistoryBatchDetail", { applied, already, unchanged }));
  }

  if (typeof details.note === "string" && details.note.trim()) {
    lines.push(details.note.trim());
  }
  return lines;
}

function IncidentSkeleton({ labelText }: { labelText: string }) {
  return (
    <div role="status" aria-busy="true" aria-label={labelText} className="grid gap-5">
      <div className="space-y-2">
        <Skeleton className="h-4 w-36" />
        <Skeleton className="h-8 w-2/3 max-w-lg" />
        <Skeleton className="h-4 w-1/2 max-w-md" />
      </div>
      <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_22rem]">
        <div className="space-y-5">
          <Card padding="md" className="space-y-3">
            <Skeleton className="h-5 w-40" />
            <Skeleton className="h-10 w-full" />
            <Skeleton className="h-10 w-full" />
          </Card>
          <Card padding="md" className="space-y-3">
            <Skeleton className="h-5 w-40" />
            <Skeleton className="h-14 w-full" />
          </Card>
        </div>
        <Card padding="md" className="space-y-3">
          <Skeleton className="h-5 w-36" />
          <Skeleton className="h-12 w-full" />
          <Skeleton className="h-12 w-full" />
        </Card>
      </div>
    </div>
  );
}

function BatchResultBanner({
  result,
  t,
  onDismiss,
}: {
  result: BatchResult;
  t: Desk["t"];
  onDismiss: () => void;
}) {
  const reasons = result.unchangedReasons ?? [];
  return (
    <Card padding="md" role="status" className="border-primary-200 bg-primary-50/40 space-y-3">
      <div className="flex items-start justify-between gap-3">
        <div className="space-y-0.5">
          <h2 className="text-title font-semibold text-text">{t("incidentBatchResultTitle")}</h2>
          <p className="text-caption text-text-secondary tabular-nums">
            {t("incidentBatchResultSummary", {
              evaluated: result.ticketsEvaluated ?? 0,
              total: result.totalLinkedTickets ?? 0,
              grants: result.totalGrantsEvaluated ?? 0,
            })}
          </p>
        </div>
        <button
          type="button"
          onClick={onDismiss}
          aria-label={t("outageCloseDialog")}
          className={cn(
            "inline-flex size-7 items-center justify-center rounded-sm text-text-muted hover:bg-subtle hover:text-text",
            focusRing,
          )}
        >
          <X aria-hidden className="size-4" />
        </button>
      </div>

      <div className="grid gap-2.5 sm:grid-cols-3">
        <div className="rounded-lg border border-success/30 bg-success-bg px-3 py-2">
          <div className="text-caption text-success">{t("incidentBatchApplied")}</div>
          <div className="text-h3 font-bold text-success tabular-nums">
            {result.appliedCount ?? 0}
          </div>
        </div>
        <div className="rounded-lg border border-info/30 bg-info-bg px-3 py-2">
          <div className="text-caption text-info">{t("incidentBatchAlreadyApplied")}</div>
          <div className="text-h3 font-bold text-info tabular-nums">
            {result.alreadyAppliedCount ?? 0}
          </div>
        </div>
        <div className="rounded-lg border border-border bg-surface px-3 py-2">
          <div className="text-caption text-text-muted">{t("incidentBatchUnchanged")}</div>
          <div className="text-h3 font-bold text-text tabular-nums">
            {result.unchangedCount ?? 0}
          </div>
        </div>
      </div>

      {((result.ticketsSkippedResolved ?? 0) > 0 ||
        (result.ticketsSkippedNoOwner ?? 0) > 0 ||
        (result.ticketsWithNoGrants ?? 0) > 0) && (
        <ul className="flex flex-wrap gap-x-4 gap-y-1 text-caption text-text-secondary tabular-nums">
          {(result.ticketsSkippedResolved ?? 0) > 0 && (
            <li>{t("incidentBatchSkippedResolved", { count: result.ticketsSkippedResolved ?? 0 })}</li>
          )}
          {(result.ticketsSkippedNoOwner ?? 0) > 0 && (
            <li>{t("incidentBatchSkippedNoOwner", { count: result.ticketsSkippedNoOwner ?? 0 })}</li>
          )}
          {(result.ticketsWithNoGrants ?? 0) > 0 && (
            <li>{t("incidentBatchNoGrants", { count: result.ticketsWithNoGrants ?? 0 })}</li>
          )}
        </ul>
      )}

      {reasons.length > 0 && (
        <div className="space-y-1 border-t border-border pt-2.5">
          <p className="text-caption font-medium text-text-secondary">
            {t("incidentBatchReasonsTitle")}
          </p>
          <ul className="space-y-1 text-caption text-text-muted tabular-nums">
            {reasons.map((item) => (
              <li key={item.reason ?? "unknown"}>
                {t("incidentBatchReasonItem", {
                  reason: translateOutageReason(t, item.reason),
                  count: item.count ?? 0,
                })}
              </li>
            ))}
          </ul>
        </div>
      )}
    </Card>
  );
}

function toDraftScopes(scopes: IncidentScopeItem[] | undefined): DraftScope[] {
  return (scopes ?? [])
    .filter((s): s is IncidentScopeItem & { scopeId: string } => Boolean(s.scopeId))
    .map((s) => ({
      scopeId: s.scopeId,
      code: s.code,
      name: s.name,
      active: s.active ?? true,
      deleted: s.deleted ?? false,
    }));
}

function sameScopeIds(a: DraftScope[], b: DraftScope[]): boolean {
  if (a.length !== b.length) return false;
  const setB = new Set(b.map((s) => s.scopeId));
  return a.every((s) => setB.has(s.scopeId));
}

export function Incident({ id }: { id: string }) {
  const desk = useDesk();
  const { client, user, t } = desk;
  const queryClient = useQueryClient();
  const gatedStore = useGatedStore();

  const incidentSource = useMemo(() => REALTIME_SOURCES.deskIncident.source(id), [id]);
  const q = useGatedQuery({
    ...scopeOptions,
    source: incidentSource,
    spec: REALTIME_SOURCES.deskIncident,
    queryKey: ["desk-incident", user?.id, user?.realm, id],
    enabled: !!user,
    queryFn: () => api.getSupportIncident(client(), id),
  });

  const canModify = canModifySupport(user);

  const scopeOptionsQuery = useQuery({
    queryKey: ["desk-incident-scope-options", user?.id, user?.realm],
    enabled: !!user && canModify,
    staleTime: 60_000,
    retry: false,
    queryFn: () => api.listSupportIncidentScopeOptions(client(), { size: 100 }),
  });

  const incident = q.denied ? undefined : q.data?.incident;
  const serverScopes = useMemo(() => toDraftScopes(q.data?.scopes), [q.data?.scopes]);
  const serverRevision = incident?.revision ?? 0;
  const serverTitle = incident?.title ?? "";
  const serverLostAtLocal = isoToVietnamDateTimeLocal(incident?.lostAt);
  const serverRestoredAtLocal = isoToVietnamDateTimeLocal(incident?.restoredAt);

  const syncKey = incident
    ? `${serverRevision}|${serverTitle}|${serverLostAtLocal}|${serverRestoredAtLocal}|${serverScopes.map((s) => s.scopeId).join(",")}`
    : "";

  const [syncedKey, setSyncedKey] = useState("");
  const [titleDraft, setTitleDraft] = useState("");
  const [lostAtDraft, setLostAtDraft] = useState("");
  const [restoredAtDraft, setRestoredAtDraft] = useState("");
  const [lostAtError, setLostAtError] = useState<string | null>(null);
  const [restoredAtError, setRestoredAtError] = useState<string | null>(null);
  const [selectedScopes, setSelectedScopes] = useState<DraftScope[]>([]);
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const [confirmAction, setConfirmAction] = useState<ConfirmAction>(null);
  const [confirmPending, setConfirmPending] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);
  const [batchResult, setBatchResult] = useState<BatchResult | null>(null);

  if (syncKey && syncKey !== syncedKey) {
    setSyncedKey(syncKey);
    setTitleDraft(serverTitle);
    setLostAtDraft(serverLostAtLocal);
    setRestoredAtDraft(serverRestoredAtLocal);
    setSelectedScopes(serverScopes);
  }

  const incidentCode = incident?.code ?? null;
  const backHref = useListBackHref("/support/incidents");
  useSetBreadcrumbLeaf(incidentCode);

  const availableScopeOptions = useMemo<ComboboxOption[]>(() => {
    const selectedIds = new Set(selectedScopes.map((s) => s.scopeId));
    return (scopeOptionsQuery.data ?? [])
      .filter((opt): opt is typeof opt & { scopeId: string } =>
        Boolean(opt.scopeId && !selectedIds.has(opt.scopeId)),
      )
      .map((opt) => {
        const display = formatScopeDisplay(opt, t("unknown"));
        return {
          value: opt.scopeId,
          textValue: [opt.code, opt.name].filter(Boolean).join(" "),
          label: (
            <span className="flex min-w-0 flex-1 items-center justify-between gap-2">
              <span className="truncate">{display}</span>
              {!opt.active && (
                <Badge className="shrink-0 px-1.5 py-0">{t("incidentScopeInactive")}</Badge>
              )}
            </span>
          ),
        };
      });
  }, [scopeOptionsQuery.data, selectedScopes, t]);

  if (desk.loading || (user && q.isPending && !q.data && !q.denied)) {
    return <IncidentSkeleton labelText={t("loading")} />;
  }

  if (!user || q.denied || !q.data || !incident) {
    return (
      <DeskDetailError
        desk={desk}
        error={q.denied ?? q.error}
        backHref={backHref}
        backLabel={t("backToIncidents")}
        reload={() => void q.refetch()}
      />
    );
  }

  const tickets = q.data.tickets ?? [];
  const history = q.data.history ?? [];
  const isClosed = incident.status === "CLOSED";
  const isFaultConfirmed = Boolean(incident.platformFaultConfirmed);
  const editable = canModify && !isClosed;

  const lostAtIso = lostAtDraft ? vietnamDateTimeLocalToIso(lostAtDraft) : null;
  const restoredAtIso = restoredAtDraft ? vietnamDateTimeLocalToIso(restoredAtDraft) : null;
  const windowInvalid = Boolean(
    lostAtIso && restoredAtIso && Date.parse(lostAtIso) > Date.parse(restoredAtIso),
  );
  const draftDuration = formatIncidentDuration(lostAtIso, restoredAtIso, t);

  const isDirty =
    titleDraft.trim() !== serverTitle.trim() ||
    lostAtDraft !== serverLostAtLocal ||
    restoredAtDraft !== serverRestoredAtLocal ||
    !sameScopeIds(selectedScopes, serverScopes);

  const confirmedMissingDetails =
    isFaultConfirmed && (!lostAtIso || !restoredAtIso || selectedScopes.length === 0);

  const canSave =
    editable &&
    !saving &&
    isDirty &&
    titleDraft.trim().length > 0 &&
    !lostAtError &&
    !restoredAtError &&
    !windowInvalid &&
    !confirmedMissingDetails;

  const hasCompleteSavedEvidence =
    Boolean(incident.lostAt && incident.restoredAt) && serverScopes.length > 0;
  const canConfirmFault = editable && !isFaultConfirmed && hasCompleteSavedEvidence && !isDirty;

  const confirmFaultTooltip = isClosed
    ? t("incidentClosedReadonlyHint")
    : isDirty
      ? t("incidentConfirmFaultDisabledDirty")
      : !hasCompleteSavedEvidence
        ? t("incidentConfirmFaultDisabledIncomplete")
        : null;

  const batchDisabledReason = isClosed
    ? t("incidentBatchAssessDisabledClosed")
    : tickets.length === 0
      ? t("incidentBatchAssessDisabledNoTickets")
      : null;

  const teamText =
    incident.queueCode || incident.defaultIntakeQueue
      ? formatQueueLabel(incident.queueCode, incident.defaultIntakeQueue, t)
      : null;
  const creatorText =
    incident.creatorName?.trim() ||
    incident.creatorUsername?.trim() ||
    (incident.creatorRealm === "MASTER" ? t("platformAdminBadge") : null);
  const confirmerText = formatActor(
    {
      name: incident.platformFaultConfirmedByName,
      username: incident.platformFaultConfirmedByUsername,
      realm: incident.platformFaultConfirmedByRealm,
    },
    t,
  );
  const closerText = formatActor(
    {
      name: incident.closedByName,
      username: incident.closedByUsername,
      realm: incident.closedByRealm,
    },
    t,
  );

  function syncAfterMutation(updated: IncidentDetailData) {
    setGatedQueryData(gatedStore, incidentSource, ["desk-incident", user?.id, user?.realm, id], updated);
    void queryClient.invalidateQueries({ queryKey: ["desk-incidents"] });
  }

  function handleAddScope(scopeId: string) {
    if (selectedScopes.some((s) => s.scopeId === scopeId)) return;
    const matched = (scopeOptionsQuery.data ?? []).find((opt) => opt.scopeId === scopeId);
    setSelectedScopes((prev) => [
      ...prev,
      {
        scopeId,
        code: matched?.code,
        name: matched?.name,
        active: matched?.active ?? true,
        deleted: false,
      },
    ]);
    setFormError(null);
  }

  function handleRemoveScope(scopeId: string) {
    setSelectedScopes((prev) => prev.filter((s) => s.scopeId !== scopeId));
    setFormError(null);
  }

  function handleResetForm() {
    setTitleDraft(serverTitle);
    setLostAtDraft(serverLostAtLocal);
    setRestoredAtDraft(serverRestoredAtLocal);
    setSelectedScopes(serverScopes);
    setFormError(null);
  }

  async function handleSave(event: React.FormEvent) {
    event.preventDefault();
    if (!canSave) return;
    setSaving(true);
    setFormError(null);
    try {
      const updated = await api.updateSupportIncident(client(), id, {
        expectedRevision: serverRevision,
        title: titleDraft.trim(),
        ...(lostAtIso ? { lostAt: lostAtIso } : {}),
        ...(restoredAtIso ? { restoredAt: restoredAtIso } : {}),
        scopeIds: selectedScopes.map((s) => s.scopeId),
      });
      syncAfterMutation(updated);
      toast.success(t("incidentToastUpdated"));
    } catch (error) {
      if (error instanceof api.DeskHttpError && error.status === 409) {
        if (error.code === "SUPPORT_INCIDENT_CONFIRMED_REQUIRES_DETAILS") {
          setFormError(t("incidentConfirmedRequiresDetails"));
        } else {
          setFormError(t("incidentConflictReloaded"));
          void q.refetch();
        }
      } else if (isAccessDeniedStatus(getErrorStatus(error))) {
        void q.refetch();
      } else {
        setFormError(t("incidentActionError"));
      }
    } finally {
      setSaving(false);
    }
  }

  async function handleConfirmSubmit() {
    if (!confirmAction || confirmPending) return;
    setConfirmPending(true);
    setConfirmError(null);
    try {
      if (confirmAction === "confirmFault" || confirmAction === "unconfirmFault") {
        const confirmed = confirmAction === "confirmFault";
        const updated = await api.setSupportIncidentPlatformFault(client(), id, {
          expectedRevision: serverRevision,
          confirmed,
        });
        syncAfterMutation(updated);
        toast.success(t(confirmed ? "incidentToastConfirmed" : "incidentToastUnconfirmed"));
      } else if (confirmAction === "close" || confirmAction === "reopen") {
        const nextStatus = confirmAction === "close" ? "CLOSED" : "OPEN";
        const updated = await api.updateSupportIncidentStatus(client(), id, {
          expectedRevision: serverRevision,
          status: nextStatus,
        });
        syncAfterMutation(updated);
        toast.success(t(nextStatus === "CLOSED" ? "incidentToastClosed" : "incidentToastReopened"));
      } else if (confirmAction === "batchAssess") {
        const result = await api.assessIncidentOutageEntitlements(client(), id, serverRevision);
        setBatchResult(result);
        void q.refetch();
        void queryClient.invalidateQueries({ queryKey: ["desk-incidents"] });
        const summaryToast = t("incidentToastBatchDone", {
          applied: result.appliedCount ?? 0,
          already: result.alreadyAppliedCount ?? 0,
          unchanged: result.unchangedCount ?? 0,
        });
        if ((result.appliedCount ?? 0) > 0) {
          toast.success(summaryToast);
        } else {
          toast.info(summaryToast);
        }
      }
      setConfirmAction(null);
    } catch (error) {
      if (error instanceof api.DeskHttpError && error.status === 409) {
        if (error.code === "SUPPORT_INCIDENT_INCOMPLETE_FOR_CONFIRMATION") {
          setConfirmError(t("incidentConfirmFaultDisabledIncomplete"));
        } else {
          setConfirmError(t("incidentConflictReloaded"));
          void q.refetch();
        }
      } else {
        setConfirmError(t("incidentActionError"));
      }
    } finally {
      setConfirmPending(false);
    }
  }

  const confirmDialogProps = (() => {
    switch (confirmAction) {
      case "confirmFault":
        return {
          title: t("incidentConfirmFaultTitle"),
          description: t("incidentConfirmFaultDescription"),
          confirmLabel: t("incidentConfirmFaultConfirm"),
          tone: "primary" as const,
        };
      case "unconfirmFault":
        return {
          title: t("incidentUnconfirmFaultTitle"),
          description: t("incidentUnconfirmFaultDescription"),
          confirmLabel: t("incidentUnconfirmFaultConfirm"),
          tone: "danger" as const,
        };
      case "close":
        return {
          title: t("incidentCloseTitle"),
          description: t("incidentCloseDescription"),
          confirmLabel: t("incidentCloseConfirm"),
          tone: "danger" as const,
        };
      case "reopen":
        return {
          title: t("incidentReopenTitle"),
          description: t("incidentReopenDescription"),
          confirmLabel: t("incidentReopenConfirm"),
          tone: "primary" as const,
        };
      case "batchAssess":
        return {
          title: t("incidentBatchAssessTitle"),
          description: t("incidentBatchAssessDescription", { count: tickets.length }),
          confirmLabel: t("incidentBatchAssessConfirm"),
          tone: "primary" as const,
        };
      default:
        return null;
    }
  })();

  const headerActions = canModify ? (
    <>
      {batchDisabledReason ? (
        <Tooltip content={batchDisabledReason}>
          <span className="inline-flex">
            <Button type="button" variant="secondary" disabled>
              <Sparkles aria-hidden className="size-4" />
              {t("incidentBatchAssessAction")}
            </Button>
          </span>
        </Tooltip>
      ) : (
        <Button
          type="button"
          variant="secondary"
          onClick={() => {
            setConfirmError(null);
            setConfirmAction("batchAssess");
          }}
        >
          <Sparkles aria-hidden className="size-4" />
          {t("incidentBatchAssessAction")}
        </Button>
      )}

      {!isClosed &&
        (isFaultConfirmed ? (
          <Button
            type="button"
            variant="secondary"
            onClick={() => {
              setConfirmError(null);
              setConfirmAction("unconfirmFault");
            }}
          >
            <ShieldAlert aria-hidden className="size-4" />
            {t("incidentUnconfirmFaultAction")}
          </Button>
        ) : confirmFaultTooltip ? (
          <Tooltip content={confirmFaultTooltip}>
            <span className="inline-flex">
              <Button type="button" disabled>
                <ShieldCheck aria-hidden className="size-4" />
                {t("incidentConfirmFaultAction")}
              </Button>
            </span>
          </Tooltip>
        ) : (
          <Button
            type="button"
            disabled={!canConfirmFault}
            onClick={() => {
              setConfirmError(null);
              setConfirmAction("confirmFault");
            }}
          >
            <ShieldCheck aria-hidden className="size-4" />
            {t("incidentConfirmFaultAction")}
          </Button>
        ))}

      {isClosed ? (
        <Button
          type="button"
          onClick={() => {
            setConfirmError(null);
            setConfirmAction("reopen");
          }}
        >
          <Unlock aria-hidden className="size-4" />
          {t("incidentReopenAction")}
        </Button>
      ) : (
        <Button
          type="button"
          variant="secondary"
          onClick={() => {
            setConfirmError(null);
            setConfirmAction("close");
          }}
        >
          <Lock aria-hidden className="size-4" />
          {t("incidentCloseAction")}
        </Button>
      )}
    </>
  ) : undefined;

  const savedWindowText = formatIncidentWindowText(incident.lostAt, incident.restoredAt, t);
  const savedDuration = formatIncidentDuration(incident.lostAt, incident.restoredAt, t);
  const confirmedTimeText = incident.platformFaultConfirmedAt
    ? (formatEventTime(incident.platformFaultConfirmedAt) ?? incident.platformFaultConfirmedAt)
    : null;
  const closedTimeText = incident.closedAt
    ? (formatEventTime(incident.closedAt) ?? incident.closedAt)
    : null;

  return (
    <section className="grid min-w-0 gap-5">
      {q.isError && <Notice desk={desk} error={q.error} reload={() => void q.refetch()} />}
      <DetailHeader
        back={{ href: backHref, label: t("backToIncidents") }}
        linkComponent={Link}
        title={incident.title ?? t("incident")}
        chips={
          <>
            <StatusChip tone={incidentStatusTone(incident.status)}>
              {t(isClosed ? "incidentStatusCLOSED" : "incidentStatusOPEN")}
            </StatusChip>
            <StatusChip tone={isFaultConfirmed ? "success" : "neutral"}>
              {t(isFaultConfirmed ? "incidentFaultConfirmed" : "incidentFaultUnconfirmed")}
            </StatusChip>
          </>
        }
        actions={headerActions}
        description={
          <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-body text-text-secondary">
            {incident.code && (
              <span className="inline-flex items-center gap-1">
                <span className="text-text tabular-nums">{incident.code}</span>
                <CopyIdButton
                  value={incident.code}
                  label={t("copyId", { target: t("incidentId") })}
                  copiedLabel={t("copied")}
                />
              </span>
            )}
            {teamText && (
              <>
                {incident.code && <span aria-hidden>·</span>}
                <span>
                  {t("teamLabel")}: <span className="text-text">{teamText}</span>
                </span>
              </>
            )}
            {creatorText && (
              <span>
                {(incident.code || teamText) && <span aria-hidden>· </span>}
                {t("creatorColumn")}: <span className="text-text">{creatorText}</span>
              </span>
            )}
            {incident.createdAt && (
              <span>
                <span aria-hidden>· </span>
                {t("createdAtColumn")}: <EventTime value={incident.createdAt} />
              </span>
            )}
            {isClosed && closedTimeText && (
              <span>
                <span aria-hidden>· </span>
                {t("incidentClosedMeta", { actor: closerText, time: closedTimeText })}
              </span>
            )}
          </div>
        }
      />

      {batchResult && (
        <BatchResultBanner
          result={batchResult}
          t={t}
          onDismiss={() => setBatchResult(null)}
        />
      )}

      <div className="grid min-w-0 gap-5 lg:grid-cols-[minmax(0,1fr)_22rem]">
        <div className="flex min-w-0 flex-col gap-5">
          <Card padding="md" className="space-y-4">
            <SectionTitle title={t("incidentInfoSection")} />

            {isClosed && canModify && (
              <p
                role="note"
                className="rounded-lg border border-border bg-subtle/60 px-3.5 py-2.5 text-caption text-text-secondary"
              >
                {t("incidentClosedReadonlyHint")}
              </p>
            )}

            {isFaultConfirmed && confirmedTimeText && (
              <div className="flex items-start gap-2 rounded-lg border border-success/30 bg-success-bg px-3.5 py-2.5 text-caption text-success">
                <CheckCircle2 aria-hidden className="mt-0.5 size-4 shrink-0" />
                <span className="tabular-nums">
                  {t("incidentFaultConfirmedMeta", {
                    actor: confirmerText,
                    time: confirmedTimeText,
                  })}
                </span>
              </div>
            )}

            {editable ? (
              <form onSubmit={(e) => void handleSave(e)} className="space-y-4">
                <FormField label={t("incidentTitleLabel")} required>
                  {(fieldProps) => (
                    <Input
                      {...fieldProps}
                      disabled={saving}
                      maxLength={160}
                      placeholder={t("incidentTitlePlaceholder")}
                      value={titleDraft}
                      onChange={(e) => {
                        setTitleDraft(e.target.value);
                        setFormError(null);
                      }}
                    />
                  )}
                </FormField>

                <div className="grid gap-3 sm:grid-cols-2">
                  <FormField label={t("incidentLostAtLabel")}>
                    {(fieldProps) => (
                      <DateTimeField
                        {...fieldProps}
                        disabled={saving}
                        value={lostAtDraft}
                        onValidityChange={setLostAtError}
                        onChange={(next) => {
                          setLostAtDraft(next);
                          setFormError(null);
                        }}
                      />
                    )}
                  </FormField>

                  <FormField
                    label={t("incidentRestoredAtLabel")}
                    error={windowInvalid ? t("incidentWindowInvalid") : undefined}
                  >
                    {(fieldProps) => (
                      <DateTimeField
                        {...fieldProps}
                        disabled={saving}
                        value={restoredAtDraft}
                        onValidityChange={setRestoredAtError}
                        onChange={(next) => {
                          setRestoredAtDraft(next);
                          setFormError(null);
                        }}
                      />
                    )}
                  </FormField>
                </div>

                {draftDuration && !windowInvalid && (
                  <div
                    className={cn(
                      "flex items-center gap-2 text-caption tabular-nums",
                      draftDuration.meetsThreshold ? "text-success" : "text-warning",
                    )}
                  >
                    <Clock aria-hidden className="size-3.5 shrink-0" />
                    <span>
                      {t("incidentDurationHours", { duration: draftDuration.text })} ·{" "}
                      {t(
                        draftDuration.meetsThreshold
                          ? "incidentDurationMeetsThreshold"
                          : "incidentDurationBelowThreshold",
                      )}
                    </span>
                  </div>
                )}

                <div className="space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="text-label font-medium text-text-secondary">
                      {t("incidentScopesLabel")}
                    </span>
                    <ComboboxMenu
                      trigger={
                        <Button type="button" variant="secondary" size="sm" disabled={saving}>
                          <Plus aria-hidden className="size-4" />
                          {t("incidentScopeAdd")}
                        </Button>
                      }
                      options={availableScopeOptions}
                      onSelect={handleAddScope}
                      aria-label={t("incidentScopesLabel")}
                      labels={{
                        filterPlaceholder: t("incidentScopeSearchPlaceholder"),
                        filterLabel: t("incidentScopeSearchLabel"),
                        noMatch: t("incidentScopeNoMatch"),
                      }}
                    />
                  </div>

                  {selectedScopes.length > 0 ? (
                    <ul className="flex flex-wrap gap-2" aria-label={t("incidentScopesLabel")}>
                      {selectedScopes.map((scope) => {
                        const displayName = formatScopeDisplay(scope, t("incidentScopeDeleted"));
                        return (
                          <li key={scope.scopeId}>
                            <span className="inline-flex items-center gap-1.5 rounded-full border border-border bg-subtle px-3 py-1 text-caption font-medium text-text">
                              <span>{displayName}</span>
                              {scope.deleted && (
                                <span className="text-text-muted">({t("incidentScopeDeleted")})</span>
                              )}
                              {!scope.deleted && !scope.active && (
                                <span className="text-text-muted">({t("incidentScopeInactive")})</span>
                              )}
                              <button
                                type="button"
                                disabled={saving}
                                onClick={() => handleRemoveScope(scope.scopeId)}
                                aria-label={t("incidentScopeRemove", { name: displayName })}
                                className={cn(
                                  "inline-flex size-5 items-center justify-center rounded-full text-text-muted hover:bg-surface hover:text-text",
                                  focusRing,
                                )}
                              >
                                <X aria-hidden className="size-3.5" />
                              </button>
                            </span>
                          </li>
                        );
                      })}
                    </ul>
                  ) : (
                    <p className="text-caption text-text-muted">{t("incidentScopesEmpty")}</p>
                  )}
                </div>

                {confirmedMissingDetails && (
                  <p
                    role="alert"
                    className="flex items-start gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption text-warning"
                  >
                    <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
                    <span>{t("incidentConfirmedRequiresDetails")}</span>
                  </p>
                )}

                {formError && (
                  <p
                    role="alert"
                    className="rounded-lg border border-danger/30 bg-danger-bg px-3 py-2 text-caption text-danger"
                  >
                    {formError}
                  </p>
                )}

                <div className="flex flex-wrap items-center gap-2 pt-1">
                  <Button type="submit" disabled={!canSave} loading={saving}>
                    <Save aria-hidden className="size-4" />
                    {t("incidentSaveChanges")}
                  </Button>
                  {isDirty && (
                    <Button
                      type="button"
                      variant="secondary"
                      disabled={saving}
                      onClick={handleResetForm}
                    >
                      <RotateCcw aria-hidden className="size-4" />
                      {t("incidentResetChanges")}
                    </Button>
                  )}
                </div>
              </form>
            ) : (
              <dl className="grid gap-3 sm:grid-cols-[max-content_minmax(0,1fr)]">
                <dt className="text-body text-text-muted">{t("incidentWindowColumn")}</dt>
                <dd className="space-y-0.5 text-body text-text tabular-nums">
                  <div>{savedWindowText ?? t("incidentWindowUnset")}</div>
                  {savedDuration && (
                    <div className="text-caption text-text-muted">
                      {t("incidentDurationHours", { duration: savedDuration.text })}
                    </div>
                  )}
                </dd>

                <dt className="text-body text-text-muted">{t("incidentScopesLabel")}</dt>
                <dd>
                  {serverScopes.length > 0 ? (
                    <div className="flex flex-wrap gap-1.5">
                      {serverScopes.map((scope) => (
                        <Chip key={scope.scopeId} variant="tag">
                          {formatScopeDisplay(scope, t("incidentScopeDeleted"))}
                        </Chip>
                      ))}
                    </div>
                  ) : (
                    <span className="text-body text-text-muted">{t("incidentScopesEmpty")}</span>
                  )}
                </dd>
              </dl>
            )}
          </Card>

          <Card padding="none" className="overflow-hidden">
            <div className="border-b border-border px-4 py-3">
              <SectionTitle title={t("linkedTickets")} count={String(tickets.length)} />
            </div>
            {tickets.length > 0 ? (
              <CardList aria-label={t("linkedTickets")}>
                {tickets.map((row) => {
                  const code = formatTicketCode(row.code, row.ticketId ?? "");
                  const title =
                    row.summary?.trim() ||
                    t("fallbackTitle", {
                      category: categoryLabel(row.category, desk),
                      code,
                    });
                  return (
                    <CardListItem key={row.ticketId}>
                      <ListCard
                        title={
                          <ListCardTitleLink
                            href={"/support/" + encodeURIComponent(row.ticketId ?? "")}
                            linkComponent={Link}
                          >
                            {title}
                          </ListCardTitleLink>
                        }
                        caption={<span className="tabular-nums">{code}</span>}
                        status={
                          row.state ? (
                            <StatusChip tone={ticketStateTone(row.state)}>
                              {t(row.state)}
                            </StatusChip>
                          ) : undefined
                        }
                        tags={
                          row.category ? (
                            <ListCardTag>{categoryLabel(row.category, desk)}</ListCardTag>
                          ) : undefined
                        }
                      />
                    </CardListItem>
                  );
                })}
              </CardList>
            ) : (
              <EmptyState headingLevel={2} icon={<Inbox />} title={t("incidentNoTickets")} />
            )}
          </Card>
        </div>

        <aside className="min-w-0">
          <Card padding="md" className="space-y-3">
            <SectionTitle title={t("incidentHistorySection")} count={String(history.length)} />
            {history.length > 0 ? (
              <ol className="space-y-3" aria-label={t("incidentHistorySection")}>
                {history.map((change) => {
                  const actionKey =
                    change.action && Object.hasOwn(CHANGE_ACTION_KEYS, change.action)
                      ? CHANGE_ACTION_KEYS[change.action as keyof typeof CHANGE_ACTION_KEYS]
                      : "otherHistoryAction";
                  const actorLabel = formatActor(
                    {
                      name: change.actorName,
                      username: change.actorUsername,
                      realm: change.actorRealm,
                    },
                    t,
                  );
                  const detailLines = renderChangeDetails(change, t);
                  return (
                    <li
                      key={change.changeId}
                      className="border-s-2 border-border ps-3 pb-1 text-caption"
                    >
                      <p className="font-semibold text-text">{t(actionKey)}</p>
                      <p className="text-text-muted tabular-nums">
                        {actorLabel}
                        {change.occurredAt && (
                          <>
                            {" · "}
                            <EventTime value={change.occurredAt} />
                          </>
                        )}
                      </p>
                      {detailLines.length > 0 && (
                        <ul className="mt-1 space-y-0.5 text-text-secondary">
                          {detailLines.map((line, index) => (
                            <li key={index} className="wrap-anywhere">
                              {line}
                            </li>
                          ))}
                        </ul>
                      )}
                    </li>
                  );
                })}
              </ol>
            ) : (
              <div className="flex items-center gap-2 py-2 text-caption text-text-muted">
                <HistoryIcon aria-hidden className="size-4 shrink-0" />
                <span>{t("incidentHistoryEmpty")}</span>
              </div>
            )}
          </Card>
        </aside>
      </div>

      {confirmDialogProps && (
        <ConfirmDialog
          open={confirmAction !== null}
          onOpenChange={(nextOpen) => {
            if (!nextOpen && !confirmPending) {
              setConfirmAction(null);
              setConfirmError(null);
            }
          }}
          title={confirmDialogProps.title}
          description={confirmDialogProps.description}
          confirmLabel={confirmDialogProps.confirmLabel}
          cancelLabel={t("cancel")}
          tone={confirmDialogProps.tone}
          loading={confirmPending}
          error={confirmError}
          onConfirm={() => void handleConfirmSubmit()}
        />
      )}
    </section>
  );
}
