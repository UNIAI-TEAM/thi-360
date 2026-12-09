"use client";

import { Select, type SelectProps } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { CHILD_QUESTION_TYPES, isChildQuestionType, type QuestionType } from "@/features/content/types";

const ANY = "__ANY__";

export interface ChildAnswerTypeSelectProps extends Omit<SelectProps, "value" | "options" | "onValueChange"> {
  value: QuestionType | null;
  onValueChange: (value: QuestionType | null) => void;
  /** Giới hạn danh sách dạng câu con theo luật kỳ thi; luôn lọc qua `isChildQuestionType`. */
  allowedTypes?: readonly QuestionType[];
  /** Nhãn của lựa chọn `null` (mặc định dùng `exams.structure.block.childAnswerTypeAny`). */
  anyLabel?: string;
  /** Tùy biến nhãn từng dạng câu; mặc định dùng `content.questionType.<type>`. */
  typeLabel?: (type: QuestionType) => string;
  "data-field"?: string;
  "data-form-field"?: string;
}

/**
 * Ô chọn loại câu con (`childAnswerType`) cho dòng Bộ câu hỏi (`QUESTION_SET`),
 * dùng chung cho `BlockEditor`, `RowEditor` và `MatrixStructureBlock` (UNI-3110).
 * Danh sách lựa chọn lấy từ hằng dùng chung `CHILD_QUESTION_TYPES` (UNI-3111).
 */
export function ChildAnswerTypeSelect({
  value,
  onValueChange,
  allowedTypes = CHILD_QUESTION_TYPES,
  anyLabel,
  typeLabel,
  ...rest
}: ChildAnswerTypeSelectProps) {
  const tBlock = useTranslations("exams.structure.block");
  const tContent = useTranslations("content");
  const labelOf = typeLabel ?? ((type: QuestionType) => tContent(`questionType.${type}`));
  const validTypes = allowedTypes.filter(isChildQuestionType);
  const options = [
    { value: ANY, label: anyLabel ?? tBlock("childAnswerTypeAny") },
    ...validTypes.map((type) => ({ value: type, label: labelOf(type) })),
  ];
  // Giữ hiển thị giá trị cũ nếu bài lưu sẵn dạng ngoài danh sách hiện hành để tránh mất giá trị âm thầm.
  if (value !== null && !validTypes.some((type) => type === value)) {
    options.push({ value, label: labelOf(value) });
  }
  return (
    <Select
      {...rest}
      value={value ?? ANY}
      options={options}
      onValueChange={(next) => onValueChange(next === ANY ? null : (next as QuestionType))}
    />
  );
}
