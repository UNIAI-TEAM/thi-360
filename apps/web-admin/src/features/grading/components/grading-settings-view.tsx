"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { Button, Card, EmptyState, FormField, Input, notify, Skeleton } from "@thi360/ui";
import { Save, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useMemo, useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { getErrorStatus } from "@/lib/api/query-client";
import {
  defaultGradingApiDeps,
  gradingErrorCode,
  resolveGradingErrorMessage,
  type GradingApiDeps,
} from "../api";
import { canManageGrading, isPlatformAdminSession } from "../grading-tabs";
import { useGradingSettings, useUpdateGradingSettings } from "../queries";

export const MIN_WORKING_DAYS = 1;
export const MAX_WORKING_DAYS = 30;

interface SettingsFormValues {
  defaultWorkingDays: string;
}

const settingsSchema = z.object({
  defaultWorkingDays: z
    .string()
    .trim()
    .refine((value) => /^\d+$/.test(value), { message: "invalid" })
    .refine(
      (value) => {
        const parsed = Number.parseInt(value, 10);
        return parsed >= MIN_WORKING_DAYS && parsed <= MAX_WORKING_DAYS;
      },
      { message: "outOfRange" },
    ),
});

export interface GradingSettingsViewProps {
  deps?: Partial<GradingApiDeps>;
}

export function GradingSettingsView({ deps }: GradingSettingsViewProps) {
  const t = useTranslations("grading.settings");
  const tErrors = useTranslations("grading.errors");
  const sessionState = useSession();
  const { permissions } = usePermissions();
  const canManage = canManageGrading(permissions, isPlatformAdminSession(sessionState));
  const api = useMemo(() => ({ ...defaultGradingApiDeps, ...deps }), [deps]);

  const settingsQuery = useGradingSettings(canManage, api);
  const updateMutation = useUpdateGradingSettings(api);
  const [serverError, setServerError] = useState<string | null>(null);

  const form = useForm<SettingsFormValues>({
    resolver: zodResolver(settingsSchema),
    mode: "onTouched",
    defaultValues: {
      defaultWorkingDays: String(settingsQuery.data?.defaultWorkingDays ?? 3),
    },
  });

  const { register, handleSubmit, reset, formState } = form;

  useEffect(() => {
    if (settingsQuery.data) {
      reset({ defaultWorkingDays: String(settingsQuery.data.defaultWorkingDays) });
    }
  }, [settingsQuery.data, reset]);

  const onSubmit = handleSubmit(async (values) => {
    if (!settingsQuery.data) return;
    setServerError(null);
    const days = Number.parseInt(values.defaultWorkingDays.trim(), 10);
    try {
      const updated = await updateMutation.mutateAsync({
        defaultWorkingDays: days,
        version: settingsQuery.data.version,
      });
      reset({ defaultWorkingDays: String(updated.defaultWorkingDays) });
      notify.success(t("saved"));
    } catch (error) {
      const code = gradingErrorCode(error);
      const status = getErrorStatus(error);
      setServerError(resolveGradingErrorMessage(error, tErrors));
      if (code === "VERSION_CONFLICT" || status === 409 || status === 412) {
        void settingsQuery.refetch();
      }
    }
  });

  if (settingsQuery.isPending) {
    return (
      <Card padding="md">
        <div role="status" aria-busy="true" aria-label={t("loading")} className="flex flex-col gap-4">
          <Skeleton className="h-6 w-56" />
          <Skeleton className="h-10 w-40" />
          <Skeleton className="h-9 w-28" />
        </div>
      </Card>
    );
  }

  if (settingsQuery.isError || !settingsQuery.data) {
    return (
      <Card padding="md">
        <EmptyState
          icon={<TriangleAlert />}
          headingLevel={2}
          title={t("errorTitle")}
          description={resolveGradingErrorMessage(settingsQuery.error, tErrors)}
          action={
            <Button type="button" variant="secondary" onClick={() => void settingsQuery.refetch()}>
              {t("retry")}
            </Button>
          }
        />
      </Card>
    );
  }

  const fieldErrorKey = formState.errors.defaultWorkingDays?.message;
  const fieldError = fieldErrorKey
    ? t(`validation.${fieldErrorKey}`, { min: MIN_WORKING_DAYS, max: MAX_WORKING_DAYS })
    : undefined;

  return (
    <Card padding="md" className="max-w-xl">
      <form noValidate onSubmit={(event) => void onSubmit(event)} className="flex flex-col gap-4">
        <header className="flex flex-col gap-1">
          <h2 className="text-h3 font-bold text-text">{t("title")}</h2>
          <p className="text-body text-text-secondary">{t("description")}</p>
        </header>

        <FormField
          label={t("workingDaysLabel")}
          hint={t("workingDaysHint", { min: MIN_WORKING_DAYS, max: MAX_WORKING_DAYS })}
          error={fieldError}
        >
          {(controlProps) => (
            <div className="flex items-center gap-2">
              <Input
                {...controlProps}
                {...register("defaultWorkingDays")}
                inputMode="numeric"
                autoComplete="off"
                className="w-28"
              />
              <span className="text-body text-text-muted">{t("workingDaysUnit")}</span>
            </div>
          )}
        </FormField>

        {serverError && (
          <p
            role="alert"
            className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
          >
            {serverError}
          </p>
        )}

        <div className="flex justify-end border-t border-border pt-3">
          <Button type="submit" loading={updateMutation.isPending} disabled={!formState.isDirty}>
            <Save />
            <span>{t("save")}</span>
          </Button>
        </div>
      </form>
    </Card>
  );
}
