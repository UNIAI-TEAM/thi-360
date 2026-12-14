import {
  createHealthTracker,
  READY_TIMEOUT_MS,
  SILENCE_TIMEOUT_MS,
} from "./health";
import {
  createBrowserVisibilitySource,
  createLeaderCoordinator,
  REALTIME_CHANNEL_NAME,
  resolveEnvironmentPrimitives,
  type BroadcastChannelLike,
  type LeaderCoordinator,
  type SessionStopReason,
  type VisibilitySource,
  type WebLocksLike,
} from "./leader";
import { createReconnectScheduler } from "./schedule";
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

  const subscribers = new Set<Subscriber>();
  let disposed = false;
  let visible = visibility.isVisible();
  let lastEpoch: number | undefined = options.epoch ? options.epoch() : undefined;
  let lastPrincipal: string | null = options.principal();

  let activeStream: ActiveStream | null = null;
  let hiddenCloseTimer: ReturnType<typeof setTimeout> | null = null;
  let evicted = false;
  let forbidden = false;
  let sessionState: SessionState = lastPrincipal === null ? "logged-out" : "active";
  let sessionStartedAt = -Infinity;

  const healthTracker = createHealthTracker({
    clock,
    readyTimeoutMs: options.readyTimeoutMs ?? READY_TIMEOUT_MS,
    silenceTimeoutMs: options.silenceTimeoutMs ?? SILENCE_TIMEOUT_MS,
    onTimeout() {
      if (disposed) return;
      if (coordinator.isLeader()) {
        closeActiveStream();
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now());
        if (canScheduleReconnect()) {
          reconnect.schedule();
        }
      }
    },
  });

  const reconnect = createReconnectScheduler({
    clock,
    canAttempt: () => canScheduleReconnect() && coordinator.isLeader(),
    onAttempt: () => {
      if (!disposed && coordinator.isLeader()) {
        openLeaderStream();
      }
    },
  });

  const coordinator: LeaderCoordinator = createLeaderCoordinator({
    channelName: options.channelName ?? REALTIME_CHANNEL_NAME,
    locks: env.locks,
    createChannel: env.createChannel,
    getSelfState: () => ({
      subscribed: subscribers.size > 0,
      visible,
      principal: options.principal(),
    }),
    onLeaderAcquired() {
      if (disposed) return;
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
      const principal = activeStream?.principal ?? options.principal();
      coordinator.broadcastState(principal, healthTracker.current(), clock.now());
    },
    onLeaderState(msg) {
      if (disposed || coordinator.isLeader()) return;
      syncSession(false);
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
      const currentPrincipal = options.principal();
      if (currentPrincipal === null || msg.principal !== currentPrincipal) {
        return;
      }
      handleIncomingFrame(msg.frame, false);
    },
    onSessionStopped(msg) {
      if (disposed) return;
      syncSession(false);
      if (msg.sentAt < sessionStartedAt) return;
      const currentPrincipal = options.principal();
      if (msg.principal !== null && currentPrincipal !== null && msg.principal !== currentPrincipal) {
        return;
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
      coordinator.broadcastSessionStopped(stoppedPrincipal, reason, now);
      coordinator.broadcastState(null, healthTracker.current(), now);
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

  function handleIncomingFrame(frame: SseFrame, isFromLeaderStream: boolean): void {
    const now = clock.now();
    if (frame.event === "ready") {
      evicted = false;
      forbidden = false;
      reconnect.reset();
      healthTracker.onReady(now);
      if (isFromLeaderStream && activeStream?.principal) {
        coordinator.broadcastFrame(activeStream.principal, frame, now);
        coordinator.broadcastState(activeStream.principal, healthTracker.current(), now);
      }
      deliverAll("ready");
      return;
    }

    if (frame.event === "ping") {
      healthTracker.onFrame(now);
      if (isFromLeaderStream && activeStream?.principal) {
        coordinator.broadcastFrame(activeStream.principal, frame, now);
      }
      return;
    }

    if (frame.event === "resync") {
      healthTracker.onFrame(now);
      if (isFromLeaderStream && activeStream?.principal) {
        coordinator.broadcastFrame(activeStream.principal, frame, now);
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
        coordinator.broadcastState(options.principal(), healthTracker.current(), now);
      }
      return;
    }

    healthTracker.onFrame(now);
    if (isFromLeaderStream && activeStream?.principal) {
      coordinator.broadcastFrame(activeStream.principal, frame, now);
    }
    deliverMatching(frame);
  }

  function openLeaderStream(): void {
    if (disposed || !coordinator.isLeader() || activeStream !== null) return;
    if (!hasActiveSession() || evicted || forbidden) return;
    if (!coordinator.originHasSubscriber() || !coordinator.originHasVisibleTab()) return;

    const abort = new AbortController();
    const stream: ActiveStream = {
      abort,
      principal: options.principal(),
      closeFn: null,
    };
    activeStream = stream;
    reconnect.cancel();
    clearHiddenCloseTimer();
    healthTracker.startConnecting();
    coordinator.broadcastState(stream.principal, healthTracker.current(), clock.now());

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
            healthTracker.markUnhealthy("forbidden");
            coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now());
            return;
          }
          if (result.status === 401) {
            stopSessionForLoss("unauthorized", true, stream.principal);
            return;
          }
          healthTracker.markUnhealthy("error");
          coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now());
          if (shouldMaintainReconnect()) {
            reconnect.schedule();
            if (!coordinator.originHasVisibleTab()) {
              evaluateLeaderState();
            }
          }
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
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now());
        if (shouldMaintainReconnect()) {
          reconnect.schedule();
          if (!coordinator.originHasVisibleTab()) {
            evaluateLeaderState();
          }
        }
      } catch {
        if (disposed || abort.signal.aborted || activeStream !== stream) {
          return;
        }
        closeActiveStream();
        healthTracker.markUnhealthy("error");
        coordinator.broadcastState(options.principal(), healthTracker.current(), clock.now());
        if (shouldMaintainReconnect()) {
          reconnect.schedule();
          if (!coordinator.originHasVisibleTab()) {
            evaluateLeaderState();
          }
        }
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
      healthTracker.markIdle();
      coordinator.broadcastState(null, healthTracker.current(), clock.now());
      coordinator.releaseLock();
    }, hiddenCloseMs);
  }

  function evaluateLeaderState(): void {
    if (disposed || !coordinator.isLeader()) return;

    if (!hasActiveSession() || !coordinator.originHasSubscriber()) {
      closeActiveStream();
      clearHiddenCloseTimer();
      reconnect.reset();
      healthTracker.markIdle();
      coordinator.broadcastState(null, healthTracker.current(), clock.now());
      coordinator.releaseLock();
      return;
    }

    if (!coordinator.originHasVisibleTab()) {
      reconnect.pause();
      if (activeStream !== null) {
        scheduleHiddenCloseIfNeeded();
      } else if (!evicted && !forbidden) {
        healthTracker.markIdle();
        coordinator.broadcastState(null, healthTracker.current(), clock.now());
        coordinator.releaseLock();
      }
      return;
    }

    clearHiddenCloseTimer();

    if (evicted || forbidden) {
      reconnect.reset();
      return;
    }

    if (activeStream !== null) {
      return;
    }

    if (reconnect.isScheduled()) {
      return;
    }

    if (reconnect.isWaiting()) {
      reconnect.onCanAttemptChange();
      return;
    }

    openLeaderStream();
  }

  function ensureDesiredParticipation(): void {
    if (disposed) return;
    if (!hasActiveSession()) {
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
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    for (const sub of subscribers) {
      sub.hiddenReasons.clear();
    }
    healthTracker.markIdle();
    coordinator.broadcastState(null, healthTracker.current(), clock.now());
    coordinator.releaseLock();
  }

  function applyNewSession(principal: string): void {
    lastPrincipal = principal;
    sessionState = "active";
    sessionStartedAt = clock.now();
    evicted = false;
    forbidden = false;
    closeActiveStream();
    clearHiddenCloseTimer();
    reconnect.reset();
    healthTracker.markIdle();
    coordinator.broadcastPresence(false);
    if (!coordinator.isLeader() && subscribers.size > 0) {
      coordinator.queryState();
    }
    ensureDesiredParticipation();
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
      }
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
    }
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
