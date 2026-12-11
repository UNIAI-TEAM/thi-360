import { isFlexibleSet } from "../matrix";
import { configuredSets } from "../row-counts";
import type { ExamSection } from "../types";
import type { BlockingIssue, FormBlockingRule } from "./blocking";

/** Mã lỗi chặn lưu của MT: ánh xạ tới khóa chữ báo lỗi tại `exams.subjectForm.matrix.errors`. */
export const MATRIX_ISSUE_CODES = {
  setMin: "SET_COUNT_MIN",
  setSizeMin: "SET_SIZE_MIN",
  choiceBelowChildren: "CHOICE_BELOW_CHILDREN",
  structurePercentTotal: "STRUCTURE_PERCENT_TOTAL",
} as const;

/** Tên ô (`data-form-field`) của MT: đích của lỗi chặn lưu, của `?block=`, bấm lỗi kiểm tra và tóm tắt. */
export const MATRIX_FIELDS = {
  /** Cả khối Cấu trúc thành phần: đích mặc định (`navigation.ts`). */
  structure: "STRUCTURE",
  choice: "CHOICE",
  sets: "SETS",
  children: "CHILDREN",
  single: "SINGLE",
  fill: "FILL",
  setSource: "SET_SOURCE",
  rowCount: (blockId: string) => `COUNT:${blockId}`,
  rowSets: (blockId: string) => `SETS:${blockId}`,
  rowSetSize: (blockId: string) => `SET_SIZE:${blockId}`,
} as const;

/** Lỗi chặn lưu tính từ bản nháp của một môn MT trên danh sách dòng động. */
export function matrixBlockingIssues(section: ExamSection): BlockingIssue[] {
  const issues: BlockingIssue[] = [];
  const fixedSetBlocks = section.blocks.filter((block) => block.questionType === "QUESTION_SET" && !isFlexibleSet(block));

  for (const block of fixedSetBlocks) {
    const { count: rawSets, size: rawSize } = configuredSets(block);
    const sets = rawSets ?? 0;
    const size = rawSize ?? 0;
    if (sets < 1) {
      issues.push({ code: MATRIX_ISSUE_CODES.setMin, sectionId: section.id, blockId: block.id, field: MATRIX_FIELDS.rowSets(block.id) });
    }
    if (size < 1) {
      issues.push({ code: MATRIX_ISSUE_CODES.setSizeMin, sectionId: section.id, blockId: block.id, field: MATRIX_FIELDS.rowSetSize(block.id) });
    }
  }

  return issues;
}

/** Luật đăng ký ở `FORM_BLOCKING_RULES`: chỉ môn đang dùng MT. */
export const matrixBlockingRule: FormBlockingRule = (section, context) => (context.form === "MATRIX" ? matrixBlockingIssues(section) : []);
