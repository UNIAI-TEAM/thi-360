import { createApiClient, type ApiClient } from "@thi360/api-client";
import { xsrfMiddleware } from "@thi360/web-kit/client";
import { getPrincipalGuard } from "./principal-guard";

export {
  bindPrincipalFromHeaders,
  getPrincipalGuard,
  onAdminPrincipalEpochChange,
  readAdminPrincipalHeader,
} from "./principal-guard";

type ClientInitOptions = Parameters<typeof createApiClient>[1];

export function createBrowserApiClient(options?: ClientInitOptions): ApiClient {
  const client = createApiClient(undefined, options);
  client.use(xsrfMiddleware);
  client.use(getPrincipalGuard().middleware);
  return client;
}

export function createPublicApiClient(options?: ClientInitOptions): ApiClient {
  return createApiClient(undefined, options);
}
