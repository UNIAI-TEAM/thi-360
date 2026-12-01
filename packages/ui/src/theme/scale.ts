import { getContrastRatio, hexToRgb, pickOnColor, TEXT_CONTRAST_RATIO } from "./contrast";
import {
  type AppearancePalette,
  CUSTOM_PRESET_ID,
  type CustomPaletteColors,
  getPresetPalette,
  normalizeHexColor,
  type PresetPalette,
  type ThemeMode,
} from "./palettes";

export const SCALE_STEPS = [50, 100, 200, 300, 400, 500, 600, 700, 800, 900] as const;
export type ScaleStep = (typeof SCALE_STEPS)[number];
export type ColorScale = Record<ScaleStep, string>;

export interface OklchColor {
  L: number;
  C: number;
  H: number;
}

export interface OklabColor {
  L: number;
  a: number;
  b: number;
}

export interface DerivedTokens {
  mode: ThemeMode;
  scale: ColorScale;
  primary50: string;
  primary100: string;
  primary200: string;
  primary500: string;
  primary600: string;
  primary700: string;
  primary800: string;
  primary900: string;
  onPrimary: string;
  primaryText: string;
  primaryFill: string;
  primaryFillHover: string;
  primaryFillActive: string;
  link: string;
  accent500: string;
  accent700: string;
  onAccent: string;
  borderPrimary: string;
  heroTint: string;
  amber500: string;
  yellow400: string;
  gold400: string;
  text: string;
  textSecondary: string;
  textMuted: string;
  textPlaceholder: string;
  page: string;
  surface: string;
  subtle: string;
  tableHead: string;
  border: string;
  borderStrong: string;
  overlay: string;
  success: string;
  successBg: string;
  warning: string;
  warningBg: string;
  danger: string;
  dangerSolid: string;
  dangerSolidHover: string;
  dangerBg: string;
  info: string;
  infoBg: string;
  neutral: string;
  neutralBg: string;
  focusRing: string;
  shadowPrimary: string;
  heroStart: string;
  heroEnd: string;
  vars: Record<`--${string}`, string>;
}

const LIGHT_NEUTRAL_AND_STATUS = {
  amber500: "#f59e0b",
  yellow400: "#ffd836",
  gold400: "#fbbf24",
  text: "#11181c",
  textSecondary: "#3a3a42",
  textMuted: "#6b6b72",
  textPlaceholder: "#6b6b72",
  page: "#f7f8f9",
  surface: "#ffffff",
  subtle: "#f1f2f4",
  tableHead: "#fafafb",
  border: "#e8e8ec",
  borderStrong: "#d4d4d8",
  overlay: "rgb(17 24 28 / 0.5)",
  success: "#047857",
  successBg: "#ecfdf5",
  warning: "#b45309",
  warningBg: "#fffbeb",
  danger: "#b91c1c",
  dangerSolid: "#dc2626",
  dangerSolidHover: "#b91c1c",
  dangerBg: "#fef2f2",
  info: "#0e7490",
  infoBg: "#ecfeff",
  neutral: "#54545a",
  neutralBg: "#f1f2f4",
} as const;

const DARK_NEUTRAL_AND_STATUS = {
  amber500: "#f59e0b",
  yellow400: "#ffd836",
  gold400: "#fbbf24",
  text: "#e6eaed",
  textSecondary: "#c5ccd2",
  textMuted: "#a9b2ba",
  textPlaceholder: "#83909a",
  page: "#0f1418",
  surface: "#171d22",
  subtle: "#1e262c",
  tableHead: "#1a2126",
  border: "#2a3238",
  borderStrong: "#3a444c",
  overlay: "rgb(0 0 0 / 0.6)",
  success: "#34d399",
  successBg: "#0f2a21",
  warning: "#fbbf24",
  warningBg: "#2b2210",
  danger: "#f87171",
  dangerSolid: "#dc2626",
  dangerSolidHover: "#b91c1c",
  dangerBg: "#2e1517",
  info: "#22d3ee",
  infoBg: "#0f2a30",
  neutral: "#a9b2ba",
  neutralBg: "#1e262c",
} as const;

function rgbToHex(r: number, g: number, b: number): string {
  return (
    "#" +
    [r, g, b]
      .map((channel) =>
        Math.max(0, Math.min(255, Math.round(channel * 255)))
          .toString(16)
          .padStart(2, "0"),
      )
      .join("")
  );
}

function toLinear(c: number): number {
  return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

function toSrgb(c: number): number {
  return c <= 0.0031308 ? 12.92 * c : 1.055 * c ** (1 / 2.4) - 0.055;
}

export function hexToOklab(hex: string): OklabColor {
  const [r255, g255, b255] = hexToRgb(hex);
  const r = toLinear(r255 / 255);
  const g = toLinear(g255 / 255);
  const b = toLinear(b255 / 255);
  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
  return {
    L: 0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s,
    a: 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s,
    b: 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s,
  };
}

export function hexToOklch(hex: string): OklchColor {
  const { L, a, b } = hexToOklab(hex);
  return {
    L,
    C: Math.hypot(a, b),
    H: Math.atan2(b, a),
  };
}

/** Khoảng cách màu cảm nhận trong không gian OKLab (nhân 100 để tương đương thang CIE ΔE). */
export function deltaEOklab(hexA: string, hexB: string): number {
  const a = hexToOklab(hexA);
  const b = hexToOklab(hexB);
  return 100 * Math.hypot(a.L - b.L, a.a - b.a, a.b - b.b);
}

function oklchToLinearRgb(L: number, C: number, H: number): [number, number, number] {
  const a = C * Math.cos(H);
  const b = C * Math.sin(H);
  const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = L - 0.0894841775 * a - 1.291485548 * b;
  const l = l_ ** 3;
  const m = m_ ** 3;
  const s = s_ ** 3;
  return [
    +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
  ];
}

function inSrgbGamut([r, g, b]: [number, number, number]): boolean {
  return (
    r >= -1e-6 && r <= 1 + 1e-6 && g >= -1e-6 && g <= 1 + 1e-6 && b >= -1e-6 && b <= 1 + 1e-6
  );
}

export function oklchToHex(L: number, C: number, H: number): string {
  if (L <= 0) return "#000000";
  if (L >= 1) return "#ffffff";
  let rgb = oklchToLinearRgb(L, C, H);
  if (!inSrgbGamut(rgb)) {
    let lo = 0;
    let hi = C;
    for (let i = 0; i < 24; i++) {
      const mid = (lo + hi) / 2;
      if (inSrgbGamut(oklchToLinearRgb(L, mid, H))) lo = mid;
      else hi = mid;
    }
    rgb = oklchToLinearRgb(L, lo, H);
  }
  return rgbToHex(
    toSrgb(Math.max(0, Math.min(1, rgb[0]))),
    toSrgb(Math.max(0, Math.min(1, rgb[1]))),
    toSrgb(Math.max(0, Math.min(1, rgb[2]))),
  );
}

/**
 * Dải 50–900 của Tự tùy chỉnh, màu chọn ở bậc 600. Đúng `buildCustomScale` của tệp màn UNI-2966: màu ngoài gam sRGB
 * được kẹp từng kênh (không giảm sắc độ như `oklchToHex`), nên không dùng `oklchToHex` ở đây.
 */
export function buildScale(hex: string): ColorScale {
  const base = normalizeHexColor(hex);
  const { L, C, H } = hexToOklch(base);
  const toHex = (l: number, c: number): string => {
    const [r, g, b] = oklchToLinearRgb(l, c, H);
    const clamp = (v: number) => toSrgb(Math.max(0, Math.min(1, v)));
    return rgbToHex(clamp(r), clamp(g), clamp(b)).toUpperCase();
  };
  const Ltop = Math.max(0.978, L + (1 - L) * 0.92);
  const Lbot = Math.min(0.24, L * 0.6);

  return {
    50: toHex(L + (Ltop - L) * 0.95, C * 0.16),
    100: toHex(L + (Ltop - L) * 0.88, C * 0.32),
    200: toHex(L + (Ltop - L) * 0.76, C * 0.52),
    300: toHex(L + (Ltop - L) * 0.6, C * 0.72),
    400: toHex(L + (Ltop - L) * 0.42, C * 0.88),
    500: toHex(L + (Ltop - L) * 0.24, C),
    600: base,
    700: toHex(L - (L - Lbot) * 0.28, C * 0.95),
    800: toHex(L - (L - Lbot) * 0.58, C * 0.88),
    900: toHex(L - (L - Lbot) * 0.92, C * 0.78),
  };
}

function ensureReadableDarkOn(
  candidates: readonly string[],
  backgrounds: readonly string[],
): string {
  const fits = (fg: string) =>
    backgrounds.every((bg) => getContrastRatio(fg, bg) >= TEXT_CONTRAST_RATIO);
  for (const candidate of candidates) {
    if (fits(candidate)) return candidate;
  }
  const seed = candidates[candidates.length - 1] ?? "#11181c";
  const { L, C, H } = hexToOklch(seed);
  for (let l = L - 0.03; l >= 0; l -= 0.03) {
    const darker = oklchToHex(Math.max(0, l), C, H);
    if (fits(darker)) return darker;
  }
  return "#11181c";
}

function ensureReadableLightOn(
  candidates: readonly string[],
  backgrounds: readonly string[],
): string {
  const fits = (fg: string) =>
    backgrounds.every((bg) => getContrastRatio(fg, bg) >= TEXT_CONTRAST_RATIO);
  for (const candidate of candidates) {
    if (fits(candidate)) return candidate;
  }
  const seed = candidates[0] ?? "#e6eaed";
  const { L, C, H } = hexToOklch(seed);
  for (let l = L + 0.03; l <= 1; l += 0.03) {
    const lighter = oklchToHex(Math.min(1, l), C * Math.max(0.2, 1 - (l - L) * 0.5), H);
    if (fits(lighter)) return lighter;
  }
  return "#e6eaed";
}

const DARK_INK = "#11181C";

/** Bộ token mà tệp màn UNI-2966 định nghĩa (`resolveTokens`); mọi biến còn lại suy ra từ đây. */
interface DesignTokens {
  scale: ColorScale;
  pFill: string;
  pHover: string;
  onP: string;
  pText: string;
  p50: string;
  p600: string;
  p900: string;
  h1: string;
  h2: string;
  acc: string;
  onAcc: string;
}

function isReadableOnAll(fg: string, backgrounds: readonly string[]): boolean {
  return backgrounds.every((bg) => getContrastRatio(fg, bg) >= TEXT_CONTRAST_RATIO);
}

/**
 * Nền mà chữ màu chính (Sáng) phải đạt 4,5:1 khi chọn bậc 700/800/900. Thiết kế chỉ xét trắng và bậc 50; D-61 (người
 * yêu cầu chọn phương án a) xét thêm bậc 100, page, subtle vì chữ thật sự nằm trên các nền này: Lục bạc hà ra bậc 900
 * `#14532A`, Hồng mận ra bậc 800 `#A91F54`, 16 bộ còn lại giữ nguyên.
 */
const LIGHT_TEXT_BACKGROUNDS: readonly (ScaleStep | string)[] = [
  "#FFFFFF",
  50,
  100,
  LIGHT_NEUTRAL_AND_STATUS.page,
  LIGHT_NEUTRAL_AND_STATUS.subtle,
];

function lightTextBackgrounds(scale: ColorScale): string[] {
  return LIGHT_TEXT_BACKGROUNDS.map((bg) => (typeof bg === "number" ? scale[bg] : bg));
}

function presetDesignTokens(p: PresetPalette, mode: ThemeMode): DesignTokens {
  const s = p.scale;
  const lightFill = s[p.lightStep];
  const darkFill = s[p.darkStep];
  const lightTextStep =
    ([700, 800, 900] as const).find((st) =>
      isReadableOnAll(s[st], lightTextBackgrounds(s)),
    ) ?? 900;
  const lightBorderStep = ([600, 700, 800] as const).find((st) => getContrastRatio(s[st], "#FFFFFF") >= 3) ?? 700;
  const light = mode === "light";
  return {
    scale: s,
    pFill: light ? lightFill : darkFill,
    pHover: light ? s[stepAt(p.lightStep + 100)] : s[stepAt(p.darkStep - 100, 200)],
    onP: light ? "#FFFFFF" : DARK_INK,
    pText: light ? s[lightTextStep] : s[300],
    p50: light ? s[50] : p.darkPrimary50,
    p600: light ? s[lightBorderStep] : s[400],
    p900: light ? s[900] : s[200],
    h1: light ? s[stepAt(p.lightStep + 100)] : p.darkPrimary100,
    h2: light ? lightFill : p.darkPrimary200,
    acc: light ? p.accent.light.bg : p.accent.dark.bg,
    onAcc: light ? p.accent.light.fg : p.accent.dark.fg,
  };
}

/**
 * Tự tùy chỉnh theo `resolveTokens` của tệp màn, với dự phòng D-59: chỉ khi công thức thiết kế cho một cặp chữ trên
 * nền dưới 4,5:1 mới đổi. Chữ trên nền đặc dùng `pickOnColor` (trùng `pickOn` của thiết kế khi đạt, `#000000` khi
 * trắng và `#11181C` cùng không đạt). Tối: nút hoặc liên kết (trên `surface`) `scale[300]` không đạt thì `scale[200]`.
 */
function customDesignTokens({ primary, accent }: CustomPaletteColors, mode: ThemeMode): DesignTokens {
  const sc = buildScale(primary);
  const acc = normalizeHexColor(accent);
  const onAcc = pickOnColor(acc);
  if (mode === "light") {
    return {
      scale: sc,
      pFill: sc[700],
      pHover: sc[800],
      onP: pickOnColor(sc[700]),
      pText: isReadableOnAll(sc[800], lightTextBackgrounds(sc)) ? sc[800] : sc[900],
      p50: sc[50],
      p600: sc[600],
      p900: sc[900],
      h1: sc[800],
      h2: sc[600],
      acc,
      onAcc,
    };
  }
  const p50 = "#13202B";
  const h1 = "#162634";
  const { surface, page, subtle } = DARK_NEUTRAL_AND_STATUS;
  return {
    scale: sc,
    pFill: isReadableOnAll(DARK_INK, [sc[300]]) ? sc[300] : sc[200],
    pHover: sc[200],
    onP: DARK_INK,
    pText: isReadableOnAll(sc[300], [surface, page, subtle, p50, h1]) ? sc[300] : sc[200],
    p50,
    p600: sc[400],
    p900: sc[200],
    h1,
    h2: "#243D52",
    acc,
    onAcc,
  };
}

function stepAt(step: number, min: ScaleStep = 50): ScaleStep {
  return Math.max(min, Math.min(900, step)) as ScaleStep;
}

function toVarsRecord(tokens: Omit<DerivedTokens, "mode" | "scale" | "focusRing" | "heroStart" | "heroEnd" | "vars">): Record<`--${string}`, string> {
  return {
    "--color-primary-50": tokens.primary50,
    "--color-primary-100": tokens.primary100,
    "--color-primary-200": tokens.primary200,
    "--color-primary-500": tokens.primary500,
    "--color-primary-600": tokens.primary600,
    "--color-primary-700": tokens.primary700,
    "--color-primary-800": tokens.primary800,
    "--color-primary-900": tokens.primary900,
    "--color-on-primary": tokens.onPrimary,
    "--color-primary-text": tokens.primaryText,
    "--color-primary-fill": tokens.primaryFill,
    "--color-primary-fill-hover": tokens.primaryFillHover,
    "--color-primary-fill-active": tokens.primaryFillActive,
    "--color-link": tokens.link,
    "--color-accent-500": tokens.accent500,
    "--color-accent-700": tokens.accent700,
    "--color-on-accent": tokens.onAccent,
    "--color-amber-500": tokens.amber500,
    "--color-yellow-400": tokens.yellow400,
    "--color-gold-400": tokens.gold400,
    "--color-hero-tint": tokens.heroTint,
    "--color-text": tokens.text,
    "--color-text-secondary": tokens.textSecondary,
    "--color-text-muted": tokens.textMuted,
    "--color-text-placeholder": tokens.textPlaceholder,
    "--color-page": tokens.page,
    "--color-surface": tokens.surface,
    "--color-subtle": tokens.subtle,
    "--color-table-head": tokens.tableHead,
    "--color-border": tokens.border,
    "--color-border-strong": tokens.borderStrong,
    "--color-border-primary": tokens.borderPrimary,
    "--color-overlay": tokens.overlay,
    "--color-success": tokens.success,
    "--color-success-bg": tokens.successBg,
    "--color-warning": tokens.warning,
    "--color-warning-bg": tokens.warningBg,
    "--color-danger": tokens.danger,
    "--color-danger-solid": tokens.dangerSolid,
    "--color-danger-solid-hover": tokens.dangerSolidHover,
    "--color-danger-bg": tokens.dangerBg,
    "--color-info": tokens.info,
    "--color-info-bg": tokens.infoBg,
    "--color-neutral": tokens.neutral,
    "--color-neutral-bg": tokens.neutralBg,
    "--shadow-primary": tokens.shadowPrimary,
  };
}


/**
 * Toàn bộ token giao diện của một cấu hình (bộ có sẵn hoặc Tự tùy chỉnh) ở một chế độ. Phần tệp màn UNI-2966 định
 * nghĩa lấy nguyên giá trị thiết kế; phần còn lại suy ra từ dải màu (DESIGN.md mục bộ phối màu).
 */
export function resolveThemeTokens(palette: AppearancePalette, mode: ThemeMode): DerivedTokens {
  const d =
    palette.presetId === CUSTOM_PRESET_ID
      ? customDesignTokens(palette.custom, mode)
      : presetDesignTokens(getPresetPalette(palette.presetId), mode);
  const s = d.scale;
  const base600 = s[600];
  const { C, H } = hexToOklch(base600);
  const [pr, pg, pb] = hexToRgb(base600);
  const accentOklch = hexToOklch(d.acc);
  // Nút chính khi rê chuột, khi nhấn: theo thiết kế đi thêm một bậc từ fill (Sáng đậm dần, Tối sáng dần). Bậc đó
  // làm chữ trên nút dưới 4,5:1 (Tự tùy chỉnh Sáng có chữ tối) thì đi ngược chiều, về phía tương phản cao hơn (D-59).
  const steps = SCALE_STEPS.map((st) => s[st]);
  const fillIndex = steps.indexOf(d.pFill);
  const stepFrom = (offset: number) => steps[Math.max(0, Math.min(steps.length - 1, fillIndex + offset))]!;
  const direction = Math.sign(steps.indexOf(d.pHover) - fillIndex) || 1;
  const readableWithOnPrimary = (bg: string) => getContrastRatio(d.onP, bg) >= TEXT_CONTRAST_RATIO;
  const pressDirection = readableWithOnPrimary(d.pHover) ? direction : -direction;
  const pHover = pressDirection === direction ? d.pHover : stepFrom(pressDirection);
  const pressed = stepFrom(2 * pressDirection);
  const pActive = readableWithOnPrimary(pressed) ? pressed : pHover;

  const neutrals = mode === "light" ? LIGHT_NEUTRAL_AND_STATUS : DARK_NEUTRAL_AND_STATUS;
  const primary100 = mode === "light" ? s[100] : d.h1;
  const primary200 = mode === "light" ? s[200] : d.h2;

  const brand =
    mode === "light"
      ? {
          primary700: ensureReadableDarkOn([s[700], s[800], s[900]], [neutrals.surface, d.p50]),
          primary800: ensureReadableDarkOn([s[800], s[900]], [neutrals.surface, d.p50, primary200]),
          accent700: ensureReadableDarkOn(
            [oklchToHex(Math.min(0.55, accentOklch.L * 0.72), accentOklch.C * 0.92, accentOklch.H)],
            [neutrals.surface],
          ),
          borderPrimary: oklchToHex(0.93, C * 0.25, H),
          heroTint: oklchToHex(0.985, C * 0.12, H),
        }
      : {
          primary700: ensureReadableLightOn([s[300], s[200], s[100]], [neutrals.surface, d.p50]),
          primary800: ensureReadableLightOn([s[300], s[200], s[100]], [neutrals.surface, d.p50, primary200]),
          accent700: ensureReadableLightOn(
            [
              oklchToHex(Math.max(0.76, accentOklch.L), accentOklch.C * 0.85, accentOklch.H),
              oklchToHex(0.86, accentOklch.C * 0.65, accentOklch.H),
            ],
            [neutrals.surface],
          ),
          borderPrimary: oklchToHex(0.37, C * 0.45, H),
          heroTint: oklchToHex(0.18, C * 0.2, H),
        };

  const base = {
    ...neutrals,
    ...brand,
    primary50: d.p50,
    primary100,
    primary200,
    primary500: s[500],
    primary600: d.p600,
    primary900: d.p900,
    onPrimary: d.onP,
    primaryText: d.pText,
    primaryFill: d.pFill,
    primaryFillHover: pHover,
    primaryFillActive: pActive,
    link: d.pText,
    accent500: d.acc,
    onAccent: d.onAcc,
    shadowPrimary: `0 8px 20px rgb(${pr} ${pg} ${pb} / 0.25)`,
  };

  return {
    mode,
    scale: s,
    ...base,
    focusRing: `rgb(${pr} ${pg} ${pb} / 0.15)`,
    heroStart: d.h1,
    heroEnd: d.h2,
    vars: toVarsRecord(base),
  };
}
