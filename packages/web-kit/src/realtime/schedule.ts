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

export interface ReconnectScheduler {
  schedule(): void;
  onCanAttemptChange(): void;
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
    if (!options.canAttempt()) {
      waiting = true;
      return;
    }
    waiting = false;
    const delay = nextBackoffDelay(attemptCount);
    attemptCount += 1;
    timer = clock.setTimeout(() => {
      timer = null;
      if (disposed) return;
      if (!options.canAttempt()) {
        waiting = true;
        return;
      }
      options.onAttempt();
    }, delay);
  }

  function onCanAttemptChange(): void {
    if (disposed) return;
    if (options.canAttempt()) {
      if (waiting && timer === null) {
        arm();
      }
    } else if (timer !== null) {
      // Pause active backoff while no tab on the origin is visible; resume when visibility returns.
      clearTimer();
      attemptCount = Math.max(0, attemptCount - 1);
      waiting = true;
    }
  }

  function reset(): void {
    clearTimer();
    attemptCount = 0;
    waiting = false;
  }

  function cancel(): void {
    clearTimer();
    waiting = false;
  }

  function dispose(): void {
    disposed = true;
    reset();
  }

  return {
    schedule: arm,
    onCanAttemptChange,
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
  let stretched = false;

  function isCurrentlyStretched(health: Health): boolean {
    if (finiteSchedule || base === false) return false;
    return health.kind === "healthy" && effectiveInterval(base, health) > base;
  }

  function onHealth(health: Health): void {
    const prevWasHealthy = lastHealth.kind === "healthy";
    lastHealth = health;

    if (isCurrentlyStretched(health)) {
      stretched = true;
      return;
    }

    if (prevWasHealthy && health.kind === "unhealthy" && stretched) {
      stretched = false;
      if (isVisible()) {
        options.onImmediateFallback();
      }
    } else if (health.kind === "idle") {
      stretched = false;
    }
  }

  function setBaseInterval(nextBase: number | false): void {
    base = nextBase;
    if (isCurrentlyStretched(lastHealth)) {
      stretched = true;
    }
  }

  function reset(): void {
    stretched = false;
    lastHealth = { kind: "idle" };
  }

  return {
    onHealth,
    setBaseInterval,
    wasStretched: () => stretched,
    reset,
  };
}
