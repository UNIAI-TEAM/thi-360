import { StrictMode } from "react";
import { act, render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AnimatedScore, SCORE_COUNTUP_DURATION_MS } from "./animated-score";

function stubReducedMotion(reduced: boolean) {
  vi.stubGlobal(
    "matchMedia",
    vi.fn((query: string) => ({
      matches: query === "(prefers-reduced-motion: reduce)" ? reduced : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  );
}

describe("AnimatedScore · chuyển động đếm điểm kết quả", () => {
  let callbacks: FrameRequestCallback[];
  let nextId: number;

  beforeEach(() => {
    callbacks = [];
    nextId = 1;
    stubReducedMotion(false);
    vi.stubGlobal(
      "requestAnimationFrame",
      vi.fn((cb: FrameRequestCallback) => {
        callbacks.push(cb);
        return nextId++;
      }),
    );
    vi.stubGlobal("cancelAnimationFrame", vi.fn());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("đếm một lần duy nhất trong ≤ 600 ms và giữ nguyên textContent là điểm cuối", () => {
    expect(SCORE_COUNTUP_DURATION_MS).toBeLessThanOrEqual(600);

    const { container, rerender } = render(<AnimatedScore score={108.5} locale="vi" />);
    const node = container.querySelector("span.student-score-countup") as HTMLElement;
    expect(node).not.toBeNull();
    expect(node.textContent).toBe("108,5");
    expect(node.dataset.counting).toBe("true");
    expect(node.dataset.scoreFrame).toBe("0");

    // Khung đầu (t = 0)
    act(() => {
      callbacks.shift()?.(1000);
    });
    expect(node.dataset.counting).toBe("true");
    expect(node.dataset.scoreFrame).toBe("0");

    // Khung giữa (~50% thời lượng): tăng đơn điệu giữa 0 và 108,5
    act(() => {
      callbacks.shift()?.(1000 + SCORE_COUNTUP_DURATION_MS / 2);
    });
    expect(node.dataset.counting).toBe("true");
    expect(node.dataset.scoreFrame).not.toBe("0");
    expect(node.dataset.scoreFrame).not.toBe("108,5");

    // Khung kết thúc (>= 550ms): xóa data-counting và data-score-frame, textContent vẫn là 108,5
    act(() => {
      callbacks.shift()?.(1000 + SCORE_COUNTUP_DURATION_MS);
    });
    expect(node.dataset.counting).toBeUndefined();
    expect(node.dataset.scoreFrame).toBeUndefined();
    expect(node.textContent).toBe("108,5");

    // Dựng lại cùng component không chạy lại hiệu ứng đếm
    const countBeforeRerender = vi.mocked(window.requestAnimationFrame).mock.calls.length;
    rerender(<AnimatedScore score={108.5} locale="en" />);
    expect(node.textContent).toBe("108.5");
    expect(node.dataset.counting).toBeUndefined();
    expect(vi.mocked(window.requestAnimationFrame).mock.calls.length).toBe(countBeforeRerender);
  });

  it("tắt hoàn toàn đếm số khi prefers-reduced-motion: reduce bật", () => {
    stubReducedMotion(true);
    const { container } = render(<AnimatedScore score={95} locale="vi" />);
    const node = container.querySelector("span.student-score-countup") as HTMLElement;
    expect(node.textContent).toBe("95");
    expect(node.dataset.counting).toBeUndefined();
    expect(window.requestAnimationFrame).not.toHaveBeenCalled();
  });

  it("không chạy đếm khi điểm bằng 0 hoặc âm", () => {
    const { container } = render(<AnimatedScore score={0} locale="en" />);
    const node = container.querySelector("span.student-score-countup") as HTMLElement;
    expect(node.textContent).toBe("0");
    expect(node.dataset.counting).toBeUndefined();
    expect(window.requestAnimationFrame).not.toHaveBeenCalled();
  });

  it("vẫn chạy đủ một lượt đếm khi bọc trong React StrictMode", () => {
    const { container } = render(
      <StrictMode>
        <AnimatedScore score={108.5} locale="vi" />
      </StrictMode>,
    );
    const node = container.querySelector("span.student-score-countup") as HTMLElement;
    expect(node.dataset.counting).toBe("true");
    const lastCb = callbacks.at(-1);
    expect(lastCb).toBeDefined();
    act(() => {
      lastCb?.(1000);
    });
    act(() => {
      callbacks.at(-1)?.(1000 + SCORE_COUNTUP_DURATION_MS / 2);
    });
    expect(node.dataset.counting).toBe("true");
    expect(node.dataset.scoreFrame).not.toBe("0");
    act(() => {
      callbacks.at(-1)?.(1000 + SCORE_COUNTUP_DURATION_MS);
    });
    expect(node.dataset.counting).toBeUndefined();
    expect(node.textContent).toBe("108,5");
  });
});
