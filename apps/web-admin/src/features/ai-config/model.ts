import type { components } from "@thi360/api-client";
import { normalizeUiLocale } from "@thi360/web-kit/preferences";

export type ConnectionRole = NonNullable<components["schemas"]["AiConnectionResponse"]["role"]>;
export type ConnectionMode = NonNullable<components["schemas"]["AiConnectionResponse"]["mode"]>;
export type ProviderKind = NonNullable<components["schemas"]["AiConnectionResponse"]["provider"]>;
export type ApiStyle = NonNullable<components["schemas"]["AiConnectionResponse"]["apiStyle"]>;
export type UsagePeriod = NonNullable<components["schemas"]["AiUsageResponse"]["period"]>;
export type UsageFeature =
  | NonNullable<components["schemas"]["UsageRowResponse"]["usageFeature"]>
  | "ESSAY_DRAFT";

export const CONNECTION_ROLES: readonly ConnectionRole[] = ["MAIN", "VISION", "STT"];
export const USAGE_PERIODS: readonly UsagePeriod[] = ["TODAY", "D30", "ALL"];
export const API_STYLES: readonly ApiStyle[] = ["CHAT_COMPLETIONS", "RESPONSES"];
export const ELEVENLABS_SUGGESTED_MODELS: readonly string[] = ["scribe_v2", "scribe_v1"];

export const DEFAULT_BASE_URLS: Record<ProviderKind, string> = {
  OPENAI: "https://api.openai.com/v1",
  ANTHROPIC: "https://api.anthropic.com",
  CUSTOM: "",
  ELEVENLABS: "https://api.elevenlabs.io",
};

export interface AiConnectionData {
  role: ConnectionRole;
  enabled: boolean;
  mode: ConnectionMode;
  provider: ProviderKind | null;
  apiStyle: ApiStyle | null;
  baseUrl: string | null;
  hasKey: boolean;
  keyLast4: string | null;
  model: string | null;
  models: string[];
  modelsLoadedAt: string | null;
}

export interface AiConfigData {
  version: number;
  enabled: boolean;
  updatedBy: string | null;
  updatedAt: string | null;
  connections: Record<ConnectionRole, AiConnectionData>;
}

export interface AiModelsResult {
  models: string[];
  fallback: boolean;
}

export interface AiConnectionTestResult {
  ok: boolean;
  modelReturned: string | null;
  latencyMs: number | null;
  httpStatus: number | null;
  providerCode: string | null;
  message: string | null;
}

export interface UsageRowData {
  usageFeature: UsageFeature;
  model: string;
  calls: number;
  inputTokens: number | null;
  outputTokens: number | null;
  unknownTokenCalls: number;
  audioCalls: number;
  audioSeconds: number;
  audioUnreadableCalls: number;
}

export interface AiUsageData {
  period: UsagePeriod;
  rows: UsageRowData[];
}

export interface UsageTotals {
  calls: number;
  inputTokens: number;
  outputTokens: number;
  unknownTokenCalls: number;
  audioCalls: number;
  audioSeconds: number;
  audioUnreadableCalls: number;
}

export function providerOptions(role: ConnectionRole, mode: ConnectionMode): readonly ProviderKind[] {
  if (mode === "SHARED") return [];
  if (role === "STT") return ["OPENAI", "CUSTOM", "ELEVENLABS"];
  return ["OPENAI", "ANTHROPIC", "CUSTOM"];
}

export function supportsApiStyle(
  role: ConnectionRole,
  mode: ConnectionMode,
  provider: ProviderKind | null | "",
): boolean {
  if (role === "STT" || mode === "SHARED") return false;
  return provider === "OPENAI" || provider === "CUSTOM";
}

export function resolveEffectiveBaseUrl(provider: ProviderKind | null | "", rawBaseUrl: string): string {
  const trimmed = rawBaseUrl.trim();
  if (trimmed.length > 0) return trimmed;
  if (!provider) return "";
  return DEFAULT_BASE_URLS[provider];
}

export function nextBaseUrlOnProviderChange(
  prevProvider: ProviderKind | null | "",
  nextProvider: ProviderKind,
  currentBaseUrl: string,
): string {
  const trimmed = currentBaseUrl.trim();
  const nextDefault = DEFAULT_BASE_URLS[nextProvider];
  if (trimmed.length === 0) return nextDefault;
  const prevDefault = prevProvider ? DEFAULT_BASE_URLS[prevProvider] : "";
  if (prevDefault && trimmed === prevDefault && nextDefault) {
    return nextDefault;
  }
  return currentBaseUrl;
}

export function isValidHttpUrl(raw: string): boolean {
  const trimmed = raw.trim();
  if (!trimmed) return false;
  try {
    const parsed = new URL(trimmed);
    return (parsed.protocol === "http:" || parsed.protocol === "https:") && parsed.hostname.length > 0;
  } catch {
    return false;
  }
}

export function canReuseSavedKey(
  saved: AiConnectionData,
  draft: { mode: ConnectionMode; provider: ProviderKind | null | ""; baseUrl: string },
): boolean {
  if (draft.mode !== "OWN" || !draft.provider) return false;
  if (!saved.hasKey || saved.mode !== "OWN" || saved.provider !== draft.provider) return false;
  const effectiveUrl = resolveEffectiveBaseUrl(draft.provider, draft.baseUrl);
  return (saved.baseUrl ?? "") === effectiveUrl;
}

export function requiresApiKey(
  saved: AiConnectionData,
  draft: { mode: ConnectionMode; provider: ProviderKind | null | ""; baseUrl: string },
): boolean {
  if (draft.mode !== "OWN" || !draft.provider) return false;
  return !canReuseSavedKey(saved, draft);
}

export function isSttSharedAnthropicConflict(
  mainProvider: ProviderKind | null | "",
  stt: { enabled: boolean; mode: ConnectionMode },
): boolean {
  return stt.enabled && stt.mode === "SHARED" && mainProvider === "ANTHROPIC";
}

export function mergeModelOptions(
  role: ConnectionRole,
  mode: ConnectionMode,
  provider: ProviderKind | null | "",
  loadedModels: readonly string[],
  currentModel: string,
): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  const push = (value: string) => {
    const trimmed = value.trim();
    if (!trimmed || seen.has(trimmed)) return;
    seen.add(trimmed);
    result.push(trimmed);
  };
  if (role === "STT" && mode === "OWN" && provider === "ELEVENLABS") {
    for (const model of ELEVENLABS_SUGGESTED_MODELS) push(model);
  }
  for (const model of loadedModels) push(model);
  push(currentModel);
  return result;
}

export function isConfigEmpty(config: AiConfigData): boolean {
  const main = config.connections.MAIN;
  return !config.enabled && main.provider === null && !main.hasKey && !main.model;
}

export function summarizeUsageRows(rows: readonly UsageRowData[]): UsageTotals {
  let calls = 0;
  let inputTokens = 0;
  let outputTokens = 0;
  let unknownTokenCalls = 0;
  let audioCalls = 0;
  let audioSeconds = 0;
  let audioUnreadableCalls = 0;

  for (const row of rows) {
    calls += row.calls;
    if (row.inputTokens !== null) inputTokens += row.inputTokens;
    if (row.outputTokens !== null) outputTokens += row.outputTokens;
    unknownTokenCalls += row.unknownTokenCalls;
    audioCalls += row.audioCalls;
    audioSeconds += row.audioSeconds;
    audioUnreadableCalls += row.audioUnreadableCalls;
  }

  return {
    calls,
    inputTokens,
    outputTokens,
    unknownTokenCalls,
    audioCalls,
    audioSeconds: Math.round(audioSeconds * 1000) / 1000,
    audioUnreadableCalls,
  };
}

export function formatAudioSecondsValue(seconds: number, locale: string): string {
  const rounded = Math.round(seconds * 100) / 100;
  const intlLocale = normalizeUiLocale(locale) === "en" ? "en-GB" : "vi-VN";
  return new Intl.NumberFormat(intlLocale, {
    maximumFractionDigits: Number.isInteger(rounded) ? 0 : 2,
  }).format(rounded);
}
