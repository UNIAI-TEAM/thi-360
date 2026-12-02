"use client";

import { Button, ConfirmDialog, FormField } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useEffect, useId, useState, useSyncExternalStore } from "react";
import { resizeSets } from "../../../components/block-form";
import { BlockNumberInput } from "../../../components/block-number-input";
import { ChoiceCardGroup } from "../../../components/choice-card-group";
import { isSetBlock } from "../../../matrix";
import { configuredCount, configuredSets } from "../../../row-counts";
import type { KindRowPanelProps } from "../../kind-panel-types";
import { COUNT_FIELD } from "../../row-fields";
import { readSetFields, SetFields, type SetFieldKey, type SetFieldsErrors } from "../set-fields";
import { type SetForm, setFieldsPatch, setFormOf, setFormPatch } from "../reading/model";
import { type ScienceIssue, scienceLimitIssues, setLimitsOf } from "./science-limits";

const SET_FORMS: readonly SetForm[] = ["FIXED", "RANGED", "FLEXIBLE"];
const SET_KEYS: readonly SetFieldKey[] = ["setCountMin", "setCountMax", "setSizeMin", "setSizeMax", "questionCount"];
const SET_ONLY_FIELDS = ["setCount", "setSize", ...SET_KEYS.map((key) => `set.${key}`)];
const RAW_FIELDS = [...SET_ONLY_FIELDS, COUNT_FIELD];

/** Màn sửa dòng của ba môn Khoa học TSA (`RowPanel`, R-5): ô chùm cố định hoặc trong khoảng, lỗi giới hạn tại ô. */
export function ScienceRowPanel(props: KindRowPanelProps) {
  const { block, section, rawInputs } = props;
  const isSet = isSetBlock(block);
  // Dòng chùm đổi sang câu đơn: ô chùm không còn trên màn nên số gõ dở của chúng phải bỏ, không thì chặn lưu mãi.
  useEffect(() => {
    if (isSet) return;
    for (const field of SET_ONLY_FIELDS) rawInputs.clear(section.id, block.id, field);
  }, [isSet, rawInputs, section.id, block.id]);
  return isSet ? <ScienceSetPanel {...props} /> : null;
}

function ScienceSetPanel({ block, section, rules, scope, rawInputs, onBlockChange }: KindRowPanelProps) {
  const t = useTranslations("exams.tsa.science.row");
  const tReading = useTranslations("exams.tsa.reading");
  const tTsa = useTranslations("exams.tsa");
  const conditionsId = useId();
  const [confirmOpen, setConfirmOpen] = useState(false);
  useSyncExternalStore(rawInputs.subscribe, rawInputs.getSnapshot, rawInputs.getSnapshot);

  const form = setFormOf(block);
  const limits = setLimitsOf(rules, section.subjectCode);
  const issues = scienceLimitIssues(section, rules, scope).filter((issue) => issue.blockId === block.id);
  const issueAt = (field: string) => issues.find((issue) => issue.field === field);
  const text = (issue: ScienceIssue | undefined) => (issue?.message ? tTsa(issue.message.key, issue.message.values) : undefined);
  const sets = configuredSets(block);
  const conditions = block.childConditions ?? [];

  const raw = (field: string, code: string | null, value = "") => {
    if (code) rawInputs.set({ sectionId: section.id, blockId: block.id, field, text: value, code });
    else rawInputs.clear(section.id, block.id, field);
  };
  const rawText = (field: string) => rawInputs.get(section.id, block.id, field)?.text;
  const rawInvalid = (field: string) => (rawInputs.get(section.id, block.id, field)?.code === "invalidNumber" ? tReading("setFields.invalidNumber") : undefined);
  const setRaw = (key: SetFieldKey) => rawInputs.get(section.id, block.id, `set.${key}`)?.code;

  const setErrors: SetFieldsErrors = {};
  const countRange = issueAt("setCountRange");
  const sizeRange = issueAt("setSizeRange");
  if (countRange && countRange.code !== "SET_SHAPE_MIXED") setErrors[countRange.code === "KIND_SET_COUNT" ? "setCountMax" : "setCountMin"] = text(countRange);
  if (sizeRange) {
    const aboveMax = sizeRange.code === "KIND_SET_SIZE" && limits !== null && (block.setSizeRange?.min ?? 0) >= limits.size.min;
    setErrors[aboveMax ? "setSizeMax" : "setSizeMin"] = text(sizeRange);
  }
  const total = text(issueAt("questionCount"));
  if (total) setErrors.questionCount = total;
  for (const key of SET_KEYS) {
    const code = setRaw(key);
    if (code && !setErrors[key]) setErrors[key] = tReading(code === "required" ? "setFields.required" : "setFields.invalidNumber");
  }
  const setValue = readSetFields(block);
  for (const key of SET_KEYS) {
    const code = setRaw(key);
    if (code === "required" || code === "invalidFromEmpty") setValue[key] = null;
  }
  const mixed = issueAt("setCountRange")?.code === "SET_SHAPE_MIXED" ? text(issueAt("setCountRange")) : undefined;

  return (
    <section data-tsa-science-row={block.id} aria-label={t("title")} className="flex flex-col gap-4 rounded-md border border-border p-4">
      {limits && (
        <p className="text-caption text-text-secondary" data-tsa-science-row-limits>
          {t("limits", { sets: `${limits.sets.min}–${limits.sets.max}`, size: `${limits.size.min}–${limits.size.max}` })}
        </p>
      )}
      <ChoiceCardGroup
        variant="pill"
        legend={t("setForm.legend")}
        value={form}
        options={SET_FORMS.map((value) => ({ value, label: t(`setForm.${value}`) }))}
        onChange={(next) => {
          RAW_FIELDS.forEach((field) => raw(field, null));
          onBlockChange(setFormPatch(block, next));
        }}
      />
      {mixed && (
        <p role="alert" className="text-caption text-danger">
          {mixed}
        </p>
      )}

      {form === "FIXED" && (
        <div data-form-field={COUNT_FIELD} className="grid grid-cols-[repeat(auto-fill,minmax(min(14rem,100%),1fr))] gap-4">
          <FormField label={t("fixed.setCount")} required error={rawInvalid("setCount") ?? text(issueAt("setCount"))}>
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
          <FormField label={t("fixed.setSize")} required error={rawInvalid("setSize") ?? text(issueAt("setSize"))}>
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
          <p className="self-end pb-2 text-body text-text-secondary" data-tsa-science-fixed-total>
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
              const code = setRaw(field);
              if (invalid) raw(`set.${field}`, code === "required" || code === "invalidFromEmpty" ? "invalidFromEmpty" : "invalidNumber", textValue);
              else raw(`set.${field}`, textValue.trim() === "" ? "required" : null, textValue);
            }}
            onChange={(value) => {
              for (const key of SET_KEYS) {
                if (value[key] !== setValue[key]) raw(`set.${key}`, value[key] === null ? "required" : null);
              }
              onBlockChange(setFieldsPatch(block, "RANGED", value));
            }}
          />
        </div>
      )}

      {form === "FLEXIBLE" && (
        <div data-form-field={COUNT_FIELD}>
          <FormField label={t("flexible.total")} required error={rawInvalid(COUNT_FIELD) ?? text(issueAt("questionCount"))}>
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

      {conditions.length > 0 && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-warning/40 bg-warning-bg p-3">
          <p id={conditionsId} className="text-caption text-text">
            {t("conditions", { count: conditions.length })}
          </p>
          <Button type="button" variant="secondary" size="sm" data-form-field="childConditions" aria-describedby={conditionsId} onClick={() => setConfirmOpen(true)}>
            {tReading("positions.removeAll")}
          </Button>
        </div>
      )}
      <ConfirmDialog
        open={confirmOpen}
        onOpenChange={setConfirmOpen}
        title={tReading("positions.confirmTitle")}
        description={tReading("positions.confirmDescription", { count: conditions.length })}
        confirmLabel={tReading("positions.confirmAction")}
        onConfirm={() => {
          onBlockChange({ childConditions: undefined });
          setConfirmOpen(false);
        }}
      />
    </section>
  );
}
