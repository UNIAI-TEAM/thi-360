import { UUID_RE } from "@/lib/audit-labels";

export interface SupportGroupNameRef {
  nameVi?: string | null;
  nameEn?: string | null;
  queueNameVi?: string | null;
  queueNameEn?: string | null;
  groupNameVi?: string | null;
  groupNameEn?: string | null;
}

function cleanName(value: string | null | undefined): string | null {
  const trimmed = value?.trim();
  if (!trimmed || UUID_RE.test(trimmed)) {
    return null;
  }
  return trimmed;
}

function extractNames(ref: SupportGroupNameRef | null | undefined): {
  vi: string | null;
  en: string | null;
} {
  if (!ref) {
    return { vi: null, en: null };
  }
  const vi = cleanName(ref.nameVi) ?? cleanName(ref.queueNameVi) ?? cleanName(ref.groupNameVi);
  const en = cleanName(ref.nameEn) ?? cleanName(ref.queueNameEn) ?? cleanName(ref.groupNameEn);
  return { vi, en };
}

function isEnglishLocale(locale: string | null | undefined): boolean {
  return Boolean(locale?.trim().toLowerCase().startsWith("en"));
}

export function groupLabel(
  ref: SupportGroupNameRef | null | undefined,
  locale: string | null | undefined,
  fallback = "",
): string {
  const { vi, en } = extractNames(ref);
  if (isEnglishLocale(locale)) {
    return en ?? vi ?? fallback;
  }
  return vi ?? en ?? fallback;
}

export function groupSecondaryLabel(
  ref: SupportGroupNameRef | null | undefined,
  locale: string | null | undefined,
): string | null {
  const { vi, en } = extractNames(ref);
  const primary = isEnglishLocale(locale) ? (en ?? vi) : (vi ?? en);
  const secondary = isEnglishLocale(locale) ? vi : en;
  if (!secondary || secondary === primary) {
    return null;
  }
  return secondary;
}

export function groupSearchText(ref: SupportGroupNameRef | null | undefined): string {
  const { vi, en } = extractNames(ref);
  return [vi, en].filter(Boolean).join(" ");
}
