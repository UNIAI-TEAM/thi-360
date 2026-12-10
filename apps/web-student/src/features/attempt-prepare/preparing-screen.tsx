"use client";

import { BrandLogo, Button, cn, focusRing } from "@thi360/ui";
import { Clock, LoaderCircle, RotateCw, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { Fragment, type ReactNode, useEffect, useRef, useState } from "react";
import { ListReturnLink } from "@/components/list-return-link";
import { studentContainer } from "@/lib/styles";
import { type AttemptShortage, type AttemptStateLoader, type AttemptStateResponse, loadAttemptState } from "./api";
import { type AbortReason, type AutoRetry, type AutoRetryDecision, nextAutoRetry } from "./auto-retry";

export const PREPARING_FAST_POLL_MS = 1000;
export const PREPARING_SLOW_POLL_MS = 5000;
export const PREPARING_BUSY_THRESHOLD_MS = 90_000;

const KNOWN_ABORT_REASONS = new Set<string>([
  "GENERATION_FAILED",
  "GENERATION_TIMEOUT",
  "GENERATION_BUSY",
  "STALE_STARTING",
  "AUDIO_ASSET_MISSING",
  "AUDIO_ASSET_INVALID",
]);

type WaitingStatus = "waiting" | "busy" | "aborted";

export interface PreparingScreenProps {
  attemptId: string;
  examName?: string;
  examKindLabel?: string;
  scopeLabel?: string;
  firstPartName?: string;
  firstPartDurationMinutes?: number | null;
  timing?: "PER_PART" | "SHARED";
  initialState?: "STARTING" | "ABORTED";
  initialAbortReason?: AttemptStateResponse["abortReason"] | null;
  initialShortage?: AttemptShortage | null;
  pollState?: AttemptStateLoader;
  onReady: (attemptId: string) => void;
  onRetry?: () => Promise<void> | void;
  retrying?: boolean;
  retryErrorMessage?: string | null;
  /** Present only while a start chain is active; GENERATION_BUSY then restarts automatically (R-3). */
  autoRetry?: AutoRetry;
}

export function PreparingScreen({
  attemptId,
  examName,
  examKindLabel,
  scopeLabel,
  firstPartName,
  firstPartDurationMinutes,
  timing,
  initialState = "STARTING",
  initialAbortReason = null,
  initialShortage = null,
  pollState = loadAttemptState,
  onReady,
  onRetry,
  retrying = false,
  retryErrorMessage = null,
  autoRetry,
}: PreparingScreenProps) {
  const t = useTranslations("attempt.waiting");
  const abortT = useTranslations("attempt.abortReasons");
  const shortageT = useTranslations("attempt.shortage");

  const pollKey = `${attemptId}:${initialState}`;
  const [pollOutcome, setPollOutcome] = useState<{
    key: string;
    status: WaitingStatus;
    abortReason: AbortReason;
    shortage: AttemptShortage | null;
  } | null>(null);
  const [initialAbortRetry] = useState<AutoRetryDecision | null>(() =>
    initialState === "ABORTED" && autoRetry
      ? nextAutoRetry(autoRetry.chain, initialAbortReason, Math.random)
      : null,
  );

  const status: WaitingStatus =
    pollOutcome?.key === pollKey
      ? pollOutcome.status
      : initialState === "ABORTED" && initialAbortRetry?.kind !== "retry"
        ? "aborted"
        : "waiting";
  const abortReason: AbortReason =
    initialState === "ABORTED"
      ? (initialAbortReason ?? null)
      : pollOutcome?.key === pollKey
        ? pollOutcome.abortReason
        : null;
  const shortage: AttemptShortage | null =
    initialState === "ABORTED"
      ? (initialShortage ?? null)
      : pollOutcome?.key === pollKey
        ? pollOutcome.shortage
        : null;

  const pollStateRef = useRef(pollState);
  const onReadyRef = useRef(onReady);
  const autoRetryRef = useRef(autoRetry);

  useEffect(() => {
    pollStateRef.current = pollState;
    onReadyRef.current = onReady;
    autoRetryRef.current = autoRetry;
  }, [pollState, onReady, autoRetry]);

  useEffect(() => {
    let cancelled = false;
    const restartAbort = new AbortController();
    let restartTimer: ReturnType<typeof setTimeout> | undefined;

    const showAborted = (reason: AbortReason, shortage: AttemptShortage | null = null) => {
      setPollOutcome({ key: pollKey, status: "aborted", abortReason: reason, shortage });
    };

    const scheduleRestart = (decision: Extract<AutoRetryDecision, { kind: "retry" }>, reason: AbortReason) => {
      restartTimer = setTimeout(() => {
        const current = autoRetryRef.current;
        if (cancelled || !current) return;
        void current.restart(decision.chain, restartAbort.signal).then((outcome) => {
          if (!cancelled && outcome === "failed") showAborted(reason);
        });
      }, decision.delayMs);
    };

    const stop = () => {
      cancelled = true;
      restartAbort.abort();
      clearTimeout(restartTimer);
    };

    if (initialState === "ABORTED") {
      if (initialAbortRetry?.kind === "retry") {
        scheduleRestart(initialAbortRetry, initialAbortReason);
      }
      return stop;
    }

    let pollTimer: ReturnType<typeof setTimeout> | undefined;
    let inFlight = false;
    const startedAt = Date.now();

    const busyTimer = setTimeout(() => {
      if (!cancelled) {
        setPollOutcome((prev) =>
          prev?.key === pollKey && prev.status === "aborted"
            ? prev
            : { key: pollKey, status: "busy", abortReason: null, shortage: null },
        );
      }
    }, PREPARING_BUSY_THRESHOLD_MS);

    const scheduleNext = (delayMs: number) => {
      if (cancelled) return;
      pollTimer = setTimeout(() => {
        void runPoll();
      }, delayMs);
    };

    const runPoll = async () => {
      if (cancelled || inFlight) return;
      inFlight = true;
      try {
        const res = await pollStateRef.current(attemptId);
        if (cancelled) return;

        if (res.state === "ABORTED") {
          clearTimeout(busyTimer);
          const reason = res.abortReason ?? null;
          const current = autoRetryRef.current;
          const decision = current ? nextAutoRetry(current.chain, reason, Math.random) : null;
          if (decision?.kind === "retry") {
            scheduleRestart(decision, reason);
          } else {
            showAborted(reason, res.shortage ?? null);
          }
          return;
        }

        if (res.state !== "STARTING") {
          clearTimeout(busyTimer);
          onReadyRef.current(attemptId);
          return;
        }
      } catch {
        if (cancelled) return;
      } finally {
        inFlight = false;
      }

      const elapsed = Date.now() - startedAt;
      if (elapsed >= PREPARING_BUSY_THRESHOLD_MS) {
        setPollOutcome((prev) =>
          prev?.key === pollKey && prev.status === "aborted"
            ? prev
            : { key: pollKey, status: "busy", abortReason: null, shortage: null },
        );
        scheduleNext(PREPARING_SLOW_POLL_MS);
      } else {
        scheduleNext(PREPARING_FAST_POLL_MS);
      }
    };

    scheduleNext(PREPARING_FAST_POLL_MS);

    return () => {
      stop();
      if (pollTimer) clearTimeout(pollTimer);
      clearTimeout(busyTimer);
    };
  }, [attemptId, initialState, initialAbortReason, initialAbortRetry, pollKey]);

  const subtitle = [examKindLabel, scopeLabel].filter(Boolean).join(" · ");
  const hasMetadata = Boolean(firstPartName) || typeof firstPartDurationMinutes === "number";
  const reasonKey = abortReason && KNOWN_ABORT_REASONS.has(abortReason) ? abortReason : "generic";
  const activeShortage =
    abortReason === "GENERATION_FAILED" && shortage?.partName?.trim()
      ? shortage
      : null;

  const renderShortageLocation = (item: AttemptShortage) => {
    const segments: Array<{ key: string; node: ReactNode }> = [
      {
        key: "part",
        node: <span data-exam-content>{item.partName.trim()}</span>,
      },
    ];
    if (item.subjectName?.trim()) {
      segments.push({
        key: "subject",
        node: <span data-exam-content>{item.subjectName.trim()}</span>,
      });
    }
    if (typeof item.position === "number") {
      segments.push({
        key: "position",
        node: <span>{shortageT("position", { position: item.position })}</span>,
      });
    } else if (typeof item.rowNo === "number") {
      segments.push({
        key: "row",
        node: <span>{shortageT("row", { rowNo: item.rowNo })}</span>,
      });
    }
    return (
      <span>
        {segments.map((segment, index) => (
          <Fragment key={segment.key}>
            {index > 0 ? " · " : null}
            {segment.node}
          </Fragment>
        ))}
      </span>
    );
  };

  return (
    <div className="min-h-screen bg-page text-text">
      <header className="border-b border-border bg-surface">
        <div className={cn(studentContainer, "flex flex-wrap items-center justify-between gap-3 py-2.5")}>
          <div className="flex min-w-0 items-center gap-3">
            <BrandLogo className="size-10 shrink-0" />
            <div className="min-w-0">
              {examName ? (
                <div data-exam-content className="line-clamp-2 break-words text-title font-semibold text-text">
                  {examName}
                </div>
              ) : (
                <div className="line-clamp-2 break-words text-title font-semibold text-text">{t("title")}</div>
              )}
              {subtitle && <div className="line-clamp-2 break-words text-caption text-text-muted">{subtitle}</div>}
            </div>
          </div>

          <div className="inline-flex min-h-11 items-center gap-2 rounded-xl border border-dashed border-border-strong px-3.5 text-label font-medium text-text-muted">
            <Clock aria-hidden className="size-4.5 shrink-0" />
            <span>{t("clockPaused")}</span>
          </div>
        </div>
      </header>

      <main className={cn(studentContainer, "flex flex-col items-center py-12")}>
        {status === "waiting" && (
          <section
            role="status"
            aria-labelledby="wait-title"
            className="motion-safe:animate-content-in flex w-full max-w-[560px] flex-col items-center gap-4 rounded-2xl border border-border bg-surface px-6 py-10 text-center sm:px-8"
          >
            <span
              aria-hidden
              className="flex size-16 items-center justify-center rounded-full bg-primary-50 text-primary-text"
            >
              <LoaderCircle className="size-8 animate-spin motion-reduce:animate-[spin_6s_linear_infinite]" />
            </span>
            <h1 id="wait-title" className="text-h2 font-bold text-text">
              {t("title")}
            </h1>
            <p className="max-w-[440px] text-body text-text-secondary">{t("description")}</p>
            <div
              aria-hidden
              className="h-1.5 w-full max-w-[360px] overflow-hidden rounded-full bg-subtle"
            >
              <div className="h-full w-2/5 animate-pulse rounded-full bg-primary-fill motion-reduce:animate-none" />
            </div>

            {hasMetadata && (
              <dl className="mt-2 flex w-full flex-col gap-2 rounded-xl bg-page px-4 py-3.5 text-left">
                {firstPartName && (
                  <div className="flex flex-wrap justify-between gap-x-3 gap-y-1">
                    <dt className="text-text-muted">{t("firstPartLabel")}</dt>
                    <dd data-exam-content className="font-semibold text-text">
                      {firstPartName}
                    </dd>
                  </div>
                )}
                {typeof firstPartDurationMinutes === "number" && (
                  <div className="flex flex-wrap justify-between gap-x-3 gap-y-1">
                    <dt className="text-text-muted">
                      {timing === "SHARED" ? t("durationSharedLabel") : t("durationLabel")}
                    </dt>
                    <dd className="font-semibold text-text tabular-nums">
                      {t("minutesValue", { minutes: firstPartDurationMinutes })}
                    </dd>
                  </div>
                )}
              </dl>
            )}

            <p className="text-caption text-text-muted">
              {t.rich("reassureNote", {
                myExams: (chunks) => (
                  <ListReturnLink
                    listPath="/home"
                    className={cn("font-semibold text-primary-text hover:underline", focusRing)}
                  >
                    {chunks}
                  </ListReturnLink>
                ),
              })}
            </p>
          </section>
        )}

        {status === "busy" && (
          <section
            role="status"
            aria-labelledby="busy-title"
            className="motion-safe:animate-content-in flex w-full max-w-[560px] flex-col items-center gap-4 rounded-2xl border border-border bg-surface px-6 py-10 text-center sm:px-8"
          >
            <p className="text-caption font-semibold text-text-muted">{t("busyNoticeLabel")}</p>
            <span
              aria-hidden
              className="flex size-14 items-center justify-center rounded-full bg-warning-bg text-warning"
            >
              <Clock className="size-7" />
            </span>
            <h1 id="busy-title" className="text-h2 font-bold text-text">
              {t("busyTitle")}
            </h1>
            <p className="max-w-[420px] text-body text-text-secondary">{t("busyDescription")}</p>

            {hasMetadata && (
              <dl className="mt-1 flex w-full flex-col gap-2 rounded-xl bg-page px-4 py-3.5 text-left">
                {firstPartName && (
                  <div className="flex flex-wrap justify-between gap-x-3 gap-y-1">
                    <dt className="text-text-muted">{t("firstPartLabel")}</dt>
                    <dd data-exam-content className="font-semibold text-text">
                      {firstPartName}
                    </dd>
                  </div>
                )}
                {typeof firstPartDurationMinutes === "number" && (
                  <div className="flex flex-wrap justify-between gap-x-3 gap-y-1">
                    <dt className="text-text-muted">
                      {timing === "SHARED" ? t("durationSharedLabel") : t("durationLabel")}
                    </dt>
                    <dd className="font-semibold text-text tabular-nums">
                      {t("minutesValue", { minutes: firstPartDurationMinutes })}
                    </dd>
                  </div>
                )}
              </dl>
            )}

            <Button asChild variant="secondary" className="mt-2 h-11">
              <ListReturnLink listPath="/home">{t("backToMyExams")}</ListReturnLink>
            </Button>
          </section>
        )}

        {status === "aborted" && (
          <section
            aria-labelledby="aborted-title"
            className="motion-safe:animate-content-in flex w-full max-w-[560px] flex-col items-center gap-4 rounded-2xl border border-border bg-surface px-6 py-10 text-center sm:px-8"
          >
            <p className="text-caption font-semibold text-text-muted">{t("failedNoticeLabel")}</p>
            <span
              aria-hidden
              className="flex size-14 items-center justify-center rounded-full bg-danger-bg text-danger"
            >
              <TriangleAlert className="size-7" />
            </span>
            <h1 id="aborted-title" className="text-h2 font-bold text-text">
              {t("failedHeading")}
            </h1>

            <div
              role="alert"
              aria-label={shortageT("reasonLabel")}
              className="flex w-full max-w-[440px] flex-col gap-1.5 rounded-xl border border-danger bg-danger-bg px-4 py-3 text-body text-text break-words"
            >
              {activeShortage ? (
                <p>
                  <span className="font-semibold text-danger">
                    {shortageT.rich("headline", {
                      location: () => renderShortageLocation(activeShortage),
                    })}
                  </span>{" "}
                  <span>{shortageT("noDeduction")}</span>
                </p>
              ) : (
                <>
                  <span className="font-semibold text-danger">{abortT(reasonKey)}</span>
                  <span>{t("failedRefundNote")}</span>
                </>
              )}
            </div>

            <div className="mt-1 flex flex-wrap justify-center gap-3">
              <Button asChild variant="secondary" className="h-11">
                <ListReturnLink listPath="/home">{t("backToMyExams")}</ListReturnLink>
              </Button>
              {onRetry && (
                <Button
                  type="button"
                  variant="primary"
                  className="h-11"
                  loading={retrying}
                  onClick={() => void onRetry()}
                >
                  <RotateCw aria-hidden />
                  {t("retry")}
                </Button>
              )}
            </div>

            {retryErrorMessage && (
              <div
                role="alert"
                className="w-full rounded-xl border border-danger bg-danger-bg px-4 py-3 text-left text-body text-danger"
              >
                {retryErrorMessage}
              </div>
            )}
          </section>
        )}
      </main>
    </div>
  );
}
