import { existsSync, mkdirSync } from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { expect, test } from "@playwright/test";

const REPO_ROOT = path.resolve(import.meta.dirname, "../..");
const OUTPUT_DIR = path.join(REPO_ROOT, "e2e/test-results/formula-sheets");
const FRAME_PATH = path.join(OUTPUT_DIR, "charge-sign-frame.html");

interface SignStroke {
  row: number;
  bold: boolean;
  strokeWidth: number;
  strokeColor: string;
  color: string;
}

/** Màu chữ `text` của `DESIGN.md`, như trong `CHARGE_SIGN_FRAME_THEMES` của trang khung. */
const TEXT_COLOR = { light: "rgb(17, 24, 28)", dark: "rgb(230, 234, 237)" } as const;

// AC-8 (UNI-2901): trang khung do `RICH_TEXT_REFERENCE_SHEETS=1 … reference-set.test.ts` sinh từ `renderMath`.
for (const theme of ["light", "dark"] as const) {
  test(`charge signs carry a text-colour stroke of at least 0.5px, other signs none (${theme})`, async ({ page }) => {
    expect(existsSync(FRAME_PATH), `Missing ${FRAME_PATH}: run the reference-set sheets step first`).toBe(true);
    await page.goto(pathToFileURL(FRAME_PATH).href, { waitUntil: "load" });
    await page.evaluate(async () => {
      await document.fonts.ready;
    });

    const section = page.locator(`section[data-theme="${theme}"]`);
    const strokes = await section.evaluate((root): SignStroke[] =>
      [...root.querySelectorAll<HTMLElement>(".katex-html *")]
        .filter((node) => !node.firstElementChild && /^[+−]$/.test(node.textContent ?? ""))
        .filter((node) => !node.closest<HTMLElement>("[style*='transparent']"))
        .map((node) => {
          const style = getComputedStyle(node);
          return {
            row: Number(node.closest<HTMLElement>("[data-row]")!.dataset.row),
            bold: node.classList.contains("math-charge-sign"),
            strokeWidth: Number.parseFloat(style.webkitTextStrokeWidth),
            strokeColor: style.webkitTextStrokeColor,
            color: style.color,
          };
        }),
    );

    const bold = strokes.filter((sign) => sign.bold);
    const plain = strokes.filter((sign) => !sign.bold);
    expect(new Set(bold.map((sign) => sign.row))).toEqual(new Set([1, 2, 8]));
    expect(new Set(plain.map((sign) => sign.row))).toEqual(new Set([7, 8]));
    for (const sign of bold) {
      expect(sign.strokeWidth).toBeGreaterThanOrEqual(0.5);
      expect(sign.color).toBe(TEXT_COLOR[theme]);
      expect(sign.strokeColor).toBe(sign.color);
    }
    for (const sign of plain) expect(sign.strokeWidth).toBe(0);

    mkdirSync(OUTPUT_DIR, { recursive: true });
    await section.screenshot({ path: path.join(OUTPUT_DIR, `charge-sign-${theme}.png`), animations: "disabled" });
  });
}
