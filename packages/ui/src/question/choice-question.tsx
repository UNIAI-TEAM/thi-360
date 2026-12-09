"use client";

import { Check } from "lucide-react";
import { useId } from "react";
import { Checkbox } from "../components/checkbox";
import { useUiStrings } from "../components/ui-strings";
import { cn } from "../lib/cn";
import { focusRing } from "../lib/styles";
import { RichTextView } from "../rich-text";
import { optionLetter, orderById } from "./helpers";
import type { ChoiceOption, QuestionReview } from "./types";

/**
 * Danh sách phương án của câu Một đáp án / Nhiều đáp án (LT 8, canvas `CauHoi*Thi`):
 * chữ cái theo `optionOrder` đã nhận, đáp án lưu id không lưu chữ cái (F22).
 * `review`: hiện "Bạn chọn" / "Đáp án đúng" trên từng phương án, không sửa được.
 */
export function ChoiceList({
  options,
  optionOrder,
  selected,
  multiple,
  onChange,
  review,
  groupLabel,
}: {
  options: ChoiceOption[];
  optionOrder?: string[];
  selected: string[];
  multiple: boolean;
  onChange?: (ids: string[]) => void;
  review?: QuestionReview;
  /** Tên nhóm radio/checkbox (ví dụ "Câu 19"). */
  groupLabel: string;
}) {
  const strings = useUiStrings().question;
  const name = useId();
  const ordered = orderById(options, optionOrder);
  // Không có khóa đáp án (`option.correct` thiếu ở mọi phương án) thì không có gì để so: ẩn đáp án, tránh
  // chip "Bạn chọn · Sai" tự suy ra từ dữ liệu thiếu.
  const showAnswers =
    review !== undefined &&
    (review.showAnswers ?? true) &&
    options.some((option) => option.correct !== undefined);
  return (
    <fieldset
      aria-label={groupLabel}
      className="m-0 flex min-w-0 flex-col gap-2.5 border-0 p-0"
      data-question-options=""
    >
      <legend className="sr-only">
        {multiple ? strings.chooseMultiple : strings.chooseSingle}
      </legend>
      {multiple && review === undefined && (
        <p className="text-caption text-text-secondary">{strings.chooseMultiple}</p>
      )}
      {ordered.map((option, index) => {
        const checked = selected.includes(option.id);
        const isCorrect = option.correct === true;
        const letter = optionLetter(index);
        const rowId = `${name}-${option.id}`;
        const tags = review === undefined ? [] : reviewTags(checked, isCorrect, showAnswers, multiple, strings);
        return (
          <label
            key={option.id}
            htmlFor={review ? undefined : rowId}
            className={cn(
              "flex min-h-13 flex-wrap items-center gap-x-3 gap-y-1 rounded-xl border px-3.5 py-2.5 text-title text-text",
              review === undefined && "cursor-pointer transition-colors duration-(--duration-instant) ease-(--ease-out) motion-reduce:transition-none",
              review === undefined && (checked ? "border-primary-600 bg-success-bg" : "border-border bg-surface hover:border-border-strong"),
              review !== undefined && optionReviewClass(checked, isCorrect, showAnswers),
            )}
          >
            {review === undefined ? (
              multiple ? (
                <Checkbox
                  id={rowId}
                  checked={checked}
                  onCheckedChange={(next) =>
                    onChange?.(
                      next === true
                        ? [...selected, option.id]
                        : selected.filter((id) => id !== option.id),
                    )
                  }
                />
              ) : (
                <input
                  id={rowId}
                  type="radio"
                  name={name}
                  checked={checked}
                  onChange={() => {
                    if (!checked) onChange?.([option.id]);
                  }}
                  onClick={() => {
                    // Bấm hay Space lên phương án đang chọn là bỏ chọn: giá trị về null (AC-7).
                    if (checked) onChange?.([]);
                  }}
                  className={cn("size-5 shrink-0 accent-primary-fill", focusRing)}
                />
              )
            ) : (
              <OptionMarker kind={multiple ? "checkbox" : "radio"} filled={checked} correct={isCorrect && showAnswers} />
            )}
            <span className="font-semibold">{letter}.</span>
            {/* Từ hai huy hiệu: nền 8rem để hàng hẹp đẩy huy hiệu xuống dòng; nền 0 làm chữ co còn một ký tự
                mỗi dòng (UNI-3040). Không hoặc một huy hiệu giữ nền 0 để bố cục cũ không đổi. */}
            <div data-exam-content className={cn("min-w-0 wrap-break-word", tags.length > 1 ? "flex-[1_1_8rem]" : "flex-1")}>
              <RichTextView html={option.content} />
            </div>
            {tags.map((tag) => (
              <ReviewTag key={tag.label} label={tag.label} tone={tag.tone} />
            ))}
          </label>
        );
      })}
    </fieldset>
  );
}

type ReviewTagSpec = { label: string; tone: ReviewTagTone };

function reviewTags(
  checked: boolean,
  correct: boolean,
  showAnswers: boolean,
  multiple: boolean,
  strings: ReturnType<typeof useUiStrings>["question"],
): ReviewTagSpec[] {
  const tags: ReviewTagSpec[] = [];
  if (checked) {
    tags.push(
      correct || !showAnswers
        ? { label: strings.yourPickTag, tone: "neutral" }
        : { label: strings.yourPickWrongTag, tone: "wrong" },
    );
  }
  if (showAnswers && correct) tags.push({ label: strings.correctAnswerTag, tone: "correct" });
  if (showAnswers && correct && !checked && multiple) tags.push({ label: strings.notPickedTag, tone: "partial" });
  return tags;
}

function optionReviewClass(checked: boolean, correct: boolean, showAnswers: boolean): string {
  if (checked && correct) return "border-2 border-success bg-success-bg";
  if (checked && !correct && showAnswers) return "border-2 border-dashed border-danger bg-danger-bg";
  if (checked) return "border-2 border-primary-600 bg-success-bg";
  if (correct && showAnswers) return "border-2 border-success bg-success-bg";
  return "border-border bg-surface";
}

/** Radio/checkbox chỉ đọc của review: không focus, không đổi được. */
function OptionMarker({ kind, filled, correct }: { kind: "radio" | "checkbox"; filled: boolean; correct: boolean }) {
  const tone = correct ? "border-success text-success" : "border-border-strong text-text-muted";
  if (kind === "checkbox") {
    return (
      <span aria-hidden className={cn("grid size-5 shrink-0 place-items-center rounded-[5px] border-2", filled ? "border-transparent bg-success text-surface" : tone)}>
        {filled && <Check aria-hidden className="size-3.5" strokeWidth={3} />}
      </span>
    );
  }
  return (
    <span aria-hidden className={cn("grid size-5 shrink-0 place-items-center rounded-full border-2", tone)}>
      {filled && <span className={cn("size-2.5 rounded-full", correct ? "bg-success" : "bg-danger")} />}
    </span>
  );
}

type ReviewTagTone = "correct" | "wrong" | "partial" | "neutral" | "info";

/** Nhãn nhỏ trên từng phương án/ô ở review ("Bạn chọn", "Đáp án đúng"…). */
export function ReviewTag({ label, tone }: { label: string; tone: ReviewTagTone }) {
  const toneClass =
    tone === "correct"
      ? "bg-success text-surface"
      : tone === "wrong"
        ? "border border-dashed border-danger bg-surface text-danger"
        : tone === "partial"
          ? "border border-dashed border-warning bg-surface text-warning"
          : tone === "info"
            ? "border border-info bg-info-bg text-info"
            : "border border-border-strong bg-surface text-text";
  return (
    <span className={cn("inline-flex h-6 items-center rounded-md px-2 text-caption font-semibold whitespace-nowrap", toneClass)}>
      {label}
    </span>
  );
}
