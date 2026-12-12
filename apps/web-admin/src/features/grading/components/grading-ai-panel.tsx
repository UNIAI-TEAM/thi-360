"use client";

import { Button, Card, formatDateTime, StatusChip } from "@thi360/ui";
import { AlertTriangle, LoaderCircle, Sparkles, Wand2 } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useId } from "react";
import { formatDisplayScore } from "@/features/exams/display-number";
import { criterionMaxOf } from "../scoring";
import type { GradingAiDraftView, GradingItemDetailResponse } from "../types";

export type AiDraftPanelKind =
  | "NONE"
  | "SKIPPED_EXAM_OFF"
  | "SKIPPED_AI_PAUSED"
  | "SKIPPED_MEDIA"
  | "GENERATING"
  | "FAILED"
  | "READY";

const KNOWN_FAILURES = new Set([
  "TIMEOUT",
  "PROVIDER_ERROR",
  "INVALID_RESULT",
  "SOURCE_UNAVAILABLE",
]);

const KNOWN_CONFIDENCES = new Set(["HIGH", "MEDIUM", "LOW"]);

export function resolveAiDraftPanelKind(aiDraft: GradingAiDraftView | undefined): AiDraftPanelKind {
  if (!aiDraft || !aiDraft.state || aiDraft.state === "NONE") {
    if (aiDraft?.decision === "SKIPPED_EXAM_OFF") return "SKIPPED_EXAM_OFF";
    if (aiDraft?.decision === "SKIPPED_AI_PAUSED") return "SKIPPED_AI_PAUSED";
    if (aiDraft?.decision === "SKIPPED_MEDIA") return "SKIPPED_MEDIA";
    return "NONE";
  }
  if (aiDraft.state === "GENERATING") return "GENERATING";
  if (aiDraft.state === "FAILED") return "FAILED";
  if (aiDraft.state === "READY") return "READY";
  return "NONE";
}

export function canShowRunAiButton(
  kind: AiDraftPanelKind,
  canRunAi: boolean | undefined,
  canModify: boolean,
  finalized: boolean,
): boolean {
  if (finalized || !canModify || !canRunAi) return false;
  return kind === "SKIPPED_EXAM_OFF" || kind === "SKIPPED_AI_PAUSED" || kind === "FAILED";
}

export interface GradingAiDraftPanelProps {
  detail: GradingItemDetailResponse;
  canModify: boolean;
  ownedDraft: boolean;
  finalized: boolean;
  runningAi: boolean;
  runError: string | null;
  onRunAi: () => void;
  onUseAiDraft: () => void;
}

export function GradingAiDraftPanel({
  detail,
  canModify,
  ownedDraft,
  finalized,
  runningAi,
  runError,
  onRunAi,
  onUseAiDraft,
}: GradingAiDraftPanelProps) {
  const t = useTranslations("grading.detail.aiDraft");
  const format = useFormatter();
  const headingId = useId();

  const aiDraft = detail.aiDraft;
  const kind = resolveAiDraftPanelKind(aiDraft);
  const showRunButton = canShowRunAiButton(kind, detail.canRunAi, canModify, finalized);
  const pointsMax = detail.pointsMax ?? 0;
  const rubric = detail.rubric ?? [];

  const failureKey =
    aiDraft?.failure && KNOWN_FAILURES.has(aiDraft.failure) ? aiDraft.failure : "UNKNOWN";
  const confidenceKey =
    aiDraft?.confidence && KNOWN_CONFIDENCES.has(aiDraft.confidence) ? aiDraft.confidence : null;

  return (
    <section aria-labelledby={headingId} className="min-w-0" data-testid="grading-ai-panel">
      <Card padding="none" className="flex flex-col gap-3 p-4 sm:p-5">
        <header className="flex flex-wrap items-center justify-between gap-2">
          <h2 id={headingId} className="flex items-center gap-2 text-title font-semibold text-text">
            <Sparkles aria-hidden className="size-4 text-primary-text" />
            <span>{t("title")}</span>
          </h2>
          {kind === "READY" && confidenceKey && (
            <StatusChip tone={confidenceKey === "LOW" ? "warning" : "info"}>
              {t(`confidence.${confidenceKey}`)}
            </StatusChip>
          )}
          {kind === "GENERATING" && (
            <StatusChip tone="info">{t("states.GENERATING")}</StatusChip>
          )}
          {kind === "FAILED" && (
            <StatusChip tone="danger">{t("states.FAILED")}</StatusChip>
          )}
        </header>

        {kind === "NONE" && (
          <p className="text-body text-text-secondary">{t("states.NONE")}</p>
        )}

        {kind === "SKIPPED_EXAM_OFF" && (
          <p className="text-body text-text-secondary">{t("states.SKIPPED_EXAM_OFF")}</p>
        )}

        {kind === "SKIPPED_AI_PAUSED" && (
          <p className="text-body text-text-secondary">{t("states.SKIPPED_AI_PAUSED")}</p>
        )}

        {kind === "SKIPPED_MEDIA" && (
          <p className="text-body text-text-secondary">{t("states.SKIPPED_MEDIA")}</p>
        )}

        {kind === "GENERATING" && (
          <p className="flex items-center gap-2 text-body text-text-secondary">
            <LoaderCircle aria-hidden className="size-4 shrink-0 animate-spin text-primary-text" />
            <span>{t("generatingDescription")}</span>
          </p>
        )}

        {kind === "FAILED" && (
          <div className="flex flex-col gap-1">
            <p className="text-body font-medium text-danger">{t("states.FAILED")}</p>
            <p className="text-caption text-text-secondary">
              {t("failureReason", { reason: t(`failures.${failureKey}`) })}
            </p>
          </div>
        )}

        {kind === "READY" && aiDraft && (
          <div className="flex flex-col gap-3">
            {confidenceKey === "LOW" && (
              <div
                role="status"
                className="flex items-center gap-2 rounded-lg border border-warning/40 bg-warning-bg px-3 py-2 text-caption font-medium text-warning"
              >
                <AlertTriangle aria-hidden className="size-4 shrink-0" />
                <span>{t("lowConfidenceWarning")}</span>
              </div>
            )}

            <div className="flex flex-wrap items-baseline justify-between gap-2 rounded-lg bg-subtle px-3 py-2">
              <span className="text-caption font-medium text-text-secondary">{t("suggestedScore")}</span>
              <strong className="text-title font-bold text-text tabular-nums">
                {aiDraft.points != null
                  ? `${formatDisplayScore(format, aiDraft.points)} / ${formatDisplayScore(format, pointsMax)}`
                  : "—"}
              </strong>
            </div>

            {aiDraft.criteria && aiDraft.criteria.length > 0 && (
              <ul className="m-0 flex list-none flex-col divide-y divide-border p-0">
                {aiDraft.criteria.map((entry, index) => {
                  const matchedRubric = rubric.find((r) => r.id && r.id === entry.id);
                  const max =
                    entry.max ??
                    (matchedRubric ? criterionMaxOf(matchedRubric, pointsMax) : pointsMax);
                  const description = entry.description ?? matchedRubric?.description ?? "";
                  return (
                    <li key={entry.id ?? index} className="flex flex-col gap-1 py-2 first:pt-0 last:pb-0">
                      <div className="flex items-start justify-between gap-3">
                        <span className="text-body font-medium text-text">
                          {index + 1}.{" "}
                          {description ? (
                            <span data-exam-content>{description}</span>
                          ) : (
                            t("criterionFallback", { index: index + 1 })
                          )}
                        </span>
                        <span className="shrink-0 text-body font-semibold whitespace-nowrap text-text tabular-nums">
                          {entry.points != null
                            ? `${formatDisplayScore(format, entry.points)} / ${formatDisplayScore(format, max)}`
                            : `— / ${formatDisplayScore(format, max)}`}
                        </span>
                      </div>
                      {entry.reason && (
                        <p data-exam-content className="text-caption text-text-secondary">
                          {entry.reason}
                        </p>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}

            {aiDraft.summary && (
              <div className="flex flex-col gap-1 border-t border-border pt-2.5">
                <h3 className="text-caption font-semibold text-text-secondary">{t("summaryLabel")}</h3>
                <p data-exam-content className="text-body whitespace-pre-line text-text">
                  {aiDraft.summary}
                </p>
              </div>
            )}

            {aiDraft.publishedAt && (
              <p className="text-caption text-text-muted tabular-nums">
                {t("publishedAt", { time: formatDateTime(aiDraft.publishedAt, { fallback: "—" }) })}
              </p>
            )}

            {!finalized && (
              <div className="flex flex-col gap-1.5 border-t border-border pt-3">
                <Button
                  type="button"
                  variant="secondary"
                  disabled={!ownedDraft}
                  onClick={onUseAiDraft}
                >
                  <Wand2 />
                  <span>{t("useAiAction")}</span>
                </Button>
                {!ownedDraft && (
                  <p className="text-caption text-text-muted">{t("claimRequiredHint")}</p>
                )}
              </div>
            )}
          </div>
        )}

        {runError && (
          <p
            role="alert"
            className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
          >
            {runError}
          </p>
        )}

        {showRunButton && (
          <div className="flex justify-end border-t border-border pt-3">
            <Button type="button" variant="secondary" loading={runningAi} onClick={onRunAi}>
              <Sparkles />
              <span>{t("runAiAction")}</span>
            </Button>
          </div>
        )}
      </Card>
    </section>
  );
}
