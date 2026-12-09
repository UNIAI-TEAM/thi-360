"use client";

import { useSyncExternalStore } from "react";

const REDUCED_MOTION_QUERY = "(prefers-reduced-motion: reduce)";

/**
 * Kiểm tra một lần xem người dùng có bật giảm chuyển động hay không (an toàn SSR và jsdom).
 * Dùng trong các handler / hiệu ứng ngắn chạy bằng Web Animations API hoặc `scrollIntoView`.
 */
export function prefersReducedMotion(): boolean {
  if (typeof window === "undefined" || typeof window.matchMedia !== "function") return false;
  return Boolean(window.matchMedia(REDUCED_MOTION_QUERY)?.matches);
}

function subscribe(onChange: () => void) {
  if (typeof window === "undefined" || typeof window.matchMedia !== "function") return () => {};
  const media = window.matchMedia(REDUCED_MOTION_QUERY);
  if (!media || typeof media.addEventListener !== "function") return () => {};
  media.addEventListener("change", onChange);
  return () => media.removeEventListener("change", onChange);
}

/**
 * Người dùng có bật giảm chuyển động hay không, tự cập nhật khi thiết lập đổi. Dùng cho chuyển động đặt bằng JS
 * (như FLIP, `@dnd-kit/sortable`), nơi biến thể `motion-reduce:` của Tailwind không áp được. Khi dựng ở máy chủ
 * coi như không giảm.
 */
export function usePrefersReducedMotion(): boolean {
  return useSyncExternalStore(subscribe, prefersReducedMotion, () => false);
}
