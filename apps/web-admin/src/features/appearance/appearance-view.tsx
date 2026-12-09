"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  checkPaletteWarnings,
  cn,
  ConfirmDialog,
  CUSTOM_PRESET_ID,
  DEFAULT_CUSTOM_COLORS,
  DEFAULT_PRESET_ID,
  EmptyState,
  findPresetPalette,
  getContrastRatio,
  isValidHexColor,
  normalizeHexColor,
  notify,
  PageHeader,
  resolveThemeTokens,
  Skeleton,
  type AppearancePalette,
  type CustomPaletteColors,
  type PresetId,
  type ThemeMode,
} from "@thi360/ui";
import { SlidersVertical, TriangleAlert } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { type FormEvent, useEffect, useId, useMemo, useRef, useState } from "react";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { getErrorStatus } from "@/lib/api/query-client";
import { revalidateAppearance } from "./actions";
import {
  APPEARANCE_QUERY_KEY,
  AppearanceApiError,
  applyAppearanceToDocument,
  loadAppearance as defaultLoadAppearance,
  resetAppearance as defaultResetAppearance,
  saveAppearance as defaultSaveAppearance,
  type AppearanceLoader,
  type AppearanceResetter,
  type AppearanceResponse,
  type AppearanceSaver,
} from "./api";
import { AppearancePreview } from "./appearance-preview";
import { CustomPaletteCard, PaletteSelector, type PaletteTab } from "./palette-selector";

const MODE_OPTIONS = ["light", "dark"] as const satisfies readonly ThemeMode[];
const ERROR_CODE_KEYS = {
  INTERNAL_ERROR: "INTERNAL_ERROR",
  RATE_LIMITED: "RATE_LIMITED",
  VALIDATION_FAILED: "VALIDATION_FAILED",
  VERSION_CONFLICT: "VERSION_CONFLICT",
} as const;

export interface AppearanceViewProps {
  loadAppearance?: AppearanceLoader;
  saveAppearance?: AppearanceSaver;
  resetAppearance?: AppearanceResetter;
}

interface AppearanceDraft {
  mode: ThemeMode;
  presetId: PresetId | typeof CUSTOM_PRESET_ID;
  customPrimary: string;
  customAccent: string;
  hasCustomColors: boolean;
}

function draftFromServer(server: AppearanceResponse): AppearanceDraft {
  const custom = server.palette.custom;
  const preset = findPresetPalette(server.palette.presetId);
  const presetId =
    server.palette.presetId === CUSTOM_PRESET_ID && custom
      ? CUSTOM_PRESET_ID
      : (preset?.id ?? DEFAULT_PRESET_ID);

  return {
    mode: server.mode,
    presetId,
    customPrimary: (custom?.primary ?? DEFAULT_CUSTOM_COLORS.primary).toUpperCase(),
    customAccent: (custom?.accent ?? DEFAULT_CUSTOM_COLORS.accent).toUpperCase(),
    hasCustomColors: Boolean(custom),
  };
}

function buildPalettePayload(draft: AppearanceDraft): AppearancePalette {
  const customValid =
    isValidHexColor(draft.customPrimary) && isValidHexColor(draft.customAccent);
  const custom: CustomPaletteColors | undefined =
    draft.hasCustomColors && customValid
      ? {
          primary: normalizeHexColor(draft.customPrimary),
          accent: normalizeHexColor(draft.customAccent),
        }
      : undefined;

  if (draft.presetId === CUSTOM_PRESET_ID) {
    return {
      presetId: CUSTOM_PRESET_ID,
      custom: {
        primary: normalizeHexColor(draft.customPrimary),
        accent: normalizeHexColor(draft.customAccent),
      },
    };
  }

  return {
    presetId: draft.presetId,
    ...(custom ? { custom } : {}),
  };
}

export function AppearanceView({
  loadAppearance = defaultLoadAppearance,
  saveAppearance = defaultSaveAppearance,
  resetAppearance = defaultResetAppearance,
}: AppearanceViewProps) {
  const sessionState = useSession();
  const { can } = usePermissions();

  if (sessionState.status === "loading") {
    return <AppearanceSkeleton />;
  }

  if (sessionState.status === "ready" && !can("APPEARANCE.MODIFY")) {
    return <ForbiddenView />;
  }

  return (
    <AppearanceEditor
      loadAppearance={loadAppearance}
      saveAppearance={saveAppearance}
      resetAppearance={resetAppearance}
    />
  );
}

function AppearanceSkeleton() {
  const t = useTranslations();
  return (
    <div role="status" aria-label={t("common.loading")} className="flex flex-col gap-4">
      <Skeleton className="h-8 w-64" />
      <Skeleton className="h-5 w-96 max-w-full" />
      <div className="flex flex-wrap gap-4">
        <div className="flex min-w-0 flex-[3_1_540px] flex-col gap-4">
          <Skeleton className="h-24" />
          <Skeleton className="h-80" />
        </div>
        <Skeleton className="h-96 min-w-0 flex-[2_1_360px]" />
      </div>
    </div>
  );
}

function AppearanceEditor({
  loadAppearance,
  saveAppearance,
  resetAppearance,
}: Required<AppearanceViewProps>) {
  const t = useTranslations("appearance");
  const commonT = useTranslations("common");
  const format = useFormatter();
  const queryClient = useQueryClient();
  const modeGroupName = useId();

  const query = useQuery({
    queryKey: APPEARANCE_QUERY_KEY,
    queryFn: loadAppearance,
  });

  const [activeTab, setActiveTab] = useState<PaletteTab>("balanced");
  const [draftOverride, setDraftOverride] = useState<{
    version: number;
    draft: AppearanceDraft;
  } | null>(null);
  const [resetDialogOpen, setResetDialogOpen] = useState(false);
  const [staleConflict, setStaleConflict] = useState(false);
  const [serverError, setServerError] = useState<string | null>(null);
  // Chỉ báo lỗi ô mã màu sau khi rời ô (blur) hoặc gửi biểu mẫu, không báo theo từng phím.
  const [hexTouched, setHexTouched] = useState({ primary: false, accent: false });

  const alertBannerRef = useRef<HTMLDivElement | null>(null);
  const primaryInputRef = useRef<HTMLInputElement | null>(null);
  const accentInputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    if (!staleConflict && !serverError) return;
    alertBannerRef.current?.scrollIntoView?.({ behavior: "smooth", block: "nearest" });
  }, [staleConflict, serverError]);

  const serverData = query.data;
  const activeDraft = useMemo<AppearanceDraft | null>(() => {
    if (!serverData) return null;
    if (draftOverride && draftOverride.version === serverData.version) {
      return draftOverride.draft;
    }
    return draftFromServer(serverData);
  }, [draftOverride, serverData]);

  function updateDraft(updater: (current: AppearanceDraft) => AppearanceDraft) {
    if (!serverData || !activeDraft) return;
    setServerError(null);
    setDraftOverride({
      version: serverData.version,
      draft: updater(activeDraft),
    });
  }

  function resolveMutationErrorMessage(
    error: unknown,
    fallbackKey: "saveFailed" | "resetFailed",
  ): string {
    const code = error instanceof AppearanceApiError ? error.code : undefined;
    if (code && code in ERROR_CODE_KEYS) {
      return t(`errorCodes.${code as keyof typeof ERROR_CODE_KEYS}`);
    }
    const status = getErrorStatus(error);
    if (status === 400) return t("errorCodes.VALIDATION_FAILED");
    if (status === 429) return t("errorCodes.RATE_LIMITED");
    if (status !== null && status >= 500) return t("errorCodes.INTERNAL_ERROR");
    return t(fallbackKey);
  }

  function isConflictError(error: unknown): boolean {
    const status = getErrorStatus(error);
    const code = error instanceof AppearanceApiError ? error.code : undefined;
    return status === 412 || status === 409 || code === "VERSION_CONFLICT";
  }

  const saveMutation = useMutation({
    mutationFn: (payload: Parameters<AppearanceSaver>[0]) => saveAppearance(payload),
    onSuccess: (saved) => {
      setStaleConflict(false);
      setServerError(null);
      queryClient.setQueryData(APPEARANCE_QUERY_KEY, saved);
      setDraftOverride(null);
      applyAppearanceToDocument(saved);
      void revalidateAppearance();
      notify.success(t("saveSuccess"));
    },
    onError: (error) => {
      if (isConflictError(error)) {
        setStaleConflict(true);
        return;
      }
      const status = getErrorStatus(error);
      if (status === 401 || status === 403) return;
      const msg = resolveMutationErrorMessage(error, "saveFailed");
      setServerError(msg);
      notify.error(msg);
    },
  });

  const resetMutation = useMutation({
    mutationFn: (payload: Parameters<AppearanceResetter>[0]) => resetAppearance(payload),
    onSuccess: (resetConfig) => {
      setStaleConflict(false);
      setServerError(null);
      setResetDialogOpen(false);
      setActiveTab("balanced");
      setHexTouched({ primary: false, accent: false });
      queryClient.setQueryData(APPEARANCE_QUERY_KEY, resetConfig);
      setDraftOverride(null);
      applyAppearanceToDocument(resetConfig);
      void revalidateAppearance();
      notify.success(t("resetSuccess"));
    },
    onError: (error) => {
      setResetDialogOpen(false);
      if (isConflictError(error)) {
        setStaleConflict(true);
        return;
      }
      const status = getErrorStatus(error);
      if (status === 401 || status === 403) return;
      const msg = resolveMutationErrorMessage(error, "resetFailed");
      setServerError(msg);
      notify.error(msg);
    },
  });

  if (query.isPending) {
    return <AppearanceSkeleton />;
  }

  if (query.isError) {
    return (
      <EmptyState
        icon={<TriangleAlert />}
        title={t("errorTitle")}
        description={t("errorDescription")}
        action={<Button onClick={() => void query.refetch()}>{commonT("retry")}</Button>}
      />
    );
  }

  if (!serverData || !activeDraft) {
    return (
      <EmptyState
        icon={<SlidersVertical />}
        title={t("emptyTitle")}
        description={t("emptyDescription")}
        action={
          <Button
            loading={resetMutation.isPending}
            onClick={() => resetMutation.mutate({ version: 0 })}
          >
            {t("emptyAction")}
          </Button>
        }
      />
    );
  }

  const isCustom = activeDraft.presetId === CUSTOM_PRESET_ID;
  const activePreset = findPresetPalette(activeDraft.presetId);
  const primaryValid = isValidHexColor(activeDraft.customPrimary);
  const accentValid = isValidHexColor(activeDraft.customAccent);

  const pickerPrimary = primaryValid
    ? normalizeHexColor(activeDraft.customPrimary)
    : DEFAULT_CUSTOM_COLORS.primary;
  const pickerAccent = accentValid
    ? normalizeHexColor(activeDraft.customAccent)
    : DEFAULT_CUSTOM_COLORS.accent;

  const activePalette: AppearancePalette = isCustom
    ? {
        presetId: CUSTOM_PRESET_ID,
        custom: { primary: pickerPrimary, accent: pickerAccent },
      }
    : { presetId: activePreset?.id ?? DEFAULT_PRESET_ID };

  const previewTokens = resolveThemeTokens(activePalette, activeDraft.mode);

  const customWarnings =
    isCustom && primaryValid && accentValid
      ? checkPaletteWarnings({ primary: pickerPrimary, accent: pickerAccent })
      : [];

  const lightCustomTokens =
    isCustom && primaryValid && accentValid
      ? resolveThemeTokens(
          { presetId: CUSTOM_PRESET_ID, custom: { primary: pickerPrimary, accent: pickerAccent } },
          "light",
        )
      : null;

  const darkTextRatio = lightCustomTokens
    ? `${format.number(
        Math.round(getContrastRatio(lightCustomTokens.onPrimary, lightCustomTokens.primaryFill) * 10) /
          10,
        { maximumFractionDigits: 1 },
      )}:1`
    : "";

  const isMutating = saveMutation.isPending || resetMutation.isPending;

  function updateCustomColor(field: "primary" | "accent", rawValue: string) {
    const next = rawValue.toUpperCase();
    if (isValidHexColor(next)) {
      setHexTouched((current) => ({ ...current, [field]: false }));
    }
    updateDraft((current) => ({
      ...current,
      ...(field === "primary" ? { customPrimary: next } : { customAccent: next }),
      hasCustomColors: true,
    }));
  }

  function markHexTouched(field: "primary" | "accent") {
    setHexTouched((current) => ({ ...current, [field]: true }));
  }

  function handleSelectPreset(presetId: PresetId) {
    updateDraft((current) => ({
      ...current,
      presetId,
    }));
  }

  function handleSelectCustom() {
    setHexTouched({ primary: false, accent: false });
    updateDraft((current) => {
      if (current.presetId === CUSTOM_PRESET_ID) return current;
      const sourceTokens = resolveThemeTokens({ presetId: current.presetId }, "light");
      return {
        ...current,
        presetId: CUSTOM_PRESET_ID,
        customPrimary: sourceTokens.scale[600].toUpperCase(),
        customAccent: sourceTokens.accent500.toUpperCase(),
      };
    });
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!serverData || !activeDraft || isMutating) return;

    if (isCustom && (!primaryValid || !accentValid)) {
      setHexTouched((current) => ({
        primary: current.primary || !primaryValid,
        accent: current.accent || !accentValid,
      }));
      if (!primaryValid) {
        primaryInputRef.current?.focus();
      } else {
        accentInputRef.current?.focus();
      }
      return;
    }

    saveMutation.mutate({
      palette: buildPalettePayload(activeDraft),
      mode: activeDraft.mode,
      version: serverData.version,
    });
  }

  async function handleReloadLatest() {
    setStaleConflict(false);
    setServerError(null);
    setDraftOverride(null);
    const result = await query.refetch();
    if (result.data) {
      applyAppearanceToDocument(result.data);
    }
  }

  const paletteLabel = isCustom
    ? t("customCardTitle")
    : t(`presets.${activePreset?.id ?? DEFAULT_PRESET_ID}`);

  return (
    <>
      <PageHeader title={t("title")} description={t("description")} />

      <form noValidate onSubmit={handleSubmit} className="flex flex-wrap items-start gap-4">
        <div className="flex min-w-0 flex-[3_1_540px] flex-col gap-4">
          {staleConflict && (
            <div
              ref={alertBannerRef}
              role="alert"
              className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-danger bg-danger-bg p-3.5 text-field-label text-danger"
            >
              <span>{t("errorCodes.VERSION_CONFLICT")}</span>
              <Button variant="secondary" size="sm" onClick={() => void handleReloadLatest()}>
                {t("reloadLatest")}
              </Button>
            </div>
          )}

          {serverError && !staleConflict && (
            <div
              ref={alertBannerRef}
              role="alert"
              className="rounded-lg border border-danger bg-danger-bg p-3.5 text-field-label text-danger"
            >
              {serverError}
            </div>
          )}

          <Card padding="md" className="flex flex-wrap items-center justify-between gap-3 p-5">
            <div>
              <h2 id="sec-mode" className="text-title font-semibold text-text">
                {t("modeSection")}
              </h2>
              <p className="mt-0.5 text-body text-text-muted">{t("modeDescription")}</p>
            </div>
            {/* Nhóm radio chọn một trong hai; giữ hình dáng tab phân đoạn (DESIGN.md 5.2, 5.5, 9). */}
            <div
              role="radiogroup"
              aria-labelledby="sec-mode"
              className="relative grid h-12 w-full grid-cols-2 items-center gap-1 rounded-lg bg-subtle p-1 sm:w-70"
            >
              <span
                aria-hidden="true"
                data-mode-indicator=""
                className={cn(
                  "pointer-events-none absolute top-1 bottom-1 left-1 w-[calc(50%-0.375rem)] rounded-md bg-surface shadow-sm",
                  "motion-safe:transition-transform motion-safe:duration-(--duration-spring-snappy) motion-safe:ease-(--ease-spring-snappy)",
                  activeDraft.mode === "dark" && "translate-x-[calc(100%+0.25rem)]",
                )}
              />
              {MODE_OPTIONS.map((mode) => {
                const checked = activeDraft.mode === mode;
                return (
                  <label
                    key={mode}
                    className={cn(
                      "relative z-1 inline-flex h-10 flex-1 items-center justify-center rounded-md px-4 text-label font-medium whitespace-nowrap transition-colors duration-(--duration-fast) ease-(--ease-out)",
                      "after:pointer-events-none after:absolute after:inset-x-3 after:bottom-1",
                      "has-focus-visible:outline-3 has-focus-visible:outline-primary-text",
                      checked
                        ? "text-primary-text after:border-b-2 after:border-current"
                        : "text-text-muted hover:text-text",
                    )}
                  >
                    <input
                      type="radio"
                      name={modeGroupName}
                      value={mode}
                      checked={checked}
                      onChange={() => updateDraft((current) => ({ ...current, mode }))}
                      className="absolute inset-0 cursor-pointer opacity-0"
                    />
                    {mode === "dark" ? t("modeDark") : t("modeLight")}
                  </label>
                );
              })}
            </div>
          </Card>

          <PaletteSelector
            activeTab={activeTab}
            draftMode={activeDraft.mode}
            selectedPresetId={activeDraft.presetId}
            activePresetGroup={activePreset?.group ?? null}
            onTabChange={setActiveTab}
            onSelectPreset={handleSelectPreset}
          />

          <CustomPaletteCard
            isCustom={isCustom}
            draftMode={activeDraft.mode}
            customPrimary={activeDraft.customPrimary}
            customAccent={activeDraft.customAccent}
            pickerPrimary={pickerPrimary}
            pickerAccent={pickerAccent}
            primaryValid={primaryValid}
            accentValid={accentValid}
            showPrimaryError={!primaryValid && hexTouched.primary}
            showAccentError={!accentValid && hexTouched.accent}
            warnings={customWarnings}
            darkTextRatio={darkTextRatio}
            primaryInputRef={primaryInputRef}
            accentInputRef={accentInputRef}
            onSelectCustom={handleSelectCustom}
            onColorChange={updateCustomColor}
            onHexBlur={markHexTouched}
          />

          <div className="flex flex-wrap justify-end gap-2.5">
            <Button
              variant="secondary"
              disabled={isMutating}
              onClick={() => setResetDialogOpen(true)}
            >
              {t("resetAction")}
            </Button>
            <Button
              type="submit"
              variant="primary"
              loading={saveMutation.isPending}
              disabled={isMutating}
            >
              {t("saveAction")}
            </Button>
          </div>
        </div>

        <AppearancePreview
          paletteLabel={paletteLabel}
          mode={activeDraft.mode}
          tokens={previewTokens}
        />
      </form>

      <ConfirmDialog
        open={resetDialogOpen}
        onOpenChange={setResetDialogOpen}
        tone="danger"
        title={t("resetConfirmTitle")}
        description={t("resetConfirmDescription")}
        confirmLabel={t("resetAction")}
        cancelLabel={t("cancel")}
        closeLabel={t("close")}
        loading={resetMutation.isPending}
        onConfirm={() => resetMutation.mutate({ version: serverData.version })}
      />
    </>
  );
}
