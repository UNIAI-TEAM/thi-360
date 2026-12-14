import { systemClock, type Clock, type Health, type UnhealthyReason } from "./types";

export const READY_TIMEOUT_MS = 10_000;
export const SILENCE_TIMEOUT_MS = 60_000;

export interface HealthTrackerOptions {
  readonly clock?: Clock;
  readonly readyTimeoutMs?: number;
  readonly silenceTimeoutMs?: number;
  readonly onTimeout?: (reason: "ready-timeout" | "silent") => void;
}

export interface HealthTracker {
  current(): Health;
  onChange(listener: (health: Health) => void): () => void;
  startConnecting(): void;
  onReady(at?: number): void;
  onFrame(at?: number): void;
  applyFollowerSnapshot(health: Health, frameAgeMs?: number): void;
  markUnhealthy(reason: UnhealthyReason): void;
  markIdle(): void;
  dispose(): void;
}

function healthStatusChanged(prev: Health, next: Health): boolean {
  if (prev.kind !== next.kind) return true;
  if (prev.kind === "unhealthy" && next.kind === "unhealthy") {
    return prev.reason !== next.reason;
  }
  return false;
}

export function createHealthTracker(options: HealthTrackerOptions = {}): HealthTracker {
  const clock = options.clock ?? systemClock;
  const readyTimeoutMs = options.readyTimeoutMs ?? READY_TIMEOUT_MS;
  const silenceTimeoutMs = options.silenceTimeoutMs ?? SILENCE_TIMEOUT_MS;
  const onTimeout = options.onTimeout;

  let state: Health = { kind: "idle" };
  let readyTimer: ReturnType<typeof setTimeout> | null = null;
  let silenceTimer: ReturnType<typeof setTimeout> | null = null;
  let disposed = false;
  const listeners = new Set<(health: Health) => void>();

  function clearTimers(): void {
    if (readyTimer !== null) {
      clock.clearTimeout(readyTimer);
      readyTimer = null;
    }
    if (silenceTimer !== null) {
      clock.clearTimeout(silenceTimer);
      silenceTimer = null;
    }
  }

  function setState(next: Health): void {
    const changed = healthStatusChanged(state, next);
    state = next;
    if (changed) {
      for (const listener of listeners) {
        listener(state);
      }
    }
  }

  function armSilenceTimer(delayMs: number): void {
    if (silenceTimer !== null) {
      clock.clearTimeout(silenceTimer);
      silenceTimer = null;
    }
    if (delayMs <= 0) {
      clearTimers();
      setState({ kind: "unhealthy", reason: "silent" });
      onTimeout?.("silent");
      return;
    }
    silenceTimer = clock.setTimeout(() => {
      silenceTimer = null;
      if (disposed || state.kind !== "healthy") return;
      setState({ kind: "unhealthy", reason: "silent" });
      onTimeout?.("silent");
    }, delayMs);
  }

  function startConnecting(): void {
    if (disposed) return;
    clearTimers();
    setState({ kind: "connecting" });
    readyTimer = clock.setTimeout(() => {
      readyTimer = null;
      if (disposed || state.kind !== "connecting") return;
      setState({ kind: "unhealthy", reason: "ready-timeout" });
      onTimeout?.("ready-timeout");
    }, readyTimeoutMs);
  }

  function onReady(at: number = clock.now()): void {
    if (disposed) return;
    if (readyTimer !== null) {
      clock.clearTimeout(readyTimer);
      readyTimer = null;
    }
    setState({ kind: "healthy", lastFrameAt: at });
    armSilenceTimer(silenceTimeoutMs);
  }

  function onFrame(at: number = clock.now()): void {
    if (disposed || state.kind !== "healthy") return;
    state = { kind: "healthy", lastFrameAt: at };
    armSilenceTimer(silenceTimeoutMs);
  }

  function applyFollowerSnapshot(health: Health, frameAgeMs?: number): void {
    if (disposed) return;
    if (health.kind === "healthy") {
      if (state.kind === "healthy" && health.lastFrameAt < state.lastFrameAt) {
        return;
      }
      clearTimers();
      const clockAge = Math.max(0, clock.now() - health.lastFrameAt);
      const age = frameAgeMs !== undefined ? Math.max(clockAge, frameAgeMs) : clockAge;
      const remaining = silenceTimeoutMs - age;
      if (remaining <= 0) {
        setState({ kind: "unhealthy", reason: "silent" });
        onTimeout?.("silent");
        return;
      }
      setState({ kind: "healthy", lastFrameAt: clock.now() - age });
      armSilenceTimer(remaining);
      return;
    }
    clearTimers();
    if (health.kind === "connecting") {
      // Followers rely on leader broadcast and silence/failover rather than a local ready timer.
      setState({ kind: "connecting" });
      return;
    }
    setState(health);
  }

  function markUnhealthy(reason: UnhealthyReason): void {
    if (disposed) return;
    clearTimers();
    setState({ kind: "unhealthy", reason });
  }

  function markIdle(): void {
    if (disposed) return;
    clearTimers();
    setState({ kind: "idle" });
  }

  function onChange(listener: (health: Health) => void): () => void {
    listeners.add(listener);
    return () => {
      listeners.delete(listener);
    };
  }

  function dispose(): void {
    if (disposed) return;
    disposed = true;
    clearTimers();
    listeners.clear();
  }

  return {
    current: () => state,
    onChange,
    startConnecting,
    onReady,
    onFrame,
    applyFollowerSnapshot,
    markUnhealthy,
    markIdle,
    dispose,
  };
}
