"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  cn,
  DateField,
  EmptyState,
  FormField,
  ListCard,
  Select,
  Skeleton,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { pickName } from "@thi360/web-kit/i18n";
import { normalizeUiLocale } from "@thi360/web-kit/preferences";
import { BarChart3, TriangleAlert } from "lucide-react";
import { useFormatter, useLocale, useTranslations } from "next-intl";
import { useCallback, useMemo, useState } from "react";
import { formatDisplayScore } from "@/features/exams/display-number";
import { usePermissions, useSession } from "@/features/session/session-provider";
import { defaultGradingApiDeps, resolveGradingErrorMessage, type GradingApiDeps } from "../api";
import { canManageGrading, isPlatformAdminSession } from "../grading-tabs";
import { useGradingExamKinds, useGradingStats } from "../queries";
import type {
  GraderOptionView,
  GradingPerGraderStats,
  GradingStatsQuery,
  GradingStatsResponse,
} from "../types";
import { ExamPicker } from "./exam-picker";
import { GraderPicker } from "./grader-picker";

const ALL = "__all__";

function isStatsEmpty(stats: GradingStatsResponse): boolean {
  const backlogTotal =
    (stats.backlog.waiting ?? 0) +
    (stats.backlog.inProgress ?? 0) +
    (stats.backlog.overdue ?? 0);
  return (
    backlogTotal === 0 &&
    stats.finalized === 0 &&
    stats.regraded === 0 &&
    (stats.ai.count ?? 0) === 0 &&
    (stats.appeals.submitted ?? 0) === 0 &&
    stats.perGrader.length === 0
  );
}

export interface GradingStatsViewProps {
  deps?: Partial<GradingApiDeps>;
}

export function GradingStatsView({ deps }: GradingStatsViewProps) {
  const t = useTranslations("grading.stats");
  const tErrors = useTranslations("grading.errors");
  const format = useFormatter();
  const uiLocale = normalizeUiLocale(useLocale());
  const sessionState = useSession();
  const { permissions, can } = usePermissions();
  const platformAdmin = isPlatformAdminSession(sessionState);
  const canManage = canManageGrading(permissions, platformAdmin);
  const canViewExams = platformAdmin || can("EXAM.VIEW");
  const api = useMemo(() => ({ ...defaultGradingApiDeps, ...deps }), [deps]);

  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [examKind, setExamKind] = useState<string | null>(null);
  const [examId, setExamId] = useState<string | null>(null);
  const [grader, setGrader] = useState<GraderOptionView | null>(null);

  const query = useMemo<GradingStatsQuery>(
    () => ({
      ...(from ? { from } : {}),
      ...(to ? { to } : {}),
      ...(examKind ? { examKind } : {}),
      ...(examId ? { examId } : {}),
      ...(grader ? { graderId: grader.userId } : {}),
    }),
    [from, to, examKind, examId, grader],
  );

  const hasFilters = Boolean(from || to || examKind || examId || grader);

  const statsQuery = useGradingStats(query, canManage, api);
  const examKindsQuery = useGradingExamKinds(api);

  const kindOptions = useMemo(
    () => [
      { value: ALL, label: t("allKinds") },
      ...(examKindsQuery.data ?? []).map((kind) => ({
        value: kind.code,
        label: pickName({ nameVi: kind.nameVi, nameEn: kind.nameEn }, uiLocale) || kind.code,
      })),
    ],
    [examKindsQuery.data, t, uiLocale],
  );

  const formatDuration = useCallback(
    (minutes: number | null | undefined): string => {
      if (minutes === null || minutes === undefined || !Number.isFinite(minutes)) return "—";
      const total = Math.max(0, Math.round(minutes));
      const hours = Math.floor(total / 60);
      const mins = total % 60;
      if (hours > 0 && mins > 0) return t("durationHoursMinutes", { hours, minutes: mins });
      if (hours > 0) return t("durationHours", { hours });
      return t("durationMinutes", { minutes: mins });
    },
    [t],
  );

  const formatRate = (rate: number | null | undefined): string => {
    if (rate === null || rate === undefined || !Number.isFinite(rate)) return "—";
    return format.number(rate, { style: "percent", maximumFractionDigits: 1 });
  };

  const resetFilters = () => {
    setFrom("");
    setTo("");
    setExamKind(null);
    setExamId(null);
    setGrader(null);
  };

  const perGraderColumns = useMemo<ColumnDef<GradingPerGraderStats>[]>(
    () => [
      {
        id: "grader",
        header: t("perGrader.grader"),
        enableSorting: false,
        cell: ({ row }) => (
          <div className="flex flex-col">
            <span className="font-medium text-text">
              {row.original.fullName || t("perGrader.unknown")}
            </span>
            {row.original.email && (
              <span className="text-caption text-text-muted">{row.original.email}</span>
            )}
          </div>
        ),
      },
      {
        id: "finalized",
        header: () => <span className="block text-end">{t("perGrader.finalized")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span className="block text-end font-semibold text-text tabular-nums">
            {format.number(row.original.finalized ?? 0)}
          </span>
        ),
      },
      {
        id: "median",
        header: () => <span className="block text-end">{t("perGrader.median")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span className="block text-end text-text tabular-nums">
            {formatDuration(row.original.durationMedianMinutes)}
          </span>
        ),
      },
      {
        id: "late",
        header: () => <span className="block text-end">{t("perGrader.late")}</span>,
        enableSorting: false,
        cell: ({ row }) => {
          const late = row.original.lateCount ?? 0;
          return (
            <div className="flex justify-end">
              {late > 0 ? (
                <StatusChip tone="warning">{format.number(late)}</StatusChip>
              ) : (
                <span className="text-text-muted tabular-nums">0</span>
              )}
            </div>
          );
        },
      },
      {
        id: "active",
        header: () => <span className="block text-end">{t("perGrader.active")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span className="block text-end text-text tabular-nums">
            {format.number(row.original.activeCount ?? 0)}
          </span>
        ),
      },
    ],
    [format, formatDuration, t],
  );

  const perGraderCards = useMemo<TableCards<GradingPerGraderStats>>(
    () => ({
      breakpoint: 560,
      render: (row) => (
        <ListCard
          title={row.fullName || t("perGrader.unknown")}
          caption={row.email}
          status={
            (row.lateCount ?? 0) > 0 ? (
              <StatusChip tone="warning">
                {t("perGrader.lateCount", { count: row.lateCount ?? 0 })}
              </StatusChip>
            ) : undefined
          }
          meta={[
            { label: t("perGrader.finalized"), value: format.number(row.finalized ?? 0) },
            { label: t("perGrader.median"), value: formatDuration(row.durationMedianMinutes) },
            { label: t("perGrader.active"), value: format.number(row.activeCount ?? 0) },
          ]}
        />
      ),
    }),
    [format, formatDuration, t],
  );

  return (
    <div className="flex flex-col gap-5">
      <Card padding="md">
        <div className="flex flex-wrap items-end gap-3">
          <FormField label={t("filters.from")} className="min-w-40 flex-1 sm:max-w-44">
            {(controlProps) => (
              <DateField
                {...controlProps}
                value={from}
                max={to || undefined}
                onChange={setFrom}
              />
            )}
          </FormField>

          <FormField label={t("filters.to")} className="min-w-40 flex-1 sm:max-w-44">
            {(controlProps) => (
              <DateField
                {...controlProps}
                value={to}
                min={from || undefined}
                onChange={setTo}
              />
            )}
          </FormField>

          <FormField label={t("filters.examKind")} className="min-w-44 flex-1 sm:max-w-52">
            {(controlProps) => (
              <Select
                {...controlProps}
                options={kindOptions}
                value={examKind ?? ALL}
                onValueChange={(value) => setExamKind(value === ALL ? null : value)}
              />
            )}
          </FormField>

          {canViewExams && (
            <FormField label={t("filters.exam")} className="min-w-52 flex-1 sm:max-w-64">
              {(controlProps) => (
                <ExamPicker
                  id={controlProps.id}
                  value={examId}
                  onChange={(exam) => setExamId(exam ? exam.id : null)}
                />
              )}
            </FormField>
          )}

          <FormField label={t("filters.grader")} className="min-w-52 flex-1 sm:max-w-64">
            {(controlProps) => (
              <GraderPicker
                id={controlProps.id}
                value={grader?.userId ?? null}
                selectedGrader={grader}
                onChange={setGrader}
                deps={api}
              />
            )}
          </FormField>

          {hasFilters && (
            <Button type="button" variant="link" size="sm" onClick={resetFilters}>
              {t("filters.clearAll")}
            </Button>
          )}
        </div>
      </Card>

      {statsQuery.isPending ? (
        <div role="status" aria-busy="true" aria-label={t("loading")} className="flex flex-col gap-4">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
            <Skeleton className="h-24" />
            <Skeleton className="h-24" />
            <Skeleton className="h-24" />
          </div>
          <Skeleton className="h-44" />
          <Skeleton className="h-64" />
        </div>
      ) : statsQuery.isError ? (
        <Card padding="md">
          <EmptyState
            icon={<TriangleAlert />}
            headingLevel={2}
            title={t("errorTitle")}
            description={resolveGradingErrorMessage(statsQuery.error, tErrors)}
            action={
              <Button type="button" variant="secondary" onClick={() => void statsQuery.refetch()}>
                {t("retry")}
              </Button>
            }
          />
        </Card>
      ) : !statsQuery.data || isStatsEmpty(statsQuery.data) ? (
        <Card padding="md">
          <EmptyState
            icon={<BarChart3 />}
            headingLevel={2}
            title={t("emptyTitle")}
            description={t("emptyDescription")}
            action={
              hasFilters ? (
                <Button type="button" variant="secondary" onClick={resetFilters}>
                  {t("filters.clearAll")}
                </Button>
              ) : undefined
            }
          />
        </Card>
      ) : (
        <div
          className={cn(
            "flex flex-col gap-5",
            statsQuery.isPlaceholderData && "opacity-70 transition-opacity",
          )}
        >
          <section className="flex flex-col gap-3" aria-label={t("backlog.title")}>
            <h2 className="text-h3 font-bold text-text">{t("backlog.title")}</h2>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
              <MetricTile
                label={t("backlog.waiting")}
                value={format.number(statsQuery.data.backlog.waiting ?? 0)}
              />
              <MetricTile
                label={t("backlog.inProgress")}
                value={format.number(statsQuery.data.backlog.inProgress ?? 0)}
              />
              <MetricTile
                label={t("backlog.overdue")}
                value={format.number(statsQuery.data.backlog.overdue ?? 0)}
                tone={(statsQuery.data.backlog.overdue ?? 0) > 0 ? "warning" : undefined}
              />
            </div>
          </section>

          <section className="flex flex-col gap-3" aria-label={t("period.title")}>
            <h2 className="text-h3 font-bold text-text">{t("period.title")}</h2>
            <div className="grid grid-cols-2 gap-3 lg:grid-cols-5">
              <MetricTile
                label={t("period.finalized")}
                value={format.number(statsQuery.data.finalized)}
              />
              <MetricTile
                label={t("period.regraded")}
                value={format.number(statsQuery.data.regraded)}
              />
              <MetricTile
                label={t("period.medianDuration")}
                value={formatDuration(statsQuery.data.durationMedianMinutes)}
              />
              <MetricTile
                label={t("period.p90Duration")}
                value={formatDuration(statsQuery.data.durationP90Minutes)}
              />
              <MetricTile
                label={t("period.onTimeRate")}
                value={formatRate(statsQuery.data.onTimeRate)}
              />
            </div>
          </section>

          <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
            <Card padding="md" className="flex flex-col gap-3">
              <h2 className="text-title font-semibold text-text">{t("ai.title")}</h2>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <MetricTile
                  label={t("ai.count")}
                  value={format.number(statsQuery.data.ai.count ?? 0)}
                />
                <MetricTile
                  label={t("ai.matchRate")}
                  value={formatRate(statsQuery.data.ai.matchRate)}
                />
                <MetricTile
                  label={t("ai.meanAbsDiff")}
                  value={
                    statsQuery.data.ai.meanAbsDiff != null
                      ? formatDisplayScore(format, statsQuery.data.ai.meanAbsDiff)
                      : "—"
                  }
                />
              </div>
            </Card>

            <Card padding="md" className="flex flex-col gap-3">
              <h2 className="text-title font-semibold text-text">{t("appeals.title")}</h2>
              <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
                <MetricTile
                  label={t("appeals.submitted")}
                  value={format.number(statsQuery.data.appeals.submitted ?? 0)}
                />
                <MetricTile
                  label={t("appeals.approved")}
                  value={format.number(statsQuery.data.appeals.approved ?? 0)}
                />
                <MetricTile
                  label={t("appeals.rejected")}
                  value={format.number(statsQuery.data.appeals.rejected ?? 0)}
                />
                <MetricTile
                  label={t("appeals.changed")}
                  value={format.number(statsQuery.data.appeals.changed ?? 0)}
                />
                <MetricTile
                  label={t("appeals.increased")}
                  value={format.number(statsQuery.data.appeals.increased ?? 0)}
                />
                <MetricTile
                  label={t("appeals.decreased")}
                  value={format.number(statsQuery.data.appeals.decreased ?? 0)}
                />
              </div>
            </Card>
          </div>

          <Card padding="none" className="overflow-hidden">
            <div className="border-b border-border px-4 py-3">
              <h2 className="text-title font-semibold text-text">{t("perGrader.title")}</h2>
            </div>
            <Table
              aria-label={t("perGrader.tableAriaLabel")}
              columns={perGraderColumns}
              data={statsQuery.data.perGrader}
              getRowId={(row) => `${row.email ?? ""}-${row.fullName ?? ""}`}
              cards={perGraderCards}
              empty={
                <EmptyState
                  icon={<BarChart3 />}
                  headingLevel={3}
                  title={t("perGrader.emptyTitle")}
                  description={t("perGrader.emptyDescription")}
                />
              }
            />
          </Card>
        </div>
      )}
    </div>
  );
}

function MetricTile({
  label,
  value,
  tone,
}: {
  label: string;
  value: string;
  tone?: "warning";
}) {
  return (
    <div
      className={cn(
        "rounded-lg border px-4 py-3",
        tone === "warning"
          ? "border-warning/40 bg-warning-bg"
          : "border-border bg-surface",
      )}
    >
      <p className="text-caption text-text-muted">{label}</p>
      <p
        className={cn(
          "mt-1 text-h3 font-bold tabular-nums",
          tone === "warning" ? "text-warning" : "text-text",
        )}
      >
        {value}
      </p>
    </div>
  );
}
