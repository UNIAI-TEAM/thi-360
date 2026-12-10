"use client";

import * as api from "@thi360/api-client";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Badge,
  Button,
  Card,
  DetailHeader,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  FormField,
  Input,
  ListCardTag,
  SectionTitle,
  Select,
  StatusChip,
  Textarea,
} from "@thi360/ui";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useRef, useState } from "react";
import { EventTime } from "@/features/audit/event-time";
import { AiSourceDrawer } from "./ai-source-drawer";
import { cleanFilter, listHref } from "./filters";
import { SUPPORT_NEW_COUNT_KEY_PREFIX } from "./notifications";
import {
  categoryLabel,
  channelLabel,
  CopyIdButton,
  denied,
  DeskDetailError,
  deskErrorStatus,
  formatSenderSummary,
  Notice,
  resolveDeskSource,
  scopeOptions,
  shortTicketCode,
  useDesk,
  type Desk,
} from "./shared";

type Messages = Awaited<ReturnType<typeof api.listSupportDeskMessages>>;
type RecordView = Awaited<ReturnType<typeof api.getSupportDeskTicket>>;
type History = NonNullable<Awaited<ReturnType<typeof api.getSupportTicketHistory>>["items"]>;
type Command =
  | "claim"
  | "assign"
  | "reply"
  | "note"
  | "close"
  | "transfer"
  | "investigate"
  | "link"
  | "unlink"
  | "newIncident";
const commands: Command[] = [
  "claim",
  "assign",
  "reply",
  "note",
  "investigate",
  "newIncident",
  "link",
  "unlink",
  "transfer",
  "close",
];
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
const realms = ["APP", "MASTER"] as const;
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
    <>
      <dt>{t("calendar")}</dt>
      <dd>
        <ul>
          {entries.map(([year, ref]) => (
            <li key={year}>
              <details>
                <summary>{year}</summary>
                <dl>
                  <dt>{t("calendarVersion")}</dt>
                  <dd>{ref.version || t("unknown")}</dd>
                  <dt>{t("calendarSource")}</dt>
                  <dd>{ref.source || t("unknown")}</dd>
                </dl>
              </details>
            </li>
          ))}
        </ul>
      </dd>
    </>
  );
}

export function Detail({ id }: { id: string }) {
  const desk = useDesk();
  const { user, client, t } = desk;
  const queryClient = useQueryClient();
  const filters = useSearchParams().toString();
  const canWrite = !!user?.permissions.includes("SUPPORT.MODIFY");
  const query = useQuery({
    ...scopeOptions,
    queryKey: ["desk-ticket", user?.realm, user?.id, canWrite, id],
    enabled: !!user,
    queryFn: async () => {
      const record = await api.getSupportDeskTicket(client(), id);
      const messages = await api.listSupportDeskMessages(client(), id);
      // Queue-level read and modify scopes can differ even when a user holds both permission codes.
      const history = canWrite
        ? await api.getSupportTicketHistory(client(), id).catch(async (e) => {
            if (e instanceof api.DeskHttpError && (e.status === 403 || e.status === 404)) {
              // Recheck the ticket to distinguish view-only history denial from a transfer during this request.
              await api.getSupportDeskTicket(client(), id);
              return null;
            }
            throw e;
          })
        : null;
      return { record, messages, history: history?.items ?? [], editable: history !== null };
    },
  });
  const [lostStatus, setLostStatus] = useState<403 | 404 | null>(null);
  const backHref = listHref(filters, id);
  // A failed poll keeps the open case (and any dialog draft); lost access removes it.
  if (!user || !query.data || lostStatus !== null || (query.isError && denied(query.error))) {
    const error = lostStatus !== null ? new api.DeskHttpError(lostStatus) : query.error;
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
  const { record, messages, history, editable } = query.data;
  const sender = formatSenderSummary(record);
  const senderDisplay = sender.primary
    ? sender.secondary
      ? `${sender.primary} (${sender.secondary})`
      : sender.primary
    : !record.ownerId && (record.channel === "SYSTEM" || record.ticket.category === "QUESTION")
      ? desk.tQuestion("noOwner")
      : t("unknownAccount");
  const assigneeDisplay = record.assignee
    ? record.assignee.displayName?.trim() ||
      record.assignee.username?.trim() ||
      t("assignedFallback")
    : t("unassigned");

  return (
    <section className="grid w-full min-w-0 gap-5 break-words">
      {query.isError && <Notice desk={desk} error={query.error} reload={() => void query.refetch()} />}
      <DetailHeader
        back={{ href: backHref, label: t("back") }}
        linkComponent={Link}
        title={t("ticket")}
        chips={
          <>
            <StatusChip
              tone={
                record.ticket.state === "RESOLVED"
                  ? "success"
                  : record.ticket.state === "IN_PROGRESS"
                    ? "info"
                    : "neutral"
              }
            >
              {t(record.ticket.state)}
            </StatusChip>
            <ListCardTag>{categoryLabel(record.ticket.category, desk)}</ListCardTag>
            {record.channel && <Badge>{channelLabel(record.channel, desk)}</Badge>}
          </>
        }
        description={
          <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-body text-text-secondary">
            <span>
              <span className="text-text-muted">{t("sender")}: </span>
              <span className="font-medium text-text">{senderDisplay}</span>
            </span>
            <span aria-hidden className="text-text-muted">·</span>
            <span>
              <span className="text-text-muted">{t("assigneeColumn")}: </span>
              <span className={record.assignee ? "font-medium text-text" : "text-text-muted"}>
                {assigneeDisplay}
              </span>
            </span>
          </div>
        }
      >
        <dl className="flex flex-wrap items-center gap-x-5 gap-y-1.5 rounded-lg border border-border bg-surface px-3.5 py-2.5 text-caption">
          <div className="inline-flex min-w-0 items-center gap-1.5">
            <dt className="shrink-0 text-text-muted">{t("code")}:</dt>
            <dd className="inline-flex min-w-0 items-center gap-1">
              <span className="font-mono wrap-anywhere text-text-secondary">{id}</span>
              <CopyIdButton
                value={id}
                label={t("copyId", { target: t("code") })}
                copiedLabel={t("copied")}
              />
            </dd>
          </div>
          {record.ownerId && (
            <div className="inline-flex min-w-0 items-center gap-1.5">
              <dt className="shrink-0 text-text-muted">{t("account")}:</dt>
              <dd className="inline-flex min-w-0 items-center gap-1">
                <span className="font-mono wrap-anywhere text-text-secondary">
                  {record.ownerId}
                </span>
                <CopyIdButton
                  value={record.ownerId}
                  label={t("copyId", { target: t("account") })}
                  copiedLabel={t("copied")}
                />
              </dd>
            </div>
          )}
          {record.assignee?.id && (
            <div className="inline-flex min-w-0 items-center gap-1.5">
              <dt className="shrink-0 text-text-muted">{t("assignee")}:</dt>
              <dd className="inline-flex min-w-0 items-center gap-1">
                <span className="font-mono wrap-anywhere text-text-secondary">
                  {record.assignee.id}
                </span>
                <CopyIdButton
                  value={record.assignee.id}
                  label={t("copyId", { target: t("assignee") })}
                  copiedLabel={t("copied")}
                />
              </dd>
            </div>
          )}
        </dl>
      </DetailHeader>
      <CaseFile
        key={[user.realm, user.id, id, record.queueId, editable].join(":")}
        {...{ id, desk, record, messages, history, editable }}
        onLost={(error) => setLostStatus(deskErrorStatus(error) === 404 ? 404 : 403)}
        reload={async () => {
          void queryClient.invalidateQueries({ queryKey: SUPPORT_NEW_COUNT_KEY_PREFIX });
          await query.refetch({ throwOnError: true });
        }}
      />
    </section>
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
      <dl className="grid gap-x-4 gap-y-2 sm:grid-cols-[max-content_minmax(0,1fr)] [&>dt]:text-text-secondary">
        <dt>{tQuestion("questionId")}</dt>
        <dd className="font-mono wrap-anywhere">{conflict.questionId}</dd>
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
        <dd className="whitespace-pre-wrap">{conflict.description}</dd>
      </dl>
      {outputId && (
        <div className="flex flex-wrap items-center gap-3 pt-1">
          <Button type="button" variant="secondary" onClick={onOpenAi}>
            {tQuestion("openAiOutput")}
          </Button>
          <Badge className="font-mono">{outputId}</Badge>
        </div>
      )}
    </Card>
  );
}

function CaseFile({
  id,
  desk,
  record,
  messages,
  history,
  editable,
  onLost,
  reload,
}: {
  id: string;
  desk: Desk;
  record: RecordView;
  messages: Messages;
  history: History;
  editable: boolean;
  onLost: (error: unknown) => void;
  reload: () => Promise<void>;
}) {
  const { client, t, tQuestion, user } = desk;
  const search = useSearchParams();
  const sourceContext = new URLSearchParams({ supportTicket: id });
  const queue = cleanFilter(new URLSearchParams(search.toString())).toString();
  if (queue) sourceContext.set("queue", queue);
  const [cmd, setCmd] = useState<Command | null>(null);
  const [version, setVersion] = useState(record.version);
  const [reply, setReply] = useState("");
  const [note, setNote] = useState("");
  const [reason, setReason] = useState("");
  const [target, setTarget] = useState("");
  const [realm, setRealm] = useState<(typeof realms)[number]>("APP");
  const [pending, setPending] = useState(false);
  const [status, setStatus] = useState<"conflict" | "uncertain" | "recorded" | null>(null);
  const [aiDrawerOpen, setAiDrawerOpen] = useState(false);
  const lock = useRef(false);
  const keys = useRef({ reply: "", note: "" });
  const requiresTarget =
    cmd === "assign" || cmd === "transfer" || cmd === "link" || cmd === "unlink";
  const requiresReason =
    (requiresTarget && cmd !== "assign") ||
    cmd === "close" ||
    cmd === "investigate" ||
    cmd === "newIncident";
  const changed = version !== record.version;
  const readonly = record.ticket.state === "RESOLVED" || !editable;
  const valid =
    !readonly &&
    !changed &&
    (!requiresTarget || /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(target)) &&
    (!requiresReason || !!reason.trim()) &&
    ((cmd !== "reply" && cmd !== "close") || !!reply.trim()) &&
    (cmd !== "note" || !!note.trim());

  const source = resolveDeskSource(record.destination);
  const aiOutputId =
    source?.kind === "AI_OUTPUT" ? source.outputId : (record.questionConflict?.outputId ?? null);

  async function readAgain() {
    try {
      await reload();
      setStatus(null);
      setCmd(null);
    } catch (e) {
      if (denied(e)) onLost(e);
      else setStatus("uncertain");
    }
  }

  async function submit() {
    if (!user || !cmd || !valid || lock.current) return;
    lock.current = true;
    setPending(true);
    const v = { expectedVersion: version };
    try {
      if (cmd === "claim") await api.assignSupportTicket(client(), id, v);
      else if (cmd === "assign")
        await api.assignSupportTicket(client(), id, { ...v, recipient: { realm, id: target } });
      else if (cmd === "newIncident") {
        if (!record.queueId) return;
        const created = await api.createSupportIncident(client(), {
          queueId: record.queueId,
          title: reason,
        });
        if (!created.incidentId) throw Error("No incident receipt");
        setCmd("link");
        setReason("");
        setTarget(created.incidentId);
        return;
      } else if (cmd === "transfer")
        await api.transferSupportTicket(client(), id, {
          ...v,
          destinationQueueId: target,
          reason,
        });
      else if (cmd === "link" || cmd === "unlink")
        await api.linkSupportTicket(client(), id, {
          ...v,
          incidentId: target,
          reason,
          action: cmd === "link" ? "LINK" : "UNLINK",
        });
      else if (cmd === "investigate")
        await api.investigateSupportTicket(client(), id, { ...v, basis: reason });
      else if (cmd === "close")
        await api.closeSupportTicket(client(), id, {
          ...v,
          publicResponse: reply,
          conclusion: reason,
        });
      else {
        const messageKey = (keys.current[cmd] ||= crypto.randomUUID());
        const r =
          cmd === "note"
            ? await api.addInternalSupportNote(client(), id, {
                ...v,
                messageKey,
                internalText: note,
              })
            : await api.replyToSupportTicket(client(), id, {
                ...v,
                messageKey,
                publicText: reply,
              });
        if (r.result !== "RECORDED") throw Error("Missing receipt");
        keys.current[cmd] = "";
        if (cmd === "note") setNote("");
        else setReply("");
      }
      setCmd(null);
      setStatus("recorded");
      await reload();
    } catch (e) {
      if (denied(e)) onLost(e);
      else setStatus(e instanceof api.DeskHttpError && e.status === 409 ? "conflict" : "uncertain");
    } finally {
      lock.current = false;
      setPending(false);
    }
  }

  async function file(fid: string, name: string) {
    try {
      const blob = await api.getDeskSupportFile(client(), fid);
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
      if (denied(e)) onLost(e);
      else setStatus("uncertain");
    }
  }

  const bucket = (rows: Messages["publicMessages"]) => (
    <ul>
      {rows.map((m) => (
        <li key={m.messageId} className="border-b border-border py-2">
          <p className="whitespace-pre-wrap">{m.text}</p>
          {m.files?.map((f) => (
            <Button key={f.id} onClick={() => void file(f.id, f.name)}>
              {f.name}
            </Button>
          ))}
        </li>
      ))}
    </ul>
  );

  return (
    <>
      {record.ticket.category === "QUESTION" && record.questionConflict ? (
        <QuestionConflictPanel
          desk={desk}
          conflict={record.questionConflict}
          outputId={aiOutputId}
          onOpenAi={() => setAiDrawerOpen(true)}
        />
      ) : source?.kind === "ORDER" && user?.permissions.includes("ORDER.VIEW") ? (
        <Link
          className="underline"
          href={"/orders/" + encodeURIComponent(source.key) + "?" + sourceContext}
        >
          {t("order")}
        </Link>
      ) : source?.kind === "ATTEMPT" && user?.permissions.includes("ATTEMPT.VIEW") ? (
        <Link
          className="underline"
          href={"/attempts/" + encodeURIComponent(source.key) + "?" + sourceContext}
        >
          {t("attempt")}
        </Link>
      ) : source?.kind === "AI_OUTPUT" ? (
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" variant="secondary" onClick={() => setAiDrawerOpen(true)}>
            {tQuestion(record.ticket.category === "QUESTION" ? "openAiOutput" : "openSource")}
          </Button>
          <Badge className="font-mono">{source.outputId}</Badge>
        </div>
      ) : (
        record.ticket.category !== "OTHER" && <p>{t("noSource")}</p>
      )}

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

      {editable && record.ticket.category === "ORDER" && <RefundDeadlines desk={desk} id={id} />}
      {user?.permissions.includes("ORDER.VIEW") &&
        record.destination?.kind === "ORDER" &&
        record.destination.grantClock && (
          <GrantDeadline desk={desk} clock={record.destination.grantClock} />
        )}
      <div className="grid gap-4 md:grid-cols-2">
        <section>
          <h2>{t("conversation")}</h2>
          {messages.publicMessages.length ? bucket(messages.publicMessages) : t("empty")}
        </section>
        <section>
          <h2>{t("notes")}</h2>
          {messages.internalNotes.length ? bucket(messages.internalNotes) : t("empty")}
        </section>
      </div>
      {editable && (
        <section aria-labelledby="ticket-history-title">
          <h2 id="ticket-history-title">{t("history")}</h2>
          <ul className="divide-y divide-border">
            {history.map((h) => (
              <li key={h.transitionId} className="space-y-1 py-2">
                <div className="flex flex-wrap items-baseline gap-x-3">
                  <span className="font-medium">
                    {label(t, actions, h.action, "otherHistoryAction")}
                  </span>
                  {h.occurredAt && (
                    <span className="text-caption text-text-secondary">
                      <EventTime value={h.occurredAt} />
                    </span>
                  )}
                </div>
                {h.reason && (
                  <p className="whitespace-pre-wrap">
                    {t("reason")}: {h.reason}
                  </p>
                )}
                {(h.action === "CHANNEL_RECEIPT" || h.action === "TECHNICAL_RESPONSE") && (
                  <dl className="grid gap-x-4 sm:grid-cols-[max-content_minmax(0,1fr)] [&>dt]:text-text-secondary">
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
                    <TimeField label={t("due")} value={h.technicalDueAt} unknown={t("unknown")} />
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
                  <Link href={"/support/incidents/" + encodeURIComponent(h.incidentId)}>
                    {t("incident")}
                  </Link>
                )}
              </li>
            ))}
          </ul>
        </section>
      )}
      {user?.permissions.includes("AUDIT.VIEW") && (
        <Link
          href={
            "/audit?" +
            new URLSearchParams({
              targetType: "TICKET",
              targetId: id,
              returnTo: "/support/" + id + (queue ? "?" + queue : ""),
            })
          }
        >
          {t("audit")}
        </Link>
      )}
      {status && (
        <p role="status">
          {t(status)}{" "}
          {status !== "recorded" && (
            <Button onClick={() => void readAgain()}>{t("retry")}</Button>
          )}
        </p>
      )}
      {!readonly && (
        <div className="flex flex-wrap gap-2">
          {commands.map((c) => (
            <Button
              key={c}
              disabled={pending || status === "conflict" || status === "uncertain"}
              onClick={() => {
                setVersion(record.version);
                setCmd(c);
                setReason("");
                setTarget("");
                setRealm("APP");
              }}
            >
              {t(c)}
            </Button>
          ))}
        </div>
      )}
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
                <DialogDescription>
                  {t("ticket")}: #{shortTicketCode(id)} · {t("sender")}:{" "}
                  {formatSenderSummary(record).primary ??
                    (record.ownerId ? t("unknownAccount") : tQuestion("noOwner"))}
                </DialogDescription>
              </DialogHeader>
              <div className="flex flex-col gap-4">
                {requiresTarget && (
                  <FormField
                    label={t(
                      cmd === "transfer" ? "dest" : cmd === "assign" ? "assignee" : "incidentId",
                    )}
                  >
                    {(f) => (
                      <Input
                        {...f}
                        required
                        value={target}
                        onChange={(e) => setTarget(e.target.value)}
                      />
                    )}
                  </FormField>
                )}
                {cmd === "assign" && (
                  <FormField label={t("realm")}>
                    {(f) => (
                      <Select
                        {...f}
                        value={realm}
                        options={realms.map((v) => ({ value: v, label: t(v) }))}
                        onValueChange={(v) => setRealm(v === "MASTER" ? "MASTER" : "APP")}
                      />
                    )}
                  </FormField>
                )}
                {(cmd === "reply" || cmd === "close") && (
                  <FormField label={t("reply")}>
                    {(f) => (
                      <Textarea
                        {...f}
                        maxLength={8000}
                        required
                        value={reply}
                        onChange={(e) => {
                          if (reply !== e.target.value) keys.current.reply = "";
                          setReply(e.target.value);
                        }}
                      />
                    )}
                  </FormField>
                )}
                {cmd === "note" && (
                  <FormField label={t("note")}>
                    {(f) => (
                      <Textarea
                        {...f}
                        maxLength={8000}
                        required
                        value={note}
                        onChange={(e) => {
                          if (note !== e.target.value) keys.current.note = "";
                          setNote(e.target.value);
                        }}
                      />
                    )}
                  </FormField>
                )}
                {requiresReason && (
                  <FormField
                    label={t(
                      cmd === "close" ? "conclusion" : cmd === "newIncident" ? "title" : "reason",
                    )}
                  >
                    {(f) => (
                      <Textarea
                        {...f}
                        required
                        maxLength={cmd === "newIncident" ? 160 : 2000}
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                      />
                    )}
                  </FormField>
                )}
                {changed || status === "conflict" || status === "uncertain" ? (
                  <p role="alert">
                    {t(status === "uncertain" ? "uncertain" : "conflict")}{" "}
                    <Button onClick={() => void readAgain()}>{t("retry")}</Button>
                  </p>
                ) : null}
              </div>
              <DialogFooter>
                <Button variant="secondary" disabled={pending} onClick={() => setCmd(null)}>
                  {t("cancel")}
                </Button>
                <Button
                  disabled={!valid || pending || status === "conflict" || status === "uncertain"}
                  onClick={() => void submit()}
                >
                  {t("confirm")}
                </Button>
              </DialogFooter>
            </>
          )}
        </DialogContent>
      </Dialog>
    </>
  );
}

function TimeField({ label, value, unknown }: { label: string; value?: string; unknown: string }) {
  return (
    <>
      <dt>{label}</dt>
      <dd>{value ? <EventTime value={value} /> : unknown}</dd>
    </>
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
    <section>
      <h2>{t("grantClock")}</h2>
      <dl>
        <TimeField label={t("paidReceipt")} value={clock.receivedAt} unknown={unknown} />
        <TimeField label={t("grantDeadline")} value={clock.dueAt} unknown={unknown} />
        <TimeField label={t("actualGrant")} value={clock.grantedAt} unknown={unknown} />
        <dt>{t("state")}</dt>
        <dd>{clock.state && clock.state !== "UNKNOWN" ? t(clock.state) : unknown}</dd>
        {clock.ruleVersion && (
          <>
            <dt>{t("rule")}</dt>
            <dd>{label(t, rules, clock.ruleVersion, "otherDeadlineRule")}</dd>
          </>
        )}
        {calendars.length > 0 && <CalendarList t={t} entries={calendars} />}
      </dl>
      {clock.missingYear != null && <p>{t("missingYear", { year: clock.missingYear })}</p>}
    </section>
  );
}

function RefundDeadlines({ desk, id }: { desk: Desk; id: string }) {
  const { client, t, user } = desk;
  const q = useQuery({
    ...scopeOptions,
    queryKey: ["desk-refund-clock", user?.realm, user?.id, id],
    queryFn: () => api.getRefundCorrespondenceClock(client(), id),
  });
  const notice = <Notice desk={desk} error={q.error} reload={() => void q.refetch()} />;
  if (!q.data || (q.isError && denied(q.error))) return notice;
  const clock = q.data;
  const unknown = t("unknown");
  const calendars = Object.entries(clock.calendars ?? {});
  return (
    <section>
      <h2>{t("correspondence")}</h2>
      {q.isError && notice}
      <dl>
        <TimeField label={t("incidentTime")} value={clock.incident?.effectiveAt} unknown={unknown} />
        <TimeField label={t("firstEmail")} value={clock.firstEmail?.effectiveAt} unknown={unknown} />
        <TimeField
          label={t("supplement")}
          value={clock.firstSupplementRequest?.effectiveAt}
          unknown={unknown}
        />
        <TimeField label={t("validEmail")} value={clock.validEmail?.effectiveAt} unknown={unknown} />
        <TimeField
          label={t("emailDue")}
          value={clock.submissionClosesExclusive}
          unknown={unknown}
        />
        <dt>{t("windowState")}</dt>
        <dd>{clock.window && clock.window !== "UNKNOWN" ? t(clock.window) : unknown}</dd>
        <TimeField label={t("responseDue")} value={clock.responseDueAt} unknown={unknown} />
        <TimeField label={t("staffEmail")} value={clock.humanResponse?.effectiveAt} unknown={unknown} />
        <dt>{t("responseState")}</dt>
        <dd>{clock.response && clock.response !== "UNKNOWN" ? t(clock.response) : unknown}</dd>
        <dt>{t("rule")}</dt>
        <dd>
          {clock.ruleVersion
            ? label(t, rules, clock.ruleVersion, "otherDeadlineRule")
            : unknown}
        </dd>
        {calendars.length > 0 && <CalendarList t={t} entries={calendars} />}
      </dl>
      {clock.missingCalendarYear != null && (
        <p>{t("missingYear", { year: clock.missingCalendarYear })}</p>
      )}
    </section>
  );
}
