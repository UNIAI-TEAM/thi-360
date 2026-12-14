import type { Health, SseFrame } from "./types";

export const REALTIME_CHANNEL_NAME = "thi360-rt";

export interface WebLocksLike {
  request<T>(
    name: string,
    options: { signal?: AbortSignal },
    callback: () => Promise<T>,
  ): Promise<T>;
}

export interface BroadcastChannelLike {
  postMessage(message: unknown): void;
  addEventListener(type: "message", listener: (event: { data: unknown }) => void): void;
  removeEventListener(type: "message", listener: (event: { data: unknown }) => void): void;
  close(): void;
}

export interface VisibilitySource {
  isVisible(): boolean;
  subscribe(listener: (visible: boolean) => void): () => void;
}

export type SessionStopReason = "unauthorized" | "mismatch";

export type LeaderWireMessage =
  | {
      readonly type: "presence";
      readonly tabId: string;
      readonly subscribed: boolean;
      readonly visible: boolean;
      readonly becameVisible?: boolean;
      readonly principal: string | null;
    }
  | {
      readonly type: "query-state";
      readonly tabId: string;
      readonly subscribed: boolean;
      readonly visible: boolean;
      readonly principal: string | null;
    }
  | {
      readonly type: "state";
      readonly leaderId: string;
      readonly principal: string | null;
      readonly health: Health;
      readonly sentAt: number;
      readonly seq?: number;
    }
  | {
      readonly type: "frame";
      readonly leaderId: string;
      readonly principal: string;
      readonly frame: SseFrame;
      readonly at: number;
      readonly seq?: number;
    }
  | {
      readonly type: "session-stopped";
      readonly leaderId: string;
      readonly principal: string | null;
      readonly reason: SessionStopReason;
      readonly sentAt: number;
    }
  | {
      readonly type: "tab-leaving";
      readonly tabId: string;
    };

export interface PeerState {
  readonly subscribed: boolean;
  readonly visible: boolean;
  readonly principal: string | null;
}

export interface EnvironmentPrimitives {
  readonly locks: WebLocksLike | null;
  readonly createChannel: ((name: string) => BroadcastChannelLike) | null;
  readonly supportsStreamingFetch: boolean;
}

export function resolveEnvironmentPrimitives(options?: {
  locks?: WebLocksLike | null;
  createChannel?: ((name: string) => BroadcastChannelLike) | null;
  supportsStreamingFetch?: boolean;
}): EnvironmentPrimitives {
  const locks =
    options?.locks !== undefined
      ? options.locks
      : typeof navigator !== "undefined" &&
          typeof navigator.locks === "object" &&
          navigator.locks !== null &&
          typeof navigator.locks.request === "function"
        ? (navigator.locks as unknown as WebLocksLike)
        : null;

  const createChannel =
    options?.createChannel !== undefined
      ? options.createChannel
      : typeof BroadcastChannel === "function"
        ? (name: string) => new BroadcastChannel(name) as unknown as BroadcastChannelLike
        : null;

  const supportsStreamingFetch =
    options?.supportsStreamingFetch !== undefined
      ? options.supportsStreamingFetch
      : typeof fetch === "function" && typeof ReadableStream === "function";

  return { locks, createChannel, supportsStreamingFetch };
}

export function createBrowserVisibilitySource(): VisibilitySource {
  if (typeof document === "undefined") {
    return {
      isVisible: () => true,
      subscribe: () => () => {},
    };
  }
  return {
    isVisible: () => document.visibilityState !== "hidden",
    subscribe(listener) {
      const handler = () => listener(document.visibilityState !== "hidden");
      document.addEventListener("visibilitychange", handler);
      return () => document.removeEventListener("visibilitychange", handler);
    },
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null;
}

function parseWireMessage(raw: unknown): LeaderWireMessage | null {
  if (!isRecord(raw) || typeof raw.type !== "string") return null;
  switch (raw.type) {
    case "presence":
      if (
        typeof raw.tabId === "string" &&
        typeof raw.subscribed === "boolean" &&
        typeof raw.visible === "boolean"
      ) {
        return {
          type: "presence",
          tabId: raw.tabId,
          subscribed: raw.subscribed,
          visible: raw.visible,
          becameVisible: raw.becameVisible === true ? true : undefined,
          principal: typeof raw.principal === "string" ? raw.principal : null,
        };
      }
      return null;
    case "query-state":
      if (
        typeof raw.tabId === "string" &&
        typeof raw.subscribed === "boolean" &&
        typeof raw.visible === "boolean"
      ) {
        return {
          type: "query-state",
          tabId: raw.tabId,
          subscribed: raw.subscribed,
          visible: raw.visible,
          principal: typeof raw.principal === "string" ? raw.principal : null,
        };
      }
      return null;
    case "state":
      if (
        typeof raw.leaderId === "string" &&
        typeof raw.sentAt === "number" &&
        isRecord(raw.health) &&
        typeof raw.health.kind === "string"
      ) {
        return {
          type: "state",
          leaderId: raw.leaderId,
          principal: typeof raw.principal === "string" ? raw.principal : null,
          health: raw.health as Health,
          sentAt: raw.sentAt,
          ...(typeof raw.seq === "number" ? { seq: raw.seq } : {}),
        };
      }
      return null;
    case "frame":
      if (
        typeof raw.leaderId === "string" &&
        typeof raw.principal === "string" &&
        typeof raw.at === "number" &&
        isRecord(raw.frame) &&
        typeof raw.frame.event === "string"
      ) {
        return {
          type: "frame",
          leaderId: raw.leaderId,
          principal: raw.principal,
          frame: {
            event: raw.frame.event,
            key: typeof raw.frame.key === "string" ? raw.frame.key : null,
          },
          at: raw.at,
          ...(typeof raw.seq === "number" ? { seq: raw.seq } : {}),
        };
      }
      return null;
    case "session-stopped":
      if (
        typeof raw.leaderId === "string" &&
        typeof raw.sentAt === "number" &&
        (raw.reason === "unauthorized" || raw.reason === "mismatch")
      ) {
        return {
          type: "session-stopped",
          leaderId: raw.leaderId,
          principal: typeof raw.principal === "string" ? raw.principal : null,
          reason: raw.reason,
          sentAt: raw.sentAt,
        };
      }
      return null;
    case "tab-leaving":
      if (typeof raw.tabId === "string") {
        return { type: "tab-leaving", tabId: raw.tabId };
      }
      return null;
    default:
      return null;
  }
}

export interface LeaderCoordinatorOptions {
  readonly channelName?: string;
  readonly locks: WebLocksLike;
  readonly createChannel: (name: string) => BroadcastChannelLike;
  readonly getSelfState: () => PeerState;
  readonly onLeaderAcquired: () => void;
  readonly onLeaderReleased: () => void;
  readonly onPeerPresenceChanged: (info: { becameVisible: boolean }) => void;
  readonly onStateQuery: () => void;
  readonly onLeaderState: (msg: Extract<LeaderWireMessage, { type: "state" }>) => void;
  readonly onLeaderFrame: (msg: Extract<LeaderWireMessage, { type: "frame" }>) => void;
  readonly onSessionStopped: (msg: Extract<LeaderWireMessage, { type: "session-stopped" }>) => void;
}

export interface LeaderCoordinator {
  readonly tabId: string;
  isLeader(): boolean;
  ensureLockRequested(): void;
  releaseLock(): void;
  broadcastPresence(becameVisible?: boolean): void;
  queryState(): void;
  broadcastState(principal: string | null, health: Health, sentAt: number): void;
  broadcastFrame(principal: string, frame: SseFrame, at: number): void;
  broadcastSessionStopped(principal: string | null, reason: SessionStopReason, sentAt: number): void;
  originHasSubscriber(): boolean;
  originHasVisibleTab(): boolean;
  dispose(): void;
}

let nextTabCounter = 0;

function generateTabId(): string {
  nextTabCounter += 1;
  return `rt-${Date.now().toString(36)}-${nextTabCounter}`;
}

export function createLeaderCoordinator(options: LeaderCoordinatorOptions): LeaderCoordinator {
  const channelName = options.channelName ?? REALTIME_CHANNEL_NAME;
  const tabId = generateTabId();
  const channel = options.createChannel(channelName);
  const peers = new Map<string, PeerState>();

  let leader = false;
  let knownLeaderId: string | null = null;
  let broadcastSeq = 0;
  let lastLeaderEventAt = -Infinity;
  const lastSeqByLeader = new Map<string, number>();
  const departedLeaders = new Set<string>();
  let lockRequested = false;
  let lockAbort: AbortController | null = null;
  let releaseLockResolve: (() => void) | null = null;
  let disposed = false;

  function isStaleLeaderMessage(leaderId: string, seq: number | undefined, sentAt: number): boolean {
    if (departedLeaders.has(leaderId)) return true;
    if (seq !== undefined) {
      const prevSeq = lastSeqByLeader.get(leaderId);
      if (prevSeq !== undefined && seq <= prevSeq) return true;
    }
    if (sentAt < lastLeaderEventAt) return true;
    if (seq !== undefined) {
      lastSeqByLeader.set(leaderId, seq);
    }
    if (sentAt > lastLeaderEventAt) {
      lastLeaderEventAt = sentAt;
    }
    return false;
  }

  function post(message: LeaderWireMessage): void {
    if (disposed) return;
    try {
      channel.postMessage(message);
    } catch {
      // Ignore postMessage failures when the channel is closing during unload.
    }
  }

  function handleMessage(event: { data: unknown }): void {
    if (disposed) return;
    const msg = parseWireMessage(event.data);
    if (!msg) return;

    switch (msg.type) {
      case "presence": {
        if (msg.tabId === tabId) return;
        const prev = peers.get(msg.tabId);
        const becameVisible =
          msg.becameVisible === true || (prev !== undefined && !prev.visible && msg.visible);
        peers.set(msg.tabId, {
          subscribed: msg.subscribed,
          visible: msg.visible,
          principal: msg.principal,
        });
        options.onPeerPresenceChanged({ becameVisible });
        break;
      }
      case "query-state": {
        if (msg.tabId === tabId) return;
        peers.set(msg.tabId, {
          subscribed: msg.subscribed,
          visible: msg.visible,
          principal: msg.principal,
        });
        options.onPeerPresenceChanged({ becameVisible: false });
        const self = options.getSelfState();
        if (self.visible || self.subscribed) {
          broadcastPresence(false);
        }
        if (leader) {
          options.onStateQuery();
        }
        break;
      }
      case "state": {
        if (msg.leaderId === tabId || leader) return;
        if (isStaleLeaderMessage(msg.leaderId, msg.seq, msg.sentAt)) return;
        if (knownLeaderId !== msg.leaderId) {
          knownLeaderId = msg.leaderId;
          if (options.getSelfState().subscribed) {
            broadcastPresence(false);
          }
        }
        options.onLeaderState(msg);
        break;
      }
      case "frame": {
        if (msg.leaderId === tabId || leader) return;
        if (isStaleLeaderMessage(msg.leaderId, msg.seq, msg.at)) return;
        options.onLeaderFrame(msg);
        break;
      }
      case "session-stopped": {
        if (msg.leaderId === tabId) return;
        options.onSessionStopped(msg);
        break;
      }
      case "tab-leaving": {
        if (msg.tabId === tabId) return;
        departedLeaders.add(msg.tabId);
        lastSeqByLeader.delete(msg.tabId);
        if (peers.delete(msg.tabId)) {
          options.onPeerPresenceChanged({ becameVisible: false });
        }
        break;
      }
    }
  }

  channel.addEventListener("message", handleMessage);

  function ensureLockRequested(): void {
    if (disposed || leader || lockRequested) return;
    lockRequested = true;
    const abortController = new AbortController();
    lockAbort = abortController;

    void options.locks
      .request(
        channelName,
        { signal: abortController.signal },
        () =>
          new Promise<void>((resolve) => {
            if (disposed || !lockRequested || abortController.signal.aborted) {
              resolve();
              return;
            }
            lockRequested = false;
            lockAbort = null;
            leader = true;
            releaseLockResolve = resolve;
            options.onLeaderAcquired();
          }),
      )
      .catch(() => {
        if (lockAbort === abortController) {
          lockRequested = false;
          lockAbort = null;
        }
      });
  }

  function releaseLock(): void {
    if (lockRequested) {
      lockRequested = false;
      const controller = lockAbort;
      lockAbort = null;
      controller?.abort();
    }
    if (leader) {
      leader = false;
      const resolve = releaseLockResolve;
      releaseLockResolve = null;
      options.onLeaderReleased();
      resolve?.();
    }
  }

  function broadcastPresence(becameVisible = false): void {
    const self = options.getSelfState();
    post({
      type: "presence",
      tabId,
      subscribed: self.subscribed,
      visible: self.visible,
      ...(becameVisible ? { becameVisible: true } : {}),
      principal: self.principal,
    });
  }

  function queryState(): void {
    const self = options.getSelfState();
    post({
      type: "query-state",
      tabId,
      subscribed: self.subscribed,
      visible: self.visible,
      principal: self.principal,
    });
  }

  function broadcastState(principal: string | null, health: Health, sentAt: number): void {
    if (!leader) return;
    post({ type: "state", leaderId: tabId, principal, health, sentAt, seq: ++broadcastSeq });
  }

  function broadcastFrame(principal: string, frame: SseFrame, at: number): void {
    if (!leader) return;
    post({ type: "frame", leaderId: tabId, principal, frame, at, seq: ++broadcastSeq });
  }

  function broadcastSessionStopped(
    principal: string | null,
    reason: SessionStopReason,
    sentAt: number,
  ): void {
    if (!leader) return;
    post({ type: "session-stopped", leaderId: tabId, principal, reason, sentAt });
  }

  function originHasSubscriber(): boolean {
    if (options.getSelfState().subscribed) return true;
    for (const peer of peers.values()) {
      if (peer.subscribed) return true;
    }
    return false;
  }

  function originHasVisibleTab(): boolean {
    if (options.getSelfState().visible) return true;
    for (const peer of peers.values()) {
      if (peer.visible) return true;
    }
    return false;
  }

  function dispose(): void {
    if (disposed) return;
    post({ type: "tab-leaving", tabId });
    disposed = true;
    releaseLock();
    channel.removeEventListener("message", handleMessage);
    channel.close();
    peers.clear();
    lastSeqByLeader.clear();
    departedLeaders.clear();
  }

  return {
    tabId,
    isLeader: () => leader,
    ensureLockRequested,
    releaseLock,
    broadcastPresence,
    queryState,
    broadcastState,
    broadcastFrame,
    broadcastSessionStopped,
    originHasSubscriber,
    originHasVisibleTab,
    dispose,
  };
}
