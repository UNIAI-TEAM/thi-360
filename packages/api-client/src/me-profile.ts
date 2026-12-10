import type { ApiClient, ApiError, components, FieldError } from "./index";

export const PROFILE_QUERY_KEY = ["profile", "me"] as const;
export const PROFILE_FULL_NAME_MAX = 200;
export const PROFILE_PHONE_PATTERN = /^0\d{9}$/;
export const AVATAR_MAX_BYTES = 5 * 1024 * 1024;
export const AVATAR_ACCEPT = "image/jpeg,image/png,image/webp";

export type ProfileResponse = components["schemas"]["ProfileResponse"];
export type ProfileUpdateRequest = components["schemas"]["ProfileUpdateRequest"];
export type AvatarErrorCode = "TOO_LARGE" | "INVALID_IMAGE" | "DIMENSIONS_EXCEEDED" | "generic";

export class ProfileHttpError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors: FieldError[];
  readonly traceId?: string;

  constructor(
    status: number,
    message = "",
    options: { code?: string; fieldErrors?: FieldError[]; traceId?: string } = {},
  ) {
    super(message || `Profile request failed (HTTP ${status})`);
    this.name = "ProfileHttpError";
    this.status = status;
    this.code = options.code ?? "INTERNAL_ERROR";
    this.fieldErrors = options.fieldErrors ?? [];
    this.traceId = options.traceId;
  }
}

function toProfileHttpError(status: number, error: unknown): ProfileHttpError {
  const apiError = typeof error === "object" && error !== null ? (error as Partial<ApiError>) : undefined;
  return new ProfileHttpError(status, apiError?.message ?? "", {
    code: apiError?.code,
    fieldErrors: Array.isArray(apiError?.fieldErrors) ? apiError.fieldErrors : [],
    traceId: apiError?.traceId,
  });
}

export interface ProfileErrorDetail {
  status: number;
  code?: string;
  fieldErrors: FieldError[];
}

export function readProfileError(error: unknown): ProfileErrorDetail | null {
  if (typeof error !== "object" || error === null || !("status" in error)) return null;
  const candidate = error as { status?: unknown; code?: unknown; fieldErrors?: unknown };
  if (typeof candidate.status !== "number") return null;
  return {
    status: candidate.status,
    code: typeof candidate.code === "string" ? candidate.code : undefined,
    fieldErrors: Array.isArray(candidate.fieldErrors) ? (candidate.fieldErrors as FieldError[]) : [],
  };
}

export function classifyAvatarError(error: unknown): AvatarErrorCode {
  const detail = readProfileError(error);
  if (!detail) return "generic";
  if (detail.status === 413 || detail.code === "AVATAR_TOO_LARGE") return "TOO_LARGE";
  if (detail.code === "AVATAR_DIMENSIONS_EXCEEDED") return "DIMENSIONS_EXCEEDED";
  if (detail.code === "AVATAR_INVALID_IMAGE") return "INVALID_IMAGE";
  return "generic";
}

/** Che email theo cùng quy ước với màn hỗ trợ (`SupportDisplay.maskEmail`). */
export function maskProfileEmail(email: string | null | undefined): string | null {
  if (!email) return null;
  const trimmed = email.trim();
  const at = trimmed.indexOf("@");
  if (at <= 0 || at === trimmed.length - 1) return null;
  const local = trimmed.slice(0, at);
  const domain = trimmed.slice(at + 1);
  if (local.length <= 1) return `*@${domain}`;
  if (local.length === 2) return `${local[0]}*@${domain}`;
  const keep = local.length <= 4 ? 1 : 2;
  return `${local.slice(0, keep)}***@${domain}`;
}

export async function getMyProfile(client: ApiClient): Promise<ProfileResponse> {
  const { data, error, response } = await client.GET("/api/v1/me/profile");
  if (!response.ok || !data) {
    throw toProfileHttpError(response.status, error);
  }
  return data;
}

export async function updateMyProfile(client: ApiClient, body: ProfileUpdateRequest): Promise<ProfileResponse> {
  const { data, error, response } = await client.PATCH("/api/v1/me/profile", { body });
  if (!response.ok || !data) {
    throw toProfileHttpError(response.status, error);
  }
  return data;
}

export async function uploadMyAvatar(client: ApiClient, file: File): Promise<ProfileResponse> {
  const { data, error, response } = await client.PUT("/api/v1/me/avatar", {
    body: { file: file as unknown as string },
    bodySerializer: () => {
      const formData = new FormData();
      formData.append("file", file);
      return formData;
    },
  });
  if (!response.ok || !data) {
    throw toProfileHttpError(response.status, error);
  }
  return data;
}

export async function removeMyAvatar(client: ApiClient): Promise<void> {
  const { error, response } = await client.DELETE("/api/v1/me/avatar");
  if (!response.ok) {
    throw toProfileHttpError(response.status, error);
  }
}
