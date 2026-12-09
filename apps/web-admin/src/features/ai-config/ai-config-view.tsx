"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Badge,
  Button,
  Card,
  cn,
  EmptyState,
  focusRing,
  LiveStatus,
  notify,
  PageHeader,
  Skeleton,
  StatusChip,
} from "@thi360/ui";
import { AlertCircle, BarChart3, Cpu, Image as ImageIcon, Info, Mic, TriangleAlert } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useCallback, useEffect, useMemo, useState } from "react";
import { type FieldErrors, type FieldPath, useForm, useWatch } from "react-hook-form";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { getErrorStatus } from "@/lib/api/query-client";
import {
  AI_CONFIG_QUERY_KEY,
  AiConfigApiError,
  aiUsageQueryKey,
  defaultAiConfigApi,
  type AiConfigApi,
} from "./api";
import { ConnectionPanel, type RoleModelState, type RoleProbeState } from "./connection-panel";
import {
  isConfigEmpty,
  isSttSharedAnthropicConflict,
  isValidHttpUrl,
  requiresApiKey,
  resolveEffectiveBaseUrl,
  summarizeUsageRows,
  type AiConfigData,
  type ConnectionRole,
  type UsagePeriod,
  type UsageRowData,
} from "./model";
import {
  createAiConfigSchema,
  formValuesFromConfig,
  toAiProbeRequest,
  toUpdateAiConfigRequest,
  type AiConfigFormValues,
} from "./schema";
import { UsagePanel } from "./usage-panel";

type ActivePanel = ConnectionRole | "USAGE";

export interface AiConfigViewProps {
  api?: AiConfigApi;
}

function initialModelState(): Record<ConnectionRole, RoleModelState> {
  const build = (): RoleModelState => ({
    models: [],
    loadedAt: null,
    fallback: false,
    manualMode: false,
    loading: false,
    error: null,
  });
  return {
    MAIN: build(),
    VISION: build(),
    STT: build(),
  };
}

function initialProbeState(): Record<ConnectionRole, RoleProbeState> {
  return {
    MAIN: { loading: false, result: null },
    VISION: { loading: false, result: null },
    STT: { loading: false, result: null },
  };
}

function mapServerFieldPath(field: string): FieldPath<AiConfigFormValues> | null {
  const normalized = field.trim();
  const validFields: ReadonlySet<string> = new Set([
    "enabled",
    "connections.MAIN.provider",
    "connections.MAIN.apiStyle",
    "connections.MAIN.baseUrl",
    "connections.MAIN.apiKey",
    "connections.MAIN.model",
    "connections.VISION.mode",
    "connections.VISION.provider",
    "connections.VISION.apiStyle",
    "connections.VISION.baseUrl",
    "connections.VISION.apiKey",
    "connections.VISION.model",
    "connections.STT.mode",
    "connections.STT.provider",
    "connections.STT.baseUrl",
    "connections.STT.apiKey",
    "connections.STT.model",
  ]);
  if (validFields.has(normalized)) return normalized as FieldPath<AiConfigFormValues>;
  if (normalized === "connections.MAIN") return "connections.MAIN.provider";
  if (normalized === "connections.VISION") return "connections.VISION.mode";
  if (normalized === "connections.STT") return "connections.STT.mode";
  return null;
}

function roleFromFieldPath(path: string): ConnectionRole | null {
  if (path.startsWith("connections.MAIN")) return "MAIN";
  if (path.startsWith("connections.VISION")) return "VISION";
  if (path.startsWith("connections.STT")) return "STT";
  return null;
}

function firstErrorRole(errors: FieldErrors<AiConfigFormValues>): ConnectionRole | null {
  if (errors.connections?.MAIN) return "MAIN";
  if (errors.connections?.VISION) return "VISION";
  if (errors.connections?.STT) return "STT";
  return null;
}

export function AiConfigView({ api = defaultAiConfigApi }: AiConfigViewProps) {
  const sessionState = useSession();
  const { can } = usePermissions();

  if (sessionState.status === "loading") {
    return <AiConfigSkeleton />;
  }

  if (sessionState.status === "ready" && !can("AI_CONFIG.MANAGE")) {
    return <ForbiddenView />;
  }

  return <AiConfigWorkspace api={api} />;
}

function AiConfigSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-label={common("loading")} className="flex flex-col gap-5">
      <div className="flex flex-col gap-2">
        <Skeleton className="h-8 w-52" />
        <Skeleton className="h-5 w-96 max-w-full" />
      </div>
      <div className="flex flex-col gap-4 lg:flex-row">
        <Skeleton className="h-72 w-full lg:w-[272px] lg:shrink-0" />
        <Skeleton className="h-96 flex-1" />
      </div>
    </div>
  );
}

function AiConfigWorkspace({ api }: { api: AiConfigApi }) {
  const t = useTranslations("aiConfig");
  const queryClient = useQueryClient();

  const [activePanel, setActivePanel] = useState<ActivePanel>("MAIN");
  const [usagePeriod, setUsagePeriod] = useState<UsagePeriod>("TODAY");
  const [liveMessage, setLiveMessage] = useState("");
  const [conflictBanner, setConflictBanner] = useState(false);
  const [formBanner, setFormBanner] = useState<string | null>(null);
  const [modelStates, setModelStates] = useState<Record<ConnectionRole, RoleModelState>>(
    () => initialModelState(),
  );
  const [probeStates, setProbeStates] = useState<Record<ConnectionRole, RoleProbeState>>(
    () => initialProbeState(),
  );

  const configQuery = useQuery({
    queryKey: AI_CONFIG_QUERY_KEY,
    queryFn: () => api.loadConfig(),
    retry: false,
  });

  const usageQuery = useQuery({
    queryKey: aiUsageQueryKey(usagePeriod),
    queryFn: () => api.loadUsage(usagePeriod),
    enabled: configQuery.isSuccess,
    retry: false,
  });

  if (configQuery.isPending) {
    return <AiConfigSkeleton />;
  }

  if (configQuery.isError) {
    if (getErrorStatus(configQuery.error) === 403) {
      return <ForbiddenView />;
    }
    return (
      <div className="flex flex-col gap-5">
        <PageHeader title={t("title")} description={t("description")} />
        <Card className="p-6">
          <EmptyState
            icon={<TriangleAlert />}
            title={t("error.title")}
            description={t("error.description")}
            action={
              <Button type="button" variant="secondary" onClick={() => void configQuery.refetch()}>
                {t("error.retry")}
              </Button>
            }
          />
        </Card>
      </div>
    );
  }

  return (
    <AiConfigLoadedWorkspace
      api={api}
      savedConfig={configQuery.data}
      usagePeriod={usagePeriod}
      usageRows={usageQuery.data?.rows ?? []}
      usageLoading={usageQuery.isPending}
      usageRefreshing={usageQuery.isFetching && !usageQuery.isPending}
      usageError={usageQuery.isError}
      onRetryUsage={() => void usageQuery.refetch()}
      onReloadConfig={async () => {
        setConflictBanner(false);
        setFormBanner(null);
        setProbeStates(initialProbeState());
        setModelStates((prev) => ({
          MAIN: { ...prev.MAIN, fallback: false, manualMode: false, error: null },
          VISION: { ...prev.VISION, fallback: false, manualMode: false, error: null },
          STT: { ...prev.STT, fallback: false, manualMode: false, error: null },
        }));
        await queryClient.invalidateQueries({ queryKey: AI_CONFIG_QUERY_KEY });
      }}
      onConfigSaved={(updated) => {
        queryClient.setQueryData(AI_CONFIG_QUERY_KEY, updated);
      }}
      onUsageStale={() => {
        void queryClient.invalidateQueries({ queryKey: ["ai-config", "usage"] });
      }}
      activePanel={activePanel}
      setActivePanel={setActivePanel}
      setUsagePeriod={(next) => {
        setUsagePeriod(next);
        setLiveMessage(t("usage.periodChangedLive", { period: t(`usage.periods.${next}`) }));
      }}
      liveMessage={liveMessage}
      setLiveMessage={setLiveMessage}
      conflictBanner={conflictBanner}
      setConflictBanner={setConflictBanner}
      formBanner={formBanner}
      setFormBanner={setFormBanner}
      modelStates={modelStates}
      setModelStates={setModelStates}
      probeStates={probeStates}
      setProbeStates={setProbeStates}
    />
  );
}

interface LoadedWorkspaceProps {
  api: AiConfigApi;
  savedConfig: AiConfigData;
  usagePeriod: UsagePeriod;
  usageRows: readonly UsageRowData[];
  usageLoading: boolean;
  usageRefreshing: boolean;
  usageError: boolean;
  onRetryUsage: () => void;
  onReloadConfig: () => Promise<void>;
  onConfigSaved: (updated: AiConfigData) => void;
  onUsageStale: () => void;
  activePanel: ActivePanel;
  setActivePanel: (panel: ActivePanel) => void;
  setUsagePeriod: (period: UsagePeriod) => void;
  liveMessage: string;
  setLiveMessage: (msg: string) => void;
  conflictBanner: boolean;
  setConflictBanner: (value: boolean) => void;
  formBanner: string | null;
  setFormBanner: (value: string | null) => void;
  modelStates: Record<ConnectionRole, RoleModelState>;
  setModelStates: React.Dispatch<React.SetStateAction<Record<ConnectionRole, RoleModelState>>>;
  probeStates: Record<ConnectionRole, RoleProbeState>;
  setProbeStates: React.Dispatch<React.SetStateAction<Record<ConnectionRole, RoleProbeState>>>;
}

function AiConfigLoadedWorkspace({
  api,
  savedConfig,
  usagePeriod,
  usageRows,
  usageLoading,
  usageRefreshing,
  usageError,
  onRetryUsage,
  onReloadConfig,
  onConfigSaved,
  onUsageStale,
  activePanel,
  setActivePanel,
  setUsagePeriod,
  liveMessage,
  setLiveMessage,
  conflictBanner,
  setConflictBanner,
  formBanner,
  setFormBanner,
  modelStates,
  setModelStates,
  probeStates,
  setProbeStates,
}: LoadedWorkspaceProps) {
  const t = useTranslations("aiConfig");
  const format = useFormatter();

  const validationMessages = useMemo(
    () => ({
      providerRequired: t("validation.providerRequired"),
      baseUrlRequired: t("validation.baseUrlRequired"),
      baseUrlInvalid: t("validation.baseUrlInvalid"),
      apiKeyRequired: t("validation.apiKeyRequired"),
      modelRequired: t("validation.modelRequired"),
      mainRequiredForShared: t("validation.mainRequiredForShared"),
      sttAnthropicUnsupported: t("validation.sttAnthropicUnsupported"),
    }),
    [t],
  );

  const schema = useMemo(
    () => createAiConfigSchema(savedConfig, validationMessages),
    [savedConfig, validationMessages],
  );

  const form = useForm<AiConfigFormValues>({
    defaultValues: formValuesFromConfig(savedConfig),
    resolver: zodResolver(schema),
    mode: "onTouched",
  });

  useEffect(() => {
    form.reset(formValuesFromConfig(savedConfig));
    setModelStates((prev) => ({
      MAIN: {
        ...prev.MAIN,
        models: savedConfig.connections.MAIN.models,
        loadedAt: savedConfig.connections.MAIN.modelsLoadedAt,
      },
      VISION: {
        ...prev.VISION,
        models: savedConfig.connections.VISION.models,
        loadedAt: savedConfig.connections.VISION.modelsLoadedAt,
      },
      STT: {
        ...prev.STT,
        models: savedConfig.connections.STT.models,
        loadedAt: savedConfig.connections.STT.modelsLoadedAt,
      },
    }));
  }, [savedConfig, form, setModelStates]);

  const watched = useWatch({ control: form.control });
  const mainDraft = watched.connections?.MAIN ?? form.getValues("connections.MAIN");
  const visionDraft = watched.connections?.VISION ?? form.getValues("connections.VISION");
  const sttDraft = watched.connections?.STT ?? form.getValues("connections.STT");
  const globalEnabled = watched.enabled ?? form.getValues("enabled");

  const applyApiErrors = useCallback(
    (err: AiConfigApiError, fallbackRole?: ConnectionRole) => {
      if (err.status === 409 || err.code === "VERSION_CONFLICT") {
        setConflictBanner(true);
        setFormBanner(null);
        setLiveMessage(t("alerts.conflictTitle"));
        return;
      }
      if (err.code === "AI_STT_PROVIDER_UNSUPPORTED") {
        setFormBanner(t("alerts.sttAnthropic"));
        form.setError("connections.STT.mode", {
          type: "server",
          message: t("validation.sttAnthropicUnsupported"),
        });
        setActivePanel("STT");
        setLiveMessage(t("alerts.sttAnthropic"));
        return;
      }

      let targetRole: ConnectionRole | null = null;
      let focused = false;
      for (const fieldErr of err.fieldErrors) {
        const mapped = mapServerFieldPath(fieldErr.field);
        if (mapped) {
          const message =
            fieldErr.code === "AI_KEY_REQUIRED"
              ? t("validation.apiKeyRequired")
              : fieldErr.message || t("alerts.saveError");
          form.setError(mapped, { type: "server", message }, { shouldFocus: !focused });
          focused = true;
          if (!targetRole) targetRole = roleFromFieldPath(mapped);
        }
      }

      if (!focused && err.code === "AI_KEY_REQUIRED") {
        const role = fallbackRole ?? (activePanel === "USAGE" ? "MAIN" : activePanel);
        form.setError(
          `connections.${role}.apiKey`,
          { type: "server", message: t("validation.apiKeyRequired") },
          { shouldFocus: true },
        );
        targetRole = role;
      }

      if (targetRole) setActivePanel(targetRole);
      setFormBanner(
        err.code === "AI_KEY_REQUIRED"
          ? t("alerts.keyRequired")
          : err.message || t("alerts.saveError"),
      );
      setLiveMessage(t("alerts.saveError"));
    },
    [activePanel, form, setActivePanel, setConflictBanner, setFormBanner, setLiveMessage, t],
  );

  const saveMutation = useMutation({
    mutationFn: (values: AiConfigFormValues) =>
      api.saveConfig(toUpdateAiConfigRequest(values, savedConfig.version)),
    onSuccess: (updated) => {
      setConflictBanner(false);
      setFormBanner(null);
      onConfigSaved(updated);
      form.reset(formValuesFromConfig(updated));
      notify.success(t("actions.saveSuccess"));
      setLiveMessage(t("actions.saveSuccessLive", { version: updated.version }));
    },
    onError: (err) => {
      if (err instanceof AiConfigApiError) {
        applyApiErrors(err);
      } else {
        setFormBanner(t("alerts.saveError"));
        setLiveMessage(t("alerts.saveError"));
      }
    },
  });

  const validateProbePrerequisites = useCallback(
    (role: ConnectionRole, values: AiConfigFormValues, requireModel: boolean): boolean => {
      const target = values.connections[role];
      if (role === "STT" && target.mode === "SHARED") {
        if (isSttSharedAnthropicConflict(values.connections.MAIN.provider, { enabled: true, mode: "SHARED" })) {
          setFormBanner(t("alerts.sttAnthropic"));
          form.setError("connections.STT.mode", {
            type: "manual",
            message: t("validation.sttAnthropicUnsupported"),
          });
          return false;
        }
      }

      const effectiveRole: ConnectionRole = target.mode === "SHARED" ? "MAIN" : role;
      const effectiveConn = values.connections[effectiveRole];
      if (effectiveConn.mode === "OWN") {
        if (!effectiveConn.provider) {
          form.setError(
            `connections.${effectiveRole}.provider`,
            { type: "manual", message: t("validation.providerRequired") },
            { shouldFocus: true },
          );
          if (effectiveRole !== role) setActivePanel(effectiveRole);
          return false;
        }
        const trimmedUrl = effectiveConn.baseUrl.trim();
        if (effectiveConn.provider === "CUSTOM" && trimmedUrl.length === 0) {
          form.setError(
            `connections.${effectiveRole}.baseUrl`,
            { type: "manual", message: t("validation.baseUrlRequired") },
            { shouldFocus: true },
          );
          if (effectiveRole !== role) setActivePanel(effectiveRole);
          return false;
        }
        const effectiveUrl = resolveEffectiveBaseUrl(effectiveConn.provider, effectiveConn.baseUrl);
        if (!isValidHttpUrl(effectiveUrl)) {
          form.setError(
            `connections.${effectiveRole}.baseUrl`,
            { type: "manual", message: t("validation.baseUrlInvalid") },
            { shouldFocus: true },
          );
          if (effectiveRole !== role) setActivePanel(effectiveRole);
          return false;
        }
        if (
          requiresApiKey(savedConfig.connections[effectiveRole], effectiveConn) &&
          effectiveConn.apiKey.trim().length === 0
        ) {
          form.setError(
            `connections.${effectiveRole}.apiKey`,
            { type: "manual", message: t("validation.apiKeyRequired") },
            { shouldFocus: true },
          );
          if (effectiveRole !== role) setActivePanel(effectiveRole);
          return false;
        }
      }
      if (requireModel && target.model.trim().length === 0) {
        form.setError(
          `connections.${role}.model`,
          { type: "manual", message: t("validation.modelRequired") },
          { shouldFocus: true },
        );
        return false;
      }
      return true;
    },
    [form, savedConfig, setActivePanel, setFormBanner, t],
  );

  const handleLoadModels = useCallback(
    async (role: ConnectionRole) => {
      const values = form.getValues();
      setFormBanner(null);
      if (!validateProbePrerequisites(role, values, false)) return;

      setModelStates((prev) => ({
        ...prev,
        [role]: { ...prev[role], loading: true, error: null },
      }));

      try {
        const res = await api.listModels(toAiProbeRequest(role, values));
        const nowIso = new Date().toISOString();
        setModelStates((prev) => ({
          ...prev,
          [role]: {
            ...prev[role],
            loading: false,
            models: res.models,
            loadedAt: nowIso,
            fallback: res.fallback,
            manualMode: res.models.length === 0,
            error: null,
          },
        }));
        setLiveMessage(t("models.loadSuccessLive", { count: res.models.length }));
      } catch (err) {
        if (
          err instanceof AiConfigApiError &&
          (err.code === "AI_KEY_REQUIRED" ||
            err.code === "AI_STT_PROVIDER_UNSUPPORTED" ||
            err.code === "VALIDATION_FAILED")
        ) {
          setModelStates((prev) => ({
            ...prev,
            [role]: { ...prev[role], loading: false },
          }));
          applyApiErrors(err, role);
          return;
        }
        setModelStates((prev) => ({
          ...prev,
          [role]: {
            ...prev[role],
            loading: false,
            manualMode: true,
            error: t("models.loadError"),
          },
        }));
        setLiveMessage(t("models.loadError"));
      }
    },
    [api, applyApiErrors, form, setFormBanner, setLiveMessage, setModelStates, t, validateProbePrerequisites],
  );

  const handleToggleManualModel = useCallback(
    (role: ConnectionRole) => {
      setModelStates((prev) => ({
        ...prev,
        [role]: { ...prev[role], manualMode: !prev[role].manualMode },
      }));
    },
    [setModelStates],
  );

  const handleTestConnection = useCallback(
    async (role: ConnectionRole) => {
      const values = form.getValues();
      setFormBanner(null);
      if (!validateProbePrerequisites(role, values, true)) return;

      setProbeStates((prev) => ({
        ...prev,
        [role]: { ...prev[role], loading: true },
      }));

      try {
        const res = await api.testConnection(toAiProbeRequest(role, values));
        setProbeStates((prev) => ({
          ...prev,
          [role]: { loading: false, result: res },
        }));
        setLiveMessage(res.ok ? t("probe.liveSuccess") : t("probe.liveFailure"));
        onUsageStale();
      } catch (err) {
        if (
          err instanceof AiConfigApiError &&
          (err.code === "AI_KEY_REQUIRED" ||
            err.code === "AI_STT_PROVIDER_UNSUPPORTED" ||
            err.code === "VALIDATION_FAILED")
        ) {
          setProbeStates((prev) => ({
            ...prev,
            [role]: { ...prev[role], loading: false },
          }));
          applyApiErrors(err, role);
          return;
        }
        const failureResult =
          err instanceof AiConfigApiError
            ? {
                ok: false,
                modelReturned: null,
                latencyMs: null,
                httpStatus: err.status,
                providerCode: err.code ?? null,
                message: err.message || null,
              }
            : {
                ok: false,
                modelReturned: null,
                latencyMs: null,
                httpStatus: null,
                providerCode: null,
                message: null,
              };
        setProbeStates((prev) => ({
          ...prev,
          [role]: { loading: false, result: failureResult },
        }));
        setLiveMessage(t("probe.liveFailure"));
      }
    },
    [api, applyApiErrors, form, onUsageStale, setFormBanner, setLiveMessage, setProbeStates, t, validateProbePrerequisites],
  );

  const handleSubmit = form.handleSubmit(
    (values) => {
      setConflictBanner(false);
      setFormBanner(null);
      saveMutation.mutate(values);
    },
    (validationErrors) => {
      const targetRole = firstErrorRole(validationErrors);
      if (targetRole && targetRole !== activePanel) {
        setActivePanel(targetRole);
      }
    },
  );

  const handleDiscard = () => {
    setConflictBanner(false);
    setFormBanner(null);
    form.reset(formValuesFromConfig(savedConfig));
  };

  const usageTotals = useMemo(() => summarizeUsageRows(usageRows), [usageRows]);
  const emptySetup = isConfigEmpty(savedConfig);

  const mainSummary = mainDraft.provider
    ? t("status.ownSummary", {
        provider: t(`providers.${mainDraft.provider}`),
        model: mainDraft.model || t("status.unconfigured"),
      })
    : t("status.unconfigured");

  const visionSummary =
    visionDraft.mode === "SHARED"
      ? t("status.sharedSummary", { model: visionDraft.model || t("status.unconfigured") })
      : visionDraft.provider
        ? t("status.ownSummary", {
            provider: t(`providers.${visionDraft.provider}`),
            model: visionDraft.model || t("status.unconfigured"),
          })
        : t("status.unconfigured");

  const sttSummary =
    sttDraft.mode === "SHARED"
      ? t("status.sharedSummary", { model: sttDraft.model || t("status.unconfigured") })
      : sttDraft.provider
        ? t("status.ownSummary", {
            provider: t(`providers.${sttDraft.provider}`),
            model: sttDraft.model || t("status.unconfigured"),
          })
        : t("status.unconfigured");

  const navConnections = [
    {
      id: "MAIN" as const,
      icon: Cpu,
      label: t("sections.main.label"),
      subtitle: mainSummary,
      enabled: globalEnabled,
    },
    {
      id: "VISION" as const,
      icon: ImageIcon,
      label: t("sections.vision.label"),
      subtitle: visionSummary,
      enabled: visionDraft.enabled,
    },
    {
      id: "STT" as const,
      icon: Mic,
      label: t("sections.stt.label"),
      subtitle: sttSummary,
      enabled: sttDraft.enabled,
    },
  ];

  const formattedTotalTokens = format.number(usageTotals.inputTokens);

  return (
    <div className="flex flex-col gap-5">
      <PageHeader title={t("title")} description={t("description")} />

      <LiveStatus message={liveMessage} />

      {emptySetup && (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-lg border border-info/30 bg-info-bg px-4 py-3 text-body text-info"
        >
          <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
          <div className="min-w-0">
            <p className="font-semibold">{t("empty.title")}</p>
            <p className="mt-0.5 text-caption">{t("empty.description")}</p>
          </div>
        </div>
      )}

      {conflictBanner && (
        <div
          role="alert"
          className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-warning/30 bg-warning-bg px-4 py-3 text-body text-warning"
        >
          <div className="flex items-start gap-2.5">
            <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
            <span>{t("alerts.conflictTitle")}</span>
          </div>
          <Button type="button" variant="secondary" size="sm" onClick={() => void onReloadConfig()}>
            {t("actions.reload")}
          </Button>
        </div>
      )}

      {formBanner && (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-4 py-3 text-body text-danger"
        >
          <AlertCircle aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>{formBanner}</span>
        </div>
      )}

      <div className="flex flex-col gap-4 lg:flex-row lg:items-start">
        <Card className="w-full p-2.5 lg:w-[272px] lg:shrink-0">
          <nav aria-label={t("navLabel")} className="flex flex-col gap-1">
            <p className="px-2.5 pt-1 pb-1 text-overline font-semibold uppercase text-text-muted">
              {t("navGroups.connections")}
            </p>
            {navConnections.map((item) => {
              const Icon = item.icon;
              const selected = activePanel === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  aria-current={selected ? "true" : undefined}
                  onClick={() => setActivePanel(item.id)}
                  className={cn(
                    "flex w-full items-center gap-2.5 rounded-sm px-2.5 py-2.5 text-left transition-colors duration-150 motion-reduce:transition-none",
                    selected
                      ? "bg-primary-50 text-primary-text"
                      : "text-text-secondary hover:bg-subtle",
                    focusRing,
                  )}
                >
                  <span
                    className={cn(
                      "inline-flex size-8 shrink-0 items-center justify-center rounded-sm",
                      selected ? "bg-primary-100 text-primary-text" : "bg-subtle text-text-muted",
                    )}
                  >
                    <Icon aria-hidden className="size-4" />
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-label font-semibold text-text">
                      {item.label}
                    </span>
                    <span className="block truncate text-caption text-text-muted">
                      {item.subtitle}
                    </span>
                  </span>
                  <StatusChip tone={item.enabled ? "success" : "neutral"}>
                    {item.enabled ? t("status.on") : t("status.off")}
                  </StatusChip>
                </button>
              );
            })}

            <p className="mt-2 px-2.5 pt-2 pb-1 text-overline font-semibold uppercase text-text-muted">
              {t("navGroups.monitoring")}
            </p>
            <button
              type="button"
              aria-current={activePanel === "USAGE" ? "true" : undefined}
              onClick={() => setActivePanel("USAGE")}
              className={cn(
                "flex w-full items-center gap-2.5 rounded-sm px-2.5 py-2.5 text-left transition-colors duration-150 motion-reduce:transition-none",
                activePanel === "USAGE"
                  ? "bg-primary-50 text-primary-text"
                  : "text-text-secondary hover:bg-subtle",
                focusRing,
              )}
            >
              <span
                className={cn(
                  "inline-flex size-8 shrink-0 items-center justify-center rounded-sm",
                  activePanel === "USAGE"
                    ? "bg-primary-100 text-primary-text"
                    : "bg-subtle text-text-muted",
                )}
              >
                <BarChart3 aria-hidden className="size-4" />
              </span>
              <span className="min-w-0 flex-1">
                <span className="block truncate text-label font-semibold text-text">
                  {t("sections.usage.label")}
                </span>
                <span className="block truncate text-caption text-text-muted tabular-nums">
                  {t("status.usageSummary", {
                    period: t(`usage.periods.${usagePeriod}`),
                    calls: usageTotals.calls,
                  })}
                </span>
              </span>
              <Badge className="tabular-nums">{formattedTotalTokens}</Badge>
            </button>
          </nav>
        </Card>

        <div className="min-w-0 flex-1">
          {activePanel === "USAGE" ? (
            <UsagePanel
              period={usagePeriod}
              onPeriodChange={setUsagePeriod}
              rows={usageRows}
              loading={usageLoading}
              refreshing={usageRefreshing}
              error={usageError}
              onRetry={onRetryUsage}
            />
          ) : (
            <form onSubmit={handleSubmit} noValidate>
              <ConnectionPanel
                role={activePanel}
                savedConfig={savedConfig}
                control={form.control}
                errors={form.formState.errors}
                setValue={form.setValue}
                modelState={modelStates[activePanel]}
                probeState={probeStates[activePanel]}
                isDirty={form.formState.isDirty}
                isSaving={saveMutation.isPending}
                onLoadModels={(role) => void handleLoadModels(role)}
                onToggleManualModel={handleToggleManualModel}
                onTestConnection={(role) => void handleTestConnection(role)}
                onDiscard={handleDiscard}
              />
            </form>
          )}
        </div>
      </div>
    </div>
  );
}
