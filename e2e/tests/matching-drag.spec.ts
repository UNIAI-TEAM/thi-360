import { expect, test, type Browser, type BrowserContext, type CDPSession, type Locator, type Page } from "@playwright/test";
import path from "node:path";
import {
  auditElementOverflow,
  auditHorizontalOverflow,
  visualDir,
  type MatrixLang,
  type MatrixMode,
} from "./helpers/visual-matrix";

const WEB_URL = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");
const DEV_PASSWORD = process.env.THI360_DEV_PASSWORD ?? "Thi360@dev";
const DRAG_LABEL = { vi: "Kéo thả", en: "Drag and drop" } as const;

test.skip(process.env.E2E_USE_BUILT === "1", "trang thử chỉ có khi chạy dev");

let browser: Browser;
let sessionState: Awaited<ReturnType<BrowserContext["storageState"]>>;

async function loginStudent(page: Page): Promise<void> {
  await page.goto(`${WEB_URL}/login`);
  await page.getByLabel(/Tên đăng nhập hoặc email|Username or email/).fill("student01");
  await page.getByLabel(/Mật khẩu|Password/).fill(DEV_PASSWORD);
  await page.getByRole("button", { name: /^(Đăng nhập|Sign in)$/ }).click();
  await page.waitForURL((url) => !url.pathname.startsWith("/login"));
}

test.beforeAll(async ({ browser: sharedBrowser }) => {
  browser = sharedBrowser;
  const context = await browser.newContext();
  try {
    await loginStudent(await context.newPage());
    sessionState = await context.storageState();
  } finally {
    await context.close();
  }
});

async function openDragKit(options: {
  viewport: { width: number; height: number };
  hasTouch?: boolean;
  samples?: string[];
  mode?: MatrixMode;
  lang?: MatrixLang;
}): Promise<{ context: BrowserContext; page: Page }> {
  const mode = options.mode ?? "light";
  const lang = options.lang ?? "vi";
  const context = await browser.newContext({
    viewport: options.viewport,
    hasTouch: options.hasTouch ?? false,
    colorScheme: mode,
    locale: lang === "vi" ? "vi-VN" : "en-US",
  });
  await context.addCookies(sessionState.cookies);
  await context.addCookies([
    { name: "thi360_theme", value: mode, url: WEB_URL },
    { name: "thi360_locale", value: lang, url: WEB_URL },
  ]);
  const page = await context.newPage();
  const query = options.samples ? `?samples=${options.samples.join(",")}` : "";
  await page.goto(`${WEB_URL}/dev/question-kit${query}`);
  if (options.samples) {
    await expect(page.locator("[data-sample]")).toHaveCount(options.samples.length);
  }
  await page.getByRole("button", { name: DRAG_LABEL[lang], exact: true }).click();
  await expect(page.locator('[data-sample="matching"] [data-matching-slot]')).toHaveCount(4);
  await expect(page.locator('[data-sample="matchingRich"] [data-matching-slot]')).toHaveCount(6);
  await expect
    .poll(() =>
      page
        .locator('[data-sample="matchingRich"] img')
        .evaluateAll((imgs) => imgs.every((img) => (img as HTMLImageElement).complete)),
    )
    .toBe(true);
  await page.evaluate(() => document.fonts.ready);
  return { context, page };
}

async function boxCenter(locator: Locator): Promise<{ x: number; y: number }> {
  await locator.scrollIntoViewIfNeeded();
  const box = await locator.boundingBox();
  expect(box, "phần tử phải có kích thước hiển thị").not.toBeNull();
  return { x: box!.x + box!.width / 2, y: box!.y + box!.height / 2 };
}

async function dragByMouse(page: Page, from: Locator, to: { x: number; y: number }): Promise<void> {
  const start = await boxCenter(from);
  await page.mouse.move(start.x, start.y);
  await page.mouse.down();
  await page.mouse.move(start.x + 12, start.y, { steps: 3 });
  await page.mouse.move(to.x, to.y, { steps: 10 });
  await page.mouse.up();
}

async function readPairs(page: Page, sampleKey: string): Promise<Record<string, string | null>> {
  const raw = await page.getByTestId(`value-${sampleKey}`).textContent();
  return ((JSON.parse(raw ?? "{}") as { pairs?: Record<string, string | null> }).pairs ?? {});
}

async function expectButtonsAtLeast44(scope: Locator, scopeName: string): Promise<void> {
  const buttons = scope.locator("button");
  const count = await buttons.count();
  expect(count, `${scopeName} phải có nút`).toBeGreaterThan(0);
  for (let i = 0; i < count; i += 1) {
    const box = await buttons.nth(i).boundingBox();
    expect(box, `${scopeName}: nút thứ ${i} có kích thước`).not.toBeNull();
    expect(box!.width, `${scopeName}: nút thứ ${i} rộng >= 44`).toBeGreaterThanOrEqual(44);
    expect(box!.height, `${scopeName}: nút thứ ${i} cao >= 44`).toBeGreaterThanOrEqual(44);
  }
}

// @dnd-kit/core default autoScroll threshold is 20% of viewport height on top and bottom edges.
const AUTO_SCROLL_EDGE_RATIO = 0.2;
const NEUTRAL_ZONE_MIN_RATIO = 0.25;
const NEUTRAL_ZONE_MAX_RATIO = 0.75;
const ADJUST_TOP_EDGE_RATIO = 0.14;
const ADJUST_BOTTOM_EDGE_RATIO = 0.86;
const SLOT_CLEARANCE_PX = 8;
const SCROLL_STABLE_FRAMES = 5;
const MAX_SLOT_CENTER_ATTEMPTS = 6;
const AUTO_SCROLL_WAIT_TIMEOUT_MS = 5000;

interface SlotDragGeometry {
  scrollY: number;
  viewportWidth: number;
  viewportHeight: number;
  trayBottom: number;
  slotTop: number;
  slotBottom: number;
  slotLeft: number;
  slotRight: number;
  slotCenterX: number;
  slotCenterY: number;
}

async function dispatchTouchMove(cdp: CDPSession, x: number, y: number): Promise<void> {
  await cdp.send("Input.dispatchTouchEvent", {
    type: "touchMove",
    touchPoints: [{ x, y, id: 1 }],
  });
}

async function readSlotDragGeometry(page: Page, sampleKey: string, slotId: string): Promise<SlotDragGeometry> {
  const geo = await page.evaluate(
    ({ key, slot }) => {
      const trayEl = document.querySelector(`[data-sample="${key}"] [data-matching-tray]`);
      const slotEl = document.querySelector(`[data-sample="${key}"] [data-matching-slot="${slot}"]`);
      if (!trayEl || !slotEl) return null;
      const trayRect = trayEl.getBoundingClientRect();
      const slotRect = slotEl.getBoundingClientRect();
      return {
        scrollY: window.scrollY,
        viewportWidth: window.innerWidth,
        viewportHeight: window.innerHeight,
        trayBottom: trayRect.bottom,
        slotTop: slotRect.top,
        slotBottom: slotRect.bottom,
        slotLeft: slotRect.left,
        slotRight: slotRect.right,
        slotCenterX: slotRect.left + slotRect.width / 2,
        slotCenterY: slotRect.top + slotRect.height / 2,
      };
    },
    { key: sampleKey, slot: slotId },
  );
  expect(geo, `phải đọc được hình học của khay và ô ${slotId}`).not.toBeNull();
  return geo!;
}

function isSlotReadyInNeutralZone(geo: SlotDragGeometry): boolean {
  const neutralTop = geo.viewportHeight * NEUTRAL_ZONE_MIN_RATIO;
  const neutralBottom = geo.viewportHeight * NEUTRAL_ZONE_MAX_RATIO;
  return (
    geo.slotTop >= geo.trayBottom + SLOT_CLEARANCE_PX &&
    geo.slotBottom <= geo.viewportHeight &&
    geo.slotCenterY >= neutralTop &&
    geo.slotCenterY <= neutralBottom
  );
}

async function waitForScrollYToSettle(page: Page, stableFrames = SCROLL_STABLE_FRAMES): Promise<number> {
  let settledY = 0;
  await expect
    .poll(
      async () => {
        const result = await page.evaluate(
          (requiredFrames) =>
            new Promise<{ settled: boolean; scrollY: number }>((resolve) => {
              let prevY = window.scrollY;
              let steadyCount = 0;
              const step = () => {
                const currentY = window.scrollY;
                if (Math.abs(currentY - prevY) >= 0.5) {
                  resolve({ settled: false, scrollY: currentY });
                  return;
                }
                steadyCount += 1;
                if (steadyCount >= requiredFrames) {
                  resolve({ settled: true, scrollY: currentY });
                  return;
                }
                prevY = currentY;
                requestAnimationFrame(step);
              };
              requestAnimationFrame(step);
            }),
          stableFrames,
        );
        settledY = result.scrollY;
        return result.settled;
      },
      {
        message: `window.scrollY phải đứng yên qua ${stableFrames} khung hình liên tiếp`,
        intervals: [50, 100, 150, 200],
        timeout: AUTO_SCROLL_WAIT_TIMEOUT_MS,
      },
    )
    .toBe(true);
  return settledY;
}

test.describe("Ghép đôi kéo thả trên trang thử (T3)", () => {
  test("kéo chuột thật: đặt vào ô, thay thế, đổi chỗ, thả ra ngoài và kéo về khay (AC-1, AC-6)", async () => {
    const { context, page } = await openDragKit({ viewport: { width: 1280, height: 900 } });
    try {
      const sample = page.locator('[data-sample="matching"]');
      const slot1 = sample.locator('[data-matching-slot="l1"]');
      const slot2 = sample.locator('[data-matching-slot="l2"]');

      await dragByMouse(page, sample.locator('[data-matching-card="r2"]'), await boxCenter(slot1));
      expect(await readPairs(page, "matching")).toEqual({ l1: "r2", l2: null, l3: null, l4: null });

      await dragByMouse(page, sample.locator('[data-matching-card="r1"]'), await boxCenter(slot1));
      expect(await readPairs(page, "matching")).toEqual({ l1: "r1", l2: null, l3: null, l4: null });
      await expect(sample.locator('[data-matching-card="r2"]')).toBeVisible();

      await dragByMouse(page, sample.locator('[data-matching-card="r2"]'), await boxCenter(slot2));
      expect(await readPairs(page, "matching")).toEqual({ l1: "r1", l2: "r2", l3: null, l4: null });

      await dragByMouse(page, sample.locator('[data-matching-slot-button="l1"]'), await boxCenter(slot2));
      expect(await readPairs(page, "matching")).toEqual({ l1: "r2", l2: "r1", l3: null, l4: null });

      await dragByMouse(page, sample.locator('[data-matching-slot-button="l1"]'), { x: 8, y: 8 });
      expect(await readPairs(page, "matching")).toEqual({ l1: "r2", l2: "r1", l3: null, l4: null });

      const tray = sample.locator("[data-matching-tray]");
      await dragByMouse(page, sample.locator('[data-matching-slot-button="l1"]'), await boxCenter(tray));
      expect(await readPairs(page, "matching")).toEqual({ l1: null, l2: "r1", l3: null, l4: null });
    } finally {
      await context.close();
    }
  });

  test("390 px: focus bàn phím vào nút ô thả và nút bỏ ghép đang khuất sau khay ghim không bị che (R2-1)", async () => {
    const { context, page } = await openDragKit({ viewport: { width: 390, height: 844 } });
    try {
      const sample = page.locator('[data-sample="matching"]');
      const tray = sample.locator("[data-matching-tray]");
      const slotBtn1 = sample.locator('[data-matching-slot-button="l1"]');
      const slotBtn2 = sample.locator('[data-matching-slot-button="l2"]');

      await sample.locator('[data-matching-card="r1"]').click();
      await slotBtn1.click();
      expect(await readPairs(page, "matching")).toEqual({ l1: "r1", l2: null, l3: null, l4: null });

      await sample.evaluate((el) => el.scrollIntoView({ block: "start" }));
      const l1DocTop = await slotBtn1.evaluate((el) => el.getBoundingClientRect().top + window.scrollY);
      await page.evaluate((y) => window.scrollTo(0, y), l1DocTop - 120);

      const trayBefore = (await tray.boundingBox())!;
      const l1Before = (await slotBtn1.boundingBox())!;
      expect(trayBefore.y).toBeGreaterThanOrEqual(0);
      expect(trayBefore.y).toBeLessThan(32);
      expect(l1Before.y).toBeLessThan(trayBefore.y + trayBefore.height);

      await sample.locator('[data-matching-card="r5"]').evaluate((el) => (el as HTMLElement).focus({ preventScroll: true }));
      await page.keyboard.press("Tab");
      await expect(slotBtn1).toBeFocused();

      const trayAfter = (await tray.boundingBox())!;
      const l1After = (await slotBtn1.boundingBox())!;
      expect(l1After.y).toBeGreaterThanOrEqual(trayAfter.y + trayAfter.height);
      expect(l1After.y + l1After.height).toBeLessThanOrEqual(844);

      await page.evaluate((y) => window.scrollTo(0, y), l1DocTop - 120);
      const unpairBtn1 = sample.getByRole("button", { name: "Bỏ ghép mục 1" });
      const trayBefore2 = (await tray.boundingBox())!;
      const unpairBefore = (await unpairBtn1.boundingBox())!;
      expect(unpairBefore.y).toBeLessThan(trayBefore2.y + trayBefore2.height);

      await slotBtn2.evaluate((el) => (el as HTMLElement).focus({ preventScroll: true }));
      await page.keyboard.press("Shift+Tab");
      await expect(unpairBtn1).toBeFocused();

      const trayAfter2 = (await tray.boundingBox())!;
      const unpairAfter = (await unpairBtn1.boundingBox())!;
      expect(unpairAfter.y).toBeGreaterThanOrEqual(trayAfter2.y + trayAfter2.height);
      expect(unpairAfter.y + unpairAfter.height).toBeLessThanOrEqual(844);
    } finally {
      await context.close();
    }
  });

  test("ngữ cảnh cảm ứng hasTouch: bấm hai lượt và giữ 150 ms để kéo (AC-2, AC-4)", async () => {
    const { context, page } = await openDragKit({ viewport: { width: 390, height: 844 }, hasTouch: true });
    try {
      const sample = page.locator('[data-sample="matching"]');

      await sample.locator('[data-matching-card="r4"]').tap();
      await sample.locator('[data-matching-slot-button="l3"]').tap();
      expect(await readPairs(page, "matching")).toEqual({ l1: null, l2: null, l3: "r4", l4: null });

      const tray = sample.locator("[data-matching-tray]");
      await sample.evaluate((el) => el.scrollIntoView({ block: "start" }));
      let trayBox = (await tray.boundingBox())!;
      let from = await boxCenter(sample.locator('[data-matching-card="r1"]'));
      let to = await boxCenter(sample.locator('[data-matching-slot="l1"]'));
      expect(to.y).toBeGreaterThan(trayBox.y + trayBox.height);

      const cdp = await context.newCDPSession(page);
      try {
        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchStart",
          touchPoints: [{ x: from.x, y: from.y, id: 1 }],
        });
        await page.waitForTimeout(30);
        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchMove",
          touchPoints: [{ x: from.x, y: from.y + 40, id: 1 }],
        });
        await expect(page.locator("[data-matching-drag-overlay]")).toHaveCount(0);
        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchEnd",
          touchPoints: [],
        });
        expect(await readPairs(page, "matching")).toEqual({ l1: null, l2: null, l3: "r4", l4: null });

        await sample.evaluate((el) => el.scrollIntoView({ block: "start" }));
        trayBox = (await tray.boundingBox())!;
        from = await boxCenter(sample.locator('[data-matching-card="r1"]'));
        to = await boxCenter(sample.locator('[data-matching-slot="l1"]'));
        expect(to.y).toBeGreaterThan(trayBox.y + trayBox.height);

        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchStart",
          touchPoints: [{ x: from.x, y: from.y, id: 1 }],
        });
        await page.waitForTimeout(200);
        const steps = 8;
        for (let i = 1; i <= steps; i += 1) {
          const x = from.x + ((to.x - from.x) * i) / steps;
          const y = from.y + ((to.y - from.y) * i) / steps;
          await cdp.send("Input.dispatchTouchEvent", {
            type: "touchMove",
            touchPoints: [{ x, y, id: 1 }],
          });
          await page.waitForTimeout(20);
        }
        await expect(page.locator("[data-matching-drag-overlay]")).toBeVisible();
        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchEnd",
          touchPoints: [],
        });
      } finally {
        await cdp.detach();
      }
      expect(await readPairs(page, "matching")).toEqual({ l1: "r1", l2: null, l3: "r4", l4: null });
    } finally {
      await context.close();
    }
  });

  test("390 px cảm ứng: l1 khuất sau khay ghim, giữ thẻ kéo lên sát mép trên tự cuộn rồi thả vào l1", async () => {
    const { context, page } = await openDragKit({ viewport: { width: 390, height: 844 }, hasTouch: true });
    try {
      const sample = page.locator('[data-sample="matching"]');
      const tray = sample.locator("[data-matching-tray]");
      const cardR1 = sample.locator('[data-matching-card="r1"]');
      const slot1 = sample.locator('[data-matching-slot="l1"]');
      const overlay = page.locator("[data-matching-drag-overlay]");

      const l1DocTop = await slot1.evaluate((el) => el.getBoundingClientRect().top + window.scrollY);
      await page.evaluate((y) => window.scrollTo(0, y), l1DocTop - 120);

      const trayBox = (await tray.boundingBox())!;
      const l1Box = (await slot1.boundingBox())!;
      expect(trayBox.y).toBeGreaterThanOrEqual(0);
      expect(trayBox.y).toBeLessThan(32);
      expect(l1Box.y).toBeLessThan(trayBox.y + trayBox.height);

      const fromBox = (await cardR1.boundingBox())!;
      const from = { x: fromBox.x + fromBox.width / 2, y: fromBox.y + fromBox.height / 2 };
      expect(from.y).toBeGreaterThan(40);
      expect(from.y).toBeLessThan(trayBox.y + trayBox.height);

      const beforeScrollY = await page.evaluate(() => window.scrollY);
      const cdp = await context.newCDPSession(page);
      try {
        const parkAndSettle = async () => {
          const viewport = await page.evaluate(() => ({
            width: window.innerWidth,
            height: window.innerHeight,
          }));
          const neutral = { x: viewport.width / 2, y: viewport.height / 2 };
          await dispatchTouchMove(cdp, neutral.x, neutral.y);
          await waitForScrollYToSettle(page);
          const geo = await readSlotDragGeometry(page, "matching", "l1");
          return { geo, neutral };
        };

        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchStart",
          touchPoints: [{ x: from.x, y: from.y, id: 1 }],
        });
        await expect(overlay).toBeVisible();

        for (let i = 1; i <= 6; i += 1) {
          const y = from.y + ((24 - from.y) * i) / 6;
          await dispatchTouchMove(cdp, from.x, y);
        }
        await expect(overlay).toBeVisible();

        await page.waitForFunction(
          ({ initialScrollY, clearance }) => {
            const trayEl = document.querySelector('[data-sample="matching"] [data-matching-tray]');
            const slotEl = document.querySelector('[data-sample="matching"] [data-matching-slot="l1"]');
            if (!trayEl || !slotEl) return false;
            const trayRect = trayEl.getBoundingClientRect();
            const slotRect = slotEl.getBoundingClientRect();
            return window.scrollY < initialScrollY && slotRect.top >= trayRect.bottom + clearance;
          },
          { initialScrollY: beforeScrollY, clearance: SLOT_CLEARANCE_PX },
          { timeout: AUTO_SCROLL_WAIT_TIMEOUT_MS },
        );

        let { geo, neutral } = await parkAndSettle();

        for (let attempt = 1; !isSlotReadyInNeutralZone(geo); attempt += 1) {
          const neutralTop = geo.viewportHeight * NEUTRAL_ZONE_MIN_RATIO;
          const neutralBottom = geo.viewportHeight * NEUTRAL_ZONE_MAX_RATIO;
          if (attempt > MAX_SLOT_CENTER_ATTEMPTS) {
            throw new Error(
              `Không đưa được ô l1 vào vùng trung tính [${neutralTop}, ${neutralBottom}] sau ${MAX_SLOT_CENTER_ATTEMPTS} lượt ` +
                `(scrollY=${geo.scrollY}, trayBottom=${geo.trayBottom}, slotTop=${geo.slotTop}, slotBottom=${geo.slotBottom}, slotCenterY=${geo.slotCenterY})`,
            );
          }

          if (geo.slotTop < geo.trayBottom + SLOT_CLEARANCE_PX || geo.slotCenterY < neutralTop) {
            await dispatchTouchMove(cdp, neutral.x, geo.viewportHeight * ADJUST_TOP_EDGE_RATIO);
            await page.waitForFunction(
              ({ minCenterY, clearance }) => {
                const trayEl = document.querySelector('[data-sample="matching"] [data-matching-tray]');
                const slotEl = document.querySelector('[data-sample="matching"] [data-matching-slot="l1"]');
                if (!trayEl || !slotEl) return false;
                const trayRect = trayEl.getBoundingClientRect();
                const slotRect = slotEl.getBoundingClientRect();
                const centerY = slotRect.top + slotRect.height / 2;
                return slotRect.top >= trayRect.bottom + clearance && centerY >= minCenterY;
              },
              { minCenterY: neutralTop, clearance: SLOT_CLEARANCE_PX },
              { timeout: AUTO_SCROLL_WAIT_TIMEOUT_MS },
            );
          } else {
            await dispatchTouchMove(cdp, neutral.x, geo.viewportHeight * ADJUST_BOTTOM_EDGE_RATIO);
            await page.waitForFunction(
              (maxCenterY) => {
                const slotEl = document.querySelector('[data-sample="matching"] [data-matching-slot="l1"]');
                if (!slotEl) return false;
                const slotRect = slotEl.getBoundingClientRect();
                const centerY = slotRect.top + slotRect.height / 2;
                return centerY <= maxCenterY && slotRect.bottom <= window.innerHeight;
              },
              neutralBottom,
              { timeout: AUTO_SCROLL_WAIT_TIMEOUT_MS },
            );
          }

          ({ geo, neutral } = await parkAndSettle());
        }

        expect(geo.scrollY).toBeLessThan(beforeScrollY);
        expect(geo.slotTop).toBeGreaterThanOrEqual(geo.trayBottom);
        expect(geo.slotCenterY).toBeGreaterThan(geo.viewportHeight * AUTO_SCROLL_EDGE_RATIO);
        expect(geo.slotCenterY).toBeLessThan(geo.viewportHeight * (1 - AUTO_SCROLL_EDGE_RATIO));

        const dropPoint = { x: geo.slotCenterX, y: geo.slotCenterY };
        const settledScrollY = geo.scrollY;
        if (Math.abs(dropPoint.x - neutral.x) < 1 && Math.abs(dropPoint.y - neutral.y) < 1) {
          await dispatchTouchMove(cdp, dropPoint.x + 2, dropPoint.y);
        }
        await dispatchTouchMove(cdp, dropPoint.x, dropPoint.y);
        await expect(overlay).toBeVisible();

        await expect
          .poll(
            () =>
              page.evaluate(
                ({ x, y, expectedScrollY }) => {
                  const trayEl = document.querySelector('[data-sample="matching"] [data-matching-tray]');
                  const slotEl = document.querySelector('[data-sample="matching"] [data-matching-slot="l1"]');
                  if (!trayEl || !slotEl) return null;
                  const trayRect = trayEl.getBoundingClientRect();
                  const slotRect = slotEl.getBoundingClientRect();
                  return {
                    // MatchingSlotRow applies border-2 without border-dashed exclusively when isOver && !locked.
                    isOver: slotEl.classList.contains("border-2") && !slotEl.classList.contains("border-dashed"),
                    insideLiveRect: x >= slotRect.left && x <= slotRect.right && y >= slotRect.top && y <= slotRect.bottom,
                    belowTray: slotRect.top >= trayRect.bottom,
                    scrollStable: Math.abs(window.scrollY - expectedScrollY) < 1,
                  };
                },
                { x: dropPoint.x, y: dropPoint.y, expectedScrollY: settledScrollY },
              ),
            {
              message: "ô l1 phải hiện trạng thái isOver và nằm dưới ngón tay trong rect sống trước khi thả",
              intervals: [25, 50, 100],
              timeout: AUTO_SCROLL_WAIT_TIMEOUT_MS,
            },
          )
          .toEqual({
            isOver: true,
            insideLiveRect: true,
            belowTray: true,
            scrollStable: true,
          });

        await cdp.send("Input.dispatchTouchEvent", {
          type: "touchEnd",
          touchPoints: [],
        });
      } finally {
        await cdp.detach();
      }
      await expect.poll(() => readPairs(page, "matching")).toEqual({ l1: "r1", l2: null, l3: null, l4: null });
    } finally {
      await context.close();
    }
  });

  for (const mode of ["light", "dark"] as const) {
    for (const lang of ["vi", "en"] as const) {
      test(`320 px và cỡ chữ 200 % (${mode}-${lang}): không cuộn ngang, nút >= 44 px, khay ghim và ảnh (AC-4)`, async () => {
        const { context, page } = await openDragKit({
          viewport: { width: 320, height: 640 },
          hasTouch: true,
          samples: ["matching", "matchingRich"],
          mode,
          lang,
        });
        try {
          await page.evaluate(() => {
            document.documentElement.style.fontSize = "200%";
          });
          await page.evaluate(() => document.fonts.ready);

          const matching = page.locator('[data-sample="matching"]');
          await matching.locator('[data-matching-card="r1"]').tap();
          await matching.locator('[data-matching-slot-button="l1"]').tap();
          expect(await readPairs(page, "matching")).toEqual({ l1: "r1", l2: null, l3: null, l4: null });

          const rich = page.locator('[data-sample="matchingRich"]');
          await rich.locator('[data-matching-card="mr-r1"]').tap();
          await rich.locator('[data-matching-slot-button="mr-l1"]').tap();
          expect(await readPairs(page, "matchingRich")).toEqual({
            "mr-l1": "mr-r1",
            "mr-l2": null,
            "mr-l3": null,
            "mr-l4": null,
            "mr-l5": null,
            "mr-l6": null,
          });

          const overflow = await auditHorizontalOverflow(page);
          expect(overflow.offenders).toEqual([]);
          expect(overflow.scrollWidth).toBeLessThanOrEqual(overflow.clientWidth);
          expect(await auditElementOverflow(page, { scope: '[data-sample="matching"]' })).toEqual([]);
          expect(await auditElementOverflow(page, { scope: '[data-sample="matchingRich"]' })).toEqual([]);

          await expectButtonsAtLeast44(matching, "matching");
          await expectButtonsAtLeast44(rich, "matchingRich");

          await matching.evaluate((el) => el.scrollIntoView({ block: "start" }));
          await matching.screenshot({
            path: path.join(visualDir(), `matching-drag-320-200pct-matching-${mode}-${lang}.png`),
          });

          await rich.evaluate((el) => el.scrollIntoView({ block: "start" }));
          await rich.screenshot({
            path: path.join(visualDir(), `matching-drag-320-200pct-matchingRich-${mode}-${lang}.png`),
          });

          if (mode === "light" && lang === "vi") {
            const tray = rich.locator("[data-matching-tray]");
            expect(await tray.evaluate((el) => getComputedStyle(el).position)).toBe("sticky");

            await rich.evaluate((el) => el.scrollIntoView({ block: "start" }));
            const trayDocTop = await tray.evaluate((el) => el.getBoundingClientRect().top + window.scrollY);
            await page.evaluate((y) => window.scrollTo(0, y), trayDocTop + 240);
            const richAfter = (await rich.boundingBox())!;
            const trayBox = (await tray.boundingBox())!;
            expect(richAfter.y).toBeLessThan(0);
            expect(trayBox.y).toBeGreaterThanOrEqual(0);
            expect(trayBox.y).toBeLessThan(64);
          }
        } finally {
          await context.close();
        }
      });
    }
  }

  test("tự cuộn khi kéo thẻ sát mép dưới khung nhìn (AC-4)", async () => {
    const { context, page } = await openDragKit({ viewport: { width: 1280, height: 420 } });
    try {
      const rich = page.locator('[data-sample="matchingRich"]');
      await rich.evaluate((el) => el.scrollIntoView({ block: "start" }));
      const start = await boxCenter(rich.locator('[data-matching-card="mr-r1"]'));
      const beforeY = await page.evaluate(() => window.scrollY);

      await page.mouse.move(start.x, start.y);
      await page.mouse.down();
      await page.mouse.move(start.x + 10, start.y, { steps: 3 });
      await page.mouse.move(start.x, 412, { steps: 8 });
      await page.waitForTimeout(350);
      await page.mouse.up();

      const afterY = await page.evaluate(() => window.scrollY);
      expect(afterY).toBeGreaterThan(beforeY);
    } finally {
      await context.close();
    }
  });

  test("công thức hóa học \\ce{H2SO4} và ảnh vẽ đủ ở khay, lúc kéo và trong ô (AC-5)", async () => {
    const { context, page } = await openDragKit({ viewport: { width: 1280, height: 900 } });
    try {
      const rich = page.locator('[data-sample="matchingRich"]');
      const cardMath = rich.locator('[data-matching-card="mr-r1"]');
      const cardImg = rich.locator('[data-matching-card="mr-r2"]');
      const slot1 = rich.locator('[data-matching-slot="mr-l1"]');
      const slot2 = rich.locator('[data-matching-slot="mr-l2"]');

      await expect(cardMath.locator(".katex")).toHaveCount(1);
      await expect(rich.locator(".math-error")).toHaveCount(0);
      await expect(rich).not.toContainText("\\(\\ce{H2SO4}\\)");
      await expect(cardImg.locator('img[src="/logo.svg"]')).toHaveCount(1);
      expect(
        await cardImg.locator('img[src="/logo.svg"]').evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0),
      ).toBe(true);

      const fromMath = await boxCenter(cardMath);
      const toSlot1 = await boxCenter(slot1);
      await page.mouse.move(fromMath.x, fromMath.y);
      await page.mouse.down();
      await page.mouse.move(fromMath.x + 12, fromMath.y, { steps: 3 });
      await page.mouse.move(toSlot1.x, toSlot1.y, { steps: 8 });
      await expect(page.locator("[data-matching-drag-overlay] .katex")).toHaveCount(1);
      await page.screenshot({ path: path.join(visualDir(), "matching-drag-ac5-math-overlay.png") });
      await page.mouse.up();
      await expect(slot1.locator(".katex")).toHaveCount(1);
      await rich.screenshot({ path: path.join(visualDir(), "matching-drag-ac5-math-in-slot.png") });

      const fromImg = await boxCenter(cardImg);
      const toSlot2 = await boxCenter(slot2);
      await page.mouse.move(fromImg.x, fromImg.y);
      await page.mouse.down();
      await page.mouse.move(fromImg.x + 12, fromImg.y, { steps: 3 });
      await page.mouse.move(toSlot2.x, toSlot2.y, { steps: 8 });
      const overlayImg = page.locator('[data-matching-drag-overlay] img[src="/logo.svg"]');
      await expect(overlayImg).toHaveCount(1);
      expect(await overlayImg.evaluate((el: HTMLImageElement) => el.complete && el.naturalWidth > 0)).toBe(true);
      await page.screenshot({ path: path.join(visualDir(), "matching-drag-ac5-image-overlay.png") });
      await page.mouse.up();
      await expect(slot2.locator('img[src="/logo.svg"]')).toHaveCount(1);
      await rich.screenshot({ path: path.join(visualDir(), "matching-drag-ac5-image-in-slot.png") });
    } finally {
      await context.close();
    }
  });
});
