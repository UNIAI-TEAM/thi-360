import { FOCUS_DECIMALS, KEY_STEP_FINE, OVERFLOW_EPSILON_PX } from "./constants";

export interface FocusPoint {
  x: number;
  y: number;
}

export interface Size2D {
  width: number;
  height: number;
}

export interface Overflow2D {
  dx: number;
  dy: number;
}

export interface Delta2D {
  dx: number;
  dy: number;
}

export type FocusAxis = "x" | "y";
export type ArrowKey = "ArrowLeft" | "ArrowRight" | "ArrowUp" | "ArrowDown";

export const DEFAULT_FOCUS_POINT: Readonly<FocusPoint> = { x: 0.5, y: 0.5 };

const ROUND_FACTOR = 10 ** FOCUS_DECIMALS;

export function clampFocus(value: number): number {
  return Math.min(1, Math.max(0, value));
}

export function roundFocusValue(value: number): number {
  return Math.round(clampFocus(value) * ROUND_FACTOR) / ROUND_FACTOR + 0;
}

export function roundFocus(point: FocusPoint): FocusPoint {
  return {
    x: roundFocusValue(point.x),
    y: roundFocusValue(point.y),
  };
}

export function normalizeFocus(point: FocusPoint | null | undefined): FocusPoint {
  if (!point) return { ...DEFAULT_FOCUS_POINT };
  return {
    x: Number.isFinite(point.x) ? clampFocus(point.x) : DEFAULT_FOCUS_POINT.x,
    y: Number.isFinite(point.y) ? clampFocus(point.y) : DEFAULT_FOCUS_POINT.y,
  };
}

export function focusToObjectPosition(point: FocusPoint | null | undefined): string {
  const normalized = normalizeFocus(point);
  const xPct = Number((normalized.x * 100).toFixed(FOCUS_DECIMALS));
  const yPct = Number((normalized.y * 100).toFixed(FOCUS_DECIMALS));
  return `${xPct}% ${yPct}%`;
}

export function overflow(img: Size2D, frame: Size2D): Overflow2D {
  if (img.width <= 0 || img.height <= 0 || frame.width <= 0 || frame.height <= 0) {
    return { dx: 0, dy: 0 };
  }
  const scale = Math.max(frame.width / img.width, frame.height / img.height);
  const dx = img.width * scale - frame.width;
  const dy = img.height * scale - frame.height;
  return {
    dx: dx < OVERFLOW_EPSILON_PX ? 0 : dx,
    dy: dy < OVERFLOW_EPSILON_PX ? 0 : dy,
  };
}

export function drag(point: FocusPoint, delta: Delta2D, d: Overflow2D): FocusPoint {
  return {
    x: d.dx > 0 ? clampFocus(point.x - delta.dx / d.dx) : point.x,
    y: d.dy > 0 ? clampFocus(point.y - delta.dy / d.dy) : point.y,
  };
}

export function sliderKeyStep(value: number, key: string): number | null {
  switch (key) {
    case "ArrowRight":
    case "ArrowUp":
      return clampFocus(value + KEY_STEP_FINE);
    case "ArrowLeft":
    case "ArrowDown":
      return clampFocus(value - KEY_STEP_FINE);
    case "PageUp":
      return clampFocus(value + 0.1);
    case "PageDown":
      return clampFocus(value - 0.1);
    case "Home":
      return 0;
    case "End":
      return 1;
    default:
      return null;
  }
}

export function keyStep(
  point: FocusPoint,
  key: ArrowKey,
  d: Overflow2D,
  step = KEY_STEP_FINE,
): FocusPoint {
  switch (key) {
    case "ArrowLeft":
      return d.dx > 0 ? { ...point, x: clampFocus(point.x + step) } : point;
    case "ArrowRight":
      return d.dx > 0 ? { ...point, x: clampFocus(point.x - step) } : point;
    case "ArrowUp":
      return d.dy > 0 ? { ...point, y: clampFocus(point.y + step) } : point;
    case "ArrowDown":
      return d.dy > 0 ? { ...point, y: clampFocus(point.y - step) } : point;
  }
}
