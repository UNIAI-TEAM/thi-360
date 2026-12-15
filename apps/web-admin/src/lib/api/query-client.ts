import { MutationCache, QueryCache, QueryClient } from "@tanstack/react-query";
import { isSessionLoss } from "@thi360/web-kit/realtime";

export const REALTIME_SOURCE_META_KEY = "thi360RealtimeSource";

export class ApiStatusError extends Error {
  readonly status: number;
  readonly code?: string;

  constructor(status: number, message = "", code?: string) {
    super(message);
    this.name = "ApiStatusError";
    this.status = status;
    this.code = code;
  }
}

export interface ApiErrorHandlers {
  onUnauthenticated: () => void;
  onForbidden: (error: unknown) => void;
}

export interface HandleApiErrorOptions {
  readonly inlineForbidden?: boolean;
}

export function getErrorStatus(error: unknown): number | null {
  if (typeof error !== "object" || error === null || !("status" in error)) return null;
  return typeof error.status === "number" ? error.status : null;
}

export function isAccessDeniedStatus(status: number | null): boolean {
  return status === 401 || status === 403 || status === 404;
}

export function isRealtimeSourceMeta(meta: Record<string, unknown> | undefined): boolean {
  return Boolean(meta && meta[REALTIME_SOURCE_META_KEY] === true);
}

export function handleApiError(
  error: unknown,
  handlers: ApiErrorHandlers,
  options?: HandleApiErrorOptions,
): void {
  const status = getErrorStatus(error);
  if (status === 401) {
    handlers.onUnauthenticated();
    return;
  }
  if (status === 403) {
    if (isSessionLoss(error) || !options?.inlineForbidden) {
      handlers.onForbidden(error);
    }
  }
}

export function shouldRetry(failureCount: number, error: unknown): boolean {
  const status = getErrorStatus(error);
  if (status !== null && status >= 400 && status < 500) return false;
  return failureCount < 2;
}

export function subscribeApiErrors(client: QueryClient, handlers: ApiErrorHandlers): () => void {
  const unsubQuery = client.getQueryCache().subscribe((event) => {
    if (event.type === "updated" && event.action.type === "error") {
      handleApiError(event.action.error, handlers, {
        inlineForbidden: isRealtimeSourceMeta(event.query.meta),
      });
    }
  });
  const unsubMutation = client.getMutationCache().subscribe((event) => {
    if (event.type === "updated" && event.action.type === "error") {
      handleApiError(event.action.error, handlers);
    }
  });
  return () => {
    unsubQuery();
    unsubMutation();
  };
}

export function createQueryClient(handlers?: ApiErrorHandlers): QueryClient {
  return new QueryClient({
    ...(handlers
      ? {
          queryCache: new QueryCache({
            onError: (error, query) =>
              handleApiError(error, handlers, {
                inlineForbidden: isRealtimeSourceMeta(query.meta),
              }),
          }),
          mutationCache: new MutationCache({ onError: (error) => handleApiError(error, handlers) }),
        }
      : {}),
    defaultOptions: {
      queries: { retry: shouldRetry, refetchOnWindowFocus: false },
    },
  });
}
