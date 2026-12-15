import type { components } from "@thi360/api-client";
import { createBrowserApiClient, studentPrincipalGuard, toApiStatusError } from "@/lib/api/client";

type RawSystemNotificationView = components["schemas"]["SystemNotificationView"];
type RawAnnouncementNotificationView = components["schemas"]["AnnouncementNotificationView"];
type RawNotificationPageResponse = components["schemas"]["PageResponseStudentNotificationView"];

export type AnnouncementNotificationLink = components["schemas"]["AnnouncementNotificationLink"];

export type SystemNotificationView = Omit<RawSystemNotificationView, "payload" | "readAt"> & {
  payload?: Record<string, unknown>;
  readAt?: string | null;
};

export type AnnouncementNotificationView = Omit<
  RawAnnouncementNotificationView,
  "link" | "readAt"
> & {
  link?: AnnouncementNotificationLink | null;
  readAt?: string | null;
};

export type StudentNotificationView = SystemNotificationView | AnnouncementNotificationView;

export type PageResponseStudentNotificationView = Omit<RawNotificationPageResponse, "items"> & {
  items: StudentNotificationView[];
};
export type UnreadNotificationCountResponse =
  components["schemas"]["UnreadNotificationCountResponse"];

export const NOTIFICATIONS_PAGE_SIZE = 20;
export const UNREAD_COUNT_POLL_INTERVAL_MS = 60_000;
export const SUPPORTED_NOTIFICATION_KINDS = ["ANNOUNCEMENT"] as const;

export const NOTIFICATIONS_UNREAD_COUNT_QUERY_KEY = (userId: string | null) =>
  ["me", "notifications", "unread-count", userId] as const;

export const NOTIFICATIONS_LIST_QUERY_KEY = (userId: string | null) =>
  ["me", "notifications", "list", userId] as const;

export type UnreadCountLoader = () => Promise<UnreadNotificationCountResponse>;
export type NotificationsListLoader = (
  page: number,
  size: number,
) => Promise<PageResponseStudentNotificationView>;
export type MarkNotificationReadFn = (id: string) => Promise<void>;
export type MarkAllNotificationsReadFn = (expectedPrincipal?: string) => Promise<void>;

function normalizeNotification(
  item: RawNotificationPageResponse["items"][number],
): StudentNotificationView {
  if (item.kind === "ANNOUNCEMENT") {
    return {
      ...item,
      link: item.link ?? null,
      readAt: item.readAt ?? null,
    };
  }
  return {
    ...item,
    payload: item.payload as Record<string, unknown> | undefined,
    readAt: item.readAt ?? null,
  };
}

export async function loadUnreadNotificationCount(): Promise<UnreadNotificationCountResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/notifications/unread-count", {
    params: { query: { supports: [...SUPPORTED_NOTIFICATION_KINDS] } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export async function loadMyNotifications(
  page = 0,
  size = NOTIFICATIONS_PAGE_SIZE,
): Promise<PageResponseStudentNotificationView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/notifications", {
    params: { query: { page, size, supports: [...SUPPORTED_NOTIFICATION_KINDS] } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return {
    ...data,
    items: data.items.map(normalizeNotification),
  };
}

export async function markNotificationRead(id: string): Promise<void> {
  const client = createBrowserApiClient();
  const { error, response } = await client.POST("/api/v1/me/notifications/{id}/read", {
    params: { path: { id } },
  });
  if (!response.ok) {
    throw toApiStatusError(response.status, error as never);
  }
}

export async function markAllNotificationsRead(expectedPrincipal?: string): Promise<void> {
  const client = createBrowserApiClient();
  const principal = expectedPrincipal ?? studentPrincipalGuard.current() ?? undefined;
  const { error, response } = await client.POST("/api/v1/me/notifications/read-all", {
    params: {
      query: {
        supports: [...SUPPORTED_NOTIFICATION_KINDS],
        ...(principal ? { expectedPrincipal: principal } : {}),
      },
    },
  });
  if (!response.ok) {
    throw toApiStatusError(response.status, error as never);
  }
}
