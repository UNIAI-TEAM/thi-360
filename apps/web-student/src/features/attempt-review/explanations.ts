import { useQueryClient } from "@tanstack/react-query";
import type { components } from "@thi360/api-client";
import {
  createSyncGate,
  effectiveInterval,
  useRealtimeHealth,
  useRealtimeSync,
  type SyncGate,
  type SyncReason,
} from "@thi360/web-kit/realtime";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { type AiBlockState, type AiOutput, displayedAiOutput, recordAiOutputView } from "@/features/ai";
import { ApiStatusError, createBrowserApiClient, toApiStatusError } from "@/lib/api/client";
import { useGatedQuery, useRealtimeFallbackRefetch } from "@/lib/realtime/gated-query";
import { attemptExplanationsSource } from "@/lib/realtime/sources";

export type AttemptExplanationsResponse = components["schemas"]["AttemptExplanationsResponse"];
export type ItemExplanationResponse = components["schemas"]["ItemExplanationResponse"];
export type ApiAiBlockState = ItemExplanationResponse["state"];
type ApiAiOutput = components["schemas"]["AiOutputDto"];

export type AttemptExplanationsLoader = (attemptId: string) => Promise<AttemptExplanationsResponse>;
export type AttemptItemExplanationRequester = (
  attemptId: string,
  itemId: string,
) => Promise<ApiAiBlockState>;
export type AiOutputViewRecorder = (outputId: string) => Promise<void>;

export const EXPLANATION_POLL_INTERVAL_MS = 2_000;

export const ATTEMPT_EXPLANATIONS_QUERY_KEY = (
  attemptId: string,
  userId: string | null = null,
  locale = "vi",
) => ["me", "attempts", "ai-explanations", userId, attemptId, locale] as const;

export async function loadAttemptExplanations(
  attemptId: string,
): Promise<AttemptExplanationsResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET(
    "/api/v1/me/attempts/{attemptId}/ai-explanations",
    { params: { path: { attemptId } } },
  );
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export async function requestAttemptItemExplanation(
  attemptId: string,
  itemId: string,
): Promise<ApiAiBlockState> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/me/attempts/{attemptId}/ai-explanations/{itemId}",
    { params: { path: { attemptId, itemId } } },
  );
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

function mapApiOutput(output: ApiAiOutput): AiOutput {
  return {
    id: output.id,
    createdAt: output.createdAt,
    content: output.content,
    underReview: output.underReview,
  };
}

export function mapApiAiBlockState(dto: ApiAiBlockState): AiBlockState {
  switch (dto.kind) {
    case "Hidden":
      return { kind: "Hidden" };
    case "Creatable":
      return { kind: "Creatable" };
    case "Generating":
      return dto.previous
        ? { kind: "Generating", previous: mapApiOutput(dto.previous) }
        : { kind: "Generating" };
    case "Failed":
      return dto.previous
        ? { kind: "Failed", failure: dto.failure, previous: mapApiOutput(dto.previous) }
        : { kind: "Failed", failure: dto.failure };
    case "Ready":
      return { kind: "Ready", output: mapApiOutput(dto.output) };
    case "Outdated":
      return {
        kind: "Outdated",
        previous: mapApiOutput(dto.previous),
        refresh: dto.refresh,
      };
    case "Paused":
      return { kind: "Paused" };
    case "NoBenefit":
      return { kind: "NoBenefit" };
    case "MediaUnsupported":
      return { kind: "MediaUnsupported" };
    case "NotEnoughData":
      return { kind: "NotEnoughData", reasons: dto.reasons };
  }
}

function toApiOutput(output: AiOutput): ApiAiOutput {
  return {
    id: output.id,
    createdAt: output.createdAt,
    content: (output.content ?? {}) as Record<string, never>,
    underReview: output.underReview,
  };
}

function toFailedApiState(previous: AiOutput | null): ApiAiBlockState {
  return {
    kind: "Failed",
    failure: "PROVIDER_UNAVAILABLE",
    ...(previous ? { previous: toApiOutput(previous) } : {}),
  };
}

function updateCachedItemState(
  current: AttemptExplanationsResponse | undefined,
  attemptId: string,
  locale: string,
  itemId: string,
  nextState: ApiAiBlockState,
): AttemptExplanationsResponse {
  if (!current) {
    return { attemptId, locale, items: [{ itemId, state: nextState }] };
  }
  const index = current.items.findIndex((entry) => entry.itemId === itemId);
  if (index === -1) {
    return { ...current, items: [...current.items, { itemId, state: nextState }] };
  }
  const nextItems = [...current.items];
  nextItems[index] = { itemId, state: nextState };
  return { ...current, items: nextItems };
}

export interface UseExplanationsOptions {
  enabled: boolean;
  userId?: string | null;
  locale?: string;
  loadExplanations?: AttemptExplanationsLoader;
  requestExplanation?: AttemptItemExplanationRequester;
  recordView?: AiOutputViewRecorder;
  pollIntervalMs?: number;
}

export interface UseExplanationsResult {
  getState: (itemId: string) => AiBlockState | undefined;
  isOpen: (itemId: string) => boolean;
  toggleItem: (itemId: string) => void;
  collapseItem: (itemId: string) => void;
  requestItem: (itemId: string) => void;
  markOutputViewed: (outputId: string) => void;
}

export function useExplanations(
  attemptId: string,
  {
    enabled,
    userId = null,
    locale = "vi",
    loadExplanations = loadAttemptExplanations,
    requestExplanation = requestAttemptItemExplanation,
    recordView = recordAiOutputView,
    pollIntervalMs = EXPLANATION_POLL_INTERVAL_MS,
  }: UseExplanationsOptions,
): UseExplanationsResult {
  const queryClient = useQueryClient();
  const queryKey = useMemo(
    () => ATTEMPT_EXPLANATIONS_QUERY_KEY(attemptId, userId, locale),
    [attemptId, userId, locale],
  );

  const [openState, setOpenState] = useState<{ attemptId: string; ids: ReadonlySet<string> }>(() => ({
    attemptId,
    ids: new Set(),
  }));
  const [inFlightState, setInFlightState] = useState<{
    attemptId: string;
    ids: ReadonlySet<string>;
  }>(() => ({
    attemptId,
    ids: new Set(),
  }));

  const openItemIds = useMemo(
    () => (openState.attemptId === attemptId ? openState.ids : new Set<string>()),
    [openState, attemptId],
  );
  const inFlightItemIds = useMemo(
    () => (inFlightState.attemptId === attemptId ? inFlightState.ids : new Set<string>()),
    [inFlightState, attemptId],
  );

  const inFlightRef = useRef<Set<string>>(new Set());
  const autoRequestedRef = useRef<Set<string>>(new Set());
  const viewedOutputIdsRef = useRef<Set<string>>(new Set());
  const requestExplanationRef = useRef(requestExplanation);
  const recordViewRef = useRef(recordView);

  useEffect(() => {
    requestExplanationRef.current = requestExplanation;
  }, [requestExplanation]);

  useEffect(() => {
    recordViewRef.current = recordView;
  }, [recordView]);

  useEffect(() => {
    inFlightRef.current.clear();
    autoRequestedRef.current.clear();
    viewedOutputIdsRef.current.clear();
  }, [attemptId]);

  const source = useMemo(
    () => (attemptId ? attemptExplanationsSource(attemptId, locale) : null),
    [attemptId, locale],
  );
  const health = useRealtimeHealth();
  const healthRef = useRef(health);
  useEffect(() => {
    healthRef.current = health;
  }, [health]);

  const cachedOnMountKeyRef = useRef<string | null>(null);
  const hadCachedDataOnMountRef = useRef(false);
  const cacheIdentity = `${attemptId}:${userId ?? ""}:${locale}`;
  useEffect(() => {
    if (cachedOnMountKeyRef.current === cacheIdentity) return;
    cachedOnMountKeyRef.current = cacheIdentity;
    hadCachedDataOnMountRef.current =
      queryClient.getQueryData<AttemptExplanationsResponse>(queryKey) !== undefined;
  }, [cacheIdentity, queryClient, queryKey]);

  const query = useGatedQuery(source, {
    queryKey,
    queryFn: () => loadExplanations(attemptId),
    enabled,
    retry: false,
    refetchInterval: (q) => {
      const items = q.state.data?.items;
      if (!items) return false;
      const base = items.some((entry) => entry.state.kind === "Generating") ? pollIntervalMs : false;
      return effectiveInterval(base, healthRef.current);
    },
  });

  const hasGenerating = Boolean(
    !query.isDenied && query.data?.items.some((entry) => entry.state.kind === "Generating"),
  );
  const subscribeWatch =
    enabled && Boolean(attemptId) && !query.isDenied && (query.data === undefined || hasGenerating);

  const refetchRef = useRef(query.refetch);
  const hasGeneratingRef = useRef(hasGenerating);
  const hasDataRef = useRef(query.data !== undefined);
  useEffect(() => {
    refetchRef.current = query.refetch;
    hasGeneratingRef.current = hasGenerating;
    hasDataRef.current = query.data !== undefined;
  }, [hasGenerating, query.data, query.refetch]);

  const syncGateRef = useRef<SyncGate | null>(null);
  useEffect(() => {
    const gate = createSyncGate(async () => {
      if (hasDataRef.current && !hasGeneratingRef.current) return;
      await refetchRef.current();
    });
    syncGateRef.current = gate;
    return () => {
      gate.dispose();
      syncGateRef.current = null;
    };
  }, [attemptId, locale, userId]);

  useEffect(() => {
    if (health.kind === "healthy" && enabled && hasGenerating && hadCachedDataOnMountRef.current) {
      syncGateRef.current?.attachToHealthy(true);
    }
  }, [cacheIdentity, enabled, hasGenerating, health.kind]);

  const syncExplanations = useCallback((reasons: SyncReason[]) => {
    syncGateRef.current?.request(reasons);
  }, []);
  const syncFallback = useCallback(() => {
    syncGateRef.current?.request("resync");
  }, []);

  useRealtimeSync("attempt", attemptId || null, syncExplanations, subscribeWatch);
  useRealtimeFallbackRefetch(enabled && hasGenerating, syncFallback);

  const serverStateByItemId = useMemo(() => {
    const map = new Map<string, AiBlockState>();
    if (query.isDenied) return map;
    for (const entry of query.data?.items ?? []) {
      map.set(entry.itemId, mapApiAiBlockState(entry.state));
    }
    return map;
  }, [query.data, query.isDenied]);

  const requestItem = useCallback(
    (itemId: string) => {
      if (inFlightRef.current.has(itemId)) return;
      inFlightRef.current.add(itemId);
      setInFlightState((prev) => {
        const next = new Set(prev.attemptId === attemptId ? prev.ids : undefined);
        next.add(itemId);
        return { attemptId, ids: next };
      });

      const currentServerState = serverStateByItemId.get(itemId);
      const previousOutput = currentServerState ? displayedAiOutput(currentServerState) : null;

      void requestExplanationRef
        .current(attemptId, itemId)
        .then((nextApiState) => {
          queryClient.setQueryData<AttemptExplanationsResponse>(queryKey, (current) =>
            updateCachedItemState(current, attemptId, locale, itemId, nextApiState),
          );
        })
        .catch((err: unknown) => {
          let fallbackState: ApiAiBlockState;
          if (err instanceof ApiStatusError && err.status === 403 && err.code === "AI_BENEFIT_NOT_INCLUDED") {
            fallbackState = { kind: "NoBenefit" };
          } else if (
            err instanceof ApiStatusError &&
            err.status === 409 &&
            err.code === "AI_MEDIA_NOT_SUPPORTED"
          ) {
            fallbackState = { kind: "MediaUnsupported" };
          } else {
            fallbackState = toFailedApiState(previousOutput);
          }
          queryClient.setQueryData<AttemptExplanationsResponse>(queryKey, (current) =>
            updateCachedItemState(current, attemptId, locale, itemId, fallbackState),
          );
        })
        .finally(() => {
          inFlightRef.current.delete(itemId);
          setInFlightState((prev) => {
            if (prev.attemptId !== attemptId || !prev.ids.has(itemId)) return prev;
            const next = new Set(prev.ids);
            next.delete(itemId);
            return { attemptId, ids: next };
          });
        });
    },
    [attemptId, locale, queryClient, queryKey, serverStateByItemId],
  );

  useEffect(() => {
    for (const id of [...autoRequestedRef.current]) {
      if (serverStateByItemId.get(id)?.kind !== "Creatable") {
        autoRequestedRef.current.delete(id);
      }
    }
    for (const id of openItemIds) {
      if (
        serverStateByItemId.get(id)?.kind === "Creatable" &&
        !autoRequestedRef.current.has(id) &&
        !inFlightRef.current.has(id)
      ) {
        autoRequestedRef.current.add(id);
        requestItem(id);
      }
    }
  }, [openItemIds, serverStateByItemId, requestItem]);

  const getState = useCallback(
    (itemId: string): AiBlockState | undefined => {
      if (query.isDenied) return undefined;
      const serverState = serverStateByItemId.get(itemId);
      if (!inFlightItemIds.has(itemId)) {
        return serverState;
      }
      const previous = serverState ? displayedAiOutput(serverState) : null;
      return previous ? { kind: "Generating", previous } : { kind: "Generating" };
    },
    [query.isDenied, serverStateByItemId, inFlightItemIds],
  );

  const isOpen = useCallback((itemId: string) => openItemIds.has(itemId), [openItemIds]);

  const toggleItem = useCallback(
    (itemId: string) => {
      const currentlyOpen = openItemIds.has(itemId);
      if (currentlyOpen) {
        setOpenState((prev) => {
          const next = new Set(prev.attemptId === attemptId ? prev.ids : undefined);
          next.delete(itemId);
          return { attemptId, ids: next };
        });
        return;
      }
      const serverState = serverStateByItemId.get(itemId);
      if (serverState?.kind === "Creatable") {
        autoRequestedRef.current.add(itemId);
        requestItem(itemId);
      }
      setOpenState((prev) => {
        const next = new Set(prev.attemptId === attemptId ? prev.ids : undefined);
        next.add(itemId);
        return { attemptId, ids: next };
      });
    },
    [attemptId, openItemIds, serverStateByItemId, requestItem],
  );

  const collapseItem = useCallback(
    (itemId: string) => {
      setOpenState((prev) => {
        if (prev.attemptId !== attemptId || !prev.ids.has(itemId)) return prev;
        const next = new Set(prev.ids);
        next.delete(itemId);
        return { attemptId, ids: next };
      });
    },
    [attemptId],
  );

  const markOutputViewed = useCallback((outputId: string) => {
    if (!outputId || viewedOutputIdsRef.current.has(outputId)) return;
    viewedOutputIdsRef.current.add(outputId);
    void recordViewRef.current(outputId).catch(() => undefined);
  }, []);

  return {
    getState,
    isOpen,
    toggleItem,
    collapseItem,
    requestItem,
    markOutputViewed,
  };
}
