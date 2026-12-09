import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { expect, type Page, test } from "@playwright/test";
import { expandedAdminNavigation } from "./helpers/admin-navigation";
import { createPlatformApiContext } from "./helpers/platform";

const WEB_URL = (process.env.THI360_WEB_URL ?? "http://localhost:3000").replace(/\/+$/, "");
const ADMIN_URL = (process.env.THI360_ADMIN_URL ?? "http://localhost:3001").replace(/\/+$/, "");
const DEV_PASSWORD = process.env.THI360_DEV_PASSWORD ?? "Thi360@dev";
const PLATFORM_PASSWORD = process.env.THI360_DEV_PLATFORM_PASSWORD ?? "platform-dev-only";

interface RecordedProviderRequest {
  method: string;
  path: string;
  authorization?: string;
  xiApiKey?: string;
  body: string;
}

interface FakeProviderHandle {
  rootUrl: string;
  baseUrl: string;
  requests: RecordedProviderRequest[];
  close: () => Promise<void>;
}

async function readBody(req: IncomingMessage): Promise<string> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) {
    chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
  }
  return Buffer.concat(chunks).toString("utf8");
}

function writeJson(res: ServerResponse, status: number, payload: unknown) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Content-Length": Buffer.byteLength(body),
  });
  res.end(body);
}

async function startFakeAiProvider(validKeys: readonly string[]): Promise<FakeProviderHandle> {
  const allowed = new Set(validKeys);
  const requests: RecordedProviderRequest[] = [];

  const server = createServer(async (req, res) => {
    const body = await readBody(req);
    const urlPath = new URL(req.url ?? "/", "http://127.0.0.1").pathname;
    const authorization = typeof req.headers.authorization === "string" ? req.headers.authorization : undefined;
    const xiApiKey = typeof req.headers["xi-api-key"] === "string" ? req.headers["xi-api-key"] : undefined;

    requests.push({
      method: req.method ?? "GET",
      path: urlPath,
      authorization,
      xiApiKey,
      body,
    });

    const bearer = authorization?.startsWith("Bearer ") ? authorization.slice("Bearer ".length) : undefined;
    const keyOk = (bearer !== undefined && allowed.has(bearer)) || (xiApiKey !== undefined && allowed.has(xiApiKey));
    if (!keyOk) {
      if (urlPath.endsWith("/speech-to-text")) {
        writeJson(res, 401, { detail: { status: "invalid_api_key", message: "Incorrect API key provided" } });
      } else {
        writeJson(res, 401, { error: { code: "invalid_api_key", message: "Incorrect API key provided" } });
      }
      return;
    }

    if (req.method === "GET" && urlPath.endsWith("/models")) {
      writeJson(res, 200, {
        object: "list",
        data: [
          { id: "gpt-6.1-terra", object: "model" },
          { id: "gpt-5-mini", object: "model" },
        ],
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/chat/completions")) {
      const parsed = JSON.parse(body) as { model?: string };
      writeJson(res, 200, {
        id: "chatcmpl-e2e",
        model: parsed.model ?? "gpt-6.1-terra",
        choices: [{ index: 0, message: { role: "assistant", content: "ok" } }],
        usage: { prompt_tokens: 15, completion_tokens: 4, total_tokens: 19 },
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/responses")) {
      const parsed = JSON.parse(body) as { model?: string };
      const reply = body.includes('"input_image"') ? "x + 7 = 12, x = 5" : "ok";
      writeJson(res, 200, {
        id: "resp-e2e",
        model: parsed.model ?? "gpt-6.1-terra",
        output_text: reply,
        output: [{ type: "message", role: "assistant", content: [{ type: "output_text", text: reply }] }],
        usage: { input_tokens: 20, output_tokens: 6 },
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/speech-to-text")) {
      writeJson(res, 200, {
        text: "The library opens at 9:30 on Monday.",
        language_code: "eng",
        audio_duration_secs: 3,
      });
      return;
    }

    if (req.method === "POST" && urlPath.endsWith("/audio/transcriptions")) {
      writeJson(res, 200, { text: "The library opens at 9:30 on Monday." });
      return;
    }

    writeJson(res, 404, { error: { code: "not_found", message: `Unknown path ${urlPath}` } });
  });

  await new Promise<void>((resolve) => {
    server.listen(0, "127.0.0.1", () => resolve());
  });
  const port = (server.address() as AddressInfo).port;
  const rootUrl = `http://127.0.0.1:${port}`;
  return {
    rootUrl,
    baseUrl: `${rootUrl}/v1`,
    requests,
    close: () =>
      new Promise<void>((resolve, reject) => {
        server.close((err) => (err ? reject(err) : resolve()));
      }),
  };
}

async function loginThroughWeb(page: Page, identifier: string, password: string) {
  await page.goto(`${WEB_URL}/login`);
  await page.getByLabel(/Tên đăng nhập hoặc email/).fill(identifier);
  await page.getByLabel(/Mật khẩu/).fill(password);
  await page.getByRole("button", { name: "Đăng nhập" }).click();
  await expect(page).toHaveURL(new RegExp(`^${ADMIN_URL}/?$`));
}

async function resetAiConfigViaPlatformApi() {
  const { api, xsrf } = await createPlatformApiContext();
  try {
    const getRes = await api.get("/api/v1/admin/ai/config");
    if (!getRes.ok()) return;
    const current = (await getRes.json()) as { version: number };
    await api.put("/api/v1/admin/ai/config", {
      headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
      data: {
        version: current.version,
        enabled: false,
        connections: {
          MAIN: { enabled: false, mode: "OWN" },
          VISION: { enabled: false, mode: "SHARED" },
          STT: { enabled: false, mode: "SHARED" },
        },
      },
    });
  } finally {
    await api.dispose();
  }
}

test.describe("Web admin: menu Cấu hình AI (T10 - UNI-3130, real backend T7+T8)", () => {
  test.describe.serial("Platform admin luồng đầy đủ với backend thật và provider giả", () => {
    let provider: FakeProviderHandle;

    test.beforeAll(async () => {
      await resetAiConfigViaPlatformApi();
      provider = await startFakeAiProvider([
        "sk-test-main-e2e-3f9a",
        "sk-test-vision-e2e-7b2e",
        "sk-test-stt-e2e-a1c2",
      ]);
    });

    test.afterAll(async () => {
      await provider?.close();
      await resetAiConfigViaPlatformApi();
    });

    test("AC-1, AC-7, AC-8, AC-9: cấu hình MAIN/VISION/STT với T8 thật, tải model, kiểm tra kết nối, lưu/tải lại, 409, thống kê và responsive", async ({
      page,
    }) => {
      await page.setViewportSize({ width: 1280, height: 900 });
      await loginThroughWeb(page, "platform", PLATFORM_PASSWORD);

      const nav = await expandedAdminNavigation(page);
      const aiLink = nav.getByRole("link", { name: "Cấu hình AI" });
      await expect(aiLink).toBeVisible();
      await aiLink.click();
      await expect(page).toHaveURL(new RegExp(`${ADMIN_URL}/ai-config$`));
      await expect(page.getByRole("heading", { name: "Cấu hình AI" })).toBeVisible();

      const fakeMainKey = "sk-test-main-e2e-3f9a";
      const wrongKey = "sk-test-wrong-key-0000";

      const mainToggle = page.getByRole("switch", { name: "Bật AI" });
      if ((await mainToggle.getAttribute("aria-checked")) !== "true") {
        await mainToggle.click();
      }
      await page.getByLabel(/Kiểu nhà cung cấp/).click();
      await page.getByRole("option", { name: "Custom" }).click();
      await page.getByLabel(/Base URL/).fill(provider.baseUrl);
      await page.getByLabel(/Khoá API/).fill(fakeMainKey);

      await page.getByRole("button", { name: "Tải danh sách" }).click();
      await expect(page.getByText(/2 model · tải lúc/)).toBeVisible();
      await page.getByLabel(/Model đang dùng/).click();
      await page.getByRole("option", { name: "gpt-6.1-terra" }).click();

      await page.getByLabel(/Khoá API/).fill(wrongKey);
      await page.getByRole("button", { name: "Kiểm tra kết nối" }).click();
      const probeAlert = page.getByRole("alert").filter({ hasText: /HTTP 401/ });
      await expect(probeAlert).toBeVisible();
      await expect(probeAlert).toContainText("invalid_api_key");
      expect(await page.locator("body").innerText()).not.toContain(wrongKey);

      await page.getByLabel(/Khoá API/).fill(fakeMainKey);
      await page.getByRole("button", { name: "Kiểm tra kết nối" }).click();
      await expect(
        page.getByRole("status").filter({ hasText: /Kết nối được/ }),
      ).toBeVisible();

      await page.getByRole("button", { name: /Đọc ảnh/ }).click();
      const visionToggle = page.getByRole("switch", { name: "Bật" });
      if ((await visionToggle.getAttribute("aria-checked")) !== "true") {
        await visionToggle.click();
      }
      await page.getByRole("radio", { name: "Kết nối riêng" }).click();
      await page.getByLabel(/Kiểu nhà cung cấp/).click();
      await page.getByRole("option", { name: "Custom" }).click();
      await page.getByLabel(/Chuẩn API/).click();
      await page.getByRole("option", { name: /Responses/ }).click();
      await page.getByLabel(/Base URL/).fill(provider.baseUrl);
      await page.getByLabel(/Khoá API/).fill("sk-test-vision-e2e-7b2e");
      await page.getByLabel(/Model đọc ảnh/).fill("gpt-6.1-terra");
      await page.getByRole("button", { name: "Kiểm tra kết nối" }).click();
      await expect(
        page.getByRole("status").filter({ hasText: /Kết nối được/ }),
      ).toBeVisible();

      await page.getByRole("button", { name: /Chuyển giọng nói/ }).click();
      const sttToggle = page.getByRole("switch", { name: "Bật" });
      if ((await sttToggle.getAttribute("aria-checked")) !== "true") {
        await sttToggle.click();
      }
      await page.getByRole("radio", { name: "Kết nối riêng" }).click();
      await page.getByLabel(/Kiểu nhà cung cấp/).click();
      await page.getByRole("option", { name: "ElevenLabs" }).click();
      await page.getByLabel(/Base URL/).fill(provider.rootUrl);
      await page.getByLabel(/Khoá API/).fill("sk-test-stt-e2e-a1c2");
      await page.getByLabel(/Model chép lời/).click();
      await page.getByRole("option", { name: "scribe_v2" }).click();
      await page.getByRole("button", { name: "Kiểm tra kết nối" }).click();
      await expect(
        page.getByRole("status").filter({ hasText: /Kết nối được/ }),
      ).toBeVisible();

      await page.getByRole("button", { name: "Lưu" }).click();
      await expect(page.getByText("Đã lưu cấu hình AI.")).toBeVisible();

      expect(provider.requests.some((r) => r.method === "GET" && r.path.endsWith("/models"))).toBe(true);
      expect(provider.requests.some((r) => r.method === "POST" && r.path.endsWith("/chat/completions"))).toBe(true);
      expect(
        provider.requests.some(
          (r) => r.method === "POST" && r.path.endsWith("/responses") && r.body.includes('"input_image"'),
        ),
      ).toBe(true);
      expect(
        provider.requests.some(
          (r) =>
            r.method === "POST" &&
            r.path.endsWith("/speech-to-text") &&
            r.xiApiKey === "sk-test-stt-e2e-a1c2",
        ),
      ).toBe(true);

      await page.reload();
      await expect(page.getByRole("heading", { name: "Model chính" })).toBeVisible();
      await expect(page.getByLabel(/Base URL/)).toHaveValue(provider.baseUrl);
      await expect(page.getByLabel(/Chuẩn API/)).toContainText("Chat Completions");
      await expect(page.getByText(/3f9a/)).toBeVisible();
      expect(await page.locator("body").innerText()).not.toContain(fakeMainKey);

      await page.getByRole("button", { name: /Đọc ảnh/ }).click();
      await expect(page.getByRole("radio", { name: "Kết nối riêng" })).toHaveAttribute("aria-checked", "true");
      await expect(page.getByLabel(/Chuẩn API/)).toContainText("Responses");
      await expect(page.getByLabel(/Base URL/)).toHaveValue(provider.baseUrl);
      await expect(page.getByText(/7b2e/)).toBeVisible();

      await page.getByRole("button", { name: /Chuyển giọng nói/ }).click();
      await expect(page.getByRole("radio", { name: "Kết nối riêng" })).toHaveAttribute("aria-checked", "true");
      await expect(page.getByText(/a1c2/)).toBeVisible();

      const { api, xsrf } = await createPlatformApiContext();
      try {
        const latestRes = await api.get("/api/v1/admin/ai/config");
        expect(latestRes.ok()).toBe(true);
        const latest = (await latestRes.json()) as { version: number; enabled: boolean };
        const bumpRes = await api.put("/api/v1/admin/ai/config", {
          headers: { origin: ADMIN_URL, "x-xsrf-token": xsrf },
          data: { version: latest.version, enabled: latest.enabled, connections: {} },
        });
        expect(bumpRes.ok()).toBe(true);
      } finally {
        await api.dispose();
      }

      await page.getByRole("button", { name: "Lưu" }).click();
      const conflictAlert = page
        .getByRole("alert")
        .filter({ hasText: /Cấu hình đã được người khác thay đổi \(409\)/ });
      await expect(conflictAlert).toBeVisible();
      await page.getByRole("button", { name: "Tải lại cấu hình mới nhất" }).click();
      await expect(conflictAlert).toHaveCount(0);

      await page.getByRole("button", { name: /Thống kê token/ }).click();
      const usageTable = page.getByRole("table", { name: "Bảng thống kê sử dụng AI" });
      await expect(usageTable).toBeVisible();
      await expect(usageTable.getByText("Kiểm tra kết nối").first()).toBeVisible();
      await expect(usageTable.getByText("gpt-6.1-terra").first()).toBeVisible();
      await expect(usageTable.getByText("scribe_v2").first()).toBeVisible();
      await expect(usageTable.getByText("không rõ").first()).toBeVisible();
      await expect(usageTable.getByText(/giây/).first()).toBeVisible();

      await page.getByRole("tab", { name: "30 ngày" }).click();
      await expect(page.getByRole("tab", { name: "30 ngày" })).toHaveAttribute("aria-selected", "true");
      await page.getByRole("tab", { name: "Toàn bộ" }).click();
      await expect(page.getByRole("tab", { name: "Toàn bộ" })).toHaveAttribute("aria-selected", "true");

      await page.route("**/api/v1/admin/ai/usage?period=TODAY", (route) =>
        route.fulfill({
          json: {
            period: "TODAY",
            rows: [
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
            ],
          },
        }),
      );
      await page.getByRole("tab", { name: "Hôm nay" }).click();
      await expect(page.getByText("3 giây").first()).toBeVisible();
      await expect(page.getByText("không đọc được thời lượng").first()).toBeVisible();
      await page.unroute("**/api/v1/admin/ai/usage?period=TODAY");

      await page.setViewportSize({ width: 320, height: 800 });
      await page.context().addCookies([
        { name: "thi360_locale", value: "en", url: ADMIN_URL },
        { name: "thi360_theme", value: "dark", url: ADMIN_URL },
      ]);
      await page.reload();
      await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
      await expect(page.locator("html")).toHaveAttribute("lang", "en");
      await expect(page.getByRole("heading", { name: "AI configuration" })).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
    });
  });

  test("AC-2 & AC-3: tài khoản realm APP không có AI_CONFIG.MANAGE không thấy menu, vào /ai-config thấy 403, API 403, màn Phân quyền không liệt kê AI_CONFIG.MANAGE", async ({
    page,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await loginThroughWeb(page, "sys.admin", DEV_PASSWORD);

    const nav = await expandedAdminNavigation(page);
    await expect(nav.getByRole("link", { name: "Cấu hình AI" })).toHaveCount(0);

    const apiResp = await page.request.get(`${ADMIN_URL}/api/v1/admin/ai/config`);
    expect(apiResp.status()).toBe(403);

    await page.goto(`${ADMIN_URL}/ai-config`);
    await expect(page.getByRole("heading", { name: "Bạn không có quyền vào trang này" })).toBeVisible();

    await page.goto(`${ADMIN_URL}/rbac/permissions`);
    await expect(page.getByText("USER.VIEW")).toBeVisible();
    await expect(page.getByText("AI_CONFIG.MANAGE")).toHaveCount(0);
  });
});
