import { expect, test } from "@playwright/test";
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
  const starts = page.getByRole("button", { name: /^Lượt bắt đầu/ });
  await expect(starts).toContainText("10");
  for (const width of [360, 390, 768, 1024, 1440, 1920]) {
    await page.setViewportSize({ width, height: 900 });
    await expect(period).toBeVisible();
    await expect
      .poll(() => page.evaluate(() => document.documentElement.scrollWidth <= innerWidth + 1))
      .toBe(true);
  }
  await period.selectOption("30");
  await expect(starts).toContainText("40");
  const receipts = page.getByRole("button", { name: /^Giá trị đơn đã thu/ });
  await receipts.click();
  await expect(receipts).toHaveAttribute("aria-pressed", "true");
  await page.getByRole("combobox", { name: "Ngày", exact: true }).selectOption({ index: 30 });
  const sale = page.getByRole("link", { name: "Đề HSA", exact: true });
  await expect(sale).toHaveAttribute("href", /collected=true/);
  await sale.click();
  await expect(page).toHaveURL(/\/orders\?.*productId=/);
  await expect(page.getByRole("heading", { name: "Sổ đơn đã thu tiền" })).toBeVisible();
});
