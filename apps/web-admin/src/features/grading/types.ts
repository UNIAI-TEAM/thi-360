import type { components } from "@thi360/api-client";

type Schemas = components["schemas"];

export const GRADING_QUEUE_STATES = ["WAITING", "IN_PROGRESS", "DONE"] as const;
export type GradingQueueState = (typeof GRADING_QUEUE_STATES)[number];

export const GRADING_AI_FILTERS = ["UNCERTAIN", "FAILED"] as const;
export type GradingAiFilter = (typeof GRADING_AI_FILTERS)[number];

export const REGRADE_CASE_STATES = ["PENDING", "APPROVED", "REJECTED", "RESOLVED"] as const;
export type RegradeCaseState = (typeof REGRADE_CASE_STATES)[number];

export const APPEAL_CASE_STATES = ["SUBMITTED", "APPROVED", "REJECTED", "RESOLVED"] as const;
export type AppealCaseState = (typeof APPEAL_CASE_STATES)[number];

export const REGRADE_REASON_MIN = 10;
export const REGRADE_REASON_MAX = 1000;

export type GradingSort = "due";

export type GradingQueueItemView = Schemas["GradingQueueItemView"];
export type GradingQueueAiSummary = Schemas["GradingQueueAiSummary"];
export type GradingAssigneeRef = Schemas["GradingAssigneeRef"];
export type GradingQueueCountsResponse = Schemas["GradingQueueCountsResponse"];
export type GradingItemDetailResponse = Schemas["GradingItemDetailResponse"];
export type GradingAiDraftView = Schemas["GradingAiDraftView"];
export type GradingAiDraftCriterionView = Schemas["GradingAiDraftCriterionView"];
export type GradingAssignmentView = Schemas["GradingAssignmentView"];
export type EssayAiDraftRunResponse = Schemas["EssayAiDraftRunResponse"];
export type EssayGradeView = Schemas["EssayGradeView"];
export type GradingClaimedResponse = Schemas["GradingClaimedResponse"];
export type SaveEssayDraftRequest = Schemas["SaveEssayDraftRequest"];
export type FinalizeEssayRequest = Schemas["FinalizeEssayRequest"];
export type FinalizeEssayResponse = Schemas["FinalizeEssayResponse"];
export type GradingRubricCriterionView = Schemas["GradingRubricCriterionView"];
export type GradingRegradeStatusView = Schemas["GradingRegradeStatusView"];
export type GradingLastRegradeRequestView = Schemas["GradingLastRegradeRequestView"];
export type RegradeCaseView = Schemas["RegradeCaseView"];
export type RegradeCaseItemView = Schemas["RegradeCaseItemView"];
export type AppealCaseView = Schemas["AppealCaseView"];
export type CreateRegradeRequest = Schemas["CreateRegradeRequest"];
export type RegradeDecisionRequest = Schemas["RegradeDecisionRequest"];
export type PageResponseRegradeCaseView = Schemas["PageResponseRegradeCaseView"];
export type PageResponseAppealCaseView = Schemas["PageResponseAppealCaseView"];
export type EssayCriterionInput = Schemas["EssayCriterionInput"];
export type EssayCriterionScore = Schemas["EssayCriterionScore"];
export type PageResponseGradingQueueItemView = Schemas["PageResponseGradingQueueItemView"];
export type GraderOptionView = Schemas["GraderOptionView"];
export type AssignGradingItemsRequest = Schemas["AssignGradingItemsRequest"];
export type AssignGradingItemsResponse = Schemas["AssignGradingItemsResponse"];
export type GradingAssignmentItemResult = Schemas["GradingAssignmentItemResult"];
export type UpdateGradingDueRequest = Schemas["UpdateGradingDueRequest"];
export type UpdateGradingDueResponse = Schemas["UpdateGradingDueResponse"];
export type GradingSettingsResponse = Schemas["GradingSettingsResponse"];
export type UpdateGradingSettingsRequest = Schemas["UpdateGradingSettingsRequest"];
export type GradingStatsResponse = Schemas["GradingStatsResponse"];
export type GradingPerGraderStats = Schemas["GradingPerGraderStats"];

export interface ExamKindCatalogOption {
  id: string;
  code: string;
  nameVi: string;
  nameEn?: string;
}

export interface ListGradingItemsQuery {
  state?: GradingQueueState;
  exam?: string;
  kind?: string;
  from?: string;
  to?: string;
  assignee?: string;
  overdue?: boolean;
  ai?: GradingAiFilter;
  attempt?: string;
  sort?: GradingSort;
  page?: number;
  size?: number;
}

export interface GradingCountsQuery {
  exam?: string;
  kind?: string;
  from?: string;
  to?: string;
}

export interface GradingStatsQuery {
  from?: string;
  to?: string;
  examKind?: string;
  examId?: string;
  graderId?: string;
}

export interface ListRegradeCasesQuery {
  state?: string;
  page?: number;
  size?: number;
}
