import { BrandWordmark, cn, focusRing } from "@thi360/ui";
import {
  BookOpen,
  BookOpenText,
  FileBadge2,
  Files,
  FileText,
  Mail,
  MapPin,
  Newspaper,
  Phone,
} from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { SITE_CONTACT } from "@/lib/contact";
import { coarseTextHitArea } from "@/lib/styles";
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

const categories = [
  ["courses", "/#exams", BookOpenText],
  ["exams", "/#exams", FileText],
  ["news", "/#faq", Newspaper],
  ["books", "/#exams", BookOpen],
  ["documents", "/#exams", Files],
] as const;

const policies = [
  ["terms", "/dieu-khoan-giao-dich-chung"],
  ["privacy", "/chinh-sach-bao-mat-thong-tin"],
  ["shipping", "/dieu-khoan-giao-dich-chung#delivery"],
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
            <BrandWordmark alt={common("appName")} className="h-9 [[data-theme='dark']_&]:bg-transparent [[data-theme='dark']_&]:p-0" />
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
          <h3>{t("categories.title")}</h3>
          <ul>
            {categories.map(([key, href, Icon]) => (
              <li key={key}><Link href={href}>{!landing && <Icon aria-hidden />}{t(`categories.${key}`)}</Link></li>
            ))}
          </ul>
        </div>
        <div>
          <h3>{t("support.title")}</h3>
          <p>{t("support.subtitle")}</p>
          {(["coursesContactLabel", "booksContactLabel"] as const).map((key) => (
            <p key={key}>{t(`support.${key}`)} <a href={`tel:${SITE_CONTACT.supportPhoneTel}`} className={coarseTextHitArea}>{SITE_CONTACT.supportPhone}</a></p>
          ))}
          <p>{t("support.hoursLabel")} {t("support.hoursValue")}</p>
        </div>
        <div>
          <h3>{t("policies.title")}</h3>
          <ul>
            {policies.map(([key, href]) => <li key={key}><Link href={href}>{t(`policies.${key}`)}</Link></li>)}
          </ul>
          <MoitBadge href={SITE_CONTACT.moitRegistration} label={t("moitBadge.ariaLabel")} />
        </div>
      </div>
      <div className={styles.bottom}>
        <div className={cn(styles.wrap, styles.fine)}>
          <span>{t("bottom.copyright")}</span>
          <div>
            <Link href={policies[0][1]}>{t("bottom.terms")}</Link>
            <Link href={policies[1][1]}>{t("bottom.privacy")}</Link>
          </div>
        </div>
      </div>
    </footer>
  );
}
