"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  Checkbox,
  Chip,
  cn,
  ConfirmDialog,
  EmptyState,
  focusRing,
  Label,
  ListCard,
  ListCardTag,
  notify,
  Skeleton,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { ChevronRight, ClipboardList, Plus, RotateCcw } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { createContext, useCallback, useContext, useMemo, useState } from "react";
import { Can } from "@/features/session/can";
import { usePermissions } from "@/features/session/session-provider";
import {
  CLASSES_QUERY_KEYS,
  type ClassesApiDeps,
} from "../api";
import {
  type BundleAssignmentRow,
  type ClassAssignmentDisplayRow,
  groupClassExamAssignments,
} from "../assignment-rows";
import { formatClassDate, resolveClassesErrorMessage } from "../utils";
import { AssignExamsDialog } from "./assign-exams-dialog";

interface AssignmentsRowContextValue {
  expandedKeys: ReadonlySet<string>;
  toggleExpanded: (rowKey: string) => void;
  updatingKey: string | null;
  onUpdateAutoGrant: (row: ClassAssignmentDisplayRow, autoGrantNewMembers: boolean) => void;
  onRevoke: (row: ClassAssignmentDisplayRow) => void;
}

const AssignmentsRowContext = createContext<AssignmentsRowContextValue | null>(null);

function useAssignmentsRowContext(): AssignmentsRowContextValue {
  const ctx = useContext(AssignmentsRowContext);
  if (!ctx) {
    throw new Error("AssignmentsRowContext must be used inside ClassExamAssignmentsSection");
  }
  return ctx;
}

function BundleExamCell({ entry, kindLabel }: { entry: BundleAssignmentRow; kindLabel: string }) {
  const t = useTranslations("classes");
  const { expandedKeys, toggleExpanded } = useAssignmentsRowContext();
  const isExpanded = expandedKeys.has(entry.rowKey);
  const subPanelId = `bundle-items-${entry.rowKey}`;

  return (
    <div className="flex min-w-0 items-start gap-2">
      <button
        type="button"
        aria-expanded={isExpanded}
        aria-controls={subPanelId}
        aria-label={
          isExpanded
            ? t("examAssignments.collapseBundleAria", { name: entry.bundleName })
            : t("examAssignments.expandBundleAria", {
                count: entry.examCount,
                name: entry.bundleName,
              })
        }
        onClick={() => toggleExpanded(entry.rowKey)}
        className={cn(
          "mt-0.5 inline-flex size-6 shrink-0 items-center justify-center rounded-sm text-text-muted transition-colors hover:bg-subtle hover:text-text",
          focusRing,
        )}
      >
        <ChevronRight
          aria-hidden
          className={cn(
            "size-4 transition-transform duration-150 motion-reduce:transition-none",
            isExpanded && "rotate-90",
          )}
        />
      </button>
      <div className="flex min-w-0 flex-1 flex-col gap-0.5">
        <div className="flex flex-wrap items-center gap-1.5">
          <span data-exam-content className="line-clamp-2 font-semibold text-text">
            {entry.bundleName}
          </span>
          <Chip variant="tag" className="h-auto min-h-5 shrink-0 px-2 py-0.5 text-caption">
            {t("examAssignments.bundleTag")}
          </Chip>
        </div>
        <span className="text-caption text-text-muted">
          {[
            entry.bundleCode,
            kindLabel,
            t("examAssignments.bundleExamCount", { count: entry.examCount }),
          ]
            .filter(Boolean)
            .join(" · ")}
        </span>
        {entry.note && (
          <span className="line-clamp-1 text-caption text-text-secondary">{entry.note}</span>
        )}
      </div>
    </div>
  );
}

function AutoGrantCell({
  entry,
  canModify,
  isActive,
}: {
  entry: ClassAssignmentDisplayRow;
  canModify: boolean;
  isActive: boolean;
}) {
  const t = useTranslations("classes");
  const { updatingKey, onUpdateAutoGrant } = useAssignmentsRowContext();

  if (entry.kind === "EXAM") {
    const item = entry.item;
    const editable = canModify && isActive && item.status === "ACTIVE";
    const checkboxId = `auto-grant-${item.id}`;
    if (!editable) {
      return (
        <span className="text-caption text-text-muted">
          {item.autoGrantNewMembers
            ? t("examAssignments.autoGrantOn")
            : t("examAssignments.autoGrantOff")}
        </span>
      );
    }
    return (
      <div className="flex items-center gap-2">
        <Checkbox
          id={checkboxId}
          aria-label={t("examAssignments.autoGrantAria", { code: item.examCode })}
          checked={item.autoGrantNewMembers}
          disabled={updatingKey === entry.rowKey}
          onCheckedChange={(next) => onUpdateAutoGrant(entry, next === true)}
        />
        <Label htmlFor={checkboxId} className="cursor-pointer text-caption font-normal">
          {item.autoGrantNewMembers
            ? t("examAssignments.autoGrantOn")
            : t("examAssignments.autoGrantOff")}
        </Label>
      </div>
    );
  }

  const editable = canModify && isActive && entry.activeCount > 0;
  const checkboxId = `auto-grant-${entry.rowKey}`;
  const labelText =
    entry.autoGrantState === "ON"
      ? t("examAssignments.autoGrantOn")
      : entry.autoGrantState === "MIXED"
        ? t("examAssignments.autoGrantMixed")
        : t("examAssignments.autoGrantOff");
  if (!editable) {
    return <span className="text-caption text-text-muted">{labelText}</span>;
  }
  const checkedState =
    entry.autoGrantState === "ON"
      ? true
      : entry.autoGrantState === "MIXED"
        ? "indeterminate"
        : false;
  return (
    <div className="flex items-center gap-2">
      <Checkbox
        id={checkboxId}
        aria-label={t("examAssignments.autoGrantBundleAria", { code: entry.bundleCode })}
        checked={checkedState}
        disabled={updatingKey === entry.rowKey}
        onCheckedChange={() => onUpdateAutoGrant(entry, entry.autoGrantState !== "ON")}
      />
      <Label htmlFor={checkboxId} className="cursor-pointer text-caption font-normal">
        {labelText}
      </Label>
    </div>
  );
}

function RevokeActionCell({ entry }: { entry: ClassAssignmentDisplayRow }) {
  const t = useTranslations("classes");
  const { onRevoke } = useAssignmentsRowContext();
  const canRevoke =
    entry.kind === "EXAM" ? entry.item.status === "ACTIVE" : entry.activeCount > 0;
  if (!canRevoke) return null;
  return (
    <div className="flex items-center justify-end">
      <Button
        type="button"
        variant="outline"
        size="sm"
        className="text-danger hover:text-danger"
        aria-label={
          entry.kind === "EXAM"
            ? t("examAssignments.revokeAria", { code: entry.item.examCode })
            : t("examAssignments.revokeBundleAria", { code: entry.bundleCode })
        }
        onClick={() => onRevoke(entry)}
      >
        <RotateCcw />
        <span>{t("examAssignments.revokeButton")}</span>
      </Button>
    </div>
  );
}

export interface ClassExamAssignmentsSectionProps {
  classId: string;
  classCode: string;
  isActive: boolean;
  deps: Pick<
    ClassesApiDeps,
    | "listClassExamAssignments"
    | "listAssignableClassExams"
    | "listAssignableClassBundles"
    | "assignClassExams"
    | "updateClassExamAssignment"
    | "revokeClassExamAssignment"
    | "updateClassBundleAssignment"
    | "revokeClassBundleAssignment"
  >;
}

export function ClassExamAssignmentsSection({
  classId,
  classCode,
  isActive,
  deps,
}: ClassExamAssignmentsSectionProps) {
  const t = useTranslations("classes");
  const common = useTranslations("common");
  const locale = useLocale();
  const { can } = usePermissions();
  const queryClient = useQueryClient();
  const canModify = can("CLASS.MODIFY");

  const [assignOpen, setAssignOpen] = useState(false);
  const [revokeTarget, setRevokeTarget] = useState<ClassAssignmentDisplayRow | null>(null);
  const [updatingKey, setUpdatingKey] = useState<string | null>(null);
  const [expandedKeys, setExpandedKeys] = useState<ReadonlySet<string>>(() => new Set());

  const toggleExpanded = useCallback((rowKey: string) => {
    setExpandedKeys((prev) => {
      const next = new Set(prev);
      if (next.has(rowKey)) {
        next.delete(rowKey);
      } else {
        next.add(rowKey);
      }
      return next;
    });
  }, []);

  const assignmentsQuery = useQuery({
    queryKey: CLASSES_QUERY_KEYS.examAssignments(classId),
    queryFn: () => deps.listClassExamAssignments(classId),
  });

  const refreshAssignments = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.examAssignments(classId) });
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.assignableExams(classId) });
    void queryClient.invalidateQueries({ queryKey: CLASSES_QUERY_KEYS.assignableBundles(classId) });
  }, [classId, queryClient]);

  const updateMutation = useMutation({
    mutationFn: async ({
      row,
      autoGrantNewMembers,
    }: {
      row: ClassAssignmentDisplayRow;
      autoGrantNewMembers: boolean;
    }) => {
      setUpdatingKey(row.rowKey);
      if (row.kind === "EXAM") {
        await deps.updateClassExamAssignment(classId, row.item.id, { autoGrantNewMembers });
        return { kind: "EXAM" as const, code: row.item.examCode };
      }
      if (row.bundleAssignmentId) {
        await deps.updateClassBundleAssignment(classId, row.bundleAssignmentId, {
          autoGrantNewMembers,
        });
      } else {
        for (const item of row.items) {
          if (item.status === "ACTIVE") {
            await deps.updateClassExamAssignment(classId, item.id, { autoGrantNewMembers });
          }
        }
      }
      return { kind: "BUNDLE" as const, code: row.bundleCode };
    },
    onSettled: () => {
      setUpdatingKey(null);
    },
    onSuccess: ({ kind, code }) => {
      notify.success(
        kind === "BUNDLE"
          ? t("examAssignments.autoGrantBundleUpdated", { code })
          : t("examAssignments.autoGrantUpdated", { code }),
      );
      refreshAssignments();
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

  const onUpdateAutoGrant = useCallback(
    (row: ClassAssignmentDisplayRow, autoGrantNewMembers: boolean) => {
      updateMutation.mutate({ row, autoGrantNewMembers });
    },
    [updateMutation],
  );

  const revokeMutation = useMutation({
    mutationFn: async ({
      row,
      reason,
    }: {
      row: ClassAssignmentDisplayRow;
      reason?: string;
    }) => {
      const body = reason ? { reason } : {};
      if (row.kind === "EXAM") {
        const res = await deps.revokeClassExamAssignment(classId, row.item.id, body);
        return {
          kind: "EXAM" as const,
          code: row.item.examCode,
          attemptsRevoked: res.attemptsRevoked,
        };
      }
      if (row.bundleAssignmentId) {
        const res = await deps.revokeClassBundleAssignment(classId, row.bundleAssignmentId, body);
        return {
          kind: "BUNDLE" as const,
          code: row.bundleCode,
          attemptsRevoked: res.attemptsRevoked,
        };
      }
      let totalRevoked = 0;
      for (const item of row.items) {
        if (item.status === "ACTIVE") {
          const res = await deps.revokeClassExamAssignment(classId, item.id, body);
          totalRevoked += res.attemptsRevoked;
        }
      }
      return {
        kind: "BUNDLE" as const,
        code: row.bundleCode,
        attemptsRevoked: totalRevoked,
      };
    },
    onSuccess: ({ kind, code, attemptsRevoked }) => {
      notify.success(
        kind === "BUNDLE"
          ? t("revokeAssignmentDialog.bundleSuccess", {
              bundleCode: code,
              revoked: attemptsRevoked,
            })
          : t("revokeAssignmentDialog.success", {
              examCode: code,
              revoked: attemptsRevoked,
            }),
      );
      setRevokeTarget(null);
      refreshAssignments();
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

  const formatResultView = useCallback(
    (view: string) => {
      if (view === "SCORE" || view === "SCORE_AND_ANSWERS" || view === "FULL_SOLUTION") {
        return t(`examAssignments.resultViews.${view}`);
      }
      return view;
    },
    [t],
  );

  const renderStatusChip = useCallback(
    (row: ClassAssignmentDisplayRow) => {
      if (row.kind === "EXAM") {
        return (
          <StatusChip tone={row.item.status === "ACTIVE" ? "success" : "neutral"}>
            {t(`examAssignments.statuses.${row.item.status}`)}
          </StatusChip>
        );
      }
      if (row.status === "PARTIAL") {
        return (
          <StatusChip tone="warning">
            {t("examAssignments.statuses.PARTIAL", {
              active: row.activeCount,
              total: row.examCount,
            })}
          </StatusChip>
        );
      }
      return (
        <StatusChip tone={row.status === "ACTIVE" ? "success" : "neutral"}>
          {t(`examAssignments.statuses.${row.status}`)}
        </StatusChip>
      );
    },
    [t],
  );

  const renderBundleChildrenList = useCallback(
    (row: BundleAssignmentRow, listId: string, indent: boolean) => (
      <div id={listId} className={cn("flex flex-col gap-2", indent && "pl-8")}>
        <p className="text-caption font-semibold text-text-secondary">
          {t("examAssignments.bundleItemsHeading", { count: row.examCount })}
        </p>
        <ul className="divide-y divide-border rounded-lg border border-border bg-surface">
          {row.items.map((child) => {
            const childKindLabel = pickName(child.examKind, locale) || child.examKind.code;
            return (
              <li
                key={child.id}
                className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1.5 px-3 py-2"
              >
                <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                  <span data-exam-content className="line-clamp-2 font-medium text-text">
                    {child.examName}
                  </span>
                  <span className="text-caption text-text-muted">
                    {[
                      child.examCode,
                      childKindLabel,
                      t("examAssignments.versionBadge", { version: child.examVersionNo }),
                    ]
                      .filter(Boolean)
                      .join(" · ")}
                  </span>
                </div>
                <div className="flex flex-wrap items-center gap-3">
                  <span className="whitespace-nowrap text-caption text-text-secondary tabular-nums">
                    {t("examAssignments.usageSummary", {
                      members: child.grantedMembersCount,
                      used: child.totalAttemptsUsed,
                      left: child.totalAttemptsLeft,
                    })}
                  </span>
                  <StatusChip tone={child.status === "ACTIVE" ? "success" : "neutral"}>
                    {t(`examAssignments.statuses.${child.status}`)}
                  </StatusChip>
                </div>
              </li>
            );
          })}
        </ul>
      </div>
    ),
    [t, locale],
  );

  const rowContextValue = useMemo<AssignmentsRowContextValue>(
    () => ({
      expandedKeys,
      toggleExpanded,
      updatingKey,
      onUpdateAutoGrant,
      onRevoke: setRevokeTarget,
    }),
    [expandedKeys, toggleExpanded, updatingKey, onUpdateAutoGrant],
  );

  const columns = useMemo<ColumnDef<ClassAssignmentDisplayRow>[]>(
    () => [
      {
        id: "exam",
        header: t("examAssignments.tableExam"),
        enableSorting: false,
        cell: ({ row }) => {
          const entry = row.original;
          if (entry.kind === "EXAM") {
            const item = entry.item;
            const kindLabel = pickName(item.examKind, locale) || item.examKind.code;
            return (
              <div className="flex min-w-0 flex-col gap-0.5">
                <span data-exam-content className="line-clamp-2 font-semibold text-text">
                  {item.examName}
                </span>
                <span className="text-caption text-text-muted">
                  {[
                    item.examCode,
                    kindLabel,
                    t("examAssignments.versionBadge", { version: item.examVersionNo }),
                  ]
                    .filter(Boolean)
                    .join(" · ")}
                </span>
                {item.note && (
                  <span className="line-clamp-1 text-caption text-text-secondary">{item.note}</span>
                )}
              </div>
            );
          }

          const kindLabel = pickName(entry.examKind, locale) || entry.examKind.code;
          return <BundleExamCell entry={entry} kindLabel={kindLabel} />;
        },
      },
      {
        id: "attemptsGranted",
        header: t("examAssignments.tableAttempts"),
        enableSorting: false,
        cell: ({ row }) => {
          const entry = row.original;
          if (entry.kind === "EXAM") {
            return (
              <span className="font-semibold text-text tabular-nums">
                {entry.item.attemptsGranted}
              </span>
            );
          }
          return (
            <div className="flex flex-col">
              <span className="font-semibold text-text tabular-nums">{entry.attemptsGranted}</span>
              <span className="whitespace-nowrap text-caption text-text-muted">
                {t("examAssignments.attemptsPerExamHint")}
              </span>
            </div>
          );
        },
      },
      {
        id: "resultView",
        header: t("examAssignments.tableResultView"),
        enableSorting: false,
        cell: ({ row }) => {
          const view =
            row.original.kind === "EXAM" ? row.original.item.resultView : row.original.resultView;
          return <span className="text-text-secondary">{formatResultView(view)}</span>;
        },
      },
      {
        id: "usage",
        header: t("examAssignments.tableUsage"),
        enableSorting: false,
        cell: ({ row }) => {
          const entry = row.original;
          const members =
            entry.kind === "EXAM" ? entry.item.grantedMembersCount : entry.grantedMembersCount;
          const used =
            entry.kind === "EXAM" ? entry.item.totalAttemptsUsed : entry.totalAttemptsUsed;
          const left =
            entry.kind === "EXAM" ? entry.item.totalAttemptsLeft : entry.totalAttemptsLeft;
          return (
            <span className="whitespace-nowrap text-text-secondary tabular-nums">
              {t("examAssignments.usageSummary", { members, used, left })}
            </span>
          );
        },
      },
      {
        id: "autoGrant",
        header: t("examAssignments.tableAutoGrant"),
        enableSorting: false,
        cell: ({ row }) => (
          <AutoGrantCell entry={row.original} canModify={canModify} isActive={isActive} />
        ),
      },
      {
        id: "assignedAt",
        header: t("examAssignments.tableAssignedAt"),
        enableSorting: false,
        cell: ({ row }) => {
          const entry = row.original;
          const assignedAt =
            entry.kind === "EXAM" ? entry.item.assignedAt : entry.assignedAt;
          const assignedByUsername =
            entry.kind === "EXAM" ? entry.item.assignedByUsername : entry.assignedByUsername;
          const isRevoked =
            entry.kind === "EXAM" ? entry.item.status === "REVOKED" : entry.status === "REVOKED";
          const revokedAt = entry.kind === "EXAM" ? entry.item.revokedAt : entry.revokedAt;
          return (
            <div className="flex flex-col text-caption text-text-secondary">
              <span className="whitespace-nowrap">
                {t("examAssignments.assignedMeta", {
                  date: formatClassDate(assignedAt),
                  actor: assignedByUsername ?? "—",
                })}
              </span>
              {isRevoked && revokedAt && (
                <span className="whitespace-nowrap text-text-muted">
                  {t("examAssignments.revokedMeta", {
                    date: formatClassDate(revokedAt),
                  })}
                </span>
              )}
            </div>
          );
        },
      },
      {
        id: "status",
        header: t("examAssignments.tableStatus"),
        enableSorting: false,
        cell: ({ row }) => renderStatusChip(row.original),
      },
      ...(canModify
        ? [
            {
              id: "actions",
              header: () => (
                <span className="block text-right">{t("examAssignments.tableActions")}</span>
              ),
              enableSorting: false,
              cell: ({ row }: { row: { original: ClassAssignmentDisplayRow } }) => (
                <RevokeActionCell entry={row.original} />
              ),
            },
          ]
        : []),
    ],
    [t, locale, canModify, isActive, formatResultView, renderStatusChip],
  );

  const cards = useMemo<TableCards<ClassAssignmentDisplayRow>>(
    () => ({
      render: (entry) => {
        if (entry.kind === "EXAM") {
          const item = entry.item;
          const kindLabel = pickName(item.examKind, locale) || item.examKind.code;
          return (
            <ListCard
              title={<span data-exam-content>{item.examName}</span>}
              caption={[
                item.examCode,
                kindLabel,
                t("examAssignments.versionBadge", { version: item.examVersionNo }),
              ]
                .filter(Boolean)
                .join(" · ")}
              status={renderStatusChip(entry)}
              actions={
                canModify && item.status === "ACTIVE" ? (
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    className="text-danger hover:text-danger"
                    aria-label={t("examAssignments.revokeAria", { code: item.examCode })}
                    onClick={() => setRevokeTarget(entry)}
                  >
                    <RotateCcw />
                    <span>{t("examAssignments.revokeButton")}</span>
                  </Button>
                ) : undefined
              }
              meta={[
                {
                  label: t("examAssignments.tableAttempts"),
                  value: String(item.attemptsGranted),
                },
                {
                  label: t("examAssignments.tableResultView"),
                  value: formatResultView(item.resultView),
                },
                {
                  label: t("examAssignments.tableUsage"),
                  value: t("examAssignments.usageSummary", {
                    members: item.grantedMembersCount,
                    used: item.totalAttemptsUsed,
                    left: item.totalAttemptsLeft,
                  }),
                },
              ]}
            />
          );
        }

        const kindLabel = pickName(entry.examKind, locale) || entry.examKind.code;
        const isExpanded = expandedKeys.has(entry.rowKey);
        const cardListId = `bundle-card-items-${entry.rowKey}`;
        return (
          <ListCard
            title={<span data-exam-content>{entry.bundleName}</span>}
            caption={[
              entry.bundleCode,
              kindLabel,
              t("examAssignments.bundleExamCount", { count: entry.examCount }),
            ]
              .filter(Boolean)
              .join(" · ")}
            status={renderStatusChip(entry)}
            tags={<ListCardTag>{t("examAssignments.bundleTag")}</ListCardTag>}
            actions={
              canModify && entry.activeCount > 0 ? (
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  className="text-danger hover:text-danger"
                  aria-label={t("examAssignments.revokeBundleAria", { code: entry.bundleCode })}
                  onClick={() => setRevokeTarget(entry)}
                >
                  <RotateCcw />
                  <span>{t("examAssignments.revokeButton")}</span>
                </Button>
              ) : undefined
            }
            meta={[
              {
                label: t("examAssignments.tableAttempts"),
                value: `${entry.attemptsGranted} (${t("examAssignments.attemptsPerExamHint")})`,
              },
              {
                label: t("examAssignments.tableResultView"),
                value: formatResultView(entry.resultView),
              },
              {
                label: t("examAssignments.tableUsage"),
                value: t("examAssignments.usageSummary", {
                  members: entry.grantedMembersCount,
                  used: entry.totalAttemptsUsed,
                  left: entry.totalAttemptsLeft,
                }),
              },
            ]}
          >
            <div className="mt-2 flex flex-col gap-2">
              <button
                type="button"
                aria-expanded={isExpanded}
                aria-controls={cardListId}
                onClick={() => toggleExpanded(entry.rowKey)}
                className={cn(
                  "inline-flex items-center gap-1 self-start rounded-sm text-caption font-medium text-primary-text hover:underline",
                  focusRing,
                )}
              >
                <ChevronRight
                  aria-hidden
                  className={cn(
                    "size-3.5 transition-transform duration-150 motion-reduce:transition-none",
                    isExpanded && "rotate-90",
                  )}
                />
                <span>
                  {isExpanded
                    ? t("examAssignments.collapseBundleLabel")
                    : t("examAssignments.expandBundleLabel", { count: entry.examCount })}
                </span>
              </button>
              {isExpanded && renderBundleChildrenList(entry, cardListId, false)}
            </div>
          </ListCard>
        );
      },
      sortLabels: {
        label: common("table.sortBy"),
        ascending: common("table.ascending"),
        descending: common("table.descending"),
      },
    }),
    [
      t,
      common,
      locale,
      canModify,
      expandedKeys,
      toggleExpanded,
      formatResultView,
      renderStatusChip,
      renderBundleChildrenList,
    ],
  );

  const assignments = assignmentsQuery.data;
  const displayRows = useMemo(
    () => (assignments ? groupClassExamAssignments(assignments) : []),
    [assignments],
  );

  const renderSubRow = useCallback(
    (entry: ClassAssignmentDisplayRow) => {
      if (entry.kind !== "BUNDLE" || !expandedKeys.has(entry.rowKey)) {
        return null;
      }
      return renderBundleChildrenList(entry, `bundle-items-${entry.rowKey}`, true);
    },
    [expandedKeys, renderBundleChildrenList],
  );

  return (
    <>
      <Card padding="none" className="@container overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-border px-4 py-3">
          <div className="flex items-center gap-2">
            <h2 className="text-title font-semibold text-text">{t("examAssignments.title")}</h2>
            {assignments ? (
              <span className="rounded-full border border-border px-2.5 py-0.5 text-caption font-medium text-text-muted tabular-nums">
                {t("examAssignments.countBadge", { count: displayRows.length })}
              </span>
            ) : (
              <Skeleton className="h-5 w-20 rounded-full" />
            )}
          </div>

          <Can permission="CLASS.MODIFY">
            <Button
              type="button"
              size="sm"
              disabled={!isActive}
              title={!isActive ? t("examAssignments.assignDisabledTooltip") : undefined}
              onClick={() => setAssignOpen(true)}
            >
              <Plus />
              <span>{t("examAssignments.assignButton")}</span>
            </Button>
          </Can>
        </div>

        <AssignmentsRowContext.Provider value={rowContextValue}>
          <Table
            aria-label={t("examAssignments.tableAriaLabel")}
            columns={columns}
            data={displayRows}
            getRowId={(row) => row.rowKey}
            renderSubRow={renderSubRow}
            loading={assignmentsQuery.isLoading}
            cards={cards}
            error={
              assignmentsQuery.isError ? (
                <EmptyState
                  icon={<ClipboardList />}
                  title={t("examAssignments.errorTitle")}
                  description={t("examAssignments.errorDescription")}
                  action={
                    <Button variant="secondary" onClick={() => void assignmentsQuery.refetch()}>
                      {common("retry")}
                    </Button>
                  }
                />
              ) : undefined
            }
            empty={
              <EmptyState
                icon={<ClipboardList />}
                title={t("examAssignments.emptyTitle")}
                description={t("examAssignments.emptyDescription")}
                action={
                  canModify && isActive ? (
                    <Button onClick={() => setAssignOpen(true)}>
                      <Plus />
                      <span>{t("examAssignments.assignButton")}</span>
                    </Button>
                  ) : undefined
                }
              />
            }
          />
        </AssignmentsRowContext.Provider>

        <p className="border-t border-border px-4 py-3 text-caption text-text-muted">
          {t("examAssignments.footnote")}
        </p>
      </Card>

      <AssignExamsDialog
        open={assignOpen}
        onOpenChange={setAssignOpen}
        classId={classId}
        classCode={classCode}
        listAssignableClassExams={deps.listAssignableClassExams}
        listAssignableClassBundles={deps.listAssignableClassBundles}
        assignClassExams={deps.assignClassExams}
        onAssigned={refreshAssignments}
      />

      <ConfirmDialog
        open={Boolean(revokeTarget)}
        onOpenChange={(open) => {
          if (!open) setRevokeTarget(null);
        }}
        title={
          revokeTarget?.kind === "BUNDLE"
            ? t("revokeAssignmentDialog.bundleTitle")
            : t("revokeAssignmentDialog.title")
        }
        description={
          revokeTarget
            ? revokeTarget.kind === "BUNDLE"
              ? t("revokeAssignmentDialog.bundleDescription", {
                  bundleCode: revokeTarget.bundleCode,
                  bundleName: revokeTarget.bundleName,
                  examCount: revokeTarget.examCount,
                  classCode,
                })
              : t("revokeAssignmentDialog.description", {
                  examCode: revokeTarget.item.examCode,
                  examName: revokeTarget.item.examName,
                  classCode,
                })
            : null
        }
        reasonLabel={t("revokeAssignmentDialog.reasonLabel")}
        confirmLabel={t("revokeAssignmentDialog.confirm")}
        cancelLabel={t("revokeAssignmentDialog.cancel")}
        closeLabel={t("revokeAssignmentDialog.close")}
        tone="danger"
        loading={revokeMutation.isPending}
        onConfirm={(reason) => {
          if (revokeTarget) {
            revokeMutation.mutate({
              row: revokeTarget,
              ...(reason ? { reason } : {}),
            });
          }
        }}
      />
    </>
  );
}
