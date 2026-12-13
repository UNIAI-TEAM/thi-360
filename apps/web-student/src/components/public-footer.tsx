import { BrandWordmark, cn, focusRing } from "@thi360/ui";
import { BookOpenText, CircleHelp, FileBadge2, FileText, Info, Mail, MapPin, Phone } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { SITE_CONTACT } from "@/lib/contact";
import { coarseTextHitArea } from "@/lib/styles";
import { AppStoreBadges } from "./app-store-badges";
import styles from "./public-footer.module.css";

function MoitBadge({ href, label }: { href: string; label: string }) {
  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      className={cn("inline-flex items-center rounded-md select-none", focusRing)}
    >
      {/* eslint-disable-next-line @next/next/no-img-element -- badge tĩnh nhỏ của online.gov.vn, kích thước cố định */}
      <img src="/moit-da-thong-bao.png" alt={label} width={230} height={86} className="h-12 w-auto" loading="lazy" />
    </a>
  );
}

const TERMS_PATH = "/dieu-khoan-giao-dich-chung";
const PRIVACY_PATH = "/chinh-sach-bao-mat-thong-tin";

const infoLinks = [
  ["about", "/gioi-thieu", Info],
  ["purchaseGuide", "/huong-dan-mua-bai-thi", BookOpenText],
  ["faq", "/#faq", CircleHelp],
  ["exams", "/exams", FileText],
] as const;

// Thanh toán, đổi bài, hoàn tiền là các mục của Điều kiện giao dịch chung: link nhảy thẳng tới mục (neo `muc-<số mục>`).
const policies = [
  ["terms", TERMS_PATH],
  ["payment", `${TERMS_PATH}#muc-1-4`],
  ["exchange", `${TERMS_PATH}#muc-5`],
  ["refund", `${TERMS_PATH}#muc-6`],
  ["privacy", PRIVACY_PATH],
] as const;

export function PublicFooter({ variant = "default" }: { variant?: "default" | "landing" }) {
  const common = useTranslations("common");
  const t = useTranslations("footer");
  const landing = variant === "landing";

  return (
    <footer className={cn(styles.footer, landing && styles.landing)}>
      <div className={cn(styles.wrap, styles.columns)}>
        <div className={styles.company}>
          <Link href="/" className={styles.wordmark}>
            <BrandWordmark alt={common("appName")} tone="onDark" className="h-9" />
          </Link>
          <h3>{t("company.name")}</h3>
          <ul className={styles.addresses}>
            {(["taxId", "hanoiOffice", "hcmcOffice"] as const).map((key) => {
              const Icon = key === "taxId" ? FileBadge2 : MapPin;
              return <li key={key}>{!landing && <Icon aria-hidden />}{t(`company.${key}`)}</li>;
            })}
          </ul>
          <div className={styles.contacts}>
            <a href={`mailto:${SITE_CONTACT.email}`} className={coarseTextHitArea}>{!landing && <Mail aria-hidden />}{SITE_CONTACT.email}</a>
            <a href={`tel:${SITE_CONTACT.hotlineTel}`} className={coarseTextHitArea}>{!landing && <Phone aria-hidden />}{SITE_CONTACT.hotline}</a>
          </div>
        </div>
        <div>
          <h3>{t("info.title")}</h3>
          <ul>
            {infoLinks.map(([key, href, Icon]) => (
              <li key={key}><Link href={href}>{!landing && <Icon aria-hidden />}{t(`info.${key}`)}</Link></li>
            ))}
          </ul>
        </div>
        <div>
          <h3>{t("policies.title")}</h3>
          <ul>
            {policies.map(([key, href]) => <li key={key}><Link href={href}>{t(`policies.${key}`)}</Link></li>)}
          </ul>
          <MoitBadge href={SITE_CONTACT.moitRegistration} label={t("moitBadge.ariaLabel")} />
        </div>
        <div className={styles.support}>
          <h3>{t("support.title")}</h3>
          <p>{t("support.subtitle")}</p>
          {(["coursesContactLabel", "booksContactLabel"] as const).map((key) => (
            <p key={key}>{t(`support.${key}`)} <a href={`tel:${SITE_CONTACT.supportPhoneTel}`} className={coarseTextHitArea}>{SITE_CONTACT.supportPhone}</a></p>
          ))}
          <p>{t("support.hoursLabel")} {t("support.hoursValue")}</p>
          <div className={styles.appDownload}>
            <p className={styles.appTitle}>{t("app.title")}</p>
            <AppStoreBadges size="sm" />
          </div>
        </div>
      </div>
      <div className={styles.bottom}>
        <div className={cn(styles.wrap, styles.fine)}>
          <span>{t("bottom.copyright")}</span>
          <div>
            <Link href={TERMS_PATH}>{t("bottom.terms")}</Link>
            <Link href={PRIVACY_PATH}>{t("bottom.privacy")}</Link>
          </div>
        </div>
      </div>
    </footer>
  );
}
