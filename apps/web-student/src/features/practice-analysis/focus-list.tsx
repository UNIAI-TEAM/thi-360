"use client";

import { Badge, Button, Card, StatusChip, cn, focusRing, formatDate } from "@thi360/ui";
import { ArrowUpRight, ChevronDown, ChevronRight, ChevronUp, ExternalLink } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useId, useState } from "react";
import {
  AiBlock,
  type AiBlockState,
  buildAiFeedbackHref,
  displayedAiOutput,
} from "@/features/ai";
import type {
  AnalysisRange,
  CommentaryOutput,
  CommentaryPriorityItem,
  PracticeAnalysisFocusItem,
  PracticeAnalysisLabel,
  PracticeAnalysisSubjectRow,
  PracticeAnalysisSuggestions,
} from "./api";
import { buildAnalysisHref } from "./analysis-query";
import {
  matchPriorityCommentary,
  PreliminaryCommentaryChip,
  PriorityCommentaryFields,
  ScopeCommentaryBody,
} from "./commentary-content";
import {
  buildMissingLabelSummary,
  buildReviewItemHref,
  formatLocalizedName,
  formatPracticePlanText,
  labelTone,
  type MissingLabelSummary,
} from "./format";
import { LevelChip } from "./level-chip";

export interface FocusListProps {
  selectedKind: string;
  selectedSubjectId?: string;
  selectedRange: AnalysisRange;
  isSubjectScope: boolean;
  crossSubjectPriorityEnabled: boolean;
  focusItems: readonly PracticeAnalysisFocusItem[];
  scopeLabel?: PracticeAnalysisLabel;
  subjectStats?: readonly PracticeAnalysisSubjectRow[];
  hasNotEnoughDataNotice: boolean;
  commentaryState: AiBlockState<CommentaryOutput>;
  currentHref: string;
  onSelectSubject?: (subjectItemId: string) => void;
  onCreateCommentary?: () => void;
  onRetryCommentary?: () => void;
  onMarkCommentaryViewed?: (outputId: string) => void;
}

function SuggestionBlock({
  suggestions,
  fallbackKind,
}: {
  suggestions: PracticeAnalysisSuggestions | undefined;
  fallbackKind: string;
}) {
  const t = useTranslations("analysis.suggestions");
  const items = suggestions?.kind === "EXAMS" ? (suggestions.items ?? []).slice(0, 3) : [];
  const storefrontKind = suggestions?.storefrontKind || fallbackKind;

  return (
    <section className="flex flex-col gap-2.5 border-t border-border pt-3.5">
      <h4 className="text-label font-semibold text-text">{t("title")}</h4>
      {items.length > 0 ? (
        <div className="flex flex-col gap-2.5">
          {items.map((item) => {
            const scopeKey =
              item.scope === "SUBJECT" || item.scope === "PART" || item.scope === "FULL"
                ? item.scope
                : "FULL";
            const metaParts = [
              t("remaining", { count: item.remainingAttempts ?? 0 }),
              ...(item.expiresAt ? [t("expires", { date: formatDate(item.expiresAt, { fallback: "—" }) })] : []),
            ];
            return (
              <article
                key={`${item.entitlementId ?? item.examId ?? item.title}`}
                className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-subtle px-3.5 py-3"
              >
                <div className="flex min-w-0 flex-1 flex-col gap-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge>{t(`scopes.${scopeKey}`)}</Badge>
                    <span
                      data-exam-content
                      className="min-w-0 text-body font-semibold wrap-break-word text-text"
                    >
                      {item.title}
                    </span>
                  </div>
                  <p className="text-caption text-text-secondary tabular-nums">
                    {metaParts.join(" · ")}
                  </p>
                </div>
                {item.entitlementId && (
                  <Button asChild size="sm" className="min-h-10 shrink-0">
                    <Link href={`/prepare/${encodeURIComponent(item.entitlementId)}`}>
                      {t("start")}
                    </Link>
                  </Button>
                )}
              </article>
            );
          })}
        </div>
      ) : (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-subtle px-3.5 py-3">
          <p className="text-body text-text-secondary">{t("empty")}</p>
          <Link
            href={`/?kind=${encodeURIComponent(storefrontKind)}`}
            className={cn(
              "inline-flex min-h-11 items-center gap-1.5 rounded-sm text-label font-semibold text-primary-text hover:underline",
              focusRing,
            )}
          >
            {t("browseStorefront")}
            <ExternalLink aria-hidden className="size-4 shrink-0" />
          </Link>
        </div>
      )}
    </section>
  );
}

function FocusItemCard({
  item,
  selectedKind,
  selectedRange,
  isSubjectScope,
  commentaryState,
  matchedPriority,
  currentHref,
  onCreateCommentary,
  onRetryCommentary,
  onMarkCommentaryViewed,
}: {
  item: PracticeAnalysisFocusItem;
  selectedKind: string;
  selectedRange: AnalysisRange;
  isSubjectScope: boolean;
  commentaryState: AiBlockState<CommentaryOutput>;
  matchedPriority: CommentaryPriorityItem | undefined;
  currentHref: string;
  onCreateCommentary?: () => void;
  onRetryCommentary?: () => void;
  onMarkCommentaryViewed?: (outputId: string) => void;
}) {
  const t = useTranslations("analysis");
  const locale = useLocale();
  const [aiExpanded, setAiExpanded] = useState(true);

  const subjectName = formatLocalizedName(
    item.subjectNameVi,
    item.subjectNameEn,
    item.subjectCode,
    locale,
  );
  const topicName = formatLocalizedName(
    item.topicNameVi,
    item.topicNameEn,
    item.topicCode,
    locale,
  );
  const isTopic = item.kind === "TOPIC";
  const showSubjectGroupHeading =
    !isSubjectScope && isTopic && item.subjectLabelCode !== "NEEDS_WORK";
  const cardHeading = isTopic ? topicName : subjectName;

  const primaryBasis = (item.basisItems ?? []).find((b) => Boolean(b.attemptId && b.itemId));
  const practicePlanText = formatPracticePlanText(item.practicePlan, t);
  const evidenceText =
    (item.partialCount ?? 0) > 0
      ? t("focus.evidenceWithPartial", {
          correct: item.correctCount ?? 0,
          total: item.sampleQuestionCount ?? 0,
          partial: item.partialCount ?? 0,
          attempts: item.sampleAttemptCount ?? 0,
        })
      : t("focus.evidence", {
          correct: item.correctCount ?? 0,
          total: item.sampleQuestionCount ?? 0,
          attempts: item.sampleAttemptCount ?? 0,
        });

  return (
    <Card padding="md" className="flex min-w-0 flex-col gap-3.5 border-border bg-surface">
      {showSubjectGroupHeading && (
        <p className="text-overline font-semibold tracking-overline text-text-muted uppercase">
          {subjectName}
        </p>
      )}

      <div className="flex flex-wrap items-start justify-between gap-2.5">
        <div className="flex min-w-0 flex-wrap items-center gap-2">
          <h3 className="text-title font-bold wrap-break-word text-text">{cardHeading}</h3>
          <StatusChip tone={labelTone("NEEDS_WORK")}>{t("labels.NEEDS_WORK")}</StatusChip>
          <LevelChip level={item.level} />
        </div>

        <div className="flex flex-wrap items-center gap-3">
          {primaryBasis?.attemptId && primaryBasis.itemId && (
            <Link
              href={buildReviewItemHref(primaryBasis.attemptId, primaryBasis.itemId)}
              className={cn(
                "inline-flex min-h-11 items-center gap-1 rounded-sm text-label font-semibold text-primary-text hover:underline",
                focusRing,
              )}
            >
              {t("focus.relatedQuestion")}
              <ArrowUpRight aria-hidden className="size-4 shrink-0" />
            </Link>
          )}
          {!isSubjectScope && item.subjectItemId && (
            <Link
              href={buildAnalysisHref({
                kind: selectedKind,
                subject: item.subjectItemId,
                range: selectedRange,
              })}
              className={cn(
                "inline-flex min-h-11 items-center gap-1 rounded-sm text-label font-medium text-text-secondary hover:text-primary-text hover:underline",
                focusRing,
              )}
            >
              {t("focus.viewSubjectAnalysis", { subject: subjectName })}
            </Link>
          )}
        </div>
      </div>

      <p className="text-body text-text-secondary tabular-nums">{evidenceText}</p>

      {practicePlanText && (
        <p className="text-body text-text tabular-nums">
          <span className="font-semibold">{t("practicePlan.label")}: </span>
          {practicePlanText}
        </p>
      )}

      {matchedPriority && (
        <div className="min-w-0">
          {aiExpanded ? (
            <AiBlock
              state={commentaryState}
              title={t("commentary.title")}
              open
              onCreate={onCreateCommentary}
              onRetry={onRetryCommentary}
              onOpen={onMarkCommentaryViewed}
              reportHref={(outputId) => buildAiFeedbackHref(outputId, currentHref)}
              headerAction={
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  aria-expanded="true"
                  onClick={() => setAiExpanded(false)}
                >
                  <ChevronUp aria-hidden />
                  {t("commentary.collapse")}
                </Button>
              }
              renderContent={(output) => {
                const currentPriority =
                  matchPriorityCommentary(
                    output.content,
                    item.kind,
                    item.subjectItemId,
                    item.topicItemId,
                  ) ?? matchedPriority;
                return <PriorityCommentaryFields item={currentPriority} />;
              }}
            />
          ) : (
            <Button
              type="button"
              variant="soft"
              size="sm"
              aria-expanded="false"
              onClick={() => setAiExpanded(true)}
            >
              <ChevronDown aria-hidden />
              {t("commentary.title")} · {t("commentary.expand")}
            </Button>
          )}
        </div>
      )}

      <SuggestionBlock suggestions={item.suggestions} fallbackKind={selectedKind} />
    </Card>
  );
}

function SubjectMissingSummary({ summary }: { summary: MissingLabelSummary }) {
  const t = useTranslations("analysis");
  const listId = useId();
  const [strandsOpen, setStrandsOpen] = useState(!summary.hasSampleGap);

  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex flex-wrap items-baseline gap-x-2 gap-y-1 text-body tabular-nums">
        <span className="font-medium text-text">{summary.have}</span>
        {summary.need.length > 0 && (
          <>
            <span aria-hidden className="text-text-muted">
              ·
            </span>
            <span className="text-text-secondary">
              {summary.hasSampleGap ? (
                <>
                  <span className="font-medium text-text">{t("missing.needPrefix")}: </span>
                  <span>{summary.needText}</span>
                </>
              ) : (
                <span>{summary.needText}</span>
              )}
            </span>
          </>
        )}
      </div>

      {summary.strands.length > 0 && (
        <div className="flex flex-col gap-2">
          <Button
            type="button"
            variant="secondary"
            size="sm"
            aria-expanded={strandsOpen}
            aria-controls={listId}
            onClick={() => setStrandsOpen((open) => !open)}
            className="self-start"
          >
            {strandsOpen ? <ChevronUp aria-hidden /> : <ChevronDown aria-hidden />}
            {t(strandsOpen ? "missing.hideStrands" : "missing.showStrands", {
              count: summary.strands.length,
            })}
          </Button>
          {strandsOpen && (
            <ul
              id={listId}
              className="flex flex-col gap-1 rounded-xl border border-border bg-subtle/60 px-3.5 py-2.5 text-caption text-text-secondary tabular-nums"
            >
              {summary.strands.map((strand) => (
                <li key={strand.key}>{strand.text}</li>
              ))}
            </ul>
          )}
        </div>
      )}
    </div>
  );
}

export function FocusList({
  selectedKind,
  selectedSubjectId,
  selectedRange,
  isSubjectScope,
  crossSubjectPriorityEnabled,
  focusItems,
  scopeLabel,
  subjectStats,
  hasNotEnoughDataNotice,
  commentaryState,
  currentHref,
  onSelectSubject,
  onCreateCommentary,
  onRetryCommentary,
  onMarkCommentaryViewed,
}: FocusListProps) {
  const t = useTranslations("analysis");
  const locale = useLocale();
  const displayedOutput = displayedAiOutput(commentaryState);

  const matchedPriorities = focusItems.map((item) =>
    matchPriorityCommentary(
      displayedOutput?.content,
      item.kind,
      item.subjectItemId,
      item.topicItemId,
    ),
  );
  const anyItemMatchedCommentary = matchedPriorities.some(Boolean);
  const hasPreliminaryNotes = (displayedOutput?.content.preliminaryNotes?.length ?? 0) > 0;

  const showScopeAiBlock =
    commentaryState.kind !== "Hidden" &&
    commentaryState.kind !== "NoBenefit" &&
    commentaryState.kind !== "MediaUnsupported" &&
    (!anyItemMatchedCommentary || hasPreliminaryNotes);

  const scopeMissingSummary = isSubjectScope ? buildMissingLabelSummary(scopeLabel, t) : null;

  const missingSubjectRows: Array<{
    key: string;
    subjectItemId?: string;
    subjectName: string;
    summary: MissingLabelSummary;
  }> = [];

  if (!isSubjectScope && hasNotEnoughDataNotice) {
    for (const [idx, row] of (subjectStats ?? []).entries()) {
      if (row.label?.code === "NOT_ENOUGH" && (row.attemptCount ?? 0) > 0) {
        const summary = buildMissingLabelSummary(row.label, t);
        if (!summary) continue;
        missingSubjectRows.push({
          key: row.subjectItemId ?? row.subjectCode ?? String(idx),
          subjectItemId: row.subjectItemId,
          subjectName: formatLocalizedName(
            row.subjectNameVi,
            row.subjectNameEn,
            row.subjectCode,
            locale,
          ),
          summary,
        });
      }
    }
  }

  const scopeSummaryResetKey = `${selectedKind}-${selectedSubjectId ?? ""}-${selectedRange}-${scopeMissingSummary?.hasSampleGap ? "gap" : "strands"}`;

  return (
    <section aria-labelledby="analysis-focus-heading" className="flex min-w-0 flex-col gap-3.5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-3">
          <span aria-hidden className="h-6 w-1 shrink-0 rounded-full bg-primary-600" />
          <h2 id="analysis-focus-heading" className="text-h3 font-bold text-text">
            {t("focus.title")}
          </h2>
        </div>
        {!isSubjectScope && !crossSubjectPriorityEnabled && focusItems.length > 0 && (
          <span className="text-caption text-text-muted">{t("focus.crossSubjectDisabled")}</span>
        )}
      </div>

      {isSubjectScope && scopeMissingSummary && focusItems.length > 0 && (
        <Card
          padding="md"
          role="status"
          className="flex min-w-0 flex-col gap-2.5 border-info/30 bg-info-bg"
        >
          <div className="flex flex-wrap items-center gap-2">
            <StatusChip tone={labelTone("NOT_ENOUGH")}>{t("labels.NOT_ENOUGH")}</StatusChip>
          </div>
          <SubjectMissingSummary key={scopeSummaryResetKey} summary={scopeMissingSummary} />
        </Card>
      )}

      {focusItems.length > 0 ? (
        <div className="flex flex-col gap-4">
          {focusItems.map((item, idx) => (
            <FocusItemCard
              key={`${item.kind}-${item.subjectItemId ?? ""}-${item.topicItemId ?? idx}`}
              item={item}
              selectedKind={selectedKind}
              selectedRange={selectedRange}
              isSubjectScope={isSubjectScope}
              commentaryState={commentaryState}
              matchedPriority={matchedPriorities[idx]}
              currentHref={currentHref}
              onCreateCommentary={onCreateCommentary}
              onRetryCommentary={onRetryCommentary}
              onMarkCommentaryViewed={onMarkCommentaryViewed}
            />
          ))}
        </div>
      ) : (
        <Card padding="md" className="flex min-w-0 flex-col gap-3 border-border bg-surface">
          {hasNotEnoughDataNotice || scopeMissingSummary ? (
            <>
              <div className="flex flex-wrap items-center gap-2">
                <StatusChip tone={labelTone("NOT_ENOUGH")}>{t("labels.NOT_ENOUGH")}</StatusChip>
              </div>
              {isSubjectScope && scopeMissingSummary ? (
                <SubjectMissingSummary key={scopeSummaryResetKey} summary={scopeMissingSummary} />
              ) : !isSubjectScope && missingSubjectRows.length > 0 ? (
                <>
                  <p className="text-body text-text-secondary">{t("missing.lead")}</p>
                  <div className="overflow-hidden rounded-xl border border-border bg-surface">
                    <div
                      aria-hidden
                      className="hidden border-b border-border bg-table-head px-4 py-2 text-caption font-semibold text-text-muted sm:grid sm:grid-cols-[minmax(7.5rem,10rem)_minmax(10.5rem,13rem)_1fr_auto] sm:gap-x-4"
                    >
                      <span>{t("missing.subjectColumn")}</span>
                      <span>{t("missing.haveColumn")}</span>
                      <span>{t("missing.needColumn")}</span>
                      <span className="w-4" />
                    </div>
                    <ul className="divide-y divide-border">
                      {missingSubjectRows.map((entry) => {
                        const rowContent = (
                          <>
                            <span className="font-semibold text-text group-hover:text-primary-text">
                              {entry.subjectName}
                            </span>
                            <span className="col-start-1 text-caption text-text-secondary tabular-nums sm:col-start-2">
                              {entry.summary.have}
                            </span>
                            <span className="col-start-1 text-caption text-text-muted tabular-nums sm:col-start-3 sm:text-text-secondary">
                              {entry.summary.needText}
                            </span>
                            {entry.subjectItemId && (
                              <ChevronRight
                                aria-hidden
                                className="col-start-2 row-span-3 size-4 shrink-0 self-center text-text-muted transition-transform group-hover:translate-x-0.5 group-hover:text-primary-text sm:col-start-4 sm:row-span-1"
                              />
                            )}
                          </>
                        );
                        const rowClasses =
                          "group grid min-h-11 grid-cols-[1fr_auto] items-center gap-x-3 gap-y-0.5 px-4 py-3 text-body sm:grid-cols-[minmax(7.5rem,10rem)_minmax(10.5rem,13rem)_1fr_auto] sm:gap-x-4";

                        return (
                          <li key={entry.key}>
                            {entry.subjectItemId ? (
                              <Link
                                href={buildAnalysisHref({
                                  kind: selectedKind,
                                  subject: entry.subjectItemId,
                                  range: selectedRange,
                                })}
                                onClick={
                                  onSelectSubject
                                    ? (e) => {
                                        if (
                                          e.metaKey ||
                                          e.ctrlKey ||
                                          e.shiftKey ||
                                          e.altKey ||
                                          e.button !== 0
                                        ) {
                                          return;
                                        }
                                        e.preventDefault();
                                        onSelectSubject(entry.subjectItemId!);
                                      }
                                    : undefined
                                }
                                className={cn(rowClasses, "transition-colors hover:bg-subtle", focusRing)}
                              >
                                {rowContent}
                              </Link>
                            ) : (
                              <div className={rowClasses}>{rowContent}</div>
                            )}
                          </li>
                        );
                      })}
                    </ul>
                  </div>
                </>
              ) : (
                <p className="text-body text-text-secondary">{t("focus.emptyNotEnough")}</p>
              )}
            </>
          ) : (
            <p className="text-body text-text-secondary">{t("focus.emptyNoHighlight")}</p>
          )}
        </Card>
      )}

      {showScopeAiBlock && (
        <AiBlock
          state={commentaryState}
          title={t("commentary.title")}
          titleBadge={
            displayedOutput?.content.preliminary === true ? (
              <PreliminaryCommentaryChip />
            ) : undefined
          }
          open
          onCreate={onCreateCommentary}
          onRetry={onRetryCommentary}
          onOpen={onMarkCommentaryViewed}
          reportHref={(outputId) => buildAiFeedbackHref(outputId, currentHref)}
          renderContent={(output) => (
            <ScopeCommentaryBody
              content={output.content}
              preliminaryNotesOnly={anyItemMatchedCommentary && output.content.preliminary !== true}
            />
          )}
        />
      )}
    </section>
  );
}
