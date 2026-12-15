"use client";

import {
  createSyncGate,
  useRealtimeInterval,
  type SyncGate,
  type SyncReason,
} from "@thi360/web-kit/realtime";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useGatedQuery } from "@/lib/realtime/gated-query";
import { notificationsUnreadSource } from "@/lib/realtime/sources";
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
  onCountSynced,
}: {
  userId: string | null;
  enabled?: boolean;
  pauseRefetch?: boolean;
  loadUnreadCount?: UnreadCountLoader;
  onCountSynced?: () => void;
}) {
  const [isHidden, setIsHidden] = useState<boolean>(readDocumentHidden);
  const active = enabled && Boolean(userId);
  const deferredVisibilityRefetchRef = useRef(false);
  const onCountSyncedRef = useRef(onCountSynced);
  useEffect(() => {
    onCountSyncedRef.current = onCountSynced;
  }, [onCountSynced]);

  const source = useMemo(() => (userId ? notificationsUnreadSource(userId) : null), [userId]);
  const pollInterval = useRealtimeInterval(UNREAD_COUNT_POLL_INTERVAL_MS);

  const query = useGatedQuery(source, {
    queryKey: NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY(userId),
    queryFn: loadUnreadCount,
    enabled: active,
    retry: false,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: false,
    refetchInterval: false,
  });

  const latestRef = useRef({ active, pauseRefetch, refetch: query.refetch });
  useEffect(() => {
    latestRef.current = { active, pauseRefetch, refetch: query.refetch };
  });

  const syncGateRef = useRef<SyncGate | null>(null);
  useEffect(() => {
    const gate = createSyncGate(async () => {
      if (!latestRef.current.active) return;
      onCountSyncedRef.current?.();
      await latestRef.current.refetch();
    });
    syncGateRef.current = gate;
    return () => {
      gate.dispose();
      syncGateRef.current = null;
    };
  }, [userId]);

  const requestSync = useCallback((reasons: SyncReason | readonly SyncReason[]) => {
    if (!latestRef.current.active) return;
    syncGateRef.current?.request(reasons);
  }, []);

  useEffect(() => {
    if (!active || isHidden || pauseRefetch || pollInterval === false) {
      return;
    }
    const timer = window.setInterval(() => {
      if (readDocumentHidden() || !latestRef.current.active || latestRef.current.pauseRefetch) {
        return;
      }
      syncGateRef.current?.request("resync");
    }, pollInterval);
    return () => window.clearInterval(timer);
  }, [active, isHidden, pauseRefetch, pollInterval]);

  useEffect(() => {
    if (!pauseRefetch && active && deferredVisibilityRefetchRef.current) {
      deferredVisibilityRefetchRef.current = false;
      if (!readDocumentHidden()) {
        syncGateRef.current?.request("visible");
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
          syncGateRef.current?.request("visible");
        }
      }
    }
    document.addEventListener("visibilitychange", onVisibilityChange);
    return () => document.removeEventListener("visibilitychange", onVisibilityChange);
  }, []);

  return {
    count: query.isDenied ? 0 : (query.data?.count ?? 0),
    isDenied: query.isDenied,
    query,
    requestSync,
  };
}
