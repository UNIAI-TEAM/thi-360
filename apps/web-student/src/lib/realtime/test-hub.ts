import type { Health, RealtimeHub, SyncReason, Topic } from "@thi360/web-kit/realtime";

interface Subscription {
  readonly topic: Topic;
  readonly key: string | null;
  readonly onSync: (reasons: SyncReason[]) => void;
}

export interface FakeRealtimeHub extends RealtimeHub {
  setHealth(next: Health): void;
  emit(topic: Topic, key?: string | null, reasons?: SyncReason[]): void;
  subscriberCount(topic?: Topic): number;
  readonly sessionChanges: Array<string | undefined>;
  readonly logouts: number;
}

export function createFakeRealtimeHub(
  initialHealth: Health = { kind: "healthy", lastFrameAt: 1 },
): FakeRealtimeHub {
  let currentHealth: Health = initialHealth;
  const subs = new Set<Subscription>();
  const healthListeners = new Set<(health: Health) => void>();
  const sessionChanges: Array<string | undefined> = [];
  let logouts = 0;

  return {
    subscribe(topic, key, onSync) {
      const entry: Subscription = { topic, key, onSync };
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
    notifySessionChange(sessionEventId) {
      sessionChanges.push(sessionEventId);
    },
    notifyLogout() {
      logouts += 1;
      currentHealth = { kind: "unhealthy", reason: "closed" };
      for (const listener of Array.from(healthListeners)) {
        listener(currentHealth);
      }
    },
    dispose() {
      subs.clear();
      healthListeners.clear();
    },
    setHealth(next) {
      currentHealth = next;
      for (const listener of Array.from(healthListeners)) {
        listener(next);
      }
    },
    emit(topic, key = null, reasons: SyncReason[] = ["signal"]) {
      for (const sub of Array.from(subs)) {
        if (sub.topic !== topic) continue;
        if (key === null || sub.key === null || sub.key === key) {
          sub.onSync(reasons);
        }
      }
    },
    subscriberCount(topic) {
      if (!topic) return subs.size;
      let count = 0;
      for (const sub of subs) {
        if (sub.topic === topic) count += 1;
      }
      return count;
    },
    get sessionChanges() {
      return sessionChanges;
    },
    get logouts() {
      return logouts;
    },
  };
}
