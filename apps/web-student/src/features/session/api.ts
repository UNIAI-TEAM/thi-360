import { readPrincipalHeader, type components } from "@thi360/api-client";
import { clearAllAttemptDrafts } from "@/features/attempt-draft";
import {
  bindPrincipalIfUnbound,
  createBrowserApiClient,
  createUnboundApiClient,
  getErrorStatus,
  studentPrincipalGuard,
  toApiStatusError,
} from "@/lib/api/client";
import { notifyStudentSessionLoggedOut } from "@/lib/realtime/session-sync";

export type StudentSession = components["schemas"]["MeResponse"];
export type LoginRequest = components["schemas"]["LoginRequest"];
export type LoginResponse = components["schemas"]["LoginResponse"];
export type ChangePasswordRequest = components["schemas"]["ChangePasswordRequest"];

export const SESSION_QUERY_KEY = ["session", "me"] as const;
export type SessionLoader = () => Promise<StudentSession>;

export async function loadSession(): Promise<StudentSession> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/me");
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error);
  }
  bindPrincipalIfUnbound(response);
  return data;
}

export const OPTIONAL_SESSION_QUERY_KEY = ["session", "optional"] as const;
export type OptionalSessionLoader = () => Promise<StudentSession | null>;

function isTransientRefreshError(error: unknown): boolean {
  const status = getErrorStatus(error);
  return status === null || status >= 500;
}

export async function loadOptionalSession(): Promise<StudentSession | null> {
  const client = createBrowserApiClient();
  let { data, error, response } = await client.GET("/api/v1/me");
  if (response.status === 401) {
    try {
      await refreshSession();
    } catch (refreshError) {
      if (isTransientRefreshError(refreshError)) {
        throw refreshError;
      }
      return null;
    }
    ({ data, error, response } = await client.GET("/api/v1/me"));
    if (response.status === 401) return null;
  }
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error);
  }
  bindPrincipalIfUnbound(response);
  return data;
}

export type RebindSessionResult =
  | { readonly kind: "session"; readonly session: StudentSession; readonly principal: string | null }
  | { readonly kind: "guest" };

export async function loadSessionForRebind(
  sessionEventId?: string,
  shouldBind: () => boolean = () => true,
  signal?: AbortSignal,
): Promise<RebindSessionResult> {
  const client = createUnboundApiClient();
  const { data, error, response } = await client.GET("/api/v1/me", { signal });
  if (signal?.aborted) {
    throw new DOMException("Aborted", "AbortError");
  }
  if (response.status === 401) {
    return { kind: "guest" };
  }
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error);
  }
  const principal = response.headers ? readPrincipalHeader(response.headers) : null;
  if (principal !== null && !signal?.aborted && shouldBind()) {
    studentPrincipalGuard.bind(principal, sessionEventId);
  }
  return { kind: "session", session: data, principal };
}

export async function loginWithPassword(body: LoginRequest): Promise<LoginResponse> {
  const client = createUnboundApiClient();
  const { data, error, response } = await client.POST("/api/v1/auth/login", { body });
  if (!response.ok || !data) {
    throw toApiStatusError(response.status, error);
  }
  return data;
}

export async function changeAccountPassword(body: ChangePasswordRequest): Promise<void> {
  const client = createBrowserApiClient();
  const { error, response } = await client.POST("/api/v1/auth/change-password", { body });
  if (!response.ok) {
    throw toApiStatusError(response.status, error);
  }
}

export async function logoutSession(): Promise<void> {
  const client = createUnboundApiClient();
  const { error, response } = await client.POST("/api/v1/auth/logout");
  if (!response.ok && response.status !== 401) {
    throw toApiStatusError(response.status, error);
  }
  studentPrincipalGuard.reset();
  notifyStudentSessionLoggedOut();
  try {
    await clearAllAttemptDrafts();
  } catch {
    // Best-effort draft cleanup on explicit logout (AC-24).
  }
}

export async function refreshSession(): Promise<void> {
  const client = createUnboundApiClient();
  const { error, response } = await client.POST("/api/v1/auth/refresh");
  if (!response.ok) {
    throw toApiStatusError(response.status, error);
  }
}

export async function clearSessionBestEffort(): Promise<void> {
  try {
    const client = createUnboundApiClient();
    await client.POST("/api/v1/auth/logout");
  } catch {
    // Best-effort cookie clear before redirecting to login.
  }
}
