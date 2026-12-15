"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { components } from "@thi360/api-client";
import {
  Button,
  Card,
  ComboboxMenu,
  EmptyState,
  IconButton,
  notify,
  Skeleton,
  StatusChip,
  Switch,
  Tooltip,
} from "@thi360/ui";
import { Info, Plus, TriangleAlert, X } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { groupLabel, groupSearchText, groupSecondaryLabel } from "@/features/support/group-label";
import { ReasonDialog } from "@/features/support-groups/reason-dialog";
import { createBrowserApiClient } from "@/lib/api/client";
import { getErrorStatus } from "@/lib/api/query-client";
import { toUsersApiError, UsersApiError } from "../api";

export type OpsScopeView = components["schemas"]["OpsScopeView"];
export type UserSupportGroupItem = components["schemas"]["UserSupportGroupItem"];
export type SupportGroupOption = components["schemas"]["SupportGroupOption"];
export type OpsScopeMutationRequest = components["schemas"]["OpsScopeMutationRequest"];
export type OpsScopeChangeResponse = components["schemas"]["OpsScopeChangeResponse"];
export type MetricGroup = NonNullable<OpsScopeMutationRequest["metricGroup"]>;

export const METRIC_GROUP_ORDER: readonly MetricGroup[] = [
  "COMMERCE",
  "EXAM_LEARNING",
  "AI",
  "SUPPORT",
];

export const OPS_SCOPE_QUERY_KEYS = {
  user: (userId: string) => ["users", "ops-scope", "detail", userId] as const,
  grantable: (userId: string) => ["users", "ops-scope", "grantable-groups", userId] as const,
};

export interface OpsScopeApiDeps {
  getUserOpsScope: (userId: string) => Promise<OpsScopeView>;
  listGrantableSupportGroups: (userId: string, q?: string) => Promise<SupportGroupOption[]>;
  grantUserOpsScope: (
    userId: string,
    body: OpsScopeMutationRequest,
  ) => Promise<OpsScopeChangeResponse>;
  revokeUserOpsScope: (
    userId: string,
    body: OpsScopeMutationRequest,
  ) => Promise<OpsScopeChangeResponse>;
}

export async function getUserOpsScope(userId: string): Promise<OpsScopeView> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET("/api/v1/admin/users/{userId}/ops-scope", {
    params: { path: { userId } },
  });
  if (!response.ok || !data) throw toUsersApiError(response.status, error);
  return data;
}

export async function listGrantableSupportGroups(
  userId: string,
  q?: string,
): Promise<SupportGroupOption[]> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.GET(
    "/api/v1/admin/users/{userId}/ops-scope/grantable-groups",
    {
      params: { path: { userId }, query: q ? { q } : undefined },
    },
  );
  if (!response.ok || !data) throw toUsersApiError(response.status, error);
  return data;
}

export async function grantUserOpsScope(
  userId: string,
  body: OpsScopeMutationRequest,
): Promise<OpsScopeChangeResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/users/{userId}/ops-scope/grants",
    {
      params: { path: { userId } },
      body,
    },
  );
  if (!response.ok || !data) throw toUsersApiError(response.status, error);
  return data;
}

export async function revokeUserOpsScope(
  userId: string,
  body: OpsScopeMutationRequest,
): Promise<OpsScopeChangeResponse> {
  const client = createBrowserApiClient();
  const { data, error, response } = await client.POST(
    "/api/v1/admin/users/{userId}/ops-scope/revocations",
    {
      params: { path: { userId } },
      body,
    },
  );
  if (!response.ok || !data) throw toUsersApiError(response.status, error);
  return data;
}

export const defaultOpsScopeApiDeps: OpsScopeApiDeps = {
  getUserOpsScope,
  listGrantableSupportGroups,
  grantUserOpsScope,
  revokeUserOpsScope,
};

export interface OpsScopeSectionProps {
  userId: string;
  username?: string;
  fullName?: string;
  effectivePermissionCodes?: readonly string[];
  deps?: Partial<OpsScopeApiDeps>;
}

type PendingScopeAction =
  | { kind: "grant-group"; group: SupportGroupOption }
  | { kind: "revoke-group"; group: UserSupportGroupItem }
  | { kind: "grant-metric"; metric: MetricGroup }
  | { kind: "revoke-metric"; metric: MetricGroup };

function formatPersonLabel(fullName?: string, username?: string): string {
  const cleanName = fullName?.trim();
  const cleanUser = username?.trim();
  if (cleanName && cleanUser && cleanName !== cleanUser) {
    return `${cleanName} (${cleanUser})`;
  }
  return cleanName || cleanUser || "";
}

export function OpsScopeSection({
  userId,
  username,
  fullName,
  effectivePermissionCodes,
  deps,
}: OpsScopeSectionProps) {
  const api = { ...defaultOpsScopeApiDeps, ...deps };
  const t = useTranslations("opsScope");
  const commonT = useTranslations("common");
  const locale = useLocale();
  const queryClient = useQueryClient();

  const [pendingAction, setPendingAction] = useState<PendingScopeAction | null>(null);
  const [dialogError, setDialogError] = useState<string | null>(null);

  const scopeQuery = useQuery({
    queryKey: OPS_SCOPE_QUERY_KEYS.user(userId),
    queryFn: () => api.getUserOpsScope(userId),
    enabled: Boolean(userId),
    retry: false,
  });

  const canGrantSupport = Boolean(scopeQuery.data?.canGrantSupportGroup);

  const grantableQuery = useQuery({
    queryKey: OPS_SCOPE_QUERY_KEYS.grantable(userId),
    queryFn: () => api.listGrantableSupportGroups(userId),
    enabled: Boolean(userId) && canGrantSupport,
    retry: false,
  });

  const mutation = useMutation({
    mutationFn: async ({
      action,
      reason,
    }: {
      action: PendingScopeAction;
      reason: string;
    }) => {
      switch (action.kind) {
        case "grant-group":
          return api.grantUserOpsScope(userId, {
            kind: "QUEUE",
            groupId: action.group.id,
            reason,
          });
        case "revoke-group":
          return api.revokeUserOpsScope(userId, {
            kind: "QUEUE",
            groupId: action.group.id,
            reason,
          });
        case "grant-metric":
          return api.grantUserOpsScope(userId, {
            kind: "METRIC",
            metricGroup: action.metric,
            reason,
          });
        case "revoke-metric":
          return api.revokeUserOpsScope(userId, {
            kind: "METRIC",
            metricGroup: action.metric,
            reason,
          });
      }
    },
    onSuccess: async (result, { action }) => {
      if (result.scope) {
        queryClient.setQueryData(OPS_SCOPE_QUERY_KEYS.user(userId), result.scope);
      } else {
        await queryClient.invalidateQueries({ queryKey: OPS_SCOPE_QUERY_KEYS.user(userId) });
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: OPS_SCOPE_QUERY_KEYS.grantable(userId) }),
        queryClient.invalidateQueries({ queryKey: ["users", "audit", userId] }),
      ]);
      setPendingAction(null);
      setDialogError(null);

      const changed = result.changed !== false;
      const targetName =
        action.kind === "grant-group" || action.kind === "revoke-group"
          ? groupLabel(action.group, locale)
          : t(`metrics.${action.metric}.name`);

      if (action.kind === "grant-group") {
        if (changed) notify.success(t("toasts.grantGroupSuccess", { name: targetName }));
        else notify.info(t("toasts.alreadyGrantedGroup", { name: targetName }));
      } else if (action.kind === "revoke-group") {
        if (changed) notify.success(t("toasts.revokeGroupSuccess", { name: targetName }));
        else notify.info(t("toasts.alreadyRevokedGroup", { name: targetName }));
      } else if (action.kind === "grant-metric") {
        if (changed) notify.success(t("toasts.grantMetricSuccess", { name: targetName }));
        else notify.info(t("toasts.alreadyGrantedMetric", { name: targetName }));
      } else {
        if (changed) notify.success(t("toasts.revokeMetricSuccess", { name: targetName }));
        else notify.info(t("toasts.alreadyRevokedMetric", { name: targetName }));
      }
    },
    onError: (error) => {
      const code = error instanceof UsersApiError ? error.code : undefined;
      const status = getErrorStatus(error);
      if (code === "SUPPORT_GROUP_INACTIVE") {
        setDialogError(t("errors.groupInactive"));
        void queryClient.invalidateQueries({ queryKey: OPS_SCOPE_QUERY_KEYS.grantable(userId) });
        void queryClient.invalidateQueries({ queryKey: OPS_SCOPE_QUERY_KEYS.user(userId) });
        return;
      }
      if (code === "OPS_SCOPE_TARGET_INACTIVE") {
        setDialogError(t("errors.targetInactive"));
        void queryClient.invalidateQueries({ queryKey: OPS_SCOPE_QUERY_KEYS.user(userId) });
        return;
      }
      if (status === 403) {
        setDialogError(t("errors.forbidden"));
        return;
      }
      setDialogError(t("errors.generic"));
    },
  });

  const grantableGroups = useMemo(() => grantableQuery.data ?? [], [grantableQuery.data]);
  const grantableOptions = useMemo(
    () =>
      grantableGroups
        .filter((group): group is SupportGroupOption & { id: string } => Boolean(group.id))
        .map((group) => {
          const primary = groupLabel(group, locale);
          const secondary = groupSecondaryLabel(group, locale);
          return {
            value: group.id,
            textValue: groupSearchText(group) || primary,
            label: (
              <span className="flex min-w-0 flex-col">
                <span className="font-medium break-words text-text">{primary}</span>
                {secondary && (
                  <span className="text-caption break-words text-text-muted">{secondary}</span>
                )}
              </span>
            ),
          };
        }),
    [grantableGroups, locale],
  );

  if (scopeQuery.isPending) {
    return (
      <Card padding="md" data-slot="ops-scope-section" className="flex flex-col gap-3">
        <Skeleton className="h-6 w-48" />
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
          <Skeleton className="h-44 w-full" />
          <Skeleton className="h-44 w-full" />
        </div>
      </Card>
    );
  }

  if (scopeQuery.isError) {
    const status = getErrorStatus(scopeQuery.error);
    if (status === 403 || status === 404) {
      return null;
    }
    return (
      <Card padding="md" data-slot="ops-scope-section">
        <EmptyState
          icon={<TriangleAlert />}
          title={t("errors.loadTitle")}
          description={t("errors.loadDescription")}
          action={
            <Button variant="secondary" onClick={() => void scopeQuery.refetch()}>
              {commonT("retry")}
            </Button>
          }
        />
      </Card>
    );
  }

  const scope = scopeQuery.data;
  if (!scope) {
    return null;
  }

  const supportGroups = scope.supportGroups ?? [];
  const metricGroups = scope.metricGroups ?? [];
  const manageableMetrics = new Set(scope.manageableMetricGroups ?? []);
  const isDeleted = Boolean(scope.targetDeleted);
  const isInactive = !isDeleted && scope.targetActive === false;
  const isActive = !isDeleted && !isInactive;
  const canAnyWrite = Boolean(
    scope.canGrantSupportGroup ||
      scope.canRevokeSupportGroup ||
      scope.canGrantMetricGroup ||
      scope.canRevokeMetricGroup,
  );

  const permSet = effectivePermissionCodes ? new Set(effectivePermissionCodes) : null;
  const supportNotes: string[] = [];
  if (isActive && permSet && supportGroups.length > 0) {
    const hasSupportView = permSet.has("SUPPORT.VIEW");
    const hasSupportModify = permSet.has("SUPPORT.MODIFY");
    const hasReportView = permSet.has("REPORT.VIEW");
    const hasSupportMetric = metricGroups.includes("SUPPORT");

    if (!hasSupportView) {
      supportNotes.push(t("notes.missingSupportView"));
    } else if (!hasSupportModify) {
      supportNotes.push(t("notes.missingSupportModify"));
    }
    if (hasSupportMetric && hasReportView) {
      supportNotes.push(t("notes.supportReportTotals"));
    }
  }

  const showMissingReportViewNote =
    isActive && permSet !== null && metricGroups.length > 0 && !permSet.has("REPORT.VIEW");

  const personLabel = formatPersonLabel(fullName, username);

  function openDialog(action: PendingScopeAction) {
    setDialogError(null);
    setPendingAction(action);
  }

  function renderDialog() {
    if (!pendingAction) return null;

    let title: string;
    let description: string;
    let confirmLabel: string;
    let tone: "primary" | "danger";

    switch (pendingAction.kind) {
      case "grant-group": {
        const name = groupLabel(pendingAction.group, locale);
        title = t("dialogs.grantGroupTitle");
        description = t("dialogs.grantGroupDescription", { person: personLabel, name });
        confirmLabel = t("dialogs.grantGroupConfirm");
        tone = "primary";
        break;
      }
      case "revoke-group": {
        const name = groupLabel(pendingAction.group, locale);
        title = t("dialogs.revokeGroupTitle");
        description = t("dialogs.revokeGroupDescription", { person: personLabel, name });
        confirmLabel = t("dialogs.revokeGroupConfirm");
        tone = "danger";
        break;
      }
      case "grant-metric": {
        const name = t(`metrics.${pendingAction.metric}.name`);
        title = t("dialogs.grantMetricTitle");
        description = t("dialogs.grantMetricDescription", { person: personLabel, name });
        confirmLabel = t("dialogs.grantMetricConfirm");
        tone = "primary";
        break;
      }
      case "revoke-metric": {
        const name = t(`metrics.${pendingAction.metric}.name`);
        title = t("dialogs.revokeMetricTitle");
        description = t("dialogs.revokeMetricDescription", { person: personLabel, name });
        confirmLabel = t("dialogs.revokeMetricConfirm");
        tone = "danger";
        break;
      }
    }

    return (
      <ReasonDialog
        open
        onOpenChange={(open) => {
          if (!open) {
            setPendingAction(null);
            setDialogError(null);
          }
        }}
        title={title}
        description={description}
        confirmLabel={confirmLabel}
        tone={tone}
        loading={mutation.isPending}
        error={dialogError}
        onConfirm={(reason) => {
          setDialogError(null);
          mutation.mutate({ action: pendingAction, reason });
        }}
      />
    );
  }

  return (
    <Card padding="md" data-slot="ops-scope-section" className="flex flex-col gap-4">
      <div className="flex flex-col gap-1">
        <h2 className="text-title font-semibold text-text">{t("title")}</h2>
        {isActive && <p className="text-body text-text-muted">{t("description")}</p>}
      </div>

      {isDeleted ? (
        <div
          role="status"
          className="rounded-lg border border-border bg-neutral-bg px-4 py-3 text-body text-neutral"
        >
          {t("banners.deleted")}
        </div>
      ) : isInactive ? (
        <div
          role="status"
          className="rounded-lg border border-border bg-neutral-bg px-4 py-3 text-body text-neutral"
        >
          {t("banners.inactive")}
        </div>
      ) : !canAnyWrite ? (
        <div
          role="status"
          className="flex items-start gap-2.5 rounded-lg border border-info/30 bg-info-bg px-4 py-3 text-body text-info"
        >
          <Info aria-hidden className="mt-0.5 size-4 shrink-0" />
          <span>{t("banners.readOnly")}</span>
        </div>
      ) : null}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <div className="flex flex-col gap-3 rounded-lg border border-border p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-baseline gap-2">
              <h3 className="text-body font-semibold text-text">{t("supportGroupsTitle")}</h3>
              <span className="text-caption text-text-muted tabular-nums">
                {t("supportGroupsCount", { count: supportGroups.length })}
              </span>
            </div>

            {scope.canGrantSupportGroup ? (
              <ComboboxMenu
                align="end"
                aria-label={t("addGroupListLabel")}
                options={grantableOptions}
                labels={{
                  filterPlaceholder: t("addGroupSearchPlaceholder"),
                  filterLabel: t("addGroupSearchLabel"),
                  noMatch: t("addGroupEmpty"),
                }}
                onSelect={(groupId) => {
                  const chosen = grantableGroups.find((group) => group.id === groupId);
                  if (chosen) {
                    openDialog({ kind: "grant-group", group: chosen });
                  }
                }}
                trigger={
                  <Button type="button" size="sm" variant="soft">
                    <Plus aria-hidden />
                    {t("addGroupButton")}
                  </Button>
                }
              />
            ) : !isActive && scope.canRevokeSupportGroup ? (
              <Tooltip content={t("addGroupDisabledTooltip")}>
                <span className="inline-flex">
                  <Button type="button" size="sm" variant="soft" disabled>
                    <Plus aria-hidden />
                    {t("addGroupButton")}
                  </Button>
                </span>
              </Tooltip>
            ) : null}
          </div>

          {supportGroups.length === 0 ? (
            <p className="text-body text-text-muted">{t("supportGroupsEmpty")}</p>
          ) : (
            <ul className="m-0 flex list-none flex-col gap-2.5 p-0">
              {supportGroups.map((group) => {
                const primary = groupLabel(group, locale);
                const secondary = groupSecondaryLabel(group, locale);
                return (
                  <li
                    key={group.id}
                    className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 rounded-md border border-border bg-surface p-3"
                  >
                    <div className="min-w-0 flex-[1_1_11rem]">
                      <div className="font-semibold break-words text-text">{primary}</div>
                      {secondary && (
                        <div className="text-caption break-words text-text-muted">{secondary}</div>
                      )}
                    </div>
                    <div className="ml-auto flex shrink-0 items-center gap-1.5">
                      {group.intake && <StatusChip tone="info">{t("intakeBadge")}</StatusChip>}
                      {group.active === false && (
                        <StatusChip tone="neutral">{t("suspendedBadge")}</StatusChip>
                      )}
                      {group.canRevoke && (
                        <IconButton
                          icon={<X />}
                          tone="danger"
                          aria-label={t("removeGroupAria", { name: primary })}
                          tooltip={t("removeGroupTooltip")}
                          onClick={() => openDialog({ kind: "revoke-group", group })}
                        />
                      )}
                    </div>
                  </li>
                );
              })}
            </ul>
          )}

          {supportNotes.length > 0 && (
            <div className="mt-auto flex flex-col gap-1 text-caption text-text-muted">
              {supportNotes.map((note) => (
                <p key={note}>{note}</p>
              ))}
            </div>
          )}
        </div>

        <div className="flex flex-col gap-3 rounded-lg border border-border p-4">
          <h3 className="text-body font-semibold text-text">{t("reportGroupsTitle")}</h3>
          <ul className="m-0 flex list-none flex-col gap-2.5 p-0">
            {METRIC_GROUP_ORDER.map((metric) => {
              const granted = metricGroups.includes(metric);
              const name = t(`metrics.${metric}.name`);
              const description = t(`metrics.${metric}.description`);
              const canManage =
                manageableMetrics.has(metric) &&
                Boolean(scope.canGrantMetricGroup || scope.canRevokeMetricGroup);
              const switchDisabled = granted
                ? !scope.canRevokeMetricGroup
                : !isActive || !scope.canGrantMetricGroup;

              return (
                <li
                  key={metric}
                  className="flex flex-wrap items-center justify-between gap-x-3 gap-y-2 rounded-md border border-border bg-surface p-3"
                >
                  <div className="min-w-0 flex-[1_1_11rem]">
                    <div className="font-semibold break-words text-text">{name}</div>
                    <div className="text-caption break-words text-text-muted">{description}</div>
                  </div>
                  <div className="ml-auto flex shrink-0 items-center gap-2">
                    {canManage ? (
                      <>
                        <span className="text-caption text-text-muted">
                          {granted ? t("statusOn") : t("statusOff")}
                        </span>
                        <Switch
                          checked={granted}
                          disabled={switchDisabled}
                          aria-label={t("metricSwitchAria", {
                            action: granted
                              ? t("dialogs.revokeMetricConfirm")
                              : t("dialogs.grantMetricConfirm"),
                            name,
                          })}
                          onCheckedChange={(checked) =>
                            openDialog({
                              kind: checked ? "grant-metric" : "revoke-metric",
                              metric,
                            })
                          }
                        />
                      </>
                    ) : (
                      <StatusChip tone={granted ? "success" : "neutral"}>
                        {granted ? t("statusOn") : t("statusOff")}
                      </StatusChip>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>

          {showMissingReportViewNote && (
            <p className="mt-auto text-caption text-text-muted">{t("notes.missingReportView")}</p>
          )}
        </div>
      </div>

      {renderDialog()}
    </Card>
  );
}
