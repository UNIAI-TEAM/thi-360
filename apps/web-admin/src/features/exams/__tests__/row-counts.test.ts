import { describe, expect, it } from "vitest";
import cases from "../../../../../../contracts/exam-structure/cases/percent.json";
import { apportion, ceilPercent, mixedCounts } from "../percentages";
import { configuredCount, configuredSets, resolveCounts, rowMatrixBlock, subjectMatrixBlock } from "../row-counts";
import { blankMatrix } from "../subject-forms/row-list-model";
import type { ExamSection, QuestionBlock } from "../types";
import { block, section as buildSection, setBlock } from "./subject-form-builders";

function sectionOf(raw: (typeof cases.resolve)[number]["section"]): ExamSection {
  const blocks = raw.blocks.map(({ id, ...rest }) => block(id, { questionCount: null, ...(rest as Partial<QuestionBlock>) }));
  return buildSection(raw.id, raw.subjectCode, blocks, { questionCount: "questionCount" in raw ? raw.questionCount! : null });
}

describe("percent.json: quy đổi tỷ lệ (TSA AC 97, 98, 100–103)", () => {
  it.each(cases.apportion)("apportion: $name", ({ percents, total, expected }) => {
    expect(apportion(percents, total)).toEqual(expected);
  });

  it.each(cases.ceil)("ceil: $name", ({ percent, total, expected }) => {
    expect(ceilPercent(percent, total)).toBe(expected);
  });

  it.each(cases.mixed)("mixed: $name", ({ shares, total, ...rest }) => {
    expect(mixedCounts(shares, total)).toEqual("expected" in rest ? rest.expected : null);
  });

  it.each(cases.resolve)("resolve: $name", ({ section: raw, expected, ...rest }) => {
    const counts = resolveCounts(sectionOf(raw), "countOverride" in rest ? (rest.countOverride as number) : null);
    expect(Object.fromEntries(raw.blocks.map(({ id }) => [id, counts.of(id)]))).toEqual(expected.counts);
    expect(counts.allocated).toBe(expected.allocated);
    expect(counts.form).toBe(expected.form);
    expect(counts.percentTotal).toBe("percentTotal" in expected ? expected.percentTotal : null);
  });
});

describe("tỷ lệ lẻ một chữ số thập phân tính chính xác", () => {
  it("90,9 % của 55 không lệch vì dấu phẩy động, tổng 33,3 × 3 + 0,1 đủ 100", () => {
    expect(apportion([10, 80], 5)).toEqual([1, 4]);
    expect(apportion([0.1, 33.3, 33.3, 33.3], 1000)).toEqual([1, 333, 333, 333]);
  });
});

describe("số cấu hình và prop ma trận", () => {
  it("chùm có số chùm × cỡ chùm lấy tích, chùm linh hoạt lấy tổng, chùm khai thiếu là null", () => {
    expect(configuredCount(setBlock("s", 2, 3))).toBe(6);
    expect(configuredCount(block("f", { questionType: "QUESTION_SET", questionCount: 12 }))).toBe(12);
    expect(configuredCount(block("p", { questionType: "QUESTION_SET", setCount: 2, questionCount: 8 }))).toBeNull();
    expect(configuredSets(setBlock("s", 2, 3))).toEqual({ count: 2, size: 3 });
  });

  it("rowMatrixBlock lấy số đã giải của dòng (null khi tổng tỷ lệ khác 100 %), subjectMatrixBlock lấy số của môn", () => {
    const rows = (b: number) => [block("a", { questionCount: null, questionPercent: 50 }), block("b", { questionCount: null, questionPercent: b })];
    const target = { questionCount: 9 };
    const full = buildSection("s", "TOAN", rows(50), target);
    const short = buildSection("s", "TOAN", rows(40), target);
    expect(rowMatrixBlock(full.blocks[0]!, blankMatrix(), resolveCounts(full)).questionCount).toBe(5);
    expect(rowMatrixBlock(full.blocks[1]!, blankMatrix(), resolveCounts(full)).questionCount).toBe(4);
    expect(rowMatrixBlock(short.blocks[0]!, blankMatrix(), resolveCounts(short)).questionCount).toBeNull();
    expect(subjectMatrixBlock(short.blocks[0]!, blankMatrix(), 9).questionCount).toBe(9);
  });
});
