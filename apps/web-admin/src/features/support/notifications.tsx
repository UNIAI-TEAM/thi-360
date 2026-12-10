"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { searchSupportQueue } from "@thi360/api-client";
import { Button, toast } from "@thi360/ui";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useRef } from "react";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { createBrowserApiClient } from "@/lib/api/client";

/** Chu kỳ hỏi lại số phiếu hỗ trợ Mới khi tab đang mở (60 giây). */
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

/**
 * Đọc số phiếu hỗ trợ trạng thái `NEW` trong phạm vi được xem của người đăng nhập.
 * Dùng lại `searchSupportQueue` (`size=1`, đọc `total`) để đảm bảo cùng kiểm quyền (`SUPPORT.VIEW`)
 * và phạm vi hàng chờ (platform admin qua mọi phạm vi). Không gọi API khi thiếu quyền hoặc phạm vi.
 */
export function useSupportNewCount() {
  const session = useSession();
  const { permissions, entries } = usePermissions();
  const user = session.status === "ready" ? session.session : null;
  const canView =
    user !== null && permissions.has("SUPPORT.VIEW") && entries?.has("desk") === true;

  const query = useQuery({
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
    refetchInterval: SUPPORT_NEW_COUNT_POLL_MS,
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: "always",
    retry: false,
  });

  const hasLoaded = canView && typeof query.data === "number";
  return {
    canView,
    count: hasLoaded ? query.data : 0,
    hasLoaded,
    userKey: user ? `${user.realm}:${user.id}` : null,
  };
}

/**
 * Theo dõi thay đổi số phiếu hỗ trợ Mới ở mức khung quản trị (`AppShell`, gắn một lần duy nhất):
 * - Không báo ở lần tải đầu.
 * - Khi số phiếu Mới tăng:
 *   - Đang đứng ở màn hàng chờ (`/support`): không hiện toast, tự làm mới danh sách `["desk-queue"]`.
 *   - Ở màn khác: hiện toast thông tin kèm nút "Mở hàng chờ" → `/support?state=NEW`.
 */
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
