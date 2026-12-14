import {
  createHealthTracker,
  READY_TIMEOUT_MS,
  SILENCE_TIMEOUT_MS,
} from "./health";
import {
  createBrowserVisibilitySource,
  createLeaderCoordinator,
  createOriginStateStore,
  REALTIME_CHANNEL_NAME,
  resolveEnvironmentPrimitives,
  resolveSharedStorage,
  type BroadcastChannelLike,
  type LeaderCoordinator,
  type SessionStopReason,
  type SharedForbiddenState,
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
  principal: string | null;
  closeFn: (() => void) | null;
}

type SessionState = "active" | "logged-out" | SessionStopReason;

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
  let lastPrincipal: string | null = options.principal();

  const initialRead = originState.read();
  let knownSessionGeneration =
    initialRead.kind === "present" ? initialRead.state.sessionGeneration : 0;
  let storageDegraded = initialRead.kind === "unavailable";
  let pendingSessionStop: SharedSessionStopState | null = null;
  let pendingForbidden: SharedForbiddenState | null = null;
  let pendingSessionGenerationBump = false;

  let activeStream: ActiveStream | null = null;
  let hiddenCloseTimer: ReturnType<typeof setTimeout> | null = null;
  let evicted = false;
  let forbidden = false;
  let sessionState: SessionState = lastPrincipal === null ? "logged-out" : "active";

  const healthTracker = createHealthTracker({
    clock,
    readyTimeoutMs: options.readyTimeoutMs ?? READY_TIMEOUT_MS,
    silenceTimeoutMs: options.silenceTimeoutMs ?? SILENCE_TIMEOUT_MS,
    onTimeout() {
      if (disposed) return;
      if (coordinator.isLeader()) {
        closeActiveStream();
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
        scheduleReconnectAfterFailure();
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
      if (becameVisible && evicted) {
        evicted = false;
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
        evicted = false;
        forbidden = false;
        healthTracker.applyFollowerSnapshot(msg.health);
        return;
      }
      if (msg.principal !== null && currentPrincipal !== null && msg.principal !== currentPrincipal) {
        return;
      }
      if (msg.health.kind === "unhealthy") {
        if (msg.health.reason === "evicted") evicted = true;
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
      !evicted &&
      !forbidden &&
      coordinator.originHasSubscriber()
    );
  }

  function canScheduleReconnect(): boolean {
    return shouldMaintainReconnect() && coordinator.originHasVisibleTab();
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
      pendingSessionStop !== null &&
      currentRead.kind === "present" &&
      currentRead.state.sessionGeneration > pendingSessionStop.generation
    ) {
      pendingSessionStop = null;
      pendingForbidden = null;
      storageDegraded = false;
      return true;
    }

    const normalizedBackoff = normalizeBackoff(reconnect.snapshot());

    const result = originState.update((current) => {
      if (pendingSessionGenerationBump) {
        return {
          sessionGeneration: Math.max(current.sessionGeneration + 1, knownSessionGeneration),
          sessionStop: pendingSessionStop,
          forbidden: pendingForbidden,
          backoff: normalizedBackoff,
        };
      }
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
        };
      }
      return {
        ...current,
        backoff: normalizedBackoff,
      };
    });

    if (result.kind === "failed") {
      return false;
    }

    knownSessionGeneration = Math.max(knownSessionGeneration, result.state.sessionGeneration);
    pendingSessionGenerationBump = false;
    pendingSessionStop = null;
    pendingForbidden = null;
    storageDegraded = false;
    return true;
  }

  function writeSharedBackoff(snapshot: ReconnectSnapshot | null): boolean {
    const normalized = normalizeBackoff(snapshot);
    if (normalized === null) {
      const currentRead = originState.read();
      if (currentRead.kind === "unavailable") {
        enterStorageDegraded("closed");
        return false;
      }
      if (currentRead.kind === "empty" || currentRead.state.backoff === null) {
        return true;
      }
    }
    const result = originState.update((current) => ({
      ...current,
      backoff: normalized,
    }));
    if (result.kind === "failed") {
      enterStorageDegraded("error");
      return false;
    }
    return true;
  }

  function scheduleReconnectAfterFailure(): void {
    if (!shouldMaintainReconnect()) return;
    reconnect.schedule();
    if (!writeSharedBackoff(reconnect.snapshot())) {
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
  ): void {
    sessionState = reason;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    for (const sub of subscribers) {
      sub.hiddenReasons.clear();
    }
    healthTracker.markUnhealthy("closed");
    const now = clock.now();
    if (broadcast && coordinator.isLeader()) {
      const writeResult = originState.update((current) => ({
        ...current,
        sessionStop: {
          reason,
          principal: stoppedPrincipal,
          generation: current.sessionGeneration,
        },
        backoff: null,
      }));
      if (writeResult.kind === "failed") {
        const stoppedGeneration = knownSessionGeneration;
        pendingSessionStop = {
          reason,
          principal: stoppedPrincipal,
          generation: stoppedGeneration,
        };
        storageDegraded = true;
        coordinator.broadcastSessionStopped(stoppedPrincipal, reason, now, stoppedGeneration);
        coordinator.broadcastState(null, healthTracker.current(), now, true);
        return;
      }
      knownSessionGeneration = writeResult.state.sessionGeneration;
      pendingSessionStop = null;
      storageDegraded = false;
      coordinator.broadcastSessionStopped(
        stoppedPrincipal,
        reason,
        now,
        writeResult.state.sessionGeneration,
      );
      coordinator.broadcastState(null, healthTracker.current(), now, false);
    }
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
      evicted = false;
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
      evicted = true;
      reconnect.reset();
      closeActiveStream();
      healthTracker.markUnhealthy("evicted");
      if (isFromLeaderStream) {
        writeSharedBackoff(null);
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
    if (!hasActiveSession() || evicted || forbidden) return;
    if (!coordinator.originHasSubscriber() || !coordinator.originHasVisibleTab()) return;
    if (storageDegraded && !tryRecoverStorage()) {
      return;
    }

    reconnect.cancel();
    if (!writeSharedBackoff(reconnect.snapshot())) {
      if (shouldMaintainReconnect()) {
        reconnect.schedule();
      }
      return;
    }

    const abort = new AbortController();
    const stream: ActiveStream = {
      abort,
      principal: options.principal(),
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
          stopSessionForLoss("mismatch", true, stream.principal);
          return;
        }

        if (result.kind === "rejected") {
          activeStream = null;
          if (result.status === 403) {
            forbidden = true;
            reconnect.reset();
            const now = clock.now();
            const currentPrincipal = options.principal();
            const writeResult = originState.update((current) => ({
              ...current,
              forbidden: {
                principal: currentPrincipal,
                generation: current.sessionGeneration,
              },
              backoff: null,
            }));
            healthTracker.markUnhealthy("forbidden");
            if (writeResult.kind === "failed") {
              pendingForbidden = {
                principal: currentPrincipal,
                generation: knownSessionGeneration,
              };
              storageDegraded = true;
              coordinator.broadcastState(currentPrincipal, healthTracker.current(), now, true);
              return;
            }
            knownSessionGeneration = writeResult.state.sessionGeneration;
            pendingForbidden = null;
            storageDegraded = false;
            coordinator.broadcastState(currentPrincipal, healthTracker.current(), now, false);
            return;
          }
          if (result.status === 401) {
            stopSessionForLoss("unauthorized", true, stream.principal);
            return;
          }
          healthTracker.markUnhealthy("error");
          coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
          scheduleReconnectAfterFailure();
          return;
        }

        stream.closeFn = result.close;
        stream.principal = result.principal;

        const currentPrincipal = options.principal();
        if (currentPrincipal === null || result.principal !== currentPrincipal) {
          stopSessionForLoss("mismatch", true, currentPrincipal);
          return;
        }

        for await (const frame of result.frames) {
          if (disposed || abort.signal.aborted || activeStream !== stream) {
            return;
          }
          const livePrincipal = options.principal();
          if (livePrincipal === null || stream.principal !== livePrincipal) {
            stopSessionForLoss("mismatch", true, livePrincipal);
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
        scheduleReconnectAfterFailure();
      } catch {
        if (disposed || abort.signal.aborted || activeStream !== stream) {
          return;
        }
        closeActiveStream();
        healthTracker.markUnhealthy("error");
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now(), storageDegraded);
        scheduleReconnectAfterFailure();
      }
    })();
  }

  function scheduleHiddenCloseIfNeeded(): void {
    if (hiddenCloseTimer !== null || disposed) return;
    hiddenCloseTimer = clock.setTimeout(() => {
      hiddenCloseTimer = null;
      if (disposed || !coordinator.isLeader() || coordinator.originHasVisibleTab()) return;
      closeActiveStream();
      reconnect.reset();
      if (!writeSharedBackoff(null)) return;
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
        if (evicted || forbidden) {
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
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      if (!writeSharedBackoff(null)) return;
      healthTracker.markIdle();
      coordinator.broadcastState(null, healthTracker.current(), clock.now(), false);
      coordinator.releaseLock();
      return;
    }

    if (!coordinator.originHasVisibleTab()) {
      reconnect.pause();
      if (activeStream !== null) {
        scheduleHiddenCloseIfNeeded();
      } else if (!evicted && !forbidden) {
        healthTracker.markIdle();
        coordinator.broadcastState(null, healthTracker.current(), clock.now(), false);
        coordinator.releaseLock();
      }
      return;
    }

    clearHiddenCloseTimer();

    if (evicted || forbidden) {
      reconnect.reset();
      writeSharedBackoff(null);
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
    if (!hasActiveSession()) {
      if (coordinator.isLeader() && storageDegraded) {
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
    evicted = false;
    forbidden = false;
    pendingForbidden = null;
    pendingSessionGenerationBump = false;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    if (!storageDegraded) {
      writeSharedBackoff(null);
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

  function applyNewSession(principal: string): void {
    lastPrincipal = principal;
    sessionState = "active";
    evicted = false;
    forbidden = false;
    pendingSessionStop = null;
    pendingForbidden = null;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    const writeResult = originState.update((current) => ({
      sessionGeneration: Math.max(current.sessionGeneration, knownSessionGeneration) + 1,
      sessionStop: null,
      forbidden: null,
      backoff: null,
    }));
    if (writeResult.kind === "failed") {
      knownSessionGeneration += 1;
      pendingSessionGenerationBump = true;
      storageDegraded = true;
      healthTracker.markUnhealthy("closed");
    } else {
      knownSessionGeneration = writeResult.state.sessionGeneration;
      pendingSessionGenerationBump = false;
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
    if (shared.sessionGeneration > knownSessionGeneration) {
      knownSessionGeneration = shared.sessionGeneration;
    }
    if (matchesSharedRecord(shared.sessionStop, shared.sessionGeneration, currentPrincipal)) {
      stopSessionForLoss(shared.sessionStop!.reason, false, currentPrincipal);
      return;
    }
    if (!forbidden && matchesSharedRecord(shared.forbidden, shared.sessionGeneration, currentPrincipal)) {
      forbidden = true;
      reconnect.reset();
      healthTracker.markUnhealthy("forbidden");
    }
  }

  function syncSession(explicitNotification: boolean): void {
    if (disposed) return;
    const currentPrincipal = options.principal();

    if (options.epoch) {
      const currentEpoch = options.epoch();
      if (currentEpoch !== lastEpoch) {
        lastEpoch = currentEpoch;
        if (currentPrincipal === null) {
          lastPrincipal = null;
          applyLogout();
        } else {
          applyNewSession(currentPrincipal);
        }
        return;
      }
      if (currentPrincipal === null && sessionState !== "logged-out") {
        lastPrincipal = null;
        applyLogout();
        return;
      }
      syncSharedSessionState(currentPrincipal);
      return;
    }

    if (currentPrincipal === null) {
      if (sessionState !== "logged-out" || lastPrincipal !== null) {
        lastPrincipal = null;
        applyLogout();
      }
      return;
    }

    if (explicitNotification || currentPrincipal !== lastPrincipal) {
      applyNewSession(currentPrincipal);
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
      if (evicted) {
        evicted = false;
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
    notifySessionChange: () => syncSession(true),
    notifyLogout: () => {
      if (disposed) return;
      if (options.epoch) {
        lastEpoch = options.epoch();
      }
      lastPrincipal = null;
      applyLogout();
    },
    dispose,
  };
}
