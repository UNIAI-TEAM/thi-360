"use client";

import { Button, FormField, Input, Select } from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import { useEffect, useId, useRef, useState } from "react";
import type { ContentReference, QuestionType } from "@/features/content/types";
import { type BlockField, blockFieldAnchor } from "../components/block-form-fields";
import { isFlexibleSet, isSetBlock, type MatrixAxes, type MatrixOrder, validateBlock } from "../matrix";
import { resizeSets } from "../components/block-form";
import { BlockConditions, type ExtraCondition } from "../components/block-conditions";
import { BlockMatrixEditor, type MatrixLabels } from "../components/block-matrix-editor";
import { useDifficultyBudget } from "../components/difficulty-budget-cells";
import { BlockNumberInput } from "../components/block-number-input";
import { ChoiceCardGroup } from "../components/choice-card-group";
import { BlockSetConditions } from "../components/block-set-conditions";
import { BlockSwitches } from "../components/block-switches";
import { AudioChip, sectionAudio } from "../components/block-row-metrics";
import { ExamName, richNodes } from "../components/exam-review-shared";
import { KnowledgeScopeField } from "../components/knowledge-scope-field";
import { MapidRulesTable } from "../components/mapid-rules-table";
import { LOCKED_FIELD } from "../components/locked-field";
import { TopicQuotaTable, type TopicQuotaServerError } from "../components/topic-quota-table";
import { mapidViewMode } from "../mapid-rules";
import { configuredCount, configuredSets, resolveCounts, rowMatrixBlock, type ResolvedCounts } from "../row-counts";
import { allowedAnswerTypes } from "../structure-rules";
import type { BlockMatrix, ExamKindStructureRules, ExamSection, ExamTemplate, MapidRule, QuestionBlock } from "../types";
import type { KindPanelProps, KindRowPanel } from "./kind-panel-types";
import { LockReason } from "./lock-reason";
import { CountPercentInput } from "./count-percent-input";
import { percentToCount } from "./percent";
import type { RawInputStore } from "./raw-input-store";
import { COUNT_FIELD, SPLIT_FIELD } from "./row-fields";
import { RowSplitPanel } from "./row-split-panel";
import type { SplitState } from "./row-split";
import { followsKindRules, type SubjectFormEntry } from "./registry";
import {
  blankMatrix,
  dimensionDeclared,
  gradeVisible,
  lockReasonsOf,
  modePatch,
  modeReadOnly,
  type MatrixDimensionKey,
  pruneMatrix,
  rowAnswerType,
  rowLocks,
  type RowContext,
} from "./row-list-model";

const POSITION_PAIRS: Readonly<Record<string, "EDITABLE" | "TEMPLATE">> = { "SP2E:ANH": "EDITABLE", "VSAT:ANH": "TEMPLATE", "TSA:VAN": "EDITABLE" };
/** SP2E và SPT gọi phạm vi theo chủ đề là "Theo mạch kiến thức". */
const STRAND_KINDS: readonly string[] = ["SP2E", "SPT"];

/** Điều khiển nhận focus trong ô được điều hướng tới. */
const CONTROLS = "input:not([disabled]), button:not([disabled]), select:not([disabled]), textarea:not([disabled])";

interface RowEditorProps {
  block: QuestionBlock;
  section: ExamSection;
  kindCode: string;
  entry: SubjectFormEntry;
  position: number;
  total: number;
  context: RowContext;
  template: ExamTemplate | null;
  axes: MatrixAxes;
  labels: MatrixLabels;
  reference: ContentReference;
  topicError: TopicQuotaServerError;
  onChange: (patch: Partial<QuestionBlock>) => void;
  onRules: (rules: MapidRule[]) => void;
  onClose: () => void;
  /** Tăng mỗi lần điều hướng báo lại đúng dòng đang mở: màn đặt focus lại vào tiêu đề. */
  focusNonce: number;
  sectionCount: number | null;
  /** Số câu của môn để tính ngân sách độ khó (môn nhiều trường hợp: số lớn nhất). */
  budgetCount: number | null;
  rawInputs: RawInputStore;
  split: SplitState;
  onSplit: (parts: number[]) => void;
  /** Ô của màn sửa nhận focus khi điều hướng báo lỗi tại ô (`data-form-field`); `null`: tiêu đề của màn. */
  focusField: string | null;
  counts?: ResolvedCounts;
  rules?: ExamKindStructureRules | null;
  RowPanel?: KindRowPanel;
  panelProps?: KindPanelProps;
  /** `SubjectPanels.ownsSetEditor`: dòng chùm để `RowPanel` vẽ ô chùm và điều kiện theo vị trí câu con. */
  ownsSetEditor?: boolean;
}

export function RowEditor({ block, section, kindCode, entry, position, total, context, template, axes, labels, reference, topicError, onChange, onRules, onClose, focusNonce, sectionCount, budgetCount, rawInputs, split, onSplit, focusField, counts, rules = null, RowPanel, panelProps, ownsSetEditor = false }: RowEditorProps) {
  const t = useTranslations("exams.subjectForm.rows.editor");
  const tTsa = useTranslations("exams.tsa.rows");
  const tBlock = useTranslations("exams.structure.block");
  const tForm = useTranslations("exams.structure.blockForm");
  const tContent = useTranslations("content");
  const tMapid = useTranslations("exams.mapidRules.group");
  const format = useFormatter();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const titleId = useId();
  const lockId = useId();
  const countErrId = useId();
  const setErrId = useId();
  const [droppedSlots, setDroppedSlots] = useState<number[]>([]);
  const [splitOpen, setSplitOpen] = useState(() => rawInputs.get(section.id, block.id, SPLIT_FIELD) !== null);
  const [lastSplitStatus, setLastSplitStatus] = useState(split.status);
  if (split.status !== lastSplitStatus) {
    setLastSplitStatus(split.status);
    if (split.status !== "OPEN") setSplitOpen(false);
  }
  const splitReasonId = useId();
  const anchor = (field: BlockField) => blockFieldAnchor(block.id, field);

  useEffect(() => {
    if (split.status !== "OPEN") rawInputs.clear(section.id, block.id, SPLIT_FIELD);
  }, [split.status, section.id, block.id, rawInputs]);

  // Mở màn (bằng nút Sửa, `?block=`, bấm lỗi) thì focus vào tiêu đề: đích của điều hướng vẽ muộn hơn khung (R1-8), nên màn tự đặt focus.
  useEffect(() => {
    const field = focusField
      ? document.querySelector<HTMLElement>(`[data-form-row-editor="${CSS.escape(block.id)}"] [data-form-field="${CSS.escape(focusField)}"]`)
      : null;
    const raw = rawInputs.get(section.id, block.id, COUNT_FIELD);
    const percentTarget = focusField === COUNT_FIELD && (raw?.code.startsWith("PERCENT:") || raw?.code === "setNotWhole");
    const control = field?.matches(CONTROLS) ? field : (field?.querySelector<HTMLElement>(percentTarget ? 'input[inputmode="decimal"]' : CONTROLS) ?? null);
    (control ?? headingRef.current)?.focus();
  }, [block.id, focusNonce, focusField, rawInputs, section.id]);

  const locks = rowLocks(block, context);
  const reasons = lockReasonsOf(locks);
  const modeLocked = modeReadOnly(locks);
  const kindRules = followsKindRules(entry);
  const order: MatrixOrder = kindRules ? "stored" : "axes";
  const singleTypes = allowedAnswerTypes(rules).filter((type) => type !== "QUESTION_SET" && type !== "CLOZE");
  // Dòng người dùng thêm (R-17): không có trường do mẫu đặt, điểm mỗi câu sửa được.
  const added = entry.rowsEditable === "ADD_AND_REMOVE" && block.templateGroupCode === null;
  const isSet = isSetBlock(block);
  const flexible = isFlexibleSet(block);
  const panelSet = isSet && ownsSetEditor;
  const resolvedCounts = counts ?? resolveCounts(section, sectionCount);
  const resolvedCount = resolvedCounts.of(block.id);
  const configured = configuredCount(block);
  const sets = configuredSets(block);
  const hasPercent = block.questionPercent !== undefined;
  const questionCount = (block.omitted === true ? configured : resolvedCount) ?? configured ?? 0;
  const audio = sectionAudio(section);
  const issues = validateBlock(block, axes);
  const countError = issues.some((issue) => issue.code === "COUNT_NOT_POSITIVE") ? tBlock("errors.countPositive") : undefined;
  const setIssue = issues.find((issue) => issue.code === "SET_SIZE_MISMATCH");
  const lockProps = locks.counts ? { readOnly: true, "aria-readonly": true as const, className: LOCKED_FIELD, "aria-describedby": lockId } : {};
  const typeLabel = (type: QuestionType) => (kindRules && type === "MATCHING" ? tTsa("matchingLabel") : tContent(`questionType.${type}`));
  const answerType = rowAnswerType(block);
  const range = block.positionRange;

  const clearRowRaw = () => {
    rawInputs.clear(section.id, block.id, COUNT_FIELD);
    rawInputs.clear(section.id, block.id, SPLIT_FIELD);
  };
  const setSets = (setCount: number, setSize: number) => {
    clearRowRaw();
    const { patch, dropped } = resizeSets(block, setCount, setSize);
    onChange(patch);
    setDroppedSlots(dropped);
  };

  const budget = useDifficultyBudget({ section, blockId: block.id, count: budgetCount, axes, level: labels.difficulty, rawInputs });
  const dimensionExtra = (dimension: MatrixDimensionKey): ExtraCondition => {
    const grade = dimension === "GRADE";
    const key = grade ? "grade" : "difficulty";
    const declared = dimensionDeclared(block.matrix, dimension).cells > 0;
    const pending = !grade && budget?.pending === true;
    return {
      key,
      label: t(`conditions.${key}.label`),
      hint: t(`conditions.${key}.hint`),
      state: declared || pending ? "added" : "available",
      onRemove: () => {
        if (!grade) budget?.clear();
        const base = block.matrix ?? blankMatrix();
        onChange({ matrix: pruneMatrix({ ...base, [grade ? "byGrade" : "byDifficulty"]: [] } as BlockMatrix) });
      },
      body: (
        <BlockMatrixEditor
          key={`${block.id}-${key}`}
          block={rowMatrixBlock(block, block.matrix ?? blankMatrix(), resolvedCounts)}
          order={order}
          axes={axes}
          labels={labels}
          competencies={[]}
          available={undefined}
          availableState="loading"
          declared={declared}
          budget={grade ? undefined : budget}
          dimensions={[dimension]}
          compact
          onChange={(matrix) => onChange({ matrix: pruneMatrix(matrix) })}
        />
      ),
    };
  };

  const positionKind = POSITION_PAIRS[`${kindCode}:${section.subjectCode}`];
  const positionsLocked = positionKind === "TEMPLATE" || (locks.counts && (block.childConditions ?? []).some((item) => item.answerType !== undefined));
  const mapidMode = mapidViewMode(section);
  const rowRules = entry.mapidFlow === "ROW_RULES";
  const legacyExtras: ExtraCondition[] = [
    {
      key: "scope",
      label: t("conditions.scope.label"),
      hint: t("conditions.scope.hint"),
      state: (block.knowledgeScope?.nodeIds.length ?? 0) > 0 ? "added" : "available",
      onRemove: () => onChange({ knowledgeScope: null }),
      body: (
        <KnowledgeScopeField
          value={block.knowledgeScope}
          onChange={(knowledgeScope) => onChange({ knowledgeScope })}
          inherited={{ scope: section.knowledgeScope }}
          reference={reference}
          subjectCode={section.subjectCode}
          name={block.name}
          anchor={anchor("scope")}
          strand={STRAND_KINDS.includes(kindCode)}
        />
      ),
    },
    {
      key: "topicQuotas",
      label: t("conditions.topicQuotas.label"),
      hint: t("conditions.topicQuotas.hint"),
      state: (block.topicQuotas?.length ?? 0) > 0 ? "added" : "available",
      onRemove: () => onChange({ topicQuotas: [] }),
      body: (
        <TopicQuotaTable
          id={block.id}
          quotas={block.topicQuotas ?? []}
          onChange={(topicQuotas) => onChange({ topicQuotas })}
          total={questionCount}
          levelName={block.name || t("untitled")}
          subjectCode={section.subjectCode}
          reference={reference}
          axes={axes}
          labels={labels}
          serverError={topicError}
          entry={entry.percentEntry === "NONE" ? "COUNT_ONLY" : undefined}
          hideGrade={!gradeVisible(entry)}
        />
      ),
    },
  ];
  const extras: ExtraCondition[] = [
    ...(mapidMode === null ? legacyExtras : []),
    dimensionExtra("DIFFICULTY"),
    ...(gradeVisible(entry) ? [dimensionExtra("GRADE")] : []),
    {
      key: "slots",
      label: t("conditions.slots.label"),
      hint: t("conditions.slots.hint"),
      state: !isSet || flexible ? "unavailable" : (block.slots?.length ?? 0) > 0 ? "added" : "available",
      unavailableHint: t("conditions.slots.unavailable"),
      onRemove: () => onChange({ slots: undefined }),
      body: <BlockSetConditions block={block} reference={reference} subjectCode={section.subjectCode} onChange={onChange} locked={locks.counts} show="slots" />,
    },
    ...(positionKind && !panelSet
      ? [
          {
            key: "positions",
            label: t("conditions.positions.label"),
            hint: t("conditions.positions.hint"),
            state: (block.childConditions?.length ?? 0) > 0 ? ("added" as const) : !isSet || flexible || positionKind === "TEMPLATE" ? ("unavailable" as const) : ("available" as const),
            unavailableHint: positionKind === "TEMPLATE" ? t("conditions.positions.template") : t("conditions.positions.unavailable"),
            removable: !positionsLocked,
            onRemove: () => {
              if (!positionsLocked) onChange({ childConditions: undefined });
            },
            body: (
              <BlockSetConditions
                block={block}
                reference={reference}
                subjectCode={section.subjectCode}
                onChange={onChange}
                locked={locks.counts || positionKind === "TEMPLATE"}
                show="positions"
                allowedTypes={kindRules ? singleTypes : undefined}
                typeLabel={kindRules ? typeLabel : undefined}
              />
            ),
          } satisfies ExtraCondition,
        ]
      : []),
  ];

  // Nhập theo tỷ lệ (R-9): kỳ cho nhập % hiện ô Số câu / Tỷ lệ; số quy ra là số nguyên trên số câu của mục, lưu số câu (không giữ %). Ngữ văn và cặp FULL không dùng ô quy đổi % này.
  const percentRows = entry.percentEntry === "COUNT_OR_PERCENT" && !locks.counts && entry.rowsEditable !== "ADD_AND_REMOVE" && !kindRules;
  const tCount = useTranslations("exams.subjectForm.common.countPercent");
  const rawCount = rawInputs.get(section.id, block.id, COUNT_FIELD);
  const rawSource = rawCount?.code.startsWith("PERCENT:") || rawCount?.code === "setNotWhole" ? "PERCENT" : "COUNT";
  const rawCode = rawCount?.code.replace(/^PERCENT:/, "");
  const countRawError = rawCount
    ? rawCode === "setCountNotWhole"
      ? t("countNotWhole", { count: Number(rawCount.text), size: sets.size ?? 0 })
      : rawCode === "setNotWhole"
        ? tCount("setNotWhole", { count: percentToCount(Number(rawCount.text.replace(",", ".")), sectionCount ?? 0), size: sets.size ?? 0 })
        : tCount("invalidNumber")
    : undefined;
  const trackRaw = (raw: { text: string; code: string; source?: "COUNT" | "PERCENT" } | null) => {
    if (raw) rawInputs.set({ sectionId: section.id, blockId: block.id, field: COUNT_FIELD, text: raw.text, code: raw.source === "PERCENT" ? `PERCENT:${raw.code}` : raw.code });
    else rawInputs.clear(section.id, block.id, COUNT_FIELD);
  };
  const countEntry = sectionCount !== null && sectionCount > 0 ? "COUNT_OR_PERCENT" : "NONE";
  const splitReason = split.status === "LOCKED" && !["rowCounts", "answerType"].includes(split.reason) ? split.reason : null;
  // Dòng chữ chỉ đọc của các trường do mẫu đặt (R-7, R-13): loại câu, số ý, điểm mỗi câu, định dạng đáp án, cách chấm dự kiến.
  const number = (value: number) => format.number(value, { maximumFractionDigits: 4 });
  const factParts: string[] = [];
  if (answerType) factParts.push(typeLabel(answerType));
  const shape = block.itemShape;
  if (shape?.statements) factParts.push(t("facts.statements", { count: shape.statements }));
  if (shape?.leftItems) factParts.push(t("facts.matching", { left: shape.leftItems, right: shape.rightItems ?? 0 }));
  if (shape?.options) factParts.push(t("facts.options", { count: shape.options }));
  if (block.requiredPointsPerQuestion !== null && block.requiredPointsPerQuestion !== undefined) factParts.push(t("facts.points", { points: number(block.requiredPointsPerQuestion), count: block.requiredPointsPerQuestion }));
  if (block.answerFormats && block.answerFormats.length > 0) factParts.push(t("facts.formats", { formats: block.answerFormats.join(", ") }));
  const table = block.expectedScoring?.trueFalseTable;
  if (table && table.length > 0) factParts.push(t("facts.trueFalseTable", { table: table.map(number).join(" · ") }));
  if (block.expectedScoring?.multipleChoiceRule) factParts.push(t(`facts.rule.${block.expectedScoring.multipleChoiceRule}`));
  const facts = !added && !(kindRules && block.templateGroupCode === null) && factParts.length > 0 ? t("facts.line", { facts: factParts.join(" · ") }) : null;
  const showWholeItemNote = kindRules && (answerType === "TRUE_FALSE" || answerType === "MATCHING");

  const setDescribedBy = (base?: string) =>
    [base, locks.counts ? lockId : null, isSet && countError ? countErrId : null, setIssue?.code === "SET_SIZE_MISMATCH" ? setErrId : null].filter(Boolean).join(" ") || undefined;

  return (
    <div
      className="flex flex-col gap-4 rounded-md border border-border border-l-4 border-l-primary-600 bg-surface p-4 shadow-xs sm:p-5"
      data-form-row-editor={block.id}
      aria-labelledby={titleId}
    >
      <div className="flex flex-wrap items-start justify-between gap-3 border-b border-border pb-3">
        <div className="flex min-w-0 flex-col gap-1">
          <h3 id={titleId} ref={headingRef} tabIndex={-1} className="flex flex-wrap items-center gap-2 text-title font-semibold wrap-break-word text-text">
            {richNodes(t, "title", { name: <ExamName key="name">{block.name || t("untitled")}</ExamName> })}
          </h3>
          <p className="flex flex-wrap items-center gap-2 text-caption text-text-muted">
            <span>{t("position", { position, total })}</span>
            {range && <span>{tForm("positionRange", { from: range.from, to: range.to, same: range.from === range.to ? "yes" : "no" })}</span>}
            {audio && <AudioChip audio={audio} />}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {split.status !== "HIDDEN" && (
            <Button
              type="button"
              variant="secondary"
              size="sm"
              disabled={split.status === "LOCKED"}
              aria-expanded={split.status === "OPEN" ? splitOpen : undefined}
              aria-describedby={splitReason ? splitReasonId : undefined}
              onClick={() => setSplitOpen((open) => !open)}
            >
              {t("split")}
            </Button>
          )}
          <Button type="button" variant="secondary" size="sm" onClick={onClose}>
            {t("close")}
          </Button>
        </div>
      </div>

      {reasons.length > 0 && (
        <ul className="flex flex-col gap-1" aria-label={t("lockedList")}>
          {reasons.map((code) => (
            <li key={code}>
              <LockReason code={code} id={code === "rowCounts" ? lockId : undefined} />
            </li>
          ))}
        </ul>
      )}
      {splitReason && <LockReason code={splitReason} id={splitReasonId} />}
      {split.status === "OPEN" && splitOpen && (
        <RowSplitPanel
          block={block}
          units={split.units}
          sectionId={section.id}
          rawInputs={rawInputs}
          onApply={(parts) => {
            setSplitOpen(false);
            onSplit(parts);
          }}
          onCancel={() => setSplitOpen(false)}
        />
      )}

      <div role="group" aria-labelledby={titleId} className="grid grid-cols-[repeat(auto-fill,minmax(min(14rem,100%),1fr))] gap-4">
        <FormField label={tBlock("name")} required error={block.name.trim() ? undefined : tBlock("errors.nameRequired")}>
          {(controlProps) => (
            <Input {...controlProps} data-field={anchor("name")} value={block.name} autoComplete="off" maxLength={200} onChange={(event) => onChange({ name: event.target.value })} />
          )}
        </FormField>
        <ChoiceCardGroup
          variant="pill"
          legend={tForm("mode.legend")}
          value={isSet ? "set" : "single"}
          disabled={modeLocked}
          anchor={anchor("mode")}
          options={[
            { value: "single", label: tForm("mode.single") },
            { value: "set", label: tForm("mode.set") },
          ]}
          onChange={(mode) => {
            clearRowRaw();
            const patch = modePatch(block, mode);
            onChange(
              mode === "single" && kindRules && singleTypes.length > 0 && !singleTypes.includes("SINGLE_CHOICE")
                ? { ...patch, questionType: singleTypes[0] }
                : patch,
            );
          }}
        />
        {kindRules && !isSet && (
          <FormField label={tTsa("answerTypeLabel")}>
            {(controlProps) => (
              <Select
                {...controlProps}
                data-field={anchor("questionType")}
                data-form-field="QUESTION_TYPE"
                disabled={modeLocked}
                value={block.questionType ?? singleTypes[0] ?? "SINGLE_CHOICE"}
                options={singleTypes.map((type) => ({ value: type, label: typeLabel(type) }))}
                onValueChange={(value) => onChange({ questionType: value as QuestionType })}
              />
            )}
          </FormField>
        )}
        {kindRules && isSet && (
          <FormField label={tTsa("childAnswerTypeLabel")}>
            {(controlProps) => (
              <Select
                {...controlProps}
                data-field={anchor("childAnswerType")}
                data-form-field="CHILD_ANSWER_TYPE"
                disabled={modeLocked}
                value={block.childAnswerType ?? "__ANY__"}
                options={[
                  { value: "__ANY__", label: tTsa("childAnswerTypeAny") },
                  ...singleTypes.map((type) => ({ value: type, label: typeLabel(type) })),
                ]}
                onValueChange={(value) => onChange({ childAnswerType: value === "__ANY__" ? null : (value as QuestionType) })}
              />
            )}
          </FormField>
        )}
        {panelSet ? null : isSet && !flexible ? (
          <>
            <FormField label={tBlock("setCount")} required>
              {(controlProps) => (
                <BlockNumberInput
                  {...controlProps}
                  {...lockProps}
                  data-field={anchor("setCount")}
                  data-form-field={percentRows ? undefined : COUNT_FIELD}
                  aria-invalid={countError || setIssue?.code === "SET_SIZE_MISMATCH" ? true : undefined}
                  aria-describedby={setDescribedBy(controlProps["aria-describedby"])}
                  value={sets.count ?? 0}
                  onValueChange={(value) => setSets(value, sets.size ?? 0)}
                />
              )}
            </FormField>
            <FormField label={tBlock("setSize")} required hint={tBlock("setHint", { count: questionCount })}>
              {(controlProps) => (
                <BlockNumberInput
                  {...controlProps}
                  {...lockProps}
                  data-field={anchor("setSize")}
                  aria-invalid={countError || setIssue?.code === "SET_SIZE_MISMATCH" ? true : undefined}
                  aria-describedby={setDescribedBy(controlProps["aria-describedby"])}
                  value={sets.size ?? 0}
                  onValueChange={(value) => setSets(sets.count ?? 0, value)}
                />
              )}
            </FormField>
            {percentRows && (
              <CountPercentInput
                label={t("quantityPercent")}
                entry={countEntry}
                total={sectionCount ?? 0}
                count={questionCount}
                setSize={sets.size}
                fieldName={COUNT_FIELD}
                error={countRawError}
                rawText={rawCount?.text}
                rawSource={rawSource}
                onRawInput={trackRaw}
                onChange={({ count }) => {
                  const size = sets.size ?? 0;
                  if (size > 0 && count % size === 0) setSets(count / size, size);
                  else trackRaw({ text: String(count), code: "setCountNotWhole" });
                }}
              />
            )}
          </>
        ) : hasPercent ? (
          <div data-form-field={COUNT_FIELD} data-testid="row-resolved-count" className="flex flex-col gap-1.5">
            <span className="text-field-label font-medium text-text-secondary">{tTsa("resolvedCountLabel")}</span>
            <p className="flex h-9 items-center rounded-md border border-border bg-subtle px-3 text-body font-medium tabular-nums text-text">
              {resolvedCount === null ? "—" : tTsa("resolvedCountValue", { count: resolvedCount })}
            </p>
            <p className="text-caption text-text-muted">{tTsa("resolvedCountHint", { percent: block.questionPercent! })}</p>
          </div>
        ) : (
          percentRows ? (
            <CountPercentInput
              label={flexible ? tForm("setMode.totalField") : tBlock("questionCount")}
              entry={countEntry}
              total={sectionCount ?? 0}
              count={questionCount}
              setSize={null}
              fieldName={COUNT_FIELD}
              error={countRawError ?? countError}
              rawText={rawCount?.text}
              rawSource={rawSource}
              onRawInput={trackRaw}
              onChange={({ count }) => onChange({ questionCount: count })}
            />
          ) : (
            <FormField label={flexible ? tForm("setMode.totalField") : tBlock("questionCount")} required error={countRawError ?? countError}>
              {(controlProps) => (
                <BlockNumberInput
                  {...controlProps}
                  {...lockProps}
                  data-field={anchor("questionCount")}
                  data-form-field={COUNT_FIELD}
                  aria-describedby={[controlProps["aria-describedby"], locks.counts ? lockId : null].filter(Boolean).join(" ") || undefined}
                  value={configured ?? 0}
                  rawText={rawCount?.code === "invalidNumber" ? rawCount.text : undefined}
                  // Chữ không phải số (R-15): giữ như lỗi nhập thô để chặn lưu, giống ô Số câu / Tỷ lệ.
                  onInvalidChange={(invalid, text) => trackRaw(invalid ? { text, code: "invalidNumber" } : null)}
                  onValueChange={(value) => onChange({ questionCount: value })}
                />
              )}
            </FormField>
          )
        )}
      </div>
      {isSet && !panelSet && countError && (
        <p id={countErrId} role="alert" className="text-caption text-danger">
          {countError}
        </p>
      )}
      {!panelSet && setIssue && setIssue.code === "SET_SIZE_MISMATCH" && (
        <p id={setErrId} role="alert" className="text-caption text-danger">
          {tBlock("errors.setMismatch", { expected: setIssue.expected })}
        </p>
      )}
      {droppedSlots.length > 0 && (
        <p role="status" className="rounded-md border border-info/30 bg-info-bg px-3 py-2 text-body text-info">
          {tForm("slots.dropped", { sets: sets.count ?? 0, list: droppedSlots.join(", ") })}
        </p>
      )}

      {facts && <p className="text-body text-text-secondary" data-template-facts>{facts}</p>}
      {showWholeItemNote && (
        <p data-whole-item-note className="text-caption text-text-secondary">
          {tTsa("wholeItemNote")}
        </p>
      )}

      <BlockSwitches block={block} onChange={onChange} template={template} lockedOmittedAsText />

      {RowPanel && panelProps && <RowPanel {...panelProps} block={block} onBlockChange={onChange} />}

      {rowRules && mapidMode === "MATRIX" && (
        <MapidRulesTable section={section} groups={section.blocks} subjectName={block.name} reference={reference} scope={block.id} onChange={onRules} />
      )}
      {rowRules && mapidMode === "ALL" && <p className="text-caption text-text-muted">{tMapid("allMode")}</p>}

      <BlockConditions
        block={block}
        reference={reference}
        onChange={onChange}
        onAddMapid={() => undefined}
        kinds={added ? ["POINTS", "TAGS"] : ["TAGS"]}
        extras={extras}
        matchingNote={kindRules ? tTsa("wholeItemNote") : undefined}
      />
    </div>
  );
}
