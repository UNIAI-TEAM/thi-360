import { describe, expect, it } from "vitest";
import source from "./__fixtures__/palette-source.json";
import {
  type AppearancePalette,
  buildScale,
  type DerivedTokens,
  getContrastRatio,
  PRESET_PALETTES,
  resolveThemeTokens,
  type ThemeMode,
} from "./index";

/**
 * Oracle sinh bằng `reports/THEME/extract-palette-source.mjs` từ hai tệp thiết kế UNI-2966; `designScript` là nguyên
 * văn script của tệp màn, chạy ở đây để so đầu ra từng ký tự.
 */
interface DesignTokens {
  scale: Record<string, string>;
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
interface DesignApi {
  resolveTokens: (presetId: string, mode: ThemeMode, customPrimary: string, customAccent: string) => DesignTokens;
  buildCustomScale: (hex: string) => Record<string, string>;
}
const design = new Function(`${source.designScript}; return { resolveTokens, buildCustomScale };`)() as DesignApi;

const MODES: readonly ThemeMode[] = ["light", "dark"];
const SURFACES = { light: "#FFFFFF", dark: "#171D22" } as const;

function subset(t: DerivedTokens): Omit<DesignTokens, "scale"> {
  return {
    pFill: t.primaryFill,
    pHover: t.primaryFillHover,
    onP: t.onPrimary,
    pText: t.primaryText,
    p50: t.primary50,
    p600: t.primary600,
    p900: t.primary900,
    h1: t.heroStart,
    h2: t.heroEnd,
    acc: t.accent500,
    onAcc: t.onAccent,
  };
}

function withoutScale(tokens: DesignTokens): Omit<DesignTokens, "scale"> {
  const rest: Partial<DesignTokens> = { ...tokens };
  delete rest.scale;
  return rest as Omit<DesignTokens, "scale">;
}

const STATUS_VARS = [
  "--color-success",
  "--color-success-bg",
  "--color-warning",
  "--color-warning-bg",
  "--color-danger",
  "--color-danger-bg",
  "--color-danger-solid",
  "--color-danger-solid-hover",
  "--color-info",
  "--color-info-bg",
] as const;

describe("AC-1 · 18 bộ đúng thiết kế", () => {
  it("đúng thứ tự, mã, nhóm, tông, dải 50–900, bậc Sáng/Tối, primary-50/100/200 Tối và màu nhấn", () => {
    expect(PRESET_PALETTES).toHaveLength(18);
    expect(
      PRESET_PALETTES.map((p) => ({
        id: p.id,
        group: p.group,
        tone: p.tone,
        scale: p.scale,
        lightStep: p.lightStep,
        darkStep: p.darkStep,
        darkPrimary50: p.darkPrimary50,
        darkPrimary100: p.darkPrimary100,
        darkPrimary200: p.darkPrimary200,
        accent: p.accent,
      })),
    ).toEqual(
      source.presets.map((p) => ({
        id: p.id,
        group: p.group,
        tone: p.baseKey,
        scale: p.scale,
        lightStep: p.lightStep,
        darkStep: p.darkStep,
        darkPrimary50: p.darkPrimary50,
        darkPrimary100: p.darkPrimary100,
        darkPrimary200: p.darkPrimary200,
        accent: p.accent,
      })),
    );
    expect(source.defaultPresetId).toBe("ocean-balanced");
  });

  it.each(source.presets.flatMap((p) => MODES.map((mode) => [p.id, mode] as const)))(
    "%s · %s: token trùng từng ký tự với resolveTokens của tệp màn và màu chính, màu nhấn của oracle",
    (id, mode) => {
      const tokens = resolveThemeTokens({ presetId: id } as AppearancePalette, mode);
      const expected = design.resolveTokens(id, mode, "#386682", "#795832");
      const oracle = source.presets.find((p) => p.id === id)!;
      // Lệch có lý do ghi trong oracle (D-61): chỉ chữ màu chính Sáng của Lục bạc hà và Hồng mận.
      const adjustedText = mode === "light" ? oracle.adjusted.find((a) => a.field === "primaryText.light") : undefined;
      expect(expected.pText).toBe(adjustedText?.design ?? oracle.primaryText[mode]);
      expect(subset(tokens)).toEqual({ ...withoutScale(expected), pText: adjustedText?.value ?? expected.pText });
      expect(tokens.link).toBe(tokens.primaryText);
      expect(tokens.scale).toEqual(expected.scale);
      expect(tokens.primaryFill).toBe(oracle.primary[mode]);
      expect(tokens.onPrimary).toBe(oracle.onPrimary[mode]);
      expect({ bg: tokens.accent500, fg: tokens.onAccent }).toEqual(oracle.accent[mode]);
    },
  );
});

describe("D-61 · chữ màu chính Sáng đạt 4,5:1 trên mọi nền chữ nằm trên", () => {
  it("đúng 6 bộ Lục bạc hà và Hồng mận lệch, giá trị như oracle", () => {
    expect(source.presets.filter((p) => p.adjusted.length > 0).map((p) => p.id).sort()).toEqual(
      ["mint-balanced", "mint-harmonious", "mint-tonal", "rose-balanced", "rose-harmonious", "rose-tonal"],
    );
  });

  it.each(source.presets.map((p) => p.id))("%s: primary-text Sáng trên trắng, bậc 50, bậc 100, page, subtle", (id) => {
    const t = resolveThemeTokens({ presetId: id } as AppearancePalette, "light");
    for (const bg of ["#FFFFFF", t.scale[50], t.scale[100], t.page, t.subtle]) {
      expect(getContrastRatio(t.primaryText, bg), `${id} trên ${bg}`).toBeGreaterThanOrEqual(4.5);
    }
  });
});

describe("AC-3 · tương phản 18 bộ, Sáng và Tối", () => {
  it.each(source.presets.flatMap((p) => MODES.map((mode) => [p.id, mode] as const)))(
    "%s · %s: chữ trên nút chính, chữ trên nút nhấn, liên kết trên nền >= 4,5:1 và >= tỉ lệ ghi trong thiết kế",
    (id, mode) => {
      const t = resolveThemeTokens({ presetId: id } as AppearancePalette, mode);
      expect(getContrastRatio(t.onPrimary, t.primaryFill)).toBeGreaterThanOrEqual(4.5);
      expect(getContrastRatio(t.onAccent, t.accent500)).toBeGreaterThanOrEqual(4.5);
      expect(t.surface.toUpperCase()).toBe(SURFACES[mode]);
      expect(getContrastRatio(t.link, SURFACES[mode])).toBeGreaterThanOrEqual(4.5);
      const oracle = source.presets.find((p) => p.id === id)!;
      const stated = mode === "light" ? oracle.ratioStated.accentLight : oracle.ratioStated.accentDark;
      expect(Math.round(getContrastRatio(t.onAccent, t.accent500) * 10) / 10).toBeGreaterThanOrEqual(stated);
    },
  );
});

describe("AC-4 · nhãn trạng thái giữ nguyên màu", () => {
  it.each(MODES)("biến trạng thái giống nhau ở 18 bộ và Tự tùy chỉnh (%s)", (mode) => {
    const palettes: AppearancePalette[] = [
      ...PRESET_PALETTES.map((p) => ({ presetId: p.id })),
      { presetId: "custom", custom: { primary: "#DC2626", accent: "#047857" } },
    ];
    const statusOf = (palette: AppearancePalette) => {
      const vars = resolveThemeTokens(palette, mode).vars;
      return STATUS_VARS.map((name) => vars[name]);
    };
    const reference = statusOf(palettes[0]!);
    expect(reference.every((v) => typeof v === "string")).toBe(true);
    for (const palette of palettes) expect(statusOf(palette), palette.presetId).toEqual(reference);
  });
});

describe("Tự tùy chỉnh · lưới 4096 màu (D-59)", () => {
  const hex = (n: number) => n.toString(16).padStart(2, "0");
  const grid: string[] = [];
  for (let r = 0; r < 256; r += 17)
    for (let g = 0; g < 256; g += 17)
      for (let b = 0; b < 256; b += 17) grid.push(`#${hex(r)}${hex(g)}${hex(b)}`.toUpperCase());

  const readable = (fg: string, bg: string) => getContrastRatio(fg, bg) >= 4.5;

  it("dải màu trùng buildCustomScale của thiết kế ở mọi màu", () => {
    for (const color of grid) expect(buildScale(color), color).toEqual(design.buildCustomScale(color));
  });

  it("0 cặp dưới 4,5:1; màu thiết kế đã đạt thì đầu ra trùng thiết kế; số màu rẽ dự phòng đúng như đã báo", () => {
    const fallback = { lightOnPrimary: 0, lightHover: 0, darkFill: 0, lightText: 0, darkText: 0, lightOnAccent: 0, darkOnAccent: 0 };
    for (const color of grid) {
      for (const mode of MODES) {
        const t = resolveThemeTokens({ presetId: "custom", custom: { primary: color, accent: color } }, mode);
        const d = design.resolveTokens("custom", mode, color, color);
        const surface = SURFACES[mode];

        for (const fill of [t.primaryFill, t.primaryFillHover, t.primaryFillActive]) {
          expect(getContrastRatio(t.onPrimary, fill), `${color} ${mode} chữ trên nút chính ${fill}`).toBeGreaterThanOrEqual(4.5);
        }
        expect(getContrastRatio(t.onAccent, t.accent500), `${color} ${mode} chữ trên nút nhấn`).toBeGreaterThanOrEqual(4.5);
        expect(getContrastRatio(t.link, surface), `${color} ${mode} liên kết`).toBeGreaterThanOrEqual(4.5);

        if (readable(d.onP, d.pFill)) {
          expect({ pFill: t.primaryFill, onP: t.onPrimary }, color).toEqual({ pFill: d.pFill, onP: d.onP });
          if (readable(d.onP, d.pHover)) expect(t.primaryFillHover, color).toBe(d.pHover);
          else if (mode === "light") fallback.lightHover++;
        } else if (mode === "light") fallback.lightOnPrimary++;
        else fallback.darkFill++;

        if (readable(d.onAcc, d.acc)) expect(t.onAccent, color).toBe(d.onAcc);
        else fallback[mode === "light" ? "lightOnAccent" : "darkOnAccent"]++;

        const textBackgrounds = [surface, t.page, t.subtle, t.primary50, t.primary100];
        for (const bg of textBackgrounds) {
          expect(getContrastRatio(t.primaryText, bg), `${color} ${mode} chữ màu chính trên ${bg}`).toBeGreaterThanOrEqual(4.5);
        }
        if (textBackgrounds.every((bg) => readable(d.pText, bg))) expect(t.primaryText, color).toBe(d.pText);
        else fallback[mode === "light" ? "lightText" : "darkText"]++;

        expect(
          { p50: t.primary50, p600: t.primary600, p900: t.primary900, h1: t.heroStart, h2: t.heroEnd, acc: t.accent500 },
          color,
        ).toEqual({ p50: d.p50, p600: d.p600, p900: d.p900, h1: d.h1, h2: d.h2, acc: d.acc });
      }
    }
    // Số màu rẽ dự phòng trên lưới, đã báo Orchestrator (q2-custom-dark-check.md, D-59): Tối nút và liên kết ở #000000,
    // chữ trên nút nhấn 238 mỗi chế độ, chữ trên nút chính Sáng 264, nút chính rê chuột Sáng có chữ tối 1357.
    expect(fallback).toEqual({
      lightOnPrimary: 264,
      lightHover: 1357,
      darkFill: 1,
      lightText: 186,
      darkText: 5,
      lightOnAccent: 238,
      darkOnAccent: 238,
    });
  });
});
