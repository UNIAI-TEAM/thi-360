import { formatScoreValue } from "@/features/attempt-result/format";
import type { DecimalRange, IntRange, ProductDetail } from "./types";

/** Nhãn "Bài ôn" khi bài xây từ chế độ ôn tập (`buildMode = REVIEW`, BS 2). */
export const REVIEW_BUILD_MODE = "REVIEW";

/** Nhận diện sản phẩm bộ đề theo `productType` hoặc `format`. */
export function isBundleProduct(product: { productType?: string | null; format?: string | null }): boolean {
  return product.productType === "BUNDLE" || product.format === "BUNDLE";
}

/** Kiểm tra dữ liệu chi tiết sản phẩm đầy đủ từ phản hồi API (tránh payload rút gọn ở 409 gây TypeError). */
export function isFullProductDetail(value: unknown): value is ProductDetail {
  if (typeof value !== "object" || value === null) return false;
  const candidate = value as Record<string, unknown>;
  if (typeof candidate.code !== "string" || typeof candidate.name !== "string") return false;
  if (typeof candidate.listPrice !== "number" || !Number.isFinite(candidate.listPrice)) return false;
  if (typeof candidate.price !== "number" || !Number.isFinite(candidate.price)) return false;
  const examKind = candidate.examKind;
  if (typeof examKind !== "object" || examKind === null) return false;
  if (typeof (examKind as Record<string, unknown>).code !== "string") return false;
  if (typeof candidate.benefits !== "object" || candidate.benefits === null) return false;
  return true;
}

const VI_NUMBER = new Intl.NumberFormat("vi", { maximumFractionDigits: 2 });
const EN_NUMBER = new Intl.NumberFormat("en-GB", { maximumFractionDigits: 2 });

/** Định dạng số theo ngôn ngữ hiển thị (`vi` dùng dấu phẩy thập phân, `en` dùng dấu chấm). */
export function formatLocaleNumber(value: number, locale: string): string {
  return (locale.toLowerCase().startsWith("en") ? EN_NUMBER : VI_NUMBER).format(value);
}

/** "50" khi mọi đường như nhau, "48–50" khi các đường khác nhau (TM 10.1); `null` khi API không có giá trị. */
export function rangeText(range: IntRange | DecimalRange | null | undefined, locale?: string): string | null {
  if (!range) return null;
  const format = (n: number) => (locale ? formatLocaleNumber(n, locale) : String(n));
  return range.min === range.max ? format(range.min) : `${format(range.min)}–${format(range.max)}`;
}

/** Định dạng khoảng điểm (UNI-3077): tối đa 4 chữ số lẻ, bỏ số 0 thừa, đúng dấu thập phân theo ngôn ngữ. */
export function scoreRangeText(range: DecimalRange | null | undefined, locale: string): string | null {
  if (!range) return null;
  const minText = formatScoreValue(range.min, locale);
  return range.min === range.max ? minText : `${minText}–${formatScoreValue(range.max, locale)}`;
}

/** Mức giảm so với giá gốc, làm tròn phần trăm, tối thiểu 1; `null` khi không có khuyến mãi thật sự. */
export function discountPercent(listPrice: number, price: number): number | null {
  if (!(listPrice > price) || listPrice <= 0) return null;
  return Math.max(1, Math.round(((listPrice - price) / listPrice) * 100));
}
