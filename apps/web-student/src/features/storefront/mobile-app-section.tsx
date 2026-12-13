import { cn } from "@thi360/ui";
import { BarChart3, Bell, Smartphone } from "lucide-react";
import { useTranslations } from "next-intl";
import { AppStoreBadges } from "@/components/app-store-badges";
import landingStyles from "./landing-sections.module.css";
import styles from "./mobile-app-section.module.css";

const highlights = [
  { key: "practice", Icon: Smartphone },
  { key: "analysis", Icon: BarChart3 },
  { key: "notifications", Icon: Bell },
] as const;

export function MobileAppSection() {
  const t = useTranslations("landing.mobileApp");

  return (
    <section
      id="app"
      aria-labelledby="mobile-app-title"
      className={cn(landingStyles.band, landingStyles.surface)}
    >
      <div className={cn(landingStyles.wrap, styles.grid)}>
        <div className={styles.copy}>
          <p className={styles.eyebrow}>{t("eyebrow")}</p>
          <h2 id="mobile-app-title" className={landingStyles.heading}>
            {t("title")}
          </h2>
          <p className={styles.lead}>{t("description")}</p>

          <ul className={styles.highlights}>
            {highlights.map(({ key, Icon }) => (
              <li key={key} className={styles.highlightItem}>
                <span className={styles.iconBox} aria-hidden="true">
                  <Icon className="size-5" />
                </span>
                <div className={styles.highlightText}>
                  <h3>{t(`items.${key}.title`)}</h3>
                  <p>{t(`items.${key}.description`)}</p>
                </div>
              </li>
            ))}
          </ul>

          <AppStoreBadges size="md" className={styles.badges} />
        </div>

        <div className={styles.visual}>
          <div className={styles.glow} aria-hidden="true" />
          <figure className={styles.phoneFrame}>
            <div className={styles.phoneSpeaker} aria-hidden="true" />
            <div className={styles.phoneScreen}>
              {/* eslint-disable-next-line @next/next/no-img-element -- static compressed real app screenshot matched to light theme */}
              <img
                src="/app-preview-light.webp"
                alt={t("screenshotAlt")}
                width={540}
                height={1200}
                loading="lazy"
                decoding="async"
                data-theme-variant="light"
                className={cn(styles.screenImage, styles.screenLight)}
              />
              {/* eslint-disable-next-line @next/next/no-img-element -- static compressed real app screenshot matched to dark theme */}
              <img
                src="/app-preview-dark.webp"
                alt={t("screenshotAlt")}
                width={540}
                height={1200}
                loading="lazy"
                decoding="async"
                data-theme-variant="dark"
                className={cn(styles.screenImage, styles.screenDark)}
              />
            </div>
          </figure>
        </div>
      </div>
    </section>
  );
}
