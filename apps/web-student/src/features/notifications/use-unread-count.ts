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
  loadUnreadCount = loadUnreadNotificationCount,
}: {
  userId: string | null;
  enabled?: boolean;
  loadUnreadCount?: UnreadCountLoader;
}) {
  const [isHidden, setIsHidden] = useState<boolean>(readDocumentHidden);
  const active = enabled && Boolean(userId);

  const query = useQuery({
    queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
    queryFn: loadUnreadCount,
    enabled: active,
    retry: false,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: false,
    refetchInterval: () => (isHidden || readDocumentHidden() ? false : UNREAD_COUNT_POLL_INTERVAL_MS),
  });

  const latestRef = useRef({ active, refetch: query.refetch });
  useEffect(() => {
    latestRef.current = { active, refetch: query.refetch };
  });

  useEffect(() => {
    if (typeof document === "undefined") return;
    function onVisibilityChange() {
      const nextHidden = readDocumentHidden();
      setIsHidden(nextHidden);
      if (!nextHidden && latestRef.current.active) {
        void latestRef.current.refetch();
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
