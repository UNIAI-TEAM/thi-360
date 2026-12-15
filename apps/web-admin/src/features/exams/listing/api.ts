import type { components } from "@thi360/api-client";
import type { FocusPoint } from "@thi360/ui";
import { createBrowserApiClient } from "@/lib/api/client";
import { mapListingCheckIssues, toExamsApiError } from "../review-api";
import type { ExamListing, ListingTerms, UpdateListingRequest, UploadedCover } from "./types";

type ApiListing = components["schemas"]["ExamListing"];
type ApiListingSale = components["schemas"]["ExamListingSale"];

function focusOf(focus: ApiListing["coverFocus"]): FocusPoint | null {
  if (!focus || typeof focus.x !== "number" || typeof focus.y !== "number") return null;
  return { x: focus.x, y: focus.y };
}

function termsOf(source: ApiListing | ApiListingSale): ListingTerms {
  const coverAssetId = source.coverAssetId ?? null;
  return {
    coverAssetId,
    coverFocus: coverAssetId ? focusOf(source.coverFocus) : null,
    summary: source.summary ?? "",
    description: source.description ?? "",
    objectives: source.objectives ?? "",
    audience: source.audience ?? "",
    listPriceVnd: source.listPriceVnd ?? null,
    attemptsGranted: source.attemptsGranted ?? null,
    benefitAiExplanation: source.benefitAiExplanation ?? false,
    benefitStrengthWeakness: source.benefitStrengthWeakness ?? false,
    benefitNote: source.benefitNote ?? "",
  };
}

export function mapListing(listing: ApiListing): ExamListing {
  const sale = listing.published?.listing;
  return {
    ...termsOf(listing),
    examId: listing.examId ?? "",
    revision: listing.revision ?? 0,
    hasUnpublishedChanges: listing.hasUnpublishedChanges ?? false,
    updatedAt: listing.updatedAt ?? null,
    coverUrl: listing.coverUrl ?? null,
    minPriceVnd: listing.minPriceVnd ?? null,
    checkIssues: mapListingCheckIssues(listing.checkIssues),
    published: sale
      ? {
          versionNo: listing.published?.versionNo ?? null,
          publishedAt: listing.published?.publishedAt ?? null,
          terms: termsOf(sale),
        }
      : null,
  };
}

export async function getExamListing(examId: string): Promise<ExamListing> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/exams/{examId}/listing", {
    params: { path: { examId } },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return mapListing(data);
}

export async function updateExamListing(examId: string, request: UpdateListingRequest): Promise<ExamListing> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/exams/{examId}/listing", {
    params: { path: { examId } },
    body: {
      expectedRevision: request.expectedRevision,
      coverAssetId: request.coverAssetId ?? undefined,
      coverFocus: request.coverAssetId ? request.coverFocus : null,
      summary: request.summary,
      description: request.description,
      objectives: request.objectives,
      audience: request.audience,
      listPriceVnd: request.listPriceVnd ?? undefined,
      attemptsGranted: request.attemptsGranted ?? undefined,
      benefitAiExplanation: request.benefitAiExplanation,
      benefitStrengthWeakness: request.benefitStrengthWeakness,
      benefitNote: request.benefitNote,
    },
  });
  if (!response.ok || !data) throw toExamsApiError(response.status, error);
  return mapListing(data);
}

/** Tải ảnh bìa lên (chỉ tạo ảnh; `PUT listing` mới gắn ảnh vào bài). */
export async function uploadExamCover(examId: string, file: File): Promise<UploadedCover> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/exams/{examId}/cover", {
    params: { path: { examId } },
    body: { file: file as unknown as string },
    bodySerializer: () => {
      const formData = new FormData();
      formData.append("file", file);
      return formData;
    },
  });
  if (!response.ok || !data?.assetId) throw toExamsApiError(response.status, error);
  return { assetId: data.assetId, url: data.url ?? `/api/v1/admin/exams/${encodeURIComponent(examId)}/cover/${data.assetId}` };
}
