import { configuredCount, configuredSets } from "../../../row-counts";
import type { QuestionBlock } from "../../../types";

export interface SetFieldsValue {
  setCountMin: number | null;
  setCountMax: number | null;
  setSizeMin: number | null;
  setSizeMax: number | null;
  questionCount: number | null;
}

export type SetFieldKey = keyof SetFieldsValue;
export type SetFieldsErrors = Partial<Record<SetFieldKey, string>>;

type SetSourceBlock = Pick<QuestionBlock, "questionType" | "questionCount" | "setCount" | "setSize" | "setCountRange" | "setSizeRange">;

/** Đọc khoảng số chùm, cỡ chùm và tổng câu con từ `QuestionBlock`. */
export function readSetFields(block: SetSourceBlock): SetFieldsValue {
  const sets = configuredSets(block);
  const questionCount = configuredCount(block);
  return {
    setCountMin: sets.count ?? block.setCountRange?.min ?? null,
    setCountMax: sets.count ?? block.setCountRange?.max ?? null,
    setSizeMin: sets.size ?? block.setSizeRange?.min ?? null,
    setSizeMax: sets.size ?? block.setSizeRange?.max ?? null,
    questionCount,
  };
}

/**
 * Chuyển giá trị ô chùm thành bản vá của `QuestionBlock`, giữ nguyên mọi điều kiện đang có.
 * Khi cả hai chiều đều cố định (`min === max`) thì ghi `setCount`/`setSize`; cố định một chiều thì dùng `*Range`
 * với `min = max` để không vi phạm bất biến `setCount` và `setSize` phải đi cùng nhau.
 */
export function setFieldsToBlockPatch(value: SetFieldsValue): Partial<QuestionBlock> {
  const hasCount = value.setCountMin !== null && value.setCountMax !== null;
  const hasSize = value.setSizeMin !== null && value.setSizeMax !== null;
  const countFixed = hasCount && value.setCountMin === value.setCountMax;
  const sizeFixed = hasSize && value.setSizeMin === value.setSizeMax;

  if (countFixed && sizeFixed) {
    const setCount = value.setCountMin!;
    const setSize = value.setSizeMin!;
    return {
      setCount,
      setSize,
      questionCount: setCount * setSize,
      setCountRange: undefined,
      setSizeRange: undefined,
    };
  }

  return {
    setCount: null,
    setSize: null,
    questionCount: value.questionCount,
    setCountRange: hasCount ? { min: value.setCountMin!, max: value.setCountMax! } : undefined,
    setSizeRange: hasSize ? { min: value.setSizeMin!, max: value.setSizeMax! } : undefined,
  };
}
