import type { AppearancePalette, PresetId, ThemeMode } from "./palettes";
import { type DerivedTokens, resolveThemeTokens } from "./scale";

export interface MobilePalette {
  primaryFill: string;
  onPrimary: string;
  primaryText: string;
  primaryContainer: string;
  primaryContainerStrong: string;
  accent: string;
  onAccent: string;
  bgPage: string;
  bgSurface: string;
  bgSubtle: string;
  text: string;
  textSecondary: string;
  textMuted: string;
  border: string;
  borderStrong: string;
  dangerText: string;
  dangerBg: string;
}

export type Palette = MobilePalette;

export interface MobileAppearanceTokens {
  version: number;
  mode: ThemeMode;
  presetId: PresetId | "custom";
  light: MobilePalette;
  dark: MobilePalette;
}

export interface MobileAppearanceTokensInput {
  version: number;
  mode: ThemeMode;
  palette: AppearancePalette;
}

export function toMobilePalette(tokens: DerivedTokens): MobilePalette {
  const palette: MobilePalette = {
    primaryFill: tokens.primaryFill,
    onPrimary: tokens.onPrimary,
    primaryText: tokens.primaryText,
    primaryContainer: tokens.primary50,
    primaryContainerStrong: tokens.primary100,
    accent: tokens.accent500,
    onAccent: tokens.onAccent,
    bgPage: tokens.page,
    bgSurface: tokens.surface,
    bgSubtle: tokens.subtle,
    text: tokens.text,
    textSecondary: tokens.textSecondary,
    textMuted: tokens.textMuted,
    border: tokens.border,
    borderStrong: tokens.borderStrong,
    dangerText: tokens.danger,
    dangerBg: tokens.dangerBg,
  };
  // Hợp đồng app (`contracts/mobile/appearance`) dùng hex chữ thường; giữ nguyên định dạng cho app đang chạy.
  return Object.fromEntries(
    Object.entries(palette).map(([key, value]) => [key, value.toLowerCase()]),
  ) as unknown as MobilePalette;
}

export function buildMobileAppearanceTokens(
  input: MobileAppearanceTokensInput,
): MobileAppearanceTokens {
  return {
    version: input.version,
    mode: input.mode,
    presetId: input.palette.presetId,
    light: toMobilePalette(resolveThemeTokens(input.palette, "light")),
    dark: toMobilePalette(resolveThemeTokens(input.palette, "dark")),
  };
}
