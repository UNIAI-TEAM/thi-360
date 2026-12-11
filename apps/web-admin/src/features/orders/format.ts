import {
  formatDateTime,
  isValidIsoDate,
  parseIsoDate,
  vnDateNextDayStartToIso,
  vnDateStartToIso,
} from "@thi360/ui";
import { normalizeUiLocale } from "@thi360/web-kit/preferences";

export { vnDateNextDayStartToIso, vnDateStartToIso };

export function parseDigits(raw: string): number | null {
  const digits = raw.replace(/\D+/g, "");
  if (!digits) return null;
  const parsed = Number(digits);
  if (!Number.isSafeInteger(parsed)) return null;
  return parsed;
}

export function formatNumber(value: number, locale = "vi"): string {
  const isEn = normalizeUiLocale(locale) === "en";
  return new Intl.NumberFormat(isEn ? "en-GB" : "vi-VN").format(value);
}

export function formatVnd(amount: number | null | undefined, locale = "vi"): string {
  const isEn = normalizeUiLocale(locale) === "en";
  if (amount == null || !Number.isFinite(amount)) return isEn ? "0 VND" : "0 \u0111";
  const bcp47 = isEn ? "en-GB" : "vi-VN";
  const suffix = isEn ? " VND" : " \u0111";
  return `${new Intl.NumberFormat(bcp47).format(Math.trunc(amount))}${suffix}`;
}

export function isValidVnCalendarDate(dateStr: string): boolean {
  return isValidIsoDate(dateStr);
}

export function safeDecodeCode(raw: string): string {
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

export function parseAllowedSort(
  raw: string | null | undefined,
  allowedFields: ReadonlySet<string>,
  fallback: string,
): string {
  if (!raw) return fallback;
  const trimmed = raw.trim();
  if (!trimmed) return fallback;
  const parts = trimmed.split(",", -1);
  if (parts.length > 2) return fallback;
  const field = parts[0]?.trim() ?? "";
  if (!field || !allowedFields.has(field)) return fallback;
  if (parts.length === 1 || !parts[1]?.trim()) {
    return `${field},asc`;
  }
  const dir = parts[1].trim().toLowerCase();
  if (dir !== "asc" && dir !== "desc") return fallback;
  return `${field},${dir}`;
}

export function formatVnpayPayDate(raw: string | null | undefined): string {
  if (!raw) return "";
  const trimmed = raw.trim();
  const compact = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})$/.exec(trimmed);
  if (compact) {
    const [, yyyy, mm, dd, hh, mi, ss] = compact;
    const cal = parseIsoDate(`${yyyy}-${mm}-${dd}`);
    const hour = Number(hh);
    const minute = Number(mi);
    const second = Number(ss);
    if (!cal || hour > 23 || minute > 59 || second > 59) return trimmed;
    const iso = `${yyyy}-${mm}-${dd}T${hh}:${mi}:${ss}+07:00`;
    return formatDateTime(iso) || trimmed;
  }
  return formatDateTime(trimmed) || trimmed;
}

export function formatAttemptSeq(seq: number): string {
  return String(seq).padStart(2, "0");
}
