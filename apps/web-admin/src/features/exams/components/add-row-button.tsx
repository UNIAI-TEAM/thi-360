"use client";

import { Button } from "@thi360/ui";
import { Plus } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, type Ref } from "react";
import { MAX_PART_ROWS } from "../literature-rows";

interface AddRowButtonProps {
  label: string;
  ariaLabel?: string;
  /** Phần đủ số nhóm: nút tắt, vẫn nhận tiêu điểm để đọc được lý do. */
  full?: boolean;
  limit?: number;
  buttonRef?: Ref<HTMLButtonElement>;
  onAdd: () => void;
}

export function AddRowButton({ label, ariaLabel, full = false, limit = MAX_PART_ROWS, buttonRef, onAdd }: AddRowButtonProps) {
  const t = useTranslations("exams.subjectForm.rows");
  const reasonId = useId();
  return (
    <div className="flex flex-wrap items-center gap-2">
      <Button
        ref={buttonRef}
        type="button"
        variant="secondary"
        size="sm"
        aria-label={ariaLabel}
        aria-disabled={full || undefined}
        aria-describedby={full ? reasonId : undefined}
        onClick={() => {
          if (!full) onAdd();
        }}
      >
        <Plus />
        <span>{label}</span>
      </Button>
      {full && (
        <span id={reasonId} className="text-caption text-text-muted">
          {t("rowLimit", { count: limit })}
        </span>
      )}
    </div>
  );
}
