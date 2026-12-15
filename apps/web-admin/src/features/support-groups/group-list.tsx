"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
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
  type SupportGroup,
  type SupportGroupsApiDeps,
  type SupportGroupStatus,
} from "./api";
import { GroupFormDialog } from "./group-form-dialog";
import {
  buildStateDialogConfig,
  useSupportGroupStateAction,
  type SupportGroupStateActionKind,
} from "./group-state-actions";
import { ReasonDialog } from "./reason-dialog";

type StatusFilter = "ALL" | SupportGroupStatus;

type FormDialogState =
  | null
  | { mode: "create" }
  | { mode: "edit"; snapshot: SupportGroup };

interface PendingStateAction {
  kind: SupportGroupStateActionKind;
  snapshot: SupportGroup;
}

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
  const [formState, setFormState] = useState<FormDialogState>(null);
  const [pendingAction, setPendingAction] = useState<PendingStateAction | null>(null);

  const canManage =
    session.status === "ready" &&
    (session.session.realm === "MASTER" || permissions.has("SUPPORT.MANAGE"));

  const groupsQuery = useQuery({
    queryKey: SUPPORT_GROUPS_QUERY_KEYS.list(),
    queryFn: () => deps.listSupportGroups(),
    enabled: canManage,
    retry: false,
  });

  const invalidateAll = useCallback(async () => {
    await queryClient.invalidateQueries({ queryKey: SUPPORT_GROUPS_QUERY_KEYS.all });
  }, [queryClient]);

  const {
    phase: stateActionPhase,
    error: stateActionError,
    reset: resetStateAction,
    execute: executeStateAction,
  } = useSupportGroupStateAction({
    deps,
    locale,
    t,
    onInvalidate: invalidateAll,
  });

  const groups = useMemo(() => groupsQuery.data ?? [], [groupsQuery.data]);
  const hasLoaded = groupsQuery.data !== undefined && !groupsQuery.isError;
  const editingGroupMatch = useMemo(
    () =>
      formState?.mode === "edit"
        ? (groups.find((group) => group.id === formState.snapshot.id) ?? null)
        : null,
    [formState, groups],
  );
  const editingGroup =
    formState?.mode === "edit" ? (editingGroupMatch ?? formState.snapshot) : null;
  const editingGroupMissing =
    formState?.mode === "edit" && hasLoaded && editingGroupMatch === null;

  const pendingGroupMatch = useMemo(
    () =>
      pendingAction
        ? (groups.find((group) => group.id === pendingAction.snapshot.id) ?? null)
        : null,
    [groups, pendingAction],
  );
  const pendingGroup = pendingAction ? (pendingGroupMatch ?? pendingAction.snapshot) : null;
  const pendingGroupMissing = pendingAction !== null && hasLoaded && pendingGroupMatch === null;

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
    setFormState({ mode: "create" });
  }, []);

  const openRename = useCallback((group: SupportGroup) => {
    setFormState({ mode: "edit", snapshot: group });
  }, []);

  const openAction = useCallback(
    (kind: SupportGroupStateActionKind, group: SupportGroup) => {
      resetStateAction();
      setPendingAction({ kind, snapshot: group });
    },
    [resetStateAction],
  );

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
          <IconButton
            icon={<Pencil />}
            aria-label={t("actions.renameAria", { name: displayName })}
            tooltip={t("actions.rename")}
            onClick={() => openRename(group)}
          />
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <IconButton
                icon={<MoreHorizontal />}
                aria-label={t("actions.moreAria", { name: displayName })}
              />
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end">
              {group.status === "INACTIVE" ? (
                <DropdownMenuItem onSelect={() => openAction("reopen", group)}>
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
                  <DropdownMenuItem destructive disabled>
                    <PowerOff aria-hidden />
                    <span>{t("actions.suspend")}</span>
                  </DropdownMenuItem>
                  <DropdownMenuLabel className="max-w-56 whitespace-normal font-normal leading-snug">
                    {t("actions.suspendIntakeHint")}
                  </DropdownMenuLabel>
                </>
              ) : (
                <>
                  <DropdownMenuItem onSelect={() => openAction("makeIntake", group)}>
                    <Inbox aria-hidden />
                    <span>{t("actions.makeIntake")}</span>
                  </DropdownMenuItem>
                  <DropdownMenuSeparator />
                  <DropdownMenuItem
                    destructive
                    onSelect={() => openAction("suspend", group)}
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
    if (!pendingAction || !pendingGroup || pendingGroupMissing) return;
    const ok = await executeStateAction(pendingAction.kind, pendingGroup, reason);
    if (ok) setPendingAction(null);
  };

  if (session.status === "loading") {
    return <SupportGroupsListSkeleton />;
  }

  if (session.status === "error") {
    return (
      <Card padding="md">
        <EmptyState
          icon={<TriangleAlert />}
          title={t("list.errorTitle")}
          description={t("list.errorDescription")}
          action={
            <Button variant="secondary" onClick={session.retry}>
              {t("list.retry")}
            </Button>
          }
        />
      </Card>
    );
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

  const dialogConfig =
    pendingAction && pendingGroup
      ? buildStateDialogConfig(pendingAction.kind, pendingGroup, currentIntakeGroup, locale, t)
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
        open={formState !== null}
        onOpenChange={(next) => {
          if (!next) setFormState(null);
        }}
        editingGroup={editingGroup}
        groupMissing={editingGroupMissing}
        deps={deps}
        onSaved={() => {
          void invalidateAll();
        }}
        onVersionConflict={invalidateAll}
      />

      {dialogConfig ? (
        <ReasonDialog
          open={pendingAction !== null}
          onOpenChange={(next) => {
            if (!next) {
              setPendingAction(null);
              resetStateAction();
            }
          }}
          title={dialogConfig.title}
          description={dialogConfig.description}
          confirmLabel={dialogConfig.confirmLabel}
          requireReason={false}
          tone={dialogConfig.tone}
          loading={stateActionPhase === "submitting"}
          refreshing={stateActionPhase === "refreshing"}
          confirmDisabled={pendingGroupMissing}
          error={pendingGroupMissing ? t("errors.groupNotFound") : stateActionError}
          onConfirm={(reason) => void handleConfirmAction(reason)}
        />
      ) : null}
    </div>
  );
}
