"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  Chip,
  cn,
  EmptyState,
  focusRing,
  formatDateTime,
  ListCard,
  LiveStatus,
  notify,
  Pagination,
  Skeleton,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { Check, Inbox, TriangleAlert, WifiOff, X } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import Link from "next/link";
import { useMemo, useState } from "react";
import { formatDisplayScore } from "@/features/exams/display-number";
import { getErrorStatus } from "@/lib/api/query-client";
import {
  defaultGradingApiDeps,
  gradingErrorCode,
  resolveGradingErrorMessage,
  type GradingApiDeps,
} from "../api";
import {
  useDecideGradingAppeal,
  useDecideRegradeRequest,
  useGradingAppeals,
  useRegradeRequests,
} from "../queries";
import { gradingItemHref, REGRADE_CASE_STATUS_TONE } from "../status";
import {
  APPEAL_CASE_STATES,
  REGRADE_CASE_STATES,
  type AppealCaseView,
  type RegradeCaseItemView,
  type RegradeCaseView,
} from "../types";
import {
  DecisionDialog,
  type DecisionDialogTarget,
  type DecisionKind,
  type DecisionMode,
} from "./regrade-decision-dialog";

const PAGE_SIZES = [20, 50] as const;

type CaseRow = RegradeCaseView | AppealCaseView;

function isStaffCase(row: CaseRow): row is RegradeCaseView {
  return "requester" in row;
}

export interface RegradeCasesViewProps {
  kind: DecisionKind;
  deps?: Partial<GradingApiDeps>;
}

export function RegradeApprovalsView({ deps }: { deps?: Partial<GradingApiDeps> }) {
  return <RegradeCasesView kind="staff" deps={deps} />;
}

export function GradingAppealsView({ deps }: { deps?: Partial<GradingApiDeps> }) {
  return <RegradeCasesView kind="appeal" deps={deps} />;
}

function RegradeCasesView({ kind, deps }: RegradeCasesViewProps) {
  const t = useTranslations("grading.regradeCases");
  const tList = useTranslations("grading.list");
  const tErrors = useTranslations("grading.errors");
  const format = useFormatter();
  const api = useMemo(() => ({ ...defaultGradingApiDeps, ...deps }), [deps]);

  const actionableState = kind === "staff" ? "PENDING" : "SUBMITTED";
  const stateOptions = kind === "staff" ? REGRADE_CASE_STATES : APPEAL_CASE_STATES;
  const [stateFilter, setStateFilter] = useState<string>(actionableState);
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState<number>(20);
  const [announcement, setAnnouncement] = useState("");
  const [conflictNotice, setConflictNotice] = useState<string | null>(null);
  const [isSyncingConflict, setIsSyncingConflict] = useState(false);
  const [dialogState, setDialogState] = useState<{
    mode: DecisionMode;
    target: DecisionDialogTarget;
  } | null>(null);
  const [decisionError, setDecisionError] = useState<string | null>(null);

  const queryParams = useMemo(
    () => ({
      ...(stateFilter ? { state: stateFilter } : {}),
      page: page - 1,
      size: pageSize,
    }),
    [page, pageSize, stateFilter],
  );

  const staffQuery = useRegradeRequests(queryParams, kind === "staff", api);
  const appealQuery = useGradingAppeals(queryParams, kind === "appeal", api);
  const listQuery = kind === "staff" ? staffQuery : appealQuery;

  const decideStaffMutation = useDecideRegradeRequest(api);
  const decideAppealMutation = useDecideGradingAppeal(api);
  const decideMutation = kind === "staff" ? decideStaffMutation : decideAppealMutation;

  const isOffline =
    listQuery.fetchStatus === "paused" &&
    (listQuery.isPending || listQuery.isPlaceholderData);

  const rows: CaseRow[] = isOffline ? [] : ((listQuery.data?.items ?? []) as CaseRow[]);

  const totalItems = isOffline ? 0 : (listQuery.data?.totalItems ?? 0);

  function openDecision(mode: DecisionMode, row: CaseRow) {
    setDecisionError(null);
    setConflictNotice(null);
    setDialogState({
      mode,
      target: {
        id: row.id,
        attemptCode: row.attemptCode,
        examName: row.examName,
        items: row.items,
        version: row.version,
      },
    });
  }

  async function submitDecision(payload: {
    decision: DecisionMode;
    regraderId?: string;
    reason?: string;
  }) {
    if (!dialogState) return;
    setDecisionError(null);
    try {
      await decideMutation.mutateAsync({
        id: dialogState.target.id,
        body: {
          decision: payload.decision,
          ...(payload.regraderId ? { regraderId: payload.regraderId } : {}),
          ...(payload.reason ? { reason: payload.reason } : {}),
          version: dialogState.target.version,
        },
      });
      const message =
        payload.decision === "APPROVE" ? t(`${kind}.approvedToast`) : t(`${kind}.rejectedToast`);
      setDialogState(null);
      setConflictNotice(null);
      setAnnouncement(message);
      notify.success(message);
    } catch (error) {
      const code = gradingErrorCode(error);
      const status = getErrorStatus(error);
      const message = resolveGradingErrorMessage(error, tErrors);
      const isStaleConflict =
        code === "VERSION_CONFLICT" ||
        code === "REGRADE_BASIS_CHANGED" ||
        status === 412 ||
        (status === 409 && !code);
      if (isStaleConflict) {
        setIsSyncingConflict(true);
        let reloaded = false;
        try {
          const result = await listQuery.refetch();
          reloaded = result.isSuccess;
        } catch {
          reloaded = false;
        } finally {
          setIsSyncingConflict(false);
          setDialogState(null);
          setDecisionError(null);
          const conflictMessage = reloaded
            ? message
            : code === "REGRADE_BASIS_CHANGED"
              ? t("conflict.basisChangedReloadFailed")
              : t("conflict.versionReloadFailed");
          setConflictNotice(conflictMessage);
        }
        return;
      }
      setDecisionError(message);
    }
  }

  const columns = useMemo<ColumnDef<CaseRow>[]>(() => {
    const baseCols: ColumnDef<CaseRow>[] = [
      {
        id: "attemptCode",
        header: t("table.attemptCode"),
        cell: ({ row }) => (
          <span className="font-semibold whitespace-nowrap text-text tabular-nums">
            #{row.original.attemptCode}
          </span>
        ),
      },
      {
        id: "examName",
        header: t("table.examName"),
        cell: ({ row }) => (
          <span
            data-exam-content
            className="line-clamp-2 max-w-56 text-body font-medium text-text"
          >
            {row.original.examName}
          </span>
        ),
      },
      {
        id: "items",
        header: t("table.items"),
        cell: ({ row }) => <CaseItemsList items={row.original.items} />,
      },
    ];

    if (kind === "staff") {
      baseCols.push({
        id: "requester",
        header: t("table.requester"),
        cell: ({ row }) => {
          if (!isStaffCase(row.original)) return null;
          const requester = row.original.requester;
          return (
            <div className="flex min-w-36 flex-col gap-0.5">
              {requester?.fullName && (
                <span className="font-medium text-text">{requester.fullName}</span>
              )}
              {requester?.email && (
                <span className="text-caption text-text-muted">{requester.email}</span>
              )}
            </div>
          );
        },
      });
    }

    baseCols.push(
      {
        id: "reason",
        header: kind === "staff" ? t("table.reason") : t("table.appealReason"),
        cell: ({ row }) => (
          <p
            data-exam-content
            className="m-0 max-w-80 text-body whitespace-pre-line wrap-anywhere text-text-secondary"
          >
            {row.original.reason?.trim() || "—"}
          </p>
        ),
      },
      {
        id: "submittedAt",
        header: t("table.submittedAt"),
        cell: ({ row }) => (
          <span className="text-caption whitespace-nowrap text-text tabular-nums">
            {formatDateTime(row.original.submittedAt, { fallback: "—" })}
          </span>
        ),
      },
      {
        id: "state",
        header: t("table.state"),
        cell: ({ row }) => {
          const state = row.original.state;
          return (
            <StatusChip tone={REGRADE_CASE_STATUS_TONE[state] ?? "neutral"}>
              {t(`states.${state}`)}
            </StatusChip>
          );
        },
      },
      {
        id: "actions",
        header: t("table.actions"),
        cell: ({ row }) => {
          const item = row.original;
          if (item.state !== actionableState) {
            return <span className="text-caption text-text-muted">—</span>;
          }
          return (
            <div className="flex flex-wrap items-center gap-1.5">
              <Button
                type="button"
                size="sm"
                onClick={() => openDecision("APPROVE", item)}
              >
                <Check />
                <span>{t("actions.approve")}</span>
              </Button>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                onClick={() => openDecision("REJECT", item)}
              >
                <X />
                <span>{t("actions.reject")}</span>
              </Button>
            </div>
          );
        },
      },
    );

    return baseCols;
  }, [actionableState, kind, t]);

  const cards = useMemo<TableCards<CaseRow>>(
    () => ({
      render: (item) => {
        const meta = [
          {
            label: t("table.items"),
            value: <CaseItemsList items={item.items} />,
          },
          ...(kind === "staff" && isStaffCase(item)
            ? [
                {
                  label: t("table.requester"),
                  value: (
                    <span>
                      {item.requester?.fullName || "—"}
                      {item.requester?.email ? ` (${item.requester.email})` : ""}
                    </span>
                  ),
                },
              ]
            : []),
          {
            label: kind === "staff" ? t("table.reason") : t("table.appealReason"),
            value: (
              <span data-exam-content className="whitespace-pre-line wrap-anywhere">
                {item.reason?.trim() || "—"}
              </span>
            ),
          },
          {
            label: t("table.submittedAt"),
            value: (
              <span className="tabular-nums">
                {formatDateTime(item.submittedAt, { fallback: "—" })}
              </span>
            ),
          },
        ];

        return (
          <ListCard
            title={
              <span className="flex flex-wrap items-baseline gap-2">
                <span className="tabular-nums">#{item.attemptCode}</span>
                <span data-exam-content className="text-body font-medium text-text-secondary">
                  {item.examName}
                </span>
              </span>
            }
            status={
              <StatusChip tone={REGRADE_CASE_STATUS_TONE[item.state] ?? "neutral"}>
                {t(`states.${item.state}`)}
              </StatusChip>
            }
            meta={meta}
            actions={
              item.state === actionableState ? (
                <div className="flex flex-wrap gap-2">
                  <Button type="button" size="sm" onClick={() => openDecision("APPROVE", item)}>
                    <Check />
                    <span>{t("actions.approve")}</span>
                  </Button>
                  <Button
                    type="button"
                    variant="secondary"
                    size="sm"
                    onClick={() => openDecision("REJECT", item)}
                  >
                    <X />
                    <span>{t("actions.reject")}</span>
                  </Button>
                </div>
              ) : undefined
            }
          />
        );
      },
    }),
    [actionableState, kind, t],
  );

  const emptyView = (
    <EmptyState
      icon={<Inbox />}
      title={stateFilter ? t(`${kind}.emptyFilteredTitle`) : t(`${kind}.emptyTitle`)}
      description={
        stateFilter ? t(`${kind}.emptyFilteredDescription`) : t(`${kind}.emptyDescription`)
      }
      action={
        stateFilter ? (
          <Button
            variant="secondary"
            onClick={() => {
              setConflictNotice(null);
              setStateFilter("");
              setPage(1);
            }}
          >
            {t("filters.showAll")}
          </Button>
        ) : undefined
      }
    />
  );

  let content;
  if (isOffline) {
    content = (
      <Card padding="md">
        <EmptyState
          icon={<WifiOff />}
          title={tList("offlineTitle")}
          description={tList("offlineDescription")}
          action={
            <Button variant="secondary" onClick={() => void listQuery.refetch()}>
              {tList("retry")}
            </Button>
          }
        />
      </Card>
    );
  } else if (listQuery.isPending) {
    content = (
      <div role="status" aria-busy="true" aria-label={t(`${kind}.loading`)} className="flex flex-col gap-3">
        <Skeleton className="h-12" />
        <Skeleton className="h-16" />
        <Skeleton className="h-16" />
        <Skeleton className="h-16" />
      </div>
    );
  } else if (listQuery.isError && !listQuery.data) {
    content = (
      <Card padding="md">
        <EmptyState
          icon={<TriangleAlert />}
          title={t(`${kind}.errorTitle`)}
          description={resolveGradingErrorMessage(listQuery.error, tErrors)}
          action={
            <Button variant="secondary" onClick={() => void listQuery.refetch()}>
              {tList("retry")}
            </Button>
          }
        />
      </Card>
    );
  } else if (rows.length === 0) {
    content = <Card padding="md">{emptyView}</Card>;
  } else {
    content = (
      <Card padding="none" className="overflow-hidden">
        <Table
          aria-label={t(`${kind}.tableAriaLabel`)}
          columns={columns}
          data={rows}
          getRowId={(row) => row.id}
          cards={cards}
          empty={emptyView}
          loading={listQuery.isPlaceholderData}
        />
        {totalItems > 0 && (
          <div className="border-t border-border px-4 py-3">
            <Pagination
              page={page}
              pageSize={pageSize}
              total={totalItems}
              onPageChange={(nextPage) => {
                setConflictNotice(null);
                setPage(nextPage);
              }}
              pageSizeOptions={[...PAGE_SIZES]}
              onPageSizeChange={(nextSize) => {
                setConflictNotice(null);
                setPageSize(nextSize);
                setPage(1);
              }}
              labels={{
                nav: t(`${kind}.paginationNav`),
                previous: tList("paginationPrevious"),
                next: tList("paginationNext"),
                rowsPerPage: tList("paginationRowsPerPage"),
                page: (p) => tList("paginationPage", { page: format.number(p) }),
                range: ({ from, to, total }) =>
                  tList("paginationRange", {
                    from: format.number(from),
                    to: format.number(to),
                    total: format.number(total),
                  }),
              }}
            />
          </div>
        )}
      </Card>
    );
  }

  return (
    <div className="flex flex-col gap-4">
      <LiveStatus message={announcement} />

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div role="group" aria-label={t("filters.stateAriaLabel")} className="flex flex-wrap gap-2">
          <Chip
            selected={stateFilter === ""}
            onClick={() => {
              setConflictNotice(null);
              setStateFilter("");
              setPage(1);
            }}
          >
            {t("filters.all")}
          </Chip>
          {stateOptions.map((state) => (
            <Chip
              key={state}
              selected={stateFilter === state}
              onClick={() => {
                setConflictNotice(null);
                setStateFilter(state);
                setPage(1);
              }}
            >
              {t(`states.${state}`)}
            </Chip>
          ))}
        </div>

        <p className="text-caption text-text-muted">{t(`${kind}.sortHint`)}</p>
      </div>

      {conflictNotice && (
        <div
          role="alert"
          className="rounded-lg border border-danger bg-danger-bg px-4 py-3 text-body text-danger"
        >
          {conflictNotice}
        </div>
      )}

      {content}

      <DecisionDialog
        open={Boolean(dialogState)}
        onOpenChange={(open) => {
          if (!open) {
            setDialogState(null);
            setDecisionError(null);
          }
        }}
        kind={kind}
        mode={dialogState?.mode ?? "APPROVE"}
        target={dialogState?.target ?? null}
        loading={decideMutation.isPending || isSyncingConflict}
        error={decisionError}
        onClearError={() => setDecisionError(null)}
        onApprove={(regraderId) => void submitDecision({ decision: "APPROVE", regraderId })}
        onReject={(reason) => void submitDecision({ decision: "REJECT", reason })}
        deps={api}
      />
    </div>
  );
}

function CaseItemsList({ items }: { items: readonly RegradeCaseItemView[] }) {
  const t = useTranslations("grading.regradeCases");
  const format = useFormatter();

  if (items.length === 0) {
    return <span className="text-caption text-text-muted">—</span>;
  }

  return (
    <ul className="m-0 flex list-none flex-wrap gap-1.5 p-0">
      {items.map((item, idx) => {
        const label =
          item.points != null
            ? t("itemWithScore", {
                number: item.number ?? idx + 1,
                points: formatDisplayScore(format, item.points),
              })
            : t("itemOnly", { number: item.number ?? idx + 1 });

        if (item.itemId) {
          return (
            <li key={item.itemId}>
              <Link
                href={gradingItemHref(item.itemId)}
                className={cn(
                  "inline-flex items-center rounded-md border border-border bg-subtle px-2 py-0.5 text-caption font-medium text-text tabular-nums hover:border-primary-600 hover:text-primary-text",
                  focusRing,
                )}
              >
                {label}
              </Link>
            </li>
          );
        }

        return (
          <li
            key={idx}
            className="inline-flex items-center rounded-md border border-border bg-subtle px-2 py-0.5 text-caption font-medium text-text tabular-nums"
          >
            {label}
          </li>
        );
      })}
    </ul>
  );
}
