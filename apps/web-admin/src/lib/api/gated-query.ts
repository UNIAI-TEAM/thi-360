"use client";

import {
  useQuery,
  useQueryClient,
  type QueryClient,
  type QueryFunctionContext,
  type QueryKey,
  type UseQueryOptions,
  type UseQueryResult,
} from "@tanstack/react-query";
import {
  createDenialStore,
  createFallbackTracker,
  effectiveInterval,
  useRealtimeHealth,
  useRealtimeSync,
  type DenialRecord,
  type DenialStore,
  type FallbackTracker,
  type GatedFetchOptions,
  type Topic,
} from "@thi360/web-kit/realtime";
import { useCallback, useEffect, useRef, useSyncExternalStore } from "react";
import { getPrincipalGuard, onAdminPrincipalEpochChange } from "./principal-guard";
import { REALTIME_SOURCE_META_KEY } from "./query-client";
import type { GateKey, RealtimeSourceKey, RealtimeSourceSpec } from "./realtime-sources";

interface AcceptedEntry {
  readonly generation: number;
  readonly value: unknown;
}

export interface GatedClientStore {
  readonly denialStore: DenialStore;
  gatedFetch<T>(
    source: RealtimeSourceKey,
    call: (generation: number) => Promise<T>,
    options?: GatedFetchOptions,
  ): Promise<T>;
  getAccepted<T>(source: RealtimeSourceKey): T | undefined;
  acceptExternal<T>(source: RealtimeSourceKey, value: T): void;
  isDenied(source: RealtimeSourceKey): boolean;
  isGateDenied(gate: GateKey): boolean;
  getDenial(source: RealtimeSourceKey): DenialRecord | null;
  getGateDenial(gate: GateKey): DenialRecord | null;
  subscribe(listener: () => void): () => void;
  version(): number;
}

function sourceKey(source: RealtimeSourceKey): string {
  return JSON.stringify([source.gate, source.resource, source.endpoint]);
}

function gatePrefix(gate: GateKey): string {
  return JSON.stringify([gate.gate, gate.resource]).slice(0, -1) + ",";
}

const storesByClient = new WeakMap<QueryClient, GatedClientStore>();

function createGatedClientStore(): GatedClientStore {
  const guard = getPrincipalGuard();
  const denialStore = createDenialStore({ epoch: () => guard.epoch() });
  const acceptedValues = new Map<string, AcceptedEntry>();
  const listeners = new Set<() => void>();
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

  onAdminPrincipalEpochChange((epoch) => {
    suppressNotify = true;
    denialStore.syncEpoch(epoch);
    suppressNotify = false;
    if (acceptedValues.size > 0) {
      acceptedValues.clear();
    }
    notify();
  });

  function pruneGateAccepted(gate: GateKey): void {
    const prefix = gatePrefix(gate);
    for (const key of Array.from(acceptedValues.keys())) {
      if (key.startsWith(prefix)) {
        acceptedValues.delete(key);
      }
    }
  }

  async function gatedFetch<T>(
    source: RealtimeSourceKey,
    call: (generation: number) => Promise<T>,
    options?: GatedFetchOptions,
  ): Promise<T> {
    const generation = denialStore.begin(source);
    try {
      const value = await call(generation);
      const prevVer = denialStore.version();
      suppressNotify = true;
      const accepted = denialStore.recordSuccess(source, generation);
      suppressNotify = false;
      if (accepted) {
        acceptedValues.set(sourceKey(source), { generation, value });
      }
      if (denialStore.version() !== prevVer) {
        notify();
      }
      return value;
    } catch (error) {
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

  function getAccepted<T>(source: RealtimeSourceKey): T | undefined {
    denialStore.syncEpoch(guard.epoch());
    if (denialStore.isDenied(source)) {
      return undefined;
    }
    const entry = acceptedValues.get(sourceKey(source));
    if (!entry) return undefined;
    if (!denialStore.accepts(source, entry.generation)) {
      acceptedValues.delete(sourceKey(source));
      return undefined;
    }
    return entry.value as T;
  }

  function acceptExternal<T>(source: RealtimeSourceKey, value: T): void {
    denialStore.syncEpoch(guard.epoch());
    if (denialStore.isDenied(source) || denialStore.isGateDenied(source)) {
      return;
    }
    const generation = denialStore.begin(source);
    const prevVer = denialStore.version();
    suppressNotify = true;
    const accepted = denialStore.recordSuccess(source, generation);
    suppressNotify = false;
    if (accepted) {
      acceptedValues.set(sourceKey(source), { generation, value });
      notify();
    } else if (denialStore.version() !== prevVer) {
      notify();
    }
  }

  return {
    denialStore,
    gatedFetch,
    getAccepted,
    acceptExternal,
    isDenied: (source) => {
      denialStore.syncEpoch(guard.epoch());
      return denialStore.isDenied(source);
    },
    isGateDenied: (gate) => {
      denialStore.syncEpoch(guard.epoch());
      return denialStore.isGateDenied(gate);
    },
    getDenial: (source) => {
      denialStore.syncEpoch(guard.epoch());
      return denialStore.getDenial(source);
    },
    getGateDenial: (gate) => {
      denialStore.syncEpoch(guard.epoch());
      return denialStore.getGateDenial(gate);
    },
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    version: () => ver,
  };
}

export function getGatedStore(client: QueryClient): GatedClientStore {
  let store = storesByClient.get(client);
  if (!store) {
    store = createGatedClientStore();
    storesByClient.set(client, store);
  }
  return store;
}

export function useGatedStore(): GatedClientStore {
  const client = useQueryClient();
  const store = getGatedStore(client);
  useSyncExternalStore(store.subscribe, store.version, store.version);
  return store;
}

export async function gatedSourceFetch<T>(
  client: QueryClient,
  source: RealtimeSourceKey,
  call: (generation: number) => Promise<T>,
  options?: GatedFetchOptions,
): Promise<T> {
  return getGatedStore(client).gatedFetch(source, call, options);
}

export function setGatedQueryData<T>(
  client: QueryClient,
  source: RealtimeSourceKey,
  queryKey: QueryKey,
  updater: T | ((prev: T | undefined) => T | undefined),
): T | undefined {
  const next = client.setQueryData<T>(queryKey, updater);
  if (next !== undefined) {
    getGatedStore(client).acceptExternal(source, next);
  }
  return next;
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
    ...queryOptions
  } = options;

  const store = useGatedStore();
  const health = useRealtimeHealth();

  const refetchInterval =
    typeof baseIntervalMs === "function"
      ? (query: { state: { data: TQueryFnData | undefined; status: string } }) =>
          effectiveInterval(baseIntervalMs(query.state.data, query.state.status), health)
      : effectiveInterval(baseIntervalMs, health);

  const query = useQuery<TQueryFnData, TError, TData, TQueryKey>({
    ...queryOptions,
    meta: { ...meta, [REALTIME_SOURCE_META_KEY]: true },
    refetchInterval,
    queryFn: (ctx) =>
      store.gatedFetch(source, () => queryFn(ctx), { denyStatuses: spec.denyStatuses }),
  });

  const refetchRef = useRef(query.refetch);
  useEffect(() => {
    refetchRef.current = query.refetch;
  }, [query.refetch]);

  const isEnabled =
    typeof queryOptions.enabled === "boolean" ? queryOptions.enabled : true;
  const shouldSubscribe = subscribe && isEnabled;

  const handleSync = useCallback(() => {
    void refetchRef.current();
  }, []);

  useRealtimeSync(topic, topicKey, handleSync, shouldSubscribe);

  const currentBase =
    typeof baseIntervalMs === "function"
      ? baseIntervalMs(query.data as TQueryFnData | undefined, query.status)
      : baseIntervalMs;
  useFallbackRefetch(currentBase, shouldSubscribe, handleSync);

  // Subscribe to TanStack Query's tracked data updates even when rendering from acceptedValues.
  void query.data;
  const denied = store.getDenial(source);
  const accepted = store.getAccepted<TData>(source);
  const visibleData =
    denied !== null
      ? undefined
      : accepted !== undefined
        ? accepted
        : query.isPlaceholderData && !store.isGateDenied(source)
          ? query.data
          : undefined;

  return {
    ...query,
    data: visibleData,
    denied,
  } as UseGatedQueryResult<TData, TError>;
}
