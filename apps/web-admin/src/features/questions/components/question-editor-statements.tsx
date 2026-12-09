"use client";

import { Button, useListFlip } from "@thi360/ui";
import { Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useRef } from "react";
import { useFieldArray, useFormContext } from "react-hook-form";
import { emptyStatement, type QuestionEditorValues } from "../editor-form";
import { RichTextField } from "./question-editor-rich-field";
import {
  FieldErrorText,
  GroupError,
  RowActions,
  statementLetter,
  useAnnounce,
  useEditorError,
  type BodyPath,
} from "./question-editor-shared";

/**
 * Các ý của câu Đúng / Sai: mỗi ý một nhóm radio Đúng/Sai (canvas `CauHoiDungSaiForm`). Câu hỏi không mang điểm hay cách
 * chấm (UNI-3061, UNI-3077): điểm từng ý và cách chấm đặt ở bước Thiết lập điểm của bài thi.
 */
export function StatementsEditor({ prefix }: { prefix: BodyPath }) {
  const t = useTranslations("questions.editor.statements");
  const announce = useAnnounce();
  const groupId = useId();
  const addRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLOListElement>(null);
  const { control } = useFormContext<QuestionEditorValues>();
  const { fields, append, remove, move } = useFieldArray({ control, name: `${prefix}.statements`, keyName: "rowKey" });
  useListFlip(
    listRef,
    fields.map((field) => field.rowKey),
  );
  const groupError = useEditorError(`${prefix}.statements`);

  return (
    <div className="flex flex-col gap-3">
      <p className="text-body text-text-muted">{t("hint")}</p>
      <GroupError id={`${groupId}-error`} message={groupError} />
      <ol ref={listRef} className="m-0 flex list-none flex-col gap-2 p-0">
        {fields.map((field, index) => (
          <StatementRow
            key={field.rowKey}
            flipKey={field.rowKey}
            prefix={prefix}
            index={index}
            count={fields.length}
            onMove={(from, to) => {
              move(from, to);
              announce(t("moved", { letter: statementLetter(from), position: to + 1 }));
            }}
            onRemove={() => {
              remove(index);
              announce(t("removed", { letter: statementLetter(index) }));
              addRef.current?.focus();
            }}
          />
        ))}
      </ol>
      <Button
        ref={addRef}
        type="button"
        variant="outline"
        size="sm"
        className="self-start"
        onClick={() => {
          append(emptyStatement(), { shouldFocus: true, focusName: `${prefix}.statements.${fields.length}.content` });
          announce(t("added", { letter: statementLetter(fields.length) }));
        }}
      >
        <Plus aria-hidden />
        {t("add")}
      </Button>
    </div>
  );
}

function StatementRow({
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
  const t = useTranslations("questions.editor.statements");
  const { register } = useFormContext<QuestionEditorValues>();
  const letter = statementLetter(index);
  const inputId = useId();
  const contentError = useEditorError(`${prefix}.statements.${index}.content`);
  const answerError = useEditorError(`${prefix}.statements.${index}.answer`);
  return (
    <li data-flip-key={flipKey} className="flex flex-col gap-2 rounded-lg border border-border bg-surface p-2.5">
      <div className="flex flex-wrap items-center gap-2 @md:flex-nowrap">
        <span aria-hidden className="w-6 shrink-0 font-semibold text-text">
          {letter})
        </span>
        <div className="min-w-0 flex-1 basis-48">
          <RichTextField
            id={inputId}
            aria-label={t("contentLabel", { letter })}
            aria-invalid={contentError ? true : undefined}
            aria-describedby={contentError ? `${inputId}-error` : undefined}
            name={`${prefix}.statements.${index}.content`}
          />
        </div>
        <RowActions index={index} count={count} name={t("rowName", { letter })} onMove={onMove} onRemove={onRemove} />
      </div>
      <FieldErrorText id={`${inputId}-error`} message={contentError} />
      <div className="flex flex-wrap items-center gap-x-5 gap-y-1 ps-8">
        <fieldset
          className="m-0 flex flex-wrap items-center gap-x-5 gap-y-1 border-0 p-0"
          aria-describedby={answerError ? `${inputId}-answer-error` : undefined}
        >
          <legend className="sr-only">{t("answerLegend", { letter })}</legend>
          {(["TRUE", "FALSE"] as const).map((value) => (
            <label key={value} className="flex min-h-10 items-center gap-2 text-body text-text">
              <input
                type="radio"
                value={value}
                className="size-4 accent-primary-fill"
                {...register(`${prefix}.statements.${index}.answer`)}
              />
              {t(value === "TRUE" ? "true" : "false")}
            </label>
          ))}
        </fieldset>
      </div>
      <GroupError id={`${inputId}-answer-error`} message={answerError} />
    </li>
  );
}
