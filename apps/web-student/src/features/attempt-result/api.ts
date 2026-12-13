import type { components } from "@thi360/api-client";
import { createBrowserApiClient, toApiStatusError } from "@/lib/api/client";

export type AttemptResultResponse = components["schemas"]["AttemptResultResponse"];
export type AttemptPreliminaryResult = components["schemas"]["AttemptPreliminaryResult"];
export type AttemptPreliminaryItem = components["schemas"]["AttemptPreliminaryItem"];
export type AttemptPreliminaryCriterion = components["schemas"]["AttemptPreliminaryCriterion"];
export type AttemptPreliminaryTotal = components["schemas"]["AttemptPreliminaryTotal"];
export type AttemptAppealStatus = components["schemas"]["AttemptAppealStatus"];
export type AttemptOpenAppeal = components["schemas"]["AttemptOpenAppeal"];
export type AttemptLastAppeal = components["schemas"]["AttemptLastAppeal"];
export type SubmitAppealRequest = components["schemas"]["SubmitAppealRequest"];
export type AppealView = components["schemas"]["AppealView"];
export type AttemptEvaluation = components["schemas"]["AttemptEvaluation"];
export type AttemptEvaluationLevel = components["schemas"]["AttemptEvaluationLevel"];
export type AttemptEvaluationQuestionTypeStat = components["schemas"]["AttemptEvaluationQuestionTypeStat"];
export type AttemptEvaluationDifficultyStat = components["schemas"]["AttemptEvaluationDifficultyStat"];
export type AttemptResultPart = components["schemas"]["AttemptResultPart"];
export type AttemptResultSegment = components["schemas"]["AttemptResultSegment"];
export type AttemptResultSubject = components["schemas"]["AttemptResultSubject"];
export type AttemptResultUnitStats = components["schemas"]["AttemptResultUnitStats"];
export type AttemptResultVactComponent = components["schemas"]["AttemptResultVactComponent"];
export type AttemptResultVactSubsection = components["schemas"]["AttemptResultVactSubsection"];
export type AttemptChoiceSummary = components["schemas"]["AttemptChoiceSummary"];
export type CatalogOptionResponse = components["schemas"]["CatalogOptionResponse"];

export type CatalogGroupCode = "EXAM" | "SUBJECT";

export const GRADING_POLL_INTERVAL_MS = 3_000;
export const GRADING_POLL_TIMEOUT_MS = 120_000;
export const ESSAY_AI_POLL_INTERVAL_MS = 5_000;
export const ESSAY_AI_POLL_TIMEOUT_MS = 120_000;
export const PENDING_REVIEW_POLL_INTERVAL_MS = 60_000;

export const ATTEMPT_RESULT_QUERY_KEY = (attemptId: string, userId: string | null = null) =>
  ["me", "attempts", "result", userId, attemptId] as const;

export const CATALOG_OPTIONS_QUERY_KEY = (group: CatalogGroupCode) =>
  ["catalog", "options", group] as const;

export type AttemptResultLoader = (attemptId: string) => Promise<AttemptResultResponse>;
export type AttemptAppealSubmitter = (
  attemptId: string,
  request: SubmitAppealRequest,
  idempotencyKey: string,
) => Promise<AppealView>;
export type CatalogOptionsLoader = () => Promise<CatalogOptionResponse[]>;

export async function loadAttemptResult(attemptId: string): Promise<AttemptResultResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/attempts/{attemptId}/result", {
    params: { path: { attemptId } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export async function submitAttemptAppeal(
  attemptId: string,
  request: SubmitAppealRequest,
  idempotencyKey: string,
): Promise<AppealView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/me/attempts/{attemptId}/appeals", {
    params: {
      path: { attemptId },
      header: { "Idempotency-Key": idempotencyKey },
    },
    body: request,
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export async function loadOfficialResultRevision(revisionId: string) {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me/attempts/result-revisions/{revisionId}", {
    params: { path: { revisionId } },
  });
  if (!response.ok || !data) throw toApiStatusError(response.status, error as never);
  return data;
}

export async function loadCatalogOptions(group: CatalogGroupCode): Promise<CatalogOptionResponse[]> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/catalog/options", {
    params: { query: { group } },
  });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error as never);
  }
  return data;
}

export const loadExamKindOptions: CatalogOptionsLoader = () => loadCatalogOptions("EXAM");
export const loadSubjectOptions: CatalogOptionsLoader = () => loadCatalogOptions("SUBJECT");
