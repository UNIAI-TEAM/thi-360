import type { UiLocale } from "../messages/ui-strings";

export const SCORE_MAX_FRACTION_DIGITS = 4;

const SCORE_FORMATTERS: Record<UiLocale, Intl.NumberFormat> = {
  vi: new Intl.NumberFormat("vi-VN", { maximumFractionDigits: SCORE_MAX_FRACTION_DIGITS }),
  en: new Intl.NumberFormat("en-US", { maximumFractionDigits: SCORE_MAX_FRACTION_DIGITS }),
};

/** Làm tròn nửa lên (half away from zero) tới tối đa 4 chữ số thập phân, khử `-0`. */
export function roundScoreValue(value: number): number {
  if (!Number.isFinite(value)) return value;
  const sign = value < 0 ? -1 : 1;
  const abs = Math.abs(value);
  const factor = 10 ** SCORE_MAX_FRACTION_DIGITS;
  const scaled = Number(`${abs}e${SCORE_MAX_FRACTION_DIGITS}`);
  const rounded = Number.isFinite(scaled)
    ? Math.round(scaled) / factor
    : Math.round(abs * factor) / factor;
  const result = sign * rounded;
  return result === 0 ? 0 : result;
}

/** Hiển thị điểm chính xác tới tối đa 4 chữ số thập phân, bỏ số 0 thừa, theo dấu thập phân của ngôn ngữ đang dùng. */
export function formatScore(value: number, locale: UiLocale): string {
  return SCORE_FORMATTERS[locale].format(roundScoreValue(value));
}
