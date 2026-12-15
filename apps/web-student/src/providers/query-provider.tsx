"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { openEventStream, PrincipalMismatchError } from "@thi360/api-client";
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
  onStudentPrincipalEpochChange,
  studentPrincipalGuard,
} from "@/lib/api/client";
import { webUrl } from "@/lib/env";
import {
  DenialStoreProvider,
  isRealtimeManagedQuery,
  StaleGatedResponseError,
} from "@/lib/realtime/gated-query";
import {
  STUDENT_EVENTS_PATH,
  subscribeStudentSessionEvents,
} from "@/lib/realtime/session-sync";

export const FORBIDDEN_PATH = "/forbidden";
export const LOGIN_PATH = "/login";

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
      onEpochChange: onStudentPrincipalEpochChange,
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

  const switchInFlightRef = useRef<Promise<void> | null>(null);

  useEffect(() => {
    recoveryRef.current ??= createUnauthorizedRecovery({
      refreshSession,
      clearSessionBestEffort,
      getErrorStatus,
      onReload: (url) => navigateRef.current(url),
      onRedirectLogin: (currentHref) => {
        activeHubRef.current?.notifyLogout();
        studentPrincipalGuard.reset();
        denialStore.reset();
        navigateRef.current(buildLoginUrl(webUrl(), currentHref));
      },
    });
    const recovery = recoveryRef.current;

    const reconcileSession = (sessionEventId?: string) => {
      if (switchInFlightRef.current) return switchInFlightRef.current;

      const task = (async () => {
        await client.cancelQueries();
        clearAllQueryData(client);
        studentPrincipalGuard.reset();
        denialStore.reset();

        try {
          const result = await loadSessionForRebind(sessionEventId);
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
            await client.invalidateQueries({
              predicate: (query) =>
                !isSameQueryKey(query.queryKey, SESSION_QUERY_KEY) &&
                !isSameQueryKey(query.queryKey, OPTIONAL_SESSION_QUERY_KEY),
            });
          } else {
            activeHubRef.current?.notifyLogout();
            if (client.getQueryCache().find({ queryKey: OPTIONAL_SESSION_QUERY_KEY })) {
              client.setQueryData(OPTIONAL_SESSION_QUERY_KEY, null);
            }
            await client.invalidateQueries({
              predicate: (query) => !isSameQueryKey(query.queryKey, OPTIONAL_SESSION_QUERY_KEY),
            });
          }
        } catch {
          // Transient error during rebind; preserve current location without clearing cookies.
        }
      })().finally(() => {
        switchInFlightRef.current = null;
      });

      switchInFlightRef.current = task;
      return task;
    };

    const unsubMismatch = studentPrincipalGuard.onMismatch(() => {
      void reconcileSession();
    });

    const unsubSessionSync = subscribeStudentSessionEvents((event) => {
      if (event.type === "session-opened") {
        void reconcileSession(event.sessionEventId);
        return;
      }
      studentPrincipalGuard.reset();
      denialStore.reset();
      activeHubRef.current?.notifyLogout();
      void client.cancelQueries();
      clearAllQueryData(client);
      if (client.getQueryCache().find({ queryKey: OPTIONAL_SESSION_QUERY_KEY })) {
        client.setQueryData(OPTIONAL_SESSION_QUERY_KEY, null);
      }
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
          notify.error(forbiddenMessage);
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
      unsubMismatch();
      unsubSessionSync();
      unsubQuery();
      unsubMutation();
    };
  }, [client, denialStore, forbiddenMessage, guard, pathname, router]);

  return (
    <QueryClientProvider client={client}>
      <DenialStoreProvider store={denialStore}>
        <RealtimeProvider hub={activeHub}>
          {children}
          <Toaster
            containerAriaLabel={commonT("notificationsLabel")}
            closeButtonAriaLabel={commonT("closeToast")}
          />
        </RealtimeProvider>
      </DenialStoreProvider>
    </QueryClientProvider>
  );
}
