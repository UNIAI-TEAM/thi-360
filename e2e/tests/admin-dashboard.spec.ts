import { expect, test, type Page } from "@playwright/test";
import { ADMIN_URL, loginAdmin } from "./helpers/editor-qa";

test("dashboard: responsive report, day drilldown and real order detail entry points", async ({ page }) => {
  await loginAdmin(page.context(), "vi");
  // Fix only the aggregate read model. Session, shell, routing and permission gates use the app.
  const examId = "00000000-0000-4000-8000-000000002977";
  await page.route("**/api/v1/admin/attempts/activity-report?**", async (route) => {
    const { searchParams } = new URL(route.request().url());
    await route.fulfill({
      json: [
        {
          day: searchParams.get("end"),
          examId,
          examName: "HSA · Bài thi kiểm tra bố cục trên khung hẹp",
          kind: "HSA",
          starts: searchParams.get("days") === "30" ? 40 : 10,
          submitted: 8,
        },
      ],
    });
  });
  await page.route("**/api/v1/admin/orders/receipts-report?**", async (route) => {
    const { searchParams } = new URL(route.request().url());
    await route.fulfill({
      json: [
        {
          day: searchParams.get("end"),
          productId: examId,
          productName: "Đề HSA",
          productType: "EXAM",
          orders: 1,
          amountVnd: 125000,
        },
      ],
    });
  });
  await page.goto(ADMIN_URL);
  await expect(page.getByRole("heading", { name: "Tổng quan vận hành" })).toBeVisible();
  const period = page.getByRole("combobox", { name: "Kỳ báo cáo" });
  const report = page.locator("section").filter({ has: page.getByRole("heading", { name: "Báo cáo theo kỳ", exact: true }) });
  await expect(report.locator("[aria-live=polite] > div > strong")).toHaveText("10");
  for (const width of [360, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(period).toBeVisible();
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1))
      .toBe(true);
  }
  await period.click();
  await page.getByRole("option", { name: "30 ngày qua" }).click();
  await expect(report.locator("[aria-live=polite] > div > strong")).toHaveText("40");
  const receipts = report.getByRole("button", { name: /Tiền đã thu/ });
  await receipts.click();
  await expect(report.getByText("Tiền đã thu", { exact: true })).toBeVisible();
  await report.getByText("Bảng số liệu từng ngày", { exact: true }).click();
  await page.getByRole("combobox", { name: "Ngày", exact: true }).click();
  await page.getByRole("option").last().click();
  const sale = report.getByRole("link", { name: "Đề HSA", exact: true });
  await expect(sale).toHaveAttribute("href", /collected=true/);
  await sale.click();
  await expect(page).toHaveURL(/\/orders\?.*productId=/);
  await expect(page.getByRole("heading", { name: "Sổ đơn đã thu tiền" })).toBeVisible();
});

type Receipt = { day: string; amountVnd: number; orders: number };

function nextReceiptReport(page: Page, days: number) {
  return page.waitForResponse((response) => {
    const url = new URL(response.url());
    return url.pathname === "/api/v1/admin/orders/receipts-report" && url.searchParams.get("days") === String(days);
  });
}

test("dashboard: received order totals and average use the actual receipts for the selected period", async ({ page }) => {
  await loginAdmin(page.context(), "vi");
  const firstReport = nextReceiptReport(page, 7);
  await page.goto(ADMIN_URL);
  const report = page.locator("section").filter({ has: page.getByRole("heading", { name: "Báo cáo theo kỳ", exact: true }) });
  const products = page.locator("section").filter({ has: page.getByRole("heading", { name: "Sản phẩm bán chạy", exact: true }) });
  const period = page.getByRole("combobox", { name: "Kỳ báo cáo" });

  for (const days of [7, 30]) {
    const pending = days === 7 ? firstReport : nextReceiptReport(page, days);
    if (days === 30) {
      await period.click();
      await page.getByRole("option", { name: "30 ngày qua" }).click();
    }
    const response = await pending;
    expect(response.ok()).toBeTruthy();
    // The API returns two periods in one response. Prior-period sales must not enter these totals.
    const end = new URL(response.url()).searchParams.get("end")!;
    const first = new Date(Date.parse(end + "T00:00:00Z") - (days - 1) * 86_400_000).toISOString().slice(0, 10);
    const rows = ((await response.json()) as Receipt[]).filter((r) => first <= r.day && r.day <= end);
    const orders = rows.reduce((sum, r) => sum + r.orders, 0);
    const collected = rows.reduce((sum, r) => sum + r.amountVnd, 0);
    const vi = new Intl.NumberFormat("vi-VN");
    await expect(report.getByRole("button", { name: /Đơn đã thu/ })).toContainText(vi.format(orders));
    await expect(report.getByRole("button", { name: /Tiền đã thu/ })).toContainText(vi.format(collected) + " đ");
    await expect(products).toBeVisible();
    const daily = page.getByRole("region", { name: "Tiền thu theo ngày", exact: true });
    await expect(daily.getByRole("strong")).toHaveText(vi.format(collected) + " đ");
    if (orders > 0) {
      await expect(products).toContainText(vi.format(Math.round(collected / orders)) + " đ");
    }
  }
});

test("dashboard: the grading filter links live waiting cases to the anonymous grading screen", async ({ page }) => {
  await loginAdmin(page.context(), "vi");
  await page.goto(ADMIN_URL);
  const cases = page.getByRole("region", { name: "Hồ sơ đang chờ" });
  await cases.getByRole("combobox", { name: "Loại hồ sơ" }).click();
  const response = page.waitForResponse(r => {
    const url = new URL(r.url());
    return url.pathname === "/api/v1/admin/grading/items" && url.searchParams.get("state") === "WAITING"
      && url.searchParams.get("size") === "5";
  });
  await page.getByRole("option", { name: "Câu tự luận chờ chấm" }).click();
  const result = await response;
  expect(result.ok()).toBeTruthy();
  const { items } = await result.json() as { items: { itemId: string }[] };
  if (!items.length) {
    await expect(cases.getByText("Không có hồ sơ đang chờ ở nhóm này.")).toBeVisible();
    return;
  }
  const first = cases.getByRole("link").first();
  const href = "/grading/" + encodeURIComponent(items[0]!.itemId);
  await expect(first).toHaveAttribute("href", href);
  await first.click();
  await expect(page).toHaveURL(url => url.pathname === href);
});
