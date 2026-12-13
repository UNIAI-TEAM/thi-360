import type { components } from "@thi360/api-client";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

type RawStudentNotificationView = components["schemas"]["StudentNotificationView"];
type RawNotificationPageResponse = components["schemas"]["PageResponseStudentNotificationView"];

export type StudentNotificationView = Omit<RawStudentNotificationView, "payload" | "readAt"> & {
  payload?: Record<string, unknown>;
  readAt?: string | null;
};
export type PageResponseStudentNotificationView = Omit<RawNotificationPageResponse, "items"> & {
  items: StudentNotificationView[];
};
export type UnreadNotificationCountResponse =
  components["schemas"]["UnreadNotificationCountResponse"];

export const NOTIFICATIONS_PAGE_SIZE = 20;
export const UNREAD_COUNT_POLL_INTERVAL_MS = 60_000;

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
export type MarkAllNotificationsReadFn = () => Promise<void>;

export async function loadUnreadNotificationCount(): Promise<UnreadNotificationCountResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/notifications/unread-count");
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
    params: { query: { page, size } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return {
    ...data,
    items: data.items.map((item) => ({
      ...item,
      payload: item.payload as Record<string, unknown> | undefined,
      readAt: item.readAt ?? null,
    })),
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

export async function markAllNotificationsRead(): Promise<void> {
  const client = createBrowserApiClient();
  const { error, response } = await client.POST("/api/v1/me/notifications/read-all");
  if (!response.ok) {
    throw toApiStatusError(response.status, error as never);
  }
}
