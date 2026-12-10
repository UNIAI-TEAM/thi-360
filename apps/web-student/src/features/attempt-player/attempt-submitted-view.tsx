"use client";

import "@/components/student-workspace.css";
import { ListReturnLink } from "@/components/list-return-link";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { loadAttemptResult, type AttemptResultLoader } from "@/features/attempt-result/api";
import { AnimatedScore } from "@/features/attempt-result/animated-score";
import {
  computeActualDuration,
  formatScoreValue,
  isKnownResultState,
  isKnownScope,
  resolveAttemptDisplayScore,
  resolveResultStatusTone,
} from "@/features/attempt-result/format";
import { useAttemptResultQuery } from "@/features/attempt-result/use-attempt-result-query";
import { Button, StatusChip, cn, focusRing } from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { APP_TIME_ZONE } from "@thi360/web-kit/preferences";
import {
  ArrowLeft,
  ArrowRight,
  Calendar,
  Check,
  ClipboardList,
  Clock,
  SquareCheck,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useState } from "react";
import type { ChoiceSubjectView } from "./api";
import {
  type AttemptPartStateView,
  type AttemptStateResponse,
  classifyItemCompletion,
  getLeafItems,
  isKnownSubjectCode,
} from "./mappers";

export type AttemptClosedReason = "SUBMITTED" | "TIME_UP" | "CHOICE_TIMEOUT" | "FAULT_CLOSED";

export interface AttemptSubmittedViewProps {
  attemptId: string;
  attemptState: AttemptStateResponse;
  endReason: AttemptClosedReason | null;
  finishedAt?: string | null;
  account?: HeaderAccount;
  choiceSubjectsByCode?: ReadonlyMap<string, ChoiceSubjectView>;
  /** Chủ lượt làm bài, để màn tự hỏi lại kết quả khi còn đang chấm (cùng cache với màn kết quả). */
  userId?: string | null;
  loadResult?: AttemptResultLoader;
}

const SUBMITTED_DATE_TIME_PARTS = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "2-digit",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
  timeZone: APP_TIME_ZONE,
});

function formatSubmittedDateTime(iso: string | null | undefined): string | null {
  if (!iso) return null;
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return null;
  const parts = Object.fromEntries(
    SUBMITTED_DATE_TIME_PARTS.formatToParts(date).map((part) => [part.type, part.value]),
  );
  return `${parts.hour}:${parts.minute} · ${parts.day}/${parts.month}/${parts.year}`;
}

function resolveLatestPartClosedAt(parts: readonly AttemptPartStateView[] | undefined): string | null {
  if (!parts || parts.length === 0) return null;
  let latestIso: string | null = null;
  let latestMs = Number.NEGATIVE_INFINITY;
  for (const part of parts) {
    if (!part.closedAt) continue;
    const ms = Date.parse(part.closedAt);
    if (Number.isFinite(ms) && ms > latestMs) {
      latestMs = ms;
      latestIso = part.closedAt;
    }
  }
  return latestIso;
}

function resolveAnsweredCounts(parts: readonly AttemptPartStateView[] | undefined): {
  answered: number;
  total: number;
} | null {
  if (!parts || parts.length === 0) return null;
  let answered = 0;
  let total = 0;
  for (const part of parts) {
    const leaves = getLeafItems(part.items);
    if (leaves.length > 0) {
      total += leaves.length;
      for (const leaf of leaves) {
        if (classifyItemCompletion(leaf, leaf.answer ?? null) !== "blank") {
          answered += 1;
        }
      }
    } else if (typeof part.questionCount === "number" && part.questionCount > 0) {
      total += part.questionCount;
    }
  }
  return total > 0 ? { answered, total } : null;
}

function collectDistinctSubjectCodes(parts: readonly AttemptPartStateView[] | undefined): string[] {
  if (!parts || parts.length === 0) return [];
  const seen = new Set<string>();
  const codes: string[] = [];
  for (const part of parts) {
    for (const item of part.items ?? []) {
      const code = item.componentCode?.trim();
      if (!code || seen.has(code)) continue;
      seen.add(code);
      codes.push(code);
    }
  }
  return codes;
}

function AnswerSheetIllustration({ className }: { className?: string }) {
  const rows = [
    { y: 40, filled: 0 },
    { y: 54, filled: 2 },
    { y: 68, filled: 0 },
    { y: 82, filled: 1 },
    { y: 96, filled: 0 },
    { y: 110, filled: 1 },
    { y: 124, filled: 0 },
  ] as const;

  return (
    <svg
      viewBox="0 0 260 190"
      fill="none"
      aria-hidden="true"
      focusable="false"
      className={className}
    >
      {/* Decorative dashed orbit around the answer sheets */}
      <ellipse
        cx="132"
        cy="96"
        rx="106"
        ry="52"
        transform="rotate(-24 132 96)"
        stroke="var(--color-success)"
        strokeOpacity="0.28"
        strokeWidth="1.5"
        strokeDasharray="4 5"
      />

      {/* Soft ambient shadow under sheets */}
      <ellipse
        cx="128"
        cy="158"
        rx="74"
        ry="14"
        fill="var(--color-success)"
        fillOpacity="0.12"
      />

      {/* Secondary back sheet */}
      <g transform="translate(154 96) rotate(22) translate(-46 -56)">
        <rect
          x="0"
          y="0"
          width="92"
          height="112"
          rx="10"
          fill="var(--color-surface)"
          fillOpacity="0.72"
          stroke="var(--color-border)"
          strokeWidth="1.5"
        />
        <rect x="14" y="14" width="38" height="6" rx="3" fill="var(--color-subtle)" />
        {[34, 48, 62, 76, 90].map((y) => (
          <g key={y}>
            {[16, 30, 44, 58, 72].map((x) => (
              <circle
                key={x}
                cx={x}
                cy={y}
                r="4"
                stroke="var(--color-border-strong)"
                strokeOpacity="0.55"
                strokeWidth="1.2"
              />
            ))}
          </g>
        ))}
      </g>

      {/* Primary front answer sheet */}
      <g transform="translate(114 86) rotate(18) translate(-52 -72)">
        <rect
          x="3"
          y="6"
          width="104"
          height="142"
          rx="12"
          fill="var(--color-success)"
          fillOpacity="0.12"
        />
        <rect
          x="0"
          y="0"
          width="104"
          height="142"
          rx="12"
          fill="var(--color-surface)"
          stroke="var(--color-border-strong)"
          strokeWidth="1.5"
        />
        {/* Header bar */}
        <rect x="26" y="14" width="52" height="7" rx="3.5" fill="var(--color-subtle)" />

        {/* Bubble rows */}
        {rows.map((row) => (
          <g key={row.y}>
            <rect
              x="12"
              y={row.y - 2}
              width="7"
              height="4"
              rx="2"
              fill="var(--color-border-strong)"
            />
            {[29, 43, 57, 71, 85].map((x, cIdx) => {
              const isFilled = cIdx === row.filled;
              return isFilled ? (
                <circle key={x} cx={x} cy={row.y} r="4.5" fill="var(--color-success)" />
              ) : (
                <circle
                  key={x}
                  cx={x}
                  cy={row.y}
                  r="4.2"
                  stroke="var(--color-border-strong)"
                  strokeWidth="1.3"
                />
              );
            })}
          </g>
        ))}
      </g>

      {/* Floating circular success badge */}
      <g transform="translate(174 132)">
        <circle cx="0" cy="0" r="30" fill="var(--color-success)" fillOpacity="0.16" />
        <circle cx="0" cy="0" r="24" fill="var(--color-success)" />
        <path
          d="M-9.5 0.5L-2.5 7.5L10.5 -6.5"
          stroke="var(--color-surface)"
          strokeWidth="4"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </g>
    </svg>
  );
}

export function AttemptSubmittedView({
  attemptId,
  attemptState,
  endReason,
  finishedAt,
  account = { kind: "none" },
  choiceSubjectsByCode,
  userId = null,
  loadResult = loadAttemptResult,
}: AttemptSubmittedViewProps) {
  const t = useTranslations("attempt");
  const tResult = useTranslations("result");
  const locale = useLocale();

  const heading =
    endReason === "TIME_UP"
      ? t("closed.headingTimeUp")
      : endReason === "CHOICE_TIMEOUT"
        ? t("closed.headingChoiceTimeout")
        : t("closed.heading");

  const { resultQuery, gradingTimedOut, reloadGrading } = useAttemptResultQuery({
    attemptId,
    userId,
    enabled: Boolean(attemptId),
    loadResult,
  });
  const result = resultQuery.data;
  const liveState = result?.state ?? attemptState.state;
  // Hiệu ứng chỉ chạy khi chính màn này thấy "đang chấm" chuyển sang trạng thái khác, không chạy khi mở lại màn.
  const [openedWhileGrading] = useState(() => attemptState.state === "GRADING");
  const justGraded = openedWhileGrading && liveState !== "GRADING";
  const isGrading = liveState === "GRADING";
  const resolvedScore = result ? resolveAttemptDisplayScore(result) : null;

  const stateKey = isKnownResultState(liveState) ? liveState : "GRADING";
  const statusTone = resolveResultStatusTone(liveState, false);
  const statusLabel = tResult(`states.${stateKey}`);
  const description = isGrading
    ? gradingTimedOut
      ? tResult("grading.timeoutDescription")
      : tResult("grading.description")
    : liveState === "SCORED"
      ? t("closed.descriptionGraded")
      : t("closed.description");

  const resolvedFinishedAt = finishedAt ?? resolveLatestPartClosedAt(attemptState.parts);
  const submittedAtText = formatSubmittedDateTime(resolvedFinishedAt) ?? "—";

  const durationParts = computeActualDuration(attemptState.startedAt, resolvedFinishedAt);
  const durationText = durationParts
    ? durationParts.kind === "zero"
      ? tResult("info.durationZero")
      : durationParts.kind === "seconds"
        ? tResult("info.durationSeconds", { seconds: durationParts.seconds })
        : durationParts.kind === "minutes"
          ? tResult("info.durationMinutes", { minutes: durationParts.minutes })
          : tResult("info.durationHoursMinutes", {
              hours: durationParts.hours,
              minutes: durationParts.minutes,
            })
    : "—";

  const answeredCounts = resolveAnsweredCounts(attemptState.parts);
  const answeredText = answeredCounts
    ? t("closed.answeredValue", {
        answered: answeredCounts.answered,
        total: answeredCounts.total,
      })
    : "—";

  const metaSegments: Array<{ key: string; label: string; isExamContent?: boolean }> = [];
  if (attemptState.examKindCode?.trim()) {
    metaSegments.push({ key: "kind", label: attemptState.examKindCode.trim() });
  }

  const subjectCodes = collectDistinctSubjectCodes(attemptState.parts);
  let resolvedSubject = false;
  if (subjectCodes.length === 1) {
    const rawCode = subjectCodes[0]!;
    const normalized = rawCode.toUpperCase();
    if (isKnownSubjectCode(normalized)) {
      metaSegments.push({ key: "subject", label: t(`subjects.codes.${normalized}`) });
      resolvedSubject = true;
    } else {
      const meta =
        choiceSubjectsByCode?.get(rawCode) ?? choiceSubjectsByCode?.get(normalized);
      if (meta) {
        const picked = pickName({ nameVi: meta.nameVi, nameEn: meta.nameEn }, locale);
        if (picked) {
          metaSegments.push({
            key: "subject",
            label: picked,
            isExamContent: locale.startsWith("en") && Boolean(meta.nameVi) && !Boolean(meta.nameEn),
          });
          resolvedSubject = true;
        }
      }
    }
  }
  if (!resolvedSubject && isKnownScope(attemptState.scope)) {
    metaSegments.push({ key: "scope", label: tResult(`scopes.${attemptState.scope}`) });
  }

  if (attemptState.attemptNo != null) {
    metaSegments.push({
      key: "attemptNo",
      label: tResult("attemptNo", { count: attemptState.attemptNo }),
    });
  }

  return (
    <div className="student-workspace min-h-dvh bg-page text-text">
      <StudentHeader account={account} skipTo="#student-work" />

      <main
        id="student-work"
        tabIndex={-1}
        className="mx-auto flex w-full max-w-4xl flex-col gap-5 px-4 py-6 outline-hidden sm:px-6 sm:py-8"
      >
        <ListReturnLink
          listPath="/home"
          className={cn(
            "inline-flex min-h-11 items-center gap-2 self-start rounded-sm text-label font-medium text-primary-text hover:underline",
            focusRing,
          )}
        >
          <ArrowLeft className="size-4 shrink-0" aria-hidden="true" />
          <span>{t("closed.backLink")}</span>
        </ListReturnLink>

        <section
          aria-labelledby="attempt-submitted-heading"
          className="motion-safe:animate-content-in overflow-hidden rounded-xl border border-border bg-surface shadow-sm"
        >
          {/* Top hero section */}
          <div className="grid grid-cols-1 items-center gap-6 bg-linear-to-r from-surface via-success-bg/55 to-success-bg px-6 py-7 sm:px-10 sm:py-9 md:grid-cols-[minmax(0,1fr)_auto] md:gap-8">
            <div className="flex min-w-0 flex-col gap-5">
              <div className="flex flex-col gap-2.5">
                <div className="flex items-center gap-3.5">
                  <span
                    aria-hidden="true"
                    className="student-success-pop flex size-10 shrink-0 items-center justify-center rounded-full bg-success/15 text-success sm:size-11"
                  >
                    <Check className="size-5.5 stroke-[2.5] sm:size-6" />
                  </span>
                  <h1
                    id="attempt-submitted-heading"
                    className="min-w-0 text-h2 font-bold tracking-tight wrap-break-word text-text sm:text-h1"
                  >
                    {heading}
                  </h1>
                </div>
                <p aria-live="polite" className="text-title font-normal text-text-secondary">
                  {description}
                </p>
                {resolvedScore ? (
                  <div className="motion-safe:animate-content-in flex flex-wrap items-baseline gap-x-2 gap-y-1 pt-1 tabular-nums">
                    <span className="text-label font-semibold text-text-muted">
                      {result?.examKindCode === "VACT" ? tResult("vact.scoreLabel") : tResult("total.title")}
                    </span>
                    <AnimatedScore
                      score={resolvedScore.score}
                      locale={locale}
                      className="text-h1 font-bold text-primary-900"
                    />
                    {resolvedScore.max != null && (
                      <span className="text-title font-semibold text-text-muted">
                        /{formatScoreValue(resolvedScore.max, locale)}
                      </span>
                    )}
                  </div>
                ) : null}
              </div>

              <div className="flex flex-wrap items-center gap-3 pt-1">
                <Button asChild variant="primary" size="lg" className="w-full sm:w-auto">
                  <Link
                    href={`/attempts/${encodeURIComponent(attemptId)}/result`}
                    prefetch={false}
                  >
                    <span>{t("closed.viewResult")}</span>
                    <ArrowRight className="size-4 shrink-0" aria-hidden="true" />
                  </Link>
                </Button>
                <Button asChild variant="secondary" size="lg" className="w-full sm:w-auto">
                  <ListReturnLink listPath="/home">{t("closed.backToMyExams")}</ListReturnLink>
                </Button>
                {gradingTimedOut ? (
                  <Button
                    type="button"
                    variant="link"
                    loading={resultQuery.isFetching}
                    onClick={reloadGrading}
                    className="min-h-11"
                  >
                    {tResult("grading.reload")}
                  </Button>
                ) : null}
              </div>
            </div>

            <AnswerSheetIllustration className="hidden h-44 w-56 shrink-0 md:block lg:h-48 lg:w-64" />
          </div>

          {/* Bottom exam info & stats */}
          <div className="divide-y divide-border border-t border-border bg-surface px-6 sm:px-10">
            <div className="flex flex-wrap items-center justify-between gap-4 py-6">
              <div className="flex min-w-0 items-center gap-4">
                <span
                  aria-hidden="true"
                  className="flex size-11 shrink-0 items-center justify-center rounded-xl border border-primary-200 bg-primary-50 text-primary-text"
                >
                  <ClipboardList className="size-5.5" />
                </span>
                <div className="flex min-w-0 flex-col gap-0.5">
                  {attemptState.examName ? (
                    <h2
                      data-exam-content=""
                      className="text-h3 font-bold wrap-break-word text-text"
                    >
                      {attemptState.examName}
                    </h2>
                  ) : null}
                  {metaSegments.length > 0 ? (
                    <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-body text-text-muted">
                      {metaSegments.map((seg, idx) => (
                        <span key={seg.key} className="inline-flex items-center gap-2">
                          {idx > 0 ? <span aria-hidden="true">·</span> : null}
                          <span {...(seg.isExamContent ? { "data-exam-content": "" } : {})}>
                            {seg.label}
                          </span>
                        </span>
                      ))}
                    </p>
                  ) : null}
                </div>
              </div>

              <StatusChip
                key={stateKey}
                tone={statusTone}
                className={cn(
                  "h-7 shrink-0 px-3 text-caption font-semibold",
                  justGraded && liveState !== "GRADING_ERROR" && "student-success-pop",
                )}
              >
                {statusLabel}
              </StatusChip>
            </div>

            <dl className="grid grid-cols-1 gap-5 py-6 sm:grid-cols-3 sm:gap-6">
              <div className="flex items-center gap-3.5">
                <Calendar className="size-5 shrink-0 text-text-muted" aria-hidden="true" />
                <div className="flex min-w-0 flex-col gap-0.5">
                  <dt className="text-caption font-medium text-text-muted">
                    {t("closed.submittedAtLabel")}
                  </dt>
                  <dd className="text-title font-bold text-text tabular-nums">{submittedAtText}</dd>
                </div>
              </div>

              <div className="flex items-center gap-3.5">
                <Clock className="size-5 shrink-0 text-text-muted" aria-hidden="true" />
                <div className="flex min-w-0 flex-col gap-0.5">
                  <dt className="text-caption font-medium text-text-muted">
                    {t("closed.durationLabel")}
                  </dt>
                  <dd className="text-title font-bold text-text tabular-nums">{durationText}</dd>
                </div>
              </div>

              <div className="flex items-center gap-3.5">
                <SquareCheck className="size-5 shrink-0 text-text-muted" aria-hidden="true" />
                <div className="flex min-w-0 flex-col gap-0.5">
                  <dt className="text-caption font-medium text-text-muted">
                    {t("closed.answeredLabel")}
                  </dt>
                  <dd className="text-title font-bold text-text tabular-nums">{answeredText}</dd>
                </div>
              </div>
            </dl>
          </div>
        </section>
      </main>
    </div>
  );
}
