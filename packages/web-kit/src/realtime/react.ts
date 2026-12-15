"use client";

import {
  createContext,
  createElement,
  useContext,
  useEffect,
  useRef,
  useSyncExternalStore,
  type ReactNode,
} from "react";
import { effectiveInterval } from "./schedule";
import type { Health, RealtimeHub, SyncReason, Topic } from "./types";

const IDLE_HEALTH: Health = { kind: "idle" };
const noopUnsubscribe = () => {};
const subscribeIdle = () => noopUnsubscribe;
const idleSnapshot = () => IDLE_HEALTH;

const RealtimeContext = createContext<RealtimeHub | null>(null);

export interface RealtimeProviderProps {
  readonly hub: RealtimeHub | null;
  readonly children?: ReactNode;
}

export function RealtimeProvider({ hub, children }: RealtimeProviderProps) {
  return createElement(RealtimeContext.Provider, { value: hub }, children);
}

export function useRealtimeHub(): RealtimeHub | null {
  return useContext(RealtimeContext);
}

export function useRealtimeHealth(): Health {
  const hub = useContext(RealtimeContext);
  return useSyncExternalStore(
    hub ? hub.onHealth : subscribeIdle,
    hub ? hub.health : idleSnapshot,
    idleSnapshot,
  );
}

export function useRealtimeInterval(base: number | false): number | false {
  const health = useRealtimeHealth();
  return effectiveInterval(base, health);
}

export function useRealtimeSync(
  topic: Topic | null,
  key: string | null,
  onSync: (reasons: SyncReason[]) => void,
  enabled = true,
): void {
  const hub = useContext(RealtimeContext);
  const onSyncRef = useRef(onSync);

  useEffect(() => {
    onSyncRef.current = onSync;
  }, [onSync]);

  useEffect(() => {
    if (!hub || !enabled || topic === null) return;
    return hub.subscribe(topic, key, (reasons) => {
      onSyncRef.current(reasons);
    });
  }, [hub, enabled, topic, key]);
}
