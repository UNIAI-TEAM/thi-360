import { createHmac } from "node:crypto";
import { expect, type Page, test } from "@playwright/test";

const ADMIN_URL = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");

function signDevCtx(userId: string, realm: "MASTER" | "APP") {
  const secret = process.env.THI360_CTX_SECRET ?? "ctx-dev-only-change-me-32-bytes!!";
  const expiresAt = Math.floor(Date.now() / 1000) + 3600;
  const payload = `${userId}.${realm}.MANAGE.1.${expiresAt}`;
  const sig = createHmac("sha256", secret)
    .update(payload)
    .digest("base64")
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/, "");
  return `${payload}.${sig}`;
}

interface StoredConfigState {
  version: number;
  enabled: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
  connections: Record<
    "MAIN" | "VISION" | "STT",
    {
      role: "MAIN" | "VISION" | "STT";
      enabled: boolean;
      mode: "OWN" | "SHARED";
      provider: "OPENAI" | "ANTHROPIC" | "CUSTOM" | "ELEVENLABS" | null;
      apiStyle: "CHAT_COMPLETIONS" | "RESPONSES" | null;
      baseUrl: string | null;
      hasKey: boolean;
      keyLast4: string | null;
      model: string | null;
      models: string[];
      modelsLoadedAt: string | null;
    }
  >;
}

function createInitialConfigState(): StoredConfigState {
  return {
    version: 0,
    enabled: false,
    updatedBy: null,
    updatedAt: null,
    connections: {
      MAIN: {
        role: "MAIN",
        enabled: false,
        mode: "OWN",
        provider: null,
        apiStyle: null,
        baseUrl: null,
        hasKey: false,
        keyLast4: null,
        model: null,
        models: [],
        modelsLoadedAt: null,
      },
      VISION: {
        role: "VISION",
        enabled: false,
        mode: "SHARED",
        provider: null,
        apiStyle: null,
        baseUrl: null,
        hasKey: false,
        keyLast4: null,
        model: null,
        models: [],
        modelsLoadedAt: null,
      },
      STT: {
        role: "STT",
        enabled: false,
        mode: "SHARED",
        provider: null,
        apiStyle: null,
        baseUrl: null,
        hasKey: false,
        keyLast4: null,
        model: null,
        models: [],
        modelsLoadedAt: null,
      },
    },
  };
}

async function stubAiAdminRoutes(
  page: Page,
  options: {
    platform: boolean;
    state: StoredConfigState;
    forceConflictOnce?: { pending: boolean };
    failTestOnce?: { pending: boolean };
  },
) {
  const userId = options.platform
    ? "00000000-0000-4000-8000-000000000001"
    : "00000000-0000-4000-8000-000000000002";

  await page.route("**/api/v1/me", (route) =>
    route.fulfill({
      json: {
        id: userId,
        realm: options.platform ? "MASTER" : "APP",
        username: options.platform ? "platform" : "sys.admin",
        fullName: options.platform ? "Platform Admin" : "System Admin",
        access: "MANAGE",
        homeUrl: "/",
        permissions: options.platform
          ? [
              "AI_CONFIG.MANAGE",
              "USER.VIEW",
              "ROLE.VIEW",
              "PERMISSION.VIEW",
              "APPEARANCE.MODIFY",
              "AUDIT.VIEW",
            ]
          : ["USER.VIEW", "ROLE.VIEW", "PERMISSION.VIEW", "APPEARANCE.MODIFY", "AUDIT.VIEW"],
      },
    }),
  );

  await page.route("**/api/v1/admin/operations/entries**", (route) =>
    route.fulfill({ json: { desk: true, reports: true, journal: true } }),
  );

  await page.route("**/api/v1/appearance", (route) =>
    route.fulfill({ json: { palette: { presetId: "ocean-balanced" }, mode: "light", version: 1 } }),
  );

  await page.route("**/api/v1/admin/permissions**", (route) =>
    route.fulfill({
      json: [
        { code: "USER.VIEW", objectCode: "USER", actionCode: "VIEW", name: "Xem tài khoản", accountCount: 2 },
        { code: "ROLE.VIEW", objectCode: "ROLE", actionCode: "VIEW", name: "Xem vai trò", accountCount: 2 },
        { code: "APPEARANCE.MODIFY", objectCode: "APPEARANCE", actionCode: "MODIFY", name: "Tùy chỉnh giao diện", accountCount: 1 },
      ],
    }),
  );

  await page.route("**/api/v1/admin/ai/config", (route) => {
    if (!options.platform) {
      return route.fulfill({ status: 403, json: { code: "FORBIDDEN", message: "Forbidden" } });
    }
    if (route.request().method() === "GET") {
      return route.fulfill({ json: options.state });
    }
    if (route.request().method() === "PUT") {
      if (options.forceConflictOnce?.pending) {
        options.forceConflictOnce.pending = false;
        return route.fulfill({
          status: 409,
          json: { code: "VERSION_CONFLICT", message: "Version conflict" },
        });
      }
      const body = route.request().postDataJSON() as {
        version: number;
        enabled: boolean;
        connections: Record<
          "MAIN" | "VISION" | "STT",
          {
            enabled: boolean;
            mode: "OWN" | "SHARED";
            provider?: "OPENAI" | "ANTHROPIC" | "CUSTOM" | "ELEVENLABS";
            apiStyle?: "CHAT_COMPLETIONS" | "RESPONSES";
            baseUrl?: string;
            apiKey?: string;
            model?: string;
          }
        >;
      };
      if (body.version !== options.state.version) {
        return route.fulfill({
          status: 409,
          json: { code: "VERSION_CONFLICT", message: "Version conflict" },
        });
      }
      options.state.version += 1;
      options.state.enabled = Boolean(body.enabled);
      options.state.updatedBy = userId;
      options.state.updatedAt = "2026-12-09T09:30:00Z";
      for (const role of ["MAIN", "VISION", "STT"] as const) {
        const incoming = body.connections[role];
        const prev = options.state.connections[role];
        if (!incoming) continue;
        const own = incoming.mode === "OWN";
        const newKey = own && incoming.apiKey ? incoming.apiKey : null;
        const keptKey = own && !newKey && prev.hasKey;
        options.state.connections[role] = {
          role,
          enabled: Boolean(incoming.enabled),
          mode: incoming.mode,
          provider: own ? (incoming.provider ?? null) : null,
          apiStyle: own ? (incoming.apiStyle ?? null) : null,
          baseUrl: own ? (incoming.baseUrl ?? null) : null,
          hasKey: own ? Boolean(newKey || keptKey) : false,
          keyLast4: own ? (newKey ? newKey.slice(-4) : prev.keyLast4) : null,
          model: incoming.model ?? null,
          models: prev.models,
          modelsLoadedAt: prev.modelsLoadedAt,
        };
      }
      return route.fulfill({ json: options.state });
    }
    return route.continue();
  });

  await page.route("**/api/v1/admin/ai/config/models", (route) => {
    if (!options.platform) {
      return route.fulfill({ status: 403, json: { code: "FORBIDDEN", message: "Forbidden" } });
    }
    const body = route.request().postDataJSON() as { role: "MAIN" | "VISION" | "STT" };
    if (body.role === "STT") {
      return route.fulfill({ json: { models: ["scribe_v2", "scribe_v1"], fallback: true } });
    }
    const list = ["gpt-6.1-terra", "gpt-5-mini"];
    options.state.connections[body.role].models = list;
    options.state.connections[body.role].modelsLoadedAt = "2026-12-09T09:12:00Z";
    return route.fulfill({ json: { models: list, fallback: false } });
  });

  await page.route("**/api/v1/admin/ai/config/test", (route) => {
    if (!options.platform) {
      return route.fulfill({ status: 403, json: { code: "FORBIDDEN", message: "Forbidden" } });
    }
    if (options.failTestOnce?.pending) {
      options.failTestOnce.pending = false;
      return route.fulfill({
        json: {
          ok: false,
          modelReturned: null,
          latencyMs: 185,
          httpStatus: 401,
          providerCode: "invalid_api_key",
          message: "Invalid API key",
        },
      });
    }
    return route.fulfill({
      json: {
        ok: true,
        modelReturned: "gpt-6.1-terra",
        latencyMs: 412,
        httpStatus: 200,
        providerCode: null,
        message: null,
      },
    });
  });

  await page.route("**/api/v1/admin/ai/usage**", (route) => {
    if (!options.platform) {
      return route.fulfill({ status: 403, json: { code: "FORBIDDEN", message: "Forbidden" } });
    }
    const url = new URL(route.request().url());
    const period = (url.searchParams.get("period") ?? "TODAY") as "TODAY" | "D30" | "ALL";
    const rowsByPeriod = {
      TODAY: [
        {
          usageFeature: "EXPLANATION",
          model: "gpt-6.1-terra",
          calls: 8,
          inputTokens: 16000,
          outputTokens: 1200,
          unknownTokenCalls: 0,
          audioCalls: 0,
          audioSeconds: 0,
          audioUnreadableCalls: 0,
        },
        {
          usageFeature: "AUDIO_TRANSCRIPT",
          model: "scribe_v2",
          calls: 2,
          inputTokens: null,
          outputTokens: null,
          unknownTokenCalls: 2,
          audioCalls: 2,
          audioSeconds: 3,
          audioUnreadableCalls: 1,
        },
        {
          usageFeature: "CONNECTION_TEST",
          model: "gpt-6.1-terra",
          calls: 1,
          inputTokens: 300,
          outputTokens: 10,
          unknownTokenCalls: 0,
          audioCalls: 0,
          audioSeconds: 0,
          audioUnreadableCalls: 0,
        },
      ],
      D30: [
        {
          usageFeature: "EXPLANATION",
          model: "gpt-6.1-terra",
          calls: 120,
          inputTokens: 240000,
          outputTokens: 18000,
          unknownTokenCalls: 0,
          audioCalls: 0,
          audioSeconds: 0,
          audioUnreadableCalls: 0,
        },
      ],
      ALL: [
        {
          usageFeature: "EXPLANATION",
          model: "gpt-6.1-terra",
          calls: 320,
          inputTokens: 640000,
          outputTokens: 48000,
          unknownTokenCalls: 0,
          audioCalls: 0,
          audioSeconds: 0,
          audioUnreadableCalls: 0,
        },
      ],
    };
    return route.fulfill({ json: { period, rows: rowsByPeriod[period] } });
  });
}

test.describe("Web admin: menu Cấu hình AI (T10 - UNI-3130)", () => {
  test("AC-1, AC-7, AC-8, AC-9: platform admin cấu hình MAIN/VISION/STT, lưu tải lại, xem thống kê, xử lý 409 và kiểm tra kết nối lỗi", async ({
    browser,
  }) => {
    const state = createInitialConfigState();
    const forceConflictOnce = { pending: false };
    const failTestOnce = { pending: true };

    const context = await browser.newContext({
      baseURL: ADMIN_URL,
      viewport: { width: 1280, height: 900 },
    });
    try {
      await context.addCookies([
        {
          name: "thi360_ctx",
          value: signDevCtx("00000000-0000-4000-8000-000000000001", "MASTER"),
          url: ADMIN_URL,
        },
        { name: "thi360_locale", value: "vi", url: ADMIN_URL },
        { name: "thi360_theme", value: "light", url: ADMIN_URL },
      ]);
      const page = await context.newPage();
      await stubAiAdminRoutes(page, { platform: true, state, forceConflictOnce, failTestOnce });

      await page.goto("/ai-config");
      await expect(page.getByRole("heading", { name: "Cấu hình AI" })).toBeVisible();
      await expect(page.getByText("Chưa cấu hình AI")).toBeVisible();

      const fakeMainKey = "sk-test-main-e2e-3f9a";
      await page.getByRole("switch", { name: "Bật AI" }).click();
      await page.getByLabel(/Kiểu nhà cung cấp/).click();
      await page.getByRole("option", { name: "Custom" }).click();
      await page.getByLabel(/Base URL/).fill("https://relay.example.com/v1");
      await page.getByLabel(/Khoá API/).fill(fakeMainKey);
      await page.getByRole("button", { name: "Tải danh sách" }).click();
      await page.getByLabel(/Model đang dùng/).click();
      await page.getByRole("option", { name: "gpt-6.1-terra" }).click();

      await page.getByRole("button", { name: "Kiểm tra kết nối" }).click();
      await expect(page.getByText(/HTTP 401/)).toBeVisible();
      await expect(page.getByText(/invalid_api_key/)).toBeVisible();

      await page.getByRole("button", { name: /Đọc ảnh/ }).click();
      await page.getByRole("switch", { name: "Bật" }).click();
      await page.getByRole("radio", { name: "Kết nối riêng" }).click();
      await page.getByLabel(/Kiểu nhà cung cấp/).click();
      await page.getByRole("option", { name: "Custom" }).click();
      await page.getByLabel(/Chuẩn API/).click();
      await page.getByRole("option", { name: /Responses/ }).click();
      await page.getByLabel(/Base URL/).fill("https://vision.example.com/v1");
      await page.getByLabel(/Khoá API/).fill("sk-test-vision-e2e-7b2e");
      await page.getByLabel(/Model đọc ảnh/).fill("gpt-6.1-terra");

      await page.getByRole("button", { name: "Lưu" }).click();
      await expect(page.getByText("Đã lưu cấu hình AI.")).toBeVisible();

      await page.reload();
      await expect(page.getByRole("heading", { name: "Model chính" })).toBeVisible();
      await expect(page.getByLabel(/Base URL/)).toHaveValue("https://relay.example.com/v1");
      await expect(page.getByLabel(/Chuẩn API/)).toContainText("Chat Completions");
      await expect(page.getByText(/3f9a/)).toBeVisible();
      expect(await page.locator("body").innerText()).not.toContain(fakeMainKey);

      await page.getByRole("button", { name: /Đọc ảnh/ }).click();
      await expect(page.getByRole("radio", { name: "Kết nối riêng" })).toHaveAttribute("aria-checked", "true");
      await expect(page.getByLabel(/Chuẩn API/)).toContainText("Responses");
      await expect(page.getByLabel(/Base URL/)).toHaveValue("https://vision.example.com/v1");
      await expect(page.getByText(/7b2e/)).toBeVisible();

      forceConflictOnce.pending = true;
      await page.getByRole("button", { name: "Lưu" }).click();
      const conflictAlert = page
        .getByRole("alert")
        .filter({ hasText: /Cấu hình đã được người khác thay đổi \(409\)/ });
      await expect(conflictAlert).toBeVisible();
      await page.getByRole("button", { name: "Tải lại cấu hình mới nhất" }).click();
      await expect(conflictAlert).toHaveCount(0);

      await page.getByRole("button", { name: /Thống kê token/ }).click();
      await expect(page.getByRole("table", { name: "Bảng thống kê sử dụng AI" })).toBeVisible();
      await expect(page.getByText("3 giây").first()).toBeVisible();
      await expect(page.getByText("không đọc được thời lượng").first()).toBeVisible();
      await page.getByRole("tab", { name: "30 ngày" }).click();
      await expect(page.getByText("240.000").first()).toBeVisible();

      await page.setViewportSize({ width: 320, height: 800 });
      await context.addCookies([
        { name: "thi360_locale", value: "en", url: ADMIN_URL },
        { name: "thi360_theme", value: "dark", url: ADMIN_URL },
      ]);
      await page.reload();
      await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
      await expect(page.locator("html")).toHaveAttribute("lang", "en");
      await expect(page.getByRole("heading", { name: "AI configuration" })).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
    } finally {
      await context.close();
    }
  });

  test("AC-2 & AC-3: tài khoản không có AI_CONFIG.MANAGE không thấy menu, vào /ai-config thấy 403, màn Phân quyền không liệt kê AI_CONFIG.MANAGE", async ({
    browser,
  }) => {
    const state = createInitialConfigState();
    const context = await browser.newContext({
      baseURL: ADMIN_URL,
      viewport: { width: 1280, height: 900 },
    });
    try {
      await context.addCookies([
        {
          name: "thi360_ctx",
          value: signDevCtx("00000000-0000-4000-8000-000000000002", "APP"),
          url: ADMIN_URL,
        },
        { name: "thi360_locale", value: "vi", url: ADMIN_URL },
        { name: "thi360_theme", value: "light", url: ADMIN_URL },
      ]);
      const page = await context.newPage();
      await stubAiAdminRoutes(page, { platform: false, state });

      await page.goto("/ai-config");
      await expect(page.getByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeVisible();
      await expect(page.getByRole("link", { name: "Cấu hình AI" })).toHaveCount(0);

      await page.goto("/rbac/permissions");
      await expect(page.getByText("USER.VIEW")).toBeVisible();
      await expect(page.getByText("AI_CONFIG.MANAGE")).toHaveCount(0);
    } finally {
      await context.close();
    }
  });
});
