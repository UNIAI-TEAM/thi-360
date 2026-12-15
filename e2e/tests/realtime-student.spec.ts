import {
  expect,
  request as playwrightRequest,
  test,
  type APIRequestContext,
  type Browser,
  type Page,
} from "@playwright/test";
import { randomUUID } from "node:crypto";
import { createServer, type ServerResponse } from "node:http";
import { ADMIN_URL, adminApi, loginAdmin } from "./helpers/editor-qa";
import {
  createVerifiedAccount,
  fillRegisterForm,
  newAccount,
  readOtp,
  registerViaApi,
  waitForMail,
  WEB_URL,
  type SessionCookies,
} from "./helpers/mail";
import { allExams, publishedExamSet, waitForPublishedExamSet } from "./helpers/published-exam-set";
import { findEntitlementId, startAttemptToInProgress } from "./helpers/scored-attempt";

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const REALTIME_LOCK_NAME = "thi360-rt";

function xsrfFromCookies(cookies: SessionCookies): string {
  return cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";
}

async function readAccountPrincipal(request: APIRequestContext): Promise<string> {
  const res = await request.get(`${WEB_URL}/api/v1/me`);
  expect(res.ok(), `GET /api/v1/me: ${res.status()} ${await res.text()}`).toBe(true);
  const principal = res.headers()["thi360-principal"]?.trim();
  expect(principal, "GET /api/v1/me thiếu header Thi360-Principal").toBeTruthy();
  return principal!;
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
  expect(
    res.status(),
    `POST /api/v1/me/support/tickets (cần THI360_OPERATIONS_INTAKE_WEB_ENABLED=true & THI360_OPERATIONS_INTAKE_WEB_VERSION=privacy-2026-12-12): ${await res.text()}`,
  ).toBe(200);
  const receipt = (await res.json()) as { result: string; ticketId: string };
  expect(receipt.result).toBe("RECORDED");
  return receipt.ticketId;
}

async function replyToTicketAsAdmin(ticketId: string, replyText: string): Promise<number> {
  const admin = await adminApi();
  try {
    const detailRes = await admin.api.get(`${ADMIN_URL}/api/v1/admin/support/tickets/${ticketId}`, {
      headers: admin.headers,
    });
    expect(detailRes.status(), `GET admin ticket ${ticketId}: ${await detailRes.text()}`).toBe(200);
    const detail = (await detailRes.json()) as { version: number };
    const sentAt = Date.now();
    const replyRes = await admin.api.post(
      `${ADMIN_URL}/api/v1/admin/support/tickets/${ticketId}/replies`,
      {
        headers: admin.headers,
        data: {
          expectedVersion: detail.version,
          fileIds: [],
          messageKey: randomUUID(),
          text: replyText,
        },
      },
    );
    expect(replyRes.status(), `POST admin reply ${ticketId}: ${await replyRes.text()}`).toBe(200);
    return sentAt;
  } finally {
    await admin.api.dispose();
  }
}

async function dropNextRealtimeSignals(topic: string, count: number): Promise<void> {
  const api = await playwrightRequest.newContext();
  try {
    const res = await api.post(`${API_URL}/api/v1/test/realtime/drop`, {
      data: { topic, count },
    });
    expect(res.status(), `POST /api/v1/test/realtime/drop: ${await res.text()}`).toBe(200);
  } finally {
    await api.dispose();
  }
}

async function heldRealtimeLocks(page: Page): Promise<string[]> {
  return page.evaluate(async (lockName) => {
    const snap = await navigator.locks.query();
    return (snap.held ?? [])
      .map((entry) => entry.name ?? "")
      .filter((name) => name.includes(lockName));
  }, REALTIME_LOCK_NAME);
}

async function startControllableSseServer() {
  const clients = new Set<ServerResponse>();
  let principal = "e2e-controlled-principal";
  let rejectStatus: number | null = null;
  let openCount = 0;

  const server = createServer((req, res) => {
    if (rejectStatus !== null) {
      res.writeHead(rejectStatus, { "content-type": "application/json" });
      res.end(JSON.stringify({ code: "SERVICE_UNAVAILABLE", message: "Down" }));
      return;
    }
    openCount += 1;
    res.writeHead(200, {
      "content-type": "text/event-stream",
      "cache-control": "no-store",
      connection: "keep-alive",
      "Thi360-Principal": principal,
      "access-control-allow-origin": WEB_URL,
      "access-control-allow-credentials": "true",
    });
    res.write("event: ready\ndata: {}\n\n");
    clients.add(res);
    req.on("close", () => {
      clients.delete(res);
    });
  });

  await new Promise<void>((resolve) => {
    server.listen(0, "127.0.0.1", () => resolve());
  });
  const addr = server.address();
  const port = typeof addr === "object" && addr ? addr.port : 0;

  return {
    url: `http://127.0.0.1:${port}/events`,
    setPrincipal(next: string) {
      principal = next;
    },
    setRejectStatus(status: number | null) {
      rejectStatus = status;
    },
    getOpenCount: () => openCount,
    getClientCount: () => clients.size,
    pushFrame(event: string, key: string | null = null) {
      const payload = key === null ? "{}" : JSON.stringify({ key });
      for (const client of Array.from(clients)) {
        client.write(`event: ${event}\ndata: ${payload}\n\n`);
      }
    },
    dropAll() {
      for (const client of Array.from(clients)) {
        client.end();
        clients.delete(client);
      }
    },
    async close() {
      for (const client of Array.from(clients)) {
        client.end();
      }
      clients.clear();
      await new Promise<void>((resolve) => server.close(() => resolve()));
    },
  };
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

      const ticketTitle = "Yêu cầu kiểm tra tín hiệu SSE thời gian thực";
      const ticketId = await createSupportTicketViaApi(studentCtx.request, cookies, ticketTitle);
      const page = await studentCtx.newPage();
      const eventStreamStatuses: number[] = [];
      page.on("response", (res) => {
        if (res.url().includes("/api/v1/me/events")) {
          eventStreamStatuses.push(res.status());
        }
      });

      await page.goto(`${WEB_URL}/account/support/${ticketId}`);
      await expect(page.getByRole("heading", { level: 1, name: ticketTitle })).toBeVisible();
      await expect.poll(() => eventStreamStatuses.includes(200), { timeout: 15_000 }).toBe(true);

      const replyText = `Trả lời thời gian thực ${randomUUID().slice(0, 8)}`;
      const sentAt = await replyToTicketAsAdmin(ticketId, replyText);
      await expect(page.getByText(replyText)).toBeVisible({ timeout: 3_000 });
      expect(Date.now() - sentAt).toBeLessThanOrEqual(3_000);

      const exam =
        allExams().find((e) => e.code !== publishedExamSet().discontinuedExam) ?? allExams()[0]!;
      await buyExamForAccount(browser, cookies, exam.code);
      const { entitlementId } = await findEntitlementId(studentCtx.request, exam.code);
      const { attemptId, sessionId } = await startAttemptToInProgress(
        studentCtx.request,
        cookies,
        entitlementId,
      );

      await expect.poll(
        async () => {
          const stateRes = await studentCtx.request.get(`${WEB_URL}/api/v1/me/attempts/${attemptId}`);
          expect(stateRes.ok()).toBe(true);
          const stateBody = (await stateRes.json()) as {
            navigationMode?: string | null;
            parts?: Array<{ partId: string; ord: number; state: string }>;
          };
          if (stateBody.navigationMode !== "SEQUENTIAL") return true;
          const parts = [...(stateBody.parts ?? [])].sort((a, b) => a.ord - b.ord);
          if (parts.length <= 1 || parts[parts.length - 1]?.state === "OPEN") return true;
          const apiHeaders = {
            origin: WEB_URL,
            "x-xsrf-token": xsrfFromCookies(cookies),
            "X-Attempt-Session": sessionId,
          };
          const openNonLast = parts.slice(0, -1).find((p) => p.state === "OPEN");
          if (openNonLast) {
            const finishRes = await studentCtx.request.post(
              `${WEB_URL}/api/v1/me/attempts/${attemptId}/parts/${openNonLast.partId}/finish`,
              { headers: apiHeaders, data: {} },
            );
            expect(finishRes.ok()).toBe(true);
            return false;
          }
          const awaitingPart = parts.find((p) => p.state === "AWAITING_CHOICE");
          if (awaitingPart) {
            const choiceRes = await studentCtx.request.post(
              `${WEB_URL}/api/v1/me/attempts/${attemptId}/parts/${awaitingPart.partId}/choice`,
              { headers: { ...apiHeaders, "Idempotency-Key": randomUUID() }, data: { optionCode: "ANH" } },
            );
            expect(choiceRes.ok()).toBe(true);
          }
          return false;
        },
        { timeout: 30_000 },
      ).toBe(true);

      const principal = await readAccountPrincipal(studentCtx.request);
      let holdGrading = true;
      await page.route(`**/api/v1/me/attempts/${attemptId}/result`, async (route) => {
        if (holdGrading) {
          await route.fulfill({
            status: 200,
            headers: { "Thi360-Principal": principal },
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

      const streamsBeforeResult = eventStreamStatuses.filter((status) => status === 200).length;
      await page.goto(`${WEB_URL}/attempts/${attemptId}/result`);
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
      await expect
        .poll(() => eventStreamStatuses.filter((status) => status === 200).length, {
          timeout: 15_000,
        })
        .toBeGreaterThan(streamsBeforeResult);

      holdGrading = false;
      const submitAt = Date.now();
      const submitRes = await studentCtx.request.post(
        `${WEB_URL}/api/v1/me/attempts/${attemptId}/submit`,
        {
          headers: {
            origin: WEB_URL,
            "x-xsrf-token": xsrfFromCookies(cookies),
            "X-Attempt-Session": sessionId,
            "Idempotency-Key": randomUUID(),
          },
          data: { finalAnswers: [] },
        },
      );
      expect(submitRes.ok(), `submit attempt: ${submitRes.status()} ${await submitRes.text()}`).toBe(
        true,
      );
      await expect(page.getByRole("heading", { level: 2, name: "Tổng điểm" })).toBeVisible({
        timeout: 3_000,
      });
      expect(Date.now() - submitAt).toBeLessThanOrEqual(3_000);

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

      const ticketTitle = "Kiểm tra rơi tín hiệu P-17 khi kênh khỏe";
      const ticketId = await createSupportTicketViaApi(studentCtx.request, cookies, ticketTitle);
      const page = await studentCtx.newPage();
      let streamOpen = false;
      page.on("response", (res) => {
        if (res.url().includes("/api/v1/me/events") && res.status() === 200) {
          streamOpen = true;
        }
      });

      await page.goto(`${WEB_URL}/account/support/${ticketId}`);
      await expect(page.getByRole("heading", { level: 1, name: ticketTitle })).toBeVisible();
      await expect.poll(() => streamOpen, { timeout: 15_000 }).toBe(true);

      await dropNextRealtimeSignals("support.thread", 1);
      const replyText = `Tin rơi tín hiệu hồi phục ở lưới 60s ${randomUUID().slice(0, 8)}`;
      await replyToTicketAsAdmin(ticketId, replyText);

      await page.waitForTimeout(6_000);
      await expect(page.getByText(replyText)).toHaveCount(0);
      await expect(page.getByText(replyText)).toBeVisible({ timeout: 75_000 });
    } finally {
      await studentCtx.close();
    }
  });

  test("hai tab cùng origin dùng một luồng; khóa treo; tab giữ ẩn còn tab theo hiện nối lại; lỗi luồng kéo cả hai vào dự phòng; rời trang nhả khóa", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const { cookies } = await createVerifiedAccount("rt.multitab");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);
      const ticketTitle = "Kiểm tra đa tab Web Lock và dự phòng";
      const ticketId = await createSupportTicketViaApi(studentCtx.request, cookies, ticketTitle);

      let totalStreamRequests = 0;
      let tab2StreamRequests = 0;
      const sse = await startControllableSseServer();

      const realPrincipal = await readAccountPrincipal(studentCtx.request);
      sse.setPrincipal(realPrincipal);

      await studentCtx.route("**/api/v1/me/events", async (route) => {
        await route.continue({ url: sse.url });
      });

      studentCtx.on("request", (req) => {
        if (req.url().includes("/api/v1/me/events")) {
          totalStreamRequests += 1;
        }
      });

      try {
        // 1. Hung Web Lock in holderPage on a blank same-origin stub page (zero React / realtime subscribers) -> tab2 self-polls and opens ZERO streams
        const holderPage = await studentCtx.newPage();
        await holderPage.route("**/__hold-lock", async (route) => {
          await route.fulfill({
            status: 200,
            contentType: "text/html",
            body: "<!doctype html><html><body>lock-holder</body></html>",
          });
        });
        await holderPage.goto(`${WEB_URL}/__hold-lock`);
        await holderPage.evaluate((lockName) => {
          return new Promise<void>((ready) => {
            void navigator.locks.request(lockName, () => {
              ready();
              return new Promise<void>(() => {
                // Held until holderPage closes
              });
            });
          });
        }, REALTIME_LOCK_NAME);

        const tab2 = await studentCtx.newPage();
        let tab2MessageReads = 0;
        tab2.on("request", (req) => {
          if (req.url().includes("/api/v1/me/events")) tab2StreamRequests += 1;
          if (req.url().includes(`/api/v1/me/support/tickets/${ticketId}/messages`)) {
            tab2MessageReads += 1;
          }
        });

        await tab2.goto(`${WEB_URL}/account/support/${ticketId}`);
        await expect(tab2.getByRole("heading", { level: 1, name: ticketTitle })).toBeVisible();
        const readsUnderHungLock = tab2MessageReads;
        await expect
          .poll(() => tab2MessageReads, { timeout: 12_000 })
          .toBeGreaterThan(readsUnderHungLock);
        expect(tab2StreamRequests).toBe(0);

        // Close holderPage -> Web Lock releases immediately and tab2 opens exactly one healthy stream
        await holderPage.close();
        await expect.poll(() => sse.getClientCount(), { timeout: 15_000 }).toBe(1);
        expect(sse.getOpenCount()).toBe(1);
        expect(totalStreamRequests).toBe(1);

        // 2. Open tab1 on the same origin -> shares the single leader stream
        const tab1 = await studentCtx.newPage();
        let tab1MessageReads = 0;
        tab1.on("request", (req) => {
          if (req.url().includes(`/api/v1/me/support/tickets/${ticketId}/messages`)) {
            tab1MessageReads += 1;
          }
        });
        await tab1.goto(`${WEB_URL}/account/support/${ticketId}`);
        await expect(tab1.getByRole("heading", { level: 1, name: ticketTitle })).toBeVisible();
        await tab1.waitForTimeout(1_500);
        expect(sse.getOpenCount()).toBe(1);

        // 3. Hide leader tab2 while follower tab1 stays visible, cut stream -> reconnects!
        await setPageVisibility(tab2, "hidden");
        const opensBeforeCut = sse.getOpenCount();
        sse.dropAll();
        await expect.poll(() => sse.getOpenCount(), { timeout: 15_000 }).toBeGreaterThan(opensBeforeCut);

        // Restore tab2 visible, verify healthy, then fail stream with BOTH tabs open -> BOTH enter fallback
        await setPageVisibility(tab2, "visible");
        await tab1.waitForTimeout(500);
        sse.setRejectStatus(503);
        const tab1ReadsBeforeFallback = tab1MessageReads;
        const tab2ReadsBeforeFallback = tab2MessageReads;
        sse.dropAll();

        await expect
          .poll(() => tab1MessageReads, { timeout: 15_000 })
          .toBeGreaterThan(tab1ReadsBeforeFallback);
        await expect
          .poll(() => tab2MessageReads, { timeout: 15_000 })
          .toBeGreaterThan(tab2ReadsBeforeFallback);
        await expect(tab1.getByText(/SSE|EventSource|mất kết nối kênh/i)).toHaveCount(0);
        await expect(tab2.getByText(/SSE|EventSource|mất kết nối kênh/i)).toHaveCount(0);

        // 4. Restore stream, close leader tab2 -> follower tab1 takes over with 1 stream; leaving releases lock
        sse.setRejectStatus(null);
        const opensBeforeClose = sse.getOpenCount();
        await tab2.close();
        await expect.poll(() => sse.getOpenCount(), { timeout: 15_000 }).toBe(opensBeforeClose + 1);

        await tab1.goto(`${WEB_URL}/login`);
        await expect
          .poll(async () => (await heldRealtimeLocks(tab1)).length, { timeout: 10_000 })
          .toBe(0);
      } finally {
        await sse.close();
      }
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
      await expect
        .poll(async () => (await heldRealtimeLocks(page)).length, { timeout: 15_000 })
        .toBeGreaterThan(0);

      await setPageVisibility(page, "hidden");
      await expect.poll(() => streamClosed, { timeout: 75_000 }).toBe(true);
    } finally {
      await studentCtx.close();
    }
  });

  test("xác minh đăng ký ở tab khác làm tab cũ và trang công khai nạp phiên mới; hai origin đổi cookie sang B xóa dữ liệu A và nạp B không reload", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const accountAInfo = { ...newAccount("rt.switch.a"), fullName: "Học viên Ban đầu A" };
    const cookiesA = await registerViaApi(accountAInfo);
    const accountBInfo = { ...newAccount("rt.switch.b"), fullName: "Học viên Đổi Cookie B" };
    const cookiesB = await registerViaApi(accountBInfo);
    const studentCtx = await browser.newContext();

    try {
      // 1. Open tabPublic on public storefront (/) and tab1 on /home as A
      await studentCtx.addCookies(cookiesA);
      const tabPublic = await studentCtx.newPage();
      await tabPublic.goto(`${WEB_URL}/`);
      await expect(tabPublic.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();

      const tab1 = await studentCtx.newPage();
      await tab1.goto(`${WEB_URL}/home`);
      await expect(tab1.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();

      // 2. Log out in tab2 so /register is accessible in the same BrowserContext (T-5)
      const tab2 = await studentCtx.newPage();
      await tab2.goto(`${WEB_URL}/home`);
      await tab2.getByRole("button", { name: "Menu tài khoản" }).click();
      await tab2.getByRole("menuitem", { name: "Đăng xuất" }).click();
      await expect(tab2.getByRole("link", { name: "Đăng nhập" })).toBeVisible();

      // Public tab clears session synchronously on cross-tab logout
      await expect(tabPublic.getByRole("link", { name: "Đăng nhập" })).toBeVisible();

      // Register + verify OTP in tab2 -> BroadcastChannel updates BOTH tabPublic and tab1 DOM
      const regAccount = { ...newAccount("rt.reg.c"), fullName: "Học viên Đăng ký Mới C" };
      await tab2.goto(`${WEB_URL}/register`);
      await fillRegisterForm(tab2, regAccount);
      await tab2.getByRole("button", { name: "Đăng ký" }).click();
      await expect(tab2.getByRole("heading", { name: "Xác minh email", level: 1 })).toBeVisible();
      const mail = await waitForMail(regAccount.email, "EMAIL_VERIFY");
      await tab2.getByLabel(/^Mã xác minh/).fill(readOtp(mail));
      await tab2.getByRole("button", { name: "Xác minh", exact: true }).click();
      await tab2.waitForURL(/\/home/);

      // Check live DOM of tabPublic (public page) AND tab1 (protected page) WITHOUT reloading them
      await expect(tabPublic.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      await tabPublic.getByRole("button", { name: "Menu tài khoản" }).click();
      await expect(tabPublic.getByText(regAccount.fullName, { exact: true })).toBeVisible();
      await tabPublic.keyboard.press("Escape");

      await expect(tab1.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      await tab1.getByRole("button", { name: "Menu tài khoản" }).click();
      await expect(tab1.getByText(regAccount.fullName, { exact: true })).toBeVisible();
      await tab1.keyboard.press("Escape");
      await tab2.close();
      await tabPublic.close();

      // 3. Two-origin cookie swap to accountB on a live support page WITHOUT tab1.reload()
      const regCookies = await studentCtx.cookies();
      const secretTicketText = `Phiếu bí mật của ${regAccount.username}`;
      const regTicketId = await createSupportTicketViaApi(
        studentCtx.request,
        regCookies,
        secretTicketText,
      );

      await tab1.goto(`${WEB_URL}/account/support/${regTicketId}`);
      await expect(tab1.getByRole("heading", { level: 1, name: secretTicketText })).toBeVisible();

      // Swap HttpOnly auth cookies to B while keeping XSRF unchanged (simulates another origin login; NO BroadcastChannel, NO cookieStore event, NO reload!)
      const httpOnlyCookiesB = cookiesB.filter((cookie) => cookie.httpOnly);
      expect(httpOnlyCookiesB.length).toBeGreaterThan(0);
      await studentCtx.addCookies(httpOnlyCookiesB);

      // Trigger a live guarded GET on tab1 if a background poll has not already detected the mismatch
      await tab1
        .getByRole("button", { name: "Tải lại" })
        .click({ timeout: 3_000 })
        .catch(() => {});
      await expect(tab1.getByRole("heading", { level: 1, name: secretTicketText })).toHaveCount(0);
      await expect(tab1.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      await tab1.getByRole("button", { name: "Menu tài khoản" }).click();
      await expect(tab1.getByText(accountBInfo.fullName, { exact: true })).toBeVisible();
    } finally {
      await studentCtx.close();
    }
  });

  test("GET đầu treo/503/404/403 tại chỗ giữ phiên; #17 stale read-all 204 giữ huy hiệu và chấm chưa đọc; #8 nợ bù 120s & nền 119s; #21 lượt bù 60s", async ({
    browser,
  }) => {
    test.setTimeout(180_000);
    const { cookies } = await createVerifiedAccount("rt.edges");
    const studentCtx = await browser.newContext();

    try {
      await studentCtx.addCookies(cookies);
      const principal = await readAccountPrincipal(studentCtx.request);
      const principalHeaders = { "Thi360-Principal": principal };
      const page = await studentCtx.newPage();

      // 1. Initial GET hanging -> 503 -> 404 -> 403 inline-denied (keeps session, never /forbidden)
      const fakeAttemptId = randomUUID();
      let eventsOpened = false;
      page.on("response", (res) => {
        if (res.url().includes("/api/v1/me/events") && res.status() === 200) {
          eventsOpened = true;
        }
      });
      let releaseHang!: () => void;
      const hangPromise = new Promise<void>((r) => {
        releaseHang = r;
      });
      let resultPhase: "hang" | 503 | 404 | 403 = "hang";
      await page.route(`**/api/v1/me/attempts/${fakeAttemptId}/result`, async (route) => {
        if (resultPhase === "hang") {
          await hangPromise;
          await route.fulfill({
            status: 503,
            headers: principalHeaders,
            contentType: "application/json",
            body: JSON.stringify({
              code: "SERVICE_UNAVAILABLE",
              message: "Down",
              traceId: "e2e-503",
              fieldErrors: [],
            }),
          });
          return;
        }
        if (resultPhase === 404) {
          await route.fulfill({
            status: 404,
            headers: principalHeaders,
            contentType: "application/json",
            body: JSON.stringify({
              code: "ATTEMPT_NOT_FOUND",
              message: "Not found",
              traceId: "e2e-404",
              fieldErrors: [],
            }),
          });
          return;
        }
        await route.fulfill({
          status: 403,
          headers: principalHeaders,
          contentType: "application/json",
          body: JSON.stringify({
            code: "ATTEMPT_FORBIDDEN",
            message: "Denied",
            traceId: "e2e-403",
            fieldErrors: [],
          }),
        });
      });

      await page.goto(`${WEB_URL}/attempts/${fakeAttemptId}/result`);
      // Hanging initial GET shows loading state and preserves header session
      await expect(page.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      await expect.poll(() => eventsOpened, { timeout: 15_000 }).toBe(true);
      expect(page.url()).not.toContain("/forbidden");

      // Release hang into 503 -> shows inline retry button
      releaseHang();
      await expect(page.getByRole("button", { name: "Thử lại" })).toBeVisible();

      // 404 inline not-found keeps session
      resultPhase = 404;
      await page.getByRole("button", { name: "Thử lại" }).click();
      await expect(
        page.getByRole("heading", { level: 1, name: "Không tìm thấy kết quả lượt thi" }),
      ).toBeVisible();
      await expect(page.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      expect(page.url()).not.toContain("/forbidden");

      // 403 inline-denied keeps session, no "Đăng nhập bằng tài khoản khác"
      resultPhase = 403;
      await page.goto(`${WEB_URL}/attempts/${fakeAttemptId}/result`);
      await expect(
        page.getByRole("heading", { level: 1, name: "Bạn không có quyền xem kết quả này" }),
      ).toBeVisible();
      await expect(page.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
      expect(page.url()).not.toContain("/forbidden");
      await expect(page.getByRole("link", { name: "Đăng nhập bằng tài khoản khác" })).toHaveCount(0);
      await page.unroute(`**/api/v1/me/attempts/${fakeAttemptId}/result`);

      // 2. #17 stale read-all 204 keeps badge=1 AND keeps unread dot on the newer notification
      let releaseReadAll!: () => void;
      const readAllHold = new Promise<void>((resolve) => {
        releaseReadAll = resolve;
      });
      let unreadPhase: "before" | "newer" = "before";
      await page.route("**/api/v1/me/notifications/unread-count*", async (route) => {
        await route.fulfill({
          status: 200,
          headers: principalHeaders,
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
          headers: principalHeaders,
          contentType: "application/json",
          body: JSON.stringify({
            items,
            page: 0,
            size: 20,
            totalItems: items.length,
            totalPages: 1,
          }),
        });
      });
      await page.route("**/api/v1/me/notifications/read-all*", async (route) => {
        await readAllHold;
        await route.fulfill({ status: 204, headers: principalHeaders, body: "" });
      });

      await page.goto(`${WEB_URL}/home`);
      await expect(page.getByTestId("notification-unread-badge")).toHaveText("1");
      await page.getByRole("button", { name: "Thông báo (1 chưa đọc)" }).click();
      await expect(page.getByRole("menuitem", { name: /Tin cũ trước read-all/ })).toBeVisible();
      await page.getByRole("menuitem", { name: "Đánh dấu tất cả đã đọc" }).click();

      unreadPhase = "newer";
      await setPageVisibility(page, "hidden");
      await setPageVisibility(page, "visible");
      await page.waitForTimeout(300);
      releaseReadAll();
      await page.waitForTimeout(400);

      await expect(page.getByTestId("notification-unread-badge")).toHaveText("1");
      const newMenuItem = page.getByRole("menuitem", { name: /Tin mới sau read-all/ });
      await expect(newMenuItem).toBeVisible();
      await expect(newMenuItem.locator("span.rounded-full.bg-primary-fill")).toHaveCount(1);

      await page.unroute("**/api/v1/me/notifications/unread-count*");
      await page.unroute("**/api/v1/me/notifications?*");
      await page.unroute("**/api/v1/me/notifications/read-all*");

      // 3. #8 deadline debt (120s ping-only catch-up + background at 119s -> visible after 120s) & #21 60s catch-up
      await page.close();
      const edgeSse = await startControllableSseServer();
      edgeSse.setPrincipal(principal);

      // Each timed scenario uses a fresh BrowserContext so clock.install() only runs after next dev hydration
      // (Playwright scopes fake clocks to the BrowserContext and injects an initScript for later navigations).
      const runWithClockAfterReady = async (
        run: (
          clockPage: Page,
          installClockAndAdvance: (waitForFirstFetch: () => number, releaseFirstFetch: () => void) => Promise<void>,
        ) => Promise<void>,
      ) => {
        const clockCtx = await browser.newContext();
        try {
          await clockCtx.addCookies(cookies);
          const clockPage = await clockCtx.newPage();
          await clockPage.route("**/api/v1/me/events", async (route) => {
            await route.continue({ url: edgeSse.url });
          });
          await run(clockPage, async (readFirstFetchCount, releaseFirstFetch) => {
            await expect(clockPage.getByRole("button", { name: "Menu tài khoản" })).toBeVisible();
            await expect.poll(readFirstFetchCount, { timeout: 10_000 }).toBeGreaterThanOrEqual(1);
            await expect.poll(() => edgeSse.getClientCount(), { timeout: 10_000 }).toBeGreaterThanOrEqual(1);
            await clockPage.clock.install();
            edgeSse.pushFrame("ping");
            releaseFirstFetch();
          });
        } finally {
          await clockCtx.close();
          await expect.poll(() => edgeSse.getClientCount(), { timeout: 5_000 }).toBe(0);
        }
      };

      const advanceWithPings = async (clockPage: Page, totalMs: number) => {
        let remaining = totalMs;
        while (remaining > 0) {
          const step = Math.min(20_000, remaining);
          await clockPage.clock.runFor(step);
          remaining -= step;
          if (remaining > 0) {
            edgeSse.pushFrame("ping");
          }
        }
      };

      try {
        await runWithClockAfterReady(async (clockPage, installClockAfterFirstFetch) => {
          const debtAttempt1 = randomUUID();
          let debt1Calls = 0;
          let releaseDebt1First!: () => void;
          const debt1FirstGate = new Promise<void>((r) => {
            releaseDebt1First = r;
          });
          await clockPage.route(`**/api/v1/me/attempts/${debtAttempt1}/result`, async (route) => {
            debt1Calls += 1;
            if (debt1Calls === 1) {
              await debt1FirstGate;
            }
            await route.fulfill({
              status: 200,
              headers: principalHeaders,
              contentType: "application/json",
              body: JSON.stringify({
                attemptId: debtAttempt1,
                examId: "exam-debt-1",
                examVersionNo: 1,
                examName: "Đề nợ bù 120s",
                examKindCode: "HSA",
                scope: "FULL",
                attemptNo: 1,
                state: "GRADING",
                regrading: false,
                reviewAvailable: false,
                essayAiPending: false,
              }),
            });
          });

          await clockPage.goto(`${WEB_URL}/attempts/${debtAttempt1}/result`);
          await installClockAfterFirstFetch(() => debt1Calls, releaseDebt1First);
          await expect(clockPage.getByRole("heading", { level: 1, name: "Đề nợ bù 120s" })).toBeVisible();
          await advanceWithPings(clockPage, 119_000);
          const callsBefore120 = debt1Calls;
          // Crossing 120s MUST perform a post-deadline catch-up GET before reporting timeout
          await clockPage.clock.runFor(2_500);
          await expect.poll(() => debt1Calls, { timeout: 5_000 }).toBeGreaterThan(callsBefore120);
          await expect(clockPage.getByRole("button", { name: "Tải lại" })).toBeVisible();
        });

        // Background at 119s, ready at 120s, return visible at 125s -> 1 GET applies SCORED without timeout
        await runWithClockAfterReady(async (clockPage, installClockAfterFirstFetch) => {
          const debtAttempt2 = randomUUID();
          let debt2Scored = false;
          let debt2Calls = 0;
          let releaseDebt2First!: () => void;
          const debt2FirstGate = new Promise<void>((r) => {
            releaseDebt2First = r;
          });
          await clockPage.route(`**/api/v1/me/attempts/${debtAttempt2}/result`, async (route) => {
            debt2Calls += 1;
            if (debt2Calls === 1) {
              await debt2FirstGate;
            }
            await route.fulfill({
              status: 200,
              headers: principalHeaders,
              contentType: "application/json",
              body: JSON.stringify({
                attemptId: debtAttempt2,
                examId: "exam-debt-2",
                examVersionNo: 1,
                examName: "Đề nợ bù nền 119s",
                examKindCode: "HSA",
                scope: "FULL",
                attemptNo: 1,
                state: debt2Scored ? "SCORED" : "GRADING",
                displayScore: debt2Scored ? 95 : undefined,
                rawScore: debt2Scored ? 95 : undefined,
                rawMaxScore: 100,
                scaleMax: 100,
                regrading: false,
                reviewAvailable: true,
                essayAiPending: false,
              }),
            });
          });

          await clockPage.goto(`${WEB_URL}/attempts/${debtAttempt2}/result`);
          await installClockAfterFirstFetch(() => debt2Calls, releaseDebt2First);
          await expect(
            clockPage.getByRole("heading", { level: 1, name: "Đề nợ bù nền 119s" }),
          ).toBeVisible();
          await advanceWithPings(clockPage, 119_000);
          await setPageVisibility(clockPage, "hidden");
          const callsWhileHidden = debt2Calls;
          debt2Scored = true;
          await clockPage.clock.runFor(6_000);
          expect(debt2Calls).toBe(callsWhileHidden);

          await setPageVisibility(clockPage, "visible");
          await clockPage.clock.runFor(500);
          await expect(clockPage.getByRole("heading", { level: 2, name: "Tổng điểm" })).toBeVisible();
          await expect(clockPage.getByText("95")).toBeVisible();
        });

        // 4. #21 checkout result: signal arrives on real SSE stream while final GET near ~60s is in flight -> 1 catch-up GET
        await runWithClockAfterReady(async (clockPage, installClockAfterFirstFetch) => {
          const orderCode = "DHE2ECATCH60";
          let orderCalls = 0;
          let releaseOrderFirst!: () => void;
          const orderFirstGate = new Promise<void>((r) => {
            releaseOrderFirst = r;
          });
          let holdFinalPoll = false;
          let finalPollCallIndex = 0;
          let releaseFinalPoll!: () => void;
          const finalPollHold = new Promise<void>((r) => {
            releaseFinalPoll = r;
          });
          await clockPage.route(`**/api/v1/me/orders/${orderCode}`, async (route) => {
            orderCalls += 1;
            const currentCall = orderCalls;
            if (currentCall === 1) {
              await orderFirstGate;
            }
            if (holdFinalPoll && finalPollCallIndex === 0) {
              finalPollCallIndex = currentCall;
              await finalPollHold;
            }
            const state =
              finalPollCallIndex > 0 && currentCall > finalPollCallIndex
                ? "FULFILLED"
                : "PENDING_PAYMENT";
            await route.fulfill({
              status: 200,
              headers: principalHeaders,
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
                productName: "Đề E2E checkout 60s",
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

          await clockPage.goto(`${WEB_URL}/checkout/result?order=${orderCode}&state=checking`);
          await installClockAfterFirstFetch(() => orderCalls, releaseOrderFirst);
          await expect(
            clockPage.getByRole("heading", { level: 1, name: "Đang chờ xác nhận thanh toán" }),
          ).toBeVisible();

          // Advance to 56s (just before the 60s polling deadline), then hold the next poll in flight past 60s
          for (let tick = 1; tick <= 28; tick += 1) {
            if (tick % 10 === 0) edgeSse.pushFrame("ping");
            await clockPage.clock.runFor(2_000);
          }
          holdFinalPoll = true;
          await clockPage.clock.runFor(2_000);
          await expect.poll(() => finalPollCallIndex, { timeout: 10_000 }).toBeGreaterThan(0);

          // Push order.status while the final GET is still in flight, cross past the 60s timeout
          edgeSse.pushFrame("order.status", orderCode);
          await clockPage.clock.runFor(6_000);

          // Final GET resolves PENDING_PAYMENT -> exactly 1 catch-up GET runs and applies FULFILLED
          releaseFinalPoll();
          await clockPage.clock.runFor(500);
          await expect(clockPage.getByRole("heading", { level: 1, name: "Đã cấp bài thi" })).toBeVisible();
          expect(orderCalls).toBe(finalPollCallIndex + 1);
        });
      } finally {
        await edgeSse.close();
      }
    } finally {
      await studentCtx.close();
    }
  });
});
