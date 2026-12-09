/**
 * Hằng và hàm đọc token chuyển động từ `packages/ui/src/styles/tokens.css` cho Web Animations API
 * và chuyển động JS (`useListFlip`, kéo thả ghép đôi, thu gọn tệp đính kèm…) để không rải số trong thành phần.
 */
export const MOTION_DURATION_FAST_MS = 150;
export const MOTION_DURATION_SPRING_SMOOTH_MS = 500;
export const MOTION_EASE_OUT_FALLBACK = "cubic-bezier(0.22, 1, 0.36, 1)";

export function readCssToken(name: string, fallback: string): string {
  if (typeof window === "undefined" || typeof document === "undefined") return fallback;
  const value = window.getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return value || fallback;
}

export function readCssDurationMs(name: string, fallbackMs: number): number {
  const raw = readCssToken(name, "");
  if (!raw) return fallbackMs;
  if (raw.endsWith("ms")) {
    const parsed = Number.parseFloat(raw);
    return Number.isFinite(parsed) && parsed > 0 ? parsed : fallbackMs;
  }
  if (raw.endsWith("s")) {
    const parsed = Number.parseFloat(raw);
    return Number.isFinite(parsed) && parsed > 0 ? parsed * 1000 : fallbackMs;
  }
  return fallbackMs;
}
