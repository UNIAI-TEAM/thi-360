import {
  type ApiError,
  createApiClient,
  createPrincipalGuard,
  type FieldError,
  type PrincipalGuard,
  readPrincipalHeader,
} from "@thi360/api-client";
import { xsrfMiddleware } from "@thi360/web-kit/client";

export class ApiStatusError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors: FieldError[];
  readonly traceId?: string;

  constructor(
    status: number,
    message = "",
    options: { code?: string; fieldErrors?: FieldError[]; traceId?: string } = {},
  ) {
    super(message);
    this.name = "ApiStatusError";
    this.status = status;
    this.code = options.code ?? "INTERNAL_ERROR";
    this.fieldErrors = options.fieldErrors ?? [];
    this.traceId = options.traceId;
  }
}

export function toApiStatusError(status: number, error: ApiError | undefined): ApiStatusError {
  return new ApiStatusError(status, error?.message ?? "", {
    code: error?.code,
    fieldErrors: error?.fieldErrors,
    traceId: error?.traceId,
  });
}

export function getErrorStatus(error: unknown): number | null {
  if (error instanceof ApiStatusError) return error.status;
  if (typeof error === "object" && error !== null && "status" in error && typeof error.status === "number") {
    return error.status;
  }
  return null;
}

export const studentPrincipalGuard: PrincipalGuard = createPrincipalGuard();

export function bindPrincipalIfUnbound(response: Response, sessionEventId?: string): string | null {
  const principal = response.headers ? readPrincipalHeader(response.headers) : null;
  if (principal !== null && studentPrincipalGuard.current() === null) {
    studentPrincipalGuard.bind(principal, sessionEventId);
  }
  return principal;
}

export function createUnboundApiClient() {
  const client = createApiClient();
  client.use(xsrfMiddleware);
  return client;
}

export function createBrowserApiClient() {
  const client = createApiClient();
  client.use(xsrfMiddleware);
  client.use(studentPrincipalGuard.middleware);
  return client;
}
