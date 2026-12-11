import type { components } from "@thi360/api-client";
import type { AiBlockState, AiFailureReason, AiOutput } from "@/features/ai";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

export type PracticeAnalysisResponse = components["schemas"]["PracticeAnalysisResponse"];
export type PracticeAnalysisFilters = components["schemas"]["PracticeAnalysisFilters"];
export type PracticeAnalysisKindOption = components["schemas"]["PracticeAnalysisKindOption"];
export type PracticeAnalysisSubjectOption = components["schemas"]["PracticeAnalysisSubjectOption"];
export type PracticeAnalysisSummary = components["schemas"]["PracticeAnalysisSummary"];
export type PracticeAnalysisLabel = components["schemas"]["PracticeAnalysisLabel"];
export type PracticeAnalysisMissingStrand = components["schemas"]["PracticeAnalysisMissingStrand"];
export type PracticeAnalysisFocusItem = components["schemas"]["PracticeAnalysisFocusItem"];
export type PracticeAnalysisStrengthItem = components["schemas"]["PracticeAnalysisStrengthItem"];
export type PracticeAnalysisBasisItem = components["schemas"]["PracticeAnalysisBasisItem"];
export type PracticeAnalysisSuggestion = components["schemas"]["PracticeAnalysisSuggestion"];
export type PracticeAnalysisSuggestions = components["schemas"]["PracticeAnalysisSuggestions"];
export type PracticeAnalysisProgressPoint = components["schemas"]["PracticeAnalysisProgressPoint"];
export type PracticeAnalysisMilestone = components["schemas"]["PracticeAnalysisMilestone"];
export type PracticeAnalysisFullScore = components["schemas"]["PracticeAnalysisFullScore"];
export type PracticeAnalysisSubjectRow = components["schemas"]["PracticeAnalysisSubjectRow"];
export type PracticeAnalysisTopicRow = components["schemas"]["PracticeAnalysisTopicRow"];
export type PracticeAnalysisNotice = components["schemas"]["PracticeAnalysisNotice"];
export type PracticeAnalysisLevelView = components["schemas"]["PracticeAnalysisLevelView"];
export type PracticeAnalysisExamLevel = components["schemas"]["PracticeAnalysisExamLevel"];
export type PracticeAnalysisMissingSubject = components["schemas"]["PracticeAnalysisMissingSubject"];
export type PracticeAnalysisQuestionTypeStat = components["schemas"]["PracticeAnalysisQuestionTypeStat"];
export type PracticeAnalysisDifficultyStat = components["schemas"]["PracticeAnalysisDifficultyStat"];
export type PracticeAnalysisStability = components["schemas"]["PracticeAnalysisStability"];
export type PracticeAnalysisTrend = components["schemas"]["PracticeAnalysisTrend"];
export type PracticeAnalysisPracticePlan = components["schemas"]["PracticeAnalysisPracticePlan"];
export type PracticeAnalysisMissingStrandRef = components["schemas"]["PracticeAnalysisMissingStrandRef"];

export type CommentaryResponse = components["schemas"]["CommentaryResponse"];
export type CommentaryBlockStateDto = components["schemas"]["CommentaryBlockState"];
export type CommentaryOutputDto = components["schemas"]["CommentaryOutputDto"];
export type CommentaryOutput = components["schemas"]["CommentaryOutput"];
export type CommentaryPriorityItem = components["schemas"]["PriorityItem"];
export type CommentaryStrengthItem = components["schemas"]["StrengthItem"];
export type CommentaryNotEnoughDataNote = components["schemas"]["NotEnoughDataNote"];
export type CommentaryPreliminaryNote = components["schemas"]["PreliminaryNote"];

export type AnalysisRange = "D30" | "D90" | "ALL";

export interface PracticeAnalysisQueryParams {
  kind?: string;
  subjectItemId?: string;
  range: AnalysisRange;
}

export interface CommentaryScopeParams {
  kind: string;
  subjectItemId?: string;
  range: AnalysisRange;
}

export type PracticeAnalysisLoader = (
  params: PracticeAnalysisQueryParams,
) => Promise<PracticeAnalysisResponse>;

export type CommentaryLoader = (params: CommentaryScopeParams) => Promise<CommentaryResponse>;
export type CommentaryRequester = (params: CommentaryScopeParams) => Promise<CommentaryResponse>;

export const PRACTICE_ANALYSIS_QUERY_KEY = (
  params: PracticeAnalysisQueryParams,
  userId: string | null = null,
) => ["me", "practice-analysis", userId, params.kind ?? "", params.subjectItemId ?? "", params.range] as const;

export const PRACTICE_COMMENTARY_QUERY_KEY = (
  params: CommentaryScopeParams,
  userId: string | null = null,
  locale = "vi",
) =>
  [
    "me",
    "practice-analysis",
    "commentary",
    userId,
    locale,
    params.kind,
    params.subjectItemId ?? "",
    params.range,
  ] as const;

export async function loadPracticeAnalysis(
  params: PracticeAnalysisQueryParams,
): Promise<PracticeAnalysisResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/practice-analysis", {
    params: {
      query: {
        ...(params.kind ? { kind: params.kind } : {}),
        ...(params.subjectItemId ? { subjectItemId: params.subjectItemId } : {}),
        range: params.range,
      },
    },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export async function loadPracticeCommentary(
  params: CommentaryScopeParams,
): Promise<CommentaryResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/practice-analysis/commentary", {
    params: {
      query: {
        kind: params.kind,
        ...(params.subjectItemId ? { subjectItemId: params.subjectItemId } : {}),
        range: params.range,
      },
    },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export async function requestPracticeCommentary(
  params: CommentaryScopeParams,
): Promise<CommentaryResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/me/practice-analysis/commentary", {
    params: {
      query: {
        kind: params.kind,
        ...(params.subjectItemId ? { subjectItemId: params.subjectItemId } : {}),
        range: params.range,
      },
    },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

function mapCommentaryOutput(dto: CommentaryOutputDto | undefined): AiOutput<CommentaryOutput> | undefined {
  if (!dto?.id || !dto.createdAt || !dto.content) {
    return undefined;
  }
  return {
    id: dto.id,
    createdAt: dto.createdAt,
    content: dto.content,
    underReview: dto.underReview === true,
  };
}

function normalizeFailure(failure: CommentaryBlockStateDto["failure"]): AiFailureReason {
  if (
    failure === "TIMEOUT" ||
    failure === "PROVIDER_UNAVAILABLE" ||
    failure === "INVALID_RESULT" ||
    failure === "SOURCE_UNAVAILABLE"
  ) {
    return failure;
  }
  return "PROVIDER_UNAVAILABLE";
}

export function mapCommentaryBlockState(
  dto: CommentaryBlockStateDto | undefined,
): AiBlockState<CommentaryOutput> {
  if (!dto?.kind) {
    return { kind: "Hidden" };
  }
  switch (dto.kind) {
    case "Hidden":
      return { kind: "Hidden" };
    case "Creatable":
      return { kind: "Creatable" };
    case "Generating": {
      const previous = mapCommentaryOutput(dto.previous);
      return previous ? { kind: "Generating", previous } : { kind: "Generating" };
    }
    case "Failed": {
      const previous = mapCommentaryOutput(dto.previous);
      const failure = normalizeFailure(dto.failure);
      return previous ? { kind: "Failed", failure, previous } : { kind: "Failed", failure };
    }
    case "Ready": {
      const output = mapCommentaryOutput(dto.output);
      return output ? { kind: "Ready", output } : { kind: "Hidden" };
    }
    case "Outdated": {
      const previous = mapCommentaryOutput(dto.previous);
      if (!previous) {
        return dto.refresh === "CREATE" ? { kind: "Creatable" } : { kind: "Hidden" };
      }
      return {
        kind: "Outdated",
        previous,
        refresh: dto.refresh === "CREATE" ? "CREATE" : "NONE",
      };
    }
    case "Paused":
      return { kind: "Paused" };
    case "NoBenefit":
      return { kind: "NoBenefit" };
    case "MediaUnsupported":
      return { kind: "MediaUnsupported" };
    case "NotEnoughData":
      return { kind: "NotEnoughData", reasons: dto.reasons ?? [] };
  }
}
