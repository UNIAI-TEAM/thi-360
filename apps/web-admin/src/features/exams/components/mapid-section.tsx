"use client";

import { Button, cn, focusRing } from "@thi360/ui";
import { useTranslations } from "next-intl";
import { useId } from "react";
import type { ContentReference } from "@/features/content/types";
import { convertLegacySection, deletedGroupRules, legacyConversionIssue, mapidViewMode } from "../mapid-rules";
import { MATRIX_MAPID_RULES_FIELD } from "../subject-forms/navigation";
import type { ExamSection } from "../types";
import { ExamName, richNodes } from "./exam-review-shared";
import { MapidModeField } from "./knowledge-scope-field";
import { MapidRulesTable } from "./mapid-rules-table";
import { StructureSectionCard } from "./structure-section-card";

interface MapidSectionProps {
  section: ExamSection;
  subjectName: string;
  reference: ContentReference;
  onChange: (update: (section: ExamSection) => ExamSection) => void;
  /** `true`: bảng chỉ giữ quy tắc toàn môn và quy tắc của nhóm đã xóa, quy tắc của từng dòng nằm ở màn sửa dòng. */
  subjectOnly?: boolean;
  /** Số thứ tự khối cấp 1 ở bước 2 (`MT`/`DS`); bỏ trống khi là khối con trong `MD`. */
  step?: number | string;
}

/** Chế độ MAPID và bảng quy tắc của một môn; không vẽ gì khi môn còn dữ liệu MAPID cũ. */
export function MapidSection({ section, subjectName, reference, onChange, subjectOnly = false, step }: MapidSectionProps) {
  const tMode = useTranslations("exams.mapidRules.mode");
  const mode = mapidViewMode(section);
  if (mode === null) return null;
  const field = (
    <MapidModeField
      embedded
      mode={mode}
      onModeChange={(mapidMode) => onChange((current) => ({ ...current, mapidMode }))}
      ruleCount={section.mapidRules?.length ?? 0}
      invalidCount={deletedGroupRules(section).length}
    >
      {mode === "MATRIX" && (
        <MapidRulesTable
          section={section}
          groups={section.blocks}
          subjectName={subjectName}
          reference={reference}
          scope={subjectOnly ? null : undefined}
          embedded
          onChange={(mapidRules) => onChange((current) => ({ ...current, mapidRules }))}
        />
      )}
    </MapidModeField>
  );

  if (step !== undefined) {
    return (
      <StructureSectionCard
        step={step}
        title={tMode("legend")}
        ariaLabel={tMode("legend")}
        data-form-field={MATRIX_MAPID_RULES_FIELD}
        className={focusRing}
      >
        <div className="p-4">{field}</div>
      </StructureSectionCard>
    );
  }

  return (
    <div data-form-field={MATRIX_MAPID_RULES_FIELD} className={cn("flex flex-col gap-3 rounded-md border border-border p-4", focusRing)}>
      <h4 className="text-label font-semibold text-text">{tMode("legend")}</h4>
      {field}
    </div>
  );
}

/** Môn còn phạm vi, chỉ tiêu MAPID cũ: nút chuyển tường minh, tắt kèm lý do khi quy tắc mới không cho đúng kết quả cũ. */
export function MapidLegacyNotice({ section, onChange }: Pick<MapidSectionProps, "section" | "onChange">) {
  const t = useTranslations("exams.mapidRules.legacy");
  const tRules = useTranslations("exams.mapidRules");
  const reasonId = useId();
  const issue = legacyConversionIssue(section);
  const block = issue?.blockId ? section.blocks.find((item) => item.id === issue.blockId) : null;
  const convert = () => {
    if (issue) return;
    onChange(convertLegacySection);
    // Nút vừa bấm biến mất: đưa tiêu điểm sang lựa chọn chế độ thay chỗ nó.
    requestAnimationFrame(() => document.querySelector<HTMLElement>('[data-testid="mapid-mode-matrix"]')?.focus());
  };
  return (
    <div data-testid="mapid-legacy" className="flex flex-col items-start gap-2 rounded-md border border-border bg-subtle/40 p-4">
      <p className="text-label font-semibold text-text">{t("title")}</p>
      <p className="text-caption text-text-muted">{t("hint")}</p>
      <Button type="button" variant="secondary" size="sm" aria-disabled={issue !== null || undefined} aria-describedby={issue ? reasonId : undefined} onClick={convert}>
        {t("convert")}
      </Button>
      {issue && (
        <p id={reasonId} className="text-caption text-text-secondary">
          {richNodes(t, "blocked", {
            scope: block?.name ? <ExamName key="scope">{block.name}</ExamName> : tRules(block ? "untitledGroup" : "scopeSubject"),
            reason: t(`reason.${issue.code}`),
          })}
        </p>
      )}
    </div>
  );
}
