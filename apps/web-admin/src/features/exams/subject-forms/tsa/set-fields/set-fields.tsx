"use client";

import { cn, Input, Label } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useId, useState } from "react";
import { LOCKED_FIELD } from "../../../components/locked-field";
import type { SetFieldKey, SetFieldsErrors, SetFieldsValue } from "./model";

export interface SetFieldsProps {
  value: SetFieldsValue;
  onChange: (value: SetFieldsValue) => void;
  readOnly?: boolean;
  errors?: SetFieldsErrors;
  /** Ô vừa thành (hoặc thôi là) chuỗi không phải số nguyên từ 0: cha ghi lỗi và chặn lưu. */
  onInvalidChange?: (field: SetFieldKey, invalid: boolean, text: string) => void;
  idPrefix?: string;
}

const INTEGER = /^\d+$/;

function parseOptionalInt(text: string): number | null | undefined {
  const trimmed = text.trim();
  if (trimmed === "") return null;
  if (!INTEGER.test(trimmed)) return undefined;
  return Number(trimmed);
}

function formatOptionalInt(value: number | null): string {
  return value === null ? "" : String(value);
}

function IntegerField({
  id,
  label,
  value,
  error,
  readOnly,
  fieldKey,
  onValueChange,
  onInvalidChange,
}: {
  id?: string;
  label: string;
  value: number | null;
  error?: string;
  readOnly?: boolean;
  fieldKey: SetFieldKey;
  onValueChange: (value: number | null) => void;
  onInvalidChange?: (field: SetFieldKey, invalid: boolean, text: string) => void;
}) {
  const fallbackId = useId();
  const inputId = id ?? fallbackId;
  const errorId = `${inputId}-error`;
  const [text, setText] = useState(() => formatOptionalInt(value));
  const [lastValue, setLastValue] = useState(value);
  const parsed = parseOptionalInt(text);

  if (value !== lastValue) {
    setLastValue(value);
    if (parsed !== value) setText(formatOptionalInt(value));
  }

  return (
    <div className="flex flex-col gap-1.5">
      <Label htmlFor={inputId}>{label}</Label>
      <Input
        id={inputId}
        type="text"
        inputMode="numeric"
        autoComplete="off"
        readOnly={readOnly}
        aria-readonly={readOnly || undefined}
        aria-invalid={error || parsed === undefined ? true : undefined}
        aria-describedby={error ? errorId : undefined}
        data-set-field={fieldKey}
        value={text}
        className={cn("h-9 text-right tabular-nums", readOnly && LOCKED_FIELD)}
        onChange={(event) => {
          if (readOnly) return;
          const next = event.target.value;
          setText(next);
          const nextValue = parseOptionalInt(next);
          if ((nextValue === undefined) !== (parsed === undefined)) onInvalidChange?.(fieldKey, nextValue === undefined, next);
          if (nextValue !== undefined && nextValue !== value) {
            onValueChange(nextValue);
          }
        }}
      />
      {error && (
        <p id={errorId} role="alert" className="text-caption text-danger">
          {error}
        </p>
      )}
    </div>
  );
}

export function SetFields({ value, onChange, readOnly = false, errors, idPrefix, onInvalidChange }: SetFieldsProps) {
  const t = useTranslations("exams.tsa.rows.setFields");
  const update = (field: SetFieldKey, next: number | null) => {
    if (readOnly) return;
    onChange({ ...value, [field]: next });
  };
  const fieldId = (field: SetFieldKey) => (idPrefix ? `${idPrefix}-${field}` : undefined);

  return (
    <div className="flex min-w-0 flex-col gap-4" data-tsa-set-fields>
      <fieldset className="flex min-w-0 flex-col gap-2 rounded-md border border-border p-3">
        <legend className="px-1 text-label font-semibold text-text">{t("setCountLegend")}</legend>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <IntegerField
            id={fieldId("setCountMin")}
            fieldKey="setCountMin"
            label={t("setCountMin")}
            value={value.setCountMin}
            error={errors?.setCountMin}
            readOnly={readOnly}
            onValueChange={(next) => update("setCountMin", next)}
            onInvalidChange={onInvalidChange}
          />
          <IntegerField
            id={fieldId("setCountMax")}
            fieldKey="setCountMax"
            label={t("setCountMax")}
            value={value.setCountMax}
            error={errors?.setCountMax}
            readOnly={readOnly}
            onValueChange={(next) => update("setCountMax", next)}
            onInvalidChange={onInvalidChange}
          />
        </div>
      </fieldset>
      <fieldset className="flex min-w-0 flex-col gap-2 rounded-md border border-border p-3">
        <legend className="px-1 text-label font-semibold text-text">{t("setSizeLegend")}</legend>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <IntegerField
            id={fieldId("setSizeMin")}
            fieldKey="setSizeMin"
            label={t("setSizeMin")}
            value={value.setSizeMin}
            error={errors?.setSizeMin}
            readOnly={readOnly}
            onValueChange={(next) => update("setSizeMin", next)}
            onInvalidChange={onInvalidChange}
          />
          <IntegerField
            id={fieldId("setSizeMax")}
            fieldKey="setSizeMax"
            label={t("setSizeMax")}
            value={value.setSizeMax}
            error={errors?.setSizeMax}
            readOnly={readOnly}
            onValueChange={(next) => update("setSizeMax", next)}
            onInvalidChange={onInvalidChange}
          />
        </div>
      </fieldset>
      <IntegerField
        id={fieldId("questionCount")}
        fieldKey="questionCount"
        label={t("totalChildren")}
        value={value.questionCount}
        error={errors?.questionCount}
        readOnly={readOnly}
        onValueChange={(next) => update("questionCount", next)}
        onInvalidChange={onInvalidChange}
      />
    </div>
  );
}
