"use client";

import type { ColumnDef, SortingState } from "@tanstack/react-table";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  cn,
  ConfirmDialog,
  DetailHeader,
  EmptyState,
  focusRing,
  formatDate,
  IconButton,
  Input,
  ListCard,
  ListCardTitleLink,
  LiveStatus,
  notify,
  Pagination,
  Skeleton,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import {
  ArrowLeft,
  ArrowLeftRight,
  GraduationCap,
  Pencil,
  Plus,
  Power,
  PowerOff,
  Search,
  Trash2,
  TriangleAlert,
  UserMinus,
  Users,
} from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useState } from "react";
import { keepPreviousWhileSameScope } from "@/lib/api/keep-previous";
import { useListBackHref } from "@/lib/list-return";
import { useDebouncedSearch, useListUrlState } from "@/lib/list-url-state";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import type { UserSummary } from "@/features/users/api";
import type { ListUsersQuery, PageResponseUserSummary, RoleSummary } from "@/features/users/api";
import { getErrorStatus } from "@/lib/api/query-client";
import {
  CLASSES_QUERY_KEYS,
  type ClassesApiDeps,
  type ClassMember,
  defaultClassesApiDeps,
  type ListClassMembersQuery,
} from "../api";
import { resolveClassesErrorMessage } from "../utils";
import { AddMembersDialog } from "./add-members-dialog";
import {
  ClassActionDialogs,
  useClassActionController,
} from "./class-action-dialogs";
import { ClassExamAssignmentsSection } from "./class-exam-assignments-section";
import { ClassFormDialog } from "./class-form-dialog";
import { TransferMemberDialog } from "./transfer-member-dialog";

const DEFAULT_PAGE_SIZE = 20;
const PAGE_SIZE_OPTIONS = [10, 20, 50];
const MEMBER_FILTER_PARAMS = ["q", "page", "size", "sort"] as const;
const SORTABLE_MEMBER_FIELDS = ["username", "fullName", "joinedAt"] as const;

interface ClassMembersFilters {
  q: string;
  page: number;
  size: number;
  sort: string | null;
}

function parseMemberFilters(search: string): ClassMembersFilters {
  const params = new URLSearchParams(search);
  const page = Number.parseInt(params.get("page") ?? "", 10);
  const size = Number.parseInt(params.get("size") ?? "", 10);
  const rawSort = params.get("sort");
  const [sortField, sortDir] = rawSort?.split(",") ?? [];
  const validSort =
    sortField !== undefined &&
    (SORTABLE_MEMBER_FIELDS as readonly string[]).includes(sortField) &&
    (sortDir === "asc" || sortDir === "desc");
  return {
    q: params.get("q")?.trim() ?? "",
    page: Number.isFinite(page) && page > 0 ? page : 1,
    size: PAGE_SIZE_OPTIONS.includes(size) ? size : DEFAULT_PAGE_SIZE,
    sort: validSort ? `${sortField},${sortDir}` : null,
  };
}

function serializeMemberFilters(filters: ClassMembersFilters, baseSearch = ""): string {
  const params = new URLSearchParams(baseSearch);
  for (const key of MEMBER_FILTER_PARAMS) params.delete(key);
  if (filters.q.trim()) params.set("q", filters.q.trim());
  if (filters.page > 1) params.set("page", String(filters.page));
  if (filters.size !== DEFAULT_PAGE_SIZE) params.set("size", String(filters.size));
  if (filters.sort) params.set("sort", filters.sort);
  return params.toString();
}

function applyMemberFiltersPatch(
  current: ClassMembersFilters,
  patch: Partial<ClassMembersFilters>,
): ClassMembersFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

function memberSortToState(sort: string | null): SortingState {
  if (!sort) return [];
  const [id, dir] = sort.split(",");
  if (!id || (dir !== "asc" && dir !== "desc")) return [];
  return [{ id, desc: dir === "desc" }];
}

export interface ClassDetailViewProps {
  classId: string;
  deps?: Partial<ClassesApiDeps>;
  listActiveUsers?: () => Promise<UserSummary[]>;
  listUsersForAdd?: (query: ListUsersQuery) => Promise<PageResponseUserSummary>;
  listActiveRolesForAdd?: () => Promise<RoleSummary[]>;
}

export function ClassDetailView({
  classId,
  deps,
  listActiveUsers,
  listUsersForAdd,
  listActiveRolesForAdd,
}: ClassDetailViewProps) {
  const sessionState = useSession();
  const { can } = usePermissions();

  if (sessionState.status === "loading") {
    return <ClassDetailSkeleton />;
  }

  if (sessionState.status === "ready" && !can("CLASS.VIEW")) {
    return <ForbiddenView />;
  }

  return (
    <ClassDetailContent
      classId={classId}
      deps={{ ...defaultClassesApiDeps, ...deps }}
      listActiveUsers={listActiveUsers}
      listUsersForAdd={listUsersForAdd}
      listActiveRolesForAdd={listActiveRolesForAdd}
    />
  );
}

export function ClassDetailSkeleton() {
  const common = useTranslations("common");
  return (
    <div role="status" aria-label={common("loading")} className="flex flex-col gap-4">
      <Skeleton className="h-8 w-44" />
      <Skeleton className="h-28 w-full" />
      <Skeleton className="h-80 w-full" />
    </div>
  );
}

function ClassDetailContent({
  classId,
  deps,
  listActiveUsers,
  listUsersForAdd,
  listActiveRolesForAdd,
}: {
  classId: string;
  deps: ClassesApiDeps;
  listActiveUsers?: () => Promise<UserSummary[]>;
  listUsersForAdd?: (query: ListUsersQuery) => Promise<PageResponseUserSummary>;
  listActiveRolesForAdd?: () => Promise<RoleSummary[]>;
}) {
  const t = useTranslations("classes");
  const common = useTranslations("common");
  const format = useFormatter();
  const { can } = usePermissions();
  const router = useRouter();
  const queryClient = useQueryClient();
  const backHref = useListBackHref("/classes");

  const [editOpen, setEditOpen] = useState(false);
  const [addMembersOpen, setAddMembersOpen] = useState(false);
  const [transferTarget, setTransferTarget] = useState<ClassMember | null>(null);
  const [removeTarget, setRemoveTarget] = useState<ClassMember | null>(null);

  const { state: memberFilters, update: updateMemberFilters } = useListUrlState<ClassMembersFilters>({
    parse: parseMemberFilters,
    serialize: serializeMemberFilters,
    applyPatch: applyMemberFiltersPatch,
    remember: false,
  });
  const { q: debouncedMemberSearch, page, size: pageSize, sort: sortFilter } = memberFilters;
  const commitMemberSearch = useCallback(
    (q: string) => updateMemberFilters({ q }),
    [updateMemberFilters],
  );
  const memberSearchField = useDebouncedSearch(debouncedMemberSearch, commitMemberSearch);
  const sorting = useMemo<SortingState>(() => memberSortToState(sortFilter), [sortFilter]);

  const classQuery = useQuery({
    queryKey: CLASSES_QUERY_KEYS.detail(classId),
    queryFn: () => deps.getClass(classId),
  });
  useSetBreadcrumbLeaf(classQuery.data?.code);

  // C-20: tiêu đề tab riêng cho từng lớp ("LOP-A · Lớp học · thi360.vn"). Metadata ở máy chủ không có dữ liệu lớp
  // (lớp tải ở trình duyệt), nên đặt sau khi tải xong. Không trả lại tiêu đề cũ khi rời trang: trang kế tiếp tự đặt
  // tiêu đề của nó, trả lại muộn sẽ ghi đè lên.
  const documentTitleCode = classQuery.data?.code;
  useEffect(() => {
    if (!documentTitleCode) return;
    document.title = `${t("detail.documentTitle", { code: documentTitleCode })} · thi360.vn`;
  }, [documentTitleCode, t]);

  const sortParam = useMemo(() => {
    const first = sorting[0];
    if (!first) return "joinedAt,desc";
    return `${first.id},${first.desc ? "desc" : "asc"}`;
  }, [sorting]);

  const membersQueryParams = useMemo<ListClassMembersQuery>(
    () => ({
      ...(debouncedMemberSearch ? { q: debouncedMemberSearch } : {}),
      page: page - 1,
      size: pageSize,
      sort: sortParam,
    }),
    [debouncedMemberSearch, page, pageSize, sortParam],
  );

  const membersQuery = useQuery({
    queryKey: CLASSES_QUERY_KEYS.members(classId, membersQueryParams),
    queryFn: () => deps.listClassMembers(classId, membersQueryParams),
    placeholderData: keepPreviousWhileSameScope(CLASSES_QUERY_KEYS.members(classId, membersQueryParams)),
    enabled: Boolean(classQuery.data),
  });

  const membersData = membersQuery.data;
  const effectiveMembersPage =
    page > 1 &&
    membersData &&
    !membersQuery.isPlaceholderData &&
    membersData.items.length === 0 &&
    membersData.totalItems > 0
      ? Math.max(1, membersData.totalPages)
      : page;

  useEffect(() => {
    if (effectiveMembersPage !== page) {
      updateMemberFilters({ page: effectiveMembersPage });
    }
  }, [effectiveMembersPage, page, updateMemberFilters]);

  function refreshClassAndMembers() {
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.detail(classId) });
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.membersRoot(classId) });
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.examAssignments(classId) });
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.lists() });
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.options() });
  }

  const actionController = useClassActionController({
    deps,
    onMutated: refreshClassAndMembers,
    onDeleted: () => {
      router.push(backHref);
    },
  });

  const removeMutation = useMutation({
    mutationFn: ({ userId, reason }: { userId: string; username: string; reason?: string }) =>
      deps.removeClassMember(classId, userId, reason),
    onSuccess: (_data, variables) => {
      notify.success(t("removeDialog.success", { username: variables.username }));
      setRemoveTarget(null);
      refreshClassAndMembers();
    },
    onError: (error) => {
      notify.error(
        resolveClassesErrorMessage(
          error,
          (code) => t(`errorCodes.${code}`),
          t("errorCodes.INTERNAL_ERROR"),
        ),
      );
    },
  });

  const canModify = can("CLASS.MODIFY");

  const columns = useMemo<ColumnDef<ClassMember>[]>(
    () => [
      {
        accessorKey: "username",
        header: t("members.tableStudent"),
        cell: ({ row }) => (
          <div className="flex min-w-0 flex-col">
            <Link
              href={`/users/${row.original.userId}`}
              className={cn(
                "self-start rounded-sm font-semibold whitespace-nowrap text-primary-text hover:underline",
                focusRing,
              )}
            >
              {row.original.username}
            </Link>
            <span className="line-clamp-2 text-caption text-text-muted">{row.original.fullName}</span>
          </div>
        ),
      },
      {
        accessorKey: "joinedAt",
        header: t("members.tableJoinedAt"),
        cell: ({ row }) => (
          <span className="whitespace-nowrap text-text-secondary">{formatDate(row.original.joinedAt, { fallback: "—" })}</span>
        ),
      },
      {
        id: "userStatus",
        header: t("members.tableStatus"),
        enableSorting: false,
        cell: ({ row }) => <MemberStatusChip status={row.original.userStatus} />,
      },
      ...(canModify
        ? [
            {
              id: "actions",
              header: () => <span className="block text-right">{t("members.tableActions")}</span>,
              enableSorting: false,
              cell: ({ row }: { row: { original: ClassMember } }) => (
                <div className="flex items-center justify-end gap-0.5 whitespace-nowrap">
                  <MemberActions member={row.original} onTransfer={setTransferTarget} onRemove={setRemoveTarget} />
                </div>
              ),
            },
          ]
        : []),
    ],
    [t, canModify],
  );

  /**
   * Khung hẹp (dưới 640px): mỗi học viên một thẻ. Tên đăng nhập dẫn tới chi tiết tài khoản, họ tên ở dòng phụ, chip
   * trạng thái tài khoản, ngày vào lớp ở dòng thông tin thêm; Chuyển lớp và Loại khỏi lớp như cột Thao tác.
   */
  const cards = useMemo<TableCards<ClassMember>>(
    () => ({
      render: (member) => (
        <ListCard
          title={
            <ListCardTitleLink linkComponent={Link} href={`/users/${member.userId}`}>
              {member.username}
            </ListCardTitleLink>
          }
          actions={
            canModify ? (
              <MemberActions member={member} onTransfer={setTransferTarget} onRemove={setRemoveTarget} />
            ) : undefined
          }
          caption={member.fullName}
          status={<MemberStatusChip status={member.userStatus} />}
          meta={[{ label: t("members.tableJoinedAt"), value: formatDate(member.joinedAt, { fallback: "—" }) }]}
        />
      ),
      sortLabels: {
        label: common("table.sortBy"),
        ascending: common("table.ascending"),
        descending: common("table.descending"),
      },
    }),
    [t, common, canModify],
  );

  if (classQuery.isLoading) {
    return <ClassDetailSkeleton />;
  }

  if (classQuery.isError) {
    const isNotFound = getErrorStatus(classQuery.error) === 404;
    return (
      <div className="flex flex-col gap-4">
        <Link
          href={backHref}
          className="inline-flex items-center gap-1.5 self-start text-body font-medium text-primary-text hover:underline"
        >
          <ArrowLeft className="size-4" />
          <span>{t("detail.backToList")}</span>
        </Link>
        <Card>
          <EmptyState
            icon={isNotFound ? <GraduationCap /> : <TriangleAlert />}
            title={isNotFound ? t("detail.notFoundTitle") : t("detail.errorTitle")}
            description={isNotFound ? t("detail.notFoundDescription") : t("detail.errorDescription")}
            action={
              isNotFound ? (
                <Button asChild variant="secondary">
                  <Link href={backHref}>{t("detail.backToList")}</Link>
                </Button>
              ) : (
                <Button variant="secondary" onClick={() => void classQuery.refetch()}>
                  {common("retry")}
                </Button>
              )
            }
          />
        </Card>
      </div>
    );
  }

  const classDetail = classQuery.data;
  if (!classDetail) {
    return null;
  }

  const isActive = classDetail.status === "ACTIVE";
  const members = membersQuery.data?.items ?? [];
  const totalMembers = membersQuery.data?.totalItems ?? 0;
  const badgeCount = membersQuery.data
    ? membersQuery.data.totalItems
    : debouncedMemberSearch
      ? null
      : classDetail.memberCount;
  // Câu đọc cho trình đọc màn hình sau khi tìm xong (WCAG 4.1.3); rỗng trong lúc đang tải lại.
  const membersStatus =
    membersQuery.isLoading || membersQuery.isPlaceholderData || membersQuery.isError
      ? ""
      : t("members.resultStatus", { count: totalMembers });

  return (
    <div className="flex flex-col gap-5">
      <DetailHeader
        back={{ href: backHref, label: common("backTo.classes") }}
        linkComponent={Link}
        title={classDetail.name}
        chips={
          <StatusChip tone={isActive ? "success" : "neutral"}>
            {t(`statuses.${classDetail.status}`)}
          </StatusChip>
        }
        description={t("detail.subtitle", {
          code: classDetail.code,
          descriptionPart: classDetail.description ? `${classDetail.description} · ` : "",
          owner: classDetail.ownerUsername ?? "—",
          count: classDetail.memberCount,
        })}
        actions={
          canModify && (
            <>
              <Button type="button" variant="secondary" onClick={() => setEditOpen(true)}>
                <Pencil />
                <span>{t("detail.editInfo")}</span>
              </Button>

              {isActive ? (
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() =>
                    actionController.openDeactivate({
                      id: classDetail.id,
                      code: classDetail.code,
                      name: classDetail.name,
                      version: classDetail.version,
                    })
                  }
                >
                  <PowerOff />
                  <span>{t("actions.deactivate")}</span>
                </Button>
              ) : (
                <Button
                  type="button"
                  variant="secondary"
                  onClick={() =>
                    actionController.openActivate({
                      id: classDetail.id,
                      code: classDetail.code,
                      name: classDetail.name,
                      version: classDetail.version,
                    })
                  }
                >
                  <Power />
                  <span>{t("actions.activate")}</span>
                </Button>
              )}

              <Button
                type="button"
                disabled={!isActive}
                title={!isActive ? t("detail.addDisabledTooltip") : undefined}
                onClick={() => setAddMembersOpen(true)}
              >
                <Plus />
                <span>{t("detail.addMembers")}</span>
              </Button>

              <Button
                type="button"
                variant="danger"
                onClick={() =>
                  actionController.openDelete({
                    id: classDetail.id,
                    code: classDetail.code,
                    name: classDetail.name,
                    version: classDetail.version,
                  })
                }
              >
                <Trash2 />
                <span>{t("actions.delete")}</span>
              </Button>
            </>
          )
        }
      />

      {!isActive && (
        <div
          role="status"
          className="rounded-lg border border-border bg-neutral-bg px-4 py-3 text-body text-neutral"
        >
          {t("detail.inactiveBanner")}
        </div>
      )}

      {/*
        Thẻ thành viên là vùng truy vấn bề rộng: ô tìm kiếm rộng hết hàng ở khung hẹp. Bảng thành danh sách thẻ khi
        khung hẹp hơn 640px (bốn cột vừa khung từ ngưỡng đó, không cần ẩn cột).
      */}
      <Card padding="none" className="@container overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-4 py-3">
          <div className="flex items-center gap-2">
            <h2 className="text-title font-semibold text-text">{t("members.title")}</h2>
            {badgeCount !== null ? (
              <span className="rounded-full border border-border px-2.5 py-0.5 text-caption font-medium text-text-muted tabular-nums">
                {t("members.countBadge", { count: badgeCount })}
              </span>
            ) : (
              <Skeleton className="h-5 w-20 rounded-full" />
            )}
            <LiveStatus message={membersStatus} />
          </div>

          <div className="w-full @lg:w-72">
            <Input
              type="search"
              leadingIcon={<Search />}
              aria-label={t("members.searchLabel")}
              placeholder={t("members.searchPlaceholder")}
              value={memberSearchField.value}
              onChange={(event) => memberSearchField.onChange(event.target.value)}
            />
          </div>
        </div>

        <Table
          aria-label={t("members.tableAriaLabel")}
          columns={columns}
          data={members}
          getRowId={(row) => row.userId}
          rowHref={(row) => `/users/${row.userId}`}
          loading={membersQuery.isLoading}
          refreshing={membersQuery.isPlaceholderData}
          sorting={{
            state: sorting,
            manual: true,
            onChange: (updater) => {
              const next = typeof updater === "function" ? updater(sorting) : updater;
              const first = next[0];
              updateMemberFilters({ sort: first ? `${first.id},${first.desc ? "desc" : "asc"}` : null });
            },
          }}
          cards={cards}
          error={
            membersQuery.isError ? (
              <EmptyState
                icon={<Users />}
                title={t("members.errorTitle")}
                description={t("members.errorDescription")}
                action={
                  <Button variant="secondary" onClick={() => void membersQuery.refetch()}>
                    {common("retry")}
                  </Button>
                }
              />
            ) : undefined
          }
          empty={
            debouncedMemberSearch ? (
              <EmptyState
                icon={<Users />}
                title={t("members.emptyFilteredTitle")}
                description={t("members.emptyFilteredDescription")}
                action={
                  <Button
                    variant="secondary"
                    onClick={() => {
                      memberSearchField.reset();
                      updateMemberFilters({ q: "" });
                    }}
                  >
                    {t("filters.clear")}
                  </Button>
                }
              />
            ) : (
              <EmptyState
                icon={<Users />}
                title={t("members.emptyTitle")}
                description={t("members.emptyDescription")}
                action={
                  canModify && isActive ? (
                    <Button onClick={() => setAddMembersOpen(true)}>
                      <Plus />
                      <span>{t("detail.addMembers")}</span>
                    </Button>
                  ) : undefined
                }
              />
            )
          }
        />

        {totalMembers > 0 && (
          <div className="border-t border-border px-4 py-3">
            <Pagination
              page={effectiveMembersPage}
              pageSize={pageSize}
              total={totalMembers}
              onPageChange={(nextPage) => updateMemberFilters({ page: nextPage })}
              pageSizeOptions={PAGE_SIZE_OPTIONS}
              onPageSizeChange={(nextSize) => updateMemberFilters({ size: nextSize })}
              labels={{
                nav: t("members.paginationNav"),
                previous: t("list.paginationPrevious"),
                next: t("list.paginationNext"),
                rowsPerPage: t("list.paginationRowsPerPage"),
                page: (pageNum) => t("list.paginationPage", { page: format.number(pageNum) }),
                range: ({ from, to, total }) =>
                  t("list.paginationRange", {
                    from: format.number(from),
                    to: format.number(to),
                    total: format.number(total),
                  }),
              }}
            />
          </div>
        )}

        <p className="border-t border-border px-4 py-3 text-caption text-text-muted">
          {t("members.footnote")}
        </p>
      </Card>

      <ClassExamAssignmentsSection
        classId={classDetail.id}
        classCode={classDetail.code}
        isActive={isActive}
        deps={deps}
      />

      <ClassFormDialog
        open={editOpen}
        onOpenChange={setEditOpen}
        initialClass={classDetail}
        createClass={deps.createClass}
        updateClass={deps.updateClass}
        listActiveUsers={listActiveUsers}
        onSaved={refreshClassAndMembers}
      />

      <AddMembersDialog
        open={addMembersOpen}
        onOpenChange={setAddMembersOpen}
        classId={classDetail.id}
        classCode={classDetail.code}
        addClassMembers={deps.addClassMembers}
        listUsers={listUsersForAdd}
        listActiveRoles={listActiveRolesForAdd}
        existingMemberUserIds={members.map((member) => member.userId)}
        onAdded={refreshClassAndMembers}
      />

      <TransferMemberDialog
        open={Boolean(transferTarget)}
        onOpenChange={(open) => {
          if (!open) setTransferTarget(null);
        }}
        sourceClassId={classDetail.id}
        sourceClassCode={classDetail.code}
        member={transferTarget}
        listAllClasses={deps.listAllClasses}
        transferClassMember={deps.transferClassMember}
        onTransferred={refreshClassAndMembers}
      />

      <ConfirmDialog
        open={Boolean(removeTarget)}
        onOpenChange={(open) => {
          if (!open) setRemoveTarget(null);
        }}
        title={t("removeDialog.title")}
        description={
          removeTarget
            ? t("removeDialog.description", {
                username: removeTarget.username,
                code: classDetail.code,
              })
            : null
        }
        reasonLabel={t("removeDialog.reasonLabel")}
        confirmLabel={t("removeDialog.confirm")}
        cancelLabel={t("removeDialog.cancel")}
        closeLabel={t("removeDialog.close")}
        tone="danger"
        loading={removeMutation.isPending}
        onConfirm={(reason) => {
          if (removeTarget) {
            removeMutation.mutate({
              userId: removeTarget.userId,
              username: removeTarget.username,
              ...(reason ? { reason } : {}),
            });
          }
        }}
      />

      <ClassActionDialogs controller={actionController} />
    </div>
  );
}

function MemberStatusChip({ status }: { status: ClassMember["userStatus"] }) {
  const t = useTranslations("classes");
  return (
    <StatusChip tone={status === "ACTIVE" ? "success" : "danger"}>
      {status === "ACTIVE" ? t("members.userStatusActive") : t("members.userStatusInactive")}
    </StatusChip>
  );
}

/** Nút Chuyển lớp và Loại khỏi lớp của một học viên, dùng chung cho cột Thao tác và thẻ ở khung hẹp. */
function MemberActions({
  member,
  onTransfer,
  onRemove,
}: {
  member: ClassMember;
  onTransfer: (member: ClassMember) => void;
  onRemove: (member: ClassMember) => void;
}) {
  const t = useTranslations("classes");
  return (
    <>
      <IconButton
        icon={<ArrowLeftRight />}
        aria-label={t("members.transferAria", { username: member.username })}
        tooltip={t("members.transferTooltip")}
        onClick={() => onTransfer(member)}
      />
      <IconButton
        icon={<UserMinus />}
        tone="danger"
        aria-label={t("members.removeAria", { username: member.username })}
        tooltip={t("members.removeTooltip")}
        onClick={() => onRemove(member)}
      />
    </>
  );
}
