import {
  createRealtimeHub,
  type BroadcastChannelLike,
  type Health,
  type OpenStream,
  type RealtimeHub,
  type StorageLike,
  type SyncReason,
  type Topic,
  type WebLocksLike,
} from "@thi360/web-kit/realtime";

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

export function createTestRealtimeHub(options: {
  principal: () => string | null;
  open?: OpenStream;
}): RealtimeHub {
  const heldLocks = new Set<string>();
  const locks: WebLocksLike = {
    async request<T>(name: string, _opts: { signal?: AbortSignal }, callback: () => Promise<T>): Promise<T> {
      if (heldLocks.has(name)) {
        return new Promise<T>(() => {});
      }
      heldLocks.add(name);
      try {
        return await callback();
      } finally {
        heldLocks.delete(name);
      }
    },
  };
  const map = new Map<string, string>();
  const storage: StorageLike = {
    getItem: (k) => map.get(k) ?? null,
    setItem: (k, v) => {
      map.set(k, v);
    },
  };
  const peers = new Set<(event: { data: unknown }) => void>();
  const createChannel = (): BroadcastChannelLike => {
    const handlers = new Set<(event: { data: unknown }) => void>();
    const dispatch = (event: { data: unknown }) => {
      for (const h of Array.from(handlers)) h(event);
    };
    peers.add(dispatch);
    return {
      postMessage(data) {
        for (const p of Array.from(peers)) {
          if (p !== dispatch) p({ data });
        }
      },
      addEventListener(_type, listener) {
        handlers.add(listener);
      },
      removeEventListener(_type, listener) {
        handlers.delete(listener);
      },
      close() {
        peers.delete(dispatch);
        handlers.clear();
      },
    };
  };
  const open: OpenStream =
    options.open ??
    (async () => ({
      kind: "rejected",
      status: 503,
      code: null,
    }));

  return createRealtimeHub({
    open,
    principal: options.principal,
    locks,
    storage,
    createChannel,
    supportsStreamingFetch: true,
  });
}
