"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { Button, DetailHeader, LiveStatus } from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { loadOfficialResultRevision } from "@/features/attempt-result/api";
import { useEffect, useRef, useState } from "react";
import type { ReactNode } from "react";
import { isSessionDenial, supportError, type SupportApi } from "./submission";

export const linkStyle = "inline-flex min-h-11 items-center text-label font-semibold text-primary-text underline";
export function QueryNotice({ error, retry }: { error: unknown; retry: () => unknown }) {
  const t = useTranslations("supportFlow");
  return <div className="grid justify-items-start gap-2"><p role="alert">{t(supportError(error))}</p>
    <Button type="button" variant="secondary" onClick={() => void retry()}>{t("retry")}</Button></div>;
}
export function Stamp({ value }: { value: string }) {
  const format = useFormatter();
  return <time dateTime={value}>{format.dateTime(new Date(value), { dateStyle: "medium", timeStyle: "short" })}</time>;
}
export function PublicTimes({ latestVisibleAt, publicDeadlineAt }: { latestVisibleAt?: string; publicDeadlineAt?: string | null }) {
  const t = useTranslations("supportFlow");
  return <>{latestVisibleAt && <p>{t("latest")}: <Stamp value={latestVisibleAt}/></p>}
    <p className="text-label text-text-secondary">{publicDeadlineAt ? <>{t("publicDeadline")}: <Stamp value={publicDeadlineAt}/></> : t("deadlineUnavailable")}</p></>;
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
  return <LiveStatus message={announce ? t("newMessage") : ""}/>;
}

/** Back to the history row of the attempt, keeping the filters recorded at intake when `from` points at that row. */
function attemptEntry(attemptId: string, from: string) {
  const row = "#support-" + encodeURIComponent(attemptId);
  const url = new URL(from, "https://local.invalid");
  return url.pathname === "/history" && url.hash === row ? from : "/history" + row;
}

export function SupportThread({ owner, id, api, from, verify, supplement }: {
  owner: string; id: string; api: SupportApi; from: string; verify: () => Promise<void>;
  supplement: (resolved: boolean, refresh: () => void) => ReactNode;
}) {
  const t = useTranslations("supportFlow");
  const title = useTranslations("support");
  const detail = useQuery({ queryKey: ["support", owner, "ticket", id], queryFn: () => api.getMySupportTicket(id), retry: false });
  const revisionId = detail.data?.source?.kind === "RESULT" ? detail.data.source.id : undefined;
  const revision = useQuery({ queryKey: ["support", owner, "revision", revisionId],
    enabled: !!revisionId, queryFn: () => loadOfficialResultRevision(revisionId!), retry: false, gcTime: 0 });
  const messages = useInfiniteQuery({ queryKey: ["support", owner, "messages", id], enabled: !!detail.data && !detail.isError,
    queryFn: ({ pageParam }) => api.listMySupportMessages(id, { cursor: pageParam }), initialPageParam: undefined as string | undefined,
    getNextPageParam: page => page.nextCursor ?? undefined, retry: false });
  const rows = messages.data?.pages.flatMap(p => p.items).slice().reverse();
  const [downloadError, setDownloadError] = useState<ReturnType<typeof supportError> | null>(null);
  const mounted = useRef(false);
  useEffect(() => { mounted.current = true; return () => { mounted.current = false; }; }, []);
  async function download(file: { id: string; name: string }) {
    setDownloadError(null);
    try {
      await verify();
      await api.headMySupportFile(file.id);
      const blob = await api.getMySupportFile(file.id);
      await verify();
      if (!mounted.current) return;
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a"); a.href = url; a.download = file.name; a.click();
      setTimeout(() => URL.revokeObjectURL(url), 0);
    } catch (e) { if (mounted.current && !isSessionDenial(e)) { setDownloadError(supportError(e)); void messages.refetch(); } }
  }
  if (detail.isError) return <QueryNotice error={detail.error} retry={detail.refetch}/>;
  const ticket = detail.data;
  if (!ticket) return <p role="status">{t("loading")}</p>;
  function refresh() { void detail.refetch(); void messages.refetch(); }
  return <>
    <DetailHeader title={title("detail", { code: ticket.code?.trim() || ticket.ticketId.slice(0, 8) })} titleProps={{className:"wrap-anywhere"}}
      back={{href:from,label:t("back")}} linkComponent={Link}>
      <p>{t(ticket.category)} · {t(ticket.state)}</p><p>{t("received")}: <Stamp value={ticket.receivedAt}/></p>
      <PublicTimes {...ticket}/>
      {ticket.source?.kind === "ATTEMPT" &&
        <Link className={linkStyle} prefetch={false} href={attemptEntry(ticket.source.id, from)}>{t("entry")}</Link>}
      {revisionId && revision.data?.id === revisionId && revision.data.attemptId &&
        <Link className={linkStyle} prefetch={false} href={"/attempts/" + encodeURIComponent(revision.data.attemptId) + "/result"}>{t("entry")}</Link>}
      {ticket.relatedTicketId && <Link className={linkStyle} href={"/account/support/" + encodeURIComponent(ticket.relatedTicketId)}>{t("related")}</Link>}
    </DetailHeader>
    <section className="grid gap-3"><div className="flex flex-wrap items-center justify-between gap-2"><h2 className="text-title font-semibold">{t("conversation")}</h2>
      <Button variant="secondary" onClick={refresh}>{t("refresh")}</Button></div>
      <ConversationNotice key={owner+":"+id} latest={messages.isSuccess ? rows?.at(-1)?.messageId ?? null : undefined}/>
      {downloadError && <p role="alert">{t(downloadError)}</p>}
      {messages.isError ? <QueryNotice error={messages.error} retry={messages.refetch}/> : !rows ? <p role="status">{t("loading")}</p> :
        rows.length === 0 ? <p role="status">{t("noMessages")}</p> :
        <>{messages.hasNextPage && <Button variant="secondary" disabled={messages.isFetching} onClick={() => void messages.fetchNextPage()}>{t("more")}</Button>}
          <ol role="list" className="motion-safe:animate-content-in grid gap-3">{rows.map(row => <li key={row.messageId} className="grid gap-2 rounded-xl border border-border bg-surface p-4">
            <p className="text-label text-text-secondary"><strong>{t(row.author)}</strong> · <Stamp value={row.receivedAt}/></p>
            <p className="whitespace-pre-wrap wrap-anywhere">{row.text}</p>{row.files.map(f => <button type="button" className={linkStyle + " wrap-anywhere text-left"} key={f.id}
              onClick={() => void download(f)}>{f.name}</button>)}</li>)}</ol></>}
    </section>
    {!messages.isError && supplement(ticket.state === "RESOLVED", refresh)}
  </>;
}
