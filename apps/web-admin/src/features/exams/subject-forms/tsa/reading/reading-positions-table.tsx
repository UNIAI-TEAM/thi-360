"use client";

import { Button, cn, IconButton, Input, Select } from "@thi360/ui";
import { CircleMinus, ListTree, Trash2 } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useMemo, useState } from "react";
import { KnowledgePickerDialog } from "@/features/content/components/knowledge-picker-dialog";
import { indexKnowledge } from "@/features/content/knowledge-tree";
import type { ContentReference, KnowledgeRef, QuestionType } from "@/features/content/types";
import { ScrollableTable } from "../../../components/scrollable-table";
import type { MatrixLabels } from "../../../components/block-matrix-editor";
import { childPositionField } from "../../navigation";
import type { PositionCell, PositionChange } from "./model";
import { useTypeLabel } from "./type-label";

const ANY = "__ANY__";

export interface PositionErrors {
  /** Vị trí mà chiều dạng / độ khó không được đúng một điều kiện phủ. */
  answerType: ReadonlySet<number>;
  difficultyCode: ReadonlySet<number>;
}

interface ReadingPositionsTableProps {
  blockId: string;
  cells: readonly PositionCell[];
  types: readonly QuestionType[];
  difficulties: readonly string[];
  labels: MatrixLabels;
  reference: ContentReference;
  subjectCode: string;
  errors: PositionErrors;
  /** Lỗi của hàng vượt cỡ, gắn vào ô vị trí của hàng. */
  outsideErrorId: string | undefined;
  typeErrorId: string | undefined;
  difficultyErrorId: string | undefined;
  onEdit: (position: number, change: PositionChange) => void;
  onRemove: (position: number) => void;
  locked: boolean;
}

/** Bảng điều kiện theo vị trí câu con của dòng chùm Đọc hiểu: kỹ năng (nhãn), dạng trả lời, độ khó, MAPID. */
export function ReadingPositionsTable({ blockId, cells, types, difficulties, labels, reference, subjectCode, errors, outsideErrorId, typeErrorId, difficultyErrorId, onEdit, onRemove, locked }: ReadingPositionsTableProps) {
  const t = useTranslations("exams.tsa.reading.positions");
  const typeLabel = useTypeLabel();
  const captionId = useId();
  const index = useMemo(() => indexKnowledge(reference.knowledgeTree ?? []), [reference]);
  const [pickerFor, setPickerFor] = useState<number | null>(null);
  const refsOf = (nodeIds: readonly string[]): KnowledgeRef[] =>
    nodeIds.map((nodeId) => {
      const node = index.get(nodeId)?.node;
      return { nodeId, code: node?.code ?? nodeId, name: node?.name ?? "", primary: false };
    });
  const firstTypeError = cells.find((cell) => errors.answerType.has(cell.position))?.position;
  const firstDifficultyError = cells.find((cell) => errors.difficultyCode.has(cell.position))?.position;
  const head = "border-b border-border bg-subtle px-3 py-2 text-left text-caption font-semibold whitespace-nowrap text-text-muted";
  const cellClass = "border-b border-border px-3 py-2 align-top";
  const picked = pickerFor === null ? null : cells.find((cell) => cell.position === pickerFor);

  return (
    <>
      <ScrollableTable labelledBy={captionId} className="rounded-md border border-border">
        <table data-tsa-reading-positions={blockId} className="w-full min-w-[52rem] border-separate border-spacing-0 text-body">
          <caption id={captionId} className="sr-only">
            {t("caption")}
          </caption>
          <thead>
            <tr>
              {(["position", "skill", "answerType", "difficulty", "mapid", "actions"] as const).map((column) => (
                <th key={column} scope="col" className={head}>
                  {t(`columns.${column}`)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {cells.map((cell) => {
              const n = cell.position;
              const typeInvalid = errors.answerType.has(n);
              const difficultyInvalid = errors.difficultyCode.has(n);
              const refs = refsOf(cell.nodeIds);
              const hasCondition = cell.conditions.length > 0;
              return (
                <tr key={n} data-tsa-position={n} data-form-field={childPositionField(n)} className={cn(cell.outside && "bg-danger-bg")}>
                  <th scope="row" className={cn(cellClass, "text-left font-medium whitespace-nowrap text-text")} aria-describedby={cell.outside ? outsideErrorId : undefined}>
                    {t("position", { position: n })}
                    {cell.outside && <span className="block text-caption font-normal text-danger">{t("outsideTag")}</span>}
                  </th>
                  <td className={cn(cellClass, "min-w-48")}>
                    <Input
                      aria-label={t("skillAria", { position: n })}
                      value={cell.label ?? ""}
                      readOnly={locked}
                      maxLength={200}
                      autoComplete="off"
                      className="h-9"
                      onChange={(event) => onEdit(n, { field: "label", value: event.target.value })}
                    />
                  </td>
                  <td className={cn(cellClass, "min-w-44")}>
                    <div data-form-field={n === firstTypeError ? "childConditions.answerType" : undefined}>
                      <Select
                        aria-label={t("answerTypeAria", { position: n })}
                        aria-invalid={typeInvalid || undefined}
                        aria-describedby={typeInvalid ? typeErrorId : undefined}
                        disabled={locked}
                        value={cell.answerType ?? ANY}
                        options={[{ value: ANY, label: t("anyType") }, ...types.map((type) => ({ value: type, label: typeLabel(type) }))]}
                        onValueChange={(value) => onEdit(n, { field: "answerType", value: value === ANY ? null : (value as QuestionType) })}
                      />
                    </div>
                  </td>
                  <td className={cn(cellClass, "min-w-40")}>
                    <div data-form-field={n === firstDifficultyError ? "childConditions.difficultyCode" : undefined}>
                      <Select
                        aria-label={t("difficultyAria", { position: n })}
                        aria-invalid={difficultyInvalid || undefined}
                        aria-describedby={difficultyInvalid ? difficultyErrorId : undefined}
                        disabled={locked}
                        value={cell.difficultyCode ?? ANY}
                        options={[{ value: ANY, label: t("anyDifficulty") }, ...difficulties.map((code) => ({ value: code, label: labels.difficulty(code) }))]}
                        onValueChange={(value) => onEdit(n, { field: "difficultyCode", value: value === ANY ? null : value })}
                      />
                    </div>
                  </td>
                  <td className={cn(cellClass, "min-w-56")}>
                    <div className="flex flex-wrap items-center gap-1.5">
                      {refs.map((ref) => (
                        <span key={ref.nodeId} className="inline-flex max-w-full items-center gap-1 rounded-full border border-border bg-subtle py-0.5 pr-0.5 pl-3 text-label text-text">
                          <span className="min-w-0 wrap-anywhere" data-exam-content>
                            <span className="font-semibold">{ref.code}</span> {ref.name}
                          </span>
                          <IconButton
                            icon={<CircleMinus />}
                            className="size-8"
                            disabled={locked}
                            aria-label={t("removeMapid", { code: ref.code, position: n })}
                            onClick={() => onEdit(n, { field: "nodeIds", value: cell.nodeIds.filter((id) => id !== ref.nodeId) })}
                          />
                        </span>
                      ))}
                      <Button type="button" variant="secondary" size="sm" disabled={locked} aria-label={t("pickMapidAria", { position: n })} onClick={() => setPickerFor(n)}>
                        <ListTree />
                        <span>{t("pickMapid")}</span>
                      </Button>
                    </div>
                  </td>
                  <td className={cellClass}>
                    <IconButton icon={<Trash2 />} tone="danger" disabled={locked || !hasCondition} aria-label={t("remove", { position: n })} onClick={() => onRemove(n)} />
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </ScrollableTable>
      {picked && (
        <KnowledgePickerDialog
          open
          onOpenChange={(open) => !open && setPickerFor(null)}
          value={refsOf(picked.nodeIds)}
          selectableLevels={["CHAPTER", "LESSON", "KNOWLEDGE"]}
          withPrimary={false}
          defaultSubjectCode={subjectCode}
          description={t("pickerDescription", { position: picked.position })}
          onApply={(refs) => {
            onEdit(picked.position, { field: "nodeIds", value: refs.map((ref) => ref.nodeId) });
            setPickerFor(null);
          }}
        />
      )}
    </>
  );
}
