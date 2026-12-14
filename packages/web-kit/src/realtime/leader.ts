import type { ReconnectSnapshot } from "./schedule";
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

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}

export type SessionStopReason = "unauthorized" | "mismatch";

export interface SharedSessionStopState {
  readonly reason: SessionStopReason;
  readonly principal: string | null;
  readonly generation: number;
}

export interface SharedForbiddenState {
  readonly principal: string | null;
  readonly generation: number;
}

export interface SharedPendingOpenState {
  readonly generation: number;
}

export const MAX_RECENT_SESSION_EVENT_IDS = 16;

export interface SharedOriginState {
  readonly sessionGeneration: number;
  readonly sessionEventId: string | null;
  readonly recentSessionEventIds: readonly string[];
  readonly sessionStop: SharedSessionStopState | null;
  readonly forbidden: SharedForbiddenState | null;
  readonly backoff: ReconnectSnapshot | null;
  readonly pendingOpen: SharedPendingOpenState | null;
}

export function normalizeSessionEventId(value: string | null | undefined): string | null {
  if (typeof value !== "string") return null;
  const trimmed = value.trim();
  return trimmed.length > 0 ? trimmed : null;
}

export function hasSeenSessionEventId(state: SharedOriginState, eventId: string): boolean {
  return state.sessionEventId === eventId || state.recentSessionEventIds.includes(eventId);
}

export function recordRecentSessionEventId(
  existing: readonly string[],
  eventId: string,
): readonly string[] {
  const next = existing.filter((id) => id !== eventId);
  next.push(eventId);
  if (next.length > MAX_RECENT_SESSION_EVENT_IDS) {
    return next.slice(next.length - MAX_RECENT_SESSION_EVENT_IDS);
  }
  return next;
}

export type OriginStateReadResult =
  | { readonly kind: "empty" }
  | { readonly kind: "present"; readonly state: SharedOriginState }
  | { readonly kind: "unavailable" };

export type OriginStateWriteResult =
  | { readonly kind: "ok"; readonly state: SharedOriginState }
  | { readonly kind: "failed" };

export interface OriginStateUpdateOptions {
  readonly reserveForPrincipal?: string | null;
}

export interface OriginStateStore {
  read(): OriginStateReadResult;
  update(
    updater: (current: SharedOriginState) => SharedOriginState,
    options?: OriginStateUpdateOptions,
  ): OriginStateWriteResult;
}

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
      readonly storageDegraded?: boolean;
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
      readonly sessionGeneration?: number;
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
  readonly usesNativeLocks: boolean;
  readonly createChannel: ((name: string) => BroadcastChannelLike) | null;
  readonly supportsStreamingFetch: boolean;
}

export function resolveEnvironmentPrimitives(options?: {
  locks?: WebLocksLike | null;
  createChannel?: ((name: string) => BroadcastChannelLike) | null;
  supportsStreamingFetch?: boolean;
}): EnvironmentPrimitives {
  const nativeLocks =
    typeof navigator !== "undefined" &&
    typeof navigator.locks === "object" &&
    navigator.locks !== null &&
    typeof navigator.locks.request === "function"
      ? (navigator.locks as unknown as WebLocksLike)
      : null;

  const locks = options?.locks !== undefined ? options.locks : nativeLocks;
  const usesNativeLocks = options?.locks === undefined && locks !== null;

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

  return { locks, usesNativeLocks, createChannel, supportsStreamingFetch };
}

const inMemoryStorageByLocks = new WeakMap<WebLocksLike, StorageLike>();

const EMPTY_ORIGIN_STATE: SharedOriginState = {
  sessionGeneration: 0,
  sessionEventId: null,
  recentSessionEventIds: [],
  sessionStop: null,
  forbidden: null,
  backoff: null,
  pendingOpen: null,
};

const MAX_BACKOFF_PLACEHOLDER: ReconnectSnapshot = {
  attemptCount: 999_999,
  nextAttemptAt: 9_999_999_999_999_999,
};

function createMemoryStorage(): StorageLike {
  const entries = new Map<string, string>();
  return {
    getItem: (key) => entries.get(key) ?? null,
    setItem: (key, value) => {
      entries.set(key, value);
    },
  };
}

function getBrowserLocalStorage(): StorageLike | null {
  try {
    if (typeof globalThis.localStorage === "object" && globalThis.localStorage !== null) {
      return globalThis.localStorage;
    }
  } catch {
    // Restricted browser contexts can deny access to localStorage.
  }
  return null;
}

export function resolveSharedStorage(
  locks: WebLocksLike,
  explicitStorage?: StorageLike | null,
  usesNativeLocks = false,
): StorageLike | null {
  if (explicitStorage === null) {
    return null;
  }
  if (explicitStorage !== undefined) {
    return explicitStorage;
  }
  if (usesNativeLocks) {
    return getBrowserLocalStorage();
  }
  let shared = inMemoryStorageByLocks.get(locks);
  if (!shared) {
    shared = createMemoryStorage();
    inMemoryStorageByLocks.set(locks, shared);
  }
  return shared;
}

function isFiniteNumber(value: unknown): value is number {
  return typeof value === "number" && Number.isFinite(value);
}

function parseNonNegativeInt(value: unknown): number | null {
  return isFiniteNumber(value) && value >= 0 ? Math.floor(value) : null;
}

function parseSharedOriginState(raw: string): SharedOriginState | null {
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!isRecord(parsed)) return null;

    const sessionGeneration = parseNonNegativeInt(parsed.sessionGeneration) ?? 0;
    const sessionEventId =
      typeof parsed.sessionEventId === "string"
        ? normalizeSessionEventId(parsed.sessionEventId)
        : null;

    let recentSessionEventIds: readonly string[] = [];
    if (Array.isArray(parsed.recentSessionEventIds)) {
      let acc: readonly string[] = [];
      for (const entry of parsed.recentSessionEventIds) {
        const normalized = typeof entry === "string" ? normalizeSessionEventId(entry) : null;
        if (normalized !== null) {
          acc = recordRecentSessionEventId(acc, normalized);
        }
      }
      recentSessionEventIds = acc;
    }
    if (sessionEventId !== null && !recentSessionEventIds.includes(sessionEventId)) {
      recentSessionEventIds = recordRecentSessionEventId(recentSessionEventIds, sessionEventId);
    }

    let sessionStop: SharedSessionStopState | null = null;
    if (
      isRecord(parsed.sessionStop) &&
      (parsed.sessionStop.reason === "unauthorized" || parsed.sessionStop.reason === "mismatch")
    ) {
      const generation = parseNonNegativeInt(parsed.sessionStop.generation);
      if (generation !== null) {
        sessionStop = {
          reason: parsed.sessionStop.reason,
          principal: typeof parsed.sessionStop.principal === "string" ? parsed.sessionStop.principal : null,
          generation,
        };
      }
    }

    let forbidden: SharedForbiddenState | null = null;
    if (isRecord(parsed.forbidden)) {
      const generation = parseNonNegativeInt(parsed.forbidden.generation);
      if (generation !== null) {
        forbidden = {
          principal: typeof parsed.forbidden.principal === "string" ? parsed.forbidden.principal : null,
          generation,
        };
      }
    }

    let backoff: ReconnectSnapshot | null = null;
    if (isRecord(parsed.backoff) && isFiniteNumber(parsed.backoff.attemptCount)) {
      const attemptCount = Math.max(0, Math.floor(parsed.backoff.attemptCount));
      const nextAttemptAt = isFiniteNumber(parsed.backoff.nextAttemptAt)
        ? parsed.backoff.nextAttemptAt
        : null;
      if (attemptCount > 0 || nextAttemptAt !== null) {
        backoff = { attemptCount, nextAttemptAt };
      }
    }

    let pendingOpen: SharedPendingOpenState | null = null;
    if (isRecord(parsed.pendingOpen)) {
      const generation = parseNonNegativeInt(parsed.pendingOpen.generation);
      if (generation !== null) {
        pendingOpen = { generation };
      }
    }

    return {
      sessionGeneration,
      sessionEventId,
      recentSessionEventIds,
      sessionStop,
      forbidden,
      backoff,
      pendingOpen,
    };
  } catch {
    return null;
  }
}

function serializeOriginState(
  state: SharedOriginState,
  reserveForPrincipal?: string | null,
): string {
  const baseJson = JSON.stringify(state);
  if (state.pendingOpen === null) {
    return baseJson;
  }

  const generation = state.pendingOpen.generation;
  const settledBackoffLen = JSON.stringify({
    ...state,
    backoff: MAX_BACKOFF_PLACEHOLDER,
    pendingOpen: null,
  }).length;
  const settledStopLen = JSON.stringify({
    ...state,
    sessionStop: {
      reason: "unauthorized" as const,
      principal: reserveForPrincipal ?? null,
      generation,
    },
    backoff: null,
    pendingOpen: null,
  }).length;
  const settledForbiddenLen = JSON.stringify({
    ...state,
    forbidden: {
      principal: reserveForPrincipal ?? null,
      generation,
    },
    backoff: null,
    pendingOpen: null,
  }).length;

  const targetLen = Math.max(settledBackoffLen, settledStopLen, settledForbiddenLen);
  if (baseJson.length >= targetLen) {
    return baseJson;
  }

  const withEmptyPad = JSON.stringify({ ...state, pad: "" });
  const padLen = Math.max(0, targetLen - withEmptyPad.length);
  return JSON.stringify({ ...state, pad: "0".repeat(padLen) });
}

export function createOriginStateStore(storage: StorageLike, channelName: string): OriginStateStore {
  const storageKey = `${channelName}:state`;

  function read(): OriginStateReadResult {
    let raw: string | null;
    try {
      raw = storage.getItem(storageKey);
    } catch {
      return { kind: "unavailable" };
    }
    if (raw === null) {
      return { kind: "empty" };
    }
    const parsed = parseSharedOriginState(raw);
    return parsed ? { kind: "present", state: parsed } : { kind: "empty" };
  }

  function update(
    updater: (current: SharedOriginState) => SharedOriginState,
    options?: OriginStateUpdateOptions,
  ): OriginStateWriteResult {
    const currentResult = read();
    if (currentResult.kind === "unavailable") {
      return { kind: "failed" };
    }
    const base = currentResult.kind === "present" ? currentResult.state : EMPTY_ORIGIN_STATE;
    const next = updater(base);
    if (next === base && currentResult.kind === "present") {
      return { kind: "ok", state: base };
    }
    try {
      storage.setItem(storageKey, serializeOriginState(next, options?.reserveForPrincipal));
      return { kind: "ok", state: next };
    } catch {
      return { kind: "failed" };
    }
  }

  return { read, update };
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
          ...(typeof raw.storageDegraded === "boolean" ? { storageDegraded: raw.storageDegraded } : {}),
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
        const sessionGeneration = parseNonNegativeInt(raw.sessionGeneration);
        return {
          type: "session-stopped",
          leaderId: raw.leaderId,
          principal: typeof raw.principal === "string" ? raw.principal : null,
          reason: raw.reason,
          sentAt: raw.sentAt,
          ...(sessionGeneration !== null ? { sessionGeneration } : {}),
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
  broadcastState(
    principal: string | null,
    health: Health,
    sentAt: number,
    storageDegraded?: boolean,
  ): void;
  broadcastFrame(principal: string, frame: SseFrame, at: number): void;
  broadcastSessionStopped(
    principal: string | null,
    reason: SessionStopReason,
    sentAt: number,
    sessionGeneration: number,
  ): void;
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

  function broadcastState(
    principal: string | null,
    health: Health,
    sentAt: number,
    storageDegraded?: boolean,
  ): void {
    if (!leader) return;
    post({
      type: "state",
      leaderId: tabId,
      principal,
      health,
      sentAt,
      seq: ++broadcastSeq,
      ...(storageDegraded !== undefined ? { storageDegraded } : {}),
    });
  }

  function broadcastFrame(principal: string, frame: SseFrame, at: number): void {
    if (!leader) return;
    post({ type: "frame", leaderId: tabId, principal, frame, at, seq: ++broadcastSeq });
  }

  function broadcastSessionStopped(
    principal: string | null,
    reason: SessionStopReason,
    sentAt: number,
    sessionGeneration: number,
  ): void {
    if (!leader) return;
    post({
      type: "session-stopped",
      leaderId: tabId,
      principal,
      reason,
      sentAt,
      sessionGeneration,
    });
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
