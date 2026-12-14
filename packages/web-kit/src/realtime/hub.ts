import {
  createHealthTracker,
  READY_TIMEOUT_MS,
  SILENCE_TIMEOUT_MS,
} from "./health";
import {
  createBrowserVisibilitySource,
  createLeaderCoordinator,
  createOriginStateStore,
  hasSeenSessionEventId,
  normalizeSessionEventId,
  REALTIME_CHANNEL_NAME,
  recordRecentSessionEventId,
  resolveEnvironmentPrimitives,
  resolveSharedStorage,
  type BroadcastChannelLike,
  type LeaderCoordinator,
  type SessionStopReason,
  type SharedForbiddenState,
  type SharedOriginState,
  type SharedSessionStopState,
  type StorageLike,
  type VisibilitySource,
  type WebLocksLike,
} from "./leader";
import { createReconnectScheduler, type ReconnectSnapshot } from "./schedule";
import {
  systemClock,
  type Clock,
  type Health,
  type OpenStream,
  type RealtimeHub,
  type SseFrame,
  type SyncReason,
  type Topic,
} from "./types";

export const HIDDEN_CLOSE_MS = 60_000;

export interface RealtimeHubOptions {
  readonly open: OpenStream;
  readonly principal: () => string | null;
  readonly sessionEventId?: () => string | null;
  readonly epoch?: () => number;
  readonly onEpochChange?: (listener: (epoch: number) => void) => () => void;
  readonly clock?: Clock;
  readonly locks?: WebLocksLike | null;
  readonly createChannel?: ((name: string) => BroadcastChannelLike) | null;
  readonly storage?: StorageLike | null;
  readonly visibility?: VisibilitySource;
  readonly supportsStreamingFetch?: boolean;
  readonly channelName?: string;
  readonly readyTimeoutMs?: number;
  readonly silenceTimeoutMs?: number;
  readonly hiddenCloseMs?: number;
}

interface Subscriber {
  readonly topic: Topic;
  readonly key: string | null;
  readonly onSync: (reasons: SyncReason[]) => void;
  readonly hiddenReasons: Set<SyncReason>;
}

interface ActiveStream {
  readonly abort: AbortController;
  readonly generation: number;
  principal: string | null;
  closeFn: (() => void) | null;
}

type SessionState = "active" | "logged-out" | SessionStopReason;

function hasUnsettledOpen(state: SharedOriginState): boolean {
  return state.pendingOpen !== null && state.pendingOpen.generation === state.sessionGeneration;
}

function frameMatchesSubscriber(frame: SseFrame, sub: Subscriber): boolean {
  if (frame.event !== sub.topic) return false;
  return frame.key === null || sub.key === null || frame.key === sub.key;
}

function matchesSharedRecord(
  record: { readonly principal: string | null; readonly generation: number } | null,
  originGeneration: number,
  currentPrincipal: string | null,
): boolean {
  if (record === null || currentPrincipal === null) return false;
  if (record.generation !== originGeneration) return false;
  return record.principal === null || record.principal === currentPrincipal;
}

function normalizeBackoff(snapshot: ReconnectSnapshot | null): ReconnectSnapshot | null {
  if (snapshot === null) return null;
  return snapshot.attemptCount > 0 || snapshot.nextAttemptAt !== null ? snapshot : null;
}

function createUnsupportedHub(): RealtimeHub {
  const state: Health = { kind: "unhealthy", reason: "closed" };
  return {
    subscribe: () => () => {},
    health: () => state,
    onHealth: () => () => {},
    notifySessionChange: () => {},
    notifyLogout: () => {},
    dispose: () => {},
  };
}

export function createRealtimeHub(options: RealtimeHubOptions): RealtimeHub {
  const env = resolveEnvironmentPrimitives({
    locks: options.locks,
    createChannel: options.createChannel,
    supportsStreamingFetch: options.supportsStreamingFetch,
  });

  if (!env.supportsStreamingFetch || !env.locks || !env.createChannel) {
    return createUnsupportedHub();
  }

  const clock = options.clock ?? systemClock;
  const visibility = options.visibility ?? createBrowserVisibilitySource();
  const hiddenCloseMs = options.hiddenCloseMs ?? HIDDEN_CLOSE_MS;
  const channelName = options.channelName ?? REALTIME_CHANNEL_NAME;
  const sharedStorage = resolveSharedStorage(env.locks, options.storage, env.usesNativeLocks);
  if (!sharedStorage) {
    return createUnsupportedHub();
  }
  const originState = createOriginStateStore(sharedStorage, channelName);

  const subscribers = new Set<Subscriber>();
  let disposed = false;
  let visible = visibility.isVisible();
  let lastEpoch: number | undefined = options.epoch ? options.epoch() : undefined;
  let lastSessionEventId: string | null | undefined = options.sessionEventId
    ? normalizeSessionEventId(options.sessionEventId())
    : undefined;
  let lastPrincipal: string | null = options.principal();

  const initialRead = originState.read();
  let knownSessionGeneration =
    initialRead.kind === "present" ? initialRead.state.sessionGeneration : 0;
  let storageDegraded = initialRead.kind === "unavailable";
  let unsettledOpen = false;
  let ownedPendingOpenGeneration: number | null = null;
  let pendingSessionStop: SharedSessionStopState | null = null;
  let pendingForbidden: SharedForbiddenState | null = null;
  let pendingSessionGenerationBump = false;
  let pendingSessionEventId: string | null = null;

  let activeStream: ActiveStream | null = null;
  let hiddenCloseTimer: ReturnType<typeof setTimeout> | null = null;
  let evictedGeneration: number | null = null;
  let forbidden = false;
  let sessionState: SessionState = lastPrincipal === null ? "logged-out" : "active";

  const healthTracker = createHealthTracker({
    clock,
    readyTimeoutMs: options.readyTimeoutMs ?? READY_TIMEOUT_MS,
    silenceTimeoutMs: options.silenceTimeoutMs ?? SILENCE_TIMEOUT_MS,
    onTimeout() {
      if (disposed) return;
      if (coordinator.isLeader()) {
        const streamGeneration = activeStream?.generation;
        closeActiveStream();
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
        scheduleReconnectAfterFailure(streamGeneration);
      }
    },
  });

  if (storageDegraded) {
    healthTracker.markUnhealthy("closed");
  }

  const reconnect = createReconnectScheduler({
    clock,
    canAttempt: () => canScheduleReconnect() && coordinator.isLeader(),
    onAttempt: () => {
      if (disposed || !coordinator.isLeader()) return;
      if (storageDegraded && !tryRecoverStorage()) {
        if (shouldMaintainReconnect()) {
          reconnect.schedule();
        }
        return;
      }
      openLeaderStream();
    },
  });

  const coordinator: LeaderCoordinator = createLeaderCoordinator({
    channelName,
    locks: env.locks,
    createChannel: env.createChannel,
    getSelfState: () => ({
      subscribed: subscribers.size > 0,
      visible,
      principal: options.principal(),
    }),
    onLeaderAcquired() {
      if (disposed) return;
      syncSession(false);
      if (!hasActiveSession()) {
        if (!storageDegraded) {
          coordinator.releaseLock();
        }
        return;
      }
      const readResult = originState.read();
      if (readResult.kind === "unavailable") {
        enterStorageDegraded("closed");
        evaluateLeaderState();
        return;
      }
      if (
        readResult.kind === "present" &&
        hasUnsettledOpen(readResult.state) &&
        ownedPendingOpenGeneration !== readResult.state.sessionGeneration
      ) {
        enterUnsettledOpenDegraded();
        return;
      }
      if (!forbidden) {
        if (storageDegraded) {
          reconnect.restore({ kind: "unavailable" });
        } else if (readResult.kind === "present") {
          reconnect.restore({ kind: "persisted", snapshot: readResult.state.backoff });
        } else {
          reconnect.restore({ kind: "empty" });
        }
      }
      evaluateLeaderState();
    },
    onLeaderReleased() {
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.pause();
    },
    onPeerPresenceChanged({ becameVisible }) {
      if (disposed) return;
      if (becameVisible && evictedGeneration !== null) {
        evictedGeneration = null;
      }
      ensureDesiredParticipation();
    },
    onStateQuery() {
      if (disposed || !coordinator.isLeader()) return;
      if (storageDegraded) {
        if (tryRecoverStorage()) {
          evaluateLeaderState();
          if (!coordinator.isLeader()) return;
        } else if (pendingSessionStop !== null) {
          const now = clock.now();
          coordinator.broadcastSessionStopped(
            pendingSessionStop.principal,
            pendingSessionStop.reason,
            now,
            pendingSessionStop.generation,
          );
          coordinator.broadcastState(null, healthTracker.current(), now, true);
          return;
        }
      }
      const principal = activeStream?.principal ?? options.principal();
      coordinator.broadcastState(principal, healthTracker.current(), clock.now(), storageDegraded);
    },
    onLeaderState(msg) {
      if (disposed || coordinator.isLeader()) return;
      syncSession(false);
      if (msg.storageDegraded === true) {
        storageDegraded = true;
      } else if (msg.storageDegraded === false || msg.health.kind === "healthy") {
        storageDegraded = false;
      }
      if (!hasActiveSession()) return;
      const currentPrincipal = options.principal();
      if (msg.health.kind === "healthy") {
        if (currentPrincipal === null || msg.principal !== currentPrincipal) {
          return;
        }
        evictedGeneration = null;
        forbidden = false;
        unsettledOpen = false;
        healthTracker.applyFollowerSnapshot(msg.health);
        return;
      }
      if (msg.principal !== null && currentPrincipal !== null && msg.principal !== currentPrincipal) {
        return;
      }
      if (msg.health.kind === "unhealthy") {
        if (msg.health.reason === "evicted") evictedGeneration = knownSessionGeneration;
        if (msg.health.reason === "forbidden") forbidden = true;
      }
      healthTracker.applyFollowerSnapshot(msg.health);
    },
    onLeaderFrame(msg) {
      if (disposed || coordinator.isLeader()) return;
      syncSession(false);
      if (!hasActiveSession()) return;
      const currentPrincipal = options.principal();
      if (currentPrincipal === null || msg.principal !== currentPrincipal) {
        return;
      }
      handleIncomingFrame(msg.frame, false, msg.at);
    },
    onSessionStopped(msg) {
      if (disposed) return;
      syncSession(false);
      const readResult = originState.read();
      const originGeneration =
        readResult.kind === "present" ? readResult.state.sessionGeneration : knownSessionGeneration;
      const minGeneration = Math.max(knownSessionGeneration, originGeneration);
      if (msg.sessionGeneration !== undefined && msg.sessionGeneration < minGeneration) {
        return;
      }
      const currentPrincipal = options.principal();
      if (msg.principal !== null && currentPrincipal !== null && msg.principal !== currentPrincipal) {
        return;
      }
      if (msg.sessionGeneration !== undefined && msg.sessionGeneration > knownSessionGeneration) {
        knownSessionGeneration = msg.sessionGeneration;
      }
      if (sessionState !== "active") return;
      stopSessionForLoss(msg.reason, false, currentPrincipal);
    },
  });

  function clearHiddenCloseTimer(): void {
    if (hiddenCloseTimer !== null) {
      clock.clearTimeout(hiddenCloseTimer);
      hiddenCloseTimer = null;
    }
  }

  function closeActiveStream(): void {
    const stream = activeStream;
    if (!stream) return;
    activeStream = null;
    stream.abort.abort();
    try {
      stream.closeFn?.();
    } catch {
      // Teardown close failures must not interrupt hub state transitions.
    }
  }

  function hasActiveSession(): boolean {
    return sessionState === "active" && options.principal() !== null;
  }

  function shouldMaintainReconnect(): boolean {
    return (
      !disposed &&
      hasActiveSession() &&
      evictedGeneration === null &&
      !forbidden &&
      !unsettledOpen &&
      coordinator.originHasSubscriber()
    );
  }

  function canScheduleReconnect(): boolean {
    return shouldMaintainReconnect() && coordinator.originHasVisibleTab();
  }

  function enterUnsettledOpenDegraded(): void {
    unsettledOpen = true;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    healthTracker.markUnhealthy("closed");
    if (coordinator.isLeader()) {
      coordinator.broadcastState(null, healthTracker.current(), clock.now(), true);
      coordinator.releaseLock();
    }
  }

  function handleStaleStreamOutcome(originGeneration: number): void {
    knownSessionGeneration = Math.max(knownSessionGeneration, originGeneration);
    if (ownedPendingOpenGeneration !== null && ownedPendingOpenGeneration < originGeneration) {
      ownedPendingOpenGeneration = null;
    }
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    healthTracker.markIdle();
    coordinator.releaseLock();
    ensureDesiredParticipation();
  }

  function enterStorageDegraded(reason: "closed" | "error" | "forbidden" = "closed"): void {
    storageDegraded = true;
    closeActiveStream();
    clearHiddenCloseTimer();
    if (healthTracker.current().kind !== "unhealthy") {
      healthTracker.markUnhealthy(reason);
    }
    if (coordinator.isLeader()) {
      coordinator.broadcastState(
        hasActiveSession() ? options.principal() : null,
        healthTracker.current(),
        clock.now(),
        true,
      );
    }
  }

  function tryRecoverStorage(): boolean {
    if (!storageDegraded) return true;

    const currentRead = originState.read();
    if (currentRead.kind === "unavailable") {
      return false;
    }

    if (
      currentRead.kind === "present" &&
      hasUnsettledOpen(currentRead.state) &&
      !pendingSessionGenerationBump &&
      ownedPendingOpenGeneration !== currentRead.state.sessionGeneration
    ) {
      storageDegraded = false;
      enterUnsettledOpenDegraded();
      return false;
    }

    if (
      currentRead.kind === "present" &&
      !pendingSessionGenerationBump &&
      currentRead.state.sessionGeneration > knownSessionGeneration
    ) {
      knownSessionGeneration = currentRead.state.sessionGeneration;
      if (evictedGeneration !== null && currentRead.state.sessionGeneration > evictedGeneration) {
        evictedGeneration = null;
      }
      pendingSessionStop = null;
      pendingForbidden = null;
      ownedPendingOpenGeneration = null;
      reconnect.reset();
      storageDegraded = false;
      return true;
    }

    if (
      pendingSessionStop !== null &&
      currentRead.kind === "present" &&
      currentRead.state.sessionGeneration > pendingSessionStop.generation
    ) {
      pendingSessionStop = null;
      pendingForbidden = null;
      ownedPendingOpenGeneration = null;
      storageDegraded = false;
      return true;
    }

    const normalizedBackoff = normalizeBackoff(reconnect.snapshot());
    let adoptedExisting = false;

    const result = originState.update((current) => {
      if (pendingSessionGenerationBump) {
        if (pendingSessionEventId !== null && hasSeenSessionEventId(current, pendingSessionEventId)) {
          adoptedExisting = true;
          return current;
        }
        return {
          sessionGeneration: Math.max(current.sessionGeneration + 1, knownSessionGeneration),
          sessionEventId: pendingSessionEventId,
          recentSessionEventIds:
            pendingSessionEventId !== null
              ? recordRecentSessionEventId(current.recentSessionEventIds, pendingSessionEventId)
              : current.recentSessionEventIds,
          sessionStop: pendingSessionStop,
          forbidden: pendingForbidden,
          backoff: normalizedBackoff,
          pendingOpen: null,
        };
      }
      const nextPendingOpen =
        ownedPendingOpenGeneration !== null &&
        current.pendingOpen?.generation === ownedPendingOpenGeneration
          ? null
          : current.pendingOpen;
      if (pendingSessionStop !== null) {
        if (current.sessionGeneration > pendingSessionStop.generation) {
          return current;
        }
        return {
          ...current,
          sessionStop: {
            ...pendingSessionStop,
            generation: current.sessionGeneration,
          },
          backoff: null,
          pendingOpen: nextPendingOpen,
        };
      }
      if (pendingForbidden !== null) {
        if (current.sessionGeneration > pendingForbidden.generation) {
          return current;
        }
        return {
          ...current,
          forbidden: {
            ...pendingForbidden,
            generation: current.sessionGeneration,
          },
          backoff: null,
          pendingOpen: nextPendingOpen,
        };
      }
      return {
        ...current,
        backoff: normalizedBackoff,
        pendingOpen: nextPendingOpen,
      };
    });

    if (result.kind === "failed") {
      return false;
    }

    knownSessionGeneration = Math.max(knownSessionGeneration, result.state.sessionGeneration);
    pendingSessionGenerationBump = false;
    pendingSessionEventId = null;
    pendingSessionStop = null;
    pendingForbidden = null;
    ownedPendingOpenGeneration = null;
    storageDegraded = false;
    if (adoptedExisting) {
      const livePrincipal = options.principal();
      if (hasUnsettledOpen(result.state)) {
        enterUnsettledOpenDegraded();
        return false;
      }
      if (matchesSharedRecord(result.state.sessionStop, result.state.sessionGeneration, livePrincipal)) {
        stopSessionForLoss(result.state.sessionStop!.reason, false, livePrincipal);
        return false;
      }
      if (matchesSharedRecord(result.state.forbidden, result.state.sessionGeneration, livePrincipal)) {
        forbidden = true;
        reconnect.reset();
        healthTracker.markUnhealthy("forbidden");
        return false;
      }
    }
    return true;
  }

  function clearSharedBackoff(clearPendingGeneration?: number): boolean {
    const currentRead = originState.read();
    if (currentRead.kind === "unavailable") {
      enterStorageDegraded("closed");
      return false;
    }
    if (currentRead.kind === "empty") {
      return true;
    }
    const shouldClearPending =
      clearPendingGeneration !== undefined &&
      currentRead.state.pendingOpen?.generation === clearPendingGeneration;
    if (currentRead.state.backoff === null && !shouldClearPending) {
      return true;
    }
    const result = originState.update((current) => ({
      ...current,
      backoff: null,
      pendingOpen:
        clearPendingGeneration !== undefined &&
        current.pendingOpen?.generation === clearPendingGeneration
          ? null
          : current.pendingOpen,
    }));
    if (result.kind === "failed") {
      if (shouldClearPending) {
        ownedPendingOpenGeneration = clearPendingGeneration;
      }
      enterStorageDegraded("closed");
      return false;
    }
    if (shouldClearPending && ownedPendingOpenGeneration === clearPendingGeneration) {
      ownedPendingOpenGeneration = null;
    }
    return true;
  }

  function writeSettledBackoff(
    snapshot: ReconnectSnapshot | null,
    clearPendingGeneration?: number,
  ): boolean {
    const normalized = normalizeBackoff(snapshot);
    const result = originState.update((current) => ({
      ...current,
      backoff: normalized,
      pendingOpen:
        clearPendingGeneration !== undefined &&
        current.pendingOpen?.generation === clearPendingGeneration
          ? null
          : current.pendingOpen,
    }));
    if (result.kind === "failed") {
      if (clearPendingGeneration !== undefined) {
        ownedPendingOpenGeneration = clearPendingGeneration;
      }
      enterStorageDegraded("error");
      return false;
    }
    if (clearPendingGeneration !== undefined && ownedPendingOpenGeneration === clearPendingGeneration) {
      ownedPendingOpenGeneration = null;
    }
    return true;
  }

  function settlePendingOpen(streamGeneration: number): boolean {
    const currentRead = originState.read();
    if (currentRead.kind === "unavailable") {
      ownedPendingOpenGeneration = streamGeneration;
      enterStorageDegraded("closed");
      return false;
    }
    if (
      currentRead.kind === "present" &&
      currentRead.state.pendingOpen?.generation !== streamGeneration
    ) {
      if (ownedPendingOpenGeneration === streamGeneration) {
        ownedPendingOpenGeneration = null;
      }
      return true;
    }
    const result = originState.update((current) =>
      current.pendingOpen?.generation === streamGeneration
        ? { ...current, pendingOpen: null }
        : current,
    );
    if (result.kind === "failed") {
      ownedPendingOpenGeneration = streamGeneration;
      enterStorageDegraded("closed");
      return false;
    }
    if (ownedPendingOpenGeneration === streamGeneration) {
      ownedPendingOpenGeneration = null;
    }
    return true;
  }

  function scheduleReconnectAfterFailure(streamGeneration?: number): void {
    if (!shouldMaintainReconnect()) {
      if (streamGeneration !== undefined) {
        clearSharedBackoff(streamGeneration);
      }
      return;
    }
    reconnect.schedule();
    if (!writeSettledBackoff(reconnect.snapshot(), streamGeneration)) {
      return;
    }
    if (!coordinator.originHasVisibleTab()) {
      evaluateLeaderState();
    }
  }

  function stopSessionForLoss(
    reason: SessionStopReason,
    broadcast: boolean,
    stoppedPrincipal: string | null = options.principal(),
    expectedGeneration?: number,
  ): void {
    const now = clock.now();
    if (broadcast && coordinator.isLeader()) {
      const targetGeneration = expectedGeneration ?? knownSessionGeneration;
      const writeResult = originState.update((current) => {
        if (expectedGeneration !== undefined && current.sessionGeneration !== expectedGeneration) {
          return current;
        }
        return {
          ...current,
          sessionStop: {
            reason,
            principal: stoppedPrincipal,
            generation: current.sessionGeneration,
          },
          backoff: null,
          pendingOpen:
            current.pendingOpen?.generation === current.sessionGeneration
              ? null
              : current.pendingOpen,
        };
      });
      if (
        writeResult.kind === "ok" &&
        expectedGeneration !== undefined &&
        writeResult.state.sessionGeneration !== expectedGeneration
      ) {
        handleStaleStreamOutcome(writeResult.state.sessionGeneration);
        return;
      }

      sessionState = reason;
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      for (const sub of subscribers) {
        sub.hiddenReasons.clear();
      }
      healthTracker.markUnhealthy("closed");

      if (writeResult.kind === "failed") {
        pendingSessionStop = {
          reason,
          principal: stoppedPrincipal,
          generation: targetGeneration,
        };
        if (expectedGeneration !== undefined) {
          ownedPendingOpenGeneration = expectedGeneration;
        }
        storageDegraded = true;
        coordinator.broadcastSessionStopped(stoppedPrincipal, reason, now, targetGeneration);
        coordinator.broadcastState(null, healthTracker.current(), now, true);
        return;
      }
      knownSessionGeneration = writeResult.state.sessionGeneration;
      pendingSessionStop = null;
      ownedPendingOpenGeneration = null;
      storageDegraded = false;
      coordinator.broadcastSessionStopped(
        stoppedPrincipal,
        reason,
        now,
        writeResult.state.sessionGeneration,
      );
      coordinator.broadcastState(null, healthTracker.current(), now, false);
      coordinator.releaseLock();
      return;
    }

    sessionState = reason;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    for (const sub of subscribers) {
      sub.hiddenReasons.clear();
    }
    healthTracker.markUnhealthy("closed");
    coordinator.releaseLock();
  }

  function deliverToSubscriber(sub: Subscriber, reason: SyncReason): void {
    if (!hasActiveSession() || disposed) return;
    if (!visible) {
      sub.hiddenReasons.add(reason);
      return;
    }
    sub.onSync([reason]);
  }

  function deliverAll(reason: SyncReason): void {
    if (!hasActiveSession() || disposed) return;
    for (const sub of Array.from(subscribers)) {
      deliverToSubscriber(sub, reason);
    }
  }

  function deliverMatching(frame: SseFrame): void {
    if (!hasActiveSession() || disposed) return;
    for (const sub of Array.from(subscribers)) {
      if (frameMatchesSubscriber(frame, sub)) {
        deliverToSubscriber(sub, "signal");
      }
    }
  }

  function handleIncomingFrame(
    frame: SseFrame,
    isFromLeaderStream: boolean,
    frameAt: number = clock.now(),
  ): void {
    if (frame.event === "ready") {
      evictedGeneration = null;
      forbidden = false;
      reconnect.reset();
      if (isFromLeaderStream) {
        const readResult = originState.read();
        if (readResult.kind === "unavailable") {
          enterStorageDegraded("closed");
          return;
        }
        if (
          readResult.kind === "present" &&
          (readResult.state.forbidden !== null || readResult.state.backoff !== null)
        ) {
          const cleared = originState.update((current) => ({
            ...current,
            forbidden: null,
            backoff: null,
          }));
          if (cleared.kind === "failed") {
            enterStorageDegraded("closed");
            return;
          }
        }
      }
      healthTracker.onReady(frameAt);
      if (isFromLeaderStream && activeStream?.principal) {
        coordinator.broadcastFrame(activeStream.principal, frame, frameAt);
        coordinator.broadcastState(activeStream.principal, healthTracker.current(), frameAt, false);
      }
      deliverAll("ready");
      return;
    }

    if (frame.event === "ping") {
      healthTracker.onFrame(frameAt);
      if (isFromLeaderStream && activeStream?.principal) {
        coordinator.broadcastFrame(activeStream.principal, frame, frameAt);
      }
      return;
    }

    if (frame.event === "resync") {
      healthTracker.onFrame(frameAt);
      if (isFromLeaderStream && activeStream?.principal) {
        coordinator.broadcastFrame(activeStream.principal, frame, frameAt);
      }
      deliverAll("resync");
      return;
    }

    if (frame.event === "evicted") {
      const streamGeneration = activeStream?.generation;
      evictedGeneration = streamGeneration ?? knownSessionGeneration;
      reconnect.reset();
      closeActiveStream();
      healthTracker.markUnhealthy("evicted");
      if (isFromLeaderStream) {
        clearSharedBackoff(streamGeneration);
        coordinator.broadcastState(options.principal(), healthTracker.current(), frameAt, storageDegraded);
      }
      return;
    }

    healthTracker.onFrame(frameAt);
    if (isFromLeaderStream && activeStream?.principal) {
      coordinator.broadcastFrame(activeStream.principal, frame, frameAt);
    }
    deliverMatching(frame);
  }

  function openLeaderStream(): void {
    if (disposed || !coordinator.isLeader() || activeStream !== null) return;
    if (!hasActiveSession() || evictedGeneration !== null || forbidden || unsettledOpen) return;
    if (!coordinator.originHasSubscriber() || !coordinator.originHasVisibleTab()) return;
    if (storageDegraded && !tryRecoverStorage()) {
      return;
    }

    const currentRead = originState.read();
    if (currentRead.kind === "unavailable") {
      enterStorageDegraded("closed");
      if (shouldMaintainReconnect()) {
        reconnect.schedule();
      }
      return;
    }
    if (currentRead.kind === "present") {
      const shared = currentRead.state;
      if (shared.sessionGeneration > knownSessionGeneration) {
        knownSessionGeneration = shared.sessionGeneration;
      }
      if (hasUnsettledOpen(shared)) {
        enterUnsettledOpenDegraded();
        return;
      }
      const livePrincipal = options.principal();
      if (matchesSharedRecord(shared.sessionStop, shared.sessionGeneration, livePrincipal)) {
        stopSessionForLoss(shared.sessionStop!.reason, false, livePrincipal);
        return;
      }
      if (matchesSharedRecord(shared.forbidden, shared.sessionGeneration, livePrincipal)) {
        forbidden = true;
        reconnect.reset();
        healthTracker.markUnhealthy("forbidden");
        return;
      }
    }

    const openingPrincipal = options.principal();
    if (openingPrincipal === null) return;

    const activeEventId = options.sessionEventId
      ? normalizeSessionEventId(options.sessionEventId())
      : null;
    reconnect.cancel();
    const preOpenBackoff = normalizeBackoff(reconnect.snapshot());
    const reserveResult = originState.update(
      (current) => {
        const recordInitialEvent =
          activeEventId !== null &&
          current.sessionEventId === null &&
          !hasSeenSessionEventId(current, activeEventId);
        return {
          ...current,
          ...(recordInitialEvent
            ? {
                sessionEventId: activeEventId,
                recentSessionEventIds: recordRecentSessionEventId(
                  current.recentSessionEventIds,
                  activeEventId,
                ),
              }
            : {}),
          backoff: preOpenBackoff,
          pendingOpen: { generation: current.sessionGeneration },
        };
      },
      { reserveForPrincipal: openingPrincipal },
    );
    if (reserveResult.kind === "failed") {
      enterStorageDegraded("closed");
      if (shouldMaintainReconnect()) {
        reconnect.schedule();
      }
      return;
    }

    const streamGeneration = reserveResult.state.sessionGeneration;
    knownSessionGeneration = Math.max(knownSessionGeneration, streamGeneration);

    const abort = new AbortController();
    const stream: ActiveStream = {
      abort,
      generation: streamGeneration,
      principal: openingPrincipal,
      closeFn: null,
    };
    activeStream = stream;
    clearHiddenCloseTimer();
    healthTracker.startConnecting();
    coordinator.broadcastState(stream.principal, healthTracker.current(), clock.now(), false);

    void (async () => {
      try {
        const result = await options.open(abort.signal);
        if (disposed || abort.signal.aborted || activeStream !== stream) {
          if (result.kind === "open") {
            try {
              result.close();
            } catch {
              // Teardown close failures must not surface after abort.
            }
          }
          return;
        }

        if (result.kind === "mismatch") {
          activeStream = null;
          stopSessionForLoss("mismatch", true, stream.principal, stream.generation);
          return;
        }

        if (result.kind === "rejected") {
          activeStream = null;
          if (result.status === 403) {
            const now = clock.now();
            const currentPrincipal = options.principal();
            const writeResult = originState.update((current) => {
              if (current.sessionGeneration !== stream.generation) {
                return current;
              }
              return {
                ...current,
                forbidden: {
                  principal: currentPrincipal,
                  generation: current.sessionGeneration,
                },
                backoff: null,
                pendingOpen:
                  current.pendingOpen?.generation === stream.generation
                    ? null
                    : current.pendingOpen,
              };
            });
            if (writeResult.kind === "ok" && writeResult.state.sessionGeneration !== stream.generation) {
              handleStaleStreamOutcome(writeResult.state.sessionGeneration);
              return;
            }
            forbidden = true;
            reconnect.reset();
            healthTracker.markUnhealthy("forbidden");
            if (writeResult.kind === "failed") {
              pendingForbidden = {
                principal: currentPrincipal,
                generation: stream.generation,
              };
              ownedPendingOpenGeneration = stream.generation;
              storageDegraded = true;
              coordinator.broadcastState(currentPrincipal, healthTracker.current(), now, true);
              return;
            }
            knownSessionGeneration = writeResult.state.sessionGeneration;
            pendingForbidden = null;
            ownedPendingOpenGeneration = null;
            storageDegraded = false;
            coordinator.broadcastState(currentPrincipal, healthTracker.current(), now, false);
            return;
          }
          if (result.status === 401) {
            stopSessionForLoss("unauthorized", true, stream.principal, stream.generation);
            return;
          }
          healthTracker.markUnhealthy("error");
          coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
          scheduleReconnectAfterFailure(stream.generation);
          return;
        }

        stream.closeFn = result.close;
        stream.principal = result.principal;

        const currentPrincipal = options.principal();
        if (currentPrincipal === null || result.principal !== currentPrincipal) {
          stopSessionForLoss("mismatch", true, currentPrincipal, stream.generation);
          return;
        }

        if (!settlePendingOpen(stream.generation)) {
          return;
        }

        for await (const frame of result.frames) {
          if (disposed || abort.signal.aborted || activeStream !== stream) {
            return;
          }
          const livePrincipal = options.principal();
          if (livePrincipal === null || stream.principal !== livePrincipal) {
            stopSessionForLoss("mismatch", true, livePrincipal, stream.generation);
            return;
          }
          handleIncomingFrame(frame, true);
          if (activeStream !== stream) {
            return;
          }
        }

        if (disposed || abort.signal.aborted || activeStream !== stream) {
          return;
        }
        closeActiveStream();
        healthTracker.markUnhealthy("eof");
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
        scheduleReconnectAfterFailure(stream.generation);
      } catch {
        if (disposed || abort.signal.aborted || activeStream !== stream) {
          return;
        }
        closeActiveStream();
        healthTracker.markUnhealthy("error");
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
        scheduleReconnectAfterFailure(stream.generation);
      }
    })();
  }

  function scheduleHiddenCloseIfNeeded(): void {
    if (hiddenCloseTimer !== null || disposed) return;
    hiddenCloseTimer = clock.setTimeout(() => {
      hiddenCloseTimer = null;
      if (disposed || !coordinator.isLeader() || coordinator.originHasVisibleTab()) return;
      const streamGeneration = activeStream?.generation;
      closeActiveStream();
      reconnect.reset();
      if (!clearSharedBackoff(streamGeneration)) return;
      healthTracker.markIdle();
      coordinator.broadcastState(null, healthTracker.current(), clock.now(), false);
      coordinator.releaseLock();
    }, hiddenCloseMs);
  }

  function evaluateLeaderState(): void {
    if (disposed || !coordinator.isLeader()) return;

    if (storageDegraded) {
      if (!tryRecoverStorage()) {
        if (!hasActiveSession()) {
          closeActiveStream();
          clearHiddenCloseTimer();
          reconnect.reset();
          return;
        }
        if (!coordinator.originHasSubscriber() || !coordinator.originHasVisibleTab()) {
          reconnect.pause();
          return;
        }
        if (evictedGeneration !== null || forbidden) {
          reconnect.reset();
          return;
        }
        if (!reconnect.isScheduled()) {
          const dueAt = reconnect.nextAttemptAt();
          if (dueAt !== null && dueAt > clock.now()) {
            reconnect.onCanAttemptChange();
          } else {
            reconnect.cancel();
            reconnect.schedule();
          }
        }
        return;
      }
    }

    if (!hasActiveSession()) {
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      if (sessionState === "logged-out") {
        healthTracker.markIdle();
        coordinator.broadcastState(null, healthTracker.current(), clock.now(), false);
      }
      coordinator.releaseLock();
      return;
    }

    if (!coordinator.originHasSubscriber()) {
      const streamGeneration = activeStream?.generation;
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      if (!clearSharedBackoff(streamGeneration)) return;
      healthTracker.markIdle();
      coordinator.broadcastState(null, healthTracker.current(), clock.now(), false);
      coordinator.releaseLock();
      return;
    }

    if (!coordinator.originHasVisibleTab()) {
      reconnect.pause();
      if (activeStream !== null) {
        scheduleHiddenCloseIfNeeded();
      } else if (evictedGeneration === null && !forbidden) {
        healthTracker.markIdle();
        coordinator.broadcastState(null, healthTracker.current(), clock.now(), false);
        coordinator.releaseLock();
      }
      return;
    }

    clearHiddenCloseTimer();

    if (evictedGeneration !== null || forbidden) {
      reconnect.reset();
      return;
    }

    if (unsettledOpen) {
      enterUnsettledOpenDegraded();
      return;
    }

    if (activeStream !== null) {
      return;
    }

    if (reconnect.isScheduled()) {
      return;
    }

    if (reconnect.isWaiting()) {
      const dueAt = reconnect.nextAttemptAt();
      if (dueAt !== null && dueAt > clock.now()) {
        reconnect.onCanAttemptChange();
        return;
      }
    }

    openLeaderStream();
  }

  function ensureDesiredParticipation(): void {
    if (disposed) return;
    if (!hasActiveSession() || unsettledOpen) {
      if (coordinator.isLeader() && storageDegraded && !unsettledOpen) {
        evaluateLeaderState();
        return;
      }
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      coordinator.releaseLock();
      return;
    }

    if (coordinator.isLeader()) {
      evaluateLeaderState();
      return;
    }

    if (subscribers.size > 0 && coordinator.originHasVisibleTab()) {
      coordinator.ensureLockRequested();
    } else {
      coordinator.releaseLock();
    }
  }

  function applyLogout(): void {
    sessionState = "logged-out";
    evictedGeneration = null;
    forbidden = false;
    unsettledOpen = false;
    ownedPendingOpenGeneration = null;
    pendingForbidden = null;
    pendingSessionGenerationBump = false;
    pendingSessionEventId = null;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    if (!storageDegraded) {
      clearSharedBackoff();
    }
    for (const sub of subscribers) {
      sub.hiddenReasons.clear();
    }
    healthTracker.markIdle();
    coordinator.broadcastState(null, healthTracker.current(), clock.now(), storageDegraded);
    if (!storageDegraded || pendingSessionStop === null) {
      coordinator.releaseLock();
    }
  }

  function adoptExistingSession(principal: string, shared: SharedOriginState): void {
    const switchedGeneration = shared.sessionGeneration > knownSessionGeneration;
    const wasInactiveOrStopped = sessionState !== "active" || lastPrincipal !== principal;
    const evictedFromOlderGeneration =
      evictedGeneration !== null && shared.sessionGeneration > evictedGeneration;
    lastPrincipal = principal;
    knownSessionGeneration = Math.max(knownSessionGeneration, shared.sessionGeneration);
    pendingSessionGenerationBump = false;
    pendingSessionEventId = null;
    storageDegraded = false;

    if (activeStream !== null && activeStream.generation < shared.sessionGeneration) {
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
    }
    if (
      ownedPendingOpenGeneration !== null &&
      ownedPendingOpenGeneration < shared.sessionGeneration
    ) {
      ownedPendingOpenGeneration = null;
    }

    if (matchesSharedRecord(shared.sessionStop, shared.sessionGeneration, principal)) {
      pendingSessionStop = null;
      pendingForbidden = null;
      forbidden = false;
      evictedGeneration = null;
      unsettledOpen = false;
      stopSessionForLoss(shared.sessionStop!.reason, false, principal);
      return;
    }

    if (matchesSharedRecord(shared.forbidden, shared.sessionGeneration, principal)) {
      sessionState = "active";
      evictedGeneration = null;
      unsettledOpen = false;
      pendingSessionStop = null;
      pendingForbidden = null;
      forbidden = true;
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      healthTracker.markUnhealthy("forbidden");
      coordinator.broadcastPresence(false);
      ensureDesiredParticipation();
      return;
    }

    if (
      switchedGeneration ||
      wasInactiveOrStopped ||
      forbidden ||
      evictedFromOlderGeneration ||
      (unsettledOpen && !hasUnsettledOpen(shared))
    ) {
      sessionState = "active";
      if (switchedGeneration || wasInactiveOrStopped || evictedFromOlderGeneration) {
        evictedGeneration = null;
      }
      forbidden = false;
      pendingSessionStop = null;
      pendingForbidden = null;
      if (!hasUnsettledOpen(shared)) {
        unsettledOpen = false;
      }
      reconnect.reset();
      if (
        activeStream === null &&
        evictedGeneration === null &&
        (wasInactiveOrStopped || healthTracker.current().kind === "unhealthy")
      ) {
        healthTracker.markIdle();
      }
    }

    coordinator.broadcastPresence(false);
    if (!coordinator.isLeader() && subscribers.size > 0) {
      coordinator.queryState();
    }
    ensureDesiredParticipation();
  }

  function applyNewSession(principal: string, eventId: string | null): void {
    if (eventId !== null) {
      const preRead = originState.read();
      if (preRead.kind === "present" && hasSeenSessionEventId(preRead.state, eventId)) {
        adoptExistingSession(principal, preRead.state);
        return;
      }
    }

    lastPrincipal = principal;
    sessionState = "active";
    evictedGeneration = null;
    forbidden = false;
    unsettledOpen = false;
    ownedPendingOpenGeneration = null;
    pendingSessionStop = null;
    pendingForbidden = null;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();

    const writeResult = originState.update((current) => ({
      sessionGeneration: Math.max(current.sessionGeneration, knownSessionGeneration) + 1,
      sessionEventId: eventId,
      recentSessionEventIds:
        eventId !== null
          ? recordRecentSessionEventId(current.recentSessionEventIds, eventId)
          : current.recentSessionEventIds,
      sessionStop: null,
      forbidden: null,
      backoff: null,
      pendingOpen: null,
    }));

    if (writeResult.kind === "failed") {
      knownSessionGeneration += 1;
      pendingSessionGenerationBump = true;
      pendingSessionEventId = eventId;
      storageDegraded = true;
      healthTracker.markUnhealthy("closed");
    } else {
      knownSessionGeneration = writeResult.state.sessionGeneration;
      pendingSessionGenerationBump = false;
      pendingSessionEventId = null;
      storageDegraded = false;
      healthTracker.markIdle();
    }
    coordinator.broadcastPresence(false);
    if (!coordinator.isLeader() && subscribers.size > 0) {
      coordinator.queryState();
    }
    ensureDesiredParticipation();
  }

  function syncSharedSessionState(currentPrincipal: string | null): void {
    if (sessionState !== "active" || currentPrincipal === null) return;
    const readResult = originState.read();
    if (readResult.kind === "unavailable") {
      enterStorageDegraded("closed");
      return;
    }
    if (readResult.kind === "empty") return;
    const shared = readResult.state;
    const currentEventId = options.sessionEventId
      ? normalizeSessionEventId(options.sessionEventId())
      : null;
    if (
      !storageDegraded &&
      currentEventId !== null &&
      shared.sessionEventId !== null &&
      pendingSessionEventId !== currentEventId &&
      !hasSeenSessionEventId(shared, currentEventId)
    ) {
      applyNewSession(currentPrincipal, currentEventId);
      return;
    }
    const prevKnownGeneration = knownSessionGeneration;
    if (shared.sessionGeneration > knownSessionGeneration) {
      knownSessionGeneration = shared.sessionGeneration;
      if (unsettledOpen && !hasUnsettledOpen(shared)) {
        unsettledOpen = false;
      }
    }
    if (matchesSharedRecord(shared.sessionStop, shared.sessionGeneration, currentPrincipal)) {
      evictedGeneration = null;
      stopSessionForLoss(shared.sessionStop!.reason, false, currentPrincipal);
      return;
    }
    if (!forbidden && matchesSharedRecord(shared.forbidden, shared.sessionGeneration, currentPrincipal)) {
      evictedGeneration = null;
      forbidden = true;
      reconnect.reset();
      healthTracker.markUnhealthy("forbidden");
      return;
    }
    if (
      shared.sessionGeneration > prevKnownGeneration &&
      evictedGeneration !== null &&
      shared.sessionGeneration > evictedGeneration
    ) {
      evictedGeneration = null;
      if (activeStream === null && healthTracker.current().kind === "unhealthy") {
        healthTracker.markIdle();
      }
    }
  }

  function syncSession(explicitNotification: boolean, explicitEventId?: string): void {
    if (disposed) return;
    const currentPrincipal = options.principal();
    const explicitId = normalizeSessionEventId(explicitEventId);
    const optionId = options.sessionEventId
      ? normalizeSessionEventId(options.sessionEventId())
      : null;
    const epochChanged = options.epoch !== undefined && options.epoch() !== lastEpoch;
    if (options.epoch) {
      lastEpoch = options.epoch();
    }
    const eventIdChanged =
      options.sessionEventId !== undefined &&
      optionId !== null &&
      optionId !== lastSessionEventId;
    if (options.sessionEventId) {
      lastSessionEventId = optionId;
    }

    if (currentPrincipal === null) {
      if (epochChanged || sessionState !== "logged-out" || lastPrincipal !== null) {
        lastPrincipal = null;
        applyLogout();
      }
      return;
    }

    if (explicitId !== null) {
      applyNewSession(currentPrincipal, explicitId);
      return;
    }

    if (eventIdChanged) {
      applyNewSession(currentPrincipal, optionId);
      return;
    }

    if (options.epoch) {
      if (epochChanged) {
        applyNewSession(currentPrincipal, optionId);
        return;
      }
      syncSharedSessionState(currentPrincipal);
      return;
    }

    if (options.sessionEventId && optionId !== null) {
      syncSharedSessionState(currentPrincipal);
      return;
    }

    if (explicitNotification || currentPrincipal !== lastPrincipal) {
      applyNewSession(currentPrincipal, null);
      return;
    }

    syncSharedSessionState(currentPrincipal);
  }

  if (visible) {
    coordinator.broadcastPresence(false);
  }

  const unsubVisibility = visibility.subscribe((nextVisible) => {
    if (disposed || nextVisible === visible) return;
    const becameVisible = !visible && nextVisible;
    visible = nextVisible;

    if (becameVisible) {
      if (evictedGeneration !== null) {
        evictedGeneration = null;
      }
      coordinator.broadcastPresence(true);
      syncSession(false);
      ensureDesiredParticipation();

      if (hasActiveSession()) {
        for (const sub of Array.from(subscribers)) {
          const reasons = new Set<SyncReason>(sub.hiddenReasons);
          sub.hiddenReasons.clear();
          reasons.add("visible");
          sub.onSync(Array.from(reasons));
        }
      }
    } else {
      coordinator.broadcastPresence(false);
      if (coordinator.isLeader()) {
        evaluateLeaderState();
      }
    }
  });

  const unsubEpoch = options.onEpochChange?.(() => {
    syncSession(true);
  });

  function subscribe(
    topic: Topic,
    key: string | null,
    onSync: (reasons: SyncReason[]) => void,
  ): () => void {
    if (disposed) return () => {};
    syncSession(false);

    const wasEmpty = subscribers.size === 0;
    const sub: Subscriber = { topic, key, onSync, hiddenReasons: new Set() };
    subscribers.add(sub);

    if (wasEmpty) {
      coordinator.broadcastPresence(false);
      if (!coordinator.isLeader()) {
        coordinator.queryState();
      }
    }
    ensureDesiredParticipation();

    return () => {
      if (!subscribers.delete(sub)) return;
      sub.hiddenReasons.clear();
      if (subscribers.size === 0) {
        coordinator.broadcastPresence(false);
        ensureDesiredParticipation();
      }
    };
  }

  function dispose(): void {
    if (disposed) return;
    disposed = true;
    unsubVisibility();
    unsubEpoch?.();
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.dispose();
    coordinator.dispose();
    healthTracker.dispose();
    subscribers.clear();
  }

  return {
    subscribe,
    health: () => healthTracker.current(),
    onHealth: (listener) => healthTracker.onChange(listener),
    notifySessionChange: (sessionEventId?: string) => syncSession(true, sessionEventId),
    notifyLogout: () => {
      if (disposed) return;
      if (options.epoch) {
        lastEpoch = options.epoch();
      }
      if (options.sessionEventId) {
        lastSessionEventId = normalizeSessionEventId(options.sessionEventId());
      }
      lastPrincipal = null;
      applyLogout();
    },
    dispose,
  };
}
