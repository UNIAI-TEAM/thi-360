import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { UI_STRINGS_VI } from "../../messages/ui-strings";
import { AttemptAudioPlayer } from "../audio-player/audio-player";
import type { AudioPlayAdapter, AudioPlaybackSnapshot } from "../audio-player/types";
import { essay, Live, matching, single, trueFalse } from "./fixtures";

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

function makeRect(left: number, top: number, width: number, height: number): DOMRect {
  return {
    x: left,
    y: top,
    left,
    top,
    right: left + width,
    bottom: top + height,
    width,
    height,
    toJSON: () => ({}),
  };
}

function makeAudioSnapshot(): AudioPlaybackSnapshot {
  return {
    playId: null,
    playsUsed: 0,
    playsLeft: 2,
    durationMs: 60_000,
    positionMs: 12_000,
    state: "IDLE",
    endReason: null,
  };
}

function makeAudioAdapter(): AudioPlayAdapter {
  const snapshot = makeAudioSnapshot();
  return {
    openPlay: vi.fn().mockResolvedValue(snapshot),
    resumePlay: vi.fn().mockResolvedValue(snapshot),
    reportProgress: vi.fn().mockResolvedValue(snapshot),
    endPlay: vi.fn().mockResolvedValue(snapshot),
    resolveStreamUrl: vi.fn(() => "https://example.com/audio.mp3"),
  };
}

describe("Chuyển động bộ câu hỏi (UNI-3092)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it("phản hồi chọn đáp án Trắc nghiệm & Đúng/Sai dùng token instant (100ms) và tôn trọng reduced-motion", () => {
    const singleView = render(<Live question={single} />);
    const firstOptionLabel = singleView.container.querySelector("label");
    expect(firstOptionLabel).not.toBeNull();
    expect(firstOptionLabel?.className).toContain("duration-(--duration-instant)");
    expect(firstOptionLabel?.className).toContain("ease-(--ease-out)");
    expect(firstOptionLabel?.className).toContain("motion-reduce:transition-none");
    singleView.unmount();

    const tfView = render(<Live question={trueFalse} />);
    const firstRow = tfView.container.querySelector("ul li");
    expect(firstRow).not.toBeNull();
    expect(firstRow?.className).toContain("duration-(--duration-instant)");
    expect(firstRow?.className).toContain("ease-(--ease-out)");
    expect(firstRow?.className).toContain("motion-reduce:transition-none");
    tfView.unmount();
  });

  it("Ghép đôi kéo thả gọi hoạt ảnh hạ cánh smooth khi thả thẻ vào ô và bỏ qua dưới reduced-motion", async () => {
    const animateSpy = vi.fn(() => ({ finished: Promise.resolve() }) as unknown as Animation);
    const prevAnimate = HTMLElement.prototype.animate;
    HTMLElement.prototype.animate = animateSpy;

    async function runDragOnce(reduced: boolean) {
      stubReducedMotion(reduced);
      const view = render(<Live question={matching} matchUi="drag" />);
      await screen.findByRole("region", { name: UI_STRINGS_VI.question.drag.trayLabel });
      const tray = document.querySelector("[data-matching-tray]") as HTMLElement;
      const trayCard = document.querySelector('[data-matching-card="r1"]') as HTMLButtonElement;
      const slotEl = document.querySelector('[data-matching-slot="l1"]') as HTMLElement;
      const slotBtn = document.querySelector('[data-matching-slot-button="l1"]') as HTMLButtonElement;

      vi.spyOn(tray, "getBoundingClientRect").mockReturnValue(makeRect(200, 0, 140, 200));
      vi.spyOn(trayCard, "getBoundingClientRect").mockReturnValue(makeRect(210, 20, 120, 44));
      vi.spyOn(slotEl, "getBoundingClientRect").mockReturnValue(makeRect(10, 120, 120, 50));
      vi.spyOn(slotBtn, "getBoundingClientRect").mockReturnValue(makeRect(10, 120, 120, 50));

      fireEvent.mouseDown(trayCard, { button: 0, clientX: 230, clientY: 36 });
      fireEvent.mouseMove(document, { clientX: 240, clientY: 36 });
      await waitFor(() => expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument());

      const overlay = document.querySelector("[data-matching-drag-overlay]") as HTMLElement;
      vi.spyOn(overlay, "getBoundingClientRect").mockReturnValue(makeRect(160, 40, 120, 44));

      fireEvent.mouseMove(document, { clientX: 40, clientY: 140 });
      fireEvent.mouseUp(document, { clientX: 40, clientY: 140 });
      view.unmount();
    }

    try {
      await runDragOnce(false);
      expect(animateSpy).toHaveBeenCalledTimes(1);
      const [keyframes, options] = animateSpy.mock.calls[0] as unknown as [Keyframe[], KeyframeAnimationOptions];
      expect(keyframes[0]).toEqual({ transform: "translate3d(150px, -80px, 0)" });
      expect(keyframes[1]).toEqual({ transform: "translate3d(0, 0, 0)" });
      expect(options.duration).toBe(500);

      animateSpy.mockClear();
      await runDragOnce(true);
      expect(animateSpy).not.toHaveBeenCalled();
    } finally {
      HTMLElement.prototype.animate = prevAnimate;
    }
  });

  it("AttemptAudioPlayer dùng token smooth cho thanh tiến trình và tôn trọng reduced-motion", () => {
    const { container } = render(
      <AttemptAudioPlayer
        assetId="asset-1"
        initialState={makeAudioSnapshot()}
        adapter={makeAudioAdapter()}
      />,
    );
    const bar = container.querySelector('[role="progressbar"] > div');
    expect(bar).not.toBeNull();
    expect(bar?.className).toContain("duration-(--duration-spring-smooth)");
    expect(bar?.className).toContain("ease-(--ease-spring-smooth)");
    expect(bar?.className).toContain("motion-reduce:transition-none");
  });

  it("Tự luận chế độ xem lại xoay mũi tên theo token smooth khi mở rộng bài dài", async () => {
    const user = userEvent.setup();
    const longHtml = `<p>${"Nội dung bài viết dài. ".repeat(40)}</p>`;
    render(
      <Live
        question={essay}
        mode="review"
        initial={{ html: longHtml, wordCount: 200 }}
        review={{ outcome: "CORRECT", earned: 20, max: 25 }}
      />,
    );
    const toggle = screen.getByRole("button", { name: /Xem toàn bộ bài viết/i });
    expect(toggle).toHaveAttribute("aria-expanded", "false");
    const chevron = toggle.querySelector("svg");
    expect(chevron?.getAttribute("class")).toContain("duration-(--duration-base)");
    expect(chevron?.getAttribute("class")).toContain("ease-(--ease-in)");
    expect(chevron?.getAttribute("class")).toContain("motion-reduce:transition-none");

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-expanded", "true");
    expect(chevron?.getAttribute("class")).toContain("duration-(--duration-spring-smooth)");
    expect(chevron?.getAttribute("class")).toContain("rotate-180");
  });

  it("MatchSelect mở từ chỗ bấm theo snappy và đóng nhanh hơn theo fast ease-in (motion-safe)", async () => {
    const user = userEvent.setup();
    render(<Live question={matching} matchUi="select" />);
    const triggers = screen.getAllByRole("combobox");
    const firstTrigger = triggers[0]!;
    const chevron = firstTrigger.querySelector("svg");
    expect(chevron?.getAttribute("class")).toContain("group-data-[state=open]:rotate-180");
    expect(chevron?.getAttribute("class")).toContain("motion-reduce:transition-none");

    await user.click(firstTrigger);
    const listbox = await screen.findByRole("listbox");
    const content = listbox.closest("[data-radix-popper-content-wrapper]")?.firstElementChild as HTMLElement | null;
    expect(content).not.toBeNull();
    expect(content?.className).toContain("origin-(--radix-select-content-transform-origin)");
    expect(content?.className).toContain("motion-safe:data-[state=open]:animate-popover-in");
    expect(content?.className).toContain("motion-safe:data-[state=closed]:animate-popover-out");
  });

  it("Ghép đôi kéo thả thả về lại chính ô cũ không giữ pending settle sang lần bấm ghép kế tiếp", async () => {
    const cancelSpy = vi.fn();
    const animateSpy = vi.fn(() => ({ finished: Promise.resolve(), cancel: cancelSpy }) as unknown as Animation);
    const prevAnimate = HTMLElement.prototype.animate;
    HTMLElement.prototype.animate = animateSpy;
    stubReducedMotion(false);

    try {
      const user = userEvent.setup();
      render(<Live question={matching} matchUi="drag" initial={{ pairs: { l1: "r1", l2: null } }} />);
      await screen.findByRole("region", { name: UI_STRINGS_VI.question.drag.trayLabel });

      const slot1El = document.querySelector('[data-matching-slot="l1"]') as HTMLElement;
      const slot1Btn = document.querySelector('[data-matching-slot-button="l1"]') as HTMLButtonElement;
      const slot2Btn = document.querySelector('[data-matching-slot-button="l2"]') as HTMLButtonElement;
      const trayCard2 = document.querySelector('[data-matching-card="r2"]') as HTMLButtonElement;

      vi.spyOn(slot1El, "getBoundingClientRect").mockReturnValue(makeRect(10, 120, 120, 50));
      vi.spyOn(slot1Btn, "getBoundingClientRect").mockReturnValue(makeRect(10, 120, 120, 50));
      vi.spyOn(slot2Btn, "getBoundingClientRect").mockReturnValue(makeRect(10, 190, 120, 50));

      // Kéo thẻ từ ô l1 rồi thả lại đúng ô l1 (no-op).
      fireEvent.mouseDown(slot1Btn, { button: 0, clientX: 40, clientY: 140 });
      fireEvent.mouseMove(document, { clientX: 52, clientY: 140 });
      await waitFor(() => expect(document.querySelector("[data-matching-drag-overlay]")).toBeInTheDocument());
      const overlay = document.querySelector("[data-matching-drag-overlay]") as HTMLElement;
      vi.spyOn(overlay, "getBoundingClientRect").mockReturnValue(makeRect(160, 40, 120, 44));

      fireEvent.mouseMove(document, { clientX: 40, clientY: 140 });
      fireEvent.mouseUp(document, { clientX: 40, clientY: 140 });

      // Reset spy sau dropAnimation của DragOverlay rồi ghép l2 bằng bấm hai lượt (không kéo).
      animateSpy.mockClear();
      await user.click(trayCard2);
      await user.click(slot2Btn);

      // Không được gọi settle animation từ pendingSettleRef cũ của ô l1.
      expect(animateSpy).not.toHaveBeenCalled();
    } finally {
      HTMLElement.prototype.animate = prevAnimate;
    }
  });
});
