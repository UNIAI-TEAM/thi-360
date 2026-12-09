"use client";

import {
  Button,
  Checkbox,
  Drawer,
  DrawerContent,
  DrawerDescription,
  DrawerFooter,
  DrawerHeader,
  DrawerTitle,
  FormField,
  Input,
  Select,
  StatusChip,
  Switch,
} from "@thi360/ui";
import { CircleAlert, Sparkles } from "lucide-react";
import { useFormatter, useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { formatDisplayScore } from "../display-number";
import { DecimalInput } from "./decimal-input";
import {
  applyBlockPointsRule,
  applyPartTotalRule,
  emptyMultiAnswerTables,
  hasPreservedBlockPoints,
  MAX_LEVEL_UNITS,
  maxPerQuestion,
  missingValues,
  modesForQuestionType,
  parseChoiceSelection,
  previewRuleScore,
  proportionalTables,
  resizeLevels,
  roundPoints,
  ruleForMode,
  splitExact,
  supportsPartTotal,
} from "./model";
import { formatBlockPoints } from "./rule-summary";
import type {
  InputMode,
  KindDefault,
  MultiAnswerConfig,
  RuleTemplate,
  ScoringCell,
  ScoringOverride,
  ScoringRule,
  ScoringStatus,
  SetupMode,
  WrongSelectionPolicy,
} from "./types";

export type EditScope = "KIND_DEFAULT" | "SUBJECT" | "PART";

export interface RuleEditorTarget {
  initialScope: EditScope;
  questionType: string;
  kindCode: string | null;
  setupMode: SetupMode;
  /** Tên môn hiển thị (khi đang sửa ô của môn), null nếu theo phần. */
  unitName: string | null;
  /** Ô đang sửa (null khi bấm Sửa từ bảng Mặc định loại đề). */
  cell: ScoringCell | null;
  /** Mặc định hiện hành của loại đề cho dạng câu này. */
  kindDefault: KindDefault | null;
  /** Quy tắc đang hiệu lực để khởi tạo biểu mẫu. */
  initialRule: ScoringRule | null;
  initialTemplateCode: string | null;
  initialInputMode: InputMode;
  initialPartTotal: number | null;
  initialStatus: ScoringStatus;
  initialSource: string | null;
}

interface RuleEditorDrawerProps {
  target: RuleEditorTarget | null;
  templates: readonly RuleTemplate[];
  savingDefault: boolean;
  onClose: () => void;
  onSaveOverride: (override: ScoringOverride) => void;
  onSaveKindDefault: (payload: {
    kindCode: string;
    questionType: string;
    rule: ScoringRule | null;
    ruleTemplateCode: string | null;
    updateSharedTemplate: boolean;
    status: ScoringStatus;
    source: string | null;
  }) => Promise<void>;
}

export function RuleEditorDrawer({
  target,
  templates,
  savingDefault,
  onClose,
  onSaveOverride,
  onSaveKindDefault,
}: RuleEditorDrawerProps) {
  const t = useTranslations("exams.scoring");
  const key = target
    ? `${target.initialScope}|${target.cell?.cellKey ?? target.questionType}|${target.initialInputMode}`
    : "closed";
  return (
    <Drawer open={target !== null} onOpenChange={(open) => (!open && !savingDefault ? onClose() : undefined)}>
      <DrawerContent closeLabel={t("close")} className="max-w-[580px]" data-testid="scoring-rule-drawer">
        {target ? (
          <RuleEditorBody
            key={key}
            target={target}
            templates={templates}
            savingDefault={savingDefault}
            onClose={onClose}
            onSaveOverride={onSaveOverride}
            onSaveKindDefault={onSaveKindDefault}
          />
        ) : null}
      </DrawerContent>
    </Drawer>
  );
}

function RuleEditorBody({
  target,
  templates,
  savingDefault,
  onClose,
  onSaveOverride,
  onSaveKindDefault,
}: { target: RuleEditorTarget } & Omit<RuleEditorDrawerProps, "target">) {
  const t = useTranslations("exams.scoring");
  const locale = useLocale();
  const format = useFormatter();
  const templateLabel = (tpl: RuleTemplate) => (locale === "en" && tpl.nameEn ? tpl.nameEn : tpl.name);
  const subjectDisplayName = target.unitName ?? target.cell?.subjectCode ?? "";
  const n = (value: number | null) => (value === null ? t("notSet") : formatDisplayScore(format, value));
  const cell = target.cell;
  // Số ý mỗi câu: cấu trúc đề quyết định khi biết; còn lại (mặc định loại đề, ô chưa rõ số ý) người soạn tự chọn qua bảng bậc thang.
  const fixedUnits = cell?.unitsPerQuestion ?? null;
  const defaultUnits = fixedUnits ?? (target.questionType === "TRUE_FALSE" || target.questionType === "MATCHING" ? 4 : 1);

  const [scope, setScope] = useState<EditScope>(target.initialScope);
  const [rule, setRule] = useState<ScoringRule>(() =>
    target.initialRule
      ? {
          ...target.initialRule,
          multiAnswer: target.initialRule.multiAnswer
            ? {
                ...target.initialRule.multiAnswer,
                tables: {
                  ...emptyMultiAnswerTables(),
                  ...target.initialRule.multiAnswer.tables,
                },
              }
            : null,
        }
      : ruleForMode(modesForQuestionType(target.questionType)[0] ?? "FIXED_POINTS", null, defaultUnits),
  );
  const units =
    fixedUnits ?? (rule.mode === "COUNT_TABLE" && rule.levels && rule.levels.length > 1 ? rule.levels.length - 1 : defaultUnits);
  const [templateCode, setTemplateCode] = useState<string | null>(target.initialTemplateCode);
  const [updateSharedTemplate, setUpdateSharedTemplate] = useState(false);
  const [inputMode, setInputMode] = useState<InputMode>(
    target.initialScope === "PART" ? target.initialInputMode : "PER_QUESTION",
  );
  const [partTotal, setPartTotal] = useState<number | null>(target.initialPartTotal);
  const [status, setStatus] = useState<ScoringStatus>(target.initialStatus);
  const [source, setSource] = useState<string>(target.initialSource ?? "");
  const [multiActiveCount, setMultiActiveCount] = useState<2 | 3 | 4>(2);
  const [previewUnitsCorrect, setPreviewUnitsCorrect] = useState<number>(() => Math.max(0, units - 1));
  const [previewChoiceText, setPreviewChoiceText] = useState<string>("A, C");
  const [saveError, setSaveError] = useState<string | null>(null);

  const scopeGroupId = useId();
  const wrongPolicyId = useId();

  const matchingTemplates = templates.filter((tpl) => tpl.questionType === target.questionType);
  const selectedTemplate = templateCode ? matchingTemplates.find((tpl) => tpl.code === templateCode) ?? null : null;
  const modes = modesForQuestionType(target.questionType, rule.mode);

  const canChooseKindDefault = Boolean(target.kindCode);
  const canChooseSubject = Boolean(cell?.subjectCode);
  const canChoosePart = Boolean(cell);
  const canPartTotal = scope === "PART" && cell !== null && supportsPartTotal(rule.mode);
  const usePartTotal = canPartTotal && inputMode === "PART_TOTAL";

  // Quy tắc xem thử hiệu lực khi bật chế độ Tổng điểm phần
  const preservesBlocks = usePartTotal && hasPreservedBlockPoints(cell, "PART_TOTAL", partTotal);
  const preservedBlockList = preservesBlocks ? (cell?.blockPoints ?? []) : [];
  const effectiveForPreview: ScoringRule =
    (preservesBlocks
      ? applyBlockPointsRule(rule, Math.max(...preservedBlockList.map((bp) => bp.pointsPerQuestion)))
      : applyPartTotalRule(rule, usePartTotal ? "PART_TOTAL" : "PER_QUESTION", partTotal, cell?.requiredCount ?? 0)) ??
    rule;

  const missing = missingValues(effectiveForPreview);
  const maxQ = maxPerQuestion(effectiveForPreview, units);

  const patchRule = (next: Partial<ScoringRule>) => {
    setRule((current) => ({ ...current, ...next }));
  };

  const patchMulti = (next: Partial<MultiAnswerConfig>) => {
    setRule((current) => {
      const base: MultiAnswerConfig = current.multiAnswer ?? {
        tables: emptyMultiAnswerTables(),
        wrongPolicy: "ZERO_QUESTION",
        wrongPenalty: null,
        nonNegative: true,
      };
      return { ...current, multiAnswer: { ...base, ...next } };
    });
  };

  const updateMultiTableCell = (nCount: 2 | 3 | 4, index: number, val: number | null) => {
    const baseTables = rule.multiAnswer?.tables ?? emptyMultiAnswerTables();
    const prevRow = baseTables[nCount] ?? Array.from({ length: nCount }, () => null);
    const nextRow = prevRow.map((old, i) => (i === index ? val : old));
    patchMulti({ tables: { ...baseTables, [nCount]: nextRow } });
  };

  // Khi đổi điểm tối đa của câu nhiều đáp án, đồng bộ mức "đủ" ở bảng 2/3/4
  const handleMultiMaxChange = (val: number | null) => {
    setRule((current) => {
      const base: MultiAnswerConfig = current.multiAnswer ?? {
        tables: emptyMultiAnswerTables(),
        wrongPolicy: "ZERO_QUESTION",
        wrongPenalty: null,
        nonNegative: true,
      };
      const tables = { ...emptyMultiAnswerTables(), ...base.tables };
      for (const nCount of [2, 3, 4] as const) {
        const row = [...(tables[nCount] ?? Array.from({ length: nCount }, () => null))];
        row[nCount - 1] = val;
        tables[nCount] = row;
      }
      return { ...current, points: val, multiAnswer: { ...base, tables } };
    });
  };

  const applyProportionalSplit = () => {
    const tables = proportionalTables(effectiveForPreview.points);
    patchMulti({ tables });
  };

  // Trừ điểm khi sai: nhập số dương (mặc định 0), lưu vào `wrongPoints` dạng số âm (hoặc 0)
  const wrongDeductValue = rule.wrongPoints === null ? null : Math.abs(rule.wrongPoints);
  const setWrongDeduct = (val: number | null) => {
    if (val === null) patchRule({ wrongPoints: null });
    else patchRule({ wrongPoints: val === 0 ? 0 : -Math.abs(val) });
  };

  // Xem thử câu nhiều đáp án
  const parsedChoice = parseChoiceSelection(previewChoiceText, multiActiveCount);
  const multiPreview = previewRuleScore(effectiveForPreview, {
    blank: parsedChoice.blank,
    correctSelected: parsedChoice.correctSelected,
    wrongSelected: parsedChoice.wrongSelected,
    totalCorrect: multiActiveCount,
  });

  const previewCorrect = Math.min(previewUnitsCorrect, units);
  const unitsPreview = previewRuleScore(effectiveForPreview, {
    units,
    correctUnits: previewCorrect,
    blank: false,
  });

  const handleSave = async () => {
    setSaveError(null);
    if (!rule.mode) return;
    const cleanRule: ScoringRule =
      usePartTotal && partTotal !== null
        ? { ...rule, points: null, unitPoints: rule.mode === "PER_UNIT" ? null : rule.unitPoints }
        : rule;

    if (scope === "KIND_DEFAULT" && target.kindCode) {
      try {
        await onSaveKindDefault({
          kindCode: target.kindCode,
          questionType: target.questionType,
          rule: cleanRule,
          ruleTemplateCode: templateCode,
          updateSharedTemplate,
          status,
          source: source.trim() || null,
        });
        onClose();
      } catch {
        setSaveError(t("drawer.saveDefaultFailed"));
      }
      return;
    }

    if (!cell) return;
    onSaveOverride({
      scope: scope === "SUBJECT" ? "SUBJECT" : "PART",
      partId: scope === "PART" ? cell.partId : null,
      subjectCode: scope === "SUBJECT" ? cell.subjectCode : cell.subjectCode,
      questionType: target.questionType,
      rule: templateCode && selectedTemplate && JSON.stringify(selectedTemplate.rule) === JSON.stringify(cleanRule) ? null : cleanRule,
      ruleTemplateCode:
        templateCode && selectedTemplate && JSON.stringify(selectedTemplate.rule) === JSON.stringify(cleanRule)
          ? templateCode
          : null,
      inputMode: usePartTotal ? "PART_TOTAL" : "PER_QUESTION",
      partTotal: usePartTotal ? partTotal : null,
      status,
      source: source.trim() || null,
    });
    onClose();
  };

  const scopeChoices: { value: EditScope; label: string; hint: string; enabled: boolean }[] = [
    {
      value: "KIND_DEFAULT",
      label: t("drawer.scope.kindDefault", { kind: target.kindCode ?? "" }),
      hint: t("drawer.scope.kindDefaultHint"),
      enabled: canChooseKindDefault,
    },
    {
      value: "SUBJECT",
      label: t("drawer.scope.subject", { subject: subjectDisplayName }),
      hint: t("drawer.scope.subjectHint"),
      enabled: canChooseSubject,
    },
    {
      value: "PART",
      label:
        target.setupMode === "BY_PART"
          ? t("drawer.scope.partOnly", { part: cell?.partName ?? "" })
          : t("drawer.scope.partOfSubject", { part: cell?.partName ?? "", subject: subjectDisplayName }),
      hint: t("drawer.scope.partHint"),
      enabled: canChoosePart,
    },
  ];

  const wrongPolicies: { value: WrongSelectionPolicy; label: string; hint: string }[] = [
    { value: "IGNORE", label: t("multi.policies.IGNORE"), hint: t("multi.policyHints.IGNORE") },
    { value: "DEDUCT_PER_WRONG", label: t("multi.policies.DEDUCT_PER_WRONG"), hint: t("multi.policyHints.DEDUCT_PER_WRONG") },
    { value: "ZERO_QUESTION", label: t("multi.policies.ZERO_QUESTION"), hint: t("multi.policyHints.ZERO_QUESTION") },
  ];

  const optionLetters = ["A", "B", "C", "D", "E"];
  const correctLetters = optionLetters.slice(0, multiActiveCount);

  return (
    <>
      <DrawerHeader>
        <DrawerTitle>{t("drawer.title", { type: t(`types.${target.questionType}`) })}</DrawerTitle>
        <DrawerDescription>
          {cell
            ? t("drawer.cellSubtitle", { part: cell.partName, count: cell.requiredCount })
            : t("drawer.defaultSubtitle", { kind: target.kindCode ?? "" })}
        </DrawerDescription>
      </DrawerHeader>

      <div className="flex flex-col gap-5 pb-2">
        {/* 1. Phạm vi áp dụng */}
        <fieldset className="flex flex-col gap-2" aria-labelledby={scopeGroupId}>
          <legend id={scopeGroupId} className="text-label font-semibold text-text-primary">
            {t("drawer.scope.label")}
          </legend>
          <div className="flex flex-col gap-1.5">
            {scopeChoices
              .filter((choice) => choice.enabled)
              .map((choice) => {
                const checked = scope === choice.value;
                return (
                  <label
                    key={choice.value}
                    className={
                      checked
                        ? "flex cursor-pointer items-start gap-2.5 rounded-lg border border-primary-600 bg-primary-50/70 px-3 py-2.5"
                        : "flex cursor-pointer items-start gap-2.5 rounded-lg border border-border bg-surface px-3 py-2.5 hover:bg-subtle/60"
                    }
                  >
                    <input
                      type="radio"
                      name="scoring-edit-scope"
                      value={choice.value}
                      checked={checked}
                      onChange={() => setScope(choice.value)}
                      className="mt-1 accent-[var(--color-primary-fill)]"
                    />
                    <span className="flex flex-col gap-0.5">
                      <span className="text-body font-medium text-text-primary">{choice.label}</span>
                      <span className="text-caption text-text-muted">{choice.hint}</span>
                    </span>
                  </label>
                );
              })}
          </div>
        </fieldset>

        {/* Mẫu dùng lại (ví dụ Đúng/Sai bậc thang BGD 2025) */}
        {matchingTemplates.length > 0 ? (
          <div className="flex flex-col gap-2 rounded-lg border border-border bg-subtle/40 p-3">
            <FormField label={t("drawer.template.label")} hint={t("drawer.template.hint")}>
              {(props) => (
                <Select
                  id={props.id}
                  value={templateCode ?? "__NONE__"}
                  options={[
                    { value: "__NONE__", label: t("drawer.template.none") },
                    ...matchingTemplates.map((tpl) => ({
                      value: tpl.code,
                      label: `${templateLabel(tpl)}${tpl.usedByKinds.length ? ` (${tpl.usedByKinds.join(", ")})` : ""}`,
                    })),
                  ]}
                  onValueChange={(value) => {
                    if (value === "__NONE__") {
                      setTemplateCode(null);
                      setUpdateSharedTemplate(false);
                    } else {
                      const tpl = matchingTemplates.find((c) => c.code === value);
                      if (tpl) {
                        setTemplateCode(tpl.code);
                        setRule({ ...tpl.rule });
                        setStatus(tpl.status);
                        setSource(tpl.source ?? "");
                      }
                    }
                  }}
                />
              )}
            </FormField>
            {scope === "KIND_DEFAULT" && selectedTemplate ? (
              <label className="flex items-start gap-2 text-caption text-text-secondary">
                <Checkbox
                  checked={updateSharedTemplate}
                  onCheckedChange={(v) => setUpdateSharedTemplate(v === true)}
                />
                <span>
                  {t("drawer.template.updateShared", {
                    name: templateLabel(selectedTemplate),
                    kinds: selectedTemplate.usedByKinds.join(", ") || (target.kindCode ?? ""),
                  })}
                </span>
              </label>
            ) : null}
          </div>
        ) : null}

        {/* 2. Phương thức chấm */}
        <div className="flex flex-col gap-2">
          <FormField label={t("drawer.mode")} hint={rule.mode ? t(`modeHints.${rule.mode}`) : undefined}>
            {(props) => (
              <Select
                id={props.id}
                value={rule.mode ?? ""}
                options={modes.map((m) => ({ value: m, label: t(`modes.${m}`) }))}
                onValueChange={(value) => {
                  const next = modes.find((m) => m === value);
                  if (next) {
                    setRule(ruleForMode(next, rule, units));
                    if (next !== "COUNT_TABLE") {
                      setTemplateCode(null);
                      setUpdateSharedTemplate(false);
                    }
                  }
                }}
              />
            )}
          </FormField>
        </div>

        {/* Công tắc Điểm mỗi câu / Tổng điểm phần khi ghi đè cấp phần */}
        {canPartTotal ? (
          <div className="flex flex-col gap-2 rounded-lg border border-border px-3 py-3">
            <label className="flex items-center justify-between gap-3 text-body text-text-primary">
              <span>{t("fields.splitTotal")}</span>
              <Switch
                checked={usePartTotal}
                onCheckedChange={(checked) => {
                  setInputMode(checked ? "PART_TOTAL" : "PER_QUESTION");
                  if (!checked) setPartTotal(null);
                  else if (maxQ !== null && cell) setPartTotal(roundPoints(maxQ * cell.requiredCount));
                }}
                aria-label={t("fields.splitTotal")}
              />
            </label>
            {usePartTotal && cell ? (
              <>
                <FormField label={t("fields.partTotal")} hint={t("fields.partTotalHint", { count: cell.requiredCount })}>
                  {(props) => <DecimalInput {...props} data-scoring-field="partTotal" value={partTotal} onValueChange={setPartTotal} />}
                </FormField>
                {partTotal !== null && cell.requiredCount > 0 ? (
                  preservesBlocks ? (
                    <p className="text-caption text-text-muted">
                      {t("fields.splitPreservedBlocks", { breakdown: formatBlockPoints(preservedBlockList, n) })}
                    </p>
                  ) : (
                    <p className={splitExact(partTotal, cell.requiredCount) ? "text-caption text-text-muted" : "text-caption text-warning"}>
                      {splitExact(partTotal, cell.requiredCount)
                        ? t("fields.splitEach", { each: n(roundPoints(partTotal / cell.requiredCount)) })
                        : t("fields.splitInexact", { each: n(roundPoints(partTotal / cell.requiredCount)) })}
                    </p>
                  )
                ) : null}
              </>
            ) : null}
          </div>
        ) : null}

        {/* 3. Tham số theo từng phương thức */}
        {rule.mode === "FIXED_POINTS" || rule.mode === "ALL_OR_NOTHING" ? (
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            {!usePartTotal ? (
              <FormField label={rule.mode === "ALL_OR_NOTHING" ? t("fields.allOrNothingPoints") : t("fields.points")}>
                {(props) => (
                  <DecimalInput
                    {...props}
                    data-scoring-field="points"
                    value={rule.points}
                    onValueChange={(v) => patchRule({ points: v })}
                  />
                )}
              </FormField>
            ) : null}
            <FormField label={t("fields.wrongDeduct")} hint={t("fields.wrongDeductHint")}>
              {(props) => (
                <DecimalInput
                  {...props}
                  data-scoring-field="wrongDeduct"
                  value={wrongDeductValue}
                  onValueChange={setWrongDeduct}
                />
              )}
            </FormField>
          </div>
        ) : null}

        {rule.mode === "PER_UNIT" && !usePartTotal ? (
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <FormField label={t("fields.unitPoints")} hint={units > 1 ? t("fields.unitsHint", { units }) : undefined}>
              {(props) => (
                <DecimalInput
                  {...props}
                  data-scoring-field="unitPoints"
                  value={rule.unitPoints}
                  onValueChange={(v) => patchRule({ unitPoints: v, points: null })}
                />
              )}
            </FormField>
            <FormField label={t("fields.pointsPerQuestionComputed")}>
              {() => (
                <div className="flex h-10 items-center rounded-md border border-border bg-subtle px-3 text-body tabular-nums text-text-primary">
                  {n(maxQ)}
                </div>
              )}
            </FormField>
          </div>
        ) : null}

        {rule.mode === "COUNT_TABLE" ? (
          <fieldset className="flex flex-col gap-2">
            <legend className="text-label font-semibold text-text-primary">{t("fields.levels")}</legend>
            <p className="text-caption text-text-muted">{t("fields.levelsHint")}</p>
            <FormField
              label={t("fields.levelUnits")}
              hint={fixedUnits !== null ? t("fields.levelUnitsFixed") : undefined}
              className="sm:max-w-60"
            >
              {(props) => (
                <Select
                  id={props.id}
                  searchable={false}
                  value={String(units)}
                  disabled={fixedUnits !== null}
                  options={Array.from({ length: MAX_LEVEL_UNITS }, (_, i) => ({
                    value: String(i + 1),
                    label: t("fields.levelUnitsOption", { count: i + 1 }),
                  }))}
                  onValueChange={(value) => patchRule({ levels: resizeLevels(rule.levels, Number(value)) })}
                />
              )}
            </FormField>
            <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-5">
              {(rule.levels ?? []).map((val, idx) => (
                <FormField key={idx} label={t("fields.levelLabel", { count: idx })}>
                  {(props) => (
                    <DecimalInput
                      {...props}
                      data-scoring-field={`levels.${idx}`}
                      value={val}
                      onValueChange={(next) =>
                        patchRule({ levels: (rule.levels ?? []).map((old, i) => (i === idx ? next : old)) })
                      }
                    />
                  )}
                </FormField>
              ))}
            </div>
          </fieldset>
        ) : null}

        {rule.mode === "IRT" ? (
          <div className="flex flex-col gap-2">
            <FormField label={t("fields.partMaxPoints")} hint={t("fields.partMaxPointsHint")}>
              {(props) => (
                <DecimalInput
                  {...props}
                  data-scoring-field="partMaxPoints"
                  value={rule.partMaxPoints}
                  onValueChange={(v) => patchRule({ partMaxPoints: v })}
                />
              )}
            </FormField>
            <p className="rounded-lg border border-border bg-subtle px-3 py-2 text-caption text-text-secondary">
              {t("fields.irtUncalibratedNote")}
            </p>
          </div>
        ) : null}

        {rule.mode === "MANUAL" && !usePartTotal ? (
          <FormField label={t("fields.manualPoints")}>
            {(props) => (
              <DecimalInput
                {...props}
                data-scoring-field="points"
                value={rule.points}
                onValueChange={(v) => patchRule({ points: v })}
              />
            )}
          </FormField>
        ) : null}

        {/* Khối đặc thù Nhiều đáp án đúng (mục 3 & 5.5) */}
        {rule.mode === "MULTI_ANSWER" ? (
          <div className="flex flex-col gap-4" data-testid="scoring-multi-answer-editor">
            {!usePartTotal ? (
              <FormField label={t("multi.maxPoints")}>
                {(props) => (
                  <DecimalInput
                    {...props}
                    data-scoring-field="points"
                    value={rule.points}
                    onValueChange={handleMultiMaxChange}
                  />
                )}
              </FormField>
            ) : null}

            {/* Khối 1: Bảng điểm theo số đáp án đúng chọn được (tách 2, 3, 4 đáp án đúng) */}
            <div className="flex flex-col gap-3 rounded-lg border border-border p-3">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="text-label font-semibold text-text-primary">{t("multi.tableTitle")}</span>
                <Button
                  type="button"
                  variant="secondary"
                  size="sm"
                  disabled={!effectiveForPreview.points || effectiveForPreview.points <= 0}
                  onClick={applyProportionalSplit}
                  data-testid="scoring-multi-proportional"
                >
                  <Sparkles aria-hidden />
                  {t("multi.proportionalButton")}
                </Button>
              </div>
              <div className="flex flex-wrap gap-1.5" role="tablist" aria-label={t("multi.correctCountTabs")}>
                {([2, 3, 4] as const).map((cnt, tabIndex, all) => (
                  <Button
                    key={cnt}
                    type="button"
                    role="tab"
                    aria-selected={multiActiveCount === cnt}
                    tabIndex={multiActiveCount === cnt ? 0 : -1}
                    size="sm"
                    variant={multiActiveCount === cnt ? "primary" : "secondary"}
                    onClick={() => setMultiActiveCount(cnt)}
                    onKeyDown={(e) => {
                      let nextIdx = -1;
                      if (e.key === "ArrowRight") nextIdx = (tabIndex + 1) % all.length;
                      else if (e.key === "ArrowLeft") nextIdx = (tabIndex - 1 + all.length) % all.length;
                      else if (e.key === "Home") nextIdx = 0;
                      else if (e.key === "End") nextIdx = all.length - 1;
                      if (nextIdx >= 0) {
                        e.preventDefault();
                        const nextCnt = all[nextIdx]!;
                        setMultiActiveCount(nextCnt);
                        const tabs = e.currentTarget.parentElement?.querySelectorAll<HTMLElement>('[role="tab"]');
                        tabs?.[nextIdx]?.focus();
                      }
                    }}
                  >
                    {t("multi.correctCountOption", { count: cnt })}
                  </Button>
                ))}
              </div>
              <div className="overflow-hidden rounded-md border border-border">
                <table className="w-full text-left text-body">
                  <thead className="bg-subtle text-caption text-text-muted">
                    <tr>
                      <th scope="col" className="px-3 py-1.5 font-medium">{t("multi.colSelectedCorrect")}</th>
                      <th scope="col" className="px-3 py-1.5 font-medium">{t("multi.colPoints")}</th>
                    </tr>
                  </thead>
                  <tbody>
                    {Array.from({ length: multiActiveCount }, (_, idx) => {
                      const k = idx + 1;
                      const isFull = k === multiActiveCount;
                      const val = rule.multiAnswer?.tables?.[multiActiveCount]?.[idx] ?? null;
                      return (
                        <tr key={k} className="border-t border-border">
                          <td className="px-3 py-2 text-text-primary">
                            {isFull ? t("multi.levelFull", { count: k }) : t("multi.levelPartial", { count: k })}
                          </td>
                          <td className="px-3 py-1.5">
                            <DecimalInput
                              aria-label={t("multi.levelInputLabel", { count: k, total: multiActiveCount })}
                              data-scoring-field={`multi.tables.${multiActiveCount}.${idx}`}
                              value={val}
                              onValueChange={(next) => updateMultiTableCell(multiActiveCount, idx, next)}
                            />
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            </div>

            {/* Khối 2: Xử lý khi chọn sai */}
            <fieldset className="flex flex-col gap-2.5 rounded-lg border border-border p-3" aria-labelledby={wrongPolicyId}>
              <legend id={wrongPolicyId} className="px-1 text-label font-semibold text-text-primary">
                {t("multi.wrongTitle")}
              </legend>
              <div className="flex flex-col gap-1.5">
                {wrongPolicies.map((pol) => {
                  const selected = rule.multiAnswer?.wrongPolicy === pol.value;
                  return (
                    <label
                      key={pol.value}
                      className={
                        selected
                          ? "flex cursor-pointer items-start gap-2.5 rounded-md border border-primary-600 bg-primary-50/70 px-3 py-2"
                          : "flex cursor-pointer items-start gap-2.5 rounded-md border border-border px-3 py-2 hover:bg-subtle/50"
                      }
                    >
                      <input
                        type="radio"
                        name="multi-wrong-policy"
                        value={pol.value}
                        checked={selected}
                        onChange={() =>
                          patchMulti({
                            wrongPolicy: pol.value,
                            wrongPenalty: pol.value === "DEDUCT_PER_WRONG" ? (rule.multiAnswer?.wrongPenalty ?? 0) : null,
                          })
                        }
                        className="mt-1 accent-[var(--color-primary-fill)]"
                      />
                      <span className="flex flex-col gap-0.5">
                        <span className="text-body font-medium text-text-primary">{pol.label}</span>
                        <span className="text-caption text-text-muted">{pol.hint}</span>
                      </span>
                    </label>
                  );
                })}
              </div>
              {rule.multiAnswer?.wrongPolicy === "DEDUCT_PER_WRONG" ? (
                <FormField label={t("multi.wrongPenalty")} hint={t("multi.wrongPenaltyHint")}>
                  {(props) => (
                    <DecimalInput
                      {...props}
                      data-scoring-field="multi.wrongPenalty"
                      value={rule.multiAnswer?.wrongPenalty ?? null}
                      onValueChange={(v) => patchMulti({ wrongPenalty: v })}
                    />
                  )}
                </FormField>
              ) : null}
              <p className="text-caption text-text-muted">{t("multi.excessIsWrongNote")}</p>
              <label className="flex items-center justify-between gap-3 pt-1 text-body text-text-primary">
                <span>{t("multi.nonNegative")}</span>
                <Switch
                  checked={rule.multiAnswer?.nonNegative !== false}
                  onCheckedChange={(checked) => patchMulti({ nonNegative: checked })}
                  aria-label={t("multi.nonNegative")}
                />
              </label>
            </fieldset>
          </div>
        ) : null}

        {/* 4. Trạng thái dữ liệu và Nguồn (KHÔNG có trường làm tròn theo quyết định Lead #3) */}
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <FormField label={t("drawer.dataStatus")}>
            {(props) => (
              <Select
                id={props.id}
                value={status}
                options={(["OFFICIAL", "CONVENTION", "UNDEFINED"] as const).map((s) => ({
                  value: s,
                  label: t(`dataStatus.${s}`),
                }))}
                onValueChange={(v) => {
                  if (v === "OFFICIAL" || v === "CONVENTION" || v === "UNDEFINED") setStatus(v);
                }}
              />
            )}
          </FormField>
          <FormField label={t("drawer.dataSource")}>
            {(props) => (
              <Input
                {...props}
                maxLength={120}
                placeholder={t("drawer.dataSourcePlaceholder")}
                value={source}
                onChange={(e) => setSource(e.target.value)}
              />
            )}
          </FormField>
        </div>

        {/* 5. Ô xem thử trực tiếp (mục 5.5) */}
        <section className="flex flex-col gap-2.5 rounded-lg border border-border bg-subtle/50 p-3" data-testid="scoring-drawer-preview">
          <h3 className="text-label font-semibold text-text-primary">{t("preview.title")}</h3>

          {rule.mode === "MULTI_ANSWER" ? (
            <div className="flex flex-col gap-2.5">
              <p className="text-caption text-text-muted">
                {t("preview.multiSampleKey", { keys: correctLetters.join(", ") })}
              </p>
              <div className="flex flex-wrap items-center gap-1.5">
                {optionLetters.map((letter) => {
                  const active = parsedChoice.selected.includes(letter);
                  return (
                    <Button
                      key={letter}
                      type="button"
                      size="sm"
                      aria-pressed={active}
                      variant={active ? "primary" : "secondary"}
                      onClick={() => {
                        const next = active
                          ? parsedChoice.selected.filter((x) => x !== letter)
                          : [...parsedChoice.selected, letter].sort();
                        setPreviewChoiceText(next.join(", "));
                      }}
                    >
                      {letter}
                    </Button>
                  );
                })}
              </div>
              <FormField label={t("preview.multiInputLabel")}>
                {(props) => (
                  <Input
                    {...props}
                    data-testid="scoring-preview-choice-input"
                    placeholder="A, C"
                    value={previewChoiceText}
                    onChange={(e) => setPreviewChoiceText(e.target.value)}
                  />
                )}
              </FormField>
              <div
                className="flex flex-wrap items-center justify-between gap-2 rounded-md bg-surface px-3 py-2 text-body"
                aria-live="polite"
              >
                <span className="text-caption text-text-secondary">
                  {parsedChoice.blank
                    ? t("preview.blank")
                    : t("preview.multiTally", {
                        correct: parsedChoice.correctSelected,
                        wrong: parsedChoice.wrongSelected,
                      })}
                </span>
                <strong className="tabular-nums text-text-primary" data-testid="scoring-preview-earned">
                  {multiPreview.earned === null ? t("notSet") : t("preview.pointsResult", { points: n(multiPreview.earned) })}
                </strong>
              </div>
            </div>
          ) : rule.mode === "COUNT_TABLE" || rule.mode === "PER_UNIT" || rule.mode === "ALL_OR_NOTHING" ? (
            <div className="flex flex-col gap-2">
              <div className="flex flex-wrap items-center gap-1.5">
                {Array.from({ length: units + 1 }, (_, k) => (
                  <Button
                    key={k}
                    type="button"
                    size="sm"
                    aria-pressed={previewCorrect === k}
                    variant={previewCorrect === k ? "primary" : "secondary"}
                    onClick={() => setPreviewUnitsCorrect(k)}
                  >
                    {k}/{units}
                  </Button>
                ))}
              </div>
              <p
                className="rounded-md bg-surface px-3 py-2 text-body text-text-primary"
                data-testid="scoring-preview-earned"
                aria-live="polite"
              >
                {t("preview.unitsResult", {
                  correct: previewCorrect,
                  total: units,
                  points: n(unitsPreview.earned),
                })}
              </p>
            </div>
          ) : rule.mode === "IRT" ? (
            <p className="rounded-md bg-surface px-3 py-2 text-body text-text-secondary">
              {t("preview.irtResult", { max: n(rule.partMaxPoints) })}
            </p>
          ) : (
            <div className="grid grid-cols-3 gap-2 text-center text-caption">
              <div className="rounded-md bg-surface p-2">
                <div className="text-text-muted">{t("trial.outcomes.correct")}</div>
                <strong className="text-body tabular-nums text-text-primary">{n(maxQ)}</strong>
              </div>
              <div className="rounded-md bg-surface p-2">
                <div className="text-text-muted">{t("trial.outcomes.wrong")}</div>
                <strong className="text-body tabular-nums text-text-primary">
                  {n(rule.mode === "MANUAL" ? 0 : (rule.wrongPoints ?? 0))}
                </strong>
              </div>
              <div className="rounded-md bg-surface p-2">
                <div className="text-text-muted">{t("trial.outcomes.blank")}</div>
                <strong className="text-body tabular-nums text-text-primary">{n(rule.blankPoints ?? 0)}</strong>
              </div>
            </div>
          )}
        </section>

        {missing.length > 0 ? (
          <p role="status" className="flex items-start gap-1.5 text-caption text-warning">
            <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
            {t("drawer.missing", {
              fields: missing.map((f) => t(`missingFields.${f.replaceAll(".", "_")}`)).join(", "),
            })}
          </p>
        ) : null}

        {saveError ? (
          <p role="alert" className="flex items-start gap-1.5 text-body text-danger">
            <CircleAlert aria-hidden className="mt-0.5 size-4 shrink-0" />
            {saveError}
          </p>
        ) : null}
      </div>

      <DrawerFooter>
        <StatusChip tone={status === "OFFICIAL" ? "success" : status === "CONVENTION" ? "warning" : "danger"} className="mr-auto">
          {t(`dataStatus.${status}`)}
        </StatusChip>
        <Button type="button" variant="secondary" disabled={savingDefault} onClick={onClose}>
          {t("cancel")}
        </Button>
        <Button
          type="button"
          loading={savingDefault}
          disabled={!rule.mode}
          onClick={() => void handleSave()}
          data-testid="scoring-drawer-save"
        >
          {scope === "KIND_DEFAULT"
            ? t("drawer.saveKindDefault")
            : scope === "SUBJECT"
              ? t("drawer.saveSubjectOverride")
              : t("drawer.savePartOverride")}
        </Button>
      </DrawerFooter>
    </>
  );
}
