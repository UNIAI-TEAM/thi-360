"use client";

import {
  Card,
  cn,
  CUSTOM_PRESET_ID,
  DEFAULT_PRESET_ID,
  focusRing,
  FormField,
  Input,
  PALETTE_GROUPS,
  PRESET_PALETTES,
  resolveThemeTokens,
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger,
  type AppearanceWarning,
  type PaletteGroup,
  type PresetId,
  type PresetPalette,
  type ThemeMode,
} from "@thi360/ui";
import { AlertTriangle, Check, CheckCircle2 } from "lucide-react";
import { useTranslations } from "next-intl";
import type { RefObject } from "react";

export type PaletteTab = PaletteGroup | "all";
export const PALETTE_TABS = [...PALETTE_GROUPS, "all"] as const;

const PRESETS_BY_GROUP: Record<PaletteGroup, readonly PresetPalette[]> = {
  balanced: PRESET_PALETTES.filter((preset) => preset.group === "balanced"),
  harmonious: PRESET_PALETTES.filter((preset) => preset.group === "harmonious"),
  tonal: PRESET_PALETTES.filter((preset) => preset.group === "tonal"),
};

interface PaletteSelectorProps {
  activeTab: PaletteTab;
  draftMode: ThemeMode;
  selectedPresetId: PresetId | typeof CUSTOM_PRESET_ID;
  activePresetGroup: PaletteGroup | null;
  onTabChange: (tab: PaletteTab) => void;
  onSelectPreset: (presetId: PresetId) => void;
}

export function PaletteSelector({
  activeTab,
  draftMode,
  selectedPresetId,
  activePresetGroup,
  onTabChange,
  onSelectPreset,
}: PaletteSelectorProps) {
  const t = useTranslations("appearance");

  return (
    <Card padding="md" className="p-5" aria-labelledby="sec-palette">
      <div>
        <h2 id="sec-palette" className="text-title font-semibold text-text">
          {t("paletteSection")}
        </h2>
        <p className="mt-0.5 text-body text-text-muted">{t("paletteDescription")}</p>
      </div>

      <Tabs
        variant="content"
        value={activeTab}
        onValueChange={(value) => onTabChange(value as PaletteTab)}
      >
        <div className="mt-3.5 border-b border-border pb-1.5">
          <TabsList loop aria-labelledby="sec-palette">
            {PALETTE_TABS.map((tab) => {
              const isGroupTab = tab !== "all";
              const hasActivePreset = isGroupTab && activePresetGroup === tab;
              return (
                <TabsTrigger key={tab} value={tab} className="gap-1.5 px-3">
                  {hasActivePreset && (
                    <span
                      aria-hidden
                      data-active-preset-dot=""
                      className="size-1.75 shrink-0 rounded-full bg-primary-600"
                    />
                  )}
                  <span>{t(`groups.${tab}.tab`)}</span>
                  {isGroupTab && (
                    <span className="rounded-full bg-current/14 px-1.5 text-caption tabular-nums">
                      {PRESETS_BY_GROUP[tab].length}
                    </span>
                  )}
                </TabsTrigger>
              );
            })}
          </TabsList>
        </div>

        {PALETTE_TABS.map((tab) => (
          <TabsContent key={tab} value={tab} className="mt-0">
            <p className="mt-2.5 mb-3 rounded-sm bg-subtle px-3 py-2 text-field-label text-text-secondary">
              {t(`groups.${tab}.desc`)}
            </p>
            <div role="group" aria-labelledby="sec-palette">
              {tab === "all" ? (
                PALETTE_GROUPS.map((group, index) => (
                  <div key={group}>
                    <h3
                      className={cn(
                        "mb-2 text-overline font-bold tracking-overline uppercase text-text-muted",
                        index === 0 ? "mt-0.5" : "mt-3.5",
                      )}
                    >
                      {t(`groups.${group}.tab`)}
                    </h3>
                    <PresetGrid
                      presets={PRESETS_BY_GROUP[group]}
                      selectedPresetId={selectedPresetId}
                      draftMode={draftMode}
                      onSelectPreset={onSelectPreset}
                    />
                  </div>
                ))
              ) : (
                <PresetGrid
                  presets={PRESETS_BY_GROUP[tab]}
                  selectedPresetId={selectedPresetId}
                  draftMode={draftMode}
                  onSelectPreset={onSelectPreset}
                />
              )}
            </div>
          </TabsContent>
        ))}
      </Tabs>
    </Card>
  );
}

function PresetGrid({
  presets,
  selectedPresetId,
  draftMode,
  onSelectPreset,
}: {
  presets: readonly PresetPalette[];
  selectedPresetId: PresetId | typeof CUSTOM_PRESET_ID;
  draftMode: ThemeMode;
  onSelectPreset: (presetId: PresetId) => void;
}) {
  return (
    <div className="grid grid-cols-1 gap-2.5 min-[600px]:grid-cols-2 min-[1200px]:grid-cols-3">
      {presets.map((preset) => (
        <PresetCard
          key={preset.id}
          preset={preset}
          selected={selectedPresetId === preset.id}
          draftMode={draftMode}
          onSelect={onSelectPreset}
        />
      ))}
    </div>
  );
}

function PresetCard({
  preset,
  selected,
  draftMode,
  onSelect,
}: {
  preset: PresetPalette;
  selected: boolean;
  draftMode: ThemeMode;
  onSelect: (presetId: PresetId) => void;
}) {
  const t = useTranslations("appearance");
  const tokens = resolveThemeTokens({ presetId: preset.id }, draftMode);
  const isDefault = preset.id === DEFAULT_PRESET_ID;

  return (
    <button
      type="button"
      data-preset-id={preset.id}
      aria-pressed={selected}
      onClick={() => onSelect(preset.id)}
      className={cn(
        "flex min-h-24 flex-col justify-between gap-2.5 rounded-lg bg-surface text-left transition-colors duration-(--duration-fast) ease-(--ease-out)",
        focusRing,
        selected
          ? "border-2 border-primary-600 p-2.75"
          : "border border-border p-3 hover:border-border-strong",
      )}
    >
      <span className="flex w-full items-center justify-between gap-2">
        <AaSwatchPair
          primaryBg={tokens.primaryFill}
          primaryFg={tokens.onPrimary}
          accentBg={tokens.accent500}
          accentFg={tokens.onAccent}
        />
        {selected && <Check aria-hidden className="admin-check-pop size-4 shrink-0 text-primary-text" />}
      </span>
      <span className="block">
        <span className="flex flex-wrap items-center gap-1.5">
          <span className="text-body font-semibold text-text">{t(`presets.${preset.id}`)}</span>
          {isDefault && (
            <span className="rounded-full border border-current/25 bg-primary-50 px-1.5 py-0.5 text-caption font-semibold text-primary-text">
              {t("defaultBadge")}
            </span>
          )}
        </span>
        <span className="mt-0.5 block text-caption text-text-muted tabular-nums">
          {tokens.primaryFill} · {tokens.accent500}
        </span>
      </span>
    </button>
  );
}

interface CustomPaletteCardProps {
  isCustom: boolean;
  draftMode: ThemeMode;
  customPrimary: string;
  customAccent: string;
  pickerPrimary: string;
  pickerAccent: string;
  primaryValid: boolean;
  accentValid: boolean;
  showPrimaryError: boolean;
  showAccentError: boolean;
  warnings: readonly AppearanceWarning[];
  darkTextRatio: string;
  primaryInputRef: RefObject<HTMLInputElement | null>;
  accentInputRef: RefObject<HTMLInputElement | null>;
  onSelectCustom: () => void;
  onColorChange: (field: "primary" | "accent", rawValue: string) => void;
  onHexBlur: (field: "primary" | "accent") => void;
}

export function CustomPaletteCard({
  isCustom,
  draftMode,
  customPrimary,
  customAccent,
  pickerPrimary,
  pickerAccent,
  primaryValid,
  accentValid,
  showPrimaryError,
  showAccentError,
  warnings,
  darkTextRatio,
  primaryInputRef,
  accentInputRef,
  onSelectCustom,
  onColorChange,
  onHexBlur,
}: CustomPaletteCardProps) {
  const t = useTranslations("appearance");
  const customSwatchTokens = resolveThemeTokens(
    {
      presetId: CUSTOM_PRESET_ID,
      custom: { primary: pickerPrimary, accent: pickerAccent },
    },
    draftMode,
  );

  return (
    <Card padding="md" className="px-5 py-4" aria-labelledby="sec-custom">
      <button
        type="button"
        aria-pressed={isCustom}
        onClick={onSelectCustom}
        className={cn(
          "flex w-full items-center justify-between gap-2.5 rounded-lg bg-surface text-left transition-colors duration-(--duration-fast) ease-(--ease-out)",
          focusRing,
          isCustom
            ? "border-2 border-solid border-primary-600 px-3.75 py-3.25"
            : "border border-dashed border-border-strong px-4 py-3.5 hover:border-text-muted",
        )}
      >
        <span className="flex flex-wrap items-center gap-3.5">
          <AaSwatchPair
            primaryBg={customSwatchTokens.primaryFill}
            primaryFg={customSwatchTokens.onPrimary}
            accentBg={customSwatchTokens.accent500}
            accentFg={customSwatchTokens.onAccent}
          />
          <span className="block">
            <span id="sec-custom" className="block text-body font-semibold text-text">
              {t("customCardTitle")}
            </span>
            <span className="mt-0.5 block text-caption text-text-muted">
              {t("customCardDescription")}
            </span>
          </span>
        </span>
        {isCustom && <Check aria-hidden className="size-4 shrink-0 text-primary-text" />}
      </button>

      {isCustom && (
        <div className="mt-3 flex flex-col gap-3.5 rounded-lg border border-border bg-page p-4">
          <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
            <CustomColorField
              label={t("primaryLabel")}
              pickerAriaLabel={t("primaryPickerAria")}
              pickerValue={pickerPrimary.toLowerCase()}
              hexValue={customPrimary}
              hint={t("primaryHelper")}
              error={showPrimaryError ? t("primaryInvalid") : undefined}
              inputRef={primaryInputRef}
              onChange={(value) => onColorChange("primary", value)}
              onBlur={() => onHexBlur("primary")}
            />
            <CustomColorField
              label={t("accentLabel")}
              pickerAriaLabel={t("accentPickerAria")}
              pickerValue={pickerAccent.toLowerCase()}
              hexValue={customAccent}
              hint={t("accentHelper")}
              error={showAccentError ? t("accentInvalid") : undefined}
              inputRef={accentInputRef}
              onChange={(value) => onColorChange("accent", value)}
              onBlur={() => onHexBlur("accent")}
            />
          </div>

          <ul aria-live="polite" className="m-0 flex list-none flex-col gap-1.5 p-0 empty:hidden">
            {primaryValid &&
              accentValid &&
              (warnings.length > 0 ? (
                warnings.map((warning) => (
                  <li
                    key={`${warning.code}-${warning.target}`}
                    className="flex items-center gap-2 rounded-sm border border-border bg-warning-bg px-3 py-2 text-field-label text-warning"
                  >
                    <AlertTriangle aria-hidden className="size-4 shrink-0" />
                    <span>
                      {warning.code === "PRIMARY_USES_DARK_TEXT"
                        ? t("warnings.PRIMARY_USES_DARK_TEXT", { ratio: darkTextRatio })
                        : warning.code === "NEAR_DANGER_COLOR"
                          ? t(`warnings.NEAR_DANGER_COLOR_${warning.target}`)
                          : t(`warnings.${warning.code}`)}
                    </span>
                  </li>
                ))
              ) : (
                <li className="flex items-center gap-2 rounded-sm border border-border bg-success-bg px-3 py-2 text-field-label text-success">
                  <CheckCircle2 aria-hidden className="size-4 shrink-0" />
                  <span>{t("warningsOk")}</span>
                </li>
              ))}
          </ul>
        </div>
      )}
    </Card>
  );
}

function CustomColorField({
  label,
  pickerAriaLabel,
  pickerValue,
  hexValue,
  hint,
  error,
  inputRef,
  onChange,
  onBlur,
}: {
  label: string;
  pickerAriaLabel: string;
  pickerValue: string;
  hexValue: string;
  hint: string;
  error?: string;
  inputRef: RefObject<HTMLInputElement | null>;
  onChange: (value: string) => void;
  onBlur: () => void;
}) {
  return (
    <FormField label={label} error={error} hint={hint}>
      {(controlProps) => (
        <div className="flex gap-2">
          <input
            type="color"
            aria-label={pickerAriaLabel}
            value={pickerValue}
            onChange={(event) => onChange(event.target.value)}
            className={cn(
              "h-10 w-12 shrink-0 cursor-pointer rounded-md border border-border bg-surface p-1",
              focusRing,
            )}
          />
          <Input
            {...controlProps}
            ref={inputRef}
            value={hexValue}
            onChange={(event) => onChange(event.target.value)}
            onBlur={onBlur}
            maxLength={7}
            spellCheck={false}
            autoCapitalize="none"
            autoCorrect="off"
            className="uppercase tabular-nums"
          />
        </div>
      )}
    </FormField>
  );
}

function AaSwatchPair({
  primaryBg,
  primaryFg,
  accentBg,
  accentFg,
}: {
  primaryBg: string;
  primaryFg: string;
  accentBg: string;
  accentFg: string;
}) {
  return (
    <span aria-hidden className="inline-flex shrink-0 gap-1.5">
      <span
        className="flex h-8 w-11 items-center justify-center rounded-sm border border-border text-caption font-semibold [forced-color-adjust:none]"
        style={{ backgroundColor: primaryBg, color: primaryFg }}
      >
        Aa
      </span>
      <span
        className="flex h-8 w-11 items-center justify-center rounded-sm border border-border text-caption font-semibold [forced-color-adjust:none]"
        style={{ backgroundColor: accentBg, color: accentFg }}
      >
        Aa
      </span>
    </span>
  );
}
