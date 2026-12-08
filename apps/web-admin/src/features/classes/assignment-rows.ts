import type { ClassExamAssignmentItem } from "./api";

export type BundleAssignmentStatus = "ACTIVE" | "REVOKED" | "PARTIAL";
export type BundleAutoGrantState = "ON" | "OFF" | "MIXED";

export interface ExamAssignmentRow {
  kind: "EXAM";
  rowKey: string;
  item: ClassExamAssignmentItem;
}

export interface BundleAssignmentRow {
  kind: "BUNDLE";
  rowKey: string;
  bundleAssignmentId: string | null;
  bundleId: string;
  bundleCode: string;
  bundleName: string;
  examKind: ClassExamAssignmentItem["examKind"];
  items: ClassExamAssignmentItem[];
  examCount: number;
  attemptsGranted: number;
  resultView: string;
  note: string | null;
  status: BundleAssignmentStatus;
  activeCount: number;
  revokedCount: number;
  autoGrantState: BundleAutoGrantState;
  grantedMembersCount: number;
  totalAttemptsUsed: number;
  totalAttemptsLeft: number;
  totalAttemptsRevoked: number;
  assignedBy: string;
  assignedByUsername: string | null;
  assignedAt: string;
  revokedAt: string | null;
}

export type ClassAssignmentDisplayRow = ExamAssignmentRow | BundleAssignmentRow;

/**
 * Gom các lượt giao cùng một lần giao bộ đề thành một dòng bộ đề duy nhất để hiển thị trong bảng
 * "Bài thi giao cho lớp". Các bài thi giao lẻ giữ nguyên mỗi bài một dòng.
 * Thứ tự hiển thị giữ đúng thứ tự gốc từ máy chủ (mới nhất trước).
 */
export function groupClassExamAssignments(
  items: readonly ClassExamAssignmentItem[],
): ClassAssignmentDisplayRow[] {
  type PendingEntry =
    | { kind: "EXAM"; item: ClassExamAssignmentItem }
    | { kind: "BUNDLE"; groupKey: string; items: ClassExamAssignmentItem[] };

  const entries: PendingEntry[] = [];
  const bundleIndexByKey = new Map<string, number>();

  for (const item of items) {
    if (!item.bundleId || !item.bundleCode || !item.bundleName) {
      entries.push({ kind: "EXAM", item });
      continue;
    }
    const groupKey = item.bundleAssignmentId
      ? `bundle:${item.bundleAssignmentId}`
      : `bundle-legacy:${item.bundleId}:${item.assignedAt}:${item.assignedBy}`;
    const existingIndex = bundleIndexByKey.get(groupKey);
    if (existingIndex === undefined) {
      bundleIndexByKey.set(groupKey, entries.length);
      entries.push({ kind: "BUNDLE", groupKey, items: [item] });
    } else {
      const existing = entries[existingIndex];
      if (existing && existing.kind === "BUNDLE") {
        existing.items.push(item);
      }
    }
  }

  return entries.map((entry): ClassAssignmentDisplayRow => {
    if (entry.kind === "EXAM") {
      return {
        kind: "EXAM",
        rowKey: entry.item.id,
        item: entry.item,
      };
    }

    const sortedItems = [...entry.items].sort((a, b) =>
      a.examCode.localeCompare(b.examCode, undefined, { sensitivity: "base" }),
    );
    const first = entry.items[0]!;
    const activeItems = sortedItems.filter((i) => i.status === "ACTIVE");
    const activeCount = activeItems.length;
    const revokedCount = sortedItems.length - activeCount;

    const status: BundleAssignmentStatus =
      activeCount === sortedItems.length
        ? "ACTIVE"
        : activeCount === 0
          ? "REVOKED"
          : "PARTIAL";

    const autoGrantPool = activeCount > 0 ? activeItems : sortedItems;
    const allAutoGrantOn = autoGrantPool.every((i) => i.autoGrantNewMembers);
    const allAutoGrantOff = autoGrantPool.every((i) => !i.autoGrantNewMembers);
    const autoGrantState: BundleAutoGrantState = allAutoGrantOn
      ? "ON"
      : allAutoGrantOff
        ? "OFF"
        : "MIXED";

    let grantedMembersCount = 0;
    let totalAttemptsUsed = 0;
    let totalAttemptsLeft = 0;
    let totalAttemptsRevoked = 0;
    let latestRevokedAt: string | null = null;

    for (const item of sortedItems) {
      if (item.grantedMembersCount > grantedMembersCount) {
        grantedMembersCount = item.grantedMembersCount;
      }
      totalAttemptsUsed += item.totalAttemptsUsed;
      totalAttemptsLeft += item.totalAttemptsLeft;
      totalAttemptsRevoked += item.totalAttemptsRevoked;
      if (item.revokedAt && (!latestRevokedAt || item.revokedAt > latestRevokedAt)) {
        latestRevokedAt = item.revokedAt;
      }
    }

    return {
      kind: "BUNDLE",
      rowKey: entry.groupKey,
      bundleAssignmentId: first.bundleAssignmentId ?? null,
      bundleId: first.bundleId!,
      bundleCode: first.bundleCode!,
      bundleName: first.bundleName!,
      examKind: first.examKind,
      items: sortedItems,
      examCount: sortedItems.length,
      attemptsGranted: first.attemptsGranted,
      resultView: first.resultView,
      note: first.note ?? null,
      status,
      activeCount,
      revokedCount,
      autoGrantState,
      grantedMembersCount,
      totalAttemptsUsed,
      totalAttemptsLeft,
      totalAttemptsRevoked,
      assignedBy: first.assignedBy,
      assignedByUsername: first.assignedByUsername ?? null,
      assignedAt: first.assignedAt,
      revokedAt: status === "REVOKED" ? latestRevokedAt : null,
    };
  });
}
