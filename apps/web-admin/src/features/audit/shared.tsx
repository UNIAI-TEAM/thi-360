"use client";
import { useQuery } from "@tanstack/react-query";
import { Button, Card, StatusPage } from "@thi360/ui";
import { Lock, SearchX } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, type ReactNode } from "react";
import { loadSession, SESSION_QUERY_KEY } from "@/features/session/api";
import { useInsideShellMain } from "@/features/shell/shell-main";
import { getErrorStatus, isAccessDeniedStatus } from "@/lib/api/query-client";

export const AUDIT_SESSION_POLL_MS = 15_000;

export const auditSessionOptions = {
  gcTime: 0,
  retry: false,
  refetchOnMount: "always",
  refetchOnWindowFocus: "always",
  refetchInterval: AUDIT_SESSION_POLL_MS,
} as const;

export const auditFeedOptions = {
  gcTime: 0,
  retry: false,
  refetchOnMount: "always",
  refetchOnWindowFocus: "always",
} as const;

type AuditNavEntry = {
  fromPathname: string;
  fromSearch: string;
  toPathname: string;
};

const auditNavStack: AuditNavEntry[] = [];

export function recordAuditNavigation(toHref: string) {
  if (typeof window === "undefined") return;
  try {
    const dest = new URL(toHref, location.href);
    auditNavStack.push({
      fromPathname: location.pathname,
      fromSearch: location.search,
      toPathname: dest.pathname,
    });
    if (auditNavStack.length > 32) auditNavStack.shift();
  } catch {
    // Ignore malformed relative hrefs.
  }
}

export function clearAuditNavigationHistory() {
  auditNavStack.length = 0;
}

function consumeMatchingOrigin(currentPathname: string): AuditNavEntry | null {
  const top = auditNavStack[auditNavStack.length - 1];
  if (top && top.toPathname === currentPathname) {
    auditNavStack.pop();
    return top;
  }
  return null;
}

export function AuditDetailDeniedView({ status }: { status: number }) {
  const t = useTranslations("journal");
  const tNotFound = useTranslations("notFound");
  const tForbidden = useTranslations("forbidden");
  const insideShell = useInsideShellMain();
  const isNotFound = status === 404;

  return (
    <StatusPage
      embedded={insideShell}
      icon={isNotFound ? SearchX : Lock}
      eyebrow={isNotFound ? tNotFound("eyebrow") : tForbidden("eyebrow")}
      title={t("inlineDeniedTitle")}
      description={t("inlineDeniedDesc")}
      actions={
        <Button asChild size="lg">
          <Link href="/audit">{t("backToList")}</Link>
        </Button>
      }
    />
  );
}

export function Notice({
  error,
  retry,
}: {
  error: unknown;
  retry?: () => void;
}) {
  const t = useTranslations("journal"),
    status = getErrorStatus(error);
  const denied = isAccessDeniedStatus(status);
  useEffect(() => {
    if (denied) history.replaceState(history.state, "", "/audit");
  }, [denied]);
  return (
    <Card padding="md">
      <div role="alert" className="flex flex-wrap items-center justify-between gap-3 text-body text-text">
        <span>{status === 401 ? t("expired") : denied ? t("denied") : t("error")}</span>
        {retry && !denied && (
          <Button type="button" variant="secondary" size="sm" onClick={retry}>
            {t("retry")}
          </Button>
        )}
      </div>
    </Card>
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
    queryFn: () => loadSession(),
    ...auditSessionOptions,
  });
  const t = useTranslations("journal");
  if (session.isError)
    return (
      <Notice error={session.error} retry={() => void session.refetch()} />
    );
  if (!session.data || (!session.isFetchedAfterMount && session.isFetching))
    return <p role="status" className="text-body text-text-muted">{t("loading")}</p>;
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

export function Back({
  href,
  className,
  children,
}: {
  href: string;
  className?: string;
  children?: ReactNode;
}) {
  const t = useTranslations("journal");
  const router = useRouter();

  const go = useCallback(
    (target: string) => {
      const fallback = new URL(target, location.href);
      const spaOrigin = consumeMatchingOrigin(location.pathname);

      if (spaOrigin) {
        const fromTrace = spaOrigin.fromPathname === "/audit/trace";
        const traceRoot = fromTrace
          ? "/audit/events/" + encodeURIComponent(new URLSearchParams(spaOrigin.fromSearch).get("eventId") ?? "")
          : null;
        if (fromTrace && location.pathname !== traceRoot) {
          router.back();
          return;
        }
        if (spaOrigin.fromPathname === fallback.pathname) {
          router.back();
          return;
        }
      }

      const previous = document.referrer ? new URL(document.referrer) : null;
      const fromTrace = previous?.origin === location.origin && previous.pathname === "/audit/trace";
      const traceRoot = fromTrace
        ? "/audit/events/" + encodeURIComponent(previous!.searchParams.get("eventId") ?? "")
        : null;
      if (fromTrace && location.pathname !== traceRoot) {
        router.back();
      } else if (
        previous?.origin === location.origin &&
        previous.pathname === fallback.pathname &&
        fallback.pathname.startsWith("/audit/events/")
      ) {
        router.back();
      } else if (previous?.origin === location.origin && previous.pathname === fallback.pathname) {
        const list = new URL(previous);
        list.hash = fallback.hash;
        router.replace(list.pathname + list.search + list.hash);
      } else {
        router.replace(target);
      }
    },
    [router],
  );

  useEffect(() => {
    const close = (e: KeyboardEvent) => {
      // An open menu, dialog or popover handles Escape itself (Radix marks it handled),
      // and Escape inside a form field belongs to that field.
      const owner =
        e.target instanceof Element &&
        e.target.closest(
          '[role="dialog"],[role="alertdialog"],[role="menu"],[data-radix-popper-content-wrapper],input,textarea,select,[contenteditable]:not([contenteditable="false"])',
        );
      if (e.key === "Escape" && !e.defaultPrevented && !owner) {
        e.preventDefault();
        go(href);
      }
    };
    window.addEventListener("keydown", close);
    return () => window.removeEventListener("keydown", close);
  }, [go, href]);

  return (
    <Link
      className={className}
      href={href}
      onClick={(e) => {
        if (e.button === 0 && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.altKey) {
          e.preventDefault();
          go(href);
        }
      }}
    >
      {children ?? t("back")}
    </Link>
  );
}
