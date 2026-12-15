import type { ApiError, FieldError } from "@thi360/api-client";
import { extractErrorInfo } from "@thi360/web-kit/realtime";
import { ApiStatusError } from "@/lib/api/query-client";

export class ContentApiError extends ApiStatusError {
  readonly fieldErrors: readonly FieldError[];

  constructor(status: number, message = "", code?: string, fieldErrors: readonly FieldError[] = []) {
    super(status, message, code);
    this.name = "ContentApiError";
    this.fieldErrors = fieldErrors;
  }
}

export function toContentApiError(status: number, error: unknown): ContentApiError {
  if (typeof error === "object" && error !== null) {
    const body = error as Partial<ApiError>;
    return new ContentApiError(
      status,
      typeof body.message === "string" ? body.message : "",
      typeof body.code === "string" ? body.code : undefined,
      Array.isArray(body.fieldErrors) ? body.fieldErrors : [],
    );
  }
  return new ContentApiError(status);
}

export function apiErrorCode(error: unknown): string | undefined {
  return extractErrorInfo(error).code ?? undefined;
}

export function apiFieldErrors(error: unknown): readonly FieldError[] {
  if (typeof error !== "object" || error === null || !("fieldErrors" in error)) return [];
  return Array.isArray(error.fieldErrors) ? (error.fieldErrors as FieldError[]) : [];
}

export function isRevisionConflict(error: unknown): boolean {
  return (
    apiErrorCode(error) === "QUESTION_REVISION_CONFLICT" ||
    (error as { status?: unknown } | null)?.status === 412
  );
}
