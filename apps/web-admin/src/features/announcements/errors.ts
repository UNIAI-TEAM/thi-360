import type { ApiError, FieldError } from "@thi360/api-client";

import { ApiStatusError } from "@/lib/api/query-client";

export class AnnouncementApiError extends ApiStatusError {
  readonly code?: string;
  readonly fieldErrors: readonly FieldError[];

  constructor(
    status: number,
    message = "",
    code?: string,
    fieldErrors: readonly FieldError[] = [],
  ) {
    super(status, message);
    this.name = "AnnouncementApiError";
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export function toAnnouncementApiError(status: number, error: unknown): AnnouncementApiError {
  if (typeof error === "object" && error !== null) {
    const body = error as Partial<ApiError>;
    return new AnnouncementApiError(
      status,
      typeof body.message === "string" ? body.message : "",
      typeof body.code === "string" && body.code !== "" ? body.code : undefined,
      Array.isArray(body.fieldErrors) ? body.fieldErrors : [],
    );
  }
  return new AnnouncementApiError(status);
}

export function announcementErrorCode(error: unknown): string | undefined {
  if (typeof error !== "object" || error === null || !("code" in error)) return undefined;
  return typeof error.code === "string" && error.code !== "" ? error.code : undefined;
}

export function announcementFieldErrors(error: unknown): readonly FieldError[] {
  if (typeof error !== "object" || error === null || !("fieldErrors" in error)) return [];
  return Array.isArray(error.fieldErrors) ? (error.fieldErrors as FieldError[]) : [];
}

export function isNotFoundError(error: unknown): boolean {
  if (error instanceof ApiStatusError && error.status === 404) return true;
  return announcementErrorCode(error) === "NOT_FOUND";
}

/** Unknown-outcome failures (network/timeout/5xx/429) must retry with the same Idempotency-Key. */
export function isRetryableCreateError(error: unknown): boolean {
  if (!(error instanceof ApiStatusError)) return true;
  return error.status >= 500 || error.status === 408 || error.status === 429;
}

export type AnnouncementErrorTranslator = (key: string) => string;

const KNOWN_ERROR_CODES = new Set([
  "ANNOUNCEMENT_ALREADY_STARTED",
  "ANNOUNCEMENT_STALE",
  "ANNOUNCEMENT_TITLE_REQUIRED",
  "ANNOUNCEMENT_TITLE_TOO_LONG",
  "ANNOUNCEMENT_BODY_REQUIRED",
  "ANNOUNCEMENT_BODY_TOO_LONG",
  "ANNOUNCEMENT_LINK_TYPE_REQUIRED",
  "ANNOUNCEMENT_LINK_PRODUCT_REQUIRED",
  "ANNOUNCEMENT_LINK_PRODUCT_NOT_ON_SALE",
  "ANNOUNCEMENT_AUDIENCE_TYPE_REQUIRED",
  "ANNOUNCEMENT_AUDIENCE_CONFLICT",
  "ANNOUNCEMENT_AUDIENCE_PRODUCT_REQUIRED",
  "ANNOUNCEMENT_AUDIENCE_PRODUCT_TYPE_REQUIRED",
  "ANNOUNCEMENT_AUDIENCE_PRODUCT_NOT_ON_SALE",
  "ANNOUNCEMENT_AUDIENCE_USERS_REQUIRED",
  "ANNOUNCEMENT_AUDIENCE_USERS_TOO_MANY",
  "ANNOUNCEMENT_AUDIENCE_USERS_DUPLICATE",
  "ANNOUNCEMENT_AUDIENCE_USERS_INVALID",
  "ANNOUNCEMENT_TIMING_MODE_REQUIRED",
  "ANNOUNCEMENT_SCHEDULED_AT_REQUIRED",
  "ANNOUNCEMENT_SCHEDULED_AT_PAST",
  "ANNOUNCEMENT_SCHEDULED_AT_TOO_FAR",
  "ANNOUNCEMENT_VERSION_REQUIRED",
  "IDEMPOTENCY_KEY_REUSED",
  "VALIDATION_FAILED",
  "NOT_FOUND",
  "FORBIDDEN",
  "INTERNAL_ERROR",
]);

export function resolveFieldErrorMessage(
  fieldError: FieldError,
  tErrors: AnnouncementErrorTranslator,
): string {
  if (fieldError.code && KNOWN_ERROR_CODES.has(fieldError.code)) {
    return tErrors(fieldError.code);
  }
  return tErrors("VALIDATION_FAILED");
}

export function resolveAnnouncementErrorMessage(
  error: unknown,
  tErrors: AnnouncementErrorTranslator,
): string {
  const code = announcementErrorCode(error);
  if (code && KNOWN_ERROR_CODES.has(code)) {
    return tErrors(code);
  }
  if (error instanceof ApiStatusError) {
    if (error.status === 403) return tErrors("FORBIDDEN");
    if (error.status === 404) return tErrors("NOT_FOUND");
    if (error.status === 400 || error.status === 422) return tErrors("VALIDATION_FAILED");
    if (error.status >= 500) return tErrors("INTERNAL_ERROR");
    return tErrors("GENERIC");
  }
  if (error instanceof TypeError) {
    return tErrors("NETWORK");
  }
  return tErrors("GENERIC");
}
