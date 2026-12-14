"use client";

import { useQuery } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import {
  loadUnreadNotificationCount,
  NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY,
  UNREAD_COUNT_POLL_INTERVAL_MS,
  type UnreadCountLoader,
} from "./api";

function readDocumentHidden(): boolean {
  return typeof document !== "undefined" && document.visibilityState === "hidden";
}

export function useUnreadCount({
  userId,
  enabled = true,
  pauseRefetch = false,
  loadUnreadCount = loadUnreadNotificationCount,
}: {
  userId: string | null;
  enabled?: boolean;
  pauseRefetch?: boolean;
  loadUnreadCount?: UnreadCountLoader;
}) {
  const [isHidden, setIsHidden] = useState<boolean>(readDocumentHidden);
  const active = enabled && Boolean(userId);
  const deferredVisibilityRefetchRef = useRef(false);

  const query = useQuery({
    queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
    queryFn: loadUnreadCount,
    enabled: active,
    retry: false,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: false,
    refetchInterval: () =>
      isHidden || readDocumentHidden() || pauseRefetch ? false : UNREAD_COUNT_POLL_INTERVAL_MS,
  });

  const latestRef = useRef({ active, pauseRefetch, refetch: query.refetch });
  useEffect(() => {
    latestRef.current = { active, pauseRefetch, refetch: query.refetch };
  });

  useEffect(() => {
    if (!pauseRefetch && active && deferredVisibilityRefetchRef.current) {
      deferredVisibilityRefetchRef.current = false;
      if (!readDocumentHidden()) {
        void latestRef.current.refetch();
      }
    }
  }, [active, pauseRefetch]);

  useEffect(() => {
    if (typeof document === "undefined") return;
    function onVisibilityChange() {
      const nextHidden = readDocumentHidden();
      setIsHidden(nextHidden);
      if (nextHidden) {
        deferredVisibilityRefetchRef.current = false;
        return;
      }
      if (latestRef.current.active) {
        if (latestRef.current.pauseRefetch) {
          deferredVisibilityRefetchRef.current = true;
        } else {
          void latestRef.current.refetch();
        }
      }
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    return () => document.removeEventListener("visibilitychange", onVisibilityChange);
  }, []);

  return {
    count: query.data?.count ?? 0,
    query,
  };
}
