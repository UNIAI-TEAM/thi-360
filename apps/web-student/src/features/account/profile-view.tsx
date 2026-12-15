"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { PROFILE_FULL_NAME_MAX, PROFILE_PHONE_PATTERN, readProfileError } from "@thi360/api-client";
import {
  Button,
  cn,
  EmptyState,
  ExpandablePanel,
  FormField,
  Input,
  LiveStatus,
  notify,
  PasswordField,
  PROFILE_AVATAR_MAX_BYTES,
  ProfileAvatarCard,
  ProfileInfoCard,
  Skeleton,
  StatusChip,
} from "@thi360/ui";
import { initialsOf } from "@thi360/web-kit/client";
import { AlertCircle, CircleAlert, Clock, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useEffect, useId, useMemo, useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import {
  confirmEmailChange,
  EmailCodeStatusError,
  loadProfile,
  PROFILE_QUERY_KEY,
  type ProfileResponse,
  removeAvatar,
  requestEmailChange,
  updateAvatarFocus,
  updateProfile,
  uploadAvatar,
} from "@/features/account/api";
import { cooldownAnnouncement, formatClock, LONG_COOLDOWN_SECONDS, useCooldown } from "@/features/account/cooldown";
import { SESSION_QUERY_KEY } from "@/features/session/api";
import { ApiStatusError } from "@/lib/api/client";
import { touchFieldText } from "@/lib/styles";

/** Giới hạn ảnh đại diện (TM E20). */
export const AVATAR_MAX_BYTES = PROFILE_AVATAR_MAX_BYTES;

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

const CARD_CLASS = "flex flex-col gap-4 rounded-xl border border-border bg-surface p-6";

type InfoErrorKey = "fullNameRequired" | "fullNameTooLong" | "phoneInvalid";
type ChangeErrorKey =
  | "newEmailRequired"
  | "newEmailInvalid"
  | "newEmailTaken"
  | "currentPasswordRequired"
  | "wrongPassword";
type CodeErrorKey = "codeRequired" | "codeInvalid";

type InfoValues = { fullName: string; phone: string };
type ChangeValues = { newEmail: string; currentPassword: string };
type CodeValues = { code: string };

export function ProfileView() {
  const t = useTranslations("account.profile");
  const common = useTranslations("common");
  const queryClient = useQueryClient();

  const profileQuery = useQuery({
    queryKey: PROFILE_QUERY_KEY,
    queryFn: loadProfile,
    staleTime: 0,
  });

  function applyProfile(next: ProfileResponse) {
    queryClient.setQueryData(PROFILE_QUERY_KEY, next);
    // Họ tên và ảnh hiện cả ở menu tài khoản.
    void queryClient.invalidateQueries({ queryKey: SESSION_QUERY_KEY });
  }

  return (
    <>
      {profileQuery.isLoading && (
        <div role="status" aria-label={common("loading")} className="flex flex-col gap-6">
          <div className="flex flex-col gap-1.5">
            <Skeleton className="h-9.5 w-40" />
            <Skeleton className="h-5.25 w-96 max-w-full" />
          </div>
          <div className="flex flex-wrap items-start gap-6">
            <Skeleton className="h-80 min-w-0 flex-1 basis-70 rounded-xl" />
            <div className="flex min-w-0 flex-[999_1_35rem] flex-col gap-6">
              <Skeleton className="h-72 w-full rounded-xl" />
              <Skeleton className="h-32 w-full rounded-xl" />
              <Skeleton className="h-24 w-full rounded-xl" />
            </div>
          </div>
        </div>
      )}

      {profileQuery.isError && (
        <EmptyState
          icon={<TriangleAlert />}
          title={t("errorTitle")}
          description={t("errorDescription")}
          action={<Button onClick={() => void profileQuery.refetch()}>{common("retry")}</Button>}
        />
      )}

      {profileQuery.data && <ProfileContent profile={profileQuery.data} onProfileChange={applyProfile} />}
    </>
  );
}

function ProfileContent({
  profile,
  onProfileChange,
}: {
  profile: ProfileResponse;
  onProfileChange: (next: ProfileResponse) => void;
}) {
  const t = useTranslations("account.profile");
  const deletionT = useTranslations("account.deletion");

  return (
    <div className="motion-safe:animate-content-in flex flex-col gap-5 sm:gap-6">
      <div className="flex flex-col gap-1.5">
        <h1 className="text-h1 font-bold text-text">{t("title")}</h1>
        <p className="text-body text-text-muted">{t("intro")}</p>
      </div>

      {!profile.emailVerified && profile.email && (
        <div
          role="status"
          className="flex flex-wrap items-center gap-3 rounded-lg border border-warning/30 bg-warning-bg px-4 py-3 text-body text-warning"
        >
          <TriangleAlert aria-hidden className="size-4.5 shrink-0" />
          <span className="min-w-0 flex-1 basis-80">
            <strong className="font-semibold">{t("unverifiedTitle")}</strong> {t("unverifiedBody")}
          </span>
          <Button asChild variant="secondary">
            <Link href="/verify-email?callbackUrl=%2Faccount%2Fprofile">{t("verifyEmail")}</Link>
          </Button>
        </div>
      )}

      <div className="workspace-profile-grid">
        <AvatarCard profile={profile} onProfileChange={onProfileChange} />
        <InfoForm profile={profile} onProfileChange={onProfileChange} />
      </div>
      <h2 className="text-h2 font-bold">{t("security")}</h2>
      <div className="flex flex-col gap-4">
        <EmailSection profile={profile} onProfileChange={onProfileChange} />
        <section aria-labelledby="profile-password-title" className={cn(CARD_CLASS, "flex-row flex-wrap items-center justify-between")}>
          <div className="flex flex-col gap-1">
            <h2 id="profile-password-title" className="text-h3 font-bold text-text">
              {t("password.title")}
            </h2>
            <p className="text-body text-text-muted">{t("password.description")}</p>
          </div>
          <Button asChild variant="secondary">
            <Link href="/change-password?source=account-menu">{t("password.change")}</Link>
          </Button>
        </section>
        <section
          aria-labelledby="profile-delete-account-title"
          className={cn(CARD_CLASS, "mt-2 flex-row flex-wrap items-center justify-between border-danger/30")}
        >
          <h2 id="profile-delete-account-title" className="text-h3 font-bold text-danger">
            {deletionT("title")}
          </h2>
          <Button
            asChild
            variant="secondary"
            className="border-danger/30 text-danger hover:bg-danger-bg"
          >
            <Link href="/account/delete">{deletionT("title")}</Link>
          </Button>
        </section>
      </div>
    </div>
  );
}

function AvatarCard({
  profile,
  onProfileChange,
}: {
  profile: ProfileResponse;
  onProfileChange: (next: ProfileResponse) => void;
}) {
  const t = useTranslations("account.profile.avatar");
  const avatarSource = useMemo(
    () =>
      profile.avatarSourceUrl && profile.avatarAssetId
        ? {
            url: profile.avatarSourceUrl,
            focus: profile.avatarFocus ?? null,
            assetId: profile.avatarAssetId,
          }
        : null,
    [profile.avatarAssetId, profile.avatarFocus, profile.avatarSourceUrl],
  );

  return (
    <ProfileAvatarCard
      titleId="profile-avatar-title"
      tone="primary"
      className="workspace-id"
      fullName={profile.fullName}
      username={profile.username}
      avatarUrl={profile.avatarUrl}
      source={avatarSource}
      initials={initialsOf(profile.fullName, profile.username)}
      header={
        <div className="flex w-full items-center justify-between text-overline font-semibold tracking-overline uppercase">
          <span>Thi360</span>
          <span>{t("studentCard")}</span>
        </div>
      }
      onUpload={async (file) => {
        onProfileChange(await uploadAvatar(file));
        notify.success(t("uploaded"));
      }}
      onSaveFocus={async (point, assetId) => {
        const next = await updateAvatarFocus({ assetId, x: point.x, y: point.y });
        onProfileChange(next);
        notify.success(t("adjusted"));
        return next;
      }}
      reloadProfile={async () => {
        const fresh = await loadProfile();
        onProfileChange(fresh);
        return fresh;
      }}
      onRemove={async () => {
        await removeAvatar();
        onProfileChange({
          ...profile,
          avatarAssetId: null,
          avatarUrl: null,
          avatarSourceUrl: null,
          avatarFocus: null,
        });
        notify.success(t("removed"));
      }}
      labels={{
        title: t("title"),
        current: t("current"),
        currentEmpty: t("currentEmpty"),
        upload: t("upload"),
        adjust: t("adjust"),
        remove: t("remove"),
        hint: t("hint"),
        oldPhotoNote: t("oldPhotoNote"),
        saveFocusFailed: t("saveFocusFailed"),
        changedElsewhere: t("changedElsewhere"),
        changedElsewhereInEditor: t("changedElsewhereInEditor"),
        loadSourceFailed: t("loadSourceFailed"),
        uploadReconciled: t("uploadReconciled"),
        uncertainTitle: t("uncertainTitle"),
        reloadPage: t("reloadPage"),
        unknownCurrent: t("unknownCurrent"),
        confirmRemoveTitle: t("confirmRemoveTitle"),
        confirmRemoveDescription: t("confirmRemoveDescription"),
        confirmRemoveAction: t("remove"),
        cancel: t("cancel"),
        errors: {
          TOO_LARGE: t("errors.TOO_LARGE"),
          tooLargeFile: (name, size) => t("errors.TOO_LARGE_FILE", { name, size }),
          INVALID_IMAGE: t("errors.INVALID_IMAGE"),
          DIMENSIONS_EXCEEDED: t("errors.DIMENSIONS_EXCEEDED"),
          generic: t("errors.generic"),
        },
      }}
    />
  );
}

function InfoForm({
  profile,
  onProfileChange,
}: {
  profile: ProfileResponse;
  onProfileChange: (next: ProfileResponse) => void;
}) {
  const t = useTranslations("account.profile.info");
  const [hasServerError, setHasServerError] = useState(false);

  // Số cũ do quản trị viên nhập theo quy tắc rộng hơn (tối đa 30 ký tự) được giữ nguyên khi người dùng không sửa ô này.
  const currentPhone = (profile.phone ?? "").trim();
  const schema = useMemo(
    () =>
      z.object({
        fullName: z
          .string()
          .trim()
          .min(1, "fullNameRequired" satisfies InfoErrorKey)
          .max(PROFILE_FULL_NAME_MAX, "fullNameTooLong" satisfies InfoErrorKey),
        phone: z
          .string()
          .trim()
          .refine(
            (value) => value === currentPhone || value === "" || PROFILE_PHONE_PATTERN.test(value),
            "phoneInvalid" satisfies InfoErrorKey,
          ),
      }),
    [currentPhone],
  );

  const defaults: InfoValues = { fullName: profile.fullName, phone: profile.phone ?? "" };
  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors, isSubmitting, isDirty },
  } = useForm<InfoValues>({
    mode: "onTouched",
    resolver: zodResolver(schema),
    defaultValues: defaults,
  });

  // Sau khi tải lại hồ sơ (lưu xong, hoặc dữ liệu mới về) biểu mẫu lấy giá trị mới làm mốc.
  useEffect(() => {
    reset({ fullName: profile.fullName, phone: profile.phone ?? "" });
  }, [profile.fullName, profile.phone, reset]);

  const fieldError = (message: string | undefined) => (message ? t(message as InfoErrorKey) : undefined);

  async function onSubmit(values: InfoValues) {
    setHasServerError(false);
    try {
      const fullName = values.fullName.trim();
      const phone = values.phone.trim();
      // Không gửi `phone` khi không đổi: máy chủ giữ nguyên số cũ.
      const next = await updateProfile({ fullName, ...(phone !== currentPhone ? { phone } : {}) });
      onProfileChange(next);
      notify.success(t("saved"));
    } catch (error) {
      const detail = readProfileError(error);
      if (detail) {
        for (const field of detail.fieldErrors) {
          if (field.field === "phone") {
            setError("phone", { message: "phoneInvalid" satisfies InfoErrorKey }, { shouldFocus: true });
            return;
          }
          if (field.field === "fullName") {
            setError(
              "fullName",
              { message: field.code === "SIZE" ? ("fullNameTooLong" satisfies InfoErrorKey) : ("fullNameRequired" satisfies InfoErrorKey) },
              { shouldFocus: true },
            );
            return;
          }
        }
      }
      setHasServerError(true);
    }
  }

  return (
    <ProfileInfoCard
      titleId="profile-info-title"
      username={profile.username}
      fullNameInputProps={register("fullName")}
      phoneInputProps={register("phone")}
      fullNameError={fieldError(errors.fullName?.message)}
      phoneError={fieldError(errors.phone?.message)}
      hasPhone={Boolean(profile.phone)}
      serverError={hasServerError ? t("genericError") : null}
      isDirty={isDirty}
      isSubmitting={isSubmitting}
      onSubmit={handleSubmit(onSubmit)}
      onReset={() => reset({ fullName: profile.fullName, phone: profile.phone ?? "" })}
      inputSize="lg"
      inputClassName={touchFieldText}
      fullNameMaxLength={PROFILE_FULL_NAME_MAX}
      labels={{
        title: t("title"),
        usernameLabel: t("usernameLabel"),
        usernameHint: t("usernameHint"),
        fullNameLabel: t("fullNameLabel"),
        phoneLabel: t("phoneLabel"),
        phonePlaceholder: t("phonePlaceholder"),
        phoneEmpty: t("phoneEmpty"),
        cancel: t("cancel"),
        save: t("save"),
      }}
    />
  );
}

/** Giữ chỗ giữa hai lần gửi mã đổi email: 60 giây theo E15/E17, trừ khi máy chủ trả `retryAfter`. */
const DEFAULT_RESEND_SECONDS = 60;

const currentTimeMs = () => Date.now();

function EmailSection({
  profile,
  onProfileChange,
}: {
  profile: ProfileResponse;
  onProfileChange: (next: ProfileResponse) => void;
}) {
  const t = useTranslations("account.profile.email");
  const [changing, setChanging] = useState(false);
  const [changeAlert, setChangeAlert] = useState<"RATE_LIMITED" | "generic" | null>(null);
  const [confirmAlert, setConfirmAlert] = useState<"EXPIRED" | "EMAIL_TAKEN" | "SYNC_FAILED" | "generic" | null>(null);
  const [remainingAttempts, setRemainingAttempts] = useState<number | null>(null);
  const cooldown = useCooldown(currentTimeMs);
  const secondsLeft = cooldown.secondsLeft;
  const changeId = useId();

  const changeSchema = useMemo(
    () =>
      z.object({
        newEmail: z
          .string()
          .trim()
          .min(1, "newEmailRequired" satisfies ChangeErrorKey)
          .refine((value) => EMAIL_PATTERN.test(value), "newEmailInvalid" satisfies ChangeErrorKey),
        currentPassword: z.string().min(1, "currentPasswordRequired" satisfies ChangeErrorKey),
      }),
    [],
  );
  const codeSchema = useMemo(
    () => z.object({ code: z.string().regex(/^\d{6}$/, "codeRequired" satisfies CodeErrorKey) }),
    [],
  );

  const changeForm = useForm<ChangeValues>({
    mode: "onTouched",
    resolver: zodResolver(changeSchema),
    defaultValues: { newEmail: "", currentPassword: "" },
  });
  const codeForm = useForm<CodeValues>({
    resolver: zodResolver(codeSchema),
    defaultValues: { code: "" },
  });

  const changeError = (message: string | undefined) => (message ? t(message as ChangeErrorKey) : undefined);
  const codeError = (message: string | undefined) =>
    message ? t(message as CodeErrorKey, { count: remainingAttempts ?? 0 }) : undefined;

  function openChangeForm(prefill?: string) {
    setChangeAlert(null);
    changeForm.reset({ newEmail: prefill ?? "", currentPassword: "" });
    setChanging(true);
  }

  async function onChangeSubmit(values: ChangeValues) {
    setChangeAlert(null);
    try {
      await requestEmailChange(values.newEmail.trim(), values.currentPassword);
      // Hồ sơ giờ có `pendingEmail`: tải lại để hiện khối chờ xác minh.
      onProfileChange({ ...profile, pendingEmail: values.newEmail.trim() });
      setChanging(false);
      codeForm.reset({ code: "" });
      setConfirmAlert(null);
      setRemainingAttempts(null);
      cooldown.start(DEFAULT_RESEND_SECONDS);
    } catch (error) {
      if (error instanceof EmailCodeStatusError && error.status === 429) {
        // 429: chờ đúng `retryAfter` của máy chủ, nút gửi khóa tới hết thời gian đó (R1-6).
        cooldown.start(error.retryAfter ?? DEFAULT_RESEND_SECONDS);
        setChangeAlert("RATE_LIMITED");
        return;
      }
      if (error instanceof ApiStatusError) {
        if (error.status === 409 && error.code === "EMAIL_TAKEN") {
          changeForm.setError("newEmail", { message: "newEmailTaken" satisfies ChangeErrorKey }, { shouldFocus: true });
          return;
        }
        if (error.fieldErrors.some((field) => field.field === "currentPassword")) {
          changeForm.setError(
            "currentPassword",
            { message: "wrongPassword" satisfies ChangeErrorKey },
            { shouldFocus: true },
          );
          return;
        }
        if (error.fieldErrors.some((field) => field.field === "newEmail")) {
          changeForm.setError("newEmail", { message: "newEmailInvalid" satisfies ChangeErrorKey }, { shouldFocus: true });
          return;
        }
      }
      setChangeAlert("generic");
    }
  }

  async function onConfirmSubmit(values: CodeValues) {
    setConfirmAlert(null);
    setRemainingAttempts(null);
    try {
      await confirmEmailChange(values.code);
      onProfileChange({ ...profile, email: profile.pendingEmail ?? profile.email, emailVerified: true, pendingEmail: null });
      notify.success(t("changed"));
      codeForm.reset({ code: "" });
    } catch (error) {
      if (error instanceof EmailCodeStatusError && error.code === "EMAIL_CODE_INVALID") {
        setRemainingAttempts(error.remainingAttempts ?? null);
        codeForm.setError("code", { message: "codeInvalid" satisfies CodeErrorKey }, { shouldFocus: true });
        return;
      }
      if (error instanceof ApiStatusError) {
        if (error.code === "EMAIL_CODE_EXPIRED") setConfirmAlert("EXPIRED");
        else if (error.status === 409 && error.code === "EMAIL_TAKEN") setConfirmAlert("EMAIL_TAKEN");
        else if (error.status === 503) setConfirmAlert("SYNC_FAILED");
        else setConfirmAlert("generic");
        return;
      }
      setConfirmAlert("generic");
    }
  }

  const passwordToggle = { showPassword: t("passwordShow"), hidePassword: t("passwordHide") };

  return (
    <section aria-labelledby="profile-email-title" className={CARD_CLASS}>
      <h2 id="profile-email-title" className="text-h3 font-bold text-text">
        {t("title")}
      </h2>

      <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-border px-4 py-3.5">
        <div className="flex min-w-0 flex-wrap items-center gap-2.5">
          {profile.email ? (
            <>
              <span className="min-w-0 font-semibold break-all text-text">{profile.email}</span>
              {profile.emailVerified ? (
                <StatusChip tone="success">{t("verified")}</StatusChip>
              ) : (
                <StatusChip tone="warning">{t("unverified")}</StatusChip>
              )}
            </>
          ) : (
            <span className="text-body text-text-muted">{t("none")}</span>
          )}
        </div>
        <Button
          type="button"
          variant="secondary"
          aria-expanded={changing}
          aria-controls={changeId}
          onClick={() => (changing ? setChanging(false) : openChangeForm())}
        >
          {t("change")}
        </Button>
      </div>

      <ExpandablePanel open={changing} keepMounted={false} unmountOnExit>
        {() => (
          <form
            id={changeId}
            noValidate
            aria-labelledby={`${changeId}-title`}
            onSubmit={changeForm.handleSubmit(onChangeSubmit)}
            className="flex flex-col gap-3 rounded-lg border border-border bg-page p-4"
          >
          <h3 id={`${changeId}-title`} className="text-title font-semibold text-text">
            {t("changeTitle")}
          </h3>
          {changeAlert && (
            <div
              role="alert"
              className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-body text-danger"
            >
              <AlertCircle aria-hidden className="mt-0.5 size-4.5 shrink-0" />
              <span>{t(`changeErrors.${changeAlert}`)}</span>
            </div>
          )}
          <FormField label={t("newEmailLabel")} error={changeError(changeForm.formState.errors.newEmail?.message)} required>
            {(field) => (
              <Input
                {...field}
                {...changeForm.register("newEmail")}
                size="lg"
                type="email"
                required
                autoComplete="email"
                className={touchFieldText}
              />
            )}
          </FormField>
          <FormField
            label={t("currentPasswordLabel")}
            error={changeError(changeForm.formState.errors.currentPassword?.message)}
            required
          >
            {(field) => (
              <PasswordField
                {...field}
                {...changeForm.register("currentPassword")}
                size="lg"
                required
                autoComplete="current-password"
                className={touchFieldText}
                labels={passwordToggle}
              />
            )}
          </FormField>
          <div className="flex justify-end gap-3">
            <Button type="button" variant="secondary" onClick={() => setChanging(false)}>
              {t("cancel")}
            </Button>
            <Button type="submit" loading={changeForm.formState.isSubmitting} disabled={secondsLeft > 0}>
              {t("sendCode")}
            </Button>
          </div>
          {/* Thời gian chờ là chữ thường bên ngoài nút khóa: chữ trong nút khóa bị nhạt, dưới 4.5:1. */}
          {secondsLeft > 0 && secondsLeft < LONG_COOLDOWN_SECONDS && (
            <p className="text-body text-text-muted tabular-nums">{t("sendCodeIn", { time: formatClock(secondsLeft) })}</p>
          )}
          </form>
        )}
      </ExpandablePanel>

      {profile.pendingEmail && (
        <form
          noValidate
          aria-labelledby="profile-pending-title"
          onSubmit={codeForm.handleSubmit(onConfirmSubmit)}
          className="flex flex-col gap-3 rounded-lg border border-warning/30 bg-warning-bg p-4"
        >
          <div className="flex items-start gap-2.5">
            <Clock aria-hidden className="mt-1 size-4.5 shrink-0 text-warning" />
            <div className="flex min-w-0 flex-col gap-1">
              <h3 id="profile-pending-title" className="text-label font-semibold break-all text-warning">
                {t("pendingTitle", { email: profile.pendingEmail })}
              </h3>
              <p className="text-body text-text-secondary">{t("pendingBody")}</p>
            </div>
          </div>

          {confirmAlert && (
            <div
              role="alert"
              className="flex items-start gap-2.5 rounded-lg border border-danger/30 bg-danger-bg px-3.5 py-3 text-body text-danger"
            >
              <CircleAlert aria-hidden className="mt-0.5 size-4.5 shrink-0" />
              <span>{t(`confirmErrors.${confirmAlert}`)}</span>
            </div>
          )}

          <div className="flex flex-wrap items-end gap-3">
            <FormField
              className="min-w-0 flex-1 basis-55"
              label={t("codeLabel")}
              error={codeError(codeForm.formState.errors.code?.message)}
              required
            >
              {(field) => (
                <Input
                  {...field}
                  {...codeForm.register("code")}
                  size="lg"
                  type="text"
                  required
                  inputMode="numeric"
                  autoComplete="one-time-code"
                  maxLength={6}
                  className={cn("tracking-[0.3em] tabular-nums", touchFieldText)}
                  placeholder={t("codePlaceholder")}
                />
              )}
            </FormField>
            <Button type="submit" size="lg" loading={codeForm.formState.isSubmitting}>
              {t("confirm")}
            </Button>
            <Button
              type="button"
              variant="secondary"
              size="lg"
              disabled={secondsLeft > 0}
              onClick={() => openChangeForm(profile.pendingEmail ?? undefined)}
              className="tabular-nums"
            >
              {t("resend")}
            </Button>
          </div>
          {/* Thời gian chờ là chữ thường bên ngoài nút khóa: chữ trong nút khóa bị nhạt, dưới 4.5:1. */}
          {secondsLeft > 0 && secondsLeft < LONG_COOLDOWN_SECONDS && (
            <p className="text-body text-text-muted tabular-nums">{t("resendIn", { time: formatClock(secondsLeft) })}</p>
          )}
        </form>
      )}

      <LiveStatus
        message={cooldownAnnouncement(cooldown, {
          start: (time) => t("cooldownStart", { time }),
          end: t("cooldownEnd"),
        })}
      />
    </section>
  );
}
