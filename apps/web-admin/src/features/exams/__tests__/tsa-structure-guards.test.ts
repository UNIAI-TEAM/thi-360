import { describe, expect, it } from "vitest";
import { toApiParts } from "../api-mapping";
import { applyBlockPatch } from "../components/block-form";
import { validateStructure, type MatrixAxes } from "../matrix";
import { resolveCounts, rowMatrixBlock, takesRemainder } from "../row-counts";
import { blankMatrix, modePatch } from "../subject-forms/row-list-model";
import { remainderGroupCount } from "../subject-matrix";
import { block, part, section, setBlock } from "./subject-form-builders";

const AXES: MatrixAxes = { grades: ["G12"], difficulties: ["NB"] };

describe("sửa dòng giữ trường của TSA", () => {
  it("đổi tên dòng giữ itemShape.optionsIn và statementsIn", () => {
    const single = block("m1", { itemShape: { optionsIn: [4] } });
    const trueFalse = block("m2", { questionType: "TRUE_FALSE", itemShape: { statementsIn: [3, 4] } });
    expect(applyBlockPatch(single, { name: "X" }).itemShape).toEqual({ optionsIn: [4] });
    expect(applyBlockPatch(trueFalse, { name: "X" }).itemShape).toEqual({ statementsIn: [3, 4] });
    expect(applyBlockPatch(single, { questionType: "SHORT_ANSWER" }).itemShape).toBeUndefined();
  });

  it("đổi Cách lấy không để lại trường xung đột", () => {
    const percent = block("p", { questionCount: null, questionPercent: 50 });
    expect(applyBlockPatch(percent, modePatch(percent, "set"))).not.toHaveProperty("questionPercent");
    const ranged = setBlock("r", 2, 5, { setCountRange: { min: 2, max: 3 }, setSizeRange: { min: 3, max: 5 } });
    const single = applyBlockPatch(ranged, modePatch(ranged, "single"));
    expect(single).not.toHaveProperty("setCountRange");
    expect(single).not.toHaveProperty("setSizeRange");
  });

  it("chỉ tiêu dạng không gửi operator EXACT và answerFormats rỗng", () => {
    const quotas = {
      unit: "COUNT" as const,
      items: [
        { answerType: "SHORT_ANSWER" as const, value: 5, operator: "EXACT" as const, answerFormats: [] },
        { answerType: "SHORT_ANSWER" as const, value: 8, operator: "AT_LEAST" as const, answerFormats: ["DECIMAL" as const] },
      ],
    };
    const sent = toApiParts([part("p", [section("s", "HOA", [block("b")], { answerQuotas: quotas })])]);
    expect(sent[0]!.sections![0]!.answerQuotas!.items).toEqual([
      { answerType: "SHORT_ANSWER", value: 5 },
      { answerType: "SHORT_ANSWER", value: 8, operator: "AT_LEAST", answerFormats: ["DECIMAL"] },
    ]);
  });
});

describe("nghĩa của số ở dòng tự luận, chùm khai thiếu và dòng trùng id", () => {
  it("ma trận của dòng tự luận giữ số câu đã giải như dòng bình thường", () => {
    const essay = block("e", { questionType: "ESSAY", questionCount: 2 });
    expect(rowMatrixBlock(essay, blankMatrix(), resolveCounts(section("s", "VAN", [essay]))).questionCount).toBe(2);
  });

  it("chùm khai thiếu cỡ không phải nhóm lấy phần còn lại", () => {
    const incomplete = block("i", { questionType: "QUESTION_SET", setCount: 2, setSize: null, questionCount: 6 });
    expect(takesRemainder(incomplete)).toBe(false);
    expect(remainderGroupCount([incomplete, block("r", { questionCount: null })])).toBe(1);
    expect(takesRemainder(block("p", { questionCount: null, questionPercent: 50 }))).toBe(false);
  });

  it("tổng cộng đủ khi hai dòng trùng id", () => {
    expect(resolveCounts(section("s", "TOAN", [block("", { questionCount: 4 }), block("", { questionCount: 6 })])).allocated).toBe(10);
  });

  it("Kiểm tra cấu trúc đối chiếu ma trận của dòng tỷ lệ trên số đã giải", () => {
    const matrix = { mode: "SEPARATE" as const, unit: "COUNT" as const, cells: [], byGrade: [{ code: "G12", value: 2 }], byDifficulty: [{ code: "NB", value: 5 }] };
    const rows = [block("a", { questionCount: null, questionPercent: 50, matrix }), block("b", { questionCount: null, questionPercent: 50 })];
    const issues = validateStructure([part("p", [section("s", "TOAN", rows, { questionCount: 9 })])], AXES);
    expect(issues).toContainEqual(
      expect.objectContaining({ code: "BLOCK", blockId: "a", issue: expect.objectContaining({ code: "ALLOCATION_TOTAL", expected: 5, actual: 2 }) }),
    );
  });
});
