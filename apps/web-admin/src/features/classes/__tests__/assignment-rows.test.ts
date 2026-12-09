import { describe, expect, it } from "vitest";
import type { ClassExamAssignmentItem } from "../api";
import { groupClassExamAssignments } from "../assignment-rows";

function makeItem(overrides: Partial<ClassExamAssignmentItem> = {}): ClassExamAssignmentItem {
  return {
    id: "00000000-0000-4000-8000-000000000901",
    classId: "00000000-0000-4000-8000-000000000301",
    examId: "00000000-0000-4000-8000-000000000801",
    examCode: "HSA-TOAN-01",
    examName: "Ôn tập Toán · HSA",
    examVersionNo: 1,
    examKind: {
      code: "HSA",
      nameVi: "Đánh giá năng lực HSA",
      nameEn: "HSA Aptitude Test",
    },
    scope: "SUBJECT",
    attemptsGranted: 1,
    autoGrantNewMembers: true,
    status: "ACTIVE",
    note: null,
    assignedBy: "00000000-0000-4000-8000-000000000002",
    assignedByUsername: "platform",
    assignedAt: "2026-12-08T08:00:00Z",
    revokedBy: null,
    revokedByUsername: null,
    revokedAt: null,
    revokeReason: null,
    grantedMembersCount: 3,
    totalAttemptsUsed: 0,
    totalAttemptsLeft: 3,
    totalAttemptsRevoked: 0,
    bundleAssignmentId: null,
    bundleId: null,
    bundleCode: null,
    bundleName: null,
    ...overrides,
  } as unknown as ClassExamAssignmentItem;
}

describe("groupClassExamAssignments (UNI-1785)", () => {
  it("gom các bài thi cùng một lần giao bộ đề thành một dòng và tách riêng hai lần giao cùng một bộ đề", () => {
    const items: ClassExamAssignmentItem[] = [
      // Đợt 2 giao bộ đề F2991-BO-HSA (3 bài)
      makeItem({
        id: "b2-van",
        examId: "ex-van",
        examCode: "F2991-HSA-ON-VAN",
        examName: "Ôn tập Ngữ văn · HSA",
        bundleAssignmentId: "grp-2",
        bundleId: "bdl-hsa",
        bundleCode: "F2991-BO-HSA",
        bundleName: "Bộ ôn HSA: Toán, Anh, Văn",
        assignedAt: "2026-12-08T10:00:00Z",
        totalAttemptsUsed: 1,
        totalAttemptsLeft: 2,
      }),
      makeItem({
        id: "b2-anh",
        examId: "ex-anh",
        examCode: "F2991-HSA-ON-ANH",
        examName: "Ôn tập Tiếng Anh · HSA",
        bundleAssignmentId: "grp-2",
        bundleId: "bdl-hsa",
        bundleCode: "F2991-BO-HSA",
        bundleName: "Bộ ôn HSA: Toán, Anh, Văn",
        assignedAt: "2026-12-08T10:00:00Z",
        totalAttemptsUsed: 0,
        totalAttemptsLeft: 3,
      }),
      makeItem({
        id: "b2-toan",
        examId: "ex-toan",
        examCode: "F2991-HSA-REVIEW",
        examName: "Ôn tập Toán · HSA",
        bundleAssignmentId: "grp-2",
        bundleId: "bdl-hsa",
        bundleCode: "F2991-BO-HSA",
        bundleName: "Bộ ôn HSA: Toán, Anh, Văn",
        assignedAt: "2026-12-08T10:00:00Z",
        totalAttemptsUsed: 0,
        totalAttemptsLeft: 3,
      }),
      // Đợt 1 giao cùng bộ đề F2991-BO-HSA (khác bundleAssignmentId)
      makeItem({
        id: "b1-toan",
        examId: "ex-toan",
        examCode: "F2991-HSA-REVIEW",
        examName: "Ôn tập Toán · HSA",
        bundleAssignmentId: "grp-1",
        bundleId: "bdl-hsa",
        bundleCode: "F2991-BO-HSA",
        bundleName: "Bộ ôn HSA: Toán, Anh, Văn",
        assignedAt: "2026-12-08T09:00:00Z",
      }),
      makeItem({
        id: "b1-van",
        examId: "ex-van",
        examCode: "F2991-HSA-ON-VAN",
        examName: "Ôn tập Ngữ văn · HSA",
        bundleAssignmentId: "grp-1",
        bundleId: "bdl-hsa",
        bundleCode: "F2991-BO-HSA",
        bundleName: "Bộ ôn HSA: Toán, Anh, Văn",
        assignedAt: "2026-12-08T09:00:00Z",
      }),
      // Bài thi giao lẻ
      makeItem({
        id: "single-1",
        examId: "ex-single",
        examCode: "HSA-F-001",
        examName: "Rush B",
        assignedAt: "2026-12-08T08:00:00Z",
      }),
    ];

    const rows = groupClassExamAssignments(items);
    expect(rows).toHaveLength(3);

    expect(rows[0]!.kind).toBe("BUNDLE");
    if (rows[0]!.kind === "BUNDLE") {
      expect(rows[0]!.bundleAssignmentId).toBe("grp-2");
      expect(rows[0]!.examCount).toBe(3);
      expect(rows[0]!.grantedMembersCount).toBe(3);
      expect(rows[0]!.totalAttemptsUsed).toBe(1);
      expect(rows[0]!.totalAttemptsLeft).toBe(8);
      expect(rows[0]!.status).toBe("ACTIVE");
      expect(rows[0]!.autoGrantState).toBe("ON");
      expect(rows[0]!.items.map((i) => i.examCode)).toEqual([
        "F2991-HSA-ON-ANH",
        "F2991-HSA-ON-VAN",
        "F2991-HSA-REVIEW",
      ]);
    }

    expect(rows[1]!.kind).toBe("BUNDLE");
    if (rows[1]!.kind === "BUNDLE") {
      expect(rows[1]!.bundleAssignmentId).toBe("grp-1");
      expect(rows[1]!.examCount).toBe(2);
    }

    expect(rows[2]!.kind).toBe("EXAM");
    if (rows[2]!.kind === "EXAM") {
      expect(rows[2]!.item.examCode).toBe("HSA-F-001");
    }
  });

  it("tính đúng trạng thái PARTIAL, REVOKED và autoGrantState MIXED cho dòng bộ đề", () => {
    const partialRows = groupClassExamAssignments([
      makeItem({
        id: "p1",
        examCode: "E1",
        bundleAssignmentId: "grp-p",
        bundleId: "bdl-1",
        bundleCode: "BDL-1",
        bundleName: "Bộ 1",
        status: "ACTIVE",
        autoGrantNewMembers: true,
      }),
      makeItem({
        id: "p2",
        examCode: "E2",
        bundleAssignmentId: "grp-p",
        bundleId: "bdl-1",
        bundleCode: "BDL-1",
        bundleName: "Bộ 1",
        status: "ACTIVE",
        autoGrantNewMembers: false,
      }),
      makeItem({
        id: "p3",
        examCode: "E3",
        bundleAssignmentId: "grp-p",
        bundleId: "bdl-1",
        bundleCode: "BDL-1",
        bundleName: "Bộ 1",
        status: "REVOKED",
        autoGrantNewMembers: false,
        revokedAt: "2026-12-08T11:00:00Z",
      }),
    ]);

    expect(partialRows).toHaveLength(1);
    const partial = partialRows[0]!;
    expect(partial.kind).toBe("BUNDLE");
    if (partial.kind === "BUNDLE") {
      expect(partial.status).toBe("PARTIAL");
      expect(partial.activeCount).toBe(2);
      expect(partial.revokedCount).toBe(1);
      expect(partial.autoGrantState).toBe("MIXED");
      expect(partial.revokedAt).toBeNull();
    }

    const revokedRows = groupClassExamAssignments([
      makeItem({
        id: "r1",
        examCode: "E1",
        bundleAssignmentId: "grp-r",
        bundleId: "bdl-1",
        bundleCode: "BDL-1",
        bundleName: "Bộ 1",
        status: "REVOKED",
        autoGrantNewMembers: false,
        revokedAt: "2026-12-08T11:00:00Z",
      }),
      makeItem({
        id: "r2",
        examCode: "E2",
        bundleAssignmentId: "grp-r",
        bundleId: "bdl-1",
        bundleCode: "BDL-1",
        bundleName: "Bộ 1",
        status: "REVOKED",
        autoGrantNewMembers: false,
        revokedAt: "2026-12-08T12:00:00Z",
      }),
    ]);
    const revoked = revokedRows[0]!;
    expect(revoked.kind).toBe("BUNDLE");
    if (revoked.kind === "BUNDLE") {
      expect(revoked.status).toBe("REVOKED");
      expect(revoked.revokedAt).toBe("2026-12-08T12:00:00Z");
    }
  });
});
