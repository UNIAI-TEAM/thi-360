"use client";

import type { ColumnDef } from "@tanstack/react-table";
import { Badge, Button, Card, cn, EmptyState, ListCard, StatusChip, Table, type TableCards } from "@thi360/ui";
import { ArrowRight, CircleAlert, CircleCheck, PenLine, RefreshCw, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { type RefObject, useMemo } from "react";
import { collectCheckIssues, findBlockContext } from "../check";
import { examTabHref, withFromReview } from "../editor-tabs";
import { LISTING_CHECK_ROWS, useListingIssueText } from "../listing/issue-text";
import type { ExamCheckResult, ListingCheckGroup, ListingCheckIssue } from "../review-types";
import type { ExamDetail } from "../types";
import {
  CHECK_ERROR_HIGHLIGHT_CLASSES,
  CHECK_HIGHLIGHT_CLASSES,
  CHECK_SCROLL_MARGIN_CLASS,
  CollapsibleCheckSection,
} from "./exam-review-collapsible";
import { domId, IconLink, labelAfterName, labelBeforeName, structureHref, useLookup } from "./exam-review-shared";

export const REVIEW_LISTING_ANCHOR = "review-listing";
const REVIEW_MANUAL_ANCHOR = "review-manual-grading";

/** Số lỗi chặn công bố của nhóm Thông tin bán; thiếu nhóm (máy chủ chưa tính được) là 0. */
export function listingErrorCount(group: ListingCheckGroup | null | undefined): number {
  return group?.issues.filter((issue) => issue.severity === "ERROR").length ?? 0;
}

/** Số cảnh báo (không chặn công bố) của nhóm Thông tin bán. */
export function listingWarningCount(group: ListingCheckGroup | null | undefined): number {
  return group?.issues.filter((issue) => issue.severity === "WARNING").length ?? 0;
}

/** Đường dẫn tới đúng trường cần sửa ở bước 3 Thông tin bán (kèm `?from=review`). */
export function listingFieldHref(examId: string, field?: string | null): string {
  const base = examTabHref(examId, "listing");
  const target = field ? `${base}?field=${encodeURIComponent(field)}` : base;
  return withFromReview(target);
}

/** Tên hiển thị của trường Thông tin bán ứng với một vấn đề. */
export function useListingFieldName() {
  const t = useTranslations("exams.review.listing");
  return (field: string | null): string => {
    const matched = field ? LISTING_CHECK_ROWS.find((row) => row.field === field) : undefined;
    return matched ? t(`rows.${matched.id}.name`) : t("title");
  };
}

/** Danh sách lỗi hoặc cảnh báo Thông tin bán hiển thị trong khối Lỗi chặn / Cảnh báo, giữ đúng hành động "Đến chỗ sửa". */
export function ListingIssueList({
  examId,
  issues,
  blocking,
}: {
  examId: string;
  issues: readonly ListingCheckIssue[];
  blocking: boolean;
}) {
  const tListing = useTranslations("exams.review.listing");
  const issueText = useListingIssueText();
  const fieldNameOf = useListingFieldName();

  if (issues.length === 0) return null;

  return (
    <ul className="m-0 flex list-none flex-col gap-2 p-0">
      {issues.map((issue) => {
        const name = fieldNameOf(issue.field);
        const detail = issueText(issue);
        const fixHref = listingFieldHref(examId, issue.field);
        return (
          <li
            key={issue.key}
            tabIndex={blocking ? -1 : undefined}
            data-blocking-error-item={blocking ? `listing:${issue.key}` : undefined}
            className={cn(
              CHECK_SCROLL_MARGIN_CLASS,
              "flex flex-col gap-1.5 rounded-lg border bg-surface p-3 outline-hidden",
              blocking ? cn("border-danger/30", CHECK_ERROR_HIGHLIGHT_CLASSES) : "border-warning/30",
            )}
          >
            <div className="flex flex-wrap items-start justify-between gap-2">
              <div className="flex min-w-0 flex-1 items-start gap-2.5">
                {blocking ? (
                  <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0 text-danger" />
                ) : (
                  <TriangleAlert aria-hidden className="mt-0.5 size-4 shrink-0 text-warning" />
                )}
                <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                  <span className="text-label font-semibold text-text">{name}</span>
                  <p className="m-0 text-body text-text-secondary tabular-nums">{detail}</p>
                </div>
              </div>
              <Button asChild variant="link" size="sm">
                <Link href={fixHref} aria-label={tListing("fixFieldAria", { field: name })}>
                  {tListing("fixField")}
                  <ArrowRight aria-hidden />
                </Link>
              </Button>
            </div>
          </li>
        );
      })}
    </ul>
  );
}

/** Trạng thái không tính được nhóm Thông tin bán (chặn công bố, nằm ở vùng đầu). */
export function ListingUnavailableSection({
  onReload,
  reloading,
  sectionRef,
}: {
  onReload: () => void;
  reloading: boolean;
  sectionRef?: RefObject<HTMLElement | null>;
}) {
  const t = useTranslations("exams.review.listing");
  return (
    <section
      id={REVIEW_LISTING_ANCHOR}
      ref={sectionRef}
      tabIndex={-1}
      aria-label={t("title")}
      className={cn(CHECK_SCROLL_MARGIN_CLASS, "rounded-lg outline-hidden", CHECK_HIGHLIGHT_CLASSES)}
    >
      <Card>
        <EmptyState
          headingLevel={2}
          icon={<TriangleAlert />}
          title={t("unavailableTitle")}
          description={t("unavailable")}
          action={
            <Button variant="secondary" onClick={onReload} loading={reloading}>
              <RefreshCw />
              {t("retry")}
            </Button>
          }
        />
      </Card>
    </section>
  );
}

/**
 * Khối "Thông tin bán" gọn khi không có lỗi chặn công bố:
 * - Mặc định thu gọn một dòng xanh (trạng thái đạt).
 * - Khi có lỗi chặn, các lỗi đã nằm ở danh sách "Lỗi · chặn công bố" — không lặp lại ở đây.
 */
export function ListingPassedSection({
  exam,
  group,
  open,
  onOpenChange,
  headingRef,
  sectionRef,
}: {
  exam: ExamDetail;
  group: ListingCheckGroup;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  headingRef?: RefObject<HTMLHeadingElement | null>;
  sectionRef?: RefObject<HTMLElement | null>;
}) {
  const t = useTranslations("exams.review.listing");
  const tFindings = useTranslations("exams.review.findings");

  const passedRows = LISTING_CHECK_ROWS.filter(
    (row) => !group.issues.some((item) => item.field === row.field),
  );
  const warnings = listingWarningCount(group);

  return (
    <CollapsibleCheckSection
      id={REVIEW_LISTING_ANCHOR}
      titleId={`${REVIEW_LISTING_ANCHOR}-title`}
      tone="success"
      title={t("title")}
      summary={
        warnings > 0
          ? t("passedWithWarningsSummary", { passed: passedRows.length, total: LISTING_CHECK_ROWS.length, warnings })
          : t("allPassedSummary", { count: LISTING_CHECK_ROWS.length })
      }
      open={open}
      onOpenChange={onOpenChange}
      expandLabel={tFindings("viewDetails")}
      collapseLabel={tFindings("collapseDetails")}
      headingRef={headingRef}
      sectionRef={sectionRef}
      headerAction={
        <Link
          href={listingFieldHref(exam.id)}
          className="inline-flex min-h-9 items-center gap-1 rounded-sm px-1 text-label font-semibold whitespace-nowrap text-primary-text hover:underline"
        >
          {t("edit")}
          <ArrowRight aria-hidden className="size-4" />
        </Link>
      }
    >
      <p className="mb-2 text-body text-text-muted">{t("description")}</p>
      <ul className="m-0 grid list-none grid-cols-[repeat(auto-fit,minmax(min(26rem,100%),1fr))] gap-x-6 p-0">
        {passedRows.map(({ id }) => (
          <li key={id} className="flex items-start gap-3 border-b border-border py-3 last:border-b-0">
            <CircleCheck aria-hidden className="mt-0.5 size-[18px] shrink-0 text-success" />
            <div className="flex min-w-0 flex-1 flex-col gap-0.5">
              <div className="flex flex-wrap items-center gap-2">
                <span className="font-semibold text-text">{t(`rows.${id}.name`)}</span>
                <StatusChip tone="success">{t("rowStatus.pass")}</StatusChip>
              </div>
              <p className="m-0 text-body text-text-muted">{t(`rows.${id}.pass`)}</p>
            </div>
          </li>
        ))}
      </ul>
    </CollapsibleCheckSection>
  );
}

interface ManualRow {
  key: string;
  part: string;
  subject: string;
  block: string;
  paths: string;
  blockId: string | null;
}

export function ManualGradingSection({ exam, result }: { exam: ExamDetail; result: ExamCheckResult }) {
  const t = useTranslations("exams.review.manual");
  const lookup = useLookup();
  const manual = useMemo(
    () => collectCheckIssues(result).filter((issue) => issue.code === "MANUAL_GRADING_REQUIRED"),
    [result],
  );

  const { columns, cards, rows } = useMemo(() => {
    const none = "–";
    const rows: ManualRow[] = manual.map((issue) => {
      const where = findBlockContext(exam, issue.blockId);
      const subjectCode = issue.subjectCode ?? where?.section?.subjectCode ?? null;
      return {
        key: issue.key,
        part: issue.partName ?? where?.part.name ?? exam.parts.find((part) => part.id === issue.partId)?.name ?? none,
        subject: subjectCode ? lookup.subject(subjectCode) : none,
        block: issue.blockName ?? where?.block.name ?? none,
        paths: issue.affectedCodes && issue.affectedCodes.length > 0 ? issue.affectedCodes.join(", ") : t("allPaths"),
        blockId: issue.blockId,
      };
    });
    const blockNameId = (row: ManualRow) => domId(REVIEW_MANUAL_ANCHOR, "block", row.key);
    const location = (row: ManualRow) => (
      <IconLink
        href={withFromReview(structureHref(exam.id, row.blockId))}
        label={labelBeforeName(t, "openAria", "block")}
        nameId={blockNameId(row)}
        labelAfter={labelAfterName(t, "openAria", "block")}
        tooltip={t("openTooltip")}
        icon={<ArrowRight />}
      />
    );
    const blockCell = (row: ManualRow) => (
      <span className="inline-flex flex-wrap items-center gap-2">
        <span id={blockNameId(row)} data-exam-content>
          {row.block}
        </span>
        <Badge className="gap-1">
          <PenLine aria-hidden className="size-3" />
          {t("badge")}
        </Badge>
      </span>
    );
    const columns: ColumnDef<ManualRow>[] = [
      { id: "part", header: t("columns.part"), cell: ({ row }) => <span className="font-semibold text-text" data-exam-content>{row.original.part}</span> },
      { id: "subject", header: t("columns.subject"), cell: ({ row }) => row.original.subject },
      { id: "block", header: t("columns.block"), cell: ({ row }) => blockCell(row.original) },
      { id: "paths", header: t("columns.paths"), cell: ({ row }) => <span data-exam-content>{row.original.paths}</span> },
      {
        id: "location",
        header: () => <span className="block text-right">{t("columns.location")}</span>,
        cell: ({ row }) => <span className="flex justify-end">{location(row.original)}</span>,
      },
    ];
    const cards: TableCards<ManualRow> = {
      render: (row) => (
        <ListCard
          title={<span data-exam-content className="line-clamp-2">{row.part}</span>}
          caption={row.subject}
          status={<StatusChip tone="warning">{t("badge")}</StatusChip>}
          actions={location(row)}
          meta={[
            {
              label: t("columns.block"),
              value: (
                <span id={blockNameId(row)} data-exam-content>
                  {row.block}
                </span>
              ),
            },
            { label: t("columns.paths"), value: <span data-exam-content>{row.paths}</span> },
          ]}
        />
      ),
    };
    return { columns, cards, rows };
  }, [manual, exam, lookup, t]);

  if (manual.length === 0) return null;

  return (
    <section
      id={REVIEW_MANUAL_ANCHOR}
      aria-labelledby={`${REVIEW_MANUAL_ANCHOR}-title`}
      className="overflow-hidden rounded-lg border border-warning/30 bg-surface"
    >
      <div className="flex items-start gap-3 border-b border-warning/30 bg-warning-bg p-4">
        <PenLine aria-hidden className="mt-1 size-[20px] shrink-0 text-warning" />
        <div className="flex min-w-0 flex-col gap-1">
          <div className="flex flex-wrap items-center gap-2">
            <h3 id={`${REVIEW_MANUAL_ANCHOR}-title`} className="text-title font-semibold text-text">
              {t("title")}
            </h3>
            <StatusChip tone="warning">{t("tag")}</StatusChip>
          </div>
          <p className="m-0 text-body text-text-secondary">{t("description")}</p>
        </div>
      </div>
      <Table
        aria-label={t("caption")}
        columns={columns}
        data={rows}
        getRowId={(row) => row.key}
        empty={null}
        cards={cards}
      />
      <ul className="m-0 flex list-disc flex-col gap-1 py-3 pr-4 pl-9 text-body text-text-secondary">
        <li>{t("notes.queue")}</li>
        <li>{t("notes.source")}</li>
      </ul>
    </section>
  );
}
