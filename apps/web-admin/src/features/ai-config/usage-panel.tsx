"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Button,
  Card,
  EmptyState,
  ListCard,
  StatusChip,
  Table,
  Tabs,
  TabsList,
  TabsTrigger,
} from "@thi360/ui";
import { BarChart3, TriangleAlert } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo } from "react";
import {
  formatAudioSecondsValue,
  summarizeUsageRows,
  USAGE_PERIODS,
  type UsagePeriod,
  type UsageRowData,
} from "./model";

export interface UsagePanelProps {
  period: UsagePeriod;
  onPeriodChange: (period: UsagePeriod) => void;
  rows: readonly UsageRowData[];
  loading: boolean;
  refreshing: boolean;
  error: boolean;
  onRetry: () => void;
}

function formatInt(value: number, locale: string): string {
  return new Intl.NumberFormat(locale === "en" ? "en-US" : "vi-VN").format(value);
}

export function UsagePanel({
  period,
  onPeriodChange,
  rows,
  loading,
  refreshing,
  error,
  onRetry,
}: UsagePanelProps) {
  const t = useTranslations("aiConfig");
  const locale = useLocale();
  const totals = useMemo(() => summarizeUsageRows(rows), [rows]);

  const columns = useMemo<ColumnDef<UsageRowData>[]>(
    () => [
      {
        id: "feature",
        header: t("usage.columns.feature"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="font-medium text-text">
            {t(`usage.features.${row.original.usageFeature}`)}
          </span>
        ),
      },
      {
        id: "model",
        header: t("usage.columns.model"),
        enableSorting: false,
        cell: ({ row }) => (
          <span className="font-mono text-caption text-text-secondary">
            {row.original.model || t("usage.notApplicable")}
          </span>
        ),
      },
      {
        id: "calls",
        header: () => <span className="block text-right">{t("usage.columns.calls")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span className="block text-right tabular-nums text-text">
            {formatInt(row.original.calls, locale)}
          </span>
        ),
      },
      {
        id: "inputTokens",
        header: () => <span className="block text-right">{t("usage.columns.inputTokens")}</span>,
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          if (item.inputTokens === null) {
            return (
              <span className="block text-right text-caption text-text-muted">
                {t("usage.unknownToken")}
              </span>
            );
          }
          return (
            <div className="text-right">
              <span className="tabular-nums text-text">{formatInt(item.inputTokens, locale)}</span>
              {item.unknownTokenCalls > 0 && (
                <span className="block text-caption text-text-muted">
                  {t("usage.unknownCallsNote", { count: item.unknownTokenCalls })}
                </span>
              )}
            </div>
          );
        },
      },
      {
        id: "outputTokens",
        header: () => <span className="block text-right">{t("usage.columns.outputTokens")}</span>,
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          if (item.outputTokens === null) {
            return (
              <span className="block text-right text-caption text-text-muted">
                {t("usage.unknownToken")}
              </span>
            );
          }
          return (
            <span className="block text-right tabular-nums text-text">
              {formatInt(item.outputTokens, locale)}
            </span>
          );
        },
      },
      {
        id: "audio",
        header: () => <span className="block text-right">{t("usage.columns.audio")}</span>,
        enableSorting: false,
        cell: ({ row }) => {
          const item = row.original;
          if (item.audioCalls <= 0) {
            return (
              <span className="block text-right text-text-muted">{t("usage.notApplicable")}</span>
            );
          }
          return (
            <div className="flex flex-col items-end gap-1">
              <span className="tabular-nums text-text">
                {t("usage.audioSeconds", {
                  seconds: formatAudioSecondsValue(item.audioSeconds, locale),
                })}
              </span>
              {item.audioUnreadableCalls > 0 && (
                <StatusChip tone="warning">
                  {item.audioUnreadableCalls > 1
                    ? t("usage.audioUnreadableCount", { count: item.audioUnreadableCalls })
                    : t("usage.audioUnreadableFlag")}
                </StatusChip>
              )}
            </div>
          );
        },
      },
    ],
    [locale, t],
  );

  const audioTileValue =
    totals.audioCalls > 0
      ? t("usage.audioSeconds", { seconds: formatAudioSecondsValue(totals.audioSeconds, locale) })
      : t("usage.notApplicable");

  return (
    <Card className="flex flex-col gap-5 p-5 sm:p-6">
      <div className="border-b border-border pb-4">
        <h2 className="text-h3 font-bold text-text">{t("sections.usage.label")}</h2>
        <p className="mt-1 text-body text-text-muted">{t("sections.usage.description")}</p>
      </div>

      <Tabs
        variant="content"
        value={period}
        onValueChange={(next) => {
          if (next !== period) onPeriodChange(next as UsagePeriod);
        }}
      >
        <TabsList aria-label={t("usage.periodTabsLabel")}>
          {USAGE_PERIODS.map((p) => (
            <TabsTrigger key={p} value={p}>
              {t(`usage.periods.${p}`)}
            </TabsTrigger>
          ))}
        </TabsList>
      </Tabs>

      {!error && (
        <div className="grid grid-cols-2 gap-3 md:grid-cols-4">
          <div className="rounded-lg border border-border bg-subtle/60 px-3.5 py-3">
            <p className="text-caption text-text-muted">{t("usage.tiles.calls")}</p>
            <p className="mt-1 text-h3 font-bold tabular-nums text-text">
              {formatInt(totals.calls, locale)}
            </p>
          </div>
          <div className="rounded-lg border border-border bg-subtle/60 px-3.5 py-3">
            <p className="text-caption text-text-muted">{t("usage.tiles.inputTokens")}</p>
            <p className="mt-1 text-h3 font-bold tabular-nums text-text">
              {formatInt(totals.inputTokens, locale)}
            </p>
          </div>
          <div className="rounded-lg border border-border bg-subtle/60 px-3.5 py-3">
            <p className="text-caption text-text-muted">{t("usage.tiles.outputTokens")}</p>
            <p className="mt-1 text-h3 font-bold tabular-nums text-text">
              {formatInt(totals.outputTokens, locale)}
            </p>
          </div>
          <div className="min-w-0 rounded-lg border border-border bg-subtle/60 px-3.5 py-3">
            <p className="text-caption text-text-muted">{t("usage.tiles.audio")}</p>
            <p className="mt-1 text-h3 font-bold tabular-nums text-text">{audioTileValue}</p>
            {totals.audioUnreadableCalls > 0 && (
              <div className="mt-1.5">
                <StatusChip
                  tone="warning"
                  className="h-auto max-w-full whitespace-normal py-0.5 leading-snug"
                >
                  {totals.audioUnreadableCalls > 1
                    ? t("usage.audioUnreadableCount", { count: totals.audioUnreadableCalls })
                    : t("usage.audioUnreadableFlag")}
                </StatusChip>
              </div>
            )}
          </div>
        </div>
      )}

      <Table
        columns={columns}
        data={[...rows]}
        getRowId={(row) => `${row.usageFeature}::${row.model}`}
        loading={loading}
        loadingRows={4}
        refreshing={refreshing}
        aria-label={t("usage.tableLabel")}
        error={
          error ? (
            <EmptyState
              icon={<TriangleAlert />}
              title={t("usage.errorTitle")}
              description={t("usage.errorDescription")}
              action={
                <Button type="button" variant="secondary" onClick={onRetry}>
                  {t("error.retry")}
                </Button>
              }
            />
          ) : undefined
        }
        empty={
          <EmptyState
            icon={<BarChart3 />}
            title={t("usage.emptyTitle")}
            description={t("usage.emptyDescription")}
          />
        }
        cards={{
          breakpoint: 640,
          render: (item) => (
            <ListCard
              title={t(`usage.features.${item.usageFeature}`)}
              caption={item.model || t("usage.notApplicable")}
              status={
                item.audioUnreadableCalls > 0 ? (
                  <StatusChip tone="warning">
                    {item.audioUnreadableCalls > 1
                      ? t("usage.audioUnreadableCount", { count: item.audioUnreadableCalls })
                      : t("usage.audioUnreadableFlag")}
                  </StatusChip>
                ) : undefined
              }
              meta={[
                {
                  label: t("usage.columns.calls"),
                  value: formatInt(item.calls, locale),
                },
                {
                  label: t("usage.columns.inputTokens"),
                  value:
                    item.inputTokens === null
                      ? t("usage.unknownToken")
                      : formatInt(item.inputTokens, locale),
                },
                {
                  label: t("usage.columns.outputTokens"),
                  value:
                    item.outputTokens === null
                      ? t("usage.unknownToken")
                      : formatInt(item.outputTokens, locale),
                },
                {
                  label: t("usage.columns.audio"),
                  value:
                    item.audioCalls > 0
                      ? t("usage.audioSeconds", {
                          seconds: formatAudioSecondsValue(item.audioSeconds, locale),
                        })
                      : t("usage.notApplicable"),
                },
              ]}
            >
              {item.inputTokens !== null && item.unknownTokenCalls > 0 && (
                <p className="text-caption text-text-muted">
                  {t("usage.unknownCallsNote", { count: item.unknownTokenCalls })}
                </p>
              )}
            </ListCard>
          ),
        }}
      />

      {!loading && !error && rows.length > 0 && (
        <div className="flex flex-wrap items-center justify-between gap-x-6 gap-y-2 rounded-lg border border-border bg-subtle/40 px-4 py-2.5 text-caption">
          <div className="font-semibold text-text">
            {t("usage.totalLabel")} · {t("usage.allModels")}
          </div>
          <div className="flex flex-wrap items-center gap-x-5 gap-y-1 tabular-nums text-text-secondary">
            <span>
              {t("usage.columns.calls")}: <strong className="text-text">{formatInt(totals.calls, locale)}</strong>
            </span>
            <span>
              {t("usage.columns.inputTokens")}:{" "}
              <strong className="text-text">{formatInt(totals.inputTokens, locale)}</strong>
            </span>
            <span>
              {t("usage.columns.outputTokens")}:{" "}
              <strong className="text-text">{formatInt(totals.outputTokens, locale)}</strong>
            </span>
            <span>
              {t("usage.columns.audio")}: <strong className="text-text">{audioTileValue}</strong>
            </span>
          </div>
        </div>
      )}
    </Card>
  );
}
