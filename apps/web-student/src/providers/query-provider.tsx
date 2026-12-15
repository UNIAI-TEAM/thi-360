"use client";

import { notifyManager, QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { onPrincipalEpochChange, openEventStream, PrincipalMismatchError } from "@thi360/api-client";
import { notify, Toaster } from "@thi360/ui";
import {
  clearStaleUnauthorizedMarker,
  createRouteGuard,
  createUnauthorizedRecovery,
  navigateOrReload,
} from "@thi360/web-kit/client";
import {
  createDenialStore,
  createRealtimeHub,
  isSessionLoss,
  RealtimeProvider,
  type DenialStore,
  type RealtimeHub,
} from "@thi360/web-kit/realtime";
import { buildLoginUrl } from "@thi360/web-kit/redirect";
import { useTranslations } from "next-intl";
import { usePathname, useRouter } from "next/navigation";
import { type ReactNode, useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import {
  clearSessionBestEffort,
  loadSessionForRebind,
  OPTIONAL_SESSION_QUERY_KEY,
  refreshSession,
  SESSION_QUERY_KEY,
} from "@/features/session/api";
import {
  createBrowserApiClient,
  getErrorStatus,
  studentPrincipalGuard,
} from "@/lib/api/client";
import { webUrl } from "@/lib/env";
import {
  DenialStoreProvider,
  isRealtimeManagedQuery,
  SessionReconcilerProvider,
  StaleGatedResponseError,
  type SessionReconcileEvent,
  type SessionReconcileOutcome,
  type SessionReconciler,
} from "@/lib/realtime/gated-query";
import {
  STUDENT_EVENTS_PATH,
  subscribeStudentSessionEvents,
} from "@/lib/realtime/session-sync";

export const FORBIDDEN_PATH = "/forbidden";
export const LOGIN_PATH = "/login";
export const SESSION_REBIND_TIMEOUT_MS = 15_000;

function raceWithAbort<T>(promise: Promise<T>, signal: AbortSignal): Promise<T> {
  if (signal.aborted) {
    promise.catch(() => {});
    return Promise.reject(new DOMException("Aborted", "AbortError"));
  }
  return new Promise<T>((resolve, reject) => {
    const onAbort = () => {
      reject(new DOMException("Aborted", "AbortError"));
    };
    signal.addEventListener("abort", onAbort, { once: true });
    promise.then(
      (value) => {
        signal.removeEventListener("abort", onAbort);
        resolve(value);
      },
      (reason) => {
        signal.removeEventListener("abort", onAbort);
        reject(reason);
      },
    );
  });
}

function clearAllQueryData(client: QueryClient): void {
  client.removeQueries({ type: "inactive" });
  for (const query of client.getQueryCache().getAll()) {
    query.setState({
      data: undefined,
      dataUpdatedAt: 0,
      error: null,
      errorUpdatedAt: 0,
      status: "pending",
      fetchStatus: "idle",
      isInvalidated: true,
    });
  }
}

function flushClearAllQueryData(client: QueryClient, setOptionalGuest = false): void {
  const apply = () => {
    notifyManager.setScheduler((cb) => cb());
    try {
      clearAllQueryData(client);
      if (setOptionalGuest && client.getQueryCache().find({ queryKey: OPTIONAL_SESSION_QUERY_KEY })) {
        client.setQueryData(OPTIONAL_SESSION_QUERY_KEY, null);
      }
    } finally {
      notifyManager.setScheduler((cb) => setTimeout(cb, 0));
    }
  };
  try {
    flushSync(apply);
  } catch {
    apply();
  }
}

function isSameQueryKey(a: readonly unknown[], b: readonly unknown[]): boolean {
  return a.length === b.length && a.every((value, index) => value === b[index]);
}

function shouldRetry(failureCount: number, error: unknown): boolean {
  if (error instanceof PrincipalMismatchError || error instanceof StaleGatedResponseError) {
    return false;
  }
  const status = getErrorStatus(error);
  if (status !== null && status >= 400 && status < 500) return false;
  return failureCount < 2;
}

export function QueryProvider({
  children,
  navigate = navigateOrReload,
  hub: injectedHub,
  denialStore: injectedDenialStore,
}: {
  children: ReactNode;
  navigate?: (url: string) => void;
  hub?: RealtimeHub | null;
  denialStore?: DenialStore;
}) {
  const t = useTranslations("errors");
  const commonT = useTranslations("common");
  const router = useRouter();
  const pathname = usePathname();

  const [guard] = useState(() =>
    createRouteGuard(pathname, { forbiddenPath: FORBIDDEN_PATH, ignoredPaths: [LOGIN_PATH] }),
  );
  useEffect(() => {
    guard.arrive(pathname);
    if (typeof window !== "undefined") {
      clearStaleUnauthorizedMarker(window.location.href);
    }
  }, [guard, pathname]);

  const [denialStore] = useState<DenialStore>(
    () => injectedDenialStore ?? createDenialStore({ epoch: () => studentPrincipalGuard.epoch() }),
  );

  const [ownedHub] = useState<RealtimeHub | null>(() => {
    if (injectedHub !== undefined) return null;
    if (typeof window === "undefined") return null;
    return createRealtimeHub({
      open: (signal) =>
        openEventStream(createBrowserApiClient(), STUDENT_EVENTS_PATH, {
          signal,
          guard: studentPrincipalGuard,
        }),
      principal: () => studentPrincipalGuard.current(),
      sessionEventId: () => studentPrincipalGuard.sessionEventId(),
      epoch: () => studentPrincipalGuard.epoch(),
      onEpochChange: (listener) =>
        onPrincipalEpochChange(studentPrincipalGuard, () =>
          listener(studentPrincipalGuard.epoch()),
        ),
    });
  });

  const activeHub = injectedHub !== undefined ? injectedHub : ownedHub;
  const activeHubRef = useRef<RealtimeHub | null>(activeHub);
  useEffect(() => {
    activeHubRef.current = activeHub;
  }, [activeHub]);

  useEffect(() => {
    return () => {
      ownedHub?.dispose();
    };
  }, [ownedHub]);

  const forbiddenMessage = t("forbiddenToast");
  const forbiddenMessageRef = useRef(forbiddenMessage);
  useEffect(() => {
    forbiddenMessageRef.current = forbiddenMessage;
  }, [forbiddenMessage]);
  const recoveryRef = useRef<ReturnType<typeof createUnauthorizedRecovery> | null>(null);
  const navigateRef = useRef(navigate);
  useEffect(() => {
    navigateRef.current = navigate;
  }, [navigate]);
  const [client] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: { retry: shouldRetry, refetchOnWindowFocus: false },
        },
      }),
  );

  const reconcileSeqRef = useRef(0);
  const activeReconcileRef = useRef<{
    seq: number;
    controller: AbortController;
    timer: ReturnType<typeof setTimeout>;
  } | null>(null);
  const [reconcilerHub] = useState(() => {
    const listeners = new Set<(event: SessionReconcileEvent) => void>();
    let activeSeq: number | null = null;
    let latestSeq = 0;

    const notifyListeners = (event: SessionReconcileEvent) => {
      for (const listener of Array.from(listeners)) {
        listener(event);
      }
    };

    const start = (seq: number) => {
      if (seq <= latestSeq) return;
      latestSeq = seq;
      activeSeq = seq;
      notifyListeners({ phase: "started", seq });
    };

    const settle = (seq: number, outcome: SessionReconcileOutcome): boolean => {
      if (activeSeq !== seq) return false;
      activeSeq = null;
      notifyListeners({ phase: "settled", seq, outcome });
      return true;
    };

    const logout = (seq: number) => {
      if (seq <= latestSeq) return;
      latestSeq = seq;
      activeSeq = null;
      notifyListeners({ phase: "logged-out", seq });
    };

    const abortAll = () => {
      activeSeq = null;
    };

    const reconciler: SessionReconciler = {
      subscribe(listener) {
        listeners.add(listener);
        return () => {
          listeners.delete(listener);
        };
      },
      isReconciling: () => activeSeq !== null,
    };
    return { start, settle, logout, abortAll, reconciler };
  });

  useEffect(() => {
    const cancelActiveReconcile = () => {
      const current = activeReconcileRef.current;
      if (!current) return;
      activeReconcileRef.current = null;
      clearTimeout(current.timer);
      if (!current.controller.signal.aborted) {
        current.controller.abort();
      }
    };

    recoveryRef.current ??= createUnauthorizedRecovery({
      refreshSession,
      clearSessionBestEffort,
      getErrorStatus,
      onReload: (url) => navigateRef.current(url),
      onRedirectLogin: (currentHref) => {
        cancelActiveReconcile();
        const seq = ++reconcileSeqRef.current;
        activeHubRef.current?.notifyLogout();
        studentPrincipalGuard.reset();
        denialStore.reset();
        reconcilerHub.logout(seq);
        navigateRef.current(buildLoginUrl(webUrl(), currentHref));
      },
    });
    const recovery = recoveryRef.current;

    const clearSessionSynchronously = (setOptionalGuest = false) => {
      studentPrincipalGuard.reset();
      denialStore.reset();
      activeHubRef.current?.notifyLogout();
      flushClearAllQueryData(client, setOptionalGuest);
    };

    const reconcileSession = (sessionEventId?: string) => {
      cancelActiveReconcile();
      const seq = ++reconcileSeqRef.current;
      const controller = new AbortController();
      const timer = setTimeout(() => {
        if (!controller.signal.aborted) {
          controller.abort();
        }
      }, SESSION_REBIND_TIMEOUT_MS);
      activeReconcileRef.current = { seq, controller, timer };

      const isCurrent = () => seq === reconcileSeqRef.current && !controller.signal.aborted;

      clearSessionSynchronously();
      reconcilerHub.start(seq);

      return (async () => {
        let settledKind: "session" | "guest" | null = null;

        try {
          try {
            await raceWithAbort(
              Promise.resolve().then(() => client.cancelQueries()),
              controller.signal,
            );
          } catch {
            // Best-effort cancellation; only abort if this run was cancelled or superseded.
          }
          if (!isCurrent()) return;

          const result = await raceWithAbort(
            loadSessionForRebind(sessionEventId, isCurrent, controller.signal),
            controller.signal,
          );
          clearTimeout(timer);
          if (!isCurrent()) return;

          if (result.kind === "session") {
            activeHubRef.current?.notifySessionChange(
              studentPrincipalGuard.sessionEventId() ?? sessionEventId,
            );
            if (client.getQueryCache().find({ queryKey: SESSION_QUERY_KEY })) {
              client.setQueryData(SESSION_QUERY_KEY, result.session);
            }
            if (client.getQueryCache().find({ queryKey: OPTIONAL_SESSION_QUERY_KEY })) {
              client.setQueryData(OPTIONAL_SESSION_QUERY_KEY, result.session);
            }
            reconcilerHub.settle(seq, { kind: "session", session: result.session });
            settledKind = "session";
          } else {
            activeHubRef.current?.notifyLogout();
            if (client.getQueryCache().find({ queryKey: OPTIONAL_SESSION_QUERY_KEY })) {
              client.setQueryData(OPTIONAL_SESSION_QUERY_KEY, null);
            }
            reconcilerHub.settle(seq, { kind: "guest" });
            settledKind = "guest";
          }
        } catch {
          // Handled unconditionally in finally when this run is still active.
        } finally {
          clearTimeout(timer);
          if (activeReconcileRef.current?.seq === seq) {
            activeReconcileRef.current = null;
          }
          if (seq === reconcileSeqRef.current) {
            reconcilerHub.settle(seq, { kind: "error" });
          }
        }

        if (settledKind === null || seq !== reconcileSeqRef.current) return;

        try {
          if (settledKind === "session") {
            await client.invalidateQueries({
              predicate: (query) =>
                !isSameQueryKey(query.queryKey, SESSION_QUERY_KEY) &&
                !isSameQueryKey(query.queryKey, OPTIONAL_SESSION_QUERY_KEY),
            });
          } else {
            await client.invalidateQueries({
              predicate: (query) => !isSameQueryKey(query.queryKey, OPTIONAL_SESSION_QUERY_KEY),
            });
          }
        } catch {
          // Best-effort cache invalidation after session settlement.
        }
      })();
    };

    const unsubMismatch = studentPrincipalGuard.onMismatch(() => {
      void reconcileSession();
    });

    const unsubSessionSync = subscribeStudentSessionEvents((event) => {
      if (event.type === "session-opened") {
        void reconcileSession(event.sessionEventId);
        return;
      }
      cancelActiveReconcile();
      const seq = ++reconcileSeqRef.current;
      clearSessionSynchronously(true);
      reconcilerHub.logout(seq);
      void Promise.resolve()
        .then(() => client.cancelQueries())
        .catch(() => {});
    });

    const handleError = (error: unknown, isRealtimeQuery: boolean) => {
      if (error instanceof PrincipalMismatchError || error instanceof StaleGatedResponseError) {
        return;
      }
      const status = getErrorStatus(error);
      if (status === 401 && guard.pathname() !== LOGIN_PATH) {
        void recovery.handleUnauthorized();
        return;
      }
      if (status === 403) {
        if (!isSessionLoss(error) && isRealtimeQuery) {
          return;
        }
        if (isSessionLoss(error)) {
          activeHubRef.current?.notifyLogout();
        }
        if (guard.claimForbidden()) {
          notify.error(forbiddenMessageRef.current);
          router.replace(FORBIDDEN_PATH);
        }
      }
    };

    const unsubQuery = client.getQueryCache().subscribe((event) => {
      if (event.type === "updated" && event.action.type === "error") {
        handleError(event.action.error, isRealtimeManagedQuery(event.query));
      }
    });
    const unsubMutation = client.getMutationCache().subscribe((event) => {
      if (event.type === "updated" && event.action.type === "error") {
        handleError(event.action.error, false);
      }
    });
    return () => {
      reconcileSeqRef.current += 1;
      cancelActiveReconcile();
      reconcilerHub.abortAll();
      unsubMismatch();
      unsubSessionSync();
      unsubQuery();
      unsubMutation();
    };
  }, [client, denialStore, guard, reconcilerHub, router]);

  return (
    <QueryClientProvider client={client}>
      <DenialStoreProvider store={denialStore}>
        <SessionReconcilerProvider reconciler={reconcilerHub.reconciler}>
          <RealtimeProvider hub={activeHub}>
            {children}
            <Toaster
              containerAriaLabel={commonT("notificationsLabel")}
              closeButtonAriaLabel={commonT("closeToast")}
            />
          </RealtimeProvider>
        </SessionReconcilerProvider>
      </DenialStoreProvider>
    </QueryClientProvider>
  );
}
