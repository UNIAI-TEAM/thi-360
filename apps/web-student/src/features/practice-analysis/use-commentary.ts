"use client";

import { useQueryClient } from "@tanstack/react-query";
import {
  createSyncGate,
  effectiveInterval,
  useRealtimeHealth,
  useRealtimeSync,
  type SyncGate,
  type SyncReason,
} from "@thi360/web-kit/realtime";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  type AiBlockState,
  type AiOutput,
  displayedAiOutput,
  recordAiOutputView,
} from "@/features/ai";
import { ApiStatusError } from "@/lib/api/client";
import { useGatedQuery, useRealtimeFallbackRefetch } from "@/lib/realtime/gated-query";
import { practiceCommentarySource } from "@/lib/realtime/sources";
import {
  type CommentaryLoader,
  type CommentaryOutput,
  type CommentaryRequester,
  type CommentaryResponse,
  type CommentaryScopeParams,
  loadPracticeCommentary,
  mapCommentaryBlockState,
  PRACTICE_COMMENTARY_QUERY_KEY,
  requestPracticeCommentary,
} from "./api";

export const COMMENTARY_POLL_INTERVAL_MS = 2_000;

export type AiOutputViewRecorder = (outputId: string) => Promise<void>;

export interface UseCommentaryOptions {
  enabled: boolean;
  userId?: string | null;
  locale?: string;
  loadCommentary?: CommentaryLoader;
  requestCommentary?: CommentaryRequester;
  recordView?: AiOutputViewRecorder;
  pollIntervalMs?: number;
}

export interface UseCommentaryResult {
  state: AiBlockState<CommentaryOutput>;
  fingerprint: string | null;
  isLoading: boolean;
  requestNow: () => void;
  retry: () => void;
  markViewed: (outputId: string) => void;
}

function buildScopeKey(scope: CommentaryScopeParams | null, locale: string): string {
  if (!scope) return "";
  return `${scope.kind}|${scope.subjectItemId ?? ""}|${scope.range}|${locale}`;
}

function toDtoOutput(output: AiOutput<CommentaryOutput>) {
  return {
    id: output.id,
    createdAt: output.createdAt,
    content: output.content,
    underReview: output.underReview,
  };
}

export function useCommentary(
  scope: CommentaryScopeParams | null,
  {
    enabled,
    userId = null,
    locale = "vi",
    loadCommentary = loadPracticeCommentary,
    requestCommentary = requestPracticeCommentary,
    recordView = recordAiOutputView,
    pollIntervalMs = COMMENTARY_POLL_INTERVAL_MS,
  }: UseCommentaryOptions,
): UseCommentaryResult {
  const queryClient = useQueryClient();
  const activeScope = enabled && scope && scope.kind ? scope : null;
  const scopeKey = useMemo(() => buildScopeKey(activeScope, locale), [activeScope, locale]);

  const queryKey = useMemo(
    () =>
      activeScope
        ? PRACTICE_COMMENTARY_QUERY_KEY(activeScope, userId, locale)
        : (["me", "practice-analysis", "commentary", "disabled"] as const),
    [activeScope, userId, locale],
  );

  const [inFlightScopeKeys, setInFlightScopeKeys] = useState<readonly string[]>([]);
  const inFlightKeysRef = useRef<Set<string>>(new Set());
  const requestedFingerprintsRef = useRef<Set<string>>(new Set());
  const viewedOutputIdsRef = useRef<Set<string>>(new Set());

  const loadRef = useRef(loadCommentary);
  const requestRef = useRef(requestCommentary);
  const recordViewRef = useRef(recordView);

  useEffect(() => {
    loadRef.current = loadCommentary;
  }, [loadCommentary]);

  useEffect(() => {
    requestRef.current = requestCommentary;
  }, [requestCommentary]);

  useEffect(() => {
    recordViewRef.current = recordView;
  }, [recordView]);

  const source = useMemo(
    () => (scopeKey ? practiceCommentarySource(scopeKey) : null),
    [scopeKey],
  );
  const health = useRealtimeHealth();
  const healthRef = useRef(health);
  useEffect(() => {
    healthRef.current = health;
  }, [health]);

  const cachedOnMountKeyRef = useRef<string | null>(null);
  const hadCachedDataOnMountRef = useRef(false);
  const cacheIdentity = `${scopeKey ?? ""}:${userId ?? ""}`;
  useEffect(() => {
    if (cachedOnMountKeyRef.current === cacheIdentity) return;
    cachedOnMountKeyRef.current = cacheIdentity;
    hadCachedDataOnMountRef.current = Boolean(
      activeScope && queryClient.getQueryData<CommentaryResponse>(queryKey) !== undefined,
    );
  }, [activeScope, cacheIdentity, queryClient, queryKey]);

  const query = useGatedQuery(source, {
    queryKey,
    queryFn: () => loadRef.current(activeScope!),
    enabled: Boolean(activeScope),
    retry: false,
    refetchInterval: (q) => {
      const base = q.state.data?.state?.kind === "Generating" ? pollIntervalMs : false;
      return effectiveInterval(base, healthRef.current);
    },
  });

  const isGenerating = Boolean(!query.isDenied && query.data?.state?.kind === "Generating");
  const subscribeWatch =
    Boolean(activeScope) && !query.isDenied && (query.data === undefined || isGenerating);

  const refetchRef = useRef(query.refetch);
  const isGeneratingRef = useRef(isGenerating);
  const hasDataRef = useRef(query.data !== undefined);
  useEffect(() => {
    refetchRef.current = query.refetch;
    isGeneratingRef.current = isGenerating;
    hasDataRef.current = query.data !== undefined;
  }, [isGenerating, query.data, query.refetch]);

  const syncGateRef = useRef<SyncGate | null>(null);
  useEffect(() => {
    const gate = createSyncGate(async () => {
      if (hasDataRef.current && !isGeneratingRef.current) return;
      await refetchRef.current();
    });
    syncGateRef.current = gate;
    return () => {
      gate.dispose();
      syncGateRef.current = null;
    };
  }, [cacheIdentity]);

  useEffect(() => {
    if (health.kind === "healthy" && Boolean(activeScope) && isGenerating && hadCachedDataOnMountRef.current) {
      syncGateRef.current?.attachToHealthy(true);
    }
  }, [activeScope, cacheIdentity, health.kind, isGenerating]);

  const syncCommentary = useCallback((reasons: SyncReason[]) => {
    syncGateRef.current?.request(reasons);
  }, []);
  const syncFallback = useCallback(() => {
    syncGateRef.current?.request("resync");
  }, []);

  useRealtimeSync("practice.commentary", null, syncCommentary, subscribeWatch);
  useRealtimeFallbackRefetch(Boolean(activeScope) && isGenerating, syncFallback);

  const serverState = useMemo<AiBlockState<CommentaryOutput>>(() => {
    if (!activeScope) return { kind: "Hidden" };
    if (query.isDenied) {
      if (query.denial?.status === 403) {
        return { kind: "NoBenefit" };
      }
      return { kind: "Failed", failure: "PROVIDER_UNAVAILABLE" };
    }
    if (query.data) {
      return mapCommentaryBlockState(query.data.state);
    }
    if (query.isError) {
      if (query.error instanceof ApiStatusError && query.error.status === 403) {
        return { kind: "NoBenefit" };
      }
      return { kind: "Failed", failure: "PROVIDER_UNAVAILABLE" };
    }
    return { kind: "Hidden" };
  }, [activeScope, query.data, query.denial, query.isDenied, query.isError, query.error]);

  const sendPost = useCallback(
    (targetScope: CommentaryScopeParams, targetScopeKey: string, targetQueryKey: readonly unknown[]) => {
      if (inFlightKeysRef.current.has(targetScopeKey)) return;
      inFlightKeysRef.current.add(targetScopeKey);
      setInFlightScopeKeys((current) =>
        current.includes(targetScopeKey) ? current : [...current, targetScopeKey],
      );

      const cached = queryClient.getQueryData<CommentaryResponse>(targetQueryKey);
      const cachedState = cached ? mapCommentaryBlockState(cached.state) : undefined;
      const previous = cachedState ? displayedAiOutput(cachedState) : null;

      void requestRef
        .current(targetScope)
        .then((nextResponse) => {
          if (nextResponse.fingerprint) {
            requestedFingerprintsRef.current.add(`${targetScopeKey}|${nextResponse.fingerprint}`);
          }
          queryClient.setQueryData<CommentaryResponse>(targetQueryKey, nextResponse);
        })
        .catch((err: unknown) => {
          const fallbackResponse: CommentaryResponse = {
            fingerprint: cached?.fingerprint,
            locale: cached?.locale ?? locale,
            state:
              err instanceof ApiStatusError && err.status === 403
                ? previous
                  ? { kind: "Outdated", previous: toDtoOutput(previous), refresh: "NONE" }
                  : { kind: "NoBenefit" }
                : {
                    kind: "Failed",
                    failure: "PROVIDER_UNAVAILABLE",
                    ...(previous ? { previous: toDtoOutput(previous) } : {}),
                  },
          };
          queryClient.setQueryData<CommentaryResponse>(targetQueryKey, fallbackResponse);
        })
        .finally(() => {
          inFlightKeysRef.current.delete(targetScopeKey);
          setInFlightScopeKeys((current) => current.filter((key) => key !== targetScopeKey));
        });
    },
    [locale, queryClient],
  );

  const fingerprint = query.data?.fingerprint ?? null;

  useEffect(() => {
    if (!activeScope || !scopeKey || !fingerprint) return;
    const shouldCreate =
      serverState.kind === "Creatable" ||
      (serverState.kind === "Outdated" && serverState.refresh === "CREATE");
    if (!shouldCreate) return;

    const dedupeKey = `${scopeKey}|${fingerprint}`;
    if (requestedFingerprintsRef.current.has(dedupeKey) || inFlightKeysRef.current.has(scopeKey)) {
      return;
    }
    requestedFingerprintsRef.current.add(dedupeKey);
    sendPost(activeScope, scopeKey, queryKey);
  }, [activeScope, scopeKey, fingerprint, serverState, queryKey, sendPost]);

  const requestNow = useCallback(() => {
    if (!activeScope || !scopeKey) return;
    if (fingerprint) {
      requestedFingerprintsRef.current.add(`${scopeKey}|${fingerprint}`);
    }
    sendPost(activeScope, scopeKey, queryKey);
  }, [activeScope, scopeKey, fingerprint, queryKey, sendPost]);

  const retry = useCallback(() => {
    if (!activeScope || !scopeKey) return;
    if (query.isError && !query.data) {
      void query.refetch();
      return;
    }
    sendPost(activeScope, scopeKey, queryKey);
  }, [activeScope, scopeKey, query, queryKey, sendPost]);

  const markViewed = useCallback((outputId: string) => {
    if (!outputId || viewedOutputIdsRef.current.has(outputId)) return;
    viewedOutputIdsRef.current.add(outputId);
    void recordViewRef.current(outputId).catch(() => undefined);
  }, []);

  const effectiveState = useMemo<AiBlockState<CommentaryOutput>>(() => {
    if (query.isDenied) {
      return serverState;
    }
    if (scopeKey && inFlightScopeKeys.includes(scopeKey)) {
      const previous = displayedAiOutput(serverState);
      return previous ? { kind: "Generating", previous } : { kind: "Generating" };
    }
    return serverState;
  }, [inFlightScopeKeys, query.isDenied, scopeKey, serverState]);

  return {
    state: effectiveState,
    fingerprint,
    isLoading: Boolean(activeScope) && query.isLoading && !query.data,
    requestNow,
    retry,
    markViewed,
  };
}
