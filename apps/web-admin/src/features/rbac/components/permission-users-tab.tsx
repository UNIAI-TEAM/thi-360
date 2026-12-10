"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  Chip,
  cn,
  ConfirmDialog,
  EmptyState,
  focusRingInset,
  IconButton,
  Input,
  ListCard,
  notify,
  Pagination,
  Select,
  Skeleton,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { Download, MinusCircle, Search, Shield, TriangleAlert, Users } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useCallback, useMemo, useState } from "react";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { useDebouncedSearch, useListUrlState } from "@/lib/list-url-state";
import { usePermissions } from "@/features/session/session-provider";
import {
  exportUsersByPermission as defaultExportUsersByPermission,
  getUserPermissions as defaultGetUserPermissions,
  listPermissions as defaultListPermissions,
  listUsersByPermission as defaultListUsersByPermission,
  rbacKeys,
  updateUserPermissions as defaultUpdateUserPermissions,
  type ListPermissionUsersParams,
} from "../api";
import {
  KNOWN_OBJECT_CODES,
  resolveObjectName,
  resolvePermissionName,
  resolvePermissionShortName,
  resolveRbacErrorMessage,
  resolveRoleName,
  type RbacTranslator,
} from "../messages";
import { FILTER_GRID } from "../styles";
import type {
  PageResponsePermissionUserResponse,
  PermissionResponse,
  PermissionSourceType,
  PermissionUserResponse,
  UpdateUserPermissionsRequest,
  UserDirectPermissionsResponse,
  UserStatus,
} from "../types";

/**
 * Bề rộng khung (px) dưới đó bảng tài khoản theo quyền thành danh sách thẻ: 36rem. Bảng nằm ở khung phải của bố cục
 * hai khung, hẹp hơn vùng nội dung: trên máy tính khung này hẹp nhất khoảng 600px (cửa sổ khoảng 1210px, lúc hai khung
 * vừa đứng cạnh nhau ở `@4xl`; xem ghi chú ở bố cục bên dưới), nên ngưỡng phải dưới mức đó để từ cửa sổ 1024px trở lên
 * vẫn là bảng năm cột như cũ. Ngưỡng mặc định 640px sẽ đổi cửa sổ 1210–1280px sang thẻ.
 */
const USERS_CARD_BREAKPOINT = 576;

export interface PermissionUsersTabProps {
  selectedPermissionCode?: string | null;
  onSelectPermission?: (permissionCode: string) => void;
  onAssignMany?: (permissionCode: string) => void;
  onViewRoles?: () => void;
  listPermissions?: () => Promise<PermissionResponse[]>;
  listUsersByPermission?: (
    id: string,
    params?: ListPermissionUsersParams,
  ) => Promise<PageResponsePermissionUserResponse>;
  exportUsersByPermission?: (
    id: string,
    params?: Omit<ListPermissionUsersParams, "page" | "size">,
  ) => Promise<{ blob: Blob; fileName: string }>;
  getUserPermissions?: (userId: string) => Promise<UserDirectPermissionsResponse>;
  updateUserPermissions?: (
    userId: string,
    payload: UpdateUserPermissionsRequest,
  ) => Promise<UserDirectPermissionsResponse>;
}

function getObjectRank(objectCode: string): number {
  const index = (KNOWN_OBJECT_CODES as readonly string[]).indexOf(objectCode);
  return index === -1 ? KNOWN_OBJECT_CODES.length : index;
}

function triggerBlobDownload(blob: Blob, fileName: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}

const PERM_USERS_PAGE_SIZES = [10, 20, 50];
const PERM_USERS_FILTER_PARAMS = ["q", "source", "status", "page", "size"] as const;

interface PermissionUsersTabFilters {
  q: string;
  source: "ALL" | PermissionSourceType;
  status: "ALL" | UserStatus;
  page: number;
  size: number;
}

function parsePermissionUsersFilters(search: string): PermissionUsersTabFilters {
  const sp = new URLSearchParams(search);
  const rawSource = sp.get("source");
  const source: "ALL" | PermissionSourceType =
    rawSource === "ROLE" || rawSource === "DIRECT" ? rawSource : "ALL";
  const rawStatus = sp.get("status");
  const status: "ALL" | UserStatus =
    rawStatus === "ACTIVE" || rawStatus === "INACTIVE" ? rawStatus : "ALL";
  const page = Number.parseInt(sp.get("page") ?? "", 10);
  const size = Number.parseInt(sp.get("size") ?? "", 10);
  return {
    q: sp.get("q")?.trim() ?? "",
    source,
    status,
    page: Number.isFinite(page) && page > 0 ? page : 1,
    size: PERM_USERS_PAGE_SIZES.includes(size) ? size : 20,
  };
}

function serializePermissionUsersFilters(
  filters: PermissionUsersTabFilters,
  baseSearch = "",
): string {
  const sp = new URLSearchParams(baseSearch);
  for (const key of PERM_USERS_FILTER_PARAMS) sp.delete(key);
  if (filters.q.trim()) sp.set("q", filters.q.trim());
  if (filters.source !== "ALL") sp.set("source", filters.source);
  if (filters.status !== "ALL") sp.set("status", filters.status);
  if (filters.page > 1) sp.set("page", String(filters.page));
  if (filters.size !== 20) sp.set("size", String(filters.size));
  return sp.toString();
}

function applyPermissionUsersFiltersPatch(
  current: PermissionUsersTabFilters,
  patch: Partial<PermissionUsersTabFilters>,
): PermissionUsersTabFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

export function PermissionUsersTab({
  selectedPermissionCode,
  onSelectPermission,
  onAssignMany,
  onViewRoles,
  listPermissions = defaultListPermissions,
  listUsersByPermission = defaultListUsersByPermission,
  exportUsersByPermission = defaultExportUsersByPermission,
  getUserPermissions = defaultGetUserPermissions,
  updateUserPermissions = defaultUpdateUserPermissions,
}: PermissionUsersTabProps) {
  const t = useTranslations("rbac");
  const commonT = useTranslations("common");
  const formatter = useFormatter();
  const rbacT: RbacTranslator = (key, values) => t(key, values);
  const { can } = usePermissions();
  const queryClient = useQueryClient();

  const canAssign = can("USER.ASSIGN");
  const canViewRoles = can("ROLE.VIEW");

  const [permissionSearch, setPermissionSearch] = useState("");
  const { state: filters, update: updateFilters } = useListUrlState<PermissionUsersTabFilters>({
    listPath: "/rbac/users",
    parse: parsePermissionUsersFilters,
    serialize: serializePermissionUsersFilters,
    applyPatch: applyPermissionUsersFiltersPatch,
  });
  const {
    q: accountSearch,
    source: sourceFilter,
    status: statusFilter,
    page,
    size: pageSize,
  } = filters;
  const commitAccountSearch = useCallback((q: string) => updateFilters({ q }), [updateFilters]);
  const accountSearchField = useDebouncedSearch(accountSearch, commitAccountSearch);
  const [revokeTarget, setRevokeTarget] = useState<PermissionUserResponse | null>(null);

  const permissionsQuery = useQuery({
    queryKey: rbacKeys.permissions(),
    queryFn: () => listPermissions(),
  });

  const sortedPermissions = useMemo(() => {
    const items = permissionsQuery.data ?? [];
    return [...items].sort(
      (a, b) =>
        getObjectRank(a.groupCode) - getObjectRank(b.groupCode) || a.bitIndex - b.bitIndex,
    );
  }, [permissionsQuery.data]);

  const filteredPermissions = useMemo(() => {
    const query = permissionSearch.trim().toLowerCase();
    if (!query) return sortedPermissions;
    return sortedPermissions.filter((perm) => {
      const objectName = resolveObjectName(rbacT, perm.groupCode, perm.groupName).toLowerCase();
      const permName = resolvePermissionName(rbacT, perm.code, perm.name).toLowerCase();
      return (
        perm.code.toLowerCase().includes(query) ||
        objectName.includes(query) ||
        permName.includes(query) ||
        perm.name.toLowerCase().includes(query)
      );
    });
  }, [permissionSearch, sortedPermissions, t]); // eslint-disable-line react-hooks/exhaustive-deps

  const activePermission = useMemo(() => {
    if (sortedPermissions.length === 0) return null;
    if (selectedPermissionCode) {
      const matched = sortedPermissions.find(
        (item) => item.code.toUpperCase() === selectedPermissionCode.toUpperCase(),
      );
      if (matched) return matched;
    }
    return sortedPermissions[0]!;
  }, [selectedPermissionCode, sortedPermissions]);

  const userQueryParams: ListPermissionUsersParams = useMemo(
    () => ({
      ...(sourceFilter !== "ALL" ? { source: sourceFilter } : {}),
      ...(statusFilter !== "ALL" ? { status: statusFilter } : {}),
      ...(accountSearch.trim() ? { q: accountSearch.trim() } : {}),
      page: page - 1,
      size: pageSize,
    }),
    [accountSearch, page, pageSize, sourceFilter, statusFilter],
  );

  const usersQuery = useQuery({
    queryKey: activePermission
      ? rbacKeys.permissionUsers(activePermission.id, userQueryParams)
      : ["rbac", "permission-users", "none"],
    queryFn: () => listUsersByPermission(activePermission!.id, userQueryParams),
    placeholderData: keepPreviousWhileSameScope(
      activePermission ? rbacKeys.permissionUsers(activePermission.id, userQueryParams) : ["rbac", "permission-users", "none"],
    ),
    enabled: Boolean(activePermission),
  });

  const exportMutation = useMutation({
    mutationFn: async () => {
      if (!activePermission) return null;
      return exportUsersByPermission(activePermission.id, {
        ...(sourceFilter !== "ALL" ? { source: sourceFilter } : {}),
        ...(statusFilter !== "ALL" ? { status: statusFilter } : {}),
        ...(accountSearch.trim() ? { q: accountSearch.trim() } : {}),
      });
    },
    onSuccess: (result) => {
      if (!result) return;
      triggerBlobDownload(result.blob, result.fileName);
    },
    onError: (error) => {
      notify.error(resolveRbacErrorMessage(rbacT, error, "permissionUsers.exportError"));
    },
  });

  const revokeMutation = useMutation({
    mutationFn: async (user: PermissionUserResponse) => {
      if (!activePermission) return;
      const current = await getUserPermissions(user.userId);
      const nextCodes = current.permissions
        .map((item) => item.permissionCode)
        .filter((code) => code !== activePermission.code);
      await updateUserPermissions(user.userId, { permissionCodes: nextCodes });
    },
    onSuccess: async (_data, user) => {
      setRevokeTarget(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["rbac", "permissions"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "permission-users"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "users"] }),
        queryClient.invalidateQueries({ queryKey: rbacKeys.userRoles(user.userId) }),
        queryClient.invalidateQueries({ queryKey: rbacKeys.userDirectPermissions(user.userId) }),
        queryClient.invalidateQueries({ queryKey: rbacKeys.userEffectivePermissions(user.userId) }),
      ]);
      notify.success(t("permissionUsers.revokeSuccess", { username: user.username }));
    },
    onError: (error) => {
      setRevokeTarget(null);
      notify.error(resolveRbacErrorMessage(rbacT, error, "permissionUsers.revokeError"));
    },
  });

  const sourceOptions = useMemo(
    () => [
      { value: "ALL", label: t("permissionUsers.filterSourceAll") },
      { value: "ROLE", label: t("permissionUsers.filterSourceRole") },
      { value: "DIRECT", label: t("permissionUsers.filterSourceDirect") },
    ],
    [t],
  );

  const statusOptions = useMemo(
    () => [
      { value: "ALL", label: t("permissionUsers.filterStatusAll") },
      { value: "ACTIVE", label: t("permissionUsers.filterStatusActive") },
      { value: "INACTIVE", label: t("permissionUsers.filterStatusInactive") },
    ],
    [t],
  );

  // Chip, chữ chi tiết và nút thao tác dùng chung cho bảng và dạng thẻ (khung hẹp).
  const statusChip = (user: PermissionUserResponse) => (
    <StatusChip
      tone={user.status === "ACTIVE" ? "success" : user.status === "INACTIVE" ? "neutral" : "info"}
    >
      {t(`userStatuses.${user.status}`)}
    </StatusChip>
  );

  function renderSourceChips(user: PermissionUserResponse) {
    const hasRole = user.sources.some((item) => item.type === "ROLE");
    const hasDirect = user.sources.some((item) => item.type === "DIRECT");
    return (
      <>
        {hasRole && <Chip variant="tag">{t("permissionUsers.roleSource")}</Chip>}
        {hasDirect && <StatusChip tone="warning">{t("permissionUsers.directSource")}</StatusChip>}
      </>
    );
  }

  /** Chữ của cột Chi tiết: các vai trò cấp quyền, và ai gán trực tiếp, ngày nào, lý do gì. */
  function sourceDetails(user: PermissionUserResponse): string[] {
    const details: string[] = [];
    const roleNames = user.sources
      .filter((item) => item.type === "ROLE")
      .map((item) => resolveRoleName(rbacT, item.roleCode ?? "", item.roleName ?? ""));
    if (roleNames.length > 0) {
      details.push(t("permissionUsers.roleDetail", { roles: roleNames.join(", ") }));
    }
    const directSource = user.sources.find((item) => item.type === "DIRECT");
    if (directSource) {
      details.push(
        t("permissionUsers.directDetail", {
          actor: directSource.grantedByUsername ?? t("permissionUsers.unknownActor"),
          date: directSource.grantedAt
            ? formatter.dateTime(new Date(directSource.grantedAt), {
                day: "2-digit",
                month: "2-digit",
                year: "numeric",
              })
            : "—",
          reason: directSource.reason ?? "",
        }),
      );
    }
    return details;
  }

  function renderActions(user: PermissionUserResponse) {
    const hasDirect = user.sources.some((item) => item.type === "DIRECT");
    const hasRole = user.sources.some((item) => item.type === "ROLE");
    const canRevoke = hasDirect && canAssign;
    const canOpenRoles = hasRole && canViewRoles && onViewRoles !== undefined;
    if (!canRevoke && !canOpenRoles) return null;
    return (
      <>
        {canRevoke && (
          <IconButton
            icon={<MinusCircle />}
            tone="danger"
            aria-label={t("permissionUsers.revokeAria", { username: user.username })}
            tooltip={t("permissionUsers.revokeTooltip")}
            onClick={() => setRevokeTarget(user)}
          />
        )}
        {canOpenRoles && (
          <IconButton
            icon={<Shield />}
            aria-label={t("permissionUsers.viewRoleAria", { username: user.username })}
            tooltip={t("permissionUsers.viewRoleTooltip")}
            onClick={onViewRoles}
          />
        )}
      </>
    );
  }

  // `data-col` của cột Nguồn và Chi tiết là mốc cho e2e (`e2e/tests/rbac.spec.ts`) tìm đúng ô của một dòng.
  const columns = useMemo<ColumnDef<PermissionUserResponse>[]>(() => {
    return [
      {
        id: "account",
        header: t("permissionUsers.columns.account"),
        enableSorting: false,
        cell: ({ row }) => {
          const u = row.original;
          return (
            <div className="py-2">
              <div className="font-semibold wrap-anywhere text-text">{u.username}</div>
              <div className="text-caption wrap-break-word text-text-muted">
                {u.fullName} · {u.code}
              </div>
            </div>
          );
        },
      },
      {
        id: "source",
        header: t("permissionUsers.columns.source"),
        enableSorting: false,
        cell: ({ row }) => (
          <div data-col="source" className="flex flex-wrap gap-1.5">
            {renderSourceChips(row.original)}
          </div>
        ),
      },
      {
        id: "detail",
        header: t("permissionUsers.columns.detail"),
        enableSorting: false,
        cell: ({ row }) => (
          // Bề rộng tối thiểu để chữ không bị ép xuống từng từ một dòng khi bảng hẹp (UNI-2586).
          <div data-col="detail" className="flex min-w-48 flex-col gap-1 text-text-secondary">
            {sourceDetails(row.original).map((detail) => (
              <span key={detail}>{detail}</span>
            ))}
          </div>
        ),
      },
      {
        id: "status",
        header: t("permissionUsers.columns.status"),
        enableSorting: false,
        cell: ({ row }) => statusChip(row.original),
      },
      {
        id: "actions",
        header: () => (
          <span className="block text-right">{t("permissionUsers.columns.actions")}</span>
        ),
        enableSorting: false,
        cell: ({ row }) => (
          <div className="flex items-center justify-end gap-1">{renderActions(row.original)}</div>
        ),
      },
    ];
  }, [canAssign, canViewRoles, formatter, onViewRoles, t]); // eslint-disable-line react-hooks/exhaustive-deps

  /**
   * Dạng thẻ khi khung phải hẹp hơn 36rem (DESIGN.md mục 5.9): tên đăng nhập và nút thao tác, họ tên và mã ở dòng phụ,
   * chip trạng thái (luôn hiện) rồi chip nguồn quyền, cuối cùng chữ của cột Chi tiết. Bảng không có liên kết tới chi
   * tiết tài khoản nên thẻ cũng không có.
   */
  const cards: TableCards<PermissionUserResponse> = {
    breakpoint: USERS_CARD_BREAKPOINT,
    render: (user) => {
      const actions = renderActions(user);
      const details = sourceDetails(user);
      return (
        <ListCard
          title={user.username}
          actions={actions}
          caption={`${user.fullName} · ${user.code}`}
          status={statusChip(user)}
          tags={renderSourceChips(user)}
        >
          {details.length > 0 && (
            <p className="text-caption wrap-break-word text-text-muted">{details.join(" · ")}</p>
          )}
        </ListCard>
      );
    },
  };

  const activeObjectName = activePermission
    ? resolveObjectName(rbacT, activePermission.groupCode, activePermission.groupName)
    : "";
  const activePermissionName = activePermission
    ? resolvePermissionName(rbacT, activePermission.code, activePermission.name)
    : "";
  const activePermissionShortName = activePermission
    ? resolvePermissionShortName(rbacT, activePermission.code, activePermission.name)
    : "";

  const users = usersQuery.data?.items ?? [];
  const totalUsers = usersQuery.data?.totalItems ?? 0;

  return (
    // Hai khung xếp theo bề rộng của chính vùng chứa (container query), không theo bề rộng màn hình: vùng nội
    // dung đã hẹp hơn màn hình 248px vì có sidebar. Ngưỡng `@4xl` = 56rem (896px, tức cửa sổ từ khoảng 1210px):
    // cột trái 280px, khung phải còn từ 600px và đạt 673px ở cửa sổ 1280px, vừa bảng năm cột. Từ `@5xl` = 64rem
    // (cửa sổ từ khoảng 1340px) cột trái về 320px. Dưới ngưỡng thì xếp chồng, danh sách quyền cao tối đa 320px
    // để bảng không bị đẩy quá xa xuống dưới.
    <div className="@container flex flex-wrap items-start gap-4">
      <Card
        padding="none"
        role="region"
        aria-labelledby="rbac-perm-picker-heading"
        className="w-full overflow-hidden @4xl:w-[280px] @4xl:shrink-0 @5xl:w-[320px]"
      >
        <div className="flex flex-col gap-2.5 p-4">
          <h2 id="rbac-perm-picker-heading" className="text-title font-semibold text-text">
            {t("permissionUsers.pickerLabel")}
          </h2>
          <label className="flex flex-col gap-1.5 text-caption text-text-muted">
            <span>{t("permissionUsers.pickerSearchLabel")}</span>
            <Input
              type="search"
              value={permissionSearch}
              leadingIcon={<Search />}
              placeholder={t("permissionUsers.pickerSearchPlaceholder")}
              onChange={(event) => setPermissionSearch(event.target.value)}
            />
          </label>
        </div>

        {permissionsQuery.isPending ? (
          <div role="status" aria-label={commonT("loading")} className="flex flex-col gap-2 p-4 pt-0">
            <Skeleton className="h-14 w-full" />
            <Skeleton className="h-14 w-full" />
            <Skeleton className="h-14 w-full" />
          </div>
        ) : permissionsQuery.isError ? (
          <div className="p-4 pt-0">
            <EmptyState
              icon={<TriangleAlert />}
              title={t("permissionsTab.errorTitle")}
              description={t("permissionsTab.errorDescription")}
              action={
                <Button variant="secondary" onClick={() => permissionsQuery.refetch()}>
                  {t("actions.retry")}
                </Button>
              }
            />
          </div>
        ) : filteredPermissions.length === 0 ? (
          <div className="p-4 pt-0">
            <EmptyState
              icon={<Search />}
              title={t("permissionsTab.emptyTitle")}
              description={t("permissionsTab.emptyDescription")}
            />
          </div>
        ) : (
          // Khi xếp chồng, danh sách thấp lại để bảng bên dưới không bị đẩy khỏi màn hình; bóng ở mép báo còn
          // quyền để cuộn tới.
          <ul className="scroll-shadows-y m-0 max-h-80 list-none overflow-y-auto p-0 @4xl:max-h-[640px]">
            {filteredPermissions.map((perm) => {
              const isSelected = activePermission?.id === perm.id;
              const objName = resolveObjectName(rbacT, perm.groupCode, perm.groupName);
              const permName = resolvePermissionName(rbacT, perm.code, perm.name);
              return (
                <li key={perm.id} className="border-t border-border">
                  <button
                    type="button"
                    aria-pressed={isSelected}
                    onClick={() => {
                      updateFilters({ page: 1 });
                      onSelectPermission?.(perm.code);
                    }}
                    className={cn(
                      "flex min-h-[60px] w-full cursor-pointer items-center gap-2.5 px-4 py-2 text-left transition-colors duration-150",
                      focusRingInset,
                      // Mục thường không tô nền (thẻ đã có nền `surface`): cách dự phòng của `scroll-shadows-y`
                      // vẽ bóng bằng nền của danh sách, mục có nền đặc sẽ che mất.
                      isSelected
                        ? "border-l-[3px] border-l-primary-600 bg-primary-50"
                        : "hover:bg-subtle",
                    )}
                  >
                    <span className="min-w-0 flex-1">
                      {/* Tối đa hai dòng thay vì cắt một dòng: tên dài vẫn đọc được cả trên màn cảm ứng và bằng bàn phím. */}
                      <span className="line-clamp-2 font-semibold wrap-anywhere text-text">
                        {objName} · {permName}
                      </span>
                      <span className="block text-caption wrap-anywhere text-text-muted">
                        {perm.code}
                      </span>
                    </span>
                    <Chip variant="tag" className="shrink-0 tabular-nums">
                      {t("permissionUsers.userCountChip", { count: perm.userCount })}
                    </Chip>
                  </button>
                </li>
              );
            })}
          </ul>
        )}
      </Card>

      <Card
        padding="none"
        role="region"
        aria-labelledby="rbac-perm-users-heading"
        className="@container min-w-0 flex-[1_1_100%] overflow-hidden @4xl:flex-1"
      >
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-4 py-3.5">
          <div className="min-w-0">
            <h2 id="rbac-perm-users-heading" className="text-title font-semibold wrap-anywhere text-text">
              {activePermission ? (
                <>
                  {activeObjectName} · {activePermissionName} ·{" "}
                  <span className="font-normal text-text-muted">{activePermission.code}</span>
                </>
              ) : (
                t("tabs.users")
              )}
            </h2>
            {activePermission && (
              <p className="mt-0.5 text-caption text-text-muted">
                {t("permissionUsers.summaryCount", {
                  count: usersQuery.data ? totalUsers : activePermission.userCount,
                })}
              </p>
            )}
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Button
              variant="secondary"
              loading={exportMutation.isPending}
              disabled={!activePermission}
              onClick={() => exportMutation.mutate()}
            >
              <Download aria-hidden="true" className="size-4" />
              <span>{t("permissionUsers.exportExcel")}</span>
            </Button>
            {canAssign && activePermission && onAssignMany && (
              <Button
                variant="primary"
                onClick={() => onAssignMany(activePermission.code)}
              >
                {t("permissionUsers.assignMany")}
              </Button>
            )}
          </div>
        </div>

        {/* Từ @xl (576px) ô tìm kiếm và hai ô chọn vừa một dòng; hẹp hơn thì xếp lưới (FILTER_GRID). */}
        <div
          className={cn(
            FILTER_GRID,
            "border-b border-border px-4 py-3 @xl:flex @xl:flex-wrap @xl:items-end",
          )}
        >
          <label className="col-span-full flex flex-col gap-1.5 text-caption text-text-muted @xl:max-w-[300px] @xl:min-w-[200px] @xl:flex-[2_1_220px]">
            <span>{t("permissionUsers.filterSearchLabel")}</span>
            <Input
              type="search"
              value={accountSearchField.value}
              leadingIcon={<Search />}
              placeholder={t("permissionUsers.filterAccountPlaceholder")}
              onChange={(event) => accountSearchField.onChange(event.target.value)}
            />
          </label>

          <div className="flex min-w-0 flex-col gap-1.5 @xl:min-w-[150px] @xl:flex-[1_1_150px]">
            <span className="text-caption text-text-muted">
              {t("permissionUsers.filterSourceLabel")}
            </span>
            <Select
              aria-label={t("permissionUsers.filterSourceLabel")}
              value={sourceFilter}
              options={sourceOptions}
              onValueChange={(next) => {
                updateFilters({
                  source: next as "ALL" | PermissionSourceType,
                  q: accountSearchField.flush(),
                });
              }}
            />
          </div>

          <div className="flex min-w-0 flex-col gap-1.5 @xl:min-w-[150px] @xl:flex-[1_1_150px]">
            <span className="text-caption text-text-muted">
              {t("permissionUsers.filterStatusLabel")}
            </span>
            <Select
              aria-label={t("permissionUsers.filterStatusLabel")}
              value={statusFilter}
              options={statusOptions}
              onValueChange={(next) => {
                updateFilters({
                  status: next as "ALL" | UserStatus,
                  q: accountSearchField.flush(),
                });
              }}
            />
          </div>
        </div>

        <Table
          data={users}
          columns={columns}
          cards={cards}
          getRowId={(row) => row.userId}
          loading={permissionsQuery.isPending || usersQuery.isPending}
          refreshing={usersQuery.isPlaceholderData}
          aria-label={t("tabs.users")}
          error={
            usersQuery.isError ? (
              <EmptyState
                icon={<TriangleAlert />}
                title={t("permissionUsers.errorTitle")}
                description={t("permissionUsers.errorDescription")}
                action={
                  <Button variant="secondary" onClick={() => usersQuery.refetch()}>
                    {t("actions.retry")}
                  </Button>
                }
              />
            ) : undefined
          }
          empty={
            <EmptyState
              icon={<Users />}
              title={t("permissionUsers.emptyTitle")}
              description={t("permissionUsers.emptyDescription")}
            />
          }
        />

        {totalUsers > 0 && (
          <div className="border-t border-border px-4 py-3">
            <Pagination
              page={page}
              pageSize={pageSize}
              total={totalUsers}
              onPageChange={(nextPage) => updateFilters({ page: nextPage })}
              onPageSizeChange={(nextSize) => updateFilters({ size: nextSize })}
              labels={{
                nav: t("rolesTab.pagination.nav"),
                previous: t("rolesTab.pagination.previous"),
                next: t("rolesTab.pagination.next"),
                rowsPerPage: t("rolesTab.pagination.rowsPerPage"),
                page: (num) => t("rolesTab.pagination.page", { page: num }),
                range: ({ from, to, total: rangeTotal }) =>
                  t("rolesTab.pagination.range", { from, to, total: rangeTotal }),
              }}
            />
          </div>
        )}

        <div className="border-t border-border px-4 py-3 text-caption text-text-muted">
          {t("permissionUsers.footnote")}
        </div>
      </Card>
      <ConfirmDialog
        open={Boolean(revokeTarget)}
        onOpenChange={(open) => {
          if (!open) setRevokeTarget(null);
        }}
        tone="danger"
        loading={revokeMutation.isPending}
        title={t("permissionUsers.revokeConfirmTitle")}
        description={
          revokeTarget
            ? t("permissionUsers.revokeConfirmDescription", {
                permission: activePermissionShortName,
                username: revokeTarget.username,
              })
            : ""
        }
        confirmLabel={t("permissionUsers.revokeConfirmAction")}
        cancelLabel={t("actions.cancel")}
        closeLabel={t("actions.close")}
        onConfirm={() => {
          if (revokeTarget) {
            revokeMutation.mutate(revokeTarget);
          }
        }}
      />
    </div>
  );
}
