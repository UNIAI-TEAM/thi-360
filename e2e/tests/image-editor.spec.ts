import { expect, test, type Page } from "@playwright/test";
import { createRequire } from "node:module";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { deflateSync } from "node:zlib";
import { adminApi, ADMIN_URL, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";

const HERE = dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = resolve(HERE, "../..");
const FIXTURE_DIR = resolve(HERE, "../fixtures/images");
const require = createRequire(import.meta.url);
const AXE_SCRIPT_PATH = require.resolve("axe-core/axe.min.js", {
  paths: [resolve(REPO_ROOT, "packages/ui")],
});

const TAG = `A4IMG-${RUN_ID}`.toUpperCase();
const admin = (path: string) => `${ADMIN_URL}/api/v1/admin${path}`;

const EXIF_FIXTURES = [
  { name: "exif-1-normal.jpg", orientation: 1 },
  { name: "exif-6-rot-90cw.jpg", orientation: 6 },
  { name: "exif-8-rot-90ccw.jpg", orientation: 8 },
  { name: "exif-2-flip-h.jpg", orientation: 2 },
] as const;

const CRC_TABLE = (() => {
  const table = new Uint32Array(256);
  for (let n = 0; n < 256; n += 1) {
    let c = n;
    for (let k = 0; k < 8; k += 1) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    table[n] = c >>> 0;
  }
  return table;
})();

function crc32(buf: Buffer): number {
  let crc = 0xffffffff;
  for (const byte of buf) crc = CRC_TABLE[(crc ^ byte) & 0xff]! ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}

function makeSolidPng(width: number, height: number): Buffer {
  const row = Buffer.concat([Buffer.from([0]), Buffer.alloc(width * 3, 0x42)]);
  const raw = Buffer.concat(Array.from({ length: height }, () => row));
  const chunk = (type: string, data: Buffer) => {
    const length = Buffer.alloc(4);
    length.writeUInt32BE(data.length);
    const body = Buffer.concat([Buffer.from(type, "ascii"), data]);
    const crc = Buffer.alloc(4);
    crc.writeUInt32BE(crc32(body));
    return Buffer.concat([length, body, crc]);
  };
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header[8] = 8;
  header[9] = 2;
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk("IHDR", header),
    chunk("IDAT", deflateSync(raw)),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

async function createDraftExam(api: AdminApi, label: string): Promise<string> {
  const name = `${TAG}-${label}`;
  const created = await api.api.post(admin("/exams"), {
    headers: { ...api.headers, "idempotency-key": crypto.randomUUID() },
    data: { code: name.slice(0, 30), name, kind: "HSA", scope: "FULL" },
  });
  expect(created.status(), await created.text()).toBe(201);
  return ((await created.json()) as { id: string }).id;
}

async function waitForDialogImage(page: Page, frameId: string) {
  const img = page.locator(`[data-focus-frame="${frameId}"] img`);
  await expect(img).toBeVisible();
  await img.evaluate(async (node) => {
    const el = node as HTMLImageElement;
    if (!el.complete || el.naturalWidth === 0) {
      await new Promise<void>((resolveLoad, rejectLoad) => {
        el.addEventListener("load", () => resolveLoad(), { once: true });
        el.addEventListener("error", () => rejectLoad(new Error("image failed to load")), { once: true });
      });
    }
  });
  return img;
}

function parseObjectPosition(raw: string): { x: number; y: number } {
  const matches = raw.match(/-?\d+(?:\.\d+)?%/g);
  if (!matches || matches.length < 2) {
    throw new Error(`Unexpected object-position: ${raw}`);
  }
  return {
    x: Number.parseFloat(matches[0]!),
    y: Number.parseFloat(matches[1]!),
  };
}

test.describe("A4 · Trình chỉnh vị trí ảnh bìa trên trang Thông tin bán (AC-6)", () => {
  test("bốn ảnh EXIF (1, 6, 8, 2) hiện đúng bốn góc màu trong trình chỉnh", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const api = await adminApi();
    const examId = await createDraftExam(api, "EXIF");
    try {
      await page.goto(`${ADMIN_URL}/exams/${examId}/listing`);
      await expect(page.getByRole("form", { name: "Thông tin bán" })).toBeVisible();

      for (const fixture of EXIF_FIXTURES) {
        const fileInput = page.locator('input[type="file"]');
        const [uploaded] = await Promise.all([
          page.waitForResponse(
            (res) => res.url().includes(`/exams/${examId}/cover`) && res.request().method() === "POST",
          ),
          fileInput.setInputFiles(resolve(FIXTURE_DIR, fixture.name)),
        ]);
        expect(uploaded.status(), `${fixture.name}: ${await uploaded.text()}`).toBe(201);

        await page.getByRole("button", { name: "Điều chỉnh" }).click();
        const dialog = page.getByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
        await expect(dialog).toBeVisible();
        const mainImg = await waitForDialogImage(page, "cover-main");

        const sample = await mainImg.evaluate((node) => {
          const img = node as HTMLImageElement;
          const w = img.naturalWidth;
          const h = img.naturalHeight;
          const canvas = document.createElement("canvas");
          canvas.width = w;
          canvas.height = h;
          const ctx = canvas.getContext("2d");
          if (!ctx) throw new Error("2d context unavailable");
          ctx.drawImage(img, 0, 0, w, h);
          const pick = (rx: number, ry: number) => {
            const data = ctx.getImageData(Math.floor(w * rx), Math.floor(h * ry), 1, 1).data;
            return { r: data[0]!, g: data[1]!, b: data[2]! };
          };
          return {
            w,
            h,
            tl: pick(0.25, 0.25),
            tr: pick(0.75, 0.25),
            bl: pick(0.25, 0.75),
            br: pick(0.75, 0.75),
          };
        });

        expect(sample.w, `${fixture.name} landscape width`).toBeGreaterThan(sample.h);
        expect(sample.tl.r, `${fixture.name} TL red`).toBeGreaterThan(170);
        expect(sample.tl.g, `${fixture.name} TL red`).toBeLessThan(110);
        expect(sample.tl.b, `${fixture.name} TL red`).toBeLessThan(110);

        expect(sample.tr.g, `${fixture.name} TR green`).toBeGreaterThan(85);
        expect(sample.tr.r, `${fixture.name} TR green`).toBeLessThan(110);
        expect(sample.tr.b, `${fixture.name} TR green`).toBeLessThan(110);

        expect(sample.bl.b, `${fixture.name} BL blue`).toBeGreaterThan(130);
        expect(sample.bl.r, `${fixture.name} BL blue`).toBeLessThan(90);

        expect(sample.br.r, `${fixture.name} BR yellow`).toBeGreaterThan(190);
        expect(sample.br.g, `${fixture.name} BR yellow`).toBeGreaterThan(140);
        expect(sample.br.b, `${fixture.name} BR yellow`).toBeLessThan(110);

        await dialog.getByRole("button", { name: "Hủy" }).click();
        await expect(dialog).toBeHidden();
      }
    } finally {
      await api.api.dispose();
    }
  });

  test("ảnh 2:1 kéo hai trục, lưu, tải lại trang, mở lại giữ nguyên x và y; vừa khung 1366×768 và 1280×720; axe sạch", async ({
    browserName,
    context,
    page,
  }) => {
    await loginAdmin(context, "vi");
    const api = await adminApi();
    const examId = await createDraftExam(api, "2X1");
    try {
      await page.setViewportSize({ width: 1366, height: 768 });
      await page.goto(`${ADMIN_URL}/exams/${examId}/listing`);
      await expect(page.getByRole("form", { name: "Thông tin bán" })).toBeVisible();

      const [uploaded] = await Promise.all([
        page.waitForResponse(
          (res) => res.url().includes(`/exams/${examId}/cover`) && res.request().method() === "POST",
        ),
        page.locator('input[type="file"]').setInputFiles({
          name: "wide-2x1.png",
          mimeType: "image/png",
          buffer: makeSolidPng(800, 400),
        }),
      ]);
      expect(uploaded.status(), await uploaded.text()).toBe(201);

      await page.getByRole("button", { name: "Điều chỉnh" }).click();
      const dialog = page.getByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
      await expect(dialog).toBeVisible();
      await waitForDialogImage(page, "cover-main");
      await waitForDialogImage(page, "detail");

      for (const viewport of [
        { width: 1366, height: 768 },
        { width: 1280, height: 720 },
      ]) {
        await page.setViewportSize(viewport);
        await page.evaluate(
          () => new Promise<void>((resolveFrame) => requestAnimationFrame(() => requestAnimationFrame(() => resolveFrame()))),
        );
        const fit = await dialog.evaluate((el) => {
          const rect = el.getBoundingClientRect();
          const scrollable = [el as HTMLElement, ...el.querySelectorAll<HTMLElement>("*")]
            .filter((node) => {
              const overflowY = getComputedStyle(node).overflowY;
              return (overflowY === "auto" || overflowY === "scroll") && node.scrollHeight > node.clientHeight + 1;
            })
            .map(
              (node) =>
                `${node.tagName.toLowerCase()}.${node.className.toString().slice(0, 60)} (${node.scrollHeight}>${node.clientHeight})`,
            );
          return {
            top: rect.top,
            left: rect.left,
            bottom: rect.bottom,
            right: rect.right,
            scrollable,
            innerWidth: window.innerWidth,
            innerHeight: window.innerHeight,
          };
        });
        expect(fit.top, `${viewport.width}x${viewport.height} top`).toBeGreaterThanOrEqual(0);
        expect(fit.left, `${viewport.width}x${viewport.height} left`).toBeGreaterThanOrEqual(0);
        expect(fit.bottom, `${viewport.width}x${viewport.height} bottom`).toBeLessThanOrEqual(fit.innerHeight + 1);
        expect(fit.right, `${viewport.width}x${viewport.height} right`).toBeLessThanOrEqual(fit.innerWidth + 1);
        expect(fit.scrollable, `${viewport.width}x${viewport.height} no vertical scroll`).toEqual([]);
        await expect(dialog.getByRole("button", { name: "Lưu" })).toBeInViewport({ ratio: 1 });
      }

      const mainFrame = dialog.locator('[data-focus-frame="cover-main"]');
      const mainBox = (await mainFrame.boundingBox())!;
      await page.mouse.move(mainBox.x + mainBox.width / 2, mainBox.y + mainBox.height / 2);
      await page.mouse.down();
      await page.mouse.move(mainBox.x + mainBox.width / 2 - 40, mainBox.y + mainBox.height / 2, { steps: 6 });
      await page.mouse.up();

      const detailFrame = dialog.locator('[data-focus-frame="detail"]');
      const detailBox = (await detailFrame.boundingBox())!;
      await page.mouse.move(detailBox.x + detailBox.width / 2, detailBox.y + detailBox.height / 2);
      await page.mouse.down();
      await page.mouse.move(detailBox.x + detailBox.width / 2, detailBox.y + detailBox.height / 2 + 24, {
        steps: 6,
      });
      await page.mouse.up();

      const draggedPos = parseObjectPosition(
        await mainFrame.locator("img").evaluate((el) => (el as HTMLImageElement).style.objectPosition),
      );
      expect(draggedPos.x).toBeGreaterThan(60);
      expect(draggedPos.y).toBeLessThan(40);

      await page.addScriptTag({ path: AXE_SCRIPT_PATH });
      // Firefox 159 (playwright firefox-1572) crashes the tab when main-world axe-core reads dialog.ariaLabelledByElements after Playwright's UtilityWorld getByRole(..., { name }) reads it; disable only aria-dialog-name on Firefox (dialog name is already verified above).
      const axeOptions =
        browserName === "firefox" ? { rules: { "aria-dialog-name": { enabled: false } } } : undefined;
      const axeViolations = await dialog.evaluate(async (el, options) => {
        const axe = (window as unknown as {
          axe: {
            run: (
              context: Element,
              runOptions?: { rules?: Record<string, { enabled: boolean }> },
            ) => Promise<{ violations: Array<{ id: string; impact?: string | null; help: string }> }>;
          };
        }).axe;
        const result = options ? await axe.run(el, options) : await axe.run(el);
        return result.violations
          .filter((v) => v.impact === "critical" || v.impact === "serious")
          .map((v) => ({ id: v.id, impact: v.impact, help: v.help }));
      }, axeOptions);
      expect(axeViolations, JSON.stringify(axeViolations)).toEqual([]);

      await dialog.getByRole("button", { name: "Lưu" }).click();
      await expect(dialog).toBeHidden();

      const [savedResponse] = await Promise.all([
        page.waitForResponse(
          (res) => res.url().endsWith(`/exams/${examId}/listing`) && res.request().method() === "PUT",
        ),
        page.getByRole("button", { name: "Lưu nháp và thoát", exact: true }).click(),
      ]);
      expect(savedResponse.status(), await savedResponse.text()).toBe(200);
      const savedListing = (await savedResponse.json()) as { coverFocus?: { x: number; y: number } | null };
      expect(savedListing.coverFocus).not.toBeNull();
      expect(savedListing.coverFocus!.x).toBeGreaterThan(0.6);
      expect(savedListing.coverFocus!.y).toBeLessThan(0.4);

      await page.goto(`${ADMIN_URL}/exams/${examId}/listing`);
      const coverImg = page.getByRole("img", { name: "Ảnh bìa bài thi" });
      await expect(coverImg).toBeVisible();
      const reloadedThumbPos = parseObjectPosition(
        await coverImg.evaluate((el) => (el as HTMLImageElement).style.objectPosition),
      );
      expect(reloadedThumbPos.x).toBeCloseTo(savedListing.coverFocus!.x * 100, 1);
      expect(reloadedThumbPos.y).toBeCloseTo(savedListing.coverFocus!.y * 100, 1);

      await page.getByRole("button", { name: "Điều chỉnh" }).click();
      const reopened = page.getByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
      await expect(reopened).toBeVisible();
      const reopenedImg = await waitForDialogImage(page, "cover-main");
      const reopenedPos = parseObjectPosition(
        await reopenedImg.evaluate((el) => (el as HTMLImageElement).style.objectPosition),
      );
      expect(reopenedPos.x).toBeCloseTo(savedListing.coverFocus!.x * 100, 1);
      expect(reopenedPos.y).toBeCloseTo(savedListing.coverFocus!.y * 100, 1);
    } finally {
      await api.api.dispose();
    }
  });
});
