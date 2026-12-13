import { expect, type Locator, type Page, test } from "@playwright/test";
import { ADMIN_URL, WEB_URL, loginAdmin } from "./helpers/editor-qa";

const api = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const viewports = [{ width: 320, height: 720 }, { width: 1440, height: 900 }] as const;
const labels = {
  vi: {
    language: "Chọn ngôn ngữ", theme: /^Chuyển sang chế độ/, notifications: /^Thông báo/, account: "Menu tài khoản",
    support: "Hỗ trợ", contact: "Bạn cần hỗ trợ về bài thi?", history: "Lịch sử luyện thi", myOrders: "Đơn của tôi",
    dashboard: "Bảng điều khiển", overview: "Tổng quan vận hành", trail: "Vị trí hiện tại",
    openNav: "Mở menu điều hướng", mainMenu: "Menu chính", orders: "Đơn hàng",
    journal: "Nhật ký", system: "Hệ thống", commerce: "Thương mại",
    operations: "Vận hành", desk: "Hỗ trợ", reports: "Báo cáo",
    period: "Kỳ báo cáo", filters: "Bộ lọc", table: "Bảng danh sách đơn hàng",
  },
  en: {
    language: "Change language", theme: /^Switch to .* mode$/, notifications: /^Notifications/, account: "Account menu",
    support: "Support", contact: "Need help with an exam?", history: "Practice history", myOrders: "My orders",
    dashboard: "Dashboard", overview: "Operations overview", trail: "Current location",
    openNav: "Open navigation menu", mainMenu: "Main menu", orders: "Orders",
    journal: "Audit log", system: "System", commerce: "Commerce",
    operations: "Operations", desk: "Support", reports: "Reports",
    period: "Reporting period", filters: "Filters", table: "Orders list table",
  },
} as const;
type Locale = keyof typeof labels;

async function loginSeed(page: Page, identifier: "student01" | "content.admin") {
  const response = await page.request.post(`${WEB_URL}/api/v1/auth/login`, {
    headers: { origin: WEB_URL },
    data: { identifier, password: process.env.THI360_DEV_PASSWORD ?? "Thi360@dev" },
  });
  await expect(response).toBeOK();
}

async function capture(page: Page, name: string) {
  await test.info().attach(name + ".png", { body: await page.screenshot({ animations: "disabled" }), contentType: "image/png" });
  await test.info().attach(name + ".aria.txt", { body: await page.locator("body").ariaSnapshot(), contentType: "text/plain" });
}

async function expectFits(page: Page) {
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth))
    .toBeLessThanOrEqual(0);
}

async function expectTouchTarget(button: Locator) {
  const { cssSize, hitSpan } = await button.evaluate(el => {
    const rect = el.getBoundingClientRect();
    const after = getComputedStyle(el, "::after");
    const extended = after.content !== "none" && after.position === "absolute" && after.pointerEvents !== "none";
    const cssSize = Math.max(
      Math.min(rect.width, rect.height),
      extended ? Math.min(parseFloat(after.width), parseFloat(after.height)) : 0,
    );
    const x = Math.floor(rect.x + rect.width / 2), y = Math.floor(rect.y + rect.height / 2);
    const hit = (dx: number, dy: number) => el.contains(document.elementFromPoint(x + dx, y + dy));
    if (!hit(0, 0)) return { cssSize, hitSpan: 0 };
    // Hit-testing detects occlusion but rasterization can add a pixel; the CSS size is checked separately.
    function reach(dx: number, dy: number) {
      let count = 0;
      while (count < 43 && hit((count + 1) * dx, (count + 1) * dy)) count++;
      return count;
    }
    return { cssSize, hitSpan: Math.min(reach(-1, 0) + 1 + reach(1, 0), reach(0, -1) + 1 + reach(0, 1)) };
  });
  const label = await button.getAttribute("aria-label");
  expect(cssSize, `${label}: CSS target size`).toBeGreaterThanOrEqual(44);
  expect(hitSpan, `${label}: unobstructed hit span`).toBeGreaterThanOrEqual(44);
}

async function expectTextContrast(heading: Locator) {
  const ratio = await heading.evaluate(el => {
    const ctx = document.createElement("canvas").getContext("2d")!;
    function luminance(color: string) {
      ctx.fillStyle = color;
      ctx.fillRect(0, 0, 1, 1);
      const channels = Array.from(ctx.getImageData(0, 0, 1, 1).data).slice(0, 3).map(v => {
        const c = v / 255;
        return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
      });
      return channels[0]! * 0.2126 + channels[1]! * 0.7152 + channels[2]! * 0.0722;
    }
    let bg = el;
    while (bg.parentElement && getComputedStyle(bg).backgroundColor === "rgba(0, 0, 0, 0)") bg = bg.parentElement;
    const a = luminance(getComputedStyle(el).color), b = luminance(getComputedStyle(bg).backgroundColor);
    return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
  });
  expect(ratio).toBeGreaterThanOrEqual(4.5);
}

async function checkShell(page: Page, target: "student-work" | "main", locale: Locale, touch: boolean) {
  const t = labels[locale];
  const banner = page.getByRole("banner"), main = page.getByRole("main");
  await expect(banner).toHaveCount(1);
  await expect(main).toHaveCount(1);
  await expect(main).toHaveAttribute("id", target);
  const skip = page.locator(`a[href="#${target}"]`);
  await page.keyboard.press("Tab");
  await expect(skip).toBeFocused();
  await expect(skip).toBeInViewport();
  await page.keyboard.press("Enter");
  await expect(page.locator(":target")).toHaveAttribute("id", target);
  if (target === "student-work") await expect(main).toBeFocused();

  const theme = banner.getByRole("button", { name: t.theme });
  const language = banner.getByRole("button", { name: t.language });
  const notifications = target === "student-work" ? banner.getByRole("button", { name: t.notifications }) : null;
  const account = banner.getByRole("button", { name: t.account });
  // UNI-3291 (#595): học viên đã đăng nhập ở màn < 640px có Sáng/Tối và Ngôn ngữ trong Menu tài khoản, không ở thanh đầu trang.
  if (target === "student-work" && (page.viewportSize()?.width ?? 1280) < 640) {
    await expect(theme).toBeHidden();
    await expect(language).toBeHidden();
    await notifications!.focus();
    await page.keyboard.press("Tab");
    await expect(account).toBeFocused();
    await page.keyboard.press("Enter");
    const menu = page.getByRole("menu");
    await expect(menu.getByRole("menuitem", { name: t.theme })).toBeVisible();
    await expect(menu.getByRole("menuitem", { name: new RegExp(`^${t.language}: `) })).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(account).toBeFocused();
    if (touch) {
      for (const control of [notifications!, account]) await expectTouchTarget(control);
    }
    await expectFits(page);
    return;
  }
  await theme.focus();
  await page.keyboard.press("Tab");
  await expect(language).toBeFocused();
  await expect.poll(() => language.evaluate(el => el.matches(":focus-visible") && getComputedStyle(el).boxShadow !== "none")).toBe(true);
  // UNI-3263 (#590): header học viên đặt chuông thông báo giữa Chọn ngôn ngữ và Menu tài khoản.
  if (notifications) {
    await page.keyboard.press("Tab");
    await expect(notifications).toBeFocused();
  }
  await page.keyboard.press("Tab");
  await expect(account).toBeFocused();
  if (notifications) {
    await page.keyboard.press("Shift+Tab");
    await expect(notifications).toBeFocused();
  }
  await page.keyboard.press("Shift+Tab");
  await expect(language).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("menuitemradio", { name: locale === "vi" ? "Tiếng Việt" : "English" })).toHaveAttribute("aria-checked", "true");
  await page.keyboard.press("Escape");
  await expect(language).toBeFocused();
  if (touch) {
    for (const control of [theme, language, ...(notifications ? [notifications] : []), account]) {
      await expectTouchTarget(control);
    }
  }
  await expectFits(page);
}

async function expectNoQueueOrReports(scope: Locator) {
  for (const path of ["/support", "/reports"]) {
    await expect(scope.locator(`a[href="${path}"],a[href^="${path}/"],a[href^="${path}?"]`)).toHaveCount(0);
  }
  await expect(scope.getByText(/^(Hỗ trợ|Báo cáo|Support|Reports)(\s*\(?\d+\)?)?$/)).toHaveCount(0);
}

async function expectClosedOperations(scope: Locator) {
  await expectNoQueueOrReports(scope);
  await expect(scope.locator('a[href="/audit"],a[href^="/audit/"],a[href^="/audit?"]')).toHaveCount(0);
  await expect(scope.getByText(/^(Nhật ký|Audit log)(\s*\(?\d+\)?)?$/)).toHaveCount(0);
}

async function openNavLink(nav: Locator, group: string, name: string, href: string) {
  const link = nav.getByRole("link", { name, exact: true });
  if (!(await link.isVisible())) await nav.getByRole("button", { name: group, exact: true }).press("ArrowRight");
  await expect(link).toBeVisible();
  await expect(link).toHaveAttribute("href", href);
  return link;
}

for (const viewport of viewports) {
  const touch = viewport.width === 320;
  test.describe(`W1 · ${viewport.width}px`, () => {
    test.use({ viewport, hasTouch: touch });
    for (const locale of ["vi", "en"] as const) {
      for (const theme of ["light", "dark"] as const) {
        const t = labels[locale];
        const sample = `${viewport.width}-${locale}-${theme}`;

        async function preferences(page: Page, url: string) {
          await page.context().addCookies([
            { name: "thi360_locale", value: locale, url },
            { name: "thi360_theme", value: theme, url },
          ]);
        }

        test(`learner orders → account → public contact · ${sample}`, async ({ page }) => {
          await loginSeed(page, "student01");
          await preferences(page, WEB_URL);
          const response = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/me/orders");
          await page.goto(`${WEB_URL}/account/orders`);
          expect((await response).status()).toBe(200);
          const heading = page.getByRole("heading", { level: 1, name: t.myOrders });
          await expect(heading).toBeVisible();
          await expect(page.locator("html")).toHaveAttribute("lang", locale);
          await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
          await expectTextContrast(heading);
          await checkShell(page, "student-work", locale, touch);
          const nav = page.getByRole("banner").getByRole("navigation");
          await expect(nav.locator('[aria-current="page"]')).toHaveAttribute("href", "/account/orders");
          const account = page.getByRole("button", { name: t.account });
          await capture(page, `learner-orders-${sample}`);
          await account.press("Enter");
          const menu = page.getByRole("menu");
          const support = menu.getByRole("menuitem", { name: t.support, exact: true });
          await expect(support).toHaveAttribute("href", "/#support");
          await expect(menu.locator('a[href^="/account/support"]')).toHaveCount(0);
          await capture(page, `learner-menu-${sample}`);
          await page.keyboard.press("Escape");
          await expect(account).toBeFocused();
          await nav.locator('a[href="/history"]').click();
          await expect(page.getByRole("heading", { level: 1, name: t.history })).toBeVisible();
          await nav.locator('a[href="/account/orders"]').click();
          await expect(heading).toBeVisible();
          await account.click();
          await support.click();
          await expect(page).toHaveURL(WEB_URL + "/#support");
          const contact = page.getByRole("region", { name: t.contact });
          await expect(contact.getByRole("heading", { name: t.contact })).toBeInViewport();
          await expect(contact.locator("form,input,textarea")).toHaveCount(0);
          await capture(page, `learner-contact-${sample}`);
        });

        test(`admin dashboard → orders · ${sample}`, async ({ page }) => {
          await loginAdmin(page.context(), locale);
          await preferences(page, ADMIN_URL);
          const report = page.waitForResponse(r => new URL(r.url()).pathname === "/api/v1/admin/orders/receipts-report");
          await page.goto(ADMIN_URL);
          expect((await report).status()).toBe(200);
          const main = page.getByRole("main");
          const heading = main.getByRole("heading", { level: 1, name: t.overview });
          await expect(heading).toBeVisible();
          await expect(page.locator("html")).toHaveAttribute("lang", locale);
          await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
          await expectTextContrast(heading);
          await checkShell(page, "main", locale, touch);
          const crumb = page.getByRole("navigation", { name: t.trail }).locator('[aria-current="page"]');
          await expect(crumb).toHaveText(t.dashboard);
          await expect(main.getByRole("combobox", { name: t.period })).toBeVisible();
          const access = await page.request.get(ADMIN_URL + "/api/v1/admin/operations/entries");
          expect(access.status()).toBe(200);
          // UNI-3082: platform admin bỏ qua mọi phạm vi vận hành, nên thấy đủ Hỗ trợ, Báo cáo, Nhật ký.
          expect(await access.json()).toEqual({ desk: true, reports: true, journal: true });
          // Tổng quan không còn lối tắt Hỗ trợ / Báo cáo / Nhật ký; vào bằng menu bên.
          await expect(main.getByRole("navigation", { name: t.operations })).toHaveCount(0);
          await expect(main.locator('a[href="/support"],a[href="/reports"],a[href="/audit"]')).toHaveCount(0);
          await capture(page, `admin-dashboard-${sample}`);
          const nav = page.getByRole("navigation", { name: t.mainMenu });
          const open = page.getByRole("button", { name: t.openNav });
          if (touch) {
            await expect(nav).toBeHidden();
            await open.press("Enter");
            await expect(page.getByRole("dialog").locator(":focus")).toHaveCount(1);
          }
          await expect(nav.getByRole("link", { name: t.dashboard })).toHaveAttribute("aria-current", "page");
          await openNavLink(nav, t.operations, t.desk, "/support");
          await openNavLink(nav, t.operations, t.reports, "/reports");
          await openNavLink(nav, t.system, t.journal, "/audit");
          if (touch) await capture(page, `admin-drawer-${sample}`);
          await (await openNavLink(nav, t.commerce, t.orders, "/orders")).click();
          await expect(page).toHaveURL(ADMIN_URL + "/orders");
          await expect(crumb).toHaveText(t.orders);
          const list = main.getByRole(touch ? "list" : "table", { name: t.table });
          await expect(list).toBeVisible();
          await expect(list).not.toHaveAttribute("aria-busy", "true");
          if (touch) {
            await expect(open).toBeFocused();
            await expect(main.getByRole("table", { name: t.table })).toHaveCount(0);
            const filters = main.getByRole("button", { name: t.filters, exact: true });
            await filters.click();
            await expect(filters).toHaveAttribute("aria-expanded", "true");
            await expect(main.getByPlaceholder("dd/mm/yyyy").first()).toBeVisible();
          }
          await expectFits(page);
          await capture(page, `admin-orders-${sample}`);
        });
      }
    }
  });
}

test("restricted content editor · no operations shortcuts, hints or order metrics", async ({ page }) => {
  await loginSeed(page, "content.admin");
  await page.context().addCookies([{ name: "thi360_locale", value: "vi", url: ADMIN_URL }]);
  await page.goto(ADMIN_URL);
  await expect(page.getByRole("heading", { name: labels.vi.overview })).toBeVisible();
  const nav = page.getByRole("navigation", { name: labels.vi.mainMenu });
  await openNavLink(nav, "Nội dung", "Ngân hàng câu hỏi", "/questions");
  await expect(nav.locator('a[href="/orders"]')).toHaveCount(0);
  await expectClosedOperations(nav);
  await expectClosedOperations(page.getByRole("main"));
  await expect(page.getByRole("button", { name: /^Giá trị đơn đã thu/ })).toHaveCount(0);
  await capture(page, "admin-restricted");
});

test("learner denied admin dashboard; signing out removes private account entries", async ({ page }) => {
  await loginSeed(page, "student01");
  await page.context().addCookies([{ name: "thi360_locale", value: "vi", url: WEB_URL }]);
  await page.goto(ADMIN_URL);
  await expect(page).toHaveURL(ADMIN_URL + "/forbidden");
  await expect(page.getByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeVisible();
  await expectClosedOperations(page.locator("body"));
  await page.goto(WEB_URL + "/history");
  await page.getByRole("button", { name: labels.vi.account }).click();
  await page.getByRole("menuitem", { name: "Đăng xuất" }).click();
  await expect(page).toHaveURL(WEB_URL + "/");
  await expect(page.getByRole("banner").getByRole("link", { name: "Đăng nhập" })).toBeVisible();
  await expect(page.getByRole("button", { name: labels.vi.account })).toHaveCount(0);
  expect((await page.request.get(api + "/api/v1/me")).status()).toBe(401);
});
