"use client";

import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  DetailHeader,
  EmptyState,
  formatDateTime,
  FormField,
  Input,
  notify,
  SectionTitle,
  Skeleton,
  StatusChip,
  Tabs,
  TabsContent,
  TabsList,
  TabsTrigger,
} from "@thi360/ui";
import { initialsOf } from "@thi360/web-kit/client";
import { ArrowLeft, UserX } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { usePathname, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState } from "react";
import { useForm } from "react-hook-form";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import { getErrorStatus } from "@/lib/api/query-client";
import { useListBackHref } from "@/lib/list-return";
import {
  defaultUsersApiDeps,
  type UpdateUserRequest,
  type UserDetail,
  type UsersApiDeps,
  USERS_QUERY_KEYS,
  UsersApiError,
} from "../api";
import { createUpdateUserSchema, type UpdateUserFormValues, USER_FIELD_MAX_LENGTH } from "../schema";
import {
  getUserDisplayStatus,
  mapUserErrorCodeToKey,
  resolveUsersErrorMessage,
} from "../utils";
import { UserActionDialogs, useUserActionController } from "./user-action-dialogs";
import { UserClassesTab } from "@/features/classes/components/user-classes-tab";
import { LearningProfileTab } from "./learning-profile-tab";
import { UserHistoryTab } from "./user-history-tab";
import { UserRolesPermissionsPlaceholder } from "./user-roles-permissions-placeholder";

/**
 * Tab của trang chi tiết, giữ trong `?tab=` để tải lại hoặc gửi đường dẫn vẫn mở đúng tab (DESIGN.md 5.13: tên và
 * giá trị query bằng tiếng Anh). Tab mặc định `info` không ghi vào URL.
 */
const DETAIL_TABS = ["info", "classes", "roles", "learning", "history"] as const;
type DetailTab = (typeof DETAIL_TABS)[number];
const DEFAULT_DETAIL_TAB: DetailTab = "info";

function isDetailTab(value: string | null): value is DetailTab {
  return value !== null && (DETAIL_TABS as readonly string[]).includes(value);
}

/** Ghi tab vào URL tại chỗ (không thêm mục lịch sử, không tải lại trang), giữ nguyên các tham số khác. */
function writeTabToUrl(pathname: string, tab: DetailTab): void {
  if (typeof window === "undefined") return;
  const params = new URLSearchParams(window.location.search);
  if (tab === DEFAULT_DETAIL_TAB) params.delete("tab");
  else params.set("tab", tab);
  const query = params.toString();
  window.history.replaceState(null, "", query ? `${pathname}?${query}` : pathname);
}

export interface UserDetailViewProps {
  userId: string;
  deps?: Partial<UsersApiDeps>;
}

export function UserDetailView({ userId, deps }: UserDetailViewProps) {
  const sessionState = useSession();
  const { can } = usePermissions();

  if (sessionState.status === "loading") {
    return <UserDetailSkeleton />;
  }

  if (sessionState.status === "ready" && !can("USER.VIEW")) {
    return <ForbiddenView />;
  }

  return <UserDetailContent userId={userId} deps={{ ...defaultUsersApiDeps, ...deps }} />;
}

export function UserDetailSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-label={common("loading")} className="flex flex-col gap-4">
      <Skeleton className="h-24 w-full" />
      <Skeleton className="h-10 w-96 max-w-full" />
      <Skeleton className="h-72 w-full" />
    </div>
  );
}

function UserDetailContent({ userId, deps }: { userId: string; deps: UsersApiDeps }) {
  const t = useTranslations("users");
  const common = useTranslations("common");
  const { can } = usePermissions();
  const queryClient = useQueryClient();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const backHref = useListBackHref("/users");
  const [selectedTab, setSelectedTab] = useState<DetailTab>(() => {
    const requested = searchParams.get("tab");
    return isDetailTab(requested) ? requested : DEFAULT_DETAIL_TAB;
  });
  // Tab không được xem (thiếu quyền) thì mở tab mặc định thay vì để trống nội dung.
  const activeTab: DetailTab =
    (selectedTab === "learning" && !can("USER.LEARNING_VIEW")) ||
    (selectedTab === "history" && !can("AUDIT.VIEW"))
      ? DEFAULT_DETAIL_TAB
      : selectedTab;

  function handleTabChange(value: string) {
    if (!isDetailTab(value)) return;
    setSelectedTab(value);
    writeTabToUrl(pathname, value);
  }

  const detailQuery = useQuery({
    queryKey: USERS_QUERY_KEYS.detail(userId),
    queryFn: () => deps.getUser(userId),
  });
  // Mục cuối breadcrumb: họ tên của tài khoản (tên đăng nhập khi họ tên trống).
  useSetBreadcrumbLeaf(detailQuery.data?.fullName || detailQuery.data?.username);

  // Mỗi tài khoản một tiêu đề trang riêng ("<tên đăng nhập> · Tài khoản · thi360.vn"); tiêu đề chung của route chỉ
  // dùng tới khi dữ liệu về. Trang kế tiếp tự đặt lại tiêu đề của nó khi điều hướng.
  const loadedUsername = detailQuery.data?.username;
  const accountsTitle = t("list.title");
  useEffect(() => {
    if (loadedUsername) document.title = `${loadedUsername} · ${accountsTitle} · thi360.vn`;
  }, [loadedUsername, accountsTitle]);

  function refreshUser() {
    void queryClient.invalidateQueries({ queryKey: USERS_QUERY_KEYS.detail(userId) });
    void queryClient.invalidateQueries({ queryKey: USERS_QUERY_KEYS.lists() });
    void queryClient.invalidateQueries({ queryKey: ["users", "audit", userId] });
  }

  const actionController = useUserActionController({
    deps,
    onMutated: refreshUser,
  });

  if (detailQuery.isLoading) {
    return <UserDetailSkeleton />;
  }

  if (detailQuery.isError) {
    const isNotFound = getErrorStatus(detailQuery.error) === 404;
    return (
      <div className="flex flex-col gap-4">
        <div>
          <Button asChild variant="link" size="sm">
            <Link href={backHref}>
              <ArrowLeft />
              <span>{t("detail.backToList")}</span>
            </Link>
          </Button>
        </div>
        <Card>
          <EmptyState
            icon={<UserX />}
            title={isNotFound ? t("detail.notFoundTitle") : t("detail.errorTitle")}
            description={
              isNotFound ? t("detail.notFoundDescription") : t("detail.errorDescription")
            }
            action={
              isNotFound ? (
                <Button asChild variant="secondary">
                  <Link href={backHref}>{t("detail.backToList")}</Link>
                </Button>
              ) : (
                <Button variant="secondary" onClick={() => void detailQuery.refetch()}>
                  {common("retry")}
                </Button>
              )
            }
          />
        </Card>
      </div>
    );
  }

  const user = detailQuery.data;
  if (!user) return null;

  const displayStatus = getUserDisplayStatus(user);
  const isDeleted = Boolean(user.deletedAt);
  const subtitleValues = {
    username: user.username,
    code: user.code,
    source: t(`sources.${user.source}`),
  };

  return (
    <div className="@container flex flex-col gap-5">
      <DetailHeader
        back={{ href: backHref, label: common("backTo.users") }}
        linkComponent={Link}
        // Ảnh chữ viết tắt nằm trong h1 nhưng `aria-hidden`: tên truy cập của tiêu đề vẫn là họ tên đầy đủ.
        titleProps={{ className: "flex items-center gap-3.5" }}
        title={
          <>
            <span
              aria-hidden
              className="grid size-13 shrink-0 place-items-center rounded-full bg-primary-50 text-title font-bold text-primary-text"
            >
              {initialsOf(user.fullName, user.username)}
            </span>
            <span className="min-w-0">{user.fullName}</span>
          </>
        }
        chips={<StatusChip tone={displayStatus.tone}>{t(`statuses.${displayStatus.status}`)}</StatusChip>}
        description={
          <span className="tabular-nums">
            {user.lastLoginAt
              ? t("detail.subtitle", {
                  ...subtitleValues,
                  lastLogin: formatDateTime(user.lastLoginAt, { fallback: "—" }),
                })
              : t("detail.subtitleNeverLoggedIn", subtitleValues)}
          </span>
        }
        actions={
          !isDeleted &&
          can("USER.MODIFY") && (
            <>
              <Button
                type="button"
                variant="secondary"
                disabled={actionController.checkingAction}
                onClick={() =>
                  actionController.openResetPassword({ id: user.id, username: user.username })
                }
              >
                {t("actions.resetPassword")}
              </Button>
              {user.status === "ACTIVE" ? (
                <Button
                  type="button"
                  variant="secondary"
                  loading={actionController.checkingAction}
                  onClick={() =>
                    void actionController.openDeactivate({ id: user.id, username: user.username })
                  }
                >
                  {t("actions.deactivate")}
                </Button>
              ) : (
                <Button
                  type="button"
                  variant="secondary"
                  disabled={actionController.checkingAction}
                  onClick={() =>
                    actionController.openActivate({ id: user.id, username: user.username })
                  }
                >
                  {t("actions.activate")}
                </Button>
              )}
              <Button
                type="button"
                variant="danger"
                loading={actionController.checkingAction}
                onClick={() =>
                  void actionController.openDelete({ id: user.id, username: user.username })
                }
              >
                {t("actions.delete")}
              </Button>
            </>
          )
        }
      />

      {isDeleted && (
        <div
          role="status"
          className="rounded-lg border border-border bg-neutral-bg px-4 py-3 text-body text-neutral"
        >
          {t("detail.deletedBanner", {
            time: formatDateTime(user.deletedAt, { fallback: "—" }),
            reason:
              user.deleteReason === "SELF_DELETED"
                ? t("detail.deleteReasonSelfDeleted")
                : (user.deleteReason ?? "—"),
          })}
        </div>
      )}

      {!isDeleted && user.status === "INACTIVE" && (
        <div
          role="status"
          className="rounded-lg border border-danger bg-danger-bg px-4 py-3 text-body text-danger"
        >
          {t("detail.inactiveBanner", {
            time: formatDateTime(user.inactivatedAt, { fallback: "—" }),
            reason: user.inactiveReason ?? "—",
          })}
        </div>
      )}

      <Tabs variant="content" value={activeTab} onValueChange={handleTabChange}>
        <TabsList aria-label={t("detail.tabsAriaLabel")}>
          <TabsTrigger value="info">{t("detail.tabs.info")}</TabsTrigger>
          {can("USER.LEARNING_VIEW") && (
            <TabsTrigger value="learning">{t("learning.tabLabel")}</TabsTrigger>
          )}
          <TabsTrigger value="classes">{t("detail.tabs.classes")}</TabsTrigger>
          <TabsTrigger value="roles">{t("detail.tabs.roles")}</TabsTrigger>
          {can("AUDIT.VIEW") && (
            <TabsTrigger value="history">{t("detail.tabs.history")}</TabsTrigger>
          )}
        </TabsList>

        <TabsContent value="info">
          <UserInfoTab
            key={`${user.id}-${user.version}`}
            user={user}
            canEdit={can("USER.MODIFY") && !isDeleted}
            updateUser={deps.updateUser}
            onUpdated={(updated) => {
              queryClient.setQueryData(USERS_QUERY_KEYS.detail(userId), updated);
              refreshUser();
            }}
            onReload={() => void detailQuery.refetch()}
          />
        </TabsContent>

        <TabsContent value="classes">
          <UserClassesTab userId={user.id} getUserClasses={deps.getUserClasses} />
        </TabsContent>

        <TabsContent value="roles">
          <UserRolesPermissionsPlaceholder userId={user.id} roles={user.roles} />
        </TabsContent>

        {can("USER.LEARNING_VIEW") && (
          <TabsContent value="learning">
            <LearningProfileTab
              userId={user.id}
              getUserLearning={deps.getUserLearning}
              getUserPracticeAnalysis={deps.getUserPracticeAnalysis}
            />
          </TabsContent>
        )}

        {can("AUDIT.VIEW") && (
          <TabsContent value="history">
            <UserHistoryTab
              userId={user.id}
              listUserAuditEvents={deps.listUserAuditEvents}
            />
          </TabsContent>
        )}
      </Tabs>

      <UserActionDialogs controller={actionController} />
    </div>
  );
}

function UserInfoTab({
  user,
  canEdit,
  updateUser,
  onUpdated,
  onReload,
}: {
  user: UserDetail;
  canEdit: boolean;
  updateUser: UsersApiDeps["updateUser"];
  onUpdated: (updated: UserDetail) => void;
  onReload: () => void;
}) {
  const t = useTranslations("users");
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [staleConflict, setStaleConflict] = useState(false);

  const schema = useMemo(
    () =>
      createUpdateUserSchema({
        fullNameRequired: t("validation.fullNameRequired"),
        fullNameMax: t("validation.fullNameMax"),
        emailInvalid: t("validation.emailInvalid"),
        emailMax: t("validation.emailMax"),
        phoneMax: t("validation.phoneMax"),
      }),
    [t],
  );

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isDirty },
  } = useForm<UpdateUserFormValues>({
    resolver: zodResolver(schema),
    // Kiểm tra khi rời ô (lần đầu) rồi kiểm tra lại theo từng thay đổi (U-16).
    mode: "onTouched",
    defaultValues: {
      fullName: user.fullName,
      email: user.email ?? "",
      phone: user.phone ?? "",
    },
  });

  const mutation = useMutation({
    mutationFn: (payload: UpdateUserRequest) => updateUser(user.id, payload),
    onSuccess: (updated) => {
      setSubmitError(null);
      setStaleConflict(false);
      notify.success(t("detail.saveSuccess"));
      onUpdated(updated);
    },
    onError: (error) => {
      if (error instanceof UsersApiError) {
        if (error.code === "VERSION_CONFLICT" || error.status === 412) {
          setStaleConflict(true);
          setSubmitError(t("errorCodes.VERSION_CONFLICT"));
          return;
        }
        if (error.code === "EMAIL_TAKEN" || error.code === "EMAIL_INVALID") {
          const key = mapUserErrorCodeToKey(error.code);
          if (key) {
            setError("email", { message: t(`errorCodes.${key}`) });
            return;
          }
        }
        for (const fe of error.fieldErrors) {
          const key = mapUserErrorCodeToKey(fe.code);
          const msg = key ? t(`errorCodes.${key}`) : t("errorCodes.VALIDATION_FAILED");
          if (fe.field === "fullName" || fe.field === "email" || fe.field === "phone") {
            setError(fe.field, { message: msg });
            return;
          }
        }
      }
      setSubmitError(
        resolveUsersErrorMessage(
          error,
          (code) => t(`errorCodes.${code}`),
          t("errorCodes.INTERNAL_ERROR"),
        ),
      );
    },
  });

  function handleFormSubmit(values: UpdateUserFormValues) {
    setSubmitError(null);
    setStaleConflict(false);
    mutation.mutate({
      fullName: values.fullName.trim(),
      email: values.email.trim(),
      phone: values.phone.trim(),
      version: user.version,
    });
  }

  const displayStatus = getUserDisplayStatus(user);

  return (
    // Hai thẻ cạnh nhau theo bề rộng vùng chứa (từ `@2xl`), không theo màn hình; danh sách thông tin chia hai cột
    // theo bề rộng của chính thẻ, kể cả trên điện thoại (giá trị dài xuống dòng ở bất kỳ ký tự nào).
    <div className="grid grid-cols-1 gap-4 @2xl:grid-cols-2">
      <Card className="@container flex flex-col gap-4">
        <SectionTitle title={t("detail.infoMetaTitle")} />
        <dl className="grid grid-cols-1 gap-3 @[17rem]:grid-cols-2 [&_dd]:wrap-anywhere">
          <div>
            <dt className="text-caption text-text-muted">{t("detail.codeLabel")}</dt>
            <dd className="text-body font-semibold text-text tabular-nums">{user.code}</dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.usernameLabel")}</dt>
            <dd className="text-body font-semibold text-text">{user.username}</dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.sourceLabel")}</dt>
            <dd className="text-body text-text">{t(`sources.${user.source}`)}</dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.statusLabel")}</dt>
            <dd className="mt-0.5">
              <StatusChip tone={displayStatus.tone}>
                {t(`statuses.${displayStatus.status}`)}
              </StatusChip>
            </dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.lastLoginLabel")}</dt>
            <dd className="text-body text-text tabular-nums">
              {user.lastLoginAt ? formatDateTime(user.lastLoginAt, { fallback: "—" }) : t("detail.neverLoggedIn")}
            </dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.mustChangePasswordLabel")}</dt>
            <dd className="text-body text-text">
              {user.mustChangePassword ? t("detail.yes") : t("detail.no")}
            </dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.createdAtLabel")}</dt>
            <dd className="text-body text-text tabular-nums">
              {formatDateTime(user.createdAt, { fallback: "—" })}
            </dd>
          </div>
          <div>
            <dt className="text-caption text-text-muted">{t("detail.updatedAtLabel")}</dt>
            <dd className="text-body text-text tabular-nums">
              {formatDateTime(user.updatedAt, { fallback: "—" })}
            </dd>
          </div>
        </dl>
      </Card>

      <Card className="flex flex-col gap-4">
        <SectionTitle title={t("detail.infoEditTitle")} />

        {submitError && (
          <div
            role="alert"
            className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-danger bg-danger-bg px-3 py-2 text-caption text-danger"
          >
            <span>{submitError}</span>
            {staleConflict && (
              <Button type="button" variant="secondary" size="sm" onClick={onReload}>
                {t("detail.reload")}
              </Button>
            )}
          </div>
        )}

        <form onSubmit={handleSubmit(handleFormSubmit)} className="flex flex-col gap-4" noValidate>
          <FormField label={t("detail.fullNameLabel")} required error={errors.fullName?.message}>
            {(controlProps) => (
              <Input
                {...controlProps}
                {...register("fullName")}
                // Sửa thông tin của người khác: tắt tự điền để trình duyệt không gợi ý thông tin của quản trị viên.
                autoComplete="off"
                maxLength={USER_FIELD_MAX_LENGTH.fullName}
                disabled={!canEdit || mutation.isPending}
              />
            )}
          </FormField>

          <FormField label={t("detail.emailLabel")} error={errors.email?.message}>
            {(controlProps) => (
              <Input
                {...controlProps}
                type="email"
                {...register("email")}
                autoComplete="off"
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                maxLength={USER_FIELD_MAX_LENGTH.email}
                disabled={!canEdit || mutation.isPending}
              />
            )}
          </FormField>

          <FormField label={t("detail.phoneLabel")} error={errors.phone?.message}>
            {(controlProps) => (
              <Input
                {...controlProps}
                type="tel"
                {...register("phone")}
                autoComplete="off"
                maxLength={USER_FIELD_MAX_LENGTH.phone}
                disabled={!canEdit || mutation.isPending}
              />
            )}
          </FormField>

          {canEdit && (
            <div className="flex justify-end">
              <Button type="submit" loading={mutation.isPending} disabled={!isDirty}>
                {t("detail.save")}
              </Button>
            </div>
          )}
        </form>
      </Card>
    </div>
  );
}
