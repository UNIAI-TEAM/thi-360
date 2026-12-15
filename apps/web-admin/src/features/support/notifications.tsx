"use client";

import { useQueryClient } from "@tanstack/react-query";
import { searchSupportQueue } from "@thi360/api-client";
import { Button, toast } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useRef } from "react";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { createBrowserApiClient } from "@/lib/api/client";
import { useGatedQuery } from "@/lib/api/gated-query";
import { REALTIME_SOURCES } from "@/lib/api/realtime-sources";

export const SUPPORT_NEW_COUNT_POLL_MS = 60_000;
export const SUPPORT_NEW_QUEUE_HREF = "/support?state=NEW";
export const SUPPORT_NEW_TOAST_ID = "support-new-ticket";
export const SUPPORT_NEW_COUNT_KEY_PREFIX = ["desk-new-count"] as const;

export function supportNewCountQueryKey(realm?: string, id?: string) {
  return [...SUPPORT_NEW_COUNT_KEY_PREFIX, realm, id] as const;
}

export function isSupportQueuePath(pathname: string): boolean {
  const normalized = pathname.replace(/\/+$/, "") || "/";
  return normalized === "/support";
}

export function useSupportNewCount() {
  const session = useSession();
  const { permissions, entries } = usePermissions();
  const user = session.status === "ready" ? session.session : null;
  const canView =
    user !== null && permissions.has("SUPPORT.VIEW") && entries?.has("desk") === true;
  const userKey = user ? `${user.realm}:${user.id}` : null;

  const query = useGatedQuery({
    source: REALTIME_SOURCES.deskNotifications.source(userKey ?? "anonymous"),
    spec: REALTIME_SOURCES.deskNotifications,
    baseIntervalMs: SUPPORT_NEW_COUNT_POLL_MS,
    queryKey: supportNewCountQueryKey(user?.realm, user?.id),
    enabled: canView,
    queryFn: async () => {
      const page = await searchSupportQueue(createBrowserApiClient(), {
        filterVersion: 1,
        state: "NEW",
        size: 1,
      });
      return page.total ?? 0;
    },
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: "always",
    retry: false,
  });

  const hasLoaded = canView && !query.denied && typeof query.data === "number";
  return {
    canView,
    count: hasLoaded ? query.data : 0,
    hasLoaded,
    denied: query.denied,
    userKey,
  };
}

export function useSupportNewTicketNotifier() {
  const t = useTranslations("shell");
  const pathname = usePathname();
  const queryClient = useQueryClient();
  const { canView, count, hasLoaded, userKey } = useSupportNewCount();
  const onQueue = isSupportQueuePath(pathname);
  const baselineRef = useRef<{ userKey: string; count: number } | null>(null);

  useEffect(() => {
    if (onQueue) {
      toast.dismiss(SUPPORT_NEW_TOAST_ID);
    }
  }, [onQueue]);

  useEffect(() => {
    if (!canView || !userKey) {
      baselineRef.current = null;
      return;
    }
    if (!hasLoaded) return;

    const prev = baselineRef.current;
    baselineRef.current = { userKey, count };

    if (!prev || prev.userKey !== userKey) {
      return;
    }
    if (count <= prev.count) {
      return;
    }

    if (onQueue) {
      void queryClient.invalidateQueries({ queryKey: ["desk-queue"] });
      return;
    }

    toast.info(t("newSupportToastTitle"), {
      id: SUPPORT_NEW_TOAST_ID,
      description: t("newSupportRequests", { count }),
      action: (
        <Button asChild size="sm" variant="primary" className="ms-auto shrink-0">
          <Link
            href={SUPPORT_NEW_QUEUE_HREF}
            onClick={() => toast.dismiss(SUPPORT_NEW_TOAST_ID)}
          >
            {t("openSupportQueue")}
          </Link>
        </Button>
      ),
    });
  }, [canView, count, hasLoaded, onQueue, queryClient, t, userKey]);
}
