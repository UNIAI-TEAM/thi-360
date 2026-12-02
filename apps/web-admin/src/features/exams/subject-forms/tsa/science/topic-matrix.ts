import type { KnowledgeIndexEntry } from "@/features/content/knowledge-tree";
import type { ExamSection, QuotaEnforcement, TopicMatrixRow } from "../../../types";

/**
 * Bảng chuyên đề × độ khó của môn Khoa học TSA (R-5, D-16, D-20, phụ lục B). Ô "–" là không ràng buộc nên không lưu;
 * dòng thiếu `enforcement` là Bắt buộc như máy chủ đọc.
 */

export const TOPIC_MATRIX_FIELD = "topicMatrix";
export const topicRowField = (rowId: string) => `${TOPIC_MATRIX_FIELD}:${rowId}`;

export const enforcementOf = (row: Pick<TopicMatrixRow, "enforcement">): QuotaEnforcement => row.enforcement ?? "REQUIRED";

export function cellCount(row: Pick<TopicMatrixRow, "cells">, difficultyCode: string): number {
  return row.cells.find((cell) => cell.difficultyCode === difficultyCode)?.count ?? 0;
}

const rowsOf = (section: Pick<ExamSection, "topicMatrix">) => section.topicMatrix ?? [];

function withRows(section: ExamSection, rows: TopicMatrixRow[]): ExamSection {
  const next: ExamSection = { ...section, topicMatrix: rows };
  if (rows.length === 0) delete next.topicMatrix;
  return next;
}

export function updateRow(section: ExamSection, rowId: string, update: (row: TopicMatrixRow) => TopicMatrixRow): ExamSection {
  return withRows(section, rowsOf(section).map((row) => (row.id === rowId ? update(row) : row)));
}

/** Sửa ô: số 0 là ô "–", bỏ khỏi dòng; ô có số giữ thứ tự độ khó của môn. */
export function withCell(row: TopicMatrixRow, difficultyCode: string, count: number, order: readonly string[]): TopicMatrixRow {
  const others = row.cells.filter((cell) => cell.difficultyCode !== difficultyCode);
  const cells = count > 0 ? [...others, { difficultyCode, count }] : others;
  const rank = (code: string) => (order.includes(code) ? order.indexOf(code) : order.length);
  return { ...row, cells: cells.sort((a, b) => rank(a.difficultyCode) - rank(b.difficultyCode)) };
}

export function addRow(section: ExamSection, row: TopicMatrixRow): ExamSection {
  return withRows(section, [...rowsOf(section), row]);
}

export function removeRow(section: ExamSection, rowId: string): ExamSection {
  return withRows(section, rowsOf(section).filter((row) => row.id !== rowId));
}

/** Mã chưa giải của dòng (R-6): `pending` trên `total` mã. `null`: dòng không chờ. */
export function rowPending(row: Pick<TopicMatrixRow, "nodeIds" | "unresolved">): { pending: number; total: number } | null {
  const pending = row.unresolved?.length ?? 0;
  return pending === 0 ? null : { pending, total: pending + row.nodeIds.length };
}

/** Chọn nút thay cho một mã chưa giải: bỏ mã, thêm nút chưa có. */
export function replaceCode(row: TopicMatrixRow, code: string, nodeIds: readonly string[]): TopicMatrixRow {
  return dropCode({ ...row, nodeIds: [...row.nodeIds, ...nodeIds.filter((id) => !row.nodeIds.includes(id))] }, code);
}

/** Xóa một mã chưa giải; dòng giữ số và mức (R-6). */
export function dropCode(row: TopicMatrixRow, code: string): TopicMatrixRow {
  const unresolved = (row.unresolved ?? []).filter((item) => item.code !== code);
  const next: TopicMatrixRow = { ...row, unresolved };
  if (unresolved.length === 0) delete next.unresolved;
  return next;
}

/** Dòng Bắt buộc không còn MAPID nào (kể cả mã chưa giải): lỗi kiểm "Dòng chuyên đề cần ít nhất một MAPID". */
export const rowWithoutMapid = (row: TopicMatrixRow) => enforcementOf(row) === "REQUIRED" && row.nodeIds.length === 0 && (row.unresolved?.length ?? 0) === 0;

/**
 * Dòng Bắt buộc không có mã nào giao với mọi quy tắc nguồn của môn (TSA AC 106 a, d): như
 * `KindStructureRuleSet.topicMatrix` (mức kiểm, không chặn lưu), chỉ khi môn "Theo ma trận MAPID". Không dùng ngân hàng.
 */
export function topicSourceConflicts(section: Pick<ExamSection, "mapidMode" | "mapidRules" | "topicMatrix">, knowledge: ReadonlyMap<string, KnowledgeIndexEntry>): Set<string> {
  const under = (node: string, ancestor: string) => node === ancestor || (knowledge.get(node)?.ancestors.some((item) => item.id === ancestor) ?? false);
  const conflicts = new Set<string>();
  if (section.mapidMode !== "MATRIX") return conflicts;
  const sources = (section.mapidRules ?? []).filter((rule) => rule.type === "SOURCE" && rule.groupId == null && rule.nodeIds.length > 0);
  if (sources.length === 0) return conflicts;
  for (const row of rowsOf(section)) {
    if (enforcementOf(row) === "REFERENCE" || row.nodeIds.length === 0) continue;
    const meets = row.nodeIds.some((node) => sources.every((source) => source.nodeIds.some((root) => under(node, root) || under(root, node))));
    if (!meets) conflicts.add(row.id);
  }
  return conflicts;
}
