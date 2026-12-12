import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { ADMIN_URL, loginAdmin, WEB_URL } from "./helpers/editor-qa";
import { createVerifiedAccount } from "./helpers/mail";
import { createPlatformApiContext } from "./helpers/platform";
import { allExams, publishedExamSet, waitForPublishedExamSet, type PublishedExam } from "./helpers/published-exam-set";

interface CommerceSnapshotSummary {
  snapshotId: string;
  totals: Record<string, { availability: string; value: number | null; reason?: string }>;
}

interface AdminOrderDetail {
  code: string;
  state: string;
  lines: Array<{
    id: string;
    productCode: string;
    quantity: number;
    lineTotalVnd: number;
    returnedUnits: number;
    returns: Array<{ amountVnd: number; state: string }>;
  }>;
  items: Array<{ examId: string; examCode: string }>;
  grants: Array<{ examId: string; attempts: number; attemptsRevoked: number; attemptsLeft: number }>;
}

function vietnamTodayIso(): string {
  return new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Ho_Chi_Minh",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date());
}

function toDisplayDate(iso: string): string {
  const [y, m, d] = iso.split("-");
  return y && m && d ? `${d}/${m}/${y}` : iso;
}

function pickTwoPaidExams(): [PublishedExam, PublishedExam] {
  const set = publishedExamSet();
  const candidates = allExams().filter(
    (item) =>
      item.code !== set.discontinuedExam &&
      item.code !== set.voucherExam &&
      item.listing.priceVnd > 0,
  );
  if (candidates.length < 2) {
    throw new Error(`Need at least 2 paid published exams, found ${candidates.length}`);
  }
  return [candidates[0]!, candidates[1]!];
}

async function resolveAdminExamId(api: APIRequestContext, code: string): Promise<string> {
  const res = await api.get(`${ADMIN_URL}/api/v1/admin/exams`, {
    params: { q: code, page: "0", size: "50" },
  });
  expect(res.ok(), `GET /admin/exams?q=${code}: ${res.status()}`).toBe(true);
  const body = (await res.json()) as { items: Array<{ id: string; code: string }> };
  const match = body.items.find((item) => item.code === code);
  expect(match, `Missing exam with code ${code}`).toBeDefined();
  return match!.id;
}

async function applyCommerceProductSnapshot(
  api: APIRequestContext,
  xsrf: string,
  day: string,
  examId: string,
): Promise<CommerceSnapshotSummary> {
  const res = await api.post(`${ADMIN_URL}/api/v1/admin/reports/snapshots`, {
    headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
    data: {
      filterVersion: 1,
      filter: {
        group: "COMMERCE",
        fromDate: day,
        toDate: day,
        zone: "Asia/Ho_Chi_Minh",
        product: { type: "EXAM", id: examId },
      },
    },
  });
  expect(res.status(), `POST /admin/reports/snapshots: ${await res.text()}`).toBe(200);
  return (await res.json()) as CommerceSnapshotSummary;
}

function metricNumber(summary: CommerceSnapshotSummary, key: string): number {
  const m = summary.totals[key];
  if (!m || m.availability !== "DATA" || m.value == null) return 0;
  return m.value;
}

async function applyProductFilterOnReportsPage(
  page: Page,
  day: string,
  examId: string,
): Promise<CommerceSnapshotSummary> {
  await page.goto(`${ADMIN_URL}/reports?group=COMMERCE&from=${day}&to=${day}`);
  await expect(page.getByRole("heading", { level: 1, name: "Báo cáo vận hành" })).toBeVisible();

  await page.getByLabel("Từ ngày").fill(toDisplayDate(day));
  await page.getByLabel("Đến ngày").fill(toDisplayDate(day));

  const advancedBtn = page.getByRole("button", { name: /Bộ lọc khác/ });
  if ((await advancedBtn.getAttribute("aria-expanded")) !== "true") {
    await advancedBtn.click();
  }
  await page.getByLabel("Mã sản phẩm").fill(examId);

  const [response] = await Promise.all([
    page.waitForResponse(
      (r) =>
        new URL(r.url()).pathname === "/api/v1/admin/reports/snapshots" &&
        r.request().method() === "POST",
    ),
    page.getByRole("button", { name: "Xem báo cáo" }).click(),
  ]);
  expect(response.status()).toBe(200);
  const summary = (await response.json()) as CommerceSnapshotSummary;
  await expect(page.locator("#report-result")).toBeVisible();
  return summary;
}

test.describe("QA AC-6 · Hành trình giỏ hàng xuyên suốt", () => {
  let exam1: PublishedExam;
  let exam2: PublishedExam;
  let exam1Id = "";
  let exam2Id = "";

  test.beforeAll(async () => {
    test.setTimeout(300_000);
    const { api } = await createPlatformApiContext();
    try {
      await waitForPublishedExamSet(api, { timeoutMs: 240_000 });
      [exam1, exam2] = pickTwoPaidExams();
      exam1Id = await resolveAdminExamId(api, exam1.code);
      exam2Id = await resolveAdminExamId(api, exam2.code);
    } finally {
      await api.dispose();
    }
  });

  test("thêm >= 2 sản phẩm vào giỏ (1 có SL 2) -> VNPAY giả -> cấp lượt -> admin trả 1 đơn vị -> báo cáo theo sản phẩm phản ánh", async ({
    browser,
  }) => {
    // Allow up to 6 minutes so default 5-minute CashLedgerWorker interval still completes on unmodified stacks.
    test.setTimeout(380_000);
    const today = vietnamTodayIso();

    // Baseline report totals for both exams so assertions remain exact even if prior tests ran on the same DB.
    const platformBefore = await createPlatformApiContext();
    let baseExam1: { quantity: number; primary: number; refund: number; net: number };
    let baseExam2: { quantity: number; primary: number; refund: number; net: number };
    try {
      const snap1 = await applyCommerceProductSnapshot(platformBefore.api, platformBefore.xsrf, today, exam1Id);
      const snap2 = await applyCommerceProductSnapshot(platformBefore.api, platformBefore.xsrf, today, exam2Id);
      baseExam1 = {
        quantity: metricNumber(snap1, "quantity"),
        primary: metricNumber(snap1, "primary"),
        refund: metricNumber(snap1, "refund"),
        net: metricNumber(snap1, "net"),
      };
      baseExam2 = {
        quantity: metricNumber(snap2, "quantity"),
        primary: metricNumber(snap2, "primary"),
        refund: metricNumber(snap2, "refund"),
        net: metricNumber(snap2, "net"),
      };
    } finally {
      await platformBefore.api.dispose();
    }

    const { cookies: studentCookies } = await createVerifiedAccount("qa.cart");
    const studentCtx = await browser.newContext();
    let orderCode = "";
    try {
      await studentCtx.addCookies(studentCookies);
      const page = await studentCtx.newPage();

      const meRes = await studentCtx.request.get(`${WEB_URL}/api/v1/me`);
      expect(meRes.status()).toBe(200);
      const { id: accountId } = (await meRes.json()) as { id: string };

      await page.goto(`${WEB_URL}/exams/${encodeURIComponent(exam1.productCode)}`);
      const addExam1 = page.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      await expect(addExam1).toBeVisible();
      await addExam1.click();
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (1 sản phẩm)" })).toBeVisible();
      await addExam1.click();

      await expect
        .poll(async () =>
          page.evaluate((key) => {
            const raw = window.localStorage.getItem(key);
            if (!raw) return 0;
            const parsed = JSON.parse(raw) as { lines?: Array<{ quantity: number }> };
            return parsed.lines?.[0]?.quantity ?? 0;
          }, `thi360:cart:${accountId}`),
        )
        .toBe(2);

      await page.goto(`${WEB_URL}/exams/${encodeURIComponent(exam2.productCode)}`);
      const addExam2 = page.getByRole("complementary").getByRole("button", { name: "Thêm vào giỏ" });
      await expect(addExam2).toBeVisible();
      await addExam2.click();
      await expect(page.getByRole("banner").getByRole("link", { name: "Giỏ hàng (2 sản phẩm)" })).toBeVisible();

      await page.getByRole("link", { name: "Xem giỏ" }).click();
      await expect(page).toHaveURL(`${WEB_URL}/cart`);
      await expect(page.getByRole("heading", { level: 1, name: "Giỏ hàng" })).toBeVisible();
      await expect(page.getByText("2 sản phẩm · 3 đơn vị")).toBeVisible();

      await page.getByRole("link", { name: "Thanh toán" }).click();
      await expect(page).toHaveURL(/\/checkout\?from=cart/);
      await expect(page.getByText("Sản phẩm trong đơn (2 sản phẩm · 3 đơn vị)")).toBeVisible();

      await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
      await page.waitForURL(/\/mock-vnpay/);
      await page.locator('a[data-mock-action="success"]').click();

      await page.waitForURL(/\/checkout\/result/);
      await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();

      const detailHref = await page.getByRole("link", { name: "Xem chi tiết đơn" }).getAttribute("href");
      orderCode = decodeURIComponent((detailHref ?? "").split("/").pop() ?? "");
      expect(orderCode).toMatch(/^DH/i);

      await page.getByRole("link", { name: "Vào Bài thi của tôi" }).click();
      await expect(page).toHaveURL(`${WEB_URL}/home`);
      await expect(page.getByRole("heading", { name: exam1.name })).toBeVisible();
      await expect(page.getByRole("heading", { name: exam2.name })).toBeVisible();

      await expect
        .poll(async () =>
          page.evaluate((key) => {
            const raw = window.localStorage.getItem(key);
            if (!raw) return 0;
            const parsed = JSON.parse(raw) as { lines?: unknown[] };
            return parsed.lines?.length ?? 0;
          }, `thi360:cart:${accountId}`),
        )
        .toBe(0);
    } finally {
      await studentCtx.close();
    }

    const adminCtx = await browser.newContext();
    let line1TotalVnd = 0;
    let line2TotalVnd = 0;
    let returnedAmountVnd = 0;
    try {
      await loginAdmin(adminCtx, "vi");
      const page = await adminCtx.newPage();

      await page.goto(`${ADMIN_URL}/orders/${encodeURIComponent(orderCode)}`);
      await expect(page.getByRole("heading", { name: new RegExp(orderCode) })).toBeVisible();

      const linesTable = page.getByRole("table", { name: "Bảng dòng sản phẩm trong đơn" });
      await expect(linesTable).toBeVisible();
      await expect(linesTable.getByText(exam1.productCode)).toBeVisible();
      await expect(linesTable.getByText(exam2.productCode)).toBeVisible();

      const line1Row = linesTable.getByRole("row").filter({ hasText: exam1.productCode });
      await line1Row.getByRole("button", { name: /Trả lại đơn vị/ }).click();

      const dialog = page.getByRole("dialog");
      await expect(dialog).toBeVisible();
      await expect(dialog.getByText("Có thể trả tối đa 2 đơn vị")).toBeVisible();

      await dialog.getByLabel(/Lý do trả lại/).fill("QA-B E2E tra lai 1 don vi dong 1");
      await dialog.getByRole("button", { name: "Xác nhận trả lại đơn vị" }).click();
      await expect(dialog).toHaveCount(0);

      await expect(line1Row.getByText("Đã trả 1/2")).toBeVisible();
      const returnsTable = page.getByRole("table", { name: "Bảng yêu cầu trả lại đơn vị" });
      await expect(returnsTable.getByText("Hoàn tất")).toBeVisible();

      const detailRes = await adminCtx.request.get(
        `${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(orderCode)}`,
      );
      expect(detailRes.status()).toBe(200);
      const detail = (await detailRes.json()) as AdminOrderDetail;
      const line1 = detail.lines.find((l) => l.productCode === exam1.productCode);
      const line2 = detail.lines.find((l) => l.productCode === exam2.productCode);
      expect(line1).toBeDefined();
      expect(line2).toBeDefined();
      expect(line1!.returnedUnits).toBe(1);
      expect(line2!.returnedUnits).toBe(0);
      line1TotalVnd = line1!.lineTotalVnd;
      line2TotalVnd = line2!.lineTotalVnd;
      returnedAmountVnd = line1!.returns.find((r) => r.state === "COMPLETED")?.amountVnd ?? 0;
      expect(returnedAmountVnd).toBeGreaterThan(0);

      const exam1Grant = detail.grants.find((g) => g.examId === exam1Id);
      const exam2Grant = detail.grants.find((g) => g.examId === exam2Id);
      expect(exam1Grant).toMatchObject({
        attempts: exam1.listing.attemptsGranted * 2,
        attemptsRevoked: exam1.listing.attemptsGranted,
        attemptsLeft: exam1.listing.attemptsGranted,
      });
      expect(exam2Grant).toMatchObject({
        attempts: exam2.listing.attemptsGranted,
        attemptsRevoked: 0,
        attemptsLeft: exam2.listing.attemptsGranted,
      });

      const adminXsrf =
        (await adminCtx.cookies()).find((c) => c.name === "thi360_xsrf")?.value ?? "";
      expect(adminXsrf).toBeTruthy();

      await expect
        .poll(
          async () => {
            const snap = await applyCommerceProductSnapshot(adminCtx.request, adminXsrf, today, exam1Id);
            return {
              primary: metricNumber(snap, "primary"),
              refund: metricNumber(snap, "refund"),
              quantity: metricNumber(snap, "quantity"),
            };
          },
          { timeout: 330_000, intervals: [2_000, 3_000, 5_000] },
        )
        .toEqual({
          quantity: baseExam1.quantity + 2,
          primary: baseExam1.primary + line1TotalVnd,
          refund: baseExam1.refund + returnedAmountVnd,
        });

      const uiSnap1 = await applyProductFilterOnReportsPage(page, today, exam1Id);
      expect(metricNumber(uiSnap1, "quantity")).toBe(baseExam1.quantity + 2);
      expect(metricNumber(uiSnap1, "primary")).toBe(baseExam1.primary + line1TotalVnd);
      expect(metricNumber(uiSnap1, "refund")).toBe(baseExam1.refund + returnedAmountVnd);
      expect(metricNumber(uiSnap1, "net")).toBe(
        baseExam1.net + line1TotalVnd - returnedAmountVnd,
      );
      await expect(page.locator("#metric-quantity")).toBeVisible();
      await expect(page.locator("#metric-refund")).toBeVisible();
      await expect(page.locator("#metric-net")).toBeVisible();

      const uiSnap2 = await applyProductFilterOnReportsPage(page, today, exam2Id);
      expect(metricNumber(uiSnap2, "quantity")).toBe(baseExam2.quantity + 1);
      expect(metricNumber(uiSnap2, "primary")).toBe(baseExam2.primary + line2TotalVnd);
      expect(metricNumber(uiSnap2, "refund")).toBe(baseExam2.refund);
      expect(metricNumber(uiSnap2, "net")).toBe(baseExam2.net + line2TotalVnd);
    } finally {
      await adminCtx.close();
    }
  });
});
