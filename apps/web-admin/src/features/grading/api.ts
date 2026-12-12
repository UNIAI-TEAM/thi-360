import type { paths } from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";
import { toGradingApiError } from "./errors";
import type {
  AppealCaseView,
  AssignGradingItemsRequest,
  AssignGradingItemsResponse,
  CreateRegradeRequest,
  EssayAiDraftRunResponse,
  EssayGradeView,
  ExamKindCatalogOption,
  FinalizeEssayRequest,
  FinalizeEssayResponse,
  GraderOptionView,
  GradingCountsQuery,
  GradingItemDetailResponse,
  GradingQueueCountsResponse,
  GradingSettingsResponse,
  GradingStatsQuery,
  GradingStatsResponse,
  ListGradingItemsQuery,
  ListRegradeCasesQuery,
  PageResponseAppealCaseView,
  PageResponseGradingQueueItemView,
  PageResponseRegradeCaseView,
  RegradeCaseView,
  RegradeDecisionRequest,
  SaveEssayDraftRequest,
  UpdateGradingDueRequest,
  UpdateGradingDueResponse,
  UpdateGradingSettingsRequest,
} from "./types";

export { GRADING_QUERY_KEYS } from "./keys";
export {
  GRADING_ERROR_CODES,
  GradingApiError,
  gradingErrorCode,
  resolveGradingErrorMessage,
  toGradingApiError,
  type GradingErrorCode,
  type GradingErrorTranslator,
} from "./errors";

export async function listGradingItems(
  params: ListGradingItemsQuery,
  signal?: AbortSignal,
): Promise<PageResponseGradingQueueItemView> {
  const client = createBrowserApiClient();
  const query: NonNullable<paths["/api/v1/admin/grading/items"]["get"]["parameters"]["query"]> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  if (params.state) query.state = params.state;
  const exam = params.exam?.trim();
  if (exam) query.exam = exam;
  if (params.kind) query.kind = params.kind;
  if (params.from) query.from = params.from;
  if (params.to) query.to = params.to;
  if (params.assignee) query.assignee = params.assignee;
  if (params.overdue) query.overdue = true;
  if (params.ai) query.ai = params.ai;
  if (params.attempt) query.attempt = params.attempt;
  if (params.sort) query.sort = params.sort;

  const { data, error, response } = await client.GET("/api/v1/admin/grading/items", {
    params: { query },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function getGradingItemCounts(
  params: GradingCountsQuery,
  signal?: AbortSignal,
): Promise<GradingQueueCountsResponse> {
  const client = createBrowserApiClient();
  const query: NonNullable<paths["/api/v1/admin/grading/items/counts"]["get"]["parameters"]["query"]> = {};
  const exam = params.exam?.trim();
  if (exam) query.exam = exam;
  if (params.kind) query.kind = params.kind;
  if (params.from) query.from = params.from;
  if (params.to) query.to = params.to;

  const { data, error, response } = await client.GET("/api/v1/admin/grading/items/counts", {
    params: { query },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function getGradingItemDetail(
  itemId: string,
  signal?: AbortSignal,
): Promise<GradingItemDetailResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/grading/items/{itemId}", {
    params: { path: { itemId } },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function claimGradingItem(itemId: string): Promise<EssayGradeView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/grading/items/{itemId}/claim", {
    params: { path: { itemId } },
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function saveEssayDraft(
  itemId: string,
  body: SaveEssayDraftRequest,
): Promise<EssayGradeView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/grading/items/{itemId}", {
    params: { path: { itemId } },
    body,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function finalizeEssayGrade(
  itemId: string,
  body: FinalizeEssayRequest,
): Promise<FinalizeEssayResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/grading/items/{itemId}/finalize", {
    params: { path: { itemId } },
    body,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function createRegradeRequest(
  body: CreateRegradeRequest,
): Promise<RegradeCaseView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/grading/regrade-requests", {
    body,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function listRegradeRequests(
  params: ListRegradeCasesQuery,
  signal?: AbortSignal,
): Promise<PageResponseRegradeCaseView> {
  const client = createBrowserApiClient();
  const query: NonNullable<
    paths["/api/v1/admin/grading/regrade-requests"]["get"]["parameters"]["query"]
  > = {
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  if (params.state) query.state = params.state;

  const { data, error, response } = await client.GET("/api/v1/admin/grading/regrade-requests", {
    params: { query },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function decideRegradeRequest(
  id: string,
  body: RegradeDecisionRequest,
): Promise<RegradeCaseView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/grading/regrade-requests/{id}/decision",
    {
      params: { path: { id } },
      body,
    },
  );
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function listGradingAppeals(
  params: ListRegradeCasesQuery,
  signal?: AbortSignal,
): Promise<PageResponseAppealCaseView> {
  const client = createBrowserApiClient();
  const query: NonNullable<paths["/api/v1/admin/grading/appeals"]["get"]["parameters"]["query"]> = {
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  if (params.state) query.state = params.state;

  const { data, error, response } = await client.GET("/api/v1/admin/grading/appeals", {
    params: { query },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function decideGradingAppeal(
  id: string,
  body: RegradeDecisionRequest,
): Promise<AppealCaseView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/grading/appeals/{id}/decision",
    {
      params: { path: { id } },
      body,
    },
  );
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function runEssayAiDraft(itemId: string): Promise<EssayAiDraftRunResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/grading/items/{itemId}/ai-draft/run",
    { params: { path: { itemId } } },
  );
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function listEligibleGraders(
  q = "",
  signal?: AbortSignal,
): Promise<GraderOptionView[]> {
  const client = createBrowserApiClient();
  const trimmed = q.trim();
  const { data, error, response } = await client.GET("/api/v1/admin/grading/graders", {
    params: { query: trimmed ? { q: trimmed } : {} },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function assignGradingItems(
  body: AssignGradingItemsRequest,
): Promise<AssignGradingItemsResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/grading/assignments", {
    body,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function updateGradingItemDue(
  itemId: string,
  body: UpdateGradingDueRequest,
): Promise<UpdateGradingDueResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/grading/items/{itemId}/due", {
    params: { path: { itemId } },
    body,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function getGradingSettings(signal?: AbortSignal): Promise<GradingSettingsResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/grading/settings", {
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function updateGradingSettings(
  body: UpdateGradingSettingsRequest,
): Promise<GradingSettingsResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/grading/settings", {
    body,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function getGradingStats(
  params: GradingStatsQuery,
  signal?: AbortSignal,
): Promise<GradingStatsResponse> {
  const client = createBrowserApiClient();
  const query: NonNullable<paths["/api/v1/admin/grading/stats"]["get"]["parameters"]["query"]> = {};
  if (params.from) query.from = params.from;
  if (params.to) query.to = params.to;
  if (params.examKind) query.examKind = params.examKind;
  if (params.examId) query.examId = params.examId;
  if (params.graderId) query.graderId = params.graderId;

  const { data, error, response } = await client.GET("/api/v1/admin/grading/stats", {
    params: { query },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data;
}

export async function fetchExamKindOptions(signal?: AbortSignal): Promise<ExamKindCatalogOption[]> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/catalog/options", {
    params: { query: { group: "EXAM" } },
    signal,
  });
  if (error || !data) {
    throw toGradingApiError(response.status, error);
  }
  return data.map((item) => ({
    id: item.id,
    code: item.code,
    nameVi: item.nameVi,
    ...(item.nameEn ? { nameEn: item.nameEn } : {}),
  }));
}

export interface GradingApiDeps {
  listGradingItems: typeof listGradingItems;
  getGradingItemCounts: typeof getGradingItemCounts;
  getGradingItemDetail: typeof getGradingItemDetail;
  claimGradingItem: typeof claimGradingItem;
  saveEssayDraft: typeof saveEssayDraft;
  finalizeEssayGrade: typeof finalizeEssayGrade;
  createRegradeRequest: typeof createRegradeRequest;
  listRegradeRequests: typeof listRegradeRequests;
  decideRegradeRequest: typeof decideRegradeRequest;
  listGradingAppeals: typeof listGradingAppeals;
  decideGradingAppeal: typeof decideGradingAppeal;
  runEssayAiDraft: typeof runEssayAiDraft;
  listEligibleGraders: typeof listEligibleGraders;
  assignGradingItems: typeof assignGradingItems;
  updateGradingItemDue: typeof updateGradingItemDue;
  getGradingSettings: typeof getGradingSettings;
  updateGradingSettings: typeof updateGradingSettings;
  getGradingStats: typeof getGradingStats;
  fetchExamKindOptions: typeof fetchExamKindOptions;
}

export const defaultGradingApiDeps: GradingApiDeps = {
  listGradingItems,
  getGradingItemCounts,
  getGradingItemDetail,
  claimGradingItem,
  saveEssayDraft,
  finalizeEssayGrade,
  createRegradeRequest,
  listRegradeRequests,
  decideRegradeRequest,
  listGradingAppeals,
  decideGradingAppeal,
  runEssayAiDraft,
  listEligibleGraders,
  assignGradingItems,
  updateGradingItemDue,
  getGradingSettings,
  updateGradingSettings,
  getGradingStats,
  fetchExamKindOptions,
};
