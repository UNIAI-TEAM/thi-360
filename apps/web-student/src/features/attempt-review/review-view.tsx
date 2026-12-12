"use client";

import { useQuery } from "@tanstack/react-query";
import {
  Button,
  EmptyState,
  NavTab,
  NavTabs,
  Skeleton,
  StatusPage,
  cn,
  focusRing,
  focusRingInset,
} from "@thi360/ui";
import { Question, type QuestionOutcome } from "@thi360/ui/question";
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  Clock,
  Info,
  SearchX,
  ShieldCheck,
  TriangleAlert,
  WifiOff,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useCallback, useEffect, useId, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { ListReturnLink } from "@/components/list-return-link";
import { type HeaderAccount, StudentHeader } from "@/components/student-header";
import { studentContainer } from "@/lib/styles";
import {
  ATTEMPT_RESULT_QUERY_KEY,
  loadAttemptResult,
  type AttemptResultLoader,
  type AttemptResultResponse,
} from "@/features/attempt-result/api";
import {
  formatScoreValue,
  isKnownScope,
  isUuid,
  resolveAttemptDisplayScore,
} from "@/features/attempt-result/format";
import { PreliminaryEssayItemCard } from "@/features/attempt-result/preliminary-section";
import { useInlineOverflow } from "@/features/attempt-result/use-inline-overflow";
import { loadSession, SESSION_QUERY_KEY, type SessionLoader } from "@/features/session/api";
import { ApiStatusError } from "@/lib/api/client";
import { adminUrl } from "@/lib/env";
import {
  ATTEMPT_REVIEW_QUERY_KEY,
  loadAttemptReview,
  type AttemptReviewEssayFeedback,
  type AttemptReviewLoader,
  type AttemptReviewPart,
  type AttemptReviewResponse,
} from "./api";
import {
  EXPLANATION_POLL_INTERVAL_MS,
  loadAttemptExplanations,
  requestAttemptItemExplanation,
  useExplanations,
  type AiOutputViewRecorder,
  type AttemptExplanationsLoader,
  type AttemptItemExplanationRequester,
  type UseExplanationsResult,
} from "./explanations";
import {
  computePaletteSummary,
  getItemsForPart,
  mapAttemptReview,
  type ReviewItemGroup,
} from "./mapper";
import { ReviewAiSlot } from "./review-ai-slot";
import { recordAiOutputView } from "@/features/ai";

function outcomePaletteClasses(outcome: QuestionOutcome): string {
  switch (outcome) {
    case "CORRECT":
      return "border border-success bg-success-bg text-success";
    case "PARTIAL":
      return "border-2 border-warning bg-warning-bg text-warning";
    case "WRONG":
      return "border-2 border-dashed border-danger bg-danger-bg text-danger";
    case "PENDING_REVIEW":
      return "border-2 border-dotted border-info bg-info-bg text-info";
    case "BLANK":
    default:
      return "border border-dashed border-border-strong bg-subtle text-text-secondary";
  }
}

function EssayCriteriaSection({
  feedback,
  headingLabel,
  locale,
}: {
  feedback: AttemptReviewEssayFeedback;
  headingLabel?: string;
  locale: string;
}) {
  const t = useTranslations("review.essayCriteria");
  const headingId = useId();
  const criteria = feedback.criteria ?? [];
  const [scrollerRef, overflows] = useInlineOverflow(criteria.length > 0);
  if (criteria.length === 0) return null;

  return (
    <div className="rounded-xl border border-border bg-subtle p-4">
      <h3 id={headingId} className="mb-3 text-label font-semibold text-text">
        {headingLabel ? `${t("title")} · ${headingLabel}` : t("title")}
      </h3>
      <div
        ref={scrollerRef}
        role={overflows ? "region" : undefined}
        aria-labelledby={overflows ? headingId : undefined}
        tabIndex={overflows ? 0 : undefined}
        className={cn("overflow-x-auto rounded-lg border border-border bg-surface", focusRingInset)}
      >
        <table aria-labelledby={headingId} className="w-full border-collapse text-left text-body">
          <thead>
            <tr className="border-b border-border bg-table-head text-caption font-semibold text-text-muted">
              <th scope="col" className="px-3.5 py-2.5">
                {t("criterionCol")}
              </th>
              <th scope="col" className="px-3.5 py-2.5 text-right whitespace-nowrap">
                {t("pointsCol")}
              </th>
              <th scope="col" className="px-3.5 py-2.5">
                {t("commentCol")}
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-border">
            {criteria.map((criterion, index) => (
              <tr key={criterion.id ?? index}>
                <th scope="row" className="px-3.5 py-2.5 font-medium text-text">
                  {criterion.id ? (
                    <span data-exam-content>{criterion.id}</span>
                  ) : (
                    <span>{t("criterionFallback", { index: index + 1 })}</span>
                  )}
                </th>
                <td className="px-3.5 py-2.5 text-right font-semibold whitespace-nowrap text-text tabular-nums">
                  {criterion.points != null
                    ? criterion.max != null
                      ? t("pointsWithMax", {
                          points: formatScoreValue(criterion.points, locale),
                          max: formatScoreValue(criterion.max, locale),
                        })
                      : t("pointsValue", { points: formatScoreValue(criterion.points, locale) })
                    : "—"}
                </td>
                <td className="px-3.5 py-2.5 text-text-secondary">
                  {criterion.comment ? <span data-exam-content>{criterion.comment}</span> : "—"}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

export function AttemptReviewView({
  attemptId,
  loadCurrentSession = loadSession,
  loadReview = loadAttemptReview,
  loadResult = loadAttemptResult,
  loadExplanations = loadAttemptExplanations,
  requestExplanation = requestAttemptItemExplanation,
  recordView = recordAiOutputView,
  explanationPollIntervalMs = EXPLANATION_POLL_INTERVAL_MS,
}: {
  attemptId: string;
  loadCurrentSession?: SessionLoader;
  loadReview?: AttemptReviewLoader;
  loadResult?: AttemptResultLoader;
  loadExplanations?: AttemptExplanationsLoader;
  requestExplanation?: AttemptItemExplanationRequester;
  recordView?: AiOutputViewRecorder;
  explanationPollIntervalMs?: number;
}) {
  const t = useTranslations("review");
  const resultT = useTranslations("result");
  const common = useTranslations("common");
  const locale = useLocale();
  const searchParams = useSearchParams();
  const urlPartParam = searchParams.get("part")?.trim() || null;

  const validAttemptId = isUuid(attemptId);
  const normalizedAttemptId = validAttemptId ? attemptId.trim() : attemptId;

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: loadCurrentSession,
    staleTime: 60_000,
  });

  const userId = sessionQuery.data?.id ?? null;
  const isStudent = sessionQuery.data?.access === "EXAM";

  const reviewQuery = useQuery({
    queryKey: ATTEMPT_REVIEW_QUERY_KEY(normalizedAttemptId, userId),
    queryFn: () => loadReview(normalizedAttemptId),
    enabled: isStudent && validAttemptId,
    retry: false,
  });

  const reviewData = reviewQuery.data;

  const resultQuery = useQuery({
    queryKey: ATTEMPT_RESULT_QUERY_KEY(normalizedAttemptId, userId),
    queryFn: () => loadResult(normalizedAttemptId),
    enabled: isStudent && validAttemptId && Boolean(reviewData),
    retry: false,
    staleTime: 60_000,
  });

  const explanations = useExplanations(normalizedAttemptId, {
    enabled: isStudent && validAttemptId && Boolean(reviewData),
    userId,
    locale,
    loadExplanations,
    requestExplanation,
    recordView,
    pollIntervalMs: explanationPollIntervalMs,
  });

  const account: HeaderAccount = sessionQuery.data
    ? { kind: "user", session: sessionQuery.data }
    : sessionQuery.isLoading && !sessionQuery.isPaused
      ? { kind: "loading" }
      : { kind: "none" };

  const error = reviewQuery.error;
  const isNotFound = !validAttemptId || (error instanceof ApiStatusError && error.status === 404);
  const isNotAvailable =
    error instanceof ApiStatusError && error.status === 409 && error.code === "REVIEW_NOT_AVAILABLE";
  const isSessionOffline = sessionQuery.isPaused && !sessionQuery.data;
  const isOffline =
    isSessionOffline ||
    (isStudent && validAttemptId && reviewQuery.isPaused && !reviewData);
  const resultHref = `/attempts/${encodeURIComponent(normalizedAttemptId)}/result`;

  return (
    <div className="min-h-screen bg-page text-text">
      <StudentHeader account={account} />

      <main className={cn(studentContainer, "flex flex-col gap-6 py-8 sm:py-10")}>
        <Link
          href={resultHref}
          className={cn(
            "inline-flex min-h-11 items-center gap-2 self-start rounded-sm font-medium text-primary-text hover:underline",
            focusRing,
          )}
        >
          <ArrowLeft aria-hidden className="size-4" />
          {t("backToResult")}
        </Link>

        {sessionQuery.isLoading && !sessionQuery.isPaused && (
          <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-4">
            <Skeleton className="h-9.5 w-72 max-w-full" />
            <Skeleton className="h-48 w-full rounded-2xl" />
            <Skeleton className="h-64 w-full rounded-2xl" />
          </div>
        )}

        {sessionQuery.isError && !sessionQuery.isPaused && !sessionQuery.data && (
          <div className="rounded-xl border border-border bg-surface">
            <EmptyState
              headingLevel={1}
              icon={<TriangleAlert />}
              title={t("errorTitle")}
              description={t("errorDescription")}
              action={
                <Button type="button" className="h-11" onClick={() => void sessionQuery.refetch()}>
                  {common("retry")}
                </Button>
              }
            />
          </div>
        )}

        {sessionQuery.data && sessionQuery.data.access === "MANAGE" && (
          <div className="rounded-xl border border-border bg-surface">
            <EmptyState
              headingLevel={1}
              icon={<ShieldCheck />}
              title={t("adminNotice.title")}
              description={t("adminNotice.description")}
              action={
                <Button asChild className="h-11">
                  <a href={adminUrl()}>{t("adminNotice.cta")}</a>
                </Button>
              }
            />
          </div>
        )}

        {isOffline && (!isStudent || (!isNotFound && !isNotAvailable)) && (
          <div className="rounded-2xl border border-border bg-surface p-6">
            <EmptyState
              headingLevel={1}
              icon={<WifiOff />}
              title={common("offline.title")}
              description={common("offline.description")}
              action={
                <Button
                  type="button"
                  variant="secondary"
                  className="h-11"
                  onClick={() => void (isSessionOffline ? sessionQuery.refetch() : reviewQuery.refetch())}
                >
                  {common("retry")}
                </Button>
              }
            />
          </div>
        )}

        {isStudent && validAttemptId && reviewQuery.isLoading && !reviewQuery.isPaused && !reviewQuery.data && (
          <div role="status" aria-busy="true" aria-label={t("loading")} className="flex flex-col gap-4">
            <Skeleton className="h-9.5 w-80 max-w-full" />
            <Skeleton className="h-12 w-full rounded-xl" />
            <Skeleton className="h-80 w-full rounded-2xl" />
          </div>
        )}

        {isStudent && isNotAvailable && (
          <div className="rounded-2xl border border-border bg-surface p-6">
            <EmptyState
              headingLevel={1}
              icon={<Clock />}
              title={t("notAvailable.title")}
              description={t("notAvailable.description")}
              action={
                <Button asChild size="lg">
                  <Link href={resultHref}>{t("notAvailable.backToResult")}</Link>
                </Button>
              }
            />
          </div>
        )}

        {isStudent && isNotFound && (
          <StatusPage
            embedded
            icon={SearchX}
            eyebrow={t("notFound.eyebrow")}
            title={t("notFound.title")}
            description={t("notFound.description")}
            actions={
              <>
                <Button asChild size="lg">
                  <ListReturnLink listPath="/history">{t("notFound.toHistory")}</ListReturnLink>
                </Button>
                <Button asChild variant="secondary" size="lg">
                  <ListReturnLink listPath="/home">{t("notFound.toHome")}</ListReturnLink>
                </Button>
              </>
            }
          />
        )}

        {isStudent &&
          reviewQuery.isError &&
          !isNotAvailable &&
          !isNotFound &&
          !reviewQuery.data &&
          !reviewQuery.isPaused && (
          <div
            role="alert"
            className="flex flex-col items-center gap-3 rounded-2xl border border-border bg-surface px-6 py-12 text-center"
          >
            <span
              aria-hidden
              className="grid size-12 place-items-center rounded-xl bg-danger-bg text-danger [&_svg]:size-6"
            >
              <TriangleAlert />
            </span>
            <h1 className="text-title font-semibold text-text">{t("errorTitle")}</h1>
            <p className="max-w-sm text-body text-text-muted">{t("errorDescription")}</p>
            <Button type="button" variant="secondary" className="h-11" onClick={() => void reviewQuery.refetch()}>
              {common("retry")}
            </Button>
          </div>
        )}

        {isStudent && reviewData && !isNotFound && !isNotAvailable && (
          <LoadedReviewContent
            attemptId={normalizedAttemptId}
            reviewData={reviewData}
            resultData={resultQuery.data}
            urlPartParam={urlPartParam}
            locale={locale}
            resultT={resultT}
            explanations={explanations}
          />
        )}
      </main>
    </div>
  );
}

function resolvePartKey(part: AttemptReviewPart): string {
  return part.partCode ?? part.partId ?? "";
}

function parseItemHash(hash: string): string | null {
  if (!hash.startsWith("#item-")) return null;
  const raw = hash.slice("#item-".length).trim();
  if (!raw) return null;
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

function findGroupByItemId(
  items: readonly ReviewItemGroup[],
  itemId: string,
): ReviewItemGroup | undefined {
  return items.find(
    (group) => group.id === itemId || group.children.some((child) => child.id === itemId),
  );
}

function subscribeLocationHash(listener: () => void): () => void {
  if (typeof window === "undefined") return () => undefined;
  window.addEventListener("hashchange", listener);
  return () => window.removeEventListener("hashchange", listener);
}

function readLocationHash(): string {
  return typeof window !== "undefined" ? window.location.hash : "";
}

function readServerLocationHash(): string {
  return "";
}

function LoadedReviewContent({
  attemptId,
  reviewData,
  resultData,
  urlPartParam,
  locale,
  resultT,
  explanations,
}: {
  attemptId: string;
  reviewData: AttemptReviewResponse;
  resultData?: AttemptResultResponse;
  urlPartParam: string | null;
  locale: string;
  resultT: ReturnType<typeof useTranslations>;
  explanations: UseExplanationsResult;
}) {
  const t = useTranslations("review");
  const [selectedItem, setSelectedItem] = useState<{ partContext: string; itemId: string } | null>(null);
  const rawHash = useSyncExternalStore(
    subscribeLocationHash,
    readLocationHash,
    readServerLocationHash,
  );
  const hashItemId = useMemo(() => parseItemHash(rawHash), [rawHash]);
  const lastScrolledHashRef = useRef<string | null>(null);

  const mapped = useMemo(() => mapAttemptReview(reviewData), [reviewData]);

  const hashTargetGroup = useMemo(
    () => (hashItemId ? findGroupByItemId(mapped.items, hashItemId) : undefined),
    [mapped.items, hashItemId],
  );

  const selectedPart = useMemo(() => {
    if (mapped.parts.length === 0) return undefined;
    if (!urlPartParam && hashTargetGroup) {
      const matchedByHash = mapped.parts.find(
        (part) =>
          (hashTargetGroup.partId && part.partId === hashTargetGroup.partId) ||
          (hashTargetGroup.partCode && part.partCode === hashTargetGroup.partCode),
      );
      if (matchedByHash) return matchedByHash;
    }
    const candidateKey = urlPartParam ?? reviewData.selectedPartCode;
    if (candidateKey) {
      const normalized = candidateKey.toLowerCase();
      const matched =
        mapped.parts.find(
          (part) => part.partCode === candidateKey || part.partId === candidateKey,
        ) ??
        mapped.parts.find((part) => part.partCode?.toLowerCase() === normalized);
      if (matched) return matched;
    }
    return mapped.parts[0];
  }, [mapped.parts, urlPartParam, reviewData.selectedPartCode, hashTargetGroup]);

  const partContext = `${attemptId}:${selectedPart ? resolvePartKey(selectedPart) : ""}`;
  const partItems = useMemo(() => getItemsForPart(mapped, selectedPart), [mapped, selectedPart]);
  const hashMatchedGroupInPart = useMemo(
    () => (hashItemId ? findGroupByItemId(partItems, hashItemId) : undefined),
    [partItems, hashItemId],
  );
  const selectedItemId =
    selectedItem?.partContext === partContext
      ? selectedItem.itemId
      : (hashMatchedGroupInPart?.id ?? null);
  const paletteSummary = useMemo(() => computePaletteSummary(partItems), [partItems]);

  useEffect(() => {
    if (!hashItemId || !hashMatchedGroupInPart) {
      if (!hashItemId) lastScrolledHashRef.current = null;
      return;
    }
    if (lastScrolledHashRef.current === hashItemId) return;
    lastScrolledHashRef.current = hashItemId;
    if (typeof document === "undefined") return;
    const isChildTarget = hashMatchedGroupInPart.children.some((child) => child.id === hashItemId);
    const scrollTarget = isChildTarget
      ? (document.getElementById(`item-${hashItemId}`) ??
        document.getElementById(`${hashItemId}-title`) ??
        document.getElementById(`review-item-${hashMatchedGroupInPart.id}`))
      : (document.getElementById(`review-item-${hashMatchedGroupInPart.id}`) ??
        document.getElementById(`item-${hashItemId}`));
    if (!scrollTarget) return;
    const reducedMotion =
      typeof window !== "undefined" &&
      Boolean(window.matchMedia?.("(prefers-reduced-motion: reduce)").matches);
    scrollTarget.scrollIntoView?.({ behavior: reducedMotion ? "auto" : "smooth", block: "start" });
    const cardTarget = document.getElementById(`review-item-${hashMatchedGroupInPart.id}`);
    cardTarget?.focus?.({ preventScroll: true });
  }, [hashItemId, hashMatchedGroupInPart]);

  const renderAfterSolution = useCallback(
    (itemId: string) => (
      <ReviewAiSlot
        itemId={itemId}
        state={explanations.getState(itemId)}
        open={explanations.isOpen(itemId)}
        onToggle={() => explanations.toggleItem(itemId)}
        onCollapse={() => explanations.collapseItem(itemId)}
        onRequest={() => explanations.requestItem(itemId)}
        onOpenOutput={explanations.markOutputViewed}
      />
    ),
    [explanations],
  );

  const activeIndex = useMemo(() => {
    if (partItems.length === 0) return -1;
    if (selectedItemId) {
      const idx = partItems.findIndex((item) => item.id === selectedItemId);
      if (idx >= 0) return idx;
    }
    return 0;
  }, [partItems, selectedItemId]);

  const activeItem = activeIndex >= 0 ? partItems[activeIndex] : undefined;

  const scoreInfo = resultData ? resolveAttemptDisplayScore(resultData) : null;
  const scopeLabel = resultData?.scope
    ? isKnownScope(resultData.scope)
      ? resultT(`scopes.${resultData.scope}`)
      : resultData.scope
    : null;

  function formatGroupLabel(group: ReviewItemGroup): string {
    if (group.rangeFrom != null && group.rangeTo != null) {
      return t("questionRangeLabel", { from: group.rangeFrom, to: group.rangeTo });
    }
    return t("questionLabel", { no: group.displayNo });
  }

  function jumpToItem(group: ReviewItemGroup, options?: { focusTarget?: boolean }) {
    setSelectedItem({ partContext, itemId: group.id });
    if (typeof document === "undefined") return;
    const target = document.getElementById(`review-item-${group.id}`);
    if (!target) return;
    const reducedMotion =
      typeof window !== "undefined" &&
      Boolean(window.matchMedia?.("(prefers-reduced-motion: reduce)").matches);
    target.scrollIntoView?.({ behavior: reducedMotion ? "auto" : "smooth", block: "start" });
    if (options?.focusTarget !== false) {
      target.focus?.({ preventScroll: true });
    }
  }

  function partHref(part: AttemptReviewPart): string {
    const key = resolvePartKey(part);
    const base = `/attempts/${encodeURIComponent(attemptId)}/review`;
    return key ? `${base}?part=${encodeURIComponent(key)}` : base;
  }

  return (
    <div className="motion-safe:animate-content-in flex flex-col gap-6">
      <header className="flex flex-col gap-2.5">
        <h1 className="text-h1 font-bold text-text">{t("pageTitle")}</h1>
        {resultData?.examName && (
          <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-body text-text-secondary">
            <span data-exam-content className="font-semibold wrap-break-word text-text">
              {resultData.examName}
            </span>
            {scopeLabel && <span>· {scopeLabel}</span>}
            {resultData.attemptNo != null && <span>· {resultT("attemptNo", { count: resultData.attemptNo })}</span>}
            {scoreInfo && (
              <span className="font-semibold text-primary-text tabular-nums">
                · {resultT("total.title")}: {formatScoreValue(scoreInfo.score, locale)}
                {scoreInfo.max != null && `/${formatScoreValue(scoreInfo.max, locale)}`}
              </span>
            )}
          </p>
        )}
      </header>

      {reviewData.state === "PENDING_REVIEW" && (
        <div
          role="status"
          className="flex items-start gap-3 rounded-xl border border-warning bg-warning-bg px-4 py-3 text-body text-warning"
        >
          <Clock aria-hidden className="mt-0.5 size-4.5 shrink-0" />
          <span className="font-medium text-text">{t("pendingBanner")}</span>
        </div>
      )}

      {mapped.parts.length > 0 && (
        <NavTabs aria-label={t("nav.partsLabel")}>
          {mapped.parts.map((part, index) => {
            const key = resolvePartKey(part);
            const isSelected = selectedPart
              ? resolvePartKey(selectedPart) === key
              : index === 0;
            const skipped = part.state === "SKIPPED";
            return (
              <NavTab
                key={part.partId ?? part.partCode ?? index}
                asChild
                current={isSelected}
                className="min-h-11"
              >
                <Link
                  href={partHref(part)}
                  onClick={() => setSelectedItem(null)}
                >
                  <span data-exam-content>{part.partName || part.partCode}</span>
                  {skipped && (
                    <span className="ml-2 rounded-full border border-warning bg-warning-bg px-2 py-0.5 text-caption font-semibold text-warning">
                      {t("nav.skippedPartBadge")}
                    </span>
                  )}
                </Link>
              </NavTab>
            );
          })}
        </NavTabs>
      )}

      {selectedPart?.state === "SKIPPED" ? (
        <div className="rounded-2xl border border-warning bg-warning-bg p-6">
          <EmptyState
            headingLevel={2}
            icon={<Info />}
            title={t("skippedPart.title")}
            description={
              selectedPart.score != null && selectedPart.maxScore != null
                ? t("skippedPart.description", {
                    score: formatScoreValue(selectedPart.score, locale),
                    max: formatScoreValue(selectedPart.maxScore, locale),
                  })
                : t("skippedPart.descriptionNoScore")
            }
          />
        </div>
      ) : partItems.length === 0 ? (
        <div className="rounded-2xl border border-border bg-surface p-6">
          <EmptyState
            headingLevel={2}
            icon={<SearchX />}
            title={t("emptyPart.title")}
            description={t("emptyPart.description")}
          />
        </div>
      ) : (
        <div key={partContext} className="motion-safe:animate-content-in grid grid-cols-1 gap-6 lg:grid-cols-[minmax(0,1fr)_18rem] lg:items-start">
          <div className="flex min-w-0 flex-col gap-5">
            {partItems.map((group) => {
              const isActive = activeItem?.id === group.id;
              return (
                <article
                  key={group.id}
                  id={`review-item-${group.id}`}
                  tabIndex={-1}
                  className={cn(
                    "relative flex flex-col gap-4 rounded-2xl border bg-surface p-5 transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none sm:p-6",
                    focusRing,
                    isActive ? "border-primary-600 ring-1 ring-primary-600" : "border-border",
                  )}
                >
                  <span
                    id={`item-${group.id}`}
                    aria-hidden
                    className="pointer-events-none absolute -top-6 left-0"
                  />
                  <Question
                    mode="review"
                    headingLevel={2}
                    question={group.question}
                    blankNumbers={group.blankNumbers}
                    value={group.value}
                    review={group.review}
                    scoring={reviewData.scoringPresentation}
                    renderAfterSolution={renderAfterSolution}
                  >
                    {group.children.length > 0 ? group.children : undefined}
                  </Question>

                  {group.preliminary && (
                    <PreliminaryEssayItemCard item={group.preliminary} locale={locale} />
                  )}

                  {group.childPreliminaries.map((entry) => (
                    <PreliminaryEssayItemCard
                      key={entry.id}
                      item={entry.preliminary}
                      headingLabel={t("questionLabel", { no: entry.displayNo })}
                      locale={locale}
                    />
                  ))}

                  {group.essayFeedback?.criteria && group.essayFeedback.criteria.length > 0 && (
                    <EssayCriteriaSection feedback={group.essayFeedback} locale={locale} />
                  )}

                  {group.childEssayFeedbacks.map((entry) => (
                    <EssayCriteriaSection
                      key={entry.id}
                      feedback={entry.feedback}
                      headingLabel={t("questionLabel", { no: entry.displayNo })}
                      locale={locale}
                    />
                  ))}
                </article>
              );
            })}
          </div>

          <aside
            aria-label={t("nav.paletteTitle")}
            className="order-first rounded-2xl border border-border bg-surface p-5 lg:order-none lg:sticky lg:top-6 lg:max-h-[calc(100vh-3rem)] lg:overflow-y-auto scroll-shadows-y"
          >
            <div className="flex flex-col gap-4">
              <div className="flex flex-col gap-1">
                <h2 className="text-title font-bold text-text">{t("nav.paletteTitle")}</h2>
                <p className="text-caption text-text-muted tabular-nums">
                  {t("nav.paletteSummary", paletteSummary)}
                </p>
              </div>

              <div className="grid grid-cols-4 gap-2 sm:grid-cols-6 lg:grid-cols-3">
                {partItems.map((group) => {
                  const isActive = activeItem?.id === group.id;
                  const label = formatGroupLabel(group);
                  const outcomeText = t(`outcomes.${group.outcome}`);
                  return (
                    <button
                      key={group.id}
                      type="button"
                      aria-current={isActive ? "true" : undefined}
                      aria-label={t("nav.paletteItemAria", { label, outcome: outcomeText })}
                      onClick={() => jumpToItem(group)}
                      className={cn(
                        "flex min-h-11 items-center justify-center rounded-lg px-2 py-1.5 text-center text-caption font-semibold tabular-nums transition-colors duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
                        outcomePaletteClasses(group.outcome),
                        isActive && "ring-2 ring-text ring-offset-2 ring-offset-surface",
                        focusRing,
                      )}
                    >
                      <span>
                        {group.rangeFrom != null && group.rangeTo != null
                          ? `${group.rangeFrom}–${group.rangeTo}`
                          : group.displayNo}
                      </span>
                    </button>
                  );
                })}
              </div>

              <div
                aria-label={t("nav.paletteLegend")}
                className="flex flex-wrap gap-2 border-t border-border pt-3 text-caption text-text-secondary"
              >
                <span className="inline-flex items-center gap-1.5">
                  <span aria-hidden className="size-3.5 rounded-sm border border-success bg-success-bg" />
                  {t("outcomes.CORRECT")}
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span aria-hidden className="size-3.5 rounded-sm border-2 border-warning bg-warning-bg" />
                  {t("outcomes.PARTIAL")}
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span aria-hidden className="size-3.5 rounded-sm border-2 border-dashed border-danger bg-danger-bg" />
                  {t("outcomes.WRONG")}
                </span>
                <span className="inline-flex items-center gap-1.5">
                  <span aria-hidden className="size-3.5 rounded-sm border border-dashed border-border-strong bg-subtle" />
                  {t("outcomes.BLANK")}
                </span>
              </div>

              <div className="grid grid-cols-2 gap-2 border-t border-border pt-3">
                <Button
                  type="button"
                  variant="secondary"
                  className="h-auto min-h-11 w-full min-w-0 px-2.5 py-2 whitespace-normal text-center"
                  disabled={activeIndex <= 0}
                  onClick={() => {
                    const prev = partItems[activeIndex - 1];
                    if (prev) jumpToItem(prev, { focusTarget: false });
                  }}
                >
                  <ChevronLeft aria-hidden />
                  {t("nav.prev")}
                </Button>
                <Button
                  type="button"
                  variant="secondary"
                  className="h-auto min-h-11 w-full min-w-0 px-2.5 py-2 whitespace-normal text-center"
                  disabled={activeIndex < 0 || activeIndex >= partItems.length - 1}
                  onClick={() => {
                    const next = partItems[activeIndex + 1];
                    if (next) jumpToItem(next, { focusTarget: false });
                  }}
                >
                  {t("nav.next")}
                  <ChevronRight aria-hidden />
                </Button>
              </div>
            </div>
          </aside>
        </div>
      )}
    </div>
  );
}
