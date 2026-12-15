"use client";

import { useQueryClient } from "@tanstack/react-query";
import {
  createDeadlineDebt,
  createSyncGate,
  effectiveInterval,
  useRealtimeHealth,
  useRealtimeSync,
  type DeadlineDebt,
  type SyncGate,
  type SyncReason,
} from "@thi360/web-kit/realtime";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useGatedQuery, useRealtimeFallbackRefetch } from "@/lib/realtime/gated-query";
import { attemptResultSource } from "@/lib/realtime/sources";
import {
  ATTEMPT_RESULT_QUERY_KEY,
  ESSAY_AI_POLL_INTERVAL_MS,
  ESSAY_AI_POLL_TIMEOUT_MS,
  GRADING_POLL_INTERVAL_MS,
  GRADING_POLL_TIMEOUT_MS,
  PENDING_REVIEW_POLL_INTERVAL_MS,
  type AttemptResultLoader,
  type AttemptResultResponse,
} from "./api";

export interface ResultPollOptions {
  gradingTimedOut?: boolean;
  aiPendingTimedOut?: boolean;
  hidden?: boolean;
  watchEssayAiPending?: boolean;
}

export function resultPollInterval(
  result: AttemptResultResponse | undefined,
  options: ResultPollOptions = {},
): number | false {
  if (!result || options.hidden) return false;
  if (result.state === "GRADING") {
    return options.gradingTimedOut ? false : GRADING_POLL_INTERVAL_MS;
  }
  if (options.watchEssayAiPending === false) {
    return false;
  }
  if (result.state === "PENDING_REVIEW") {
    if (result.essayAiPending === true && !options.aiPendingTimedOut) {
      return ESSAY_AI_POLL_INTERVAL_MS;
    }
    return PENDING_REVIEW_POLL_INTERVAL_MS;
  }
  if (result.appeal?.openCase != null) {
    return PENDING_REVIEW_POLL_INTERVAL_MS;
  }
  return false;
}

function readDocumentHidden(): boolean {
  return typeof document !== "undefined" && document.visibilityState === "hidden";
}

export function useAttemptResultQuery({
  attemptId,
  userId,
  enabled,
  loadResult,
  watchEssayAiPending = true,
}: {
  attemptId: string;
  userId: string | null;
  enabled: boolean;
  loadResult: AttemptResultLoader;
  watchEssayAiPending?: boolean;
}) {
  const queryClient = useQueryClient();
  const [timedOutToken, setTimedOutToken] = useState<string | null>(null);
  const [aiTimedOutToken, setAiTimedOutToken] = useState<string | null>(null);
  const [reloadCount, setReloadCount] = useState(0);
  const [isHidden, setIsHidden] = useState<boolean>(readDocumentHidden);

  const pollToken = `${attemptId}:${reloadCount}`;
  const health = useRealtimeHealth();
  const healthRef = useRef(health);
  useEffect(() => {
    healthRef.current = health;
  }, [health]);

  const queryKey = useMemo(
    () => ATTEMPT_RESULT_QUERY_KEY(attemptId, userId),
    [attemptId, userId],
  );
  const cachedOnMountKeyRef = useRef<string | null>(null);
  const hadCachedDataOnMountRef = useRef(false);
  const cacheIdentity = `${attemptId}:${userId ?? ""}`;
  useEffect(() => {
    if (cachedOnMountKeyRef.current === cacheIdentity) return;
    cachedOnMountKeyRef.current = cacheIdentity;
    hadCachedDataOnMountRef.current =
      queryClient.getQueryData<AttemptResultResponse>(queryKey) !== undefined;
  }, [cacheIdentity, queryClient, queryKey]);

  const source = useMemo(
    () => (attemptId ? attemptResultSource(attemptId) : null),
    [attemptId],
  );

  const gradingDebtRef = useRef<{
    token: string;
    deadlineAt: number;
    debt: DeadlineDebt<AttemptResultResponse>;
  } | null>(null);

  const aiDeadlineRef = useRef<{
    token: string;
    deadlineAt: number;
  } | null>(null);

  const refetchRef = useRef<() => Promise<{ data?: AttemptResultResponse; error?: unknown }>>(
    async () => ({}),
  );

  const resultQuery = useGatedQuery(source, {
    queryKey,
    queryFn: async () => {
      const startedAt = Date.now();
      const data = await loadResult(attemptId);
      const entry = gradingDebtRef.current;
      if (entry && entry.token === pollToken) {
        entry.debt.recordFetch(startedAt, data);
      }
      return data;
    },
    enabled,
    retry: false,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: false,
    refetchInterval: (query) => {
      const base = resultPollInterval(query.state.data, {
        gradingTimedOut: timedOutToken === pollToken,
        aiPendingTimedOut: aiTimedOutToken === pollToken,
        hidden: isHidden || readDocumentHidden(),
        watchEssayAiPending,
      });
      return effectiveInterval(base, healthRef.current);
    },
  });

  const { refetch: refetchResult } = resultQuery;
  useEffect(() => {
    refetchRef.current = async () => {
      const res = await refetchResult();
      return { data: res.data, error: res.error };
    };
  }, [refetchResult]);

  const data = resultQuery.data;
  const isGrading = data?.state === "GRADING";
  const currentGradingToken = isGrading ? pollToken : null;
  const gradingTimedOut = currentGradingToken !== null && timedOutToken === currentGradingToken;

  const isAiPending =
    watchEssayAiPending && data?.state === "PENDING_REVIEW" && data.essayAiPending === true;
  const currentAiToken = isAiPending ? pollToken : null;
  const aiPendingTimedOut = currentAiToken !== null && aiTimedOutToken === currentAiToken;

  const activeWatch =
    enabled &&
    !resultQuery.isDenied &&
    resultPollInterval(data, {
      gradingTimedOut,
      aiPendingTimedOut,
      hidden: false,
      watchEssayAiPending,
    }) !== false;

  // Subscribe before/during the initial GET once attemptId is known so signals in flight are not missed.
  const subscribeWatch =
    enabled && Boolean(attemptId) && !resultQuery.isDenied && (data === undefined || activeWatch);

  const latestRef = useRef({
    enabled,
    data,
    gradingTimedOut,
    aiPendingTimedOut,
    watchEssayAiPending,
    activeWatch,
  });

  useEffect(() => {
    latestRef.current = {
      enabled,
      data,
      gradingTimedOut,
      aiPendingTimedOut,
      watchEssayAiPending,
      activeWatch,
    };
  });

  const syncGateRef = useRef<SyncGate | null>(null);
  useEffect(() => {
    const gate = createSyncGate(async () => {
      const latest = latestRef.current;
      if (!latest.enabled) return;
      if (
        latest.data !== undefined &&
        resultPollInterval(latest.data, {
          gradingTimedOut: latest.gradingTimedOut,
          aiPendingTimedOut: latest.aiPendingTimedOut,
          hidden: false,
          watchEssayAiPending: latest.watchEssayAiPending,
        }) === false
      ) {
        return;
      }
      await refetchRef.current();
    });
    syncGateRef.current = gate;
    return () => {
      gate.dispose();
      syncGateRef.current = null;
    };
  }, [attemptId, userId]);

  useEffect(() => {
    if (health.kind === "healthy" && activeWatch && hadCachedDataOnMountRef.current) {
      syncGateRef.current?.attachToHealthy(true);
    }
  }, [activeWatch, cacheIdentity, health.kind]);

  const requestResultSync = useCallback((reasons: SyncReason | readonly SyncReason[]) => {
    const entry = gradingDebtRef.current;
    if (entry && entry.debt.wasStretched() && Date.now() >= entry.deadlineAt) {
      void entry.debt.onDeadlineReached();
      return;
    }
    syncGateRef.current?.request(reasons);
  }, []);

  const syncFromFallback = useCallback(() => {
    requestResultSync("resync");
  }, [requestResultSync]);

  useRealtimeSync("attempt", attemptId || null, requestResultSync, subscribeWatch);
  useRealtimeFallbackRefetch(
    activeWatch && (isGrading || isAiPending),
    syncFromFallback,
  );

  const createGradingDebtEntry = useCallback(
    (token: string, deadlineAt: number) => ({
      token,
      deadlineAt,
      debt: createDeadlineDebt<AttemptResultResponse>({
        deadlineAt,
        fetchLatest: async () => {
          const res = await refetchRef.current();
          if (res.error) throw res.error;
          if (!res.data) throw new Error("Missing result after deadline catch-up");
          return res.data;
        },
        isTerminal: (val) => val.state !== "GRADING",
        onTimeout: () => {
          setTimedOutToken(token);
        },
      }),
    }),
    [],
  );

  useEffect(() => {
    if (!currentGradingToken) {
      if (gradingDebtRef.current) {
        gradingDebtRef.current.debt.dispose();
        gradingDebtRef.current = null;
      }
      return;
    }

    if (gradingDebtRef.current?.token !== currentGradingToken) {
      gradingDebtRef.current?.debt.dispose();
      const deadlineAt = Date.now() + GRADING_POLL_TIMEOUT_MS;
      gradingDebtRef.current = createGradingDebtEntry(currentGradingToken, deadlineAt);
    }

    if (health.kind === "healthy") {
      gradingDebtRef.current.debt.markStretched();
    }
  }, [createGradingDebtEntry, currentGradingToken, health.kind]);

  useEffect(() => {
    return () => {
      gradingDebtRef.current?.debt.dispose();
      gradingDebtRef.current = null;
    };
  }, []);

  useEffect(() => {
    if (typeof document === "undefined") return;
    function onVisibilityChange() {
      const nextHidden = readDocumentHidden();
      setIsHidden(nextHidden);
      if (!nextHidden) {
        const entry = gradingDebtRef.current;
        if (entry && !entry.debt.wasStretched()) {
          entry.debt.dispose();
          gradingDebtRef.current = createGradingDebtEntry(
            entry.token,
            Date.now() + GRADING_POLL_TIMEOUT_MS,
          );
        }
        const latest = latestRef.current;
        if (
          latest.enabled &&
          resultPollInterval(latest.data, {
            gradingTimedOut: latest.gradingTimedOut,
            aiPendingTimedOut: latest.aiPendingTimedOut,
            hidden: false,
            watchEssayAiPending: latest.watchEssayAiPending,
          }) !== false
        ) {
          requestResultSync("visible");
        }
      }
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    return () => document.removeEventListener("visibilitychange", onVisibilityChange);
  }, [createGradingDebtEntry, requestResultSync]);

  useEffect(() => {
    if (!currentGradingToken || gradingTimedOut || isHidden) {
      return;
    }
    const entry = gradingDebtRef.current;
    const deadlineAt =
      entry && entry.token === currentGradingToken
        ? entry.deadlineAt
        : Date.now() + GRADING_POLL_TIMEOUT_MS;
    const remaining = Math.max(0, deadlineAt - Date.now());
    if (remaining === 0) {
      if (entry && entry.token === currentGradingToken && entry.debt.wasStretched()) {
        void entry.debt.onDeadlineReached();
      } else {
        setTimedOutToken(currentGradingToken);
      }
      return;
    }

    const timer = window.setTimeout(() => {
      const currentEntry = gradingDebtRef.current;
      if (currentEntry && currentEntry.token === currentGradingToken && currentEntry.debt.wasStretched()) {
        void currentEntry.debt.onDeadlineReached();
      } else {
        setTimedOutToken(currentGradingToken);
      }
    }, remaining);
    return () => window.clearTimeout(timer);
  }, [currentGradingToken, gradingTimedOut, isHidden]);

  useEffect(() => {
    if (!currentAiToken || aiPendingTimedOut) {
      return;
    }
    if (aiDeadlineRef.current?.token !== currentAiToken) {
      aiDeadlineRef.current = {
        token: currentAiToken,
        deadlineAt: Date.now() + ESSAY_AI_POLL_TIMEOUT_MS,
      };
    }
    if (isHidden) {
      return;
    }
    const remaining = Math.max(0, aiDeadlineRef.current.deadlineAt - Date.now());
    const timer = window.setTimeout(() => {
      setAiTimedOutToken(currentAiToken);
    }, remaining);
    return () => window.clearTimeout(timer);
  }, [currentAiToken, aiPendingTimedOut, isHidden]);

  function reloadGrading() {
    gradingDebtRef.current?.debt.dispose();
    gradingDebtRef.current = null;
    aiDeadlineRef.current = null;
    setReloadCount((count) => count + 1);
    void resultQuery.refetch();
  }

  return { resultQuery, gradingTimedOut, reloadGrading };
}
