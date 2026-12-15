import {
  type ApiError,
  type components,
  getMyProfile,
  PROFILE_QUERY_KEY,
  ProfileHttpError,
  type ProfileResponse,
  type ProfileUpdateRequest,
  removeMyAvatar,
  updateMyProfile,
  uploadMyAvatar,
} from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";

export type UpdateAvatarFocusRequest = components["schemas"]["UpdateAvatarFocusRequest"];
export { PROFILE_QUERY_KEY, type ProfileResponse, type ProfileUpdateRequest };

export async function loadProfile(): Promise<ProfileResponse> {
  return getMyProfile(createBrowserApiClient());
}

export async function updateProfile(body: ProfileUpdateRequest): Promise<ProfileResponse> {
  return updateMyProfile(createBrowserApiClient(), body);
}

export async function uploadAvatar(file: File): Promise<ProfileResponse> {
  return uploadMyAvatar(createBrowserApiClient(), file);
}

export async function updateAvatarFocus(body: UpdateAvatarFocusRequest): Promise<ProfileResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/me/avatar/focus", { body });
  if (!response.ok || !data) {
    const apiError = typeof error === "object" && error !== null ? (error as Partial<ApiError>) : undefined;
    throw new ProfileHttpError(response.status, apiError?.message ?? "", {
      code: apiError?.code,
      fieldErrors: Array.isArray(apiError?.fieldErrors) ? apiError.fieldErrors : [],
      traceId: apiError?.traceId,
    });
  }
  return data;
}

export async function removeAvatar(): Promise<void> {
  return removeMyAvatar(createBrowserApiClient());
}
