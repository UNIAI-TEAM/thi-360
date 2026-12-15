import {
  type ApiError,
  createApiClient,
  createPrincipalGuard,
  type FieldError,
  PRINCIPAL_HEADER_NAME,
  type PrincipalGuard,
} from "@thi360/api-client";
import { xsrfMiddleware } from "@thi360/web-kit/client";
import { extractErrorInfo } from "@thi360/web-kit/realtime";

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
  return extractErrorInfo(error).status;
}

const epochListeners = new Set<(epoch: number) => void>();
const rawPrincipalGuard = createPrincipalGuard();

function emitEpoch(nextEpoch: number): void {
  for (const listener of Array.from(epochListeners)) {
    listener(nextEpoch);
  }
}

const originalBind = rawPrincipalGuard.bind.bind(rawPrincipalGuard);
const originalReset = rawPrincipalGuard.reset.bind(rawPrincipalGuard);

rawPrincipalGuard.bind = (value: string, sessionEventId?: string) => {
  originalBind(value, sessionEventId);
  emitEpoch(rawPrincipalGuard.epoch());
};

rawPrincipalGuard.reset = () => {
  originalReset();
  emitEpoch(rawPrincipalGuard.epoch());
};

// Keep the single object reference registered in packages/api-client's internal WeakMaps.
export const studentPrincipalGuard: PrincipalGuard = rawPrincipalGuard;

export function onStudentPrincipalEpochChange(listener: (epoch: number) => void): () => void {
  epochListeners.add(listener);
  return () => {
    epochListeners.delete(listener);
  };
}

export function readPrincipalFromResponse(response: Response): string | null {
  const value = response.headers?.get?.(PRINCIPAL_HEADER_NAME)?.trim();
  return value ? value : null;
}

export function bindPrincipalIfUnbound(response: Response, sessionEventId?: string): string | null {
  const principal = readPrincipalFromResponse(response);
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
