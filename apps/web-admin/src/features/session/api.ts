import { createBrowserApiClient } from "@/lib/api/client";
import { bindPrincipalFromHeaders, getPrincipalGuard } from "@/lib/api/principal-guard";
import { ApiStatusError } from "@/lib/api/query-client";
import { redirectToLogin } from "@/lib/auth-redirect";
import type { Session } from "./types";

export const SESSION_QUERY_KEY = ["session", "me"] as const;
export type SessionLoader = () => Promise<Session>;

export interface LoadSessionOptions {
  readonly newSession?: boolean;
  readonly sessionEventId?: string;
}

export async function loadSession(options?: LoadSessionOptions): Promise<Session> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me");
  if (!response.ok || !data) {
    throw new ApiStatusError(response.status, error?.message ?? "", error?.code);
  }
  bindPrincipalFromHeaders(response.headers, {
    force: options?.newSession,
    sessionEventId: options?.sessionEventId,
  });
  return data;
}

export async function refreshSession(): Promise<void> {
  const client = createBrowserApiClient();
  const { error, response } = await client.POST("/api/v1/auth/refresh");
  if (!response.ok) {
    throw new ApiStatusError(response.status, error?.message ?? "", error?.code);
  }
}

export async function logout(): Promise<void> {
  const client = createBrowserApiClient();
  const { error, response } = await client.POST("/api/v1/auth/logout");
  if (!response.ok && response.status !== 401) {
    throw new ApiStatusError(response.status, error?.message ?? "", error?.code);
  }
  getPrincipalGuard().reset();
  redirectToLogin({ returnHere: false });
}

export async function clearSessionBestEffort(): Promise<void> {
  getPrincipalGuard().reset();
  try {
    const client = createBrowserApiClient();
    await client.POST("/api/v1/auth/logout");
  } catch {
    // Best-effort cookie clear before redirecting to login.
  }
}
