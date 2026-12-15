"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Badge,
  Button,
  Card,
  Checkbox,
  cn,
  EmptyState,
  focusRing,
  formatDateTime,
  FormField,
  Input,
  Label,
  ListCard,
  ListCardTag,
  ListCardTitleLink,
  LiveStatus,
  PageHeader,
  Pagination,
  Select,
  StatusChip,
  Table,
  type TableCards,
} from "@thi360/ui";
import { FileText, Plus, Search, TriangleAlert } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import Link from "next/link";
import { Fragment, useCallback, useId, useMemo, useRef, useState } from "react";
import { StatusFilterTabs } from "@/components/list-filter/status-filter-tabs";
import { useContentReference, useReferenceLookup } from "@/features/content/queries";
import { usePermissions } from "@/features/session/session-provider";
import { useDebouncedSearch, useListUrlState } from "@/lib/list-url-state";
import {
  FILTER_FORM,
  FILTER_SEARCH,
  FILTER_SELECT,
  FILTER_TOGGLES,
} from "@/features/users/components/list-filters";
import { formatExamChoiceLines } from "../api-mapping";
import { examTabHref } from "../editor-tabs";
import { useExamList } from "../queries";
import { EXAM_CHECK_TONE, EXAM_STATUS_TONE } from "../status";
import {
  EXAM_KINDS,
  type ExamCheckStatus,
  type ExamScope,
  type ExamKind,
  type ExamStatus,
  type ExamSummary,
  type ListExamsQuery,
} from "../types";
import { useKindLabel, usePartNames } from "./create-exam-fields";
import { ExamListRowActions } from "./exam-list-actions";

const ALL = "ALL";
const DEFAULT_PAGE_SIZE = 20;
const PAGE_SIZE_OPTIONS = [10, 20, 50];
const SCOPES: ExamScope[] = ["FULL", "PART", "SUBJECT"];
const STATUSES: ExamStatus[] = ["DRAFT", "PUBLISHED", "DISCONTINUED"];
const CHECK_STATUSES: ExamCheckStatus[] = ["UNCHECKED", "VALID", "INVALID", "NEEDS_RECHECK"];
const EXAM_FILTER_PARAMS = [
  "q",
  "kind",
  "subject",
  "scope",
  "status",
  "checkStatus",
  "unpublishedOnly",
  "page",
  "size",
] as const;

interface ExamListFilters {
  q: string;
  kind: ExamKind | typeof ALL;
  subject: string;
  scope: ExamScope | typeof ALL;
  status: ExamStatus | typeof ALL;
  checkStatus: ExamCheckStatus | typeof ALL;
  unpublishedOnly: boolean;
  page: number;
  size: number;
}

const DEFAULT_EXAM_FILTERS: ExamListFilters = {
  q: "",
  kind: ALL,
  subject: ALL,
  scope: ALL,
  status: ALL,
  checkStatus: ALL,
  unpublishedOnly: false,
  page: 1,
  size: DEFAULT_PAGE_SIZE,
};

function parseExamFilters(search: string): ExamListFilters {
  const params = new URLSearchParams(search);
  const rawKind = params.get("kind")?.trim();
  const kind = rawKind ? (rawKind as ExamKind) : ALL;
  const subject = params.get("subject")?.trim() || ALL;
  const rawScope = params.get("scope");
  const scope: ExamScope | typeof ALL =
    rawScope && (SCOPES as readonly string[]).includes(rawScope) ? (rawScope as ExamScope) : ALL;
  const rawStatus = params.get("status");
  const status: ExamStatus | typeof ALL =
    rawStatus && (STATUSES as readonly string[]).includes(rawStatus) ? (rawStatus as ExamStatus) : ALL;
  const rawCheck = params.get("checkStatus");
  const checkStatus: ExamCheckStatus | typeof ALL =
    rawCheck && (CHECK_STATUSES as readonly string[]).includes(rawCheck)
      ? (rawCheck as ExamCheckStatus)
      : ALL;
  const unpublishedOnly =
    params.get("unpublishedOnly") === "1" || params.get("unpublishedOnly") === "true";
  const page = Number.parseInt(params.get("page") ?? "", 10);
  const size = Number.parseInt(params.get("size") ?? "", 10);

  return {
    q: params.get("q")?.trim() ?? "",
    kind,
    subject,
    scope,
    status,
    checkStatus,
    unpublishedOnly,
    page: Number.isFinite(page) && page > 0 ? page : 1,
    size: PAGE_SIZE_OPTIONS.includes(size) ? size : DEFAULT_PAGE_SIZE,
  };
}

function serializeExamFilters(filters: ExamListFilters, baseSearch = ""): string {
  const params = new URLSearchParams(baseSearch);
  for (const key of EXAM_FILTER_PARAMS) params.delete(key);
  if (filters.q.trim()) params.set("q", filters.q.trim());
  if (filters.kind !== ALL) params.set("kind", filters.kind);
  if (filters.subject !== ALL) params.set("subject", filters.subject);
  if (filters.scope !== ALL) params.set("scope", filters.scope);
  if (filters.status !== ALL) params.set("status", filters.status);
  if (filters.checkStatus !== ALL) params.set("checkStatus", filters.checkStatus);
  if (filters.unpublishedOnly) params.set("unpublishedOnly", "1");
  if (filters.page > 1) params.set("page", String(filters.page));
  if (filters.size !== DEFAULT_PAGE_SIZE) params.set("size", String(filters.size));
  return params.toString();
}

function applyExamFiltersPatch(
  current: ExamListFilters,
  patch: Partial<ExamListFilters>,
): ExamListFilters {
  const next = { ...current, ...patch };
  if (patch.page === undefined) next.page = 1;
  return next;
}

/**
 * Ẩn cột ưu tiên thấp theo bề rộng khung chứa bảng (DESIGN.md 5.9) và thu gọn đệm ngang ô (`px-3`)
 * để 10 cột vừa khung ở 1920px (cả khi mở rộng menu), các cột còn lại vừa khung ở ≥1440px không phải cuộn ngang;
 * màn hẹp hơn thì cuộn ngang trong khung `Table`, dưới 640px chuyển sang `ListCard`.
 */
const DROP_LOW_PRIORITY_COLUMNS = [
  "@container",
  "[&_:is(th,td:not([colspan]))]:px-3",
  "[&_:is(th,td:not([colspan])):first-child]:ps-4",
  "[&_:is(th,td:not([colspan])):last-child]:pe-4",
  "@max-[94rem]:[&_:is(th,td):has([data-col=updated])]:hidden",
  "@max-[84rem]:[&_:is(th,td):has([data-col=format])]:hidden",
  "@max-[78rem]:[&_:is(th,td):has([data-col=choice])]:hidden",
  "@max-[70rem]:[&_:is(th,td):has([data-col=kind])]:hidden",
].join(" ");

/** Chèn điểm ngắt dòng sau `_` (trình duyệt đã tự ngắt sau `-`), tránh gãy giữa chữ với mã dài. */
function BreakableCode({ code }: { code: string }) {
  if (!code.includes("_")) return code;
  const parts = code.split("_");
  return (
    <>
      {parts.map((part, index) => (
        <Fragment key={index}>
          {part}
          {index < parts.length - 1 && (
            <>
              _
              <wbr />
            </>
          )}
        </Fragment>
      ))}
    </>
  );
}

const CREATE_EXAM_HREF = "/exams/new";

export function ExamListView() {
  const locale = useLocale();
  const t = useTranslations("exams");
  const common = useTranslations("common");
  const permissions = usePermissions();
  const canModify = !permissions.isLoading && permissions.can("EXAM.MODIFY");
  const unpublishedId = useId();
  const referenceQuery = useContentReference();
  const lookup = useReferenceLookup(referenceQuery.data);
  const kindLabel = useKindLabel();
  const { partNameFor } = usePartNames();
  const kindCodes = useMemo(
    () => referenceQuery.data?.examKinds.map((kind) => kind.code) ?? [...EXAM_KINDS],
    [referenceQuery.data],
  );

  const {
    state: filters,
    update: updateFilters,
    replace: replaceFilters,
  } = useListUrlState<ExamListFilters>({
    listPath: "/exams",
    parse: parseExamFilters,
    serialize: serializeExamFilters,
    applyPatch: applyExamFiltersPatch,
  });

  const {
    q: search,
    kind,
    subject,
    scope: examScope,
    status,
    checkStatus,
    unpublishedOnly,
    page,
    size: pageSize,
  } = filters;

  const commitSearch = useCallback((q: string) => updateFilters({ q }), [updateFilters]);
  const searchField = useDebouncedSearch(search, commitSearch);

  const [liveMessage, setLiveMessage] = useState("");
  const searchInputRef = useRef<HTMLInputElement>(null);
  const focusSearchAfterDelete = useCallback(() => {
    searchInputRef.current?.focus();
  }, []);

  const query = useMemo<ListExamsQuery>(
    () => ({
      ...(search ? { q: search } : {}),
      ...(kind !== ALL ? { kind } : {}),
      ...(subject !== ALL ? { subjectCode: subject } : {}),
      ...(examScope !== ALL ? { scope: examScope } : {}),
      ...(status !== ALL ? { status } : {}),
      ...(checkStatus !== ALL ? { checkStatus } : {}),
      ...(unpublishedOnly ? { hasUnpublishedChanges: true } : {}),
      page: page - 1,
      size: pageSize,
    }),
    [search, kind, subject, examScope, status, checkStatus, unpublishedOnly, page, pageSize],
  );
  const examsQuery = useExamList(query);

  const hasActiveFilters = Boolean(
    search ||
      kind !== ALL ||
      subject !== ALL ||
      examScope !== ALL ||
      status !== ALL ||
      checkStatus !== ALL ||
      unpublishedOnly,
  );

  function resetFilters() {
    searchField.reset();
    replaceFilters({ ...DEFAULT_EXAM_FILTERS, size: pageSize });
  }

  const option = (value: string, label: string) => ({ value, label });
  const allOption = option(ALL, t("list.filters.all"));

  const { structureText, updatedText, choiceLines } = useMemo(
    () => ({
      structureText: (exam: ExamSummary) => {
        const key =
          exam.durationMinutes <= 0
            ? "list.structureValueNoDuration"
            : exam.timing === "SHARED"
              ? "list.structureValueShared"
              : "list.structureValue";
        return t(key, { questions: exam.totalQuestions, minutes: exam.durationMinutes });
      },
      updatedText: (exam: ExamSummary) => formatDateTime(exam.updatedAt),
      choiceLines: (exam: ExamSummary): string[] =>
        formatExamChoiceLines(exam, {
          locale,
          subjectName: lookup.subject,
          partName: partNameFor(exam.kind),
          knownOptionName: (code) => (t.has(`list.choice.known.${code}`) ? t(`list.choice.known.${code}`) : null),
          elective: (options) => t("list.choice.elective", { options }),
          partElective: (order, options) => t("list.choice.partElective", { order, options }),
          combinations: (count) => t("list.choice.combinations", { count }),
          namedCombinations: (name, combinations) => t("list.choice.namedCombinations", { name, combinations }),
          branches: (count) => t("list.choice.branches", { count }),
          subjectChoiceFallback: (count) => t("list.choice.subjectChoiceFallback", { count }),
        }),
    }),
    [locale, t, partNameFor, lookup],
  );

  const columns = useMemo<ColumnDef<ExamSummary>[]>(
    () => [
      {
        id: "exam",
        header: t("list.table.exam"),
        enableSorting: false,
        cell: ({ row }) => (
          <div className="flex min-w-44 max-w-[17.5rem] flex-col">
            <Link
              href={examTabHref(row.original.id, "general")}
              className={cn("rounded-sm font-semibold text-primary-text hover:underline", focusRing)}
            >
              <span className="line-clamp-2 wrap-break-word">{row.original.name}</span>
            </Link>
            <span className="text-caption wrap-break-word text-text-muted">
              <BreakableCode code={row.original.code} />
            </span>
          </div>
        ),
      },
      {
        id: "kind",
        header: () => <span data-col="kind">{t("list.table.kind")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span data-col="kind" className="block max-w-28">
            {kindLabel(row.original.kind)}
          </span>
        ),
      },
      {
        id: "format",
        header: () => <span data-col="format">{t("list.table.format")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span data-col="format" className="whitespace-nowrap">
            {t(`scope.${row.original.scope}`)}
          </span>
        ),
      },
      {
        id: "choice",
        header: () => <span data-col="choice">{t("list.table.choice")}</span>,
        enableSorting: false,
        cell: ({ row }) => <ChoiceCell lines={choiceLines(row.original)} />,
      },
      {
        id: "structure",
        header: t("list.table.structure"),
        enableSorting: false,
        cell: ({ row }) => (
          <div className="flex min-w-30 flex-col items-start gap-1">
            <span className="tabular-nums">{structureText(row.original)}</span>
            {row.original.hasEssay && <Badge>{t("list.essay")}</Badge>}
          </div>
        ),
      },
      {
        id: "status",
        header: t("list.table.status"),
        enableSorting: false,
        cell: ({ row }) => <ExamStatusChip exam={row.original} />,
      },
      {
        id: "draft",
        header: t("list.table.draft"),
        enableSorting: false,
        cell: ({ row }) =>
          row.original.hasUnpublishedChanges ? (
            <StatusChip tone="warning">{t("list.unpublished")}</StatusChip>
          ) : (
            <span className="text-text-muted">
              <span aria-hidden>—</span>
              <span className="sr-only">{t("list.noUnpublished")}</span>
            </span>
          ),
      },
      {
        id: "check",
        header: t("list.table.check"),
        enableSorting: false,
        cell: ({ row }) => <ExamCheckCell exam={row.original} />,
      },
      {
        id: "updated",
        header: () => <span data-col="updated">{t("list.table.updated")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <span data-col="updated" className="whitespace-nowrap text-text-muted tabular-nums">
            {updatedText(row.original)}
          </span>
        ),
      },
      {
        id: "actions",
        header: () => <span className="block text-right">{t("list.table.actions")}</span>,
        enableSorting: false,
        cell: ({ row }) => (
          <div className="flex items-center justify-end gap-0.5 whitespace-nowrap">
            <ExamListRowActions exam={row.original} onAnnounce={setLiveMessage} onDeleted={focusSearchAfterDelete} />
          </div>
        ),
      },
    ],
    [t, structureText, updatedText, choiceLines, kindLabel, focusSearchAfterDelete],
  );

  const cards = useMemo<TableCards<ExamSummary>>(
    () => ({
      render: (exam) => {
        const lines = choiceLines(exam);
        return (
          <ListCard
            title={
              <ListCardTitleLink linkComponent={Link} href={examTabHref(exam.id, "general")}>
                {exam.name}
              </ListCardTitleLink>
            }
            actions={<ExamListRowActions exam={exam} onAnnounce={setLiveMessage} onDeleted={focusSearchAfterDelete} />}
            caption={exam.code}
            status={<ExamStatusChip exam={exam} />}
            tags={
              <>
                <ListCardTag>{kindLabel(exam.kind)}</ListCardTag>
                <ListCardTag>{t(`scope.${exam.scope}`)}</ListCardTag>
                {exam.hasEssay && <ListCardTag>{t("list.essay")}</ListCardTag>}
                {exam.hasUnpublishedChanges && <StatusChip tone="warning">{t("list.unpublished")}</StatusChip>}
              </>
            }
            meta={[
              {
                label: t("list.table.choice"),
                value:
                  lines.length > 0 ? (
                    lines.join(" · ")
                  ) : (
                    <span className="text-text-muted">
                      <span aria-hidden>—</span>
                      <span className="sr-only">{t("list.choice.none")}</span>
                    </span>
                  ),
              },
              { label: t("list.table.structure"), value: structureText(exam) },
              { label: t("list.table.updated"), value: updatedText(exam) },
            ]}
          >
            <ExamCheckCell exam={exam} />
          </ListCard>
        );
      },
    }),
    [t, structureText, updatedText, choiceLines, kindLabel, focusSearchAfterDelete],
  );

  const items = examsQuery.data?.content ?? [];
  const total = examsQuery.data?.totalElements ?? 0;
  const resultStatus =
    examsQuery.isLoading || examsQuery.isPlaceholderData || examsQuery.isError
      ? ""
      : t("list.resultCount", { count: total });

  return (
    <div className="flex flex-col gap-5">
      <PageHeader
        title={t("list.title")}
        description={t("list.description")}
        actions={
          canModify ? (
            <Button asChild>
              <Link href={CREATE_EXAM_HREF}>
                <Plus />
                <span>{t("list.actions.create")}</span>
              </Link>
            </Button>
          ) : undefined
        }
      />

      <Card padding="md" className="@container">
        <search>
          <form aria-label={t("list.filters.ariaLabel")} onSubmit={(event) => event.preventDefault()} className="flex flex-col gap-3">
            <StatusFilterTabs
              legend={t("list.filters.status")}
              options={[allOption, ...STATUSES.map((value) => option(value, t(`status.${value}`)))]}
              value={status}
              onChange={(value) => {
                updateFilters({ status: value as ExamStatus | typeof ALL, q: searchField.flush() });
              }}
            />
            <div className={FILTER_FORM}>
              <FormField label={t("list.filters.search")} className={FILTER_SEARCH}>
                {(controlProps) => (
                  <Input
                    {...controlProps}
                    ref={searchInputRef}
                    type="search"
                    name="q"
                    autoComplete="off"
                    spellCheck={false}
                    leadingIcon={<Search />}
                    value={searchField.value}
                    onChange={(event) => searchField.onChange(event.target.value)}
                    placeholder={t("list.filters.searchPlaceholder")}
                  />
                )}
              </FormField>
              <FormField label={t("list.filters.kind")} className={cn(FILTER_SELECT, "@3xl:min-w-32")}>
                {(controlProps) => (
                  <Select
                    {...controlProps}
                    value={kind}
                    onValueChange={(value) => {
                      updateFilters({ kind: value as ExamKind | typeof ALL, q: searchField.flush() });
                    }}
                    options={[allOption, ...kindCodes.map((value) => option(value, kindLabel(value)))]}
                  />
                )}
              </FormField>
              <FormField label={t("list.filters.subject")} className={cn(FILTER_SELECT, "@3xl:min-w-36")}>
                {(controlProps) => (
                  <Select
                    {...controlProps}
                    value={subject}
                    onValueChange={(value) => {
                      updateFilters({ subject: value, q: searchField.flush() });
                    }}
                    options={[
                      allOption,
                      ...(referenceQuery.data?.subjects ?? []).map((item) => option(item.code, item.name)),
                    ]}
                  />
                )}
              </FormField>
              <FormField label={t("list.filters.format")} className={cn(FILTER_SELECT, "@3xl:min-w-32")}>
                {(controlProps) => (
                  <Select
                    {...controlProps}
                    value={examScope}
                    onValueChange={(value) => {
                      updateFilters({ scope: value as ExamScope | typeof ALL, q: searchField.flush() });
                    }}
                    options={[allOption, ...SCOPES.map((value) => option(value, t(`scope.${value}`)))]}
                  />
                )}
              </FormField>
              <FormField label={t("list.filters.check")} className={cn(FILTER_SELECT, "@3xl:min-w-40")}>
                {(controlProps) => (
                  <Select
                    {...controlProps}
                    value={checkStatus}
                    onValueChange={(value) => {
                      updateFilters({
                        checkStatus: value as ExamCheckStatus | typeof ALL,
                        q: searchField.flush(),
                      });
                    }}
                    options={[allOption, ...CHECK_STATUSES.map((value) => option(value, t(`checkStatus.${value}`)))]}
                  />
                )}
              </FormField>
              <div className={FILTER_TOGGLES}>
                <div className="flex min-h-10 items-center gap-2">
                  <Checkbox
                    id={unpublishedId}
                    checked={unpublishedOnly}
                    onCheckedChange={(checked) => {
                      updateFilters({ unpublishedOnly: checked === true, q: searchField.flush() });
                    }}
                  />
                  <Label htmlFor={unpublishedId} className="cursor-pointer font-normal text-text">
                    {t("list.filters.unpublishedOnly")}
                  </Label>
                </div>
                {hasActiveFilters && (
                  <Button type="button" variant="secondary" size="sm" onClick={resetFilters}>
                    {t("list.filters.clear")}
                  </Button>
                )}
              </div>
            </div>
          </form>
        </search>
      </Card>

      <Card padding="none" className="overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-border px-4 py-3">
          <p className="text-body font-medium text-text tabular-nums">
            {examsQuery.isLoading
              ? t("list.loadingCount")
              : examsQuery.isError
                ? t("list.errorCount")
                : t("list.resultCount", { count: total })}
          </p>
          <p className="text-caption text-text-muted">{t("list.hint")}</p>
          <LiveStatus message={liveMessage || resultStatus} />
        </div>

        <div className={DROP_LOW_PRIORITY_COLUMNS}>
          <Table
            aria-label={t("list.tableAriaLabel")}
            columns={columns}
            data={items}
            getRowId={(row) => row.id}
            rowHref={(row) => examTabHref(row.id, "general")}
            loading={examsQuery.isLoading}
            loadingRows={pageSize}
            refreshing={examsQuery.isPlaceholderData}
            stickyColumns={{ start: true, end: true }}
            cards={cards}
            error={
              examsQuery.isError ? (
                <EmptyState
                  icon={<TriangleAlert />}
                  headingLevel={2}
                  title={t("list.errorTitle")}
                  description={t("list.errorDescription")}
                  action={
                    <Button variant="secondary" onClick={() => void examsQuery.refetch()}>
                      {common("retry")}
                    </Button>
                  }
                />
              ) : undefined
            }
            empty={
              hasActiveFilters ? (
                <EmptyState
                  icon={<FileText />}
                  headingLevel={2}
                  title={t("list.emptyFilteredTitle")}
                  description={t("list.emptyFilteredDescription")}
                  action={
                    <Button variant="secondary" onClick={resetFilters}>
                      {t("list.filters.clear")}
                    </Button>
                  }
                />
              ) : (
                <EmptyState
                  icon={<FileText />}
                  headingLevel={2}
                  title={t("list.emptyTitle")}
                  description={t("list.emptyDescription")}
                  action={
                    canModify ? (
                      <Button asChild>
                        <Link href={CREATE_EXAM_HREF}>
                          <Plus />
                          <span>{t("list.actions.create")}</span>
                        </Link>
                      </Button>
                    ) : undefined
                  }
                />
              )
            }
          />
        </div>

        {total > 0 && (
          <div className="border-t border-border px-4 py-3">
            <Pagination
              page={page}
              pageSize={pageSize}
              total={total}
              onPageChange={(nextPage) => updateFilters({ page: nextPage })}
              pageSizeOptions={PAGE_SIZE_OPTIONS}
              onPageSizeChange={(next) => updateFilters({ size: next })}
            />
          </div>
        )}
      </Card>
    </div>
  );
}

function ChoiceCell({ lines }: { lines: string[] }) {
  const t = useTranslations("exams.list");
  if (lines.length === 0) {
    return (
      <span data-col="choice" className="block min-w-24 max-w-[14rem] text-text-muted">
        <span aria-hidden>—</span>
        <span className="sr-only">{t("choice.none")}</span>
      </span>
    );
  }
  return (
    <span data-col="choice" className="flex min-w-24 max-w-[14rem] flex-col gap-0.5 wrap-break-word">
      {lines.map((line, index) => (
        <span key={index}>{line}</span>
      ))}
    </span>
  );
}

function ExamStatusChip({ exam }: { exam: ExamSummary }) {
  const t = useTranslations("exams");
  return (
    <StatusChip tone={EXAM_STATUS_TONE[exam.status]}>
      {exam.status === "PUBLISHED" && exam.servingVersion !== null
        ? t("status.servingVersion", { version: exam.servingVersion })
        : t(`status.${exam.status}`)}
    </StatusChip>
  );
}

function ExamCheckCell({ exam }: { exam: ExamSummary }) {
  const t = useTranslations("exams");
  const { status, issueCount } = exam.check;
  // G3: cột Kiểm tra nằm sát cột Thao tác (ghim): đặt bề rộng tối thiểu để chip và ghi chú không bị cột ghim che.
  return (
    <div className="flex min-w-36 flex-col items-start gap-0.5">
      <StatusChip tone={EXAM_CHECK_TONE[status]}>
        {status === "INVALID" ? t("checkStatus.issues", { count: issueCount }) : t(`checkStatus.${status}`)}
      </StatusChip>
      {status === "NEEDS_RECHECK" && <span className="text-caption text-text-muted">{t("list.recheckNote")}</span>}
    </div>
  );
}
