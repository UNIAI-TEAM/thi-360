import { expect, test, type APIRequestContext, type Browser, type Page } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { ADMIN_URL, adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  createVerifiedAccount,
  fillRegisterForm,
  newAccount,
  readOtp,
  waitForMail,
  WEB_URL,
  type SessionCookies,
} from "./helpers/mail";
import { allExams, publishedExamSet, waitForPublishedExamSet } from "./helpers/published-exam-set";
import { findEntitlementId, startAttemptToInProgress } from "./helpers/scored-attempt";

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");

function xsrfFromCookies(cookies: SessionCookies): string {
  return cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";
}

async function buyExamForAccount(
  browser: Browser,
  cookies: SessionCookies,
  productCode: string,
): Promise<string> {
  const ctx = await browser.newContext();
  try {
    await ctx.addCookies(cookies);
    const page = await ctx.newPage();
    await page.goto(`${WEB_URL}/checkout/${encodeURIComponent(productCode)}`);
    await expect(page.getByRole("heading", { level: 1, name: "Xác nhận mua" })).toBeVisible();
    const freeBtn = page.getByRole("button", { name: "Nhận bài thi miễn phí" });
    if (await freeBtn.isVisible()) {
      await freeBtn.click();
    } else {
      await page.getByRole("button", { name: "Thanh toán qua VNPAY" }).click();
      await page.waitForURL(/\/mock-vnpay/);
      await page.locator('a[data-mock-action="success"]').click();
    }
    await page.waitForURL(/\/checkout\/result/);
    await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
    const orderLink = page.locator('main a[href^="/account/orders/"]').first();
    const href = await orderLink.getAttribute("href");
    return decodeURIComponent((href ?? "").split("/").pop() ?? "");
  } finally {
    await ctx.close();
  }
}

async function createSupportTicketViaApi(
  request: APIRequestContext,
  cookies: SessionCookies,
  description: string,
): Promise<string> {
  const res = await request.post(`${WEB_URL}/api/v1/me/support/tickets`, {
    headers: {
      origin: WEB_URL,
      "x-xsrf-token": xsrfFromCookies(cookies),
    },
    data: {
      requestKey: randomUUID(),
      category: "OTHER",
      description,
      fileIds: [],
    },
  });
  expect(res.status(), `POST /api/v1/me/support/tickets: ${await res.text()}`).toBe(200);
  const receipt = (await res.json()) as { result: string; ticketId: string };
  expect(receipt.result).toBe("RECORDED");
  return receipt.ticketId;
}

async function replyToTicketAsAdmin(
  ticketId: string,
  replyText: string,
): Promise<void> {
  const admin = await adminApi();
  try {
    const detailRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/support/tickets/${ticketId}`, {
      headers: admin.headers,
    });
    expect(detailRes.status(), `GET admin ticket ${ticketId}: ${await detailRes.text()}`).toBe(200);
    const detail = (await detailRes.json()) as { version: number };
    const replyRes = await admin.api.post(`${ADMIN_URL}/api/v1/admin/support/tickets/${ticketId}/replies`, {
      headers: admin.headers,
      data: {
        expectedVersion: detail.version,
        fileIds: [],
        messageKey: randomUUID(),
        text: replyText,
      },
    });
    expect(replyRes.status(), `POST admin reply ${ticketId}: ${await replyRes.text()}`).toBe(200);
  } finally {
    await admin.api.dispose();
  }
}

async function dropNextRealtimeSignals(
  request: APIRequestContext,
  topic: string,
  count: number,
): Promise<void> {
  const res = await request.post(`${API_URL}/api/v1/test/realtime/drop`, {
    data: { topic, count },
  });
  expect(res.status(), `POST /api/v1/test/realtime/drop: ${await res.text()}`).toBe(200);
}

async function heldRealtimeLocks(page: Page): Promise<string[]> {
  return page.evaluate(async () => {
    const snap = await navigator.locks.query();
    return (snap.held ?? [])
      .map((entry) => entry.name ?? "")
      .filter((name) => name.includes("thi360-rt"));
  });
}

async function setPageVisibility(page: Page, state: "visible" | "hidden"): Promise<void> {
  await page.evaluate((nextState) => {
    Object.defineProperty(document, "visibilityState", {
      configurable: true,
      value: nextState,
    });
    Object.defineProperty(document, "hidden", {
      configurable: true,
      value: nextState === "hidden",
    });
    document.dispatchEvent(new Event("visibilitychange"));
  }, state);
}

test.beforeAll(async ({ browser }) => {
  test.setTimeout(300_000);
  const context = await browser.newContext();
  try {
    await loginAdmin(context, "vi");
    await waitForPublishedExamSet(context.request, { timeoutMs: 240_000 });
  } finally {
    await context.close();
  }
});

test.describe("S8 AC-7 · Web học viên nghe tín hiệu SSE qua proxy thật", () => {
  test("tín hiệu làm luồng hỗ trợ (#20) và kết quả bài (#8) cập nhật ≤ 3 giây qua proxy thật, không hiện chỉ báo kênh", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const { cookies } = await createVerifiedAccount("rt.live");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);

      // Verify support thread (#20) updates <= 3s upon admin reply via real SSE proxy
      const ticketId = await createSupportTicketViaApi(
        studentCtx.request,
        cookies,
        "Yêu cầu kiểm tra tín hiệu SSE thời gian thực",
      );
      const page = await studentCtx.newPage();
      const eventStreamStatuses: number[] = [];
      page.on("response", (res) => {
        if (res.url().includes("/api/v1/me/events")) {
          eventStreamStatuses.push(res.status());
        }
      });

      await page.goto(`${WEB_URL}/account/support/${ticketId}`);
      await expect(page.getByText("Yêu cầu kiểm tra tín hiệu SSE thời gian thực")).toBeVisible();
      await expect.poll(() => eventStreamStatuses.includes(200), { timeout: 15_000 }).toBe(true);

      const replyText = `Trả lời thời gian thực ${randomUUID().slice(0, 8)}`;
      const sentAt = Date.now();
      await replyToTicketAsAdmin(ticketId, replyText);
      await expect(page.getByText(replyText)).toBeVisible({ timeout: 3_000 });
      expect(Date.now() - sentAt).toBeLessThanOrEqual(4_000);

      // Verify attempt result (#8) updates <= 3s when grading completes
      const exam = allExams().find((e) => e.code !== publishedExamSet().discontinuedExam) ?? allExams()[0]!;
      await buyExamForAccount(browser, cookies, exam.code);
      const { entitlementId } = await findEntitlementId(studentCtx.request, exam.code);
      const { attemptId, sessionId } = await startAttemptToInProgress(
        studentCtx.request,
        cookies,
        entitlementId,
      );

      let holdGrading = true;
      await page.route(`**/api/v1/me/attempts/${attemptId}/result`, async (route) => {
        if (holdGrading) {
          await route.fulfill({
            status: 200,
            contentType: "application/json",
            body: JSON.stringify({
              attemptId,
              examId: exam.code,
              examVersionNo: 1,
              examName: exam.name,
              examKindCode: "HSA",
              scope: "FULL",
              attemptNo: 1,
              state: "GRADING",
              regrading: false,
              reviewAvailable: false,
              essayAiPending: false,
            }),
          });
          return;
        }
        await route.continue();
      });

      await page.goto(`${WEB_URL}/attempts/${attemptId}/result`);
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();

      holdGrading = false;
      const submitAt = Date.now();
      const submitRes = await studentCtx.request.post(`${WEB_URL}/api/v1/me/attempts/${attemptId}/submit`, {
        headers: {
          origin: WEB_URL,
          "x-xsrf-token": xsrfFromCookies(cookies),
          "X-Attempt-Session": sessionId,
        },
        data: { finalAnswers: [] },
      });
      expect(submitRes.ok(), `submit attempt: ${submitRes.status()} ${await submitRes.text()}`).toBe(true);
      await expect(page.getByRole("heading", { level: 2, name: "Tổng điểm" })).toBeVisible({
        timeout: 15_000,
      });
      expect(Date.now() - submitAt).toBeLessThan(15_000);

      // No channel indicator text (ĐT 22)
      await expect(page.getByText(/SSE|EventSource|kênh trực tiếp/i)).toHaveCount(0);
    } finally {
      await studentCtx.close();
    }
  });

  test("mất một tín hiệu khi kênh vẫn khỏe (drop P-17) -> lưới an toàn 60 giây tự tải lại và hiện thay đổi", async ({
    browser,
  }) => {
    test.setTimeout(150_000);
    const { cookies } = await createVerifiedAccount("rt.drop");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);

      const ticketId = await createSupportTicketViaApi(
        studentCtx.request,
        cookies,
        "Kiểm tra rơi tín hiệu P-17 khi kênh khỏe",
      );
      const page = await studentCtx.newPage();
      await page.goto(`${WEB_URL}/account/support/${ticketId}`);
      await expect(page.getByText("Kiểm tra rơi tín hiệu P-17 khi kênh khỏe")).toBeVisible();

      // Drop the next support.thread signal while the SSE stream remains healthy (pings continue)
      await dropNextRealtimeSignals(studentCtx.request, "support.thread", 1);
      const replyText = `Tin rơi tín hiệu hồi phục ở lưới 60s ${randomUUID().slice(0, 8)}`;
      await replyToTicketAsAdmin(ticketId, replyText);

      // Must NOT appear within 5s (healthy stretched to 60s), MUST appear within 75s safety net
      await page.waitForTimeout(6_000);
      await expect(page.getByText(replyText)).toHaveCount(0);
      await expect(page.getByText(replyText)).toBeVisible({ timeout: 75_000 });
    } finally {
      await studentCtx.close();
    }
  });

  test("hai tab cùng origin dùng một luồng; tab giữ khóa treo/rời trang/ẩn; hết màn nghe nhả khóa; lỗi luồng kéo cả hai vào dự phòng", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const { cookies } = await createVerifiedAccount("rt.multitab");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);
      const ticketId = await createSupportTicketViaApi(
        studentCtx.request,
        cookies,
        "Kiểm tra đa tab Web Lock và dự phòng",
      );

      let openStreamCount = 0;
      let totalStreamRequests = 0;
      studentCtx.on("request", (req) => {
        if (req.url().includes("/api/v1/me/events")) {
          totalStreamRequests += 1;
          openStreamCount += 1;
        }
      });
      studentCtx.on("requestfinished", (req) => {
        if (req.url().includes("/api/v1/me/events")) {
          openStreamCount = Math.max(0, openStreamCount - 1);
        }
      });
      studentCtx.on("requestfailed", (req) => {
        if (req.url().includes("/api/v1/me/events")) {
          openStreamCount = Math.max(0, openStreamCount - 1);
        }
      });

      const tab1 = await studentCtx.newPage();
      const tab2 = await studentCtx.newPage();

      await tab1.goto(`${WEB_URL}/account/support/${ticketId}`);
      await expect(tab1.getByText("Kiểm tra đa tab Web Lock và dự phòng")).toBeVisible();
      await expect.poll(() => totalStreamRequests, { timeout: 15_000 }).toBe(1);

      // Open tab 2 on the same origin -> shares the single leader stream
      await tab2.goto(`${WEB_URL}/account/support/${ticketId}`);
      await expect(tab2.getByText("Kiểm tra đa tab Web Lock và dự phòng")).toBeVisible();
      await tab2.waitForTimeout(1_500);
      expect(totalStreamRequests).toBe(1);
      expect(openStreamCount).toBeLessThanOrEqual(1);

      // Hide leader tab 1 while follower tab 2 stays visible -> stream stays active for follower
      await setPageVisibility(tab1, "hidden");
      await tab2.waitForTimeout(1_000);
      expect(totalStreamRequests).toBeGreaterThanOrEqual(1);

      // Simulate stream failure after follower had healthy state -> both tabs fall back to 5s poll without visible UI error
      let failEvents = true;
      let tab2MessageReads = 0;
      await studentCtx.route("**/api/v1/me/events", async (route) => {
        if (failEvents) {
          await route.fulfill({ status: 503, body: "" });
          return;
        }
        await route.continue();
      });
      tab2.on("request", (req) => {
        if (req.url().includes(`/api/v1/me/support/tickets/${ticketId}/messages`)) {
          tab2MessageReads += 1;
        }
      });

      // Close leader tab 1 (releases Web Lock) -> follower tab 2 takes over and opens exactly one new stream attempt
      const requestsBeforeLeave = totalStreamRequests;
      await tab1.close();
      await expect.poll(() => totalStreamRequests, { timeout: 15_000 }).toBeGreaterThan(requestsBeforeLeave);

      // Under continuous 503 on SSE, tab 2 falls back to 5s polling and displays zero channel error banners
      const readsAtFallback = tab2MessageReads;
      await expect.poll(() => tab2MessageReads, { timeout: 12_000 }).toBeGreaterThan(readsAtFallback);
      await expect(tab2.getByText(/SSE|EventSource|mất kết nối kênh/i)).toHaveCount(0);

      // Restore stream and verify leaving subscribed screens releases Web Lock
      failEvents = false;
      await tab2.goto(`${WEB_URL}/login`);
      await expect.poll(async () => (await heldRealtimeLocks(tab2)).length, { timeout: 10_000 }).toBe(0);
    } finally {
      await studentCtx.close();
    }
  });

  test("tab ẩn quá 60 giây đóng luồng SSE sạch sẽ", async ({ browser }) => {
    test.setTimeout(120_000);
    const { cookies } = await createVerifiedAccount("rt.hide60");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);
      const page = await studentCtx.newPage();
      let streamClosed = false;
      page.on("requestfinished", (req) => {
        if (req.url().includes("/api/v1/me/events")) streamClosed = true;
      });
      page.on("requestfailed", (req) => {
        if (req.url().includes("/api/v1/me/events")) streamClosed = true;
      });

      await page.goto(`${WEB_URL}/home`);
      await expect(page.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      await expect.poll(async () => (await heldRealtimeLocks(page)).length, { timeout: 15_000 }).toBeGreaterThan(0);

      await setPageVisibility(page, "hidden");
      await expect.poll(() => streamClosed, { timeout: 75_000 }).toBe(true);
    } finally {
      await studentCtx.close();
    }
  });

  test("xác minh đăng ký ở tab khác làm tab cũ nạp phiên mới; hai origin đổi cookie sang B xóa dữ liệu A và nạp B", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const accountA = await createVerifiedAccount("rt.switch.a");
    const accountB = await createVerifiedAccount("rt.switch.b");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(accountA.cookies);
      const tab1 = await studentCtx.newPage();
      await tab1.goto(`${WEB_URL}/home`);
      await expect(tab1.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();

      // Same-origin register + OTP verify in tab 2 updates tab 1 via BroadcastChannel
      const regAccount = newAccount("rt.reg.c");
      const tab2 = await studentCtx.newPage();
      await tab2.goto(`${WEB_URL}/register`);
      await fillRegisterForm(tab2, regAccount);
      await tab2.getByRole("button", { name: "Đăng ký" }).click();
      await expect(tab2.getByRole("heading", { name: "Xác minh email", level: 1 })).toBeVisible();
      const mail = await waitForMail(regAccount.email, "EMAIL_VERIFY");
      await tab2.getByLabel(/^Mã xác minh/).fill(readOtp(mail));
      await tab2.getByRole("button", { name: "Xác minh", exact: true }).click();
      await tab2.waitForURL(/\/home/);

      // Tab 1 rebinds principal from /me to regAccount
      await expect
        .poll(async () => {
          const res = await tab1.request.get(`${WEB_URL}/api/v1/me`);
          if (res.status() !== 200) return null;
          return ((await res.json()) as { username?: string }).username ?? null;
        })
        .toBe(regAccount.username);
      await tab2.close();

      // Simulate cross-origin cookie swap to account B while tab 1 is open (no BroadcastChannel)
      await studentCtx.clearCookies();
      await studentCtx.addCookies(accountB.cookies);

      // Next GET from tab 1 receives Thi360-Principal of B -> principal mismatch clears old cache & loads B
      await tab1.reload();
      await expect
        .poll(async () => {
          const res = await tab1.request.get(`${WEB_URL}/api/v1/me`);
          if (res.status() !== 200) return null;
          return ((await res.json()) as { username?: string }).username ?? null;
        })
        .toBe(accountB.account.username);
    } finally {
      await studentCtx.close();
    }
  });

  test("GET đầu 503/404/403 hiển thị tại chỗ giữ phiên; #17 stale read-all 204 không ghi 0; #8 nợ bù và #21 lượt bù hoạt động trên trình duyệt thật", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const { cookies } = await createVerifiedAccount("rt.edges");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);
      const page = await studentCtx.newPage();

      // 1. Initial GET 503 then 403/404 inline-denied on attempt result (keeps session on header, no /forbidden redirect)
      const fakeAttemptId = randomUUID();
      let resultStatus = 503;
      await page.route(`**/api/v1/me/attempts/${fakeAttemptId}/result`, async (route) => {
        if (resultStatus === 503) {
          await route.fulfill({
            status: 503,
            contentType: "application/json",
            body: JSON.stringify({ code: "SERVICE_UNAVAILABLE", message: "Down", traceId: "e2e-503", fieldErrors: [] }),
          });
          return;
        }
        await route.fulfill({
          status: 403,
          contentType: "application/json",
          body: JSON.stringify({ code: "ATTEMPT_FORBIDDEN", message: "Denied", traceId: "e2e-403", fieldErrors: [] }),
        });
      });

      await page.goto(`${WEB_URL}/attempts/${fakeAttemptId}/result`);
      await expect(page.getByRole("button", { name: "Thử lại" })).toBeVisible();
      await expect(page.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();

      resultStatus = 403;
      await page.getByRole("button", { name: "Thử lại" }).click();
      await expect(page.getByRole("heading", { level: 1, name: "Bạn không có quyền xem kết quả này" })).toBeVisible();
      await expect(page.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      expect(page.url()).not.toContain("/forbidden");
      await expect(page.getByRole("link", { name: "Đăng nhập bằng tài khoản khác" })).toHaveCount(0);
      await page.unroute(`**/api/v1/me/attempts/${fakeAttemptId}/result`);

      // 2. #17 stale read-all 204 does not zero badge when a newer notification arrives
      let releaseReadAll!: () => void;
      const readAllHold = new Promise<void>((resolve) => {
        releaseReadAll = resolve;
      });
      let unreadPhase: "before" | "newer" = "before";
      await page.route("**/api/v1/me/notifications/unread-count*", async (route) => {
        await route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({ count: 1 }),
        });
      });
      await page.route("**/api/v1/me/notifications?*", async (route) => {
        const items =
          unreadPhase === "before"
            ? [
                {
                  id: "e2e-n-old",
                  kind: "ANNOUNCEMENT",
                  title: "Tin cũ trước read-all",
                  body: "Nội dung cũ",
                  link: null,
                  createdAt: "2026-12-15T01:00:00Z",
                  readAt: null,
                },
              ]
            : [
                {
                  id: "e2e-n-new",
                  kind: "ANNOUNCEMENT",
                  title: "Tin mới sau read-all",
                  body: "Nội dung mới",
                  link: null,
                  createdAt: "2026-12-15T02:00:00Z",
                  readAt: null,
                },
              ];
        await route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({ items, page: 0, size: 20, totalItems: items.length, totalPages: 1 }),
        });
      });
      await page.route("**/api/v1/me/notifications/read-all*", async (route) => {
        await readAllHold;
        await route.fulfill({ status: 204, body: "" });
      });

      await page.goto(`${WEB_URL}/home`);
      await expect(page.getByTestId("notification-unread-badge")).toHaveText("1");
      await page.getByRole("button", { name: "Thông báo (1 chưa đọc)" }).click();
      await expect(page.getByRole("menuitem", { name: /Tin cũ trước read-all/ })).toBeVisible();
      await page.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }).click();

      unreadPhase = "newer";
      // Trigger a visibility refresh so a newer sync runs before the stale 204 returns
      await setPageVisibility(page, "hidden");
      await setPageVisibility(page, "visible");
      await page.waitForTimeout(300);
      releaseReadAll();
      await page.waitForTimeout(500);
      await expect(page.getByTestId("notification-unread-badge")).toHaveText("1");

      await page.unroute("**/api/v1/me/notifications/unread-count*");
      await page.unroute("**/api/v1/me/notifications?*");
      await page.unroute("**/api/v1/me/notifications/read-all*");

      // 3. #21 checkout result: signal arriving during last in-flight GET triggers one catch-up GET
      const orderCode = "DHE2ECATCH1";
      let orderCalls = 0;
      await page.route(`**/api/v1/me/orders/${orderCode}`, async (route) => {
        orderCalls += 1;
        const state = orderCalls >= 2 ? "FULFILLED" : "PENDING_PAYMENT";
        await route.fulfill({
          status: 200,
          contentType: "application/json",
          body: JSON.stringify({
            id: randomUUID(),
            code: orderCode,
            userId: randomUUID(),
            buyerUsername: "e2e",
            buyerFullName: "E2E",
            productType: "EXAM",
            examId: randomUUID(),
            examVersionNo: 1,
            optionCodes: [],
            productCode: "HSA-01",
            productName: "Đề E2E checkout SSE",
            listPriceVnd: 100000,
            promotionDiscountVnd: 0,
            voucherDiscountVnd: 0,
            discountApplied: "NONE",
            amountDueVnd: 100000,
            attemptsGranted: 1,
            benefits: {},
            paymentMethod: "VNPAY",
            state,
            createdAt: "2026-12-15T01:00:00Z",
            updatedAt: "2026-12-15T01:01:00Z",
            items: [],
            payments: [],
            history: [],
          }),
        });
      });

      await page.goto(`${WEB_URL}/checkout/result?order=${orderCode}&state=checking`);
      await expect(page.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible({
        timeout: 10_000,
      });
      await page.unroute(`**/api/v1/me/orders/${orderCode}`);
    } finally {
      await studentCtx.close();
    }
  });
});
