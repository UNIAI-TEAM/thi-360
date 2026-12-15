import {
  expect,
  request as playwrightRequest,
  test,
  type APIRequestContext,
  type Page,
} from "@playwright/test";
import { ADMIN_URL, loginAdmin, WEB_URL } from "./helpers/editor-qa";
import { createVerifiedAccount } from "./helpers/mail";
import { createPlatformApiContext } from "./helpers/platform";

const API_URL = (process.env.THI360_API_URL ?? "http://localhost:8080").replace(/\/+$/, "");
const DROP_URL = `${API_URL}/api/v1/test/realtime/drop`;
const CLOCK_URL = `${API_URL}/api/v1/test/clock`;

async function createLearnerTicket(
  learnerPrefix: string,
  text: string,
): Promise<{ ticketId: string; code: string }> {
  const { account } = await createVerifiedAccount(learnerPrefix);
  const learnerCtx = await playwrightRequest.newContext({ baseURL: WEB_URL });
  try {
    const login = await learnerCtx.post("/api/v1/auth/login", {
      headers: { origin: WEB_URL },
      data: { identifier: account.username, password: account.password },
    });
    expect(login.status(), "learner login").toBe(200);
    const state = await learnerCtx.storageState();
    const xsrf = state.cookies.find((c) => c.name === "thi360_xsrf")?.value ?? "";

    const createRes = await learnerCtx.post("/api/v1/me/support/tickets", {
      headers: { origin: WEB_URL, "x-xsrf-token": decodeURIComponent(xsrf) },
      data: {
        requestKey: crypto.randomUUID(),
        category: "OTHER",
        text,
      },
    });
    expect(createRes.status(), await createRes.text()).toBe(200);
    const created = (await createRes.json()) as { ticketId: string };

    const detailRes = await learnerCtx.get(`/api/v1/me/support/tickets/${created.ticketId}`);
    expect(detailRes.status()).toBe(200);
    const detail = (await detailRes.json()) as { code?: string };
    return {
      ticketId: created.ticketId,
      code: detail.code?.trim() || created.ticketId.slice(0, 8),
    };
  } finally {
    await learnerCtx.dispose();
  }
}

async function waitForEventsStreamConnected(page: Page): Promise<void> {
  await page.waitForResponse(
    (res) => new URL(res.url()).pathname === "/api/v1/admin/events" && res.status() === 200,
    { timeout: 15_000 },
  );
}

async function resetTestClock(api: APIRequestContext): Promise<void> {
  await api.post(CLOCK_URL, { data: { reset: true } }).catch(() => {});
}

test.describe("Web admin thời gian thực SSE (AC-6 · UNI-3319)", () => {
  test("platform admin mở được mọi màn vận hành, phiếu mới hiện <= 8s và nhật ký/dashboard cập nhật <= 18s", async ({
    page,
  }) => {
    test.setTimeout(90_000);
    await loginAdmin(page.context(), "vi");

    // Kiểm tra platform admin thấy đủ các màn vận hành mà không bị chặn quyền.
    for (const path of ["/", "/support", "/support/incidents", "/audit"]) {
      await page.goto(`${ADMIN_URL}${path}`);
      await expect(page.getByRole("heading", { name: "Bạn không có quyền vào trang này" })).toHaveCount(0);
    }

    // Mở hàng chờ hỗ trợ và đợi kênh SSE sẵn sàng.
    const streamReady = waitForEventsStreamConnected(page);
    await page.goto(`${ADMIN_URL}/support?state=NEW`);
    await streamReady;

    const tag = `RT-${Date.now().toString(36)}`;
    const ticket = await createLearnerTicket("rt-desk", `Yêu cầu kiểm thử thời gian thực ${tag}`);

    // Phiếu mới xuất hiện trên hàng phiếu trong <= 8 giây mà không cần reload.
    await expect(page.locator(`#ticket-${ticket.ticketId}`)).toBeVisible({ timeout: 8_000 });

    // Mở nhật ký và phát sinh sự kiện mới qua API -> hiện trong <= 18 giây.
    await page.goto(`${ADMIN_URL}/audit`);
    await expect(page.getByRole("table", { name: "Nhật ký" })).toBeVisible({ timeout: 15_000 });
    const ticketForAudit = await createLearnerTicket(
      "rt-audit",
      `Sự kiện nhật ký thời gian thực ${tag}`,
    );
    await expect(page.getByRole("table", { name: "Nhật ký" })).toContainText(
      ticketForAudit.code,
      { timeout: 18_000 },
    );

    // Mở tổng quan vận hành -> xác nhận số liệu tải được và phản hồi khi có tín hiệu <= 18 giây.
    await page.goto(ADMIN_URL);
    await expect(page.getByRole("heading", { name: "Tổng quan vận hành" })).toBeVisible({
      timeout: 15_000,
    });
    const attentionRefetch = page.waitForResponse(
      (res) =>
        new URL(res.url()).pathname === "/api/v1/admin/orders/attention" && res.status() === 200,
      { timeout: 18_000 },
    );
    const { api, xsrf } = await createPlatformApiContext();
    try {
      await api.get("/api/v1/admin/orders/attention", {
        headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
      });
    } finally {
      await api.dispose();
    }
    await attentionRefetch;
  });

  test("mất một tín hiệu khi kênh vẫn khỏe (P-17 drop) vẫn hồi phục trong một chu kỳ lưới 60 giây + GET", async ({
    page,
  }) => {
    test.setTimeout(120_000);
    await loginAdmin(page.context(), "vi");

    const streamReady = waitForEventsStreamConnected(page);
    await page.goto(`${ADMIN_URL}/support?state=NEW`);
    await streamReady;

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

      // Dù tín hiệu bị bỏ rơi khi kênh vẫn khỏe, lưới an toàn 60s + GET kéo phiếu mới về.
      await expect(page.locator(`#ticket-${droppedTicket.ticketId}`)).toBeVisible({
        timeout: 75_000,
      });
    } finally {
      await testApi.dispose();
    }
  });

  test("thay đổi chỉ do thời gian (đồng hồ hoàn tiền qua TestClockController) và dữ liệu phụ hiện sau lưới an toàn", async ({
    page,
  }) => {
    test.setTimeout(120_000);
    await loginAdmin(page.context(), "vi");

    const testApi = await playwrightRequest.newContext();
    try {
      await resetTestClock(testApi);
      const ticket = await createLearnerTicket(
        "rt-clock",
        `Phiếu kiểm đồng hồ ${Date.now().toString(36)}`,
      );

      const streamReady = waitForEventsStreamConnected(page);
      await page.goto(`${ADMIN_URL}/support/${ticket.ticketId}`);
      await streamReady;
      await expect(page.getByRole("heading", { level: 1 })).toContainText(ticket.code);

      // Tua đồng hồ backend tiến 48 giờ (không phát sự kiện SSE) và đợi lưới an toàn 60s gọi lại GET.
      const advanceRes = await testApi.post(CLOCK_URL, {
        data: { advanceSeconds: 48 * 3600 },
      });
      expect(advanceRes.status()).toBe(200);

      const safetyNetGet = page.waitForResponse(
        (res) =>
          new URL(res.url()).pathname === `/api/v1/admin/support/tickets/${ticket.ticketId}` &&
          res.status() === 200,
        { timeout: 75_000 },
      );
      await safetyNetGet;
    } finally {
      await resetTestClock(testApi);
      await testApi.dispose();
    }
  });

  test("ngắt luồng SSE chuyển về chu kỳ poll dự phòng và không hiện lỗi kênh hay chỉ báo kết nối (ĐT 22)", async ({
    page,
  }) => {
    test.setTimeout(60_000);
    await loginAdmin(page.context(), "vi");

    await page.route("**/api/v1/admin/events", (route) => route.abort("failed"));

    await page.goto(`${ADMIN_URL}/support?state=NEW`);
    await expect(page.getByRole("heading", { name: "Hàng chờ hỗ trợ" })).toBeVisible();

    // Không có banner/toast lỗi kết nối SSE nào hiện ra trên giao diện.
    await expect(page.getByRole("alert")).toHaveCount(0);

    // Phiếu mới vẫn xuất hiện nhờ chu kỳ poll dự phòng 4 giây.
    const fallbackTicket = await createLearnerTicket(
      "rt-fallback",
      `Phiếu poll dự phòng ${Date.now().toString(36)}`,
    );
    await expect(page.locator(`#ticket-${fallbackTicket.ticketId}`)).toBeVisible({
      timeout: 15_000,
    });
    await expect(page.getByRole("alert")).toHaveCount(0);
  });
});
