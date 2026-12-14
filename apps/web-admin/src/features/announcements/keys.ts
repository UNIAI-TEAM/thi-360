import type { AnnouncementAudienceRequest, AnnouncementListQueryParams } from "./types";

export const announcementKeys = {
  all: ["announcements"] as const,
  list: (params: AnnouncementListQueryParams) => ["announcements", "list", params] as const,
  detail: (id: string) => ["announcements", "detail", id] as const,
  studentOptions: (q: string) => ["announcements", "student-options", q] as const,
  productOptions: (q: string) => ["announcements", "product-options", q] as const,
  estimate: (audience: AnnouncementAudienceRequest) => ["announcements", "estimate", audience] as const,
};
