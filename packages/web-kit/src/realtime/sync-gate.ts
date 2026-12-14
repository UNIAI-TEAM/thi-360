import type { SyncReason } from "./types";

export interface SyncGateOptions {
  readonly isVisible?: () => boolean;
  readonly isStopped?: () => boolean;
  readonly onReasons?: (reasons: SyncReason[], generation: number) => void;
}

export interface SyncGate {
  request(reason: SyncReason | readonly SyncReason[]): void;
  setVisible(visible: boolean): void;
  attachToHealthy(alreadyReadFromCache: boolean): void;
  stop(): void;
  isCurrent(generation: number): boolean;
  generation(): number;
  inFlight(): boolean;
  dispose(): void;
}

export function createSyncGate(
  load: (generation: number) => Promise<void>,
  options: SyncGateOptions = {},
): SyncGate {
  let localVisible = true;
  let stopped = false;
  let disposed = false;
  let running = false;
  let flushQueued = false;
  let attachedSynced = false;
  let currentGeneration = 0;
  const pendingReasons = new Set<SyncReason>();

  function checkStopped(): boolean {
    if (disposed || stopped) return true;
    if (options.isStopped?.()) {
      stopped = true;
      pendingReasons.clear();
      return true;
    }
    return false;
  }

  function checkVisible(): boolean {
    return localVisible && (options.isVisible ? options.isVisible() : true);
  }

  function scheduleFlush(): void {
    if (flushQueued || running || disposed) return;
    flushQueued = true;
    queueMicrotask(() => {
      flushQueued = false;
      void runPending();
    });
  }

  async function runPending(): Promise<void> {
    if (running || checkStopped() || !checkVisible() || pendingReasons.size === 0) {
      return;
    }

    const reasons = Array.from(pendingReasons);
    pendingReasons.clear();
    running = true;
    const gen = ++currentGeneration;

    try {
      options.onReasons?.(reasons, gen);
      await load(gen);
    } catch {
      // Errors are handled by the caller's load function; channel sync must never surface unhandled rejections.
    } finally {
      running = false;
      if (!checkStopped() && checkVisible() && pendingReasons.size > 0) {
        scheduleFlush();
      }
    }
  }

  function request(reason: SyncReason | readonly SyncReason[]): void {
    if (checkStopped()) return;
    if (Array.isArray(reason)) {
      for (const r of reason) {
        pendingReasons.add(r);
      }
    } else {
      pendingReasons.add(reason as SyncReason);
    }
    if (checkVisible() && !running) {
      scheduleFlush();
    }
  }

  function setVisible(nextVisible: boolean): void {
    if (checkStopped()) return;
    const wasVisible = checkVisible();
    localVisible = nextVisible;
    if (!wasVisible && checkVisible()) {
      pendingReasons.add("visible");
      if (!running) {
        scheduleFlush();
      }
    }
  }

  function attachToHealthy(alreadyReadFromCache: boolean): void {
    if (!alreadyReadFromCache || attachedSynced || checkStopped()) return;
    attachedSynced = true;
    request("ready");
  }

  function stop(): void {
    stopped = true;
    pendingReasons.clear();
  }

  function dispose(): void {
    if (disposed) return;
    disposed = true;
    stopped = true;
    pendingReasons.clear();
    currentGeneration += 1;
  }

  return {
    request,
    setVisible,
    attachToHealthy,
    stop,
    isCurrent: (gen: number) => !disposed && gen === currentGeneration,
    generation: () => currentGeneration,
    inFlight: () => running,
    dispose,
  };
}
