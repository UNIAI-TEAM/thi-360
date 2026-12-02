"use client";

import { Button, ConfirmDialog, FormField } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useId, useState, useSyncExternalStore } from "react";
import { resizeSets } from "../../../components/block-form";
import { BlockNumberInput } from "../../../components/block-number-input";
import { ChoiceCardGroup } from "../../../components/choice-card-group";
import { isSetBlock } from "../../../matrix";
import { configuredCount, configuredSets } from "../../../row-counts";
import { allowedAnswerTypes } from "../../../structure-rules";
import type { MapidRule } from "../../../types";
import type { KindRowPanelProps } from "../../kind-panel-types";
import { COUNT_FIELD } from "../../row-fields";
import { readSetFields, SetFields, type SetFieldKey, type SetFieldsErrors } from "../set-fields";
import {
  editPosition,
  notCoveredOnce,
  pendingMapping,
  rangeErrorEnd,
  positionCells,
  readingIssues,
  removePosition,
  type ReadingIssue,
  type SetForm,
  setFieldsPatch,
  setFormOf,
  setFormPatch,
} from "./model";
import { ReadingPositionsTable } from "./reading-positions-table";

const SET_FORMS: readonly SetForm[] = ["FIXED", "RANGED", "FLEXIBLE"];
const SET_KEYS: readonly SetFieldKey[] = ["setCountMin", "setCountMax", "setSizeMin", "setSizeMax", "questionCount"];
const RAW_FIELDS = ["setCount", "setSize", COUNT_FIELD, ...SET_KEYS.map((key) => `set.${key}`)];

/** Màn sửa dòng của môn Đọc hiểu TSA (`RowPanel`); chỉ dòng chùm có nội dung. */
export function ReadingRowPanel(props: KindRowPanelProps) {
  return isSetBlock(props.block) ? <ReadingSetPanel {...props} /> : null;
}

function ReadingSetPanel({ block, section, rules, axes, labels, reference, rawInputs, onBlockChange, onChange }: KindRowPanelProps) {
  const t = useTranslations("exams.tsa.reading");
  const tTsa = useTranslations("exams.tsa");
  const outsideId = useId();
  const sizeFixedId = useId();
  const typeGapId = useId();
  const difficultyGapId = useId();
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [emptyBeforeInvalid, setEmptyBeforeInvalid] = useState<ReadonlySet<string>>(() => new Set());
  useSyncExternalStore(rawInputs.subscribe, rawInputs.getSnapshot, rawInputs.getSnapshot);

  const form = setFormOf(block);
  const issues = readingIssues(section, rules).filter((issue) => issue.blockId === block.id);
  const issueAt = (field: string) => issues.find((issue) => issue.field === field);
  const text = (issue: ReadingIssue | undefined) => (issue?.message ? tTsa(issue.message.key, issue.message.values) : undefined);
  const conditions = block.childConditions ?? [];
  const cells = positionCells(block);
  const sets = configuredSets(block);
  const size = sets.size;

  const raw = (field: string, code: string | null, value = "") => {
    if (code) rawInputs.set({ sectionId: section.id, blockId: block.id, field, text: value, code });
    else rawInputs.clear(section.id, block.id, field);
  };
  const rawText = (field: string) => rawInputs.get(section.id, block.id, field)?.text;
  const clearRaw = () => {
    RAW_FIELDS.forEach((field) => raw(field, null));
    setEmptyBeforeInvalid(new Set());
  };
  const rawInvalidError = (field: string) =>
    rawInputs.get(section.id, block.id, field)?.code === "invalidNumber" ? t("setFields.invalidNumber") : undefined;
  const positiveError = (value: number | null) =>
    block.omitted !== true && (value ?? 0) <= 0 ? t("setFields.positiveNumber") : undefined;

  const typed = conditions.filter((condition) => condition.answerType !== undefined);
  const rated = conditions.filter((condition) => condition.difficultyCode !== undefined);
  const gapPositions = (list: typeof conditions) => {
    if (size === null || list.length === 0) return new Set<number>();
    return new Set(
      cells
        .filter((cell) => !cell.outside && list.filter((condition) => condition.from <= cell.position && cell.position <= condition.to).length !== 1)
        .map((cell) => cell.position),
    );
  };
  const typeGaps = size === null ? [] : typed.length > 0 ? notCoveredOnce(typed, size) : [];
  const rateGaps = size === null ? [] : rated.length > 0 ? notCoveredOnce(rated, size) : [];
  const coverage = rules?.childDifficultyFullCoverage === true;

  const setErrors: SetFieldsErrors = {};
  const countRange = text(issueAt("setCountRange"));
  const sizeRange = text(issueAt("setSizeRange"));
  const total = text(issueAt("questionCount"));
  if (countRange) setErrors[rangeErrorEnd(block.setCountRange, "setCountRange") === "max" ? "setCountMax" : "setCountMin"] = countRange;
  if (sizeRange) setErrors[rangeErrorEnd(block.setSizeRange, "setSizeRange") === "max" ? "setSizeMax" : "setSizeMin"] = sizeRange;
  if (total) setErrors.questionCount = total;
  for (const key of SET_KEYS) {
    const entry = rawInputs.get(section.id, block.id, `set.${key}`);
    if (entry && !setErrors[key]) setErrors[key] = t(`setFields.${entry.code}`);
  }

  const outside = issueAt("setSize");
  const sizeFixed = issueAt("childConditions");
  const showOutsideAlert = Boolean(outside && form === "FIXED");
  const showTypeGapAlert = coverage && typeGaps.length > 0;
  const showDifficultyGapAlert = coverage && rateGaps.length > 0;
  const setValue = readSetFields(block);
  for (const key of SET_KEYS) {
    const code = rawInputs.get(section.id, block.id, `set.${key}`)?.code;
    if (code === "required" || (code === "invalidNumber" && emptyBeforeInvalid.has(`${block.id}:${key}`))) {
      setValue[key] = null;
    }
  }
  const pending = pendingMapping(section, block.id);
  const pendingRules = (section.mapidRules ?? []).filter((rule) => rule.groupId === block.id && (rule.unresolved?.length ?? 0) > 0);
  const dropCode = (rule: MapidRule, code: string) =>
    onChange((current) => ({
      ...current,
      mapidRules: (current.mapidRules ?? []).flatMap((item) => {
        if (item.id !== rule.id) return [item];
        const unresolved = (item.unresolved ?? []).filter((node) => node.code !== code);
        if (unresolved.length === 0 && item.nodeIds.length === 0) return [];
        const next: MapidRule = { ...item, unresolved };
        if (unresolved.length === 0) delete next.unresolved;
        return [next];
      }),
    }));

  return (
    <section data-tsa-reading-row={block.id} aria-label={t("row.title")} className="flex flex-col gap-4 rounded-md border border-border p-4">
      <ChoiceCardGroup
        variant="pill"
        legend={t("setForm.legend")}
        value={form}
        options={SET_FORMS.map((value) => ({ value, label: t(`setForm.${value}`) }))}
        onChange={(next) => {
          clearRaw();
          onBlockChange(setFormPatch(block, next));
        }}
      />

      {form === "FIXED" && (
        <div data-form-field={COUNT_FIELD} className="grid grid-cols-[repeat(auto-fill,minmax(min(14rem,100%),1fr))] gap-4">
          <FormField label={t("fixed.setCount")} required error={rawInvalidError("setCount") ?? positiveError(sets.count)}>
            {(controlProps) => (
              <BlockNumberInput
                {...controlProps}
                data-form-field="setCount"
                maxLength={2}
                value={sets.count ?? 0}
                rawText={rawText("setCount")}
                onInvalidChange={(invalid, value) => raw("setCount", invalid ? "invalidNumber" : null, value)}
                onValueChange={(value) => onBlockChange(resizeSets(block, value, sets.size ?? 0).patch)}
              />
            )}
          </FormField>
          <FormField label={t("fixed.setSize")} required error={rawInvalidError("setSize") ?? positiveError(sets.size) ?? text(outside)}>
            {(controlProps) => (
              <BlockNumberInput
                {...controlProps}
                data-form-field="setSize"
                maxLength={2}
                value={sets.size ?? 0}
                rawText={rawText("setSize")}
                onInvalidChange={(invalid, value) => raw("setSize", invalid ? "invalidNumber" : null, value)}
                onValueChange={(value) => onBlockChange(resizeSets(block, sets.count ?? 0, value).patch)}
              />
            )}
          </FormField>
          <p className="self-end pb-2 text-body text-text-secondary" data-tsa-reading-fixed-total>
            {t("fixed.total", { count: (sets.count ?? 0) * (sets.size ?? 0) })}
          </p>
        </div>
      )}

      {form === "RANGED" && (
        <div data-form-field="setCountRange">
          <SetFields
            idPrefix={`${block.id}-set`}
            value={setValue}
            errors={setErrors}
            onInvalidChange={(field, invalid, textValue) => {
              const stateKey = `${block.id}:${field}`;
              if (invalid) {
                if (rawInputs.get(section.id, block.id, `set.${field}`)?.code === "required") {
                  setEmptyBeforeInvalid((prev) => (prev.has(stateKey) ? prev : new Set([...prev, stateKey])));
                }
                raw(`set.${field}`, "invalidNumber", textValue);
                return;
              }
              setEmptyBeforeInvalid((prev) => {
                if (!prev.has(stateKey)) return prev;
                const next = new Set(prev);
                next.delete(stateKey);
                return next;
              });
              raw(`set.${field}`, textValue.trim() === "" ? "required" : null, textValue);
            }}
            onChange={(value) => {
              for (const key of SET_KEYS) {
                const entry = rawInputs.get(section.id, block.id, `set.${key}`);
                if (value[key] === null) {
                  if (entry?.code !== "invalidNumber") raw(`set.${key}`, "required");
                } else if (entry?.code === "required") {
                  raw(`set.${key}`, null);
                }
              }
              onBlockChange(setFieldsPatch(block, "RANGED", value));
            }}
          />
        </div>
      )}

      {form === "FLEXIBLE" && (
        <div data-form-field={COUNT_FIELD}>
          <FormField label={t("flexible.total")} required error={rawInvalidError(COUNT_FIELD) ?? text(issueAt("questionCount")) ?? positiveError(configuredCount(block))}>
            {(controlProps) => (
              <BlockNumberInput
                {...controlProps}
                data-form-field="questionCount"
                value={configuredCount(block) ?? 0}
                rawText={rawText(COUNT_FIELD)}
                onInvalidChange={(invalid, value) => raw(COUNT_FIELD, invalid ? "invalidNumber" : null, value)}
                onValueChange={(value) => onBlockChange({ questionCount: value })}
              />
            )}
          </FormField>
        </div>
      )}

      {form === "FIXED" || conditions.length > 0 ? (
        <section className="flex flex-col gap-3" aria-label={t("positions.title")}>
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div className="flex min-w-0 flex-col gap-0.5">
              <h4 className="text-label font-semibold text-text">{t("positions.title")}</h4>
              <p className="text-caption text-text-muted">{t("positions.hint")}</p>
            </div>
            {conditions.length > 0 && (
              <Button
                type="button"
                variant="secondary"
                size="sm"
                data-form-field="childConditions"
                aria-describedby={sizeFixed ? sizeFixedId : undefined}
                onClick={() => setConfirmOpen(true)}
              >
                {t("positions.removeAll")}
              </Button>
            )}
          </div>
          {sizeFixed && (
            <p id={sizeFixedId} role="alert" className="text-caption text-danger">
              {text(sizeFixed)}
            </p>
          )}
          <ReadingPositionsTable
            blockId={block.id}
            cells={cells}
            types={allowedAnswerTypes(rules).filter((type) => type !== "QUESTION_SET" && type !== "CLOZE")}
            difficulties={axes.difficulties}
            labels={labels}
            reference={reference}
            subjectCode={section.subjectCode}
            errors={{ answerType: coverage ? gapPositions(typed) : new Set(), difficultyCode: coverage ? gapPositions(rated) : new Set() }}
            outsideErrorId={showOutsideAlert ? outsideId : undefined}
            typeErrorId={showTypeGapAlert ? typeGapId : undefined}
            difficultyErrorId={showDifficultyGapAlert ? difficultyGapId : undefined}
            locked={false}
            onEdit={(position, change) => onBlockChange({ childConditions: editPosition(block.childConditions, position, change, rules) })}
            onRemove={(position) => onBlockChange({ childConditions: removePosition(block.childConditions, position) })}
          />
          {showOutsideAlert && (
            <p id={outsideId} role="alert" className="text-caption text-danger">
              {text(outside)}
            </p>
          )}
          {(showTypeGapAlert || showDifficultyGapAlert) && (
            <div role="alert" className="flex flex-col gap-1 text-caption text-danger">
              {showTypeGapAlert && <p id={typeGapId}>{text(issueAt("childConditions.answerType"))}</p>}
              {showDifficultyGapAlert && <p id={difficultyGapId}>{text(issueAt("childConditions.difficultyCode"))}</p>}
            </div>
          )}
          <p className="text-caption text-text-secondary" data-tsa-reading-skill-note>
            {t("positions.skillNote")}
          </p>
        </section>
      ) : (
        <p className="text-caption text-text-muted">{t("positions.fixedOnly")}</p>
      )}

      {pending && (
        <section data-tsa-reading-mapping className="flex flex-col gap-2 rounded-md border border-warning/40 bg-warning-bg p-3" aria-label={t("mapping.badge", pending)}>
          <h4 className="text-label font-semibold text-text">{t("mapping.badge", pending)}</h4>
          <p className="text-caption text-text">{t("mapping.hint")}</p>
          <ul className="flex flex-col gap-1">
            {pendingRules.flatMap((rule) =>
              (rule.unresolved ?? []).map((node) => (
                <li key={`${rule.id}-${node.code}`} className="flex flex-wrap items-center gap-2 text-body text-text">
                  <span data-exam-content>{t("mapping.code", { code: node.code, name: node.name })}</span>
                  <Button type="button" variant="link" size="sm" onClick={() => dropCode(rule, node.code)}>
                    {t("mapping.drop", { code: node.code })}
                  </Button>
                </li>
              )),
            )}
          </ul>
        </section>
      )}

      <ConfirmDialog
        open={confirmOpen}
        onOpenChange={setConfirmOpen}
        title={t("positions.confirmTitle")}
        description={t("positions.confirmDescription", { count: conditions.length })}
        confirmLabel={t("positions.confirmAction")}
        onConfirm={() => {
          onBlockChange({ childConditions: undefined });
          setConfirmOpen(false);
        }}
      />
    </section>
  );
}
