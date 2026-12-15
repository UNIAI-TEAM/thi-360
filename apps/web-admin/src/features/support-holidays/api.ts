import type { FieldError } from "@thi360/api-client";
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

export interface SupportHolidaysApiDeps {
  getOverview: () => Promise<SupportHolidayOverview>;
  getYear: (year: number) => Promise<SupportHolidayCalendar>;
  saveYear: (
    year: number,
    input: SaveSupportHolidayCalendarInput,
  ) => Promise<SupportHolidayCalendar>;
}

export const defaultSupportHolidaysApiDeps: SupportHolidaysApiDeps = {
  getOverview: async () => {
    throw new SupportHolidaysApiError(501, "Not implemented");
  },
  getYear: async () => {
    throw new SupportHolidaysApiError(501, "Not implemented");
  },
  saveYear: async () => {
    throw new SupportHolidaysApiError(501, "Not implemented");
  },
};
