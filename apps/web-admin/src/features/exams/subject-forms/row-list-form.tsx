"use client";

import { Badge, Button, cn, IconButton, useListFlip } from "@thi360/ui";
import { useQueryClient } from "@tanstack/react-query";
import { ArrowDown, ArrowUp, Copy, X } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { flushSync } from "react-dom";
import { Fragment, useEffect, useEffectEvent, useId, useRef, useState } from "react";
import type { QuestionType } from "@/features/content/types";
import { formatDisplayScore, roundScoreForDisplay } from "../display-number";
import { answerQuotaKey } from "../answer-quota-plan";
import { AudioChip, sectionAudio } from "../components/block-row-metrics";
import { ExamName, labelBeforeName, richNodes } from "../components/exam-review-shared";
import { KnowledgeScopeField } from "../components/knowledge-scope-field";
import { MapidLegacyNotice, MapidSection } from "../components/mapid-section";
import { FRAME_WIDE_CELL, ScrollableTable } from "../components/scrollable-table";
import { EXAMS_QUERY_KEYS } from "../keys";
import { AddRowButton } from "../components/add-row-button";
import { findSection } from "../components/exam-structure-draft";
import { addLiteratureRow, newLiteratureRow, omittedWhenSaved, removableRow, removeLiteratureRow, rowAddState } from "../literature-rows";
import { MAPID_RULE_TARGET_EVENT, mapidViewMode } from "../mapid-rules";
import { isFlexibleSet, isSetBlock, type MatrixOrder } from "../matrix";
import { configuredCount, configuredSets, resolveCounts } from "../row-counts";
import { maxPartRows } from "../structure-rules";
import { sectionCaseCounts, subjectAllocation } from "../subject-matrix";
import type { ExamDetail, ExamTemplate, QuestionBlock } from "../types";
import type { SubjectFormRendererProps } from "./form-renderers";
import { KIND_PANELS, panelsFor } from "./kind-panels";
import type { KindPanelProps } from "./kind-panel-types";
import { ROW_TARGET_EVENT } from "./navigation";
import { LockReason } from "./lock-reason";
import { ReferenceBlock } from "./reference-block";
import { RowEditor } from "./row-editor";
import { COUNT_FIELD, SPLIT_FIELD } from "./row-fields";
import { conditionSummary, lockReasonsOf, readRow, rowAnswerType, rowFigures, rowLocks, writeRow, type RowContext } from "./row-list-model";
import { addFullRow, canRemoveFullRow, duplicateFullRow, moveFullRow, newFullRow, partRowLimitReached, removeFullRow } from "./row-operations";
import { replaceWithSplit, splitBlock, splitState } from "./row-split";
import { followsKindRules, rowsWithoutDefaultConditions, subjectFormFor } from "./registry";
import { SubjectFormHeader } from "./subject-form-header";
import { SubjectTargetField } from "./subject-target-field";

export function RowListForm({
  context,
  subjectName,
  axes,
  labels,
  reference,
  onChange,
  headerAction,
  examId,
  template: propTemplate,
  topicError = null,
  examKind = null,
  examQuotas = [],
  onExamQuotas,
  rawInputs,
  baselineParts,
  rules = null,
  scope,
  onTarget,
  kindPanels = KIND_PANELS,
}: SubjectFormRendererProps) {
  const t = useTranslations("exams.subjectForm.rows");
  const format = useFormatter();
  const tTsa = useTranslations("exams.tsa.rows");
  const tSubject = useTranslations("exams.structure.subject");
  const tContent = useTranslations("content");
  const tForm = useTranslations("exams.structure.blockForm");
  const tFormat = useTranslations("exams.structure.blockForm.conditions.answerFormats.format");
  const tBlock = useTranslations("exams.structure.block");
  const queryClient = useQueryClient();
  const rootRef = useRef<HTMLDivElement>(null);
  const tableId = useId();
  const addButtonRef = useRef<HTMLButtonElement>(null);
  const closeFocusRafRef = useRef<number | null>(null);
  const moveFocusRafRef = useRef<number | null>(null);
  const [openId, setOpenId] = useState<string | null>(null);
  const [focusNonce, setFocusNonce] = useState(0);
  const [focusField, setFocusField] = useState<string | null>(null);
  const { section, part, option } = context;
  const kindCode = examKind ?? "";
  const entry = subjectFormFor(kindCode, section.subjectCode);
  const saved = baselineParts ? (findSection(baselineParts, section.id)?.section ?? null) : null;

  const cancelCloseFocus = () => {
    if (closeFocusRafRef.current !== null) {
      cancelAnimationFrame(closeFocusRafRef.current);
      closeFocusRafRef.current = null;
    }
  };

  // Bài và mẫu đã nằm trong bộ nhớ đệm của khung (view tải trước khi vẽ môn): đọc thẳng, không đăng ký truy vấn nên mở môn không thêm request.
  const exam = queryClient.getQueryData<ExamDetail>(EXAMS_QUERY_KEYS.detail(examId));
  const template =
    propTemplate ??
    queryClient.getQueryData<ExamTemplate[]>(EXAMS_QUERY_KEYS.templates())?.find((item) => item.code === exam?.templateCode) ??
    null;
  const effectiveScope = scope ?? exam?.scope ?? "FULL";
  const literatureSync = entry?.literatureSync === true && exam?.buildMode !== "REVIEW";
  const kindRules = entry ? followsKindRules(entry) : false;
  const rowContext: RowContext = { scope: effectiveScope, reviewMode: exam?.buildMode === "REVIEW", template };

  const openRow = useEffectEvent((blockId: string, field: string | null) => {
    if (!readRow(section, blockId)) return false;
    cancelCloseFocus();
    setOpenId(blockId);
    setFocusField(field);
    setFocusNonce((nonce) => nonce + 1);
    return true;
  });
  useEffect(() => {
    const root = rootRef.current;
    if (!root) return;
    const onTarget = (event: Event) => {
      const { blockId, field } = (event as CustomEvent<{ blockId: string; field: string | null }>).detail;
      if (openRow(blockId, field)) event.preventDefault();
    };
    root.addEventListener(ROW_TARGET_EVENT, onTarget);
    return () => {
      root.removeEventListener(ROW_TARGET_EVENT, onTarget);
      if (closeFocusRafRef.current !== null) {
        cancelAnimationFrame(closeFocusRafRef.current);
        closeFocusRafRef.current = null;
      }
      if (moveFocusRafRef.current !== null) {
        cancelAnimationFrame(moveFocusRafRef.current);
        moveFocusRafRef.current = null;
      }
    };
  }, []);

  const openRule = useEffectEvent((ruleId: string) => {
    const blockId = entry?.mapidFlow === "ROW_RULES" && section.mapidMode === "MATRIX" ? section.mapidRules?.find((rule) => rule.id === ruleId)?.groupId : null;
    return !!blockId && blockId !== openId && openRow(blockId, null);
  });
  useEffect(() => {
    const onRule = (event: Event) => {
      // Vẽ ngay màn sửa dòng để bảng quy tắc của dòng có mặt khi nơi gọi đặt tiêu điểm.
      if (flushSync(() => openRule((event as CustomEvent<string>).detail))) event.preventDefault();
    };
    document.addEventListener(MAPID_RULE_TARGET_EVENT, onRule);
    return () => document.removeEventListener(MAPID_RULE_TARGET_EVENT, onRule);
  }, []);

  const tbodyRef = useRef<HTMLTableSectionElement>(null);
  useListFlip(
    tbodyRef,
    section.blocks.map((block) => block.id),
  );

  if (!entry) return null;

  const mapidMode = mapidViewMode(section);
  const cases = sectionCaseCounts(section, option);
  const count = cases[0] ?? null;
  const budgetCount = cases.at(-1) ?? null;
  const order: MatrixOrder = kindRules ? "stored" : "axes";
  const counts = resolveCounts(section, count);
  // Ngữ văn: số câu của môn là tổng các dòng đang tính nên dòng tạm bỏ qua cũng không vào số đã phân bổ (T-3).
  const allocation = subjectAllocation(
    literatureSync ? { ...section, blocks: section.blocks.filter((block) => block.omitted !== true) } : section,
    axes,
    count,
    kindRules ? { kindHasRules: true, order } : undefined,
  );
  const audio = sectionAudio(section);
  const rowsEditable = exam?.buildMode !== "REVIEW";
  const panels = panelsFor(kindPanels, kindCode, section.subjectCode);
  const panelProps: KindPanelProps | null = panels
    ? {
        section,
        part,
        scope: effectiveScope,
        entry,
        subjectName,
        count,
        counts,
        rules,
        axes,
        labels,
        reference,
        rawInputs,
        onChange,
      }
    : null;
  const typeLabel = (type: QuestionType) => (kindRules && type === "MATCHING" ? tTsa("matchingLabel") : tContent(`questionType.${type}`));
  const tagName = (code: string) => reference.tags.find((tag) => tag.code === code)?.name ?? code;
  const segments = part.displaySegments ?? [];
  const editing = openId === null ? null : readRow(section, openId);
  const editingIndex = editing ? section.blocks.findIndex((block) => block.id === editing.id) : -1;

  const openFromRow = (blockId: string) => {
    if (openId === blockId) {
      closeEditor();
      return;
    }
    cancelCloseFocus();
    setOpenId(blockId);
    setFocusField(null);
  };

  const closeEditor = () => {
    const id = openId;
    cancelCloseFocus();
    setOpenId(null);
    setFocusField(null);
    if (id) {
      closeFocusRafRef.current = requestAnimationFrame(() => {
        closeFocusRafRef.current = null;
        rootRef.current?.querySelector<HTMLElement>(`[data-form-row="${CSS.escape(id)}"] button`)?.focus();
      });
    }
  };

  const kindText = (block: QuestionBlock) => {
    const type = rowAnswerType(block);
    const kind = isSetBlock(block) ? "set" : "single";
    return type ? t(`table.kind.${kind}Of`, { type: typeLabel(type) }) : t(`table.kind.${kind}`);
  };
  const quantityText = (block: QuestionBlock) => {
    const resolved = !kindRules || block.omitted === true ? (configuredCount(block) ?? 0) : counts.of(block.id);
    if (resolved === null) return "—";
    if (!isSetBlock(block)) return t("table.quantity.single", { count: resolved });
    const sets = configuredSets(block);
    if (block.setCountRange || block.setSizeRange) {
      return tTsa("setRangeQuantity", {
        countMin: block.setCountRange?.min ?? sets.count ?? 0,
        countMax: block.setCountRange?.max ?? sets.count ?? 0,
        sizeMin: block.setSizeRange?.min ?? sets.size ?? 0,
        sizeMax: block.setSizeRange?.max ?? sets.size ?? 0,
        total: resolved,
      });
    }
    if (isFlexibleSet(block)) return t("table.quantity.flexible", { count: resolved });
    return t("table.quantity.sets", { sets: sets.count ?? 0, size: sets.size ?? 0, count: resolved });
  };
  const figuresText = (block: QuestionBlock) => {
    const resolved = !kindRules || block.omitted === true ? (configuredCount(block) ?? 0) : counts.of(block.id);
    if (resolved === null) return null;
    const figures = rowFigures({ ...block, questionCount: resolved });
    const pointsText = figures.points === null ? "" : formatDisplayScore(format, figures.points);
    const pointsValue = figures.points === null ? 0 : roundScoreForDisplay(figures.points);
    if (figures.trueFalse) return t("table.figures.trueFalse", { count: figures.questions, statements: figures.statements ?? 0, hasStatements: figures.statements === null ? "no" : "yes", points: pointsText, hasPoints: figures.points === null ? "no" : "yes" });
    return figures.points === null ? null : t("table.figures.plainPoints", { count: figures.questions, points: pointsText, pointsValue });
  };
  const conditionsText = (block: QuestionBlock) => {
    const summary = conditionSummary(block, mapidMode === null ? undefined : section);
    return summary.length === 0 ? t("table.conditions.none") : summary.map((item) => t(`table.conditions.${item.key}`, { count: item.count ?? 0 })).join(" · ");
  };
  const segmentOf = (block: QuestionBlock) => {
    const from = block.positionRange?.from;
    return from === undefined ? null : (segments.find((segment) => from >= segment.fromPosition && from <= segment.toPosition) ?? null);
  };

  const addState = literatureSync ? rowAddState(part, section) : "HIDDEN";
  const fullLimit = maxPartRows(rules);
  const fullPartReached = rowsEditable && partRowLimitReached(part, rules);
  const addRow = () => {
    const row = newLiteratureRow(section, t("newRowName", { index: section.blocks.length + 1 }), rowsWithoutDefaultConditions(kindCode));
    cancelCloseFocus();
    onChange((current) => addLiteratureRow(current, row));
    setOpenId(row.id);
    setFocusField(null);
  };
  const addFull = () => {
    if (fullPartReached) return;
    const row = newFullRow(section, t("newRowName", { index: section.blocks.length + 1 }), rules, rowsWithoutDefaultConditions(kindCode));
    cancelCloseFocus();
    onChange((current) => addFullRow(current, row));
    setOpenId(row.id);
    setFocusField(null);
  };
  const duplicateRow = (blockId: string) => {
    if (fullPartReached) return;
    const result = duplicateFullRow(section, blockId, (name) => tTsa("copyName", { name: name || t("table.untitled") }), entry.rowsPlain);
    if (!result) return;
    cancelCloseFocus();
    onChange(() => result.section);
    setOpenId(result.copy.id);
    setFocusField(null);
  };
  const removeRow = (blockId: string) => {
    for (const raw of rawInputs.list()) {
      if (raw.sectionId === section.id && raw.blockId === blockId) rawInputs.clear(raw.sectionId, raw.blockId, raw.field);
    }
    onChange((current) => removeLiteratureRow(current, blockId, saved));
    if (openId === blockId) setOpenId(null);
    addButtonRef.current?.focus();
  };
  const removeFull = (blockId: string) => {
    if (!canRemoveFullRow(section, blockId)) return;
    const index = section.blocks.findIndex((block) => block.id === blockId);
    const nextBlocks = section.blocks.filter((block) => block.id !== blockId);
    const neighbor = nextBlocks[Math.min(index, nextBlocks.length - 1)];
    for (const raw of rawInputs.list()) {
      if (raw.sectionId === section.id && raw.blockId === blockId) rawInputs.clear(raw.sectionId, raw.blockId, raw.field);
    }
    onChange((current) => removeFullRow(current, blockId));
    if (openId === blockId) setOpenId(null);
    requestAnimationFrame(() => {
      const fallback = neighbor ? rootRef.current?.querySelector<HTMLElement>(`[data-form-row="${CSS.escape(neighbor.id)}"] button`) : null;
      (fallback ?? addButtonRef.current)?.focus();
    });
  };
  const moveRow = (blockId: string, offset: -1 | 1) => {
    const index = section.blocks.findIndex((block) => block.id === blockId);
    const target = index + offset;
    if (index < 0 || target < 0 || target >= section.blocks.length) return;
    onChange((current) => moveFullRow(current, blockId, offset));
    if (moveFocusRafRef.current !== null) cancelAnimationFrame(moveFocusRafRef.current);
    moveFocusRafRef.current = requestAnimationFrame(() => {
      moveFocusRafRef.current = null;
      const selector = offset === -1 ? `[data-row-move-up="${CSS.escape(blockId)}"]` : `[data-row-move-down="${CSS.escape(blockId)}"]`;
      rootRef.current?.querySelector<HTMLElement>(selector)?.focus();
    });
  };

  const quotaKeys = new Set((section.answerQuotas?.items ?? []).map((item) => answerQuotaKey(item)));
  const headerQuotaRows =
    kindRules && count !== null && allocation.answerTypes
      ? allocation.answerTypes.filter((row) => row.term !== undefined || quotaKeys.has(row.key))
      : [];
  const answerQuotaRows =
    headerQuotaRows.length > 0 && count !== null ? (
      <ul aria-label={tTsa("answerQuotasLabel")} data-subject-answer-quotas className="flex flex-wrap gap-2 pl-3">
        {headerQuotaRows.map((row) => {
          const answerType = row.term?.answerType ?? (row.key as QuestionType);
          const formats = row.term?.answerFormats ?? [];
          const operator = row.term?.operator ?? "EXACT";
          const formatText = formats.length > 0 ? ` (${formats.map((format) => tFormat(format)).join(", ")})` : "";
          return (
            <li
              key={row.key}
              data-answer-quota-key={row.key}
              className="inline-flex items-center gap-1.5 rounded-md border border-border bg-subtle/60 px-2.5 py-1 text-caption text-text"
            >
              <span className="font-medium">
                {typeLabel(answerType)}
                {formatText}
              </span>
              <span aria-hidden className="text-text-muted">·</span>
              <span className="font-semibold tabular-nums">
                {tTsa(operator === "AT_LEAST" ? "quotaAtLeast" : "quotaExact", { required: row.quota, count })}
              </span>
            </li>
          );
        })}
      </ul>
    ) : undefined;

  const columns = 5;

  return (
    <div ref={rootRef} className="flex flex-col" data-subject-form="ROWS">
      <SubjectFormHeader
        subjectName={subjectName}
        choiceGroupLabel={section.choiceGroup ? tSubject(`choiceGroup.${section.choiceGroup}`) : null}
        count={count}
        allocated={allocation.allocated}
        allocatedUnresolved={allocation.unresolved}
        targetControl={
          rowsEditable && !literatureSync && !part.codeSource && onTarget ? (
            <SubjectTargetField
              sectionId={section.id}
              value={count}
              rawInputs={rawInputs}
              onChange={(target) => onTarget(target)}
            />
          ) : undefined
        }
        answerQuotaRows={answerQuotaRows}
        examId={examId}
        action={headerAction}
      >
        <section className="flex flex-col gap-3" data-rows-card>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h3 className="text-title font-semibold text-text">{t("table.title")}</h3>
            {audio && <AudioChip audio={audio} />}
          </div>
          {panels && panelProps && <panels.SectionHeaderPanel {...panelProps} />}
          {section.blocks.length === 0 ? (
            <p className="text-body text-text-muted">{t("table.empty")}</p>
          ) : (
            <ScrollableTable label={t("table.caption", { subject: subjectName })} className="rounded-md border border-border">
              <table className="w-full table-auto border-separate border-spacing-0 text-body [&_tbody_tr:last-child>*]:border-b-0">
                <caption className="sr-only">{t("table.caption", { subject: subjectName })}</caption>
                <thead>
                  <tr className="text-left text-caption text-text-muted">
                    <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2 font-semibold whitespace-nowrap">
                      {t("table.columns.order")}
                    </th>
                    <th scope="col" className="min-w-44 border-b border-border bg-subtle px-2.5 py-2 font-semibold">
                      {t("table.columns.name")}
                    </th>
                    <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2 font-semibold whitespace-nowrap">
                      {t("table.columns.quantity")}
                    </th>
                    <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2 font-semibold whitespace-nowrap">
                      {t("table.columns.conditions")}
                    </th>
                    <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2 text-right font-semibold whitespace-nowrap">
                      <span className="sr-only">{t("table.columns.actions")}</span>
                    </th>
                  </tr>
                </thead>
                <tbody ref={tbodyRef}>
                  {section.blocks.map((block, index) => {
                    const segment = segmentOf(block);
                    const previous = index > 0 ? segmentOf(section.blocks[index - 1]!) : null;
                    const showSegment = segment !== null && segment.code !== previous?.code;
                    const locks = rowLocks(block, rowContext);
                    const rowReasons = lockReasonsOf(locks);
                    const slots = (block.slots ?? []).filter((slot) => (slot.tagCodes?.length ?? 0) > 0 || (slot.knowledgeScope?.nodeIds.length ?? 0) > 0);
                    const name = block.name || t("table.untitled");
                    const figures = figuresText(block);
                    const rowType = rowAnswerType(block);
                    const rowNameId = `${tableId}-row-${index}`;
                    const editBtnId = `${tableId}-edit-${index}`;
                    const upBtnId = `${tableId}-up-${index}`;
                    const downBtnId = `${tableId}-down-${index}`;
                    const dupBtnId = `${tableId}-dup-${index}`;
                    const deleteBtnId = `${tableId}-delete-${index}`;
                    const slotsListId = `${tableId}-slots-${index}`;
                    const isOpen = openId === block.id && editing !== null;
                    const rowBorder = isOpen && slots.length === 0 ? "border-b border-primary-200" : "border-b border-border";
                    return (
                      <Fragment key={block.id}>
                        {showSegment && (
                          <tr data-form-segment={segment.code}>
                            <td colSpan={columns} className="border-b border-border bg-subtle/60 px-2.5 py-1.5 text-left text-label font-semibold text-text">
                              <ExamName>{segment.name}</ExamName>
                            </td>
                          </tr>
                        )}
                        <tr
                          data-form-row={block.id}
                          data-flip-key={block.id}
                          className={cn(
                            "transition-colors duration-(--duration-fast) ease-(--ease-out)",
                            isOpen ? "bg-primary-50/70" : "hover:bg-subtle/35",
                          )}
                        >
                          <td className={cn(rowBorder, "px-2.5 py-2.5 align-top text-caption whitespace-nowrap tabular-nums text-text-secondary")}>
                            {block.positionRange ? t("table.range", { from: block.positionRange.from, to: block.positionRange.to, same: block.positionRange.from === block.positionRange.to ? "yes" : "no" }) : index + 1}
                          </td>
                          <th scope="row" className={cn(rowBorder, "min-w-44 px-2.5 py-2.5 align-top text-left font-medium text-text")}>
                            <span className="flex flex-wrap items-center gap-1.5">
                              <span id={rowNameId} data-exam-content>{name}</span>
                              {block.questionType === "ESSAY" && <Badge className="font-medium">{tBlock("manualGrading")}</Badge>}
                              {block.omitted === true && <Badge className="font-medium">{tForm("omittedBadge")}</Badge>}
                              {panels?.RowBadges && panelProps && <panels.RowBadges {...panelProps} block={block} />}
                              {audio && <AudioChip audio={audio} />}
                            </span>
                            <div className="mt-0.5 text-caption font-normal text-text-muted">{kindText(block)}</div>
                            {kindRules && (rowType === "TRUE_FALSE" || rowType === "MATCHING") && (
                              <div data-whole-item-note className="mt-0.5 text-caption font-normal text-text-muted">
                                {tTsa("wholeItemNote")}
                              </div>
                            )}
                            {rowReasons.map((code) => (
                              <LockReason key={code} code={code} className="mt-1 flex" />
                            ))}
                          </th>
                          <td className={cn(rowBorder, "px-2.5 py-2.5 align-top tabular-nums text-text")}>
                            <span className="inline-flex flex-wrap items-center gap-1.5">
                              <span>{quantityText(block)}</span>
                            </span>
                            {figures && (
                              <div data-row-figures className="mt-0.5 text-caption text-text-muted">
                                {figures}
                              </div>
                            )}
                          </td>
                          <td className={cn(rowBorder, "px-2.5 py-2.5 align-top text-caption text-text-secondary")}>{conditionsText(block)}</td>
                          <td className={cn(rowBorder, "px-2.5 py-2 align-top text-right whitespace-nowrap")}>
                            <span className="inline-flex items-center gap-1">
                              <Button
                                id={editBtnId}
                                type="button"
                                variant={isOpen ? "primary" : "secondary"}
                                size="sm"
                                aria-label={labelBeforeName(t, "table.editAria", "name")}
                                aria-labelledby={`${editBtnId} ${rowNameId}`}
                                aria-expanded={openId === block.id}
                                onClick={() => openFromRow(block.id)}
                              >
                                {t("table.edit")}
                              </Button>
                              {rowsEditable && (
                                <>
                                  <IconButton
                                    icon={<ArrowUp />}
                                    id={upBtnId}
                                    data-row-move-up={block.id}
                                    aria-label={labelBeforeName(tTsa, "moveUpAria", "name")}
                                    aria-labelledby={`${upBtnId} ${rowNameId}`}
                                    tooltip={tTsa("moveUpTooltip")}
                                    disabled={index === 0}
                                    className="size-8"
                                    onClick={() => moveRow(block.id, -1)}
                                  />
                                  <IconButton
                                    icon={<ArrowDown />}
                                    id={downBtnId}
                                    data-row-move-down={block.id}
                                    aria-label={labelBeforeName(tTsa, "moveDownAria", "name")}
                                    aria-labelledby={`${downBtnId} ${rowNameId}`}
                                    tooltip={tTsa("moveDownTooltip")}
                                    disabled={index === section.blocks.length - 1}
                                    className="size-8"
                                    onClick={() => moveRow(block.id, 1)}
                                  />
                                  <IconButton
                                    icon={<Copy />}
                                    id={dupBtnId}
                                    data-row-duplicate={block.id}
                                    aria-label={labelBeforeName(tTsa, "duplicateAria", "name")}
                                    aria-labelledby={`${dupBtnId} ${rowNameId}`}
                                    tooltip={fullPartReached ? t("rowLimit", { count: fullLimit }) : tTsa("duplicateTooltip")}
                                    disabled={fullPartReached}
                                    className="size-8"
                                    onClick={() => duplicateRow(block.id)}
                                  />
                                  {literatureSync ? (
                                    <IconButton
                                      tone="danger"
                                      icon={<X />}
                                      id={deleteBtnId}
                                      data-row-delete={block.id}
                                      aria-label={labelBeforeName(t, "deleteAria", "name")}
                                      aria-labelledby={`${deleteBtnId} ${rowNameId}`}
                                      tooltip={
                                        removableRow(section, block.id, saved)
                                          ? labelBeforeName(t, "deleteAria", "name")
                                          : t(block.omitted === true ? "deleteOmitted" : omittedWhenSaved(saved, block.id) ? "deleteSavedOmitted" : "deleteLast")
                                      }
                                      disabled={!removableRow(section, block.id, saved)}
                                      className="size-8"
                                      onClick={() => removeRow(block.id)}
                                    />
                                  ) : (
                                    <IconButton
                                      tone="danger"
                                      icon={<X />}
                                      id={deleteBtnId}
                                      data-row-delete={block.id}
                                      aria-label={labelBeforeName(t, "deleteAria", "name")}
                                      aria-labelledby={`${deleteBtnId} ${rowNameId}`}
                                      tooltip={canRemoveFullRow(section, block.id) ? labelBeforeName(t, "deleteAria", "name") : tTsa("deleteLast")}
                                      disabled={!canRemoveFullRow(section, block.id)}
                                      className="size-8"
                                      onClick={() => removeFull(block.id)}
                                    />
                                  )}
                                </>
                              )}
                            </span>
                          </td>
                        </tr>
                        {slots.length > 0 && (
                          <tr data-form-slots={block.id} className={isOpen ? "bg-primary-50/40" : undefined}>
                            <td className={isOpen ? "border-b border-primary-200" : "border-b border-border"} />
                            <td colSpan={columns - 1} className={cn(isOpen ? "border-b border-primary-200" : "border-b border-border", "px-2.5 py-2")}>
                              <ul
                                id={slotsListId}
                                className="flex flex-wrap gap-x-4 gap-y-1 text-caption text-text-secondary"
                                aria-label={labelBeforeName(t, "table.slotsLabel", "name")}
                                aria-labelledby={`${slotsListId} ${rowNameId}`}
                              >
                                {slots.map((slot) => (
                                  <li key={slot.index} data-form-slot={slot.index} className="min-w-0 wrap-break-word">
                                    {richNodes(t, "table.slot", {
                                      index: slot.index,
                                      tags: <ExamName key="tags">{(slot.tagCodes ?? []).map(tagName).join(", ")}</ExamName>,
                                      hasTags: (slot.tagCodes?.length ?? 0) > 0 ? "yes" : "no",
                                      nodes: slot.knowledgeScope?.nodeIds.length ?? 0,
                                    })}
                                  </li>
                                ))}
                              </ul>
                            </td>
                          </tr>
                        )}
                        {isOpen && editing && editingIndex >= 0 && (
                          <tr data-form-row-editor-row={block.id}>
                            <td colSpan={columns} className="border-b border-border bg-subtle/35 p-0">
                              <div className={cn(FRAME_WIDE_CELL, "admin-subrow-in p-3 sm:p-4")}>
                                <RowEditor
                                  key={editing.id}
                                  block={editing}
                                  section={section}
                                  kindCode={kindCode}
                                  entry={entry}
                                  position={editingIndex + 1}
                                  total={section.blocks.length}
                                  context={rowContext}
                                  template={template}
                                  axes={axes}
                                  labels={labels}
                                  reference={reference}
                                  topicError={topicError}
                                  onChange={(patch) => onChange((current) => writeRow(current, editing.id, patch))}
                                  onRules={(mapidRules) => onChange((current) => ({ ...current, mapidRules }))}
                                  onClose={closeEditor}
                                  focusNonce={focusNonce}
                                  focusField={focusField}
                                  sectionCount={count}
                                  budgetCount={budgetCount}
                                  rawInputs={rawInputs}
                                  split={splitState(editing, section, entry)}
                                  counts={counts}
                                  rules={rules}
                                  RowPanel={panels?.RowPanel}
                                  panelProps={panelProps ?? undefined}
                                  ownsSetEditor={panels?.ownsSetEditor}
                                  onSplit={(parts) => {
                                    rawInputs.clear(section.id, editing.id, COUNT_FIELD);
                                    rawInputs.clear(section.id, editing.id, SPLIT_FIELD);
                                    onChange((current) => {
                                      const parent = readRow(current, editing.id);
                                      return parent ? replaceWithSplit(current, parent.id, splitBlock(parent, parts, undefined, entry.rowsPlain)) : current;
                                    });
                                  }}
                                />
                              </div>
                            </td>
                          </tr>
                        )}
                      </Fragment>
                    );
                  })}
                </tbody>
              </table>
            </ScrollableTable>
          )}
          {literatureSync
            ? addState !== "HIDDEN" && <AddRowButton buttonRef={addButtonRef} label={t("addRow")} full={addState === "FULL"} onAdd={addRow} />
            : rowsEditable && <AddRowButton buttonRef={addButtonRef} label={t("addRow")} full={fullPartReached} limit={fullLimit} onAdd={addFull} />}
          {panels && panelProps && <panels.AnswerQuotas {...panelProps} />}
        </section>

        {mapidMode === null ? (
          <>
            <MapidLegacyNotice section={section} onChange={onChange} />
            {(section.knowledgeScope?.nodeIds.length ?? 0) > 0 && (
              <KnowledgeScopeField
                value={section.knowledgeScope}
                onChange={(knowledgeScope) => onChange((current) => ({ ...current, knowledgeScope }))}
                reference={reference}
                subjectCode={section.subjectCode}
                name={subjectName}
              />
            )}
          </>
        ) : (
          <MapidSection section={section} subjectName={subjectName} reference={reference} onChange={onChange} subjectOnly={entry.mapidFlow === "ROW_RULES"} />
        )}

        <ReferenceBlock
          legacy={mapidMode === null}
          section={section}
          entry={entry}
          axes={axes}
          labels={labels}
          subjectName={subjectName}
          count={count}
          budgetCount={budgetCount}
          rawInputs={rawInputs}
          reference={reference}
          examQuotas={examQuotas}
          onExamQuotas={onExamQuotas}
          topicError={topicError}
          unitSwitch={kindRules ? "none" : "inline"}
          maxPercentDecimals={kindRules ? 1 : undefined}
          matrixUnitSlot={panels && panelProps ? <panels.MatrixUnit {...panelProps} /> : undefined}
          onChange={onChange}
        />
      </SubjectFormHeader>
    </div>
  );
}
