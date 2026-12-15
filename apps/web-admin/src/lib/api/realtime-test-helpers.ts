import type {
  Health,
  RealtimeHub,
  SyncReason,
  Topic,
  UnhealthyReason,
} from "@thi360/web-kit/realtime";

export interface ControllableRealtimeHub extends RealtimeHub {
  setHealth(next: Health | "healthy" | "unhealthy" | "connecting" | "idle", reason?: UnhealthyReason): void;
  emit(topic: Topic, key?: string | null, reasons?: SyncReason[]): void;
  listenerCount(topic?: Topic): number;
  readonly logoutCalls: number;
  readonly sessionChangeCalls: number;
  readonly disposed: boolean;
}

function toHealth(
  next: Health | "healthy" | "unhealthy" | "connecting" | "idle",
  reason: UnhealthyReason = "error",
): Health {
  if (typeof next === "object") return next;
  if (next === "healthy") return { kind: "healthy", lastFrameAt: Date.now() };
  if (next === "unhealthy") return { kind: "unhealthy", reason };
  if (next === "connecting") return { kind: "connecting" };
  return { kind: "idle" };
}

interface SubEntry {
  readonly topic: Topic;
  readonly key: string | null;
  readonly onSync: (reasons: SyncReason[]) => void;
}

export function createControllableRealtimeHub(
  initial: Health | "healthy" | "unhealthy" | "connecting" | "idle" = "healthy",
): ControllableRealtimeHub {
  let currentHealth: Health = toHealth(initial);
  let logoutCalls = 0;
  let sessionChangeCalls = 0;
  let disposed = false;
  const healthListeners = new Set<(h: Health) => void>();
  const subs = new Set<SubEntry>();

  const notifyHealth = () => {
    for (const listener of [...healthListeners]) {
      listener(currentHealth);
    }
  };

  return {
    subscribe(topic, key, onSync) {
      const entry: SubEntry = { topic, key, onSync };
      subs.add(entry);
      return () => {
        subs.delete(entry);
      };
    },
    health: () => currentHealth,
    onHealth(listener) {
      healthListeners.add(listener);
      return () => {
        healthListeners.delete(listener);
      };
    },
    notifySessionChange() {
      sessionChangeCalls += 1;
      currentHealth = { kind: "connecting" };
      notifyHealth();
    },
    notifyLogout() {
      logoutCalls += 1;
      currentHealth = { kind: "idle" };
      notifyHealth();
    },
    dispose() {
      disposed = true;
      subs.clear();
      healthListeners.clear();
    },
    setHealth(next, reason) {
      currentHealth = toHealth(next, reason);
      notifyHealth();
    },
    emit(topic, key = null, reasons: SyncReason[] = ["signal"]) {
      for (const entry of [...subs]) {
        if (entry.topic !== topic) continue;
        if (entry.key !== null && key !== null && entry.key !== key) continue;
        entry.onSync(reasons);
      }
    },
    listenerCount(topic) {
      if (topic === undefined) return subs.size;
      let count = 0;
      for (const entry of subs) {
        if (entry.topic === topic) count += 1;
      }
      return count;
    },
    get logoutCalls() {
      return logoutCalls;
    },
    get sessionChangeCalls() {
      return sessionChangeCalls;
    },
    get disposed() {
      return disposed;
    },
  };
}
