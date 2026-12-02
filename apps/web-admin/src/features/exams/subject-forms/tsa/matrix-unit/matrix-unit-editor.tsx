"use client";

import { Button, ConfirmDialog, Input, cn } from "@thi360/ui";
import { useFormatter, useTranslations } from "next-intl";
import { useEffect, useId, useMemo, useState } from "react";
import { ChoiceCardGroup } from "../../../components/create-exam-fields";
import type { MatrixUnit } from "../../../types";
import type { KindPanelProps } from "../../kind-panel-types";
import { applyDraft, currentMatrix, type DraftCell, type DraftDimension, type MatrixTarget, type MatrixUnitDraft, openDraft, readDraft, typeCell } from "./draft";

/** Mã nhập dở của vùng soạn: chặn lưu và cảnh báo rời trang khi vùng soạn còn mở (R-15). */
export const MATRIX_UNIT_RAW_CODE = "MATRIX_UNIT";
export const MATRIX_UNIT_FIELD = "matrixUnit";

export interface MatrixUnitEditorProps extends KindPanelProps {
  target: MatrixTarget;
}

/**
 * Công tắc đơn vị của một ma trận lớp × độ khó ở cặp TSA và vùng soạn của nó (R-3 "Nhập theo tỷ lệ", D-22, B9 W12):
 * đổi đơn vị qua hộp xác nhận, nhập lại trong bản nháp riêng, chỉ Áp dụng khi mọi ô hợp lệ và R-16 đạt.
 */
export function MatrixUnitEditor({ target, section, count, axes, labels, rawInputs, onChange }: MatrixUnitEditorProps) {
  const t = useTranslations("exams.tsa.math.matrixUnit");
  const format = useFormatter();
  const groupId = useId();
  const [confirming, setConfirming] = useState(false);
  const [draft, setDraft] = useState<MatrixUnitDraft | null>(null);
  const blockId = target.kind === "ROW" ? target.blockId : null;
  const unit: MatrixUnit = currentMatrix(section, target)?.unit ?? "COUNT";
  const reading = useMemo(() => (draft ? readDraft(draft, section, count, axes) : null), [draft, section, count, axes]);
  const open = draft !== null;

  useEffect(() => {
    if (!open) return;
    rawInputs.set({ sectionId: section.id, blockId, field: MATRIX_UNIT_FIELD, text: "", code: MATRIX_UNIT_RAW_CODE });
    return () => rawInputs.clear(section.id, blockId, MATRIX_UNIT_FIELD);
  }, [open, rawInputs, section.id, blockId]);

  const unitName = (value: MatrixUnit) => t(value === "PERCENT" ? "unitPercent" : "unitCount");
  const number = (value: number) => format.number(value, { maximumFractionDigits: 1 });
  const close = () => setDraft(null);
  const apply = () => {
    if (!draft) return;
    // Đọc lại trên bản đang soạn mới nhất (mục tiêu có thể vừa đổi ở đầu môn): chỉ thay khi vẫn đạt mọi phép kiểm.
    onChange((current) => {
      const latest = readDraft(draft, current, current.questionCount ?? count, axes);
      return latest.canApply ? applyDraft(current, draft, latest) : current;
    });
    close();
  };
  const blockName = (id: string) => section.blocks.find((block) => block.id === id)?.name ?? "";

  return (
    <div className="flex min-w-0 flex-col gap-3" data-matrix-unit={target.kind === "SUBJECT" ? "SUBJECT" : "ROW"}>
      <ChoiceCardGroup
        variant="pill"
        legend={target.kind === "SUBJECT" ? t("legendSubject") : t("legendRow")}
        name={`${groupId}-unit`}
        value={unit}
        disabled={open}
        onChange={(next: MatrixUnit) => {
          if (next !== unit) setConfirming(true);
        }}
        options={[
          { value: "COUNT", label: t("unitCount") },
          { value: "PERCENT", label: t("unitPercent") },
        ]}
      />
      <ConfirmDialog
        open={confirming}
        onOpenChange={setConfirming}
        title={t("confirmTitle", { unit: unitName(unit === "PERCENT" ? "COUNT" : "PERCENT") })}
        description={t("confirmDescription")}
        confirmLabel={t("confirm")}
        cancelLabel={t("cancel")}
        onConfirm={() => {
          setConfirming(false);
          setDraft(openDraft(section, target));
        }}
      />
      {draft && reading && (
        <section
          aria-labelledby={`${groupId}-title`}
          className="flex min-w-0 flex-col gap-3 rounded-md border border-primary-600/40 bg-subtle p-3"
          data-matrix-unit-draft
        >
          <div className="flex flex-wrap items-baseline justify-between gap-2">
            <h4 id={`${groupId}-title`} className="text-label font-semibold text-text">
              {t("draftTitle", { unit: unitName(draft.unit) })}
            </h4>
            <span className="text-caption text-text-muted" data-testid="matrix-unit-denominator">
              {reading.denominator === null ? t("denominatorUnknown") : t("denominator", { count: reading.denominator })}
            </span>
          </div>
          <p className="text-caption text-text-secondary">{t("draftHint")}</p>
          <div className="grid min-w-0 grid-cols-1 gap-3 md:grid-cols-2">
            {reading.dimensions.map((dimension) => (
              <DraftTable
                key={dimension.dimension}
                idPrefix={groupId}
                dimension={dimension}
                unit={draft.unit}
                label={dimension.dimension === "GRADE" ? labels.grade : labels.difficulty}
                number={number}
                onType={(code, text) => setDraft((current) => (current ? typeCell(current, dimension.dimension, code, text) : current))}
              />
            ))}
          </div>
          {reading.breaches.length > 0 && (
            <ul role="alert" className="flex flex-col gap-1 text-caption text-danger" data-testid="matrix-unit-breaches">
              {reading.breaches.map((breach) => (
                <li key={breach.difficultyCode}>
                  {t("breach", {
                    level: labels.difficulty(breach.difficultyCode),
                    rows: breach.rows,
                    cap: breach.cap,
                    names: breach.blockIds.map(blockName).filter(Boolean).join(", "),
                  })}
                </li>
              ))}
            </ul>
          )}
          <div className="flex flex-wrap justify-end gap-2">
            <Button type="button" variant="secondary" size="sm" onClick={close}>
              {t("cancel")}
            </Button>
            <Button type="button" size="sm" disabled={!reading.canApply} onClick={apply}>
              {t("apply")}
            </Button>
          </div>
        </section>
      )}
    </div>
  );
}

function DraftTable({
  idPrefix,
  dimension,
  unit,
  label,
  number,
  onType,
}: {
  idPrefix: string;
  dimension: DraftDimension;
  unit: MatrixUnit;
  label: (code: string) => string;
  number: (value: number) => string;
  onType: (code: string, text: string) => void;
}) {
  const t = useTranslations("exams.tsa.math.matrixUnit");
  const title = t(dimension.dimension === "GRADE" ? "grade" : "difficulty");
  const percent = unit === "PERCENT";
  const captionId = `${idPrefix}-${dimension.dimension}`;
  const totalId = `${captionId}-total`;
  return (
    <fieldset className="flex min-w-0 flex-col gap-2" aria-describedby={dimension.percentTotalInvalid ? totalId : undefined} data-draft-dimension={dimension.dimension}>
      <legend className="text-label font-semibold text-text">{title}</legend>
      <ul className="flex flex-col gap-2">
        {dimension.cells.map((cell) => (
          <DraftCellRow key={cell.code} idPrefix={captionId} cell={cell} label={label(cell.code)} title={title} percent={percent} onType={(text) => onType(cell.code, text)} />
        ))}
      </ul>
      {percent && dimension.cells.some((cell) => cell.value !== null) && (
        <p id={totalId} role={dimension.percentTotalInvalid ? "alert" : undefined} className={cn("text-caption", dimension.percentTotalInvalid ? "text-danger" : "text-text-muted")}>
          {dimension.percentTotalInvalid ? t("percentTotalInvalid", { total: number(dimension.entered) }) : t("percentTotal", { total: number(dimension.entered) })}
        </p>
      )}
    </fieldset>
  );
}

function DraftCellRow({ idPrefix, cell, label, title, percent, onType }: { idPrefix: string; cell: DraftCell; label: string; title: string; percent: boolean; onType: (text: string) => void }) {
  const t = useTranslations("exams.tsa.math.matrixUnit");
  const inputId = `${idPrefix}-${cell.code}`;
  const errorId = `${inputId}-error`;
  const convertedId = `${inputId}-converted`;
  return (
    <li className="flex flex-col gap-1">
      <div className="flex flex-wrap items-center gap-2">
        <label htmlFor={inputId} className="min-w-24 flex-1 text-body text-text">
          {label}
        </label>
        <span className="flex items-center gap-1">
          <Input
            id={inputId}
            type="text"
            inputMode={percent ? "decimal" : "numeric"}
            autoComplete="off"
            className="h-9 w-20 text-right tabular-nums"
            aria-label={t(percent ? "cellPercentAria" : "cellCountAria", { dimension: title, label })}
            aria-invalid={cell.problem ? true : undefined}
            aria-describedby={[cell.problem ? errorId : null, percent ? convertedId : null].filter(Boolean).join(" ") || undefined}
            value={cell.text}
            onChange={(event) => onType(event.target.value)}
          />
          {percent && <span aria-hidden className="text-text-muted">%</span>}
        </span>
        {percent && (
          <span id={convertedId} className="w-20 text-right text-caption text-text-secondary tabular-nums" data-testid="matrix-unit-converted">
            {cell.converted === null ? "—" : t("converted", { count: cell.converted })}
          </span>
        )}
      </div>
      {cell.problem && (
        <p id={errorId} className="text-caption text-danger">
          {t(`problem.${cell.problem}`)}
        </p>
      )}
    </li>
  );
}
