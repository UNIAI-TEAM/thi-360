import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  analyzeImageData,
  analyzeImageElement,
  annotateContentImages,
  annotateImageElement,
  clearImageInkCache,
} from "./image-ink";

function rgba(pixels: readonly [number, number, number, number][]): { data: Uint8ClampedArray } {
  const data = new Uint8ClampedArray(pixels.length * 4);
  pixels.forEach(([r, g, b, a], idx) => {
    data[idx * 4] = r;
    data[idx * 4 + 1] = g;
    data[idx * 4 + 2] = b;
    data[idx * 4 + 3] = a;
  });
  return { data };
}

function mockCanvasImageData(data: Uint8ClampedArray) {
  const drawImage = vi.fn();
  const getImageData = vi.fn(() => ({ data } as unknown as ImageData));
  const ctx = { drawImage, getImageData } as unknown as CanvasRenderingContext2D;
  const spy = vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(ctx);
  return { drawImage, getImageData, spy };
}

function makeLoadedImg(src: string, width = 10, height = 10): HTMLImageElement {
  const img = document.createElement("img");
  img.src = src;
  Object.defineProperty(img, "complete", { value: true, configurable: true });
  Object.defineProperty(img, "naturalWidth", { value: width, configurable: true });
  Object.defineProperty(img, "naturalHeight", { value: height, configurable: true });
  return img;
}

beforeEach(() => {
  clearImageInkCache();
});

afterEach(() => {
  vi.restoreAllMocks();
});

describe("analyzeImageData", () => {
  it("nhận diện ảnh chữ đen nền trong suốt là dark", () => {
    const sample = rgba([
      [0, 0, 0, 0],
      [0, 0, 0, 0],
      [10, 12, 14, 255],
      [20, 20, 20, 200],
    ]);
    expect(analyzeImageData(sample)).toBe("dark");
  });

  it("nhận diện ảnh chữ trắng nền trong suốt là light", () => {
    const sample = rgba([
      [0, 0, 0, 0],
      [255, 255, 255, 255],
      [240, 245, 250, 180],
    ]);
    expect(analyzeImageData(sample)).toBe("light");
  });

  it("nhận diện ảnh nhiều màu nền trong suốt là mixed", () => {
    const sample = rgba([
      [0, 0, 0, 0],
      [0, 0, 0, 255],
      [255, 255, 255, 255],
    ]);
    expect(analyzeImageData(sample)).toBe("mixed");
  });

  it("giữ nguyên ảnh đục (không có điểm alpha < 255) là none", () => {
    const sample = rgba([
      [0, 0, 0, 255],
      [0, 0, 0, 255],
      [15, 15, 15, 255],
    ]);
    expect(analyzeImageData(sample)).toBe("none");
  });

  it("coi ảnh trong suốt rỗng (không có điểm alpha >= 26) là none", () => {
    const sample = rgba([
      [0, 0, 0, 0],
      [0, 0, 0, 25],
      [255, 255, 255, 10],
    ]);
    expect(analyzeImageData(sample)).toBe("none");
  });

  it("tôn trọng đúng ngưỡng alpha >= 26 và tỷ lệ điểm tối >= 0,85 / <= 0,15", () => {
    expect(analyzeImageData(rgba([[0, 0, 0, 0], [0, 0, 0, 26]]))).toBe("dark");

    const at85 = [
      [0, 0, 0, 0] as [number, number, number, number],
      ...Array.from({ length: 17 }, () => [0, 0, 0, 100] as [number, number, number, number]),
      ...Array.from({ length: 3 }, () => [255, 255, 255, 100] as [number, number, number, number]),
    ];
    expect(analyzeImageData(rgba(at85))).toBe("dark");

    const at15 = [
      [0, 0, 0, 0] as [number, number, number, number],
      ...Array.from({ length: 3 }, () => [0, 0, 0, 100] as [number, number, number, number]),
      ...Array.from({ length: 17 }, () => [255, 255, 255, 100] as [number, number, number, number]),
    ];
    expect(analyzeImageData(rgba(at15))).toBe("light");

    expect(
      analyzeImageData(
        rgba([
          [0, 0, 0, 0],
          [0, 0, 0, 200],
          [255, 255, 255, 200],
        ]),
      ),
    ).toBe("mixed");
  });
});

describe("analyzeImageElement & cache theo src", () => {
  it("chỉ vẽ canvas một lần cho cùng một src và gắn data-ink lên mọi thẻ img dùng src đó", () => {
    const { drawImage } = mockCanvasImageData(
      rgba([
        [0, 0, 0, 0],
        [0, 0, 0, 255],
      ]).data,
    );

    const host = document.createElement("div");
    const first = makeLoadedImg("/api/v1/assets/f1.png");
    const second = makeLoadedImg("/api/v1/assets/f1.png");
    host.append(first, second);

    const stop = annotateContentImages(host);
    expect(first.getAttribute("data-ink")).toBe("dark");
    expect(second.getAttribute("data-ink")).toBe("dark");
    expect(drawImage).toHaveBeenCalledTimes(1);
    stop();
  });

  it("đợi sự kiện load khi ảnh chưa tải xong rồi mới gắn data-ink", () => {
    mockCanvasImageData(
      rgba([
        [0, 0, 0, 0],
        [255, 255, 255, 255],
      ]).data,
    );

    const img = document.createElement("img");
    img.src = "/api/v1/assets/white.png";
    Object.defineProperty(img, "complete", { value: false, configurable: true });
    Object.defineProperty(img, "naturalWidth", { value: 0, configurable: true });
    Object.defineProperty(img, "naturalHeight", { value: 0, configurable: true });

    const stop = annotateImageElement(img);
    expect(img.hasAttribute("data-ink")).toBe(false);

    Object.defineProperty(img, "complete", { value: true, configurable: true });
    Object.defineProperty(img, "naturalWidth", { value: 16, configurable: true });
    Object.defineProperty(img, "naturalHeight", { value: 16, configurable: true });
    img.dispatchEvent(new Event("load"));

    expect(img.getAttribute("data-ink")).toBe("light");
    stop();
  });

  it("lỗi bảo mật canvas / giải mã không ném lỗi và giữ nguyên không gắn data-ink", () => {
    vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue({
      drawImage: vi.fn(),
      getImageData: vi.fn(() => {
        throw new DOMException("Tainted canvas", "SecurityError");
      }),
    } as unknown as CanvasRenderingContext2D);

    const img = makeLoadedImg("https://cross-origin.example/formula.png");
    expect(() => analyzeImageElement(img)).not.toThrow();
    expect(analyzeImageElement(img)).toBeNull();
    const stop = annotateImageElement(img);
    expect(img.hasAttribute("data-ink")).toBe(false);
    stop();
  });
});
