"use client";

import { QueryClientProvider } from "@tanstack/react-query";
import { onPrincipalEpochChange, openEventStream } from "@thi360/api-client";
import { notify, Toaster } from "@thi360/ui";
import {
  clearStaleUnauthorizedMarker,
  createRouteGuard,
  createUnauthorizedRecovery,
  navigateOrReload,
} from "@thi360/web-kit/client";
import {
  createRealtimeHub,
  RealtimeProvider,
  type RealtimeHub,
} from "@thi360/web-kit/realtime";
import { useTranslations } from "next-intl";
import { usePathname, useRouter } from "next/navigation";
import { type ReactNode, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { flushSync } from "react-dom";
import { apiErrorCode } from "@/features/content/api-error";
import { clearSessionBestEffort, refreshSession } from "@/features/session/api";
import { redirectToLogin } from "@/lib/auth-redirect";
import { createBrowserApiClient } from "@/lib/api/client";
import { GatedStoreProvider } from "@/lib/api/gated-query";
import { getPrincipalGuard } from "@/lib/api/principal-guard";
import { createQueryClient, getErrorStatus, subscribeApiErrors } from "@/lib/api/query-client";

export const FORBIDDEN_PATH = "/forbidden";
const REFRESH_RETRY_KEY = "thi360:403-refresh-url";
const ADMIN_EVENTS_PATH = "/api/v1/admin/events";

function readRetryMarker(): string | null {
  try {
    return window.sessionStorage.getItem(REFRESH_RETRY_KEY);
  } catch {
    return null;
  }
}

function writeRetryMarker(value: string | null): void {
  try {
    if (value === null) {
      window.sessionStorage.removeItem(REFRESH_RETRY_KEY);
    } else {
      window.sessionStorage.setItem(REFRESH_RETRY_KEY, value);
    }
  } catch {
    // Ignore storage failures in restricted contexts.
  }
}

function createAdminRealtimeHub(): RealtimeHub {
  const principalGuard = getPrincipalGuard();
  return createRealtimeHub({
    open: (signal) =>
      openEventStream(createBrowserApiClient(), ADMIN_EVENTS_PATH, {
        signal,
        guard: principalGuard,
      }),
    principal: () => principalGuard.current(),
    sessionEventId: () => principalGuard.sessionEventId(),
    epoch: () => principalGuard.epoch(),
    onEpochChange: (listener) =>
      onPrincipalEpochChange(principalGuard, () => listener(principalGuard.epoch())),
  });
}

function useManagedRealtimeHub(enabled: boolean): RealtimeHub | null {
  const [store] = useState(() => {
    let current: RealtimeHub | null = null;
    const listeners = new Set<() => void>();
    return {
      subscribe(listener: () => void) {
        listeners.add(listener);
        return () => {
          listeners.delete(listener);
        };
      },
      getSnapshot: () => current,
      set(next: RealtimeHub | null) {
        current = next;
        for (const listener of [...listeners]) {
          listener();
        }
      },
    };
  });

  useEffect(() => {
    if (!enabled) return;
    const nextHub = createAdminRealtimeHub();
    store.set(nextHub);
    return () => {
      nextHub.dispose();
      store.set(null);
    };
  }, [enabled, store]);

  return useSyncExternalStore(store.subscribe, store.getSnapshot, () => null);
}

export function QueryProvider({
  children,
  navigate = navigateOrReload,
  hub: hubProp,
}: {
  children: ReactNode;
  navigate?: (url: string) => void;
  hub?: RealtimeHub | null;
}) {
  const t = useTranslations("errors");
  const commonT = useTranslations("common");
  const router = useRouter();
  const pathname = usePathname();
  const pathnameRef = useRef(pathname);

  const [guard] = useState(() => createRouteGuard(pathname, { forbiddenPath: FORBIDDEN_PATH }));
  useEffect(() => {
    pathnameRef.current = pathname;
    guard.arrive(pathname);
    if (typeof window !== "undefined") {
      const marker = readRetryMarker();
      if (marker && marker !== window.location.href) {
        writeRetryMarker(null);
      }
      clearStaleUnauthorizedMarker(window.location.href);
    }
  }, [guard, pathname]);

  const forbiddenMessage = t("forbiddenToast");
  const [recovery] = useState(() =>
    createUnauthorizedRecovery({
      refreshSession,
      clearSessionBestEffort,
      getErrorStatus,
      onReload: (url) => navigate(url),
      onRedirectLogin: () => redirectToLogin(),
    }),
  );
  const [client] = useState(() => createQueryClient());
  const managedHub = useManagedRealtimeHub(
    hubProp === undefined && typeof window !== "undefined",
  );
  const [principalMismatch, setPrincipalMismatch] = useState(false);
  const activeHub = hubProp !== undefined ? hubProp : managedHub;
  const activeHubRef = useRef<RealtimeHub | null>(activeHub);
  const navigateRef = useRef(navigate);

  useEffect(() => {
    activeHubRef.current = activeHub;
    navigateRef.current = navigate;
  }, [activeHub, navigate]);

  useEffect(() => {
    const principalGuard = getPrincipalGuard();
    let handlingMismatch = false;
    return principalGuard.onMismatch(() => {
      if (handlingMismatch) return;
      handlingMismatch = true;
      flushSync(() => {
        setPrincipalMismatch(true);
      });
      principalGuard.reset();
      activeHubRef.current?.notifyLogout();
      void client.cancelQueries();
      client.clear();
      const currentHref =
        typeof window !== "undefined" ? window.location.href : pathnameRef.current;
      navigateRef.current(currentHref);
      handlingMismatch = false;
    });
  }, [client]);

  useEffect(() => {
    return subscribeApiErrors(client, {
      onUnauthenticated: () => {
        void recovery.handleUnauthorized();
      },
      onForbidden: (error) => {
        if (!guard.claimForbidden()) return;
        if (apiErrorCode(error) === "ORIGIN_INVALID") {
          router.replace(`${FORBIDDEN_PATH}?reason=origin`);
          return;
        }
        const currentHref =
          typeof window !== "undefined" ? window.location.href : pathnameRef.current;
        const alreadyRetried = readRetryMarker() === currentHref;
        if (alreadyRetried) {
          writeRetryMarker(null);
          notify.error(forbiddenMessage);
          router.replace(FORBIDDEN_PATH);
          return;
        }

        writeRetryMarker(currentHref);
        void refreshSession()
          .then(() => {
            navigateRef.current(currentHref);
          })
          .catch((refreshError: unknown) => {
            writeRetryMarker(null);
            const refreshStatus = getErrorStatus(refreshError);
            if (refreshStatus === null || refreshStatus >= 500) {
              return;
            }
            if (refreshStatus === 401) {
              recovery.markSettled();
              redirectToLogin();
              return;
            }
            notify.error(forbiddenMessage);
            router.replace(FORBIDDEN_PATH);
          });
      },
    });
  }, [client, forbiddenMessage, guard, recovery, router]);

  return (
    <QueryClientProvider client={client}>
      <GatedStoreProvider>
        <RealtimeProvider hub={activeHub}>
          {principalMismatch ? null : children}
          <Toaster
            containerAriaLabel={commonT("notificationsLabel")}
            closeButtonAriaLabel={commonT("closeToast")}
          />
        </RealtimeProvider>
      </GatedStoreProvider>
    </QueryClientProvider>
  );
}
