"use client";

import { Button, Card, cn, LiveStatus, Skeleton } from "@thi360/ui";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import { AlertCircle, Info, LoaderCircle, RefreshCw, Sparkles } from "lucide-react";
import { useTranslations } from "next-intl";
import { type ReactNode, useEffect, useRef } from "react";
import { AiFeedbackLink } from "./ai-feedback-link";
import { type AiBlockState, type AiOutput, displayedAiOutput } from "./types";

const AI_TIMESTAMP_FORMAT = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
  timeZone: APP_TIME_ZONE,
});

export function formatAiTimestamp(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const parts = Object.fromEntries(
    AI_TIMESTAMP_FORMAT.formatToParts(date).map((part) => [part.type, part.value]),
  );
  return `${parts.day}/${parts.month}/${parts.year} · ${parts.hour}:${parts.minute}`;
}

export interface AiBlockProps<TContent = unknown> {
  state: AiBlockState<TContent>;
  title: string;
  onCreate?: () => void;
  onRetry?: () => void;
  onOpen?: (outputId: string) => void;
  renderContent: (output: AiOutput<TContent>) => ReactNode;
  reportHref?: string | ((outputId: string) => string);
  open?: boolean;
  titleBadge?: ReactNode;
  headerAction?: ReactNode;
  className?: string;
}

function assertNever(value: never): never {
  throw new Error(`Unhandled AiBlockState: ${JSON.stringify(value)}`);
}

function resolveLiveMessage<TContent>(
  state: AiBlockState<TContent>,
  t: ReturnType<typeof useTranslations<"ai">>,
): string {
  switch (state.kind) {
    case "Hidden":
    case "NoBenefit":
    case "MediaUnsupported":
    case "Creatable":
      return "";
    case "Generating":
      return state.previous ? t("status.updating") : t("status.generating");
    case "Failed":
      return state.previous ? t("status.updateFailed") : t("status.serviceError");
    case "Ready":
      return t("status.ready");
    case "Outdated":
      return state.refresh === "CREATE" ? t("status.updating") : "";
    case "Paused":
      return t("status.paused");
    case "NotEnoughData":
      return t("status.notEnoughData");
    default:
      return assertNever(state);
  }
}

export function AiBlock<TContent = unknown>({
  state,
  title,
  onCreate,
  onRetry,
  onOpen,
  renderContent,
  reportHref,
  open = true,
  titleBadge,
  headerAction,
  className,
}: AiBlockProps<TContent>) {
  const t = useTranslations("ai");
  const displayedOutput = displayedAiOutput(state);
  const displayedOutputId = displayedOutput?.id ?? null;
  const openedIdsRef = useRef<Set<string>>(new Set());
  const onOpenRef = useRef(onOpen);
  const hasOnOpen = Boolean(onOpen);

  useEffect(() => {
    onOpenRef.current = onOpen;
  }, [onOpen]);

  useEffect(() => {
    if (!open || !displayedOutputId || !hasOnOpen || !onOpenRef.current) return;
    if (openedIdsRef.current.has(displayedOutputId)) return;
    openedIdsRef.current.add(displayedOutputId);
    onOpenRef.current(displayedOutputId);
  }, [open, displayedOutputId, hasOnOpen]);

  if (
    !open ||
    state.kind === "Hidden" ||
    state.kind === "NoBenefit" ||
    state.kind === "MediaUnsupported"
  ) {
    return null;
  }

  const liveMessage = resolveLiveMessage(state, t);
  const isUpdatingPrevious =
    (state.kind === "Generating" && Boolean(state.previous)) ||
    (state.kind === "Outdated" && state.refresh === "CREATE");
  const isFailedWithPrevious = state.kind === "Failed" && Boolean(state.previous);

  const resolvedReportHref =
    displayedOutput && reportHref
      ? typeof reportHref === "function"
        ? reportHref(displayedOutput.id)
        : reportHref
      : undefined;

  return (
    <Card
      padding="md"
      className={cn("flex min-w-0 flex-col gap-3 border-border-strong bg-surface", className)}
    >
      <LiveStatus message={liveMessage} />

      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <h4 className="inline-flex min-w-0 items-center gap-2 text-title font-semibold text-primary-text">
            <Sparkles aria-hidden className="size-4 shrink-0" />
            <span className="min-w-0 wrap-break-word">{title}</span>
          </h4>
          {titleBadge}
          {isUpdatingPrevious && (
            <span className="inline-flex items-center gap-1.5 rounded-full bg-info-bg px-2.5 py-0.5 text-caption font-medium text-info">
              <LoaderCircle
                aria-hidden
                className="size-3.5 shrink-0 animate-spin motion-reduce:animate-[spin_6s_linear_infinite]"
              />
              <span>{t("status.updating")}</span>
            </span>
          )}
          {isFailedWithPrevious && (
            <span className="inline-flex items-center gap-1.5 rounded-full bg-danger-bg px-2.5 py-0.5 text-caption font-medium text-danger">
              <AlertCircle aria-hidden className="size-3.5 shrink-0" />
              <span>{t("status.updateFailed")}</span>
            </span>
          )}
        </div>
        {headerAction}
      </div>

      {state.kind === "Creatable" && (
        <div className="flex flex-col items-start gap-3">
          <p className="text-body text-text-secondary">{t("empty.creatable")}</p>
          {onCreate && (
            <Button type="button" variant="soft" size="sm" onClick={onCreate}>
              <Sparkles aria-hidden />
              {t("actions.create")}
            </Button>
          )}
        </div>
      )}

      {state.kind === "Generating" && !state.previous && (
        <div className="flex flex-col gap-3" aria-busy="true">
          <div className="flex items-center gap-2 text-body font-medium text-text">
            <LoaderCircle
              aria-hidden
              className="size-4 shrink-0 animate-spin text-primary-text motion-reduce:animate-[spin_6s_linear_infinite]"
            />
            <span>{t("status.generating")}</span>
          </div>
          <div className="flex flex-col gap-2">
            <Skeleton className="h-4 w-full" />
            <Skeleton className="h-4 w-5/6" />
            <Skeleton className="h-4 w-2/3" />
          </div>
        </div>
      )}

      {state.kind === "Failed" && !state.previous && (
        <div className="flex flex-col items-start gap-3">
          <div className="flex w-full items-center gap-2 rounded-lg border border-danger/30 bg-danger-bg px-3 py-2.5 text-body font-medium text-danger">
            <AlertCircle aria-hidden className="size-4 shrink-0" />
            <span>{t("status.serviceError")}</span>
          </div>
          {onRetry && (
            <Button type="button" variant="secondary" size="sm" onClick={onRetry}>
              <RefreshCw aria-hidden />
              {t("actions.retry")}
            </Button>
          )}
        </div>
      )}

      {state.kind === "Paused" && (
        <div className="flex flex-col gap-1">
          <p className="text-body font-medium text-text">{t("status.paused")}</p>
          <p className="text-caption text-text-muted">{t("empty.paused")}</p>
        </div>
      )}

      {state.kind === "NotEnoughData" && (
        <div className="flex flex-col gap-2">
          <p className="text-body font-medium text-text">{t("status.notEnoughData")}</p>
          {state.reasons.length > 0 && (
            <ul className="flex list-disc flex-col gap-1 pl-5 text-body text-text-secondary">
              {state.reasons.map((reason, index) => (
                <li key={index}>{reason}</li>
              ))}
            </ul>
          )}
        </div>
      )}

      {displayedOutput && (
        <div className="flex min-w-0 flex-col gap-3">
          <div className="min-w-0 text-body text-text">{renderContent(displayedOutput)}</div>

          {displayedOutput.underReview && (
            <p className="flex items-start gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption font-medium text-warning">
              <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
              <span className="min-w-0 wrap-break-word">{t("underReview")}</span>
            </p>
          )}

          {isFailedWithPrevious && onRetry && (
            <div>
              <Button type="button" variant="secondary" size="sm" onClick={onRetry}>
                <RefreshCw aria-hidden />
                {t("actions.retry")}
              </Button>
            </div>
          )}

          <div className="flex flex-wrap items-center justify-between gap-2 border-t border-border pt-2">
            <time
              dateTime={displayedOutput.createdAt}
              className="text-caption text-text-muted tabular-nums"
            >
              {t("generatedAt", { timestamp: formatAiTimestamp(displayedOutput.createdAt) })}
            </time>
            {resolvedReportHref && <AiFeedbackLink href={resolvedReportHref} />}
          </div>
        </div>
      )}
    </Card>
  );
}
