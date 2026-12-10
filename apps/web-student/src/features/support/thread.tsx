"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import {
  Button,
  DetailHeader,
  ListCardTag,
  LiveStatus,
  cn,
  focusRing,
  StatusChip,
  SupportChatThread,
  type StatusTone,
  type SupportChatMessage,
} from "@thi360/ui";
import { RefreshCw } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { loadOfficialResultRevision } from "@/features/attempt-result/api";
import { useEffect, useMemo, useRef, useState } from "react";
import type { ReactNode } from "react";
import { isSessionDenial, supportError, type SupportApi } from "./submission";

/** Tự tải lại trao đổi khi tab đang mở để thấy trả lời mới không cần bấm (UNI-3185); admin dùng 4 giây. */
const LIVE_POLL_MS = 5000;

type TicketState = Awaited<ReturnType<SupportApi["getMySupportTicket"]>>["state"];

const TICKET_STATE_TONE: Record<TicketState, StatusTone> = {
  NEW: "neutral",
  IN_PROGRESS: "info",
  RESOLVED: "success",
};

export const linkStyle =
  "inline-flex min-h-11 items-center text-label font-semibold text-primary-text underline";

export function QueryNotice({ error, retry }: { error: unknown; retry: () => unknown }) {
  const t = useTranslations("supportFlow");
  return (
    <div className="grid justify-items-start gap-2">
      <p role="alert">{t(supportError(error))}</p>
      <Button type="button" variant="secondary" onClick={() => void retry()}>
        {t("retry")}
      </Button>
    </div>
  );
}

export function Stamp({ value }: { value: string }) {
  const format = useFormatter();
  return (
    <time dateTime={value} className="tabular-nums">
      {format.dateTime(new Date(value), { dateStyle: "medium", timeStyle: "short" })}
    </time>
  );
}

export function PublicTimes({
  latestVisibleAt,
  publicDeadlineAt,
}: {
  latestVisibleAt?: string;
  publicDeadlineAt?: string | null;
}) {
  const t = useTranslations("supportFlow");
  return (
    <>
      {latestVisibleAt && (
        <>
          <span aria-hidden className="text-text-muted">·</span>
          <span>
            {t("latest")}: <Stamp value={latestVisibleAt} />
          </span>
        </>
      )}
      <span aria-hidden className="text-text-muted">·</span>
      <span className="text-text-secondary">
        {publicDeadlineAt ? (
          <>
            {t("publicDeadline")}: <Stamp value={publicDeadlineAt} />
          </>
        ) : (
          t("deadlineUnavailable")
        )}
      </span>
    </>
  );
}

function ConversationNotice({ latest }: { latest: string | null | undefined }) {
  const t = useTranslations("supportFlow");
  const seen = useRef<string | null | undefined>(undefined);
  const [announce, setAnnounce] = useState(false);
  useEffect(() => {
    if (latest === undefined) return; // No successful read yet.
    const before = seen.current;
    seen.current = latest;
    if (before === undefined || latest === before || latest === null) return;
    // Commit a blank region before repeating identical text for a subsequent message.
    setAnnounce(false);
    const timer = window.setTimeout(() => setAnnounce(true), 100);
    return () => window.clearTimeout(timer);
  }, [latest]);
  return <LiveStatus message={announce ? t("newMessage") : ""} />;
}

/** Back to the history row of the attempt, keeping the filters recorded at intake when `from` points at that row. */
function attemptEntry(attemptId: string, from: string) {
  const row = "#support-" + encodeURIComponent(attemptId);
  const url = new URL(from, "https://local.invalid");
  return url.pathname === "/history" && url.hash === row ? from : "/history" + row;
}

export function SupportThread({
  owner,
  id,
  api,
  from,
  verify,
  supplement,
}: {
  owner: string;
  id: string;
  api: SupportApi;
  from: string;
  verify: () => Promise<void>;
  supplement: (resolved: boolean, refresh: () => void) => ReactNode;
}) {
  const t = useTranslations("supportFlow");
  const title = useTranslations("support");
  const detail = useQuery({
    queryKey: ["support", owner, "ticket", id],
    queryFn: () => api.getMySupportTicket(id),
    retry: false,
    refetchInterval: LIVE_POLL_MS,
    refetchIntervalInBackground: false,
  });
  const revisionId = detail.data?.source?.kind === "RESULT" ? detail.data.source.id : undefined;
  const revision = useQuery({
    queryKey: ["support", owner, "revision", revisionId],
    enabled: !!revisionId,
    queryFn: () => loadOfficialResultRevision(revisionId!),
    retry: false,
    gcTime: 0,
  });
  const messages = useInfiniteQuery({
    queryKey: ["support", owner, "messages", id],
    enabled: !!detail.data && !detail.isError,
    queryFn: ({ pageParam }) => api.listMySupportMessages(id, { cursor: pageParam }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    retry: false,
    refetchInterval: LIVE_POLL_MS,
    refetchIntervalInBackground: false,
  });
  const rows = useMemo(
    () => messages.data?.pages.flatMap((p) => p.items).slice().reverse(),
    [messages.data],
  );
  const mounted = useRef(false);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const loadFileRef = useRef<(fileId: string) => Promise<Blob>>(async () => {
    throw new Error("Loader not ready");
  });
  async function loadSupportFile(fileId: string): Promise<Blob> {
    try {
      await verify();
      await api.headMySupportFile(fileId);
      const blob = await api.getMySupportFile(fileId);
      await verify();
      if (!mounted.current) throw new Error("Unmounted");
      return blob;
    } catch (e) {
      if (mounted.current && !isSessionDenial(e)) {
        void messages.refetch();
      }
      throw e;
    }
  }
  useEffect(() => {
    loadFileRef.current = loadSupportFile;
  });

  const chatMessages = useMemo<SupportChatMessage[]>(
    () =>
      (rows ?? []).map((row) => ({
        id: row.messageId,
        side: row.author === "LEARNER" ? "self" : "other",
        authorLabel: t(row.author),
        sentAt: row.receivedAt,
        text: row.text,
        attachments: row.files.map((f) => ({
          id: f.id,
          name: f.name,
          load: () => loadFileRef.current(f.id),
        })),
      })),
    [rows, t],
  );

  if (detail.isError) return <QueryNotice error={detail.error} retry={detail.refetch} />;
  const ticket = detail.data;
  if (!ticket) return <p role="status">{t("loading")}</p>;

  function refresh() {
    void detail.refetch();
    void messages.refetch();
  }

  const displayCode = ticket.code?.trim() || ticket.ticketId.slice(0, 8);
  const formattedCode = ticket.code?.trim() ? displayCode : `#${displayCode}`;
  const headerTitle = ticket.shortTitle?.trim() || title("detail", { code: displayCode });
  const hasRelatedLinks = Boolean(
    ticket.source?.kind === "ATTEMPT" ||
      (revisionId && revision.data?.id === revisionId && revision.data.attemptId) ||
      ticket.relatedTicketId,
  );
  const composerSlot = !messages.isError
    ? supplement(ticket.state === "RESOLVED", refresh)
    : undefined;

  return (
    <div className="grid min-w-0 gap-5">
      <DetailHeader
        title={headerTitle}
        titleProps={{ className: "wrap-anywhere" }}
        back={{ href: from, label: t("back") }}
        linkComponent={Link}
        chips={
          <>
            <StatusChip tone={TICKET_STATE_TONE[ticket.state]}>{t(ticket.state)}</StatusChip>
            <ListCardTag>{t(ticket.category)}</ListCardTag>
          </>
        }
        description={
          <div className="flex flex-wrap items-center gap-x-2.5 gap-y-1 text-caption text-text-muted">
            <span className="font-mono font-medium text-text tabular-nums">{formattedCode}</span>
            <span aria-hidden className="text-text-muted">·</span>
            <span>
              {t("received")}: <Stamp value={ticket.receivedAt} />
            </span>
            <PublicTimes
              latestVisibleAt={ticket.latestVisibleAt}
              publicDeadlineAt={ticket.publicDeadlineAt}
            />
          </div>
        }
      >
        {hasRelatedLinks && (
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1">
            {ticket.source?.kind === "ATTEMPT" && (
              <Link className={linkStyle} prefetch={false} href={attemptEntry(ticket.source.id, from)}>
                {t("entry")}
              </Link>
            )}
            {revisionId && revision.data?.id === revisionId && revision.data.attemptId && (
              <Link
                className={linkStyle}
                prefetch={false}
                href={"/attempts/" + encodeURIComponent(revision.data.attemptId) + "/result"}
              >
                {t("entry")}
              </Link>
            )}
            {ticket.relatedTicketId && (
              <Link
                className={linkStyle}
                href={"/account/support/" + encodeURIComponent(ticket.relatedTicketId)}
              >
                {t("related")}
              </Link>
            )}
          </div>
        )}
      </DetailHeader>

      <ConversationNotice
        key={owner + ":" + id}
        latest={messages.isSuccess ? rows?.at(-1)?.messageId ?? null : undefined}
      />

      <section className="overflow-hidden rounded-xl border border-border bg-surface shadow-xs">
        {/* Thanh đầu khung chat gọn: tên + số tin, nút tải lại chỉ có biểu tượng (UNI-3185). */}
        <div className="flex items-center justify-between gap-2 border-b border-border py-1.5 ps-4 pe-1.5 sm:ps-5">
          <h2 className="text-label font-semibold text-text">
            {t("conversation")}
            {rows && rows.length > 0 && <span className="ms-1.5 font-normal text-text-muted tabular-nums">{rows.length}</span>}
          </h2>
          <button type="button" onClick={refresh} aria-label={t("refresh")} title={t("refresh")}
            className={cn("inline-flex size-8 items-center justify-center rounded-md text-text-muted transition-colors duration-(--duration-fast) hover:bg-subtle hover:text-text motion-reduce:transition-none", focusRing)}>
            <RefreshCw aria-hidden className="size-4" />
          </button>
        </div>

        {messages.isError ? (
          <div className="p-4 sm:p-5">
            <QueryNotice error={messages.error} retry={messages.refetch} />
          </div>
        ) : !rows ? (
          <>
            <div className="p-4 sm:p-5">
              <p role="status" className="text-body text-text-muted">
                {t("loading")}
              </p>
            </div>
            {composerSlot && (
              <div className="border-t border-border bg-page/60 px-4 py-4 sm:px-5">
                {composerSlot}
              </div>
            )}
          </>
        ) : (
          <SupportChatThread
            messages={chatMessages}
            className="rounded-none border-0"
            labels={{
              logLabel: t("conversation"),
              emptyTitle: t("noMessages"),
              emptyDescription: undefined,
            }}
            topAction={
              messages.hasNextPage ? (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={messages.isFetching}
                  onClick={() => void messages.fetchNextPage()}
                >
                  {t("more")}
                </Button>
              ) : undefined
            }
            composer={composerSlot}
          />
        )}
      </section>
    </div>
  );
}
