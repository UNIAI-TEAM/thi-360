"use client";
import { useInfiniteQuery } from "@tanstack/react-query";
import { Button, CardList, CardListItem, ListCard, ListCardTag, PageHeader, StatusChip } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useEffect } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import type { SupportApi } from "./submission";
import { linkStyle, PublicTimes, QueryNotice, Stamp } from "./thread";
import { StudentStateFilter } from "@/components/student-state-filter";

export function SupportList({ owner, api, intake }: { owner: string; api: SupportApi; intake: boolean }) {
  const t = useTranslations("supportFlow");
  const params = useSearchParams(); const router = useRouter();
  const receipts = params.get("view") === "receipts";
  const selected = receipts ? null : params.get("state");
  const state = selected === "NEW" || selected === "IN_PROGRESS" || selected === "RESOLVED" ? selected : undefined;
  const query = useInfiniteQuery({ queryKey: ["support", owner, receipts ? "receipts" : "tickets", state],
    queryFn: async ({ pageParam }) => {
      const q = { cursor: pageParam };
      if (!receipts) return api.listMySupportTickets(state ? { ...q, state } : q);
      const page = await api.listMySupportReceipts(q);
      return { ...page, items: page.items.flatMap(r => r.result === "RECORDED" && r.ticketId && r.receivedAt ?
        [{ ticketId: r.ticketId, receivedAt: r.receivedAt }] : []) };
    }, initialPageParam: undefined as string | undefined, getNextPageParam: p => p.nextCursor ?? undefined, retry: false });
  type Ticket = Awaited<ReturnType<SupportApi["getMySupportTicket"]>>;
  const rows = query.data?.pages.flatMap<Ticket | Pick<Ticket, "ticketId" | "receivedAt">>(p => p.items);
  const here = "/account/support" + (params.size ? "?" + params.toString() : "");
  const { isSuccess, isFetching, hasNextPage, fetchNextPage } = query;
  useEffect(() => {
    const target = window.location.hash.slice(1);
    if (!/^request-[a-f0-9-]{36}$/i.test(target) || !isSuccess || isFetching) return;
    const link = document.getElementById(target)?.querySelector("a");
    if (link) { link.focus({ preventScroll: true }); link.scrollIntoView({ block: "nearest" }); }
    else if (hasNextPage) void fetchNextPage();
  }, [isSuccess, isFetching, hasNextPage, fetchNextPage, rows?.length]);
  return <><PageHeader title={t(receipts ? "receipts" : "title")}
    actions={intake && <Button asChild><Link href="/account/support/new">{t("submit")}</Link></Button>}/>
    <nav className="flex flex-wrap gap-4"><Link className={linkStyle} aria-current={!receipts ? "page" : undefined} href="/account/support">{t("title")}</Link>
      <Link className={linkStyle} aria-current={receipts ? "page" : undefined} href="/account/support?view=receipts">{t("receipts")}</Link></nav>
    {!receipts && <StudentStateFilter label={t("filter")} value={state??""} options={[
      {value:"",label:t("all")},...(["NEW","IN_PROGRESS","RESOLVED"] as const).map(value=>({value,label:t(value)}))]}
      onChange={v=>router.replace("/account/support"+(v?"?state="+v:""),{scroll:false})}/>}
    {query.isError ? <QueryNotice error={query.error} retry={query.refetch}/> : !rows ? <p role="status">{t("loading")}</p> :
      <>{!rows.length ? <div><p role="status">{t(receipts ? "noReceipts" : state ? "noMatch" : "empty")}</p>
        {state && <Link className={linkStyle} href="/account/support">{t("clearFilter")}</Link>}</div> :
      <CardList className="motion-safe:animate-content-in rounded-xl border border-border bg-surface">{rows.map(row =>
        <CardListItem id={"request-" + row.ticketId} key={row.ticketId}>
          <ListCard title={<Link className={linkStyle + " wrap-anywhere"} onClick={() => {
            history.replaceState(history.state, "", here + "#request-" + row.ticketId);
          }} href={"/account/support/" + row.ticketId + "?" +
            new URLSearchParams({from: here + "#request-" + row.ticketId})}>
            {"shortTitle" in row && row.shortTitle ? row.shortTitle + " · " + row.ticketId : row.ticketId}
          </Link>}
            status={"state" in row && <StatusChip tone={row.state === "RESOLVED" ? "success" : row.state === "IN_PROGRESS" ? "info" : "neutral"}>{t(row.state)}</StatusChip>}
            tags={"category" in row && <ListCardTag>{t(row.category)}</ListCardTag>}>
            <p className="text-label text-text-secondary">{t("received")}: <Stamp value={row.receivedAt}/></p>
            {"state" in row && <PublicTimes {...row}/>}
          </ListCard>
        </CardListItem>)}</CardList>}
      {query.hasNextPage && <Button variant="secondary" disabled={query.isFetching} onClick={() => void query.fetchNextPage()}>{t("more")}</Button>}</>}
  </>;
}
