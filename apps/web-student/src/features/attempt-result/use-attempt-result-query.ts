"use client";

import { useQuery } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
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
}

export function resultPollInterval(
  result: AttemptResultResponse | undefined,
  options: ResultPollOptions = {},
): number | false {
  if (!result || options.hidden) return false;
  if (result.state === "GRADING") {
    return options.gradingTimedOut ? false : GRADING_POLL_INTERVAL_MS;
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
}: {
  attemptId: string;
  userId: string | null;
  enabled: boolean;
  loadResult: AttemptResultLoader;
}) {
  const [timedOutToken, setTimedOutToken] = useState<string | null>(null);
  const [aiTimedOutToken, setAiTimedOutToken] = useState<string | null>(null);
  const [reloadCount, setReloadCount] = useState(0);
  const [isHidden, setIsHidden] = useState<boolean>(readDocumentHidden);

  const gradingToken = `${attemptId}:${reloadCount}`;
  const aiToken = `${attemptId}:${reloadCount}`;

  const resultQuery = useQuery({
    queryKey: ATTEMPT_RESULT_QUERY_KEY(attemptId, userId),
    queryFn: () => loadResult(attemptId),
    enabled,
    retry: false,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: false,
    refetchInterval: (query) =>
      resultPollInterval(query.state.data, {
        gradingTimedOut: timedOutToken === gradingToken,
        aiPendingTimedOut: aiTimedOutToken === aiToken,
        hidden: isHidden || readDocumentHidden(),
      }),
  });

  const data = resultQuery.data;
  const isGrading = data?.state === "GRADING";
  const currentGradingToken = isGrading ? gradingToken : null;
  const gradingTimedOut = currentGradingToken !== null && timedOutToken === currentGradingToken;

  const isAiPending = data?.state === "PENDING_REVIEW" && data.essayAiPending === true;
  const currentAiToken = isAiPending ? aiToken : null;
  const aiPendingTimedOut = currentAiToken !== null && aiTimedOutToken === currentAiToken;

  const latestRef = useRef({
    enabled,
    data,
    gradingTimedOut,
    aiPendingTimedOut,
    refetch: resultQuery.refetch,
  });

  useEffect(() => {
    latestRef.current = {
      enabled,
      data,
      gradingTimedOut,
      aiPendingTimedOut,
      refetch: resultQuery.refetch,
    };
  });

  useEffect(() => {
    if (typeof document === "undefined") return;
    function onVisibilityChange() {
      const nextHidden = readDocumentHidden();
      setIsHidden(nextHidden);
      if (!nextHidden) {
        const latest = latestRef.current;
        if (
          latest.enabled &&
          resultPollInterval(latest.data, {
            gradingTimedOut: latest.gradingTimedOut,
            aiPendingTimedOut: latest.aiPendingTimedOut,
            hidden: false,
          }) !== false
        ) {
          void latest.refetch();
        }
      }
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    return () => document.removeEventListener("visibilitychange", onVisibilityChange);
  }, []);

  useEffect(() => {
    if (!currentGradingToken || gradingTimedOut || isHidden) {
      return;
    }
    const timer = window.setTimeout(() => {
      setTimedOutToken(currentGradingToken);
    }, GRADING_POLL_TIMEOUT_MS);
    return () => window.clearTimeout(timer);
  }, [currentGradingToken, gradingTimedOut, isHidden]);

  useEffect(() => {
    if (!currentAiToken || aiPendingTimedOut || isHidden) {
      return;
    }
    const timer = window.setTimeout(() => {
      setAiTimedOutToken(currentAiToken);
    }, ESSAY_AI_POLL_TIMEOUT_MS);
    return () => window.clearTimeout(timer);
  }, [currentAiToken, aiPendingTimedOut, isHidden]);

  function reloadGrading() {
    setReloadCount((count) => count + 1);
    void resultQuery.refetch();
  }

  return { resultQuery, gradingTimedOut, reloadGrading };
}
