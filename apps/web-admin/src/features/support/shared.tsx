"use client";
import { useTranslations } from "next-intl";
import type { components } from "@thi360/api-client";
import { Button, Card, StatusPage, Tooltip, cn, focusRing, formatDateTime, type StatusTone } from "@thi360/ui";
import { AlertCircle, Check, Copy, Lock, SearchX } from "lucide-react";
import Link from "next/link";
import { useEffect, useRef, useState } from "react";
import { useSession } from "@/features/session/session-provider";
import { useInsideShellMain } from "@/features/shell/shell-main";
import { createBrowserApiClient } from "@/lib/api/client";
import { getErrorStatus, isAccessDeniedStatus } from "@/lib/api/query-client";

export type DeskCategory = components["schemas"]["DeskTicketView"]["category"];
export type DeskChannel = NonNullable<components["schemas"]["DeskTicket"]["channel"]>;
export type DeskSource =
  | { kind: "ORDER"; key: string }
  | { kind: "ATTEMPT"; key: string }
  | { kind: "AI_OUTPUT"; outputId: string };

export function resolveDeskSource(
  destination?: { kind: "ORDER" | "ATTEMPT" | "AI_OUTPUT"; key: string } | null,
): DeskSource | null {
  if (!destination?.key) return null;
  if (destination.kind === "AI_OUTPUT") {
    return { kind: "AI_OUTPUT", outputId: destination.key };
  }
  return { kind: destination.kind, key: destination.key };
}

export function useDesk() {
  const session = useSession();
  const store = useRef<ReturnType<typeof createBrowserApiClient> | null>(null);
  const client = () => (store.current ??= createBrowserApiClient());
  const user =
    session.status === "ready" &&
    (session.session.realm === "MASTER" || session.session.permissions.includes("SUPPORT.VIEW"))
      ? session.session
      : null;
  const t = useTranslations("desk");
  const tQuestion = useTranslations("support.question");
  return { client, user, loading: session.status === "loading", t, tQuestion };
}

export type Desk = ReturnType<typeof useDesk>;

export const scopeOptions = {
  retry: false,
  refetchOnWindowFocus: "always" as const,
  gcTime: 0,
};

export function categoryLabel(category: DeskCategory | undefined, desk: Desk): string {
  if (!category) return desk.t("unknown");
  if (category === "QUESTION") return desk.tQuestion("category");
  return desk.t(category);
}

export function channelLabel(channel: DeskChannel, desk: Desk): string {
  return desk.tQuestion(`channels.${channel}`);
}

/** 4 giờ trước hạn phản hồi thì hiện chip cảnh báo "Sắp đến hạn". */
export const DEADLINE_SOON_MS = 4 * 60 * 60 * 1000;

export type ResponseDeadlineStatus = "overdue" | "soon" | "scheduled";

export function shortTicketCode(ticketId: string): string {
  return ticketId.slice(0, 8);
}

export function formatTicketCode(code: string | undefined | null, ticketId: string): string {
  const trimmed = code?.trim();
  return trimmed ? trimmed : `#${shortTicketCode(ticketId)}`;
}

export function ticketStateTone(state: string | undefined): StatusTone {
  if (state === "RESOLVED") return "success";
  if (state === "IN_PROGRESS") return "info";
  return "neutral";
}

export function canModifySupport(user: Desk["user"]): boolean {
  if (!user) return false;
  return user.realm === "MASTER" || user.permissions.includes("SUPPORT.MODIFY");
}

export function incidentStatusTone(status: "OPEN" | "CLOSED" | undefined): StatusTone {
  return status === "CLOSED" ? "neutral" : "warning";
}

export const OUTAGE_THRESHOLD_MS = 48 * 60 * 60 * 1000;

export function formatIncidentDuration(
  lostAt: string | undefined | null,
  restoredAt: string | undefined | null,
  t: Desk["t"],
): { text: string; meetsThreshold: boolean } | null {
  if (!lostAt || !restoredAt) return null;
  const lostMs = Date.parse(lostAt);
  const restoredMs = Date.parse(restoredAt);
  if (!Number.isFinite(lostMs) || !Number.isFinite(restoredMs) || restoredMs < lostMs) return null;
  const diffMs = restoredMs - lostMs;
  const totalMinutes = Math.round(diffMs / 60_000);
  const hours = Math.floor(totalMinutes / 60);
  const minutes = totalMinutes % 60;
  let text: string;
  if (hours > 0 && minutes > 0) {
    text = t("incidentDurationHoursMinutes", { hours, minutes });
  } else if (hours > 0) {
    text = t("incidentDurationHoursOnly", { hours });
  } else {
    text = t("incidentDurationMinutesOnly", { minutes });
  }
  return { text, meetsThreshold: diffMs >= OUTAGE_THRESHOLD_MS };
}

export function formatIncidentWindowText(
  lostAt: string | undefined | null,
  restoredAt: string | undefined | null,
  t: Desk["t"],
): string | null {
  const from = lostAt ? formatShortVietnamDateTime(lostAt) : null;
  const to = restoredAt ? formatShortVietnamDateTime(restoredAt) : null;
  if (from && to) return `${from} – ${to}`;
  if (from) return t("incidentWindowStartOnly", { from });
  if (to) return t("incidentWindowEndOnly", { to });
  return null;
}

export function formatQueueLabel(
  queueCode: string | undefined | null,
  defaultIntake: boolean | undefined,
  t: Desk["t"],
): string {
  if (defaultIntake) return t("defaultIntakeQueue");
  const trimmed = queueCode?.trim();
  if (trimmed) return t("queueCodeLabel", { code: trimmed });
  return t("unknown");
}

export function initialsFromName(name: string): string {
  const words = name.trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return "?";
  if (words.length === 1) return words[0]!.slice(0, 2).toUpperCase();
  return (words[0]![0]! + words[words.length - 1]![0]!).toUpperCase();
}

export function formatShortVietnamDateTime(value: string): string | null {
  return formatDateTime(value) || null;
}

export function formatRelativeTime(
  value: string,
  nowMs: number,
  locale: string,
  justNowLabel: string,
): string | null {
  const targetMs = Date.parse(value);
  if (!Number.isFinite(targetMs)) return null;
  const diffSec = Math.round((targetMs - nowMs) / 1000);
  const absSec = Math.abs(diffSec);
  if (absSec < 45) return justNowLabel;
  const rtf = new Intl.RelativeTimeFormat(locale, { numeric: "auto" });
  if (absSec < 3600) {
    return rtf.format(Math.round(diffSec / 60), "minute");
  }
  if (absSec < 86400) {
    return rtf.format(Math.round(diffSec / 3600), "hour");
  }
  if (absSec < 30 * 86400) {
    return rtf.format(Math.round(diffSec / 86400), "day");
  }
  return formatShortVietnamDateTime(value);
}

export function classifyResponseDeadline(
  dueAt: string | undefined,
  state: string | undefined,
  nowMs: number,
): ResponseDeadlineStatus | null {
  if (!dueAt || state === "RESOLVED") return null;
  const dueMs = Date.parse(dueAt);
  if (!Number.isFinite(dueMs)) return null;
  const remaining = dueMs - nowMs;
  if (remaining <= 0) return "overdue";
  if (remaining <= DEADLINE_SOON_MS) return "soon";
  return "scheduled";
}

export function formatSenderSummary(sender: {
  ownerName?: string | null;
  ownerUsername?: string | null;
  ownerEmailMasked?: string | null;
}): { primary: string | null; secondary: string | null } {
  const name = sender.ownerName?.trim() || null;
  const username = sender.ownerUsername?.trim() || null;
  const email = sender.ownerEmailMasked?.trim() || null;
  const primary = name ?? username ?? email;
  if (!primary) return { primary: null, secondary: null };
  const primaryLower = primary.toLowerCase();
  const secondaryParts: string[] = [];
  if (username && username.toLowerCase() !== primaryLower) {
    secondaryParts.push(username);
  }
  if (
    email &&
    email.toLowerCase() !== primaryLower &&
    email.toLowerCase() !== username?.toLowerCase()
  ) {
    secondaryParts.push(email);
  }
  return {
    primary,
    secondary: secondaryParts.length > 0 ? secondaryParts.join(" · ") : null,
  };
}

export function CopyIdButton({
  value,
  label,
  copiedLabel,
}: {
  value: string;
  label: string;
  copiedLabel: string;
}) {
  const [copied, setCopied] = useState(false);
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (timerRef.current !== null) {
        window.clearTimeout(timerRef.current);
      }
    };
  }, []);

  async function handleCopy() {
    try {
      await navigator.clipboard?.writeText(value);
      setCopied(true);
      if (timerRef.current !== null) window.clearTimeout(timerRef.current);
      timerRef.current = window.setTimeout(() => {
        setCopied(false);
        timerRef.current = null;
      }, 1800);
    } catch {
      // Clipboard API unavailable in restricted contexts.
    }
  }

  return (
    <Tooltip content={copied ? copiedLabel : label}>
      <button
        type="button"
        onClick={() => void handleCopy()}
        aria-label={copied ? copiedLabel : label}
        className={cn(
          "relative inline-flex size-7 items-center justify-center rounded-sm text-text-muted transition-colors hover:bg-subtle hover:text-text pointer-coarse:after:absolute pointer-coarse:after:-inset-2",
          focusRing,
        )}
      >
        {copied ? (
          <Check aria-hidden className="size-3.5 text-success" />
        ) : (
          <Copy aria-hidden className="size-3.5" />
        )}
      </button>
    </Tooltip>
  );
}

export function DeskNotFoundView({
  backHref,
  backLabel,
  reload,
}: {
  backHref: string;
  backLabel: string;
  reload?: () => void;
}) {
  const tNotFound = useTranslations("notFound");
  const tDesk = useTranslations("desk");
  const insideShell = useInsideShellMain();
  return (
    <StatusPage
      embedded={insideShell}
      icon={SearchX}
      eyebrow={tNotFound("eyebrow")}
      title={tNotFound("title")}
      description={tNotFound("description")}
      actions={
        <>
          <Button asChild size="lg">
            <Link href={backHref}>{backLabel}</Link>
          </Button>
          {reload && (
            <Button type="button" variant="secondary" size="lg" onClick={reload}>
              {tDesk("inlineDeniedReload")}
            </Button>
          )}
        </>
      }
    />
  );
}

export function DeskInlineDeniedView({
  backHref,
  backLabel,
  reload,
}: {
  backHref: string;
  backLabel: string;
  reload?: () => void;
}) {
  const tForbidden = useTranslations("forbidden");
  const tDesk = useTranslations("desk");
  const insideShell = useInsideShellMain();
  return (
    <StatusPage
      embedded={insideShell}
      icon={Lock}
      eyebrow={tForbidden("eyebrow")}
      title={tForbidden("title")}
      description={tDesk("inlineDeniedTicketDesc")}
      actions={
        <>
          <Button asChild size="lg">
            <Link href={backHref}>{backLabel}</Link>
          </Button>
          {reload && (
            <Button type="button" variant="secondary" size="lg" onClick={reload}>
              {tDesk("inlineDeniedReload")}
            </Button>
          )}
        </>
      }
    />
  );
}

export function DeskListDeniedCard({
  title,
  description,
  reload,
}: {
  title: string;
  description: string;
  reload?: () => void;
}) {
  const tForbidden = useTranslations("forbidden");
  const tDesk = useTranslations("desk");
  return (
    <Card padding="lg" role="alert" className="flex flex-col items-center gap-3 text-center">
      <span
        aria-hidden
        className="inline-flex size-12 items-center justify-center rounded-xl bg-danger-bg text-danger"
      >
        <Lock className="size-6" />
      </span>
      <p className="text-caption font-semibold tracking-wider text-danger uppercase">
        {tForbidden("eyebrow")}
      </p>
      <h2 className="text-title font-bold text-text">{title}</h2>
      <p className="max-w-prose text-body text-text-muted">{description}</p>
      <div className="mt-1 flex flex-wrap justify-center gap-2.5">
        {reload && (
          <Button type="button" size="sm" onClick={reload}>
            {tDesk("inlineDeniedReload")}
          </Button>
        )}
        <Button asChild variant="secondary" size="sm">
          <Link href="/">{tDesk("inlineDeniedBackDashboard")}</Link>
        </Button>
      </div>
    </Card>
  );
}

export function DeskCursorErrorCard({
  onReloadFirst,
  onClearFilters,
}: {
  onReloadFirst: () => void;
  onClearFilters: () => void;
}) {
  const tDesk = useTranslations("desk");
  return (
    <Card padding="lg" role="alert" className="flex flex-col items-center gap-3 text-center">
      <span
        aria-hidden
        className="inline-flex size-12 items-center justify-center rounded-xl bg-warning-bg text-warning"
      >
        <AlertCircle className="size-6" />
      </span>
      <p className="text-caption font-semibold tracking-wider text-warning uppercase">
        {tDesk("cursorErrorEyebrow")}
      </p>
      <h2 className="text-title font-bold text-text">{tDesk("cursorErrorTitle")}</h2>
      <p className="max-w-prose text-body text-text-muted">{tDesk("cursorErrorDesc")}</p>
      <div className="mt-1 flex flex-wrap justify-center gap-2.5">
        <Button type="button" size="sm" onClick={onReloadFirst}>
          {tDesk("cursorErrorReloadFirst")}
        </Button>
        <Button type="button" variant="secondary" size="sm" onClick={onClearFilters}>
          {tDesk("cursorErrorClearFilters")}
        </Button>
      </div>
    </Card>
  );
}

export function DeskDetailError({
  desk,
  error,
  backHref,
  backLabel,
  reload,
}: {
  desk: Desk;
  error?: unknown;
  backHref: string;
  backLabel?: string;
  reload?: () => void;
}) {
  if (desk.loading) {
    return <Notice desk={desk} />;
  }
  const status = getErrorStatus(error);
  const resolvedBackLabel = backLabel ?? desk.t("back");
  if (status === 404) {
    return <DeskNotFoundView backHref={backHref} backLabel={resolvedBackLabel} reload={reload} />;
  }
  if (!desk.user || status === 403) {
    return <DeskInlineDeniedView backHref={backHref} backLabel={resolvedBackLabel} reload={reload} />;
  }
  return <Notice desk={desk} error={error} reload={reload} />;
}

export function Notice({
  desk,
  error,
  reload,
}: {
  desk: Desk;
  error?: unknown;
  reload?: () => void;
}) {
  const { t, user, loading } = desk;
  const isDenied = isAccessDeniedStatus(getErrorStatus(error));
  return (
    <div role={error ? "alert" : "status"}>
      {loading
        ? t("loading")
        : !user || isDenied
          ? t("denied")
          : error
            ? t("error")
            : t("loading")}{" "}
      {error && reload ? <Button onClick={reload}>{t("retry")}</Button> : null}
    </div>
  );
}
