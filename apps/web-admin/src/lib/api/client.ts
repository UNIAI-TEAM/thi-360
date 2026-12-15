import { createApiClient, type ApiClient } from "@thi360/api-client";
import { xsrfMiddleware } from "@thi360/web-kit/client";
import {
  getPrincipalGuard,
  isFirstBindStaleEpoch,
  isInsideGatedFetch,
} from "./principal-guard";

export { bindPrincipalFromHeaders, getPrincipalGuard } from "./principal-guard";

type ClientInitOptions = Parameters<typeof createApiClient>[1];

function readAbortSignal(args: readonly unknown[]): AbortSignal | undefined {
  const init = args[1];
  if (typeof init !== "object" || init === null || !("signal" in init)) {
    return undefined;
  }
  const signal = (init as { signal?: unknown }).signal;
  return signal instanceof AbortSignal ? signal : undefined;
}

function wrapReadWithFirstBindRetry<T extends (...args: never[]) => Promise<unknown>>(
  method: T,
): T {
  return (async (...args: Parameters<T>) => {
    const guard = getPrincipalGuard();
    const deferToGatedFetch = isInsideGatedFetch();
    const startedUnbound = guard.current() === null;
    const startEpoch = guard.epoch();
    try {
      return await method(...args);
    } catch (error) {
      const signal = readAbortSignal(args);
      if (
        !deferToGatedFetch &&
        !signal?.aborted &&
        isFirstBindStaleEpoch(error, startedUnbound, startEpoch, guard)
      ) {
        return await method(...args);
      }
      throw error;
    }
  }) as T;
}

export function createBrowserApiClient(options?: ClientInitOptions): ApiClient {
  const client = createApiClient(undefined, options);
  client.use(xsrfMiddleware);
  client.use(getPrincipalGuard().middleware);
  client.GET = wrapReadWithFirstBindRetry(client.GET.bind(client));
  client.HEAD = wrapReadWithFirstBindRetry(client.HEAD.bind(client));
  return client;
}

export function createPublicApiClient(options?: ClientInitOptions): ApiClient {
  return createApiClient(undefined, options);
}
