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
  focusRing,
  FormField,
  IconButton,
  Input,
  ListCard,
  notify,
  Pagination,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { Eye, Pencil, Search, Shield, Trash2, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useMemo, useState } from "react";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { useDebouncedSearch, useListUrlState } from "@/lib/list-url-state";
import { usePermissions } from "@/features/session/session-provider";
import { FILTER_FORM, FILTER_SEARCH } from "@/features/users/components/list-filters";
import {
  deleteRole as defaultDeleteRole,
  listPermissions as defaultListPermissions,
  listRoles as defaultListRoles,
  rbacKeys,
  type ListRolesParams,
} from "../api";
import {
  KNOWN_OBJECT_CODES,
  KNOWN_PERMISSION_CODES,
  resolveObjectName,
  resolvePermissionName,
  resolveRbacErrorMessage,
  resolveRoleName,
  type RbacTranslator,
} from "../messages";
import type {
  AccessScope,
  PageResponseRoleSummaryResponse,
  PermissionObjectGroup,
  PermissionResponse,
  RoleSummaryResponse,
} from "../types";
import { groupPermissionsByObject } from "./object-permission-picker";
import { RoleDialog, type RoleDialogProps } from "./role-dialog";

export interface RolesTabProps {
  createOpen?: boolean;
  onCreateOpenChange?: (open: boolean) => void;
  /** Bấm số tài khoản đang giữ: sang tab "Người dùng theo vai trò" với vai trò này. */
  onSelectRoleUsers?: (roleCode: string) => void;
  listRoles?: (params?: ListRolesParams) => Promise<PageResponseRoleSummaryResponse>;
  listPermissions?: () => Promise<PermissionResponse[]>;
  deleteRole?: (id: string) => Promise<void>;
  roleDialogApi?: Pick<
    RoleDialogProps,
    "getRole" | "createRole" | "updateRole" | "updateRolePermissions"
  >;
}

function buildFallbackPermissions(t: RbacTranslator): PermissionResponse[] {
  return KNOWN_PERMISSION_CODES.map((code, index) => {
    const objectCode = code.split(".")[0] ?? "USER";
    const groupCode = (KNOWN_OBJECT_CODES as readonly string[]).includes(objectCode)
      ? objectCode
      : "USER";
    return {
      id: code,
      code,
      bitIndex: index,
      groupCode,
      groupName: resolveObjectName(t, groupCode),
      name: resolvePermissionName(t, code),
      scope: "MANAGE",
      roleCount: 0,
      userCount: 0,
    };
  });
}

const ROLES_PAGE_SIZES = [10, 20, 50];
const ROLES_FILTER_PARAMS = ["q", "access", "page", "size"] as const;

interface RolesTabFilters {
  q: string;
  access: "ALL" | AccessScope;
  page: number;
  size: number;
}

function parseRolesFilters(search: string): RolesTabFilters {
  const sp = new URLSearchParams(search);
  const rawAccess = sp.get("access");
  const access: "ALL" | AccessScope =
    rawAccess === "MANAGE" || rawAccess === "EXAM" ? rawAccess : "ALL";
  const page = Number.parseInt(sp.get("page") ?? "", 10);
  const size = Number.parseInt(sp.get("size") ?? "", 10);
  return {
    q: sp.get("q")?.trim() ?? "",
    access,
    page: Number.isFinite(page) && page > 0 ? page : 1,
    size: ROLES_PAGE_SIZES.includes(size) ? size : 20,
  };
}

function serializeRolesFilters(filters: RolesTabFilters, baseSearch = ""): string {
  const sp = new URLSearchParams(baseSearch);
  for (const key of ROLES_FILTER_PARAMS) sp.delete(key);
  if (filters.q.trim()) sp.set("q", filters.q.trim());
  if (filters.access !== "ALL") sp.set("access", filters.access);
  if (filters.page > 1) sp.set("page", String(filters.page));
  if (filters.size !== 20) sp.set("size", String(filters.size));
  return sp.toString();
}

function applyRolesFiltersPatch(
  current: RolesTabFilters,
  patch: Partial<RolesTabFilters>,
): RolesTabFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

export function RolesTab({
  createOpen = false,
  onCreateOpenChange,
  onSelectRoleUsers,
  listRoles = defaultListRoles,
  listPermissions = defaultListPermissions,
  deleteRole = defaultDeleteRole,
  roleDialogApi,
}: RolesTabProps) {
  const t = useTranslations("rbac");
  const rbacT: RbacTranslator = (key, values) => t(key, values);
  const { can } = usePermissions();
  const queryClient = useQueryClient();

  const canModify = can("ROLE.MODIFY");
  const canViewPermissions = can("PERMISSION.VIEW");
  const canOpenRoleUsers = can("ROLE.VIEW") && can("USER.VIEW") && onSelectRoleUsers !== undefined;

  const { state: filters, update: updateFilters } = useListUrlState<RolesTabFilters>({
    listPath: "/rbac/roles",
    parse: parseRolesFilters,
    serialize: serializeRolesFilters,
    applyPatch: applyRolesFiltersPatch,
  });
  const { q: search, access: accessFilter, page, size: pageSize } = filters;
  const commitSearch = useCallback((q: string) => updateFilters({ q }), [updateFilters]);
  const searchField = useDebouncedSearch(search, commitSearch);

  const [dialogState, setDialogState] = useState<{
    open: boolean;
    mode: "create" | "edit" | "view";
    roleId?: string;
  }>({ open: false, mode: "create" });
  const [deleteTarget, setDeleteTarget] = useState<RoleSummaryResponse | null>(null);

  const rolesParams: ListRolesParams = useMemo(
    () => ({
      ...(search.trim() ? { q: search.trim() } : {}),
      ...(accessFilter !== "ALL" ? { access: accessFilter } : {}),
      page: page - 1,
      size: pageSize,
    }),
    [search, accessFilter, page, pageSize],
  );

  const rolesQuery = useQuery({
    queryKey: rbacKeys.roles(rolesParams),
    queryFn: () => listRoles(rolesParams),
    placeholderData: keepPreviousWhileSameScope(rbacKeys.roles(rolesParams)),
  });

  const permissionsQuery = useQuery({
    queryKey: rbacKeys.permissions(),
    queryFn: () => listPermissions(),
    enabled: canViewPermissions,
  });

  const permissionGroups = useMemo<PermissionObjectGroup[]>(() => {
    const items =
      canViewPermissions && permissionsQuery.data
        ? permissionsQuery.data
        : buildFallbackPermissions(rbacT);
    return groupPermissionsByObject(items, rbacT);
  }, [canViewPermissions, permissionsQuery.data, t]); // eslint-disable-line react-hooks/exhaustive-deps

  const deleteMutation = useMutation({
    mutationFn: (roleId: string) => deleteRole(roleId),
    onSuccess: async () => {
      setDeleteTarget(null);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["rbac", "roles"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "permissions"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "permission-users"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "users"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "user-roles"] }),
        queryClient.invalidateQueries({ queryKey: ["rbac", "user-effective-permissions"] }),
      ]);
      notify.success(t("rolesTab.deleteSuccess"));
    },
    onError: (error) => {
      setDeleteTarget(null);
      notify.error(resolveRbacErrorMessage(rbacT, error, "rolesTab.deleteFailed"));
    },
  });

  const effectiveDialogOpen = dialogState.open || (canModify && createOpen);
  const effectiveDialogMode = dialogState.open ? dialogState.mode : "create";
  const effectiveDialogRoleId = dialogState.open ? dialogState.roleId : undefined;

  function closeDialog() {
    setDialogState({
      open: false,
      mode: "create",
    });
    onCreateOpenChange?.(false);
  }
  // Chip và nút thao tác dùng chung cho bảng và dạng thẻ (khung hẹp).
  const accessChip = (r: RoleSummaryResponse) => (
    <StatusChip tone={r.access === "MANAGE" ? "info" : "warning"}>{t(`access.${r.access}`)}</StatusChip>
  );
  const kindChip = (r: RoleSummaryResponse) =>
    r.system ? (
      <StatusChip tone="neutral">{t("rolesTab.kindSystem")}</StatusChip>
    ) : (
      <Chip variant="tag">{t("rolesTab.kindCustom")}</Chip>
    );
  const statusChip = (r: RoleSummaryResponse) => (
    <StatusChip tone={r.status === "ACTIVE" ? "success" : "neutral"}>
      {r.status === "ACTIVE" ? t("rolesTab.statusActive") : t("rolesTab.statusInactive")}
    </StatusChip>
  );

  function renderActions(r: RoleSummaryResponse) {
    const displayName = resolveRoleName(rbacT, r.code, r.name, r.system);

    if (!canModify) {
      return (
        <IconButton
          icon={<Eye />}
          aria-label={t("rolesTab.viewAria", { name: displayName })}
          tooltip={t("rolesTab.viewTooltip")}
          onClick={() =>
            setDialogState({
              open: true,
              mode: "view",
              roleId: r.id,
            })
          }
        />
      );
    }

    const deleteLocked = r.system || r.userCount > 0;
    const deleteTooltip = r.system
      ? t("rolesTab.deleteSystemTooltip")
      : r.userCount > 0
        ? t("rolesTab.deleteInUseTooltip")
        : t("rolesTab.deleteTooltip");

    return (
      <>
        <IconButton
          icon={<Pencil />}
          aria-label={t("rolesTab.editAria", { name: displayName })}
          tooltip={t("rolesTab.editTooltip")}
          onClick={() =>
            setDialogState({
              open: true,
              mode: "edit",
              roleId: r.id,
            })
          }
        />
        <IconButton
          icon={<Trash2 />}
          tone="danger"
          disabled={deleteLocked}
          aria-label={t("rolesTab.deleteAria", { name: displayName })}
          tooltip={deleteTooltip}
          onClick={() => setDeleteTarget(r)}
        />
      </>
    );
  }

  /**
   * Số tài khoản đang giữ vai trò. Như cột "Tài khoản đang có" của tab Quyền: là liên kết sang tab "Người dùng theo
   * vai trò" chọn sẵn vai trò này; số 0 hoặc thiếu quyền xem thì chỉ là chữ (UNI-2892).
   */
  function userCountCell(r: RoleSummaryResponse) {
    const label = t("rolesTab.userCountValue", { count: r.userCount });
    if (!canOpenRoleUsers || r.userCount === 0) {
      return <span className="text-text-secondary tabular-nums">{label}</span>;
    }
    return (
      <button
        type="button"
        aria-label={t("rolesTab.userCountAria", {
          name: resolveRoleName(rbacT, r.code, r.name, r.system),
        })}
        onClick={() => onSelectRoleUsers?.(r.code)}
        className={cn(
          "inline-flex min-h-11 cursor-pointer items-center font-semibold text-primary-text tabular-nums hover:underline focus-visible:rounded-sm",
          focusRing,
        )}
      >
        {label}
      </button>
    );
  }

  const columns = useMemo<ColumnDef<RoleSummaryResponse>[]>(() => {
    const baseColumns: ColumnDef<RoleSummaryResponse>[] = [
      {
        id: "role",
        header: t("rolesTab.columns.role"),
        enableSorting: false,
        cell: ({ row }) => {
          const r = row.original;
          const displayName = resolveRoleName(rbacT, r.code, r.name, r.system);
          return (
            <div className="min-w-36 py-2">
              <div className="font-semibold wrap-break-word text-text">{displayName}</div>
              <div className="text-caption wrap-anywhere text-text-muted">{r.code}</div>
            </div>
          );
        },
      },
      {
        id: "access",
        header: t("rolesTab.columns.scope"),
        enableSorting: false,
        cell: ({ row }) => accessChip(row.original),
      },
      {
        id: "permissionCount",
        header: t("rolesTab.columns.permissions"),
        enableSorting: false,
        cell: ({ row }) => row.original.permissionCount,
      },
      {
        id: "userCount",
        header: t("rolesTab.columns.users"),
        enableSorting: false,
        cell: ({ row }) => userCountCell(row.original),
      },
      {
        id: "kind",
        header: t("rolesTab.columns.kind"),
        enableSorting: false,
        cell: ({ row }) => kindChip(row.original),
      },
      {
        id: "status",
        header: t("rolesTab.columns.status"),
        enableSorting: false,
        cell: ({ row }) => statusChip(row.original),
      },
      {
        id: "actions",
        header: () => <span className="block text-right">{t("rolesTab.columns.actions")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <div className="flex items-center justify-end gap-1">{renderActions(row.original)}</div>
        ),
      },
    ];

    return baseColumns;
  }, [canModify, canOpenRoleUsers, onSelectRoleUsers, t]); // eslint-disable-line react-hooks/exhaustive-deps

  /**
   * Dạng thẻ khi khung hẹp hơn 640px (mặc định của `Table`, DESIGN.md mục 5.9): tên vai trò và nút thao tác, mã ở dòng
   * phụ, chip trạng thái (luôn hiện) rồi phạm vi và loại, cuối cùng số quyền và số tài khoản đang giữ. Vai trò không có
   * trang chi tiết riêng (xem, sửa mở hộp thoại bằng nút), nên tiêu đề không là liên kết.
   */
  const cards: TableCards<RoleSummaryResponse> = {
    render: (r) => (
      <ListCard
        title={resolveRoleName(rbacT, r.code, r.name, r.system)}
        actions={renderActions(r)}
        caption={r.code}
        status={statusChip(r)}
        tags={
          <>
            {accessChip(r)}
            {kindChip(r)}
          </>
        }
      >
        <div className="flex flex-wrap items-center gap-x-1.5 text-caption text-text-muted tabular-nums">
          <span>{t("rolesTab.cardPermissionCount", { count: r.permissionCount })}</span>
          <span aria-hidden>·</span>
          {userCountCell(r)}
        </div>
      </ListCard>
    ),
  };

  const items = rolesQuery.data?.items ?? [];
  const total = rolesQuery.data?.totalItems ?? 0;

  return (
    <div className="flex flex-col gap-4">
      <Card padding="md" className="@container flex flex-col gap-3">
        <StatusFilterTabs
          legend={t("rolesTab.filterAccessLabel")}
          options={[
            { value: "ALL", label: t("rolesTab.filterAccessAll") },
            { value: "MANAGE", label: t("rolesTab.filterAccessManage") },
            { value: "EXAM", label: t("rolesTab.filterAccessExam") },
          ]}
          value={accessFilter}
          onChange={(next) => {
            updateFilters({ access: next, q: searchField.flush() });
          }}
        />
        <div className={FILTER_FORM}>
          <FormField label={t("rolesTab.filterSearchLabel")} className={FILTER_SEARCH}>
            {(controlProps) => (
              <Input
                {...controlProps}
                type="search"
                value={searchField.value}
                leadingIcon={<Search />}
                placeholder={t("rolesTab.filterSearchPlaceholder")}
                onChange={(event) => searchField.onChange(event.target.value)}
              />
            )}
          </FormField>
        </div>
      </Card>

      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-4 py-3 text-body font-semibold text-text tabular-nums">
          {t("rolesTab.totalCount", { count: total })}
        </div>

        <Table
          aria-label={t("tabs.roles")}
          columns={columns}
          cards={cards}
          data={items}
          getRowId={(row) => row.id}
          loading={rolesQuery.isPending}
          refreshing={rolesQuery.isPlaceholderData}
          error={
            rolesQuery.isError ? (
              <EmptyState
                icon={<TriangleAlert />}
                title={t("rolesTab.errorTitle")}
                description={t("rolesTab.errorDescription")}
                action={
                  <Button onClick={() => void rolesQuery.refetch()}>
                    {t("actions.retry")}
                  </Button>
                }
              />
            ) : undefined
          }
          empty={
            <EmptyState
              icon={<Shield />}
              title={t("rolesTab.emptyTitle")}
              description={t("rolesTab.emptyDescription")}
              action={
                canModify ? (
                  <Button
                    onClick={() => {
                      if (onCreateOpenChange) {
                        onCreateOpenChange(true);
                      } else {
                        setDialogState({
                          open: true,
                          mode: "create",
                        });
                      }
                    }}
                  >
                    {t("rolesTab.createButton")}
                  </Button>
                ) : undefined
              }
            />
          }
        />

        {total > 0 && (
          <div className="border-t border-border px-4 py-3">
            <Pagination
              page={page}
              pageSize={pageSize}
              total={total}
              onPageChange={(nextPage) => updateFilters({ page: nextPage })}
              pageSizeOptions={[10, 20, 50]}
              onPageSizeChange={(nextSize) => updateFilters({ size: nextSize })}
              labels={{
                nav: t("rolesTab.pagination.nav"),
                previous: t("rolesTab.pagination.previous"),
                next: t("rolesTab.pagination.next"),
                rowsPerPage: t("rolesTab.pagination.rowsPerPage"),
                page: (num) => t("rolesTab.pagination.page", { page: num }),
                range: ({ from, to, total: count }) =>
                  t("rolesTab.pagination.range", { from, to, total: count }),
              }}
            />
          </div>
        )}

        <div className="border-t border-border px-4 py-3 text-caption text-text-muted">
          {t("rolesTab.footnote")}
        </div>
      </Card>

      <RoleDialog
        open={effectiveDialogOpen}
        onOpenChange={(nextOpen) => {
          if (!nextOpen) closeDialog();
        }}
        mode={effectiveDialogMode}
        roleId={effectiveDialogRoleId}
        permissionGroups={permissionGroups}
        {...roleDialogApi}
      />

      <ConfirmDialog
        open={Boolean(deleteTarget)}
        onOpenChange={(open) => {
          if (!open) setDeleteTarget(null);
        }}
        title={t("rolesTab.deleteConfirmTitle")}
        description={
          deleteTarget
            ? t("rolesTab.deleteConfirmDescription", {
                name: resolveRoleName(
                  rbacT,
                  deleteTarget.code,
                  deleteTarget.name,
                  deleteTarget.system,
                ),
                code: deleteTarget.code,
              })
            : ""
        }
        confirmLabel={t("rolesTab.deleteConfirmAction")}
        cancelLabel={t("actions.cancel")}
        closeLabel={t("actions.close")}
        loading={deleteMutation.isPending}
        onConfirm={() => {
          if (deleteTarget) deleteMutation.mutate(deleteTarget.id);
        }}
      />
    </div>
  );
}
