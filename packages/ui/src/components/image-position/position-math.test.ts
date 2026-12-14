import { describe, expect, it } from "vitest";
import {
  DEFAULT_FOCUS_POINT,
  drag,
  focusToObjectPosition,
  keyStep,
  normalizeFocus,
  overflow,
  roundFocus,
} from "./position-math";

describe("position-math", () => {
  it("overflow computes exact pixel overflow and treats sub-1px remainder as 0", () => {
    expect(overflow({ width: 2000, height: 1000 }, { width: 320, height: 180 })).toEqual({
      dx: 40,
      dy: 0,
    });
    expect(overflow({ width: 1600, height: 900 }, { width: 320, height: 180 })).toEqual({
      dx: 0,
      dy: 0,
    });
    expect(overflow({ width: 1600, height: 901 }, { width: 320, height: 180 })).toEqual({
      dx: 0,
      dy: 0,
    });
    expect(overflow({ width: 1000, height: 2000 }, { width: 200, height: 200 })).toEqual({
      dx: 0,
      dy: 200,
    });
    expect(overflow({ width: 0, height: 100 }, { width: 200, height: 200 })).toEqual({
      dx: 0,
      dy: 0,
    });
  });

  it("zero overflow keeps axis without NaN or drift", () => {
    const start = { x: 0.72, y: 0.15 };

    const zeroDelta = drag(start, { dx: 0, dy: 40 }, { dx: 0, dy: 200 });
    expect(zeroDelta.x).toBe(0.72);
    expect(zeroDelta.y).toBe(0);

    const verticalMove = drag(start, { dx: 0, dy: -40 }, { dx: 0, dy: 200 });
    expect(verticalMove.x).toBe(0.72);
    expect(verticalMove.y).toBeCloseTo(0.35, 6);

    const exactFit = drag(start, { dx: 30, dy: -25 }, { dx: 0, dy: 0 });
    expect(exactFit).toEqual(start);
  });

  it("drag moves only along axes with positive overflow and clamps to 0..1", () => {
    const wideOverflow = { dx: 200, dy: 0 };
    expect(drag({ x: 0.5, y: 0.25 }, { dx: -50, dy: 90 }, wideOverflow)).toEqual({
      x: 0.75,
      y: 0.25,
    });
    expect(drag({ x: 0.9, y: 0.5 }, { dx: -200, dy: 0 }, wideOverflow)).toEqual({
      x: 1,
      y: 0.5,
    });
    expect(drag({ x: 0.1, y: 0.5 }, { dx: 200, dy: 0 }, wideOverflow)).toEqual({
      x: 0,
      y: 0.5,
    });
  });

  it("2:1 image adjusted horizontally in 16:9 and vertically in 16:6 keeps both axes", () => {
    const img = { width: 2000, height: 1000 };
    const overflow16x9 = overflow(img, { width: 320, height: 180 });
    const overflow16x6 = overflow(img, { width: 320, height: 120 });

    expect(overflow16x9.dx).toBeGreaterThan(0);
    expect(overflow16x9.dy).toBe(0);
    expect(overflow16x6.dx).toBe(0);
    expect(overflow16x6.dy).toBeGreaterThan(0);

    const afterX = drag(DEFAULT_FOCUS_POINT, { dx: -16, dy: 50 }, overflow16x9);
    expect(afterX.x).toBeCloseTo(0.9, 6);
    expect(afterX.y).toBe(0.5);

    const afterY = drag(afterX, { dx: 50, dy: 10 }, overflow16x6);
    expect(afterY.x).toBeCloseTo(0.9, 6);
    expect(afterY.y).toBeCloseTo(0.5 - 10 / overflow16x6.dy, 6);
  });

  it("keyStep moves the image in the arrow direction and ignores zero-overflow axes", () => {
    const both = { dx: 100, dy: 100 };
    expect(keyStep({ x: 0.5, y: 0.5 }, "ArrowRight", both)).toEqual({ x: 0.49, y: 0.5 });
    expect(keyStep({ x: 0.5, y: 0.5 }, "ArrowLeft", both)).toEqual({ x: 0.51, y: 0.5 });
    expect(keyStep({ x: 0.5, y: 0.5 }, "ArrowDown", both)).toEqual({ x: 0.5, y: 0.49 });
    expect(keyStep({ x: 0.5, y: 0.5 }, "ArrowUp", both)).toEqual({ x: 0.5, y: 0.51 });
    expect(keyStep({ x: 0.5, y: 0.5 }, "ArrowRight", both, 0.1)).toEqual({ x: 0.4, y: 0.5 });

    expect(keyStep({ x: 0.3, y: 0.8 }, "ArrowRight", { dx: 0, dy: 100 })).toEqual({
      x: 0.3,
      y: 0.8,
    });
    expect(keyStep({ x: 0.3, y: 0.8 }, "ArrowUp", { dx: 100, dy: 0 })).toEqual({
      x: 0.3,
      y: 0.8,
    });
  });

  it("roundFocus rounds to 3 decimals and focusToObjectPosition formats CSS percentages", () => {
    expect(roundFocus({ x: 0.12345, y: 0.98765 })).toEqual({ x: 0.123, y: 0.988 });
    expect(roundFocus({ x: -0.2, y: 1.5 })).toEqual({ x: 0, y: 1 });
    expect(normalizeFocus(null)).toEqual({ x: 0.5, y: 0.5 });
    expect(focusToObjectPosition(null)).toBe("50% 50%");
    expect(focusToObjectPosition({ x: 0.14, y: 0.875 })).toBe("14% 87.5%");
  });
});
