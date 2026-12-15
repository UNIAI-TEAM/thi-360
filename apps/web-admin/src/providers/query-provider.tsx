"use client";

import { QueryClientProvider } from "@tanstack/react-query";
import { openEventStream } from "@thi360/api-client";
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
import { type ReactNode, useEffect, useRef, useState } from "react";
import { apiErrorCode } from "@/features/content/api-error";
import { clearSessionBestEffort, refreshSession } from "@/features/session/api";
import { redirectToLogin } from "@/lib/auth-redirect";
import { createBrowserApiClient } from "@/lib/api/client";
import { getPrincipalGuard, onAdminPrincipalEpochChange } from "@/lib/api/principal-guard";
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
    onEpochChange: (listener) => onAdminPrincipalEpochChange(listener),
  });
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

  const [guard] = useState(() => createRouteGuard(pathname, { forbiddenPath: FORBIDDEN_PATH }));
  useEffect(() => {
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
  const [managedHub, setManagedHub] = useState<RealtimeHub | null>(null);
  const [principalMismatch, setPrincipalMismatch] = useState(false);
  const activeHub = hubProp !== undefined ? hubProp : managedHub;
  const activeHubRef = useRef<RealtimeHub | null>(activeHub);
  activeHubRef.current = activeHub;
  const navigateRef = useRef(navigate);
  navigateRef.current = navigate;

  useEffect(() => {
    if (hubProp !== undefined) return;
    const nextHub = createAdminRealtimeHub();
    setManagedHub(nextHub);
    return () => {
      nextHub.dispose();
    };
  }, [hubProp]);

  useEffect(() => {
    const principalGuard = getPrincipalGuard();
    let handlingMismatch = false;
    return principalGuard.onMismatch(() => {
      if (handlingMismatch) return;
      handlingMismatch = true;
      setPrincipalMismatch(true);
      principalGuard.reset();
      activeHubRef.current?.notifyLogout();
      void client.cancelQueries();
      client.clear();
      const currentHref = typeof window !== "undefined" ? window.location.href : pathname;
      navigateRef.current(currentHref);
      handlingMismatch = false;
    });
  }, [client, pathname]);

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
        const currentHref = typeof window !== "undefined" ? window.location.href : pathname;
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
            navigate(currentHref);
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
  }, [client, forbiddenMessage, guard, navigate, pathname, recovery, router]);

  return (
    <QueryClientProvider client={client}>
      <RealtimeProvider hub={activeHub}>
        {principalMismatch ? null : children}
        <Toaster
          containerAriaLabel={commonT("notificationsLabel")}
          closeButtonAriaLabel={commonT("closeToast")}
        />
      </RealtimeProvider>
    </QueryClientProvider>
  );
}
