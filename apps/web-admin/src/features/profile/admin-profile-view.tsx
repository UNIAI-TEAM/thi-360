"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  maskProfileEmail,
  PROFILE_FULL_NAME_MAX,
  PROFILE_PHONE_PATTERN,
  readProfileError,
} from "@thi360/api-client";
import {
  Button,
  Card,
  Chip,
  EmptyState,
  notify,
  PageHeader,
  ProfileAvatarCard,
  ProfileInfoCard,
  Skeleton,
  StatusChip,
} from "@thi360/ui";
import { initialsOf } from "@thi360/web-kit/client";
import { KeyRound, ShieldCheck, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useMemo, useState } from "react";
import { useForm } from "react-hook-form";
import { z } from "zod";
import {
  loadProfile,
  PROFILE_QUERY_KEY,
  type ProfileResponse,
  removeAvatar,
  updateAvatarFocus,
  updateProfile,
  uploadAvatar,
} from "@/features/profile/api";
import { SESSION_QUERY_KEY } from "@/features/session/api";
import { useSession } from "@/features/session/session-provider";
import type { Session } from "@/features/session/types";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { webUrl } from "@/lib/env";

type InfoErrorKey = "fullNameRequired" | "fullNameTooLong" | "phoneInvalid";
type InfoValues = { fullName: string; phone: string };

export function AdminProfileView() {
  const t = useTranslations("profile");
  const common = useTranslations("common");
  const queryClient = useQueryClient();
  const sessionState = useSession();

  useSetBreadcrumbLeaf(t("title"));

  const profileQuery = useQuery({
    queryKey: PROFILE_QUERY_KEY,
    queryFn: loadProfile,
    staleTime: 0,
  });

  function applyProfile(next: ProfileResponse) {
    queryClient.setQueryData(PROFILE_QUERY_KEY, next);
    // Cập nhật ngay ảnh đại diện và họ tên trên thanh trên cùng (UserMenu), đồng thời đồng bộ lại phiên.
    queryClient.setQueryData<Session | undefined>(SESSION_QUERY_KEY, (prev) =>
      prev
        ? {
            ...prev,
            fullName: next.fullName,
            avatarUrl: next.avatarUrl ?? null,
          }
        : prev,
    );
    void queryClient.invalidateQueries({ queryKey: SESSION_QUERY_KEY });
  }

  const isPlatformAdmin = sessionState.status === "ready" && sessionState.session.realm === "MASTER";

  return (
    <div className="flex flex-col gap-6">
      <PageHeader title={t("title")} description={t("intro")} />

      {profileQuery.isLoading && (
        <div role="status" aria-busy="true" aria-label={common("loading")} className="flex flex-col gap-6">
          <div className="grid grid-cols-1 items-start gap-6 lg:grid-cols-[19rem_minmax(0,1fr)]">
            <Skeleton className="h-80 w-full rounded-xl" />
            <Skeleton className="h-72 w-full rounded-xl" />
          </div>
          <Skeleton className="h-44 w-full rounded-xl" />
          <Skeleton className="h-24 w-full rounded-xl" />
        </div>
      )}

      {profileQuery.isError && (
        <Card>
          <EmptyState
            icon={<TriangleAlert />}
            title={t("errorTitle")}
            description={t("errorDescription")}
            action={<Button onClick={() => void profileQuery.refetch()}>{common("retry")}</Button>}
          />
        </Card>
      )}

      {profileQuery.data && (
        <AdminProfileContent
          profile={profileQuery.data}
          isPlatformAdmin={isPlatformAdmin}
          onProfileChange={applyProfile}
        />
      )}
    </div>
  );
}

function AdminProfileContent({
  profile,
  isPlatformAdmin,
  onProfileChange,
}: {
  profile: ProfileResponse;
  isPlatformAdmin: boolean;
  onProfileChange: (next: ProfileResponse) => void;
}) {
  const t = useTranslations("profile");
  const avatarT = useTranslations("profile.avatar");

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
    <div className="motion-safe:animate-content-in flex flex-col gap-6">
      <div className="grid grid-cols-1 items-start gap-6 lg:grid-cols-[19rem_minmax(0,1fr)]">
        <ProfileAvatarCard
          titleId="admin-profile-avatar-title"
          fullName={profile.fullName}
          username={profile.username}
          avatarUrl={profile.avatarUrl}
          source={avatarSource}
          initials={initialsOf(profile.fullName, profile.username)}
          header={
            <div className="flex w-full items-center justify-between text-overline font-semibold tracking-overline text-text-muted uppercase">
              <span>Thi360</span>
              <span>{avatarT("accountCard")}</span>
            </div>
          }
          onUpload={async (file) => {
            onProfileChange(await uploadAvatar(file));
            notify.success(avatarT("uploaded"));
          }}
          onSaveFocus={async (point, assetId) => {
            const next = await updateAvatarFocus({ assetId, x: point.x, y: point.y });
            onProfileChange(next);
            notify.success(avatarT("adjusted"));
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
            notify.success(avatarT("removed"));
          }}
          labels={{
            title: avatarT("title"),
            current: avatarT("current"),
            currentEmpty: avatarT("currentEmpty"),
            upload: avatarT("upload"),
            adjust: avatarT("adjust"),
            remove: avatarT("remove"),
            hint: avatarT("hint"),
            oldPhotoNote: avatarT("oldPhotoNote"),
            saveFocusFailed: avatarT("saveFocusFailed"),
            changedElsewhere: avatarT("changedElsewhere"),
            changedElsewhereInEditor: avatarT("changedElsewhereInEditor"),
            loadSourceFailed: avatarT("loadSourceFailed"),
            uploadReconciled: avatarT("uploadReconciled"),
            uncertainTitle: avatarT("uncertainTitle"),
            reloadPage: avatarT("reloadPage"),
            unknownCurrent: avatarT("unknownCurrent"),
            confirmRemoveTitle: avatarT("confirmRemoveTitle"),
            confirmRemoveDescription: avatarT("confirmRemoveDescription"),
            confirmRemoveAction: avatarT("remove"),
            cancel: avatarT("cancel"),
            errors: {
              TOO_LARGE: avatarT("errors.TOO_LARGE"),
              tooLargeFile: (name, size) => avatarT("errors.TOO_LARGE_FILE", { name, size }),
              INVALID_IMAGE: avatarT("errors.INVALID_IMAGE"),
              DIMENSIONS_EXCEEDED: avatarT("errors.DIMENSIONS_EXCEEDED"),
              generic: avatarT("errors.generic"),
            },
          }}
        />

        <AdminInfoForm profile={profile} onProfileChange={onProfileChange} />
      </div>

      <section aria-labelledby="admin-profile-security-title" className="flex flex-col gap-4">
        <h2 id="admin-profile-security-title" className="text-h3 font-bold text-text">
          {t("security")}
        </h2>

        <AccountAndRolesCard profile={profile} isPlatformAdmin={isPlatformAdmin} />

        <Card className="flex flex-row flex-wrap items-center justify-between gap-4">
          <div className="flex flex-col gap-1">
            <h3 className="text-title font-semibold text-text">{t("password.title")}</h3>
            <p className="text-body text-text-muted">
              {isPlatformAdmin ? t("password.platformManaged") : t("password.description")}
            </p>
          </div>
          {!isPlatformAdmin && (
            <Button asChild variant="secondary">
              <a href={`${webUrl()}/change-password?source=account-menu`}>
                <KeyRound aria-hidden className="size-4" />
                {t("password.change")}
              </a>
            </Button>
          )}
        </Card>
      </section>
    </div>
  );
}

function AdminInfoForm({
  profile,
  onProfileChange,
}: {
  profile: ProfileResponse;
  onProfileChange: (next: ProfileResponse) => void;
}) {
  const t = useTranslations("profile.info");
  const [hasServerError, setHasServerError] = useState(false);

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

  const {
    register,
    handleSubmit,
    reset,
    setError,
    formState: { errors, isSubmitting, isDirty },
  } = useForm<InfoValues>({
    mode: "onTouched",
    resolver: zodResolver(schema),
    defaultValues: { fullName: profile.fullName, phone: profile.phone ?? "" },
  });

  useEffect(() => {
    reset({ fullName: profile.fullName, phone: profile.phone ?? "" });
  }, [profile.fullName, profile.phone, reset]);

  const fieldError = (message: string | undefined) => (message ? t(message as InfoErrorKey) : undefined);

  async function onSubmit(values: InfoValues) {
    setHasServerError(false);
    try {
      const fullName = values.fullName.trim();
      const phone = values.phone.trim();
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
              {
                message:
                  field.code === "SIZE"
                    ? ("fullNameTooLong" satisfies InfoErrorKey)
                    : ("fullNameRequired" satisfies InfoErrorKey),
              },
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
      titleId="admin-profile-info-title"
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
      inputSize="md"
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

function AccountAndRolesCard({
  profile,
  isPlatformAdmin,
}: {
  profile: ProfileResponse;
  isPlatformAdmin: boolean;
}) {
  const t = useTranslations("profile.account");
  const maskedEmail = maskProfileEmail(profile.email);
  const roles = profile.roles ?? [];

  return (
    <Card className="flex flex-col gap-4">
      <h3 className="text-title font-semibold text-text">{t("title")}</h3>

      <dl className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div className="flex flex-col gap-1.5 rounded-lg border border-border bg-page px-4 py-3">
          <dt className="text-caption font-medium text-text-muted">{t("emailLabel")}</dt>
          <dd className="flex flex-wrap items-center gap-2 text-body">
            {maskedEmail ? (
              <>
                <span className="font-medium break-all text-text">{maskedEmail}</span>
                {profile.emailVerified ? (
                  <StatusChip tone="success">{t("emailVerified")}</StatusChip>
                ) : (
                  <StatusChip tone="warning">{t("emailUnverified")}</StatusChip>
                )}
              </>
            ) : (
              <span className="text-text-muted">{t("emailNone")}</span>
            )}
          </dd>
        </div>

        <div className="flex flex-col gap-1.5 rounded-lg border border-border bg-page px-4 py-3">
          <dt className="text-caption font-medium text-text-muted">{t("rolesLabel")}</dt>
          <dd className="flex flex-col gap-1.5">
            {isPlatformAdmin ? (
              <>
                <div className="flex flex-wrap items-center gap-2">
                  <Chip variant="tag" className="gap-1.5">
                    <ShieldCheck aria-hidden className="size-3.5 text-primary-text" />
                    {t("platformAdminRole")}
                  </Chip>
                </div>
                <p className="text-caption text-text-muted">{t("platformAdminDescription")}</p>
              </>
            ) : roles.length > 0 ? (
              <div className="flex flex-wrap items-center gap-2">
                {roles.map((roleName) => (
                  <Chip key={roleName} variant="tag">
                    {roleName}
                  </Chip>
                ))}
              </div>
            ) : (
              <span className="text-body text-text-muted">{t("rolesEmpty")}</span>
            )}
          </dd>
        </div>
      </dl>
    </Card>
  );
}
