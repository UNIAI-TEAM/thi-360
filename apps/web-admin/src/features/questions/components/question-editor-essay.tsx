"use client";

import { Badge, Button, FormField, Input, useListFlip } from "@thi360/ui";
import { PenLine, Plus } from "lucide-react";
import { useFormatter, useTranslations } from "next-intl";
import { useId, useRef } from "react";
import { useFieldArray, useFormContext, useWatch } from "react-hook-form";
import { formatDisplayScore } from "@/features/exams/display-number";
import { emptyCriterion, rubricTotal, type QuestionEditorValues } from "../editor-form";
import {
  FieldErrorText,
  GroupError,
  RowActions,
  useAnnounce,
  useEditorError,
  type BodyPath,
} from "./question-editor-shared";
import { RichTextField } from "./question-editor-rich-field";

/**
 * Hướng dẫn chấm câu Tự luận (UNI-2599 mục 2.1, chấm tay): tiêu chí chấm thêm, xóa, đổi thứ tự được, mỗi tiêu chí có
 * tỷ trọng quy đổi theo điểm câu trong bài (R-6, E-17). Bài làm mẫu và số chữ gợi ý không bắt buộc.
 */
export function EssayEditor({ prefix }: { prefix: BodyPath }) {
  const t = useTranslations("questions.editor.essay");
  const format = useFormatter();
  const announce = useAnnounce();
  const groupId = useId();
  const addRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLOListElement>(null);
  const { control, register } = useFormContext<QuestionEditorValues>();
  const { fields, append, remove, move } = useFieldArray({ control, name: `${prefix}.rubric`, keyName: "rowKey" });
  useListFlip(
    listRef,
    fields.map((field) => field.rowKey),
  );
  const rubric = useWatch({ control, name: `${prefix}.rubric` }) ?? [];
  const total = rubricTotal(rubric);
  const groupError = useEditorError(`${prefix}.rubric`);
  const sampleError = useEditorError(`${prefix}.sampleAnswer`);
  const guideError = useEditorError(`${prefix}.gradingGuide`);
  const wordLimitError = useEditorError(`${prefix}.wordLimit`);

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center gap-2">
        <Badge>
          <PenLine aria-hidden className="me-1 size-3.5" />
          {t("manualGrading")}
        </Badge>
      </div>

      <FormField label={t("gradingGuide")} required hint={t("gradingGuideHint")} error={guideError}>
        {(controlProps) => (
          <RichTextField {...controlProps} aria-label={t("gradingGuide")} name={`${prefix}.gradingGuide`} />
        )}
      </FormField>

      <fieldset className="m-0 flex min-w-0 flex-col gap-3 border-0 p-0" aria-describedby={`${groupId}-hint`}>
        <legend className="text-label font-semibold text-text">{t("rubricLegend")}</legend>
        <p id={`${groupId}-hint`} className="text-body text-text-muted">
          {t("rubricHint")}
        </p>
        <GroupError id={`${groupId}-error`} message={groupError} />
        <ol ref={listRef} className="m-0 flex list-none flex-col gap-2 p-0">
          {fields.map((field, index) => (
            <CriterionRow
              key={field.rowKey}
              flipKey={field.rowKey}
              prefix={prefix}
              index={index}
              count={fields.length}
              onMove={(from, to) => {
                move(from, to);
                announce(t("moved", { number: from + 1, position: to + 1 }));
              }}
              onRemove={() => {
                remove(index);
                announce(t("removed", { number: index + 1 }));
                addRef.current?.focus();
              }}
            />
          ))}
        </ol>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <Button
            ref={addRef}
            type="button"
            variant="outline"
            size="sm"
            onClick={() => {
              append(emptyCriterion(), { shouldFocus: true, focusName: `${prefix}.rubric.${fields.length}.description` });
              announce(t("added", { number: fields.length + 1 }));
            }}
          >
            <Plus aria-hidden />
            {t("add")}
          </Button>
          {rubric.length > 0 && (
            <p className="flex items-center gap-1.5 text-caption font-medium text-text-secondary">
              {t("totalOnly", { total: formatDisplayScore(format, total) })}
            </p>
          )}
        </div>
      </fieldset>

      <div className="grid gap-3 @lg:grid-cols-[minmax(0,1fr)_12rem]">
        <FormField label={t("sampleAnswer")} hint={t("sampleAnswerHint")} error={sampleError}>
          {(controlProps) => (
            <RichTextField {...controlProps} aria-label={t("sampleAnswer")} name={`${prefix}.sampleAnswer`} />
          )}
        </FormField>
        <FormField label={t("wordLimit")} hint={t("wordLimitHint")} error={wordLimitError}>
          {(controlProps) => (
            <Input {...controlProps} inputMode="numeric" autoComplete="off" {...register(`${prefix}.wordLimit`)} />
          )}
        </FormField>
      </div>
    </div>
  );
}

function CriterionRow({
  prefix,
  flipKey,
  index,
  count,
  onMove,
  onRemove,
}: {
  prefix: BodyPath;
  flipKey: string;
  index: number;
  count: number;
  onMove: (from: number, to: number) => void;
  onRemove: () => void;
}) {
  const t = useTranslations("questions.editor.essay");
  const { register } = useFormContext<QuestionEditorValues>();
  const number = index + 1;
  const inputId = useId();
  const descriptionError = useEditorError(`${prefix}.rubric.${index}.description`);
  const pointsError = useEditorError(`${prefix}.rubric.${index}.points`);
  return (
    <li data-flip-key={flipKey} className="flex flex-col gap-1.5 rounded-lg border border-border bg-surface p-2.5">
      <div className="flex flex-wrap items-start gap-2 @md:flex-nowrap">
        <span aria-hidden className="mt-2.5 w-6 shrink-0 font-semibold text-text">
          {number}.
        </span>
        <div className="min-w-0 flex-1 basis-48">
          <RichTextField
            id={inputId}
            aria-label={t("descriptionLabel", { number })}
            aria-invalid={descriptionError ? true : undefined}
            aria-describedby={descriptionError ? `${inputId}-error` : undefined}
            name={`${prefix}.rubric.${index}.description`}
          />
        </div>
        <div className="flex w-24 shrink-0 flex-col gap-1">
          <label htmlFor={`${inputId}-points`} className="text-caption font-medium text-text-secondary">
            {t("weightLabel")}
          </label>
          <Input
            id={`${inputId}-points`}
            inputMode="decimal"
            autoComplete="off"
            aria-label={t("pointsLabel", { number })}
            aria-invalid={pointsError ? true : undefined}
            aria-describedby={pointsError ? `${inputId}-points-error` : undefined}
            {...register(`${prefix}.rubric.${index}.points`)}
          />
        </div>
        <RowActions index={index} count={count} name={t("rowName", { number })} onMove={onMove} onRemove={onRemove} />
      </div>
      <FieldErrorText id={`${inputId}-error`} message={descriptionError} />
      <FieldErrorText id={`${inputId}-points-error`} message={pointsError} />
    </li>
  );
}
