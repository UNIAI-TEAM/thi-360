export type ImageInk = "dark" | "light" | "mixed" | "none";

const ALPHA_MIN = 26;
const DARK_LUMA_THRESHOLD = 0.5;
const DARK_INK_RATIO = 0.85;
const LIGHT_INK_RATIO = 0.15;
const MAX_SAMPLE_DIM = 512;
const MAX_CACHE_ENTRIES = 512;

const inkCache = new Map<string, ImageInk>();

function rememberInk(key: string, ink: ImageInk): void {
  if (inkCache.size >= MAX_CACHE_ENTRIES) {
    const oldest = inkCache.keys().next().value;
    if (oldest !== undefined) inkCache.delete(oldest);
  }
  inkCache.set(key, ink);
}

function cacheKeyOf(img: HTMLImageElement): string {
  return img.currentSrc || img.getAttribute("src") || img.src || "";
}

export function clearImageInkCache(): void {
  inkCache.clear();
}

export function analyzeImageData(imageData: { readonly data: ArrayLike<number> }): ImageInk {
  const { data } = imageData;
  let hasTransparency = false;
  let totalWeight = 0;
  let darkWeight = 0;

  for (let i = 0; i + 3 < data.length; i += 4) {
    const a = data[i + 3]!;
    if (a < 255) hasTransparency = true;
    if (a < ALPHA_MIN) continue;
    const luma = (0.2126 * data[i]! + 0.7152 * data[i + 1]! + 0.0722 * data[i + 2]!) / 255;
    totalWeight += a;
    if (luma < DARK_LUMA_THRESHOLD) darkWeight += a;
  }

  if (!hasTransparency || totalWeight === 0) return "none";
  const darkRatio = darkWeight / totalWeight;
  if (darkRatio >= DARK_INK_RATIO) return "dark";
  if (darkRatio <= LIGHT_INK_RATIO) return "light";
  return "mixed";
}

export function analyzeImageElement(img: HTMLImageElement): ImageInk | null {
  const key = cacheKeyOf(img);
  if (key) {
    const cached = inkCache.get(key);
    if (cached !== undefined) return cached;
  }
  if (!img.complete || img.naturalWidth === 0 || img.naturalHeight === 0) return null;
  if (typeof document === "undefined") return null;

  try {
    const canvas = document.createElement("canvas");
    const scale = Math.min(1, MAX_SAMPLE_DIM / Math.max(img.naturalWidth, img.naturalHeight));
    const width = Math.max(1, Math.round(img.naturalWidth * scale));
    const height = Math.max(1, Math.round(img.naturalHeight * scale));
    canvas.width = width;
    canvas.height = height;
    const ctx = canvas.getContext("2d", { willReadFrequently: true });
    if (!ctx) return null;
    ctx.drawImage(img, 0, 0, width, height);
    const ink = analyzeImageData(ctx.getImageData(0, 0, width, height));
    if (key) rememberInk(key, ink);
    return ink;
  } catch {
    // Cross-origin without CORS or undecodable image: keep fallback styling without throwing.
    return null;
  }
}

export function applyImageInk(img: HTMLImageElement): ImageInk | null {
  const ink = analyzeImageElement(img);
  if (ink !== null) img.dataset.ink = ink;
  return ink;
}

export function annotateImageElement(img: HTMLImageElement): () => void {
  const key = cacheKeyOf(img);
  if (key) {
    const cached = inkCache.get(key);
    if (cached !== undefined) {
      img.dataset.ink = cached;
      return () => {};
    }
  }

  delete img.dataset.ink;

  const apply = () => {
    applyImageInk(img);
  };

  if (img.complete && img.naturalWidth > 0) {
    apply();
    return () => {};
  }

  img.addEventListener("load", apply, { once: true });
  return () => {
    img.removeEventListener("load", apply);
  };
}

export function annotateContentImages(container: ParentNode): () => void {
  const cleanups: Array<() => void> = [];
  for (const img of container.querySelectorAll<HTMLImageElement>("img")) {
    cleanups.push(annotateImageElement(img));
  }
  return () => {
    for (const cleanup of cleanups) cleanup();
  };
}
