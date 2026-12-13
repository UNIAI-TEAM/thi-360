import { cn, focusRing } from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { MOBILE_APP } from "@/lib/mobile-app";
import styles from "./app-store-badges.module.css";

const BADGE_ASSETS = {
  vi: {
    appStore: "/badges/app-store-vi.svg",
    googlePlay: "/badges/google-play-vi.svg",
  },
  en: {
    appStore: "/badges/app-store-en.svg",
    googlePlay: "/badges/google-play-en.svg",
  },
} as const;

function resolveBadgeLocale(locale: string): "vi" | "en" {
  return locale.toLowerCase().startsWith("en") ? "en" : "vi";
}

export function AppStoreBadges({
  size = "md",
  className,
}: {
  size?: "sm" | "md";
  className?: string;
}) {
  const locale = resolveBadgeLocale(useLocale());
  const t = useTranslations("mobileApp.badges");
  const assets = BADGE_ASSETS[locale];

  return (
    <div
      className={cn(styles.group, size === "sm" ? styles.sm : styles.md, className)}
      role="group"
      aria-label={t("groupLabel")}
    >
      <a
        href={MOBILE_APP.appStoreUrl}
        target="_blank"
        rel="noopener noreferrer"
        className={cn(styles.link, focusRing)}
      >
        {/* eslint-disable-next-line @next/next/no-img-element -- static official store badge SVG with fixed dimensions */}
        <img
          src={assets.appStore}
          alt={t("appStoreAlt")}
          width={120}
          height={40}
          loading="lazy"
          decoding="async"
          className={styles.image}
        />
      </a>
      <a
        href={MOBILE_APP.googlePlayUrl}
        target="_blank"
        rel="noopener noreferrer"
        className={cn(styles.link, focusRing)}
      >
        {/* eslint-disable-next-line @next/next/no-img-element -- static official store badge SVG with fixed dimensions */}
        <img
          src={assets.googlePlay}
          alt={t("googlePlayAlt")}
          width={135}
          height={40}
          loading="lazy"
          decoding="async"
          className={styles.image}
        />
      </a>
    </div>
  );
}
