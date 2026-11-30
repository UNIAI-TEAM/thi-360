"use client";

import { cn } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useEffect } from "react";
import { type BudgetViolation, budgetViolation, DIFFICULTY_FIELD, difficultyBudget, OVER_BUDGET } from "../difficulty-budget";
import type { MatrixAxes } from "../matrix";
import type { RawInputStore } from "../subject-forms/raw-input-store";
import type { BlockMatrix, ExamSection } from "../types";

/** Tên ô độ khó (`data-form-field`); ma trận kết hợp thêm mã khối lớp. */
function difficultyField(code: string, grade?: string): string {
  return grade === undefined ? `${DIFFICULTY_FIELD}${code}` : `${DIFFICULTY_FIELD}${code}:${grade}`;
}

export interface BudgetCell {
  field: string;
  /** Chữ đang bị từ chối, hoặc `null`. */
  raw: string | null;
  violates: (value: number | null) => boolean;
  /** Ghi nhập thô và trả `true` khi giá trị bị từ chối; hợp lệ thì xóa nhập thô. */
  refuse: (text: string, value: number | null) => boolean;
  clear: () => void;
  error: string | null;
}

export interface DifficultyBudgetCells {
  note: (code: string) => string | null;
  cell: (code: string, grade: string | undefined, apply: (value: number | null) => BlockMatrix | null) => BudgetCell;
  /** Bỏ mọi chữ đang bị từ chối của bảng (đổi đơn vị, đổi cách nhập, bỏ điều kiện). */
  clear: () => void;
  pending: boolean;
}

/** Chữ của ngân sách: số còn lại của dòng, tổng các dòng của môn, lỗi tại ô. */
export function useBudgetText(level: (code: string) => string) {
  const t = useTranslations("exams.difficultyBudget");
  return {
    remaining: (count: number) => t("remaining", { count }),
    rowsTotal: (count: number) => t("rowsTotal", { count }),
    exceeded: ({ code, cap, allocated }: BudgetViolation) => t("exceeded", { level: level(code), cap, allocated }),
  };
}

const valueOf = (text: string) => (text.trim() === "" ? null : Number(text.trim().replace(",", ".")));

interface BudgetInput {
  section: ExamSection;
  /** `null`: bảng của môn. */
  blockId: string | null;
  count: number | null;
  axes: MatrixAxes;
  level: (code: string) => string;
  rawInputs: RawInputStore | undefined;
}

export function useDifficultyBudget({ section, blockId, count, axes, level, rawInputs }: BudgetInput): DifficultyBudgetCells | undefined {
  const text = useBudgetText(level);
  if (!rawInputs) return undefined;
  const current = difficultyBudget(section, count, axes);
  const withMatrix = (matrix: BlockMatrix | null): ExamSection =>
    blockId === null ? { ...section, matrix } : { ...section, blocks: section.blocks.map((block) => (block.id === blockId ? { ...block, matrix } : block)) };
  const others = blockId === null ? current : difficultyBudget(withMatrix(null), count, axes);
  const rejected = rawInputs.list().filter((entry) => entry.sectionId === section.id && entry.blockId === blockId && entry.code === OVER_BUDGET);

  return {
    note: (code) => {
      if (blockId === null) {
        const allocated = current.levels.find((item) => item.code === code)?.allocated ?? 0;
        return current.declaredRows > 0 ? text.rowsTotal(allocated) : null;
      }
      const budget = others.levels.find((item) => item.code === code);
      return budget && budget.cap !== null ? text.remaining(Math.max(0, budget.cap - budget.allocated)) : null;
    },
    cell: (code, grade, apply) => {
      const field = difficultyField(code, grade);
      const raw = rejected.find((entry) => entry.field === field)?.text ?? null;
      const violation = (value: number | null) => budgetViolation(current, difficultyBudget(withMatrix(apply(value)), count, axes));
      const clear = () => rawInputs.clear(section.id, blockId, field);
      const pending = raw === null ? null : violation(valueOf(raw));
      return {
        field,
        raw,
        violates: (value) => violation(value) !== null,
        refuse: (typed, value) => {
          if (violation(value) === null) {
            clear();
            return false;
          }
          rawInputs.set({ sectionId: section.id, blockId, field, text: typed, code: OVER_BUDGET });
          return true;
        },
        clear,
        error: pending && text.exceeded(pending),
      };
    },
    clear: () => rejected.forEach((entry) => rawInputs.clear(section.id, blockId, entry.field)),
    pending: rejected.length > 0,
  };
}

/** Chữ bị từ chối mà nay hợp lệ (dòng khác vừa giảm): ghi vào bản nháp, không bắt gõ lại. */
export function useAcceptWhenAllowed(budget: BudgetCell | undefined, value: number | null | undefined, commit: (value: number | null) => void) {
  useEffect(() => {
    if (!budget || budget.raw === null || value === undefined || budget.violates(value)) return;
    budget.clear();
    commit(value);
  });
}

/** Dòng phụ ở tiêu đề cột độ khó: xuống dòng trong bề rộng cột đang có, không góp bề rộng của mình (T-7). */
export function BudgetColumnNote({ id, note }: { id: string; note: string | null }) {
  return <BudgetHint id={id} note={note} error={null} className="w-0 min-w-full items-end text-right font-normal whitespace-normal" />;
}

export function BudgetHint({ id, note, error, className }: { id: string; note: string | null; error: string | null; className?: string }) {
  if (!note && !error) return null;
  return (
    <span id={id} className={cn("flex flex-col text-caption", className)}>
      {note && <span className="text-text-muted">{note}</span>}
      {error && (
        <span role="alert" className="text-danger">
          {error}
        </span>
      )}
    </span>
  );
}
