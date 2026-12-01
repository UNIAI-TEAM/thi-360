import { randomUUID } from "node:crypto";
import { expect, test, type Browser, type BrowserContext, type Locator, type Page, type Request } from "@playwright/test";
import {
  advanceTestClock,
  ensureDsReady,
  getAttemptStateApi,
  getTestClockNow,
  purchaseExamViaUi,
  readAttemptDraftsIdb,
  resetTestClock,
  resolveActiveDeadlineIso,
  startAttemptFromPrepare,
  waitForSavedStatus,
} from "./helpers/attempt-fixtures";
import { ADMIN_URL, adminApi, createKnowledgeTree, loginAdmin } from "./helpers/editor-qa";
import { createVerifiedAccount, submitLoginForm, WEB_URL, type E2eAccount } from "./helpers/mail";
import { createReadyQuestions } from "./helpers/wave-2b";

/** V-SAT Tiếng Anh của bộ dữ liệu: Phần III có 5 câu Ghép đôi. */
const EXAM_CODE = "DS-VSAT-ANH";
/** Dài hơn mọi khoảng gom trước khi lưu của `save-queue` (800 ms cho câu, 400 ms cho vị trí). */
const NO_SAVE_WINDOW_MS = 1_500;
/** Phiên cũ biết mình bị thay ở nhịp giữ phiên kế tiếp (30 giây một nhịp). */
const HEARTBEAT_TIMEOUT_MS = 50_000;

type Pairs = Record<string, string>;
type HoldBy = "bấm" | "kéo chuột";

interface MatchingItemView {
  itemId: string;
  questionType?: string;
  answerSeq?: number;
  answer?: { type: string; pairs?: Pairs } | null;
  questionBody?: { left?: Array<{ id: string }>; right?: Array<{ id: string }> };
}

interface MatchingTarget {
  itemId: string;
  left: string[];
  right: string[];
}

interface AnswerChange {
  itemId: string;
  seq: number;
  answer: { type: string; pairs?: Pairs } | null;
}

interface PutRecorder {
  count: () => number;
  pairsOf: (itemId: string) => Pairs[];
  sessionId: () => string;
}

interface Session {
  account: E2eAccount;
  context: BrowserContext;
  page: Page;
  attemptId: string;
  target: MatchingTarget;
  puts: PutRecorder;
}

function recordPuts(page: Page, attemptId: string): PutRecorder {
  const bodies: Array<{ changes?: AnswerChange[] }> = [];
  let sessionId = "";
  page.on("request", (request: Request) => {
    if (request.method() !== "PUT") return;
    if (new URL(request.url()).pathname !== `/api/v1/me/attempts/${attemptId}/answers`) return;
    sessionId = request.headers()["x-attempt-session"] ?? sessionId;
    bodies.push(request.postDataJSON() as { changes?: AnswerChange[] });
  });
  return {
    count: () => bodies.length,
    pairsOf: (itemId) =>
      bodies
        .flatMap((body) => body.changes ?? [])
        .filter((change) => change.itemId === itemId)
        .map((change) => change.answer?.pairs ?? {}),
    sessionId: () => sessionId,
  };
}

async function readMatchingItems(page: Page, attemptId: string): Promise<MatchingItemView[]> {
  const state = (await getAttemptStateApi(page.request, attemptId)) as unknown as {
    parts: Array<{ items?: MatchingItemView[] }>;
  };
  return state.parts.flatMap((part) => part.items ?? []).filter((item) => item.questionType === "MATCHING");
}

async function readServerPairs(page: Page, attemptId: string, itemId: string): Promise<Pairs> {
  const item = (await readMatchingItems(page, attemptId)).find((entry) => entry.itemId === itemId);
  expect(item, "máy chủ phải trả câu Ghép đôi của lượt").toBeTruthy();
  return item!.answer?.pairs ?? {};
}

/** Mã mục (l1, r1…) lặp giữa các câu Ghép đôi nên mọi thao tác phải nằm trong đúng câu. */
function boardOf(page: Page, target: MatchingTarget): Locator {
  return page.locator(`section[aria-labelledby="${target.itemId}-title"]`);
}

const cardOf = (board: Locator, id: string) => board.locator(`[data-matching-card="${id}"]`);
const slotOf = (board: Locator, id: string) => board.locator(`[data-matching-slot="${id}"]`);
const slotButtonOf = (board: Locator, id: string) => board.locator(`[data-matching-slot-button="${id}"]`);
const overlayOf = (page: Page) => page.locator("[data-matching-drag-overlay]");

async function waitForBoard(page: Page, target: MatchingTarget): Promise<Locator> {
  const board = boardOf(page, target);
  await expect(board.locator("[data-matching-slot]")).toHaveCount(target.left.length, { timeout: 20_000 });
  await expect(board.locator('[role="combobox"]')).toHaveCount(0);
  return board;
}

async function openMatchingAttempt(
  browser: Browser,
  tag: string,
  options: { viewport?: { width: number; height: number }; hasTouch?: boolean } = {},
): Promise<Session> {
  const { account, cookies } = await createVerifiedAccount(`match.${tag}`);
  const context = await browser.newContext({
    viewport: options.viewport ?? { width: 1280, height: 900 },
    hasTouch: options.hasTouch ?? false,
  });
  await context.addCookies(cookies);
  const page = await context.newPage();
  const { entitlementId } = await purchaseExamViaUi(page, EXAM_CODE);
  const attemptId = await startAttemptFromPrepare(page, entitlementId);
  const puts = recordPuts(page, attemptId);
  const items = await readMatchingItems(page, attemptId);
  expect(items.length, "đề V-SAT phải có câu Ghép đôi").toBeGreaterThan(0);
  const first = items[0]!;
  const target = {
    itemId: first.itemId,
    left: (first.questionBody?.left ?? []).map((entry) => entry.id),
    right: (first.questionBody?.right ?? []).map((entry) => entry.id),
  };
  expect(target.left.length).toBeGreaterThanOrEqual(3);
  expect(target.right.length).toBeGreaterThanOrEqual(3);
  await waitForBoard(page, target);
  return { account, context, page, attemptId, target, puts };
}

async function waitForScrollToSettle(page: Page): Promise<void> {
  await expect
    .poll(() =>
      page.evaluate(
        () =>
          new Promise<boolean>((resolve) => {
            const startY = window.scrollY;
            let frames = 0;
            const step = () => {
              if (Math.abs(window.scrollY - startY) >= 0.5) {
                resolve(false);
                return;
              }
              frames += 1;
              if (frames >= 5) {
                resolve(true);
                return;
              }
              requestAnimationFrame(step);
            };
            requestAnimationFrame(step);
          }),
      ),
    )
    .toBe(true);
}

async function centerOf(locator: Locator): Promise<{ x: number; y: number }> {
  const box = await locator.boundingBox();
  expect(box, "phần tử phải có kích thước hiển thị").not.toBeNull();
  return { x: box!.x + box!.width / 2, y: box!.y + box!.height / 2 };
}

/** Nhấn giữ một thẻ bằng chuột và đưa tới trên ô; chưa thả. */
async function holdByMouse(page: Page, board: Locator, from: Locator, slotId: string): Promise<void> {
  await slotOf(board, slotId).evaluate((el) => el.scrollIntoView({ block: "center", behavior: "instant" }));
  await waitForScrollToSettle(page);
  const start = await centerOf(from);
  const end = await centerOf(slotOf(board, slotId));
  await page.mouse.move(start.x, start.y);
  await page.mouse.down();
  await page.mouse.move(start.x + 12, start.y, { steps: 3 });
  await page.mouse.move(end.x, end.y, { steps: 10 });
  await expect(overlayOf(page)).toBeVisible();
  await expect(slotOf(board, slotId)).toHaveAttribute("data-slot-over", "true");
}

async function placeByMouse(page: Page, board: Locator, from: Locator, slotId: string): Promise<void> {
  await holdByMouse(page, board, from, slotId);
  await page.mouse.up();
  await expect(overlayOf(page)).toHaveCount(0);
}

async function liftByClick(board: Locator, cardId: string): Promise<void> {
  await cardOf(board, cardId).click();
  await expect(cardOf(board, cardId)).toHaveAttribute("aria-pressed", "true");
}

async function placeByTwoClicks(board: Locator, cardId: string, slotId: string): Promise<void> {
  await liftByClick(board, cardId);
  await slotButtonOf(board, slotId).click();
}

async function hold(session: Session, by: HoldBy, cardId: string, slotId: string): Promise<void> {
  const board = boardOf(session.page, session.target);
  if (by === "kéo chuột") await holdByMouse(session.page, board, cardOf(board, cardId), slotId);
  else await liftByClick(board, cardId);
}

/** Sau mốc khóa: thả chuột (nếu đang kéo), bấm ô, rồi Enter. Bảng có thể đã bị gỡ khỏi trang. */
async function releaseAfterLock(page: Page, target: MatchingTarget, by: HoldBy, slotId: string): Promise<void> {
  if (by === "kéo chuột") await page.mouse.up();
  await page.evaluate(
    ({ itemId, slot }) => {
      document
        .querySelector<HTMLElement>(`section[aria-labelledby="${itemId}-title"] [data-matching-slot-button="${slot}"]`)
        ?.click();
    },
    { itemId: target.itemId, slot: slotId },
  );
  await page.keyboard.press("Enter");
}

/** Chờ hết khoảng gom lưu: cách duy nhất chứng minh không có yêu cầu nào phát ra. */
async function expectNoSaveAfter(page: Page, puts: PutRecorder, before: number): Promise<void> {
  await page.waitForTimeout(NO_SAVE_WINDOW_MS);
  expect(puts.count(), "không được gửi yêu cầu lưu nào sau mốc khóa").toBe(before);
}

/** Đặt sẵn một cặp và chờ máy chủ nhận, làm giá trị gốc để so sau mốc khóa. */
async function saveBaseline(session: Session): Promise<Pairs> {
  const { page, attemptId, target } = session;
  const baseline = { [target.left[0]!]: target.right[0]! };
  await placeByTwoClicks(boardOf(page, target), target.right[0]!, target.left[0]!);
  await expect.poll(() => readServerPairs(page, attemptId, target.itemId)).toEqual(baseline);
  await waitForSavedStatus(page);
  return baseline;
}

async function studentWriteHeaders(page: Page): Promise<Record<string, string>> {
  const cookies = await page.context().cookies(WEB_URL);
  const xsrf = cookies.find((cookie) => cookie.name === "thi360_xsrf")?.value ?? "";
  expect(xsrf, "phải có cookie thi360_xsrf").toBeTruthy();
  return { origin: WEB_URL, "x-xsrf-token": xsrf };
}

test.describe("UNI-2950 · Ghép đôi bằng kéo thả khi làm bài", () => {
  test.setTimeout(180_000);

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(300_000);
    await ensureDsReady(browser);
  });

  test("AC-1: ghép bằng kéo chuột, bấm hai lượt, bàn phím và bỏ ghép; thân lưu đúng, tải lại còn nguyên", async ({
    browser,
  }) => {
    const session = await openMatchingAttempt(browser, "ac1");
    const { page, attemptId, target, puts } = session;
    const [l1, l2, l3] = target.left as [string, string, string];
    const [r1, r2, r3] = target.right as [string, string, string];
    try {
      const board = boardOf(page, target);
      const expectLastPut = (pairs: Pairs) =>
        expect.poll(() => puts.pairsOf(target.itemId).at(-1) ?? null).toEqual(pairs);

      await placeByMouse(page, board, cardOf(board, r1), l1);
      await expectLastPut({ [l1]: r1 });

      await placeByTwoClicks(board, r2, l2);
      await expectLastPut({ [l1]: r1, [l2]: r2 });

      await cardOf(board, r3).focus();
      await page.keyboard.press("Enter");
      await expect(cardOf(board, r3)).toHaveAttribute("aria-pressed", "true");
      await slotButtonOf(board, l3).focus();
      await page.keyboard.press("Enter");
      await expectLastPut({ [l1]: r1, [l2]: r2, [l3]: r3 });

      // Mũi tên chỉ đi trong bảng ghép, không chuyển câu.
      await slotButtonOf(board, l1).focus();
      await page.keyboard.press("ArrowDown");
      await expect(slotButtonOf(board, l2)).toBeFocused();

      await slotOf(board, l2).getByRole("button", { name: "Bỏ ghép mục 2" }).click();
      await expectLastPut({ [l1]: r1, [l3]: r3 });
      await expect(cardOf(board, r2)).toBeVisible();

      await slotOf(board, l3).getByRole("button", { name: "Bỏ ghép mục 3" }).focus();
      await page.keyboard.press("Enter");
      await expectLastPut({ [l1]: r1 });

      // Kéo thẻ đã ghép sang ô khác: mục cũ không còn khóa trong thân.
      await placeByMouse(page, board, slotButtonOf(board, l1), l2);
      await expectLastPut({ [l2]: r1 });

      await expect.poll(() => readServerPairs(page, attemptId, target.itemId)).toEqual({ [l2]: r1 });
      await waitForSavedStatus(page);
      await page.reload();
      const reloaded = await waitForBoard(page, target);
      await expect(slotOf(reloaded, l2)).toHaveAttribute("data-slot-filled", "true");
      await expect(reloaded.locator('[data-slot-filled="true"]')).toHaveCount(1);
      await expect(cardOf(reloaded, r1)).toHaveCount(0);
    } finally {
      await session.context.close();
    }
  });

  test("AC-1: lượt dở lưu từ giao diện ô chọn cũ mở ra đúng cặp trong bảng kéo thả", async ({ browser }) => {
    const session = await openMatchingAttempt(browser, "ac1old");
    const { page, attemptId, target, puts } = session;
    const [l1, l2, l3] = target.left as [string, string, string];
    const [r1, r2, r3] = target.right as [string, string, string];
    try {
      await saveBaseline(session);
      const saved = (await readMatchingItems(page, attemptId)).find((item) => item.itemId === target.itemId)!;
      // Đúng thân mà giao diện ô chọn gửi: chỉ có mục đã chọn, giá trị là mã phương án.
      const response = await page.request.put(`${WEB_URL}/api/v1/me/attempts/${attemptId}/answers`, {
        headers: { ...(await studentWriteHeaders(page)), "X-Attempt-Session": puts.sessionId() },
        data: {
          changes: [
            {
              itemId: target.itemId,
              seq: (saved.answerSeq ?? 0) + 1,
              answer: { type: "MATCHING", pairs: { [l1]: r3, [l3]: r2 } },
            },
          ],
        },
      });
      expect(response.status(), await response.text()).toBe(200);
      await expect.poll(() => readServerPairs(page, attemptId, target.itemId)).toEqual({ [l1]: r3, [l3]: r2 });

      await page.reload();
      const board = await waitForBoard(page, target);
      await expect(board.locator('[data-slot-filled="true"]')).toHaveCount(2);
      await expect(slotOf(board, l1)).toHaveAttribute("data-slot-filled", "true");
      await expect(slotOf(board, l3)).toHaveAttribute("data-slot-filled", "true");
      await expect(cardOf(board, r1)).toBeVisible();
      await expect(cardOf(board, r2)).toHaveCount(0);
      await expect(cardOf(board, r3)).toHaveCount(0);

      await placeByTwoClicks(board, r1, l2);
      await expect
        .poll(() => readServerPairs(page, attemptId, target.itemId))
        .toEqual({ [l1]: r3, [l2]: r1, [l3]: r2 });
    } finally {
      await session.context.close();
    }
  });

  test("cảm ứng 390 px: giữ thẻ rồi kéo vào ô, khay ghim ngay dưới đầu trang", async ({ browser }) => {
    const session = await openMatchingAttempt(browser, "touch", {
      viewport: { width: 390, height: 844 },
      hasTouch: true,
    });
    const { page, attemptId, target } = session;
    const l1 = target.left[0]!;
    const r1 = target.right[0]!;
    try {
      const board = boardOf(page, target);
      const tray = board.locator("[data-matching-tray]");
      const slot = slotOf(board, l1);
      const header = page.locator("header").first();

      // Cuộn tới khi ô đầu nằm sát dưới khay đã ghim.
      await slot.evaluate((el) => {
        const trayEl = el.closest("section[aria-labelledby]")!.querySelector("[data-matching-tray]")!;
        const headerBottom = document.querySelector("header")!.getBoundingClientRect().bottom;
        const wanted = headerBottom + trayEl.getBoundingClientRect().height + 32;
        window.scrollBy({ top: el.getBoundingClientRect().top - wanted, behavior: "instant" });
      });
      await waitForScrollToSettle(page);

      const headerBox = (await header.boundingBox())!;
      const trayBox = (await tray.boundingBox())!;
      const slotBox = (await slot.boundingBox())!;
      expect(trayBox.y, "khay không được chui dưới đầu trang").toBeGreaterThanOrEqual(
        headerBox.y + headerBox.height - 1,
      );
      expect(slotBox.y, "ô nằm dưới khay").toBeGreaterThanOrEqual(trayBox.y + trayBox.height);
      expect(slotBox.y + slotBox.height).toBeLessThanOrEqual(844);

      // Ghim thật: cuộn thêm thì khay vẫn đứng ngay dưới đầu trang.
      await page.evaluate(() => window.scrollBy({ top: 60, behavior: "instant" }));
      await waitForScrollToSettle(page);
      const pinnedTray = (await tray.boundingBox())!;
      const pinnedHeader = (await header.boundingBox())!;
      const gap = pinnedTray.y - (pinnedHeader.y + pinnedHeader.height);
      expect(gap).toBeGreaterThanOrEqual(-1);
      expect(gap).toBeLessThan(32);
      await page.evaluate(() => window.scrollBy({ top: -60, behavior: "instant" }));
      await waitForScrollToSettle(page);

      const cdp = await session.context.newCDPSession(page);
      try {
        const start = await centerOf(cardOf(board, r1));
        const touch = (type: "touchStart" | "touchMove", x: number, y: number) =>
          cdp.send("Input.dispatchTouchEvent", { type, touchPoints: [{ x, y, id: 1 }] });
        await touch("touchStart", start.x, start.y);
        // Cảm biến chạm chỉ nhấc thẻ khi giữ yên 150 ms.
        await expect(overlayOf(page)).toBeVisible();
        const end = await centerOf(slot);
        for (let i = 1; i <= 8; i += 1) {
          await touch("touchMove", start.x + ((end.x - start.x) * i) / 8, start.y + ((end.y - start.y) * i) / 8);
        }
        await waitForScrollToSettle(page);
        // Trang có thể đã tự cuộn khi ngón tay đi qua khay: ngắm lại theo vị trí thật.
        const settled = await centerOf(slot);
        await touch("touchMove", settled.x + 2, settled.y);
        await touch("touchMove", settled.x, settled.y);
        await expect(slot).toHaveAttribute("data-slot-over", "true");
        await cdp.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] });
      } finally {
        await cdp.detach();
      }

      await expect(slot).toHaveAttribute("data-slot-filled", "true");
      await expect.poll(() => readServerPairs(page, attemptId, target.itemId)).toEqual({ [l1]: r1 });
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth),
        "không cuộn ngang",
      ).toBeLessThanOrEqual(0);
    } finally {
      await session.context.close();
    }
  });

  for (const by of ["bấm", "kéo chuột"] as const) {
    test(`AC-3: hết giờ khi đang cầm thẻ bằng ${by} thì không lưu gì thêm`, async ({ browser }) => {
      await resetTestClock();
      const session = await openMatchingAttempt(browser, "timeup");
      const { page, attemptId, target, puts } = session;
      const l2 = target.left[1]!;
      const r2 = target.right[1]!;
      let openState: () => void = () => undefined;
      try {
        const baseline = await saveBaseline(session);
        const deadlineIso = resolveActiveDeadlineIso(await getAttemptStateApi(page.request, attemptId));
        expect(deadlineIso).not.toBeNull();
        const remainingSec = Math.floor((Date.parse(deadlineIso!) - Date.parse(await getTestClockNow())) / 1000);
        expect(remainingSec).toBeGreaterThan(40);
        await advanceTestClock(remainingSec - 25);
        await page.reload({ waitUntil: "domcontentloaded" });
        const board = await waitForBoard(page, target);
        await expect(cardOf(board, r2)).toBeEnabled();

        // Giữ phản hồi trạng thái để bảng còn trên trang: chỉ đồng hồ về 0 được phép khóa nó.
        const gate = new Promise<void>((resolve) => {
          openState = resolve;
        });
        await page.route(`**/api/v1/me/attempts/${attemptId}`, async (route) => {
          await gate;
          await route.continue().catch(() => undefined);
        });

        await hold(session, by, r2, l2);
        await expect(cardOf(board, r2), "đồng hồ về 0 phải khóa bảng").toBeDisabled({ timeout: 45_000 });
        await expect(overlayOf(page)).toHaveCount(0);

        const before = puts.count();
        await releaseAfterLock(page, target, by, l2);
        await expectNoSaveAfter(page, puts, before);
        await expect(slotOf(board, l2)).toHaveAttribute("data-slot-filled", "false");

        openState();
        await expect(page.getByRole("heading", { name: /Đã hết giờ làm bài/ })).toBeVisible({ timeout: 40_000 });
        expect(puts.count()).toBe(before);
        expect(await readServerPairs(page, attemptId, target.itemId)).toEqual(baseline);
      } finally {
        openState();
        await resetTestClock();
        await session.context.close();
      }
    });

    test(`AC-3: phiên khác tiếp quản khi đang cầm thẻ bằng ${by} thì phiên cũ không lưu gì thêm`, async ({
      browser,
    }) => {
      const session = await openMatchingAttempt(browser, "takeover");
      const { page, attemptId, target, puts, account } = session;
      const l2 = target.left[1]!;
      const r2 = target.right[1]!;
      const contextB = await browser.newContext();
      try {
        const baseline = await saveBaseline(session);
        const pageB = await contextB.newPage();
        await pageB.goto(`${WEB_URL}/login`);
        await submitLoginForm(pageB, account.email, account.password);
        await pageB.waitForURL((url) => !url.pathname.startsWith("/login"), { timeout: 20_000 });
        await pageB.goto(`${WEB_URL}/attempts/${attemptId}`);
        const takeover = pageB.getByRole("button", { name: "Tiếp tục tại đây" });
        await expect(takeover).toBeVisible({ timeout: 20_000 });

        await page.bringToFront();
        await hold(session, by, r2, l2);
        await takeover.click();
        await expect(pageB.getByRole("button", { name: "Nộp bài" })).toBeVisible({ timeout: 20_000 });

        const evicted = page.getByRole("heading", { name: "Lượt thi đã được tiếp tục ở thiết bị khác." });
        await expect(evicted).toBeVisible({ timeout: HEARTBEAT_TIMEOUT_MS });
        const before = puts.count();
        await releaseAfterLock(page, target, by, l2);
        await expectNoSaveAfter(page, puts, before);
        await expect(evicted, "thao tác sau mốc khóa không được giành lại phiên").toBeVisible();
        expect(await readServerPairs(pageB, attemptId, target.itemId)).toEqual(baseline);
      } finally {
        await contextB.close();
        await session.context.close();
      }
    });
  }

  test("AC-3: hai thẻ trình duyệt cùng lượt, thẻ chỉ xem khóa bảng; đóng thẻ đang cầm thì không lưu gì và thẻ kia làm tiếp", async ({
    browser,
  }) => {
    const session = await openMatchingAttempt(browser, "tabs");
    const { page, attemptId, target, puts, context } = session;
    const l2 = target.left[1]!;
    const r2 = target.right[1]!;
    try {
      const baseline = await saveBaseline(session);
      const page2 = await context.newPage();
      const puts2 = recordPuts(page2, attemptId);
      await page2.goto(`${WEB_URL}/attempts/${attemptId}`);
      const notice = page2
        .locator('[role="status"]')
        .filter({ hasText: "Tab này chỉ để xem. Đóng tab kia thì tab này tự động làm bài tiếp được." });
      await expect(notice).toBeVisible({ timeout: 20_000 });
      const board2 = await waitForBoard(page2, target);
      await expect(cardOf(board2, r2)).toBeDisabled();
      await expect(slotButtonOf(board2, l2)).toBeDisabled();
      await releaseAfterLock(page2, target, "bấm", l2);
      await expectNoSaveAfter(page2, puts2, 0);

      await page.bringToFront();
      await hold(session, "bấm", r2, l2);
      const before = puts.count();
      await page.close({ runBeforeUnload: true });

      await expect(notice).toBeHidden({ timeout: 15_000 });
      expect(puts.count()).toBe(before);
      expect(await readServerPairs(page2, attemptId, target.itemId)).toEqual(baseline);
      await expect(cardOf(board2, r2)).toBeEnabled({ timeout: 15_000 });
      await placeByTwoClicks(board2, r2, l2);
      await expect
        .poll(() => readServerPairs(page2, attemptId, target.itemId))
        .toEqual({ ...baseline, [l2]: r2 });
    } finally {
      await context.close();
    }
  });

  test("AC-4: mất mạng giữa hai lần đặt, có mạng lại thì gửi đúng giá trị cuối", async ({ browser }) => {
    const session = await openMatchingAttempt(browser, "offline");
    const { page, attemptId, target, puts, context } = session;
    const [l1, l2] = target.left as [string, string];
    const [r1, r2, r3] = target.right as [string, string, string];
    try {
      await saveBaseline(session);
      const board = boardOf(page, target);
      const draftPairs = async () => {
        const drafts = await readAttemptDraftsIdb(page);
        const draft = drafts.itemDrafts.find((entry) => entry.itemId === target.itemId && entry.attemptId === attemptId);
        return (draft?.answer as { pairs?: Pairs } | null | undefined)?.pairs ?? null;
      };

      await context.setOffline(true);
      await placeByTwoClicks(board, r2, l2);
      await expect(page.getByText(/Mất kết nối|Chưa lưu/).first()).toBeVisible();
      await expect.poll(draftPairs).toEqual({ [l1]: r1, [l2]: r2 });

      // Đổi sang thẻ khác ở cùng ô khi vẫn mất mạng.
      await placeByTwoClicks(board, r3, l2);
      await expect(cardOf(board, r2)).toBeVisible();
      await expect.poll(draftPairs).toEqual({ [l1]: r1, [l2]: r3 });

      const sentBefore = puts.pairsOf(target.itemId).length;
      await context.setOffline(false);
      await expect
        .poll(() => readServerPairs(page, attemptId, target.itemId), { timeout: 30_000 })
        .toEqual({ [l1]: r1, [l2]: r3 });
      await waitForSavedStatus(page);
      const sentAfter = puts.pairsOf(target.itemId).slice(sentBefore);
      expect(sentAfter.length).toBeGreaterThan(0);
      for (const pairs of sentAfter) expect(pairs).toEqual({ [l1]: r1, [l2]: r3 });
    } finally {
      await context.close();
    }
  });

  test("xem trước câu ở khung điện thoại 360 px trong cửa sổ rộng: khay nằm trên các ô, không cuộn ngang", async ({
    browser,
  }) => {
    const admin = await adminApi();
    const tag = randomUUID().slice(0, 6);
    const context = await browser.newContext({ viewport: { width: 1680, height: 900 } });
    try {
      const tree = await createKnowledgeTree(admin, "TOAN", `t10${tag}`);
      const side = (prefix: string, label: string, count: number) =>
        Array.from({ length: count }, (_, i) => ({ id: `${prefix}${i + 1}`, content: `<p>${label} ${i + 1}</p>` }));
      const [question] = await createReadyQuestions(admin, [
        {
          type: "MATCHING",
          subjectCode: "TOAN",
          gradeCode: "G12",
          difficultyCode: "TH",
          points: 3,
          knowledge: [{ nodeId: tree.leafId, primary: true }],
          content: `<p>T10 khung 360 ${tag}</p>`,
          body: {
            type: "MATCHING",
            left: side("l", "Trái", 3),
            right: side("r", "Phải", 4),
            pairs: [1, 2, 3].map((i) => ({ leftId: `l${i}`, rightId: `r${i}`, points: 1 })),
            reuseRight: false,
          },
          sourceCode: `T10-360-${tag}`,
        },
      ]);

      await loginAdmin(context, "vi");
      const page = await context.newPage();
      await page.goto(`${ADMIN_URL}/questions/${question!.id}/preview`);

      const geometry = async (device: "web" | "phone") => {
        const frame = page.locator(`[data-device="${device}"]`);
        await expect(frame.locator("[data-matching-slot]")).toHaveCount(3, { timeout: 20_000 });
        const tray = (await frame.locator("[data-matching-tray]").boundingBox())!;
        const slot = (await slotOf(frame, "l1").boundingBox())!;
        return { frame, tray, slot };
      };

      const web = await geometry("web");
      expect(web.tray.x, "khung rộng: khay ở cột bên phải").toBeGreaterThanOrEqual(web.slot.x + web.slot.width);

      await page.getByRole("tab", { name: "Điện thoại" }).click();
      const phone = await geometry("phone");
      expect((await phone.frame.boundingBox())!.width).toBeLessThanOrEqual(361);
      expect(phone.tray.y + phone.tray.height, "khung 360 px: khay nằm trên ô đầu").toBeLessThanOrEqual(phone.slot.y);
      const overflowing = await phone.frame.evaluate(
        (root) =>
          [root, ...root.querySelectorAll<HTMLElement>("[data-matching-tray], [data-matching-slot], ul")].filter(
            (el) => el.scrollWidth > el.clientWidth + 1,
          ).length,
      );
      expect(overflowing, "không phần tử nào trong khung cuộn ngang").toBe(0);

      await placeByTwoClicks(phone.frame, "r1", "l1");
      await expect(slotOf(phone.frame, "l1")).toHaveAttribute("data-slot-filled", "true");
    } finally {
      await context.close();
      await admin.api.dispose();
    }
  });
});
