import { describe, expect, it } from "vitest";

import { countSelectableLeaves, filterKnowledgeTree, isAttachableKnowledge } from "./knowledge-tree";
import type { KnowledgeNode } from "./types";

const kn = (
  code: string,
  level: KnowledgeNode["level"],
  children: KnowledgeNode[] = [],
  active = true,
): KnowledgeNode => ({ id: code, code, name: code, level, subjectCode: "VAN", gradeCode: null, active, children });

// UNI-2913: cấp Kiến thức (3) còn Kiến thức chi tiết (4) và Chi tiết (5); API trả cả ba là KNOWLEDGE.
const tree = [
  kn("C1", "CHAPTER", [
    kn("B1", "LESSON", [kn("K3", "KNOWLEDGE", [kn("K4", "KNOWLEDGE", [kn("K5", "KNOWLEDGE")])]), kn("K3B", "KNOWLEDGE")]),
  ]),
];
const codes = (nodes: readonly KnowledgeNode[]): string[] => nodes.flatMap((n) => [n.code, ...codes(n.children)]);

describe("cây kiến thức 5 cấp", () => {
  it("đếm cả nút chi tiết dưới cấp Kiến thức", () => {
    expect(countSelectableLeaves(tree[0]!)).toBe(4);
  });

  it("tìm thấy nút cấp 5 và giữ đường dẫn tới nút đó", () => {
    expect(codes(filterKnowledgeTree(tree, { query: "k5" }))).toEqual(["C1", "B1", "K3", "K4", "K5"]);
  });

  it("nút Kiến thức khớp giữ cả nhánh con, nhánh không khớp bị bỏ", () => {
    expect(codes(filterKnowledgeTree(tree, { query: "k3" }))).toEqual(["C1", "B1", "K3", "K4", "K5", "K3B"]);
    expect(filterKnowledgeTree(tree, { query: "zzz" })).toEqual([]);
  });
});

describe("gắn được mọi nút lá", () => {
  const leafLesson = kn("B2", "LESSON");
  const mixed = [kn("C2", "CHAPTER", [leafLesson, kn("B3", "LESSON", [kn("K6", "KNOWLEDGE")])]), kn("C3", "CHAPTER")];

  it("nhận Bài, Chương không còn con đang dùng; từ chối nút còn con, nút môn, nút đã ngừng", () => {
    expect(isAttachableKnowledge(leafLesson)).toBe(true);
    expect(isAttachableKnowledge(mixed[1]!)).toBe(true);
    expect(isAttachableKnowledge(kn("B4", "LESSON", [kn("K7", "KNOWLEDGE", [], false)]))).toBe(true);
    expect(isAttachableKnowledge(mixed[0]!)).toBe(false);
    expect(isAttachableKnowledge(kn("S", "SUBJECT"))).toBe(false);
    expect(isAttachableKnowledge(kn("B5", "LESSON", [], false))).toBe(false);
  });

  it("lọc giữ nút lá ở cấp cao và đếm cả nút đó", () => {
    expect(codes(filterKnowledgeTree(mixed, { subjectCode: "VAN" }))).toEqual(["C2", "B2", "B3", "K6", "C3"]);
    expect(codes(filterKnowledgeTree(mixed, { query: "b2" }))).toEqual(["C2", "B2"]);
    expect(countSelectableLeaves(mixed[0]!)).toBe(2);
  });
});
