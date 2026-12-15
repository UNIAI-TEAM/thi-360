"use client";

import { QueryCache, QueryClient, QueryClientProvider, useQuery, useQueryClient } from "@tanstack/react-query";
import { XSRF_COOKIE_NAME } from "@thi360/web-kit/client";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { DetailHeader, PageHeader } from "@thi360/ui";
import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { flushSync } from "react-dom";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { StudentWorkspaceMain } from "@/components/student-workspace";
import { loadOptionalSession } from "@/features/session/api";
import { useOptionalSession } from "@/features/session/use-optional-session";
import { loadMyExams } from "@/features/my-exams/api";
import { studentPrincipalGuard } from "@/lib/api/client";
import { useListReturnHref } from "@/lib/list-return";
import { DenialStoreProvider, useDenialStore, useSessionReconciler } from "@/lib/realtime/gated-query";
import { subscribeStudentSessionEvents } from "@/lib/realtime/session-sync";
import { type DenialStore } from "@thi360/web-kit/realtime";
import { returnPath } from "./context";
import { SupportList } from "./list";
import { SupportForm } from "./support-form";
import { PrincipalMismatchError, SupportHttpError } from "@thi360/api-client";
import { AttemptActive, IntakeDenied, isSessionDenial, openJournal, sessionMarker, supportApi, verifyOwner, type Category, type SupportApi } from "./submission";
import { linkStyle, QueryNotice, SupportThread } from "./thread";

type Screen = { view: "list" } | { view: "new" } | { view: "detail"; id: string };
type Session = NonNullable<Awaited<ReturnType<typeof loadOptionalSession>>>;
type Verified = { session: Session; marker: string | null };
type Access = { kind: "loading" | "guest" | "error" | "expired" } | { kind: "user"; value: Verified };
type Admission = "allowed" | "closed" | "unavailable";

function Contact() {
  const t = useTranslations("supportFlow");
  return <Link href="/#support" className={linkStyle}>{t("contact")}</Link>;
}
function Closed() {
  const t = useTranslations("supportFlow");
  return <aside className="rounded-lg border border-border bg-surface p-4"><p>{t("closed")}</p><Contact/></aside>;
}
export function SupportWorkspace({ screen }: { screen: Screen }) {
  const t = useTranslations("supportFlow");
  const denialStore = useDenialStore();
  const reconciler = useSessionReconciler();
  const [access, setAccess] = useState<Access>({ kind: "loading" });
  const [suppressSharedHeader, setSuppressSharedHeader] = useState(
    () => reconciler?.isReconciling() ?? false,
  );
  const [epoch, bump] = useState(0);
  const lastOwnerIdRef = useRef<string | null>(null);
  const recheckRef = useRef<() => void>(() => {});
  useEffect(() => {
    let revision = 0;
    function hide() {
      revision++;
      const clear = () => {
        setSuppressSharedHeader(true);
        setAccess({ kind: "loading" });
      };
      try {
        flushSync(clear);
      } catch {
        clear();
      }
    }
    function setGuestSynchronously() {
      revision++;
      lastOwnerIdRef.current = null;
      const clearGuest = () => {
        setSuppressSharedHeader(true);
        setAccess({ kind: "guest" });
      };
      try {
        flushSync(clearGuest);
      } catch {
        clearGuest();
      }
    }
    function applySession(session: Session | null, marker: string | null) {
      if (!session || session.access !== "EXAM" || session.realm !== "APP") {
        lastOwnerIdRef.current = null;
        setSuppressSharedHeader(true);
        setAccess({ kind: "guest" });
      } else {
        if (lastOwnerIdRef.current !== null && lastOwnerIdRef.current !== session.id) {
          denialStore.reset();
        }
        lastOwnerIdRef.current = session.id;
        setSuppressSharedHeader(false);
        setAccess({ kind: "user", value: { session, marker } });
      }
    }
    async function check() {
      if (reconciler?.isReconciling()) return;
      const n = ++revision;
      try {
        const readSession = async () => {
          try {
            return await loadOptionalSession();
          } catch (error) {
            if (error instanceof PrincipalMismatchError && error.reason === "stale-epoch" && n === revision && !reconciler?.isReconciling()) {
              return loadOptionalSession();
            }
            throw error;
          }
        };
        const before = sessionMarker();
        let session = await readSession();
        // Refresh can rotate the marker. Authenticate the replacement before exposing cached data.
        const marker = sessionMarker();
        if (before !== marker) session = await readSession();
        if (marker !== sessionMarker()) throw new Error();
        if (n !== revision || reconciler?.isReconciling()) return;
        applySession(session, marker);
      } catch { if (n === revision && !reconciler?.isReconciling()) setAccess({ kind: "error" }); }
    }
    recheckRef.current = () => {
      hide();
      void check();
    };
    function visible() { if (document.hidden) hide(); else void check(); }
    function restored(e: PageTransitionEvent) { if (e.persisted) { hide(); void check(); } }
    void check();
    function changed(event: Event) {
      const mutation = event as Event & { changed?: { name: string }[]; deleted?: { name: string }[] };
      if ([...(mutation.changed ?? []), ...(mutation.deleted ?? [])].some(cookie => cookie.name === XSRF_COOKIE_NAME)) { hide(); void check(); }
    }
    const cookies = "cookieStore" in window ? window.cookieStore : null;
    cookies?.addEventListener("change", changed);
    const unsubSessionFlow = reconciler
      ? reconciler.subscribe((event) => {
          if (event.phase === "started") {
            lastOwnerIdRef.current = null;
            hide();
          } else if (event.phase === "logged-out") {
            setGuestSynchronously();
          } else if (event.outcome.kind === "session") {
            applySession(event.outcome.session, sessionMarker());
          } else if (event.outcome.kind === "guest") {
            applySession(null, null);
          } else {
            setAccess({ kind: "error" });
          }
        })
      : (() => {
          const unsubMismatch = studentPrincipalGuard.onMismatch(() => {
            lastOwnerIdRef.current = null;
            studentPrincipalGuard.reset();
            denialStore.reset();
            hide();
            void check();
          });
          const unsubSession = subscribeStudentSessionEvents((event) => {
            if (event.type === "session-logged-out") {
              studentPrincipalGuard.reset();
              denialStore.reset();
              setGuestSynchronously();
            } else {
              hide();
              void check();
            }
          });
          return () => {
            unsubMismatch();
            unsubSession();
          };
        })();
    document.addEventListener("visibilitychange", visible); window.addEventListener("pagehide", hide); window.addEventListener("pageshow", restored);
    return () => { revision++; unsubSessionFlow(); cookies?.removeEventListener("change", changed); document.removeEventListener("visibilitychange", visible); window.removeEventListener("pagehide", hide); window.removeEventListener("pageshow", restored); };
  }, [denialStore, epoch, reconciler]);
  const onMarkerRotated = useCallback(() => {
    recheckRef.current();
  }, []);
  const shared = useOptionalSession();
  const account: HeaderAccount = access.kind === "user" ? { kind: "user", session: access.value.session }
    : access.kind === "loading" && !suppressSharedHeader && shared.data ? { kind: "user", session: shared.data }
    : { kind: access.kind === "loading" ? "loading" : "guest" };
  return <div className="student-workspace min-h-screen bg-page text-text"><StudentHeader skipTo="#student-work" account={account}/>
    <StudentWorkspaceMain>{access.kind === "user" ? <Owned key={JSON.stringify([access.value.session.id, access.value.marker])} identity={access.value} screen={screen}
      denialStore={denialStore}
      onMarkerRotated={onMarkerRotated}
      revoke={() => flushSync(() => setAccess(current => current.kind === "user" &&
        current.value.session.id === access.value.session.id && current.value.marker === access.value.marker ?
        { kind: "expired" } : current))}/> :
      <><PageHeader title={t("title")}/>{access.kind === "loading" ? <p role="status">{t("loading")}</p> :
        access.kind === "error" ? <QueryNotice error={null} retry={() => bump(n => n + 1)}/> : <p>{t(access.kind === "expired" ? "expired" : "session")} <Link className={linkStyle} href="/login">{t("login")}</Link></p>}<Contact/></>}
    </StudentWorkspaceMain></div>;
}

function Owned({
  identity,
  screen,
  denialStore,
  onMarkerRotated,
  revoke,
}: {
  identity: Verified;
  screen: Screen;
  denialStore: DenialStore;
  onMarkerRotated: () => void;
  revoke: () => void;
}) {
  const [client] = useState(() => new QueryClient({
    queryCache: new QueryCache({ onError(error) { if (isSessionDenial(error)) revoke(); } }),
    defaultOptions: { queries: { gcTime: 0, retry: false, networkMode: "always" } },
  }));
  useEffect(() => () => { client.clear(); }, [client]);
  return (
    <QueryClientProvider client={client}>
      <DenialStoreProvider store={denialStore}>
        <Views identity={identity} screen={screen} onMarkerRotated={onMarkerRotated} revoke={revoke}/>
      </DenialStoreProvider>
    </QueryClientProvider>
  );
}
function Views({
  identity: { session, marker },
  screen,
  onMarkerRotated,
  revoke,
}: {
  identity: Verified;
  screen: Screen;
  onMarkerRotated: () => void;
  revoke: () => void;
}) {
  const t = useTranslations("supportFlow"); const router = useRouter(); const params = useSearchParams();
  const owner = session.id;
  const cache = useQueryClient();
  const admissionKey = useMemo(() => ["support", owner, "admission"], [owner]);
  const reader = useMemo(() => supportApi(marker, revoke, undefined, onMarkerRotated), [marker, onMarkerRotated, revoke]);
  const readAdmission = useCallback(async (): Promise<Admission> => {
    try { return (await reader.getMySupportIntakeState()).intakeAllowed ? "allowed" : "closed"; }
    catch (err) {
      if (err instanceof SupportHttpError && err.status === 401) { revoke(); throw err; }
      return "unavailable";
    }
  }, [reader, revoke]);
  const admission = useQuery({ queryKey: admissionKey, enabled: !!marker, queryFn: readAdmission });
  const api = useMemo(() => supportApi(marker, revoke, async () => {
    const decision = await readAdmission();
    if (decision !== "allowed") {
      await cache.cancelQueries({ queryKey: admissionKey, exact: true });
      cache.setQueryData(admissionKey, decision);
      throw new IntakeDenied(decision);
    }
  }, onMarkerRotated), [admissionKey, cache, marker, onMarkerRotated, readAdmission, revoke]);
  // Đọc lại quyền (vd. khi cửa sổ lấy lại focus sau hộp chọn tệp) không gỡ form: ghi vẫn kiểm quyền mới ngay trước khi gửi.
  const open = !!marker && admission.data === "allowed";
  const gateNotice = !marker ? <><p role="status">{t("sessionChanged")}</p><Contact/></> : admission.data === "unavailable" || admission.isError
    ? <><QueryNotice error={null} retry={admission.refetch}/><Contact/></>
    : admission.isPending ? <p role="status">{t("loading")}</p> : <Closed/>;
  const savedSupportReturn = useListReturnHref("/account/support");
  const rawFrom = params.get("from");
  const from = rawFrom ? returnPath(rawFrom) : savedSupportReturn;
  const verify = useCallback(async () => {
    try { await verifyOwner(owner, marker); }
    catch (error) { if (isSessionDenial(error)) revoke(); throw error; }
  }, [owner, marker, revoke]);
  const authorize = async () => {
    await verify();
    const exams = await loadMyExams();
    if (exams.items.some(item => !!item.activeAttemptId)) throw new AttemptActive();
    await verify();
  };
  const kind = params.get("kind");
  const initialKind = ["ORDER", "ATTEMPT", "AI"].includes(kind ?? "") ? kind as Category : undefined;
  if (screen.view === "list") return <><SupportList owner={owner} api={api} intake={open}/>{!open && gateNotice}</>;
  function editor(ticketId?: string, refresh?: () => void) {
    if (!open || !marker) return gateNotice;
    return <Editor owner={owner} marker={marker} api={api} ticketId={ticketId} embedded={Boolean(ticketId)} authorize={authorize} denied={err => {
      if (err instanceof SupportHttpError && err.status === 403) void admission.refetch();
    }} from={from} related={params.get("related") ?? undefined} initialKind={initialKind} initialSource={params.get("source") ?? undefined}
      cancel={() => ticketId ? refresh?.() : router.replace(from)} onSent={id => {
        if (ticketId) refresh?.(); else router.replace("/account/support/" + encodeURIComponent(id) + "?" + new URLSearchParams({ from }));
      }}/>;
  }
  if (screen.view === "new") return <><DetailHeader linkComponent={Link} back={{href:from,label:t("back")}} title={t("newTitle")}/>{editor()}</>;
  return <SupportThread owner={owner} api={api} id={screen.id} from={from} verify={verify} supplement={(resolved, refresh) => resolved && open ?
    <Link className={linkStyle} href={"/account/support/new?" + new URLSearchParams({ related: screen.id, from })}>{t("follow")}</Link> : resolved ? gateNotice : editor(screen.id, refresh)}/>;
}
type EditorProps = Omit<Parameters<typeof SupportForm>[0], "journal"> & { marker: string; api: SupportApi };
function Editor(props: EditorProps) {
  const t = useTranslations("supportFlow");
  const [generation, next] = useState(0);
  const slot = props.ticketId ? "message:" + props.ticketId : "new:" + (props.related ?? "");
  const journal = useQuery({ queryKey: ["support", props.owner, slot, "journal"], queryFn: () => openJournal(props.owner, props.marker, slot) });
  const exams = useQuery({ queryKey: ["support", props.owner, "active-exams"], queryFn: loadMyExams });
  if (journal.isError || exams.isError) return <QueryNotice error={journal.error ?? exams.error} retry={() => { void journal.refetch(); void exams.refetch(); }}/>;
  if (!journal.data || !exams.data) return <p role="status">{t("loading")}</p>;
  if (exams.data.items.some(item => item.activeAttemptId)) return <p role="status">{t("active")}</p>;
  return <SupportForm {...props} key={slot + ":" + generation} journal={journal.data}
    cancel={() => { next(n => n + 1); props.cancel(); }} onSent={id => { next(n => n + 1); props.onSent(id); }}/>;
}
