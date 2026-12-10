"use client";

import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import {
  ATTEMPT_RESULT_QUERY_KEY,
  GRADING_POLL_INTERVAL_MS,
  GRADING_POLL_TIMEOUT_MS,
  type AttemptResultLoader,
} from "./api";

/**
 * Kết quả một lượt làm bài, tự hỏi lại mỗi {@link GRADING_POLL_INTERVAL_MS} khi còn `GRADING`.
 * Sau {@link GRADING_POLL_TIMEOUT_MS} thì dừng (`gradingTimedOut`); `reloadGrading` hỏi lại và đếm giờ từ đầu.
 * Dùng chung cho màn kết quả và màn nộp bài xong (cùng khóa cache).
 */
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
  const [reloadCount, setReloadCount] = useState(0);

  const resultQuery = useQuery({
    queryKey: ATTEMPT_RESULT_QUERY_KEY(attemptId, userId),
    queryFn: () => loadResult(attemptId),
    enabled,
    retry: false,
    refetchInterval: (query) => {
      if (query.state.data?.state === "GRADING") {
        const token = `${attemptId}:${reloadCount}`;
        if (timedOutToken !== token) {
          return GRADING_POLL_INTERVAL_MS;
        }
      }
      return false;
    },
  });

  const isGrading = resultQuery.data?.state === "GRADING";
  const currentGradingToken = isGrading ? `${attemptId}:${reloadCount}` : null;
  const gradingTimedOut = currentGradingToken !== null && timedOutToken === currentGradingToken;

  useEffect(() => {
    if (!currentGradingToken || gradingTimedOut) {
      return;
    }
    const timer = window.setTimeout(() => {
      setTimedOutToken(currentGradingToken);
    }, GRADING_POLL_TIMEOUT_MS);
    return () => window.clearTimeout(timer);
  }, [currentGradingToken, gradingTimedOut]);

  function reloadGrading() {
    setReloadCount((count) => count + 1);
    void resultQuery.refetch();
  }

  return { resultQuery, gradingTimedOut, reloadGrading };
}
