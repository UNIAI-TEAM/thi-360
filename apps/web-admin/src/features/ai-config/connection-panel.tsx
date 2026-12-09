"use client";

import {
  Button,
  Card,
  cn,
  focusRing,
  FormField,
  Input,
  Select,
  Switch,
} from "@thi360/ui";
import { AlertCircle, Check, Info, KeyRound, Plug, RefreshCw } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { Controller, type Control, type FieldErrors, type UseFormSetValue, useWatch } from "react-hook-form";
import {
  API_STYLES,
  canReuseSavedKey,
  DEFAULT_BASE_URLS,
  isSttSharedAnthropicConflict,
  mergeModelOptions,
  nextBaseUrlOnProviderChange,
  providerOptions,
  requiresApiKey,
  resolveEffectiveBaseUrl,
  supportsApiStyle,
  type AiConfigData,
  type AiConnectionTestResult,
  type ApiStyle,
  type ConnectionMode,
  type ConnectionRole,
  type ProviderKind,
} from "./model";
import type { AiConfigFormValues, OwnConnectionForm, SecondaryConnectionForm } from "./schema";

export interface RoleModelState {
  models: string[];
  loadedAt: string | null;
  fallback: boolean;
  manualMode: boolean;
  loading: boolean;
  error: string | null;
}

export interface RoleProbeState {
  loading: boolean;
  result: AiConnectionTestResult | null;
}

export interface ConnectionPanelProps {
  role: ConnectionRole;
  savedConfig: AiConfigData;
  control: Control<AiConfigFormValues>;
  errors: FieldErrors<AiConfigFormValues>;
  setValue: UseFormSetValue<AiConfigFormValues>;
  modelState: RoleModelState;
  probeState: RoleProbeState;
  isDirty: boolean;
  isSaving: boolean;
  onLoadModels: (role: ConnectionRole) => void;
  onToggleManualModel: (role: ConnectionRole) => void;
  onTestConnection: (role: ConnectionRole) => void;
  onDiscard: () => void;
}

function sectionKey(role: ConnectionRole): "main" | "vision" | "stt" {
  if (role === "MAIN") return "main";
  if (role === "VISION") return "vision";
  return "stt";
}

function modelLabelKey(role: ConnectionRole): "modelMain" | "modelVision" | "modelStt" {
  if (role === "MAIN") return "modelMain";
  if (role === "VISION") return "modelVision";
  return "modelStt";
}

export function ConnectionPanel({
  role,
  savedConfig,
  control,
  errors,
  setValue,
  modelState,
  probeState,
  isDirty,
  isSaving,
  onLoadModels,
  onToggleManualModel,
  onTestConnection,
  onDiscard,
}: ConnectionPanelProps) {
  const t = useTranslations("aiConfig");
  const format = useFormatter();

  const globalEnabled = useWatch({ control, name: "enabled" });
  const mainDraft = useWatch({ control, name: "connections.MAIN" });
  const visionDraft = useWatch({ control, name: "connections.VISION" });
  const sttDraft = useWatch({ control, name: "connections.STT" });

  const connDraft: OwnConnectionForm | SecondaryConnectionForm =
    role === "MAIN" ? mainDraft : role === "VISION" ? visionDraft : sttDraft;
  const savedConn = savedConfig.connections[role];
  const connErrors = errors.connections?.[role];

  const isMain = role === "MAIN";
  const isShared = !isMain && connDraft.mode === "SHARED";
  const activeProvider: ProviderKind | "" = connDraft.mode === "OWN" ? connDraft.provider : "";
  const showApiStyle = supportsApiStyle(role, connDraft.mode, activeProvider);
  const providers = providerOptions(role, connDraft.mode);

  const keyReusable =
    connDraft.mode === "OWN"
      ? canReuseSavedKey(savedConn, {
          mode: "OWN",
          provider: connDraft.provider,
          baseUrl: connDraft.baseUrl,
        })
      : false;
  const keyRequired =
    connDraft.mode === "OWN"
      ? requiresApiKey(savedConn, {
          mode: "OWN",
          provider: connDraft.provider,
          baseUrl: connDraft.baseUrl,
        })
      : false;

  const sttAnthropicConflict =
    role === "STT" && isSttSharedAnthropicConflict(mainDraft.provider, sttDraft);

  const mergedModels = mergeModelOptions(
    role,
    connDraft.mode,
    activeProvider,
    modelState.models,
    connDraft.model,
  );
  const useSelectForModel = mergedModels.length > 0 && !modelState.manualMode;

  const section = sectionKey(role);

  function handleModeChange(nextMode: ConnectionMode) {
    if (isMain || connDraft.mode === nextMode) return;
    if (nextMode === "SHARED") {
      setValue(
        `connections.${role}` as "connections.VISION" | "connections.STT",
        {
          enabled: connDraft.enabled,
          mode: "SHARED",
          provider: "",
          apiStyle: "CHAT_COMPLETIONS",
          baseUrl: "",
          apiKey: "",
          model: connDraft.model,
        },
        { shouldDirty: true, shouldValidate: false },
      );
      return;
    }

    const restoreSaved = savedConn.mode === "OWN";
    setValue(
      `connections.${role}` as "connections.VISION" | "connections.STT",
      {
        enabled: connDraft.enabled,
        mode: "OWN",
        provider: restoreSaved ? (savedConn.provider ?? "") : "",
        apiStyle: restoreSaved ? (savedConn.apiStyle ?? "CHAT_COMPLETIONS") : "CHAT_COMPLETIONS",
        baseUrl: restoreSaved ? (savedConn.baseUrl ?? "") : "",
        apiKey: "",
        model: connDraft.model,
      },
      { shouldDirty: true, shouldValidate: false },
    );
  }

  function handleProviderChange(nextValue: string) {
    if (connDraft.mode !== "OWN") return;
    const nextProvider = nextValue as ProviderKind;
    const nextUrl = nextBaseUrlOnProviderChange(connDraft.provider, nextProvider, connDraft.baseUrl);
    const nextStyle: ApiStyle = supportsApiStyle(role, "OWN", nextProvider)
      ? connDraft.apiStyle
      : "CHAT_COMPLETIONS";

    setValue(`connections.${role}.provider`, nextProvider, {
      shouldDirty: true,
      shouldTouch: true,
      shouldValidate: true,
    });
    setValue(`connections.${role}.baseUrl`, nextUrl, {
      shouldDirty: true,
      shouldTouch: true,
      shouldValidate: true,
    });
    setValue(`connections.${role}.apiStyle`, nextStyle, {
      shouldDirty: true,
      shouldValidate: false,
    });
  }

  const inheritedSummary = (() => {
    if (!isShared) return null;
    if (!mainDraft.provider) return null;
    const parts: string[] = [t(`providers.${mainDraft.provider}`)];
    if (role === "VISION" && supportsApiStyle("MAIN", "OWN", mainDraft.provider)) {
      parts.push(mainDraft.apiStyle === "RESPONSES" ? "Responses" : "Chat Completions");
    }
    const url = resolveEffectiveBaseUrl(mainDraft.provider, mainDraft.baseUrl);
    if (url) parts.push(url);
    if (mainDraft.apiKey.trim().length > 0) {
      parts.push(t("inherited.keyNew"));
    } else if (
      canReuseSavedKey(savedConfig.connections.MAIN, {
        mode: "OWN",
        provider: mainDraft.provider,
        baseUrl: mainDraft.baseUrl,
      }) &&
      savedConfig.connections.MAIN.keyLast4
    ) {
      parts.push(t("inherited.keyMasked", { last4: savedConfig.connections.MAIN.keyLast4 }));
    } else {
      parts.push(t("inherited.keyMissing"));
    }
    return parts.join(" · ");
  })();

  const formattedUpdatedAt = savedConfig.updatedAt
    ? format.dateTime(new Date(savedConfig.updatedAt), {
        day: "2-digit",
        month: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
      })
    : null;

  const formattedModelsLoadedAt = modelState.loadedAt
    ? format.dateTime(new Date(modelState.loadedAt), {
        hour: "2-digit",
        minute: "2-digit",
      })
    : null;

  const probeFailureDetails = (() => {
    const res = probeState.result;
    if (!res || res.ok) return "";
    let out = "";
    if (res.httpStatus !== null) out += t("probe.httpPart", { status: res.httpStatus });
    if (res.providerCode) out += t("probe.codePart", { code: res.providerCode });
    if (res.message) out += t("probe.messagePart", { message: res.message });
    return out;
  })();

  const baseUrlHint = (() => {
    if (!activeProvider) return undefined;
    if (activeProvider === "CUSTOM") return t("fields.baseUrlHintCustom");
    return t("fields.baseUrlHintDefault", { url: DEFAULT_BASE_URLS[activeProvider] });
  })();

  const apiKeyHint = (() => {
    if (keyReusable && savedConn.keyLast4) {
      return t("fields.apiKeyHintSaved", { last4: savedConn.keyLast4 });
    }
    if (keyRequired) {
      return t("fields.apiKeyHintRequired");
    }
    return undefined;
  })();

  const apiKeyPlaceholder =
    keyReusable && savedConn.keyLast4
      ? t("fields.apiKeyPlaceholderMasked", { last4: savedConn.keyLast4 })
      : t("fields.apiKeyPlaceholderNew");

  return (
    <Card className="flex flex-col gap-6 p-5 sm:p-6">
      <div className="flex flex-col gap-1.5 border-b border-border pb-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h2 className="text-h3 font-bold text-text">{t(`sections.${section}.label`)}</h2>
          {isMain ? (
            <Controller
              control={control}
              name="enabled"
              render={({ field }) => (
                <label className="inline-flex shrink-0 cursor-pointer items-center gap-2.5 text-label font-medium text-text">
                  <Switch
                    checked={field.value}
                    onCheckedChange={(checked) => {
                      field.onChange(checked);
                      setValue("connections.MAIN.enabled", checked, { shouldDirty: true });
                    }}
                    aria-label={t("toggles.enableAi")}
                  />
                  <span>{t("toggles.enableAi")}</span>
                </label>
              )}
            />
          ) : (
            <Controller
              control={control}
              name={`connections.${role}.enabled` as "connections.VISION.enabled" | "connections.STT.enabled"}
              render={({ field }) => (
                <label className="inline-flex shrink-0 cursor-pointer items-center gap-2.5 text-label font-medium text-text">
                  <Switch
                    checked={field.value}
                    onCheckedChange={field.onChange}
                    aria-label={t("toggles.enableConnection")}
                  />
                  <span>{t("toggles.enableConnection")}</span>
                </label>
              )}
            />
          )}
        </div>
        <p className="text-body text-text-muted">{t(`sections.${section}.description`)}</p>
      </div>

      <section className="flex flex-col gap-4">
        <h3 className="text-title font-semibold text-text">{t("headings.connection")}</h3>

        {!isMain && (
          <div className="flex flex-col gap-2">
            <div
              role="radiogroup"
              aria-label={t("modes.label")}
              className="grid grid-cols-1 gap-1.5 rounded-lg bg-subtle p-1 sm:grid-cols-2"
            >
              {(["SHARED", "OWN"] as const).map((modeOption) => {
                const selected = connDraft.mode === modeOption;
                return (
                  <button
                    key={modeOption}
                    type="button"
                    role="radio"
                    aria-checked={selected}
                    onClick={() => handleModeChange(modeOption)}
                    className={cn(
                      "rounded-md px-3 py-2 text-center text-label font-medium transition-colors duration-150 motion-reduce:transition-none",
                      selected
                        ? "bg-surface text-primary-text shadow-sm"
                        : "text-text-secondary hover:text-text",
                      focusRing,
                    )}
                  >
                    {t(modeOption === "SHARED" ? "modes.shared" : "modes.own")}
                  </button>
                );
              })}
            </div>
            {connErrors?.mode?.message && (
              <p role="alert" className="text-caption text-danger">
                {connErrors.mode.message}
              </p>
            )}
          </div>
        )}

        {isShared ? (
          <div className="flex flex-col gap-2">
            <div
              className={cn(
                "flex items-start gap-2.5 rounded-lg border px-3.5 py-3 text-body",
                inheritedSummary
                  ? "border-border bg-subtle text-text-secondary"
                  : "border-warning/30 bg-warning-bg text-warning",
              )}
            >
              <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
              <div className="min-w-0 break-words">
                <p>
                  {inheritedSummary
                    ? t("inherited.summary", { details: inheritedSummary })
                    : t("inherited.missingMain")}
                </p>
                {role === "STT" && inheritedSummary && (
                  <p className="mt-1 text-caption text-text-muted">{t("inherited.sttEndpointNote")}</p>
                )}
              </div>
            </div>

            {sttAnthropicConflict && (
              <div
                role="alert"
                className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-body text-danger"
              >
                <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
                <span>{t("alerts.sttAnthropic")}</span>
              </div>
            )}
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
            <Controller
              control={control}
              name={`connections.${role}.provider`}
              render={({ field }) => (
                <FormField
                  label={t("fields.provider")}
                  required={isMain ? globalEnabled : connDraft.enabled}
                  hint={role === "STT" ? t("fields.providerHintStt") : t("fields.providerHintMain")}
                  error={connErrors?.provider?.message}
                >
                  {(fieldProps) => (
                    <Select
                      {...fieldProps}
                      searchable={false}
                      placeholder={t("fields.providerPlaceholder")}
                      value={field.value}
                      onValueChange={handleProviderChange}
                      options={providers.map((provider) => ({
                        value: provider,
                        label: t(`providers.${provider}`),
                      }))}
                    />
                  )}
                </FormField>
              )}
            />

            {showApiStyle && (
              <Controller
                control={control}
                name={`connections.${role}.apiStyle`}
                render={({ field }) => (
                  <FormField
                    label={t("fields.apiStyle")}
                    hint={t("fields.apiStyleHint")}
                    error={connErrors?.apiStyle?.message}
                  >
                    {(fieldProps) => (
                      <Select
                        {...fieldProps}
                        searchable={false}
                        value={field.value}
                        onValueChange={(next) => field.onChange(next as ApiStyle)}
                        options={API_STYLES.map((style) => ({
                          value: style,
                          label: t(`apiStyles.${style}`),
                        }))}
                      />
                    )}
                  </FormField>
                )}
              />
            )}

            <Controller
              control={control}
              name={`connections.${role}.baseUrl`}
              render={({ field }) => (
                <FormField
                  label={t("fields.baseUrl")}
                  required={activeProvider === "CUSTOM"}
                  hint={baseUrlHint}
                  error={connErrors?.baseUrl?.message}
                >
                  {(fieldProps) => (
                    <Input
                      {...fieldProps}
                      value={field.value}
                      onChange={field.onChange}
                      onBlur={field.onBlur}
                      name={field.name}
                      ref={field.ref}
                      placeholder={
                        activeProvider && activeProvider !== "CUSTOM"
                          ? DEFAULT_BASE_URLS[activeProvider]
                          : t("fields.baseUrlPlaceholder")
                      }
                      autoComplete="off"
                      spellCheck={false}
                      className="font-mono"
                    />
                  )}
                </FormField>
              )}
            />

            <Controller
              control={control}
              name={`connections.${role}.apiKey`}
              render={({ field }) => (
                <FormField
                  label={t("fields.apiKey")}
                  required={keyRequired}
                  hint={apiKeyHint}
                  error={connErrors?.apiKey?.message}
                >
                  {(fieldProps) => (
                    <Input
                      {...fieldProps}
                      type="password"
                      value={field.value}
                      onChange={field.onChange}
                      onBlur={field.onBlur}
                      name={field.name}
                      ref={field.ref}
                      leadingIcon={<KeyRound className="size-4" />}
                      placeholder={apiKeyPlaceholder}
                      autoComplete="new-password"
                      spellCheck={false}
                      className="font-mono"
                    />
                  )}
                </FormField>
              )}
            />
          </div>
        )}
      </section>

      <section className="flex flex-col gap-3 border-t border-border pt-5">
        <h3 className="text-title font-semibold text-text">{t("headings.model")}</h3>

        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <Controller
            control={control}
            name={`connections.${role}.model`}
            render={({ field }) => (
              <FormField
                label={t(`fields.${modelLabelKey(role)}`)}
                required={isMain ? globalEnabled : connDraft.enabled}
                hint={
                  role === "VISION"
                    ? t("fields.modelVisionHint")
                    : role === "STT" && activeProvider === "ELEVENLABS"
                      ? t("fields.modelElevenLabsHint")
                      : undefined
                }
                error={connErrors?.model?.message}
              >
                {(fieldProps) =>
                  useSelectForModel ? (
                    <Select
                      {...fieldProps}
                      placeholder={t("fields.modelPlaceholder")}
                      value={field.value}
                      onValueChange={field.onChange}
                      options={mergedModels.map((modelName) => ({
                        value: modelName,
                        label: modelName,
                      }))}
                    />
                  ) : (
                    <Input
                      {...fieldProps}
                      value={field.value}
                      onChange={field.onChange}
                      onBlur={field.onBlur}
                      name={field.name}
                      ref={field.ref}
                      placeholder={t("fields.modelManualPlaceholder")}
                      autoComplete="off"
                      spellCheck={false}
                      className="font-mono"
                    />
                  )
                }
              </FormField>
            )}
          />
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <Button
            type="button"
            variant="secondary"
            size="sm"
            loading={modelState.loading}
            onClick={() => onLoadModels(role)}
          >
            <RefreshCw aria-hidden className="size-4" />
            {t("models.loadAction")}
          </Button>

          {mergedModels.length > 0 && (
            <span className="text-caption text-text-muted tabular-nums">
              {formattedModelsLoadedAt
                ? t("models.loadedWithTime", {
                    count: mergedModels.length,
                    time: formattedModelsLoadedAt,
                  })
                : t("models.loadedCount", { count: mergedModels.length })}
            </span>
          )}

          {mergedModels.length > 0 && (
            <Button
              type="button"
              variant="link"
              size="sm"
              onClick={() => onToggleManualModel(role)}
            >
              {modelState.manualMode ? t("models.listToggle") : t("models.manualToggle")}
            </Button>
          )}
        </div>

        {modelState.fallback && (
          <p className="text-caption text-text-muted">{t("models.fallbackNotice")}</p>
        )}

        {modelState.error && (
          <div
            role="alert"
            className="flex items-start gap-2 rounded-lg border border-warning/30 bg-warning-bg px-3.5 py-2.5 text-caption text-warning"
          >
            <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>{modelState.error}</span>
          </div>
        )}
      </section>

      {probeState.result && (
        <div
          role={probeState.result.ok ? "status" : "alert"}
          className={cn(
            "flex items-start gap-2.5 rounded-lg border px-3.5 py-3 text-body",
            probeState.result.ok
              ? "border-success/30 bg-success-bg text-success"
              : "border-danger/30 bg-danger-bg text-danger",
          )}
        >
          {probeState.result.ok ? (
            <Check aria-hidden className="mt-0.5 size-4 shrink-0" />
          ) : (
            <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
          )}
          <span className="min-w-0 break-words">
            {probeState.result.ok
              ? probeState.result.modelReturned
                ? t("probe.success", {
                    latencyMs: probeState.result.latencyMs ?? 0,
                    model: probeState.result.modelReturned,
                  })
                : t("probe.successNoModel", { latencyMs: probeState.result.latencyMs ?? 0 })
              : t("probe.failure", { details: probeFailureDetails })}
          </span>
        </div>
      )}

      <div className="flex flex-wrap items-center gap-3 border-t border-border pt-4">
        <Button
          type="button"
          variant="secondary"
          loading={probeState.loading}
          onClick={() => onTestConnection(role)}
        >
          <Plug aria-hidden className="size-4" />
          {t("probe.action")}
        </Button>

        {isMain && (
          <span className="text-caption text-text-muted tabular-nums">
            {formattedUpdatedAt
              ? t("actions.versionMeta", {
                  version: savedConfig.version,
                  updatedAt: formattedUpdatedAt,
                })
              : t("actions.versionOnly", { version: savedConfig.version })}
          </span>
        )}

        <div className="flex flex-1 flex-wrap items-center justify-end gap-2">
          <Button
            type="button"
            variant="secondary"
            disabled={!isDirty || isSaving}
            onClick={onDiscard}
          >
            {t("actions.discard")}
          </Button>
          <Button type="submit" loading={isSaving}>
            {t("actions.save")}
          </Button>
        </div>
      </div>
    </Card>
  );
}
