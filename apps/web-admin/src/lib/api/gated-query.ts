"use client";

import {
  useQuery,
  type QueryClient,
  type QueryFunctionContext,
  type QueryKey,
  type UseQueryOptions,
  type UseQueryResult,
} from "@tanstack/react-query";
import type { DenialRecord, GatedFetchOptions, Topic } from "@thi360/web-kit/realtime";
import type { RealtimeSourceKey, RealtimeSourceSpec } from "./realtime-sources";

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
  readonly baseIntervalMs?: number | false | ((data: TQueryFnData | undefined, status: string) => number | false);
  readonly queryFn: (context: QueryFunctionContext<TQueryKey>) => Promise<TQueryFnData>;
}

export type UseGatedQueryResult<TData, TError = Error> = UseQueryResult<TData, TError> & {
  readonly denied: DenialRecord | null;
};

export async function gatedSourceFetch<T>(
  _client: QueryClient,
  _source: RealtimeSourceKey,
  call: (generation: number) => Promise<T>,
  _options?: GatedFetchOptions,
): Promise<T> {
  return call(0);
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
    source: _source,
    spec: _spec,
    topic: _topic,
    topicKey: _topicKey,
    subscribe: _subscribe,
    baseIntervalMs: _baseIntervalMs,
    ...queryOptions
  } = options;
  const query = useQuery<TQueryFnData, TError, TData, TQueryKey>(queryOptions);
  return { ...query, denied: null };
}
