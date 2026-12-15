import { createHmac } from "node:crypto";
import {
  expect,
  request as playwrightRequest,
  test,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Page,
} from "@playwright/test";
import { adminApi, ADMIN_URL, loginAdmin, RUN_ID, WEB_URL } from "./helpers/editor-qa";
import { ACCOUNT_PASSWORD, createVerifiedAccount } from "./helpers/mail";
import { createPlatformApiContext } from "./helpers/platform";

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const DROP_URL = `${API_URL}/api/v1/test/realtime/drop`;
const CLOCK_URL = `${API_URL}/api/v1/test/clock`;
const MOCK_VNPAY_SECRET = process.env.THI360_VNPAY_MOCK_SECRET ?? "dev-only-mock-vnpay-signing-key";
const NON_ANNOUNCER_ALERTS = '[role="alert"]:not(#__next-route-announcer__)';

function javaUrlEncode(value: string): string {
  return encodeURIComponent(value)
    .replace(/%20/g, "+")
    .replace(/[!'()~]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`);
}

/** Dựng URL IPN trả trạng thái `UNKNOWN` (TransactionStatus=01, ResponseCode=99) ký bằng khóa mock của profile `e2e`. */
function buildUnknownIpnUrl(successIpnUrl: string): string {
  const parsed = new URL(successIpnUrl, API_URL);
  const params = new Map<string, string>();
  for (const [k, v] of parsed.searchParams.entries()) {
    if (!v || k === "vnp_SecureHash" || k === "vnp_SecureHashType") continue;
    params.set(k, v);
  }
  params.set("vnp_ResponseCode", "99");
  params.set("vnp_TransactionStatus", "01");
  const signData = [...params.entries()]
    .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0))
    .map(([k, v]) => `${javaUrlEncode(k)}=${javaUrlEncode(v)}`)
    .join("&");
  const hash = createHmac("sha512", MOCK_VNPAY_SECRET).update(signData, "utf8").digest("hex");
  return `${parsed.pathname}?${signData}&vnp_SecureHash=${hash}`;
}

let staffSeq = 0;

interface CreatedLearnerTicket {
  ticketId: string;
  code: string;
  userId: string;
  username: string;
  fullName: string;
}

interface StaffUser {
  id: string;
  roleId: string;
  username: string;
  password: string;
}

async function createLearnerTicket(
  learnerPrefix: string,
  description: string,
  category: "OTHER" | "ORDER" = "OTHER",
): Promise<CreatedLearnerTicket> {
  const { account } = await createVerifiedAccount(learnerPrefix);
  const learnerCtx = await playwrightRequest.newContext({ baseURL: WEB_URL });
  try {
    const login = await learnerCtx.post("/api/v1/auth/login", {
      headers: { origin: WEB_URL },
      data: { identifier: account.username, password: account.password },
    });
    expect(login.status(), "learner login").toBe(200);
    const meRes = await learnerCtx.get("/api/v1/me");
    expect(meRes.status(), "learner /me").toBe(200);
    const me = (await meRes.json()) as { id: string; fullName?: string };
    const state = await learnerCtx.storageState();
    const xsrf = state.cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";

    const createRes = await learnerCtx.post("/api/v1/me/support/tickets", {
      headers: { origin: WEB_URL, "x-xsrf-token": decodeURIComponent(xsrf) },
      data: {
        requestKey: crypto.randomUUID(),
        category,
        description,
      },
    });
    expect(createRes.status(), await createRes.text()).toBe(200);
    const created = (await createRes.json()) as { ticketId: string; code?: string };

    const detailRes = await learnerCtx.get(`/api/v1/me/support/tickets/${created.ticketId}`);
    expect(detailRes.status()).toBe(200);
    const detail = (await detailRes.json()) as { code?: string };
    return {
      ticketId: created.ticketId,
      code: detail.code?.trim() || created.code?.trim() || created.ticketId.slice(0, 8),
      userId: me.id,
      username: account.username,
      fullName: me.fullName?.trim() || account.fullName,
    };
  } finally {
    await learnerCtx.dispose();
  }
}

async function createStaffWithPermissions(permissionCodes: string[]): Promise<StaffUser> {
  const { api, headers } = await adminApi();
  staffSeq += 1;
  const suffix = `${RUN_ID}_${staffSeq}`.toUpperCase().replace(/[^A-Z0-9_]/g, "");
  const roleCode = `RT_ROLE_${suffix}`.slice(0, 40);
  const username = `rt.staff.${RUN_ID}.${staffSeq}`.toLowerCase().slice(0, 30);
  let roleId = "";
  let userId = "";

  try {
    const roleRes = await api.post(`${ADMIN_URL}/api/v1/admin/roles`, {
      headers,
      data: {
        access: "MANAGE",
        code: roleCode,
        name: `RT Staff Role ${staffSeq}`,
        permissionCodes,
        status: "ACTIVE",
      },
    });
    expect(roleRes.status(), `create role ${roleCode}: ${await roleRes.text()}`).toBe(201);
    roleId = ((await roleRes.json()) as { id: string }).id;

    const userRes = await api.post(`${ADMIN_URL}/api/v1/admin/users`, {
      headers,
      data: {
        username,
        fullName: `RT Staff ${staffSeq}`,
        password: ACCOUNT_PASSWORD,
        mustChangePassword: false,
        roleIds: [roleId],
      },
    });
    expect(userRes.status(), `create user ${username}: ${await userRes.text()}`).toBe(201);
    userId = ((await userRes.json()) as { id: string }).id;
    return { id: userId, roleId, username, password: ACCOUNT_PASSWORD };
  } catch (err) {
    if (userId) {
      await api.delete(`${ADMIN_URL}/api/v1/admin/users/${userId}`, { headers }).catch(() => {});
    }
    if (roleId) {
      await api.delete(`${ADMIN_URL}/api/v1/admin/roles/${roleId}`, { headers }).catch(() => {});
    }
    throw err;
  } finally {
    await api.dispose();
  }
}

async function cleanupStaffUsers(staffList: StaffUser[]): Promise<void> {
  if (!staffList.length) return;
  let api: APIRequestContext | undefined;
  try {
    const session = await adminApi();
    api = session.api;
    const { headers } = session;
    for (const staff of staffList) {
      await api.delete(`${ADMIN_URL}/api/v1/admin/users/${staff.id}`, { headers }).catch(() => {});
      await api.delete(`${ADMIN_URL}/api/v1/admin/roles/${staff.roleId}`, { headers }).catch(() => {});
    }
  } catch {
    // Cleanup best-effort so test teardown never masks a real assertion failure.
  } finally {
    await api?.dispose().catch(() => {});
  }
}

async function loginCredentials(
  context: BrowserContext,
  identifier: string,
  password: string,
): Promise<void> {
  const res = await context.request.post(`${WEB_URL}/api/v1/auth/login`, {
    headers: { origin: WEB_URL },
    data: { identifier, password },
  });
  expect(res.ok(), `login ${identifier}: ${res.status()}`).toBe(true);
  await context.addCookies([{ name: "thi360_locale", value: "vi", url: ADMIN_URL }]);
}

async function pickPaidStorefrontProductCode(): Promise<string> {
  const pub = await playwrightRequest.newContext({ baseURL: API_URL });
  try {
    const res = await pub.get("/api/v1/public/storefront/products", {
      params: { page: "0", size: "50" },
    });
    expect(res.status(), await res.text()).toBe(200);
    const body = (await res.json()) as {
      items?: Array<{ code: string; productType?: string; price?: number; listPrice?: number }>;
    };
    const paid =
      (body.items ?? []).find(
        (item) => item.productType === "EXAM" && (item.price ?? item.listPrice ?? 0) > 0,
      ) ?? (body.items ?? []).find((item) => (item.price ?? item.listPrice ?? 0) > 0);
    expect(paid, "No paid storefront product available in e2e stack").toBeDefined();
    return paid!.code;
  } finally {
    await pub.dispose();
  }
}

async function createUnknownPaymentOrder(
  browser: Browser,
): Promise<{ orderCode: string; failedIpnUrl: string }> {
  const productCode = await pickPaidStorefrontProductCode();
  const { cookies } = await createVerifiedAccount("rt-clock-pay");
  const studentCtx = await browser.newContext();
  try {
    await studentCtx.addCookies(cookies);
    const xsrf = cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";
    expect(xsrf, "Missing thi360_xsrf cookie for learner").toBeTruthy();

    const meRes = await studentCtx.request.get(`${WEB_URL}/api/v1/me`);
    expect(meRes.status()).toBe(200);
    const me = (await meRes.json()) as { id: string };

    const quoteRes = await studentCtx.request.post(`${WEB_URL}/api/v1/me/cart-quote`, {
      headers: { origin: WEB_URL, "x-xsrf-token": xsrf },
      data: { lines: [{ code: productCode, quantity: 1 }] },
    });
    expect(quoteRes.status(), await quoteRes.text()).toBe(200);
    const quote = (await quoteRes.json()) as {
      purchasable: boolean;
      quoteFingerprint: string;
      totals: { amountDueVnd: number };
    };
    expect(quote.purchasable, `product ${productCode} not purchasable`).toBe(true);

    const createRes = await studentCtx.request.post(`${WEB_URL}/api/v1/me/orders`, {
      headers: { origin: WEB_URL, "x-xsrf-token": xsrf, "Idempotency-Key": crypto.randomUUID() },
      data: {
        lines: [{ code: productCode, quantity: 1 }],
        quoteFingerprint: quote.quoteFingerprint,
        expectedAmountDue: quote.totals.amountDueVnd,
        expectedAccountId: me.id,
      },
    });
    expect(createRes.status(), await createRes.text()).toBe(201);
    const created = (await createRes.json()) as {
      order: { code: string };
      paymentUrl: string;
    };

    const studentPage = await studentCtx.newPage();
    await studentPage.goto(new URL(created.paymentUrl, API_URL).toString());
    await studentPage.waitForURL(/\/mock-vnpay/);
    const successLink = studentPage.locator('a[data-mock-action="success"]');
    await expect(successLink).toBeVisible();
    const successIpnUrl = await successLink.getAttribute("data-ipn-url");
    expect(successIpnUrl, "Mock VNPAY must expose data-ipn-url").toBeTruthy();
    const failedIpnUrl = await studentPage
      .locator('a[data-mock-action="failed"]')
      .getAttribute("data-ipn-url");
    expect(failedIpnUrl, "Mock VNPAY must expose failed data-ipn-url").toBeTruthy();

    // Đưa giao dịch sang trạng thái UNKNOWN (< 24h) để sau khi tua đồng hồ +25h đơn lọt nhóm PAYMENT_UNKNOWN_OVER_24H.
    const unknownIpnPath = buildUnknownIpnUrl(successIpnUrl!);
    const ipnCtx = await playwrightRequest.newContext();
    try {
      const ipnRes = await ipnCtx.get(`${API_URL}${unknownIpnPath}`);
      expect(ipnRes.status(), await ipnRes.text()).toBe(200);
      const ipnBody = (await ipnRes.json()) as { RspCode?: string };
      expect(ipnBody.RspCode, `Unexpected IPN response for unknown payment: ${JSON.stringify(ipnBody)}`).toBe("00");
    } finally {
      await ipnCtx.dispose();
    }
    return { orderCode: created.order.code, failedIpnUrl: failedIpnUrl! };
  } finally {
    await studentCtx.close();
  }
}

/**
 * Chuẩn bị sẵn một đơn đã thanh toán thành công ở lần thử 2 và lưu lại IPN thành công của lần thử 1.
 * Khi gọi `GET ${API_URL}${duplicateIpnUrl}`, backend ghi nhận `DUPLICATE_UNREFUNDED` và phát `ops.queues`.
 */
async function prepareDuplicateIpnOrder(
  browser: Browser,
): Promise<{ orderCode: string; duplicateIpnUrl: string }> {
  const productCode = await pickPaidStorefrontProductCode();
  const { cookies } = await createVerifiedAccount("rt-ops-pay");
  const studentCtx = await browser.newContext();
  try {
    await studentCtx.addCookies(cookies);
    const xsrf = cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";
    expect(xsrf, "Missing thi360_xsrf cookie for learner").toBeTruthy();

    const meRes = await studentCtx.request.get(`${WEB_URL}/api/v1/me`);
    expect(meRes.status()).toBe(200);
    const me = (await meRes.json()) as { id: string };

    const quoteRes = await studentCtx.request.post(`${WEB_URL}/api/v1/me/cart-quote`, {
      headers: { origin: WEB_URL, "x-xsrf-token": xsrf },
      data: { lines: [{ code: productCode, quantity: 1 }] },
    });
    expect(quoteRes.status(), await quoteRes.text()).toBe(200);
    const quote = (await quoteRes.json()) as {
      purchasable: boolean;
      quoteFingerprint: string;
      totals: { amountDueVnd: number };
    };
    expect(quote.purchasable, `product ${productCode} not purchasable`).toBe(true);

    const createRes = await studentCtx.request.post(`${WEB_URL}/api/v1/me/orders`, {
      headers: { origin: WEB_URL, "x-xsrf-token": xsrf, "Idempotency-Key": crypto.randomUUID() },
      data: {
        lines: [{ code: productCode, quantity: 1 }],
        quoteFingerprint: quote.quoteFingerprint,
        expectedAmountDue: quote.totals.amountDueVnd,
        expectedAccountId: me.id,
      },
    });
    expect(createRes.status(), await createRes.text()).toBe(201);
    const created = (await createRes.json()) as {
      order: { code: string };
      paymentUrl: string;
    };

    const studentPage = await studentCtx.newPage();
    await studentPage.goto(new URL(created.paymentUrl, API_URL).toString());
    await studentPage.waitForURL(/\/mock-vnpay/);
    const successLink1 = studentPage.locator('a[data-mock-action="success"]');
    await expect(successLink1).toBeVisible();
    const duplicateIpnUrl = await successLink1.getAttribute("data-ipn-url");
    expect(duplicateIpnUrl, "Mock VNPAY attempt 1 must expose data-ipn-url").toBeTruthy();

    await studentPage.locator('a[data-mock-action="failed"]').click();
    await studentPage.waitForURL(/\/checkout\/result/);

    const retryRes = await studentCtx.request.post(
      `${WEB_URL}/api/v1/me/orders/${encodeURIComponent(created.order.code)}/pay`,
      {
        headers: {
          origin: WEB_URL,
          "x-xsrf-token": xsrf,
          "Idempotency-Key": crypto.randomUUID(),
        },
      },
    );
    expect(retryRes.status(), await retryRes.text()).toBe(200);
    const retried = (await retryRes.json()) as { paymentUrl: string };
    await studentPage.goto(new URL(retried.paymentUrl, API_URL).toString());
    await studentPage.waitForURL(/\/mock-vnpay/);
    await studentPage.locator('a[data-mock-action="success"]').click();
    await studentPage.waitForURL(/\/checkout\/result/);
    await expect(studentPage.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();

    return { orderCode: created.order.code, duplicateIpnUrl: duplicateIpnUrl! };
  } finally {
    await studentCtx.close();
  }
}

async function waitForEventsStreamConnected(page: Page): Promise<void> {
  await page.waitForResponse(
    (res) => new URL(res.url()).pathname === "/api/v1/admin/events" && res.status() === 200,
    { timeout: 15_000 },
  );
}

async function openDashboardAndWaitReady(page: Page) {
  const waitOk = (pathname: string) =>
    page.waitForResponse(
      (res) => new URL(res.url()).pathname === pathname && res.status() === 200,
      { timeout: 15_000 },
    );
  const initialAttention = waitOk("/api/v1/admin/orders/attention");
  const initialActivity = waitOk("/api/v1/admin/attempts/activity-report");
  const initialReceipts = waitOk("/api/v1/admin/orders/receipts-report");
  const initialGradingCounts = waitOk("/api/v1/admin/grading/items/counts");
  const initialShiftJournal = waitOk("/api/v1/admin/audit-events");
  const initialPendingCases = page.waitForResponse(
    (res) => {
      const u = new URL(res.url());
      return (
        u.pathname === "/api/v1/admin/orders" &&
        u.searchParams.get("attention") === "PAID_UNFULFILLED" &&
        res.status() === 200
      );
    },
    { timeout: 15_000 },
  );
  const dashboardStream = waitForEventsStreamConnected(page);

  await page.goto(ADMIN_URL);
  const [initialAttentionRes] = await Promise.all([
    initialAttention,
    initialActivity,
    initialReceipts,
    initialGradingCounts,
    initialShiftJournal,
    initialPendingCases,
    dashboardStream,
  ]);
  await expect(page.getByRole("heading", { name: "Tổng quan vận hành" })).toBeVisible({
    timeout: 15_000,
  });
  await expect(
    page.getByRole("main").getByRole("status").filter({ hasText: "Đang tải" }),
  ).toHaveCount(0, { timeout: 15_000 });
  return initialAttentionRes;
}

function waitForQueueTableResponse(page: Page) {
  return page.waitForResponse(
    (res) => {
      const u = new URL(res.url());
      return (
        u.pathname === "/api/v1/admin/support/tickets/search" &&
        u.searchParams.get("size") !== "1" &&
        res.status() === 200
      );
    },
    { timeout: 15_000 },
  );
}

async function readTrailingCount(locator: ReturnType<Page["getByRole"]>): Promise<number> {
  const text = (await locator.textContent()) ?? "";
  const match = text.match(/(\d[\d.]*)\s*$/);
  return match?.[1] ? Number(match[1].replace(/\./g, "")) : -1;
}

async function cleanupDuplicateOrderBestEffort(orderCode: string): Promise<void> {
  let api: APIRequestContext | undefined;
  try {
    const session = await adminApi();
    api = session.api;
    const { headers } = session;
    const orderRes = await api.get(`${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(orderCode)}`);
    if (!orderRes.ok()) return;
    const order = (await orderRes.json()) as {
      payments?: Array<{
        id: string;
        state: string;
        duplicate: boolean;
        refundableAmountVnd: number;
      }>;
    };
    const excess = (order.payments ?? []).find(
      (p) => p.duplicate && p.state === "SUCCEEDED" && p.refundableAmountVnd > 0,
    );
    if (!excess) return;

    const decisionRes = await api.post(
      `${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(orderCode)}/payments/${excess.id}/refund-decisions`,
      {
        headers,
        data: {
          sourceCaseId: excess.id,
          amountVnd: excess.refundableAmountVnd,
          reason: "Dọn khoản thu thừa sau ca kiểm thử E2E",
        },
      },
    );
    if (!decisionRes.ok()) return;
    const decision = (await decisionRes.json()) as { id?: string };
    if (!decision.id) return;

    await api.post(
      `${ADMIN_URL}/api/v1/admin/orders/${encodeURIComponent(orderCode)}/payments/${excess.id}/refunds`,
      {
        headers: { ...headers, "idempotency-key": crypto.randomUUID() },
        data: {
          amountVnd: excess.refundableAmountVnd,
          kind: "API",
          reason: "Dọn khoản thu thừa sau ca kiểm thử E2E",
          decisionId: decision.id,
        },
      },
    );
  } catch {
    // Cleanup best-effort so test teardown never masks a real assertion failure.
  } finally {
    await api?.dispose().catch(() => {});
  }
}

async function resetTestClock(api: APIRequestContext): Promise<void> {
  await api.post(CLOCK_URL, { data: { reset: true } }).catch(() => {});
}

test.describe("Web admin thời gian thực SSE (AC-6 · UNI-3319)", () => {
  test("nhân viên từng nhóm quyền và platform admin: đúng phạm vi quyền, phiếu mới hiện <= 8s, nhật ký & dashboard đổi giao diện <= 18s", async ({
    browser,
    page,
  }) => {
    test.setTimeout(150_000);
    const createdStaff: StaffUser[] = [];
    const extraContexts: BrowserContext[] = [];
    let duplicateOrderCode: string | undefined;

    try {
      // 1) Dựng nhân viên mỗi nhóm một quyền theo Test data PLAN-S §T9.
      const supportStaff = await createStaffWithPermissions(["SUPPORT.VIEW"]);
      createdStaff.push(supportStaff);
      const auditStaff = await createStaffWithPermissions(["AUDIT.VIEW"]);
      createdStaff.push(auditStaff);
      const ordersStaff = await createStaffWithPermissions(["ORDER.VIEW"]);
      createdStaff.push(ordersStaff);

      // Nhân viên chỉ có SUPPORT.VIEW: vào được /support, bị chặn ở /audit (chờ thẻ từ chối hiện rồi mới kiểm bảng không có).
      const supportCtx = await browser.newContext();
      extraContexts.push(supportCtx);
      await loginCredentials(supportCtx, supportStaff.username, supportStaff.password);
      const supportPage = await supportCtx.newPage();
      await supportPage.goto(`${ADMIN_URL}/support`);
      await expect(supportPage.getByRole("heading", { name: "Hàng chờ hỗ trợ" })).toBeVisible({
        timeout: 15_000,
      });
      await supportPage.goto(`${ADMIN_URL}/audit`);
      await expect(supportPage.locator(NON_ANNOUNCER_ALERTS)).toContainText(
        "Không hiển thị trong phạm vi quyền",
        { timeout: 15_000 },
      );
      await expect(supportPage.getByRole("table", { name: "Nhật ký" })).toHaveCount(0);

      // Nhân viên chỉ có AUDIT.VIEW: vào được /audit, bị từ chối ở /support (chờ thông báo từ chối hiện trước).
      const auditCtx = await browser.newContext();
      extraContexts.push(auditCtx);
      await loginCredentials(auditCtx, auditStaff.username, auditStaff.password);
      const auditPage = await auditCtx.newPage();
      await auditPage.goto(`${ADMIN_URL}/audit`);
      await expect(auditPage.getByRole("table", { name: "Nhật ký" })).toBeVisible({
        timeout: 15_000,
      });
      await auditPage.goto(`${ADMIN_URL}/support`);
      await expect(
        auditPage.getByText("Không còn quyền đọc hoặc hồ sơ không tồn tại."),
      ).toBeVisible({ timeout: 15_000 });
      await expect(auditPage.getByRole("heading", { name: "Hàng chờ hỗ trợ" })).toHaveCount(0);

      // Nhân viên chỉ có ORDER.VIEW: chờ tải xong dữ liệu phần đơn rồi mới khẳng định không có mục chấm tự luận.
      const ordersCtx = await browser.newContext();
      extraContexts.push(ordersCtx);
      await loginCredentials(ordersCtx, ordersStaff.username, ordersStaff.password);
      const ordersPage = await ordersCtx.newPage();
      const ordersAttentionLoaded = ordersPage.waitForResponse(
        (res) =>
          new URL(res.url()).pathname === "/api/v1/admin/orders/attention" && res.status() === 200,
        { timeout: 15_000 },
      );
      await ordersPage.goto(ADMIN_URL);
      await ordersAttentionLoaded;
      await expect(ordersPage.getByRole("heading", { name: "Tổng quan vận hành" })).toBeVisible({
        timeout: 15_000,
      });
      await expect(ordersPage.getByRole("region", { name: "Việc cần xử lý" })).toBeVisible();
      await expect(ordersPage.getByRole("link", { name: /Câu tự luận chờ chấm/ })).toHaveCount(0);

      // 2) Platform admin mở được mọi màn vận hành: chờ đúng mốc đã tải của từng màn trước khi khẳng định không bị chặn.
      await loginAdmin(page.context(), "vi");
      const platformRoutes: Array<{ path: string; ready: () => Promise<void> }> = [
        {
          path: "/",
          ready: () =>
            expect(page.getByRole("heading", { name: "Tổng quan vận hành" })).toBeVisible({
              timeout: 15_000,
            }),
        },
        {
          path: "/support",
          ready: () =>
            expect(page.getByRole("heading", { name: "Hàng chờ hỗ trợ" })).toBeVisible({
              timeout: 15_000,
            }),
        },
        {
          path: "/support/incidents",
          ready: () =>
            expect(page.getByRole("heading", { name: "Sự cố" })).toBeVisible({
              timeout: 15_000,
            }),
        },
        {
          path: "/audit",
          ready: () =>
            expect(page.getByRole("table", { name: "Nhật ký" })).toBeVisible({
              timeout: 15_000,
            }),
        },
      ];
      for (const route of platformRoutes) {
        await page.goto(`${ADMIN_URL}${route.path}`);
        await route.ready();
        await expect(
          page.getByRole("heading", { name: "Bạn không có quyền vào trang này" }),
        ).toHaveCount(0);
        await expect(page.locator(NON_ANNOUNCER_ALERTS)).toHaveCount(0);
      }

      // 3) Hàng chờ hỗ trợ: phiếu mới tạo qua API hiện <= 8s mà không cần reload.
      const streamReady = waitForEventsStreamConnected(page);
      const initialQueueLoad = waitForQueueTableResponse(page);
      await page.goto(`${ADMIN_URL}/support?state=NEW`);
      await Promise.all([streamReady, initialQueueLoad]);

      const tag = `RT-${Date.now().toString(36)}`;
      const ticket = await createLearnerTicket("rt-desk", `Yêu cầu kiểm thử thời gian thực ${tag}`);
      await expect(page.locator(`#ticket-${ticket.ticketId}`)).toBeVisible({ timeout: 8_000 });

      // 4) Nhật ký: sự kiện mới hiện trên bảng <= 18s mà không cần reload.
      const initialAuditLoad = page.waitForResponse(
        (res) =>
          new URL(res.url()).pathname === "/api/v1/admin/audit-events" && res.status() === 200,
        { timeout: 15_000 },
      );
      await page.goto(`${ADMIN_URL}/audit`);
      await initialAuditLoad;
      await expect(page.getByRole("table", { name: "Nhật ký" })).toBeVisible({ timeout: 15_000 });
      const ticketForAudit = await createLearnerTicket(
        "rt-audit",
        `Sự kiện nhật ký thời gian thực ${tag}`,
      );
      await expect(page.getByRole("table", { name: "Nhật ký" })).toContainText(
        ticketForAudit.username,
        { timeout: 18_000 },
      );

      // 5) Dashboard <= 18s: dùng thao tác ghi thật phát ops.queues và kiểm giao diện đổi.
      const { orderCode, duplicateIpnUrl } = await prepareDuplicateIpnOrder(browser);
      duplicateOrderCode = orderCode;

      const initialAttentionRes = await openDashboardAndWaitReady(page);
      const beforeSummary = (await initialAttentionRes.json()) as {
        duplicateUnrefunded?: number;
      };
      const beforeDupCount = beforeSummary.duplicateUnrefunded ?? 0;

      const casesRegion = page.getByRole("region", { name: "Hồ sơ đang chờ" });
      await casesRegion.getByRole("combobox", { name: "Loại hồ sơ" }).click();
      const dupListInit = page.waitForResponse(
        (res) => {
          const u = new URL(res.url());
          return (
            u.pathname === "/api/v1/admin/orders" &&
            u.searchParams.get("attention") === "DUPLICATE_UNREFUNDED" &&
            res.status() === 200
          );
        },
        { timeout: 15_000 },
      );
      await page.getByRole("option", { name: "Thanh toán dư chưa hoàn" }).click();
      await dupListInit;

      // Mốc trước khi ghi: đơn orderCode CHƯA xuất hiện trong danh sách hồ sơ đang chờ.
      await expect(casesRegion.getByRole("link", { name: orderCode })).toHaveCount(0);

      // Thực hiện ghi thật: gửi IPN thành công của lần thanh toán 1 -> backend phát Topic.OPS_QUEUES.
      const ipnCtx = await playwrightRequest.newContext();
      try {
        const ipnRes = await ipnCtx.get(`${API_URL}${duplicateIpnUrl}`);
        expect(ipnRes.status(), await ipnRes.text()).toBe(200);
        const ipnBody = (await ipnRes.json()) as { RspCode?: string };
        expect(ipnBody.RspCode).toBe("00");
      } finally {
        await ipnCtx.dispose();
      }

      // Kiểm giao diện Dashboard tự cập nhật <= 18s (không reload): bóc đúng số cuối thẻ, không khớp nhầm tuổi chờ.
      const queueRegion = page.getByRole("region", { name: "Việc cần xử lý" });
      const dupQueueLink = queueRegion.getByRole("link", { name: /Thanh toán dư chưa hoàn/ });
      await expect(dupQueueLink).toBeVisible({ timeout: 18_000 });
      await expect
        .poll(() => readTrailingCount(dupQueueLink), { timeout: 18_000 })
        .toBe(beforeDupCount + 1);

      if (beforeDupCount < 5) {
        await expect(casesRegion.getByRole("link", { name: orderCode })).toBeVisible({
          timeout: 18_000,
        });
      } else {
        const lastPage = Math.floor(beforeDupCount / 5) + 1;
        const pageButton = casesRegion.getByRole("button", { name: `Trang ${lastPage}` });
        await expect(pageButton).toBeVisible({ timeout: 18_000 });
        await pageButton.click();
        await expect(casesRegion.getByRole("link", { name: orderCode })).toBeVisible({
          timeout: 15_000,
        });
      }
    } finally {
      if (duplicateOrderCode) {
        await cleanupDuplicateOrderBestEffort(duplicateOrderCode).catch(() => {});
      }
      for (const ctx of extraContexts) {
        await ctx.close().catch(() => {});
      }
      await cleanupStaffUsers(createdStaff).catch(() => {});
    }
  });

  test("mất một tín hiệu khi kênh vẫn khỏe (P-17 drop) vẫn hồi phục trong một chu kỳ lưới 60 giây + GET", async ({
    page,
  }) => {
    test.setTimeout(120_000);
    await loginAdmin(page.context(), "vi");

    const streamReady = waitForEventsStreamConnected(page);
    const initialQueueLoad = waitForQueueTableResponse(page);
    await page.goto(`${ADMIN_URL}/support?state=NEW`);
    await Promise.all([streamReady, initialQueueLoad]);
    await expect(page.getByRole("heading", { name: "Hàng chờ hỗ trợ" })).toBeVisible({
      timeout: 15_000,
    });
    // Đợi khung ready chuyển hub sang trạng thái khỏe (chu kỳ lưới 60s thay vì poll 4s).
    await page.waitForTimeout(1_500);

    const testApi = await playwrightRequest.newContext();
    try {
      const dropRes = await testApi.post(DROP_URL, {
        data: { topic: "desk.tickets", count: 1 },
      });
      expect(dropRes.status(), "POST /api/v1/test/realtime/drop (profile e2e)").toBe(200);

      const droppedTicket = await createLearnerTicket(
        "rt-drop",
        `Phiếu rơi tín hiệu ${Date.now().toString(36)}`,
      );

      // Quá mốc poll dự phòng 4s mà phiếu vẫn chưa hiện: chứng minh kênh SSE khỏe và drop thực sự chặn tín hiệu.
      await page.waitForTimeout(5_500);
      await expect(page.locator(`#ticket-${droppedTicket.ticketId}`)).toHaveCount(0);

      // Dù tín hiệu bị bỏ rơi khi kênh vẫn khỏe, lưới an toàn 60s + GET kéo phiếu mới về.
      await expect(page.locator(`#ticket-${droppedTicket.ticketId}`)).toBeVisible({
        timeout: 75_000,
      });
    } finally {
      await testApi.dispose();
    }
  });

  test("thay đổi chỉ do thời gian (qua TestClockController) và dữ liệu phụ từ module khác hiện trên giao diện sau lưới an toàn 60s", async ({
    browser,
    page,
  }) => {
    test.setTimeout(150_000);
    await loginAdmin(page.context(), "vi");

    const testApi = await playwrightRequest.newContext();
    const { api: platformApi, xsrf } = await createPlatformApiContext();
    const adminHeaders = { origin: ADMIN_URL, "x-xsrf-token": xsrf };
    let ticketCtx: BrowserContext | undefined;
    let unknownFailedIpnUrl: string | undefined;
    try {
      await resetTestClock(testApi);

      // 1) Tạo đơn có giao dịch UNKNOWN (< 24h) để kiểm thay đổi chỉ do đồng hồ qua TestClockController.
      const unknownOrder = await createUnknownPaymentOrder(browser);
      const unknownOrderCode = unknownOrder.orderCode;
      unknownFailedIpnUrl = unknownOrder.failedIpnUrl;

      // 2) Tạo phiếu hỗ trợ và lấy version tài khoản học viên để kiểm dữ liệu phụ đổi từ module identity.
      const ticket = await createLearnerTicket(
        "rt-clock",
        `Phiếu kiểm đồng hồ và tên học viên ${Date.now().toString(36)}`,
        "ORDER",
      );
      const userDetailRes = await platformApi.get(
        `${ADMIN_URL}/api/v1/admin/users/${ticket.userId}`,
      );
      expect(userDetailRes.status(), await userDetailRes.text()).toBe(200);
      const userDetail = (await userDetailRes.json()) as { version: number };

      const initialAttentionRes = await openDashboardAndWaitReady(page);
      const beforeSummary = (await initialAttentionRes.json()) as {
        paymentUnknownOver24h?: number;
      };
      const beforeUnknownCount = beforeSummary.paymentUnknownOver24h ?? 0;

      const casesRegion = page.getByRole("region", { name: "Hồ sơ đang chờ" });
      await casesRegion.getByRole("combobox", { name: "Loại hồ sơ" }).click();
      const unknownListInit = page.waitForResponse(
        (res) => {
          const u = new URL(res.url());
          return (
            u.pathname === "/api/v1/admin/orders" &&
            u.searchParams.get("attention") === "PAYMENT_UNKNOWN_OVER_24H" &&
            res.status() === 200
          );
        },
        { timeout: 15_000 },
      );
      await page.getByRole("option", { name: "Giao dịch treo quá 24 giờ" }).click();
      await unknownListInit;
      await expect(casesRegion.getByRole("link", { name: unknownOrderCode })).toHaveCount(0);

      // Mở chi tiết phiếu hỗ trợ ở cửa sổ trình duyệt riêng dùng chung cookie phiên để cả hai đều visible cùng lúc.
      ticketCtx = await browser.newContext();
      await ticketCtx.addCookies((await page.context().storageState()).cookies);
      const ticketPage = await ticketCtx.newPage();
      const ticketStream = waitForEventsStreamConnected(ticketPage);
      await ticketPage.goto(`${ADMIN_URL}/support/${ticket.ticketId}`);
      await ticketStream;
      await expect(ticketPage.getByText(ticket.code).first()).toBeVisible({ timeout: 15_000 });
      const updatedName = `Học viên Đổi Tên ${Date.now().toString(36)}`;
      await expect(ticketPage.getByText(updatedName)).toHaveCount(0);

      // Tua đồng hồ tiến 25 giờ (chỉ đổi thời gian, không phát SSE) và đổi tên học viên (module identity, không phát desk.tickets).
      const advanceRes = await testApi.post(CLOCK_URL, {
        data: { advanceSeconds: 25 * 3600 },
      });
      expect(advanceRes.status(), await advanceRes.text()).toBe(200);

      const patchUserRes = await platformApi.patch(
        `${ADMIN_URL}/api/v1/admin/users/${ticket.userId}`,
        {
          headers: adminHeaders,
          data: { fullName: updatedName, version: userDetail.version },
        },
      );
      expect(patchUserRes.status(), await patchUserRes.text()).toBe(200);

      // Sau một chu kỳ lưới an toàn 60s (không reload), cả hai màn phải tự đổi giao diện.
      const queueRegion = page.getByRole("region", { name: "Việc cần xử lý" });
      const unknownQueueLink = queueRegion.getByRole("link", { name: /Giao dịch treo quá 24 giờ/ });
      await expect(unknownQueueLink).toBeVisible({ timeout: 75_000 });
      await expect
        .poll(() => readTrailingCount(unknownQueueLink), { timeout: 75_000 })
        .toBeGreaterThanOrEqual(beforeUnknownCount + 1);
      await expect(casesRegion.getByRole("link", { name: unknownOrderCode })).toBeVisible({
        timeout: 75_000,
      });
      await expect(ticketPage.getByText(updatedName).first()).toBeVisible({ timeout: 75_000 });
    } finally {
      await ticketCtx?.close().catch(() => {});
      if (unknownFailedIpnUrl) {
        await testApi.get(`${API_URL}${unknownFailedIpnUrl}`).catch(() => {});
      }
      await resetTestClock(testApi);
      await testApi.dispose();
      await platformApi.dispose();
    }
  });

  test("ngắt luồng SSE chuyển về chu kỳ poll dự phòng và không hiện lỗi kênh hay chỉ báo kết nối (ĐT 22)", async ({
    page,
  }) => {
    test.setTimeout(60_000);
    await loginAdmin(page.context(), "vi");

    await page.route("**/api/v1/admin/events", (route) => route.abort("failed"));

    const initialQueueLoad = waitForQueueTableResponse(page);
    await page.goto(`${ADMIN_URL}/support?state=NEW`);
    await initialQueueLoad;
    await expect(page.getByRole("heading", { name: "Hàng chờ hỗ trợ" })).toBeVisible({
      timeout: 15_000,
    });

    // Không có banner/toast lỗi kết nối SSE nào hiện ra trên giao diện (loại trừ #__next-route-announcer__).
    await expect(page.locator(NON_ANNOUNCER_ALERTS)).toHaveCount(0);

    // Phiếu mới vẫn xuất hiện nhờ chu kỳ poll dự phòng 4 giây.
    const fallbackTicket = await createLearnerTicket(
      "rt-fallback",
      `Phiếu poll dự phòng ${Date.now().toString(36)}`,
    );
    await expect(page.locator(`#ticket-${fallbackTicket.ticketId}`)).toBeVisible({
      timeout: 15_000,
    });
    await expect(page.locator(NON_ANNOUNCER_ALERTS)).toHaveCount(0);
  });
});
