"use client";

import { Button, cn, focusRingInset, HelpPopover, StatusChip } from "@thi360/ui";
import { ChevronRight, TriangleAlert } from "lucide-react";
import { useTranslations } from "next-intl";
import Link from "next/link";
import { useEffect, useId, useMemo, useRef, useState, type ReactNode } from "react";
import { examTabHref } from "../editor-tabs";
import { useExamCheck } from "../review-queries";
import { sectionCheckEvidence, sectionHintKey } from "../section-check-evidence";
import { sectionGroups, sum, type StructureIssue } from "../matrix";
import type { ExamPart, ExamSection, ExamSectionState, StructureCombination } from "../types";
import { findBlock, type StructureSelection } from "./exam-structure-draft";
import { optionLabel, type StructureNames } from "./exam-structure-issues";
import { ExamName } from "./exam-review-shared";

interface ExamStructureListProps {
  examId: string;
  parts: readonly ExamPart[];
  combinations: readonly StructureCombination[];
  sectionStates: readonly ExamSectionState[] | null;
  selection: StructureSelection | null;
  issues: readonly StructureIssue[];
  names: StructureNames;
  onSelect: (selection: StructureSelection) => void;
  /** Hiện mục "Tổng quan bài" (điểm theo môn, chỉ tiêu cấp bài) ở đầu danh sách. */
  showOverview?: boolean;
}

export const SECTION_STATE_TONES = {
  CHECKED: "success",
  NEEDS_CHECK: "warning",
  INCOMPLETE: "danger",
} as const;

export function ExamStructureList({
  examId,
  parts,
  combinations,
  sectionStates,
  selection,
  issues,
  names,
  onSelect,
  showOverview = false,
}: ExamStructureListProps) {
  const t = useTranslations("exams.structure.list");
  const titleId = useId();
  const [readCheck, setReadCheck] = useState(false);
  const { data: check } = useExamCheck(examId, readCheck);
  const evidence = useMemo(() => sectionCheckEvidence(check, parts), [check, parts]);
  const listRef = useRef<HTMLOListElement | null>(null);

  // Khối đang mở thì môn chứa khối là mục đang mở của danh sách (nhóm lấy câu soạn trong vùng (c), không có dòng riêng).
  const blockSectionId = selection?.kind === "block" ? (findBlock(parts, selection.blockId)?.section.id ?? null) : null;

  const partHasIssue = (partId: string) =>
    issues.some((issue) => issue.code !== "BLOCK" && ("partId" in issue ? issue.partId : issue.location.partId) === partId);
  const sectionHasIssue = (sectionId: string) =>
    issues.some((issue) => (issue.code === "BLOCKS_TOTAL" || issue.code === "BLOCK") && issue.location.sectionId === sectionId);
  const reserveWarning = Boolean(sectionStates?.length && issues.length);
  const hasOptionGroups = parts.some((part) => part.mode === "CHOICE" && !part.codeSource);

  // Mục đang mở luôn nhìn thấy được trong danh sách cuộn (R-04: bấm lỗi từ vùng (d) nhảy tới đúng mục).
  useEffect(() => {
    const current = listRef.current?.querySelector("[aria-current='true']");
    (current?.closest("[data-section-row]") ?? current)?.scrollIntoView({ block: "nearest" });
  }, [selection]);

  // Điều hướng bằng phím trong vùng danh sách: mũi tên lên/xuống qua các mục, Home/End tới đầu/cuối.
  const onKeyDown = (event: React.KeyboardEvent<HTMLOListElement>) => {
    if (!["ArrowDown", "ArrowUp", "Home", "End"].includes(event.key)) return;
    if (!(event.target instanceof HTMLElement) || !event.target.closest("[data-list-item]")) return;
    const items = Array.from(listRef.current?.querySelectorAll<HTMLElement>("[data-list-item]") ?? []);
    if (items.length === 0) return;
    event.preventDefault();
    const active = document.activeElement as HTMLElement | null;
    const index = items.findIndex((item) => item === active || item.contains(active));
    const next =
      event.key === "Home"
        ? items[0]
        : event.key === "End"
          ? items[items.length - 1]
          : items[Math.min(items.length - 1, Math.max(0, index + (event.key === "ArrowDown" ? 1 : -1)))];
    next?.focus();
  };

  const renderSection = (part: ExamPart, optionId: string | null, section: ExamSection, showSubject: boolean) => {
    const subject = names.subject(section.subjectCode);
    const state = sectionStates?.find((item) => item.sectionId === section.id)?.state ?? null;
    const fact = evidence.get(section.id);
    const hasIssue = sectionHasIssue(section.id);
    const hint = state && t(`hint.${sectionHintKey(state, check, fact, hasIssue)}`, { count: fact?.errors ?? 0 });
    const current = (selection?.kind === "section" && selection.sectionId === section.id) || blockSectionId === section.id;
    const select = () => onSelect({ kind: "section", sectionId: section.id });
    const label = showSubject || section.choiceGroup ? subject : t("sectionOf", { subject });
    const meta = section.questionCount === null ? t("sectionCountVaries") : t("blockCount", { count: section.questionCount });
    const warning = hasIssue ? t("hasIssue") : null;
    const name = <span className="text-caption font-semibold">{label}</span>;
    if (!state || !hint) {
      return (
        <li key={section.id} className="flex flex-col gap-0.5">
          <ListItemButton current={current} onClick={select} meta={meta} warning={warning} reserveWarning={reserveWarning}>{name}</ListItemButton>
        </li>
      );
    }
    return (
      <li key={section.id} data-section-row className={cn(
        listItemClasses(current), "relative isolate grid grid-cols-1 justify-items-start gap-y-1",
        // Môn trong phương án đã thụt thêm pl-2 và một nét viền; căn môn trực tiếp cùng mép đó.
        hasOptionGroups && (part.mode !== "CHOICE" || part.codeSource) && "border-l border-transparent pl-4",
      )}>
        <button
          type="button"
          data-list-item
          aria-current={current || undefined}
          aria-label={[label, meta, warning].filter(Boolean).join(" ")}
          onClick={select}
          className="grid w-full grid-cols-[minmax(0,1fr)_auto] items-baseline gap-x-1.5 text-left wrap-anywhere after:absolute after:inset-0 after:rounded-md focus-visible:outline-hidden focus-visible:after:outline-3 focus-visible:after:-outline-offset-3 focus-visible:after:outline-primary-text"
        >
          {name}
          <span className="inline-flex items-center gap-1.5">
            <ListItemDetails current={current} meta={meta} warning={warning} reserveWarning={reserveWarning} />
          </span>
        </button>
        <HelpPopover
          triggerClassName="relative z-10 min-h-0 pointer-coarse:after:absolute pointer-coarse:after:inset-x-0 pointer-coarse:after:-inset-y-2.5"
          label={t("hint.label", { state: t(`state.${state}`), subject })}
          description={state === "NEEDS_CHECK" ? `${hint} ${t("hint.checkAction")}` : hint}
          onShow={state === "CHECKED" ? undefined : () => setReadCheck(true)}
          action={state !== "CHECKED" && (
            <Button asChild variant="link" size="sm" className="h-auto p-0">
              <Link href={examTabHref(examId, "review")}>{t("hint.open")}</Link>
            </Button>
          )}
        >
          <StatusChip tone={SECTION_STATE_TONES[state]}>{t(`state.${state}`)}</StatusChip>
        </HelpPopover>
      </li>
    );
  };

  const renderCodedPart = (part: ExamPart) => {
    const pool = part.subjectPool ?? [];
    const codes = combinations.filter((item) => item.partId === part.id || item.partId === null);
    return (
      <div className="flex flex-col gap-2 pl-2">
        <ol className="flex flex-col gap-1">
          {pool.map((section) => renderSection(part, null, section, pool.length > 1))}
        </ol>
        {codes.length > 0 && (
          <div className="flex flex-col gap-1 border-l border-border pl-2">
            <span className="pl-1 text-label font-medium text-text-muted">{t("codesReadonly")}</span>
            <ul className="flex flex-col gap-1">
              {codes.map((item) => (
                <li
                  key={item.code}
                  className="flex flex-wrap items-center gap-x-1.5 rounded-md px-2 py-1 text-caption text-text"
                >
                  <span className="font-semibold">{item.code}</span>
                  <ChevronRight aria-hidden className="size-3 text-text-muted" />
                  <span>{item.subjectCodes.map(names.subject).join(" – ")}</span>
                  {item.missingSubjects.length > 0 && (
                    <span className="inline-flex items-center gap-1 font-normal text-danger">
                      <TriangleAlert aria-hidden className="size-3.5" />
                      {t("missingSubjects", { subjects: item.missingSubjects.map(names.subject).join(", ") })}
                    </span>
                  )}
                </li>
              ))}
            </ul>
          </div>
        )}
      </div>
    );
  };

  const renderOption = (part: ExamPart, option: ExamPart["options"][number]) => {
    const choice = option.kind === "SUBJECT_CHOICE";
    const current = selection?.kind === "option" && selection.optionId === option.id;
    const header = (
      <span className="flex flex-wrap items-center gap-x-1.5 pl-1 text-label font-medium text-text">
        {option.kind === "BRANCH" || choice ? <ExamName>{optionLabel(option, names)}</ExamName> : optionLabel(option, names)}
        {choice && (
          <span className={cn("text-caption font-normal", current ? "text-text" : "text-text-muted")}>
            {t("pickSubjects", { count: option.chooseSubjects ?? 0 })}
          </span>
        )}
        {!choice && option.expertConfirmed === false && (
          <span className="inline-flex items-center gap-1 text-caption font-normal">
            <TriangleAlert aria-hidden className="size-3.5 text-warning" />
            {t("expertPending")}
          </span>
        )}
      </span>
    );
    return (
      <li key={option.id} className="flex flex-col gap-0.5 border-l border-border pl-2">
        {choice ? (
          <ListItemButton
            current={current}
            onClick={() => onSelect({ kind: "option", partId: part.id, optionId: option.id })}
            subtle
          >
            {header}
          </ListItemButton>
        ) : (
          header
        )}
        <ol className="flex flex-col gap-1">
          {option.sections.map((section) => renderSection(part, option.id, section, option.sections.length > 1))}
        </ol>
      </li>
    );
  };

  return (
    <div className="flex flex-col border-b border-border bg-subtle/20 lg:border-r lg:border-b-0">
      <nav aria-labelledby={titleId} className="flex min-h-0 flex-col lg:sticky lg:top-4 lg:max-h-[calc(100dvh-5.5rem)]">
        <div className="flex items-baseline justify-between gap-2 border-b border-border px-4 py-3">
          <h2 id={titleId} className="text-title font-semibold text-text">
            {t("title")}
          </h2>
          <span className="text-caption text-text-muted tabular-nums">
            {t("summary", { parts: parts.length, count: sum(parts.map((part) => part.questionCount)) })}
          </span>
        </div>
        <ol
          ref={listRef}
          onKeyDown={onKeyDown}
          className="scroll-shadows-y flex min-h-0 flex-col gap-3 overflow-y-auto p-2.5"
        >
          {showOverview && (
            <li className="flex flex-col gap-1 border-b border-border/70 pb-2">
              <ListItemButton current={selection?.kind === "exam"} onClick={() => onSelect({ kind: "exam" })} strong>
                {t("overview")}
              </ListItemButton>
            </li>
          )}
          {parts.map((part) => (
            <li key={part.id} className="flex flex-col gap-1">
              <ListItemButton
                current={selection?.kind === "part" && selection.partId === part.id}
                onClick={() => onSelect({ kind: "part", partId: part.id })}
                meta={t("partMeta", {
                  count: part.questionCount,
                  minutes: part.durationMinutes ?? 0,
                  hasMinutes: part.durationMinutes === null ? "no" : "yes",
                })}
                warning={partHasIssue(part.id) ? t("hasIssue") : null}
                reserveWarning={reserveWarning}
                strong
              >
                <ExamName>{part.name}</ExamName>
              </ListItemButton>
              {part.codeSource ? (
                renderCodedPart(part)
              ) : part.mode === "CHOICE" ? (
                <ol className="flex flex-col gap-2 pl-2">
                  {part.sections.length > 0 && (
                    <li className="flex flex-col gap-0.5 border-l border-border pl-2">
                      <span className="pl-1 text-label font-medium text-text">{t("common")}</span>
                      <ol className="flex flex-col gap-1">
                        {part.sections.map((section) => renderSection(part, null, section, true))}
                      </ol>
                    </li>
                  )}
                  {part.options.length === 0 && <li className="pl-3 text-caption text-text-muted">{t("noOptions")}</li>}
                  {part.options.map((option) => renderOption(part, option))}
                </ol>
              ) : (
                <ol className="flex flex-col gap-1 pl-2">
                  {sectionGroups(part)[0]!.sections.map((section) =>
                    renderSection(part, null, section, part.sections.length > 1),
                  )}
                </ol>
              )}
            </li>
          ))}
        </ol>
      </nav>
    </div>
  );
}

function listItemClasses(current: boolean, subtle = false) {
  return cn(
    "w-full rounded-md px-2 py-1.5 text-left text-body text-text hover:bg-subtle",
    current ? "bg-primary-100 text-primary shadow-[inset_2px_0_0_var(--accent)]" : subtle && "bg-subtle/60",
  );
}

interface ListItemDetailsProps {
  current: boolean;
  meta?: string;
  warning?: string | null;
  reserveWarning?: boolean;
}

function ListItemButton({
  current,
  onClick,
  meta,
  warning,
  reserveWarning,
  strong = false,
  subtle = false,
  children,
}: ListItemDetailsProps & {
  onClick: () => void;
  strong?: boolean;
  /** Mục là tiêu đề một nhóm con (phương án chọn môn): nền nhạt hơn mục thường. */
  subtle?: boolean;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      data-list-item
      aria-current={current || undefined}
      onClick={onClick}
      className={cn(listItemClasses(current, subtle), "flex flex-wrap items-center gap-x-1.5 gap-y-0.5", focusRingInset)}
    >
      <span className={cn("min-w-0 flex-1 break-words", strong ? "font-semibold" : "font-medium")}>{children}</span>
      <ListItemDetails current={current} meta={meta} warning={warning} reserveWarning={reserveWarning} />
    </button>
  );
}

function ListItemDetails({ current, meta, warning, reserveWarning }: ListItemDetailsProps) {
  return (
    <>
      {meta && <span className={cn("shrink-0 text-caption", current ? "text-text" : "text-text-muted")}>{meta}</span>}
      {warning ? (
        <span className="inline-flex shrink-0 items-center gap-1 text-caption">
          <TriangleAlert aria-hidden className="size-3.5 text-warning" />
          <span className="sr-only">{warning}</span>
        </span>
      ) : reserveWarning && <span aria-hidden className="w-3.5 shrink-0" />}
    </>
  );
}
