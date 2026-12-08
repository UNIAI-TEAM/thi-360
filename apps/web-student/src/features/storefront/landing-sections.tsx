import { Button, cn, focusRing } from "@thi360/ui";
import { ArrowRight, Headset } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useId } from "react";
import { SITE_CONTACT } from "@/lib/contact";
import { CATALOG_ANCHOR_ID, EMPTY_CATALOG_QUERY, catalogSearch } from "./catalog-query";
import { PracticeHistory, PracticeSections, PracticeStructure } from "./landing-art/benefits";
import { ExamSheet } from "./landing-art/hero";
import { ChooseExam, PayForExam, ReviewScore, TakeExam } from "./landing-art/journey";
import { SceneList } from "./landing-art/scene-list";
import styles from "./landing-sections.module.css";
import { hasSupportContact, readSupportContact } from "./support";

/** Danh sách mã kỳ thi dự phòng theo nhóm danh mục hệ thống EXAM khi chưa tải được bộ lọc. */
export const DEFAULT_EXAM_KINDS = [
  "HSA",
  "QDA",
  "BCA",
  "VACT",
  "SPT",
  "SP2E",
  "THPTQG",
  "HSCA",
  "VSAT",
  "TSA",
] as const;

const benefits = [
  { key: "structure", Illustration: PracticeStructure },
  { key: "choose", Illustration: PracticeSections },
  { key: "results", Illustration: PracticeHistory },
] as const;

const steps = [
  { key: "choose", Illustration: ChooseExam },
  { key: "pay", Illustration: PayForExam },
  { key: "start", Illustration: TakeExam },
  { key: "result", Illustration: ReviewScore },
] as const;

const faqKeys = ["formats", "attempts", "otherAccount", "paidNoExam", "refund", "voucher"] as const;

function CatalogLink({ label }: { label: string }) {
  return (
    <Button asChild size="lg" className={styles.catalogLink}>
      <Link href={`#${CATALOG_ANCHOR_ID}`}>{label}<ArrowRight aria-hidden /></Link>
    </Button>
  );
}

export function HeroSection({ examKinds = DEFAULT_EXAM_KINDS }: { examKinds?: readonly string[] }) {
  const t = useTranslations("landing.hero");
  return (
    <section aria-labelledby="hero-title" className={styles.hero}>
      <div className={cn(styles.wrap, styles.heroGrid)}>
        <div className={styles.pitch}>
          <h1 id="hero-title">{t.rich("title", { em: (words) => <em>{words}</em> })}</h1>
          <p>{t("description")}</p>
          <CatalogLink label={t("cta")} />
          <ul className={styles.kinds} aria-label={t("kindsLabel")}>
            {examKinds.map((kind) => (
              <li key={kind}>
                <Link
                  href={`/${catalogSearch({ ...EMPTY_CATALOG_QUERY, kind })}#${CATALOG_ANCHOR_ID}`}
                  prefetch={false}
                  className={focusRing}
                >
                  {kind}
                </Link>
              </li>
            ))}
          </ul>
        </div>
        <ExamSheet />
      </div>
    </section>
  );
}

export function WhySection() {
  const t = useTranslations("landing.why");
  return (
    <section aria-labelledby="why-title" className={cn(styles.band, styles.surface)}>
      <div className={styles.wrap}>
        <h2 className={styles.heading} id="why-title">{t("title")}</h2>
        <SceneList className={styles.benefits}>
          {benefits.map(({ key, Illustration }) => (
            <li key={key}>
              <Illustration />
              <h3>{t(`items.${key}.title`)}</h3>
              <p>{t(`items.${key}.description`)}</p>
            </li>
          ))}
        </SceneList>
      </div>
    </section>
  );
}

export function StepsSection() {
  const t = useTranslations("landing.steps");
  return (
    <section aria-labelledby="steps-title" className={cn(styles.band, styles.surface)}>
      <div className={styles.wrap}>
        <div className={styles.titleLine}>
          <h2 className={styles.heading} id="steps-title">{t("title")}</h2>
          <CatalogLink label={t("cta")} />
        </div>
        <SceneList ordered className={styles.journey}>
          {steps.map(({ key, Illustration }, index) => (
            <li key={key} className={styles.station}>
              <Illustration />
              <div className={styles.stop} aria-hidden="true"><span>{String(index + 1).padStart(2, "0")}</span></div>
              <div className={styles.caption}>
                <h3>{t(`items.${key}.title`)}</h3>
                <p>{t(`items.${key}.description`)}</p>
              </div>
            </li>
          ))}
        </SceneList>
      </div>
    </section>
  );
}

export function FaqSection() {
  const t = useTranslations("landing.faq");
  return (
    <section id="faq" aria-labelledby="faq-title" className={cn(styles.band, styles.surface)}>
      <div className={cn(styles.wrap, styles.faqGrid)}>
        <div>
          <h2 className={styles.heading} id="faq-title">{t("title")}</h2>
          <p>{t("intro")}</p>
        </div>
        <div className={styles.questions}>
          {faqKeys.map((key, index) => (
            <details key={key} open={index < 2}>
              <summary className={focusRing}>
                {t(`items.${key}.question`)}
                <span className={styles.toggle} aria-hidden="true" />
              </summary>
              <div className={styles.answer}><p>{t(`items.${key}.answer`)}</p></div>
            </details>
          ))}
        </div>
      </div>
    </section>
  );
}

function SupportChatBubbles() {
  const id = useId();
  return (
    <svg viewBox="0 0 80 72" className={styles.supportArt} aria-hidden="true" focusable="false">
      <defs>
        <linearGradient id={id} x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stopColor="var(--color-primary-fill)" />
          <stop offset="100%" stopColor="var(--color-primary-fill-hover)" />
        </linearGradient>
      </defs>
      <path
        className={styles.supportBubbleBack}
        d="M34 24H62A10 10 0 0 1 72 34V48A10 10 0 0 1 64.5 57.7L68 65L57 58H34A10 10 0 0 1 24 48V34A10 10 0 0 1 34 24Z"
      />
      <path
        fill={`url(#${id})`}
        d="M18 8H48A12 12 0 0 1 60 20V36A12 12 0 0 1 48 48H24L11 56L15 47.6A12 12 0 0 1 6 36V20A12 12 0 0 1 18 8Z"
      />
      <circle cx="23" cy="28" r="3" fill="var(--color-on-primary)" />
      <circle cx="33" cy="28" r="3" fill="var(--color-on-primary)" />
      <circle cx="43" cy="28" r="3" fill="var(--color-on-primary)" />
    </svg>
  );
}

export function SupportSection() {
  const t = useTranslations("landing.support");
  const contact = readSupportContact();
  const configured = hasSupportContact(contact);
  const rows = [
    { key: "phone", value: contact.phone, href: `tel:${contact.phone}` },
    { key: "email", value: contact.email, href: `mailto:${contact.email}` },
    { key: "hours", value: contact.hours, href: null },
  ] as const;
  return (
    <section id="support" aria-labelledby="support-title" className={styles.support}>
      <div className={styles.wrap}>
        <div className={styles.supportCard}>
          <div className={styles.supportMain}>
            <div className={styles.supportLead}>
              <SupportChatBubbles />
              <div className={styles.supportCopy}>
                <h2 className={styles.supportTitle} id="support-title">{t("title")}</h2>
                <p>{t("description")}</p>
              </div>
            </div>
            <Button asChild size="lg" variant="primary" className={styles.contactButton}>
              <a href={SITE_CONTACT.supportFacebook} target="_blank" rel="noopener noreferrer"><Headset aria-hidden />{t("contact")}</a>
            </Button>
          </div>
          {configured && (
            <dl className={styles.contacts}>
              {rows.filter(({ value }) => value).map(({ key, value, href }) => (
                <div key={key}>
                  <dt>{t(`labels.${key}`)}</dt>
                  <dd>{href ? <a href={href} className={focusRing}>{value}</a> : value}</dd>
                </div>
              ))}
            </dl>
          )}
        </div>
      </div>
    </section>
  );
}
