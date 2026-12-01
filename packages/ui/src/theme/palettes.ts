import type { ColorScale, ScaleStep } from "./scale";

export type ThemeMode = "light" | "dark";

export const PALETTE_GROUPS = ["balanced", "harmonious", "tonal"] as const;
export type PaletteGroup = (typeof PALETTE_GROUPS)[number];

export const BASE_TONES = ["ocean", "navy", "mint", "rose", "lavender", "amber"] as const;
export type BaseTone = (typeof BASE_TONES)[number];

export type PresetId = `${BaseTone}-${PaletteGroup}`;

export interface ToneScale {
  readonly scale: ColorScale;
  readonly lightStep: ScaleStep;
  readonly darkStep: ScaleStep;
  readonly darkPrimary50: string;
  readonly darkPrimary100: string;
  readonly darkPrimary200: string;
}

export interface AccentPair {
  readonly bg: string;
  readonly fg: string;
}

export interface PresetPalette extends ToneScale {
  readonly id: PresetId;
  readonly group: PaletteGroup;
  readonly tone: BaseTone;
  readonly accent: { readonly light: AccentPair; readonly dark: AccentPair };
}

// Giá trị lấy nguyên từ hai tệp thiết kế UNI-2966 (oracle `__fixtures__/palette-source.json`), thứ tự theo tệp màn.
const TONES = {
  ocean: {
    scale: { 50: "#EAF5FF", 100: "#CDE9FF", 200: "#A7D5F5", 300: "#8CB9D8", 400: "#6E9BB9", 500: "#527F9C", 600: "#386682", 700: "#1F506B", 800: "#003B55", 900: "#00293C" },
    lightStep: 700,
    darkStep: 300,
    darkPrimary50: "#00293C",
    darkPrimary100: "#00344C",
    darkPrimary200: "#00405B",
  },
  navy: {
    scale: { 50: "#F1F3FF", 100: "#DCE5FF", 200: "#B6CCFF", 300: "#92B0F1", 400: "#7290CF", 500: "#5371AE", 600: "#34548E", 700: "#133870", 800: "#00285D", 900: "#001C45" },
    lightStep: 700,
    darkStep: 300,
    darkPrimary50: "#002454",
    darkPrimary100: "#002E69",
    darkPrimary200: "#00397E",
  },
  mint: {
    scale: { 50: "#E6FFF1", 100: "#CFFEE0", 200: "#A7FAD2", 300: "#B6F7D4", 400: "#86EFAC", 500: "#4DE880", 600: "#22C55E", 700: "#16A34A", 800: "#15803D", 900: "#14532A" },
    lightStep: 800,
    darkStep: 400,
    darkPrimary50: "#002D0F",
    darkPrimary100: "#003915",
    darkPrimary200: "#00461B",
  },
  rose: {
    scale: { 50: "#FEF2F6", 100: "#FDE1EC", 200: "#FCCADC", 300: "#F9A8C4", 400: "#F482A9", 500: "#EC5E94", 600: "#DC3D7C", 700: "#C92866", 800: "#A91F54", 900: "#86193F" },
    lightStep: 700,
    darkStep: 400,
    darkPrimary50: "#510026",
    darkPrimary100: "#650030",
    darkPrimary200: "#79003B",
  },
  lavender: {
    scale: { 50: "#F6F3FF", 100: "#EDE6FF", 200: "#E0D4FF", 300: "#D8C8FF", 400: "#C7B4FA", 500: "#B496F5", 600: "#9F7BEF", 700: "#875FE6", 800: "#6D43DE", 900: "#5327CC" },
    lightStep: 800,
    darkStep: 400,
    darkPrimary50: "#300074",
    darkPrimary100: "#3C0B88",
    darkPrimary200: "#481E93",
  },
  amber: {
    scale: { 50: "#FFF9EB", 100: "#FFF1D6", 200: "#FFE7B8", 300: "#FFD28A", 400: "#FFC464", 500: "#FFB340", 600: "#F59E2B", 700: "#E6891D", 800: "#C97415", 900: "#9B5A0E" },
    lightStep: 900,
    darkStep: 400,
    darkPrimary50: "#3A2000",
    darkPrimary100: "#482900",
    darkPrimary200: "#573300",
  },
} as const satisfies Record<BaseTone, ToneScale>;

const PRESET_ACCENTS = [
  ["ocean", "balanced", { light: { bg: "#7B5734", fg: "#FFFFFF" }, dark: { bg: "#EEBD92", fg: "#472A0A" } }],
  ["navy", "balanced", { light: { bg: "#775930", fg: "#FFFFFF" }, dark: { bg: "#E7C08E", fg: "#432C06" } }],
  ["mint", "balanced", { light: { bg: "#82524B", fg: "#FFFFFF" }, dark: { bg: "#F5B8AF", fg: "#4C2520" } }],
  ["rose", "balanced", { light: { bg: "#496547", fg: "#FFFFFF" }, dark: { bg: "#B0CFAA", fg: "#1C361C" } }],
  ["lavender", "balanced", { light: { bg: "#6A5E2F", fg: "#FFFFFF" }, dark: { bg: "#D7C68D", fg: "#3A3005" } }],
  ["amber", "balanced", { light: { bg: "#3F6375", fg: "#FFFFFF" }, dark: { bg: "#A7CCE0", fg: "#0A3445" } }],
  ["ocean", "harmonious", { light: { bg: "#62597C", fg: "#FFFFFF" }, dark: { bg: "#CCC1E9", fg: "#342B4B" } }],
  ["navy", "harmonious", { light: { bg: "#715574", fg: "#FFFFFF" }, dark: { bg: "#DEBCDF", fg: "#402843" } }],
  ["mint", "harmonious", { light: { bg: "#39656D", fg: "#FFFFFF" }, dark: { bg: "#A1CED7", fg: "#00363D" } }],
  ["rose", "harmonious", { light: { bg: "#7C5734", fg: "#FFFFFF" }, dark: { bg: "#EEBD93", fg: "#47290B" } }],
  ["lavender", "harmonious", { light: { bg: "#7E525F", fg: "#FFFFFF" }, dark: { bg: "#F0B8C6", fg: "#4A2531" } }],
  ["amber", "harmonious", { light: { bg: "#56633B", fg: "#FFFFFF" }, dark: { bg: "#BDCC9C", fg: "#293411" } }],
  ["ocean", "tonal", { light: { bg: "#D2E5F5", fg: "#0B1D29" }, dark: { bg: "#374955", fg: "#D2E5F5" } }],
  ["navy", "tonal", { light: { bg: "#DBE2F9", fg: "#141B2C" }, dark: { bg: "#3F4759", fg: "#DBE2F9" } }],
  ["mint", "tonal", { light: { bg: "#D4E8D1", fg: "#0F1F11" }, dark: { bg: "#394B3A", fg: "#D4E8D1" } }],
  ["rose", "tonal", { light: { bg: "#FFD9E1", fg: "#2B151B" }, dark: { bg: "#5B3F46", fg: "#FFD9E1" } }],
  ["lavender", "tonal", { light: { bg: "#E9DEF8", fg: "#1E192B" }, dark: { bg: "#4A4358", fg: "#E9DEF8" } }],
  ["amber", "tonal", { light: { bg: "#FEDDBD", fg: "#281805" }, dark: { bg: "#58432C", fg: "#FEDDBD" } }],
] as const;

export const PRESET_PALETTES: readonly PresetPalette[] = PRESET_ACCENTS.map(([tone, group, accent]) => ({
  id: `${tone}-${group}`,
  group,
  tone,
  ...TONES[tone],
  accent,
}));

export const DEFAULT_PRESET_ID: PresetId = "ocean-balanced";
export const CUSTOM_PRESET_ID = "custom";

export const HEX_COLOR_PATTERN = /^#[0-9A-Fa-f]{6}$/;

export interface CustomPaletteColors {
  primary: string;
  accent: string;
}

/** Màu khởi tạo của Tự tùy chỉnh khi chưa từng lưu (tệp màn: `customPrimary`, `customAccent`). */
export const DEFAULT_CUSTOM_COLORS: CustomPaletteColors = { primary: "#386682", accent: "#795832" };

export type AppearancePalette =
  | { presetId: PresetId; custom?: CustomPaletteColors }
  | { presetId: typeof CUSTOM_PRESET_ID; custom: CustomPaletteColors };

export interface AppearanceConfig {
  palette: AppearancePalette;
  mode: ThemeMode;
  version?: number;
}

export const DEFAULT_APPEARANCE_CONFIG: AppearanceConfig = {
  palette: { presetId: DEFAULT_PRESET_ID },
  mode: "light",
  version: 0,
};

export function isValidHexColor(value: string): boolean {
  return HEX_COLOR_PATTERN.test(value.trim());
}

export function normalizeHexColor(value: string): string {
  return value.trim().toUpperCase();
}

export function findPresetPalette(id: string): PresetPalette | undefined {
  return PRESET_PALETTES.find((preset) => preset.id === id);
}

export function getPresetPalette(id: PresetId): PresetPalette {
  const preset = findPresetPalette(id);
  if (!preset) throw new Error(`Unknown preset palette: ${id}`);
  return preset;
}

function parseCustomColors(raw: unknown): CustomPaletteColors | undefined {
  if (typeof raw !== "object" || raw === null) return undefined;
  const { primary, accent } = raw as { primary?: unknown; accent?: unknown };
  if (typeof primary !== "string" || typeof accent !== "string") return undefined;
  if (!isValidHexColor(primary) || !isValidHexColor(accent)) return undefined;
  return { primary: normalizeHexColor(primary), accent: normalizeHexColor(accent) };
}

/** Đọc cấu hình từ `GET /api/v1/appearance`; mã bộ lạ hoặc `custom` thiếu màu rơi về bộ mặc định. */
export function parseAppearanceConfig(raw: unknown): AppearanceConfig {
  if (typeof raw !== "object" || raw === null) return DEFAULT_APPEARANCE_CONFIG;
  const candidate = raw as { mode?: unknown; version?: unknown; palette?: unknown };
  const mode: ThemeMode = candidate.mode === "dark" ? "dark" : "light";
  const version =
    typeof candidate.version === "number" && Number.isFinite(candidate.version)
      ? { version: candidate.version }
      : {};
  const paletteObj =
    typeof candidate.palette === "object" && candidate.palette !== null
      ? (candidate.palette as { presetId?: unknown; custom?: unknown })
      : {};
  const custom = parseCustomColors(paletteObj.custom);

  if (paletteObj.presetId === CUSTOM_PRESET_ID && custom) {
    return { palette: { presetId: CUSTOM_PRESET_ID, custom }, mode, ...version };
  }
  const preset =
    (typeof paletteObj.presetId === "string" ? findPresetPalette(paletteObj.presetId) : undefined) ??
    getPresetPalette(DEFAULT_PRESET_ID);
  return { palette: { presetId: preset.id, ...(custom ? { custom } : {}) }, mode, ...version };
}
