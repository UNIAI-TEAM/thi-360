import {
  getMyProfile,
  PROFILE_QUERY_KEY,
  type ProfileResponse,
  type ProfileUpdateRequest,
  removeMyAvatar,
  updateMyProfile,
  uploadMyAvatar,
} from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";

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

export async function removeAvatar(): Promise<void> {
  return removeMyAvatar(createBrowserApiClient());
}
