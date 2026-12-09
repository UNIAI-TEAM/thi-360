"use client";

import { useTranslations } from "next-intl";
import { useMemo, useSyncExternalStore, type ComponentType } from "react";
import { recomputeMapidRules } from "../mapid-rules";
import { sectionCaseCounts } from "../subject-matrix";
import type { SubjectFormRendererProps } from "./form-renderers";
import type { MatrixBlockProps, MatrixKindSlotOptionsResolver } from "./matrix-block-props";
import { MatrixDistributionBlock } from "./matrix-distribution-block";
import { HsaRoleScopeFooter, MatrixFormHsa } from "./matrix-form-hsa";
import { resolveMatrixDefaultSnapshot, structureOf } from "./matrix-form-model";
import { MatrixStructureBlock } from "./matrix-structure-block";
import { REVIEW_FORM_KIND, subjectFormFor } from "./registry";
import { SubjectFormHeader } from "./subject-form-header";
import { SubjectTargetField } from "./subject-target-field";

type MatrixKindSlot = ComponentType<MatrixBlockProps>;

const DEFAULT_MATRIX_SLOT_OPTIONS = { placement: "after-structure", structureVariant: "default" } as const;

const kindSlots: Record<string, { slot: MatrixKindSlot; options: MatrixKindSlotOptionsResolver }> = {
  HSA: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  QDA: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  BCA: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  VACT: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  SPT: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  SP2E: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  THPTQG: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  HSCA: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  TSA: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
  // Bài ôn theo môn: khối như Toán HSA cho mọi môn (uniworkos 1771).
  [REVIEW_FORM_KIND]: { slot: MatrixFormHsa, options: DEFAULT_MATRIX_SLOT_OPTIONS },
};

export function registerMatrixKindSlot(kindCode: string, slot: MatrixKindSlot, options: MatrixKindSlotOptionsResolver = {}): () => void {
  const previous = kindSlots[kindCode];
  kindSlots[kindCode] = { slot, options };
  return () => {
    if (previous) kindSlots[kindCode] = previous;
    else delete kindSlots[kindCode];
  };
}

export function MatrixForm(props: SubjectFormRendererProps) {
  const {
    context,
    subjectName,
    axes,
    labels,
    reference,
    onChange,
    headerAction,
    examId,
    topicError = null,
    examKind,
    rawInputs,
    template = null,
    templates,
    baselineParts,
    rules = null,
    onTarget,
    targetControl,
  } = props;
  const { section, part, option } = context;
  const t = useTranslations("exams.structure.subject");
  const rawEntries = useSyncExternalStore(rawInputs.subscribe, rawInputs.getSnapshot, rawInputs.getSnapshot);
  const raw = useMemo<MatrixBlockProps["raw"]>(
    () => ({
      get: (field) => {
        const entry = rawEntries.find((item) => item.sectionId === section.id && item.blockId === null && item.field === field);
        return entry ? { text: entry.text, code: entry.code } : null;
      },
      hasPrefix: (prefix) => rawEntries.some((item) => item.sectionId === section.id && item.blockId === null && item.field.startsWith(prefix)),
      set: (field, text, code) => rawInputs.set({ sectionId: section.id, blockId: null, field, text, code }),
      clear: (field) => rawInputs.clear(section.id, null, field),
      clearPrefix: (prefix) => {
        for (const item of rawEntries) {
          if (item.sectionId === section.id && item.blockId === null && item.field.startsWith(prefix)) {
            rawInputs.clear(section.id, null, item.field);
          }
        }
      },
    }),
    [rawEntries, rawInputs, section.id],
  );

  const kindCode = examKind ?? "";
  const entry = subjectFormFor(kindCode, section.subjectCode);
  const defaultSnapshot = useMemo(
    () => resolveMatrixDefaultSnapshot(section, kindCode, template, templates, baselineParts),
    [section, kindCode, template, templates, baselineParts],
  );
  if (!entry) return null;
  const cases = sectionCaseCounts(section, option);
  const total = section.questionCount ?? cases[0] ?? null;
  // Khi sửa Cấu trúc câu hay bất kỳ phần nào của môn, tính lại các quy tắc MAPID theo % (R-5, AC-8) nhưng không đụng lúc mới mở.
  // Với môn MT ẩn khối lớp, chỉ xóa `byGrade` Tham khảo (không xóa âm thầm phân bố Bắt buộc đã lưu).
  const handleChange: MatrixBlockProps["onChange"] = (update) =>
    onChange((current) => {
      let next = recomputeMapidRules(update(current));
      if (entry.hideGrade && next.matrix && next.matrix.byGrade.length > 0 && next.matrix.gradeEnforcement === "REFERENCE") {
        const cleaned = { ...next.matrix, byGrade: [] };
        delete cleaned.gradeEnforcement;
        next = { ...next, matrix: cleaned };
      }
      return next;
    });
  const blockProps: MatrixBlockProps = {
    section,
    entry,
    kindCode,
    subjectName,
    total,
    axes,
    labels,
    reference,
    onChange: handleChange,
    raw,
    topicError,
    defaultSnapshot,
    rules,
  };
  const kindSlot = kindSlots[kindCode];
  const slotOptions = kindSlot ? (typeof kindSlot.options === "function" ? kindSlot.options(section) : kindSlot.options) : {};
  const beforeStructure = slotOptions.placement === "before-structure";
  const slotStep = beforeStructure ? 1 : 2;
  const structureStep = beforeStructure && kindSlot ? 2 : 1;
  const distributionStep = kindSlot ? 3 : 2;
  const editableTarget =
    targetControl ??
    (onTarget && !part.codeSource && option?.kind !== "SUBJECT_CHOICE" && total !== null ? (
      <SubjectTargetField sectionId={section.id} value={total} rawInputs={rawInputs} onChange={onTarget} />
    ) : undefined);

  return (
    <SubjectFormHeader
      subjectName={subjectName}
      choiceGroupLabel={section.choiceGroup ? t(`choiceGroup.${section.choiceGroup}`) : null}
      count={total}
      allocated={structureOf(section).total}
      targetControl={editableTarget}
      examId={examId}
      action={headerAction}
    >
      <div data-form-kind="MATRIX" className="flex flex-col gap-5">
        {beforeStructure && kindSlot && <kindSlot.slot {...blockProps} step={slotStep} />}
        <MatrixStructureBlock
          {...blockProps}
          step={structureStep}
          compact={slotOptions.structureVariant === "compact"}
          renderRoleFooter={(block) => <HsaRoleScopeFooter section={section} block={block} reference={reference} />}
        />
        {!beforeStructure && kindSlot && <kindSlot.slot {...blockProps} step={slotStep} />}
        <MatrixDistributionBlock {...blockProps} step={distributionStep} />
      </div>
    </SubjectFormHeader>
  );
}
