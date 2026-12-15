"use client";

import * as api from "@thi360/api-client";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Badge,
  Button,
  Card,
  Checkbox,
  DateTimeField,
  DetailHeader,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
  FormField,
  Input,
  ListCardTag,
  SectionTitle,
  focusRing,
  getVietnamNowLocal,
  isoToVietnamDateTimeLocal,
  randomUuid,
  Select,
  Skeleton,
  StatusChip,
  SupportChatThread,
  Textarea,
  Tooltip,
  UserAvatar,
  vietnamDateTimeLocalToIso,
  cn,
  toast,
  type SelectOption,
  type SupportChatMessage,
} from "@thi360/ui";
import {
  AlertTriangle,
  ArrowRightLeft,
  CalendarClock,
  ChevronDown,
  ClipboardCheck,
  ExternalLink,
  Link2,
  Loader2,
  Lock,
  Mail,
  Paperclip,
  PhoneCall,
  PlusCircle,
  Send,
  Unlink2,
  UserCheck,
  UserPlus,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useCallback, useEffect, useId, useMemo, useRef, useState } from "react";
import {
  effectiveInterval,
  useRealtimeHealth,
} from "@thi360/web-kit/realtime";
import { EventTime, formatEventTime } from "@/features/audit/event-time";
import { rememberReturnSourceOnClick } from "@/features/audit/return-link";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import {
  useFallbackRefetch,
  useGatedQuery,
  useGatedStore,
  useRealtimeSyncController,
} from "@/lib/api/gated-query";
import {
  getErrorStatus,
  isAccessDeniedStatus,
  REALTIME_SOURCE_META_KEY,
} from "@/lib/api/query-client";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";
import { useListBackHref } from "@/lib/list-return";
import { AiSourceDrawer } from "./ai-source-drawer";
import { cleanFilter, listHref } from "./filters";
import { groupLabel, groupSearchText } from "./group-label";
import { SUPPORT_NEW_COUNT_KEY_PREFIX } from "./notifications";
import { formatHistoryReason, OutageAssessmentDialog } from "./outage-assessment-dialog";
import {
  categoryLabel,
  channelLabel,
  classifyResponseDeadline,
  CopyIdButton,
  DeskDetailError,
  formatSenderSummary,
  formatShortVietnamDateTime,
  formatTicketCode,
  initialsFromName,
  Notice,
  resolveDeskSource,
  scopeOptions,
  ticketStateTone,
  useDesk,
  type Desk,
} from "./shared";

type Messages = Awaited<ReturnType<typeof api.listSupportDeskMessages>>;
type RecordView = Awaited<ReturnType<typeof api.getSupportDeskTicket>>;
type History = NonNullable<Awaited<ReturnType<typeof api.getSupportTicketHistory>>["items"]>;
type AssigneeOption = Awaited<ReturnType<typeof api.listSupportTicketAssignees>>[number];
type QueueOption = Awaited<ReturnType<typeof api.listSupportTransferQueues>>[number];
type IncidentItem = NonNullable<
  Awaited<ReturnType<typeof api.listSupportIncidents>>["items"]
>[number];

type DialogCommand =
  | "assign"
  | "close"
  | "transfer"
  | "investigate"
  | "link"
  | "unlink"
  | "newIncident";

const actions = {
  ASSIGN: true,
  TRANSFER: true,
  LINK: true,
  UNLINK: true,
  INVESTIGATE: true,
  CLOSE: true,
  CHANNEL_RECEIPT: true,
  TECHNICAL_RESPONSE: true,
  REFUND_CLOCK: true,
} satisfies Record<NonNullable<History[number]["action"]>, true>;

const channels = { EMAIL: true, HOTLINE: true };

const rules = {
  TECHNICAL_24_WEEKDAY_V1: true,
  VALID_EMAIL_3D_V1: true,
  VERIFIED_PAYMENT_48H_V1: true,
  REFUND_APPROVED_7D_V1: true,
};

function label<K extends Parameters<Desk["t"]>[0]>(
  t: Desk["t"],
  known: Record<K, boolean>,
  code: string | undefined,
  fallback: Parameters<Desk["t"]>[0],
) {
  return t(code && Object.hasOwn(known, code) ? (code as K) : fallback);
}

function CalendarList({
  t,
  entries,
}: {
  t: Desk["t"];
  entries: [string, { version?: string; source?: string }][];
}) {
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-text-muted">{t("calendar")}</dt>
      <dd className="min-w-0">
        <ul className="space-y-1">
          {entries.map(([year, ref]) => (
            <li key={year}>
              <details>
                <summary className="cursor-pointer font-medium text-text">{year}</summary>
                <dl className="mt-1 grid gap-1.5 ps-3 text-caption">
                  <div className="flex flex-col gap-0.5">
                    <dt className="text-text-muted">{t("calendarVersion")}</dt>
                    <dd className="min-w-0 wrap-break-word text-text-secondary">
                      {ref.version || t("unknown")}
                    </dd>
                  </div>
                  <div className="flex flex-col gap-0.5">
                    <dt className="text-text-muted">{t("calendarSource")}</dt>
                    <dd className="min-w-0 wrap-break-word text-text-secondary">
                      {ref.source || t("unknown")}
                    </dd>
                  </div>
                </dl>
              </details>
            </li>
          ))}
        </ul>
      </dd>
    </div>
  );
}

function DetailSkeleton({ labelText }: { labelText: string }) {
  return (
    <div role="status" aria-busy="true" aria-label={labelText} className="grid gap-5">
      <div className="space-y-2">
        <Skeleton className="h-4 w-28" />
        <Skeleton className="h-8 w-2/3 max-w-lg" />
        <Skeleton className="h-4 w-1/2 max-w-md" />
      </div>
      <div className="grid gap-5 lg:grid-cols-[minmax(0,1fr)_22rem]">
        <Card padding="md" className="space-y-4">
          <Skeleton className="h-5 w-44" />
          <Skeleton className="h-24 w-full" />
          <Skeleton className="h-20 w-full" />
          <Skeleton className="h-24 w-full" />
        </Card>
        <div className="space-y-5">
          <Card padding="md" className="space-y-3">
            <Skeleton className="h-5 w-36" />
            <Skeleton className="h-4 w-full" />
            <Skeleton className="h-4 w-4/5" />
            <Skeleton className="h-4 w-3/4" />
          </Card>
          <Card padding="md" className="space-y-3">
            <Skeleton className="h-5 w-36" />
            <Skeleton className="h-16 w-full" />
          </Card>
        </div>
      </div>
    </div>
  );
}

function HeaderDeadlineChip({
  dueAt,
  state,
  nowMs,
  t,
}: {
  dueAt?: string;
  state?: RecordView["ticket"]["state"];
  nowMs: number;
  t: Desk["t"];
}) {
  const status = classifyResponseDeadline(dueAt, state, nowMs);
  if (!status || !dueAt) return null;
  const full = formatEventTime(dueAt) ?? dueAt;
  const tooltip = t("dueTooltip", { time: full });
  if (status === "overdue") {
    return (
      <Tooltip content={tooltip}>
        <StatusChip tone="danger" tabIndex={0}>
          {t("deadlineOverdue")}
        </StatusChip>
      </Tooltip>
    );
  }
  if (status === "soon") {
    return (
      <Tooltip content={tooltip}>
        <StatusChip tone="warning" tabIndex={0}>
          {t("deadlineDueSoon")}
        </StatusChip>
      </Tooltip>
    );
  }
  const shortTime = formatShortVietnamDateTime(dueAt) ?? dueAt;
  return (
    <Tooltip content={tooltip}>
      <span className="text-caption text-text-muted tabular-nums">
        {t("deadlineShort", { time: shortTime })}
      </span>
    </Tooltip>
  );
}

export function Detail({ id }: { id: string }) {
  const desk = useDesk();
  const { user, client, t } = desk;
  const queryClient = useQueryClient();
  const store = useGatedStore();
  const health = useRealtimeHealth();
  const filters = useSearchParams().toString();
  const canWrite = user?.realm === "MASTER" || !!user?.permissions.includes("SUPPORT.MODIFY");

  const ticketSource = useMemo(() => REALTIME_SOURCES.deskTicket.source(id), [id]);
  const messagesSource = useMemo(() => REALTIME_SOURCES.deskTicketMessages.source(id), [id]);
  const historySource = useMemo(() => REALTIME_SOURCES.deskTicketHistory.source(id), [id]);
  const detailQueryKey = useMemo(
    () => ["desk-ticket", user?.realm, user?.id, canWrite, id] as const,
    [canWrite, id, user?.id, user?.realm],
  );
  const sync = useRealtimeSyncController({
    topic: REALTIME_SOURCES.deskTicket.topic,
    topicKey: null,
    queryKey: detailQueryKey,
    enabled: !!user,
  });

  const query = useQuery({
    ...scopeOptions,
    meta: { [REALTIME_SOURCE_META_KEY]: true },
    refetchInterval: effectiveInterval(REALTIME_SOURCES.deskTicket.baseIntervalMs, health),
    queryKey: detailQueryKey,
    enabled: !!user,
    queryFn: () =>
      sync.trackQueryFn(async () => {
        const [record, messages] = await Promise.all([
          store.gatedFetch(
            ticketSource,
            () => api.getSupportDeskTicket(client(), id),
            { denyStatuses: REALTIME_SOURCES.deskTicket.denyStatuses, queryKey: detailQueryKey },
          ),
          store.gatedFetch(
            messagesSource,
            () => api.listSupportDeskMessages(client(), id),
            {
              denyStatuses: REALTIME_SOURCES.deskTicketMessages.denyStatuses,
              queryKey: detailQueryKey,
            },
          ),
        ]);
        // Queue-level read and modify scopes can differ even when a user holds both permission codes.
        if (canWrite) {
          await store
            .gatedFetch(historySource, () => api.getSupportTicketHistory(client(), id), {
              denyStatuses: REALTIME_SOURCES.deskTicketHistory.denyStatuses,
            })
            .catch(async (e) => {
              const status = getErrorStatus(e);
              if (status === 403 || status === 404) {
                const cached = queryClient
                  .getQueryCache()
                  .find({ queryKey: detailQueryKey, exact: true });
                if (cached && cached.state.data !== undefined) {
                  cached.setState({ data: undefined, dataUpdatedAt: 0 });
                }
                // Recheck the ticket to distinguish view-only history denial from a transfer during this request.
                await store.gatedFetch(
                  ticketSource,
                  () => api.getSupportDeskTicket(client(), id),
                  {
                    denyStatuses: REALTIME_SOURCES.deskTicket.denyStatuses,
                    queryKey: detailQueryKey,
                  },
                );
                return;
              }
              throw e;
            });
        }
        const acceptedHistorySnapshot = canWrite
          ? store.getAccepted<Awaited<ReturnType<typeof api.getSupportTicketHistory>>>(
              historySource,
            )
          : undefined;
        return {
          record,
          messages,
          history: acceptedHistorySnapshot?.items ?? [],
          editable: acceptedHistorySnapshot !== undefined,
        };
      }),
  });

  useEffect(() => {
    sync.bindRefetch(query.refetch);
  }, [sync, query.refetch]);
  const handleSync = useCallback(() => {
    sync.requestSync("resync");
  }, [sync]);
  useFallbackRefetch(REALTIME_SOURCES.deskTicket.baseIntervalMs, !!user, handleSync);

  const [lostStatus, setLostStatus] = useState<403 | 404 | null>(null);
  const rememberedBackHref = useListBackHref("/support");
  const backHref = filters
    ? listHref(filters, id)
    : `${rememberedBackHref}#ticket-${encodeURIComponent(id)}`;

  // Subscribe to TanStack Query's tracked data updates while reading gated accepted snapshots.
  void query.data;
  const ticketGateDenial = store.getGateDenial({ gate: "ticket-view", resource: id });
  const acceptedRecord = store.getAccepted<RecordView>(ticketSource, detailQueryKey);
  const messagesDenial = store.getDenial(messagesSource);
  const acceptedMessages = store.getAccepted<Messages>(messagesSource, detailQueryKey);
  const historyDenial = canWrite ? store.getDenial(historySource) : null;
  const acceptedHistory = canWrite
    ? store.getAccepted<Awaited<ReturnType<typeof api.getSupportTicketHistory>>>(historySource)
    : undefined;

  const ticketCode =
    !ticketGateDenial && lostStatus === null && acceptedRecord
      ? formatTicketCode(acceptedRecord.ticket.code, id)
      : null;

  useSetBreadcrumbLeaf(ticketCode);

  if (
    desk.loading ||
    (user && query.isPending && !acceptedRecord && !ticketGateDenial && lostStatus === null)
  ) {
    return <DetailSkeleton labelText={t("loading")} />;
  }

  // A failed poll keeps the open case (and any draft); lost access removes it until a new 2xx succeeds.
  if (!user || lostStatus !== null || ticketGateDenial !== null || !acceptedRecord) {
    const error =
      lostStatus !== null
        ? new api.DeskHttpError(lostStatus)
        : (ticketGateDenial ?? query.error);
    return (
      <DeskDetailError
        desk={desk}
        error={error}
        backHref={backHref}
        reload={() => {
          setLostStatus(null);
          void query.refetch();
        }}
      />
    );
  }

  const messagesDenied = messagesDenial !== null || acceptedMessages === undefined;
  const visibleMessages: Messages = messagesDenied
    ? { publicMessages: [], internalNotes: [], nextCursor: undefined }
    : acceptedMessages;
  const historyDenied = historyDenial !== null;
  const editable = canWrite && !historyDenied && acceptedHistory !== undefined;
  const visibleHistory: History = editable ? (acceptedHistory?.items ?? []) : [];

  return (
    <CaseFile
      key={[user.realm, user.id, id, acceptedRecord.queueId, editable].join(":")}
      id={id}
      backHref={backHref}
      desk={desk}
      record={acceptedRecord}
      messages={visibleMessages}
      messagesDenied={messagesDenied}
      history={visibleHistory}
      historyDenied={historyDenied}
      editable={editable}
      backgroundError={query.isError ? query.error : undefined}
      onLost={(error) => setLostStatus(getErrorStatus(error) === 404 ? 404 : 403)}
      reload={async () => {
        void queryClient.invalidateQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
        void queryClient.invalidateQueries({ queryKey: ["desk-queue"] });
        void queryClient.invalidateQueries({ queryKey: ["desk-refund-clock"] });
        await query.refetch({ throwOnError: true });
      }}
    />
  );
}

function QuestionConflictPanel({
  desk,
  conflict,
  outputId,
  onOpenAi,
}: {
  desk: Desk;
  conflict: NonNullable<RecordView["questionConflict"]>;
  outputId: string | null;
  onOpenAi: () => void;
}) {
  const { tQuestion } = desk;
  const count = conflict.reportCount ?? 0;
  return (
    <Card padding="md" className="space-y-3">
      <SectionTitle
        title={tQuestion("conflictHeading")}
        count={tQuestion("reportCount", { count })}
      />
      <dl className="grid gap-x-4 gap-y-2 text-body sm:grid-cols-[max-content_minmax(0,1fr)] [&>dt]:text-text-secondary">
        {conflict.versionNo != null && (
          <>
            <dt>{tQuestion("versionNo")}</dt>
            <dd className="tabular-nums">
              {tQuestion("versionValue", { version: conflict.versionNo })}
            </dd>
          </>
        )}
        <dt>{tQuestion("reportsLabel")}</dt>
        <dd className="tabular-nums">{count}</dd>
        <dt>{tQuestion("descriptionLabel")}</dt>
        <dd className="whitespace-pre-wrap text-text">{conflict.description}</dd>
      </dl>
      {outputId && (
        <div className="pt-1">
          <Button type="button" variant="secondary" size="sm" onClick={onOpenAi}>
            {tQuestion("openAiOutput")}
          </Button>
        </div>
      )}
    </Card>
  );
}

function CaseFile({
  id,
  backHref,
  desk,
  record,
  messages,
  messagesDenied,
  history,
  historyDenied,
  editable,
  backgroundError,
  onLost,
  reload,
}: {
  id: string;
  backHref: string;
  desk: Desk;
  record: RecordView;
  messages: Messages;
  messagesDenied: boolean;
  history: History;
  historyDenied: boolean;
  editable: boolean;
  backgroundError?: unknown;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  const { client, t, tQuestion, user } = desk;
  const locale = useLocale();
  const tForbidden = useTranslations("forbidden");
  const search = useSearchParams();
  const sourceContext = new URLSearchParams({ supportTicket: id });
  const queue = cleanFilter(new URLSearchParams(search.toString())).toString();
  const auditReturnTo = "/support/" + id + (queue ? "?" + queue : "");
  if (queue) sourceContext.set("queue", queue);

  const [nowMs, setNowMs] = useState(() => Date.now());
  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 60_000);
    return () => window.clearInterval(timer);
  }, []);

  const [cmd, setCmd] = useState<DialogCommand | null>(null);
  const [version, setVersion] = useState(record.version);
  const [reply, setReply] = useState("");
  const [closeReply, setCloseReply] = useState("");
  const [note, setNote] = useState("");
  const [reason, setReason] = useState("");
  const [selectedAssigneeKey, setSelectedAssigneeKey] = useState("");
  const [selectedIncidentId, setSelectedIncidentId] = useState("");
  const [selectedQueueId, setSelectedQueueId] = useState("");
  const [pending, setPending] = useState(false);
  const [activeAction, setActiveAction] = useState<
    "claim" | "reply" | "note" | DialogCommand | null
  >(null);
  const [status, setStatus] = useState<"conflict" | "uncertain" | null>(null);
  const [dialogError, setDialogError] = useState<string | null>(null);
  const [aiDrawerOpen, setAiDrawerOpen] = useState(false);
  const [outageOpen, setOutageOpen] = useState(false);
  const [channelReceiptOpen, setChannelReceiptOpen] = useState(false);

  const lock = useRef(false);
  const keys = useRef({ reply: "", note: "" });
  const loadSupportFileRef = useRef<(fid: string) => Promise<Blob>>(async () => {
    throw new Error("Loader not ready");
  });
  const replyTextareaRef = useRef<HTMLTextAreaElement | null>(null);
  const replyInputId = useId();

  useEffect(() => {
    const el = replyTextareaRef.current;
    if (!el) return;
    if (
      typeof CSS !== "undefined" &&
      typeof CSS.supports === "function" &&
      CSS.supports("field-sizing", "content")
    ) {
      return;
    }
    el.style.height = "auto";
    el.style.height = `${Math.min(el.scrollHeight, 160)}px`;
  }, [reply]);

  const readonly = record.ticket.state === "RESOLVED" || !editable;
  const changed = cmd !== null && version !== record.version;
  const blocked = status === "conflict" || status === "uncertain";

  const assigneesQuery = useQuery({
    queryKey: ["desk-ticket-assignees", user?.realm, user?.id, id, record.queueId],
    enabled: !!user && !readonly,
    retry: false,
    queryFn: () => api.listSupportTicketAssignees(client(), id).catch(() => [] as AssigneeOption[]),
  });

  const transferQueuesQuery = useQuery({
    queryKey: ["desk-ticket-transfer-queues", user?.realm, user?.id, id, record.queueId],
    enabled: !!user && !readonly,
    retry: false,
    queryFn: () => api.listSupportTransferQueues(client(), id).catch(() => [] as QueueOption[]),
  });

  const incidentsQuery = useQuery({
    queryKey: ["desk-incidents-options", user?.realm, user?.id, record.queueId],
    enabled: !!user && !readonly,
    retry: false,
    queryFn: async () => {
      const page = await api.listSupportIncidents(client(), { size: 100 }).catch(() => null);
      return page?.items ?? ([] as IncidentItem[]);
    },
  });

  const assignees = useMemo(() => assigneesQuery.data ?? [], [assigneesQuery.data]);
  const transferQueues = useMemo(() => transferQueuesQuery.data ?? [], [transferQueuesQuery.data]);
  const allIncidents = useMemo(() => incidentsQuery.data ?? [], [incidentsQuery.data]);
  const availableIncidents = useMemo(
    () => allIncidents.filter((inc) => inc.incidentId && inc.incidentId !== record.incident?.incidentId),
    [allIncidents, record.incident?.incidentId],
  );

  const ticketCode = formatTicketCode(record.ticket.code, id);
  const sender = formatSenderSummary(record);
  const senderPrimary =
    sender.primary ??
    (!record.ownerId && (record.channel === "SYSTEM" || record.ticket.category === "QUESTION")
      ? tQuestion("noOwner")
      : t("unknownAccount"));
  const senderDisplay = sender.secondary ? `${senderPrimary} (${sender.secondary})` : senderPrimary;
  const assigneeDisplay = record.assignee
    ? record.assignee.displayName?.trim() ||
      record.assignee.username?.trim() ||
      t("assignedFallback")
    : t("unassigned");
  const assigneeSecondary =
    record.assignee?.displayName?.trim() &&
    record.assignee?.username?.trim() &&
    record.assignee.username.trim() !== record.assignee.displayName.trim()
      ? record.assignee.username.trim()
      : null;
  const headerTitle =
    record.summary?.trim() ||
    t("fallbackTitle", {
      category: categoryLabel(record.ticket.category, desk),
      code: ticketCode,
    });
  const dialogSubtitle = [
    ticketCode,
    record.summary ? record.summary.slice(0, 72) + (record.summary.length > 72 ? "…" : "") : null,
    senderPrimary,
  ]
    .filter(Boolean)
    .join(" · ");

  const source = resolveDeskSource(record.destination);
  const aiOutputId =
    source?.kind === "AI_OUTPUT" ? source.outputId : (record.questionConflict?.outputId ?? null);

  const canClaim = !readonly && !record.assignee;
  const canClose = !readonly && record.ticket.state === "IN_PROGRESS";
  const canAssign = !readonly;
  const canCreateIncident = !readonly && Boolean(record.queueId);
  const canLinkIncident = !readonly && !record.incident && availableIncidents.length > 0;
  const canUnlinkIncident = !readonly && Boolean(record.incident);
  const canTransfer = !readonly && transferQueues.length > 0;
  const outageDisabledReason = !record.incident
    ? t("outageDisabledNoIncident")
    : !record.ownerId
      ? t("outageDisabledNoOwner")
      : null;
  const canAssessOutage = !readonly && outageDisabledReason === null;

  const currentAssigneeKey = record.assignee
    ? `${record.assignee.realm}:${record.assignee.id}`
    : "";
  const selfOption = useMemo(
    () =>
      user
        ? assignees.find((a) => a.id === user.id && a.realm === user.realm) ?? null
        : null,
    [assignees, user],
  );
  const canQuickAssignSelf =
    selfOption !== null && `${selfOption.realm}:${selfOption.id}` !== currentAssigneeKey;

  const selectedAssignee = useMemo(() => {
    if (!selectedAssigneeKey) return null;
    const [realm, assigneeId] = selectedAssigneeKey.split(":");
    return assignees.find((a) => a.realm === realm && a.id === assigneeId) ?? null;
  }, [assignees, selectedAssigneeKey]);

  const assigneeSelectOptions = useMemo<SelectOption[]>(
    () =>
      assignees.map((option) => {
        const key = `${option.realm}:${option.id}`;
        const display = option.displayName || option.username || t("unknown");
        const secondary = [
          option.username && option.username !== display ? option.username : null,
          option.emailMasked,
        ]
          .filter(Boolean)
          .join(" · ");
        const isCurrent = key === currentAssigneeKey;
        return {
          value: key,
          disabled: isCurrent,
          textValue: [
            display,
            option.username,
            option.emailMasked,
            option.platformAdmin ? t("platformAdminBadge") : "",
          ]
            .filter(Boolean)
            .join(" "),
          label: (
            <span className="flex min-w-0 items-center gap-2.5">
              <UserAvatar
                src={option.avatarUrl}
                initials={initialsFromName(display)}
                className="size-7 bg-primary-50 text-caption font-semibold text-primary-text"
              />
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="flex flex-wrap items-center gap-1.5">
                  <span className="truncate font-medium text-text">{display}</span>
                  {option.platformAdmin && (
                    <Badge className="px-1.5 py-0">{t("platformAdminBadge")}</Badge>
                  )}
                  {isCurrent && <Badge className="px-1.5 py-0">{t("currentAssigneeTag")}</Badge>}
                </span>
                {secondary && (
                  <span className="truncate text-caption text-text-muted">{secondary}</span>
                )}
              </span>
            </span>
          ),
        };
      }),
    [assignees, currentAssigneeKey, t],
  );

  const linkIncidentOptions = useMemo<SelectOption[]>(
    () =>
      availableIncidents
        .filter((inc): inc is IncidentItem & { incidentId: string } => Boolean(inc.incidentId))
        .map((inc) => {
          const code = inc.code ?? "";
          const title = inc.title ?? t("incident");
          return {
            value: inc.incidentId,
            textValue: `${code} ${title}`.trim(),
            label: (
              <span className="flex min-w-0 items-center gap-2">
                {code && <span className="text-caption text-text-muted tabular-nums">{code}</span>}
                <span className="truncate text-text">{title}</span>
              </span>
            ),
          };
        }),
    [availableIncidents, t],
  );

  const unlinkIncidentOptions = useMemo<SelectOption[]>(() => {
    if (!record.incident) return [];
    const { incidentId, code, title } = record.incident;
    return [
      {
        value: incidentId,
        textValue: `${code} ${title}`,
        label: (
          <span className="flex min-w-0 items-center gap-2">
            <span className="text-caption text-text-muted tabular-nums">{code}</span>
            <span className="truncate text-text">{title}</span>
          </span>
        ),
      },
    ];
  }, [record.incident]);

  const transferQueueOptions = useMemo<SelectOption[]>(
    () =>
      transferQueues
        .filter((q): q is QueueOption & { queueId: string } => Boolean(q.queueId))
        .map((q) => {
          const text = groupLabel(q, locale, t("unknown"));
          return {
            value: q.queueId,
            textValue: groupSearchText(q) || text,
            label: text,
          };
        }),
    [transferQueues, locale, t],
  );

  function openDialog(nextCmd: DialogCommand) {
    setVersion(record.version);
    setCmd(nextCmd);
    setReason("");
    setCloseReply("");
    setSelectedAssigneeKey("");
    setSelectedIncidentId(nextCmd === "unlink" ? (record.incident?.incidentId ?? "") : "");
    setSelectedQueueId("");
    setDialogError(null);
  }

  async function readAgain() {
    try {
      await reload();
      setStatus(null);
      setCmd(null);
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) onLost(e);
      else setStatus("uncertain");
    }
  }

  async function claimNow() {
    if (!user || readonly || !canClaim || blocked || lock.current) return;
    lock.current = true;
    setPending(true);
    setActiveAction("claim");
    try {
      await api.assignSupportTicket(client(), id, { expectedVersion: record.version });
      toast.success(t("toastClaimed"));
      await reload();
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) onLost(e);
      else setStatus(getErrorStatus(e) === 409 ? "conflict" : "uncertain");
    } finally {
      lock.current = false;
      setPending(false);
      setActiveAction(null);
    }
  }

  async function sendInlineMessage(kind: "reply" | "note") {
    const body = (kind === "reply" ? reply : note).trim();
    if (!user || readonly || !body || blocked || lock.current) return;
    lock.current = true;
    setPending(true);
    setActiveAction(kind);
    try {
      const messageKey = (keys.current[kind] ||= crypto.randomUUID());
      const r =
        kind === "note"
          ? await api.addInternalSupportNote(client(), id, {
              expectedVersion: record.version,
              messageKey,
              internalText: body,
            })
          : await api.replyToSupportTicket(client(), id, {
              expectedVersion: record.version,
              messageKey,
              publicText: body,
            });
      if (r.result !== "RECORDED") throw Error("Missing receipt");
      keys.current[kind] = "";
      if (kind === "note") {
        setNote("");
        toast.success(t("toastNoteSaved"));
      } else {
        setReply("");
        toast.success(t("toastReplySent"));
      }
      await reload();
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) onLost(e);
      else setStatus(getErrorStatus(e) === 409 ? "conflict" : "uncertain");
    } finally {
      lock.current = false;
      setPending(false);
      setActiveAction(null);
    }
  }

  const dialogValid = useMemo(() => {
    if (!cmd || readonly || changed || blocked) return false;
    switch (cmd) {
      case "assign":
        return Boolean(selectedAssignee && selectedAssigneeKey !== currentAssigneeKey);
      case "close":
        return Boolean(closeReply.trim() && reason.trim());
      case "investigate":
      case "newIncident":
        return Boolean(reason.trim());
      case "link":
      case "unlink":
        return Boolean(selectedIncidentId && reason.trim());
      case "transfer":
        return Boolean(selectedQueueId && reason.trim());
    }
  }, [
    cmd,
    readonly,
    changed,
    blocked,
    selectedAssignee,
    selectedAssigneeKey,
    currentAssigneeKey,
    closeReply,
    reason,
    selectedIncidentId,
    selectedQueueId,
  ]);

  async function submitDialog() {
    if (!user || !cmd || !dialogValid || lock.current) return;
    lock.current = true;
    setPending(true);
    setActiveAction(cmd);
    setDialogError(null);
    const v = { expectedVersion: version };
    try {
      if (cmd === "assign" && selectedAssignee?.id && selectedAssignee.realm) {
        await api.assignSupportTicket(client(), id, {
          ...v,
          recipient: { realm: selectedAssignee.realm, id: selectedAssignee.id },
        });
        toast.success(t("toastAssigned"));
      } else if (cmd === "newIncident") {
        if (!record.queueId) return;
        const created = await api.createSupportIncident(client(), {
          queueId: record.queueId,
          title: reason.trim(),
        });
        if (!created.incidentId) throw Error("No incident receipt");
        toast.success(t("toastIncidentCreated"));
        void incidentsQuery.refetch();
        if (!record.incident) {
          setCmd("link");
          setReason("");
          setSelectedIncidentId(created.incidentId);
          return;
        }
      } else if (cmd === "transfer") {
        await api.transferSupportTicket(client(), id, {
          ...v,
          destinationQueueId: selectedQueueId,
          reason: reason.trim(),
        });
        toast.success(t("toastTransferred"));
      } else if (cmd === "link" || cmd === "unlink") {
        await api.linkSupportTicket(client(), id, {
          ...v,
          incidentId: selectedIncidentId,
          reason: reason.trim(),
          action: cmd === "link" ? "LINK" : "UNLINK",
        });
        toast.success(t(cmd === "link" ? "toastLinked" : "toastUnlinked"));
      } else if (cmd === "investigate") {
        await api.investigateSupportTicket(client(), id, { ...v, basis: reason.trim() });
        toast.success(t("toastInvestigated"));
      } else if (cmd === "close") {
        await api.closeSupportTicket(client(), id, {
          ...v,
          publicResponse: closeReply.trim(),
          conclusion: reason.trim(),
        });
        toast.success(t("toastClosed"));
      }
      setCmd(null);
      await reload();
    } catch (e) {
      if (
        e instanceof api.DeskHttpError &&
        e.status === 409 &&
        e.code === "SUPPORT_GROUP_INACTIVE"
      ) {
        if (cmd === "transfer") {
          setDialogError(t("transferGroupInactive"));
          setSelectedQueueId("");
          void transferQueuesQuery.refetch();
        } else if (cmd === "newIncident") {
          setDialogError(t("incidentGroupInactive"));
        } else {
          setStatus("conflict");
        }
      } else if (isAccessDeniedStatus(getErrorStatus(e))) {
        onLost(e);
      } else {
        setStatus(getErrorStatus(e) === 409 ? "conflict" : "uncertain");
      }
    } finally {
      lock.current = false;
      setPending(false);
      setActiveAction(null);
    }
  }

  async function loadSupportFile(fid: string): Promise<Blob> {
    try {
      return await api.getDeskSupportFile(client(), fid);
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) onLost(e);
      throw e;
    }
  }
  useEffect(() => {
    loadSupportFileRef.current = loadSupportFile;
  });

  async function downloadFile(fid: string, name: string) {
    try {
      const blob = await loadSupportFile(fid);
      const url = URL.createObjectURL(blob);
      try {
        const a = document.createElement("a");
        a.href = url;
        a.download = name;
        a.click();
      } finally {
        setTimeout(() => URL.revokeObjectURL(url), 0);
      }
    } catch (e) {
      if (!isAccessDeniedStatus(getErrorStatus(e))) setStatus("uncertain");
    }
  }

  const orderedPublicMessages = useMemo(
    () => [...messages.publicMessages].reverse(),
    [messages.publicMessages],
  );
  const chatMessages = useMemo<SupportChatMessage[]>(
    () =>
      orderedPublicMessages.map((m, index) => {
        const isStaff = m.kind === "REPLY" || m.kind === "CONCLUSION";
        return {
          id: m.messageId ?? `msg-${index}`,
          side: isStaff ? "self" : "other",
          authorLabel: isStaff ? t("authorStaff") : senderPrimary,
          sentAt: m.receivedAt,
          text: m.text ?? "",
          tone: m.kind === "CONCLUSION" ? "conclusion" : "default",
          attachments: (m.files ?? [])
            .filter((f): f is { id: string; name: string } => Boolean(f.id && f.name))
            .map((f) => ({
              id: f.id,
              name: f.name,
              load: () => loadSupportFileRef.current(f.id),
            })),
        };
      }),
    [orderedPublicMessages, senderPrimary, t],
  );
  const orderedInternalNotes = useMemo(
    () => [...messages.internalNotes].reverse(),
    [messages.internalNotes],
  );

  const receivedShort = record.ticket.receivedAt
    ? formatShortVietnamDateTime(record.ticket.receivedAt)
    : null;
  const receivedFull = record.ticket.receivedAt
    ? formatEventTime(record.ticket.receivedAt)
    : null;

  const outageMenuItem = canAssessOutage ? (
    <DropdownMenuItem onSelect={() => setOutageOpen(true)}>
      <CalendarClock aria-hidden />
      {t("outageAssessment")}
    </DropdownMenuItem>
  ) : (
    <Tooltip content={outageDisabledReason} side="left">
      <span className="block" title={outageDisabledReason ?? undefined}>
        <DropdownMenuItem disabled>
          <CalendarClock aria-hidden />
          {t("outageAssessment")}
        </DropdownMenuItem>
      </span>
    </Tooltip>
  );

  const headerActions = !readonly ? (
    <div className="flex flex-wrap items-center gap-2">
      {record.ticket.state === "NEW" && canClaim && (
        <Button
          type="button"
          disabled={pending || blocked}
          loading={pending && activeAction === "claim"}
          onClick={() => void claimNow()}
        >
          <UserCheck aria-hidden className="size-4" />
          {t("claim")}
        </Button>
      )}
      {canClose && (
        <Button
          type="button"
          disabled={pending || blocked}
          onClick={() => openDialog("close")}
        >
          {t("close")}
        </Button>
      )}
      {record.ticket.state === "IN_PROGRESS" && canClaim && (
        <Button
          type="button"
          variant="secondary"
          disabled={pending || blocked}
          loading={pending && activeAction === "claim"}
          onClick={() => void claimNow()}
        >
          <UserCheck aria-hidden className="size-4" />
          {t("claim")}
        </Button>
      )}
      {canAssign && (
        <Button
          type="button"
          variant="secondary"
          disabled={pending || blocked}
          onClick={() => openDialog("assign")}
        >
          <UserPlus aria-hidden className="size-4" />
          {t("assign")}
        </Button>
      )}
      <DropdownMenu>
        <DropdownMenuTrigger asChild>
          <Button type="button" variant="secondary" disabled={pending || blocked}>
            {t("moreActions")}
            <ChevronDown aria-hidden className="size-4" />
          </Button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end" className="min-w-56">
          <DropdownMenuLabel>{t("menuGroupInvestigation")}</DropdownMenuLabel>
          <DropdownMenuItem onSelect={() => openDialog("investigate")}>
            <ClipboardCheck aria-hidden />
            {t("investigate")}
          </DropdownMenuItem>

          <DropdownMenuSeparator />
          <DropdownMenuLabel>{t("menuGroupIncident")}</DropdownMenuLabel>
          {canCreateIncident && (
            <DropdownMenuItem onSelect={() => openDialog("newIncident")}>
              <PlusCircle aria-hidden />
              {t("newIncident")}
            </DropdownMenuItem>
          )}
          {canLinkIncident && (
            <DropdownMenuItem onSelect={() => openDialog("link")}>
              <Link2 aria-hidden />
              {t("link")}
            </DropdownMenuItem>
          )}
          {canUnlinkIncident && (
            <DropdownMenuItem destructive onSelect={() => openDialog("unlink")}>
              <Unlink2 aria-hidden />
              {t("unlink")}
            </DropdownMenuItem>
          )}
          {outageMenuItem}

          {canTransfer && (
            <>
              <DropdownMenuSeparator />
              <DropdownMenuLabel>{t("menuGroupCoordination")}</DropdownMenuLabel>
              <DropdownMenuItem onSelect={() => openDialog("transfer")}>
                <ArrowRightLeft aria-hidden />
                {t("transfer")}
              </DropdownMenuItem>
            </>
          )}
        </DropdownMenuContent>
      </DropdownMenu>
    </div>
  ) : undefined;

  return (
    <section className="grid w-full min-w-0 gap-5 break-words">
      {backgroundError ? (
        <Notice desk={desk} error={backgroundError} reload={() => void readAgain()} />
      ) : null}

      {status && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/40 bg-warning-bg px-4 py-3 text-body text-warning"
        >
          <span>{t(status)}</span>
          <Button type="button" variant="secondary" size="sm" onClick={() => void readAgain()}>
            {t("retry")}
          </Button>
        </div>
      )}

      <DetailHeader
        back={{ href: backHref, label: t("back") }}
        linkComponent={Link}
        title={headerTitle}
        chips={
          <>
            <StatusChip tone={ticketStateTone(record.ticket.state)}>
              {t(record.ticket.state)}
            </StatusChip>
            <ListCardTag>{categoryLabel(record.ticket.category, desk)}</ListCardTag>
            {record.channel && <Badge>{channelLabel(record.channel, desk)}</Badge>}
            {historyDenied && (
              <StatusChip tone="warning">{t("inlineReadonlyChip")}</StatusChip>
            )}
          </>
        }
        description={
          <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-body text-text-secondary">
            <span className="inline-flex items-center gap-1">
              <span className="font-medium text-text tabular-nums">{ticketCode}</span>
              <CopyIdButton
                value={ticketCode}
                label={t("copyId", { target: t("code") })}
                copiedLabel={t("copied")}
              />
            </span>
            <span aria-hidden className="text-text-muted">·</span>
            <span>
              <span className="text-text-muted">{t("sender")}: </span>
              <span className="font-medium text-text">{senderDisplay}</span>
            </span>
            {receivedShort && receivedFull && (
              <>
                <span aria-hidden className="text-text-muted">·</span>
                <Tooltip content={t("receivedTooltip", { time: receivedFull })}>
                  <span className="text-caption text-text-muted tabular-nums">
                    {t("receivedShort", { time: receivedShort })}
                  </span>
                </Tooltip>
              </>
            )}
            {record.responseDueAt && record.ticket.state !== "RESOLVED" && (
              <>
                <span aria-hidden className="text-text-muted">·</span>
                <HeaderDeadlineChip
                  dueAt={record.responseDueAt}
                  state={record.ticket.state}
                  nowMs={nowMs}
                  t={t}
                />
              </>
            )}
          </div>
        }
        actions={headerActions}
      />

      {historyDenied && (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-lg border border-warning bg-warning-bg px-3.5 py-3 text-body text-warning"
        >
          <Lock aria-hidden className="mt-0.5 size-4 shrink-0" />
          <div className="min-w-0">
            <p className="font-semibold">{t("inlineReadonlyBannerTitle")}</p>
            <p className="mt-0.5 text-caption text-text-secondary">
              {t("inlineReadonlyBannerDesc")}
            </p>
          </div>
        </div>
      )}

      <div className="grid min-w-0 gap-5 lg:grid-cols-[minmax(0,1fr)_22rem] lg:items-start">
        {/* Cột trái: lỗi câu hỏi (nếu có) + luồng hội thoại + ô phản hồi công khai */}
        <div className="flex min-w-0 flex-col gap-5">
          {record.ticket.category === "QUESTION" && record.questionConflict && (
            <QuestionConflictPanel
              desk={desk}
              conflict={record.questionConflict}
              outputId={aiOutputId}
              onOpenAi={() => setAiDrawerOpen(true)}
            />
          )}

          <Card padding="none" className="overflow-hidden">
            {/* Thanh đầu khung chat gọn như bên học viên (UNI-3185). */}
            <div className="border-b border-border px-4 py-2.5 sm:px-5">
              <h2 className="text-label font-semibold text-text">
                {t("conversation")}
                {orderedPublicMessages.length > 0 && (
                  <span className="ms-1.5 font-normal text-text-muted tabular-nums">
                    {orderedPublicMessages.length}
                  </span>
                )}
              </h2>
            </div>

            {messagesDenied ? (
              <div role="alert" className="flex flex-col items-center gap-2.5 p-6 text-center">
                <span
                  aria-hidden
                  className="inline-flex size-11 items-center justify-center rounded-lg bg-danger-bg text-danger"
                >
                  <Lock className="size-5" />
                </span>
                <p className="text-caption font-semibold tracking-wider text-danger uppercase">
                  {tForbidden("eyebrow")}
                </p>
                <p className="text-body font-semibold text-text">
                  {t("inlineMessagesDeniedTitle")}
                </p>
                <p className="max-w-prose text-caption text-text-muted">
                  {t("inlineMessagesDeniedDesc")}
                </p>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => void readAgain()}
                >
                  {t("inlineDeniedReload")}
                </Button>
              </div>
            ) : (
              <SupportChatThread
                messages={chatMessages}
                className="rounded-none border-0"
                labels={{
                  logLabel: t("conversation"),
                  emptyTitle: t("emptyConversation"),
                  emptyDescription: undefined,
                  conclusionBadge: t("conclusion"),
                }}
                composer={
                  !readonly ? (
                    <div>
                      <label htmlFor={replyInputId} className="sr-only">
                        {t("reply")}
                      </label>
                      <div className="flex min-w-0 items-end gap-1 rounded-xl border border-border bg-surface p-1 ps-3 transition-colors duration-(--duration-fast) ease-(--ease-out) focus-within:border-primary-600 motion-reduce:transition-none">
                        <textarea
                          ref={replyTextareaRef}
                          id={replyInputId}
                          rows={1}
                          maxLength={8000}
                          placeholder={t("replyPlaceholder")}
                          value={reply}
                          onChange={(e) => {
                            if (reply !== e.target.value) keys.current.reply = "";
                            setReply(e.target.value);
                          }}
                          onKeyDown={(e) => {
                            if (
                              (e.ctrlKey || e.metaKey) &&
                              e.key === "Enter" &&
                              !e.nativeEvent.isComposing &&
                              e.keyCode !== 229
                            ) {
                              e.preventDefault();
                              if (reply.trim() && !pending && !blocked) {
                                void sendInlineMessage("reply");
                              }
                            }
                          }}
                          className="h-auto min-h-10 max-h-40 min-w-0 flex-1 resize-none overflow-y-auto bg-transparent py-2 text-body text-text placeholder:text-text-placeholder [field-sizing:content] focus:outline-hidden disabled:cursor-not-allowed disabled:text-text-muted"
                        />
                        <button
                          type="button"
                          aria-label={t("sendReply")}
                          title={t("sendReply")}
                          disabled={!reply.trim() || pending || blocked}
                          aria-busy={pending && activeAction === "reply"}
                          onClick={() => void sendInlineMessage("reply")}
                          className={cn(
                            "inline-flex size-10 shrink-0 items-center justify-center rounded-lg text-primary-text transition-colors duration-(--duration-fast) ease-(--ease-out) hover:bg-primary-50 disabled:pointer-events-none disabled:text-text-muted disabled:opacity-50 motion-reduce:transition-none",
                            focusRing,
                          )}
                        >
                          {pending && activeAction === "reply" ? (
                            <Loader2 aria-hidden className="size-5 animate-spin motion-reduce:animate-none" />
                          ) : (
                            <Send aria-hidden className="size-5" />
                          )}
                        </button>
                      </div>
                    </div>
                  ) : record.ticket.state === "RESOLVED" ? (
                    <p className="text-caption text-text-muted">{t("resolvedReadonlyHint")}</p>
                  ) : historyDenied ? (
                    <p className="text-caption text-text-muted">{t("inlineReadonlyFoot")}</p>
                  ) : undefined
                }
              />
            )}
          </Card>
        </div>

        {/* Cột phải: Thông tin phiếu, Ghi chú nội bộ, Lịch sử xử lý */}
        <div className="flex min-w-0 flex-col gap-5">
          <Card padding="md" className="space-y-4">
            <SectionTitle title={t("ticketInfo")} />
            <dl className="grid gap-3 text-body">
              <div className="flex flex-col gap-0.5">
                <dt className="text-caption text-text-muted">{t("code")}</dt>
                <dd className="inline-flex items-center gap-1">
                  <span className="font-medium text-text tabular-nums">{ticketCode}</span>
                  <CopyIdButton
                    value={ticketCode}
                    label={t("copyId", { target: t("code") })}
                    copiedLabel={t("copied")}
                  />
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt className="text-caption text-text-muted">{t("sender")}</dt>
                <dd className="flex flex-col">
                  <span className="font-medium text-text">{senderPrimary}</span>
                  {sender.secondary && (
                    <span className="text-caption text-text-muted">{sender.secondary}</span>
                  )}
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt className="text-caption text-text-muted">{t("assigneeColumn")}</dt>
                <dd className="flex flex-col gap-0.5">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span
                      className={record.assignee ? "font-medium text-text" : "text-text-muted"}
                    >
                      {assigneeDisplay}
                    </span>
                    {record.assignee?.realm === "MASTER" && (
                      <Badge className="px-1.5 py-0">{t("platformAdminBadge")}</Badge>
                    )}
                  </div>
                  {assigneeSecondary && (
                    <span className="text-caption text-text-muted">{assigneeSecondary}</span>
                  )}
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt className="text-caption text-text-muted">{t("teamLabel")}</dt>
                <dd className="text-text">
                  {groupLabel(record, locale, t("unknown"))}
                </dd>
              </div>

              <div className="flex flex-col gap-0.5">
                <dt className="text-caption text-text-muted">{t("received")}</dt>
                <dd className="text-text">
                  <EventTime value={record.ticket.receivedAt} inDefinition />
                </dd>
              </div>

              {(source || record.ticket.category !== "OTHER") && (
                <div className="flex flex-col gap-1">
                  <dt className="text-caption text-text-muted">{t("relatedObject")}</dt>
                  <dd className="flex flex-col items-start gap-1">
                    {source?.kind === "ORDER" && user?.permissions.includes("ORDER.VIEW") ? (
                      <>
                        {record.destination?.label && (
                          <span className="text-caption text-text-secondary tabular-nums">
                            {record.destination.label}
                          </span>
                        )}
                        <Link
                          className="inline-flex items-center gap-1 text-label font-medium text-primary-text hover:underline"
                          href={"/orders/" + encodeURIComponent(source.key) + "?" + sourceContext}
                        >
                          {t("order")}
                          <ExternalLink aria-hidden className="size-3.5" />
                        </Link>
                      </>
                    ) : source?.kind === "ATTEMPT" && user?.permissions.includes("ATTEMPT.VIEW") ? (
                      <>
                        {record.destination?.label && (
                          <span className="text-caption text-text-secondary">
                            {record.destination.label}
                          </span>
                        )}
                        <Link
                          className="inline-flex items-center gap-1 text-label font-medium text-primary-text hover:underline"
                          href={"/attempts/" + encodeURIComponent(source.key) + "?" + sourceContext}
                        >
                          {t("attempt")}
                          <ExternalLink aria-hidden className="size-3.5" />
                        </Link>
                      </>
                    ) : source?.kind === "AI_OUTPUT" ? (
                      <Button
                        type="button"
                        variant="link"
                        size="sm"
                        className="h-auto px-0"
                        onClick={() => setAiDrawerOpen(true)}
                      >
                        {tQuestion(
                          record.ticket.category === "QUESTION" ? "openAiOutput" : "openSource",
                        )}
                      </Button>
                    ) : (
                      <span className="text-caption text-text-muted">{t("noSource")}</span>
                    )}
                  </dd>
                </div>
              )}

              {record.incident && (
                <div className="flex flex-col gap-0.5">
                  <dt className="text-caption text-text-muted">{t("incident")}</dt>
                  <dd>
                    <Link
                      href={"/support/incidents/" + encodeURIComponent(record.incident.incidentId)}
                      className="inline-flex flex-wrap items-center gap-1.5 text-label font-medium text-primary-text hover:underline"
                    >
                      <span className="text-caption tabular-nums">{record.incident.code}</span>
                      <span>{record.incident.title}</span>
                    </Link>
                  </dd>
                </div>
              )}

              {record.responseDueAt && record.ticket.state !== "RESOLVED" && (
                <div className="flex flex-col gap-1">
                  <dt className="text-caption text-text-muted">{t("responseDue")}</dt>
                  <dd className="flex flex-wrap items-center gap-2">
                    <HeaderDeadlineChip
                      dueAt={record.responseDueAt}
                      state={record.ticket.state}
                      nowMs={nowMs}
                      t={t}
                    />
                    <span className="text-caption text-text-secondary">
                      <EventTime value={record.responseDueAt} inDefinition />
                    </span>
                  </dd>
                </div>
              )}
            </dl>

            {user?.permissions.includes("ORDER.VIEW") &&
              record.destination?.kind === "ORDER" &&
              record.destination.grantClock && (
                <div className="border-t border-border pt-4">
                  <GrantDeadline desk={desk} clock={record.destination.grantClock} />
                </div>
              )}

            {!readonly && (
              <div className="space-y-2 border-t border-border pt-4">
                <h3 className="text-label font-semibold text-text">{t("receiptMilestones")}</h3>
                <div className="flex flex-wrap gap-2">
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    disabled={pending || blocked}
                    onClick={() => setChannelReceiptOpen(true)}
                  >
                    <PhoneCall aria-hidden className="size-3.5" />
                    {t("recordChannelReceipt")}
                  </Button>
                </div>
              </div>
            )}

            {editable && record.ticket.category === "ORDER" && (
              <div className="border-t border-border pt-4">
                <RefundDeadlines
                  desk={desk}
                  id={id}
                  ticketVersion={record.version}
                  subtitle={dialogSubtitle}
                  canRecord={!readonly && !pending && !blocked}
                  onLost={onLost}
                  reload={reload}
                />
              </div>
            )}
          </Card>

          <Card padding="md" className="space-y-4">
            <SectionTitle
              title={t("notes")}
              count={
                orderedInternalNotes.length > 0 ? String(orderedInternalNotes.length) : undefined
              }
            />
            {orderedInternalNotes.length > 0 ? (
              <ul className="space-y-2.5">
                {orderedInternalNotes.map((m) => (
                  <li
                    key={m.messageId}
                    className="space-y-1.5 rounded-lg border border-border bg-subtle/50 p-3"
                  >
                    {m.receivedAt && (
                      <div className="text-caption text-text-muted">
                        <EventTime value={m.receivedAt} />
                      </div>
                    )}
                    <p className="whitespace-pre-wrap text-body wrap-break-word text-text">
                      {m.text}
                    </p>
                    {m.files && m.files.length > 0 && (
                      <div className="flex flex-wrap gap-1.5 pt-1">
                        {m.files.map((f) => (
                          <Button
                            key={f.id}
                            type="button"
                            variant="secondary"
                            size="sm"
                            onClick={() => void downloadFile(f.id, f.name)}
                          >
                            <Paperclip aria-hidden className="size-3.5" />
                            <span className="max-w-40 truncate">{f.name}</span>
                          </Button>
                        ))}
                      </div>
                    )}
                  </li>
                ))}
              </ul>
            ) : (
              <p className="text-caption text-text-muted">{t("emptyNotesHint")}</p>
            )}

            {!readonly && (
              <div className="space-y-2.5 border-t border-border pt-3">
                <FormField label={t("note")}>
                  {(f) => (
                    <Textarea
                      {...f}
                      rows={2}
                      maxLength={8000}
                      placeholder={t("notePlaceholder")}
                      value={note}
                      onChange={(e) => {
                        if (note !== e.target.value) keys.current.note = "";
                        setNote(e.target.value);
                      }}
                    />
                  )}
                </FormField>
                <div className="flex justify-end">
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    disabled={!note.trim() || pending || blocked}
                    loading={pending && activeAction === "note"}
                    onClick={() => void sendInlineMessage("note")}
                  >
                    {t("save")}
                  </Button>
                </div>
              </div>
            )}
          </Card>

          {(editable || historyDenied || user?.permissions.includes("AUDIT.VIEW")) && (
            <Card padding="md" className="space-y-4">
              {historyDenied ? (
                <section aria-labelledby="ticket-history-title" className="space-y-3">
                  <h2 id="ticket-history-title" className="text-title font-semibold text-text">
                    {t("history")}
                  </h2>
                  <div
                    role="alert"
                    className="flex flex-col items-center gap-2.5 rounded-lg border border-border bg-subtle/40 p-5 text-center"
                  >
                    <span
                      aria-hidden
                      className="inline-flex size-11 items-center justify-center rounded-lg bg-danger-bg text-danger"
                    >
                      <Lock className="size-5" />
                    </span>
                    <p className="text-caption font-semibold tracking-wider text-danger uppercase">
                      {tForbidden("eyebrow")}
                    </p>
                    <h3 className="text-body font-semibold text-text">
                      {t("inlineHistoryDeniedTitle")}
                    </h3>
                    <p className="max-w-prose text-caption text-text-muted">
                      {t("inlineHistoryDeniedDesc")}
                    </p>
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      onClick={() => void readAgain()}
                    >
                      {t("inlineDeniedReload")}
                    </Button>
                  </div>
                </section>
              ) : editable ? (
                <section aria-labelledby="ticket-history-title" className="space-y-3">
                  <h2 id="ticket-history-title" className="text-title font-semibold text-text">
                    {t("history")}
                  </h2>
                  {history.length > 0 ? (
                    <ol className="relative space-y-3 border-s border-border ps-4">
                      {history.map((h) => (
                        <li key={h.transitionId} className="relative space-y-1">
                          <span
                            aria-hidden
                            className="absolute -start-[21px] top-1.5 size-2.5 rounded-full border-2 border-surface bg-primary-600"
                          />
                          <div className="flex flex-wrap items-baseline gap-x-2">
                            <span className="text-label font-medium text-text">
                              {label(t, actions, h.action, "otherHistoryAction")}
                            </span>
                            {h.occurredAt && (
                              <span className="text-caption text-text-muted">
                                <EventTime value={h.occurredAt} />
                              </span>
                            )}
                          </div>
                          {h.action === "TRANSFER" && groupLabel(h, locale) && (
                            <p className="text-caption text-text-secondary">
                              {t("teamLabel")}: {groupLabel(h, locale)}
                            </p>
                          )}
                          {h.reason && (
                            <p className="whitespace-pre-wrap text-caption text-text-secondary">
                              {t("reason")}: {formatHistoryReason(t, h.action, h.reason)}
                            </p>
                          )}
                          {(h.action === "CHANNEL_RECEIPT" ||
                            h.action === "TECHNICAL_RESPONSE") && (
                            <dl className="grid gap-x-3 gap-y-1 text-caption sm:grid-cols-[max-content_minmax(0,1fr)] [&>dt]:text-text-muted">
                              {h.receiptChannel && (
                                <>
                                  <dt>{t("channel")}</dt>
                                  <dd>{label(t, channels, h.receiptChannel, "otherReceiptChannel")}</dd>
                                </>
                              )}
                              <TimeField
                                label={t("technicalReceipt")}
                                value={h.originalReceipt}
                                unknown={t("unknown")}
                              />
                              <TimeField
                                label={t("due")}
                                value={h.technicalDueAt}
                                unknown={t("unknown")}
                              />
                              <TimeField
                                label={t("technicalReply")}
                                value={h.humanResponseAt}
                                unknown={t("unknown")}
                              />
                              {h.ruleVersion && (
                                <>
                                  <dt>{t("rule")}</dt>
                                  <dd>{label(t, rules, h.ruleVersion, "otherDeadlineRule")}</dd>
                                </>
                              )}
                            </dl>
                          )}
                          {h.incidentId && (
                            <Link
                              href={"/support/incidents/" + encodeURIComponent(h.incidentId)}
                              className="inline-flex flex-wrap items-center gap-1 text-caption font-medium text-primary-text hover:underline"
                            >
                              {h.incidentCode ? (
                                <>
                                  <span className="tabular-nums">{h.incidentCode}</span>
                                  {h.incidentTitle && <span>· {h.incidentTitle}</span>}
                                </>
                              ) : (
                                t("incident")
                              )}
                            </Link>
                          )}
                        </li>
                      ))}
                    </ol>
                  ) : (
                    <p className="text-caption text-text-muted">{t("emptyHistory")}</p>
                  )}
                </section>
              ) : null}

              {user?.permissions.includes("AUDIT.VIEW") && (
                <div className={cn((editable || historyDenied) && "border-t border-border pt-3")}>
                  <Link
                    className="inline-flex items-center gap-1.5 text-label font-medium text-primary-text hover:underline"
                    href={
                      "/audit?" +
                      new URLSearchParams({
                        targetType: "TICKET",
                        targetId: id,
                        returnTo: auditReturnTo,
                      })
                    }
                    onClick={(e) => rememberReturnSourceOnClick(e, auditReturnTo)}
                  >
                    {t("audit")}
                    <ExternalLink aria-hidden className="size-3.5" />
                  </Link>
                </div>
              )}
            </Card>
          )}
        </div>
      </div>

      {aiOutputId && (
        <AiSourceDrawer
          desk={desk}
          ticketId={id}
          outputId={aiOutputId}
          variant={record.ticket.category === "QUESTION" ? "question" : "ai"}
          open={aiDrawerOpen}
          onOpenChange={setAiDrawerOpen}
        />
      )}

      <OutageAssessmentDialog
        open={outageOpen}
        onOpenChange={setOutageOpen}
        desk={desk}
        ticketId={id}
        ticketVersion={record.version}
        subtitle={dialogSubtitle}
        incident={record.incident}
        readonly={readonly}
        onLost={onLost}
        reload={reload}
      />

      <ChannelReceiptDialog
        open={channelReceiptOpen}
        onOpenChange={setChannelReceiptOpen}
        desk={desk}
        ticketId={id}
        ticketVersion={record.version}
        subtitle={dialogSubtitle}
        readonly={readonly}
        onLost={onLost}
        reload={reload}
      />

      <Dialog
        open={!!cmd}
        onOpenChange={(open) => {
          if (!open && !pending) setCmd(null);
        }}
      >
        <DialogContent>
          {cmd && (
            <>
              <DialogHeader>
                <DialogTitle>{t(cmd)}</DialogTitle>
                <DialogDescription>{dialogSubtitle}</DialogDescription>
              </DialogHeader>

              <div className="flex flex-col gap-4">
                {cmd === "assign" && (
                  <>
                    {record.assignee && (
                      <div className="rounded-lg border border-border bg-subtle/60 px-3 py-2 text-caption text-text-secondary">
                        <span>{t("currentAssigneeLabel")}: </span>
                        <span className="font-medium text-text">{assigneeDisplay}</span>
                      </div>
                    )}
                    {canQuickAssignSelf && selfOption && (
                      <div className="flex items-center justify-between gap-2 rounded-lg border border-primary-200 bg-primary-50/60 px-3 py-2">
                        <span className="text-caption text-text-secondary">
                          {t("quickAssignSelfHint")}
                        </span>
                        <Button
                          type="button"
                          variant="secondary"
                          size="sm"
                          onClick={() =>
                            setSelectedAssigneeKey(`${selfOption.realm}:${selfOption.id}`)
                          }
                        >
                          {t("assignToMe")}
                        </Button>
                      </div>
                    )}
                    <FormField label={t("selectAssignee")}>
                      {(f) => (
                        <Select
                          {...f}
                          searchable
                          value={selectedAssigneeKey || undefined}
                          placeholder={t("selectAssigneePlaceholder")}
                          options={assigneeSelectOptions}
                          onValueChange={setSelectedAssigneeKey}
                        />
                      )}
                    </FormField>
                  </>
                )}

                {cmd === "close" && (
                  <>
                    <div className="flex items-start gap-2.5 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2.5 text-caption text-warning">
                      <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
                      <span>{t("closeWarning")}</span>
                    </div>
                    <FormField label={t("reply")}>
                      {(f) => (
                        <Textarea
                          {...f}
                          rows={3}
                          maxLength={8000}
                          required
                          placeholder={t("closeReplyPlaceholder")}
                          value={closeReply}
                          onChange={(e) => setCloseReply(e.target.value)}
                        />
                      )}
                    </FormField>
                    <FormField label={t("conclusion")}>
                      {(f) => (
                        <Textarea
                          {...f}
                          rows={3}
                          maxLength={2000}
                          required
                          placeholder={t("conclusionPlaceholder")}
                          value={reason}
                          onChange={(e) => setReason(e.target.value)}
                        />
                      )}
                    </FormField>
                  </>
                )}

                {cmd === "investigate" && (
                  <>
                    <p className="text-caption text-text-muted">{t("investigateHint")}</p>
                    <FormField label={t("investigateBasis")}>
                      {(f) => (
                        <Textarea
                          {...f}
                          rows={4}
                          required
                          maxLength={2000}
                          placeholder={t("investigatePlaceholder")}
                          value={reason}
                          onChange={(e) => setReason(e.target.value)}
                        />
                      )}
                    </FormField>
                  </>
                )}

                {cmd === "newIncident" && (
                  <FormField label={t("title")}>
                    {(f) => (
                      <Textarea
                        {...f}
                        rows={2}
                        required
                        maxLength={160}
                        placeholder={t("incidentTitlePlaceholder")}
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                      />
                    )}
                  </FormField>
                )}

                {cmd === "link" && (
                  <>
                    <FormField label={t("selectIncident")}>
                      {(f) => (
                        <Select
                          {...f}
                          searchable
                          value={selectedIncidentId || undefined}
                          placeholder={t("selectIncidentPlaceholder")}
                          options={linkIncidentOptions}
                          onValueChange={setSelectedIncidentId}
                        />
                      )}
                    </FormField>
                    <FormField label={t("reason")}>
                      {(f) => (
                        <Textarea
                          {...f}
                          rows={3}
                          required
                          maxLength={2000}
                          value={reason}
                          onChange={(e) => setReason(e.target.value)}
                        />
                      )}
                    </FormField>
                  </>
                )}

                {cmd === "unlink" && (
                  <>
                    <div className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3 py-2.5 text-caption text-danger">
                      <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
                      <span>{t("unlinkWarning")}</span>
                    </div>
                    <FormField label={t("selectIncident")}>
                      {(f) => (
                        <Select
                          {...f}
                          searchable
                          value={selectedIncidentId || undefined}
                          placeholder={t("selectIncidentPlaceholder")}
                          options={unlinkIncidentOptions}
                          onValueChange={setSelectedIncidentId}
                        />
                      )}
                    </FormField>
                    <FormField label={t("reason")}>
                      {(f) => (
                        <Textarea
                          {...f}
                          rows={3}
                          required
                          maxLength={2000}
                          value={reason}
                          onChange={(e) => setReason(e.target.value)}
                        />
                      )}
                    </FormField>
                  </>
                )}

                {cmd === "transfer" && (
                  <>
                    {transferQueueOptions.length === 0 ? (
                      <p
                        role="status"
                        className="rounded-lg border border-border bg-subtle/50 px-3 py-2 text-body text-text-muted"
                      >
                        {t("transferQueueEmpty")}
                      </p>
                    ) : (
                      <FormField label={t("selectQueue")}>
                        {(f) => (
                          <Select
                            {...f}
                            searchable
                            value={selectedQueueId || undefined}
                            placeholder={t("selectQueuePlaceholder")}
                            options={transferQueueOptions}
                            onValueChange={(nextQueueId) => {
                              setSelectedQueueId(nextQueueId);
                              setDialogError(null);
                            }}
                          />
                        )}
                      </FormField>
                    )}
                    <FormField label={t("reason")}>
                      {(f) => (
                        <Textarea
                          {...f}
                          rows={3}
                          required
                          maxLength={2000}
                          value={reason}
                          onChange={(e) => setReason(e.target.value)}
                        />
                      )}
                    </FormField>
                  </>
                )}

                {dialogError && (
                  <p
                    role="alert"
                    className="rounded-lg border border-danger/30 bg-danger-bg px-3 py-2 text-caption text-danger"
                  >
                    {dialogError}
                  </p>
                )}

                {(changed || blocked) && (
                  <p
                    role="alert"
                    className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption text-warning"
                  >
                    <span>{t(status === "uncertain" ? "uncertain" : "conflict")}</span>
                    <Button
                      type="button"
                      variant="secondary"
                      size="sm"
                      onClick={() => void readAgain()}
                    >
                      {t("retry")}
                    </Button>
                  </p>
                )}
              </div>

              <DialogFooter>
                <Button
                  type="button"
                  variant="secondary"
                  disabled={pending}
                  onClick={() => setCmd(null)}
                >
                  {t("cancel")}
                </Button>
                <Button
                  type="button"
                  variant={cmd === "unlink" ? "danger" : "primary"}
                  disabled={!dialogValid || pending}
                  loading={pending && activeAction === cmd}
                  onClick={() => void submitDialog()}
                >
                  {t("confirm")}
                </Button>
              </DialogFooter>
            </>
          )}
        </DialogContent>
      </Dialog>
    </section>
  );
}

function TimeField({
  label,
  value,
  unknown,
  hint,
  stacked = false,
}: {
  label: string;
  value?: string;
  unknown: string;
  hint?: string;
  stacked?: boolean;
}) {
  if (!stacked) {
    return (
      <>
        <dt className="text-text-muted">{label}</dt>
        <dd className="text-text-secondary">{value ? <EventTime value={value} /> : unknown}</dd>
      </>
    );
  }
  return (
    <div className="flex flex-col gap-0.5">
      <dt className="text-text-muted">{label}</dt>
      <dd className="min-w-0 wrap-break-word text-text-secondary">
        {value ? <EventTime value={value} /> : unknown}
        {hint && <span className="mt-0.5 block text-caption text-text-muted">{hint}</span>}
      </dd>
    </div>
  );
}

function GrantDeadline({
  desk,
  clock,
}: {
  desk: Desk;
  clock: NonNullable<NonNullable<RecordView["destination"]>["grantClock"]>;
}) {
  const { t } = desk;
  const unknown = t("unknown");
  const calendars = Object.entries(clock.calendars ?? {});
  return (
    <section className="space-y-2">
      <h3 className="text-label font-semibold text-text">{t("grantClock")}</h3>
      <dl className="grid gap-2.5 text-caption">
        <TimeField stacked label={t("paidReceipt")} value={clock.receivedAt} unknown={unknown} />
        <TimeField stacked label={t("grantDeadline")} value={clock.dueAt} unknown={unknown} />
        <TimeField stacked label={t("actualGrant")} value={clock.grantedAt} unknown={unknown} />
        <div className="flex flex-col gap-0.5">
          <dt className="text-text-muted">{t("state")}</dt>
          <dd className="min-w-0 wrap-break-word text-text">
            {clock.state && clock.state !== "UNKNOWN" ? t(clock.state) : unknown}
          </dd>
        </div>
        {clock.ruleVersion && (
          <div className="flex flex-col gap-0.5">
            <dt className="text-text-muted">{t("rule")}</dt>
            <dd className="min-w-0 wrap-break-word text-text-secondary">
              {label(t, rules, clock.ruleVersion, "otherDeadlineRule")}
            </dd>
          </div>
        )}
        {calendars.length > 0 && <CalendarList t={t} entries={calendars} />}
      </dl>
      {clock.missingYear != null && (
        <p className="text-caption text-warning">
          {t("missingYear", { year: clock.missingYear })}
        </p>
      )}
    </section>
  );
}

type ChannelReceiptChoice = Parameters<typeof api.recordChannelReceiptSupportTicket>[2]["channel"];
type RefundStampCommand = Parameters<typeof api.attestRefundCorrespondence>[2];
type RefundStampKind = RefundStampCommand["kind"];
type RefundEmailField = NonNullable<RefundStampCommand["emailFields"]>[number];
type RefundClockData = Awaited<ReturnType<typeof api.getRefundCorrespondenceClock>>;

const REFUND_EMAIL_FIELDS: ReadonlyArray<{
  code: RefundEmailField;
  labelKey: "refundFieldOrderCode" | "refundFieldLoginName" | "refundFieldDescription";
}> = [
  { code: "ORDER_CODE", labelKey: "refundFieldOrderCode" },
  { code: "LOGIN_NAME", labelKey: "refundFieldLoginName" },
  { code: "DESCRIPTION", labelKey: "refundFieldDescription" },
];

function ChannelReceiptDialog(props: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  desk: Desk;
  ticketId: string;
  ticketVersion: number;
  subtitle: string;
  readonly: boolean;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  if (!props.open) return null;
  return <ChannelReceiptDialogBody {...props} />;
}

function ChannelReceiptDialogBody({
  open,
  onOpenChange,
  desk,
  ticketId,
  ticketVersion,
  subtitle,
  readonly,
  onLost,
  reload,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  desk: Desk;
  ticketId: string;
  ticketVersion: number;
  subtitle: string;
  readonly: boolean;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  const { client, t } = desk;
  const [baseVersion] = useState(ticketVersion);
  const [channel, setChannel] = useState<ChannelReceiptChoice>("EMAIL");
  const [receivedAtLocal, setReceivedAtLocal] = useState("");
  const [timeFieldError, setTimeFieldError] = useState<string | null>(null);
  const [sourceReference, setSourceReference] = useState("");
  const [pending, setPending] = useState(false);
  const [errorKind, setErrorKind] = useState<"duplicate" | "conflict" | "uncertain" | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const lock = useRef(false);

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 15_000);
    return () => window.clearInterval(timer);
  }, []);

  const maxNowLocal = getVietnamNowLocal(new Date(nowMs));
  const receivedAtIso = receivedAtLocal ? vietnamDateTimeLocalToIso(receivedAtLocal) : null;
  const isFuture = Boolean(receivedAtIso && Date.parse(receivedAtIso) > nowMs);
  const versionDrifted = baseVersion !== ticketVersion;

  const canSubmit =
    !pending &&
    !readonly &&
    !versionDrifted &&
    !errorKind &&
    !timeFieldError &&
    !isFuture &&
    Boolean(receivedAtIso) &&
    Boolean(sourceReference.trim());

  const channelOptions: SelectOption[] = [
    { value: "EMAIL", label: t("EMAIL") },
    { value: "HOTLINE", label: t("HOTLINE") },
  ];

  async function submit() {
    if (!canSubmit || !receivedAtIso || lock.current) return;
    const now = Date.now();
    if (Date.parse(receivedAtIso) > now) {
      setNowMs(now);
      return;
    }
    lock.current = true;
    setPending(true);
    try {
      await api.recordChannelReceiptSupportTicket(client(), ticketId, {
        expectedVersion: baseVersion,
        channel,
        receivedAt: receivedAtIso,
        sourceReference: sourceReference.trim(),
      });
      toast.success(t("toastChannelReceiptRecorded"));
      onOpenChange(false);
      await reload();
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) onLost(e);
      else if (e instanceof api.DeskHttpError && e.status === 409) {
        setErrorKind(e.code === "SUPPORT_INTENT_CONFLICT" ? "duplicate" : "conflict");
      } else setErrorKind("uncertain");
    } finally {
      lock.current = false;
      setPending(false);
    }
  }

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        if (!next && !pending) onOpenChange(false);
      }}
    >
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("recordChannelReceipt")}</DialogTitle>
          <DialogDescription>{subtitle}</DialogDescription>
        </DialogHeader>

        <div className="flex flex-col gap-4">
          <FormField label={t("channel")} required>
            {(f) => (
              <Select
                {...f}
                searchable={false}
                disabled={pending}
                value={channel}
                options={channelOptions}
                onValueChange={(next) => {
                  setChannel(next as ChannelReceiptChoice);
                  setErrorKind(null);
                }}
              />
            )}
          </FormField>

          <FormField
            label={t("channelReceiptReceivedAt")}
            required
            error={isFuture ? t("futureTimeNotAllowed") : undefined}
          >
            {(f) => (
              <DateTimeField
                {...f}
                required
                disabled={pending}
                max={maxNowLocal}
                value={receivedAtLocal}
                onValidityChange={setTimeFieldError}
                onBlur={() => setNowMs(Date.now())}
                onChange={(next) => {
                  setNowMs(Date.now());
                  setReceivedAtLocal(next);
                  setErrorKind(null);
                }}
              />
            )}
          </FormField>

          <FormField label={t("channelReceiptSource")} required>
            {(f) => (
              <Input
                {...f}
                required
                disabled={pending}
                maxLength={160}
                placeholder={t("channelReceiptSourcePlaceholder")}
                value={sourceReference}
                onChange={(e) => {
                  setSourceReference(e.target.value);
                  setErrorKind(null);
                }}
              />
            )}
          </FormField>

          {(versionDrifted || errorKind) && (
            <p
              role="alert"
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption text-warning"
            >
              <span>
                {t(
                  versionDrifted
                    ? "conflict"
                    : errorKind === "duplicate"
                      ? "duplicateMilestone"
                      : errorKind === "uncertain"
                        ? "uncertain"
                        : "conflict",
                )}
              </span>
              {(versionDrifted || errorKind !== "duplicate") && (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => {
                    onOpenChange(false);
                    void reload();
                  }}
                >
                  {t("retry")}
                </Button>
              )}
            </p>
          )}
        </div>

        <DialogFooter>
          <Button type="button" variant="secondary" disabled={pending} onClick={() => onOpenChange(false)}>
            {t("cancel")}
          </Button>
          <Button type="button" disabled={!canSubmit} loading={pending} onClick={() => void submit()}>
            {t("confirm")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function RefundCorrespondenceDialog(props: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  desk: Desk;
  ticketId: string;
  ticketVersion: number;
  subtitle: string;
  clock: RefundClockData;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  if (!props.open) return null;
  return <RefundCorrespondenceDialogBody {...props} />;
}

function RefundCorrespondenceDialogBody({
  open,
  onOpenChange,
  desk,
  ticketId,
  ticketVersion,
  subtitle,
  clock,
  onLost,
  reload,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  desk: Desk;
  ticketId: string;
  ticketVersion: number;
  subtitle: string;
  clock: RefundClockData;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  const { client, t } = desk;
  const [baseVersion] = useState(ticketVersion);
  const [kind, setKind] = useState<RefundStampKind>("EMAIL");
  const [effectiveAtLocal, setEffectiveAtLocal] = useState("");
  const [timeFieldError, setTimeFieldError] = useState<string | null>(null);
  const [selectedFields, setSelectedFields] = useState<RefundEmailField[]>([]);
  const [pending, setPending] = useState(false);
  const [errorKind, setErrorKind] = useState<"duplicate" | "conflict" | "uncertain" | null>(null);
  const [nowMs, setNowMs] = useState(() => Date.now());
  const evidenceIdRef = useRef("");
  const lock = useRef(false);

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 15_000);
    return () => window.clearInterval(timer);
  }, []);

  const incompleteEmail =
    clock.firstEmail?.changeId && clock.firstEmail.changeId !== clock.validEmail?.changeId
      ? clock.firstEmail
      : undefined;
  const validEmail = clock.validEmail?.changeId ? clock.validEmail : undefined;
  const relatedEmail =
    kind === "SUPPLEMENT_REQUEST"
      ? incompleteEmail
      : kind === "HUMAN_RESPONSE"
        ? validEmail
        : undefined;

  const maxNowLocal = getVietnamNowLocal(new Date(nowMs));
  const minRelatedLocal = relatedEmail?.effectiveAt
    ? isoToVietnamDateTimeLocal(relatedEmail.effectiveAt)
    : undefined;

  const effectiveAtIso = effectiveAtLocal ? vietnamDateTimeLocalToIso(effectiveAtLocal) : null;
  const isFuture = Boolean(effectiveAtIso && Date.parse(effectiveAtIso) > nowMs);
  const isBeforeRelated = Boolean(
    effectiveAtIso &&
      relatedEmail?.effectiveAt &&
      Date.parse(effectiveAtIso) < Date.parse(relatedEmail.effectiveAt),
  );
  const needsRelated = kind === "SUPPLEMENT_REQUEST" || kind === "HUMAN_RESPONSE";
  const versionDrifted = baseVersion !== ticketVersion;

  const canSubmit =
    !pending &&
    !versionDrifted &&
    !errorKind &&
    !timeFieldError &&
    !isFuture &&
    !isBeforeRelated &&
    Boolean(effectiveAtIso) &&
    (!needsRelated || Boolean(relatedEmail?.changeId));

  const kindOptions: SelectOption[] = [
    { value: "EMAIL", label: t("refundKindEmail") },
    { value: "INCIDENT", label: t("incidentTime") },
    {
      value: "SUPPLEMENT_REQUEST",
      label: t("refundKindSupplement"),
      disabled: !incompleteEmail,
    },
    {
      value: "HUMAN_RESPONSE",
      label: t("staffEmail"),
      disabled: !validEmail,
    },
  ];

  function toggleEmailField(field: RefundEmailField, checked: boolean) {
    evidenceIdRef.current = "";
    setErrorKind(null);
    setSelectedFields((prev) =>
      checked ? (prev.includes(field) ? prev : [...prev, field]) : prev.filter((item) => item !== field),
    );
  }

  async function submit() {
    if (!canSubmit || !effectiveAtIso || lock.current) return;
    const now = Date.now();
    if (Date.parse(effectiveAtIso) > now) {
      setNowMs(now);
      return;
    }
    lock.current = true;
    setPending(true);
    try {
      const evidenceId = (evidenceIdRef.current ||= randomUuid());
      await api.attestRefundCorrespondence(client(), ticketId, {
        expectedVersion: baseVersion,
        kind,
        evidenceId,
        effectiveAt: effectiveAtIso,
        ...(kind === "EMAIL" ? { emailFields: selectedFields } : {}),
        ...(relatedEmail?.changeId ? { relatedEmail: relatedEmail.changeId } : {}),
      });
      evidenceIdRef.current = "";
      toast.success(t("toastRefundClockRecorded"));
      onOpenChange(false);
      await reload();
    } catch (e) {
      if (isAccessDeniedStatus(getErrorStatus(e))) onLost(e);
      else if (e instanceof api.DeskHttpError && e.status === 409) {
        setErrorKind(e.code === "SUPPORT_INTENT_CONFLICT" ? "duplicate" : "conflict");
      } else setErrorKind("uncertain");
    } finally {
      lock.current = false;
      setPending(false);
    }
  }

  const timeError = isFuture
    ? t("futureTimeNotAllowed")
    : isBeforeRelated
      ? t("refundBeforeRelatedEmailError")
      : undefined;

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        if (!next && !pending) onOpenChange(false);
      }}
    >
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("recordRefundEmail")}</DialogTitle>
          <DialogDescription>{subtitle}</DialogDescription>
        </DialogHeader>

        <div className="flex flex-col gap-4">
          <FormField
            label={t("refundMilestoneKind")}
            required
            hint={!incompleteEmail || !validEmail ? t("refundFollowupDisabledHint") : undefined}
          >
            {(f) => (
              <Select
                {...f}
                searchable={false}
                disabled={pending}
                value={kind}
                options={kindOptions}
                onValueChange={(next) => {
                  evidenceIdRef.current = "";
                  setErrorKind(null);
                  setKind(next as RefundStampKind);
                }}
              />
            )}
          </FormField>

          {relatedEmail?.effectiveAt && (
            <div className="rounded-lg border border-border bg-subtle/60 px-3 py-2 text-caption text-text-secondary">
              <span>{t("refundRelatedEmailLabel")}: </span>
              <span className="font-medium text-text">
                <EventTime value={relatedEmail.effectiveAt} />
              </span>
            </div>
          )}

          <FormField label={t("refundEffectiveAt")} required error={timeError}>
            {(f) => (
              <DateTimeField
                {...f}
                required
                disabled={pending}
                min={minRelatedLocal}
                max={maxNowLocal}
                value={effectiveAtLocal}
                onValidityChange={setTimeFieldError}
                onBlur={() => setNowMs(Date.now())}
                onChange={(next) => {
                  setNowMs(Date.now());
                  evidenceIdRef.current = "";
                  setEffectiveAtLocal(next);
                  setErrorKind(null);
                }}
              />
            )}
          </FormField>

          {kind === "EMAIL" && (
            <fieldset className="space-y-2 rounded-lg border border-border bg-subtle/40 p-3">
              <legend className="px-1 text-field-label font-medium text-text-secondary">
                {t("refundEmailFieldsLabel")}
              </legend>
              <div className="flex flex-col gap-2">
                {REFUND_EMAIL_FIELDS.map(({ code, labelKey }) => (
                  <label
                    key={code}
                    className="flex cursor-pointer items-center gap-2 text-body text-text"
                  >
                    <Checkbox
                      checked={selectedFields.includes(code)}
                      disabled={pending}
                      onCheckedChange={(checked) => toggleEmailField(code, checked === true)}
                    />
                    <span>{t(labelKey)}</span>
                  </label>
                ))}
              </div>
              <p className="text-caption text-text-muted">{t("refundEmailFieldsHint")}</p>
            </fieldset>
          )}

          {(versionDrifted || errorKind) && (
            <p
              role="alert"
              className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption text-warning"
            >
              <span>
                {t(
                  versionDrifted
                    ? "conflict"
                    : errorKind === "duplicate"
                      ? "duplicateMilestone"
                      : errorKind === "uncertain"
                        ? "uncertain"
                        : "conflict",
                )}
              </span>
              {(versionDrifted || errorKind !== "duplicate") && (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={() => {
                    onOpenChange(false);
                    void reload();
                  }}
                >
                  {t("retry")}
                </Button>
              )}
            </p>
          )}
        </div>

        <DialogFooter>
          <Button type="button" variant="secondary" disabled={pending} onClick={() => onOpenChange(false)}>
            {t("cancel")}
          </Button>
          <Button type="button" disabled={!canSubmit} loading={pending} onClick={() => void submit()}>
            {t("confirm")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function RefundDeadlines({
  desk,
  id,
  ticketVersion,
  subtitle,
  canRecord,
  onLost,
  reload,
}: {
  desk: Desk;
  id: string;
  ticketVersion: number;
  subtitle: string;
  canRecord: boolean;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  const { client, t, user } = desk;
  const [dialogOpen, setDialogOpen] = useState(false);
  const refundSource = useMemo(() => REALTIME_SOURCES.deskRefundClock.source(id), [id]);
  const q = useGatedQuery({
    ...scopeOptions,
    source: refundSource,
    spec: REALTIME_SOURCES.deskRefundClock,
    queryKey: ["desk-refund-clock", user?.realm, user?.id, id],
    queryFn: () => api.getRefundCorrespondenceClock(client(), id),
  });
  const notice = (
    <Notice desk={desk} error={q.denied ?? q.error} reload={() => void q.refetch()} />
  );
  if (q.denied || !q.data) return notice;
  const clock = q.data;
  const unknown = t("unknown");
  const calendars = Object.entries(clock.calendars ?? {});
  return (
    <section className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-label font-semibold text-text">{t("correspondence")}</h3>
        {canRecord && (
          <Button
            type="button"
            variant="secondary"
            size="sm"
            onClick={() => setDialogOpen(true)}
          >
            <Mail aria-hidden className="size-3.5" />
            {t("recordRefundEmail")}
          </Button>
        )}
      </div>
      {q.isError && notice}
      <dl className="grid gap-2.5 text-caption">
        <TimeField
          stacked
          label={t("incidentTime")}
          value={clock.incident?.effectiveAt}
          unknown={unknown}
        />
        <TimeField
          stacked
          label={t("firstEmail")}
          value={clock.firstEmail?.effectiveAt}
          unknown={unknown}
        />
        <TimeField
          stacked
          label={t("supplement")}
          value={clock.firstSupplementRequest?.effectiveAt}
          unknown={unknown}
        />
        <TimeField
          stacked
          label={t("validEmail")}
          value={clock.validEmail?.effectiveAt}
          unknown={unknown}
        />
        <TimeField
          stacked
          label={t("emailDue")}
          hint={t("emailDueHint")}
          value={clock.submissionClosesExclusive}
          unknown={unknown}
        />
        <div className="flex flex-col gap-0.5">
          <dt className="text-text-muted">{t("windowState")}</dt>
          <dd className="min-w-0 wrap-break-word text-text">
            {clock.window && clock.window !== "UNKNOWN" ? t(clock.window) : unknown}
          </dd>
        </div>
        <TimeField stacked label={t("responseDue")} value={clock.responseDueAt} unknown={unknown} />
        <TimeField
          stacked
          label={t("staffEmail")}
          value={clock.humanResponse?.effectiveAt}
          unknown={unknown}
        />
        <div className="flex flex-col gap-0.5">
          <dt className="text-text-muted">{t("responseState")}</dt>
          <dd className="min-w-0 wrap-break-word text-text">
            {clock.response && clock.response !== "UNKNOWN" ? t(clock.response) : unknown}
          </dd>
        </div>
        <div className="flex flex-col gap-0.5">
          <dt className="text-text-muted">{t("rule")}</dt>
          <dd className="min-w-0 wrap-break-word text-text-secondary">
            {clock.ruleVersion ? label(t, rules, clock.ruleVersion, "otherDeadlineRule") : unknown}
          </dd>
        </div>
        {calendars.length > 0 && <CalendarList t={t} entries={calendars} />}
      </dl>
      {clock.missingCalendarYear != null && (
        <p className="text-caption text-warning">
          {t("missingYear", { year: clock.missingCalendarYear })}
        </p>
      )}
      <RefundCorrespondenceDialog
        open={dialogOpen}
        onOpenChange={setDialogOpen}
        desk={desk}
        ticketId={id}
        ticketVersion={ticketVersion}
        subtitle={subtitle}
        clock={clock}
        onLost={onLost}
        reload={reload}
      />
    </section>
  );
}
