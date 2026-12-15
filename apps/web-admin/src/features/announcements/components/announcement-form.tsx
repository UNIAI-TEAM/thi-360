"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import {
  Button,
  Card,
  ConfirmDialog,
  DateTimeField,
  FormField,
  Input,
  Label,
  Textarea,
  cn,
  focusRing,
  formatDateTime,
  notify,
  randomUuid,
} from "@thi360/ui";
import { AlertTriangle, Send } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { type ReactNode, useId, useMemo, useRef, useState } from "react";
import { Controller, useForm, useWatch } from "react-hook-form";

import {
  announcementErrorCode,
  announcementFieldErrors,
  isRetryableCreateError,
  resolveAnnouncementErrorMessage,
  resolveFieldErrorMessage,
} from "../errors";
import {
  useCreateAnnouncementMutation,
  useEstimateAnnouncementMutation,
  useUpdateAnnouncementMutation,
} from "../queries";
import {
  MAX_BODY_CODE_POINTS,
  MAX_TITLE_CODE_POINTS,
  type AnnouncementFormValues,
  countCodePoints,
  createAnnouncementFormSchema,
  defaultCreateFormValues,
  toAnnouncementRequest,
  toFormValues,
  toUpdateAnnouncementRequest,
  trimUnicodeWhitespace,
} from "../schema";
import type {
  AnnouncementDetail,
  AnnouncementRequest,
  AudienceType,
  TimingMode,
} from "../types";
import {
  AnnouncementProductPicker,
  AnnouncementStudentPicker,
  formatProductOptionLabel,
} from "./announcement-pickers";

type CreateDialogState =
  | { stage: "closed" }
  | { stage: "estimating"; payload: AnnouncementRequest; audienceSummary: string }
  | {
      stage: "ready";
      payload: AnnouncementRequest;
      audienceSummary: string;
      estimatedCount: number;
    }
  | {
      stage: "submitting";
      payload: AnnouncementRequest;
      audienceSummary: string;
      estimatedCount: number;
      idempotencyKey: string;
    }
  | {
      stage: "retry";
      payload: AnnouncementRequest;
      audienceSummary: string;
      estimatedCount: number;
      idempotencyKey: string;
    };

const AUDIENCE_TYPES: readonly AudienceType[] = ["ALL_STUDENTS", "BUYERS", "SELECTED"];
const TIMING_MODES: readonly TimingMode[] = ["NOW", "SCHEDULED"];

function mapServerFieldName(field: string): keyof AnnouncementFormValues | null {
  if (field === "title") return "title";
  if (field === "body") return "body";
  if (field === "link" || field.startsWith("link.")) return "link";
  if (field === "audience.product" || field.startsWith("audience.product.")) return "audienceProduct";
  if (field === "audience.userIds" || field.startsWith("audience.userIds")) return "selectedUsers";
  if (field === "audience" || field === "audience.type") return "audienceType";
  if (field === "timing" || field === "timing.scheduledAt") return "scheduledAtLocal";
  if (field === "timing.mode") return "timingMode";
  return null;
}

export function AnnouncementForm({
  mode,
  initialDetail,
  cancelHref,
  conflictBanner,
  onConflict,
}: {
  mode: "create" | "edit";
  initialDetail?: AnnouncementDetail;
  cancelHref: string;
  conflictBanner?: ReactNode;
  onConflict?: (code: "ANNOUNCEMENT_ALREADY_STARTED" | "ANNOUNCEMENT_STALE") => void;
}) {
  const t = useTranslations("announcements");
  const tValidation = useTranslations("announcements.form.validation");
  const tErrors = useTranslations("announcements.errors");
  const router = useRouter();

  const audienceGroupName = useId();
  const timingGroupName = useId();

  const schema = useMemo(
    () => createAnnouncementFormSchema((key) => tValidation(key)),
    [tValidation],
  );

  const defaultValues = useMemo(
    () => (mode === "edit" && initialDetail ? toFormValues(initialDetail) : defaultCreateFormValues()),
    [mode, initialDetail],
  );

  const {
    control,
    register,
    handleSubmit,
    setError,
    clearErrors,
    formState: { errors },
  } = useForm<AnnouncementFormValues>({
    defaultValues,
    resolver: zodResolver(schema),
    mode: "onTouched",
  });

  const watchedTitle = useWatch({ control, name: "title" });
  const watchedBody = useWatch({ control, name: "body" });
  const watchedAudienceType = useWatch({ control, name: "audienceType" });
  const watchedTimingMode = useWatch({ control, name: "timingMode" });

  const titleCount = countCodePoints(trimUnicodeWhitespace(watchedTitle ?? ""));
  const bodyCount = countCodePoints(trimUnicodeWhitespace(watchedBody ?? ""));

  const idempotencyKeyRef = useRef<string>(randomUuid());
  const [dialogState, setDialogState] = useState<CreateDialogState>({ stage: "closed" });
  const [formError, setFormError] = useState<string | null>(null);

  const estimateMutation = useEstimateAnnouncementMutation();
  const createMutation = useCreateAnnouncementMutation();
  const updateMutation = useUpdateAnnouncementMutation(initialDetail?.id ?? "");

  const applyServerFieldErrors = (error: unknown): boolean => {
    const fieldErrors = announcementFieldErrors(error);
    if (fieldErrors.length === 0) return false;
    let mappedAny = false;
    let focused = false;
    for (const fe of fieldErrors) {
      const target = mapServerFieldName(fe.field);
      if (!target) continue;
      setError(
        target,
        { type: "server", message: resolveFieldErrorMessage(fe, tErrors) },
        { shouldFocus: !focused },
      );
      mappedAny = true;
      focused = true;
    }
    return mappedAny;
  };

  const buildAudienceSummary = (values: AnnouncementFormValues): string => {
    if (values.audienceType === "ALL_STUDENTS") {
      return t("audienceTypes.ALL_STUDENTS");
    }
    if (values.audienceType === "BUYERS" && values.audienceProduct) {
      const productText = formatProductOptionLabel(
        values.audienceProduct,
        t(`productTypes.${values.audienceProduct.type}`),
      );
      return `${t("audienceTypes.BUYERS")} · ${productText}`;
    }
    return t("detail.audienceSelectedBadge", { count: values.selectedUsers.length });
  };

  const onValidSubmit = async (values: AnnouncementFormValues) => {
    setFormError(null);
    clearErrors();

    if (mode === "edit" && initialDetail) {
      const body = toUpdateAnnouncementRequest(values, initialDetail.version);
      try {
        const updated = await updateMutation.mutateAsync(body);
        notify.success(t("edit.success"));
        router.push(`/announcements/${updated.id}`);
      } catch (error) {
        const code = announcementErrorCode(error);
        if (code === "ANNOUNCEMENT_ALREADY_STARTED" || code === "ANNOUNCEMENT_STALE") {
          onConflict?.(code);
          return;
        }
        if (!applyServerFieldErrors(error)) {
          setFormError(resolveAnnouncementErrorMessage(error, tErrors));
        }
      }
      return;
    }

    const payload = toAnnouncementRequest(values);
    const audienceSummary = buildAudienceSummary(values);
    setDialogState({ stage: "estimating", payload, audienceSummary });

    try {
      const estimate = await estimateMutation.mutateAsync(payload.audience);
      setDialogState({
        stage: "ready",
        payload,
        audienceSummary,
        estimatedCount: estimate.count,
      });
    } catch (error) {
      setDialogState({ stage: "closed" });
      if (!applyServerFieldErrors(error)) {
        setFormError(resolveAnnouncementErrorMessage(error, tErrors));
      }
    }
  };

  const handleConfirmCreate = async () => {
    if (dialogState.stage !== "ready" && dialogState.stage !== "retry") return;

    const idempotencyKey =
      dialogState.stage === "retry" ? dialogState.idempotencyKey : idempotencyKeyRef.current;
    const { payload, audienceSummary, estimatedCount } = dialogState;

    setDialogState({
      stage: "submitting",
      payload,
      audienceSummary,
      estimatedCount,
      idempotencyKey,
    });

    try {
      const created = await createMutation.mutateAsync({
        body: payload,
        idempotencyKey,
      });
      setDialogState({ stage: "closed" });
      notify.success(t("create.success"));
      router.push(`/announcements/${created.id}`);
    } catch (error) {
      if (isRetryableCreateError(error)) {
        setDialogState({
          stage: "retry",
          payload,
          audienceSummary,
          estimatedCount,
          idempotencyKey,
        });
        return;
      }

      setDialogState({ stage: "closed" });
      idempotencyKeyRef.current = randomUuid();
      if (!applyServerFieldErrors(error)) {
        setFormError(resolveAnnouncementErrorMessage(error, tErrors));
      }
    }
  };

  const formatConfirmTime = (payload: AnnouncementRequest): string => {
    if (payload.timing.mode === "NOW") return t("confirmDialog.timeNow");
    const formatted = formatDateTime(payload.timing.scheduledAt);
    return t("confirmDialog.timeScheduled", { time: formatted });
  };

  const isSubmittingEdit = updateMutation.isPending;
  const dialogOpen = dialogState.stage !== "closed";
  const dialogBusy = dialogState.stage === "estimating" || dialogState.stage === "submitting";

  return (
    <form
      noValidate
      onSubmit={(event) => void handleSubmit(onValidSubmit)(event)}
      className="flex max-w-[52rem] flex-col gap-4"
    >
      <div
        role="note"
        className="flex items-start gap-2.5 rounded-lg border border-warning/30 bg-warning-bg px-3.5 py-3 text-body text-warning"
      >
        <AlertTriangle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
        <p className="m-0 font-semibold">{t("form.lockScreenWarning")}</p>
      </div>

      {conflictBanner}

      {formError && (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-body text-danger"
        >
          <AlertTriangle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
          <p className="m-0 font-medium">{formError}</p>
        </div>
      )}

      <Card className="flex flex-col gap-4">
        <h2 className="m-0 text-title font-bold text-text">{t("form.sectionContent")}</h2>

        <div className="flex flex-col gap-1.5">
          <div className="flex items-center justify-between gap-2">
            <Label htmlFor="announcement-title" required>
              {t("form.titleLabel")}
            </Label>
            <span
              className={cn(
                "text-caption tabular-nums",
                titleCount > MAX_TITLE_CODE_POINTS ? "font-medium text-danger" : "text-text-muted",
              )}
            >
              {t("form.counter", { current: titleCount, max: MAX_TITLE_CODE_POINTS })}
            </span>
          </div>
          <Input
            id="announcement-title"
            placeholder={t("form.titlePlaceholder")}
            aria-invalid={errors.title ? true : undefined}
            aria-describedby={errors.title ? "announcement-title-error" : undefined}
            {...register("title")}
          />
          {errors.title?.message && (
            <p id="announcement-title-error" role="alert" className="text-caption font-medium text-danger">
              {errors.title.message}
            </p>
          )}
        </div>

        <div className="flex flex-col gap-1.5">
          <div className="flex items-center justify-between gap-2">
            <Label htmlFor="announcement-body" required>
              {t("form.bodyLabel")}
            </Label>
            <span
              className={cn(
                "text-caption tabular-nums",
                bodyCount > MAX_BODY_CODE_POINTS ? "font-medium text-danger" : "text-text-muted",
              )}
            >
              {t("form.counter", { current: bodyCount, max: MAX_BODY_CODE_POINTS })}
            </span>
          </div>
          <Textarea
            id="announcement-body"
            rows={4}
            placeholder={t("form.bodyPlaceholder")}
            aria-invalid={errors.body ? true : undefined}
            aria-describedby={errors.body ? "announcement-body-error" : undefined}
            {...register("body")}
          />
          {errors.body?.message && (
            <p id="announcement-body-error" role="alert" className="text-caption font-medium text-danger">
              {errors.body.message}
            </p>
          )}
        </div>

        <Controller
          control={control}
          name="link"
          render={({ field }) => (
            <AnnouncementProductPicker
              label={t("form.linkLabel")}
              optionalHint={t("form.optional")}
              placeholder={t("form.linkPlaceholder")}
              value={field.value}
              onChange={field.onChange}
              error={errors.link?.message}
              showLinkIcon
            />
          )}
        />
      </Card>

      <Card className="flex flex-col gap-4">
        <h2 className="m-0 text-title font-bold text-text">{t("form.sectionAudience")}</h2>

        <fieldset className="m-0 border-0 p-0">
          <legend className="sr-only">{t("form.audienceLegend")}</legend>
          <Controller
            control={control}
            name="audienceType"
            render={({ field }) => (
              <div className="grid grid-cols-1 gap-2.5 md:grid-cols-3">
                {AUDIENCE_TYPES.map((type) => {
                  const selected = field.value === type;
                  return (
                    <label
                      key={type}
                      className={cn(
                        "flex cursor-pointer items-start gap-2.5 rounded-md border p-3 transition-colors",
                        selected
                          ? "border-primary-600 bg-primary-50"
                          : "border-border-strong bg-surface hover:bg-subtle",
                      )}
                    >
                      <input
                        type="radio"
                        name={audienceGroupName}
                        value={type}
                        checked={selected}
                        onChange={() => field.onChange(type)}
                        className={cn("mt-0.5 size-4 shrink-0 accent-primary-fill", focusRing)}
                      />
                      <span className="min-w-0 flex-1">
                        <span className="block text-label font-semibold text-text">
                          {t(`audienceTypes.${type}`)}
                        </span>
                        <span className="mt-0.5 block text-caption text-text-muted">
                          {t(`audienceTypes.${type}_DESC`)}
                        </span>
                      </span>
                    </label>
                  );
                })}
              </div>
            )}
          />
        </fieldset>

        {watchedAudienceType === "BUYERS" && (
          <Controller
            control={control}
            name="audienceProduct"
            render={({ field }) => (
              <AnnouncementProductPicker
                label={t("form.buyerProductLabel")}
                required
                placeholder={t("form.buyerProductPlaceholder")}
                value={field.value}
                onChange={field.onChange}
                error={errors.audienceProduct?.message}
              />
            )}
          />
        )}

        {watchedAudienceType === "SELECTED" && (
          <Controller
            control={control}
            name="selectedUsers"
            render={({ field }) => (
              <AnnouncementStudentPicker
                selectedUsers={field.value}
                onChange={field.onChange}
                error={errors.selectedUsers?.message}
              />
            )}
          />
        )}
      </Card>

      <Card className="flex flex-col gap-4">
        <h2 className="m-0 text-title font-bold text-text">{t("form.sectionTiming")}</h2>

        <fieldset className="m-0 border-0 p-0">
          <legend className="sr-only">{t("form.timingLegend")}</legend>
          <Controller
            control={control}
            name="timingMode"
            render={({ field }) => (
              <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
                {TIMING_MODES.map((timingOption) => {
                  const selected = field.value === timingOption;
                  return (
                    <label
                      key={timingOption}
                      className={cn(
                        "flex cursor-pointer items-start gap-2.5 rounded-md border p-3 transition-colors",
                        selected
                          ? "border-primary-600 bg-primary-50"
                          : "border-border-strong bg-surface hover:bg-subtle",
                      )}
                    >
                      <input
                        type="radio"
                        name={timingGroupName}
                        value={timingOption}
                        checked={selected}
                        onChange={() => field.onChange(timingOption)}
                        className={cn("mt-0.5 size-4 shrink-0 accent-primary-fill", focusRing)}
                      />
                      <span className="min-w-0 flex-1">
                        <span className="block text-label font-semibold text-text">
                          {t(`timingModes.${timingOption}`)}
                        </span>
                        {timingOption === "SCHEDULED" && (
                          <span className="mt-0.5 block text-caption text-text-muted">
                            {t("timingModes.SCHEDULED_DESC")}
                          </span>
                        )}
                      </span>
                    </label>
                  );
                })}
              </div>
            )}
          />
        </fieldset>

        {watchedTimingMode === "SCHEDULED" && (
          <div className="max-w-xs">
            <FormField
              label={t("form.scheduledAtLabel")}
              required
              hint={t("form.scheduledAtHint")}
              error={errors.scheduledAtLocal?.message}
            >
              {(fieldProps) => (
                <Controller
                  control={control}
                  name="scheduledAtLocal"
                  render={({ field }) => (
                    <DateTimeField
                      {...fieldProps}
                      ref={field.ref}
                      name={field.name}
                      value={field.value}
                      onChange={field.onChange}
                      onBlur={field.onBlur}
                      hideInlineError
                    />
                  )}
                />
              )}
            </FormField>
          </div>
        )}
      </Card>

      <div className="flex flex-wrap items-center justify-end gap-2.5 pt-1">
        <Button variant="secondary" asChild>
          <Link href={cancelHref}>{t("actions.cancel")}</Link>
        </Button>
        <Button type="submit" loading={isSubmittingEdit || dialogState.stage === "estimating"}>
          <Send aria-hidden className="size-4" />
          {mode === "create" ? t("actions.create") : t("actions.saveChanges")}
        </Button>
      </div>

      {mode === "create" && (
        <ConfirmDialog
          open={dialogOpen}
          onOpenChange={(nextOpen) => {
            if (!nextOpen && !dialogBusy) {
              setDialogState({ stage: "closed" });
            }
          }}
          title={t("confirmDialog.title")}
          description={dialogState.stage === "closed" ? "" : t("confirmDialog.description")}
          details={
            dialogState.stage === "closed" ? undefined : dialogState.stage === "estimating" ? (
              <div className="flex items-center justify-between gap-3">
                <span className="text-body text-text-muted">{t("confirmDialog.estimating")}</span>
                <span
                  aria-hidden
                  className="inline-block h-5 w-24 animate-pulse rounded-md bg-subtle motion-reduce:animate-none"
                />
              </div>
            ) : (
              <div className="flex flex-col gap-3">
                <dl className="m-0 flex flex-col gap-2 rounded-lg border border-border bg-subtle p-3.5 text-body">
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <dt className="text-text-muted">{t("confirmDialog.titleLabel")}</dt>
                    <dd className="m-0 text-right font-semibold text-text wrap-anywhere">
                      {dialogState.payload.title}
                    </dd>
                  </div>
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <dt className="text-text-muted">{t("confirmDialog.audience")}</dt>
                    <dd className="m-0 text-right font-semibold text-text wrap-anywhere">
                      {dialogState.audienceSummary}
                    </dd>
                  </div>
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <dt className="text-text-muted">{t("confirmDialog.estimated")}</dt>
                    <dd className="m-0 text-right text-title font-bold text-primary-text tabular-nums">
                      {t("confirmDialog.estimatedValue", { count: dialogState.estimatedCount })}
                    </dd>
                  </div>
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <dt className="text-text-muted">{t("confirmDialog.time")}</dt>
                    <dd className="m-0 text-right font-semibold text-text tabular-nums">
                      {formatConfirmTime(dialogState.payload)}
                    </dd>
                  </div>
                </dl>
                {dialogState.estimatedCount === 0 && (
                  <div className="flex items-start gap-2 rounded-lg border border-warning/30 bg-warning-bg px-3 py-2 text-caption text-warning">
                    <AlertTriangle aria-hidden className="mt-0.5 size-4 shrink-0" />
                    <div className="flex flex-col gap-0.5">
                      <p className="m-0 font-semibold">{t("confirmDialog.zeroTitle")}</p>
                      <p className="m-0 text-text">{t("confirmDialog.zeroDescription")}</p>
                    </div>
                  </div>
                )}
                <p className="m-0 text-caption text-text-muted">{t("confirmDialog.note")}</p>
              </div>
            )
          }
          tone="primary"
          loading={dialogBusy}
          confirmLabel={
            dialogState.stage === "retry" ? t("actions.retry") : t("confirmDialog.confirm")
          }
          cancelLabel={
            dialogState.stage === "retry" ? t("actions.close") : t("confirmDialog.back")
          }
          error={
            dialogState.stage === "retry" ? (
              <div className="flex flex-col gap-0.5">
                <span className="font-semibold">{t("confirmDialog.retryTitle")}</span>
                <span>{t("confirmDialog.retryDescription")}</span>
              </div>
            ) : undefined
          }
          onConfirm={() => void handleConfirmCreate()}
        />
      )}
    </form>
  );
}
