import type { ApiError, components, FieldError } from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";

export interface SupportHolidayYearSummary {
  year: number;
  source: string;
  holidayCount: number;
  version: number;
  updatedAt: string | null;
  updatedByName: string | null;
}

export interface SupportHolidayOverview {
  currentYear: number;
  nextYear: number;
  currentYearConfigured: boolean;
  nextYearConfigured: boolean;
  years: SupportHolidayYearSummary[];
}

export interface SupportHolidayCalendar {
  year: number;
  configured: boolean;
  source: string | null;
  holidays: string[];
  version: number;
  updatedAt: string | null;
  updatedByName: string | null;
}

export interface SaveSupportHolidayCalendarInput {
  source: string;
  holidays: string[];
  version: number;
}

export const SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH = 200;

export const SUPPORT_HOLIDAYS_QUERY_KEYS = {
  all: ["support-holidays"] as const,
  overview: () => ["support-holidays", "overview"] as const,
  year: (year: number) => ["support-holidays", "year", year] as const,
};

export class SupportHolidaysApiError extends ApiStatusError {
  readonly code?: string;
  readonly fieldErrors: readonly FieldError[];
  readonly httpStatus: number;

  constructor(
    status: number,
    message = "",
    code?: string,
    fieldErrors: readonly FieldError[] = [],
  ) {
    super(status, message);
    this.name = "SupportHolidaysApiError";
    this.httpStatus = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export function toSupportHolidaysApiError(
  status: number,
  error: unknown,
): SupportHolidaysApiError {
  if (typeof error === "object" && error !== null) {
    const body = error as Partial<ApiError>;
    const code = typeof body.code === "string" ? body.code : undefined;
    const message = typeof body.message === "string" ? body.message : "";
    const fieldErrors = Array.isArray(body.fieldErrors) ? body.fieldErrors : [];
    return new SupportHolidaysApiError(status, message, code, fieldErrors);
  }
  return new SupportHolidaysApiError(status);
}

type RawOverview = components["schemas"]["SupportHolidayOverviewResponse"];
type RawYearSummary = components["schemas"]["SupportHolidayYearSummary"];
type RawCalendar = components["schemas"]["SupportHolidayCalendarResponse"];

function mapYearSummary(raw: RawYearSummary): SupportHolidayYearSummary {
  return {
    year: raw.year ?? 0,
    source: raw.source ?? "",
    holidayCount: raw.holidayCount ?? 0,
    version: raw.version ?? 0,
    updatedAt: raw.updatedAt ?? null,
    updatedByName: raw.updatedByName ?? null,
  };
}

function mapOverview(raw: RawOverview): SupportHolidayOverview {
  return {
    currentYear: raw.currentYear ?? new Date().getFullYear(),
    nextYear: raw.nextYear ?? new Date().getFullYear() + 1,
    currentYearConfigured: raw.currentYearConfigured === true,
    nextYearConfigured: raw.nextYearConfigured === true,
    years: (raw.years ?? []).map(mapYearSummary),
  };
}

function mapCalendar(raw: RawCalendar): SupportHolidayCalendar {
  return {
    year: raw.year ?? 0,
    configured: raw.configured === true,
    source: raw.source ?? null,
    holidays: [...(raw.holidays ?? [])].sort(),
    version: raw.version ?? 0,
    updatedAt: raw.updatedAt ?? null,
    updatedByName: raw.updatedByName ?? null,
  };
}

export async function getSupportHolidayOverview(): Promise<SupportHolidayOverview> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/support/holidays");
  if (!response.ok || !data) throw toSupportHolidaysApiError(response.status, error);
  return mapOverview(data);
}

export async function getSupportHolidayYear(year: number): Promise<SupportHolidayCalendar> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/support/holidays/{year}", {
    params: { path: { year } },
  });
  if (!response.ok || !data) throw toSupportHolidaysApiError(response.status, error);
  return mapCalendar(data);
}

export async function saveSupportHolidayYear(
  year: number,
  body: SaveSupportHolidayCalendarInput,
): Promise<SupportHolidayCalendar> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/support/holidays/{year}", {
    params: { path: { year } },
    body,
  });
  if (!response.ok || !data) throw toSupportHolidaysApiError(response.status, error);
  return mapCalendar(data);
}

export interface SupportHolidaysApiDeps {
  getOverview: () => Promise<SupportHolidayOverview>;
  getYear: (year: number) => Promise<SupportHolidayCalendar>;
  saveYear: (
    year: number,
    input: SaveSupportHolidayCalendarInput,
  ) => Promise<SupportHolidayCalendar>;
}

export const defaultSupportHolidaysApiDeps: SupportHolidaysApiDeps = {
  getOverview: getSupportHolidayOverview,
  getYear: getSupportHolidayYear,
  saveYear: saveSupportHolidayYear,
};
