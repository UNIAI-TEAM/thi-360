"use client";

import { AlertCircle, Lock } from "lucide-react";
import { type FormEventHandler, type InputHTMLAttributes, type Ref, useId } from "react";
import { cn } from "../lib/cn";
import { Button } from "./button";
import { FormField } from "./form-field";
import { Input } from "./input";

export interface ProfileInfoCardLabels {
  title: string;
  usernameLabel: string;
  usernameHint: string;
  fullNameLabel: string;
  phoneLabel: string;
  phonePlaceholder: string;
  phoneEmpty?: string;
  cancel: string;
  save: string;
}

export interface ProfileInfoCardProps {
  username: string;
  fullNameInputProps: InputHTMLAttributes<HTMLInputElement> & { ref?: Ref<HTMLInputElement> };
  phoneInputProps: InputHTMLAttributes<HTMLInputElement> & { ref?: Ref<HTMLInputElement> };
  fullNameError?: string;
  phoneError?: string;
  hasPhone: boolean;
  serverError?: string | null;
  isDirty: boolean;
  isSubmitting: boolean;
  onSubmit: FormEventHandler<HTMLFormElement>;
  onReset: () => void;
  /** Cỡ ô nhập: `md` (40px, admin) hoặc `lg` (48px, học viên). */
  inputSize?: "md" | "lg";
  inputClassName?: string;
  fullNameMaxLength?: number;
  titleId?: string;
  labels: ProfileInfoCardLabels;
  className?: string;
}

export function ProfileInfoCard({
  username,
  fullNameInputProps,
  phoneInputProps,
  fullNameError,
  phoneError,
  hasPhone,
  serverError,
  isDirty,
  isSubmitting,
  onSubmit,
  onReset,
  inputSize = "md",
  inputClassName,
  fullNameMaxLength = 200,
  titleId,
  labels,
  className,
}: ProfileInfoCardProps) {
  const generatedId = useId();
  const headingId = titleId ?? `${generatedId}-title`;

  return (
    <form
      aria-labelledby={headingId}
      noValidate
      onSubmit={onSubmit}
      className={cn("flex flex-col gap-4.5 rounded-xl border border-border bg-surface p-6", className)}
    >
      <h2 id={headingId} className="text-h3 font-bold text-text">
        {labels.title}
      </h2>

      {serverError && (
        <div
          role="alert"
          className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-body text-danger"
        >
          <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
          <span>{serverError}</span>
        </div>
      )}

      <div className="grid grid-cols-[repeat(auto-fit,minmax(min(16.25rem,100%),1fr))] gap-4">
        <FormField label={labels.usernameLabel} hint={labels.usernameHint}>
          {(field) => (
            <Input
              {...field}
              size={inputSize}
              type="text"
              readOnly
              value={username}
              className={cn("bg-subtle text-text-secondary", inputClassName)}
              leadingIcon={<Lock />}
            />
          )}
        </FormField>

        <FormField label={labels.fullNameLabel} error={fullNameError} required>
          {(field) => (
            <Input
              {...field}
              {...fullNameInputProps}
              size={inputSize}
              type="text"
              required
              maxLength={fullNameMaxLength}
              autoComplete="name"
              className={cn(inputClassName, fullNameInputProps.className)}
            />
          )}
        </FormField>

        <FormField
          label={labels.phoneLabel}
          error={phoneError}
          hint={hasPhone ? undefined : labels.phoneEmpty}
        >
          {(field) => (
            <Input
              {...field}
              {...phoneInputProps}
              size={inputSize}
              type="tel"
              inputMode="tel"
              autoComplete="tel"
              className={cn(inputClassName, phoneInputProps.className)}
              placeholder={labels.phonePlaceholder}
            />
          )}
        </FormField>
      </div>

      <div className="flex justify-end gap-3">
        <Button type="button" variant="secondary" disabled={!isDirty || isSubmitting} onClick={onReset}>
          {labels.cancel}
        </Button>
        <Button type="submit" loading={isSubmitting} disabled={!isDirty}>
          {labels.save}
        </Button>
      </div>
    </form>
  );
}
