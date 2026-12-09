import type { components } from "@thi360/api-client";
import { createBrowserApiClient } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";
import type {
  AiConfigData,
  AiConnectionData,
  AiConnectionTestResult,
  AiModelsResult,
  AiUsageData,
  ConnectionRole,
  UsagePeriod,
  UsageRowData,
} from "./model";

export type UpdateAiConfigRequest = components["schemas"]["UpdateAiConfigRequest"];
export type AiProbeRequest = components["schemas"]["AiProbeRequest"];

type RawAiConfig = components["schemas"]["AiConfigResponse"];
type RawAiConnection = components["schemas"]["AiConnectionResponse"];
type RawAiModels = components["schemas"]["AiModelsResponse"];
type RawAiTest = components["schemas"]["AiConnectionTestResponse"];
type RawAiUsage = components["schemas"]["AiUsageResponse"];
type RawUsageRow = components["schemas"]["UsageRowResponse"];

export interface ApiFieldError {
  field: string;
  code: string;
  message: string;
}

export class AiConfigApiError extends ApiStatusError {
  readonly code?: string;
  readonly fieldErrors: readonly ApiFieldError[];

  constructor(status: number, message = "", code?: string, fieldErrors: readonly ApiFieldError[] = []) {
    super(status, message);
    this.name = "AiConfigApiError";
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

export interface AiConfigApi {
  loadConfig: () => Promise<AiConfigData>;
  saveConfig: (payload: UpdateAiConfigRequest) => Promise<AiConfigData>;
  listModels: (payload: AiProbeRequest) => Promise<AiModelsResult>;
  testConnection: (payload: AiProbeRequest) => Promise<AiConnectionTestResult>;
  loadUsage: (period: UsagePeriod) => Promise<AiUsageData>;
}

export const AI_CONFIG_QUERY_KEY = ["ai-config"] as const;
export const aiUsageQueryKey = (period: UsagePeriod) => ["ai-config", "usage", period] as const;

function toApiError(status: number, error: unknown): AiConfigApiError {
  if (typeof error === "object" && error !== null) {
    const body = error as {
      code?: unknown;
      message?: unknown;
      fieldErrors?: unknown;
    };
    const message = typeof body.message === "string" ? body.message : "";
    const code = typeof body.code === "string" ? body.code : undefined;
    const fieldErrors: ApiFieldError[] = Array.isArray(body.fieldErrors)
      ? body.fieldErrors
          .filter(
            (entry): entry is Record<string, unknown> =>
              typeof entry === "object" && entry !== null,
          )
          .map((entry) => ({
            field: typeof entry.field === "string" ? entry.field : "",
            code: typeof entry.code === "string" ? entry.code : "",
            message: typeof entry.message === "string" ? entry.message : "",
          }))
      : [];
    return new AiConfigApiError(status, message, code, fieldErrors);
  }
  return new AiConfigApiError(status);
}

function normalizeConnection(role: ConnectionRole, raw?: RawAiConnection): AiConnectionData {
  return {
    role,
    enabled: Boolean(raw?.enabled),
    mode: raw?.mode ?? (role === "MAIN" ? "OWN" : "SHARED"),
    provider: raw?.provider ?? null,
    apiStyle: raw?.apiStyle ?? null,
    baseUrl: raw?.baseUrl ?? null,
    hasKey: Boolean(raw?.hasKey),
    keyLast4: raw?.keyLast4 ?? null,
    model: raw?.model ?? null,
    models: Array.isArray(raw?.models) ? raw.models : [],
    modelsLoadedAt: raw?.modelsLoadedAt ?? null,
  };
}

export function normalizeAiConfig(raw: RawAiConfig): AiConfigData {
  const map = raw.connections ?? {};
  return {
    version: raw.version ?? 0,
    enabled: Boolean(raw.enabled),
    updatedBy: raw.updatedBy ?? null,
    updatedAt: raw.updatedAt ?? null,
    connections: {
      MAIN: normalizeConnection("MAIN", map.MAIN),
      VISION: normalizeConnection("VISION", map.VISION),
      STT: normalizeConnection("STT", map.STT),
    },
  };
}

function normalizeModels(raw: RawAiModels): AiModelsResult {
  return {
    models: Array.isArray(raw.models) ? raw.models : [],
    fallback: Boolean(raw.fallback),
  };
}

function normalizeTest(raw: RawAiTest): AiConnectionTestResult {
  return {
    ok: Boolean(raw.ok),
    modelReturned: raw.modelReturned ?? null,
    latencyMs: typeof raw.latencyMs === "number" ? raw.latencyMs : null,
    httpStatus: typeof raw.httpStatus === "number" ? raw.httpStatus : null,
    providerCode: raw.providerCode ?? null,
    message: raw.message ?? null,
  };
}

function normalizeUsageRow(raw: RawUsageRow): UsageRowData {
  return {
    usageFeature: raw.usageFeature ?? "EXPLANATION",
    model: raw.model ?? "",
    calls: raw.calls ?? 0,
    inputTokens: typeof raw.inputTokens === "number" ? raw.inputTokens : null,
    outputTokens: typeof raw.outputTokens === "number" ? raw.outputTokens : null,
    unknownTokenCalls: raw.unknownTokenCalls ?? 0,
    audioCalls: raw.audioCalls ?? 0,
    audioSeconds: typeof raw.audioSeconds === "number" ? raw.audioSeconds : 0,
    audioUnreadableCalls: raw.audioUnreadableCalls ?? 0,
  };
}

function normalizeUsage(period: UsagePeriod, raw: RawAiUsage): AiUsageData {
  return {
    period: raw.period ?? period,
    rows: Array.isArray(raw.rows) ? raw.rows.map(normalizeUsageRow) : [],
  };
}

export async function loadAiConfig(): Promise<AiConfigData> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/ai/config", {
    cache: "no-store",
  });
  if (!response.ok || !data) throw toApiError(response.status, error);
  return normalizeAiConfig(data);
}

export async function saveAiConfig(payload: UpdateAiConfigRequest): Promise<AiConfigData> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.PUT("/api/v1/admin/ai/config", {
    body: payload,
  });
  if (!response.ok || !data) throw toApiError(response.status, error);
  return normalizeAiConfig(data);
}

export async function listAiModels(payload: AiProbeRequest): Promise<AiModelsResult> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/ai/config/models", {
    body: payload,
  });
  if (!response.ok || !data) throw toApiError(response.status, error);
  return normalizeModels(data);
}

export async function testAiConnection(payload: AiProbeRequest): Promise<AiConnectionTestResult> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST("/api/v1/admin/ai/config/test", {
    body: payload,
  });
  if (!response.ok || !data) throw toApiError(response.status, error);
  return normalizeTest(data);
}

export async function loadAiUsage(period: UsagePeriod): Promise<AiUsageData> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/ai/usage", {
    params: { query: { period } },
    cache: "no-store",
  });
  if (!response.ok || !data) throw toApiError(response.status, error);
  return normalizeUsage(period, data);
}

export const defaultAiConfigApi: AiConfigApi = {
  loadConfig: loadAiConfig,
  saveConfig: saveAiConfig,
  listModels: listAiModels,
  testConnection: testAiConnection,
  loadUsage: loadAiUsage,
};
