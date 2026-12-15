"use client";

import {
  QueryClientContext,
  useInfiniteQuery,
  useQuery,
  type DefaultError,
  type InfiniteData,
  type QueryClient,
  type QueryKey,
  type UseInfiniteQueryOptions,
  type UseInfiniteQueryResult,
  type UseQueryOptions,
  type UseQueryResult,
} from "@tanstack/react-query";
import {
  createDenialStore,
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
  useState,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import {
  ApiStatusError,
  onStudentPrincipalEpochChange,
  studentPrincipalGuard,
} from "@/lib/api/client";

export const REALTIME_SOURCE_META_KEY = "realtimeSource";

export class StaleGatedResponseError extends Error {
  constructor(readonly denial: DenialRecord) {
    super(`Response ignored while source is denied (HTTP ${denial.status})`);
    this.name = "StaleGatedResponseError";
  }
}

export function isRealtimeManagedQuery(query: { meta?: Record<string, unknown> } | undefined): boolean {
  return Boolean(query?.meta?.[REALTIME_SOURCE_META_KEY]);
}

const DenialStoreContext = createContext<DenialStore | null>(null);
const fallbackStoresByClient = new WeakMap<QueryClient, DenialStore>();

function createStudentDenialStore(): DenialStore {
  return createDenialStore({ epoch: () => studentPrincipalGuard.epoch() });
}

export function getDenialStoreForQueryClient(client: QueryClient): DenialStore {
  let store = fallbackStoresByClient.get(client);
  if (!store) {
    store = createStudentDenialStore();
    fallbackStoresByClient.set(client, store);
  }
  return store;
}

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
  const queryClient = useContext(QueryClientContext);
  const [localStore] = useState<DenialStore>(() => createStudentDenialStore());

  if (fromContext) return fromContext;
  if (queryClient) return getDenialStoreForQueryClient(queryClient);
  return localStore;
}

export function useDenialState(source: DenialSource | null): {
  isDenied: boolean;
  denial: DenialRecord | null;
  isGateDenied: boolean;
  gateDenial: DenialRecord | null;
} {
  const store = useDenialStore();
  useSyncExternalStore(
    (onStoreChange) => {
      const unsubStore = store.subscribe(onStoreChange);
      const unsubEpoch = onStudentPrincipalEpochChange(() => {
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
          const activeDenial = store.getDenial(source);
          if (activeDenial) {
            throw new StaleGatedResponseError(activeDenial);
          }
        }
        return result;
      } catch (error) {
        if (!(error instanceof StaleGatedResponseError)) {
          store.recordError(source, generation, error, gatedOptions);
        }
        throw error;
      }
    },
  });

  const { isDenied, denial } = useDenialState(source);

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
          const activeDenial = store.getDenial(source);
          if (activeDenial) {
            throw new StaleGatedResponseError(activeDenial);
          }
        }
        return result;
      } catch (error) {
        if (!(error instanceof StaleGatedResponseError)) {
          store.recordError(source, generation, error, gatedOptions);
        }
        throw error;
      }
    },
  });

  const { isDenied, denial } = useDenialState(source);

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
