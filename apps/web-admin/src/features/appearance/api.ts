import { readCookieValue } from "@thi360/web-kit/client";
import { resolveTheme, THEME_COOKIE_NAME } from "@thi360/web-kit/preferences";
import type { components } from "@thi360/api-client";
import {
  parseAppearanceConfig,
  THEME_STYLE_ELEMENT_ID,
  themeStyleTag,
  type AppearanceConfig,
  type AppearancePalette,
  type ThemeMode,
} from "@thi360/ui";
import { createBrowserApiClient, createPublicApiClient } from "@/lib/api/client";
import { ApiStatusError } from "@/lib/api/query-client";

export interface AppearanceResponse {
  palette: AppearancePalette;
  mode: ThemeMode;
  version: number;
}

export interface UpdateAppearanceRequest {
  palette: AppearancePalette;
  mode: ThemeMode;
  version: number;
}

export type ResetAppearanceRequest = components["schemas"]["ResetAppearanceRequest"];
export type AppearanceLoader = () => Promise<AppearanceResponse | null>;
export type AppearanceSaver = (payload: UpdateAppearanceRequest) => Promise<AppearanceResponse>;
export type AppearanceResetter = (payload: ResetAppearanceRequest) => Promise<AppearanceResponse>;

export const APPEARANCE_QUERY_KEY = ["appearance"] as const;

export class AppearanceApiError extends ApiStatusError {
  constructor(status: number, message = "", code?: string) {
    super(status, message, code);
    this.name = "AppearanceApiError";
  }
}

function toAppearanceApiError(status: number, error: unknown): AppearanceApiError {
  if (typeof error === "object" && error !== null) {
    const body = error as { code?: unknown; message?: unknown };
    const message = typeof body.message === "string" ? body.message : "";
    const code = typeof body.code === "string" ? body.code : undefined;
    return new AppearanceApiError(status, message, code);
  }
  return new AppearanceApiError(status);
}

export async function loadAppearance(): Promise<AppearanceResponse | null> {
  // Public cacheable GET must not enforce Thi360-Principal comparison (AC-18, QC-3).
  const client = createPublicApiClient({ credentials: "include" });
  const { data, error, response } = await client.GET("/api/v1/appearance", {
    cache: "no-store",
  });
  if (response.status === 204) return null;
  if (!response.ok || !data) throw toAppearanceApiError(response.status, error);
  return { ...parseAppearanceConfig(data), version: data.version };
}

export async function saveAppearance(
  payload: UpdateAppearanceRequest,
): Promise<AppearanceResponse> {
  const client = createBrowserApiClient({ credentials: "include" });
  const { data, error, response } = await client.PUT("/api/v1/admin/appearance", {
    body: payload,
  });
  if (!response.ok || !data) throw toAppearanceApiError(response.status, error);
  return { ...parseAppearanceConfig(data), version: data.version };
}

export async function resetAppearance(
  payload: ResetAppearanceRequest,
): Promise<AppearanceResponse> {
  const client = createBrowserApiClient({ credentials: "include" });
  const { data, error, response } = await client.POST("/api/v1/admin/appearance/reset", {
    body: payload,
  });
  if (!response.ok || !data) throw toAppearanceApiError(response.status, error);
  return { ...parseAppearanceConfig(data), version: data.version };
}

export function applyAppearanceToDocument(config: AppearanceConfig): void {
  if (typeof document === "undefined") return;
  const root = document.documentElement;
  const themeCookie = readCookieValue(document.cookie, THEME_COOKIE_NAME);
  root.dataset.theme = resolveTheme(config.mode, themeCookie);
  let styleEl = document.getElementById(THEME_STYLE_ELEMENT_ID);
  if (!(styleEl instanceof HTMLStyleElement)) {
    styleEl = document.createElement("style");
    styleEl.id = THEME_STYLE_ELEMENT_ID;
    document.head.appendChild(styleEl);
  }
  styleEl.textContent = themeStyleTag(config);
}
