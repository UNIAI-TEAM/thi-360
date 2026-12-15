import type { AnnouncementListQueryParams } from "./types";

export const announcementKeys = {
  list: (params: AnnouncementListQueryParams) => ["announcements", "list", params] as const,
  detail: (id: string) => ["announcements", "detail", id] as const,
  studentOptions: (q: string) => ["announcements", "student-options", q] as const,
  productOptions: (q: string) => ["announcements", "product-options", q] as const,
};
