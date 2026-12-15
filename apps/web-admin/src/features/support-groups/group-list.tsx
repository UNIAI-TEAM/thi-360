"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
  EmptyState,
  FormField,
  IconButton,
  Input,
  ListCard,
  ListCardTitleLink,
  PageHeader,
  Skeleton,
  StatusChip,
  Table,
  Tooltip,
  notify,
  type TableCards,
} from "@thi360/ui";
import {
  Inbox,
  MoreHorizontal,
  Pencil,
  Plus,
  Power,
  PowerOff,
  Search,
  TriangleAlert,
  UsersRound,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useCallback, useMemo, useState } from "react";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { FILTER_FORM, FILTER_SEARCH } from "@/features/users/components/list-filters";
import {
  defaultSupportGroupsApiDeps,
  matchesGroupSearch,
  primaryGroupName,
  secondaryGroupName,
  SUPPORT_GROUPS_QUERY_KEYS,
  SupportGroupsApiError,
  type SupportGroup,
  type SupportGroupsApiDeps,
  type SupportGroupStatus,
} from "./api";
import { GroupFormDialog } from "./group-form-dialog";
import { ReasonDialog } from "./reason-dialog";

type StatusFilter = "ALL" | SupportGroupStatus;

type StateAction =
  | { kind: "suspend"; group: SupportGroup }
  | { kind: "reopen"; group: SupportGroup }
  | { kind: "makeIntake"; group: SupportGroup };

export function SupportGroupsListSkeleton() {
  return (
    <div className="flex flex-col gap-4" role="status" aria-busy="true">
      <div className="flex flex-col gap-2">
        <Skeleton className="h-8 w-56" />
        <Skeleton className="h-4 w-96 max-w-full" />
      </div>
      <Card padding="md" className="flex flex-col gap-3">
        <Skeleton className="h-10 w-80 max-w-full" />
        <Skeleton className="h-10 w-72 max-w-full" />
      </Card>
      <Card padding="md" className="flex flex-col gap-3">
        <Skeleton className="h-5 w-24" />
        <Skeleton className="h-12 w-full" />
        <Skeleton className="h-12 w-full" />
        <Skeleton className="h-12 w-full" />
      </Card>
    </div>
  );
}

export interface SupportGroupsListViewProps {
  deps?: SupportGroupsApiDeps;
}

export function SupportGroupsListView({
  deps = defaultSupportGroupsApiDeps,
}: SupportGroupsListViewProps) {
  const t = useTranslations("supportGroups");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const session = useSession();
  const { permissions } = usePermissions();

  const [statusFilter, setStatusFilter] = useState<StatusFilter>("ALL");
  const [searchQuery, setSearchQuery] = useState("");
  const [formOpen, setFormOpen] = useState(false);
  const [editingGroup, setEditingGroup] = useState<SupportGroup | null>(null);
  const [pendingAction, setPendingAction] = useState<StateAction | null>(null);
  const [actionBusy, setActionBusy] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  const canManage =
    session.status === "ready" &&
    (session.session.realm === "MASTER" || permissions.has("SUPPORT.MANAGE"));

  const groupsQuery = useQuery({
    queryKey: SUPPORT_GROUPS_QUERY_KEYS.list(),
    queryFn: () => deps.listSupportGroups(),
    enabled: canManage,
    retry: false,
  });

  const invalidateAll = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: SUPPORT_GROUPS_QUERY_KEYS.all });
  }, [queryClient]);

  const groups = useMemo(() => groupsQuery.data ?? [], [groupsQuery.data]);
  const hasLoaded = groupsQuery.data !== undefined && !groupsQuery.isError;

  const statusCounts = useMemo(() => {
    if (!hasLoaded) return null;
    const searched = groups.filter((group) => matchesGroupSearch(group, searchQuery));
    let active = 0;
    let inactive = 0;
    for (const group of searched) {
      if (group.status === "ACTIVE") active += 1;
      else inactive += 1;
    }
    return { all: searched.length, active, inactive };
  }, [groups, hasLoaded, searchQuery]);

  const filteredGroups = useMemo(() => {
    return groups.filter((group) => {
      if (statusFilter !== "ALL" && group.status !== statusFilter) return false;
      return matchesGroupSearch(group, searchQuery);
    });
  }, [groups, statusFilter, searchQuery]);

  const currentIntakeGroup = useMemo(
    () => groups.find((group) => group.intake) ?? null,
    [groups],
  );

  const openCreate = useCallback(() => {
    setEditingGroup(null);
    setFormOpen(true);
  }, []);

  const openRename = useCallback((group: SupportGroup) => {
    setEditingGroup(group);
    setFormOpen(true);
  }, []);

  const openAction = useCallback((action: StateAction) => {
    setActionError(null);
    setPendingAction(action);
  }, []);

  const formatMemberCount = useCallback(
    (count: number) =>
      count === 0 ? t("list.membersNone") : t("list.membersActive", { count }),
    [t],
  );

  const renderRowActions = useCallback(
    (group: SupportGroup) => {
      const displayName = primaryGroupName(group, locale);
      return (
        <div className="flex items-center justify-end gap-0.5">
          <Tooltip content={t("actions.rename")}>
            <IconButton
              icon={<Pencil />}
              aria-label={t("actions.renameAria", { name: displayName })}
              onClick={() => openRename(group)}
            />
          </Tooltip>
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <IconButton
                icon={<MoreHorizontal />}
                aria-label={t("actions.moreAria", { name: displayName })}
              />
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end">
              {group.status === "INACTIVE" ? (
                <DropdownMenuItem onSelect={() => openAction({ kind: "reopen", group })}>
                  <Power aria-hidden />
                  <span>{t("actions.reopen")}</span>
                </DropdownMenuItem>
              ) : group.intake ? (
                <>
                  <DropdownMenuItem disabled>
                    <Inbox aria-hidden />
                    <span>{t("actions.makeIntake")}</span>
                  </DropdownMenuItem>
                  <DropdownMenuSeparator />
                  <DropdownMenuItem
                    destructive
                    disabled
                    title={t("actions.suspendIntakeHint")}
                  >
                    <PowerOff aria-hidden />
                    <span>{t("actions.suspend")}</span>
                  </DropdownMenuItem>
                </>
              ) : (
                <>
                  <DropdownMenuItem onSelect={() => openAction({ kind: "makeIntake", group })}>
                    <Inbox aria-hidden />
                    <span>{t("actions.makeIntake")}</span>
                  </DropdownMenuItem>
                  <DropdownMenuSeparator />
                  <DropdownMenuItem
                    destructive
                    onSelect={() => openAction({ kind: "suspend", group })}
                  >
                    <PowerOff aria-hidden />
                    <span>{t("actions.suspend")}</span>
                  </DropdownMenuItem>
                </>
              )}
            </DropdownMenuContent>
          </DropdownMenu>
        </div>
      );
    },
    [locale, openAction, openRename, t],
  );

  const columns = useMemo<ColumnDef<SupportGroup>[]>(
    () => [
      {
        id: "group",
        header: t("list.columns.group"),
        enableSorting: false,
        cell: ({ row }) => {
          const group = row.original;
          const primary = primaryGroupName(group, locale);
          const secondary = secondaryGroupName(group, locale);
          return (
            <div className="min-w-44 py-2">
              <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
                <Link
                  href={`/support/groups/${group.id}`}
                  className="font-semibold text-text hover:text-primary-text hover:underline"
                >
                  {primary}
                </Link>
                {group.intake ? <StatusChip tone="info">{t("intakeBadge")}</StatusChip> : null}
              </div>
              <div className="text-caption text-text-muted">{secondary}</div>
            </div>
          );
        },
      },
      {
        id: "status",
        header: t("list.columns.status"),
        enableSorting: false,
        cell: ({ row }) => {
          const status = row.original.status;
          return (
            <StatusChip tone={status === "ACTIVE" ? "success" : "neutral"}>
              {t(`status.${status}`)}
            </StatusChip>
          );
        },
      },
      {
        id: "members",
        header: t("list.columns.members"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="text-text-secondary tabular-nums">
            {formatMemberCount(row.original.activeMemberCount)}
          </span>
        ),
      },
      {
        id: "actions",
        header: () => <span className="block text-right">{t("list.columns.actions")}</span>,
        enableSorting: false,
        cell: ({ row }) => renderRowActions(row.original),
      },
    ],
    [formatMemberCount, locale, renderRowActions, t],
  );

  const cards = useMemo<TableCards<SupportGroup>>(
    () => ({
      render: (group) => {
        const primary = primaryGroupName(group, locale);
        const secondary = secondaryGroupName(group, locale);
        return (
          <ListCard
            title={
              <ListCardTitleLink href={`/support/groups/${group.id}`} linkComponent={Link}>
                {primary}
              </ListCardTitleLink>
            }
            actions={renderRowActions(group)}
            caption={secondary}
            status={
              <StatusChip tone={group.status === "ACTIVE" ? "success" : "neutral"}>
                {t(`status.${group.status}`)}
              </StatusChip>
            }
            tags={group.intake ? <StatusChip tone="info">{t("intakeBadge")}</StatusChip> : undefined}
            meta={[
              {
                label: t("list.columns.members"),
                value: formatMemberCount(group.activeMemberCount),
              },
            ]}
          />
        );
      },
    }),
    [formatMemberCount, locale, renderRowActions, t],
  );

  const handleConfirmAction = async (reason: string) => {
    if (!pendingAction) return;
    const { kind, group } = pendingAction;
    const payload = reason ? { version: group.version, reason } : { version: group.version };

    setActionError(null);
    setActionBusy(true);
    try {
      let updated: SupportGroup;
      if (kind === "suspend") {
        updated = await deps.suspendSupportGroup(group.id, payload);
        notify.success(t("confirm.suspendSuccess", { name: primaryGroupName(updated, locale) }));
      } else if (kind === "reopen") {
        updated = await deps.reopenSupportGroup(group.id, payload);
        notify.success(t("confirm.reopenSuccess", { name: primaryGroupName(updated, locale) }));
      } else {
        updated = await deps.makeIntakeSupportGroup(group.id, payload);
        notify.success(t("confirm.makeIntakeSuccess", { name: primaryGroupName(updated, locale) }));
      }
      setPendingAction(null);
      invalidateAll();
    } catch (error) {
      if (error instanceof SupportGroupsApiError) {
        if (error.code === "VERSION_CONFLICT") {
          setActionError(t("errors.versionConflict"));
          invalidateAll();
        } else if (error.code === "SUPPORT_GROUP_INTAKE_CONFLICT") {
          setActionError(t("errors.intakeConflict"));
          invalidateAll();
        } else if (error.httpStatus === 403) {
          setActionError(t("errors.forbidden"));
        } else {
          setActionError(t("errors.generic"));
        }
      } else {
        setActionError(t("errors.generic"));
      }
    } finally {
      setActionBusy(false);
    }
  };

  if (session.status === "loading") {
    return <SupportGroupsListSkeleton />;
  }

  if (session.status === "ready" && !canManage) {
    return <ForbiddenView />;
  }

  const statusOptions = [
    { value: "ALL" as const, label: t("list.filterAll"), count: statusCounts?.all },
    { value: "ACTIVE" as const, label: t("list.filterActive"), count: statusCounts?.active },
    { value: "INACTIVE" as const, label: t("list.filterInactive"), count: statusCounts?.inactive },
  ];

  const hasFilters = statusFilter !== "ALL" || searchQuery.trim().length > 0;
  const clearFilters = () => {
    setStatusFilter("ALL");
    setSearchQuery("");
  };

  const dialogConfig = pendingAction
    ? (() => {
        const targetName = primaryGroupName(pendingAction.group, locale);
        if (pendingAction.kind === "suspend") {
          return {
            title: t("confirm.suspendTitle"),
            description: t("confirm.suspendDescription", { name: targetName }),
            confirmLabel: t("confirm.suspendConfirm"),
            tone: "danger" as const,
          };
        }
        if (pendingAction.kind === "reopen") {
          return {
            title: t("confirm.reopenTitle"),
            description: t("confirm.reopenDescription", { name: targetName }),
            confirmLabel: t("confirm.reopenConfirm"),
            tone: "primary" as const,
          };
        }
        const currentName = currentIntakeGroup
          ? primaryGroupName(currentIntakeGroup, locale)
          : null;
        return {
          title: t("confirm.makeIntakeTitle"),
          description: currentName
            ? t("confirm.makeIntakeDescription", { name: targetName, current: currentName })
            : t("confirm.makeIntakeDescriptionFallback", { name: targetName }),
          confirmLabel: t("confirm.makeIntakeConfirm"),
          tone: "primary" as const,
        };
      })()
    : null;

  return (
    <div className="flex flex-col gap-4">
      <PageHeader
        title={t("list.title")}
        description={t("list.description")}
        actions={
          <Button variant="primary" onClick={openCreate}>
            <Plus aria-hidden />
            <span>{t("list.addButton")}</span>
          </Button>
        }
      />

      <Card padding="md" className="@container flex flex-col gap-3">
        <StatusFilterTabs
          legend={t("list.statusLegend")}
          options={statusOptions}
          value={statusFilter}
          onChange={setStatusFilter}
        />
        <div className={FILTER_FORM}>
          <FormField label={t("list.searchLabel")} className={FILTER_SEARCH}>
            {(field) => (
              <Input
                {...field}
                type="search"
                leadingIcon={<Search />}
                value={searchQuery}
                onChange={(event) => setSearchQuery(event.target.value)}
                placeholder={t("list.searchPlaceholder")}
              />
            )}
          </FormField>
        </div>
      </Card>

      <Card padding="none" className="overflow-hidden">
        <div className="border-b border-border px-4 py-3 text-body font-semibold text-text tabular-nums">
          {hasLoaded ? t("list.count", { count: filteredGroups.length }) : "\u00A0"}
        </div>

        <Table
          aria-label={t("list.tableAriaLabel")}
          columns={columns}
          data={filteredGroups}
          getRowId={(row) => row.id}
          loading={groupsQuery.isLoading}
          loadingRows={5}
          cards={cards}
          error={
            groupsQuery.isError ? (
              <EmptyState
                icon={<TriangleAlert />}
                title={t("list.errorTitle")}
                description={t("list.errorDescription")}
                action={
                  <Button variant="secondary" onClick={() => void groupsQuery.refetch()}>
                    {t("list.retry")}
                  </Button>
                }
              />
            ) : undefined
          }
          empty={
            <EmptyState
              icon={<UsersRound />}
              title={t("list.emptyTitle")}
              description={t("list.emptyDescription")}
              action={
                hasFilters ? (
                  <Button variant="secondary" onClick={clearFilters}>
                    {t("list.clearFilters")}
                  </Button>
                ) : undefined
              }
            />
          }
        />

        <div className="border-t border-border px-4 py-3 text-caption text-text-muted">
          {t("list.footnote")}
        </div>
      </Card>

      <GroupFormDialog
        open={formOpen}
        onOpenChange={setFormOpen}
        editingGroup={editingGroup}
        deps={deps}
        onSaved={() => invalidateAll()}
        onVersionConflict={() => invalidateAll()}
      />

      {dialogConfig ? (
        <ReasonDialog
          open={pendingAction !== null}
          onOpenChange={(next) => {
            if (!next) {
              setPendingAction(null);
              setActionError(null);
            }
          }}
          title={dialogConfig.title}
          description={dialogConfig.description}
          confirmLabel={dialogConfig.confirmLabel}
          requireReason={false}
          tone={dialogConfig.tone}
          loading={actionBusy}
          error={actionError}
          onConfirm={(reason) => void handleConfirmAction(reason)}
        />
      ) : null}
    </div>
  );
}
