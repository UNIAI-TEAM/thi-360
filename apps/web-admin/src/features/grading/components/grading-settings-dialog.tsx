"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import {
  Button,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  EmptyState,
  FormField,
  Input,
  notify,
  Skeleton,
} from "@thi360/ui";
import { Save, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useMemo, useRef, useState } from "react";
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
import type { GradingSettingsResponse } from "../types";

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

export interface GradingSettingsDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  deps?: Partial<GradingApiDeps>;
}

export function GradingSettingsDialog({
  open,
  onOpenChange,
  deps,
}: GradingSettingsDialogProps) {
  const t = useTranslations("grading.settings");
  const tErrors = useTranslations("grading.errors");
  const sessionState = useSession();
  const { permissions } = usePermissions();
  const canManage = canManageGrading(permissions, isPlatformAdminSession(sessionState));
  const api = useMemo(() => ({ ...defaultGradingApiDeps, ...deps }), [deps]);

  const settingsQuery = useGradingSettings(open && canManage, api);
  const updateMutation = useUpdateGradingSettings(api);

  const [prevOpen, setPrevOpen] = useState(open);
  const [openSession, setOpenSession] = useState(0);

  if (open !== prevOpen) {
    setPrevOpen(open);
    if (open) {
      setOpenSession((current) => current + 1);
    }
  }

  function handleOpenChange(next: boolean) {
    if (!next && updateMutation.isPending) return;
    onOpenChange(next);
  }

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent size="md" closeLabel={t("close")}>
        <DialogHeader>
          <DialogTitle>{t("title")}</DialogTitle>
          <DialogDescription>{t("description")}</DialogDescription>
        </DialogHeader>

        {settingsQuery.isPending ? (
          <>
            <div
              role="status"
              aria-busy="true"
              aria-label={t("loading")}
              className="flex flex-col gap-3 py-1"
            >
              <Skeleton className="h-5 w-48" />
              <Skeleton className="h-10 w-40" />
              <Skeleton className="h-4 w-64 max-w-full" />
            </div>
            <DialogFooter>
              <Button type="button" variant="secondary" onClick={() => handleOpenChange(false)}>
                {t("close")}
              </Button>
            </DialogFooter>
          </>
        ) : settingsQuery.isError || !settingsQuery.data ? (
          <>
            <EmptyState
              icon={<TriangleAlert />}
              headingLevel={3}
              title={t("errorTitle")}
              description={resolveGradingErrorMessage(settingsQuery.error, tErrors)}
              action={
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() => void settingsQuery.refetch()}
                >
                  {t("retry")}
                </Button>
              }
            />
            <DialogFooter>
              <Button type="button" variant="secondary" onClick={() => handleOpenChange(false)}>
                {t("close")}
              </Button>
            </DialogFooter>
          </>
        ) : (
          <GradingSettingsForm
            key={openSession}
            open={open}
            settings={settingsQuery.data}
            isSaving={updateMutation.isPending}
            onSave={(days, version) =>
              updateMutation.mutateAsync({ defaultWorkingDays: days, version })
            }
            onRefetch={() => void settingsQuery.refetch()}
            onClose={() => handleOpenChange(false)}
          />
        )}
      </DialogContent>
    </Dialog>
  );
}

interface GradingSettingsFormProps {
  open: boolean;
  settings: GradingSettingsResponse;
  isSaving: boolean;
  onSave: (defaultWorkingDays: number, version: number) => Promise<GradingSettingsResponse>;
  onRefetch: () => void;
  onClose: () => void;
}

function GradingSettingsForm({
  open,
  settings,
  isSaving,
  onSave,
  onRefetch,
  onClose,
}: GradingSettingsFormProps) {
  const t = useTranslations("grading.settings");
  const tErrors = useTranslations("grading.errors");
  const inputRef = useRef<HTMLInputElement | null>(null);
  const [serverError, setServerError] = useState<string | null>(null);

  const form = useForm<SettingsFormValues>({
    resolver: zodResolver(settingsSchema),
    mode: "onTouched",
    defaultValues: {
      defaultWorkingDays: String(settings.defaultWorkingDays),
    },
  });

  const { register, handleSubmit, reset, formState } = form;

  useEffect(() => {
    reset({ defaultWorkingDays: String(settings.defaultWorkingDays) });
  }, [settings.defaultWorkingDays, settings.version, reset]);

  useEffect(() => {
    if (open) {
      inputRef.current?.focus();
    }
  }, [open]);

  const onSubmit = handleSubmit(async (values) => {
    if (!formState.isDirty || isSaving) return;
    setServerError(null);
    const days = Number.parseInt(values.defaultWorkingDays.trim(), 10);
    try {
      const updated = await onSave(days, settings.version);
      reset({ defaultWorkingDays: String(updated.defaultWorkingDays) });
      onClose();
      notify.success(t("saved"));
    } catch (error) {
      const code = gradingErrorCode(error);
      const status = getErrorStatus(error);
      setServerError(resolveGradingErrorMessage(error, tErrors));
      if (code === "VERSION_CONFLICT" || status === 409 || status === 412) {
        onRefetch();
      }
    }
  });

  const fieldErrorKey = formState.errors.defaultWorkingDays?.message;
  const fieldError = fieldErrorKey
    ? t(`validation.${fieldErrorKey}`, { min: MIN_WORKING_DAYS, max: MAX_WORKING_DAYS })
    : undefined;

  const { ref: registerRef, onChange: registerOnChange, ...workingDaysField } =
    register("defaultWorkingDays");

  return (
    <form noValidate onSubmit={(event) => void onSubmit(event)} className="flex flex-col gap-4">
      <FormField
        label={t("workingDaysLabel")}
        hint={t("workingDaysHint", { min: MIN_WORKING_DAYS, max: MAX_WORKING_DAYS })}
        error={fieldError}
      >
        {(controlProps) => (
          <div className="flex flex-wrap items-center gap-2">
            <Input
              {...controlProps}
              {...workingDaysField}
              ref={(element) => {
                registerRef(element);
                inputRef.current = element;
              }}
              onChange={(event) => {
                if (serverError) setServerError(null);
                void registerOnChange(event);
              }}
              inputMode="numeric"
              autoComplete="off"
              disabled={isSaving}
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

      <DialogFooter>
        <Button type="button" variant="secondary" disabled={isSaving} onClick={onClose}>
          {t("cancel")}
        </Button>
        <Button type="submit" loading={isSaving} disabled={!formState.isDirty}>
          <Save aria-hidden />
          <span>{t("save")}</span>
        </Button>
      </DialogFooter>
    </form>
  );
}
