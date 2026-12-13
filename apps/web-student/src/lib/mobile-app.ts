import type { Metadata } from "next";

/**
 * Cau hinh dung chung cho ung dung di dong Thi360 (App Store + Google Play).
 * Moi lien ket cua hang, app ID va quy tac an banner theo tuyen deu di qua day.
 */
export const MOBILE_APP = {
  iosAppId: "6845434387",
  appStoreUrl: "https://apps.apple.com/vn/app/thi360/id6845434387",
  googlePlayUrl: "https://play.google.com/store/apps/details?id=vn.unicom.thi360",
} as const;

/** Metadata de tat the meta Smart App Banner cua Safari tren cac tuyen bi chan. */
export const SUPPRESSED_IOS_APP_BANNER_METADATA = {
  itunes: null,
} as const satisfies Pick<Metadata, "itunes">;

export type MobileAppStorePlatform = "ios" | "android";

export const MOBILE_APP_BANNER_DISMISS_STORAGE_KEY = "thi360_mobile_app_banner_dismissed_until";
export const MOBILE_APP_BANNER_DISMISS_TTL_MS = 30 * 24 * 60 * 60 * 1000;

const ATTEMPT_PLAYER_PATH_RE = /^\/attempts\/[^/]+$/;

function normalizePathname(pathname: string | null | undefined): string {
  if (!pathname) return "/";
  const trimmed = pathname.trim();
  if (!trimmed || trimmed === "/") return "/";
  return trimmed.replace(/\/+$/, "") || "/";
}

/**
 * Khong hien banner mo app o man lam bai (/attempts/[id]), man chuan bi (/prepare/...),
 * va luong thanh toan / gio hang / quay lai VNPAY (/cart, /checkout...).
 */
export function isMobileAppBannerSuppressedRoute(pathname: string | null | undefined): boolean {
  const normalized = normalizePathname(pathname);
  if (ATTEMPT_PLAYER_PATH_RE.test(normalized)) return true;
  if (normalized === "/prepare" || normalized.startsWith("/prepare/")) return true;
  if (normalized === "/cart" || normalized.startsWith("/cart/")) return true;
  if (normalized === "/checkout" || normalized.startsWith("/checkout/")) return true;
  return false;
}

const IOS_THIRD_PARTY_BROWSER_RE = /CriOS|FxiOS|EdgiOS|OPiOS|DuckDuckGo|FBAN|FBAV|Instagram|Line\/|Zalo/i;
const IOS_DEVICE_RE = /iPhone|iPad|iPod/i;
const ANDROID_DEVICE_RE = /Android/i;
const OTHER_MOBILE_DEVICE_RE = /Mobile|IEMobile|Opera Mini|BlackBerry|webOS/i;

export type MobileBannerDetectionInput = {
  userAgent: string;
  platform?: string;
  maxTouchPoints?: number;
  isStandalone?: boolean;
};

/**
 * Xac dinh nen tang cua hang cho banner tu lam tren trinh duyet di dong:
 * - Tra ve `null` tren iOS Safari (dung Smart App Banner goc qua the meta `apple-itunes-app`),
 *   tren may tinh de ban, hoac khi dang chay o che do standalone.
 * - Tra ve `"android"` cho Android va trinh duyet di dong khac khong phai iOS.
 * - Tra ve `"ios"` cho trinh duyet thu ba tren iOS (Chrome/Firefox/Edge tren iOS khong hien Smart App Banner goc).
 */
export function detectCustomBannerPlatform({
  userAgent,
  platform = "",
  maxTouchPoints = 0,
  isStandalone = false,
}: MobileBannerDetectionInput): MobileAppStorePlatform | null {
  if (isStandalone || !userAgent) return null;

  const isIosDevice =
    IOS_DEVICE_RE.test(userAgent) || (platform === "MacIntel" && maxTouchPoints > 1);

  if (isIosDevice) {
    const isSafariEngine = /Safari/i.test(userAgent) && /AppleWebKit/i.test(userAgent);
    const isThirdPartyIosBrowser = IOS_THIRD_PARTY_BROWSER_RE.test(userAgent);
    if (isSafariEngine && !isThirdPartyIosBrowser) {
      return null;
    }
    return "ios";
  }

  if (ANDROID_DEVICE_RE.test(userAgent) || OTHER_MOBILE_DEVICE_RE.test(userAgent)) {
    return "android";
  }

  return null;
}

export function storeUrlForPlatform(platform: MobileAppStorePlatform): string {
  return platform === "ios" ? MOBILE_APP.appStoreUrl : MOBILE_APP.googlePlayUrl;
}
