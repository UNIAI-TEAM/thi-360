import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";

import {
  cancelAnnouncement,
  createAnnouncement,
  estimateAnnouncementAudience,
  getAnnouncement,
  listAnnouncements,
  searchAnnouncementProductOptions,
  searchAnnouncementStudentOptions,
  updateAnnouncement,
} from "./api";
import { announcementKeys } from "./keys";
import type {
  AnnouncementAudienceRequest,
  AnnouncementListQueryParams,
  AnnouncementRequest,
  UpdateAnnouncementRequest,
} from "./types";

export function useAnnouncementsListQuery(params: AnnouncementListQueryParams) {
  const queryKey = announcementKeys.list(params);
  return useQuery({
    queryKey,
    queryFn: ({ signal }) => listAnnouncements(params, signal),
    placeholderData: keepPreviousWhileSameScope(queryKey),
  });
}

export function useAnnouncementDetailQuery(id: string) {
  return useQuery({
    queryKey: announcementKeys.detail(id),
    queryFn: ({ signal }) => getAnnouncement(id, signal),
    enabled: Boolean(id),
  });
}

export function useAnnouncementProductOptionsQuery(q: string, enabled: boolean) {
  return useQuery({
    queryKey: announcementKeys.productOptions(q),
    queryFn: ({ signal }) => searchAnnouncementProductOptions(q, signal),
    enabled,
  });
}

export function useAnnouncementStudentOptionsQuery(q: string, enabled: boolean) {
  return useQuery({
    queryKey: announcementKeys.studentOptions(q),
    queryFn: ({ signal }) => searchAnnouncementStudentOptions(q, signal),
    enabled,
  });
}

export function useEstimateAnnouncementMutation() {
  return useMutation({
    mutationFn: (audience: AnnouncementAudienceRequest) => estimateAnnouncementAudience(audience),
  });
}

export function useCreateAnnouncementMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({
      body,
      idempotencyKey,
    }: {
      body: AnnouncementRequest;
      idempotencyKey: string;
    }) => createAnnouncement(body, idempotencyKey),
    onSuccess: (detail) => {
      queryClient.setQueryData(announcementKeys.detail(detail.id), detail);
      void queryClient.invalidateQueries({ queryKey: ["announcements", "list"] });
    },
  });
}

export function useUpdateAnnouncementMutation(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: UpdateAnnouncementRequest) => updateAnnouncement(id, body),
    onSuccess: (detail) => {
      queryClient.setQueryData(announcementKeys.detail(detail.id), detail);
      void queryClient.invalidateQueries({ queryKey: ["announcements", "list"] });
    },
  });
}

export function useCancelAnnouncementMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ id, version }: { id: string; version: number }) => cancelAnnouncement(id, version),
    onSuccess: (detail) => {
      queryClient.setQueryData(announcementKeys.detail(detail.id), detail);
      void queryClient.invalidateQueries({ queryKey: ["announcements", "list"] });
    },
  });
}
