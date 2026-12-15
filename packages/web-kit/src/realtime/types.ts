export const REALTIME_TOPICS = [
  "attempt",
  "practice.commentary",
  "learner.bell",
  "support.thread",
  "support.upload",
  "desk.tickets",
  "order.status",
  "ops.queues",
  "admin.import-batch",
  "admin.exam-check",
  "audit.feed",
] as const;

export type Topic = (typeof REALTIME_TOPICS)[number];

export interface SseFrame {
  readonly event: string;
  readonly key: string | null;
}

export type StreamOpen =
  | {
      readonly kind: "open";
      readonly principal: string;
      readonly frames: AsyncIterable<SseFrame>;
      close(): void;
    }
  | { readonly kind: "rejected"; readonly status: number; readonly code: string | null }
  | { readonly kind: "mismatch" };

export type OpenStream = (signal: AbortSignal) => Promise<StreamOpen>;

export type UnhealthyReason =
  | "error"
  | "eof"
  | "closed"
  | "silent"
  | "ready-timeout"
  | "evicted"
  | "forbidden";

export type Health =
  | { readonly kind: "idle" }
  | { readonly kind: "connecting" }
  | { readonly kind: "healthy"; readonly lastFrameAt: number }
  | { readonly kind: "unhealthy"; readonly reason: UnhealthyReason };

export type SyncReason = "signal" | "ready" | "resync" | "visible" | "push";

export interface Clock {
  now(): number;
  setTimeout(fn: () => void, ms: number): ReturnType<typeof setTimeout>;
  clearTimeout(id: ReturnType<typeof setTimeout>): void;
}

export const systemClock: Clock = {
  now: () => Date.now(),
  setTimeout: (fn, ms) => globalThis.setTimeout(fn, ms),
  clearTimeout: (id) => globalThis.clearTimeout(id),
};

export interface RealtimeHub {
  subscribe(topic: Topic, key: string | null, onSync: (reasons: SyncReason[]) => void): () => void;
  health(): Health;
  onHealth(listener: (health: Health) => void): () => void;
  notifySessionChange(sessionEventId?: string): void;
  notifyLogout(): void;
  dispose(): void;
}
