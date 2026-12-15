"use client";

import {
  useInfiniteQuery,
  useQuery,
  useQueryClient,
  type DefaultError,
  type InfiniteData,
  type QueryClient,
  type QueryKey,
  type UseInfiniteQueryOptions,
  type UseInfiniteQueryResult,
  type UseQueryOptions,
  type UseQueryResult,
} from "@tanstack/react-query";
import { onPrincipalEpochChange } from "@thi360/api-client";
import {
  useRealtimeHealth,
  type DenialRecord,
  type DenialSource,
  type DenialStore,
  type GatedFetchOptions,
} from "@thi360/web-kit/realtime";
import {
  createContext,
  createElement,
  useContext,
  useEffect,
  useRef,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import type { StudentSession } from "@/features/session/api";
import { ApiStatusError, studentPrincipalGuard } from "@/lib/api/client";

export type SessionReconcileOutcome =
  | { readonly kind: "session"; readonly session: StudentSession }
  | { readonly kind: "guest" }
  | { readonly kind: "error" };

export type SessionReconcileEvent =
  | { readonly phase: "started"; readonly seq: number }
  | { readonly phase: "settled"; readonly seq: number; readonly outcome: SessionReconcileOutcome }
  | { readonly phase: "logged-out"; readonly seq: number };

export interface SessionReconciler {
  subscribe(listener: (event: SessionReconcileEvent) => void): () => void;
  isReconciling(): boolean;
}

const SessionReconcilerContext = createContext<SessionReconciler | null>(null);

export function SessionReconcilerProvider({
  reconciler,
  children,
}: {
  reconciler: SessionReconciler;
  children?: ReactNode;
}) {
  return createElement(SessionReconcilerContext.Provider, { value: reconciler }, children);
}

export function useSessionReconciler(): SessionReconciler | null {
  return useContext(SessionReconcilerContext);
}

export const REALTIME_SOURCE_META_KEY = "realtimeSource";

export class StaleGatedResponseError extends Error {
  constructor(readonly denial: DenialRecord | null = null) {
    super(
      denial
        ? `Response ignored while source is denied (HTTP ${denial.status})`
        : "Response ignored because a newer request or session epoch superseded it",
    );
    this.name = "StaleGatedResponseError";
  }
}

function isDenialSource(value: unknown): value is DenialSource {
  return (
    typeof value === "object" &&
    value !== null &&
    "gate" in value &&
    "endpoint" in value &&
    "resource" in value
  );
}

function clearDeniedCachedQueries(
  queryClient: QueryClient,
  store: DenialStore,
  source: DenialSource,
): void {
  for (const query of queryClient.getQueryCache().getAll()) {
    const metaSource = query.meta?.[REALTIME_SOURCE_META_KEY];
    if (
      isDenialSource(metaSource) &&
      metaSource.gate === source.gate &&
      metaSource.resource === source.resource &&
      store.isDenied(metaSource) &&
      query.state.data !== undefined
    ) {
      query.setState({ data: undefined, dataUpdatedAt: 0 });
    }
  }
}

export function isRealtimeManagedQuery(query: { meta?: Record<string, unknown> } | undefined): boolean {
  return Boolean(query?.meta?.[REALTIME_SOURCE_META_KEY]);
}

const DenialStoreContext = createContext<DenialStore | null>(null);

export function DenialStoreProvider({
  store,
  children,
}: {
  store: DenialStore;
  children?: ReactNode;
}) {
  return createElement(DenialStoreContext.Provider, { value: store }, children);
}

export function useDenialStore(): DenialStore {
  const fromContext = useContext(DenialStoreContext);
  if (!fromContext) {
    throw new Error("useDenialStore must be used within DenialStoreProvider");
  }
  return fromContext;
}

export function useDenialState(
  source: DenialSource | null,
  providedStore?: DenialStore,
): {
  isDenied: boolean;
  denial: DenialRecord | null;
  isGateDenied: boolean;
  gateDenial: DenialRecord | null;
} {
  const contextStore = useContext(DenialStoreContext);
  const store = providedStore ?? contextStore;
  if (!store) {
    throw new Error("useDenialState must be used within DenialStoreProvider");
  }
  useSyncExternalStore(
    (onStoreChange) => {
      const unsubStore = store.subscribe(onStoreChange);
      const unsubEpoch = onPrincipalEpochChange(studentPrincipalGuard, () => {
        store.syncEpoch(studentPrincipalGuard.epoch());
        onStoreChange();
      });
      return () => {
        unsubStore();
        unsubEpoch();
      };
    },
    () => `${store.version()}:${studentPrincipalGuard.epoch()}`,
    () => `0:0`,
  );

  if (!source) {
    return { isDenied: false, denial: null, isGateDenied: false, gateDenial: null };
  }

  const denial = store.getDenial(source);
  const gateDenial = store.getGateDenial(source);
  return {
    isDenied: denial !== null,
    denial,
    isGateDenied: gateDenial !== null,
    gateDenial,
  };
}

function toDenialError(denial: DenialRecord): ApiStatusError {
  return new ApiStatusError(denial.status, "", {
    code: denial.code ?? undefined,
  });
}

export type GatedQueryResult<TData, TError = DefaultError> = UseQueryResult<TData, TError> & {
  readonly isDenied: boolean;
  readonly denial: DenialRecord | null;
};

export function useGatedQuery<
  TQueryFnData = unknown,
  TError = DefaultError,
  TData = TQueryFnData,
  TQueryKey extends QueryKey = QueryKey,
>(
  source: DenialSource | null,
  options: Omit<UseQueryOptions<TQueryFnData, TError, TData, TQueryKey>, "queryFn"> & {
    queryFn: () => Promise<TQueryFnData>;
    gatedOptions?: GatedFetchOptions;
  },
): GatedQueryResult<TData, TError> {
  const store = useDenialStore();
  const queryClient = useQueryClient();
  const { queryFn, gatedOptions, meta, ...rest } = options;
  const query = useQuery<TQueryFnData, TError, TData, TQueryKey>({
    ...rest,
    meta: {
      ...meta,
      [REALTIME_SOURCE_META_KEY]: source ?? true,
    },
    queryFn: async () => {
      if (!source) {
        return queryFn();
      }
      const generation = store.begin(source);
      try {
        const result = await queryFn();
        const accepted = store.recordSuccess(source, generation);
        if (!accepted) {
          throw new StaleGatedResponseError(store.getDenial(source));
        }
        return result;
      } catch (error) {
        if (!(error instanceof StaleGatedResponseError)) {
          if (store.recordError(source, generation, error, gatedOptions)) {
            clearDeniedCachedQueries(queryClient, store, source);
          }
        }
        throw error;
      }
    },
  });

  const { isDenied, denial } = useDenialState(source, store);

  useEffect(() => {
    if (isDenied && source) {
      clearDeniedCachedQueries(queryClient, store, source);
    }
  }, [isDenied, queryClient, source, store]);

  if (isDenied && denial) {
    const resolvedError = (
      query.error && !(query.error instanceof StaleGatedResponseError)
        ? query.error
        : toDenialError(denial)
    ) as TError;
    return {
      ...query,
      data: undefined,
      isDenied: true,
      denial,
      isError: true,
      isSuccess: false,
      error: resolvedError,
    } as GatedQueryResult<TData, TError>;
  }

  return {
    ...query,
    isDenied: false,
    denial: null,
  };
}

export type GatedInfiniteQueryResult<TData, TError = DefaultError> = UseInfiniteQueryResult<
  TData,
  TError
> & {
  readonly isDenied: boolean;
  readonly denial: DenialRecord | null;
};

export function useGatedInfiniteQuery<
  TQueryFnData,
  TError = DefaultError,
  TData = InfiniteData<TQueryFnData>,
  TQueryKey extends QueryKey = QueryKey,
  TPageParam = unknown,
>(
  source: DenialSource | null,
  options: Omit<
    UseInfiniteQueryOptions<TQueryFnData, TError, TData, TQueryKey, TPageParam>,
    "queryFn"
  > & {
    queryFn: (context: { pageParam: TPageParam }) => Promise<TQueryFnData>;
    gatedOptions?: GatedFetchOptions;
  },
): GatedInfiniteQueryResult<TData, TError> {
  const store = useDenialStore();
  const queryClient = useQueryClient();
  const { queryFn, gatedOptions, meta, ...rest } = options;

  const query = useInfiniteQuery<TQueryFnData, TError, TData, TQueryKey, TPageParam>({
    ...rest,
    meta: {
      ...meta,
      [REALTIME_SOURCE_META_KEY]: source ?? true,
    },
    queryFn: async ({ pageParam }) => {
      const typedPageParam = pageParam as TPageParam;
      if (!source) {
        return queryFn({ pageParam: typedPageParam });
      }
      const generation = store.begin(source);
      try {
        const result = await queryFn({ pageParam: typedPageParam });
        const accepted = store.recordSuccess(source, generation);
        if (!accepted) {
          throw new StaleGatedResponseError(store.getDenial(source));
        }
        return result;
      } catch (error) {
        if (!(error instanceof StaleGatedResponseError)) {
          if (store.recordError(source, generation, error, gatedOptions)) {
            clearDeniedCachedQueries(queryClient, store, source);
          }
        }
        throw error;
      }
    },
  });

  const { isDenied, denial } = useDenialState(source, store);

  useEffect(() => {
    if (isDenied && source) {
      clearDeniedCachedQueries(queryClient, store, source);
    }
  }, [isDenied, queryClient, source, store]);

  if (isDenied && denial) {
    const resolvedError = (
      query.error && !(query.error instanceof StaleGatedResponseError)
        ? query.error
        : toDenialError(denial)
    ) as TError;
    return {
      ...query,
      data: undefined,
      isDenied: true,
      denial,
      isError: true,
      isSuccess: false,
      error: resolvedError,
    } as GatedInfiniteQueryResult<TData, TError>;
  }

  return {
    ...query,
    isDenied: false,
    denial: null,
  };
}

export function useRealtimeFallbackRefetch(
  stretchedAndActive: boolean,
  onFallback: () => void,
): void {
  const health = useRealtimeHealth();
  const wasHealthyRef = useRef(false);
  const wasStretchedRef = useRef(false);
  const onFallbackRef = useRef(onFallback);

  useEffect(() => {
    onFallbackRef.current = onFallback;
  }, [onFallback]);

  useEffect(() => {
    if (!stretchedAndActive) {
      wasStretchedRef.current = false;
      wasHealthyRef.current = health.kind === "healthy";
      return;
    }

    if (health.kind === "healthy") {
      wasHealthyRef.current = true;
      wasStretchedRef.current = true;
      return;
    }

    if (health.kind === "unhealthy" && wasHealthyRef.current && wasStretchedRef.current) {
      wasHealthyRef.current = false;
      wasStretchedRef.current = false;
      const visible =
        typeof document === "undefined" || document.visibilityState !== "hidden";
      if (visible) {
        onFallbackRef.current();
      }
    } else if (health.kind === "idle") {
      wasHealthyRef.current = false;
      wasStretchedRef.current = false;
    }
  }, [health.kind, stretchedAndActive]);
}
