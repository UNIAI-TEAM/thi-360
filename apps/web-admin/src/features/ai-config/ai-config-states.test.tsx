import { cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { TEST_ADMIN_SESSION } from "@/test/fixtures";
import { renderWithProviders } from "@/test/render";
import { AiConfigView } from "./ai-config-view";
import { AiConfigApiError, type AiConfigApi } from "./api";
import type { AiConfigData } from "./model";

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

const PLATFORM_SESSION: Session = {
  id: "00000000-0000-4000-8000-000000000001",
  username: "platform",
  fullName: "Platform Admin",
  realm: "MASTER",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["AI_CONFIG.MANAGE", ...TEST_ADMIN_SESSION.permissions],
};

function sampleConfig(configured = true): AiConfigData {
  return {
    version: configured ? 7 : 0,
    enabled: configured,
    updatedBy: configured ? PLATFORM_SESSION.id : null,
    updatedAt: configured ? "2026-12-09T09:14:00Z" : null,
    connections: {
      MAIN: {
        role: "MAIN",
        enabled: configured,
        mode: "OWN",
        provider: configured ? "CUSTOM" : null,
        apiStyle: configured ? "RESPONSES" : null,
        baseUrl: configured ? "https://relay.example.com/v1" : null,
        hasKey: configured,
        keyLast4: configured ? "3f9a" : null,
        model: configured ? "gpt-6.1-terra" : null,
        models: configured ? ["gpt-6.1-terra"] : [],
        modelsLoadedAt: configured ? "2026-12-09T09:12:00Z" : null,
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

function createApiMock(overrides: Partial<AiConfigApi> = {}): AiConfigApi {
  return {
    loadConfig: vi.fn(async () => sampleConfig(true)),
    saveConfig: vi.fn(async () => sampleConfig(true)),
    listModels: vi.fn(async () => ({ models: ["gpt-6.1-terra"], fallback: false })),
    testConnection: vi.fn(async () => ({
      ok: true,
      modelReturned: "gpt-6.1-terra",
      latencyMs: 412,
      httpStatus: 200,
      providerCode: null,
      message: null,
    })),
    loadUsage: vi.fn(async (period) => ({ period, rows: [] })),
    ...overrides,
  };
}

function collectLeafEntries(obj: unknown, prefix = ""): Array<{ path: string; value: string }> {
  if (typeof obj !== "object" || obj === null || Array.isArray(obj)) {
    return [{ path: prefix, value: String(obj) }];
  }
  const out: Array<{ path: string; value: string }> = [];
  for (const [k, v] of Object.entries(obj)) {
    out.push(...collectLeafEntries(v, prefix ? `${prefix}.${k}` : k));
  }
  return out;
}

describe("AiConfigView states, permissions, 409, probe errors, and i18n (AC-2, AC-9)", () => {
  it("AC-2: tài khoản realm APP không có AI_CONFIG.MANAGE thấy trang 403 có sẵn và không gọi API cấu hình", async () => {
    const api = createApiMock();
    renderWithProviders(
      <SessionProvider loadSession={async () => TEST_ADMIN_SESSION}>
        <AiConfigView api={api} />
      </SessionProvider>,
    );

    expect(
      await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" }),
    ).toBeInTheDocument();
    expect(api.loadConfig).not.toHaveBeenCalled();
  });

  it("AC-2: khi máy chủ trả 403 dù phiên có cờ, vẫn hiện trang 403 có sẵn", async () => {
    const api = createApiMock({
      loadConfig: vi.fn(async () => {
        throw new AiConfigApiError(403, "Forbidden", "FORBIDDEN");
      }),
    });
    renderWithProviders(
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <AiConfigView api={api} />
      </SessionProvider>,
    );

    expect(
      await screen.findByRole("heading", { name: "Bạn không có quyền vào trang này" }),
    ).toBeInTheDocument();
  });

  it("AC-9: đủ bốn trạng thái đang tải, lỗi (có thử lại), rỗng (chưa cấu hình) và có dữ liệu", async () => {
    const user = userEvent.setup();
    let resolveFirst!: (val: AiConfigData) => void;
    const firstPromise = new Promise<AiConfigData>((resolve) => {
      resolveFirst = resolve;
    });
    let callNo = 0;
    const api = createApiMock({
      loadConfig: vi.fn(async () => {
        callNo += 1;
        if (callNo === 1) return firstPromise;
        if (callNo === 2) throw new AiConfigApiError(500, "Internal error");
        return sampleConfig(false);
      }),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <AiConfigView api={api} />
      </SessionProvider>,
    );
    expect(screen.getByRole("status", { name: "Đang tải" })).toBeInTheDocument();

    resolveFirst(sampleConfig(false));
    expect(await screen.findByText("Chưa cấu hình AI")).toBeInTheDocument();

    cleanup();

    const errorApi = createApiMock({
      loadConfig: vi
        .fn<AiConfigApi["loadConfig"]>()
        .mockRejectedValueOnce(new AiConfigApiError(500, "Server down"))
        .mockResolvedValueOnce(sampleConfig(true)),
    });
    renderWithProviders(
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <AiConfigView api={errorApi} />
      </SessionProvider>,
    );

    expect(await screen.findByText("Không tải được cấu hình AI")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByText(/Phiên bản 7/)).toBeInTheDocument();
  });

  it("AC-9: 409 hiện thông báo tải lại cấu hình mới nhất; kiểm tra kết nối lỗi hiện mã HTTP và mã nhà cung cấp", async () => {
    const user = userEvent.setup();
    let loadCount = 0;
    const api = createApiMock({
      loadConfig: vi.fn(async () => {
        loadCount += 1;
        return { ...sampleConfig(true), version: loadCount === 1 ? 7 : 8 };
      }),
      saveConfig: vi.fn(async () => {
        throw new AiConfigApiError(409, "Version conflict", "VERSION_CONFLICT");
      }),
      testConnection: vi.fn(async () => ({
        ok: false,
        modelReturned: null,
        latencyMs: 210,
        httpStatus: 401,
        providerCode: "invalid_api_key",
        message: "Incorrect API key provided",
      })),
    });

    renderWithProviders(
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <AiConfigView api={api} />
      </SessionProvider>,
    );
    await screen.findByText(/Phiên bản 7/);

    await user.click(screen.getByRole("button", { name: "Kiểm tra kết nối" }));
    const probeAlert = await screen.findByRole("alert");
    expect(probeAlert).toHaveTextContent("HTTP 401");
    expect(probeAlert).toHaveTextContent("invalid_api_key");
    await waitFor(() => {
      expect(api.loadUsage).toHaveBeenCalledTimes(2);
    });

    await user.click(screen.getByRole("button", { name: "Lưu" }));
    await waitFor(() => {
      const alerts = screen.getAllByRole("alert");
      expect(
        alerts.some((el) => /Cấu hình đã được người khác thay đổi \(409\)/.test(el.textContent ?? "")),
      ).toBe(true);
    });

    await user.click(screen.getByRole("button", { name: "Tải lại cấu hình mới nhất" }));
    await waitFor(() => {
      expect(screen.getByText(/Phiên bản 8/)).toBeInTheDocument();
    });
  });

  it("khóa chuỗi aiConfig và nav.items.aiConfig khớp giữa vi.json và en.json, bản en không lẫn dấu tiếng Việt", async () => {
    const viAi = collectLeafEntries(viMessages.aiConfig, "aiConfig");
    const enAi = collectLeafEntries(enMessages.aiConfig, "aiConfig");
    expect(enAi.map((e) => e.path)).toEqual(viAi.map((e) => e.path));
    for (const entry of enAi) {
      expect(VIETNAMESE_DIACRITIC_RE.test(entry.value), `en.${entry.path}`).toBe(false);
    }
    expect(VIETNAMESE_DIACRITIC_RE.test(enMessages.nav.items.aiConfig.label)).toBe(false);
    expect(VIETNAMESE_DIACRITIC_RE.test(enMessages.nav.items.aiConfig.description)).toBe(false);

    const api = createApiMock();
    const { container } = renderWithProviders(
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <AiConfigView api={api} />
      </SessionProvider>,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { name: "AI configuration" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Main model" })).toBeInTheDocument();
    expect(VIETNAMESE_DIACRITIC_RE.test(container.textContent ?? "")).toBe(false);
  });
});
