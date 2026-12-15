"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  DetailHeader,
  EmptyState,
  IconButton,
  ListCard,
  ListCardTitleLink,
  Skeleton,
  StatusChip,
  Table,
  Tooltip,
  notify,
  type TableCards,
} from "@thi360/ui";
import {
  Inbox,
  Pencil,
  Power,
  PowerOff,
  TriangleAlert,
  UserMinus,
  UserPlus,
  UsersRound,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { useSetBreadcrumbLeaf } from "@/features/shell/breadcrumb-leaf";
import {
  defaultSupportGroupsApiDeps,
  formatPersonLabel,
  primaryGroupName,
  secondaryGroupName,
  SUPPORT_GROUPS_QUERY_KEYS,
  SupportGroupsApiError,
  type SupportGroup,
  type SupportGroupMember,
  type SupportGroupMemberCandidate,
  type SupportGroupsApiDeps,
} from "./api";
import { GroupFormDialog } from "./group-form-dialog";
import {
  buildStateDialogConfig,
  useSupportGroupStateAction,
  type ActionPhase,
  type SupportGroupStateActionKind,
} from "./group-state-actions";
import { MemberPicker } from "./member-picker";
import { ReasonDialog } from "./reason-dialog";

type MemberAction =
  | { kind: "add"; candidate: SupportGroupMemberCandidate }
  | { kind: "remove"; member: SupportGroupMember };

export function SupportGroupDetailSkeleton() {
  return (
    <div className="flex flex-col gap-5" role="status" aria-busy="true">
      <div className="flex flex-col gap-2">
        <Skeleton className="h-5 w-40" />
        <Skeleton className="h-8 w-64" />
        <Skeleton className="h-4 w-80 max-w-full" />
      </div>
      <Card padding="md" className="flex flex-col gap-3">
        <Skeleton className="h-6 w-36" />
        <Skeleton className="h-12 w-full" />
        <Skeleton className="h-12 w-full" />
      </Card>
    </div>
  );
}

export interface SupportGroupDetailViewProps {
  groupId: string;
  deps?: SupportGroupsApiDeps;
}

export function SupportGroupDetailView({
  groupId,
  deps = defaultSupportGroupsApiDeps,
}: SupportGroupDetailViewProps) {
  const t = useTranslations("supportGroups");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const session = useSession();
  const { permissions } = usePermissions();

  const [renameOpen, setRenameOpen] = useState(false);
  const [stateAction, setStateAction] = useState<SupportGroupStateActionKind | null>(null);

  const [memberAction, setMemberAction] = useState<MemberAction | null>(null);
  const [memberPhase, setMemberPhase] = useState<ActionPhase>("idle");
  const [memberError, setMemberError] = useState<string | null>(null);
  const memberRunIdRef = useRef(0);
  const memberPhaseRef = useRef<ActionPhase>("idle");

  useEffect(
    () => () => {
      memberRunIdRef.current += 1;
    },
    [],
  );

  const resetMemberActionState = useCallback(() => {
    memberRunIdRef.current += 1;
    memberPhaseRef.current = "idle";
    setMemberPhase("idle");
    setMemberError(null);
  }, []);

  const canManage =
    session.status === "ready" &&
    (session.session.realm === "MASTER" || permissions.has("SUPPORT.MANAGE"));

  const groupQuery = useQuery({
    queryKey: SUPPORT_GROUPS_QUERY_KEYS.detail(groupId),
    queryFn: () => deps.getSupportGroup(groupId),
    enabled: canManage,
    retry: false,
  });

  const group = groupQuery.data;

  const membersQuery = useQuery({
    queryKey: SUPPORT_GROUPS_QUERY_KEYS.members(groupId),
    queryFn: () => deps.listSupportGroupMembers(groupId),
    enabled: canManage && Boolean(group),
    retry: false,
  });

  const primaryName = group ? primaryGroupName(group, locale) : null;
  useSetBreadcrumbLeaf(primaryName);

  useEffect(() => {
    if (!primaryName) return;
    document.title = `${t("detail.documentTitle", { name: primaryName })} · thi360.vn`;
  }, [primaryName, t]);

  const canManageMembers =
    Boolean(group) &&
    ((session.status === "ready" && session.session.realm === "MASTER") ||
      group?.canManageMembers === true);

  const invalidateGroupData = useCallback(
    async (waitFor?: "detail" | "candidates") => {
      const detail = queryClient.invalidateQueries({
        queryKey: SUPPORT_GROUPS_QUERY_KEYS.detail(groupId),
      });
      void queryClient.invalidateQueries({ queryKey: SUPPORT_GROUPS_QUERY_KEYS.members(groupId) });
      const candidates = queryClient.invalidateQueries({
        queryKey: SUPPORT_GROUPS_QUERY_KEYS.candidatesRoot(groupId),
      });
      void queryClient.invalidateQueries({ queryKey: SUPPORT_GROUPS_QUERY_KEYS.list() });

      if (waitFor === "detail") await detail;
      else if (waitFor === "candidates") await candidates;
    },
    [groupId, queryClient],
  );

  const refreshGroupDetail = useCallback(
    () => invalidateGroupData("detail"),
    [invalidateGroupData],
  );

  const stateActionHandler = useSupportGroupStateAction({
    deps,
    locale,
    t,
    onInvalidate: refreshGroupDetail,
  });

  const members = useMemo(() => membersQuery.data ?? [], [membersQuery.data]);

  const openRemoveMember = useCallback(
    (member: SupportGroupMember) => {
      resetMemberActionState();
      setMemberAction({ kind: "remove", member });
    },
    [resetMemberActionState],
  );

  const columns = useMemo<ColumnDef<SupportGroupMember>[]>(() => {
    const base: ColumnDef<SupportGroupMember>[] = [
      {
        id: "member",
        header: t("detail.columns.member"),
        enableSorting: false,
        cell: ({ row }) => {
          const member = row.original;
          return (
            <div className="min-w-40 py-2">
              <Link
                href={`/users/${member.userId}`}
                className="font-semibold text-text hover:text-primary-text hover:underline"
              >
                {member.displayName}
              </Link>
              <div className="text-caption text-text-muted">{member.username}</div>
            </div>
          );
        },
      },
      {
        id: "email",
        header: t("detail.columns.email"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="text-text-secondary">{row.original.emailMasked || "—"}</span>
        ),
      },
      {
        id: "account",
        header: t("detail.columns.account"),
        enableSorting: false,
        cell: ({ row }) => (
          <StatusChip tone={row.original.active ? "success" : "neutral"}>
            {t(row.original.active ? "accountStatus.active" : "accountStatus.inactive")}
          </StatusChip>
        ),
      },
    ];

    if (canManageMembers) {
      base.push({
        id: "actions",
        header: () => <span className="block text-right">{t("detail.columns.actions")}</span>,
        enableSorting: false,
        cell: ({ row }) => {
          const member = row.original;
          return (
            <div className="flex justify-end">
              <IconButton
                tone="danger"
                icon={<UserMinus />}
                aria-label={t("detail.removeAria", { username: member.username })}
                tooltip={t("detail.removeTooltip")}
                onClick={() => openRemoveMember(member)}
              />
            </div>
          );
        },
      });
    }

    return base;
  }, [canManageMembers, openRemoveMember, t]);

  const memberCards = useMemo<TableCards<SupportGroupMember>>(
    () => ({
      render: (member) => (
        <ListCard
          title={
            <ListCardTitleLink href={`/users/${member.userId}`} linkComponent={Link}>
              {member.displayName}
            </ListCardTitleLink>
          }
          caption={
            member.emailMasked
              ? `${member.username} · ${member.emailMasked}`
              : member.username
          }
          status={
            <StatusChip tone={member.active ? "success" : "neutral"}>
              {t(member.active ? "accountStatus.active" : "accountStatus.inactive")}
            </StatusChip>
          }
          actions={
            canManageMembers ? (
              <IconButton
                tone="danger"
                icon={<UserMinus />}
                aria-label={t("detail.removeAria", { username: member.username })}
                tooltip={t("detail.removeTooltip")}
                onClick={() => openRemoveMember(member)}
              />
            ) : undefined
          }
        />
      ),
    }),
    [canManageMembers, openRemoveMember, t],
  );

  const handleConfirmStateAction = async (reason: string) => {
    if (!stateAction || !group) return;
    const ok = await stateActionHandler.execute(stateAction, group, reason);
    if (ok) setStateAction(null);
  };

  const handleConfirmMemberAction = async (reason: string) => {
    if (!memberAction || !group || memberPhaseRef.current !== "idle") return;
    const runId = ++memberRunIdRef.current;
    const groupName = primaryGroupName(group, locale);

    setMemberError(null);
    memberPhaseRef.current = "submitting";
    setMemberPhase("submitting");
    let refreshScope: "detail" | "candidates" | null = null;
    try {
      if (memberAction.kind === "add") {
        const person = formatPersonLabel(memberAction.candidate);
        const result = await deps.addSupportGroupMember(
          group.id,
          memberAction.candidate.userId,
          reason,
        );
        if (memberRunIdRef.current !== runId) return;
        if (result.changed) {
          notify.success(t("detail.addSuccess", { person, name: groupName }));
        } else {
          notify.info(t("detail.alreadyMember", { person }));
        }
      } else {
        const person = formatPersonLabel(memberAction.member);
        const result = await deps.removeSupportGroupMember(
          group.id,
          memberAction.member.userId,
          reason,
        );
        if (memberRunIdRef.current !== runId) return;
        if (result.changed) {
          notify.success(t("detail.removeSuccess", { person, name: groupName }));
        } else {
          notify.info(t("detail.alreadyRemoved", { person }));
        }
      }
      setMemberAction(null);
      void invalidateGroupData();
    } catch (error) {
      if (memberRunIdRef.current !== runId) return;
      if (error instanceof SupportGroupsApiError) {
        if (error.code === "SUPPORT_GROUP_INACTIVE") {
          setMemberError(t("errors.groupInactive"));
          refreshScope = "detail";
        } else if (error.code === "OPS_SCOPE_TARGET_INACTIVE") {
          setMemberError(t("errors.targetInactive"));
          refreshScope = "candidates";
        } else if (error.httpStatus === 403) {
          setMemberError(t("errors.forbidden"));
        } else if (error.httpStatus === 400) {
          setMemberError(t("errors.validation"));
        } else {
          setMemberError(t("errors.generic"));
        }
      } else {
        setMemberError(t("errors.generic"));
      }
    } finally {
      if (memberRunIdRef.current === runId && !refreshScope) {
        memberPhaseRef.current = "idle";
        setMemberPhase("idle");
      }
    }

    if (refreshScope && memberRunIdRef.current === runId) {
      memberPhaseRef.current = "refreshing";
      setMemberPhase("refreshing");
      try {
        await invalidateGroupData(refreshScope);
      } catch {
        // Keep the conflict alert visible when background refetch fails.
      } finally {
        if (memberRunIdRef.current === runId) {
          memberPhaseRef.current = "idle";
          setMemberPhase("idle");
        }
      }
    }
  };

  if (session.status === "loading") {
    return <SupportGroupDetailSkeleton />;
  }

  if (session.status === "error") {
    return (
      <div className="flex flex-col gap-5">
        <DetailHeader
          back={{ href: "/support/groups", label: t("detail.backToList") }}
          linkComponent={Link}
          title={t("detail.title")}
        />
        <Card padding="md">
          <EmptyState
            icon={<TriangleAlert />}
            title={t("detail.errorTitle")}
            description={t("detail.errorDescription")}
            action={
              <Button variant="secondary" onClick={session.retry}>
                {t("list.retry")}
              </Button>
            }
          />
        </Card>
      </div>
    );
  }

  if (canManage && groupQuery.isLoading) {
    return <SupportGroupDetailSkeleton />;
  }

  if (session.status === "ready" && !canManage) {
    return <ForbiddenView />;
  }

  if (!group) {
    const isNotFound =
      groupQuery.error instanceof SupportGroupsApiError && groupQuery.error.httpStatus === 404;
    return (
      <div className="flex flex-col gap-5">
        <DetailHeader
          back={{ href: "/support/groups", label: t("detail.backToList") }}
          linkComponent={Link}
          title={t("detail.title")}
        />
        <Card padding="md">
          <EmptyState
            icon={<TriangleAlert />}
            title={t(isNotFound ? "detail.notFoundTitle" : "detail.errorTitle")}
            description={t(isNotFound ? "detail.notFoundDescription" : "detail.errorDescription")}
            action={
              isNotFound ? (
                <Button asChild variant="secondary">
                  <Link href="/support/groups">{t("detail.backToList")}</Link>
                </Button>
              ) : (
                <Button variant="secondary" onClick={() => void groupQuery.refetch()}>
                  {t("list.retry")}
                </Button>
              )
            }
          />
        </Card>
      </div>
    );
  }

  const displayName = primaryGroupName(group, locale);
  const otherName = secondaryGroupName(group, locale);
  const otherNameLine = locale.toLowerCase().startsWith("en")
    ? t("detail.otherNameVi", { name: otherName })
    : t("detail.otherNameEn", { name: otherName });

  const totalMembers = membersQuery.data !== undefined ? members.length : group.activeMemberCount;
  const activeMembers =
    membersQuery.data !== undefined
      ? members.filter((member) => member.active).length
      : group.activeMemberCount;

  const memberSummary =
    totalMembers === 0
      ? t("detail.metaNoMembers")
      : t("detail.metaMembers", { total: totalMembers, active: activeMembers });

  const cachedGroups = queryClient.getQueryData<SupportGroup[]>(SUPPORT_GROUPS_QUERY_KEYS.list());
  const currentIntake = cachedGroups?.find((item) => item.intake && item.id !== group.id) ?? null;

  const stateDialogConfig = stateAction
    ? buildStateDialogConfig(stateAction, group, currentIntake, locale, t)
    : null;

  const memberDialogConfig = memberAction
    ? memberAction.kind === "add"
      ? {
          title: t("detail.addConfirmTitle"),
          description: t("detail.addConfirmDescription", {
            person: formatPersonLabel(memberAction.candidate),
            name: displayName,
          }),
          confirmLabel: t("detail.addConfirmButton"),
          tone: "primary" as const,
        }
      : {
          title: t("detail.removeConfirmTitle"),
          description: t("detail.removeConfirmDescription", {
            person: formatPersonLabel(memberAction.member),
            name: displayName,
          }),
          confirmLabel: t("detail.removeConfirmButton"),
          tone: "danger" as const,
        }
    : null;

  return (
    <div className="flex flex-col gap-5">
      <DetailHeader
        back={{ href: "/support/groups", label: t("detail.backToList") }}
        linkComponent={Link}
        title={displayName}
        chips={
          <>
            <StatusChip tone={group.status === "ACTIVE" ? "success" : "neutral"}>
              {t(`status.${group.status}`)}
            </StatusChip>
            {group.intake ? <StatusChip tone="info">{t("intakeBadge")}</StatusChip> : null}
          </>
        }
        description={`${otherNameLine} · ${memberSummary}`}
        actions={
          <>
            <Button variant="secondary" onClick={() => setRenameOpen(true)}>
              <Pencil aria-hidden />
              <span>{t("actions.rename")}</span>
            </Button>
            {group.status === "INACTIVE" ? (
              <Button
                variant="secondary"
                onClick={() => {
                  stateActionHandler.reset();
                  setStateAction("reopen");
                }}
              >
                <Power aria-hidden />
                <span>{t("actions.reopen")}</span>
              </Button>
            ) : group.intake ? (
              <Tooltip content={t("actions.suspendIntakeHint")}>
                <span className="inline-flex">
                  <Button variant="secondary" disabled>
                    <PowerOff aria-hidden />
                    <span>{t("actions.suspend")}</span>
                  </Button>
                </span>
              </Tooltip>
            ) : (
              <>
                <Button
                  variant="secondary"
                  onClick={() => {
                    stateActionHandler.reset();
                    setStateAction("makeIntake");
                  }}
                >
                  <Inbox aria-hidden />
                  <span>{t("actions.makeIntake")}</span>
                </Button>
                <Button
                  variant="secondary"
                  onClick={() => {
                    stateActionHandler.reset();
                    setStateAction("suspend");
                  }}
                >
                  <PowerOff aria-hidden />
                  <span>{t("actions.suspend")}</span>
                </Button>
              </>
            )}
          </>
        }
      />

      {group.status === "INACTIVE" ? (
        <div
          role="status"
          className="rounded-lg border border-border bg-neutral-bg px-4 py-3 text-body text-neutral"
        >
          {t("detail.suspendedBanner")}
        </div>
      ) : null}

      <Card padding="none" className="@container">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-4 py-3">
          <div className="flex items-center gap-2">
            <h2 className="text-title font-semibold text-text">{t("detail.membersTitle")}</h2>
            {membersQuery.data !== undefined ? (
              <span className="rounded-full border border-border px-2.5 py-0.5 text-caption font-medium text-text-muted tabular-nums">
                {t("detail.membersCount", { count: members.length })}
              </span>
            ) : null}
          </div>

          {canManageMembers ? (
            group.status === "INACTIVE" ? (
              <Tooltip content={t("detail.addMemberSuspendedHint")}>
                <span className="inline-flex">
                  <Button variant="soft" size="sm" disabled>
                    <UserPlus aria-hidden />
                    <span>{t("detail.addMember")}</span>
                  </Button>
                </span>
              </Tooltip>
            ) : (
              <MemberPicker
                groupId={group.id}
                searchCandidates={deps.searchSupportGroupMemberCandidates}
                onSelect={(candidate) => {
                  resetMemberActionState();
                  setMemberAction({ kind: "add", candidate });
                }}
              />
            )
          ) : null}
        </div>

        <Table
          aria-label={t("detail.membersTableAriaLabel")}
          columns={columns}
          data={members}
          getRowId={(row) => row.userId}
          loading={membersQuery.isLoading}
          loadingRows={3}
          cards={memberCards}
          error={
            membersQuery.isError ? (
              <EmptyState
                icon={<TriangleAlert />}
                title={t("detail.membersErrorTitle")}
                description={t("detail.membersErrorDescription")}
                action={
                  <Button variant="secondary" onClick={() => void membersQuery.refetch()}>
                    {t("list.retry")}
                  </Button>
                }
              />
            ) : undefined
          }
          empty={
            <EmptyState
              icon={<UsersRound />}
              title={t("detail.emptyMembersTitle")}
              description={t(
                canManageMembers
                  ? "detail.emptyMembersDescription"
                  : "detail.emptyMembersReadOnlyDescription",
              )}
            />
          }
        />

        <div className="border-t border-border px-4 py-3 text-caption text-text-muted">
          {t(canManageMembers ? "detail.footerManage" : "detail.footerReadOnly")}
        </div>
      </Card>

      <GroupFormDialog
        open={renameOpen}
        onOpenChange={setRenameOpen}
        editingGroup={group}
        deps={deps}
        onSaved={() => {
          void invalidateGroupData();
        }}
        onVersionConflict={refreshGroupDetail}
      />

      {stateDialogConfig ? (
        <ReasonDialog
          open={stateAction !== null}
          onOpenChange={(next) => {
            if (!next) {
              setStateAction(null);
              stateActionHandler.reset();
            }
          }}
          title={stateDialogConfig.title}
          description={stateDialogConfig.description}
          confirmLabel={stateDialogConfig.confirmLabel}
          requireReason={false}
          tone={stateDialogConfig.tone}
          loading={stateActionHandler.phase === "submitting"}
          refreshing={stateActionHandler.phase === "refreshing"}
          error={stateActionHandler.error}
          onConfirm={(reason) => void handleConfirmStateAction(reason)}
        />
      ) : null}

      {memberDialogConfig ? (
        <ReasonDialog
          open={memberAction !== null}
          onOpenChange={(next) => {
            if (!next) {
              setMemberAction(null);
              resetMemberActionState();
            }
          }}
          title={memberDialogConfig.title}
          description={memberDialogConfig.description}
          confirmLabel={memberDialogConfig.confirmLabel}
          requireReason
          tone={memberDialogConfig.tone}
          loading={memberPhase === "submitting"}
          refreshing={memberPhase === "refreshing"}
          error={memberError}
          onConfirm={(reason) => void handleConfirmMemberAction(reason)}
        />
      ) : null}
    </div>
  );
}
