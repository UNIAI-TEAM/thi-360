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
import { ApiStatusError } from "@/lib/api/client";
import { webUrl } from "@/lib/env";
import { useAppNavigate } from "@/lib/use-app-navigate";
import { useQuery } from "@tanstack/react-query";
import { Button, cn, focusRing, randomUuid } from "@thi360/ui";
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
  RotateCw,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { type CSSProperties, useCallback, useEffect, useMemo, useRef, useState } from "react";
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
  const attemptStateRef = useRef<AttemptStateResponse | null>(null);
  const [closedEndReason, setClosedEndReason] = useState<AttemptEndReason | null>(null);
  const [closedFinishedAt, setClosedFinishedAt] = useState<{ attemptId: string; finishedAt: string } | null>(null);
  const [afterStartChoices, setAfterStartChoices] = useState<AfterStartChoiceView[]>([]);
  const [extraChoiceSubjects, setExtraChoiceSubjects] = useState<ChoiceSubjectView[]>([]);
  const [serverClock, setServerClock] = useState<ServerClockAnchor | null>(null);
  const [selectedPartOrd, setSelectedPartOrd] = useState<number | null>(null);
  const [unitIndex, setUnitIndex] = useState(0);
  const [currentLeafItemId, setCurrentLeafItemId] = useState<string | null>(null);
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

  const [choiceErrorCode, setChoiceErrorCode] = useState<string | null>(null);
  const [choiceBusySec, setChoiceBusySec] = useState<number | null>(null);
  const [choiceSubmitting, setChoiceSubmitting] = useState(false);
  const [choiceRetrying, setChoiceRetrying] = useState(false);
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
  const choiceIdempotencyRef = useRef<{ key: string; target: string } | null>(null);
  const submitIdempotencyRef = useRef<string | null>(null);
  const expiredHandledDeadlineRef = useRef<string | null>(null);
  const expiredChoiceDeadlineRef = useRef<string | null>(null);
  const tabRoleRef = useRef<TabLockRole>("acquiring");
  const sessionSnapRef = useRef<EditSessionSnapshot>(INITIAL_EDIT_SESSION_SNAP);
  const loadPhaseRef = useRef<"loading" | "ready" | "not_found" | "error">("loading");
  const redirectingForAuthRef = useRef(false);
  const unauthorizedPromiseRef = useRef<Promise<void> | null>(null);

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
      const prevState = attemptStateRef.current;
      attemptStateRef.current = nextState;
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
          const prevExisting = prevState?.parts?.find((p) => p.ord === currentOrd);
          const firstPart = parts[0];
          const freeInitialChoiceJustOpenedAll =
            nextState.navigationMode === "FREE" &&
            prevExisting != null &&
            isChoiceOrGeneratingState(prevExisting.state) &&
            existing?.state === "OPEN" &&
            firstPart != null &&
            firstPart.ord !== currentOrd &&
            firstPart.state === "OPEN";
          if (freeInitialChoiceJustOpenedAll) {
            return firstPart.ord ?? 0;
          }
          if (existing && (existing.state === "OPEN" || isChoiceOrGeneratingState(existing.state))) {
            return currentOrd;
          }
        }
        return resolveInitialPartOrd(nextState, fallbackPos?.partId);
      });
    },
    [attemptId, userId],
  );

  const reloadServerState = useCallback(async () => {
    const fresh = await resolvedDepsRef.current.loadAttemptStateFn(attemptId);
    saveQueueRef.current?.hydrateFromState(fresh);
    syncMapsFromQueue(saveQueueRef.current);
    applyFreshServerState(fresh);
    return fresh;
  }, [attemptId, applyFreshServerState, syncMapsFromQueue]);

  const [reloadNonce, setReloadNonce] = useState(0);

  const handleAttemptUnauthorized = useCallback(() => {
    if (unauthorizedPromiseRef.current) {
      return unauthorizedPromiseRef.current;
    }

    const run = (async () => {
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
      } catch {
        redirectingForAuthRef.current = true;
        const currentHref =
          typeof window !== "undefined"
            ? window.location.href
            : `${webUrl()}/attempts/${encodeURIComponent(attemptId)}`;
        resolvedDepsRef.current.navigateFn(buildLoginUrl(webUrl(), currentHref));
      } finally {
        unauthorizedPromiseRef.current = null;
      }
    })();

    unauthorizedPromiseRef.current = run;
    return run;
  }, [attemptId]);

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
      try {
        const depsNow = resolvedDepsRef.current;
        const [initialState, drafts, meta] = await Promise.all([
          depsNow.loadAttemptStateFn(attemptId),
          depsNow.loadDraftsFn(userId, attemptId).catch(() => []),
          depsNow.loadAttemptMetaFn(userId, attemptId).catch(() => null),
        ]);
        if (cancelled) return;

        applyFreshServerStateRef.current(initialState, meta?.lastPosition);
        loadPhaseRef.current = "ready";
        setLoadPhase("ready");

        if (initialState.state !== "IN_PROGRESS") {
          return;
        }

        saveQueue.hydrateFromState(initialState, drafts);
        syncMapsFromQueueRef.current(saveQueue);

        const targetPartOrd = resolveInitialPartOrd(initialState, meta?.lastPosition?.partId);
        const targetPart = (initialState.parts ?? []).find((p) => p.ord === targetPartOrd);
        const preferredItemId =
          parseLastPosition(initialState.lastPosition as Record<string, unknown> | undefined)?.itemId ??
          meta?.lastPosition?.itemId;
        if (targetPart && preferredItemId) {
          const units = buildSegmentedQuestionUnits(
            targetPart.items,
            attemptId,
            targetPart.displaySegments,
          );
          const matchedUnitIdx = units.findIndex(
            (u) =>
              u.id === preferredItemId ||
              u.parentItem.itemId === preferredItemId ||
              u.leafItems.some((c) => c.itemId === preferredItemId),
          );
          if (matchedUnitIdx >= 0) {
            setUnitIndex(matchedUnitIdx);
            const matchedUnit = units[matchedUnitIdx];
            const matchedLeaf = matchedUnit?.leafItems.find((c) => c.itemId === preferredItemId);
            setCurrentLeafItemId(matchedLeaf?.itemId ?? matchedUnit?.leafItems[0]?.itemId ?? null);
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
        if (cancelled) return;
        if (error instanceof ApiStatusError && error.status === 401) {
          void handleAttemptUnauthorizedRef.current();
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
  }, [attemptId, userId, reloadNonce]);

  const parts = useMemo(
    () => [...(attemptState?.parts ?? [])].sort((a, b) => (a.ord ?? 0) - (b.ord ?? 0)),
    [attemptState],
  );

  const activePart = useMemo(() => {
    if (parts.length === 0) return null;
    return parts.find((p) => p.ord === selectedPartOrd) ?? parts[0] ?? null;
  }, [parts, selectedPartOrd]);

  const activePartId = activePart?.partId;

  // Sang phần khác (chọn ở thanh phần, hoàn thành phần, chuyển tiếp tự động) thì về câu đầu của phần mới;
  // không giữ độ cuộn của phần trước. Lần đầu mở bài giữ vị trí khôi phục từ lastPosition.
  const previousPartIdRef = useRef<string | undefined>(undefined);
  useEffect(() => {
    const previous = previousPartIdRef.current;
    previousPartIdRef.current = activePartId;
    if (!previous || !activePartId || previous === activePartId) return;
    programmaticScrollUntilRef.current = Date.now() + 450;
    const frame = window.requestAnimationFrame(() => {
      const first = document.getElementById("attempt-unit-0");
      if (first && typeof first.scrollIntoView === "function") first.scrollIntoView({ block: "start", behavior: "auto" });
      else window.scrollTo({ top: 0, behavior: "auto" });
    });
    return () => window.cancelAnimationFrame(frame);
  }, [activePartId]);

  const handleReconcileFinishPart = useCallback(async () => {
    setFinishDialogStatus("reconciling");
    try {
      const fresh = await reloadServerState();
      const targetPart = (fresh.parts ?? []).find((p) => p.partId === activePartId);
      if (!targetPart || targetPart.state !== "OPEN" || fresh.state !== "IN_PROGRESS") {
        setUnitIndex(0);
        setCurrentLeafItemId(null);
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

  const choiceTitleMap = useMemo(
    () => buildChoiceTitleMap(attemptState, afterStartChoices),
    [attemptState, afterStartChoices],
  );

  useEffect(() => {
    if (
      attemptState?.state === "IN_PROGRESS" &&
      activePart?.state === "AWAITING_CHOICE" &&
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
  }, [activePart?.state, afterStartChoices.length, attemptId, attemptState?.state, userId]);

  useEffect(() => {
    if (attemptState?.state !== "IN_PROGRESS" || activePart?.state !== "GENERATING") return;
    const interval = window.setInterval(() => {
      void reloadServerStateRef.current().catch(() => undefined);
    }, 1500);
    return () => window.clearInterval(interval);
  }, [activePart?.state, attemptState?.state]);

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

  const awaitingChoiceDeadlineIso =
    attemptState?.state === "IN_PROGRESS" && activePart?.state === "AWAITING_CHOICE"
      ? activePart.choiceDeadlineAt
      : undefined;

  const hasServerClock = serverClock !== null;
  const serverClockRef = useRef(serverClock);
  useEffect(() => {
    serverClockRef.current = serverClock;
  }, [serverClock]);

  useEffect(() => {
    if (!awaitingChoiceDeadlineIso || !hasServerClock) return;
    let pollTimeout: number | undefined;
    let cancelled = false;

    const scheduleReload = (delayMs: number) => {
      if (cancelled || pollTimeout !== undefined) return;
      pollTimeout = window.setTimeout(() => {
        pollTimeout = undefined;
        if (cancelled) return;
        void reloadServerStateRef.current().catch(() => undefined);
      }, delayMs);
    };

    const checkChoiceDeadline = () => {
      const clock = serverClockRef.current;
      if (!clock) return;
      const remaining = getRemainingMs(awaitingChoiceDeadlineIso, clock);
      if (remaining !== null && remaining <= 0) {
        if (expiredChoiceDeadlineRef.current !== awaitingChoiceDeadlineIso) {
          expiredChoiceDeadlineRef.current = awaitingChoiceDeadlineIso;
          setClosedEndReason((prev) => prev ?? "CHOICE_TIMEOUT");
          scheduleReload(500);
        } else {
          scheduleReload(2000);
        }
      }
    };

    const initTimer = window.setTimeout(checkChoiceDeadline, 0);
    const interval = window.setInterval(checkChoiceDeadline, 1000);
    return () => {
      cancelled = true;
      window.clearTimeout(initTimer);
      window.clearInterval(interval);
      if (pollTimeout !== undefined) {
        window.clearTimeout(pollTimeout);
      }
    };
  }, [awaitingChoiceDeadlineIso, hasServerClock]);

  const units = useMemo(
    () =>
      activePart
        ? buildSegmentedQuestionUnits(activePart.items, attemptId, activePart.displaySegments)
        : [],
    [activePart, attemptId],
  );

  const safeUnitIndex = units.length > 0 ? Math.min(unitIndex, units.length - 1) : 0;
  const activeUnit = units[safeUnitIndex] ?? null;

  const activeLeafItemId = useMemo(() => {
    if (!activeUnit) return "";
    if (
      currentLeafItemId &&
      activeUnit.leafItems.some((leaf) => leaf.itemId === currentLeafItemId)
    ) {
      return currentLeafItemId;
    }
    return activeUnit.leafItems[0]?.itemId ?? activeUnit.id;
  }, [activeUnit, currentLeafItemId]);

  const activeLeafDisplayNo = useMemo(() => {
    if (!activeUnit) return 1;
    const matched = activeUnit.leafItems.find((leaf) => leaf.itemId === activeLeafItemId);
    return matched?.displayNo ?? activeUnit.displayStart;
  }, [activeLeafItemId, activeUnit]);

  const maxAudioPlays = attemptState?.audioPolicy?.maxPlays ?? 2;

  const unitAttachmentsByIndex = useMemo(
    () => units.map((unit) => getUnitAttachments(unit, attemptId)),
    [attemptId, units],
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

  const isSecondaryTab = tabRole === "secondary_readonly";
  const isEvicted = sessionSnap.status === "evicted";
  const isSessionClaimPending =
    tabRole === "acquiring" || sessionSnap.status === "idle" || sessionSnap.status === "claiming";
  const isSessionLocked =
    isSecondaryTab ||
    isEvicted ||
    sessionSnap.status === "takeover_required" ||
    attemptState?.state !== "IN_PROGRESS";
  const isReadOnly = isSessionLocked || activePart?.state !== "OPEN";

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
  }, [isHeaderCollapsed, isSecondaryTab, loadPhase, saveStatus.isOnline]);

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

  const hasDisplaySegments = Boolean(
    activePart?.displaySegments && activePart.displaySegments.length > 0,
  );

  const activePartChoiceSubjects = useMemo(() => {
    const rawChoices = attemptState?.choices as Record<string, unknown> | undefined;
    const rawEntry =
      (activePart?.ord != null ? rawChoices?.[String(activePart.ord)] : undefined) ??
      (activePart?.choice as unknown);
    return parseChoiceMap(rawEntry as Record<string, unknown> | undefined)?.subjectCodes;
  }, [activePart?.choice, activePart?.ord, attemptState?.choices]);

  const segmentUnitGroups = useMemo(
    () => (hasDisplaySegments ? groupUnitsByDisplaySegment(units) : []),
    [hasDisplaySegments, units],
  );

  const rawSubjectGroups = useMemo(
    () => (hasDisplaySegments ? [] : groupUnitsBySubject(units, activePartChoiceSubjects)),
    [activePartChoiceSubjects, hasDisplaySegments, units],
  );

  useEffect(() => {
    if (rawSubjectGroups.length === 0) return;
    const missingUnknownSubject = rawSubjectGroups.some((g) => {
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
  }, [attemptId, choiceSubjectsByCode, rawSubjectGroups, userId]);

  const subjectUnitGroups = useMemo(() => {
    return rawSubjectGroups.map((group) => {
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
  }, [choiceSubjectsByCode, locale, rawSubjectGroups, t]);

  const navSegmentsConfig = useMemo<{
    segments?: AttemptDisplaySegmentView[];
    segmentsAreExamContent: boolean;
    examContentSegmentCodes?: ReadonlySet<string>;
  }>(() => {
    if (hasDisplaySegments) {
      return {
        segments: activePart?.displaySegments,
        segmentsAreExamContent: true,
      };
    }
    if (subjectUnitGroups.length > 0) {
      const examContentCodes = new Set<string>();
      const synthesized: AttemptDisplaySegmentView[] = subjectUnitGroups.map((group, idx) => {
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
      return {
        segments: synthesized,
        segmentsAreExamContent: false,
        examContentSegmentCodes: examContentCodes,
      };
    }
    return { segments: undefined, segmentsAreExamContent: true };
  }, [activePart?.displaySegments, hasDisplaySegments, subjectUnitGroups]);

  const dirtySet = useMemo(() => new Set(saveStatus.dirtyItemIds), [saveStatus.dirtyItemIds]);

  const getAnswer = useCallback(
    (itemId: string): ApiAnswerValue | null => answersByItem[itemId] ?? null,
    [answersByItem],
  );

  const getFlagged = useCallback(
    (itemId: string): boolean => Boolean(flagsByItem[itemId]),
    [flagsByItem],
  );

  const recordAnswerUpdate = useCallback(
    (itemId: string, qType: NonNullable<AttemptItemView["questionType"]>, apiAns: ApiAnswerValue | null) => {
      setAnswersByItem((prev) => ({ ...prev, [itemId]: apiAns }));
      saveQueueRef.current?.recordAnswerChange(itemId, qType, apiAns, activePart?.partId ?? "");
    },
    [activePart?.partId],
  );

  const toggleItemFlag = useCallback(
    (itemId: string) => {
      const nextFlagged = !Boolean(flagsByItem[itemId]);
      setFlagsByItem((prev) => ({ ...prev, [itemId]: nextFlagged }));
      saveQueueRef.current?.recordFlagChange(itemId, nextFlagged);
    },
    [flagsByItem],
  );

  const navItems: QuestionNavItem[] = useMemo(() => {
    const items: QuestionNavItem[] = [];
    units.forEach((unit, uIdx) => {
      for (const leaf of unit.leafItems) {
        const id = leaf.itemId ?? "";
        if (!id) continue;
        const ans = getAnswer(id);
        items.push({
          itemId: id,
          displayNo: leaf.displayNo ?? uIdx + 1,
          unitIndex: uIdx,
          completion: classifyItemCompletion(leaf, ans),
          flagged: getFlagged(id),
          unsaved: dirtySet.has(id),
          isCurrent: id === activeLeafItemId,
        });
      }
    });
    return items;
  }, [activeLeafItemId, dirtySet, getAnswer, getFlagged, units]);

  const scrollQuestionItemIntoView = useCallback((itemId: string, fallbackUnitIndex: number) => {
    if (typeof document === "undefined") return;
    const headingEl = itemId ? document.getElementById(`${itemId}-title`) : null;
    const sectionEl = headingEl?.closest("section") ?? headingEl;
    const unitEl = document.getElementById(`attempt-unit-${fallbackUnitIndex}`);
    const targetEl = sectionEl ?? unitEl;
    if (targetEl && typeof targetEl.scrollIntoView === "function") {
      const reduceMotion =
        typeof window !== "undefined" &&
        window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
      targetEl.scrollIntoView({
        behavior: reduceMotion ? "auto" : "smooth",
        block: "start",
      });
    }
  }, []);

  const goToUnit = useCallback(
    (nextIndex: number) => {
      if (units.length === 0) return;
      const clamped = Math.max(0, Math.min(nextIndex, units.length - 1));
      const targetUnit = units[clamped];
      const itemId = targetUnit?.leafItems[0]?.itemId ?? targetUnit?.id;
      programmaticScrollUntilRef.current = Date.now() + 450;
      setUnitIndex(clamped);
      setCurrentLeafItemId(itemId ?? null);
      const partId = activePart?.partId;
      if (partId && itemId) {
        saveQueueRef.current?.setPosition({ partId, itemId }, true);
      }
      scrollQuestionItemIntoView(itemId ?? "", clamped);
    },
    [activePart?.partId, scrollQuestionItemIntoView, units],
  );

  const handleSelectNavItem = useCallback(
    (item: QuestionNavItem) => {
      programmaticScrollUntilRef.current = Date.now() + 450;
      setUnitIndex(item.unitIndex);
      setCurrentLeafItemId(item.itemId);
      const partId = activePart?.partId;
      if (partId && item.itemId) {
        saveQueueRef.current?.setPosition({ partId, itemId: item.itemId }, true);
      }
      scrollQuestionItemIntoView(item.itemId, item.unitIndex);
    },
    [activePart?.partId, scrollQuestionItemIntoView],
  );

  // Passive scroll listener to update active question ("Đang xem") while scrolling continuously
  useEffect(() => {
    if (
      typeof window === "undefined" ||
      attemptState?.state !== "IN_PROGRESS" ||
      activePart?.state !== "OPEN" ||
      units.length === 0
    ) {
      return;
    }

    let rafId: number | null = null;

    const updateActiveOnScroll = () => {
      rafId = null;
      if (Date.now() < programmaticScrollUntilRef.current) return;

      const headerBottom = headerRef.current?.getBoundingClientRect().bottom ?? 84;
      const anchorY = headerBottom + 32;

      let chosenUnitIdx: number | null = null;
      let chosenLeafId: string | null = null;
      let hasMeasurableRects = false;

      for (let uIdx = 0; uIdx < units.length; uIdx++) {
        const unit = units[uIdx]!;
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
          }
        }
      }

      if (!hasMeasurableRects || chosenUnitIdx === null) return;
      setUnitIndex((prev) => (prev === chosenUnitIdx ? prev : chosenUnitIdx));
      if (chosenLeafId) {
        setCurrentLeafItemId((prev) => (prev === chosenLeafId ? prev : chosenLeafId));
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
  }, [activePart?.state, attemptState?.state, units]);

  // Global keyboard shortcuts (AC-29)
  useEffect(() => {
    if (
      attemptState?.state !== "IN_PROGRESS" ||
      activePart?.state !== "OPEN" ||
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
        if (safeUnitIndex < units.length - 1) {
          event.preventDefault();
          goToUnit(safeUnitIndex + 1);
        }
        return;
      }

      if (isReadOnly) return;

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
          recordAnswerUpdate(activeUnit.id, "SINGLE_CHOICE", {
            type: "SINGLE_CHOICE",
            optionId: option.id,
          });
        }
      }
    };

    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [
    activeLeafItemId,
    activePart?.state,
    activeUnit,
    attemptState?.state,
    finishDialogOpen,
    goToUnit,
    isReadOnly,
    recordAnswerUpdate,
    safeUnitIndex,
    sessionSnap.status,
    submitDialogOpen,
    toggleItemFlag,
    units.length,
  ]);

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
                await reloadServerState();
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
  const finishMissingCount = activePartLeaves.filter(
    (item) => classifyItemCompletion(item, getAnswer(item.itemId ?? "")) === "blank",
  ).length;
  const finishPartialCount = activePartLeaves.filter(
    (item) => classifyItemCompletion(item, getAnswer(item.itemId ?? "")) === "partial",
  ).length;

  const allLeafItems: AttemptItemView[] = [];
  const partBreakdown: SubmitPartBreakdownRow[] = [];
  const essayWarnings: EssayUnderLimitWarning[] = [];
  let totalEssayWords = 0;
  let hasAnyEssay = false;
  let hasUnsavedEssay = false;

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
      } else {
        missingInPart += 1;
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

  const totalAnswered = allLeafItems.filter(
    (leaf) => classifyItemCompletion(leaf, getAnswer(leaf.itemId ?? "")) === "complete",
  ).length;
  const totalPartial = allLeafItems.filter(
    (leaf) => classifyItemCompletion(leaf, getAnswer(leaf.itemId ?? "")) === "partial",
  ).length;
  const totalBlank = allLeafItems.length - totalAnswered - totalPartial;
  const totalFlagged = allLeafItems.filter((leaf) => getFlagged(leaf.itemId ?? "")).length;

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

  const isFreeMode = attemptState.navigationMode === "FREE";
  const canFinishPart =
    !isFreeMode &&
    activePart?.state === "OPEN" &&
    parts.some((p) => (p.ord ?? 0) > (activePart.ord ?? 0) && p.state !== "CLOSED" && p.state !== "SKIPPED");
  const canSubmitAttempt = isFreeMode
    ? attemptState.state === "IN_PROGRESS" && activePart?.state === "OPEN"
    : activePart?.state === "OPEN" && !canFinishPart;

  async function handleConfirmPartChoice(optionCode: string, selectedSubjects?: string[]) {
    const partId = activePart?.partId;
    const sessionId = editSessionRef.current?.getSessionId();
    if (!partId || !sessionId) return;

    const targetSig = `${partId}:${optionCode}:${(selectedSubjects ?? []).join(",")}`;
    if (!choiceIdempotencyRef.current || choiceIdempotencyRef.current.target !== targetSig) {
      choiceIdempotencyRef.current = { target: targetSig, key: randomUuid() };
    }

    setChoiceSubmitting(true);
    setChoiceErrorCode(null);
    setChoiceBusySec(null);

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
        setChoiceBusySec(error instanceof AttemptApiError ? (error.retryAfterSeconds ?? 5) : 5);
        setChoiceErrorCode("RATE_LIMITED");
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
        setChoiceErrorCode(error.code ?? "generic");
      } else {
        setChoiceErrorCode("generic");
      }
    } finally {
      setChoiceSubmitting(false);
    }
  }

  async function handleRetryGeneration() {
    const partId = activePart?.partId;
    const sessionId = editSessionRef.current?.getSessionId();
    if (!partId || !sessionId) return;

    setChoiceRetrying(true);
    setChoiceErrorCode(null);
    setChoiceBusySec(null);
    try {
      await resolvedDepsRef.current.retryPartGenerationFn(attemptId, partId, sessionId, randomUuid(), {});
      await reloadServerState();
    } catch (error) {
      if (error instanceof ApiStatusError && error.status === 401) {
        void handleAttemptUnauthorized();
        return;
      }
      if (error instanceof ApiStatusError && error.status === 429) {
        setChoiceBusySec(error instanceof AttemptApiError ? (error.retryAfterSeconds ?? 5) : 5);
        setChoiceErrorCode("RATE_LIMITED");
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
        setChoiceErrorCode(error.code ?? "generic");
      } else {
        setChoiceErrorCode("generic");
      }
    } finally {
      setChoiceRetrying(false);
    }
  }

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
      setUnitIndex(0);
      setCurrentLeafItemId(null);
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

  const activeChoiceSpec =
    afterStartChoices.find(
      (c) => c.ord === activePart?.ord || (activePart?.partCode && c.partCode === activePart.partCode),
    ) ?? null;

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

  let activeAudioClosedReason: AudioClosedReason | null = null;
  if (isEvicted || sessionSnap.status === "takeover_required") {
    activeAudioClosedReason = "EVICTED";
  } else if (closedEndReason === "TIME_UP" || (remainingMs !== null && remainingMs <= 0)) {
    activeAudioClosedReason = "TIME_UP";
  } else if (
    submitDialogStatus === "submitting" ||
    closedEndReason === "SUBMITTED" ||
    CLOSED_STATES.has(attemptState.state)
  ) {
    activeAudioClosedReason = "SUBMITTED";
  } else if (
    finishDialogStatus === "submitting" ||
    activePart?.state === "CLOSED" ||
    activePart?.state === "SKIPPED"
  ) {
    activeAudioClosedReason = "PART_CLOSED";
  }

  // Đồng hồ về 0 thì khóa ngay, không chờ máy chủ đóng phần ở lần tải lại trạng thái.
  const isMatchingLocked = isReadOnly || (remainingMs !== null && remainingMs <= 0);

  const stickyTopCss =
    measuredHeaderHeight > 0
      ? `${measuredHeaderHeight + 16}px`
      : isHeaderCollapsed
        ? "3.75rem"
        : "5.25rem";

  const activePartChipLabel = activePart
    ? choiceTitleMap[activePart.ord ?? 0]?.name?.trim() ||
      activePart.partName?.trim() ||
      activePart.partCode?.trim() ||
      `#${activePart.ord ?? 1}`
    : null;

  function renderUnitCard(unit: SegmentedQuestionUnit, uIdx: number) {
    const attachments = unitAttachmentsByIndex[uIdx] ?? [];
    const hasEssayInUnit = unitHasEssay(unit);

    return (
      <div
        key={unit.id}
        id={`attempt-unit-${uIdx}`}
        data-attempt-unit=""
        data-unit-index={uIdx}
        className="rounded-2xl border border-border bg-surface p-4 shadow-xs scroll-mt-[calc(var(--attempt-sticky-top,5.5rem)+0.5rem)] [&_section]:scroll-mt-[calc(var(--attempt-sticky-top,5.5rem)+0.5rem)] sm:p-5"
      >
        {attachments.length > 0 ? (
          <div
            aria-label={t("player.attachmentsLabel")}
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
                    key={`${resolvedAssetId}:${sessionSnap.sessionId ?? "pending"}`}
                    assetId={resolvedAssetId}
                    fileName={att.fileName}
                    initialState={initialAudioState}
                    maxPlays={maxAudioPlays}
                    adapter={adapter}
                    disabled={isReadOnly || isSessionClaimPending || !sessionSnap.sessionId}
                    initializing={isSessionClaimPending}
                    closedReason={activeAudioClosedReason}
                    stopSignal={audioStopSignal}
                    isOnline={saveStatus.isOnline}
                    onStateChange={(snap) =>
                      setAudioSnapshotsByAsset((prev) => ({
                        ...prev,
                        [resolvedAssetId]: snap,
                      }))
                    }
                    onClosed={(reason) => {
                      if (reason === "TIME_UP") {
                        setClosedEndReason("TIME_UP");
                      }
                      void reloadServerStateRef.current().catch(() => undefined);
                    }}
                    onSessionRevoked={() => {
                      setAudioStopSignal((n) => n + 1);
                      editSessionRef.current?.markEvicted();
                    }}
                    onUnauthorized={() => void handleAttemptUnauthorizedRef.current()}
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
            value={buildQuestionSetKitValue(unit.childItems, getAnswer)}
            flaggedIds={Object.fromEntries(
              unit.childItems
                .map((child) => child.itemId)
                .filter((id): id is string => Boolean(id))
                .map((id) => [id, getFlagged(id)]),
            )}
            onToggleChildFlag={toggleItemFlag}
            matchUi={MATCHING_UI}
            locked={isMatchingLocked}
            scoring={attemptState?.scoringPresentation}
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
                const prevApiAns = getAnswer(cid);
                if (JSON.stringify(prevApiAns) !== JSON.stringify(nextApiAns)) {
                  recordAnswerUpdate(cid, cType, nextApiAns);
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
            value={toKitAnswer(getAnswer(unit.id))}
            flagged={getFlagged(unit.id)}
            onToggleFlag={() => toggleItemFlag(unit.id)}
            matchUi={MATCHING_UI}
            locked={isMatchingLocked}
            scoring={attemptState?.scoringPresentation}
            renderEditor={
              hasEssayInUnit
                ? (props) => <LazyEssayEditor {...props} readOnly={isReadOnly || props.readOnly} />
                : undefined
            }
            onChange={(nextValue) => {
              const qType = unit.parentItem.questionType;
              if (!qType || qType === "QUESTION_SET") return;
              recordAnswerUpdate(unit.id, qType, toApiAnswer(qType, nextValue));
            }}
          />
        )}
      </div>
    );
  }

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

          {!isHeaderCollapsed ? (
            <div className="order-3 w-full min-w-0">
            <PartNavigation
              parts={parts}
              currentPartOrd={activePart?.ord ?? null}
              navigationMode={attemptState.navigationMode ?? "SEQUENTIAL"}
              choiceMap={choiceTitleMap}
              disabled={isSessionLocked}
              onSelectPart={(ord) => {
                setSelectedPartOrd(ord);
                setUnitIndex(0);
                setCurrentLeafItemId(null);
                const targetPart = parts.find((p) => p.ord === ord);
                const targetUnits = targetPart
                  ? buildSegmentedQuestionUnits(
                      targetPart.items,
                      attemptId,
                      targetPart.displaySegments,
                    )
                  : [];
                const targetItemId = targetUnits[0]?.leafItems[0]?.itemId ?? targetUnits[0]?.id;
                if (targetPart?.partId && targetItemId) {
                  const hadDirtyItems = (saveQueueRef.current?.getDirtyItemIds().length ?? 0) > 0;
                  saveQueueRef.current?.setPosition(
                    { partId: targetPart.partId, itemId: targetItemId },
                    true,
                  );
                  if (!hadDirtyItems) {
                    void saveQueueRef.current?.flushNow();
                  }
                } else if (saveQueueRef.current && saveQueueRef.current.getDirtyItemIds().length > 0) {
                  void saveQueueRef.current.flushNow();
                }
              }}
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
        {activePart && isChoiceOrGeneratingState(activePart.state) ? (
          <PartChoiceView
            part={activePart}
            afterStartChoice={activeChoiceSpec}
            locale={locale}
            serverClock={serverClock ?? createServerClockAnchor(attemptState.serverNow)}
            errorCode={choiceErrorCode}
            busyRetryAfterSec={choiceBusySec}
            isSubmitting={choiceSubmitting}
            isRetrying={choiceRetrying}
            readOnly={isSessionLocked}
            onConfirmChoice={handleConfirmPartChoice}
            onRetryGeneration={handleRetryGeneration}
          />
        ) : units.length > 0 ? (
          <QuestionNav
            items={navItems}
            segments={navSegmentsConfig.segments}
            segmentsAreExamContent={navSegmentsConfig.segmentsAreExamContent}
            examContentSegmentCodes={navSegmentsConfig.examContentSegmentCodes}
            currentUnitIndex={safeUnitIndex}
            totalUnits={units.length}
            currentDisplayNumber={activeLeafDisplayNo}
            totalDisplayItems={navItems.length}
            onSelectUnit={(nextUnitIdx) => setUnitIndex(nextUnitIdx)}
            onSelectItem={handleSelectNavItem}
            controlsBarContainer={questionBarSlot}
            footer={<p className="text-caption text-text-muted">{t("player.shortcutHint")}</p>}
          >
            <fieldset
              key={activePart?.partId ?? activePart?.ord ?? "part"}
              disabled={isReadOnly}
              aria-disabled={isReadOnly || undefined}
              data-attempt-question-fieldset=""
              className="motion-safe:animate-content-in flex min-w-0 flex-col gap-5"
            >
              {segmentUnitGroups.length > 0
                ? segmentUnitGroups.map((group) =>
                    group.segment ? (
                      <section
                        key={group.key}
                        data-segment-group={group.segment.code ?? ""}
                        className="flex flex-col gap-4 rounded-2xl border border-border bg-subtle/45 p-3.5 sm:p-4"
                      >
                        <SegmentHeader
                          segment={group.segment}
                          isSegmentStart={true}
                          positionOffset={group.positionOffset}
                        />
                        {group.units.map(({ unit, unitIndex: uIdx }) => renderUnitCard(unit, uIdx))}
                      </section>
                    ) : (
                      group.units.map(({ unit, unitIndex: uIdx }) => renderUnitCard(unit, uIdx))
                    ),
                  )
                : subjectUnitGroups.length > 0
                  ? subjectUnitGroups.map((group, groupIdx) => {
                      const headingId = `attempt-subject-${group.subjectCode}-${groupIdx}`;
                      return (
                        <section
                          key={group.key}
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
                              <h2
                                id={headingId}
                                {...(group.isExamContent ? { "data-exam-content": "" } : {})}
                                className="min-w-0 text-title font-bold text-text"
                              >
                                {group.headingTitle}
                              </h2>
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
                    })
                  : units.map((unit, uIdx) => renderUnitCard(unit, uIdx))}
            </fieldset>
          </QuestionNav>
        ) : (
          <div className="rounded-2xl border border-border bg-surface p-8 text-center text-body text-text-muted">
            {t("player.noActiveQuestion")}
          </div>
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
              await reloadServerState();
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
        open={submitDialogOpen && sessionSnap.status !== "takeover_required"}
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
