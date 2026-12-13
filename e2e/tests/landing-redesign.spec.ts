import { expect, test, type APIRequestContext, type Browser, type Locator, type Page } from "@playwright/test";
import { randomUUID } from "node:crypto";
import path from "node:path";
import { publishThptqgMath3PartExam } from "./helpers/attempt-fixtures";
import { ADMIN_URL, adminApi, WEB_URL } from "./helpers/editor-qa";
import { examByCode } from "./helpers/published-exam-set";
import { getExam } from "./helpers/wave-2b";
import {
  applyMatrixCookies,
  auditContrast,
  auditHorizontalOverflow,
  launchMatrixBrowser,
  matrixCells,
  openMatrixContext,
  visualDir,
} from "./helpers/visual-matrix";

test.describe("Danh mục với chuột", () => {
  const search = `rail-${randomUUID()}`;
  const ids: string[] = [];

  test.beforeAll(async () => {
    // Helper chỉ trả về khi sản phẩm đã có trên storefront. Đảm bảo dải xem trước trên / có ít nhất 2 thẻ để cuộn ngang.
    for (let i = 0; i < 2; i++) ids.push((await publishThptqgMath3PartExam(search)).id);
  });

  test.afterAll(async () => {
    if (!ids.length) return;
    const admin = await adminApi();
    try {
      for (const id of ids) {
        const { revision } = await getExam(admin, id);
        const response = await admin.api.post(`${ADMIN_URL}/api/v1/admin/exams/${id}/discontinue`, {
          headers: { ...admin.headers, "idempotency-key": randomUUID() },
          data: { expectedRevision: revision },
        });
        expect(response.ok(), `Ngừng bán bài thử ${id}: HTTP ${response.status()}`).toBe(true);
      }
    } finally {
      await admin.api.dispose();
    }
  });

  async function openMouseCatalog(page: Page) {
    await page.setViewportSize({ width: 390, height: 850 });
    await openLanding(page);
    const rail = page.getByRole("region", { name: "Danh sách bài thi" });
    await expect.poll(() => rail.getByRole("article").count()).toBeGreaterThanOrEqual(2);
    const card = rail.getByRole("article").first();
    await expect(rail).toHaveCSS("cursor", "grab");
    return { rail, body: card.locator("p").first(), details: card.getByRole("link", { name: "Xem chi tiết" }) };
  }

  test("danh mục: nhấp đúp chọn được chữ trước và sau khi kéo", async ({ page }) => {
    const { rail, body } = await openMouseCatalog(page);
    async function selectWord() {
      await body.scrollIntoViewIfNeeded();
      const point = await body.evaluate((el) => {
        const text = el.firstChild as Text;
        const i = text.data.search(/\S/);
        const range = document.createRange();
        range.setStart(text, i);
        range.setEnd(text, i + 1);
        const box = range.getBoundingClientRect();
        return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
      });
      await page.mouse.dblclick(point.x, point.y);
      await expect.poll(() => body.evaluate((el) => {
        const selection = window.getSelection();
        return selection && el.contains(selection.anchorNode) && selection.toString().trim().length > 0;
      })).toBe(true);
    }
    await selectWord();

    const start = await body.evaluate((el) => {
      const box = el.getBoundingClientRect();
      return { x: box.right - 15, y: box.top + box.height / 2 };
    });
    await page.mouse.move(start.x, start.y);
    await page.mouse.down();
    await page.mouse.move(start.x - 40, start.y, { steps: 8 });
    await expect(rail).toHaveCSS("user-select", "none");
    expect(await page.evaluate(() => window.getSelection()?.toString())).toBe("");
    await page.mouse.up();
    await expect(rail).not.toHaveCSS("user-select", "none");
    await selectWord();
  });

  test("danh mục: nhấn Xem chi tiết rồi rê thẳng xuống ngoài liên kết không mở bài", async ({ page }) => {
    const { rail, details } = await openMouseCatalog(page);
    const landingUrl = page.url();
    const href = await details.getAttribute("href");
    expect(href).toMatch(/^\/exams\//);
    const { x, y, outsideY } = await details.evaluate((el) => {
      el.scrollIntoView({ block: "center", inline: "nearest", behavior: "instant" });
      const box = el.getBoundingClientRect();
      return { x: box.x + box.width / 2, y: box.y + box.height / 2, outsideY: box.bottom + 48 };
    });
    const before = await rail.evaluate((el) => el.scrollLeft);
    // Ghi nhận click thật tại liên kết, kể cả lúc router chưa kịp đổi URL.
    const activation = await details.evaluateHandle((el) => {
      const seen = { clicks: 0 };
      el.addEventListener("click", () => { seen.clicks++; }, { once: true });
      return seen;
    });
    await page.mouse.move(x, y);
    await page.mouse.down();
    await page.mouse.move(x, outsideY, { steps: 8 });
    await page.mouse.up();
    expect(await activation.evaluate((seen) => seen.clicks)).toBe(0);
    await expect(page).toHaveURL(landingUrl);
    expect(await rail.evaluate((el) => el.scrollLeft)).toBe(before);
    await details.click();
    await expect(page).toHaveURL(new URL(href!, landingUrl).href);
  });

  test("danh mục: kéo thân thẻ cập nhật ngay, kéo từ liên kết không mở bài, nhấp thường vẫn mở", async ({ page }) => {
    const { rail, body, details } = await openMouseCatalog(page);
    const landingUrl = page.url();
    await body.scrollIntoViewIfNeeded();
    await expect(body).toHaveCSS("cursor", "grab");
    await expect(details).toHaveCSS("cursor", "pointer");

    const start = await body.evaluate((el) => {
      const r = el.getBoundingClientRect();
      return { x: r.right - 24, y: r.top + r.height / 2 };
    });
    const before = await rail.evaluate((el) => el.scrollLeft);
    await page.mouse.move(start.x, start.y);
    await page.mouse.down();
    await page.mouse.move(start.x - 48, start.y, { steps: 4 });
    await expect.poll(() => rail.evaluate((el) => el.scrollLeft)).toBeCloseTo(before + 48, 0);
    await expect(rail).toHaveCSS("cursor", "grabbing");
    await expect(details).toHaveCSS("cursor", "grabbing");
    await page.mouse.move(start.x - 150, start.y, { steps: 6 });
    await expect.poll(() => rail.evaluate((el) => el.scrollLeft)).toBeCloseTo(before + 150, 0);
    await page.mouse.up();
    await expect(rail).toHaveCSS("cursor", "grab");
    expect(await page.evaluate(() => window.getSelection()?.toString())).toBe("");
    await expect(page).toHaveURL(landingUrl);

    // Kéo trực tiếp trên liên kết cũng không được kích hoạt nó khi nhả.
    await details.scrollIntoViewIfNeeded();
    const point = await details.evaluate((el) => {
      const r = el.getBoundingClientRect();
      return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
    });
    await page.mouse.move(point.x, point.y);
    await page.mouse.down();
    await expect(details).toHaveCSS("cursor", "pointer");
    await page.mouse.move(point.x - 32, point.y, { steps: 4 });
    await expect(details).toHaveCSS("cursor", "grabbing");
    await page.mouse.up();
    await expect(details).toHaveCSS("cursor", "pointer");
    await expect(page).toHaveURL(landingUrl);
    const href = await details.getAttribute("href");
    expect(href).toMatch(/^\/exams\//);
    await details.click();
    await expect(page).toHaveURL(new URL(href!, landingUrl).href);
  });
});

for (const cell of matrixCells().filter(({ lang }) => lang === "vi")) {
  test(`quy trình cùng nền Lợi ích, chữ đủ tương phản: ${cell.width}px ${cell.mode}`, async ({ page, context }) => {
    await applyMatrixCookies(context, cell, WEB_URL);
    await page.setViewportSize({ width: cell.width, height: cell.height });
    await page.goto(WEB_URL);
    await expect(page.locator("html")).toHaveAttribute("data-theme", cell.mode);
    const stepsSelector = 'section[aria-labelledby="steps-title"]';
    const steps = page.locator(stepsSelector);
    await expect(steps.getByRole("heading", { level: 2 })).toBeVisible();
    const surface = await page.locator('section[aria-labelledby="why-title"]').evaluate((el) => getComputedStyle(el).backgroundColor);
    await expect(steps).toHaveCSS("background-color", surface);
    expect(await auditContrast(page, { scope: stepsSelector, min: 4.5 })).toEqual([]);
  });
}

test("hồ sơ HSA: chuyển bằng chuột và bàn phím không đẩy trang, từng đề giữ đáp án của mình", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(WEB_URL);
  const tabs = page.getByRole("tablist", { name: "Ba hình thức luyện thi" });
  const full = tabs.getByRole("tab", { name: /FULL|đầy đủ/i });
  const part = tabs.getByRole("tab", { name: /theo phần/i });
  const subject = tabs.getByRole("tab", { name: /theo môn/i });
  const panel = page.getByRole("tabpanel");
  const feedback = panel.getByRole("status");
  const correctChoice = panel.getByRole("button", { name: /17$/ });
  await expect(full).toHaveAttribute("aria-selected", "true");
  await expect(tabs.getByRole("tab")).toHaveCount(3);
  await page.evaluate(() => document.fonts.ready);
  // Cả hàng tab lẫn đáp án phải vừa khung trước khi đo. Cuộn xuống để tới đáp án
  // ngoài khung là một thao tác lật đề riêng, được kiểm tra ở cuối ca này.
  await tabs.evaluate((el) => el.scrollIntoView({ block: "start", behavior: "instant" }));
  await full.click();
  await expect(correctChoice).toBeInViewport({ ratio: 1 });
  const answerPoint = await correctChoice.evaluate((el) => {
    const box = el.getBoundingClientRect();
    return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
  });
  const startY = await page.evaluate(() => scrollY);

  await subject.click();
  await expect(panel).toHaveCount(1);
  await expect(panel.getByRole("heading", { name: /dòng điện/i })).toBeVisible();
  await expect(subject).toBeFocused();
  await expect(subject).toHaveAttribute("aria-selected", "true");
  await subject.press("ArrowLeft");
  await expect(part).toBeFocused();
  await expect(part).toHaveAttribute("aria-selected", "true");
  await expect(panel.getByRole("heading", { name: /trung bình/i })).toBeVisible();
  expect(Math.abs(await page.evaluate(() => scrollY) - startY), "chọn tab đã nhìn thấy phải giữ vị trí").toBeLessThanOrEqual(2);

  const entry = panel.getByRole("textbox", { name: /học sinh/i });
  await entry.fill("16");
  await entry.press("Enter");
  await expect(entry).toHaveAttribute("aria-invalid", "true");
  await expect(feedback).toContainText(/chưa đúng/i);
  await entry.fill("17,0");
  await expect(feedback).toBeEmpty();
  await entry.press("Enter");
  await expect(feedback).toContainText(/17 học sinh/i);

  await part.press("Home");
  await expect(full).toBeFocused();
  await expect(feedback).toBeEmpty();
  await expect(correctChoice).toBeInViewport({ ratio: 1 });
  // Locator.click có thể tự cuộn cả một nút sticky đang nhìn thấy. Bấm đúng
  // điểm màn hình đã đo, khi tờ vừa lật thực sự nhận được con trỏ tại đó.
  await expect.poll(() => correctChoice.evaluate((el, at) =>
    el.contains(document.elementFromPoint(at.x, at.y)), answerPoint)).toBe(true);
  await page.mouse.click(answerPoint.x, answerPoint.y);
  await expect(correctChoice).toHaveAttribute("aria-pressed", "true");
  await expect(feedback).toContainText(/= 17/);
  expect(Math.abs(await page.evaluate(() => scrollY) - startY), "chọn đáp án đã nhìn thấy phải giữ vị trí").toBeLessThanOrEqual(2);
  await expect(full).toHaveAttribute("aria-selected", "true");
  await full.press("ArrowRight");
  await expect(entry).toHaveValue("17,0");
  await expect(feedback).toContainText(/17 học sinh/i);
  await part.press("Home");
  await expect(correctChoice).toHaveAttribute("aria-pressed", "true");
  await expect(feedback).toContainText(/= 17/);

  await full.press("End");
  await expect(subject).toBeFocused();
  const catalog = page.getByRole("heading", { level: 2, name: "Chọn bài thi" });
  const distance = await catalog.evaluate((el) => el.getBoundingClientRect().top - innerHeight / 2);
  await page.mouse.wheel(0, distance);
  await expect(catalog).toBeInViewport();
});

test("English ở 320px: đổi ngôn ngữ thật, trả lời đề Vật lí và mở FAQ bằng phím khi giảm chuyển động", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 700 });
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto(WEB_URL);
  await page.getByRole("button", { name: "Chọn ngôn ngữ" }).click();
  await page.getByRole("menuitemradio", { name: "English" }).click();
  await expect(page.locator("html")).toHaveAttribute("lang", "en");
  const tabs = page.getByRole("tablist", { name: "Three ways to practice" });
  await tabs.getByRole("tab", { name: /subject/i }).click();
  const panel = page.getByRole("tabpanel");
  await expect(panel.getByRole("heading", { name: /current.*resistor/i })).toBeVisible();
  await panel.getByRole("button", { name: /72\s*A$/ }).click();
  await expect(panel.getByRole("status")).toContainText(/try again/i);
  await panel.getByRole("button", { name: /(?:^|\D)2\s*A$/ }).click();
  await expect(panel.getByRole("status")).toContainText(/correct.*2 A/i);

  const faq = page.getByRole("region", { name: "Frequently asked questions" });
  const question = faq.locator("summary").filter({ hasText: "Can I buy for another account?" });
  const answer = faq.getByText(/Rules about buying for another account/);
  await expect(answer).toBeHidden();
  await question.press("Enter");
  await expect(answer).toBeVisible();
  await expect(question).toBeFocused();
  await question.press("Space");
  await expect(answer).toBeHidden();
  const { clientWidth, scrollWidth, offenders } = await auditHorizontalOverflow(page);
  expect(scrollWidth, offenders.join(", ")).toBeLessThanOrEqual(clientWidth + 1);
});

test.describe("Hồ sơ trên màn hình cảm ứng", () => {
  test.use({ hasTouch: true, viewport: { width: 390, height: 700 } });

  test("vuốt ngang chuyển đề tại chỗ; vuốt dọc vẫn cuộn trang", async ({ page, context }) => {
    await page.goto(WEB_URL);
    const tabs = page.getByRole("tablist", { name: "Ba hình thức luyện thi" });
    await tabs.getByRole("tab", { name: /đầy đủ/i }).click();
    // touchStart/Move/End của Chromium đi qua cả xử lý pan tự nhiên của trình duyệt.
    const touch = await context.newCDPSession(page);
    async function swipe(dx: number, dy: number) {
      const title = page.getByRole("tabpanel").getByRole("heading", { level: 3 });
      await title.scrollIntoViewIfNeeded();
      const { x, y, before } = await title.evaluate((el) => {
        const box = el.getBoundingClientRect();
        return { x: box.x + box.width / 2, y: box.y + box.height / 2, before: scrollY };
      });
      await touch.send("Input.dispatchTouchEvent", { type: "touchStart", touchPoints: [{ x, y }] });
      for (let step = 1; step <= 5; step++) {
        await touch.send("Input.dispatchTouchEvent", {
          type: "touchMove", touchPoints: [{ x: x + dx * step / 5, y: y + dy * step / 5 }],
        });
      }
      await touch.send("Input.dispatchTouchEvent", { type: "touchEnd", touchPoints: [] });
      return before;
    }

    const beforeTurn = await swipe(-90, 0);
    await expect(tabs.getByRole("tab", { name: /theo phần/i })).toHaveAttribute("aria-selected", "true");
    expect(Math.abs(await page.evaluate(() => scrollY) - beforeTurn)).toBeLessThanOrEqual(2);
    const beforeScroll = await swipe(0, -115);
    await expect.poll(() => page.evaluate(() => scrollY)).toBeGreaterThan(beforeScroll + 20);
  });
});

test.describe("Footer trên màn hình cảm ứng", () => {
  // isMobile: true kích hoạt mobile viewport/pointer: coarse cùng hasTouch trong Chromium headless.
  test.use({ hasTouch: true, isMobile: true, viewport: { width: 390, height: 700 } });

  test("footer cảm ứng 390px: vùng chạm liên hệ trên / không chồng và icon thông tin trên /exams/[code] căn giữa chữ", async ({
    page,
    request,
  }) => {
    await page.goto(WEB_URL);
    await page.evaluate(() => document.fonts.ready);
    expect(await page.evaluate(() => window.matchMedia("(pointer: coarse)").matches)).toBe(true);

    const landingFooter = page.getByRole("contentinfo");
    const mailtoLink = landingFooter.locator('a[href^="mailto:"]');
    const telLinks = landingFooter.locator('a[href^="tel:"]');
    await expect(mailtoLink).toHaveCount(1);
    await expect(telLinks).toHaveCount(3);

    const contactsGaps = await mailtoLink.evaluate((el) => {
      const contacts = el.parentElement;
      if (!contacts) return { rowGap: 0, columnGap: 0 };
      const style = getComputedStyle(contacts);
      return { rowGap: parseFloat(style.rowGap), columnGap: parseFloat(style.columnGap) };
    });
    expect(contactsGaps.rowGap).toBeGreaterThanOrEqual(24);
    expect(contactsGaps.columnGap).toBeGreaterThanOrEqual(16);

    const expectHitAtCenterAndBottom = async (locator: Locator, label: string) => {
      const hit = await locator.evaluate((el) => {
        el.scrollIntoView({ block: "center", behavior: "instant" });
        const box = el.getBoundingClientRect();
        const x = box.left + box.width / 2;
        const centerTarget = document.elementFromPoint(x, box.top + box.height / 2);
        const bottomTarget = document.elementFromPoint(x, box.bottom - 2);
        return {
          center: Boolean(centerTarget && el.contains(centerTarget)),
          bottom: Boolean(bottomTarget && el.contains(bottomTarget)),
        };
      });
      expect(hit, label).toEqual({ center: true, bottom: true });
    };

    await expectHitAtCenterAndBottom(mailtoLink, "liên kết mailto:");
    for (let i = 0; i < 3; i++) {
      await expectHitAtCenterAndBottom(telLinks.nth(i), `liên kết tel: #${i + 1}`);
    }

    const { code } = await findHsaExamWithoutCover(request);
    await page.goto(`${WEB_URL}/exams/${encodeURIComponent(code)}`);
    await page.evaluate(() => document.fonts.ready);
    expect(await page.evaluate(() => window.matchMedia("(pointer: coarse)").matches)).toBe(true);

    // UNI-3273: cột Thông tin (4 mục có icon) thay cho cột Danh mục (5 mục).
    const infoLinks = page.getByRole("contentinfo").locator("li a:has(svg)");
    await expect(infoLinks).toHaveCount(4);
    const measurements = await infoLinks.evaluateAll((links) =>
      links.map((link) => {
        const svg = link.querySelector("svg");
        const textNode = [...link.childNodes].find(
          (node): node is Text => node.nodeType === Node.TEXT_NODE && Boolean(node.textContent?.trim()),
        );
        if (!svg || !textNode) {
          return { text: link.textContent ?? "", height: 0, drift: Number.POSITIVE_INFINITY };
        }
        const linkBox = link.getBoundingClientRect();
        const svgBox = svg.getBoundingClientRect();
        const range = document.createRange();
        range.selectNodeContents(textNode);
        const textBox = range.getBoundingClientRect();
        const svgCenterY = svgBox.top + svgBox.height / 2;
        const textCenterY = textBox.top + textBox.height / 2;
        return {
          text: textNode.textContent?.trim() ?? "",
          height: linkBox.height,
          drift: Math.abs(svgCenterY - textCenterY),
        };
      }),
    );
    for (const item of measurements) {
      expect(item.height, `chiều cao vùng chạm "${item.text}"`).toBeGreaterThanOrEqual(44);
      expect(item.drift, `độ lệch tâm dọc icon "${item.text}"`).toBeLessThanOrEqual(1);
    }
  });
});

test("FAQ: câu trả lời gập dần khi có chuyển động và mở ngay khi người dùng giảm chuyển động", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "no-preference" });
  await page.goto(WEB_URL);
  const item = page.locator("#faq details").filter({ hasText: "Bài thi FULL, theo phần, theo môn khác nhau thế nào?" });
  const summary = item.locator("summary");
  const answer = item.locator("p");
  await summary.scrollIntoViewIfNeeded();
  await page.evaluate(() => document.fonts.ready);
  const height = () => item.evaluate((el) => el.getBoundingClientRect().height);
  const open = await height();

  // Đo khung trả lời thật giữa hai trạng thái; icon xoay riêng sẽ không làm ca này xanh.
  const observeHeights = () => item.evaluateHandle((el) => {
    const heights = new Set<number>();
    const observer = new ResizeObserver(() => heights.add(Math.round(el.getBoundingClientRect().height)));
    observer.observe(el);
    return { heights, observer };
  });

  const samples = await observeHeights();
  await summary.press("Space");
  await expect.poll(() => samples.evaluate(({ heights }) => heights.size), {
    message: "khung trả lời phải có chiều cao trung gian",
  }).toBeGreaterThan(2);
  await expect(answer).toBeHidden();
  await expect.poll(height, {
    message: "câu trả lời phải gập hẳn về trạng thái đóng",
  }).toBeLessThan(open - 4);
  await samples.evaluate(({ observer }) => observer.disconnect());
  await samples.dispose();
  await page.emulateMedia({ reducedMotion: "reduce" });
  const closed = await height();
  expect(closed).toBeLessThan(open - 4);
  await summary.press("Enter");
  expect(await height()).toBeCloseTo(open);

  await page.emulateMedia({ reducedMotion: "no-preference" });
  const midSamples = await observeHeights();
  await summary.press("Space");
  await expect.poll(() => midSamples.evaluate(({ heights }) => heights.size), {
    intervals: [30, 30, 50, 100],
    message: "khung trả lời phải đang gập qua chiều cao trung gian",
  }).toBeGreaterThan(2);
  await midSamples.evaluate(({ observer }) => observer.disconnect());
  await midSamples.dispose();
  await page.emulateMedia({ reducedMotion: "reduce" });
  const midClosed = await height();
  expect(midClosed).toBeLessThan(open - 4);
  expect(midClosed).toBeCloseTo(closed, 0);
  await expect(answer).toBeHidden();
});

test("hero, hồ sơ, danh mục và FAQ căn khung thống nhất 1440px (đệm ngang 16/24px); phần nhấn của hero dùng Be Vietnam Pro nghiêng", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto(WEB_URL);
  await page.evaluate(() => document.fonts.ready);
  const starts = [
    page.getByRole("banner").getByRole("link", { name: "Thi360", exact: true }),
    page.getByRole("heading", { level: 1 }),
    page.getByRole("heading", { name: "Ba hình thức luyện thi" }),
    page.getByRole("heading", { name: "Chọn bài thi" }),
    page.getByRole("heading", { name: "Câu hỏi thường gặp" }),
    page.getByRole("contentinfo").getByRole("link", { name: "Thi360", exact: true }),
  ];
  const panel = page.getByRole("tabpanel");
  const font = await page.locator("body").evaluate((el) => getComputedStyle(el).fontFamily);
  const hero = page.getByRole("heading", { level: 1 });
  expect(font).toMatch(/be[\s_-]*vietnam[\s_-]*pro/i);
  await expect(hero).toHaveCSS("font-family", font);
  await expect(page.getByRole("tab", { selected: true })).toHaveCSS("font-family", font);
  // UNI-3248: toàn bộ web dùng một font Be Vietnam Pro; phần nhấn của hero chỉ nghiêng, không đổi font.
  await expect(hero.locator("em")).toHaveCSS("font-family", font);
  await expect(hero.locator("em")).toHaveCSS("font-style", "italic");
  for (const width of [320, 600, 1440, 1920]) {
    await page.setViewportSize({ width, height: 900 });
    const { clientWidth, scrollWidth, offenders } = await auditHorizontalOverflow(page);
    expect(scrollWidth, offenders.join(", ")).toBeLessThanOrEqual(clientWidth + 1);
    // Dùng clientWidth: thanh cuộn thật được trừ sẵn, khoảng trống giả bên phải thì không.
    // Khung web học viên thống nhất (UNI-1778): tối đa 1440px, đệm ngang 16px dưới 640px và 24px từ 640px (nội dung tối đa 1392px).
    const pad = clientWidth >= 640 ? 24 : 16;
    const gutter = (clientWidth - Math.min(clientWidth - pad * 2, 1392)) / 2;
    for (const element of starts) {
      const left = await element.evaluate((el) => el.getBoundingClientRect().left);
      expect(Math.abs(left - gutter), `${element} · ${width}px`).toBeLessThanOrEqual(2);
    }
    const right = await panel.evaluate((el) => el.getBoundingClientRect().right);
    expect(Math.abs(clientWidth - right - gutter), `mép phải của đề · ${width}px`).toBeLessThanOrEqual(2);
  }
});

/** Màu vẽ thực trên nền và chữ của bìa, kể cả khi SVG dùng biến CSS thừa kế. */
async function coverPaint(cover: Locator) {
  return cover.evaluate((svg) => ({
    paper: getComputedStyle(svg.querySelector("rect")!).fill,
    ink: getComputedStyle(svg.querySelector("text")!).fill,
  }));
}

async function findHsaExamWithoutCover(request: APIRequestContext) {
  const seed = examByCode("DS-HSA-SUBJECT-TOAN");
  const response = await request.get(`${WEB_URL}/api/v1/public/storefront/products`, {
    params: { kind: seed.kind, format: seed.scope, size: 48 },
  });
  await expect(response).toBeOK();
  const products = await response.json() as { items: Array<{ code: string; name: string; coverUrl?: string | null }> };
  const withoutCover = products.items.filter((item) => !item.coverUrl?.trim());
  // Ưu tiên đề trong bộ DS khi chạy suite; môi trường nghiệm thu có thể công bố mã khác.
  const exam = withoutCover.find((item) => item.code === seed.productCode) ?? withoutCover[0];
  expect(exam, "bộ bài đã công bố cần có một đề HSA theo môn chưa tải bìa").toBeDefined();
  return exam!;
}

test("bìa HSA từ danh mục thật giữ nguyên sang chi tiết và nhận cả hai màu thương hiệu", async ({ page, request }) => {
  const { code, name } = await findHsaExamWithoutCover(request);

  await page.goto(`${WEB_URL}/?q=${encodeURIComponent(code)}`);
  const card = page.getByRole("article").filter({ has: page.getByRole("heading", { name, exact: true }) });
  const cardCover = card.locator("svg").filter({ hasText: /^HSA$/ });
  await expect(cardCover).toBeVisible();
  const originalPaint = await coverPaint(cardCover);
  await card.getByRole("heading", { name, exact: true }).getByRole("link").click();
  await expect(page).toHaveURL(`${WEB_URL}/exams/${encodeURIComponent(code)}`);
  const detailCover = page.getByRole("main").locator("svg").filter({ hasText: /^HSA$/ });
  await expect(detailCover).toBeVisible();
  expect(await coverPaint(detailCover)).toEqual(originalPaint);

  // Thử độc lập từng màu ngay trong tài liệu, không ghi cấu hình của admin.
  async function withPalette(primary: string, accent: string) {
    await page.locator("html").evaluate((root, colors) => {
      root.style.setProperty("--color-primary-500", colors.primary);
      root.style.setProperty("--color-accent-500", colors.accent);
    }, { primary, accent });
    return coverPaint(detailCover);
  }
  const first = await withPalette("#aa315e", "#41a8d5");
  const primaryChanged = await withPalette("#27643a", "#41a8d5");
  expect(primaryChanged.paper).not.toBe(first.paper);
  expect(primaryChanged.ink).toBe(first.ink);
  const accentChanged = await withPalette("#27643a", "#a26722");
  expect(accentChanged.ink).not.toBe(primaryChanged.ink);
  expect(accentChanged.paper).toBe(primaryChanged.paper);
});

test("trang chi tiết /exams/[code]: mép trái logo header, nội dung chính và logo footer trùng nhau ±1px ở 1280 và 1440", async ({ page, request }) => {
  const { code } = await findHsaExamWithoutCover(request);
  await page.goto(`${WEB_URL}/exams/${encodeURIComponent(code)}`);
  await page.evaluate(() => document.fonts.ready);

  const headerLogo = page.getByRole("banner").getByRole("link", { name: "Thi360", exact: true });
  const mainBlock = page.getByRole("main").locator("section").first();
  const footerLogo = page.getByRole("contentinfo").getByRole("link", { name: "Thi360", exact: true });

  for (const width of [1280, 1440]) {
    await page.setViewportSize({ width, height: 900 });
    const headerLeft = await headerLogo.evaluate((el) => el.getBoundingClientRect().left);
    const mainLeft = await mainBlock.evaluate((el) => el.getBoundingClientRect().left);
    const footerLeft = await footerLogo.evaluate((el) => el.getBoundingClientRect().left);
    expect(Math.abs(mainLeft - headerLeft), `mép trái nội dung chính · ${width}px`).toBeLessThanOrEqual(1);
    expect(Math.abs(footerLeft - headerLeft), `mép trái logo footer · ${width}px`).toBeLessThanOrEqual(1);
  }
});

test("hồ sơ HSA khi giảm chuyển động: cuộn đổi tờ không có transition/animation và tới được câu hỏi cả ba tờ bằng bàn phím", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto(WEB_URL);
  await page.evaluate(() => document.fonts.ready);

  const folio = page.locator("#formats");
  const track = folio.locator('[data-pinned="true"]');
  const tabs = page.getByRole("tablist", { name: "Ba hình thức luyện thi" });
  const full = tabs.getByRole("tab", { name: /đầy đủ/i });
  const part = tabs.getByRole("tab", { name: /theo phần/i });
  const subject = tabs.getByRole("tab", { name: /theo môn/i });
  const panel = page.getByRole("tabpanel");

  const expectNoMotion = async (expectedActive: number) => {
    const motion = await folio.evaluate((root) => {
      const running = document.getAnimations().filter((anim) => {
        const target = (anim.effect as KeyframeEffect | null)?.target;
        return target instanceof Element && root.contains(target);
      }).length;
      const hasActiveTransition = (style: CSSStyleDeclaration) => {
        const props = style.transitionProperty.split(",");
        const durations = style.transitionDuration.split(",");
        return props.some((prop, idx) => {
          if (prop.trim() === "none") return false;
          const duration = durations[idx % durations.length] ?? "0";
          return parseFloat(duration) > 0;
        });
      };
      const hasAnimation = (style: CSSStyleDeclaration) =>
        style.animationName.split(",").some((name) => name.trim() !== "none");
      const describe = (el: Element, pseudo?: string) => {
        const rawClass = typeof (el as HTMLElement).className === "string" ? (el as HTMLElement).className.trim() : "";
        const cls = rawClass ? `.${rawClass.split(/\s+/).join(".")}` : "";
        return `${el.tagName.toLowerCase()}${cls}${pseudo ?? ""}`;
      };
      const animated: string[] = [];
      for (const el of [root, ...root.querySelectorAll("*")]) {
        const style = getComputedStyle(el);
        if (hasActiveTransition(style) || hasAnimation(style)) animated.push(describe(el));
        if (el.matches('[role="tab"]')) {
          const before = getComputedStyle(el, "::before");
          if (hasActiveTransition(before) || hasAnimation(before)) animated.push(describe(el, "::before"));
        }
      }
      const panels = [...root.querySelectorAll<HTMLElement>('[role="tabpanel"]')].map((el, index) => {
        const computed = getComputedStyle(el);
        return {
          index,
          visibility: computed.visibility,
          opacity: Number(computed.opacity),
          inlineVisibility: el.style.visibility,
          inlineOpacity: el.style.opacity,
          start: el.style.getPropertyValue("--sheet-start"),
          end: el.style.getPropertyValue("--sheet-end"),
          scale: el.style.getPropertyValue("--sheet-scale"),
        };
      });
      return { running, animated, panels };
    });
    expect(motion.running).toBe(0);
    expect(motion.animated).toEqual([]);
    expect(motion.panels).toHaveLength(3);
    for (const item of motion.panels) {
      if (item.index === expectedActive) {
        expect(item).toMatchObject({
          visibility: "visible",
          opacity: 1,
          inlineVisibility: "visible",
          inlineOpacity: "1",
          start: "0%",
          end: "0%",
          scale: "1",
        });
      } else {
        expect(item).toMatchObject({
          visibility: "hidden",
          opacity: 0,
          inlineVisibility: "hidden",
          inlineOpacity: "0",
        });
      }
    }
  };

  const runwayMetrics = await track.evaluate((el) => {
    const pin = el.firstElementChild as HTMLElement;
    const runway = el.lastElementChild as HTMLElement;
    const inset = parseFloat(getComputedStyle(pin).top) || 0;
    const top = el.getBoundingClientRect().top + scrollY;
    return { base: top - inset, stride: runway.offsetHeight / 2 };
  });
  await expectNoMotion(0);

  await page.evaluate((top) => window.scrollTo({ top, behavior: "instant" }), runwayMetrics.base + runwayMetrics.stride * 0.6);
  await expect(part).toHaveAttribute("aria-selected", "true");
  await expectNoMotion(1);

  await page.evaluate((top) => window.scrollTo({ top, behavior: "instant" }), runwayMetrics.base + runwayMetrics.stride * 0.4);
  await expect(full).toHaveAttribute("aria-selected", "true");
  await expectNoMotion(0);

  await page.evaluate((top) => window.scrollTo({ top, behavior: "instant" }), runwayMetrics.base + runwayMetrics.stride);
  await expect(part).toHaveAttribute("aria-selected", "true");
  await expectNoMotion(1);

  await page.evaluate((top) => window.scrollTo({ top, behavior: "instant" }), runwayMetrics.base + runwayMetrics.stride * 2);
  await expect(subject).toHaveAttribute("aria-selected", "true");
  await expectNoMotion(2);

  await page.getByRole("list", { name: "Các kỳ thi" }).getByRole("link").last().focus();
  await page.keyboard.press("Tab");
  await expect(tabs.getByRole("tab", { selected: true })).toBeFocused();

  await page.keyboard.press("Home");
  await expectNoMotion(0);
  await expect(full).toBeFocused();
  await expect(full).toHaveAttribute("aria-selected", "true");
  await page.keyboard.press("Tab");
  await expect(panel).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(panel.getByRole("button").first()).toBeFocused();

  await page.keyboard.press("Shift+Tab");
  await page.keyboard.press("Shift+Tab");
  await expect(full).toBeFocused();
  await page.keyboard.press("ArrowRight");
  await expectNoMotion(1);
  await expect(part).toBeFocused();
  await expect(part).toHaveAttribute("aria-selected", "true");
  await page.keyboard.press("Tab");
  await expect(panel).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(panel.getByRole("textbox")).toBeFocused();

  await page.keyboard.press("Shift+Tab");
  await page.keyboard.press("Shift+Tab");
  await expect(part).toBeFocused();
  await page.keyboard.press("ArrowRight");
  await expectNoMotion(2);
  await expect(subject).toBeFocused();
  await expect(subject).toHaveAttribute("aria-selected", "true");
  await page.keyboard.press("Tab");
  await expect(panel).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(panel.getByRole("button").first()).toBeFocused();
});

async function openLanding(page: Page, url = WEB_URL): Promise<void> {
  // Giữ phần tử hiện dần khi cuộn ở trạng thái cuối trong ảnh chụp toàn trang.
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.goto(url);
  await expect(page.getByRole("article").first()).toBeVisible();
  await expect(page.locator('[aria-busy="true"]')).toHaveCount(0);
  await expect(page.getByTestId("user-menu-placeholder")).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}

test.describe("Ảnh landing 1440x900", () => {
  test.describe.configure({ timeout: 120_000 });

  let browser: Browser;

  test.beforeAll(async () => {
    browser = await launchMatrixBrowser();
  });

  test.afterAll(async () => {
    await browser.close();
  });

  for (const cell of matrixCells().filter((item) => item.width === 1280)) {
    test(`1440-${cell.mode}-${cell.lang}: trang chủ /`, async () => {
      const context = await openMatrixContext(browser, cell, WEB_URL);
      const page = await context.newPage();
      try {
        await page.setViewportSize({ width: 1440, height: 900 });
        await openLanding(page);
        const shot = path.join(visualDir(), `landing-1440-${cell.mode}-${cell.lang}.png`);
        await page.screenshot({ path: shot, fullPage: true });
        const overflow = await auditHorizontalOverflow(page);
        expect(
          overflow.scrollWidth,
          `landing 1440-${cell.mode}-${cell.lang}: tràn ngang ${overflow.offenders.join("; ")}`,
        ).toBeLessThanOrEqual(overflow.clientWidth);
      } finally {
        await context.close();
      }
    });
  }
});
