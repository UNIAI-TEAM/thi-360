export type ReaderAllowKind = "a" | "b" | "c";

export interface ReaderAllowEntry {
  /** Đường dẫn tương đối dưới `apps/web-admin/src/features/exams/`. */
  file: string;
  /** Tên hàm cấp module chứa chỗ đọc (hoặc `<module>`). */
  fn: string;
  kind: ReaderAllowKind;
  owner: string;
  until?: string;
}

/**
 * Danh sách cho phép chỗ đọc trực tiếp `QuestionBlock.questionCount | setCount | setSize` (kế hoạch B5).
 * Tập (p) được ghi cứng trong `row-counts-readers.test.ts`. Không thêm mục cho tệp của Worker C hay `exams/trial/**`.
 */
export const ROW_COUNT_READERS_ALLOW: readonly ReaderAllowEntry[] = [
  { file: "allocation.ts", fn: "fillReviewCounts", kind: "b", owner: "T9" },
  { file: "api-mapping.ts", fn: "templateBlock", kind: "b", owner: "T9" },
  { file: "components/block-matrix-editor.tsx", fn: "BlockMatrixEditor", kind: "c", owner: "T9" },
  { file: "components/exam-structure-changes.ts", fn: "describeStructureChanges", kind: "b", owner: "T9" },
  { file: "matrix.ts", fn: "validateBlock", kind: "b", owner: "T9" },
  { file: "subject-forms/fit.ts", fn: "commonReason", kind: "b", owner: "T9" },
  { file: "subject-forms/fit.ts", fn: "setSizeMismatch", kind: "b", owner: "T9" },
  { file: "subject-forms/row-blocking.ts", fn: "rowFormBlockingRule", kind: "b", owner: "T9" },
];
