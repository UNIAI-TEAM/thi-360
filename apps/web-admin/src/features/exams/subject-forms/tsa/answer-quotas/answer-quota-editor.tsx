"use client";

import { Badge, Button, Checkbox, ConfirmDialog, IconButton, Input, Select } from "@thi360/ui";
import { Plus, X } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useEffect, useId, useRef, useState, useSyncExternalStore } from "react";
import type { QuestionType } from "@/features/content/types";
import { resolveAnswerQuotas } from "../../../answer-quota-plan";
import { allowedAnswerTypes } from "../../../structure-rules";
import type { AnswerFormat, AnswerQuota, AnswerQuotaOperator, MatrixUnit } from "../../../types";
import type { KindPanelProps } from "../../kind-panel-types";
import {
  ANSWER_QUOTAS_FIELD,
  type AnswerQuotaIssue,
  type AnswerQuotaUnitDraft,
  answerQuotaIssues,
  isNumericTerm,
  newItem,
  openUnitDraft,
  readUnitDraft,
  type UnitDraftReading,
  readValue,
  applyUnitDraft,
  withFormats,
  withItems,
  withType,
} from "./model";

const FORMATS: readonly AnswerFormat[] = ["INTEGER", "DECIMAL", "FRACTION", "TEXT", "CHEM_FORMULA", "CHEM_EQUATION"];
const OPERATORS: readonly AnswerQuotaOperator[] = ["EXACT", "AT_LEAST"];
/** Mã nhập dở của vùng soạn đơn vị: chặn lưu và cảnh báo rời trang khi vùng soạn còn mở, như vùng soạn ma trận (R-15). */
export const QUOTA_UNIT_FIELD = "answerQuotas.unit";
export const QUOTA_UNIT_RAW_CODE = "ANSWER_QUOTA_UNIT";
const valueField = (index: number) => `${ANSWER_QUOTAS_FIELD}.${index}`;

type Converted = Array<number | null>;

/**
 * Trình sửa danh sách chỉ tiêu dạng của năm cặp TSA (B9 W14): dạng, tập định dạng, Đúng / Ít nhất, số hoặc tỷ lệ, số
 * quy đổi cạnh ô. Đổi đơn vị chỉ qua vùng soạn riêng (B9 W16, P10-4).
 */
export function AnswerQuotaEditor({ section, count, rules, rawInputs, onChange }: KindPanelProps) {
  const t = useTranslations("exams.tsa.science.quotas");
  const tTsa = useTranslations("exams.tsa");
  const tContent = useTranslations("content");
  const tRows = useTranslations("exams.tsa.rows");
  const titleId = useId();
  const listErrorId = useId();
  const [confirming, setConfirming] = useState(false);
  const [draft, setDraft] = useState<AnswerQuotaUnitDraft | null>(null);
  const rootRef = useRef<HTMLElement>(null);
  const switchRef = useRef<HTMLButtonElement>(null);
  const addRef = useRef<HTMLButtonElement>(null);
  useSyncExternalStore(rawInputs.subscribe, rawInputs.getSnapshot, rawInputs.getSnapshot);

  const quotas = section.answerQuotas;
  const items = quotas?.items ?? [];
  const unit: MatrixUnit = quotas?.unit ?? "COUNT";
  const types = allowedAnswerTypes(rules).filter((type) => type !== "QUESTION_SET" && type !== "CLOZE");
  const typeLabel = (type: QuestionType) => (type === "MATCHING" ? tRows("matchingLabel") : tContent(`questionType.${type}`));
  const issue = answerQuotaIssues(section, rules, count)[0] ?? null;
  const issueText = (value: AnswerQuotaIssue) => tTsa(value.message!.key, value.message!.values);
  const resolved = unit === "PERCENT" && count !== null ? resolveAnswerQuotas(items, unit, count) : null;
  const converted: Converted = items.map((_, index) => (resolved?.error === null ? (resolved.items[index]?.required ?? null) : null));
  const open = draft !== null;

  useEffect(() => {
    if (!open) return;
    rawInputs.set({ sectionId: section.id, blockId: null, field: QUOTA_UNIT_FIELD, text: "", code: QUOTA_UNIT_RAW_CODE });
    return () => rawInputs.clear(section.id, null, QUOTA_UNIT_FIELD);
  }, [open, rawInputs, section.id]);

  const clearValueRaw = () => {
    for (const entry of rawInputs.list()) {
      if (entry.sectionId === section.id && entry.blockId === null && entry.field.startsWith(`${ANSWER_QUOTAS_FIELD}.`) && entry.field !== QUOTA_UNIT_FIELD) {
        rawInputs.clear(entry.sectionId, null, entry.field);
      }
    }
  };
  const setItem = (index: number, item: AnswerQuota) => onChange((current) => withItems(current, (current.answerQuotas?.items ?? []).map((old, at) => (at === index ? item : old)), current.answerQuotas?.unit ?? unit));
  const addItem = () => {
    const item = newItem(items, types);
    onChange((current) => withItems(current, [...(current.answerQuotas?.items ?? []), item], current.answerQuotas?.unit ?? unit));
    rawInputs.set({ sectionId: section.id, blockId: null, field: valueField(items.length), text: "", code: "ANSWER_QUOTA_VALUE:empty" });
  };
  /** Xóa mục `index`: số gõ dở của các mục sau dời lên một chỗ theo mục của chúng, mục bị xóa bỏ số gõ dở của nó. */
  const removeItem = (index: number) => {
    const typed = items.map((_, at) => rawInputs.get(section.id, null, valueField(at)));
    for (let at = index; at < items.length; at += 1) rawInputs.clear(section.id, null, valueField(at));
    for (let at = index + 1; at < items.length; at += 1) {
      const entry = typed[at];
      if (entry) rawInputs.set({ ...entry, field: valueField(at - 1) });
    }
    onChange((current) => withItems(current, (current.answerQuotas?.items ?? []).filter((_, at) => at !== index), current.answerQuotas?.unit ?? unit));
    requestAnimationFrame(() => {
      const rows = rootRef.current?.querySelectorAll<HTMLElement>("[data-answer-quota-item] [data-answer-quota-remove]");
      (rows?.[Math.min(index, (rows?.length ?? 1) - 1)] ?? addRef.current)?.focus();
    });
  };
  const closeDraft = () => {
    setDraft(null);
    requestAnimationFrame(() => switchRef.current?.focus());
  };
  const unitName = (value: MatrixUnit) => t(value === "PERCENT" ? "unitPercent" : "unitCount");
  const other: MatrixUnit = unit === "PERCENT" ? "COUNT" : "PERCENT";

  return (
    <section ref={rootRef} aria-labelledby={titleId} className="flex min-w-0 flex-col gap-3 rounded-md border border-border p-3" data-tsa-answer-quotas data-form-field={ANSWER_QUOTAS_FIELD}>
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 flex-col gap-0.5">
          <h4 id={titleId} className="text-label font-semibold text-text">
            {t("title")}
          </h4>
          <p className="text-caption text-text-secondary" data-testid="answer-quota-unit">
            {t("unit", { unit: unitName(unit) })}
          </p>
        </div>
        <Button ref={switchRef} type="button" variant="secondary" size="sm" disabled={open || items.length === 0} onClick={() => setConfirming(true)}>
          {t("switchUnit", { unit: unitName(other) })}
        </Button>
      </div>
      {!open && (
        <>
          {items.length === 0 ? (
            <p className="text-caption text-text-muted">{t("empty")}</p>
          ) : (
            <ul className="flex flex-col gap-3">
              {items.map((item, index) => (
                <QuotaItemRow
                  key={`${unit}-${index}-${items.length}`}
                  index={index}
                  item={item}
                  unit={unit}
                  types={types}
                  typeLabel={typeLabel}
                  converted={converted[index] ?? null}
                  issue={issue?.index === index ? issueText(issue) : undefined}
                  rawText={rawInputs.get(section.id, null, valueField(index))?.text}
                  onRaw={(text, reason) =>
                    reason === null
                      ? rawInputs.clear(section.id, null, valueField(index))
                      : rawInputs.set({ sectionId: section.id, blockId: null, field: valueField(index), text, code: `ANSWER_QUOTA_VALUE:${reason}` })
                  }
                  onChange={(next) => setItem(index, next)}
                  onRemove={() => removeItem(index)}
                />
              ))}
            </ul>
          )}
          <div>
            <Button ref={addRef} type="button" variant="secondary" size="sm" onClick={addItem}>
              <Plus aria-hidden className="size-4" />
              {t("add")}
            </Button>
          </div>
          {issue && issue.index === undefined && (
            <p id={listErrorId} role="alert" className="text-caption text-danger" data-testid="answer-quota-list-error">
              {issueText(issue)}
            </p>
          )}
        </>
      )}
      <ConfirmDialog
        open={confirming}
        onOpenChange={setConfirming}
        title={t("confirmTitle", { unit: unitName(other) })}
        description={t("confirmDescription")}
        confirmLabel={t("confirm")}
        cancelLabel={t("cancel")}
        onConfirm={() => {
          setConfirming(false);
          if (quotas) setDraft(openUnitDraft(quotas));
        }}
      />
      {draft && (
        <UnitDraftRegion
          draft={draft}
          reading={readUnitDraft(draft, section, rules, count)}
          count={count}
          typeLabel={typeLabel}
          issueText={issueText}
          onDraft={setDraft}
          onCancel={closeDraft}
          onApply={() => {
            clearValueRaw();
            onChange((current) => applyUnitDraft(current, draft, rules, current.questionCount ?? count));
            closeDraft();
          }}
        />
      )}
    </section>
  );
}

function FormatText({ formats }: { formats: readonly AnswerFormat[] }) {
  const tFormat = useTranslations("exams.structure.blockForm.conditions.answerFormats.format");
  return formats.length === 0 ? null : <>{` (${formats.map((format) => tFormat(format)).join(", ")})`}</>;
}

function QuotaItemRow({
  index,
  item,
  unit,
  types,
  typeLabel,
  converted,
  issue,
  rawText,
  onRaw,
  onChange,
  onRemove,
}: {
  index: number;
  item: AnswerQuota;
  unit: MatrixUnit;
  types: readonly QuestionType[];
  typeLabel: (type: QuestionType) => string;
  converted: number | null;
  issue: string | undefined;
  rawText: string | undefined;
  onRaw: (text: string, reason: string | null) => void;
  onChange: (item: AnswerQuota) => void;
  onRemove: () => void;
}) {
  const t = useTranslations("exams.tsa.science.quotas");
  const tFormat = useTranslations("exams.structure.blockForm.conditions.answerFormats.format");
  const format = useFormatter();
  const ids = useId();
  const position = index + 1;
  const shown = (value: number) => format.number(value, { maximumFractionDigits: 1, useGrouping: false });
  const [text, setText] = useState(() => rawText ?? shown(item.value));
  const [last, setLast] = useState(item.value);
  if (item.value !== last) {
    setLast(item.value);
    const parsed = readValue(text, unit);
    if (!parsed.ok || parsed.value !== item.value) setText(shown(item.value));
  }
  const parsed = readValue(text, unit);
  const error = !parsed.ok ? t(`problem.${parsed.reason}`) : issue;
  const errorId = `${ids}-error`;
  const convertedId = `${ids}-converted`;
  const operator = item.operator ?? "EXACT";
  const formats = item.answerFormats ?? [];
  const percent = unit === "PERCENT";

  return (
    <li className="flex min-w-0 flex-col gap-2 rounded-md border border-border bg-subtle/40 p-3" data-answer-quota-item={index} data-form-field={valueField(index)}>
      {isNumericTerm(item) && (
        <Badge className="self-start font-medium" data-answer-quota-numeric>
          {t("numericTerm")}
        </Badge>
      )}
      <div className="flex flex-wrap items-end gap-3">
        <div className="flex min-w-40 flex-col gap-1.5">
          <span className="text-caption text-text-secondary" aria-hidden>
            {t("type")}
          </span>
          <Select
            aria-label={t("typeAria", { position })}
            value={item.answerType}
            options={types.map((type) => ({ value: type, label: typeLabel(type) }))}
            onValueChange={(value) => onChange(withType(item, value as QuestionType))}
          />
        </div>
        <div className="flex min-w-32 flex-col gap-1.5">
          <span className="text-caption text-text-secondary" aria-hidden>
            {t("operator")}
          </span>
          <Select
            aria-label={t("operatorAria", { position })}
            value={operator}
            options={OPERATORS.map((value) => ({ value, label: t(`operators.${value}`) }))}
            onValueChange={(value) => onChange({ ...item, operator: value as AnswerQuotaOperator })}
          />
        </div>
        <div className="flex flex-col gap-1.5">
          <label htmlFor={`${ids}-value`} className="text-caption text-text-secondary">
            {t(percent ? "valuePercent" : "valueCount")}
          </label>
          <span className="flex flex-wrap items-center gap-2">
            <Input
              id={`${ids}-value`}
              type="text"
              inputMode={percent ? "decimal" : "numeric"}
              autoComplete="off"
              className="h-9 w-24 text-right tabular-nums"
              aria-label={t(percent ? "valuePercentAria" : "valueCountAria", { position })}
              aria-invalid={error ? true : undefined}
              aria-describedby={[error ? errorId : null, percent ? convertedId : null].filter(Boolean).join(" ") || undefined}
              value={text}
              onChange={(event) => {
                const next = event.target.value;
                setText(next);
                const value = readValue(next, unit);
                onRaw(next, value.ok ? null : value.reason);
                if (value.ok && value.value !== item.value) onChange({ ...item, value: value.value });
              }}
            />
            {percent && (
              <>
                <span aria-hidden className="text-text-muted">
                  %
                </span>
                <span id={convertedId} className="text-caption text-text-secondary tabular-nums" data-testid="answer-quota-converted">
                  {converted === null ? t("convertedUnknown") : t(operator === "AT_LEAST" ? "convertedAtLeast" : "convertedExact", { count: converted })}
                </span>
              </>
            )}
          </span>
        </div>
        <IconButton
          tone="danger"
          icon={<X />}
          aria-label={t("removeAria", { position })}
          tooltip={t("removeAria", { position })}
          className="ml-auto"
          data-answer-quota-remove
          onClick={onRemove}
        />
      </div>
      {item.answerType === "SHORT_ANSWER" && (
        <fieldset className="flex min-w-0 flex-col gap-1.5">
          <legend className="text-caption text-text-secondary">{t("formatsLegend", { position })}</legend>
          <div className="flex flex-wrap gap-x-4 gap-y-2">
            {FORMATS.map((value) => {
              const id = `${ids}-format-${value}`;
              return (
                <span key={value} className="inline-flex items-center gap-2">
                  <Checkbox
                    id={id}
                    checked={formats.includes(value)}
                    onCheckedChange={(checked) => onChange(withFormats(item, checked === true ? [...formats, value] : formats.filter((format) => format !== value)))}
                  />
                  <label htmlFor={id} className="text-body text-text">
                    {tFormat(value)}
                  </label>
                </span>
              );
            })}
          </div>
          <p className="text-caption text-text-muted">{t("formatsHint")}</p>
        </fieldset>
      )}
      {error && (
        <p id={errorId} role="alert" className="text-caption text-danger">
          {error}
        </p>
      )}
    </li>
  );
}

function UnitDraftRegion({
  draft,
  reading,
  count,
  typeLabel,
  issueText,
  onDraft,
  onCancel,
  onApply,
}: {
  draft: AnswerQuotaUnitDraft;
  reading: UnitDraftReading;
  count: number | null;
  typeLabel: (type: QuestionType) => string;
  issueText: (issue: AnswerQuotaIssue) => string;
  onDraft: (draft: AnswerQuotaUnitDraft) => void;
  onCancel: () => void;
  onApply: () => void;
}) {
  const t = useTranslations("exams.tsa.science.quotas");
  const ids = useId();
  const [texts, setTexts] = useState<string[]>(() => draft.items.map(() => ""));
  const percent = draft.unit === "PERCENT";
  const unitName = t(percent ? "unitPercent" : "unitCount");
  const problems = texts.map((text) => {
    const value = readValue(text, draft.unit);
    return value.ok || value.reason === "empty" ? null : value.reason;
  });
  const canApply = reading.canApply && problems.every((problem) => problem === null);

  return (
    <section aria-labelledby={`${ids}-title`} className="flex min-w-0 flex-col gap-3 rounded-md border border-primary-600/40 bg-subtle p-3" data-answer-quota-draft>
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h5 id={`${ids}-title`} className="text-label font-semibold text-text">
          {t("draftTitle", { unit: unitName })}
        </h5>
        <span className="text-caption text-text-secondary">{count === null ? t("denominatorUnknown") : t("denominator", { count })}</span>
      </div>
      <p className="text-caption text-text-secondary">{t("draftHint")}</p>
      <ul className="flex flex-col gap-2">
        {draft.items.map((item, index) => {
          const position = index + 1;
          const inputId = `${ids}-${index}`;
          const problem = problems[index];
          return (
            <li key={index} className="flex flex-col gap-1" data-answer-quota-draft-item={index}>
              <div className="flex flex-wrap items-center gap-2">
                <label htmlFor={inputId} className="min-w-48 flex-1 text-body text-text">
                  {typeLabel(item.answerType)}
                  <FormatText formats={item.answerFormats} />
                  {" · "}
                  {t(`operators.${item.operator}`)}
                </label>
                <span className="flex items-center gap-1">
                  <Input
                    id={inputId}
                    type="text"
                    inputMode={percent ? "decimal" : "numeric"}
                    autoComplete="off"
                    className="h-9 w-24 text-right tabular-nums"
                    aria-label={t(percent ? "valuePercentAria" : "valueCountAria", { position })}
                    aria-invalid={problem ? true : undefined}
                    aria-describedby={problem ? `${inputId}-error` : percent ? `${inputId}-converted` : undefined}
                    value={texts[index] ?? ""}
                    onChange={(event) => {
                      const next = event.target.value;
                      setTexts((current) => current.map((text, at) => (at === index ? next : text)));
                      const value = readValue(next, draft.unit);
                      onDraft({ ...draft, items: draft.items.map((old, at) => (at === index ? { ...old, value: value.ok ? value.value : null } : old)) });
                    }}
                  />
                  {percent && (
                    <span aria-hidden className="text-text-muted">
                      %
                    </span>
                  )}
                </span>
                {percent && (
                  <span id={`${inputId}-converted`} className="w-24 text-right text-caption text-text-secondary tabular-nums" data-testid="answer-quota-draft-converted">
                    {reading.converted[index] == null
                      ? t("convertedUnknown")
                      : t(item.operator === "AT_LEAST" ? "convertedAtLeast" : "convertedExact", { count: reading.converted[index]! })}
                  </span>
                )}
              </div>
              {problem && (
                <p id={`${inputId}-error`} role="alert" className="text-caption text-danger">
                  {t(`problem.${problem}`)}
                </p>
              )}
            </li>
          );
        })}
      </ul>
      {reading.issue && (
        <p role="alert" className="text-caption text-danger" data-testid="answer-quota-draft-error">
          {issueText(reading.issue)}
        </p>
      )}
      <div className="flex flex-wrap justify-end gap-2">
        <Button type="button" variant="secondary" size="sm" onClick={onCancel}>
          {t("cancel")}
        </Button>
        <Button type="button" size="sm" disabled={!canApply} onClick={onApply}>
          {t("apply")}
        </Button>
      </div>
    </section>
  );
}
