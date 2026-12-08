"use client";
import { useQuery } from "@tanstack/react-query";
import { Button } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useEffect, type ReactNode } from "react";
import { loadSession, SESSION_QUERY_KEY } from "@/features/session/api";
import { getErrorStatus } from "@/lib/api/query-client";
import { rememberEventReturn } from "./return-link";
export const auditOptions = {
  gcTime: 0,
  retry: false,
  refetchOnMount: "always",
  refetchOnWindowFocus: "always",
  refetchInterval: 15000,
} as const;

export function Notice({
  error,
  retry,
}: {
  error: unknown;
  retry?: () => void;
}) {
  const t = useTranslations("journal"),
    status = getErrorStatus(error);
  const denied = status === 403 || status === 404 || status === 401;
  useEffect(() => {
    if (denied) history.replaceState(history.state, "", "/audit");
  }, [denied]);
  return (
    <div role="alert">
      {status === 401 ? t("expired") : denied ? t("denied") : t("error")}{" "}
      {retry && !denied && <Button onClick={retry}>{t("retry")}</Button>}
    </div>
  );
}
export function Gate({ children }: { children: (scope: string) => ReactNode }) {
  useEffect(() => {
    const handle = (event: PageTransitionEvent) => {
      if (event.persisted) location.reload();
    };
    window.addEventListener("pageshow", handle);
    return () => window.removeEventListener("pageshow", handle);
  }, []);
  const session = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadSession,
    ...auditOptions,
  });
  const t = useTranslations("journal");
  if (session.isError)
    return (
      <Notice error={session.error} retry={() => void session.refetch()} />
    );
  if (!session.data || (!session.isFetchedAfterMount && session.isFetching))
    return <p role="status">{t("loading")}</p>;
  if (!session.data.permissions.includes("AUDIT.VIEW"))
    return <Notice error={{ status: 403 }} />;
  const scope = JSON.stringify([
    session.data.id,
    ...session.data.permissions.slice().sort(),
  ]);
  return (
    <section key={scope} className="min-w-0 space-y-4 break-words">
      {children(scope)}
    </section>
  );
}
export function Back({ href, className="underline", children }: { href: string; className?:string; children?:ReactNode }) {
  const t = useTranslations("journal");
  function go(target: string) {
    const previous = document.referrer ? new URL(document.referrer) : null;
    const fallback = new URL(target, location.href);
    const fromTrace = previous?.origin === location.origin && previous.pathname === "/audit/trace";
    const traceRoot = fromTrace ? "/audit/events/" + encodeURIComponent(previous!.searchParams.get("eventId") ?? "") : null;
    if (fromTrace && location.pathname !== traceRoot) {
      history.back();
    } else if (previous?.origin === location.origin && previous.pathname === fallback.pathname && fallback.pathname.startsWith("/audit/events/")) {
      history.back();
    } else if (previous?.origin === location.origin && previous.pathname === fallback.pathname) {
      // Reload the scoped list with its original filters and the exact row to focus.
      // A restored browser document can otherwise remain frozen in its loading state.
      const list = new URL(previous);
      list.hash = fallback.hash;
      rememberEventReturn(previous, list);
      location.replace(list.href);
    } else location.assign(target);
  }
  useEffect(() => {
    const close = (e: KeyboardEvent) => {
      // An open menu, dialog or popover handles Escape itself (Radix marks it handled),
      // and Escape inside a form field belongs to that field.
      const owner = e.target instanceof Element && e.target.closest('[role="dialog"],[role="alertdialog"],[role="menu"],[data-radix-popper-content-wrapper],input,textarea,select,[contenteditable]:not([contenteditable="false"])');
      if (e.key === "Escape" && !e.defaultPrevented && !owner) {
        e.preventDefault();
        go(href);
      }
    };
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [href]);
  return (
    <a
      className={className}
      href={href}
      onClick={(e) => {
        if (!e.ctrlKey && !e.metaKey && !e.shiftKey) {
          e.preventDefault();
          go(href);
        }
      }}
    >
      {children ?? t("back")}
    </a>
  );
}
