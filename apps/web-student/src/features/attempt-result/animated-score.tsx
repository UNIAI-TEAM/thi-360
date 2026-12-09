"use client";

import { cn, prefersReducedMotion } from "@thi360/ui";
import { useEffect, useRef } from "react";
import { formatScoreValue } from "./format";

export const SCORE_COUNTUP_DURATION_MS = 550;

function countDecimals(value: number): number {
  if (!Number.isFinite(value) || Number.isInteger(value)) return 0;
  const text = String(value);
  const dot = text.indexOf(".");
  return dot === -1 ? 0 : Math.min(2, text.length - dot - 1);
}

function easeOutCubic(t: number): number {
  return 1 - (1 - t) ** 3;
}

/**
 * Số điểm tổng trên màn kết quả: đếm lên một lần duy nhất trong ≤ 600 ms (`ease-out`) khi mở màn
 * (docs/specs/2026-12-09-chuyen-dong.md mục 3). Nội dung DOM luôn là điểm cuối để tránh xô bố cục,
 * đọc màn hình chính xác và không chạy lại khi dựng lại; tắt hoàn toàn dưới `prefers-reduced-motion: reduce`.
 */
export function AnimatedScore({
  score,
  locale,
  className,
}: {
  score: number;
  locale: string;
  className?: string;
}) {
  const ref = useRef<HTMLSpanElement | null>(null);
  const playedRef = useRef(false);
  const finalText = formatScoreValue(score, locale);

  useEffect(() => {
    const el = ref.current;
    if (!el || playedRef.current) return;

    if (!Number.isFinite(score) || score <= 0) {
      playedRef.current = true;
      return;
    }
    if (
      typeof window === "undefined" ||
      typeof window.requestAnimationFrame !== "function" ||
      prefersReducedMotion()
    ) {
      playedRef.current = true;
      return;
    }

    const decimals = countDecimals(score);
    const scale = 10 ** decimals;
    let rafId = 0;
    let startTime: number | null = null;

    el.dataset.counting = "true";
    el.dataset.scoreFrame = formatScoreValue(0, locale);

    const step = (now: number) => {
      if (startTime === null) startTime = now;
      const elapsed = now - startTime;
      const progress = Math.min(1, Math.max(0, elapsed / SCORE_COUNTUP_DURATION_MS));
      if (progress >= 1) {
        playedRef.current = true;
        delete el.dataset.counting;
        delete el.dataset.scoreFrame;
        return;
      }
      const raw = score * easeOutCubic(progress);
      const rounded = Math.round(raw * scale) / scale;
      el.dataset.scoreFrame = formatScoreValue(rounded, locale);
      rafId = window.requestAnimationFrame(step);
    };

    rafId = window.requestAnimationFrame(step);
    return () => {
      if (rafId) window.cancelAnimationFrame(rafId);
      delete el.dataset.counting;
      delete el.dataset.scoreFrame;
    };
  }, [score, locale]);

  return (
    <span ref={ref} className={cn("student-score-countup", className)}>
      <span className="student-score-final">{finalText}</span>
    </span>
  );
}
