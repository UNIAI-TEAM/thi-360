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
  FormField,
  Input,
  notify,
} from "@thi360/ui";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useMemo, useRef, useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import {
  primaryGroupName,
  SUPPORT_GROUP_NAME_MAX_LENGTH,
  SupportGroupsApiError,
  type SupportGroup,
  type SupportGroupsApiDeps,
} from "./api";

export interface GroupFormDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  editingGroup: SupportGroup | null;
  groupMissing?: boolean;
  deps: Pick<SupportGroupsApiDeps, "createSupportGroup" | "updateSupportGroup">;
  onSaved: (group: SupportGroup) => void;
  onVersionConflict: () => void | Promise<void>;
}

interface FormValues {
  nameVi: string;
  nameEn: string;
}

interface GroupFormBodyProps {
  editingGroup: SupportGroup | null;
  groupMissing: boolean;
  deps: Pick<SupportGroupsApiDeps, "createSupportGroup" | "updateSupportGroup">;
  onClose: () => void;
  onSaved: (group: SupportGroup) => void;
  onVersionConflict: () => void | Promise<void>;
  onBusyChange: (busy: boolean) => void;
}

function GroupFormBody({
  editingGroup,
  groupMissing,
  deps,
  onClose,
  onSaved,
  onVersionConflict,
  onBusyChange,
}: GroupFormBodyProps) {
  const t = useTranslations("supportGroups");
  const locale = useLocale();
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const pendingFocusRef = useRef<keyof FormValues | null>(null);

  const schema = useMemo(() => {
    const requiredMsg = t("form.nameRequired");
    const tooLongMsg = t("form.nameTooLong", { max: SUPPORT_GROUP_NAME_MAX_LENGTH });
    const nameField = z
      .string()
      .transform((value) => value.trim())
      .refine((value) => value.length > 0, { message: requiredMsg })
      .refine((value) => value.length <= SUPPORT_GROUP_NAME_MAX_LENGTH, { message: tooLongMsg });
    return z.object({ nameVi: nameField, nameEn: nameField });
  }, [t]);

  const {
    register,
    handleSubmit,
    setError,
    setFocus,
    formState: { errors },
  } = useForm<FormValues>({
    mode: "onTouched",
    resolver: zodResolver(schema),
    defaultValues: {
      nameVi: editingGroup?.nameVi ?? "",
      nameEn: editingGroup?.nameEn ?? "",
    },
  });

  useEffect(() => {
    if (!submitting && pendingFocusRef.current) {
      const field = pendingFocusRef.current;
      pendingFocusRef.current = null;
      setFocus(field);
    }
  }, [setFocus, submitting]);

  const isEdit = editingGroup !== null;
  const nameHint = t("form.nameHint", { max: SUPPORT_GROUP_NAME_MAX_LENGTH });

  const onSubmit = async (values: FormValues) => {
    if (groupMissing) return;
    pendingFocusRef.current = null;
    setSubmitError(null);
    setSubmitting(true);
    onBusyChange(true);
    try {
      const saved = isEdit
        ? await deps.updateSupportGroup(editingGroup.id, {
            nameVi: values.nameVi,
            nameEn: values.nameEn,
            version: editingGroup.version,
          })
        : await deps.createSupportGroup({
            nameVi: values.nameVi,
            nameEn: values.nameEn,
          });
      notify.success(
        t(isEdit ? "form.editSuccess" : "form.createSuccess", {
          name: primaryGroupName(saved, locale),
        }),
      );
      onSaved(saved);
      onClose();
    } catch (error) {
      if (error instanceof SupportGroupsApiError) {
        if (error.code === "SUPPORT_GROUP_NAME_TAKEN") {
          let firstField: keyof FormValues | null = null;
          for (const fieldError of error.fieldErrors) {
            if (fieldError.field === "nameVi" || fieldError.field === "nameEn") {
              setError(
                fieldError.field,
                { type: "server", message: t("form.nameTaken") },
                { shouldFocus: firstField === null },
              );
              firstField ??= fieldError.field;
            }
          }
          if (firstField) {
            pendingFocusRef.current = firstField;
          } else {
            setSubmitError(t("form.nameTaken"));
          }
        } else if (error.code === "VERSION_CONFLICT") {
          setSubmitError(t("errors.versionConflict"));
          try {
            await onVersionConflict();
          } catch {
            // Keep the conflict alert visible when background refetch fails.
          }
        } else if (error.httpStatus === 404) {
          setSubmitError(t("errors.groupNotFound"));
        } else if (error.httpStatus === 400 && error.fieldErrors.length > 0) {
          let firstField: keyof FormValues | null = null;
          for (const fieldError of error.fieldErrors) {
            if (fieldError.field === "nameVi" || fieldError.field === "nameEn") {
              const message =
                fieldError.code === "SIZE"
                  ? t("form.nameTooLong", { max: SUPPORT_GROUP_NAME_MAX_LENGTH })
                  : fieldError.code === "NOT_BLANK"
                    ? t("form.nameRequired")
                    : t("errors.validation");
              setError(
                fieldError.field,
                { type: "server", message },
                { shouldFocus: firstField === null },
              );
              firstField ??= fieldError.field;
            }
          }
          if (firstField) {
            pendingFocusRef.current = firstField;
          } else {
            setSubmitError(t("errors.validation"));
          }
        } else if (error.httpStatus === 403) {
          setSubmitError(t("errors.forbidden"));
        } else {
          setSubmitError(t("errors.generic"));
        }
      } else {
        setSubmitError(t("errors.generic"));
      }
    } finally {
      setSubmitting(false);
      onBusyChange(false);
    }
  };

  return (
    <form onSubmit={(event) => void handleSubmit(onSubmit)(event)} noValidate className="flex flex-col gap-4">
      <DialogHeader>
        <DialogTitle>{t(isEdit ? "form.editTitle" : "form.createTitle")}</DialogTitle>
        <DialogDescription>
          {t(isEdit ? "form.editDescription" : "form.createDescription")}
        </DialogDescription>
      </DialogHeader>

      <FormField
        label={t("form.nameViLabel")}
        required
        hint={errors.nameVi ? undefined : nameHint}
        error={errors.nameVi?.message}
      >
        {(field) => <Input {...field} {...register("nameVi")} disabled={submitting} />}
      </FormField>

      <FormField
        label={t("form.nameEnLabel")}
        required
        hint={errors.nameEn ? undefined : nameHint}
        error={errors.nameEn?.message}
      >
        {(field) => <Input {...field} {...register("nameEn")} disabled={submitting} />}
      </FormField>

      {groupMissing || submitError ? (
        <div
          role="alert"
          className="rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger motion-safe:animate-content-in"
        >
          {groupMissing ? t("errors.groupNotFound") : submitError}
        </div>
      ) : null}

      <DialogFooter>
        <Button type="button" variant="secondary" disabled={submitting} onClick={onClose}>
          {t("form.cancel")}
        </Button>
        <Button type="submit" variant="primary" loading={submitting} disabled={groupMissing}>
          {t(isEdit ? "form.editSubmit" : "form.createSubmit")}
        </Button>
      </DialogFooter>
    </form>
  );
}

export function GroupFormDialog({
  open,
  onOpenChange,
  editingGroup,
  groupMissing = false,
  deps,
  onSaved,
  onVersionConflict,
}: GroupFormDialogProps) {
  const t = useTranslations("supportGroups.form");
  const [busy, setBusy] = useState(false);

  return (
    <Dialog open={open} onOpenChange={(next) => (busy && !next ? undefined : onOpenChange(next))}>
      <DialogContent closeLabel={t("close")}>
        {open ? (
          <GroupFormBody
            key={editingGroup ? editingGroup.id : "create"}
            editingGroup={editingGroup}
            groupMissing={groupMissing}
            deps={deps}
            onClose={() => onOpenChange(false)}
            onSaved={onSaved}
            onVersionConflict={onVersionConflict}
            onBusyChange={setBusy}
          />
        ) : null}
      </DialogContent>
    </Dialog>
  );
}
