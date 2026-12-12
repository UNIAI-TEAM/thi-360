"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ATTEMPTS_QUERY_KEYS } from "@/features/attempts/keys";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { defaultGradingApiDeps, GRADING_QUERY_KEYS, type GradingApiDeps } from "./api";
import type {
  AssignGradingItemsRequest,
  FinalizeEssayRequest,
  GradingCountsQuery,
  GradingItemDetailResponse,
  GradingStatsQuery,
  ListGradingItemsQuery,
  ReopenEssayRequest,
  SaveEssayDraftRequest,
  UpdateGradingDueRequest,
  UpdateGradingSettingsRequest,
} from "./types";

export function useGradingItems(
  query: ListGradingItemsQuery,
  deps: Pick<GradingApiDeps, "listGradingItems"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.list(query),
    queryFn: ({ signal }) => deps.listGradingItems(query, signal),
    placeholderData: keepPreviousWhileSameScope(GRADING_QUERY_KEYS.list(query)),
  });
}

export function useGradingCounts(
  query: GradingCountsQuery,
  deps: Pick<GradingApiDeps, "getGradingItemCounts"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.counts(query),
    queryFn: ({ signal }) => deps.getGradingItemCounts(query, signal),
    placeholderData: keepPreviousWhileSameScope(GRADING_QUERY_KEYS.counts(query)),
  });
}

export function useGradingExamKinds(
  deps: Pick<GradingApiDeps, "fetchExamKindOptions"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.examKinds(),
    queryFn: ({ signal }) => deps.fetchExamKindOptions(signal),
    staleTime: 5 * 60_000,
  });
}

export function useGradingItemDetail(
  itemId: string,
  deps: Pick<GradingApiDeps, "getGradingItemDetail"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.detail(itemId),
    queryFn: ({ signal }) => deps.getGradingItemDetail(itemId, signal),
  });
}

export function useEligibleGraders(
  query: string,
  enabled = true,
  deps: Pick<GradingApiDeps, "listEligibleGraders"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.graders(query),
    queryFn: ({ signal }) => deps.listEligibleGraders(query, signal),
    enabled,
    staleTime: 30_000,
  });
}

export function useGradingSettings(
  enabled = true,
  deps: Pick<GradingApiDeps, "getGradingSettings"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.settings(),
    queryFn: ({ signal }) => deps.getGradingSettings(signal),
    enabled,
  });
}

export function useUpdateGradingSettings(
  deps: Pick<GradingApiDeps, "updateGradingSettings"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: UpdateGradingSettingsRequest) => deps.updateGradingSettings(body),
    onSuccess: (updated) => {
      queryClient.setQueryData(GRADING_QUERY_KEYS.settings(), updated);
    },
  });
}

export function useGradingStats(
  query: GradingStatsQuery,
  enabled = true,
  deps: Pick<GradingApiDeps, "getGradingStats"> = defaultGradingApiDeps,
) {
  return useQuery({
    queryKey: GRADING_QUERY_KEYS.stats(query),
    queryFn: ({ signal }) => deps.getGradingStats(query, signal),
    enabled,
    placeholderData: keepPreviousWhileSameScope(GRADING_QUERY_KEYS.stats(query)),
  });
}

export function useClaimGradingItem(
  itemId: string,
  deps: Pick<GradingApiDeps, "claimGradingItem"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => deps.claimGradingItem(itemId),
    onSuccess: (grade) => {
      queryClient.setQueryData<GradingItemDetailResponse>(GRADING_QUERY_KEYS.detail(itemId), (old) =>
        old
          ? {
              ...old,
              state: "IN_PROGRESS",
              activeGrade: grade,
            }
          : old,
      );
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.detail(itemId) });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
    },
  });
}

export function useSaveEssayDraft(
  itemId: string,
  deps: Pick<GradingApiDeps, "saveEssayDraft"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: SaveEssayDraftRequest) => deps.saveEssayDraft(itemId, body),
    onSuccess: (grade) => {
      queryClient.setQueryData<GradingItemDetailResponse>(GRADING_QUERY_KEYS.detail(itemId), (old) =>
        old
          ? {
              ...old,
              state: "IN_PROGRESS",
              activeGrade: grade,
            }
          : old,
      );
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
    },
  });
}

export function useFinalizeEssayGrade(
  itemId: string,
  deps: Pick<GradingApiDeps, "finalizeEssayGrade"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: FinalizeEssayRequest) => deps.finalizeEssayGrade(itemId, body),
    onSuccess: (result) => {
      queryClient.setQueryData<GradingItemDetailResponse>(GRADING_QUERY_KEYS.detail(itemId), (old) =>
        old
          ? {
              ...old,
              state: "DONE",
              regrading: result.attemptState === "SCORED" ? false : old.regrading,
              activeGrade: result.grade ?? old.activeGrade,
            }
          : old,
      );
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.detail(itemId) });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
      void queryClient.invalidateQueries({ queryKey: ATTEMPTS_QUERY_KEYS.all });
    },
  });
}

export function useReopenEssayGrade(
  itemId: string,
  deps: Pick<GradingApiDeps, "reopenEssayGrade"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: ReopenEssayRequest) => deps.reopenEssayGrade(itemId, body),
    onSuccess: (grade) => {
      queryClient.setQueryData<GradingItemDetailResponse>(GRADING_QUERY_KEYS.detail(itemId), (old) => {
        if (!old) return old;
        const history = old.activeGrade
          ? [...(old.history ?? []), { ...old.activeGrade, ...(grade.id ? { supersededBy: grade.id } : {}) }]
          : old.history;
        return {
          ...old,
          state: "IN_PROGRESS",
          regrading: true,
          activeGrade: grade,
          history,
        };
      });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.detail(itemId) });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
      void queryClient.invalidateQueries({ queryKey: ATTEMPTS_QUERY_KEYS.all });
    },
  });
}

export function useRunEssayAiDraft(
  itemId: string,
  deps: Pick<GradingApiDeps, "runEssayAiDraft"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: () => deps.runEssayAiDraft(itemId),
    onSuccess: (res) => {
      queryClient.setQueryData<GradingItemDetailResponse>(GRADING_QUERY_KEYS.detail(itemId), (old) =>
        old
          ? {
              ...old,
              canRunAi: false,
              aiDraft: {
                ...old.aiDraft,
                state: res.state || "GENERATING",
                failure: undefined,
              },
            }
          : old,
      );
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.detail(itemId) });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
    },
  });
}

export function useAssignGradingItems(
  deps: Pick<GradingApiDeps, "assignGradingItems"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: AssignGradingItemsRequest) => deps.assignGradingItems(body),
    onSuccess: (_result, variables) => {
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
      for (const id of variables.itemIds) {
        void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.detail(id) });
      }
    },
  });
}

export function useUpdateGradingItemDue(
  itemId: string,
  deps: Pick<GradingApiDeps, "updateGradingItemDue"> = defaultGradingApiDeps,
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (body: UpdateGradingDueRequest) => deps.updateGradingItemDue(itemId, body),
    onSuccess: (updated) => {
      queryClient.setQueryData<GradingItemDetailResponse>(GRADING_QUERY_KEYS.detail(itemId), (old) =>
        old
          ? {
              ...old,
              assignment: {
                ...old.assignment,
                dueAt: updated.dueAt,
                overdue: updated.overdue,
                version: updated.version,
              },
            }
          : old,
      );
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.detail(itemId) });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.lists() });
      void queryClient.invalidateQueries({ queryKey: GRADING_QUERY_KEYS.countsRoot() });
    },
  });
}
