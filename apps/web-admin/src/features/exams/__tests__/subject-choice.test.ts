import { describe, expect, it } from "vitest";
import { allocateSubjectCounts } from "../subject-choice";

const COUNTS = [17, 17, 16];

describe("allocateSubjectCounts (B10, D25)", () => {
  it("hai môn tự nhiên và một môn xã hội: môn tự nhiên 17, môn xã hội 16", () => {
    expect(allocateSubjectCounts(["NATURAL", "NATURAL", "SOCIAL"], COUNTS)).toEqual([[17, 17, 16]]);
    expect(allocateSubjectCounts(["NATURAL", "SOCIAL", "NATURAL"], COUNTS)).toEqual([[17, 16, 17]]);
  });

  it("một môn tự nhiên và hai môn xã hội: môn tự nhiên 16, môn xã hội 17", () => {
    expect(allocateSubjectCounts(["NATURAL", "SOCIAL", "SOCIAL"], COUNTS)).toEqual([[16, 17, 17]]);
  });

  it("ba môn cùng nhóm: ba cách chia, mỗi môn một lần nhận 16", () => {
    const expected = [
      [16, 17, 17],
      [17, 16, 17],
      [17, 17, 16],
    ];
    expect(allocateSubjectCounts(["NATURAL", "NATURAL", "NATURAL"], COUNTS)).toEqual(expected);
    expect(allocateSubjectCounts(["SOCIAL", "SOCIAL", "SOCIAL"], COUNTS)).toEqual(expected);
  });

  it("ba môn đều chưa đặt nhóm (null): một nhóm chung như máy chủ, ba cách chia (R3-1)", () => {
    expect(allocateSubjectCounts([null, null, null], COUNTS)).toEqual([
      [16, 17, 17],
      [17, 16, 17],
      [17, 17, 16],
    ]);
  });

  it("hỗ trợ chọn k môn tùy ý (chọn 2, chọn 4, số câu bằng nhau hoặc lệch 1)", () => {
    expect(allocateSubjectCounts(["NATURAL", "SOCIAL"], [25, 25])).toEqual([[25, 25]]);
    expect(allocateSubjectCounts(["NATURAL", "SOCIAL"], [23, 22])).toEqual([
      [22, 23],
      [23, 22],
    ]);
    expect(allocateSubjectCounts(["NATURAL", "NATURAL", "SOCIAL", "SOCIAL"], [13, 13, 12, 12])).toHaveLength(6);
    expect(allocateSubjectCounts(["NATURAL", "NATURAL", "NATURAL", "SOCIAL"], [13, 13, 13, 12])).toEqual([[13, 13, 13, 12]]);
  });

  it("không chia được thì trả rỗng: trộn null với có nhóm, sai số môn, lệch > 1 câu, mảng rỗng", () => {
    expect(allocateSubjectCounts(["NATURAL", null, "SOCIAL"], COUNTS)).toEqual([]);
    expect(allocateSubjectCounts(["NATURAL", "SOCIAL"], COUNTS)).toEqual([]);
    expect(allocateSubjectCounts(["NATURAL", "SOCIAL"], [20, 15])).toEqual([]);
    expect(allocateSubjectCounts(["NATURAL", "NATURAL", "SOCIAL", "SOCIAL", "SOCIAL"], COUNTS)).toEqual([]);
    expect(allocateSubjectCounts([], [])).toEqual([]);
  });
});
