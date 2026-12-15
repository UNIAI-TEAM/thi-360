"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Button,
  Card,
  ConfirmDialog,
  DateField,
  EmptyState,
  FormField,
  IconButton,
  Input,
  notify,
  PageHeader,
  Select,
  Skeleton,
  StatusChip,
} from "@thi360/ui";
import {
  CalendarDays,
  Plus,
  RefreshCw,
  Save,
  Trash2,
  TriangleAlert,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { ForbiddenView } from "@/features/session/forbidden-view";
import { usePermissions, useSession } from "@/features/session/session-provider";
import {
  defaultSupportHolidaysApiDeps,
  SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH,
  SUPPORT_HOLIDAYS_QUERY_KEYS,
  SupportHolidaysApiError,
  type SupportHolidayCalendar,
  type SupportHolidaysApiDeps,
} from "./api";

const VIETNAM_TZ = "Asia/Ho_Chi_Minh";

type PendingLeave =
  | { kind: "switch-year"; targetYear: number }
  | { kind: "navigate"; href: string }
  | { kind: "reload" };

interface DraftState {
  year: number;
  version: number;
  source: string;
  holidays: string[];
  dirty: boolean;
}

function getCurrentVietnamYear(): number {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: VIETNAM_TZ,
    year: "numeric",
  }).formatToParts(new Date());
  const y = Number(parts.find((p) => p.type === "year")?.value);
  return Number.isFinite(y) && y >= 1970 ? y : new Date().getFullYear();
}

function formatDisplayDate(iso: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  if (!match) return iso;
  return `${match[3]}/${match[2]}/${match[1]}`;
}

function formatWeekday(iso: string, locale: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  if (!match) return "";
  const date = new Date(Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3])));
  return new Intl.DateTimeFormat(locale.toLowerCase().startsWith("en") ? "en-US" : "vi-VN", {
    weekday: "long",
    timeZone: "UTC",
  }).format(date);
}

function formatUpdatedAt(iso: string, locale: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return new Intl.DateTimeFormat(locale.toLowerCase().startsWith("en") ? "en-GB" : "vi-VN", {
    timeZone: VIETNAM_TZ,
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(date);
}

function sameStringList(a: readonly string[], b: readonly string[]): boolean {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i += 1) {
    if (a[i] !== b[i]) return false;
  }
  return true;
}

function computeDirty(
  server: SupportHolidayCalendar | undefined,
  source: string,
  holidays: readonly string[],
): boolean {
  if (!server) return false;
  const serverSource = server.source ?? "";
  if (source !== serverSource) return true;
  return !sameStringList(holidays, server.holidays);
}

export function SupportHolidaysSkeleton() {
  return (
    <div className="flex flex-col gap-4" role="status" aria-busy="true">
      <div className="flex flex-col gap-2">
        <Skeleton className="h-8 w-52" />
        <Skeleton className="h-4 w-96 max-w-full" />
      </div>
      <Card padding="md" className="flex flex-col gap-3">
        <Skeleton className="h-10 w-72 max-w-full" />
        <div className="flex flex-wrap gap-2">
          <Skeleton className="h-9 w-20" />
          <Skeleton className="h-9 w-20" />
          <Skeleton className="h-9 w-20" />
        </div>
      </Card>
      <Card padding="md" className="flex flex-col gap-4">
        <Skeleton className="h-6 w-48" />
        <Skeleton className="h-10 w-full max-w-md" />
        <Skeleton className="h-24 w-full" />
      </Card>
    </div>
  );
}

export interface SupportHolidaysViewProps {
  deps?: SupportHolidaysApiDeps;
  initialYear?: number;
}

export function SupportHolidaysView({
  deps = defaultSupportHolidaysApiDeps,
  initialYear,
}: SupportHolidaysViewProps) {
  const t = useTranslations("supportHolidays");
  const locale = useLocale();
  const router = useRouter();
  const queryClient = useQueryClient();
  const session = useSession();
  const { permissions } = usePermissions();

  const [selectedYear, setSelectedYear] = useState<number>(
    () => initialYear ?? getCurrentVietnamYear(),
  );
  const [draft, setDraft] = useState<DraftState | null>(null);
  const [pickerValue, setPickerValue] = useState("");
  const [pickerResetKey, setPickerResetKey] = useState(0);
  const [pickerError, setPickerError] = useState<string | null>(null);
  const [sourceError, setSourceError] = useState<string | null>(null);
  const [saveError, setSaveError] = useState<{ kind: "conflict" | "error"; message: string } | null>(
    null,
  );
  const [pendingLeave, setPendingLeave] = useState<PendingLeave | null>(null);
  const sourceInputRef = useRef<HTMLInputElement>(null);

  const isPlatformAdmin = session.status === "ready" && session.session.realm === "MASTER";
  const canManage =
    session.status === "ready" && (isPlatformAdmin || permissions.has("SUPPORT.MANAGE"));
  const canView =
    session.status === "ready" && (canManage || permissions.has("SUPPORT.VIEW"));

  const overviewQuery = useQuery({
    queryKey: SUPPORT_HOLIDAYS_QUERY_KEYS.overview(),
    queryFn: () => deps.getOverview(),
    enabled: canView,
    retry: false,
  });

  const yearQuery = useQuery({
    queryKey: SUPPORT_HOLIDAYS_QUERY_KEYS.year(selectedYear),
    queryFn: () => deps.getYear(selectedYear),
    enabled: canView,
    retry: false,
  });

  const serverData = yearQuery.data;

  // Synchronize draft when server data arrives for a new year or when there are no unsaved edits.
  const effectiveSource =
    draft && draft.year === selectedYear ? draft.source : (serverData?.source ?? "");
  const effectiveHolidays = useMemo(
    () => (draft && draft.year === selectedYear ? draft.holidays : (serverData?.holidays ?? [])),
    [draft, selectedYear, serverData?.holidays],
  );
  const effectiveVersion =
    draft && draft.year === selectedYear ? draft.version : (serverData?.version ?? 0);
  const isDirty = Boolean(draft && draft.year === selectedYear && draft.dirty);

  const updateDraft = useCallback(
    (nextSource: string, nextHolidays: string[]) => {
      const sorted = [...nextHolidays].sort();
      setDraft({
        year: selectedYear,
        version: effectiveVersion,
        source: nextSource,
        holidays: sorted,
        dirty: computeDirty(serverData, nextSource, sorted),
      });
    },
    [effectiveVersion, selectedYear, serverData],
  );

  const resetLocalStateForYear = useCallback(() => {
    setDraft(null);
    setPickerValue("");
    setPickerResetKey((k) => k + 1);
    setPickerError(null);
    setSourceError(null);
    setSaveError(null);
  }, []);

  const saveMutation = useMutation({
    mutationFn: (payload: { year: number; source: string; holidays: string[]; version: number }) =>
      deps.saveYear(payload.year, {
        source: payload.source,
        holidays: payload.holidays,
        version: payload.version,
      }),
    onSuccess: (saved) => {
      queryClient.setQueryData(SUPPORT_HOLIDAYS_QUERY_KEYS.year(saved.year), saved);
      void queryClient.invalidateQueries({ queryKey: SUPPORT_HOLIDAYS_QUERY_KEYS.overview() });
      setDraft(null);
      setSaveError(null);
      setSourceError(null);
      setPickerError(null);
      notify.success(t("toast.saved", { year: saved.year }));
    },
    onError: (err) => {
      if (err instanceof SupportHolidaysApiError) {
        if (err.httpStatus === 409 && err.code === "VERSION_CONFLICT") {
          setSaveError({
            kind: "conflict",
            message: t("errors.versionConflict", { year: selectedYear }),
          });
          return;
        }
        if (err.httpStatus === 403) {
          setSaveError({ kind: "error", message: t("errors.forbidden") });
          return;
        }
        if (err.httpStatus === 400) {
          const srcField = err.fieldErrors.find((f) => f.field === "source");
          const holField = err.fieldErrors.find((f) => f.field === "holidays");
          if (srcField) {
            setSourceError(
              srcField.code === "SIZE"
                ? t("source.tooLong", { max: SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH })
                : t("source.required"),
            );
            sourceInputRef.current?.focus();
          }
          if (holField) {
            setPickerError(
              holField.code === "OUT_OF_YEAR"
                ? t("picker.outOfYear", { year: selectedYear })
                : t("errors.validation"),
            );
          }
          setSaveError({ kind: "error", message: t("errors.validation") });
          return;
        }
      }
      setSaveError({ kind: "error", message: t("errors.generic") });
    },
  });

  // Protect unsaved changes on browser close / refresh and in-app anchor clicks.
  useEffect(() => {
    if (!isDirty) return;
    const handleBeforeUnload = (event: BeforeUnloadEvent) => {
      event.preventDefault();
    };
    const handleDocumentClick = (event: MouseEvent) => {
      if (
        event.defaultPrevented ||
        event.button !== 0 ||
        event.metaKey ||
        event.ctrlKey ||
        event.shiftKey ||
        event.altKey
      ) {
        return;
      }
      const target = event.target instanceof Element ? event.target.closest("a[href]") : null;
      if (!(target instanceof HTMLAnchorElement)) return;
      if (target.target && target.target !== "_self") return;
      const href = target.getAttribute("href");
      if (!href || href.startsWith("#")) return;
      if (href === "/support/holidays") return;
      event.preventDefault();
      event.stopPropagation();
      setPendingLeave({ kind: "navigate", href });
    };
    window.addEventListener("beforeunload", handleBeforeUnload);
    document.addEventListener("click", handleDocumentClick, true);
    return () => {
      window.removeEventListener("beforeunload", handleBeforeUnload);
      document.removeEventListener("click", handleDocumentClick, true);
    };
  }, [isDirty]);

  const currentYear = overviewQuery.data?.currentYear ?? getCurrentVietnamYear();
  const nextYear = overviewQuery.data?.nextYear ?? currentYear + 1;
  const configuredYearsSet = useMemo(
    () => new Set((overviewQuery.data?.years ?? []).map((item) => item.year)),
    [overviewQuery.data?.years],
  );

  const yearOptions = useMemo(() => {
    const years = new Set<number>();
    for (let y = currentYear - 2; y <= currentYear + 5; y += 1) {
      years.add(y);
    }
    years.add(selectedYear);
    for (const item of overviewQuery.data?.years ?? []) {
      years.add(item.year);
    }
    return Array.from(years)
      .sort((a, b) => b - a)
      .map((y) => ({
        value: String(y),
        label: String(y),
      }));
  }, [currentYear, overviewQuery.data?.years, selectedYear]);

  const quickYears = useMemo(() => {
    const base = [currentYear - 1, currentYear, nextYear, nextYear + 1];
    const set = new Set<number>(base);
    if (!set.has(selectedYear)) set.add(selectedYear);
    return Array.from(set).sort((a, b) => a - b);
  }, [currentYear, nextYear, selectedYear]);

  const requestYearChange = (targetYear: number) => {
    if (targetYear === selectedYear) return;
    if (isDirty) {
      setPendingLeave({ kind: "switch-year", targetYear });
      return;
    }
    setSelectedYear(targetYear);
    resetLocalStateForYear();
  };

  const handleConfirmPendingLeave = () => {
    if (!pendingLeave) return;
    const action = pendingLeave;
    setPendingLeave(null);
    if (action.kind === "switch-year") {
      setSelectedYear(action.targetYear);
      resetLocalStateForYear();
    } else if (action.kind === "reload") {
      resetLocalStateForYear();
      void yearQuery.refetch();
      void overviewQuery.refetch();
    } else if (action.kind === "navigate") {
      resetLocalStateForYear();
      router.push(action.href);
    }
  };

  const handleAddHoliday = () => {
    if (!canManage) return;
    const iso = pickerValue.trim();
    if (!/^\d{4}-\d{2}-\d{2}$/.test(iso)) {
      setPickerError(t("picker.required"));
      return;
    }
    const isoYear = Number(iso.slice(0, 4));
    if (isoYear !== selectedYear) {
      setPickerError(t("picker.outOfYear", { year: selectedYear }));
      return;
    }
    if (effectiveHolidays.includes(iso)) {
      setPickerError(t("picker.duplicate", { date: formatDisplayDate(iso) }));
      return;
    }
    setPickerError(null);
    setSaveError((prev) => (prev?.kind === "conflict" ? prev : null));
    updateDraft(effectiveSource, [...effectiveHolidays, iso]);
    setPickerValue("");
    setPickerResetKey((k) => k + 1);
  };

  const handleRemoveHoliday = (iso: string) => {
    if (!canManage) return;
    setPickerError(null);
    updateDraft(
      effectiveSource,
      effectiveHolidays.filter((item) => item !== iso),
    );
  };

  const handleSave = () => {
    if (!canManage || !serverData) return;
    const trimmedSource = effectiveSource.trim();
    if (!trimmedSource) {
      setSourceError(t("source.required"));
      sourceInputRef.current?.focus();
      return;
    }
    if (trimmedSource.length > SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH) {
      setSourceError(t("source.tooLong", { max: SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH }));
      sourceInputRef.current?.focus();
      return;
    }
    setSourceError(null);
    setSaveError(null);
    saveMutation.mutate({
      year: selectedYear,
      source: trimmedSource,
      holidays: effectiveHolidays,
      version: effectiveVersion,
    });
  };

  const handleDiscard = () => {
    resetLocalStateForYear();
  };

  const handleReloadLatest = () => {
    if (isDirty) {
      setPendingLeave({ kind: "reload" });
      return;
    }
    resetLocalStateForYear();
    void yearQuery.refetch();
    void overviewQuery.refetch();
  };

  if (session.status === "loading") {
    return <SupportHolidaysSkeleton />;
  }

  if (session.status === "error") {
    return (
      <Card padding="md">
        <EmptyState
          icon={<TriangleAlert />}
          title={t("errors.loadTitle")}
          description={t("errors.loadDescription")}
          action={
            <Button variant="secondary" onClick={session.retry}>
              {t("actions.retry")}
            </Button>
          }
        />
      </Card>
    );
  }

  if (session.status === "ready" && !canView) {
    return <ForbiddenView />;
  }

  const missingCurrent = overviewQuery.data ? !overviewQuery.data.currentYearConfigured : false;
  const missingNext = overviewQuery.data ? !overviewQuery.data.nextYearConfigured : false;
  const showCoverageWarning = missingCurrent || missingNext;

  const warningText =
    missingCurrent && missingNext
      ? t("warning.bothMissing", { currentYear, nextYear })
      : missingCurrent
        ? t("warning.currentMissing", { year: currentYear })
        : t("warning.nextMissing", { year: nextYear });

  const leaveDialogConfig = pendingLeave
    ? pendingLeave.kind === "switch-year"
      ? {
          title: t("unsavedDialog.switchTitle"),
          description: t("unsavedDialog.switchDescription", {
            currentYear: selectedYear,
            targetYear: pendingLeave.targetYear,
          }),
          confirmLabel: t("unsavedDialog.switchConfirm", { targetYear: pendingLeave.targetYear }),
        }
      : pendingLeave.kind === "reload"
        ? {
            title: t("unsavedDialog.reloadTitle"),
            description: t("unsavedDialog.reloadDescription", { currentYear: selectedYear }),
            confirmLabel: t("unsavedDialog.reloadConfirm"),
          }
        : {
            title: t("unsavedDialog.leaveTitle"),
            description: t("unsavedDialog.leaveDescription", { currentYear: selectedYear }),
            confirmLabel: t("unsavedDialog.leaveConfirm"),
          }
    : null;

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <PageHeader title={t("title")} description={t("description")} />

      {showCoverageWarning ? (
        <div
          role="alert"
          className="flex flex-col gap-3 rounded-xl border border-warning bg-warning-bg p-4 text-body text-warning sm:flex-row sm:items-center sm:justify-between"
        >
          <div className="flex items-start gap-3">
            <TriangleAlert className="mt-0.5 size-5 shrink-0" aria-hidden />
            <div className="flex flex-col gap-1">
              <p className="font-semibold">{t("warning.title")}</p>
              <p className="text-caption sm:text-body">{warningText}</p>
            </div>
          </div>
          <div className="flex shrink-0 flex-wrap gap-2">
            {missingCurrent && selectedYear !== currentYear ? (
              <Button
                variant="secondary"
                size="sm"
                onClick={() => requestYearChange(currentYear)}
              >
                {t("warning.openYear", { year: currentYear })}
              </Button>
            ) : null}
            {missingNext && selectedYear !== nextYear ? (
              <Button variant="secondary" size="sm" onClick={() => requestYearChange(nextYear)}>
                {t("warning.openYear", { year: nextYear })}
              </Button>
            ) : null}
          </div>
        </div>
      ) : null}

      {!canManage ? (
        <div className="rounded-xl border border-border bg-subtle px-4 py-3 text-caption text-text-secondary">
          {t("readOnlyNotice")}
        </div>
      ) : null}

      <Card padding="md" className="flex flex-col gap-4">
        <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
          <div className="flex flex-wrap items-end gap-3">
            <FormField label={t("yearLabel")} className="w-36">
              {(field) => (
                <Select
                  id={field.id}
                  aria-label={t("yearLabel")}
                  value={String(selectedYear)}
                  options={yearOptions}
                  searchable={false}
                  onValueChange={(value) => {
                    const next = Number(value);
                    if (Number.isFinite(next)) requestYearChange(next);
                  }}
                />
              )}
            </FormField>

            <div className="flex flex-wrap items-center gap-2" role="group" aria-label={t("yearQuickLabel")}>
              {quickYears.map((y) => {
                const active = y === selectedYear;
                const isConfigured = configuredYearsSet.has(y);
                return (
                  <Button
                    key={y}
                    type="button"
                    size="sm"
                    variant={active ? "primary" : "secondary"}
                    aria-pressed={active}
                    onClick={() => requestYearChange(y)}
                    className="tabular-nums"
                  >
                    <span>{y}</span>
                    {!isConfigured && (y === currentYear || y === nextYear) ? (
                      <span
                        aria-hidden
                        className="inline-block size-1.5 rounded-full bg-warning"
                      />
                    ) : null}
                  </Button>
                );
              })}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {serverData ? (
              <StatusChip tone={serverData.configured ? "success" : "warning"}>
                {serverData.configured ? t("status.configured") : t("status.unconfigured")}
              </StatusChip>
            ) : null}
            {isDirty ? <StatusChip tone="info">{t("status.dirty")}</StatusChip> : null}
          </div>
        </div>
      </Card>

      {yearQuery.isLoading ? (
        <Card padding="md" className="flex flex-col gap-4" role="status" aria-busy="true">
          <Skeleton className="h-6 w-56" />
          <Skeleton className="h-10 w-full max-w-md" />
          <Skeleton className="h-10 w-full max-w-sm" />
          <Skeleton className="h-24 w-full" />
        </Card>
      ) : yearQuery.isError || overviewQuery.isError ? (
        <Card padding="md">
          <EmptyState
            icon={<TriangleAlert />}
            title={t("errors.loadTitle")}
            description={t("errors.loadDescription")}
            action={
              <Button
                variant="secondary"
                onClick={() => {
                  void overviewQuery.refetch();
                  void yearQuery.refetch();
                }}
              >
                {t("actions.retry")}
              </Button>
            }
          />
        </Card>
      ) : serverData ? (
        <Card padding="md" className="flex flex-col gap-5">
          {!serverData.configured ? (
            <div className="rounded-xl border border-info bg-info-bg px-4 py-3 text-caption text-info sm:text-body">
              {canManage
                ? t("unconfiguredBanner", { year: selectedYear })
                : t("unconfiguredReadOnly", { year: selectedYear })}
            </div>
          ) : null}

          {saveError ? (
            <div
              role="alert"
              className="flex flex-col gap-3 rounded-xl border border-danger bg-danger-bg p-4 text-caption text-danger sm:flex-row sm:items-center sm:justify-between sm:text-body"
            >
              <span>{saveError.message}</span>
              {saveError.kind === "conflict" ? (
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  onClick={handleReloadLatest}
                  className="shrink-0"
                >
                  <RefreshCw className="size-4" aria-hidden />
                  <span>{t("actions.reload")}</span>
                </Button>
              ) : null}
            </div>
          ) : null}

          <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
            <FormField
              label={t("source.label")}
              required={canManage}
              hint={
                canManage
                  ? t("source.hint", { max: SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH })
                  : undefined
              }
              error={sourceError ?? undefined}
            >
              {(field) =>
                canManage ? (
                  <Input
                    {...field}
                    ref={sourceInputRef}
                    value={effectiveSource}
                    maxLength={SUPPORT_HOLIDAY_SOURCE_MAX_LENGTH}
                    placeholder={t("source.placeholder")}
                    disabled={saveMutation.isPending}
                    onChange={(event) => {
                      setSourceError(null);
                      setSaveError((prev) => (prev?.kind === "conflict" ? prev : null));
                      updateDraft(event.target.value, effectiveHolidays);
                    }}
                  />
                ) : (
                  <p className="rounded-lg border border-border bg-subtle px-3 py-2 text-body text-text">
                    {serverData.source || t("source.emptyReadOnly")}
                  </p>
                )
              }
            </FormField>

            {canManage ? (
              <div className="flex flex-col gap-1.5">
                <FormField label={t("picker.label")} error={pickerError ?? undefined}>
                  {(field) => (
                    <div className="flex flex-col gap-2 sm:flex-row sm:items-start">
                      <DateField
                        id={field.id}
                        aria-describedby={field["aria-describedby"]}
                        aria-invalid={field["aria-invalid"]}
                        value={pickerValue}
                        min={`${selectedYear}-01-01`}
                        max={`${selectedYear}-12-31`}
                        placeholder={t("picker.placeholder")}
                        disabled={saveMutation.isPending}
                        resetKey={pickerResetKey}
                        className="min-w-0 flex-1"
                        onChange={(iso) => {
                          setPickerValue(iso);
                          setPickerError(null);
                        }}
                      />
                      <Button
                        type="button"
                        variant="secondary"
                        disabled={saveMutation.isPending}
                        onClick={handleAddHoliday}
                        className="shrink-0"
                      >
                        <Plus aria-hidden />
                        <span>{t("picker.addButton")}</span>
                      </Button>
                    </div>
                  )}
                </FormField>
              </div>
            ) : null}
          </div>

          <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-2">
              <h2 className="text-title font-semibold text-text">
                {t("list.heading", { year: selectedYear })}
              </h2>
              <span className="text-caption font-medium text-text-muted tabular-nums">
                {t("list.count", { count: effectiveHolidays.length })}
              </span>
            </div>

            {effectiveHolidays.length === 0 ? (
              <EmptyState
                icon={<CalendarDays />}
                title={t("list.emptyTitle")}
                description={
                  canManage
                    ? t("list.emptyDescription", { year: selectedYear })
                    : t("list.emptyReadOnlyDescription", { year: selectedYear })
                }
              />
            ) : (
              <div className="overflow-x-auto rounded-xl border border-border">
                <table className="w-full border-collapse text-left text-body">
                  <thead>
                    <tr className="border-b border-border bg-subtle text-caption font-semibold text-text-muted">
                      <th scope="col" className="px-4 py-2.5">
                        {t("list.tableDate")}
                      </th>
                      <th scope="col" className="px-4 py-2.5">
                        {t("list.tableWeekday")}
                      </th>
                      {canManage ? (
                        <th scope="col" className="px-4 py-2.5 text-right">
                          {t("list.tableAction")}
                        </th>
                      ) : null}
                    </tr>
                  </thead>
                  <tbody>
                    {effectiveHolidays.map((iso) => {
                      const displayDate = formatDisplayDate(iso);
                      const weekday = formatWeekday(iso, locale);
                      return (
                        <tr
                          key={iso}
                          className="border-b border-border last:border-b-0 hover:bg-subtle/60"
                        >
                          <td className="px-4 py-2.5 font-medium text-text tabular-nums">
                            {displayDate}
                          </td>
                          <td className="px-4 py-2.5 text-text-secondary">{weekday}</td>
                          {canManage ? (
                            <td className="px-4 py-1.5 text-right">
                              <IconButton
                                type="button"
                                size="md"
                                tone="danger"
                                aria-label={t("list.removeButton", { date: displayDate })}
                                icon={<Trash2 />}
                                disabled={saveMutation.isPending}
                                onClick={() => handleRemoveHoliday(iso)}
                              />
                            </td>
                          ) : null}
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </div>

          {serverData.configured ? (
            <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-caption text-text-muted tabular-nums">
              <span>{t("meta.version", { version: serverData.version })}</span>
              {serverData.updatedAt ? (
                <>
                  <span aria-hidden>·</span>
                  <span>
                    {t("meta.updatedAt", { time: formatUpdatedAt(serverData.updatedAt, locale) })}
                    {serverData.updatedByName
                      ? ` ${t("meta.updatedBy", { actor: serverData.updatedByName })}`
                      : ""}
                  </span>
                </>
              ) : null}
            </div>
          ) : null}

          <div className="flex flex-col gap-3 border-t border-border pt-4 sm:flex-row sm:items-center sm:justify-between">
            <p className="text-caption text-text-muted">{t("meta.footnote")}</p>
            {canManage ? (
              <div className="flex shrink-0 flex-wrap items-center gap-2">
                {isDirty ? (
                  <Button
                    type="button"
                    variant="secondary"
                    disabled={saveMutation.isPending}
                    onClick={handleDiscard}
                  >
                    {t("actions.discard")}
                  </Button>
                ) : null}
                <Button
                  type="button"
                  variant="primary"
                  loading={saveMutation.isPending}
                  onClick={handleSave}
                >
                  <Save aria-hidden />
                  <span>{t("actions.save", { year: selectedYear })}</span>
                </Button>
              </div>
            ) : null}
          </div>
        </Card>
      ) : null}

      {overviewQuery.data && overviewQuery.data.years.length > 0 ? (
        <Card padding="md" className="flex flex-col gap-3">
          <h2 className="text-title font-semibold text-text">{t("configuredYears.heading")}</h2>
          <div className="flex flex-wrap gap-2">
            {overviewQuery.data.years.map((item) => (
              <button
                key={item.year}
                type="button"
                onClick={() => requestYearChange(item.year)}
                className="flex items-center gap-2 rounded-lg border border-border bg-surface px-3 py-2 text-left text-caption transition-colors hover:bg-subtle"
              >
                <span className="font-semibold text-text tabular-nums">{item.year}</span>
                <span className="text-text-muted">·</span>
                <span className="text-text-secondary tabular-nums">
                  {t("configuredYears.daysCount", { count: item.holidayCount })}
                </span>
                <span className="text-text-muted">·</span>
                <span className="max-w-44 truncate text-text-muted">{item.source}</span>
              </button>
            ))}
          </div>
        </Card>
      ) : null}

      {leaveDialogConfig ? (
        <ConfirmDialog
          open={pendingLeave !== null}
          onOpenChange={(next) => {
            if (!next) setPendingLeave(null);
          }}
          title={leaveDialogConfig.title}
          description={leaveDialogConfig.description}
          confirmLabel={leaveDialogConfig.confirmLabel}
          cancelLabel={t("unsavedDialog.stay")}
          tone="danger"
          onConfirm={handleConfirmPendingLeave}
        />
      ) : null}
    </div>
  );
}
