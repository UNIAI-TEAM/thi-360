export type FrameShape = "rect" | "circle";

export interface FrameSpec {
  id: string;
  aspect: number;
  shape?: FrameShape;
  label: string;
  ratioLabel?: string;
  sizePx?: number;
  interactive?: boolean;
}

export const COVER_ASPECT = 16 / 9;
export const COVER_ASPECT_LABEL = "16:9";
export const AVATAR_ASPECT = 1;
export const AVATAR_ASPECT_LABEL = "1:1";

export const MAX_UPLOAD_BYTES = 20 * 1024 * 1024;
export const MAX_UPLOAD_MB = MAX_UPLOAD_BYTES / (1024 * 1024);
export const MAX_IMAGE_PIXELS = 50_000_000;

export const IMAGE_ACCEPTED_MIME_TYPES = ["image/jpeg", "image/png", "image/webp"] as const;
export const IMAGE_ACCEPT = IMAGE_ACCEPTED_MIME_TYPES.join(",");

export const OVERFLOW_EPSILON_PX = 1;
export const FOCUS_DECIMALS = 3;
export const KEY_STEP_FINE = 0.01;
export const KEY_STEP_COARSE = 0.1;

export const COVER_PREVIEW_ASPECTS = {
  storefront: 2.05,
  detail: 16 / 6,
  myExams: 16 / 9,
} as const;

export const AVATAR_PREVIEW_SIZES_PX = {
  profileCard: 112,
  header: 32,
} as const;
