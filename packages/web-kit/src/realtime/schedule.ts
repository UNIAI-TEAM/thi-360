import { systemClock, type Clock, type Health } from "./types";

export const SAFETY_NET_INTERVAL_MS = 60_000;
export const BACKOFF_DELAYS_MS = [5_000, 10_000, 30_000, 60_000] as const;

export function effectiveInterval(base: number, health: Health): number;
export function effectiveInterval(base: false, health: Health): false;
export function effectiveInterval(base: number | false, health: Health): number | false;
export function effectiveInterval(base: number | false, health: Health): number | false {
  if (base === false) return false;
  if (health.kind === "healthy") {
    return Math.max(base, SAFETY_NET_INTERVAL_MS);
  }
  return base;
}

export function nextBackoffDelay(attemptIndex: number): number {
  const clamped = Math.max(0, Math.min(attemptIndex, BACKOFF_DELAYS_MS.length - 1));
  return BACKOFF_DELAYS_MS[clamped] ?? SAFETY_NET_INTERVAL_MS;
}

export interface ReconnectSchedulerOptions {
  readonly clock?: Clock;
  readonly canAttempt: () => boolean;
  readonly onAttempt: () => void;
}

export interface ReconnectSnapshot {
  readonly attemptCount: number;
  readonly nextAttemptAt: number | null;
}

export type ReconnectRestoreInput =
  | { readonly kind: "persisted"; readonly snapshot: ReconnectSnapshot | null }
  | { readonly kind: "empty" }
  | { readonly kind: "unavailable" };

export interface ReconnectScheduler {
  schedule(): void;
  pause(): void;
  onCanAttemptChange(): void;
  restore(input: ReconnectRestoreInput): void;
  snapshot(): ReconnectSnapshot;
  nextAttemptAt(): number | null;
  reset(): void;
  cancel(): void;
  isScheduled(): boolean;
  isWaiting(): boolean;
  attempts(): number;
  dispose(): void;
}

export function createReconnectScheduler(options: ReconnectSchedulerOptions): ReconnectScheduler {
  const clock = options.clock ?? systemClock;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let dueAt: number | null = null;
  let attemptCount = 0;
  let waiting = false;
  let disposed = false;

  function clearTimer(): void {
    if (timer !== null) {
      clock.clearTimeout(timer);
      timer = null;
    }
  }

  function arm(): void {
    if (disposed || timer !== null) return;
    if (dueAt === null) {
      const delay = nextBackoffDelay(attemptCount);
      attemptCount += 1;
      dueAt = clock.now() + delay;
    }
    if (!options.canAttempt()) {
      waiting = true;
      return;
    }
    waiting = false;
    const delay = Math.max(0, dueAt - clock.now());
    timer = clock.setTimeout(() => {
      timer = null;
      if (disposed) return;
      if (!options.canAttempt()) {
        waiting = true;
        return;
      }
      dueAt = null;
      options.onAttempt();
    }, delay);
  }

  function pause(): void {
    if (disposed || timer === null) return;
    clearTimer();
    waiting = true;
  }

  function onCanAttemptChange(): void {
    if (disposed) return;
    if (options.canAttempt()) {
      if (waiting && timer === null) {
        arm();
      }
    } else if (timer !== null) {
      pause();
    }
  }

  function restore(input: ReconnectRestoreInput): void {
    if (disposed) return;
    clearTimer();
    if (input.kind === "unavailable") {
      waiting = dueAt !== null;
      return;
    }
    if (input.kind === "empty") {
      if (attemptCount > 0 || dueAt !== null) {
        waiting = dueAt !== null;
        return;
      }
      attemptCount = 0;
      dueAt = null;
      waiting = false;
      return;
    }
    const state = input.snapshot;
    if (state === null || (state.attemptCount <= 0 && state.nextAttemptAt === null)) {
      attemptCount = 0;
      dueAt = null;
      waiting = false;
      return;
    }
    attemptCount = Math.max(0, Math.floor(state.attemptCount));
    dueAt = state.nextAttemptAt;
    waiting = dueAt !== null;
  }

  function snapshot(): ReconnectSnapshot {
    return { attemptCount, nextAttemptAt: dueAt };
  }

  function reset(): void {
    clearTimer();
    dueAt = null;
    attemptCount = 0;
    waiting = false;
  }

  function cancel(): void {
    clearTimer();
    dueAt = null;
    waiting = false;
  }

  function dispose(): void {
    disposed = true;
    reset();
  }

  return {
    schedule: arm,
    pause,
    onCanAttemptChange,
    restore,
    snapshot,
    nextAttemptAt: () => dueAt,
    reset,
    cancel,
    isScheduled: () => timer !== null,
    isWaiting: () => waiting,
    attempts: () => attemptCount,
    dispose,
  };
}

export interface FallbackTrackerOptions {
  readonly baseInterval: number | false;
  readonly finiteSchedule?: boolean;
  readonly isVisible?: () => boolean;
  readonly onImmediateFallback: () => void;
}

export interface FallbackTracker {
  onHealth(health: Health): void;
  setBaseInterval(base: number | false): void;
  wasStretched(): boolean;
  reset(): void;
}

export function createFallbackTracker(options: FallbackTrackerOptions): FallbackTracker {
  let base = options.baseInterval;
  const finiteSchedule = options.finiteSchedule ?? false;
  const isVisible = options.isVisible ?? (() => true);
  let lastHealth: Health = { kind: "idle" };
  let fallbackPending = false;

  function isCurrentlyStretched(health: Health): boolean {
    if (finiteSchedule || base === false) return false;
    return health.kind === "healthy" && effectiveInterval(base, health) > base;
  }

  function onHealth(health: Health): void {
    lastHealth = health;

    if (isCurrentlyStretched(health)) {
      fallbackPending = true;
      return;
    }

    if (health.kind === "unhealthy") {
      if (fallbackPending) {
        fallbackPending = false;
        if (base !== false && !finiteSchedule && isVisible()) {
          options.onImmediateFallback();
        }
      }
      return;
    }

    if (health.kind === "idle") {
      fallbackPending = false;
    }
  }

  function setBaseInterval(nextBase: number | false): void {
    base = nextBase;
    if (nextBase === false) {
      fallbackPending = false;
      return;
    }
    if (lastHealth.kind === "healthy") {
      fallbackPending = isCurrentlyStretched(lastHealth);
    }
  }

  function reset(): void {
    fallbackPending = false;
    lastHealth = { kind: "idle" };
  }

  return {
    onHealth,
    setBaseInterval,
    wasStretched: () => fallbackPending,
    reset,
  };
}
