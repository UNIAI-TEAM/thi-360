import type { components } from "@thi360/api-client";

type Schemas = components["schemas"];

export type AnnouncementAudienceRequest = Schemas["AnnouncementAudienceRequest"];
export type AnnouncementDetail = Schemas["AnnouncementDetail"];
export type AnnouncementProductView = Schemas["AnnouncementProductView"];
export type AnnouncementRequest = Schemas["AnnouncementRequest"];
export type AnnouncementSummary = Schemas["AnnouncementSummary"];
export type EstimateAudienceResponse = Schemas["EstimateAudienceResponse"];
export type PageResponseAnnouncementSummary = Schemas["PageResponseAnnouncementSummary"];
export type StudentOptionView = Schemas["StudentOptionView"];
export type UpdateAnnouncementRequest = Schemas["UpdateAnnouncementRequest"];

export type AnnouncementStatus = AnnouncementSummary["status"];
export type AnnouncementStatusFilter = "ALL" | AnnouncementStatus;
export type AudienceType = AnnouncementSummary["audienceType"];
export type TimingMode = Schemas["AnnouncementTimingView"]["mode"];
export type ProductType = Schemas["AnnouncementProductRef"]["type"];

export interface AnnouncementListQueryParams {
  status: AnnouncementStatusFilter;
  page: number;
  size: number;
}
