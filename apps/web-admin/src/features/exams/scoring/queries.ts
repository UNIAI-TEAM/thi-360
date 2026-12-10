"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { EXAMS_QUERY_KEYS, SCORING_QUERY_KEYS } from "../keys";
import {
  copyUnitScoring,
  getExamScoring,
  restoreExamScoring,
  trialExamScoring,
  updateExamScoring,
  updateKindScoringDefault,
} from "./api";
import type { ExamScoring, RestoreScope, ScoringDraft, ScoringRule, TrialAnswer } from "./types";

export function useExamScoring(examId: string) {
  return useQuery({
    queryKey: SCORING_QUERY_KEYS.detail(examId),
    queryFn: () => getExamScoring(examId),
    refetchOnWindowFocus: false,
  });
}

function useAfterSave(examId: string) {
  const queryClient = useQueryClient();
  return async (saved: ExamScoring) => {
    queryClient.setQueryData(SCORING_QUERY_KEYS.detail(examId), saved);
    await queryClient.invalidateQueries({
      queryKey: EXAMS_QUERY_KEYS.all,
      predicate: (query) => query.queryKey[1] !== "scoring",
    });
  };
}

export function useSaveExamScoring(examId: string) {
  const afterSave = useAfterSave(examId);
  return useMutation({
    mutationFn: ({ draft, revision }: { draft: ScoringDraft; revision: number }) => updateExamScoring(examId, draft, revision),
    onSuccess: afterSave,
  });
}

export function useCopyUnitScoring(examId: string) {
  const afterSave = useAfterSave(examId);
  return useMutation({
    mutationFn: (request: { revision: number; sourceUnitId: string; targetUnitIds: string[] }) => copyUnitScoring(examId, request),
    onSuccess: afterSave,
  });
}

export function useRestoreExamScoring(examId: string) {
  const afterSave = useAfterSave(examId);
  return useMutation({
    mutationFn: (request: { scope: RestoreScope; targetId: string | null; revision: number; apply: boolean }) =>
      restoreExamScoring(examId, request),
    onSuccess: async (result) => {
      if (result.applied && result.scoring) await afterSave(result.scoring);
    },
  });
}

export function useUpdateKindScoringDefault(examId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (payload: {
      kindCode: string;
      questionType: string;
      rule: ScoringRule | null;
      ruleTemplateCode: string | null;
      updateSharedTemplate: boolean;
    }) =>
      updateKindScoringDefault(payload.kindCode, payload.questionType, {
        rule: payload.rule,
        ruleTemplateCode: payload.ruleTemplateCode,
        updateSharedTemplate: payload.updateSharedTemplate,
      }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: SCORING_QUERY_KEYS.detail(examId) });
      await queryClient.invalidateQueries({ queryKey: EXAMS_QUERY_KEYS.all });
    },
  });
}

export function useTrialExamScoring(examId: string) {
  return useMutation({
    mutationFn: ({ answers, draft }: { answers: readonly TrialAnswer[]; draft: { draft: ScoringDraft; revision: number } | null }) =>
      trialExamScoring(examId, answers, draft),
  });
}
