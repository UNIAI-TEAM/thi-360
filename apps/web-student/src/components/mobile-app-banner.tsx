"use client";

import { BrandLogo, Button, cn, focusRing } from "@thi360/ui";
import { X } from "lucide-react";
import { useTranslations } from "next-intl";
import { usePathname } from "next/navigation";
import { useEffect, useSyncExternalStore } from "react";
import {
  detectCustomBannerPlatform,
  isMobileAppBannerSuppressedRoute,
  MOBILE_APP_BANNER_DISMISS_STORAGE_KEY,
  MOBILE_APP_BANNER_DISMISS_TTL_MS,
  storeUrlForPlatform,
  type MobileAppStorePlatform,
} from "@/lib/mobile-app";
import styles from "./mobile-app-banner.module.css";

const NARROW_VIEWPORT_QUERY = "(max-width: 47.99rem)";
const STANDALONE_DISPLAY_QUERY = "(display-mode: standalone)";

const bannerListeners = new Set<() => void>();

function notifyBannerListeners(): void {
  for (const listener of bannerListeners) {
    listener();
  }
}

function isDismissedInStorage(now: number): boolean {
  try {
    const raw = window.localStorage.getItem(MOBILE_APP_BANNER_DISMISS_STORAGE_KEY);
    if (!raw) return false;
    const until = Number.parseInt(raw, 10);
    return Number.isFinite(until) && until > now;
  } catch {
    return false;
  }
}

let sessionDismissed = false;

function saveDismissalToStorage(now: number): void {
  sessionDismissed = true;
  try {
    window.localStorage.setItem(
      MOBILE_APP_BANNER_DISMISS_STORAGE_KEY,
      String(now + MOBILE_APP_BANNER_DISMISS_TTL_MS),
    );
  } catch {
    // Storage unavailable (private browsing / quota) — sessionDismissed still hides the banner for this tab.
  }
  notifyBannerListeners();
}

function isStandaloneMode(): boolean {
  const nav = window.navigator as Navigator & { standalone?: boolean };
  if (nav.standalone === true) return true;
  return typeof window.matchMedia === "function" && window.matchMedia(STANDALONE_DISPLAY_QUERY).matches;
}

function getClientBannerPlatform(): MobileAppStorePlatform | null {
  if (typeof window === "undefined") return null;
  if (sessionDismissed || isDismissedInStorage(Date.now())) return null;
  if (typeof window.matchMedia !== "function" || !window.matchMedia(NARROW_VIEWPORT_QUERY).matches) {
    return null;
  }
  return detectCustomBannerPlatform({
    userAgent: window.navigator.userAgent,
    platform: window.navigator.platform,
    maxTouchPoints: window.navigator.maxTouchPoints,
    isStandalone: isStandaloneMode(),
  });
}

function getServerBannerPlatform(): MobileAppStorePlatform | null {
  return null;
}

function subscribeBannerStore(onStoreChange: () => void): () => void {
  bannerListeners.add(onStoreChange);
  const mql =
    typeof window !== "undefined" && typeof window.matchMedia === "function"
      ? window.matchMedia(NARROW_VIEWPORT_QUERY)
      : null;

  const onStorage = (event: StorageEvent) => {
    if (!event.key || event.key === MOBILE_APP_BANNER_DISMISS_STORAGE_KEY) {
      onStoreChange();
    }
  };

  if (mql) {
    if (typeof mql.addEventListener === "function") {
      mql.addEventListener("change", onStoreChange);
    } else {
      mql.addListener(onStoreChange);
    }
  }
  window.addEventListener("storage", onStorage);

  return () => {
    bannerListeners.delete(onStoreChange);
    window.removeEventListener("storage", onStorage);
    if (mql) {
      if (typeof mql.removeEventListener === "function") {
        mql.removeEventListener("change", onStoreChange);
      } else {
        mql.removeListener(onStoreChange);
      }
    }
  };
}

/** @internal Reset in-memory session dismissal between unit tests. */
export function resetMobileAppBannerSessionForTest(): void {
  sessionDismissed = false;
}

export function MobileAppBanner() {
  const pathname = usePathname();
  const t = useTranslations("mobileApp.banner");
  const suppressedRoute = isMobileAppBannerSuppressedRoute(pathname);
  const detectedPlatform = useSyncExternalStore(
    subscribeBannerStore,
    getClientBannerPlatform,
    getServerBannerPlatform,
  );
  const platform = suppressedRoute ? null : detectedPlatform;
  const visible = platform !== null;

  useEffect(() => {
    const root = document.documentElement;
    if (visible) {
      root.dataset.mobileAppBanner = "visible";
    } else {
      delete root.dataset.mobileAppBanner;
    }
    return () => {
      delete root.dataset.mobileAppBanner;
    };
  }, [visible]);

  if (!platform) {
    return null;
  }

  const storeUrl = storeUrlForPlatform(platform);

  function handleDismiss() {
    saveDismissalToStorage(Date.now());
  }

  return (
    <aside
      aria-label={t("regionLabel")}
      data-testid="mobile-app-banner"
      data-platform={platform}
      className={styles.banner}
    >
      <div className={styles.inner}>
        <button
          type="button"
          onClick={handleDismiss}
          aria-label={t("dismiss")}
          className={cn(styles.close, focusRing)}
        >
          <X aria-hidden className="size-4.5" />
        </button>

        <div className={styles.identity}>
          <span className={styles.logoFrame} aria-hidden="true">
            <BrandLogo className="size-7" />
          </span>
          <div className={styles.copy}>
            <p className={styles.title}>{t("title")}</p>
            <p className={styles.subtitle}>
              {t(platform === "ios" ? "subtitleIos" : "subtitleAndroid")}
            </p>
          </div>
        </div>

        <Button asChild size="sm" className={styles.cta}>
          <a href={storeUrl} target="_blank" rel="noopener noreferrer">
            {t("open")}
          </a>
        </Button>
      </div>
    </aside>
  );
}
