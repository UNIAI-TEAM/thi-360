"use client";

import type { ColumnDef } from "@tanstack/react-table";
import {
  Badge,
  Button,
  Card,
  cn,
  ListCard,
  StatusChip,
  Table,
  Tabs,
  TabsList,
  TabsTrigger,
  type TableCards,
} from "@thi360/ui";
import { ArrowRight, CircleHelp, CircleX } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { Fragment, type RefObject, useId, useMemo, useState } from "react";
import {
  buildUnitRows,
  collectCheckIssues,
  findBlockContext,
  groupIssues,
  issueQuotaHref,
  issueRuleHref,
  issueStructureHref,
  splitBySeverity,
  worstSectionState,
  type IssueGrouping,
  type UnitRow,
} from "../check";
import { findExamQuotaForIssue } from "../exam-overview";
import { useExamStructure } from "../queries";
import type { CheckIssue, ExamCheckResult } from "../review-types";
import type { ExamDetail, ExamPart, ExamQuota, ExamSectionState, StructureCombination } from "../types";
import { examTabHref, withFromReview } from "../editor-tabs";
import { reviewRowHref } from "../review-row-location";
import { ExamQuotaDeviationHint, ExamQuotaScopePrefix } from "./exam-quota-deviation";
import {
  CHECK_ERROR_HIGHLIGHT_CLASSES,
  CHECK_HIGHLIGHT_CLASSES,
  CHECK_SCROLL_MARGIN_CLASS,
  CollapsibleCheckSection,
} from "./exam-review-collapsible";
import {
  listingFieldHref,
  ListingIssueList,
  ListingPassedSection,
  ListingUnavailableSection,
  ManualGradingSection,
} from "./exam-review-listing";
import { ExamName, labelBeforeName, richNodes, useIssueNode, useLookup } from "./exam-review-shared";
import { SECTION_STATE_TONES } from "./exam-structure-list";

export interface ExamReviewFindingsProps {
  exam: ExamDetail;
  result: ExamCheckResult;
  grouping?: IssueGrouping;
  onGroupingChange?: (grouping: IssueGrouping) => void;
  onReloadListing: () => void;
  reloadingListing: boolean;
  warningsOpen: boolean;
  onWarningsOpenChange: (open: boolean) => void;
  listingOpen: boolean;
  onListingOpenChange: (open: boolean) => void;
  sectionStatesOpen: boolean;
  onSectionStatesOpenChange: (open: boolean) => void;
  unitTableOpen: boolean;
  onUnitTableOpenChange: (open: boolean) => void;
  errorsSectionRef?: RefObject<HTMLElement | null>;
  errorsHeadingRef?: RefObject<HTMLHeadingElement | null>;
  unconfirmedSectionRef?: RefObject<HTMLElement | null>;
  unconfirmedHeadingRef?: RefObject<HTMLHeadingElement | null>;
  warningsSectionRef?: RefObject<HTMLElement | null>;
  warningsHeadingRef?: RefObject<HTMLHeadingElement | null>;
  listingSectionRef?: RefObject<HTMLElement | null>;
  listingHeadingRef?: RefObject<HTMLHeadingElement | null>;
  sectionStatesSectionRef?: RefObject<HTMLElement | null>;
  sectionStatesHeadingRef?: RefObject<HTMLHeadingElement | null>;
  unitTableSectionRef?: RefObject<HTMLElement | null>;
  unitTableHeadingRef?: RefObject<HTMLHeadingElement | null>;
}

/** Kết quả đánh giá xem các khối chi tiết có toàn bộ đạt hay cần tự mở sẵn. */
export function computeFindingsAttention(
  exam: Pick<ExamDetail, "parts">,
  result: ExamCheckResult,
  combinations: readonly StructureCombination[],
) {
  const issues = collectCheckIssues(result);
  const { errors, unconfirmed, warnings } = splitBySeverity(issues);
  const states = result.sectionStates ?? null;
  const sectionStatesAllPassed = Boolean(
    states &&
      states.length > 0 &&
      states.every((item) => item.state === "CHECKED") &&
      !issues.some((issue) => issue.subjectCode !== null),
  );
  const unitRows = states ? buildUnitRows(exam, combinations, states, issues) : [];
  const unitTableAllPassed = Boolean(
    unitRows.length > 0 &&
      unitRows.every((row) => row.errors === 0 && row.warnings === 0 && (row.state === null || row.state === "CHECKED")) &&
      unconfirmed.length === 0,
  );
  return {
    issues,
    errors,
    unconfirmed,
    warnings,
    states,
    unitRows,
    sectionStatesAllPassed,
    unitTableAllPassed,
  };
}

export function ExamReviewFindings({
  exam,
  result,
  grouping: controlledGrouping,
  onGroupingChange,
  onReloadListing,
  reloadingListing,
  warningsOpen,
  onWarningsOpenChange,
  listingOpen,
  onListingOpenChange,
  sectionStatesOpen,
  onSectionStatesOpenChange,
  unitTableOpen,
  onUnitTableOpenChange,
  errorsSectionRef,
  errorsHeadingRef,
  unconfirmedSectionRef,
  unconfirmedHeadingRef,
  warningsSectionRef,
  warningsHeadingRef,
  listingSectionRef,
  listingHeadingRef,
  sectionStatesSectionRef,
  sectionStatesHeadingRef,
  unitTableSectionRef,
  unitTableHeadingRef,
}: ExamReviewFindingsProps) {
  const t = useTranslations("exams.review.findings");
  const tListing = useTranslations("exams.review.listing");
  const [uncontrolledGrouping, setUncontrolledGrouping] = useState<IssueGrouping>("subject");
  const grouping = controlledGrouping ?? uncontrolledGrouping;
  const setGrouping = onGroupingChange ?? setUncontrolledGrouping;
  const structure = useExamStructure(exam.id);
  const combinations = useMemo(() => structure.data?.combinations ?? [], [structure.data?.combinations]);

  const {
    errors,
    unconfirmed,
    warnings,
    states,
    unitRows,
    sectionStatesAllPassed,
    unitTableAllPassed,
  } = useMemo(
    () => computeFindingsAttention(exam, result, combinations),
    [exam, result, combinations],
  );

  const listingErrorIssues = useMemo(
    () => (result.listingCheck?.issues ?? []).filter((item) => item.severity === "ERROR"),
    [result.listingCheck],
  );
  const listingWarningIssues = useMemo(
    () => (result.listingCheck?.issues ?? []).filter((item) => item.severity === "WARNING"),
    [result.listingCheck],
  );
  const totalErrors = errors.length + listingErrorIssues.length;
  const totalWarnings = warnings.length + listingWarningIssues.length;
  const hasManualWarnings = warnings.some((item) => item.code === "MANUAL_GRADING_REQUIRED");

  const showGroupingInErrors = errors.length > 0;
  const showGroupingInUnconfirmed = !showGroupingInErrors && unconfirmed.length > 0;
  const showGroupingInWarnings = !showGroupingInErrors && !showGroupingInUnconfirmed && warnings.length > 0;

  return (
    <div className="flex flex-col gap-5">
      {/* 1. Lỗi · chặn công bố: gộp Cấu trúc và Thông tin bán vào một danh sách, nhóm theo nguồn */}
      {totalErrors > 0 && (
        <section
          id="review-blocking-errors"
          ref={errorsSectionRef}
          data-testid="findings-errors"
          aria-labelledby="review-blocking-errors-title"
          className={cn(
            CHECK_SCROLL_MARGIN_CLASS,
            "overflow-hidden rounded-lg border border-danger/35 bg-surface",
            CHECK_HIGHLIGHT_CLASSES,
          )}
        >
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-danger/25 bg-danger-bg/60 px-4 py-3">
            <div className="flex items-center gap-2">
              <CircleX aria-hidden className="size-5 shrink-0 text-danger" />
              <h2
                id="review-blocking-errors-title"
                ref={errorsHeadingRef}
                tabIndex={-1}
                className={cn(CHECK_SCROLL_MARGIN_CLASS, "m-0 text-title font-semibold text-danger outline-hidden")}
              >
                {t("errorsTitle", { count: totalErrors })}
              </h2>
            </div>
            {showGroupingInErrors && <GroupingControl grouping={grouping} onChange={setGrouping} />}
          </div>
          <div className="flex flex-col gap-5 p-4">
            {errors.length > 0 && (
              <div className="flex flex-col gap-3" data-testid="findings-source-structure">
                <h3 className="m-0 text-label font-semibold text-text">
                  {t("sources.structure", { count: errors.length })}
                </h3>
                <GroupedStructureIssues
                  exam={exam}
                  issues={errors}
                  grouping={grouping}
                  blocking
                  parts={structure.data?.parts}
                  quotas={structure.data?.examQuotas}
                  combinations={combinations}
                />
              </div>
            )}
            {listingErrorIssues.length > 0 && (
              <div className="flex flex-col gap-3" data-testid="findings-source-listing">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="m-0 text-label font-semibold text-text">
                    {t("sources.listing", { count: listingErrorIssues.length })}
                  </h3>
                  <Link
                    href={listingFieldHref(exam.id)}
                    className="inline-flex min-h-9 items-center gap-1 rounded-sm text-label font-semibold whitespace-nowrap text-primary-text hover:underline"
                  >
                    {tListing("edit")}
                    <ArrowRight aria-hidden className="size-4" />
                  </Link>
                </div>
                <ListingIssueList examId={exam.id} issues={listingErrorIssues} blocking />
              </div>
            )}
          </div>
        </section>
      )}

      {/* Nhóm Thông tin bán chưa tính được: vẫn chặn công bố nên đặt ngay vùng đầu */}
      {result.listingCheck == null && (
        <ListingUnavailableSection
          onReload={onReloadListing}
          reloading={reloadingListing}
          sectionRef={listingSectionRef}
        />
      )}

      {/* Vấn đề chưa xác nhận (không gộp vào lỗi chặn, vẫn chặn công bố) */}
      {unconfirmed.length > 0 && (
        <section
          id="review-unconfirmed"
          ref={unconfirmedSectionRef}
          data-testid="findings-unconfirmed"
          aria-labelledby="review-unconfirmed-title"
          className={cn(
            CHECK_SCROLL_MARGIN_CLASS,
            "overflow-hidden rounded-lg border border-warning/35 bg-surface",
            CHECK_HIGHLIGHT_CLASSES,
          )}
        >
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-warning/25 bg-warning-bg/50 px-4 py-3">
            <div className="flex items-center gap-2">
              <CircleHelp aria-hidden className="size-5 shrink-0 text-warning" />
              <h2
                id="review-unconfirmed-title"
                ref={unconfirmedHeadingRef}
                tabIndex={-1}
                className={cn(CHECK_SCROLL_MARGIN_CLASS, "m-0 text-title font-semibold text-warning outline-hidden")}
              >
                {t("unconfirmedTitle", { count: unconfirmed.length })}
              </h2>
            </div>
            {showGroupingInUnconfirmed && <GroupingControl grouping={grouping} onChange={setGrouping} />}
          </div>
          <div className="p-4">
            <GroupedStructureIssues
              exam={exam}
              issues={unconfirmed}
              grouping={grouping}
              blocking={false}
              parts={structure.data?.parts}
              quotas={structure.data?.examQuotas}
              combinations={combinations}
            />
          </div>
        </section>
      )}

      {/* 2. Cảnh báo · không chặn công bố: mặc định thu gọn một dòng "N cảnh báo · Xem" */}
      {totalWarnings > 0 && (
        <CollapsibleCheckSection
          id="review-warnings"
          titleId="review-warnings-title"
          testId="findings-warnings"
          tone="warning"
          title={t("warningsHeader")}
          open={warningsOpen}
          onOpenChange={onWarningsOpenChange}
          expandLabel={t("warningsCollapsedAction", { count: totalWarnings })}
          collapseLabel={t("warningsExpandedAction", { count: totalWarnings })}
          headingRef={warningsHeadingRef}
          sectionRef={warningsSectionRef}
        >
          <div className="flex flex-col gap-4">
            {showGroupingInWarnings && <GroupingControl grouping={grouping} onChange={setGrouping} />}
            {warnings.length > 0 && (
              <div className="flex flex-col gap-3">
                {listingWarningIssues.length > 0 && (
                  <h3 className="m-0 text-label font-semibold text-text">
                    {t("sources.structure", { count: warnings.length })}
                  </h3>
                )}
                <GroupedStructureIssues
                  exam={exam}
                  issues={warnings}
                  grouping={grouping}
                  blocking={false}
                  parts={structure.data?.parts}
                  quotas={structure.data?.examQuotas}
                  combinations={combinations}
                />
              </div>
            )}
            {listingWarningIssues.length > 0 && (
              <div className="flex flex-col gap-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <h3 className="m-0 text-label font-semibold text-text">
                    {t("sources.listing", { count: listingWarningIssues.length })}
                  </h3>
                  <Link
                    href={listingFieldHref(exam.id)}
                    className="inline-flex min-h-9 items-center gap-1 rounded-sm text-label font-semibold whitespace-nowrap text-primary-text hover:underline"
                  >
                    {tListing("edit")}
                    <ArrowRight aria-hidden className="size-4" />
                  </Link>
                </div>
                <ListingIssueList examId={exam.id} issues={listingWarningIssues} blocking={false} />
              </div>
            )}
            {hasManualWarnings && <ManualGradingSection exam={exam} result={result} />}
          </div>
        </CollapsibleCheckSection>
      )}

      {/* 3. Khối Thông tin bán gọn khi không có lỗi chặn (không lặp lỗi đã ở danh sách 1) */}
      {result.listingCheck != null && listingErrorIssues.length === 0 && (
        <ListingPassedSection
          exam={exam}
          group={result.listingCheck}
          open={listingOpen}
          onOpenChange={onListingOpenChange}
          headingRef={listingHeadingRef}
          sectionRef={listingSectionRef}
        />
      )}

      {/* 4. Trạng thái từng môn & Theo mã và phần: thu gọn khi tất cả đạt, tự mở khi có lỗi/cảnh báo */}
      {states && states.length > 0 && (
        <SectionStates
          states={states}
          allPassed={sectionStatesAllPassed}
          open={sectionStatesOpen}
          onOpenChange={onSectionStatesOpenChange}
          headingRef={sectionStatesHeadingRef}
          sectionRef={sectionStatesSectionRef}
        />
      )}
      {states && unitRows.length > 0 && (
        <UnitTable
          rows={unitRows}
          allPassed={unitTableAllPassed}
          open={unitTableOpen}
          onOpenChange={onUnitTableOpenChange}
          headingRef={unitTableHeadingRef}
          sectionRef={unitTableSectionRef}
        />
      )}
    </div>
  );
}

function GroupingControl({
  grouping,
  onChange,
}: {
  grouping: IssueGrouping;
  onChange: (value: IssueGrouping) => void;
}) {
  const t = useTranslations("exams.review.findings");
  const labelId = useId();
  return (
    <Tabs variant="segmented" value={grouping} onValueChange={(value) => onChange(value as IssueGrouping)}>
      <div className="flex flex-wrap items-center gap-2">
        <span className="text-caption font-semibold text-text-secondary" id={labelId}>
          {t("groupBy.label")}
        </span>
        <TabsList aria-labelledby={labelId} className="max-w-xs">
          <TabsTrigger value="subject">{t("groupBy.subject")}</TabsTrigger>
          <TabsTrigger value="code">{t("groupBy.code")}</TabsTrigger>
        </TabsList>
      </div>
    </Tabs>
  );
}

function GroupedStructureIssues({
  exam,
  issues,
  grouping,
  blocking,
  parts,
  quotas,
  combinations,
}: {
  exam: ExamDetail;
  issues: CheckIssue[];
  grouping: IssueGrouping;
  blocking: boolean;
  parts?: readonly ExamPart[];
  quotas?: readonly ExamQuota[];
  combinations?: readonly StructureCombination[];
}) {
  const t = useTranslations("exams.review.findings");
  const lookup = useLookup();
  const groups = useMemo(() => groupIssues(issues, grouping), [issues, grouping]);
  if (issues.length === 0) return null;

  return (
    <ul className="m-0 flex list-none flex-col gap-3 p-0">
      {groups.map((group) => (
        <li key={group.key} className="flex flex-col gap-2">
          <span className="text-label font-semibold text-text">
            {group.value === null
              ? t(grouping === "subject" ? "wholeExam" : "noCode")
              : grouping === "subject"
                ? lookup.subject(group.value)
                : t("codeGroup", { code: group.value })}
          </span>
          <ul className="m-0 flex list-none flex-col gap-2 p-0">
            {group.issues.map((issue) => (
              <IssueRow
                key={`${group.key}:${issue.key}`}
                exam={exam}
                issue={issue}
                blocking={blocking}
                parts={parts}
                quotas={quotas}
                combinations={combinations}
              />
            ))}
          </ul>
        </li>
      ))}
    </ul>
  );
}

function IssueRow({
  exam,
  issue,
  blocking,
  parts,
  quotas,
  combinations,
}: {
  exam: ExamDetail;
  issue: CheckIssue;
  blocking: boolean;
  parts?: readonly ExamPart[];
  quotas?: readonly ExamQuota[];
  combinations?: readonly StructureCombination[];
}) {
  const t = useTranslations("exams.review.findings");
  const tMapid = useTranslations("exams.mapidRules.issue");
  const tQuota = useTranslations("exams.examQuota");
  const issueNode = useIssueNode(exam, true);
  const lookup = useLookup();
  const openId = useId();
  const messageId = useId();
  const message = issueNode(issue);
  const isQuotaDeviation = issue.code === "EXAM_QUOTA_DEVIATION";
  const matchedQuota = isQuotaDeviation ? findExamQuotaForIssue(issue, quotas) : null;
  const effectiveParts = parts && parts.length > 0 ? parts : exam.parts;
  const ruleHref = issueRuleHref(exam.id, issue);
  const rowHref = ruleHref ? null : reviewRowHref(exam.id, issue, effectiveParts);
  const quotaHref = issueQuotaHref(exam.id, issue, quotas);
  const yearsHref = issue.code === "YEARS_UNCONFIRMED" ? `${examTabHref(exam.id, "general")}?field=yearsConfirmed` : null;
  const rawHref = yearsHref ?? ruleHref ?? quotaHref ?? rowHref ?? issueStructureHref(exam.id, issue);
  const href = rawHref ? withFromReview(rawHref) : null;
  const where = findBlockContext(exam, issue.blockId);
  const partName = issue.partName ?? where?.part.name ?? exam.parts.find((part) => part.id === issue.partId)?.name ?? null;
  const blockName = issue.blockName ?? where?.block.name ?? null;
  // Tên phần và khối của mẫu là nội dung đề; tên môn theo danh mục ở ngoài vùng đó.
  const location = [
    partName ? <ExamName>{partName}</ExamName> : null,
    issue.subjectCode ? lookup.subject(issue.subjectCode) : null,
    blockName ? <ExamName>{blockName}</ExamName> : null,
  ].filter(Boolean);
  const affected = issue.affectedCodes ?? [];
  const tone = issue.severity === "ERROR" ? "border-danger/30" : "border-warning/30";
  return (
    <li
      tabIndex={blocking ? -1 : undefined}
      data-blocking-error-item={blocking ? `structure:${issue.key}` : undefined}
      className={cn(
        CHECK_SCROLL_MARGIN_CLASS,
        "flex flex-col gap-1.5 rounded-lg border bg-surface p-3 outline-hidden",
        tone,
        blocking && CHECK_ERROR_HIGHLIGHT_CLASSES,
      )}
    >
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="flex min-w-0 flex-1 flex-col gap-0.5">
          <p id={messageId} className="m-0 text-body text-text">
            {isQuotaDeviation && (
              <ExamQuotaScopePrefix
                quota={matchedQuota}
                parts={effectiveParts}
                combinations={combinations}
                subjectName={lookup.subject}
              />
            )}
            {message}
          </p>
          {isQuotaDeviation && (
            <ExamQuotaDeviationHint
              issue={issue}
              quota={matchedQuota}
              parts={effectiveParts}
              subjectName={lookup.subject}
              examId={exam.id}
            />
          )}
        </div>
        {href && (
          <Button asChild variant="link" size="sm">
            <Link
              id={openId}
              href={href}
              scroll={rowHref ? false : undefined}
              aria-label={
                ruleHref
                  ? labelBeforeName(tMapid, "goToRuleAria", "issue")
                  : quotaHref
                    ? labelBeforeName(tQuota, "goToQuotaAria", "issue")
                    : labelBeforeName(t, "openAria", "issue")
              }
              aria-labelledby={`${openId} ${messageId}`}
            >
              {ruleHref ? tMapid("goToRule") : quotaHref ? tQuota("goToQuota") : t("open")}
              <ArrowRight />
            </Link>
          </Button>
        )}
      </div>
      {location.length > 0 && (
        <p className="m-0 text-caption text-text-muted">
          {richNodes(t, "location", {
            where: location.map((part, index) => (
              <Fragment key={index}>
                {index > 0 && " · "}
                {part}
              </Fragment>
            )),
          })}
        </p>
      )}
      {affected.length > 0 && (
        <p className="m-0 flex flex-wrap items-center gap-1.5 text-caption text-text-muted">
          <span>{t("affected")}</span>
          {affected.map((code) => (
            <Badge key={code}>{code}</Badge>
          ))}
        </p>
      )}
    </li>
  );
}

function SectionStates({
  states,
  allPassed,
  open,
  onOpenChange,
  headingRef,
  sectionRef,
}: {
  states: readonly ExamSectionState[];
  allPassed: boolean;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  headingRef?: RefObject<HTMLHeadingElement | null>;
  sectionRef?: RefObject<HTMLElement | null>;
}) {
  const t = useTranslations("exams.review.findings");
  const tState = useTranslations("exams.structure.list.state");
  const lookup = useLookup();
  const subjects = [...new Set(states.map((item) => item.subjectCode ?? ""))];

  return (
    <CollapsibleCheckSection
      id="review-section-states"
      titleId="review-section-states-title"
      tone={allPassed ? "success" : "neutral"}
      title={t("unitsTitle")}
      summary={allPassed ? t("allSubjectsValid", { count: subjects.length }) : undefined}
      open={open}
      onOpenChange={onOpenChange}
      expandLabel={t("viewDetails")}
      collapseLabel={t("collapseDetails")}
      headingRef={headingRef}
      sectionRef={sectionRef}
    >
      <ul className="m-0 flex list-none flex-wrap gap-2 p-0">
        {subjects.map((code) => {
          const state = worstSectionState(states.filter((item) => (item.subjectCode ?? "") === code));
          if (!state) return null;
          return (
            <li key={code} className="flex items-center gap-2 rounded-lg border border-border bg-surface px-3 py-1.5">
              <span className="text-body font-semibold text-text">{code ? lookup.subject(code) : t("wholeExam")}</span>
              <StatusChip tone={SECTION_STATE_TONES[state]}>{tState(state)}</StatusChip>
            </li>
          );
        })}
      </ul>
    </CollapsibleCheckSection>
  );
}

/** Số lỗi hoặc cảnh báo của một dòng; 0 là dấu "–" trung tính, không tô màu cảnh báo cho dòng sạch. */
function CountCell({ value, tone, none }: { value: number; tone: string; none: string }) {
  return value > 0 ? (
    <span className={`block text-right tabular-nums ${tone}`}>{value}</span>
  ) : (
    <span className="block text-right text-text-muted">{none}</span>
  );
}

function UnitTable({
  rows,
  allPassed,
  open,
  onOpenChange,
  headingRef,
  sectionRef,
}: {
  rows: readonly UnitRow[];
  allPassed: boolean;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  headingRef?: RefObject<HTMLHeadingElement | null>;
  sectionRef?: RefObject<HTMLElement | null>;
}) {
  const t = useTranslations("exams.review.findings");
  const tState = useTranslations("exams.structure.list.state");
  const lookup = useLookup();

  const { columns, cards } = useMemo(() => {
    const subjects = (row: UnitRow) => row.subjectCodes.map(lookup.subject).join(" → ");
    const status = (row: UnitRow) =>
      row.state ? <StatusChip tone={SECTION_STATE_TONES[row.state]}>{tState(row.state)}</StatusChip> : null;
    const name = (row: UnitRow) => (row.kind === "code" ? t("unitCode", { code: row.name }) : <ExamName>{row.name}</ExamName>);
    const columns: ColumnDef<UnitRow>[] = [
      {
        id: "name",
        header: t("unitColumns.name"),
        cell: ({ row }) => (
          <span className={`block min-w-32 font-semibold text-text ${row.original.kind === "code" ? "pl-4 font-normal" : ""}`}>
            {name(row.original)}
          </span>
        ),
      },
      { id: "subjects", header: t("unitColumns.subjects"), cell: ({ row }) => <span className="block min-w-48">{subjects(row.original)}</span> },
      { id: "state", header: t("unitColumns.state"), cell: ({ row }) => status(row.original) },
      {
        id: "errors",
        header: () => <span className="block text-right">{t("unitColumns.errors")}</span>,
        cell: ({ row }) => <CountCell value={row.original.errors} tone="text-danger" none={t("none")} />,
      },
      {
        id: "warnings",
        header: () => <span className="block text-right">{t("unitColumns.warnings")}</span>,
        cell: ({ row }) => <CountCell value={row.original.warnings} tone="text-warning" none={t("none")} />,
      },
    ];
    const cards: TableCards<UnitRow> = {
      render: (row) => (
        <ListCard
          title={<span className="line-clamp-2">{name(row)}</span>}
          caption={subjects(row)}
          status={status(row)}
          meta={[
            { label: t("unitColumns.errors"), value: String(row.errors) },
            { label: t("unitColumns.warnings"), value: String(row.warnings) },
          ]}
        />
      ),
    };
    return { columns, cards };
  }, [t, tState, lookup]);

  return (
    <CollapsibleCheckSection
      id="review-unit-table"
      titleId="review-unit-table-title"
      tone={allPassed ? "success" : "neutral"}
      title={t("partsTitle")}
      summary={allPassed ? t("allUnitsValid", { count: rows.length }) : undefined}
      open={open}
      onOpenChange={onOpenChange}
      expandLabel={t("viewDetails")}
      collapseLabel={t("collapseDetails")}
      headingRef={headingRef}
      sectionRef={sectionRef}
    >
      <Card padding="none" className="overflow-hidden border-0 shadow-none">
        <Table
          aria-label={t("partsTitle")}
          columns={columns}
          data={[...rows]}
          getRowId={(row) => row.key}
          empty={null}
          cards={cards}
        />
      </Card>
    </CollapsibleCheckSection>
  );
}
