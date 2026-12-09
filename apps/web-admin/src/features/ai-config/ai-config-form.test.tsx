import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { toast, Toaster } from "@thi360/ui";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SessionProvider } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { AiConfigView } from "./ai-config-view";
import type { AiConfigApi } from "./api";
import type { AiConfigData } from "./model";

const PLATFORM_SESSION: Session = {
  id: "00000000-0000-4000-8000-000000000001",
  username: "platform",
  fullName: "Quản trị nền tảng",
  realm: "MASTER",
  access: "MANAGE",
  homeUrl: "http://localhost:3001",
  permissions: ["AI_CONFIG.MANAGE", "USER.VIEW", "ROLE.VIEW", "APPEARANCE.MODIFY"],
};

function emptyConfig(): AiConfigData {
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

function configuredSample(): AiConfigData {
  return {
    version: 3,
    enabled: true,
    updatedBy: PLATFORM_SESSION.id,
    updatedAt: "2026-12-09T09:14:00Z",
    connections: {
      MAIN: {
        role: "MAIN",
        enabled: true,
        mode: "OWN",
        provider: "CUSTOM",
        apiStyle: "CHAT_COMPLETIONS",
        baseUrl: "https://relay.example.com/v1",
        hasKey: true,
        keyLast4: "3f9a",
        model: "gpt-6.1-terra",
        models: ["gpt-6.1-terra", "gpt-5-mini"],
        modelsLoadedAt: "2026-12-09T09:12:00Z",
      },
      VISION: {
        role: "VISION",
        enabled: true,
        mode: "SHARED",
        provider: null,
        apiStyle: null,
        baseUrl: null,
        hasKey: false,
        keyLast4: null,
        model: "gpt-6.1-terra",
        models: ["gpt-6.1-terra"],
        modelsLoadedAt: "2026-12-09T09:12:00Z",
      },
      STT: {
        role: "STT",
        enabled: true,
        mode: "OWN",
        provider: "ELEVENLABS",
        apiStyle: null,
        baseUrl: "https://api.elevenlabs.io",
        hasKey: true,
        keyLast4: "a1c2",
        model: "scribe_v2",
        models: ["scribe_v2", "scribe_v1"],
        modelsLoadedAt: "2026-12-09T09:12:00Z",
      },
    },
  };
}

function createApiMock(overrides: Partial<AiConfigApi> = {}): AiConfigApi {
  return {
    loadConfig: vi.fn(async () => emptyConfig()),
    saveConfig: vi.fn(async (payload) => ({
      ...emptyConfig(),
      version: payload.version + 1,
      enabled: Boolean(payload.enabled),
    })),
    listModels: vi.fn(async () => ({ models: ["gpt-6.1-terra", "gpt-5-mini"], fallback: false })),
    testConnection: vi.fn(async () => ({
      ok: true,
      modelReturned: "gpt-6.1-terra",
      latencyMs: 320,
      httpStatus: 200,
      providerCode: null,
      message: null,
    })),
    loadUsage: vi.fn(async (period) => ({ period, rows: [] })),
    ...overrides,
  };
}

function renderForm(api: AiConfigApi) {
  return renderWithProviders(
    <>
      <SessionProvider loadSession={async () => PLATFORM_SESSION}>
        <AiConfigView api={api} />
      </SessionProvider>
      <Toaster
        containerAriaLabel={viMessages.common.notificationsLabel}
        closeButtonAriaLabel={viMessages.common.closeToast}
      />
    </>,
  );
}

async function pickSelectOption(user: ReturnType<typeof userEvent.setup>, label: RegExp | string, optionText: RegExp | string) {
  const trigger = screen.getByLabelText(label);
  await user.click(trigger);
  const option = await screen.findByRole("option", { name: optionText });
  await user.click(option);
}

afterEach(() => {
  toast.dismiss();
});

describe("AiConfigView form rules (AC-1, AC-4, AC-5, AC-6, AC-7)", () => {
  it("AC-1: chọn Custom, nhập URL & khoá, tải danh sách, chọn gpt-6.1-terra, lưu và hiện 4 ký tự cuối", async () => {
    const user = userEvent.setup();
    const fakeKey = "sk-test-12345678abcd";
    let stored = emptyConfig();

    const saveConfig = vi.fn(async (payload) => {
      const mainIn = payload.connections?.MAIN;
      stored = {
        ...stored,
        version: payload.version + 1,
        enabled: Boolean(payload.enabled),
        updatedAt: "2026-12-09T10:00:00Z",
        connections: {
          ...stored.connections,
          MAIN: {
            ...stored.connections.MAIN,
            enabled: Boolean(payload.enabled),
            provider: mainIn?.provider ?? null,
            apiStyle: mainIn?.apiStyle ?? null,
            baseUrl: mainIn?.baseUrl ?? null,
            hasKey: Boolean(mainIn?.apiKey),
            keyLast4: mainIn?.apiKey ? mainIn.apiKey.slice(-4) : null,
            model: mainIn?.model ?? null,
            models: ["gpt-6.1-terra", "gpt-5-mini"],
            modelsLoadedAt: "2026-12-09T10:00:00Z",
          },
        },
      };
      return stored;
    });

    const api = createApiMock({
      loadConfig: vi.fn(async () => stored),
      saveConfig,
      listModels: vi.fn(async () => ({ models: ["gpt-6.1-terra", "gpt-5-mini"], fallback: false })),
    });

    renderForm(api);
    await screen.findByRole("heading", { name: "Model chính" });

    await user.click(screen.getByRole("switch", { name: "Bật AI" }));
    await pickSelectOption(user, /Kiểu nhà cung cấp/, "Custom");
    await user.type(screen.getByLabelText(/Base URL/), "https://relay.example.com/v1");
    await user.type(screen.getByLabelText(/Khoá API/), fakeKey);

    await user.click(screen.getByRole("button", { name: "Tải danh sách" }));
    await waitFor(() => expect(api.listModels).toHaveBeenCalledTimes(1));

    await pickSelectOption(user, /Model đang dùng/, "gpt-6.1-terra");
    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(saveConfig).toHaveBeenCalledTimes(1));
    expect(saveConfig).toHaveBeenCalledWith(
      expect.objectContaining({
        version: 0,
        enabled: true,
        connections: expect.objectContaining({
          MAIN: expect.objectContaining({
            mode: "OWN",
            provider: "CUSTOM",
            apiStyle: "CHAT_COMPLETIONS",
            baseUrl: "https://relay.example.com/v1",
            apiKey: fakeKey,
            model: "gpt-6.1-terra",
          }),
        }),
      }),
    );

    await waitFor(() => {
      expect(screen.getByLabelText(/Khoá API/)).toHaveValue("");
    });
    expect(screen.getByText(/abcd/)).toBeInTheDocument();
    expect(document.body.textContent).not.toContain(fakeKey);
  });

  it("AC-4: Chuẩn API chỉ ở OpenAI/Custom của MAIN và Đọc ảnh riêng; đổi chuẩn không bắt nhập lại khoá; đổi nhà cung cấp giữ URL bắt buộc nhập khoá", async () => {
    const user = userEvent.setup();
    const initial = configuredSample();
    const saveConfig = vi.fn(async (payload) => ({
      ...initial,
      version: payload.version + 1,
      connections: {
        ...initial.connections,
        MAIN: {
          ...initial.connections.MAIN,
          apiStyle: payload.connections?.MAIN?.apiStyle ?? initial.connections.MAIN.apiStyle,
        },
      },
    }));
    const api = createApiMock({
      loadConfig: vi.fn(async () => initial),
      saveConfig,
    });

    renderForm(api);
    await screen.findByRole("heading", { name: "Model chính" });

    expect(screen.getByLabelText(/Chuẩn API/)).toBeInTheDocument();

    await pickSelectOption(user, /Chuẩn API/, /Responses/);
    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(saveConfig).toHaveBeenCalledTimes(1));
    expect(saveConfig.mock.calls[0]?.[0].connections?.MAIN?.apiStyle).toBe("RESPONSES");
    expect(saveConfig.mock.calls[0]?.[0].connections?.MAIN?.apiKey).toBeUndefined();

    await pickSelectOption(user, /Kiểu nhà cung cấp/, "Anthropic");
    expect(screen.queryByLabelText(/Chuẩn API/)).not.toBeInTheDocument();

    await pickSelectOption(user, /Kiểu nhà cung cấp/, "OpenAI");
    const baseUrlInput = screen.getByLabelText(/Base URL/);
    await user.clear(baseUrlInput);
    await user.type(baseUrlInput, "https://relay.example.com/v1");
    await user.click(screen.getByRole("button", { name: "Lưu" }));

    expect(await screen.findByText("Vui lòng nhập khoá API.")).toBeInTheDocument();
    expect(saveConfig).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole("button", { name: /Đọc ảnh/ }));
    expect(screen.queryByLabelText(/Chuẩn API/)).not.toBeInTheDocument();

    await user.click(screen.getByRole("radio", { name: "Kết nối riêng" }));
    await pickSelectOption(user, /Kiểu nhà cung cấp/, "Custom");
    expect(screen.getByLabelText(/Chuẩn API/)).toBeInTheDocument();
    await pickSelectOption(user, /Kiểu nhà cung cấp/, "Anthropic");
    expect(screen.queryByLabelText(/Chuẩn API/)).not.toBeInTheDocument();
  });

  it("AC-5: tải danh sách lỗi chuyển sang nhập tay và lưu được; ElevenLabs có gợi ý scribe_v2 và scribe_v1", async () => {
    const user = userEvent.setup();
    const initial = configuredSample();
    const saveConfig = vi.fn(async (payload) => ({
      ...initial,
      version: payload.version + 1,
    }));
    const api = createApiMock({
      loadConfig: vi.fn(async () => initial),
      listModels: vi.fn(async () => {
        throw new Error("provider unavailable");
      }),
      saveConfig,
    });

    renderForm(api);
    await screen.findByRole("heading", { name: "Model chính" });

    await user.click(screen.getByRole("button", { name: "Tải danh sách" }));
    expect(await screen.findByRole("alert")).toHaveTextContent(
      /Không tải được danh sách model\. Bạn có thể nhập tên model thủ công và lưu\./,
    );

    const manualModelInput = screen.getByLabelText(/Model đang dùng/);
    expect(manualModelInput.tagName).toBe("INPUT");
    await user.clear(manualModelInput);
    await user.type(manualModelInput, "custom-manual-model");
    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(saveConfig).toHaveBeenCalledTimes(1));
    expect(saveConfig.mock.calls[0]?.[0].connections?.MAIN?.model).toBe("custom-manual-model");

    await user.click(screen.getByRole("button", { name: /Chuyển giọng nói/ }));
    const sttModelTrigger = screen.getByLabelText(/Model chép lời/);
    await user.click(sttModelTrigger);
    expect(await screen.findByRole("option", { name: "scribe_v2" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "scribe_v1" })).toBeInTheDocument();
    await user.click(screen.getByRole("option", { name: "scribe_v1" }));
  });

  it("AC-6: STT không có ô đường gọi hay Chuẩn API, không có Anthropic, ElevenLabs chỉ ở kết nối riêng, dùng chung hiện đích MAIN và chặn khi MAIN là Anthropic", async () => {
    const user = userEvent.setup();
    const initial = configuredSample();
    const saveConfig = vi.fn(async (payload) => ({ ...initial, version: payload.version + 1 }));
    const api = createApiMock({
      loadConfig: vi.fn(async () => initial),
      saveConfig,
    });

    renderForm(api);
    await screen.findByRole("heading", { name: "Model chính" });

    await user.click(screen.getByRole("button", { name: /Đọc ảnh/ }));
    expect(screen.getByText(/https:\/\/relay\.example\.com\/v1/)).toBeInTheDocument();
    expect(screen.getByText(/3f9a/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: /Chuyển giọng nói/ }));
    expect(screen.queryByLabelText(/Chuẩn API/)).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/Đường gọi|Cách gọi/i)).not.toBeInTheDocument();

    await user.click(screen.getByLabelText(/Kiểu nhà cung cấp/));
    const listbox = await screen.findByRole("listbox");
    expect(within(listbox).getByRole("option", { name: "OpenAI" })).toBeInTheDocument();
    expect(within(listbox).getByRole("option", { name: "Custom" })).toBeInTheDocument();
    expect(within(listbox).getByRole("option", { name: "ElevenLabs" })).toBeInTheDocument();
    expect(within(listbox).queryByRole("option", { name: "Anthropic" })).not.toBeInTheDocument();
    await user.keyboard("{Escape}");

    await user.click(screen.getByRole("radio", { name: "Dùng chung kết nối của model chính" }));
    expect(screen.queryByLabelText(/Kiểu nhà cung cấp/)).not.toBeInTheDocument();
    expect(screen.getByText(/https:\/\/relay\.example\.com\/v1/)).toBeInTheDocument();
    expect(screen.getByText(/\/audio\/transcriptions/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: /Model chính/ }));
    await pickSelectOption(user, /Kiểu nhà cung cấp/, "Anthropic");
    await user.type(screen.getByLabelText(/Khoá API/), "sk-test-anthropic-9999");
    await user.click(screen.getByRole("button", { name: "Lưu" }));

    expect(
      await screen.findByText(/Chuyển giọng nói dùng chung không hỗ trợ kết nối chính Anthropic/),
    ).toBeInTheDocument();
    expect(saveConfig).not.toHaveBeenCalled();
  });

  it("AC-7: lưu MAIN Custom/Chat và Đọc ảnh riêng Custom/Responses gửi đúng từng khối và không gửi apiStyle cho STT", async () => {
    const user = userEvent.setup();
    const initial = configuredSample();
    const saveConfig = vi.fn(async (payload) => ({
      ...initial,
      version: payload.version + 1,
    }));
    const api = createApiMock({
      loadConfig: vi.fn(async () => initial),
      saveConfig,
    });

    renderForm(api);
    await screen.findByRole("heading", { name: "Model chính" });

    await user.click(screen.getByRole("button", { name: /Đọc ảnh/ }));
    await user.click(screen.getByRole("radio", { name: "Kết nối riêng" }));
    await pickSelectOption(user, /Kiểu nhà cung cấp/, "Custom");
    await pickSelectOption(user, /Chuẩn API/, /Responses/);
    await user.type(screen.getByLabelText(/Base URL/), "https://vision.example.com/v1");
    await user.type(screen.getByLabelText(/Khoá API/), "sk-test-vision-8888");

    await user.click(screen.getByRole("button", { name: "Lưu" }));

    await waitFor(() => expect(saveConfig).toHaveBeenCalledTimes(1));
    const sent = saveConfig.mock.calls[0]?.[0];
    expect(sent?.connections?.MAIN).toMatchObject({
      mode: "OWN",
      provider: "CUSTOM",
      apiStyle: "CHAT_COMPLETIONS",
    });
    expect(sent?.connections?.VISION).toMatchObject({
      enabled: true,
      mode: "OWN",
      provider: "CUSTOM",
      apiStyle: "RESPONSES",
      baseUrl: "https://vision.example.com/v1",
      apiKey: "sk-test-vision-8888",
      model: "gpt-6.1-terra",
    });
    expect(sent?.connections?.STT?.apiStyle).toBeUndefined();
  });

  it("đổi chỉ Base URL bắt nhập lại khoá cho cả Lưu và Kiểm tra kết nối; URL sai bị chặn trước khi gọi probe", async () => {
    const user = userEvent.setup();
    const initial = configuredSample();
    const saveConfig = vi.fn(async (payload) => ({ ...initial, version: payload.version + 1 }));
    const listModels = vi.fn(async () => ({ models: ["gpt-6.1-terra"], fallback: false }));
    const testConnection = vi.fn(async () => ({
      ok: true,
      modelReturned: "gpt-6.1-terra",
      latencyMs: 120,
      httpStatus: 200,
      providerCode: null,
      message: null,
    }));
    const api = createApiMock({
      loadConfig: vi.fn(async () => initial),
      saveConfig,
      listModels,
      testConnection,
    });

    renderForm(api);
    await screen.findByRole("heading", { name: "Model chính" });

    const baseUrlInput = screen.getByLabelText(/Base URL/);
    await user.clear(baseUrlInput);
    await user.type(baseUrlInput, "ftp://invalid.example.com");
    await user.click(screen.getByRole("button", { name: "Tải danh sách" }));
    expect(
      await screen.findByText("Base URL phải dùng giao thức http hoặc https hợp lệ."),
    ).toBeInTheDocument();
    expect(listModels).not.toHaveBeenCalled();

    await user.clear(baseUrlInput);
    await user.type(baseUrlInput, "https://other-relay.example.com/v1");
    await user.click(screen.getByRole("button", { name: "Kiểm tra kết nối" }));
    expect(await screen.findByText("Vui lòng nhập khoá API.")).toBeInTheDocument();
    expect(testConnection).not.toHaveBeenCalled();

    await user.click(screen.getByRole("button", { name: "Lưu" }));
    expect(saveConfig).not.toHaveBeenCalled();
  });
});
