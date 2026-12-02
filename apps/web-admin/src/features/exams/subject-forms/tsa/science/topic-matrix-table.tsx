"use client";

import { Button, IconButton, Input, Select, StatusChip } from "@thi360/ui";
import { Plus, X } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useMemo, useRef, useState, useSyncExternalStore } from "react";
import { KnowledgePickerDialog } from "@/features/content/components/knowledge-picker-dialog";
import { indexKnowledge } from "@/features/content/knowledge-tree";
import { ScrollableTable } from "../../../components/scrollable-table";
import type { QuotaEnforcement, TopicMatrixRow } from "../../../types";
import type { KindPanelProps } from "../../kind-panel-types";
import { topicMatrixField } from "../../navigation";
import { scienceLimitIssues } from "./science-limits";
import {
  addRow,
  cellCount,
  dropCode,
  enforcementOf,
  removeRow,
  replaceCode,
  rowPending,
  rowWithoutMapid,
  TOPIC_MATRIX_FIELD,
  topicSourceConflicts,
  updateRow,
  withCell,
} from "./topic-matrix";

const ENFORCEMENTS: readonly QuotaEnforcement[] = ["REQUIRED", "REFERENCE"];
const DEFAULT_LIMIT = 20;
const INTEGER = /^\d+$/;
const newId = () => globalThis.crypto.randomUUID();

type Picking = { rowId: string; code: string | null };

/**
 * Bảng chuyên đề × độ khó của môn Khoa học TSA (R-5 phụ lục B, R-6): mức Bắt buộc / Chỉ đối chiếu từng dòng, sửa ô,
 * chọn lại MAPID, "Chờ mapping", xung đột với nguồn MAPID của môn tại dòng (TSA AC 106 a, d; không dùng ngân hàng).
 */
export function TopicMatrixTable({ section, scope, rules, axes, labels, reference, rawInputs, onChange }: KindPanelProps) {
  const t = useTranslations("exams.tsa.science.topics");
  const tTsa = useTranslations("exams.tsa");
  const titleId = useId();
  const [picking, setPicking] = useState<Picking | null>(null);
  const rootRef = useRef<HTMLElement>(null);
  const addRef = useRef<HTMLButtonElement>(null);
  useSyncExternalStore(rawInputs.subscribe, rawInputs.getSnapshot, rawInputs.getSnapshot);
  const knowledge = useMemo(() => indexKnowledge(reference.knowledgeTree ?? []), [reference]);
  const rows = section.topicMatrix ?? [];
  const limit = rules?.topicMatrixMaxRows ?? DEFAULT_LIMIT;
  const conflicts = topicSourceConflicts(section, knowledge);
  const limitIssue = scienceLimitIssues(section, rules, scope).find((issue) => issue.code === "TOPIC_MATRIX_LIMIT");
  const pickingRow = picking ? rows.find((row) => row.id === picking.rowId) : undefined;
  const nodeName = (id: string) => knowledge.get(id)?.node.name ?? id;
  const update = (rowId: string, change: (row: TopicMatrixRow) => TopicMatrixRow) => onChange((current) => updateRow(current, rowId, change));
  const cellField = (rowId: string, code: string) => `${topicMatrixField(rowId)}:${code}`;

  const add = () => {
    if (rows.length >= limit) return;
    onChange((current) =>
      addRow(current, { id: newId(), name: t("newRow", { index: rows.length + 1 }), gradeCode: axes.grades[0] ?? "", nodeIds: [], cells: [], enforcement: "REQUIRED" }),
    );
  };
  const remove = (rowId: string) => {
    for (const entry of rawInputs.list()) {
      if (entry.sectionId === section.id && entry.field.startsWith(`${topicMatrixField(rowId)}:`)) rawInputs.clear(entry.sectionId, entry.blockId, entry.field);
    }
    const index = rows.findIndex((row) => row.id === rowId);
    onChange((current) => removeRow(current, rowId));
    requestAnimationFrame(() => {
      const buttons = rootRef.current?.querySelectorAll<HTMLElement>("[data-topic-remove]");
      (buttons?.[Math.min(index, (buttons?.length ?? 1) - 1)] ?? addRef.current)?.focus();
    });
  };

  return (
    <section ref={rootRef} aria-labelledby={titleId} className="flex min-w-0 flex-col gap-3 rounded-md border border-border p-4" data-tsa-topic-matrix data-form-field={TOPIC_MATRIX_FIELD}>
      <div className="flex flex-col gap-0.5">
        <h3 id={titleId} className="text-title font-semibold text-text">
          {t("title")}
        </h3>
        <p className="text-caption text-text-secondary">{t("hint")}</p>
      </div>
      {rows.length === 0 ? (
        <p className="text-body text-text-muted">{t("empty")}</p>
      ) : (
        <ScrollableTable labelledBy={titleId} className="rounded-md border border-border">
          <table className="w-full border-separate border-spacing-0 text-body">
            <caption className="sr-only">{t("caption")}</caption>
            <thead>
              <tr className="text-left text-caption text-text-muted">
                <th scope="col" className="min-w-48 border-b border-border bg-subtle px-2.5 py-2 font-semibold">
                  {t("columns.name")}
                </th>
                <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2 font-semibold whitespace-nowrap">
                  {t("columns.grade")}
                </th>
                <th scope="col" className="min-w-56 border-b border-border bg-subtle px-2.5 py-2 font-semibold">
                  {t("columns.mapid")}
                </th>
                {axes.difficulties.map((code) => (
                  <th key={code} scope="col" className="border-b border-border bg-subtle px-2.5 py-2 text-right font-semibold whitespace-nowrap">
                    {labels.difficulty(code)}
                  </th>
                ))}
                <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2 font-semibold whitespace-nowrap">
                  {t("columns.enforcement")}
                </th>
                <th scope="col" className="border-b border-border bg-subtle px-2.5 py-2">
                  <span className="sr-only">{t("columns.actions")}</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row, index) => {
                const position = index + 1;
                const pending = rowPending(row);
                const conflict = conflicts.has(row.id);
                const noMapid = rowWithoutMapid(row);
                const name = row.name || t("untitled", { position });
                return (
                  <tr key={row.id} data-form-field={topicMatrixField(row.id)} data-topic-row={row.id} className="align-top">
                    <th scope="row" className="border-b border-border px-2.5 py-2 text-left font-normal">
                      <Input
                        aria-label={t("nameAria", { position })}
                        value={row.name}
                        className="h-9 min-w-44"
                        data-exam-content
                        onChange={(event) => {
                          const value = event.target.value;
                          update(row.id, (current) => ({ ...current, name: value }));
                        }}
                      />
                      {(conflict || noMapid) && (
                        <p role="alert" className="mt-1 text-caption text-danger" data-topic-row-error={conflict ? "conflict" : "mapid"}>
                          {t(conflict ? "conflict" : "noMapid")}
                        </p>
                      )}
                    </th>
                    <td className="border-b border-border px-2.5 py-2">
                      <Select
                        aria-label={t("gradeAria", { name })}
                        value={row.gradeCode ?? ""}
                        placeholder={t("gradePlaceholder")}
                        options={axes.grades.map((code) => ({ value: code, label: labels.grade(code) }))}
                        onValueChange={(gradeCode) => update(row.id, (current) => ({ ...current, gradeCode }))}
                      />
                    </td>
                    <td className="border-b border-border px-2.5 py-2">
                      <div className="flex flex-col gap-1.5">
                        {row.nodeIds.length > 0 && (
                          <span className="text-caption text-text" data-exam-content>
                            {row.nodeIds.map(nodeName).join(", ")}
                          </span>
                        )}
                        {pending && (
                          <div className="flex flex-col gap-1" data-topic-pending={row.id}>
                            <StatusChip tone="warning">{t("pending", pending)}</StatusChip>
                            <ul className="flex flex-col gap-1">
                              {(row.unresolved ?? []).map((item) => (
                                <li key={item.code} className="flex flex-wrap items-center gap-1.5 text-caption" data-pending-code={item.code}>
                                  <span className="font-semibold text-text">{item.code}</span>
                                  <Button type="button" size="sm" variant="link" aria-label={t("replaceAria", { code: item.code })} onClick={() => setPicking({ rowId: row.id, code: item.code })}>
                                    {t("replace")}
                                  </Button>
                                  <Button type="button" size="sm" variant="link" aria-label={t("dropAria", { code: item.code })} onClick={() => update(row.id, (current) => dropCode(current, item.code))}>
                                    {t("drop")}
                                  </Button>
                                </li>
                              ))}
                            </ul>
                          </div>
                        )}
                        <div>
                          <Button type="button" size="sm" variant="secondary" aria-label={t("pickAria", { name })} onClick={() => setPicking({ rowId: row.id, code: null })}>
                            {t("pick")}
                          </Button>
                        </div>
                      </div>
                    </td>
                    {axes.difficulties.map((code) => (
                      <td key={code} className="border-b border-border px-2.5 py-2 text-right">
                        <TopicCell
                          field={cellField(row.id, code)}
                          label={t("cellAria", { name, level: labels.difficulty(code) })}
                          count={cellCount(row, code)}
                          rawText={rawInputs.get(section.id, null, cellField(row.id, code))?.text}
                          onRaw={(text) =>
                            text === null
                              ? rawInputs.clear(section.id, null, cellField(row.id, code))
                              : rawInputs.set({ sectionId: section.id, blockId: null, field: cellField(row.id, code), text, code: "TOPIC_CELL_INVALID" })
                          }
                          onCount={(count) => update(row.id, (current) => withCell(current, code, count, axes.difficulties))}
                        />
                      </td>
                    ))}
                    <td className="border-b border-border px-2.5 py-2">
                      <Select
                        aria-label={t("enforcementAria", { name })}
                        value={enforcementOf(row)}
                        options={ENFORCEMENTS.map((value) => ({ value, label: t(`enforcement.${value}`) }))}
                        onValueChange={(value) => update(row.id, (current) => ({ ...current, enforcement: value as QuotaEnforcement }))}
                      />
                    </td>
                    <td className="border-b border-border px-2.5 py-2 text-right">
                      <IconButton tone="danger" icon={<X />} aria-label={t("removeAria", { name })} tooltip={t("removeAria", { name })} data-topic-remove onClick={() => remove(row.id)} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </ScrollableTable>
      )}
      {limitIssue?.message && (
        <p role="alert" className="text-caption text-danger">
          {tTsa(limitIssue.message.key, limitIssue.message.values)}
        </p>
      )}
      <div className="flex flex-wrap items-center gap-2">
        <Button ref={addRef} type="button" variant="secondary" size="sm" disabled={rows.length >= limit} onClick={add}>
          <Plus aria-hidden className="size-4" />
          {t("add")}
        </Button>
        <span className="text-caption text-text-secondary">{t("count", { count: rows.length, limit })}</span>
      </div>
      <KnowledgePickerDialog
        open={picking !== null}
        onOpenChange={(open) => {
          if (!open) setPicking(null);
        }}
        value={picking?.code === null && pickingRow ? pickingRow.nodeIds.map((nodeId) => ({ nodeId, code: knowledge.get(nodeId)?.node.code ?? nodeId, name: nodeName(nodeId), primary: false })) : []}
        selectableLevels={["CHAPTER", "LESSON", "KNOWLEDGE"]}
        withPrimary={false}
        defaultSubjectCode={section.subjectCode}
        description={picking?.code ? t("replaceAria", { code: picking.code }) : undefined}
        onApply={(refs) => {
          const target = picking;
          setPicking(null);
          if (!target) return;
          const ids = refs.map((ref) => ref.nodeId);
          update(target.rowId, (current) => (target.code === null ? { ...current, nodeIds: ids } : ids.length > 0 ? replaceCode(current, target.code, ids) : current));
        }}
      />
    </section>
  );
}

function TopicCell({ field, label, count, rawText, onRaw, onCount }: { field: string; label: string; count: number; rawText: string | undefined; onRaw: (text: string | null) => void; onCount: (count: number) => void }) {
  const t = useTranslations("exams.tsa.science.topics");
  const errorId = useId();
  const shown = (value: number) => (value === 0 ? "" : String(value));
  const [text, setText] = useState(() => rawText ?? shown(count));
  const [last, setLast] = useState(count);
  if (count !== last) {
    setLast(count);
    if (!INTEGER.test(text.trim()) || Number(text.trim()) !== count) setText(shown(count));
  }
  const invalid = text.trim() !== "" && !INTEGER.test(text.trim());
  return (
    <span className="inline-flex flex-col items-end gap-1" data-form-field={field}>
      <Input
        type="text"
        inputMode="numeric"
        autoComplete="off"
        placeholder="–"
        className="h-9 w-16 text-right tabular-nums"
        aria-label={label}
        aria-invalid={invalid ? true : undefined}
        aria-describedby={invalid ? errorId : undefined}
        value={text}
        onChange={(event) => {
          const next = event.target.value;
          setText(next);
          const trimmed = next.trim();
          if (trimmed !== "" && !INTEGER.test(trimmed)) {
            onRaw(next);
            return;
          }
          onRaw(null);
          const value = trimmed === "" ? 0 : Number(trimmed);
          if (value !== count) onCount(value);
        }}
      />
      {invalid && (
        <span id={errorId} role="alert" className="text-caption text-danger">
          {t("cellInvalid")}
        </span>
      )}
    </span>
  );
}
