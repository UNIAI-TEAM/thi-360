"use client";

import {
  hashKey,
  useQuery,
  useQueryClient,
  type QueryClient,
  type QueryFunctionContext,
  type QueryKey,
  type UseQueryOptions,
  type UseQueryResult,
} from "@tanstack/react-query";
import { onPrincipalEpochChange } from "@thi360/api-client";
import {
  createDenialStore,
  createFallbackTracker,
  createSyncGate,
  effectiveInterval,
  useRealtimeHealth,
  useRealtimeHub,
  type DenialRecord,
  type DenialStore,
  type FallbackTracker,
  type GatedFetchOptions,
  type SyncGate,
  type SyncReason,
  type Topic,
} from "@thi360/web-kit/realtime";
import {
  createContext,
  createElement,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import { getPrincipalGuard } from "./principal-guard";
import { REALTIME_SOURCE_META_KEY } from "./query-client";
import type { GateKey, RealtimeSourceKey, RealtimeSourceSpec } from "./realtime-sources";

interface AcceptedEntry {
  readonly generation: number;
  readonly value: unknown;
}

export interface GatedSourceFetchOptions extends GatedFetchOptions {
  readonly queryKey?: QueryKey;
}

export interface GatedClientStore {
  readonly denialStore: DenialStore;
  gatedFetch<T>(
    source: RealtimeSourceKey,
    call: (generation: number) => Promise<T>,
    options?: GatedSourceFetchOptions,
  ): Promise<T>;
  getAccepted<T>(source: RealtimeSourceKey, queryKey?: QueryKey): T | undefined;
  acceptExternal<T>(source: RealtimeSourceKey, value: T, queryKey?: QueryKey): void;
  setQueryData<T>(
    source: RealtimeSourceKey,
    queryKey: QueryKey,
    updater: T | ((prev: T | undefined) => T | undefined),
  ): T | undefined;
  isDenied(source: RealtimeSourceKey): boolean;
  isGateDenied(gate: GateKey): boolean;
  isQueryKeyAccepted(queryKey: QueryKey): boolean;
  getDenial(source: RealtimeSourceKey): DenialRecord | null;
  getGateDenial(gate: GateKey): DenialRecord | null;
  connectEpoch(): () => void;
  subscribe(listener: () => void): () => void;
  version(): number;
}

function sourceKey(source: RealtimeSourceKey): string {
  return JSON.stringify([source.gate, source.resource, source.endpoint]);
}

function gateKeyString(gate: GateKey): string {
  return JSON.stringify([gate.gate, gate.resource]);
}

function gatePrefix(gate: GateKey): string {
  return gateKeyString(gate).slice(0, -1) + ",";
}

const NO_QUERY_KEY = "";
const GATED_QUERY_KEY_SUFFIX = "gated" as const;

export function gatedQueryKey<T extends readonly unknown[]>(
  key: T,
): readonly [...T, typeof GATED_QUERY_KEY_SUFFIX] {
  return [...key, GATED_QUERY_KEY_SUFFIX] as const;
}

export function createGatedClientStore(queryClient: QueryClient): GatedClientStore {
  const guard = getPrincipalGuard();
  const denialStore = createDenialStore({ epoch: () => guard.epoch() });
  const acceptedValues = new Map<string, Map<string, AcceptedEntry>>();
  const queryKeysByGate = new Map<string, Map<string, QueryKey>>();
  const sourcesByQueryHash = new Map<string, Map<string, RealtimeSourceKey>>();
  const listeners = new Set<() => void>();
  let lastSyncedEpoch = guard.epoch();
  let ver = 0;

  function notify(): void {
    ver += 1;
    for (const listener of [...listeners]) {
      listener();
    }
  }

  let suppressNotify = false;

  denialStore.subscribe(() => {
    if (!suppressNotify) {
      notify();
    }
  });

  function clearCachedDataForKey(queryKey: QueryKey): void {
    const query = queryClient.getQueryCache().find({ queryKey, exact: true });
    if (query && query.state.data !== undefined) {
      query.setState({ data: undefined, dataUpdatedAt: 0 });
    }
  }

  function trackQueryKey(source: RealtimeSourceKey, queryKey: QueryKey | undefined): void {
    if (!queryKey) return;
    const gKey = gateKeyString(source);
    const qHash = hashKey(queryKey);
    let keys = queryKeysByGate.get(gKey);
    if (!keys) {
      keys = new Map();
      queryKeysByGate.set(gKey, keys);
    }
    keys.set(qHash, queryKey);
    let tracked = sourcesByQueryHash.get(qHash);
    if (!tracked) {
      tracked = new Map();
      sourcesByQueryHash.set(qHash, tracked);
    }
    tracked.set(sourceKey(source), source);
  }

  function setAcceptedEntry(
    source: RealtimeSourceKey,
    queryKey: QueryKey | undefined,
    entry: AcceptedEntry,
  ): void {
    const sKey = sourceKey(source);
    const qHash = queryKey ? hashKey(queryKey) : NO_QUERY_KEY;
    let byQuery = acceptedValues.get(sKey);
    if (!byQuery) {
      byQuery = new Map();
      acceptedValues.set(sKey, byQuery);
    }
    byQuery.set(qHash, entry);
  }

  function deleteAcceptedEntry(source: RealtimeSourceKey, queryKey?: QueryKey): boolean {
    const sKey = sourceKey(source);
    const byQuery = acceptedValues.get(sKey);
    if (!byQuery) return false;
    if (!queryKey) {
      acceptedValues.delete(sKey);
      return true;
    }
    const deleted = byQuery.delete(hashKey(queryKey));
    if (byQuery.size === 0) {
      acceptedValues.delete(sKey);
    }
    return deleted;
  }

  function pruneGateAccepted(gate: GateKey): void {
    const prefix = gatePrefix(gate);
    for (const key of Array.from(acceptedValues.keys())) {
      if (key.startsWith(prefix)) {
        acceptedValues.delete(key);
      }
    }
    const keys = queryKeysByGate.get(gateKeyString(gate));
    if (keys) {
      for (const queryKey of keys.values()) {
        clearCachedDataForKey(queryKey);
      }
    }
  }

  function syncEpochAndClear(epoch: number, emitNotify = true): void {
    lastSyncedEpoch = epoch;
    const prevVer = denialStore.version();
    suppressNotify = true;
    denialStore.syncEpoch(epoch);
    suppressNotify = false;
    const hadAccepted = acceptedValues.size > 0;
    if (hadAccepted) {
      acceptedValues.clear();
    }
    for (const keys of queryKeysByGate.values()) {
      for (const queryKey of keys.values()) {
        clearCachedDataForKey(queryKey);
      }
    }
    if (emitNotify && (hadAccepted || denialStore.version() !== prevVer)) {
      notify();
    }
  }

  function ensureEpochSynced(emitNotify = false): void {
    const epoch = guard.epoch();
    if (epoch !== lastSyncedEpoch) {
      syncEpochAndClear(epoch, emitNotify);
    }
  }

  function connectEpoch(): () => void {
    ensureEpochSynced(true);
    const unsubEpoch = onPrincipalEpochChange(guard, () => {
      syncEpochAndClear(guard.epoch());
    });
    // Strip unaccepted data synchronously whenever TanStack Query writes to QueryCache.
    const unsubCache = queryClient.getQueryCache().subscribe((event) => {
      if (event.type !== "updated" || event.query.state.data === undefined) return;
      const tracked = sourcesByQueryHash.get(event.query.queryHash);
      if (!tracked || tracked.size === 0) return;
      for (const src of tracked.values()) {
        if (getAccepted(src, event.query.queryKey) === undefined) {
          event.query.setState({ data: undefined, dataUpdatedAt: 0 });
          return;
        }
      }
    });
    return () => {
      unsubEpoch();
      unsubCache();
    };
  }

  async function gatedFetch<T>(
    source: RealtimeSourceKey,
    call: (generation: number) => Promise<T>,
    options?: GatedSourceFetchOptions,
  ): Promise<T> {
    trackQueryKey(source, options?.queryKey);
    ensureEpochSynced(true);
    const generation = denialStore.begin(source);
    try {
      const value = await call(generation);
      ensureEpochSynced(false);
      const prevVer = denialStore.version();
      suppressNotify = true;
      const accepted = denialStore.recordSuccess(source, generation);
      suppressNotify = false;
      if (accepted) {
        setAcceptedEntry(source, options?.queryKey, { generation, value });
      } else {
        const currentAccepted = getAccepted<T>(source, options?.queryKey);
        if (currentAccepted === undefined) {
          if (options?.queryKey) {
            clearCachedDataForKey(options.queryKey);
          }
        } else {
          if (denialStore.version() !== prevVer) {
            notify();
          }
          return currentAccepted;
        }
      }
      if (denialStore.version() !== prevVer) {
        notify();
      }
      return value;
    } catch (error) {
      ensureEpochSynced(false);
      const prevVer = denialStore.version();
      suppressNotify = true;
      const recorded = denialStore.recordError(source, generation, error, options);
      suppressNotify = false;
      if (recorded) {
        pruneGateAccepted(source);
      }
      if (denialStore.version() !== prevVer) {
        notify();
      }
      throw error;
    }
  }

  function getAccepted<T>(source: RealtimeSourceKey, queryKey?: QueryKey): T | undefined {
    ensureEpochSynced(false);
    if (denialStore.isDenied(source) || denialStore.isGateDenied(source)) {
      return undefined;
    }
    const byQuery = acceptedValues.get(sourceKey(source));
    if (!byQuery) return undefined;
    const entry = queryKey
      ? byQuery.get(hashKey(queryKey))
      : (byQuery.get(NO_QUERY_KEY) ?? (byQuery.size === 1 ? byQuery.values().next().value : undefined));
    if (!entry) return undefined;
    return entry.value as T;
  }

  function acceptExternal<T>(
    source: RealtimeSourceKey,
    value: T,
    queryKey?: QueryKey,
  ): void {
    trackQueryKey(source, queryKey);
    ensureEpochSynced(true);
    if (denialStore.isDenied(source) || denialStore.isGateDenied(source)) {
      return;
    }
    const generation = denialStore.begin(source);
    const prevVer = denialStore.version();
    suppressNotify = true;
    const accepted = denialStore.recordSuccess(source, generation);
    suppressNotify = false;
    if (accepted) {
      setAcceptedEntry(source, queryKey, { generation, value });
      notify();
    } else if (denialStore.version() !== prevVer) {
      notify();
    }
  }

  function setQueryData<T>(
    source: RealtimeSourceKey,
    queryKey: QueryKey,
    updater: T | ((prev: T | undefined) => T | undefined),
  ): T | undefined {
    trackQueryKey(source, queryKey);
    ensureEpochSynced(true);
    if (denialStore.isDenied(source) || denialStore.isGateDenied(source)) {
      return undefined;
    }
    const prev = getAccepted<T>(source, queryKey);
    const next =
      typeof updater === "function"
        ? (updater as (current: T | undefined) => T | undefined)(prev)
        : updater;
    if (next === undefined) {
      const deleted = deleteAcceptedEntry(source, queryKey);
      clearCachedDataForKey(queryKey);
      if (deleted) {
        notify();
      }
      return undefined;
    }
    acceptExternal(source, next, queryKey);
    queryClient.setQueryData<T>(queryKey, () => next);
    return next;
  }

  function isQueryKeyAccepted(queryKey: QueryKey): boolean {
    const tracked = sourcesByQueryHash.get(hashKey(queryKey));
    if (!tracked || tracked.size === 0) return false;
    for (const src of tracked.values()) {
      if (getAccepted(src, queryKey) === undefined) {
        return false;
      }
    }
    return true;
  }

  return {
    denialStore,
    gatedFetch,
    getAccepted,
    acceptExternal,
    setQueryData,
    isDenied: (source) => {
      ensureEpochSynced(false);
      return denialStore.isDenied(source);
    },
    isGateDenied: (gate) => {
      ensureEpochSynced(false);
      return denialStore.isGateDenied(gate);
    },
    isQueryKeyAccepted,
    getDenial: (source) => {
      ensureEpochSynced(false);
      return denialStore.getDenial(source);
    },
    getGateDenial: (gate) => {
      ensureEpochSynced(false);
      return denialStore.getGateDenial(gate);
    },
    connectEpoch,
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    version: () => ver,
  };
}

const GatedStoreContext = createContext<GatedClientStore | null>(null);

export function GatedStoreProvider({
  store: storeProp,
  children,
}: {
  store?: GatedClientStore;
  children?: ReactNode;
}) {
  const queryClient = useQueryClient();
  const [internalStore] = useState<GatedClientStore>(() => createGatedClientStore(queryClient));
  const activeStore = storeProp ?? internalStore;

  useEffect(() => activeStore.connectEpoch(), [activeStore]);

  return createElement(GatedStoreContext.Provider, { value: activeStore }, children);
}

export function useGatedStore(): GatedClientStore {
  const store = useContext(GatedStoreContext);
  if (store === null) {
    throw new Error("useGatedStore must be used within <GatedStoreProvider>.");
  }
  useSyncExternalStore(store.subscribe, store.version, store.version);
  return store;
}

export async function gatedSourceFetch<T>(
  store: GatedClientStore,
  source: RealtimeSourceKey,
  call: (generation: number) => Promise<T>,
  options?: GatedSourceFetchOptions,
): Promise<T> {
  return store.gatedFetch(source, call, options);
}

export function setGatedQueryData<T>(
  store: GatedClientStore,
  source: RealtimeSourceKey,
  queryKey: QueryKey,
  updater: T | ((prev: T | undefined) => T | undefined),
): T | undefined {
  return store.setQueryData(source, queryKey, updater);
}

export interface UseGatedQueryOptions<
  TQueryFnData,
  TError = Error,
  TData = TQueryFnData,
  TQueryKey extends QueryKey = QueryKey,
> extends Omit<UseQueryOptions<TQueryFnData, TError, TData, TQueryKey>, "queryFn" | "refetchInterval"> {
  readonly source: RealtimeSourceKey;
  readonly spec: RealtimeSourceSpec;
  readonly topic?: Topic | null;
  readonly topicKey?: string | null;
  readonly subscribe?: boolean;
  readonly baseIntervalMs?:
    | number
    | false
    | ((data: TQueryFnData | undefined, status: string) => number | false);
  readonly queryFn: (context: QueryFunctionContext<TQueryKey>) => Promise<TQueryFnData>;
}

export type UseGatedQueryResult<TData, TError = Error> = UseQueryResult<TData, TError> & {
  readonly denied: DenialRecord | null;
};

export function useFallbackRefetch(
  baseInterval: number | false,
  enabled: boolean,
  onRefetch: () => void,
): void {
  const health = useRealtimeHealth();
  const onRefetchRef = useRef(onRefetch);
  const trackerRef = useRef<FallbackTracker | null>(null);

  useEffect(() => {
    onRefetchRef.current = onRefetch;
  }, [onRefetch]);

  useEffect(() => {
    if (trackerRef.current === null) {
      trackerRef.current = createFallbackTracker({
        baseInterval: enabled ? baseInterval : false,
        isVisible: () =>
          typeof document === "undefined" || document.visibilityState !== "hidden",
        onImmediateFallback: () => onRefetchRef.current(),
      });
    } else {
      trackerRef.current.setBaseInterval(enabled ? baseInterval : false);
    }
    trackerRef.current.onHealth(health);
  }, [baseInterval, enabled, health]);
}

export interface RealtimeSyncController {
  readonly requestSync: (reason: SyncReason | readonly SyncReason[]) => void;
  readonly trackQueryFn: <T>(run: () => Promise<T>) => Promise<T>;
  readonly bindRefetch: (
    refetch: (options?: { cancelRefetch?: boolean }) => Promise<unknown>,
  ) => void;
}

export function useRealtimeSyncController({
  topic,
  topicKey,
  queryKey,
  enabled,
}: {
  readonly topic: Topic | null;
  readonly topicKey: string | null;
  readonly queryKey: QueryKey;
  readonly enabled: boolean;
}): RealtimeSyncController {
  const hub = useRealtimeHub();
  const queryClient = useQueryClient();
  const queryKeyHash = hashKey(queryKey);
  const queryKeyRef = useRef(queryKey);
  const enabledRef = useRef(enabled);
  const refetchRef = useRef<
    ((options?: { cancelRefetch?: boolean }) => Promise<unknown>) | null
  >(null);
  const inFlightRef = useRef<Promise<unknown> | null>(null);
  const startedAfterSubscribeRef = useRef(false);
  const syncGateRef = useRef<SyncGate | null>(null);

  useEffect(() => {
    queryKeyRef.current = queryKey;
    enabledRef.current = enabled;
  }, [enabled, queryKey]);

  // Declared before useQuery so hub.subscribe runs before React runs useQuery's mount fetch.
  useEffect(() => {
    if (!enabled) return;
    startedAfterSubscribeRef.current = false;
    let attachOnly = false;

    const gate = createSyncGate(
      async () => {
        if (attachOnly && startedAfterSubscribeRef.current) {
          attachOnly = false;
          return;
        }
        attachOnly = false;
        if (inFlightRef.current) {
          await inFlightRef.current.catch(() => {});
        }
        if (!enabledRef.current) return;
        await refetchRef.current?.({ cancelRefetch: false });
      },
      {
        isVisible: () =>
          typeof document === "undefined" || document.visibilityState !== "hidden",
        isStopped: () => !enabledRef.current,
      },
    );
    syncGateRef.current = gate;

    let unsubscribe: (() => void) | undefined;
    if (hub && topic !== null) {
      unsubscribe = hub.subscribe(topic, topicKey, (reasons) => {
        attachOnly = false;
        gate.request(reasons);
      });
      if (hub.health().kind === "healthy") {
        const existing = queryClient.getQueryState(queryKeyRef.current);
        const alreadyReadFromCache =
          existing !== undefined &&
          existing.dataUpdatedAt > 0 &&
          existing.fetchStatus !== "fetching";
        if (alreadyReadFromCache) {
          attachOnly = true;
          gate.attachToHealthy(true);
        }
      }
    }

    return () => {
      unsubscribe?.();
      gate.dispose();
      if (syncGateRef.current === gate) {
        syncGateRef.current = null;
      }
    };
  }, [enabled, hub, queryClient, queryKeyHash, topic, topicKey]);

  const requestSync = useCallback((reason: SyncReason | readonly SyncReason[]) => {
    syncGateRef.current?.request(reason);
  }, []);

  const trackQueryFn = useCallback(<T,>(run: () => Promise<T>): Promise<T> => {
    startedAfterSubscribeRef.current = true;
    const pending = run();
    inFlightRef.current = pending;
    return pending.finally(() => {
      if (inFlightRef.current === pending) {
        inFlightRef.current = null;
      }
    });
  }, []);

  const bindRefetch = useCallback(
    (refetch: (options?: { cancelRefetch?: boolean }) => Promise<unknown>) => {
      refetchRef.current = refetch;
    },
    [],
  );

  return useMemo(
    () => ({ requestSync, trackQueryFn, bindRefetch }),
    [bindRefetch, requestSync, trackQueryFn],
  );
}

export function useGatedQuery<
  TQueryFnData,
  TError = Error,
  TData = TQueryFnData,
  TQueryKey extends QueryKey = QueryKey,
>(
  options: UseGatedQueryOptions<TQueryFnData, TError, TData, TQueryKey>,
): UseGatedQueryResult<TData, TError> {
  const {
    source,
    spec,
    topic = spec.topic,
    topicKey = null,
    subscribe = true,
    baseIntervalMs = spec.baseIntervalMs,
    queryFn,
    meta,
    placeholderData,
    ...queryOptions
  } = options;

  const store = useGatedStore();
  const health = useRealtimeHealth();
  const isEnabled =
    typeof queryOptions.enabled === "boolean" ? queryOptions.enabled : true;
  const shouldSubscribe = subscribe && isEnabled;

  const sync = useRealtimeSyncController({
    topic,
    topicKey,
    queryKey: queryOptions.queryKey,
    enabled: shouldSubscribe,
  });

  const refetchInterval =
    typeof baseIntervalMs === "function"
      ? (query: { state: { data: TQueryFnData | undefined; status: string } }) =>
          effectiveInterval(baseIntervalMs(query.state.data, query.state.status), health)
      : effectiveInterval(baseIntervalMs, health);

  const guardedPlaceholderData = placeholderData
    ? ((previousData: TQueryFnData | undefined, previousQuery: unknown) => {
        if (store.isDenied(source) || store.isGateDenied(source)) {
          return undefined;
        }
        const prevKey =
          typeof previousQuery === "object" &&
          previousQuery !== null &&
          "queryKey" in previousQuery
            ? (previousQuery as { queryKey: QueryKey }).queryKey
            : undefined;
        if (prevKey && !store.isQueryKeyAccepted(prevKey)) {
          return undefined;
        }
        if (typeof placeholderData === "function") {
          return (
            placeholderData as (
              prevData: TQueryFnData | undefined,
              prevQuery: unknown,
            ) => TQueryFnData | undefined
          )(previousData, previousQuery);
        }
        return placeholderData;
      })
    : undefined;

  const query = useQuery<TQueryFnData, TError, TData, TQueryKey>({
    ...queryOptions,
    ...(guardedPlaceholderData
      ? {
          placeholderData: guardedPlaceholderData as UseQueryOptions<
            TQueryFnData,
            TError,
            TData,
            TQueryKey
          >["placeholderData"],
        }
      : {}),
    meta: { ...meta, [REALTIME_SOURCE_META_KEY]: true },
    refetchInterval,
    queryFn: (ctx) =>
      sync.trackQueryFn(() =>
        store.gatedFetch(source, () => queryFn(ctx), {
          denyStatuses: spec.denyStatuses,
          queryKey: queryOptions.queryKey,
        }),
      ),
  });

  useEffect(() => {
    sync.bindRefetch(query.refetch);
  }, [sync, query.refetch]);

  const handleFallback = useCallback(() => {
    sync.requestSync("resync");
  }, [sync]);

  const currentBase =
    typeof baseIntervalMs === "function"
      ? baseIntervalMs(query.data as TQueryFnData | undefined, query.status)
      : baseIntervalMs;
  useFallbackRefetch(currentBase, shouldSubscribe, handleFallback);

  // Subscribe to TanStack Query's tracked data updates even when rendering from acceptedValues.
  void query.data;
  const denied = store.getDenial(source);
  const accepted = store.getAccepted<TData>(source, queryOptions.queryKey);
  const visibleData =
    denied !== null || store.isGateDenied(source)
      ? undefined
      : accepted !== undefined
        ? accepted
        : query.isPlaceholderData
          ? query.data
          : undefined;

  return {
    ...query,
    data: visibleData,
    denied,
  } as UseGatedQueryResult<TData, TError>;
}
