import { act, render, screen } from "@testing-library/react";
import { useRef, useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { useListFlip } from "./list-flip";
import { MOTION_DURATION_FAST_MS, MOTION_DURATION_SPRING_SMOOTH_MS } from "./motion-tokens";

describe("useListFlip", () => {
  const originalMatchMedia = window.matchMedia;

  afterEach(() => {
    window.matchMedia = originalMatchMedia;
  });

  it("runs FLIP translate on reorder and enter reveal on append, skipping initial mount", () => {
    const animateCalls: Array<{ key: string; keyframes: Keyframe[]; duration: number }> = [];
    const cancelSpy = vi.fn();
    const positions: Record<string, number> = { a: 0, b: 40 };

    function ListHarness() {
      const [items, setItems] = useState(["a", "b"]);
      const ref = useRef<HTMLUListElement>(null);
      useListFlip(ref, items);
      return (
        <div>
          <ul ref={ref}>
            {items.map((id) => (
              <li
                key={id}
                data-flip-key={id}
                ref={(node) => {
                  if (!node) return;
                  node.getBoundingClientRect = () =>
                    ({
                      top: positions[id] ?? 0,
                      left: 0,
                      bottom: 0,
                      right: 0,
                      width: 100,
                      height: 32,
                      x: 0,
                      y: 0,
                      toJSON: () => ({}),
                    }) as DOMRect;
                  node.animate = ((keyframes: Keyframe[], options?: KeyframeAnimationOptions) => {
                    animateCalls.push({
                      key: id,
                      keyframes,
                      duration: Number(options?.duration ?? 0),
                    });
                    return { cancel: cancelSpy, onfinish: null, oncancel: null } as unknown as Animation;
                  }) as HTMLElement["animate"];
                }}
              >
                {id}
              </li>
            ))}
          </ul>
          <button
            type="button"
            onClick={() => {
              positions.a = 40;
              positions.b = 0;
              setItems(["b", "a"]);
            }}
          >
            Swap
          </button>
          <button
            type="button"
            onClick={() => {
              positions.c = 80;
              setItems((prev) => [...prev, "c"]);
            }}
          >
            Add
          </button>
        </div>
      );
    }

    render(<ListHarness />);
    expect(animateCalls).toHaveLength(0);

    act(() => {
      screen.getByRole("button", { name: "Swap" }).click();
    });
    expect(animateCalls.map((c) => c.key)).toEqual(["b", "a"]);
    expect(animateCalls[0]?.duration).toBe(MOTION_DURATION_SPRING_SMOOTH_MS);
    expect(animateCalls[0]?.keyframes[0]).toEqual({ transform: "translateY(40px)" });

    animateCalls.length = 0;
    act(() => {
      screen.getByRole("button", { name: "Add" }).click();
    });
    expect(animateCalls.map((c) => c.key)).toEqual(["c"]);
    expect(animateCalls[0]?.duration).toBe(MOTION_DURATION_SPRING_SMOOTH_MS);
    expect(animateCalls[0]?.keyframes[0]).toMatchObject({ opacity: 0 });
  });

  it("uses opacity-only fast reveal and skips FLIP translate under prefers-reduced-motion", () => {
    window.matchMedia = (query: string) =>
      ({
        matches: query === "(prefers-reduced-motion: reduce)",
        media: query,
        onchange: null,
        addEventListener: () => {},
        removeEventListener: () => {},
        addListener: () => {},
        removeListener: () => {},
        dispatchEvent: () => false,
      }) as MediaQueryList;

    const animateCalls: Array<{ key: string; keyframes: Keyframe[]; duration: number }> = [];
    const positions: Record<string, number> = { a: 0, b: 40 };

    function ReducedHarness() {
      const [items, setItems] = useState(["a", "b"]);
      const ref = useRef<HTMLUListElement>(null);
      useListFlip(ref, items);
      return (
        <div>
          <ul ref={ref}>
            {items.map((id) => (
              <li
                key={id}
                data-flip-key={id}
                ref={(node) => {
                  if (!node) return;
                  node.getBoundingClientRect = () =>
                    ({
                      top: positions[id] ?? 0,
                      left: 0,
                      bottom: 0,
                      right: 0,
                      width: 100,
                      height: 32,
                      x: 0,
                      y: 0,
                      toJSON: () => ({}),
                    }) as DOMRect;
                  node.animate = ((keyframes: Keyframe[], options?: KeyframeAnimationOptions) => {
                    animateCalls.push({
                      key: id,
                      keyframes,
                      duration: Number(options?.duration ?? 0),
                    });
                    return { cancel: () => {}, onfinish: null, oncancel: null } as unknown as Animation;
                  }) as HTMLElement["animate"];
                }}
              >
                {id}
              </li>
            ))}
          </ul>
          <button
            type="button"
            onClick={() => {
              positions.a = 40;
              positions.b = 0;
              positions.c = 80;
              setItems(["b", "a", "c"]);
            }}
          >
            Update
          </button>
        </div>
      );
    }

    render(<ReducedHarness />);
    act(() => {
      screen.getByRole("button", { name: "Update" }).click();
    });
    expect(animateCalls).toHaveLength(1);
    expect(animateCalls[0]?.key).toBe("c");
    expect(animateCalls[0]?.duration).toBe(MOTION_DURATION_FAST_MS);
    expect(animateCalls[0]?.keyframes).toEqual([{ opacity: 0 }, { opacity: 1 }]);
  });

  it("ignores page scroll offset, ignores nested data-flip-key items, and interrupts mid-flight smoothly", () => {
    const animateCalls: Array<{ key: string; keyframes: Keyframe[] }> = [];
    let pageScrollOffset = 0;
    const layoutTop: Record<string, number> = { a: 0, b: 40 };
    const activeTransformY: Record<string, number> = { a: 0, b: 0 };

    function EdgeCaseHarness() {
      const [items, setItems] = useState(["a", "b"]);
      const ref = useRef<HTMLUListElement>(null);
      useListFlip(ref, items);
      return (
        <div>
          <ul
            ref={(node) => {
              ref.current = node;
              if (!node) return;
              node.getBoundingClientRect = () =>
                ({
                  top: -pageScrollOffset,
                  left: 0,
                  bottom: 0,
                  right: 0,
                  width: 100,
                  height: 120,
                  x: 0,
                  y: -pageScrollOffset,
                  toJSON: () => ({}),
                }) as DOMRect;
            }}
          >
            {items.map((id) => (
              <li
                key={id}
                data-flip-key={id}
                ref={(node) => {
                  if (!node) return;
                  node.getBoundingClientRect = () =>
                    ({
                      top: (layoutTop[id] ?? 0) + (activeTransformY[id] ?? 0) - pageScrollOffset,
                      left: 0,
                      bottom: 0,
                      right: 0,
                      width: 100,
                      height: 32,
                      x: 0,
                      y: 0,
                      toJSON: () => ({}),
                    }) as DOMRect;
                  node.animate = ((keyframes: Keyframe[]) => {
                    animateCalls.push({ key: id, keyframes });
                    const anim = {
                      cancel: () => {
                        activeTransformY[id] = 0;
                        anim.oncancel?.();
                      },
                      onfinish: null as (() => void) | null,
                      oncancel: null as (() => void) | null,
                    };
                    return anim as unknown as Animation;
                  }) as HTMLElement["animate"];
                }}
              >
                <span>{id}</span>
                <div
                  data-flip-key={`nested-${id}`}
                  ref={(nested) => {
                    if (!nested) return;
                    nested.animate = ((keyframes: Keyframe[]) => {
                      animateCalls.push({ key: `nested-${id}`, keyframes });
                      return { cancel: () => {}, onfinish: null, oncancel: null } as unknown as Animation;
                    }) as HTMLElement["animate"];
                  }}
                />
              </li>
            ))}
          </ul>
          <button
            type="button"
            onClick={() => {
              pageScrollOffset = 300;
              layoutTop.c = 80;
              setItems((prev) => [...prev, "c"]);
            }}
          >
            ScrollAndAdd
          </button>
          <button
            type="button"
            onClick={() => {
              layoutTop.a = 40;
              layoutTop.b = 0;
              setItems(["b", "a", "c"]);
            }}
          >
            SwapOnce
          </button>
          <button
            type="button"
            onClick={() => {
              activeTransformY.a = -20;
              layoutTop.a = 0;
              layoutTop.b = 40;
              setItems(["a", "b", "c"]);
            }}
          >
            InterruptReverse
          </button>
        </div>
      );
    }

    render(<EdgeCaseHarness />);
    expect(animateCalls).toHaveLength(0);

    act(() => {
      screen.getByRole("button", { name: "ScrollAndAdd" }).click();
    });
    expect(animateCalls.map((c) => c.key)).toEqual(["c"]);

    animateCalls.length = 0;
    act(() => {
      screen.getByRole("button", { name: "SwapOnce" }).click();
    });
    animateCalls.length = 0;
    act(() => {
      screen.getByRole("button", { name: "InterruptReverse" }).click();
    });
    const callA = animateCalls.find((c) => c.key === "a");
    expect(callA?.keyframes[0]).toEqual({ transform: "translateY(20px)" });
    expect(animateCalls.some((c) => c.key.startsWith("nested-"))).toBe(false);
  });
});
