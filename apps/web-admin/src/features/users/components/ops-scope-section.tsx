"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import type { components } from "@thi360/api-client";
import { Card, ConfirmDialog, Switch } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { createBrowserApiClient } from "@/lib/api/client";
import { toUsersApiError } from "../api";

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
  user: (userId: string) => ["users", "ops-scope", userId] as const,
  grantable: (userId: string) => ["users", "ops-scope", userId, "grantable-groups"] as const,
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

export function OpsScopeSection({
  userId,
  username,
  fullName,
  deps,
}: OpsScopeSectionProps) {
  const api = { ...defaultOpsScopeApiDeps, ...deps };
  const t = useTranslations("opsScope");
  const reasonT = useTranslations("supportGroups.reasonDialog");
  const [pendingMetric, setPendingMetric] = useState<MetricGroup | null>(null);

  const scopeQuery = useQuery({
    queryKey: OPS_SCOPE_QUERY_KEYS.user(userId),
    queryFn: () => api.getUserOpsScope(userId),
    enabled: Boolean(userId),
  });

  const grantMutation = useMutation({
    mutationFn: (payload: OpsScopeMutationRequest) => api.grantUserOpsScope(userId, payload),
    onSuccess: () => {
      setPendingMetric(null);
    },
  });

  const scope = scopeQuery.data;
  if (!scope) {
    return null;
  }

  const metricGroups = scope.metricGroups ?? [];
  const personLabel =
    fullName && username ? `${fullName} (${username})` : fullName || username || "";

  return (
    <Card padding="md" className="flex flex-col gap-4">
      <h2 className="text-title font-semibold text-text">{t("title")}</h2>
      <div className="flex flex-col gap-2">
        {METRIC_GROUP_ORDER.map((metric) => {
          const granted = metricGroups.includes(metric);
          const label = t(`metrics.${metric}.name`);
          return (
            <div key={metric} className="flex items-center justify-between gap-3">
              <span>{label}</span>
              <Switch
                checked={granted}
                aria-label={t("metricSwitchAria", {
                  action: granted ? t("dialogs.revokeMetricConfirm") : t("dialogs.grantMetricConfirm"),
                  name: label,
                })}
                onCheckedChange={(checked) => {
                  if (checked) setPendingMetric(metric);
                }}
              />
            </div>
          );
        })}
      </div>

      {pendingMetric && (
        <ConfirmDialog
          open
          onOpenChange={(open) => {
            if (!open) setPendingMetric(null);
          }}
          title={t("dialogs.grantMetricTitle")}
          description={t("dialogs.grantMetricDescription", {
            person: personLabel,
            name: t(`metrics.${pendingMetric}.name`),
          })}
          confirmLabel={t("dialogs.grantMetricConfirm")}
          reasonLabel={reasonT("label")}
          tone="primary"
          onConfirm={(reason) => {
            grantMutation.mutate({ kind: "METRIC", metricGroup: pendingMetric, reason });
          }}
        />
      )}
    </Card>
  );
}
