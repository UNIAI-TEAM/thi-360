import { createBrowserApiClient } from "@/lib/api/client";

import { toAnnouncementApiError } from "./errors";
import type {
  AnnouncementAudienceRequest,
  AnnouncementDetail,
  AnnouncementListQueryParams,
  AnnouncementProductView,
  AnnouncementRequest,
  EstimateAudienceResponse,
  PageResponseAnnouncementSummary,
  StudentOptionView,
  UpdateAnnouncementRequest,
} from "./types";

export async function listAnnouncements(
  params: AnnouncementListQueryParams,
  signal?: AbortSignal,
): Promise<PageResponseAnnouncementSummary> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/announcements", {
    params: {
      query: {
        ...(params.status !== "ALL" ? { status: params.status } : {}),
        page: params.page,
        size: params.size,
      },
    },
    signal,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function getAnnouncement(
  id: string,
  signal?: AbortSignal,
): Promise<AnnouncementDetail> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/announcements/{id}", {
    params: { path: { id } },
    signal,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function createAnnouncement(
  body: AnnouncementRequest,
  idempotencyKey: string,
): Promise<AnnouncementDetail> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/announcements", {
    params: {
      header: { "Idempotency-Key": idempotencyKey },
    },
    body,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function updateAnnouncement(
  id: string,
  body: UpdateAnnouncementRequest,
): Promise<AnnouncementDetail> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/announcements/{id}", {
    params: { path: { id } },
    body,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function cancelAnnouncement(
  id: string,
  version: number,
): Promise<AnnouncementDetail> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/announcements/{id}/cancel", {
    params: { path: { id } },
    body: { version },
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function estimateAnnouncementAudience(
  audience: AnnouncementAudienceRequest,
  signal?: AbortSignal,
): Promise<EstimateAudienceResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/announcements/estimate", {
    body: { audience },
    signal,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function searchAnnouncementProductOptions(
  q: string,
  signal?: AbortSignal,
  limit = 20,
): Promise<AnnouncementProductView[]> {
  const client = createBrowserApiClient();
  const trimmed = q.trim();
  const { data, error, response } = await client.GET("/api/v1/admin/announcements/product-options", {
    params: {
      query: {
        ...(trimmed ? { q: trimmed } : {}),
        limit,
      },
    },
    signal,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}

export async function searchAnnouncementStudentOptions(
  q: string,
  signal?: AbortSignal,
  limit = 20,
): Promise<StudentOptionView[]> {
  const client = createBrowserApiClient();
  const trimmed = q.trim();
  const { data, error, response } = await client.GET("/api/v1/admin/announcements/student-options", {
    params: {
      query: {
        ...(trimmed ? { q: trimmed } : {}),
        limit,
      },
    },
    signal,
  });
  if (error || !data) {
    throw toAnnouncementApiError(response.status, error);
  }
  return data;
}
