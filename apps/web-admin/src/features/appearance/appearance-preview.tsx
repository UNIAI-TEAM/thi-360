"use client";

import {
  Button,
  Card,
  getContrastRatio,
  Input,
  pickOnColor,
  SCALE_STEPS,
  StatusChip,
  WHITE_COLOR,
  type DerivedTokens,
  type ThemeMode,
} from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import type { CSSProperties } from "react";

interface AppearancePreviewProps {
  paletteLabel: string;
  mode: ThemeMode;
  tokens: DerivedTokens;
}

export function AppearancePreview({ paletteLabel, mode, tokens }: AppearancePreviewProps) {
  const t = useTranslations("appearance");
  const format = useFormatter();

  const formatRatio = (ratio: number) =>
    `${format.number(Math.round(ratio * 10) / 10, { maximumFractionDigits: 1 })}:1`;

  const onPrimaryRatio = formatRatio(getContrastRatio(tokens.onPrimary, tokens.primaryFill));
  const onAccentRatio = formatRatio(getContrastRatio(tokens.onAccent, tokens.accent500));
  const linkRatio = formatRatio(getContrastRatio(tokens.link, tokens.surface));

  const onPrimaryTone =
    tokens.onPrimary.toLowerCase() === WHITE_COLOR ? t("whiteText") : t("darkText");
  const onAccentTone =
    tokens.onAccent.toLowerCase() === WHITE_COLOR ? t("whiteText") : t("darkText");

  const previewStyle = {
    ...tokens.vars,
    "--preview-hero-start": tokens.heroStart,
    "--preview-hero-end": tokens.heroEnd,
  } as CSSProperties;

  return (
    <aside className="min-w-0 flex-[2_1_360px]">
      <Card
        padding="md"
        aria-labelledby="sec-preview"
        className="flex flex-col gap-3.5 p-5"
      >
        <div>
          <h2 id="sec-preview" className="text-title font-semibold text-text">
            {t("previewTitle")}
          </h2>
          <p className="mt-0.5 text-body text-text-muted">
            {t("previewSubtitle", {
              palette: paletteLabel,
              mode: mode === "dark" ? t("modeDark") : t("modeLight"),
            })}
          </p>
        </div>

        <div>
          <div className="mb-1.5 text-caption text-text-muted">{t("previewScaleLabel")}</div>
          <div
            data-testid="preview-scale"
            className="grid grid-cols-10 overflow-hidden rounded-md border border-border"
          >
            {SCALE_STEPS.map((step) => {
              const bg = tokens.scale[step];
              const fg = pickOnColor(bg);
              return (
                <div
                  key={step}
                  data-scale-step={step}
                  className="flex h-11 items-end justify-center pb-1 text-caption font-semibold tabular-nums transition-[background-color,color] duration-(--duration-fast) ease-(--ease-out) [forced-color-adjust:none]"
                  style={{ backgroundColor: bg, color: fg }}
                >
                  {step}
                </div>
              );
            })}
          </div>
        </div>

        {/* `inert` và `aria-hidden` loại toàn bộ vùng minh họa khỏi thứ tự Tab và cây truy cập. */}
        <div
          data-testid="appearance-preview"
          data-theme={mode}
          style={previewStyle}
          inert
          aria-hidden
          className="flex flex-col gap-3 rounded-lg border border-border bg-page p-4 text-text transition-[background-color,color,border-color] duration-(--duration-fast) ease-(--ease-out) [&_*:not(svg):not(path)]:transition-[background-color,color,border-color] [&_*:not(svg):not(path)]:duration-(--duration-fast) [&_*:not(svg):not(path)]:ease-(--ease-out)"
        >
          <div className="flex items-center gap-2.5">
            <div className="flex size-9 items-center justify-center rounded-md bg-primary-fill text-field-label font-bold text-on-primary">
              {t("previewLogoMark")}
            </div>
            <strong className="font-bold text-text">{t("previewBrand")}</strong>
          </div>

          <div className="flex flex-col gap-3 rounded-lg border border-border bg-surface p-4">
            <div className="text-h3 font-bold text-primary-900">{t("previewHeading")}</div>
            <p className="m-0 text-body text-text-muted">
              {t("previewMuted")}{" "}
              <span className="font-semibold text-primary-text underline">{t("previewLink")}</span>
            </p>

            <div className="flex flex-wrap gap-2">
              <Button type="button" tabIndex={-1}>
                {t("previewPrimaryButton")}
              </Button>
              <Button type="button" variant="secondary" tabIndex={-1}>
                {t("previewSecondaryButton")}
              </Button>
              <Button type="button" variant="exam" tabIndex={-1}>
                {t("previewAccentButton")}
              </Button>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <span className="inline-flex h-9.5 items-center rounded-sm bg-primary-50 px-3 text-label font-semibold text-primary-text">
                {t("previewNavItem")}
              </span>
              <StatusChip tone="success">{t("previewActiveChip")}</StatusChip>
              <StatusChip tone="danger">{t("previewDangerChip")}</StatusChip>
            </div>

            <Input
              readOnly
              tabIndex={-1}
              value={t("previewInputValue")}
              aria-label={t("previewInputValue")}
              className="border-primary-600 ring-3 ring-primary-600/18"
            />
          </div>

          <div className="overflow-hidden rounded-lg border border-border bg-surface">
            <div
              className="flex min-h-11.5 items-center justify-between gap-2 px-3 py-2"
              style={{
                background:
                  "radial-gradient(80% 140% at 92% 15%, color-mix(in oklab, var(--color-accent-500) 35%, transparent), transparent 70%), linear-gradient(115deg, var(--preview-hero-start), var(--preview-hero-end))",
              }}
            >
              <span className="text-caption font-bold tracking-wide uppercase text-on-danger">
                {t("studentCardLabel")}
              </span>
              <span
                className="shrink-0 rounded-full border border-on-danger bg-yellow-400 px-2 py-0.5 text-caption font-extrabold tabular-nums"
                style={{ color: pickOnColor(tokens.yellow400) }}
              >
                {t("studentDiscountBadge")}
              </span>
            </div>
            <div className="flex flex-col gap-2 p-3">
              <div className="text-field-label font-bold text-text">{t("studentExamTitle")}</div>
              <div className="flex flex-wrap gap-2">
                <Button type="button" size="sm" tabIndex={-1} className="flex-1 px-2.5 text-caption">
                  {t("studentBuyBtn")}
                </Button>
                <Button
                  type="button"
                  variant="exam"
                  size="sm"
                  tabIndex={-1}
                  className="flex-1 px-2.5 text-caption"
                >
                  {t("studentStartBtn")}
                </Button>
              </div>
            </div>
          </div>
        </div>

        <dl className="m-0 grid grid-cols-[auto_1fr] gap-x-3 gap-y-1.5 text-field-label">
          <dt className="text-text-muted">{t("contrastOnPrimaryLabel")}</dt>
          <dd className="m-0 font-medium text-text tabular-nums">
            {t("contrastValue", { tone: onPrimaryTone, ratio: onPrimaryRatio })}
          </dd>
          <dt className="text-text-muted">{t("contrastOnAccentLabel")}</dt>
          <dd className="m-0 font-medium text-text tabular-nums">
            {t("contrastValue", { tone: onAccentTone, ratio: onAccentRatio })}
          </dd>
          <dt className="text-text-muted">{t("contrastLinkLabel")}</dt>
          <dd className="m-0 font-medium text-text tabular-nums">{linkRatio}</dd>
        </dl>

        <p className="m-0 text-caption text-text-muted">{t("previewFootnote")}</p>
      </Card>
    </aside>
  );
}
