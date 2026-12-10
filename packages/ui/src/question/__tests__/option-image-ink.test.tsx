import { render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearImageInkCache } from "../../lib/image-ink";
import { SingleChoiceQuestion } from "../choice-body";
import type { KitQuestion, KitQuestionOf } from "../types";

type ChoiceBody = Extract<KitQuestion["body"], { type: "SINGLE_CHOICE" | "MULTIPLE_CHOICE" }>;

const PIXELS_BY_SRC: Record<string, Uint8ClampedArray> = {
  "/assets/dark.png": new Uint8ClampedArray([0, 0, 0, 0, 12, 12, 12, 255]),
  "/assets/light.png": new Uint8ClampedArray([0, 0, 0, 0, 250, 250, 250, 255]),
  "/assets/opaque.png": new Uint8ClampedArray([30, 80, 200, 255, 240, 160, 10, 255]),
};

function installMockCanvas() {
  let lastImg: HTMLImageElement | null = null;
  vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue({
    drawImage: vi.fn((source: CanvasImageSource) => {
      lastImg = source as HTMLImageElement;
    }),
    getImageData: vi.fn(() => {
      const src = lastImg?.getAttribute("src") ?? "";
      const data = PIXELS_BY_SRC[src];
      if (!data) throw new DOMException("Unreadable", "SecurityError");
      return { data } as unknown as ImageData;
    }),
  } as unknown as CanvasRenderingContext2D);
}

function finishLoad(img: HTMLImageElement) {
  Object.defineProperty(img, "complete", { value: true, configurable: true });
  Object.defineProperty(img, "naturalWidth", { value: 48, configurable: true });
  Object.defineProperty(img, "naturalHeight", { value: 24, configurable: true });
  img.dispatchEvent(new Event("load"));
}

const QUESTION: KitQuestionOf<ChoiceBody> = {
  id: "q-img-options",
  displayNo: 1,
  points: 1,
  stem: '<p>Cho <img src="/assets/dark.png" data-asset-id="90499290-a10d-4ea1-a0df-e99a88706745" alt="stem" />.</p>',
  body: {
    type: "SINGLE_CHOICE",
    options: [
      {
        id: "a",
        content: '<img src="/assets/dark.png" data-asset-id="301f18f3-2e25-4376-a414-cd4c33c6d2a0" alt="opt-dark" /> .',
        correct: true,
      },
      {
        id: "b",
        content: '<img src="/assets/light.png" data-asset-id="11111111-1111-4111-8111-111111111111" alt="opt-light" />',
        correct: false,
      },
      {
        id: "c",
        content: '<p><img src="/assets/opaque.png" data-asset-id="22222222-2222-4222-8222-222222222222" alt="opt-opaque" /></p>',
        correct: false,
      },
      {
        id: "d",
        content: '<img src="/assets/unreadable.png" data-asset-id="33333333-3333-4333-8333-333333333333" alt="opt-error" />',
        correct: false,
      },
    ],
  },
};

beforeEach(() => {
  clearImageInkCache();
  installMockCanvas();
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("ảnh nội dung trong phương án trắc nghiệm (UNI-3198)", () => {
  it("phương án có ảnh trực tiếp không bọc <p> vẫn nằm trong .rich-text-body và gắn đúng data-ink khi tải xong", () => {
    const { container } = render(
      <SingleChoiceQuestion
        question={QUESTION}
        mode="review"
        value={{ optionId: "b" }}
        review={{
          outcome: "WRONG",
          earned: 0,
          max: 1,
          showAnswers: true,
          solutionHtml:
            '<p><img src="/assets/dark.png" data-asset-id="06f5d04d-c604-46b3-889a-dbba64d30b14" alt="sol-dark" /></p>',
        }}
      />,
    );

    const optDark = container.querySelector<HTMLImageElement>('img[alt="opt-dark"]')!;
    const optLight = container.querySelector<HTMLImageElement>('img[alt="opt-light"]')!;
    const optOpaque = container.querySelector<HTMLImageElement>('img[alt="opt-opaque"]')!;
    const optError = container.querySelector<HTMLImageElement>('img[alt="opt-error"]')!;
    const stemImg = container.querySelector<HTMLImageElement>('img[alt="stem"]')!;
    const solImg = container.querySelector<HTMLImageElement>('img[alt="sol-dark"]')!;

    // Phương án không bọc <p>: ảnh là con trực tiếp của .rich-text-body (đúng cấu trúc gây lỗi ở CH-001530).
    expect(optDark.parentElement?.classList.contains("rich-text-body")).toBe(true);

    for (const img of [stemImg, optDark, optLight, optOpaque, optError, solImg]) {
      finishLoad(img);
    }

    expect(stemImg.getAttribute("data-ink")).toBe("dark");
    expect(optDark.getAttribute("data-ink")).toBe("dark");
    expect(solImg.getAttribute("data-ink")).toBe("dark");
    expect(optLight.getAttribute("data-ink")).toBe("light");
    expect(optOpaque.getAttribute("data-ink")).toBe("none");
    // Ảnh lỗi giải mã giữ trạng thái chưa có data-ink để dùng luật dự phòng.
    expect(optError.hasAttribute("data-ink")).toBe(false);
  });
});
