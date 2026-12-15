import { expect, test } from "@playwright/test";
import { deflateSync } from "node:zlib";
import { adminApi, ADMIN_URL, loginAdmin, RUN_ID, type AdminApi } from "./helpers/editor-qa";

const TAG = `A4PERF-${RUN_ID}`.toUpperCase();
const admin = (path: string) => `${ADMIN_URL}/api/v1/admin${path}`;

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

function makeWidePng(width: number, height: number): Buffer {
  const row = Buffer.concat([Buffer.from([0]), Buffer.alloc(width * 3, 0x55)]);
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

async function createDraftExam(api: AdminApi): Promise<string> {
  const name = `${TAG}-DRAG`;
  const created = await api.api.post(admin("/exams"), {
    headers: { ...api.headers, "idempotency-key": crypto.randomUUID() },
    data: { code: name.slice(0, 30), name, kind: "HSA", scope: "FULL" },
  });
  expect(created.status(), await created.text()).toBe(201);
  return ((await created.json()) as { id: string }).id;
}

test.describe("A4 · Hiệu năng kéo trình chỉnh vị trí ảnh bìa (AC-7)", () => {
  test("kéo liên tục 1 giây không có tác vụ dài > 50 ms", async ({ context, page }) => {
    await loginAdmin(context, "vi");
    const api = await adminApi();
    const examId = await createDraftExam(api);
    try {
      await page.goto(`${ADMIN_URL}/exams/${examId}/listing`);
      await expect(page.getByRole("form", { name: "Thông tin bán" })).toBeVisible();

      const [uploaded] = await Promise.all([
        page.waitForResponse(
          (res) => res.url().includes(`/exams/${examId}/cover`) && res.request().method() === "POST",
        ),
        page.locator('input[type="file"]').setInputFiles({
          name: "perf-2x1.png",
          mimeType: "image/png",
          buffer: makeWidePng(1600, 800),
        }),
      ]);
      expect(uploaded.status(), await uploaded.text()).toBe(201);

      await page.getByRole("button", { name: "Điều chỉnh" }).click();
      const dialog = page.getByRole("dialog", { name: "Điều chỉnh ảnh bìa" });
      await expect(dialog).toBeVisible();

      const mainFrame = dialog.locator('[data-focus-frame="cover-main"]');
      const mainImg = mainFrame.locator("img");
      await mainImg.evaluate(async (node) => {
        const el = node as HTMLImageElement;
        if (!el.complete || el.naturalWidth === 0) {
          await new Promise<void>((resolveLoad, rejectLoad) => {
            el.addEventListener("load", () => resolveLoad(), { once: true });
            el.addEventListener("error", () => rejectLoad(new Error("image failed to load")), { once: true });
          });
        }
      });

      const box = (await mainFrame.boundingBox())!;
      const startX = box.x + box.width / 2;
      const startY = box.y + box.height / 2;

      await page.evaluate(() => {
        const win = window as unknown as {
          __a4LongTasks?: Array<{ duration: number; startTime: number }>;
          __a4PerfObserver?: PerformanceObserver;
        };
        win.__a4LongTasks = [];
        const observer = new PerformanceObserver((list) => {
          for (const entry of list.getEntries()) {
            win.__a4LongTasks?.push({ duration: entry.duration, startTime: entry.startTime });
          }
        });
        observer.observe({ type: "longtask", buffered: false });
        win.__a4PerfObserver = observer;
      });

      const beforePos = await mainImg.evaluate((el) => (el as HTMLImageElement).style.objectPosition);
      const startedAt = Date.now();
      await page.mouse.move(startX, startY);
      await page.mouse.down();

      let step = 0;
      let sawDistinctPosition = false;
      while (Date.now() - startedAt < 1050) {
        const offset = Math.round(Math.sin(step * 0.25) * 45);
        await page.mouse.move(startX + offset, startY);
        if (!sawDistinctPosition && step > 3) {
          const currentPos = await mainImg.evaluate((el) => (el as HTMLImageElement).style.objectPosition);
          if (currentPos !== beforePos) sawDistinctPosition = true;
        }
        step += 1;
        await page.waitForTimeout(16);
      }

      await page.mouse.up();
      const elapsedMs = Date.now() - startedAt;

      const longTasks = await page.evaluate(async () => {
        await new Promise<void>((r) => requestAnimationFrame(() => requestAnimationFrame(() => r())));
        const win = window as unknown as {
          __a4LongTasks?: Array<{ duration: number; startTime: number }>;
          __a4PerfObserver?: PerformanceObserver;
        };
        win.__a4PerfObserver?.disconnect();
        return win.__a4LongTasks ?? [];
      });

      expect(elapsedMs).toBeGreaterThanOrEqual(1000);
      expect(sawDistinctPosition).toBe(true);
      const over50 = longTasks.filter((entry) => entry.duration > 50);
      expect(over50, `Long tasks > 50ms: ${JSON.stringify(over50)}`).toEqual([]);
    } finally {
      await api.api.dispose();
    }
  });
});
