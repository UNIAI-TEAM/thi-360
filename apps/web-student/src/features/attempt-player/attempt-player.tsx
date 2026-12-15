"use client";

import {
  clearAttemptDraftsForAttempt,
  deleteItemDraft,
  loadAttemptDrafts,
  loadAttemptMeta,
  loadAttemptStartContext,
  saveAttemptMeta,
  saveAttemptStartContext,
  saveItemDraft,
} from "@/features/attempt-draft";
import {
  type AutoRestartOutcome,
  type AutoRetryChain,
  carryAutoRetryChain,
  clearCarriedAutoRetryChain,
  NEW_AUTO_RETRY_CHAIN,
  PreparingScreen,
  readCarriedAutoRetryChain,
} from "@/features/attempt-prepare";
import { startAttempt } from "@/features/attempt-prepare/api";
import {
  SESSION_QUERY_KEY,
  loadSession,
  refreshSession,
  type SessionLoader,
  type StudentSession,
} from "@/features/session/api";
import { ListReturnLink } from "@/components/list-return-link";
import { ApiStatusError, getErrorStatus, studentPrincipalGuard } from "@/lib/api/client";
import { webUrl } from "@/lib/env";
import {
  useDenialState,
  useDenialStore,
  useRealtimeFallbackRefetch,
} from "@/lib/realtime/gated-query";
import { attemptStateSource } from "@/lib/realtime/sources";
import { useAppNavigate } from "@/lib/use-app-navigate";
import { useQuery } from "@tanstack/react-query";
import { Button, StatusPage, cn, focusRing, randomUuid } from "@thi360/ui";
import {
  effectiveInterval,
  isSessionLoss,
  useRealtimeHealth,
  useRealtimeInterval,
  useRealtimeSync,
} from "@thi360/web-kit/realtime";
import {
  AttemptAudioPlayer,
  type AudioClosedReason,
  type AudioPlayAdapter,
  type AudioPlaybackSnapshot,
  Question,
  type QuestionProps,
  filterAudioAttachments,
  isAudioMime,
  orderById,
} from "@thi360/ui/question";
import { pickName } from "@thi360/web-kit/i18n";
import { buildLoginUrl } from "@thi360/web-kit/redirect";
import {
  AlertCircle,
  CheckCircle2,
  ChevronUp,
  Clock,
  CloudOff,
  FileText,
  LoaderCircle,
  Lock,
  RotateCw,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { type CSSProperties, memo, useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  type AfterStartChoiceView,
  AttemptApiError,
  type ChoiceSubjectView,
  claimEditSession,
  confirmPartChoice,
  finishPart,
  loadAfterStartChoicesForAttempt,
  loadAttemptState,
  loadAttemptSubjectsForAttempt,
  retryPartGeneration,
  saveAnswers,
  sendHeartbeat,
  submitAttempt,
} from "./api";
import {
  type AttemptAudioApi,
  createAttemptAudioAdapter,
  toAudioPlaybackSnapshot,
} from "./audio/attempt-audio-adapter";
import {
  AttemptTabLock,
  EditSessionController,
  type EditSessionSnapshot,
  type TabLockChannel,
  type TabLockRole,
} from "./edit-session";
import { FinishPartDialog } from "./finish-part-dialog";
import { LazyEssayEditor } from "./lazy-essay-editor";
import {
  type ApiAnswerValue,
  type AttemptAttachmentView,
  type AttemptItemView,
  type AttemptPartStateView,
  type AttemptStateResponse,
  buildQuestionSetKitValue,
  classifyItemCompletion,
  getEssayLimitStatus,
  getLeafItems,
  isKnownSubjectCode,
  parseChoiceMap,
  parseLastPosition,
  sanitizeItemAttachments,
  toApiAnswer,
  toKitAnswer,
} from "./mappers";
import { PartChoiceView } from "./part-choice-view";
import { PartNavigation } from "./part-navigation";
import { QuestionNav, type QuestionNavItem } from "./question-nav";
import { AttemptSaveQueue, type SaveStatusSnapshot } from "./save-queue";
import { SegmentHeader } from "./segments/segment-header";
import {
  type AttemptDisplaySegmentView,
  type SegmentedQuestionUnit,
  buildSegmentedQuestionUnits,
  groupUnitsByDisplaySegment,
  groupUnitsBySubject,
} from "./segments/segment-units";
import {
  type ServerClockAnchor,
  createServerClockAnchor,
  formatClockDuration,
  getClockDurationParts,
  getRemainingMs,
  reanchorServerClock,
} from "./server-clock";
import {
  type EssayUnderLimitWarning,
  SubmitConfirmDialog,
  type SubmitPartBreakdownRow,
} from "./submit-confirm-dialog";
import type { AttemptResultLoader } from "@/features/attempt-result/api";
import { AttemptSubmittedView } from "./attempt-submitted-view";
import { ReadonlyTabBanner, SessionEvictedView, TakeoverDialog } from "./takeover-dialog";

export interface AttemptPlayerDeps {
  loadAttemptStateFn?: typeof loadAttemptState;
  claimEditSessionFn?: typeof claimEditSession;
  sendHeartbeatFn?: typeof sendHeartbeat;
  saveAnswersFn?: typeof saveAnswers;
  finishPartFn?: typeof finishPart;
  submitAttemptFn?: typeof submitAttempt;
  confirmPartChoiceFn?: typeof confirmPartChoice;
  retryPartGenerationFn?: typeof retryPartGeneration;
  loadAfterStartChoicesFn?: (attemptId: string, userId: string) => Promise<AfterStartChoiceView[]>;
  loadAttemptSubjectsFn?: (attemptId: string, userId: string) => Promise<ChoiceSubjectView[]>;
  loadResultFn?: AttemptResultLoader;
  loadDraftsFn?: typeof loadAttemptDrafts;
  saveItemDraftFn?: typeof saveItemDraft;
  deleteItemDraftFn?: typeof deleteItemDraft;
  saveAttemptMetaFn?: typeof saveAttemptMeta;
  loadAttemptMetaFn?: typeof loadAttemptMeta;
  clearAttemptDraftsFn?: typeof clearAttemptDraftsForAttempt;
  loadAttemptStartContextFn?: typeof loadAttemptStartContext;
  saveAttemptStartContextFn?: typeof saveAttemptStartContext;
  startAttemptFn?: typeof startAttempt;
  refreshSessionFn?: typeof refreshSession;
  navigateFn?: (url: string) => void;
  createTabLockChannelFn?: (name: string) => TabLockChannel | null;
  audioApi?: AttemptAudioApi;
}

function extractAttemptAssetId(url: string | undefined): string | null {
  if (!url) return null;
  const match = url.match(/\/assets\/([^/?#]+)/i);
  return match?.[1] ? decodeURIComponent(match[1]) : null;
}

export interface AttemptPlayerProps {
  attemptId: string;
  userId: string;
  session?: StudentSession | null;
  deps?: AttemptPlayerDeps;
}

const EMPTY_DEPS: AttemptPlayerDeps = {};

const KNOWN_RETRY_START_ERRORS = new Set<string>([
  "NO_ATTEMPTS_LEFT",
  "NO_SERVING_OPTION",
  "RATE_LIMITED",
]);

/** Quay lui giao diện Ghép đôi của màn làm bài: đổi về "select". */
const MATCHING_UI: NonNullable<QuestionProps["matchUi"]> = "drag";

const DEFERRED_CARD_STYLE: CSSProperties = {
  contentVisibility: "auto",
  containIntrinsicSize: "auto none auto 260px",
};

interface PlayerUnitEntry {
  unit: SegmentedQuestionUnit;
  unitIndex: number;
  part: AttemptPartStateView;
  partId: string;
  partOrd: number;
  partReadOnly: boolean;
  navGroupCode?: string;
}

interface ResolvedSubjectGroup {
  key: string;
  subjectCode: string;
  subjectName: string;
  headingTitle: string;
  isExamContent: boolean;
  fromDisplayNo: number;
  toDisplayNo: number;
  questionCount: number;
  units: Array<{ unit: SegmentedQuestionUnit; unitIndex: number }>;
}

interface PartSectionModel {
  part: AttemptPartStateView;
  partId: string;
  partOrd: number;
  partLabel: string;
  isChoiceOrGenerating: boolean;
  isReadOnly: boolean;
  units: PlayerUnitEntry[];
  hasDisplaySegments: boolean;
  segmentUnitGroups: Array<{
    key: string;
    segment: AttemptDisplaySegmentView | null;
    positionOffset: number;
    units: Array<{ unit: SegmentedQuestionUnit; unitIndex: number }>;
  }>;
  subjectUnitGroups: ResolvedSubjectGroup[];
  fromDisplayNo: number | null;
  toDisplayNo: number | null;
  questionCount: number;
}

interface PartChoiceInteractionState {
  errorCode: string | null;
  busySec: number | null;
  submitting: boolean;
  retrying: boolean;
}

const DEFAULT_PART_CHOICE_STATE: PartChoiceInteractionState = {
  errorCode: null,
  busySec: null,
  submitting: false,
  retrying: false,
};

function resolvePartDisplayName(
  part: AttemptPartStateView,
  choiceTitleMap: Record<number, { name: string }>,
  fallbackIndex: number,
): string {
  const ord = part.ord ?? fallbackIndex + 1;
  const chosen = choiceTitleMap[ord]?.name?.trim();
  if (chosen) return chosen;
  if (part.partName?.trim()) return part.partName.trim();
  return part.partCode?.trim() || `#${ord}`;
}

function normalizePartStatusKey(state?: string): "PENDING" | "AWAITING_CHOICE" | "GENERATING" | "GENERATION_FAILED" | "OPEN" | "CLOSED" | "SKIPPED" {
  if (state === "GEN_FAILED" || state === "GENERATION_FAILED") return "GENERATION_FAILED";
  switch (state) {
    case "AWAITING_CHOICE":
    case "GENERATING":
    case "OPEN":
    case "CLOSED":
    case "SKIPPED":
      return state;
    default:
      return "PENDING";
  }
}

function countSegmentedUnitQuestions(unit: SegmentedQuestionUnit): number {
  if (unit.kind === "QUESTION_SET") {
    return unit.childItems.reduce((sum, child) => sum + Math.max(1, child.unitCount ?? 1), 0);
  }
  return Math.max(1, unit.parentItem.unitCount ?? 1);
}

function buildFlattenedFreeUnits(
  parts: readonly AttemptPartStateView[],
  attemptId: string,
): Array<{ unit: SegmentedQuestionUnit; partId: string }> {
  const sorted = [...parts].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0));
  const flattened: Array<{ unit: SegmentedQuestionUnit; partId: string }> = [];
  for (const part of sorted) {
    const partId = part.partId ?? "";
    const partUnits = buildSegmentedQuestionUnits(part.items, attemptId, part.displaySegments);
    for (const unit of partUnits) {
      flattened.push({ unit, partId });
    }
  }
  return flattened;
}

function findUnitMatchInList(
  list: ReadonlyArray<{ unit: SegmentedQuestionUnit; partId: string }>,
  preferredPartId?: string,
  preferredItemId?: string,
): { unitIndex: number; partId: string; leafItemId: string | null } | null {
  if (list.length === 0) return null;
  if (preferredItemId) {
    const matchesItem = (unit: SegmentedQuestionUnit) =>
      unit.id === preferredItemId ||
      unit.parentItem.itemId === preferredItemId ||
      unit.leafItems.some((c) => c.itemId === preferredItemId);

    let matchedIdx = preferredPartId
      ? list.findIndex(({ partId, unit }) => partId === preferredPartId && matchesItem(unit))
      : -1;
    if (matchedIdx < 0) {
      matchedIdx = list.findIndex(({ unit }) => matchesItem(unit));
    }
    if (matchedIdx >= 0) {
      const matchedEntry = list[matchedIdx]!;
      const matchedLeaf = matchedEntry.unit.leafItems.find((c) => c.itemId === preferredItemId);
      return {
        unitIndex: matchedIdx,
        partId: matchedEntry.partId,
        leafItemId: matchedLeaf?.itemId ?? matchedEntry.unit.leafItems[0]?.itemId ?? null,
      };
    }
  }
  if (preferredPartId) {
    const matchedIdx = list.findIndex(({ partId }) => partId === preferredPartId);
    if (matchedIdx >= 0) {
      const matchedEntry = list[matchedIdx]!;
      return {
        unitIndex: matchedIdx,
        partId: matchedEntry.partId,
        leafItemId: matchedEntry.unit.leafItems[0]?.itemId ?? null,
      };
    }
  }
  return null;
}

interface AttemptUnitCardProps {
  unit: SegmentedQuestionUnit;
  unitIndex: number;
  partId: string;
  attachments: AttemptAttachmentView[];
  attachmentsLabel: string;
  answersByItem: Record<string, ApiAnswerValue | null>;
  flagsByItem: Record<string, boolean>;
  audioAdaptersByAsset: Record<string, AudioPlayAdapter>;
  audioSnapshotsByAsset: Record<string, AudioPlaybackSnapshot>;
  maxAudioPlays: number;
  sessionId: string | null;
  isSessionClaimPending: boolean;
  isReadOnly: boolean;
  isMatchingLocked: boolean;
  audioClosedReason: AudioClosedReason | null;
  audioStopSignal: number;
  isOnline: boolean;
  scoring: AttemptStateResponse["scoringPresentation"];
  onRecordAnswer: (
    itemId: string,
    qType: NonNullable<AttemptItemView["questionType"]>,
    apiAns: ApiAnswerValue | null,
    partId: string,
  ) => void;
  onToggleFlag: (itemId: string) => void;
  onAudioStateChange: (assetId: string, snap: AudioPlaybackSnapshot) => void;
  onAudioClosed: (reason: AudioClosedReason) => void;
  onAudioSessionRevoked: () => void;
  onAudioUnauthorized: () => void;
}

function areUnitCardPropsEqual(prev: AttemptUnitCardProps, next: AttemptUnitCardProps): boolean {
  if (
    prev.unit !== next.unit ||
    prev.unitIndex !== next.unitIndex ||
    prev.partId !== next.partId ||
    prev.attachments !== next.attachments ||
    prev.attachmentsLabel !== next.attachmentsLabel ||
    prev.maxAudioPlays !== next.maxAudioPlays ||
    prev.sessionId !== next.sessionId ||
    prev.isSessionClaimPending !== next.isSessionClaimPending ||
    prev.isReadOnly !== next.isReadOnly ||
    prev.isMatchingLocked !== next.isMatchingLocked ||
    prev.audioClosedReason !== next.audioClosedReason ||
    prev.audioStopSignal !== next.audioStopSignal ||
    prev.isOnline !== next.isOnline ||
    prev.scoring !== next.scoring ||
    prev.onRecordAnswer !== next.onRecordAnswer ||
    prev.onToggleFlag !== next.onToggleFlag ||
    prev.onAudioStateChange !== next.onAudioStateChange ||
    prev.onAudioClosed !== next.onAudioClosed ||
    prev.onAudioSessionRevoked !== next.onAudioSessionRevoked ||
    prev.onAudioUnauthorized !== next.onAudioUnauthorized
  ) {
    return false;
  }

  if (prev.unit.kind === "QUESTION_SET") {
    for (const child of prev.unit.childItems) {
      const cid = child.itemId ?? "";
      if (!cid) continue;
      if (
        prev.answersByItem[cid] !== next.answersByItem[cid] ||
        Boolean(prev.flagsByItem[cid]) !== Boolean(next.flagsByItem[cid])
      ) {
        return false;
      }
    }
  } else {
    const id = prev.unit.id;
    if (
      prev.answersByItem[id] !== next.answersByItem[id] ||
      Boolean(prev.flagsByItem[id]) !== Boolean(next.flagsByItem[id])
    ) {
      return false;
    }
  }

  for (const att of prev.attachments) {
    if (!isAudioMime(att.mime)) continue;
    const assetId = att.assetId || extractAttemptAssetId(att.url);
    if (!assetId) continue;
    if (
      prev.audioAdaptersByAsset[assetId] !== next.audioAdaptersByAsset[assetId] ||
      prev.audioSnapshotsByAsset[assetId] !== next.audioSnapshotsByAsset[assetId]
    ) {
      return false;
    }
  }

  return true;
}

const AttemptUnitCard = memo(function AttemptUnitCard({
  unit,
  unitIndex,
  partId,
  attachments,
  attachmentsLabel,
  answersByItem,
  flagsByItem,
  audioAdaptersByAsset,
  audioSnapshotsByAsset,
  maxAudioPlays,
  sessionId,
  isSessionClaimPending,
  isReadOnly,
  isMatchingLocked,
  audioClosedReason,
  audioStopSignal,
  isOnline,
  scoring,
  onRecordAnswer,
  onToggleFlag,
  onAudioStateChange,
  onAudioClosed,
  onAudioSessionRevoked,
  onAudioUnauthorized,
}: AttemptUnitCardProps) {
  const hasEssayInUnit = unitHasEssay(unit);
  const shouldDeferPaint =
    unitIndex >= 10 &&
    unit.kind === "LEAF" &&
    !hasEssayInUnit &&
    unit.kitQuestion.body.type !== "MATCHING" &&
    attachments.length === 0;

  const getLocalAnswer = (itemId: string): ApiAnswerValue | null => answersByItem[itemId] ?? null;
  const getLocalFlagged = (itemId: string): boolean => Boolean(flagsByItem[itemId]);

  return (
    <div
      id={`attempt-unit-${unitIndex}`}
      data-attempt-unit=""
      data-unit-index={unitIndex}
      style={shouldDeferPaint ? DEFERRED_CARD_STYLE : undefined}
      className="rounded-2xl border border-border bg-surface p-4 shadow-xs scroll-mt-[calc(var(--attempt-sticky-top,5.5rem)+0.5rem)] [&_section]:scroll-mt-[calc(var(--attempt-sticky-top,5.5rem)+0.5rem)] sm:p-5"
    >
      {attachments.length > 0 ? (
        <div
          aria-label={attachmentsLabel}
          className="mb-4 space-y-2 rounded-xl border border-border bg-subtle p-3.5"
        >
          {attachments.map((att, idx) => {
            const safeUrl = att.url;
            if (!safeUrl) return null;
            if (isAudioMime(att.mime)) {
              const resolvedAssetId = att.assetId || extractAttemptAssetId(safeUrl);
              const adapter = resolvedAssetId ? audioAdaptersByAsset[resolvedAssetId] : undefined;
              if (!resolvedAssetId || !adapter) return null;
              const initialAudioState =
                audioSnapshotsByAsset[resolvedAssetId] ??
                toAudioPlaybackSnapshot(undefined, maxAudioPlays);
              return (
                <AttemptAudioPlayer
                  key={`${resolvedAssetId}:${sessionId ?? "pending"}`}
                  assetId={resolvedAssetId}
                  fileName={att.fileName}
                  initialState={initialAudioState}
                  maxPlays={maxAudioPlays}
                  adapter={adapter}
                  disabled={isReadOnly || isSessionClaimPending || !sessionId}
                  initializing={isSessionClaimPending}
                  closedReason={audioClosedReason}
                  stopSignal={audioStopSignal}
                  isOnline={isOnline}
                  onStateChange={(snap) => onAudioStateChange(resolvedAssetId, snap)}
                  onClosed={onAudioClosed}
                  onSessionRevoked={onAudioSessionRevoked}
                  onUnauthorized={onAudioUnauthorized}
                />
              );
            }
            return (
              <a
                key={att.assetId ?? idx}
                href={safeUrl}
                target="_blank"
                rel="noopener noreferrer"
                className={cn(
                  "inline-flex items-center gap-2 text-caption font-medium text-primary-text hover:underline",
                  focusRing,
                )}
              >
                <FileText className="size-4 shrink-0" aria-hidden="true" />
                <span>{att.fileName ?? safeUrl}</span>
              </a>
            );
          })}
        </div>
      ) : null}

      {unit.kind === "QUESTION_SET" ? (
        <Question
          mode="answer"
          question={unit.kitQuestion}
          blankNumbers={unit.blankNumbers}
          value={buildQuestionSetKitValue(unit.childItems, getLocalAnswer)}
          flaggedIds={Object.fromEntries(
            unit.childItems
              .map((child) => child.itemId)
              .filter((id): id is string => Boolean(id))
              .map((id) => [id, getLocalFlagged(id)]),
          )}
          onToggleChildFlag={onToggleFlag}
          matchUi={MATCHING_UI}
          locked={isMatchingLocked}
          scoring={scoring}
          renderEditor={
            hasEssayInUnit
              ? (props) => <LazyEssayEditor {...props} readOnly={isReadOnly || props.readOnly} />
              : undefined
          }
          onChange={(nextValue) => {
            if (!nextValue || typeof nextValue !== "object" || !("children" in nextValue)) {
              return;
            }
            const childMap = nextValue.children ?? {};
            for (const child of unit.childItems) {
              const cid = child.itemId;
              const cType = child.questionType;
              if (!cid || !cType || cType === "QUESTION_SET") continue;
              const nextKitChild = childMap[cid];
              const nextApiAns = toApiAnswer(cType, nextKitChild);
              const prevApiAns = getLocalAnswer(cid);
              if (JSON.stringify(prevApiAns) !== JSON.stringify(nextApiAns)) {
                onRecordAnswer(cid, cType, nextApiAns, partId);
              }
            }
          }}
        >
          {unit.childKitQuestions}
        </Question>
      ) : (
        <Question
          mode="answer"
          question={unit.kitQuestion}
          value={toKitAnswer(getLocalAnswer(unit.id))}
          flagged={getLocalFlagged(unit.id)}
          onToggleFlag={() => onToggleFlag(unit.id)}
          matchUi={MATCHING_UI}
          locked={isMatchingLocked}
          scoring={scoring}
          renderEditor={
            hasEssayInUnit
              ? (props) => <LazyEssayEditor {...props} readOnly={isReadOnly || props.readOnly} />
              : undefined
          }
          onChange={(nextValue) => {
            const qType = unit.parentItem.questionType;
            if (!qType || qType === "QUESTION_SET") return;
            onRecordAnswer(unit.id, qType, toApiAnswer(qType, nextValue), partId);
          }}
        />
      )}
    </div>
  );
}, areUnitCardPropsEqual);

type AttemptEndReason = "SUBMITTED" | "TIME_UP" | "CHOICE_TIMEOUT" | "FAULT_CLOSED";

function inferAttemptEndReason(state: AttemptStateResponse): AttemptEndReason | null {
  if (!CLOSED_STATES.has(state.state)) return null;
  const parts = [...(state.parts ?? [])].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0));
  for (const part of parts) {
    if (
      part.state === "SKIPPED" &&
      part.choiceDeadlineAt &&
      part.closedAt &&
      Date.parse(part.closedAt) >= Date.parse(part.choiceDeadlineAt)
    ) {
      return "CHOICE_TIMEOUT";
    }
  }
  if (parts.some((part) => part.state === "SKIPPED" && !part.choiceDeadlineAt)) {
    return "TIME_UP";
  }
  if (
    state.timing === "SHARED" &&
    state.deadlineAt &&
    parts.some((part) => part.closedAt && Date.parse(part.closedAt) >= Date.parse(state.deadlineAt!))
  ) {
    return "TIME_UP";
  }
  const lastPart = parts[parts.length - 1];
  if (
    lastPart?.closedAt &&
    lastPart?.deadlineAt &&
    Date.parse(lastPart.closedAt) >= Date.parse(lastPart.deadlineAt)
  ) {
    return "TIME_UP";
  }
  return null;
}

const DEFAULT_SAVE_STATUS: SaveStatusSnapshot = {
  state: "saved",
  pendingCount: 0,
  hasUnsavedChanges: false,
  dirtyItemIds: [],
  isOnline: true,
};

const INITIAL_EDIT_SESSION_SNAP: EditSessionSnapshot = {
  status: "idle",
  sessionId: null,
};

const CLOSED_STATES = new Set(["GRADING", "PENDING_REVIEW", "SCORED", "GRADING_ERROR"]);

function isChoiceOrGeneratingState(state: string | undefined): boolean {
  return (
    state === "AWAITING_CHOICE" ||
    state === "GENERATING" ||
    state === "GENERATION_FAILED" ||
    state === "GEN_FAILED"
  );
}

function resolveInitialPartOrd(
  state: AttemptStateResponse,
  fallbackPartId?: string,
): number | null {
  const parts = [...(state.parts ?? [])].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0));
  if (parts.length === 0) return null;

  const preferredPartId =
    parseLastPosition(state.lastPosition as Record<string, unknown> | undefined)?.partId ??
    fallbackPartId;

  if (preferredPartId) {
    const preferred = parts.find((p) => p.partId === preferredPartId);
    if (preferred && (preferred.state === "OPEN" || isChoiceOrGeneratingState(preferred.state))) {
      return preferred.ord ?? null;
    }
  }

  const awaitingOrGen = parts.find((p) => isChoiceOrGeneratingState(p.state));
  const firstOpen = parts.find((p) => p.state === "OPEN");
  if (awaitingOrGen && (!firstOpen || (awaitingOrGen.ord ?? 0) < (firstOpen.ord ?? 0))) {
    return awaitingOrGen.ord ?? null;
  }
  if (firstOpen) return firstOpen.ord ?? null;
  if (awaitingOrGen) return awaitingOrGen.ord ?? null;
  return parts[0]?.ord ?? null;
}

function buildChoiceTitleMap(
  state: AttemptStateResponse | null,
  afterStartChoices: AfterStartChoiceView[],
): Record<number, { name: string }> {
  const map: Record<number, { name: string }> = {};
  if (!state?.choices) return map;

  const choicesRecord = state.choices as Record<string, unknown>;
  for (const part of state.parts ?? []) {
    const ord = part.ord;
    if (typeof ord !== "number") continue;
    const rawEntry = choicesRecord[String(ord)] ?? (part.choice as unknown);
    if (!rawEntry || typeof rawEntry !== "object") continue;
    const optionCode = (rawEntry as Record<string, unknown>).optionCode;
    if (typeof optionCode !== "string") continue;

    const spec = afterStartChoices.find((c) => c.ord === ord || c.partCode === part.partCode);
    const option = spec?.options?.find((opt) => opt.code === optionCode);
    if (option?.name) {
      map[ord] = { name: option.name };
    }
  }
  return map;
}

function findNextPartState(
  parts: AttemptPartStateView[],
  currentOrd: number | null,
): string | null {
  if (currentOrd === null) return null;
  const sorted = [...parts].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0));
  const next = sorted.find((p) => (p.ord ?? 0) > currentOrd);
  return next?.state ?? null;
}

function formatStaticDeadlineRemaining(
  deadlineIso: string | undefined,
  clock: ServerClockAnchor | null,
): number | null {
  if (!deadlineIso) return null;
  const deadlineMs = Date.parse(deadlineIso);
  if (!Number.isFinite(deadlineMs)) return null;
  const baseMs = clock ? clock.serverNowMs : deadlineMs;
  return Math.max(0, deadlineMs - baseMs);
}

function getUnitAttachments(unit: SegmentedQuestionUnit, attemptId: string): AttemptAttachmentView[] {
  const seenAssetIds = new Set<string>();
  const merged: AttemptAttachmentView[] = [];
  const pushList = (list: AttemptAttachmentView[]) => {
    for (const att of list) {
      const assetKey = att.assetId || extractAttemptAssetId(att.url);
      if (assetKey) {
        if (seenAssetIds.has(assetKey)) continue;
        seenAssetIds.add(assetKey);
      }
      merged.push(att);
    }
  };
  pushList(unit.attachments);
  for (const child of unit.childItems) {
    const childAudio = filterAudioAttachments(sanitizeItemAttachments(child.attachments, attemptId));
    pushList(childAudio);
  }
  return merged;
}

function unitHasEssay(unit: SegmentedQuestionUnit): boolean {
  return (
    unit.kitQuestion.body.type === "ESSAY" ||
    unit.childKitQuestions.some((child) => child.body.type === "ESSAY")
  );
}

function isEditableKeyboardTarget(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) return false;
  const tag = target.tagName;
  if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") {
    return true;
  }
  if (target.isContentEditable) return true;
  if (target.closest('[contenteditable="true"], [role="textbox"], [role="combobox"], [role="listbox"]')) {
    return true;
  }
  return false;
}

export function AttemptPlayer({ attemptId, userId, session = null, deps = EMPTY_DEPS }: AttemptPlayerProps) {
  const t = useTranslations("attempt");
  const tPrepare = useTranslations("prepare");
  const locale = useLocale();
  const appNavigate = useAppNavigate();

  const resolvedDeps = useMemo(
    () => ({
      loadAttemptStateFn: deps.loadAttemptStateFn ?? loadAttemptState,
      claimEditSessionFn: deps.claimEditSessionFn ?? claimEditSession,
      sendHeartbeatFn: deps.sendHeartbeatFn ?? sendHeartbeat,
      saveAnswersFn: deps.saveAnswersFn ?? saveAnswers,
      finishPartFn: deps.finishPartFn ?? finishPart,
      submitAttemptFn: deps.submitAttemptFn ?? submitAttempt,
      confirmPartChoiceFn: deps.confirmPartChoiceFn ?? confirmPartChoice,
      retryPartGenerationFn: deps.retryPartGenerationFn ?? retryPartGeneration,
      loadAfterStartChoicesFn: deps.loadAfterStartChoicesFn ?? loadAfterStartChoicesForAttempt,
      loadAttemptSubjectsFn: deps.loadAttemptSubjectsFn ?? loadAttemptSubjectsForAttempt,
      loadDraftsFn: deps.loadDraftsFn ?? loadAttemptDrafts,
      saveItemDraftFn: deps.saveItemDraftFn ?? saveItemDraft,
      deleteItemDraftFn: deps.deleteItemDraftFn ?? deleteItemDraft,
      saveAttemptMetaFn: deps.saveAttemptMetaFn ?? saveAttemptMeta,
      loadAttemptMetaFn: deps.loadAttemptMetaFn ?? loadAttemptMeta,
      clearAttemptDraftsFn: deps.clearAttemptDraftsFn ?? clearAttemptDraftsForAttempt,
      loadAttemptStartContextFn: deps.loadAttemptStartContextFn ?? loadAttemptStartContext,
      saveAttemptStartContextFn: deps.saveAttemptStartContextFn ?? saveAttemptStartContext,
      startAttemptFn: deps.startAttemptFn ?? startAttempt,
      refreshSessionFn: deps.refreshSessionFn ?? refreshSession,
      navigateFn: deps.navigateFn ?? appNavigate,
      createTabLockChannelFn: deps.createTabLockChannelFn,
      audioApi: deps.audioApi,
    }),
    [deps, appNavigate],
  );
  const resolvedDepsRef = useRef(resolvedDeps);
  useEffect(() => {
    resolvedDepsRef.current = resolvedDeps;
  }, [resolvedDeps]);

  const [loadPhase, setLoadPhase] = useState<"loading" | "ready" | "not_found" | "error">("loading");
  const [attemptState, setAttemptState] = useState<AttemptStateResponse | null>(null);
  const [sessionLost, setSessionLost] = useState(false);
  const sessionLostRef = useRef(false);
  const denialStore = useDenialStore();
  const attemptSource = useMemo(() => attemptStateSource(attemptId), [attemptId]);
  const attemptDenial = useDenialState(attemptSource);
  const realtimeHealth = useRealtimeHealth();
  const realtimeHealthRef = useRef(realtimeHealth);
  useEffect(() => {
    realtimeHealthRef.current = realtimeHealth;
  }, [realtimeHealth]);
  const [closedEndReason, setClosedEndReason] = useState<AttemptEndReason | null>(null);
  const [closedFinishedAt, setClosedFinishedAt] = useState<{ attemptId: string; finishedAt: string } | null>(null);
  const [afterStartChoices, setAfterStartChoices] = useState<AfterStartChoiceView[]>([]);
  const [extraChoiceSubjects, setExtraChoiceSubjects] = useState<ChoiceSubjectView[]>([]);
  const [serverClock, setServerClock] = useState<ServerClockAnchor | null>(null);
  const [selectedPartOrd, setSelectedPartOrd] = useState<number | null>(null);
  const [activeTarget, setActiveTarget] = useState<{
    unitIndex: number;
    partId: string | null;
    itemId: string | null;
  }>({ unitIndex: 0, partId: null, itemId: null });
  const [isHeaderCollapsed, setIsHeaderCollapsed] = useState(false);
  const [measuredHeaderHeight, setMeasuredHeaderHeight] = useState(0);
  const [questionBarSlot, setQuestionBarSlot] = useState<HTMLDivElement | null>(null);
  const [answersByItem, setAnswersByItem] = useState<Record<string, ApiAnswerValue | null>>({});
  const [flagsByItem, setFlagsByItem] = useState<Record<string, boolean>>({});
  const [audioSnapshotsByAsset, setAudioSnapshotsByAsset] = useState<
    Record<string, AudioPlaybackSnapshot>
  >({});
  const [audioStopSignal, setAudioStopSignal] = useState(0);
  const [saveStatus, setSaveStatus] = useState<SaveStatusSnapshot>(DEFAULT_SAVE_STATUS);
  const [sessionSnap, setSessionSnap] = useState<EditSessionSnapshot>(INITIAL_EDIT_SESSION_SNAP);
  const [tabRole, setTabRole] = useState<TabLockRole>("acquiring");

  const [choiceStateByPart, setChoiceStateByPart] = useState<
    Record<string, PartChoiceInteractionState>
  >({});
  const [abortRetrying, setAbortRetrying] = useState(false);
  const [abortRetryError, setAbortRetryError] = useState<string | null>(null);
  // Auto-retry runs only for a chain carried from a start/retry click in this tab; without one (reload, lost
  // storage) the waiting screen falls back to the manual retry instead of opening a fresh chain.
  const [carriedRetryChain] = useState(() => readCarriedAutoRetryChain(userId, attemptId));
  useEffect(() => {
    clearCarriedAutoRetryChain(userId, attemptId);
  }, [userId, attemptId]);

  const [finishDialogOpen, setFinishDialogOpen] = useState(false);
  const [finishDialogStatus, setFinishDialogStatus] = useState<
    "idle" | "submitting" | "unconfirmed" | "reconciling"
  >("idle");
  const [submitDialogOpen, setSubmitDialogOpen] = useState(false);
  const [submitDialogStatus, setSubmitDialogStatus] = useState<
    "idle" | "submitting" | "unconfirmed" | "reconciling"
  >("idle");
  const [takeoverPending, setTakeoverPending] = useState(false);

  const [timerTick, setTimerTick] = useState<{ deadlineKey: string; remainingMs: number | null }>({
    deadlineKey: "",
    remainingMs: null,
  });

  const saveQueueRef = useRef<AttemptSaveQueue | null>(null);
  const editSessionRef = useRef<EditSessionController | null>(null);
  const tabLockRef = useRef<AttemptTabLock | null>(null);
  const headerRef = useRef<HTMLElement | null>(null);
  const programmaticScrollUntilRef = useRef(0);
  const cancelScrollRealignRef = useRef<(() => void) | null>(null);
  const pendingRestoreScrollRef = useRef<{ itemId: string; unitIndex: number } | null>(null);
  const activePositionRef = useRef<{ unitIndex: number; partId: string; itemId: string }>({
    unitIndex: 0,
    partId: "",
    itemId: "",
  });
  const choiceIdempotencyRef = useRef<{ key: string; target: string } | null>(null);
  const submitIdempotencyRef = useRef<string | null>(null);
  const expiredHandledDeadlineRef = useRef<string | null>(null);
  const expiredChoiceDeadlineRef = useRef<string | null>(null);
  const tabRoleRef = useRef<TabLockRole>("acquiring");
  const sessionSnapRef = useRef<EditSessionSnapshot>(INITIAL_EDIT_SESSION_SNAP);
  const loadPhaseRef = useRef<"loading" | "ready" | "not_found" | "error">("loading");
  const redirectingForAuthRef = useRef(false);
  const unauthorizedPromiseRef = useRef<Promise<boolean> | null>(null);

  useEffect(() => {
    tabRoleRef.current = tabRole;
  }, [tabRole]);

  useEffect(() => {
    sessionSnapRef.current = sessionSnap;
  }, [sessionSnap]);

  useEffect(() => {
    loadPhaseRef.current = loadPhase;
  }, [loadPhase]);

  const syncMapsFromQueue = useCallback((queue: AttemptSaveQueue | null) => {
    if (!queue) return;
    const { answers, flags } = queue.getSnapshotMaps();
    setAnswersByItem(answers);
    setFlagsByItem(flags);
  }, []);

  const applyFreshServerState = useCallback(
    (nextState: AttemptStateResponse, fallbackPos?: { partId?: string; itemId?: string } | null) => {
      setAttemptState(nextState);
      setServerClock((prev) =>
        prev ? reanchorServerClock(prev, nextState.serverNow) : createServerClockAnchor(nextState.serverNow),
      );

      if (Array.isArray(nextState.audioPlays)) {
        setAudioSnapshotsByAsset((prev) => {
          const maxPlays = nextState.audioPolicy?.maxPlays ?? 2;
          const attemptClosed = nextState.state !== "IN_PROGRESS";
          const partStateById = new Map<string, string | undefined>();
          for (const part of nextState.parts ?? []) {
            if (part.partId) {
              partStateById.set(part.partId, part.state);
            }
          }
          const nextSnapshots: Record<string, AudioPlaybackSnapshot> = attemptClosed
            ? {}
            : { ...prev };
          for (const entry of nextState.audioPlays ?? []) {
            if (!entry.assetId) continue;
            const incoming = toAudioPlaybackSnapshot(entry, maxPlays);
            const prevSnap = prev[entry.assetId];
            const owningPartClosed = entry.partId
              ? partStateById.get(entry.partId) !== "OPEN"
              : false;
            const shouldReplace =
              !prevSnap ||
              attemptClosed ||
              owningPartClosed ||
              incoming.playsUsed > prevSnap.playsUsed ||
              (incoming.playsUsed >= prevSnap.playsUsed &&
                incoming.playId != null &&
                incoming.playId !== prevSnap.playId) ||
              (incoming.playsUsed === prevSnap.playsUsed &&
                incoming.playId === prevSnap.playId &&
                (incoming.state === "ENDED" ||
                  (prevSnap.state !== "ENDED" && incoming.positionMs > prevSnap.positionMs)));
            if (shouldReplace) {
              nextSnapshots[entry.assetId] = incoming;
            }
          }
          return nextSnapshots;
        });
      }

      if (nextState.state === "IN_PROGRESS") {
        setClosedEndReason(null);
        setClosedFinishedAt(null);
      } else if (nextState.state === "ABORTED" || CLOSED_STATES.has(nextState.state)) {
        const inferred = inferAttemptEndReason(nextState);
        if (inferred) {
          setClosedEndReason((prev) => prev ?? inferred);
        }
        void resolvedDepsRef.current.clearAttemptDraftsFn(userId, attemptId);
      }

      setSelectedPartOrd((currentOrd) => {
        const parts = [...(nextState.parts ?? [])].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0));
        if (currentOrd !== null) {
          const existing = parts.find((p) => p.ord === currentOrd);
          if (existing && (existing.state === "OPEN" || isChoiceOrGeneratingState(existing.state))) {
            return currentOrd;
          }
        }
        return resolveInitialPartOrd(nextState, fallbackPos?.partId);
      });

      if (nextState.navigationMode === "FREE") {
        setActiveTarget((prev) => {
          if (prev.itemId || prev.partId) return prev;
          const flattened = buildFlattenedFreeUnits(nextState.parts ?? [], attemptId);
          const first = flattened[0];
          if (!first) return prev;
          return {
            unitIndex: 0,
            partId: first.partId || null,
            itemId: first.unit.leafItems[0]?.itemId ?? first.unit.id ?? null,
          };
        });
      }
    },
    [attemptId, userId],
  );

  const [reloadNonce, setReloadNonce] = useState(0);
  const [restoreScrollNonce, setRestoreScrollNonce] = useState(0);

  const reloadServerState = useCallback(
    async (options?: { restorePosition?: boolean }) => {
      const generation = denialStore.begin(attemptSource);
      let fresh: AttemptStateResponse;
      try {
        fresh = await resolvedDepsRef.current.loadAttemptStateFn(attemptId);
      } catch (error) {
        denialStore.recordError(attemptSource, generation, error);
        throw error;
      }
      const accepted = denialStore.recordSuccess(attemptSource, generation);
      if (!accepted || !denialStore.accepts(attemptSource, generation)) {
        return fresh;
      }
      saveQueueRef.current?.hydrateFromState(fresh);
      syncMapsFromQueue(saveQueueRef.current);
      applyFreshServerState(fresh);
      if (options?.restorePosition && fresh.navigationMode === "FREE") {
        const pos = parseLastPosition(fresh.lastPosition as Record<string, unknown> | undefined);
        if (pos?.itemId || pos?.partId) {
          const flattened = buildFlattenedFreeUnits(fresh.parts ?? [], attemptId);
          const match = findUnitMatchInList(flattened, pos.partId, pos.itemId);
          if (match) {
            const restoredPartId = match.partId || null;
            activePositionRef.current = {
              unitIndex: match.unitIndex,
              partId: match.partId,
              itemId: match.leafItemId ?? "",
            };
            setActiveTarget({
              unitIndex: match.unitIndex,
              partId: restoredPartId,
              itemId: match.leafItemId,
            });
            const firstLeafId = flattened[0]?.unit.leafItems[0]?.itemId;
            if (match.unitIndex > 0 || (match.leafItemId && match.leafItemId !== firstLeafId)) {
              pendingRestoreScrollRef.current = {
                itemId: match.leafItemId ?? "",
                unitIndex: match.unitIndex,
              };
              setRestoreScrollNonce((n) => n + 1);
            }
          }
        }
      }
      return fresh;
    },
    [attemptId, attemptSource, applyFreshServerState, denialStore, syncMapsFromQueue],
  );

  const handleAttemptUnauthorized = useCallback((): Promise<boolean> => {
    if (unauthorizedPromiseRef.current) {
      return unauthorizedPromiseRef.current;
    }

    const run = (async (): Promise<boolean> => {
      try {
        await resolvedDepsRef.current.refreshSessionFn();
        if (loadPhaseRef.current !== "ready") {
          setReloadNonce((n) => n + 1);
        } else {
          await editSessionRef.current?.resumeAfterAuthRefresh();
          if ((saveQueueRef.current?.getDirtyItemIds().length ?? 0) > 0) {
            void saveQueueRef.current?.flushNow();
          }
        }
        return false;
      } catch (refreshError) {
        const status = getErrorStatus(refreshError);
        if (status === null || status >= 500) {
          return false;
        }
        sessionLostRef.current = true;
        setSessionLost(true);
        redirectingForAuthRef.current = true;
        studentPrincipalGuard.reset();
        const currentHref =
          typeof window !== "undefined"
            ? window.location.href
            : `${webUrl()}/attempts/${encodeURIComponent(attemptId)}`;
        resolvedDepsRef.current.navigateFn(buildLoginUrl(webUrl(), currentHref));
        return true;
      } finally {
        unauthorizedPromiseRef.current = null;
      }
    })();

    unauthorizedPromiseRef.current = run;
    return run;
  }, [attemptId]);

  const handleBackgroundReloadError = useCallback(
    (error: unknown) => {
      if (!isSessionLoss(error)) return;
      const status = getErrorStatus(error);
      if (status === 401) {
        void handleAttemptUnauthorized();
        return;
      }
      sessionLostRef.current = true;
      setSessionLost(true);
      resolvedDepsRef.current.navigateFn("/forbidden");
    },
    [handleAttemptUnauthorized],
  );

  const applyFreshServerStateRef = useRef(applyFreshServerState);
  const reloadServerStateRef = useRef(reloadServerState);
  const syncMapsFromQueueRef = useRef(syncMapsFromQueue);
  const handleAttemptUnauthorizedRef = useRef(handleAttemptUnauthorized);

  useEffect(() => {
    applyFreshServerStateRef.current = applyFreshServerState;
    reloadServerStateRef.current = reloadServerState;
    syncMapsFromQueueRef.current = syncMapsFromQueue;
    handleAttemptUnauthorizedRef.current = handleAttemptUnauthorized;
  }, [applyFreshServerState, handleAttemptUnauthorized, reloadServerState, syncMapsFromQueue]);

  // Initial mount: load state, drafts, meta, afterStartChoices, then start queue + edit session + tab lock
  useEffect(() => {
    let cancelled = false;
    const activeDeps = resolvedDepsRef.current;

    const tabLock = new AttemptTabLock({
      userId,
      attemptId,
      createChannel: activeDeps.createTabLockChannelFn,
      onRoleChange: (nextRole) => {
        if (cancelled) return;
        tabRoleRef.current = nextRole;
        setTabRole(nextRole);
        const controller = editSessionRef.current;
        if (!controller) return;
        if (nextRole === "secondary_readonly") {
          setAudioStopSignal((n) => n + 1);
          controller.setReadonlyTab(true);
        } else if (nextRole === "primary_owner") {
          controller.setReadonlyTab(false);
          if (controller.getSnapshot().status === "idle") {
            void controller.claim(false);
          }
        }
      },
    });
    tabLockRef.current = tabLock;

    const editSession = new EditSessionController({
      attemptId,
      userId,
      claimSessionFn: activeDeps.claimEditSessionFn,
      heartbeatFn: activeDeps.sendHeartbeatFn,
      onStatusChange: (snap) => {
        if (cancelled) return;
        sessionSnapRef.current = snap;
        setSessionSnap(snap);
        if (snap.status === "takeover_required") {
          setAudioStopSignal((n) => n + 1);
          setFinishDialogOpen(false);
          setSubmitDialogOpen(false);
        } else if (snap.status === "evicted") {
          setAudioStopSignal((n) => n + 1);
        }
        if (snap.status === "active" && saveQueueRef.current && saveQueueRef.current.getDirtyItemIds().length > 0) {
          void saveQueueRef.current.flushNow();
        }
      },
      onServerNow: (serverNowIso) => {
        if (!cancelled) {
          setServerClock((prev) => reanchorServerClock(prev, serverNowIso));
        }
      },
      onAttemptClosed: (reason) => {
        if (!cancelled) {
          setAudioStopSignal((n) => n + 1);
          if (reason === "TIME_UP") {
            setClosedEndReason("TIME_UP");
          }
          void reloadServerStateRef.current().catch(() => undefined);
        }
      },
      onUnauthorized: () => {
        if (!cancelled) {
          void handleAttemptUnauthorizedRef.current();
        }
      },
    });
    editSessionRef.current = editSession;

    const saveQueue = new AttemptSaveQueue({
      attemptId,
      userId,
      saveAnswersFn: activeDeps.saveAnswersFn,
      loadAttemptStateFn: activeDeps.loadAttemptStateFn,
      draftDeps: {
        saveItemDraft: activeDeps.saveItemDraftFn,
        deleteItemDraft: activeDeps.deleteItemDraftFn,
        saveAttemptMeta: activeDeps.saveAttemptMetaFn,
      },
      getSessionId: () => editSession.getSessionId(),
      isReadOnly: () =>
        tabRoleRef.current === "secondary_readonly" ||
        sessionSnapRef.current.status === "evicted",
      onStatusChange: (snap) => {
        if (!cancelled) setSaveStatus(snap);
      },
      onServerNow: (serverNowIso) => {
        if (!cancelled) {
          setServerClock((prev) => reanchorServerClock(prev, serverNowIso));
        }
      },
      onStateReconciled: (fresh) => {
        if (!cancelled) {
          syncMapsFromQueueRef.current(saveQueue);
          applyFreshServerStateRef.current(fresh);
        }
      },
      onSessionRevoked: () => {
        setAudioStopSignal((n) => n + 1);
        editSession.markEvicted();
      },
      onAttemptOrPartClosed: (reason) => {
        if (!cancelled) {
          setAudioStopSignal((n) => n + 1);
          if (reason === "TIME_UP") {
            setClosedEndReason("TIME_UP");
          }
          void reloadServerStateRef.current().catch(() => undefined);
        }
      },
      onUnauthorized: () => {
        if (!cancelled) {
          void handleAttemptUnauthorizedRef.current();
        }
      },
    });
    saveQueueRef.current = saveQueue;

    const handleOnline = () => {
      void saveQueue.handleOnline();
    };
    const handleOffline = () => {
      saveQueue.handleOffline();
    };
    window.addEventListener("online", handleOnline);
    window.addEventListener("offline", handleOffline);

    async function bootstrap() {
      loadPhaseRef.current = "loading";
      const generation = denialStore.begin(attemptSource);
      try {
        const depsNow = resolvedDepsRef.current;
        const [initialState, drafts, meta] = await Promise.all([
          depsNow.loadAttemptStateFn(attemptId),
          depsNow.loadDraftsFn(userId, attemptId).catch(() => []),
          depsNow.loadAttemptMetaFn(userId, attemptId).catch(() => null),
        ]);
        const accepted = denialStore.recordSuccess(attemptSource, generation);
        if (cancelled) return;
        if (!accepted || !denialStore.accepts(attemptSource, generation)) {
          return;
        }

        applyFreshServerStateRef.current(initialState, meta?.lastPosition);
        loadPhaseRef.current = "ready";
        setLoadPhase("ready");

        if (initialState.state !== "IN_PROGRESS") {
          return;
        }

        saveQueue.hydrateFromState(initialState, drafts);
        syncMapsFromQueueRef.current(saveQueue);

        const parsedServerPos = parseLastPosition(
          initialState.lastPosition as Record<string, unknown> | undefined,
        );
        const preferredPartId = parsedServerPos?.partId ?? meta?.lastPosition?.partId;
        const preferredItemId = parsedServerPos?.itemId ?? meta?.lastPosition?.itemId;
        if (initialState.navigationMode === "FREE") {
          if (preferredItemId || preferredPartId) {
            const flattened = buildFlattenedFreeUnits(initialState.parts ?? [], attemptId);
            const match = findUnitMatchInList(flattened, preferredPartId, preferredItemId);
            if (match) {
              activePositionRef.current = {
                unitIndex: match.unitIndex,
                partId: match.partId,
                itemId: match.leafItemId ?? "",
              };
              setActiveTarget({
                unitIndex: match.unitIndex,
                partId: match.partId || null,
                itemId: match.leafItemId,
              });
              const firstLeafId = flattened[0]?.unit.leafItems[0]?.itemId;
              if (match.unitIndex > 0 || (match.leafItemId && match.leafItemId !== firstLeafId)) {
                pendingRestoreScrollRef.current = {
                  itemId: match.leafItemId ?? "",
                  unitIndex: match.unitIndex,
                };
                setRestoreScrollNonce((n) => n + 1);
              }
            }
          }
        } else {
          const targetPartOrd = resolveInitialPartOrd(initialState, meta?.lastPosition?.partId);
          const targetPart = (initialState.parts ?? []).find((p) => p.ord === targetPartOrd);
          if (targetPart && preferredItemId) {
            const partUnits = buildSegmentedQuestionUnits(
              targetPart.items,
              attemptId,
              targetPart.displaySegments,
            ).map((unit) => ({ unit, partId: targetPart.partId ?? "" }));
            const match = findUnitMatchInList(partUnits, undefined, preferredItemId);
            if (match) {
              activePositionRef.current = {
                unitIndex: match.unitIndex,
                partId: match.partId,
                itemId: match.leafItemId ?? "",
              };
              setActiveTarget({
                unitIndex: match.unitIndex,
                partId: match.partId || null,
                itemId: match.leafItemId,
              });
            }
          }
        }

        const hasChoicePart = (initialState.parts ?? []).some(
          (p) => p.state === "AWAITING_CHOICE" || p.choice,
        );
        if (hasChoicePart) {
          void depsNow
            .loadAfterStartChoicesFn(attemptId, userId)
            .then((choices) => {
              if (!cancelled) setAfterStartChoices(choices);
            })
            .catch(() => undefined);
        }

        const role = tabLock.start();
        tabRoleRef.current = role;
        setTabRole(role);
        if (role === "primary_owner" && editSession.getSnapshot().status === "idle") {
          await editSession.claim(false);
        }
      } catch (error) {
        denialStore.recordError(attemptSource, generation, error);
        if (cancelled) return;
        if (isSessionLoss(error)) {
          const status = getErrorStatus(error);
          if (status === 401) {
            void handleAttemptUnauthorizedRef.current();
          } else {
            sessionLostRef.current = true;
            setSessionLost(true);
            resolvedDepsRef.current.navigateFn("/forbidden");
          }
          return;
        }
        if (error instanceof ApiStatusError && (error.status === 404 || error.code === "ATTEMPT_NOT_FOUND")) {
          loadPhaseRef.current = "not_found";
          setLoadPhase("not_found");
        } else {
          loadPhaseRef.current = "error";
          setLoadPhase("error");
        }
      }
    }

    void bootstrap();

    return () => {
      cancelled = true;
      window.removeEventListener("online", handleOnline);
      window.removeEventListener("offline", handleOffline);
      saveQueue.destroy();
      editSession.destroy();
      tabLock.destroy();
      saveQueueRef.current = null;
      editSessionRef.current = null;
      tabLockRef.current = null;
    };
  }, [attemptId, attemptSource, denialStore, userId, reloadNonce]);

  const parts = useMemo(
    () => [...(attemptState?.parts ?? [])].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0)),
    [attemptState],
  );

  const isFreeMode = attemptState?.navigationMode === "FREE";

  const sequentialActivePart = useMemo(() => {
    if (parts.length === 0) return null;
    return parts.find((p) => p.ord === selectedPartOrd) ?? parts[0] ?? null;
  }, [parts, selectedPartOrd]);

  const choiceTitleMap = useMemo(
    () => buildChoiceTitleMap(attemptState, afterStartChoices),
    [attemptState, afterStartChoices],
  );

  const isSecondaryTab = tabRole === "secondary_readonly";
  const isEvicted = sessionSnap.status === "evicted";
  const isSessionClaimPending =
    tabRole === "acquiring" || sessionSnap.status === "idle" || sessionSnap.status === "claiming";
  const isSessionLocked =
    isSecondaryTab ||
    isEvicted ||
    sessionSnap.status === "takeover_required" ||
    attemptState?.state !== "IN_PROGRESS";

  const showMultiPartSections = isFreeMode && parts.length > 1;

  const renderedParts = useMemo(
    () => (isFreeMode ? parts : sequentialActivePart ? [sequentialActivePart] : []),
    [isFreeMode, parts, sequentialActivePart],
  );

  const rawPartSections = useMemo(() => {
    const rawChoices = attemptState?.choices as Record<string, unknown> | undefined;
    let runningUnitIndex = 0;

    return renderedParts.map((part, idx) => {
      const partOrd = part.ord ?? idx + 1;
      const partId = part.partId ?? "";
      const partLabel = resolvePartDisplayName(part, choiceTitleMap, idx);
      const isChoiceOrGenerating = isChoiceOrGeneratingState(part.state);
      const partReadOnly = isSessionLocked || part.state !== "OPEN";
      const builtUnits = buildSegmentedQuestionUnits(part.items, attemptId, part.displaySegments);
      const startIndex = runningUnitIndex;

      const unitEntries: PlayerUnitEntry[] = builtUnits.map((unit, localIdx) => ({
        unit,
        unitIndex: startIndex + localIdx,
        part,
        partId,
        partOrd,
        partReadOnly,
      }));
      runningUnitIndex += builtUnits.length;

      const hasDisplaySegments = Boolean(part.displaySegments && part.displaySegments.length > 0);
      const rawEntry =
        (part.ord != null ? rawChoices?.[String(part.ord)] : undefined) ?? (part.choice as unknown);
      const choiceSubjects = parseChoiceMap(rawEntry as Record<string, unknown> | undefined)?.subjectCodes;

      const segmentUnitGroups = hasDisplaySegments
        ? groupUnitsByDisplaySegment(builtUnits).map((g) => ({
            ...g,
            units: g.units.map((u) => ({
              unit: u.unit,
              unitIndex: startIndex + u.unitIndex,
            })),
          }))
        : [];

      const rawSubjectGroups = hasDisplaySegments
        ? []
        : groupUnitsBySubject(builtUnits, choiceSubjects).map((g) => ({
            ...g,
            units: g.units.map((u) => ({
              unit: u.unit,
              unitIndex: startIndex + u.unitIndex,
            })),
          }));

      let fromDisplayNo: number | null = null;
      let toDisplayNo: number | null = null;
      let questionCount = 0;
      for (const unit of builtUnits) {
        fromDisplayNo = fromDisplayNo === null ? unit.displayStart : Math.min(fromDisplayNo, unit.displayStart);
        toDisplayNo = toDisplayNo === null ? unit.displayEnd : Math.max(toDisplayNo, unit.displayEnd);
        questionCount += countSegmentedUnitQuestions(unit);
      }

      return {
        part,
        partId,
        partOrd,
        partLabel,
        isChoiceOrGenerating,
        isReadOnly: partReadOnly,
        units: unitEntries,
        hasDisplaySegments,
        segmentUnitGroups,
        rawSubjectGroups,
        fromDisplayNo,
        toDisplayNo,
        questionCount,
      };
    });
  }, [attemptId, attemptState?.choices, choiceTitleMap, isSessionLocked, renderedParts]);

  const choiceSubjectsByCode = useMemo(() => {
    const map = new Map<string, ChoiceSubjectView>();
    for (const choice of afterStartChoices) {
      for (const opt of choice.options ?? []) {
        for (const sub of opt.subjects ?? []) {
          if (sub.code && !map.has(sub.code)) {
            map.set(sub.code, sub);
          }
        }
      }
    }
    for (const sub of extraChoiceSubjects) {
      if (sub.code && !map.has(sub.code)) {
        map.set(sub.code, sub);
      }
    }
    return map;
  }, [afterStartChoices, extraChoiceSubjects]);

  useEffect(() => {
    const allRawSubjectGroups = rawPartSections.flatMap((s) => s.rawSubjectGroups);
    if (allRawSubjectGroups.length === 0) return;
    const missingUnknownSubject = allRawSubjectGroups.some((g) => {
      const upper = g.subjectCode.trim().toUpperCase();
      return !isKnownSubjectCode(upper) && !choiceSubjectsByCode.has(g.subjectCode) && !choiceSubjectsByCode.has(upper);
    });
    if (!missingUnknownSubject) return;

    let active = true;
    void resolvedDepsRef.current
      .loadAttemptSubjectsFn(attemptId, userId)
      .then((subjects) => {
        if (active && subjects.length > 0) {
          setExtraChoiceSubjects(subjects);
        }
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [attemptId, choiceSubjectsByCode, rawPartSections, userId]);

  const { partSections, playerUnits, itemPartIdMap, navSegmentsConfig } = useMemo(() => {
    const resolvedSections: PartSectionModel[] = [];
    const flattenedUnits: PlayerUnitEntry[] = [];
    const partIdByItem = new Map<string, string>();
    const unitGroupCodeByIndex = new Map<number, string>();

    for (const raw of rawPartSections) {
      const subjectUnitGroups: ResolvedSubjectGroup[] = raw.rawSubjectGroups.map((group) => {
        const normalized = group.subjectCode.trim().toUpperCase();
        let subjectName = group.subjectCode;
        let isExamContent = false;

        if (isKnownSubjectCode(normalized)) {
          subjectName = t(`subjects.codes.${normalized}`);
        } else {
          const meta = choiceSubjectsByCode.get(group.subjectCode) ?? choiceSubjectsByCode.get(normalized);
          if (meta) {
            subjectName = pickName({ nameVi: meta.nameVi, nameEn: meta.nameEn }, locale) || group.subjectCode;
            isExamContent = locale.startsWith("en") && Boolean(meta.nameVi) && !Boolean(meta.nameEn);
          }
        }

        return {
          ...group,
          subjectName,
          headingTitle: isExamContent ? subjectName : t("subjects.heading", { name: subjectName }),
          isExamContent,
        };
      });

      const section: PartSectionModel = {
        part: raw.part,
        partId: raw.partId,
        partOrd: raw.partOrd,
        partLabel: raw.partLabel,
        isChoiceOrGenerating: raw.isChoiceOrGenerating,
        isReadOnly: raw.isReadOnly,
        units: raw.units,
        hasDisplaySegments: raw.hasDisplaySegments,
        segmentUnitGroups: raw.segmentUnitGroups,
        subjectUnitGroups,
        fromDisplayNo: raw.fromDisplayNo,
        toDisplayNo: raw.toDisplayNo,
        questionCount: raw.questionCount,
      };
      resolvedSections.push(section);

      for (const entry of raw.units) {
        flattenedUnits.push(entry);
        if (entry.partId) {
          partIdByItem.set(entry.unit.id, entry.partId);
          for (const leaf of entry.unit.leafItems) {
            if (leaf.itemId) {
              partIdByItem.set(leaf.itemId, entry.partId);
            }
          }
        }
      }
    }

    let navConfig: {
      segments?: AttemptDisplaySegmentView[];
      segmentsAreExamContent: boolean;
      examContentSegmentCodes?: ReadonlySet<string>;
    };

    if (!showMultiPartSections) {
      const only = resolvedSections[0];
      if (only?.hasDisplaySegments) {
        navConfig = {
          segments: only.part.displaySegments,
          segmentsAreExamContent: true,
        };
      } else if (only && only.subjectUnitGroups.length > 0) {
        const examContentCodes = new Set<string>();
        const synthesized: AttemptDisplaySegmentView[] = only.subjectUnitGroups.map((group, idx) => {
          const code = `${group.subjectCode}-${idx}`;
          if (group.isExamContent) {
            examContentCodes.add(code);
          }
          return {
            code,
            name: group.subjectName,
            fromPosition: group.fromDisplayNo,
            toPosition: group.toDisplayNo,
          };
        });
        navConfig = {
          segments: synthesized,
          segmentsAreExamContent: false,
          examContentSegmentCodes: examContentCodes,
        };
      } else {
        navConfig = { segments: undefined, segmentsAreExamContent: true };
      }
    } else {
      const synthesized: AttemptDisplaySegmentView[] = [];
      const examContentCodes = new Set<string>();
      const partsWithDisplaySegmentsCount = resolvedSections.filter(
        (s) => s.units.length > 0 && s.hasDisplaySegments,
      ).length;

      for (const section of resolvedSections) {
        if (section.units.length === 0) continue;

        if (section.hasDisplaySegments) {
          section.segmentUnitGroups.forEach((segGroup, sIdx) => {
            const code = `part-${section.partOrd}::seg-${sIdx}`;
            const segTitle = segGroup.segment
              ? segGroup.segment.name || segGroup.segment.code || section.partLabel
              : section.partLabel;
            const name =
              partsWithDisplaySegmentsCount > 1 && segGroup.segment
                ? `${section.partLabel} · ${segTitle}`
                : segTitle;
            examContentCodes.add(code);
            let minPos: number | undefined;
            let maxPos: number | undefined;
            for (const { unit, unitIndex: uIdx } of segGroup.units) {
              unitGroupCodeByIndex.set(uIdx, code);
              minPos = minPos === undefined ? unit.displayStart : Math.min(minPos, unit.displayStart);
              maxPos = maxPos === undefined ? unit.displayEnd : Math.max(maxPos, unit.displayEnd);
            }
            synthesized.push({
              code,
              name,
              fromPosition: minPos,
              toPosition: maxPos,
            });
          });
        } else if (section.subjectUnitGroups.length > 0) {
          section.subjectUnitGroups.forEach((subjGroup, sIdx) => {
            const code = `part-${section.partOrd}::subj-${sIdx}`;
            if (subjGroup.isExamContent) {
              examContentCodes.add(code);
            }
            for (const { unitIndex: uIdx } of subjGroup.units) {
              unitGroupCodeByIndex.set(uIdx, code);
            }
            synthesized.push({
              code,
              name: subjGroup.subjectName,
              fromPosition: subjGroup.fromDisplayNo,
              toPosition: subjGroup.toDisplayNo,
            });
          });
        } else {
          const code = `part-${section.partOrd}`;
          examContentCodes.add(code);
          for (const entry of section.units) {
            unitGroupCodeByIndex.set(entry.unitIndex, code);
          }
          synthesized.push({
            code,
            name: section.partLabel,
            fromPosition: section.fromDisplayNo ?? undefined,
            toPosition: section.toDisplayNo ?? undefined,
          });
        }
      }

      navConfig =
        synthesized.length > 0
          ? {
              segments: synthesized,
              segmentsAreExamContent: false,
              examContentSegmentCodes: examContentCodes,
            }
          : { segments: undefined, segmentsAreExamContent: true };
    }

    const enrichedUnits =
      unitGroupCodeByIndex.size > 0
        ? flattenedUnits.map((entry) => ({
            ...entry,
            navGroupCode: unitGroupCodeByIndex.get(entry.unitIndex),
          }))
        : flattenedUnits;

    return {
      partSections: resolvedSections,
      playerUnits: enrichedUnits,
      itemPartIdMap: partIdByItem,
      navSegmentsConfig: navConfig,
    };
  }, [choiceSubjectsByCode, locale, rawPartSections, showMultiPartSections, t]);

  // Giữ danh tính câu đang xem theo itemId/partId để khi phần phía trước sinh xong chèn thêm câu
  // không làm lệch câu hiện hành hay đích phím tắt.
  const resolvedActive = useMemo(() => {
    if (playerUnits.length === 0) {
      return { unitIndex: 0, entry: null as PlayerUnitEntry | null, leafItemId: "" };
    }

    if (activeTarget.itemId || activeTarget.partId) {
      const matched = findUnitMatchInList(
        playerUnits,
        activeTarget.partId ?? undefined,
        activeTarget.itemId ?? undefined,
      );
      if (matched) {
        const entry = playerUnits[matched.unitIndex]!;
        const leafItemId =
          matched.leafItemId ?? entry.unit.leafItems[0]?.itemId ?? entry.unit.id;
        return { unitIndex: matched.unitIndex, entry, leafItemId };
      }
      if (activeTarget.partId) {
        const firstEntry = playerUnits[0]!;
        return {
          unitIndex: 0,
          entry: firstEntry,
          leafItemId: firstEntry.unit.leafItems[0]?.itemId ?? firstEntry.unit.id,
        };
      }
    }

    const fallbackIndex = Math.max(0, Math.min(activeTarget.unitIndex, playerUnits.length - 1));
    const entry = playerUnits[fallbackIndex] ?? null;
    const leafItemId = entry ? (entry.unit.leafItems[0]?.itemId ?? entry.unit.id) : "";
    return { unitIndex: fallbackIndex, entry, leafItemId };
  }, [activeTarget.itemId, activeTarget.partId, activeTarget.unitIndex, playerUnits]);

  const safeUnitIndex = resolvedActive.unitIndex;
  const activeUnitEntry = resolvedActive.entry;
  const activeUnit = activeUnitEntry?.unit ?? null;
  const activeLeafItemId = resolvedActive.leafItemId;

  useEffect(() => {
    if (!activeUnitEntry || !activeLeafItemId) {
      activePositionRef.current = { unitIndex: 0, partId: "", itemId: "" };
      return;
    }
    activePositionRef.current = {
      unitIndex: safeUnitIndex,
      partId: activeUnitEntry.partId,
      itemId: activeLeafItemId,
    };
  }, [activeLeafItemId, activeUnitEntry, safeUnitIndex]);

  const activePart = useMemo(() => {
    if (!isFreeMode) return sequentialActivePart;
    if (activeUnitEntry) return activeUnitEntry.part;
    return (
      parts.find((p) => isChoiceOrGeneratingState(p.state)) ??
      parts.find((p) => p.state === "OPEN") ??
      parts[0] ??
      null
    );
  }, [activeUnitEntry, isFreeMode, parts, sequentialActivePart]);

  const activePartId = activePart?.partId;

  // Sang phần khác ở chế độ SEQUENTIAL (hoàn thành phần, chuyển tiếp tự động) thì về câu đầu của phần mới;
  // không áp cho chế độ FREE một màn hình vì cuộn tự nhiên qua các phần.
  const previousPartIdRef = useRef<string | undefined>(undefined);
  useEffect(() => {
    const previous = previousPartIdRef.current;
    previousPartIdRef.current = activePartId;
    if (isFreeMode || !previous || !activePartId || previous === activePartId) return;
    programmaticScrollUntilRef.current = Date.now() + 450;
    const frame = window.requestAnimationFrame(() => {
      const first = document.getElementById("attempt-unit-0");
      if (first && typeof first.scrollIntoView === "function") first.scrollIntoView({ block: "start", behavior: "auto" });
      else window.scrollTo({ top: 0, behavior: "auto" });
    });
    return () => window.cancelAnimationFrame(frame);
  }, [activePartId, isFreeMode]);

  const handleReconcileFinishPart = useCallback(async () => {
    setFinishDialogStatus("reconciling");
    try {
      const fresh = await reloadServerState();
      const targetPart = (fresh.parts ?? []).find((p) => p.partId === activePartId);
      if (!targetPart || targetPart.state !== "OPEN" || fresh.state !== "IN_PROGRESS") {
        setActiveTarget({ unitIndex: 0, partId: null, itemId: null });
        setFinishDialogOpen(false);
        setFinishDialogStatus("idle");
      } else {
        setFinishDialogStatus("idle");
      }
      if (fresh.state === "IN_PROGRESS") {
        void saveQueueRef.current?.flushNow();
      }
    } catch (error) {
      if (error instanceof ApiStatusError && error.status === 401) {
        await handleAttemptUnauthorized();
        if (!redirectingForAuthRef.current) {
          setFinishDialogStatus("unconfirmed");
        }
        return;
      }
      setFinishDialogStatus("unconfirmed");
    }
  }, [activePartId, handleAttemptUnauthorized, reloadServerState]);

  const handleReconcileSubmit = useCallback(async () => {
    setSubmitDialogStatus("reconciling");
    try {
      const fresh = await reloadServerState();
      if (fresh.state !== "IN_PROGRESS") {
        await resolvedDepsRef.current.clearAttemptDraftsFn(userId, attemptId).catch(() => undefined);
        setSubmitDialogOpen(false);
        setSubmitDialogStatus("idle");
      } else {
        setSubmitDialogStatus("idle");
        void saveQueueRef.current?.flushNow();
      }
    } catch (error) {
      if (error instanceof ApiStatusError && error.status === 401) {
        await handleAttemptUnauthorized();
        if (!redirectingForAuthRef.current) {
          setSubmitDialogStatus("unconfirmed");
        }
        return;
      }
      setSubmitDialogStatus("unconfirmed");
    }
  }, [attemptId, handleAttemptUnauthorized, reloadServerState, userId]);

  useEffect(() => {
    const finishUnconfirmed = finishDialogOpen && finishDialogStatus === "unconfirmed";
    const submitUnconfirmed = submitDialogOpen && submitDialogStatus === "unconfirmed";
    if (!finishUnconfirmed && !submitUnconfirmed) return;

    const onOnline = () => {
      if (finishUnconfirmed) {
        void handleReconcileFinishPart();
      }
      if (submitUnconfirmed) {
        void handleReconcileSubmit();
      }
    };

    window.addEventListener("online", onOnline);
    return () => window.removeEventListener("online", onOnline);
  }, [
    finishDialogOpen,
    finishDialogStatus,
    handleReconcileFinishPart,
    handleReconcileSubmit,
    submitDialogOpen,
    submitDialogStatus,
  ]);

  const hasAwaitingChoicePart = isFreeMode
    ? parts.some((p) => p.state === "AWAITING_CHOICE")
    : activePart?.state === "AWAITING_CHOICE";

  useEffect(() => {
    if (
      attemptState?.state === "IN_PROGRESS" &&
      hasAwaitingChoicePart &&
      afterStartChoices.length === 0
    ) {
      let active = true;
      void resolvedDepsRef.current
        .loadAfterStartChoicesFn(attemptId, userId)
        .then((choices) => {
          if (active && choices.length > 0) setAfterStartChoices(choices);
        })
        .catch(() => undefined);
      return () => {
        active = false;
      };
    }
  }, [afterStartChoices.length, attemptId, attemptState?.state, hasAwaitingChoicePart, userId]);

  const hasGeneratingPart = isFreeMode
    ? parts.some((p) => p.state === "GENERATING")
    : activePart?.state === "GENERATING";

  const generatingPollMs = useRealtimeInterval(1500);
  const canPollGenerating =
    attemptState?.state === "IN_PROGRESS" && hasGeneratingPart && !sessionLost;

  useEffect(() => {
    if (!canPollGenerating || generatingPollMs === false) return;
    const interval = window.setInterval(() => {
      if (sessionLostRef.current) return;
      void reloadServerStateRef.current().catch(handleBackgroundReloadError);
    }, generatingPollMs);
    return () => window.clearInterval(interval);
  }, [canPollGenerating, generatingPollMs, handleBackgroundReloadError]);

  const triggerBackgroundReload = useCallback(() => {
    if (sessionLostRef.current) return;
    void reloadServerStateRef.current().catch(handleBackgroundReloadError);
  }, [handleBackgroundReloadError]);

  useRealtimeSync("attempt", attemptId, triggerBackgroundReload, canPollGenerating);
  useRealtimeFallbackRefetch(canPollGenerating, triggerBackgroundReload);

  const activeDeadlineIso =
    attemptState?.timing === "SHARED" ? attemptState.deadlineAt : activePart?.deadlineAt;
  const clockAnchorKey = serverClock ? `${serverClock.serverNowMs}:${serverClock.perfNowMs}` : "none";
  const timerKey = `${activeDeadlineIso ?? ""}:${clockAnchorKey}`;

  useEffect(() => {
    if (attemptState?.state !== "IN_PROGRESS" || !activeDeadlineIso || !serverClock) return;
    if (activePart?.state !== "OPEN" && attemptState.timing !== "SHARED") return;

    const updateTick = () => {
      const nextMs = getRemainingMs(activeDeadlineIso, serverClock);
      setTimerTick({ deadlineKey: timerKey, remainingMs: nextMs });
      if (nextMs !== null && nextMs <= 0 && expiredHandledDeadlineRef.current !== activeDeadlineIso) {
        expiredHandledDeadlineRef.current = activeDeadlineIso;
        setAudioStopSignal((n) => n + 1);
        setClosedEndReason((prev) => prev ?? "TIME_UP");
        window.setTimeout(() => {
          void reloadServerStateRef.current().catch(() => undefined);
        }, 500);
      }
    };

    const initTimer = window.setTimeout(updateTick, 0);
    const interval = window.setInterval(updateTick, 1000);
    return () => {
      window.clearTimeout(initTimer);
      window.clearInterval(interval);
    };
  }, [activeDeadlineIso, activePart?.state, attemptState?.state, attemptState?.timing, serverClock, timerKey]);

  const awaitingChoiceDeadlineIso = useMemo(() => {
    if (attemptState?.state !== "IN_PROGRESS") return undefined;
    if (!isFreeMode) {
      return activePart?.state === "AWAITING_CHOICE" ? activePart.choiceDeadlineAt : undefined;
    }
    const awaiting = parts.find((p) => p.state === "AWAITING_CHOICE" && Boolean(p.choiceDeadlineAt));
    return awaiting?.choiceDeadlineAt;
  }, [activePart?.choiceDeadlineAt, activePart?.state, attemptState?.state, isFreeMode, parts]);

  const hasServerClock = serverClock !== null;
  const serverClockRef = useRef(serverClock);
  useEffect(() => {
    serverClockRef.current = serverClock;
  }, [serverClock]);

  const [choiceDeadlineReachedForIso, setChoiceDeadlineReachedForIso] = useState<string | null>(null);
  const choiceDeadlineReached = Boolean(
    awaitingChoiceDeadlineIso &&
      hasServerClock &&
      !sessionLost &&
      choiceDeadlineReachedForIso === awaitingChoiceDeadlineIso,
  );

  const rescheduleChoicePollRef = useRef<() => void>(() => {});

  useEffect(() => {
    if (!awaitingChoiceDeadlineIso || !hasServerClock || sessionLost) {
      return;
    }
    let pollTimeout: number | undefined;
    let pollScheduledDelayMs: number | null = null;
    let cancelled = false;

    const clearPollTimeout = () => {
      if (pollTimeout !== undefined) {
        window.clearTimeout(pollTimeout);
        pollTimeout = undefined;
      }
      pollScheduledDelayMs = null;
    };

    const scheduleReload = (delayMs: number, force = false) => {
      if (cancelled || sessionLostRef.current) return;
      if (pollTimeout !== undefined) {
        if (!force && (pollScheduledDelayMs === null || delayMs >= pollScheduledDelayMs)) {
          return;
        }
        clearPollTimeout();
      }
      pollScheduledDelayMs = delayMs;
      pollTimeout = window.setTimeout(() => {
        pollTimeout = undefined;
        pollScheduledDelayMs = null;
        if (cancelled || sessionLostRef.current) return;
        void reloadServerStateRef.current().catch(handleBackgroundReloadError);
      }, delayMs);
    };

    const checkChoiceDeadline = () => {
      const clock = serverClockRef.current;
      if (!clock || sessionLostRef.current) return;
      const remaining = getRemainingMs(awaitingChoiceDeadlineIso, clock);
      if (remaining !== null && remaining <= 0) {
        setChoiceDeadlineReachedForIso(awaitingChoiceDeadlineIso);
        if (expiredChoiceDeadlineRef.current !== awaitingChoiceDeadlineIso) {
          expiredChoiceDeadlineRef.current = awaitingChoiceDeadlineIso;
          setClosedEndReason((prev) => prev ?? "CHOICE_TIMEOUT");
          scheduleReload(500);
        } else {
          const repeatDelay = effectiveInterval(2000, realtimeHealthRef.current);
          scheduleReload(repeatDelay);
        }
      }
    };

    rescheduleChoicePollRef.current = () => {
      if (cancelled || sessionLostRef.current) return;
      if (expiredChoiceDeadlineRef.current !== awaitingChoiceDeadlineIso) return;
      const repeatDelay = effectiveInterval(2000, realtimeHealthRef.current);
      scheduleReload(repeatDelay, true);
    };

    const initTimer = window.setTimeout(checkChoiceDeadline, 0);
    const interval = window.setInterval(checkChoiceDeadline, 1000);
    return () => {
      cancelled = true;
      rescheduleChoicePollRef.current = () => {};
      window.clearTimeout(initTimer);
      window.clearInterval(interval);
      clearPollTimeout();
    };
  }, [awaitingChoiceDeadlineIso, handleBackgroundReloadError, hasServerClock, sessionLost]);

  const prevChoiceHealthKindRef = useRef(realtimeHealth.kind);
  useEffect(() => {
    const prevKind = prevChoiceHealthKindRef.current;
    prevChoiceHealthKindRef.current = realtimeHealth.kind;
    if (prevKind === "healthy" && realtimeHealth.kind !== "healthy") {
      rescheduleChoicePollRef.current();
    }
  }, [realtimeHealth.kind]);

  const canSyncChoiceDeadline = Boolean(
    awaitingChoiceDeadlineIso && hasServerClock && choiceDeadlineReached && !sessionLost,
  );
  useRealtimeSync("attempt", attemptId, triggerBackgroundReload, canSyncChoiceDeadline);
  useRealtimeFallbackRefetch(canSyncChoiceDeadline, triggerBackgroundReload);

  const maxAudioPlays = attemptState?.audioPolicy?.maxPlays ?? 2;

  const unitAttachmentsByIndex = useMemo(
    () => playerUnits.map(({ unit }) => getUnitAttachments(unit, attemptId)),
    [attemptId, playerUnits],
  );

  const activeSessionId = sessionSnap.sessionId ?? null;
  const audioAdaptersByAsset = useMemo(() => {
    const map: Record<string, AudioPlayAdapter> = {};
    for (const unitAttachments of unitAttachmentsByIndex) {
      for (const att of unitAttachments) {
        if (!isAudioMime(att.mime)) continue;
        const assetId = att.assetId || extractAttemptAssetId(att.url);
        if (assetId && !map[assetId]) {
          map[assetId] = createAttemptAudioAdapter({
            attemptId,
            assetId,
            maxPlays: maxAudioPlays,
            getSessionId: () => activeSessionId,
            reloadAttemptState: () => resolvedDeps.loadAttemptStateFn(attemptId),
            audioApi: resolvedDeps.audioApi,
          });
        }
      }
    }
    return map;
  }, [activeSessionId, attemptId, maxAudioPlays, resolvedDeps, unitAttachmentsByIndex]);

  const hasAnyOpenPart = parts.some((p) => p.state === "OPEN");
  const isReadOnly = isFreeMode
    ? isSessionLocked || !hasAnyOpenPart
    : isSessionLocked || activePart?.state !== "OPEN";
  const activeUnitReadOnly = activeUnitEntry ? activeUnitEntry.partReadOnly : isReadOnly;

  useEffect(() => {
    if (loadPhase !== "ready") return;
    const el = headerRef.current;
    if (!el) return;

    const measure = () => {
      const nextHeight = Math.ceil(el.getBoundingClientRect().height);
      if (nextHeight > 0) {
        setMeasuredHeaderHeight((prev) => (prev === nextHeight ? prev : nextHeight));
      }
    };

    measure();
    if (typeof ResizeObserver === "undefined") return;
    const observer = new ResizeObserver(() => measure());
    observer.observe(el);
    return () => observer.disconnect();
  }, [isFreeMode, isHeaderCollapsed, isSecondaryTab, loadPhase, saveStatus.isOnline]);

  const dirtySet = useMemo(() => new Set(saveStatus.dirtyItemIds), [saveStatus.dirtyItemIds]);

  const getAnswer = useCallback(
    (itemId: string): ApiAnswerValue | null => answersByItem[itemId] ?? null,
    [answersByItem],
  );

  const getFlagged = useCallback(
    (itemId: string): boolean => Boolean(flagsByItem[itemId]),
    [flagsByItem],
  );

  const itemPartIdMapRef = useRef(itemPartIdMap);
  useEffect(() => {
    itemPartIdMapRef.current = itemPartIdMap;
  }, [itemPartIdMap]);

  const flagsByItemRef = useRef(flagsByItem);
  useEffect(() => {
    flagsByItemRef.current = flagsByItem;
  }, [flagsByItem]);

  const recordAnswerUpdate = useCallback(
    (
      itemId: string,
      qType: NonNullable<AttemptItemView["questionType"]>,
      apiAns: ApiAnswerValue | null,
      explicitPartId?: string,
    ) => {
      setAnswersByItem((prev) => ({ ...prev, [itemId]: apiAns }));
      const resolvedPartId = explicitPartId || itemPartIdMapRef.current.get(itemId) || "";
      saveQueueRef.current?.recordAnswerChange(itemId, qType, apiAns, resolvedPartId);
    },
    [],
  );

  const toggleItemFlag = useCallback((itemId: string) => {
    const nextFlagged = !Boolean(flagsByItemRef.current[itemId]);
    flagsByItemRef.current = { ...flagsByItemRef.current, [itemId]: nextFlagged };
    setFlagsByItem((prev) => ({ ...prev, [itemId]: nextFlagged }));
    saveQueueRef.current?.recordFlagChange(itemId, nextFlagged);
  }, []);

  const handleAudioStateChange = useCallback((assetId: string, snap: AudioPlaybackSnapshot) => {
    setAudioSnapshotsByAsset((prev) => ({
      ...prev,
      [assetId]: snap,
    }));
  }, []);

  const handleAudioClosed = useCallback((reason: AudioClosedReason) => {
    if (reason === "TIME_UP") {
      setClosedEndReason("TIME_UP");
    }
    void reloadServerStateRef.current().catch(() => undefined);
  }, []);

  const handleAudioSessionRevoked = useCallback(() => {
    setAudioStopSignal((n) => n + 1);
    editSessionRef.current?.markEvicted();
  }, []);

  const handleAudioUnauthorized = useCallback(() => {
    void handleAttemptUnauthorizedRef.current();
  }, []);

  const navItems: QuestionNavItem[] = useMemo(() => {
    const items: QuestionNavItem[] = [];
    for (const entry of playerUnits) {
      const { unit, unitIndex: uIdx, partId, navGroupCode } = entry;
      for (const leaf of unit.leafItems) {
        const id = leaf.itemId ?? "";
        if (!id) continue;
        const ans = getAnswer(id);
        items.push({
          itemId: id,
          partId,
          groupCode: navGroupCode,
          displayNo: leaf.displayNo ?? uIdx + 1,
          unitIndex: uIdx,
          completion: classifyItemCompletion(leaf, ans),
          flagged: getFlagged(id),
          unsaved: dirtySet.has(id),
          isCurrent: id === activeLeafItemId,
        });
      }
    }
    return items;
  }, [activeLeafItemId, dirtySet, getAnswer, getFlagged, playerUnits]);

  const currentNavPosition = useMemo(() => {
    if (navItems.length === 0) return 1;
    const currentIdx = navItems.findIndex((item) => item.isCurrent);
    if (currentIdx >= 0) return currentIdx + 1;
    const unitIdx = navItems.findIndex((item) => item.unitIndex === safeUnitIndex);
    return unitIdx >= 0 ? unitIdx + 1 : 1;
  }, [navItems, safeUnitIndex]);

  const scrollQuestionItemIntoView = useCallback(
    (itemId: string, fallbackUnitIndex: number, behaviorOverride?: ScrollBehavior) => {
      if (typeof document === "undefined") return;
      cancelScrollRealignRef.current?.();
      cancelScrollRealignRef.current = null;

      const resolveTarget = (): HTMLElement | null => {
        const headingEl = itemId ? document.getElementById(`${itemId}-title`) : null;
        const sectionEl = headingEl?.closest("section") ?? headingEl;
        const unitEl = document.getElementById(`attempt-unit-${fallbackUnitIndex}`);
        return (sectionEl ?? unitEl) as HTMLElement | null;
      };

      const targetEl = resolveTarget();
      if (!targetEl || typeof targetEl.scrollIntoView !== "function") return;

      const reduceMotion =
        typeof window !== "undefined" &&
        window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
      const initialBehavior = behaviorOverride ?? (reduceMotion ? "auto" : "smooth");
      targetEl.scrollIntoView({
        behavior: initialBehavior,
        block: "start",
      });

      if (typeof window === "undefined") return;

      // Khi nhảy qua nhiều thẻ dùng content-visibility: auto (unitIndex >= 10, UNI-3249),
      // các thẻ trung gian nở ra theo chiều cao thật trong lúc cuộn khiến câu đích bị đẩy
      // xuống dưới anchorY. Căn lại tối đa 2 nhịp sau khi cuộn dừng để câu đích nằm đúng đầu khung.
      let remainingPasses = 2;
      let idleTimer: number | null = null;
      let maxTimer: number | null = null;

      const cleanup = () => {
        if (idleTimer !== null) {
          window.clearTimeout(idleTimer);
          idleTimer = null;
        }
        if (maxTimer !== null) {
          window.clearTimeout(maxTimer);
          maxTimer = null;
        }
        window.removeEventListener("scroll", onScrollActivity);
        window.removeEventListener("scrollend", onScrollEnd);
        window.removeEventListener("wheel", cleanup);
        window.removeEventListener("touchstart", cleanup);
        window.removeEventListener("pointerdown", cleanup);
        if (cancelScrollRealignRef.current === cleanup) {
          cancelScrollRealignRef.current = null;
        }
      };

      const realignIfDrifted = () => {
        if (idleTimer !== null) {
          window.clearTimeout(idleTimer);
          idleTimer = null;
        }
        const el = resolveTarget();
        if (!el) {
          cleanup();
          return;
        }
        const rect = el.getBoundingClientRect();
        if (rect.width === 0 && rect.height === 0) {
          cleanup();
          return;
        }
        const headerRect = headerRef.current?.getBoundingClientRect();
        const headerBottom = headerRect && headerRect.height > 0 ? headerRect.bottom : 84;
        const anchorY = headerBottom + 32;
        const drifted = rect.top > anchorY - 4 || rect.top < headerBottom;
        if (!drifted || remainingPasses <= 0) {
          cleanup();
          return;
        }
        remainingPasses -= 1;
        programmaticScrollUntilRef.current = Date.now() + 450;
        el.scrollIntoView({ behavior: "auto", block: "start" });
        if (remainingPasses <= 0) {
          cleanup();
          return;
        }
        idleTimer = window.setTimeout(realignIfDrifted, 120);
      };

      const onScrollActivity = () => {
        programmaticScrollUntilRef.current = Math.max(
          programmaticScrollUntilRef.current,
          Date.now() + 250,
        );
        if (idleTimer !== null) {
          window.clearTimeout(idleTimer);
        }
        idleTimer = window.setTimeout(realignIfDrifted, 140);
      };

      const onScrollEnd = () => {
        realignIfDrifted();
      };

      cancelScrollRealignRef.current = cleanup;
      window.addEventListener("scroll", onScrollActivity, { passive: true });
      window.addEventListener("scrollend", onScrollEnd, { passive: true });
      window.addEventListener("wheel", cleanup, { passive: true });
      window.addEventListener("touchstart", cleanup, { passive: true });
      window.addEventListener("pointerdown", cleanup, { passive: true });
      idleTimer = window.setTimeout(realignIfDrifted, initialBehavior === "smooth" ? 300 : 120);
      maxTimer = window.setTimeout(cleanup, 2500);
    },
    [],
  );

  useEffect(() => () => cancelScrollRealignRef.current?.(), []);

  // Khôi phục cuộn tới đúng câu đã lưu sau khi tải lại / tiếp quản phiên ở chế độ FREE.
  useEffect(() => {
    const pending = pendingRestoreScrollRef.current;
    if (!pending || loadPhase !== "ready" || playerUnits.length === 0) return;
    pendingRestoreScrollRef.current = null;
    programmaticScrollUntilRef.current = Date.now() + 450;
    const frame = window.requestAnimationFrame(() => {
      scrollQuestionItemIntoView(pending.itemId, pending.unitIndex, "auto");
    });
    return () => window.cancelAnimationFrame(frame);
  }, [loadPhase, playerUnits.length, restoreScrollNonce, scrollQuestionItemIntoView]);

  const goToUnit = useCallback(
    (nextIndex: number) => {
      if (playerUnits.length === 0) return;
      const clamped = Math.max(0, Math.min(nextIndex, playerUnits.length - 1));
      const targetEntry = playerUnits[clamped];
      const itemId = targetEntry?.unit.leafItems[0]?.itemId ?? targetEntry?.unit.id;
      const partId = targetEntry?.partId || activePart?.partId || "";
      programmaticScrollUntilRef.current = Date.now() + 900;
      activePositionRef.current = {
        unitIndex: clamped,
        partId,
        itemId: itemId ?? "",
      };
      setActiveTarget({
        unitIndex: clamped,
        partId: partId || null,
        itemId: itemId ?? null,
      });
      if (partId && itemId) {
        saveQueueRef.current?.setPosition({ partId, itemId }, true);
      }
      scrollQuestionItemIntoView(itemId ?? "", clamped);
    },
    [activePart?.partId, playerUnits, scrollQuestionItemIntoView],
  );

  const handleSelectUnitFallback = useCallback(
    (nextUnitIdx: number) => {
      const entry = playerUnits[nextUnitIdx];
      const itemId = entry?.unit.leafItems[0]?.itemId ?? entry?.unit.id ?? null;
      const partId = entry?.partId || null;
      setActiveTarget({ unitIndex: nextUnitIdx, partId, itemId });
    },
    [playerUnits],
  );

  const handleSelectNavItem = useCallback(
    (item: QuestionNavItem) => {
      const partId = item.partId || playerUnits[item.unitIndex]?.partId || activePart?.partId || "";
      programmaticScrollUntilRef.current = Date.now() + 900;
      activePositionRef.current = {
        unitIndex: item.unitIndex,
        partId,
        itemId: item.itemId,
      };
      setActiveTarget({
        unitIndex: item.unitIndex,
        partId: partId || null,
        itemId: item.itemId,
      });
      if (partId && item.itemId) {
        saveQueueRef.current?.setPosition({ partId, itemId: item.itemId }, true);
      }
      scrollQuestionItemIntoView(item.itemId, item.unitIndex);
    },
    [activePart?.partId, playerUnits, scrollQuestionItemIntoView],
  );

  // Passive scroll listener to update active question ("Đang xem") while scrolling continuously
  useEffect(() => {
    if (
      typeof window === "undefined" ||
      attemptState?.state !== "IN_PROGRESS" ||
      (!isFreeMode && activePart?.state !== "OPEN") ||
      playerUnits.length === 0
    ) {
      return;
    }

    let rafId: number | null = null;

    const updateActiveOnScroll = () => {
      rafId = null;
      if (
        pendingRestoreScrollRef.current !== null ||
        Date.now() < programmaticScrollUntilRef.current
      ) {
        return;
      }

      const headerBottom = headerRef.current?.getBoundingClientRect().bottom ?? 84;
      const anchorY = headerBottom + 32;

      let chosenUnitIdx: number | null = null;
      let chosenLeafId: string | null = null;
      let hasMeasurableRects = false;

      outer: for (let uIdx = 0; uIdx < playerUnits.length; uIdx++) {
        const unit = playerUnits[uIdx]!.unit;
        for (const leaf of unit.leafItems) {
          const leafId = leaf.itemId ?? "";
          const headingEl = leafId ? document.getElementById(`${leafId}-title`) : null;
          const el =
            headingEl?.closest("section") ??
            headingEl ??
            document.getElementById(`attempt-unit-${uIdx}`);
          if (!el) continue;
          const rect = el.getBoundingClientRect();
          if (rect.width === 0 && rect.height === 0) continue;
          hasMeasurableRects = true;
          if (chosenUnitIdx === null || rect.top <= anchorY) {
            chosenUnitIdx = uIdx;
            chosenLeafId = leafId || unit.id;
          } else {
            break outer;
          }
        }
      }

      if (!hasMeasurableRects || chosenUnitIdx === null) return;
      const chosenEntry = playerUnits[chosenUnitIdx];
      const chosenPartId = chosenEntry?.partId ?? "";
      const resolvedLeafId =
        chosenLeafId || chosenEntry?.unit.leafItems[0]?.itemId || chosenEntry?.unit.id || "";
      const prevPos = activePositionRef.current;
      const targetChanged =
        chosenUnitIdx !== prevPos.unitIndex ||
        chosenPartId !== prevPos.partId ||
        resolvedLeafId !== prevPos.itemId;
      const logicalPositionChanged =
        chosenPartId !== prevPos.partId || resolvedLeafId !== prevPos.itemId;

      if (!targetChanged) return;

      activePositionRef.current = {
        unitIndex: chosenUnitIdx,
        partId: chosenPartId,
        itemId: resolvedLeafId,
      };
      setActiveTarget({
        unitIndex: chosenUnitIdx,
        partId: chosenPartId || null,
        itemId: resolvedLeafId || null,
      });

      if (
        logicalPositionChanged &&
        !isReadOnly &&
        !isSessionClaimPending &&
        chosenPartId &&
        resolvedLeafId
      ) {
        saveQueueRef.current?.setPosition({ partId: chosenPartId, itemId: resolvedLeafId }, false);
      }
    };

    const onScroll = () => {
      if (rafId !== null) return;
      rafId = window.requestAnimationFrame(updateActiveOnScroll);
    };

    window.addEventListener("scroll", onScroll, { passive: true });
    return () => {
      window.removeEventListener("scroll", onScroll);
      if (rafId !== null) {
        window.cancelAnimationFrame(rafId);
      }
    };
  }, [
    activePart?.state,
    attemptState?.state,
    isFreeMode,
    isReadOnly,
    isSessionClaimPending,
    playerUnits,
  ]);

  // Global keyboard shortcuts (AC-29)
  useEffect(() => {
    if (
      attemptState?.state !== "IN_PROGRESS" ||
      (!isFreeMode && activePart?.state !== "OPEN") ||
      playerUnits.length === 0 ||
      finishDialogOpen ||
      submitDialogOpen ||
      sessionSnap.status === "takeover_required"
    ) {
      return;
    }

    const handleKeyDown = (event: KeyboardEvent) => {
      // Phím mũi tên đã được bảng ghép dùng để đổi focus thì không đổi câu.
      if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.altKey) return;
      if (document.querySelector('[role="dialog"]')) return;
      if (isEditableKeyboardTarget(event.target)) return;

      if (event.key === "ArrowLeft" || event.key === "p" || event.key === "P") {
        if (safeUnitIndex > 0) {
          event.preventDefault();
          goToUnit(safeUnitIndex - 1);
        }
        return;
      }

      if (event.key === "ArrowRight" || event.key === "n" || event.key === "N") {
        if (safeUnitIndex < playerUnits.length - 1) {
          event.preventDefault();
          goToUnit(safeUnitIndex + 1);
        }
        return;
      }

      if (activeUnitReadOnly) return;

      if (event.key === "f" || event.key === "F") {
        const leaf =
          activeUnit?.leafItems.find((item) => item.itemId === activeLeafItemId) ??
          activeUnit?.leafItems[0];
        if (leaf?.itemId) {
          event.preventDefault();
          toggleItemFlag(leaf.itemId);
        }
        return;
      }

      if (
        (event.key === "1" || event.key === "2" || event.key === "3" || event.key === "4") &&
        activeUnit?.kind === "LEAF" &&
        activeUnit.kitQuestion.body.type === "SINGLE_CHOICE"
      ) {
        const optionIdx = Number(event.key) - 1;
        const orderedOptions = orderById(
          activeUnit.kitQuestion.body.options,
          activeUnit.kitQuestion.optionOrder,
        );
        const option = orderedOptions[optionIdx];
        if (option?.id && activeUnit.id) {
          event.preventDefault();
          recordAnswerUpdate(
            activeUnit.id,
            "SINGLE_CHOICE",
            {
              type: "SINGLE_CHOICE",
              optionId: option.id,
            },
            activeUnitEntry?.partId,
          );
        }
      }
    };

    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [
    activeLeafItemId,
    activePart?.state,
    activeUnit,
    activeUnitEntry?.partId,
    activeUnitReadOnly,
    attemptState?.state,
    finishDialogOpen,
    goToUnit,
    isFreeMode,
    playerUnits.length,
    recordAnswerUpdate,
    safeUnitIndex,
    sessionSnap.status,
    submitDialogOpen,
    toggleItemFlag,
  ]);

  const patchPartChoiceState = useCallback(
    (partId: string, patch: Partial<PartChoiceInteractionState>) => {
      setChoiceStateByPart((prev) => ({
        ...prev,
        [partId]: { ...(prev[partId] ?? DEFAULT_PART_CHOICE_STATE), ...patch },
      }));
    },
    [],
  );

  const handleConfirmPartChoice = useCallback(
    async (
      targetPartId: string | undefined,
      optionCode: string,
      selectedSubjects?: string[],
    ) => {
      const partId = targetPartId;
      const sessionId = editSessionRef.current?.getSessionId();
      if (!partId || !sessionId) return;

      const targetSig = `${partId}:${optionCode}:${(selectedSubjects ?? []).join(",")}`;
      if (!choiceIdempotencyRef.current || choiceIdempotencyRef.current.target !== targetSig) {
        choiceIdempotencyRef.current = { target: targetSig, key: randomUuid() };
      }

      patchPartChoiceState(partId, { submitting: true, errorCode: null, busySec: null });

      try {
        await resolvedDepsRef.current.confirmPartChoiceFn(
          attemptId,
          partId,
          sessionId,
          choiceIdempotencyRef.current.key,
          {
            optionCode,
            ...(selectedSubjects && selectedSubjects.length > 0 ? { subjectCodes: selectedSubjects } : {}),
          },
        );
        await reloadServerState();
      } catch (error) {
        if (error instanceof ApiStatusError && error.status === 401) {
          void handleAttemptUnauthorized();
          return;
        }
        if (error instanceof ApiStatusError && error.status === 429) {
          patchPartChoiceState(partId, {
            busySec: error instanceof AttemptApiError ? (error.retryAfterSeconds ?? 5) : 5,
            errorCode: "RATE_LIMITED",
          });
        } else if (error instanceof ApiStatusError) {
          if (error.code === "ATTEMPT_SESSION_REVOKED") {
            editSessionRef.current?.markEvicted();
          } else if (
            error.code === "CHOICE_WINDOW_CLOSED" ||
            error.code === "CHOICE_LOCKED" ||
            error.code === "PART_NOT_AWAITING" ||
            error.code === "PART_GENERATING"
          ) {
            if (error.code === "CHOICE_WINDOW_CLOSED") {
              setClosedEndReason("CHOICE_TIMEOUT");
            }
            void reloadServerState().catch(() => undefined);
          }
          patchPartChoiceState(partId, { errorCode: error.code ?? "generic" });
        } else {
          patchPartChoiceState(partId, { errorCode: "generic" });
        }
      } finally {
        patchPartChoiceState(partId, { submitting: false });
      }
    },
    [attemptId, handleAttemptUnauthorized, patchPartChoiceState, reloadServerState],
  );

  const handleRetryGeneration = useCallback(
    async (targetPartId: string | undefined) => {
      const partId = targetPartId;
      const sessionId = editSessionRef.current?.getSessionId();
      if (!partId || !sessionId) return;

      patchPartChoiceState(partId, { retrying: true, errorCode: null, busySec: null });
      try {
        await resolvedDepsRef.current.retryPartGenerationFn(attemptId, partId, sessionId, randomUuid(), {});
        await reloadServerState();
      } catch (error) {
        if (error instanceof ApiStatusError && error.status === 401) {
          void handleAttemptUnauthorized();
          return;
        }
        if (error instanceof ApiStatusError && error.status === 429) {
          patchPartChoiceState(partId, {
            busySec: error instanceof AttemptApiError ? (error.retryAfterSeconds ?? 5) : 5,
            errorCode: "RATE_LIMITED",
          });
        } else if (error instanceof ApiStatusError) {
          if (error.code === "ATTEMPT_SESSION_REVOKED") {
            editSessionRef.current?.markEvicted();
          } else if (
            error.code === "CHOICE_WINDOW_CLOSED" ||
            error.code === "CHOICE_LOCKED" ||
            error.code === "PART_NOT_AWAITING" ||
            error.code === "PART_GENERATING"
          ) {
            if (error.code === "CHOICE_WINDOW_CLOSED") {
              setClosedEndReason("CHOICE_TIMEOUT");
            }
            void reloadServerState().catch(() => undefined);
          }
          patchPartChoiceState(partId, { errorCode: error.code ?? "generic" });
        } else {
          patchPartChoiceState(partId, { errorCode: "generic" });
        }
      } finally {
        patchPartChoiceState(partId, { retrying: false });
      }
    },
    [attemptId, handleAttemptUnauthorized, patchPartChoiceState, reloadServerState],
  );

  if (loadPhase === "loading") {
    return (
      <main className="flex min-h-dvh items-center justify-center bg-page p-6">
        <div role="status" className="flex items-center gap-3 text-body text-text-muted">
          <LoaderCircle className="size-5 animate-spin motion-reduce:animate-[spin_6s_linear_infinite] text-primary-text" aria-hidden="true" />
          <span>{t("waiting.title")}</span>
        </div>
      </main>
    );
  }

  if (attemptDenial.isDenied && (loadPhase === "ready" || attemptDenial.denial?.status === 403)) {
    return (
      <main className="flex min-h-dvh items-center justify-center bg-page p-6">
        <StatusPage
          embedded
          icon={Lock}
          eyebrow={t("inlineDenied.eyebrow")}
          title={t("inlineDenied.title")}
          description={t("inlineDenied.description")}
          actions={
            <Button asChild variant="secondary" size="lg">
              <ListReturnLink listPath="/home">{t("errors.loadBackToMyExams")}</ListReturnLink>
            </Button>
          }
        />
      </main>
    );
  }

  if (loadPhase === "not_found" || loadPhase === "error" || !attemptState) {
    const isNotFound = loadPhase === "not_found";
    return (
      <main className="flex min-h-dvh items-center justify-center bg-page p-6">
        <section className="flex max-w-md flex-col items-center gap-4 rounded-2xl border border-border bg-surface p-8 text-center shadow-sm">
          <AlertCircle className="size-10 text-danger" aria-hidden="true" />
          <h1 className="text-h3 font-bold text-text">
            {isNotFound ? t("errors.notFoundTitle") : t("errors.loadTitle")}
          </h1>
          <p className="text-body text-text-muted">
            {isNotFound ? t("errors.notFoundDescription") : t("errors.loadDescription")}
          </p>
          <div className="flex flex-wrap justify-center gap-3 pt-2">
            {!isNotFound ? (
              <Button
                type="button"
                variant="primary"
                onClick={() => {
                  setLoadPhase("loading");
                  setReloadNonce((n) => n + 1);
                }}
              >
                <RotateCw className="size-4" aria-hidden="true" />
                <span>{t("errors.retry")}</span>
              </Button>
            ) : null}
            <ListReturnLink
              listPath="/home"
              className={cn(
                "inline-flex h-10 items-center justify-center rounded-lg border border-border bg-surface px-4 text-label font-medium text-text-secondary hover:bg-subtle",
                focusRing,
              )}
            >
              {t("errors.loadBackToMyExams")}
            </ListReturnLink>
          </div>
        </section>
      </main>
    );
  }

  if (attemptState.state === "STARTING" || attemptState.state === "ABORTED") {
    const restartAttempt = async (chain: AutoRetryChain, signal?: AbortSignal): Promise<AutoRestartOutcome> => {
      setAbortRetrying(true);
      setAbortRetryError(null);
      try {
        const startCtx = await resolvedDepsRef.current.loadAttemptStartContextFn(userId, attemptId);
        if (signal?.aborted) return "replaced";
        if (!startCtx?.entitlementId) {
          if (signal) return "failed";
          resolvedDepsRef.current.navigateFn("/home");
          return "replaced";
        }
        const started = await resolvedDepsRef.current.startAttemptFn(
          {
            entitlementId: startCtx.entitlementId,
          },
          randomUuid(),
        );
        await resolvedDepsRef.current
          .saveAttemptStartContextFn(userId, started.attemptId, startCtx)
          .catch(() => undefined);
        if (signal?.aborted) return "replaced";
        if (started.attemptId === attemptId) {
          setReloadNonce((n) => n + 1);
        } else {
          carryAutoRetryChain(userId, started.attemptId, chain);
          resolvedDepsRef.current.navigateFn(`/attempts/${encodeURIComponent(started.attemptId)}`);
        }
        return "replaced";
      } catch (error) {
        if (signal?.aborted) return "replaced";
        if (error instanceof ApiStatusError && error.status === 401) {
          // The waiting screen stays mounted while the session refreshes, so it must fall back to the error view.
          void handleAttemptUnauthorized();
          return "failed";
        }
        const code =
          error instanceof ApiStatusError && error.status === 429
            ? "RATE_LIMITED"
            : error instanceof ApiStatusError && KNOWN_RETRY_START_ERRORS.has(error.code)
              ? error.code
              : "generic";
        setAbortRetryError(tPrepare(`startErrors.${code as "generic"}`));
        return "failed";
      } finally {
        setAbortRetrying(false);
      }
    };

    const handleAbortRetry = async () => {
      if (abortRetrying) return;
      await restartAttempt(NEW_AUTO_RETRY_CHAIN);
    };

    return (
      <PreparingScreen
        attemptId={attemptId}
        examName={attemptState.examName}
        initialState={attemptState.state}
        initialAbortReason={attemptState.abortReason ?? null}
        initialShortage={attemptState.shortage ?? null}
        pollState={resolvedDeps.loadAttemptStateFn}
        onReady={() => {
          setReloadNonce((n) => n + 1);
        }}
        onRetry={handleAbortRetry}
        retrying={abortRetrying}
        retryErrorMessage={abortRetryError}
        autoRetry={carriedRetryChain ? { chain: carriedRetryChain, restart: restartAttempt } : undefined}
        onUnauthorized={handleAttemptUnauthorized}
        onForbidden={() => {
          sessionLostRef.current = true;
          setSessionLost(true);
          resolvedDepsRef.current.navigateFn("/forbidden");
        }}
      />
    );
  }

  if (CLOSED_STATES.has(attemptState.state)) {
    const resolvedEndReason = closedEndReason ?? inferAttemptEndReason(attemptState);
    return (
      <AttemptSubmittedView
        attemptId={attemptId}
        attemptState={attemptState}
        endReason={resolvedEndReason}
        finishedAt={closedFinishedAt?.attemptId === attemptId ? closedFinishedAt.finishedAt : null}
        account={session ? { kind: "user", session } : { kind: "none" }}
        choiceSubjectsByCode={choiceSubjectsByCode}
        userId={userId}
        loadResult={deps.loadResultFn}
      />
    );
  }

  if (isEvicted) {
    return (
      <main className="flex min-h-dvh items-center justify-center bg-page p-6">
        <SessionEvictedView
          isTakingOver={takeoverPending}
          onTakeoverHere={async () => {
            setTakeoverPending(true);
            try {
              const snap = await editSessionRef.current?.claim(true);
              if (snap?.status === "active") {
                await reloadServerState({ restorePosition: true });
              }
            } finally {
              setTakeoverPending(false);
            }
          }}
        />
      </main>
    );
  }

  const activePartLeaves = activePart ? getLeafItems(activePart.items) : [];

  const allLeafItems: AttemptItemView[] = [];
  const partBreakdown: SubmitPartBreakdownRow[] = [];
  const essayWarnings: EssayUnderLimitWarning[] = [];
  let totalEssayWords = 0;
  let hasAnyEssay = false;
  let hasUnsavedEssay = false;
  let totalAnswered = 0;
  let totalPartial = 0;
  let totalBlank = 0;
  let totalFlagged = 0;

  for (const part of parts) {
    const partLeaves = getLeafItems(part.items);
    let answeredInPart = 0;
    let missingInPart = 0;

    for (const leaf of partLeaves) {
      allLeafItems.push(leaf);
      const id = leaf.itemId ?? "";
      const ans = getAnswer(id);
      const status = classifyItemCompletion(leaf, ans);
      if (status === "complete") {
        answeredInPart += 1;
        totalAnswered += 1;
      } else {
        missingInPart += 1;
        if (status === "partial") {
          totalPartial += 1;
        } else {
          totalBlank += 1;
        }
      }
      if (getFlagged(id)) {
        totalFlagged += 1;
      }

      const essayStatus = getEssayLimitStatus(leaf, ans);
      if (essayStatus.isEssay) {
        hasAnyEssay = true;
        totalEssayWords += essayStatus.wordCount;
        if (dirtySet.has(id)) hasUnsavedEssay = true;
        if (essayStatus.underLimit && essayStatus.wordLimit !== null) {
          essayWarnings.push({
            itemId: id,
            displayNo: leaf.displayNo ?? 1,
            wordCount: essayStatus.wordCount,
            wordLimit: essayStatus.wordLimit,
          });
        }
      }
    }

    if (partLeaves.length > 0) {
      const ord = part.ord ?? 0;
      partBreakdown.push({
        ord,
        partName: choiceTitleMap[ord]?.name ?? part.partName ?? part.partCode ?? `#${ord}`,
        answeredCount: answeredInPart,
        totalCount: partLeaves.length,
        missingCount: missingInPart,
      });
    }
  }

  const finishMissingCount = isFreeMode
    ? totalBlank
    : activePartLeaves.filter(
        (item) => classifyItemCompletion(item, getAnswer(item.itemId ?? "")) === "blank",
      ).length;
  const finishPartialCount = isFreeMode
    ? totalPartial
    : activePartLeaves.filter(
        (item) => classifyItemCompletion(item, getAnswer(item.itemId ?? "")) === "partial",
      ).length;

  const remainingMs =
    timerTick.deadlineKey === timerKey
      ? timerTick.remainingMs
      : formatStaticDeadlineRemaining(activeDeadlineIso, serverClock);
  const timerLabel =
    attemptState.timing === "SHARED"
      ? t("timer.sharedRemaining")
      : t("timer.partRemaining", { ord: activePart?.ord ?? 1 });
  const durationParts = remainingMs !== null ? getClockDurationParts(remainingMs) : null;
  const isTimerUrgent = remainingMs !== null && remainingMs <= 60_000;
  const isTimerExpired = remainingMs !== null && remainingMs <= 0;

  const hasPendingChoiceOrGeneratingPart = parts.some((p) => isChoiceOrGeneratingState(p.state));
  const canFinishPart =
    !isFreeMode &&
    activePart?.state === "OPEN" &&
    parts.some((p) => (p.ord ?? 0) > (activePart.ord ?? 0) && p.state !== "CLOSED" && p.state !== "SKIPPED");
  const canSubmitAttempt = isFreeMode
    ? attemptState.state === "IN_PROGRESS" && hasAnyOpenPart && !hasPendingChoiceOrGeneratingPart
    : activePart?.state === "OPEN" && !canFinishPart;

  async function handleFinishPart() {
    setAudioStopSignal((n) => n + 1);
    const partId = activePart?.partId;
    const sessionId = editSessionRef.current?.getSessionId();
    const queue = saveQueueRef.current;
    if (!partId || !sessionId || !queue) return;

    setFinishDialogStatus("submitting");
    queue.cancelPendingTimers();
    const partIds = activePartLeaves.map((l) => l.itemId ?? "").filter(Boolean);
    const finalAnswers = queue.getFinalAnswers(partIds);

    try {
      const response = await resolvedDepsRef.current.finishPartFn(attemptId, partId, sessionId, {
        finalAnswers,
      });
      queue.markFinalAnswersResult(response.results);
      if (response.endReason) {
        setClosedEndReason(response.endReason);
      }
      if (response.finishedAt) {
        setClosedFinishedAt({ attemptId, finishedAt: response.finishedAt });
      }
      await reloadServerState();
      setActiveTarget({ unitIndex: 0, partId: null, itemId: null });
      setFinishDialogOpen(false);
      setFinishDialogStatus("idle");
    } catch (error) {
      if (error instanceof ApiStatusError) {
        if (error.status === 401) {
          await handleAttemptUnauthorized();
          if (!redirectingForAuthRef.current) {
            setFinishDialogStatus("idle");
          }
          return;
        }
        if (error.code === "ATTEMPT_SESSION_REVOKED") {
          setFinishDialogOpen(false);
          editSessionRef.current?.markEvicted();
          return;
        }
        if (error.status >= 400 && error.status < 500) {
          await reloadServerState().catch(() => undefined);
          setFinishDialogOpen(false);
          setFinishDialogStatus("idle");
          return;
        }
      }
      setFinishDialogStatus("unconfirmed");
    }
  }

  async function handleConfirmSubmit() {
    setAudioStopSignal((n) => n + 1);
    const sessionId = editSessionRef.current?.getSessionId();
    const queue = saveQueueRef.current;
    if (!sessionId || !queue) return;

    if (!submitIdempotencyRef.current) {
      submitIdempotencyRef.current = randomUuid();
    }

    setSubmitDialogStatus("submitting");
    queue.cancelPendingTimers();
    const finalAnswers = queue.getFinalAnswers();

    try {
      const response = await resolvedDepsRef.current.submitAttemptFn(
        attemptId,
        sessionId,
        submitIdempotencyRef.current,
        { finalAnswers },
      );
      submitIdempotencyRef.current = null;
      queue.markFinalAnswersResult(response.results);
      if (response.endReason) {
        setClosedEndReason(response.endReason);
      }
      if (response.finishedAt) {
        setClosedFinishedAt({ attemptId, finishedAt: response.finishedAt });
      }
      await resolvedDepsRef.current.clearAttemptDraftsFn(userId, attemptId).catch(() => undefined);
      await reloadServerState();
      setSubmitDialogOpen(false);
      setSubmitDialogStatus("idle");
    } catch (error) {
      if (error instanceof ApiStatusError) {
        if (error.status === 401) {
          await handleAttemptUnauthorized();
          if (!redirectingForAuthRef.current) {
            setSubmitDialogStatus("idle");
          }
          return;
        }
        if (error.code === "ATTEMPT_SESSION_REVOKED") {
          setSubmitDialogOpen(false);
          editSessionRef.current?.markEvicted();
          return;
        }
        if (error.status === 409) {
          await reloadServerState().catch(() => undefined);
          setSubmitDialogOpen(false);
          setSubmitDialogStatus("idle");
          return;
        }
      }
      setSubmitDialogStatus("unconfirmed");
    }
  }

  const saveStatusReasonText =
    saveStatus.reason === "rate_limited"
      ? t("saveStatus.reasons.rate_limited", { seconds: saveStatus.retryAfterSeconds ?? 5 })
      : saveStatus.reason
        ? t(`saveStatus.reasons.${saveStatus.reason}`)
        : null;

  const saveStatusText =
    saveStatus.state === "saved"
      ? t("saveStatus.saved")
      : saveStatus.state === "saving"
        ? t("saveStatus.saving")
        : saveStatusReasonText
          ? `${t("saveStatus.unsaved")} · ${saveStatusReasonText}`
          : t("saveStatus.unsaved");

  let globalAudioClosedReason: AudioClosedReason | null = null;
  if (isEvicted || sessionSnap.status === "takeover_required") {
    globalAudioClosedReason = "EVICTED";
  } else if (closedEndReason === "TIME_UP" || isTimerExpired) {
    globalAudioClosedReason = "TIME_UP";
  } else if (
    submitDialogStatus === "submitting" ||
    closedEndReason === "SUBMITTED" ||
    CLOSED_STATES.has(attemptState.state)
  ) {
    globalAudioClosedReason = "SUBMITTED";
  } else if (finishDialogStatus === "submitting") {
    globalAudioClosedReason = "PART_CLOSED";
  }

  const stickyTopCss =
    measuredHeaderHeight > 0
      ? `${measuredHeaderHeight + 16}px`
      : isHeaderCollapsed
        ? "3.75rem"
        : "5.25rem";

  const activePartChipLabel = activePart
    ? resolvePartDisplayName(activePart, choiceTitleMap, 0)
    : null;

  const attachmentsLabel = t("player.attachmentsLabel");

  function renderUnitCard(unit: SegmentedQuestionUnit, uIdx: number) {
    const entry = playerUnits[uIdx];
    const partId = entry?.partId ?? activePart?.partId ?? "";
    const partReadOnly = entry ? entry.partReadOnly : isReadOnly;
    // Đồng hồ về 0 thì khóa ngay, không chờ máy chủ đóng phần ở lần tải lại trạng thái.
    const partMatchingLocked = partReadOnly || isTimerExpired;
    const partState = entry?.part.state;
    const unitAudioClosedReason: AudioClosedReason | null =
      globalAudioClosedReason ??
      (partState === "CLOSED" || partState === "SKIPPED" ? "PART_CLOSED" : null);

    return (
      <AttemptUnitCard
        key={unit.id}
        unit={unit}
        unitIndex={uIdx}
        partId={partId}
        attachments={unitAttachmentsByIndex[uIdx] ?? []}
        attachmentsLabel={attachmentsLabel}
        answersByItem={answersByItem}
        flagsByItem={flagsByItem}
        audioAdaptersByAsset={audioAdaptersByAsset}
        audioSnapshotsByAsset={audioSnapshotsByAsset}
        maxAudioPlays={maxAudioPlays}
        sessionId={activeSessionId}
        isSessionClaimPending={isSessionClaimPending}
        isReadOnly={partReadOnly}
        isMatchingLocked={partMatchingLocked}
        audioClosedReason={unitAudioClosedReason}
        audioStopSignal={audioStopSignal}
        isOnline={saveStatus.isOnline}
        scoring={attemptState?.scoringPresentation}
        onRecordAnswer={recordAnswerUpdate}
        onToggleFlag={toggleItemFlag}
        onAudioStateChange={handleAudioStateChange}
        onAudioClosed={handleAudioClosed}
        onAudioSessionRevoked={handleAudioSessionRevoked}
        onAudioUnauthorized={handleAudioUnauthorized}
      />
    );
  }

  function renderPartChoiceCard(part: AttemptPartStateView) {
    const partKey = part.partId ?? String(part.ord ?? 0);
    const choiceSpec =
      afterStartChoices.find(
        (c) => c.ord === part.ord || (part.partCode && c.partCode === part.partCode),
      ) ?? null;
    const partChoiceState = choiceStateByPart[partKey] ?? DEFAULT_PART_CHOICE_STATE;

    return (
      <PartChoiceView
        key={`choice-${partKey}`}
        part={part}
        afterStartChoice={choiceSpec}
        locale={locale}
        serverClock={serverClock ?? createServerClockAnchor(attemptState!.serverNow)}
        errorCode={partChoiceState.errorCode}
        busyRetryAfterSec={partChoiceState.busySec}
        isSubmitting={partChoiceState.submitting}
        isRetrying={partChoiceState.retrying}
        readOnly={isSessionLocked || isSessionClaimPending}
        onConfirmChoice={(optionCode, selectedSubjects) =>
          handleConfirmPartChoice(part.partId, optionCode, selectedSubjects)
        }
        onRetryGeneration={() => handleRetryGeneration(part.partId)}
      />
    );
  }

  function renderPartUnitsContent(section: PartSectionModel, nestedHeadingLevel: 2 | 3) {
    if (section.segmentUnitGroups.length > 0) {
      return section.segmentUnitGroups.map((group) =>
        group.segment ? (
          <section
            key={`${section.partOrd}-${group.key}`}
            data-segment-group={group.segment.code ?? ""}
            className="flex flex-col gap-4 rounded-2xl border border-border bg-subtle/45 p-3.5 sm:p-4"
          >
            <SegmentHeader
              segment={group.segment}
              headingLevel={nestedHeadingLevel}
              isSegmentStart={true}
              positionOffset={group.positionOffset}
            />
            {group.units.map(({ unit, unitIndex: uIdx }) => renderUnitCard(unit, uIdx))}
          </section>
        ) : (
          group.units.map(({ unit, unitIndex: uIdx }) => renderUnitCard(unit, uIdx))
        ),
      );
    }

    if (section.subjectUnitGroups.length > 0) {
      const SubjectHeading = nestedHeadingLevel === 3 ? "h3" : "h2";
      return section.subjectUnitGroups.map((group, groupIdx) => {
        const headingId = `attempt-subject-${section.partOrd}-${group.subjectCode}-${groupIdx}`;
        return (
          <section
            key={`${section.partOrd}-${group.key}`}
            data-subject-group={group.subjectCode}
            aria-labelledby={headingId}
            className="flex flex-col gap-4 rounded-2xl border border-border-primary/80 bg-primary-50/25 p-3.5 sm:p-5"
          >
            <div
              data-subject-header={group.subjectCode}
              className="flex flex-wrap items-center justify-between gap-2.5 rounded-xl border border-border bg-surface px-4 py-3 shadow-xs"
            >
              <div className="flex min-w-0 items-center gap-2.5">
                <span
                  aria-hidden="true"
                  className="h-5 w-1 shrink-0 rounded-full bg-primary-600"
                />
                <SubjectHeading
                  id={headingId}
                  {...(group.isExamContent ? { "data-exam-content": "" } : {})}
                  className="min-w-0 text-title font-bold text-text"
                >
                  {group.headingTitle}
                </SubjectHeading>
              </div>

              <div className="flex flex-wrap items-center gap-2 text-caption font-medium text-text-secondary tabular-nums">
                <span className="inline-flex h-6 items-center rounded-full border border-border bg-subtle px-2.5">
                  {t("subjects.range", {
                    from: group.fromDisplayNo,
                    to: group.toDisplayNo,
                  })}
                </span>
                <span className="inline-flex h-6 items-center rounded-full border border-border bg-subtle px-2.5">
                  {t("subjects.questionCount", { count: group.questionCount })}
                </span>
              </div>
            </div>

            {group.units.map(({ unit, unitIndex: uIdx }) => renderUnitCard(unit, uIdx))}
          </section>
        );
      });
    }

    return section.units.map(({ unit, unitIndex: uIdx }) => renderUnitCard(unit, uIdx));
  }

  const visibleFreeSections = isFreeMode
    ? partSections.filter((s) => s.units.length > 0 || s.isChoiceOrGenerating)
    : [];
  const hasVisibleFreeChoiceSection = visibleFreeSections.some((s) => s.isChoiceOrGenerating);
  const outerFieldsetDisabled = isFreeMode
    ? isSessionLocked || (!hasAnyOpenPart && !hasVisibleFreeChoiceSection)
    : isReadOnly;

  return (
    <div
      style={{ "--attempt-sticky-top": stickyTopCss } as CSSProperties}
      className="flex min-h-dvh flex-col bg-page text-text"
    >
      <header ref={headerRef} className="sticky top-0 z-20 border-b border-border bg-surface">
        {/*
          Đầu trang ổn định (UNI-2826): hàng điều khiển không bao giờ xuống dòng. Dưới `sm` hàng điều khiển đứng đầu, rộng
          hết hàng; từ `sm` tên bài (hoặc chip phần khi thu gọn) bên trái, điều khiển bên phải. Thu gọn chỉ còn hàng này.
        */}
        <div className="mx-auto flex w-full flex-wrap items-center gap-x-4 gap-y-1.5 px-4 py-2 min-[1440px]:max-w-[1464px] min-[1440px]:px-6">
          {isHeaderCollapsed ? (
            activePartChipLabel ? (
              <div className="order-1 hidden min-w-0 flex-1 sm:flex">
                <span
                  data-testid="attempt-active-part-chip"
                  className="inline-flex min-w-0 max-w-full items-center rounded-lg border border-primary-600 bg-primary-50 px-2.5 py-1 text-caption font-semibold text-primary-800"
                >
                  <span className="truncate" data-exam-content="">
                    {activePartChipLabel}
                  </span>
                </span>
              </div>
            ) : (
              <div className="order-1 hidden min-w-0 flex-1 sm:block" />
            )
          ) : (
            <div className="order-2 w-full min-w-0 sm:order-1 sm:w-auto sm:flex-1">
              {attemptState.examName ? (
                <h1 className="truncate text-label font-bold text-text sm:text-body" data-exam-content="">
                  {attemptState.examName}
                </h1>
              ) : null}
            </div>
          )}

          <div className="order-1 flex w-full min-w-0 items-center justify-between gap-2 sm:order-2 sm:w-auto sm:shrink-0 sm:justify-end">
            <div className="flex shrink-0 items-center gap-1 sm:gap-2">
                {remainingMs !== null && durationParts ? (
                  <div
                    role="timer"
                    aria-label={
                      durationParts.hours > 0
                        ? t("timer.ariaLabel", {
                            label: timerLabel,
                            hours: durationParts.hours,
                            minutes: durationParts.minutes,
                            seconds: durationParts.seconds,
                          })
                        : t("timer.ariaLabelShort", {
                            label: timerLabel,
                            minutes: durationParts.minutes,
                            seconds: durationParts.seconds,
                          })
                    }
                    className={cn(
                      "inline-flex items-center gap-1 rounded-lg border px-2 py-1 text-label font-semibold tabular-nums sm:gap-1.5 sm:px-2.5",
                      isTimerUrgent
                        ? "border-danger bg-danger-bg text-danger"
                        : "border-border bg-subtle text-text",
                    )}
                  >
                    <Clock className="size-4 shrink-0" aria-hidden="true" />
                    <span>{formatClockDuration(remainingMs)}</span>
                  </div>
                ) : null}

                <div
                  role="status"
                  aria-live="polite"
                  title={saveStatusText}
                  className={cn(
                    "inline-flex items-center gap-1.5 rounded-lg border px-1.5 py-1 text-caption font-medium whitespace-nowrap sm:px-2.5",
                    saveStatus.state === "saved"
                      ? "border-border bg-subtle text-text-muted"
                      : saveStatus.state === "saving"
                        ? "border-primary-200 bg-primary-50 text-primary-800"
                        : "border-warning bg-warning-bg text-warning",
                  )}
                >
                  {saveStatus.state === "saved" ? (
                    <CheckCircle2 className="size-4 shrink-0 sm:hidden" aria-hidden="true" />
                  ) : saveStatus.state === "saving" ? (
                    <LoaderCircle className="size-4 shrink-0 animate-spin motion-reduce:animate-[spin_6s_linear_infinite] sm:hidden" aria-hidden="true" />
                  ) : (
                    <AlertCircle className="size-4 shrink-0 sm:hidden" aria-hidden="true" />
                  )}
                  <span className="max-sm:sr-only">{saveStatusText}</span>
                </div>
            </div>

            <div className="flex shrink-0 items-center gap-1 sm:gap-2">
                {canFinishPart ? (
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    className="pointer-coarse:min-h-11 max-sm:px-3"
                    disabled={isReadOnly || isSessionClaimPending}
                    onClick={() => {
                      setFinishDialogStatus("idle");
                      setFinishDialogOpen(true);
                    }}
                  >
                    {t("header.finishPart")}
                  </Button>
                ) : null}

                {canSubmitAttempt ? (
                  <Button
                    type="button"
                    variant="primary"
                    size="sm"
                    className="pointer-coarse:min-h-11 max-sm:px-3"
                    disabled={
                      isSecondaryTab ||
                      isEvicted ||
                      isSessionClaimPending ||
                      sessionSnap.status === "takeover_required"
                    }
                    onClick={() => {
                      setSubmitDialogStatus("idle");
                      setSubmitDialogOpen(true);
                    }}
                  >
                    {t("header.submit")}
                  </Button>
                ) : null}

                <button
                  type="button"
                  data-testid="attempt-header-collapse"
                  aria-expanded={!isHeaderCollapsed}
                  aria-label={t(isHeaderCollapsed ? "header.expandHeader" : "header.collapseHeader")}
                  title={t(isHeaderCollapsed ? "header.expandHeader" : "header.collapseHeader")}
                  onClick={() => setIsHeaderCollapsed((prev) => !prev)}
                  className={cn(
                    "inline-flex size-8 shrink-0 items-center justify-center rounded-lg border border-border bg-subtle text-text-secondary transition-colors duration-(--duration-fast) ease-(--ease-out) hover:border-border-strong hover:bg-surface hover:text-text motion-reduce:transition-none pointer-coarse:min-h-11 pointer-coarse:min-w-11",
                    focusRing,
                  )}
                >
                  <ChevronUp
                    className={cn(
                      "size-4 transition-transform duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none",
                      isHeaderCollapsed && "rotate-180",
                    )}
                    aria-hidden="true"
                  />
                </button>
            </div>
          </div>

          {!isHeaderCollapsed && !isFreeMode ? (
            <div className="order-3 w-full min-w-0">
              <PartNavigation
                parts={parts}
                currentPartOrd={activePart?.ord ?? null}
                choiceMap={choiceTitleMap}
              />
            </div>
          ) : null}
        </div>

        {/* Dưới `lg`: thanh "đã trả lời · danh sách câu" của QuestionNav gắn vào đây để luôn thấy khi cuộn. */}
        <div ref={setQuestionBarSlot} data-attempt-question-bar-slot="" className="border-t border-border empty:hidden lg:hidden" />

        {!saveStatus.isOnline ? (
          <div
            role="status"
            className="flex items-center gap-2 border-t border-warning bg-warning-bg px-4 py-2 text-caption text-warning"
          >
            <CloudOff className="size-4 shrink-0" aria-hidden="true" />
            <span>{t("player.offlineBanner")}</span>
          </div>
        ) : null}

        {isSecondaryTab ? (
          <ReadonlyTabBanner
            onSwitchHere={() => {
              tabLockRef.current?.claimActiveTab();
              tabRoleRef.current = "primary_owner";
              setTabRole("primary_owner");
              editSessionRef.current?.setReadonlyTab(false);
            }}
          />
        ) : null}
      </header>

      <main className="mx-auto flex w-full flex-1 flex-col gap-6 px-4 py-4 lg:py-5 min-[1440px]:max-w-[1464px] min-[1440px]:px-6">
        {!isFreeMode ? (
          activePart && isChoiceOrGeneratingState(activePart.state) ? (
            renderPartChoiceCard(activePart)
          ) : playerUnits.length > 0 && partSections[0] ? (
            <QuestionNav
              items={navItems}
              segments={navSegmentsConfig.segments}
              segmentsAreExamContent={navSegmentsConfig.segmentsAreExamContent}
              examContentSegmentCodes={navSegmentsConfig.examContentSegmentCodes}
              currentUnitIndex={safeUnitIndex}
              totalUnits={playerUnits.length}
              currentDisplayNumber={currentNavPosition}
              totalDisplayItems={navItems.length}
              onSelectUnit={handleSelectUnitFallback}
              onSelectItem={handleSelectNavItem}
              controlsBarContainer={questionBarSlot}
              footer={<p className="text-caption text-text-muted">{t("player.shortcutHint")}</p>}
            >
              <fieldset
                key={activePart?.partId ?? activePart?.ord ?? "part"}
                disabled={outerFieldsetDisabled}
                aria-disabled={outerFieldsetDisabled || undefined}
                data-attempt-question-fieldset=""
                className="motion-safe:animate-content-in flex min-w-0 flex-col gap-5"
              >
                {renderPartUnitsContent(partSections[0], 2)}
              </fieldset>
            </QuestionNav>
          ) : (
            <div className="rounded-2xl border border-border bg-surface p-8 text-center text-body text-text-muted">
              {t("player.noActiveQuestion")}
            </div>
          )
        ) : playerUnits.length === 0 ? (
          hasVisibleFreeChoiceSection ? (
            <div className="flex flex-col gap-6">
              {visibleFreeSections
                .filter((s) => s.isChoiceOrGenerating)
                .map((s) => renderPartChoiceCard(s.part))}
            </div>
          ) : (
            <div className="rounded-2xl border border-border bg-surface p-8 text-center text-body text-text-muted">
              {t("player.noActiveQuestion")}
            </div>
          )
        ) : (
          <QuestionNav
            items={navItems}
            segments={navSegmentsConfig.segments}
            segmentsAreExamContent={navSegmentsConfig.segmentsAreExamContent}
            examContentSegmentCodes={navSegmentsConfig.examContentSegmentCodes}
            currentUnitIndex={safeUnitIndex}
            totalUnits={playerUnits.length}
            currentDisplayNumber={currentNavPosition}
            totalDisplayItems={navItems.length}
            onSelectUnit={handleSelectUnitFallback}
            onSelectItem={handleSelectNavItem}
            controlsBarContainer={questionBarSlot}
            footer={<p className="text-caption text-text-muted">{t("player.shortcutHint")}</p>}
          >
            <fieldset
              key="free-all-parts"
              disabled={outerFieldsetDisabled}
              aria-disabled={outerFieldsetDisabled || undefined}
              data-attempt-question-fieldset=""
              className="motion-safe:animate-content-in flex min-w-0 flex-col gap-5"
            >
              {!showMultiPartSections && partSections[0]
                ? renderPartUnitsContent(partSections[0], 2)
                : visibleFreeSections.map((section) => {
                    if (section.isChoiceOrGenerating) {
                      return (
                        <div
                          key={section.partId || section.partOrd}
                          data-part-group={section.part.partCode || String(section.partOrd)}
                          data-part-ord={section.partOrd}
                        >
                          {renderPartChoiceCard(section.part)}
                        </div>
                      );
                    }

                    const partHeadingId = `attempt-part-${section.partOrd}`;
                    const partHeaderSegment: AttemptDisplaySegmentView = {
                      code: section.part.partCode ?? String(section.partOrd),
                      name: section.partLabel,
                      fromPosition: section.fromDisplayNo ?? undefined,
                      toPosition: section.toDisplayNo ?? undefined,
                      maxPoints: section.part.maxPoints,
                    };
                    const partStatusLabel =
                      section.part.state && section.part.state !== "OPEN"
                        ? t(`parts.states.${normalizePartStatusKey(section.part.state)}`)
                        : undefined;
                    const needsInnerReadOnlyFieldset = section.isReadOnly && !outerFieldsetDisabled;
                    const body = renderPartUnitsContent(section, 3);

                    return (
                      <section
                        key={section.partId || section.partOrd}
                        data-part-group={section.part.partCode || String(section.partOrd)}
                        data-part-ord={section.partOrd}
                        aria-labelledby={partHeadingId}
                        className="flex flex-col gap-4 rounded-2xl border border-border bg-subtle/45 p-3.5 sm:p-4"
                      >
                        <SegmentHeader
                          variant="part"
                          partOrd={section.partOrd}
                          headingId={partHeadingId}
                          segment={partHeaderSegment}
                          questionCount={section.questionCount}
                          statusLabel={partStatusLabel}
                        />
                        {needsInnerReadOnlyFieldset ? (
                          <fieldset
                            disabled
                            aria-disabled="true"
                            className="flex min-w-0 flex-col gap-4"
                          >
                            {body}
                          </fieldset>
                        ) : (
                          body
                        )}
                      </section>
                    );
                  })}
            </fieldset>
          </QuestionNav>
        )}
      </main>

      <TakeoverDialog
        open={sessionSnap.status === "takeover_required"}
        examTitle={attemptState.examName}
        lastSeenAt={sessionSnap.lastSeenAt}
        isSubmitting={takeoverPending}
        onCancel={() => {
          resolvedDepsRef.current.navigateFn("/home");
        }}
        onConfirmTakeover={async () => {
          setTakeoverPending(true);
          try {
            const snap = await editSessionRef.current?.claim(true);
            if (snap?.status === "active") {
              await reloadServerState({ restorePosition: true });
            }
          } finally {
            setTakeoverPending(false);
          }
        }}
      />

      <FinishPartDialog
        open={finishDialogOpen && sessionSnap.status !== "takeover_required"}
        onOpenChange={setFinishDialogOpen}
        partName={
          activePart
            ? choiceTitleMap[activePart.ord ?? 0]?.name ?? activePart.partName ?? activePart.partCode
            : undefined
        }
        missingCount={finishMissingCount}
        partialCount={finishPartialCount}
        totalCount={activePartLeaves.length}
        nextPartState={findNextPartState(parts, activePart?.ord ?? null)}
        status={finishDialogStatus}
        onConfirm={handleFinishPart}
        onReconcile={handleReconcileFinishPart}
      />

      <SubmitConfirmDialog
        open={submitDialogOpen && canSubmitAttempt && sessionSnap.status !== "takeover_required"}
        onOpenChange={setSubmitDialogOpen}
        answeredCount={totalAnswered}
        partialCount={totalPartial}
        blankCount={totalBlank}
        flaggedCount={totalFlagged}
        totalCount={allLeafItems.length}
        partBreakdown={partBreakdown}
        essayWarnings={essayWarnings}
        essayStatus={hasAnyEssay ? { wordCount: totalEssayWords, unsavedWords: hasUnsavedEssay } : null}
        status={submitDialogStatus}
        onConfirmSubmit={handleConfirmSubmit}
        onReconcile={handleReconcileSubmit}
      />
    </div>
  );
}

export function AttemptPlayerPageClient({
  attemptId,
  loadSessionFn = loadSession,
}: {
  attemptId: string;
  loadSessionFn?: SessionLoader;
}) {
  const t = useTranslations("attempt");

  const sessionQuery = useQuery({
    queryKey: SESSION_QUERY_KEY,
    queryFn: () => loadSessionFn(),
    retry: false,
  });

  const sessionErrorStatus =
    sessionQuery.error instanceof ApiStatusError ? sessionQuery.error.status : null;
  const isUnauthorized = sessionQuery.isError && sessionErrorStatus === 401;

  useEffect(() => {
    if (sessionQuery.isSuccess && !sessionQuery.data) {
      const currentHref =
        typeof window !== "undefined"
          ? window.location.href
          : `${webUrl()}/attempts/${encodeURIComponent(attemptId)}`;
      // Hết phiên: tải lại hẳn trang đăng nhập để bỏ mọi dữ liệu của phiên cũ.
      window.location.assign(buildLoginUrl(webUrl(), currentHref));
    }
  }, [attemptId, sessionQuery.data, sessionQuery.isSuccess]);

  if (sessionQuery.isError && !isUnauthorized) {
    return (
      <main className="flex min-h-dvh items-center justify-center bg-page p-6">
        <section className="flex max-w-md flex-col items-center gap-4 rounded-2xl border border-border bg-surface p-8 text-center shadow-sm">
          <AlertCircle className="size-10 text-danger" aria-hidden="true" />
          <h1 className="text-h3 font-bold text-text">{t("errors.loadTitle")}</h1>
          <p className="text-body text-text-muted">{t("errors.loadDescription")}</p>
          <div className="flex flex-wrap justify-center gap-3 pt-2">
            <Button type="button" variant="primary" onClick={() => void sessionQuery.refetch()}>
              <RotateCw className="size-4" aria-hidden="true" />
              <span>{t("errors.retry")}</span>
            </Button>
            <ListReturnLink
              listPath="/home"
              className={cn(
                "inline-flex h-10 items-center justify-center rounded-lg border border-border bg-surface px-4 text-label font-medium text-text-secondary hover:bg-subtle",
                focusRing,
              )}
            >
              {t("errors.loadBackToMyExams")}
            </ListReturnLink>
          </div>
        </section>
      </main>
    );
  }

  if (sessionQuery.isLoading || isUnauthorized || !sessionQuery.data) {
    return (
      <main className="flex min-h-dvh items-center justify-center bg-page p-6">
        <div role="status" className="flex items-center gap-3 text-body text-text-muted">
          <LoaderCircle className="size-5 animate-spin motion-reduce:animate-[spin_6s_linear_infinite] text-primary-text" aria-hidden="true" />
          <span>{t("waiting.title")}</span>
        </div>
      </main>
    );
  }

  return <AttemptPlayer key={attemptId} attemptId={attemptId} userId={sessionQuery.data.id} session={sessionQuery.data} />;
}
