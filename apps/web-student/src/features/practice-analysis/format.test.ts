import { createTranslator } from "next-intl";
import { describe, expect, it } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import {
  buildMissingLabelSummary,
  formatPracticePlanText,
  type AnalysisTranslateFn,
} from "./format";
import { makeR23MathSubjectResponse } from "@/test/practice-analysis-r23-fixtures";

function makeTranslator(locale: "vi" | "en"): AnalysisTranslateFn {
  const translator = createTranslator({
    locale,
    messages: locale === "en" ? enMessages : viMessages,
    namespace: "analysis",
  });
  return (key, values) => translator(key as never, values as never);
}

describe("buildMissingLabelSummary · R-23 (CR1-T7)", () => {
  const tVi = makeTranslator("vi");
  const tEn = makeTranslator("en");

  it("trả null khi label vắng hoặc không phải NOT_ENOUGH", () => {
    expect(buildMissingLabelSummary(undefined, tVi)).toBeNull();
    expect(buildMissingLabelSummary({ code: "NEUTRAL" }, tVi)).toBeNull();
    expect(buildMissingLabelSummary({ code: "STRENGTH" }, tVi)).toBeNull();
    expect(buildMissingLabelSummary({ code: "NEEDS_WORK" }, tVi)).toBeNull();
    expect(buildMissingLabelSummary({ code: "NO_DATA" }, tVi)).toBeNull();
  });

  it("AC-1, AC-2: dựng tóm tắt cho môn Toán 40/45 câu, 1 lượt, 16 mạch thiếu và xếp mạch giảm dần giữ thứ tự API khi hoà", () => {
    const mathResp = makeR23MathSubjectResponse("vi");
    const summary = buildMissingLabelSummary(mathResp.scopeLabel, tVi);

    expect(summary).not.toBeNull();
    expect(summary!.have).toBe("40/45 câu · 1 lượt làm");
    expect(summary!.need).toEqual(["5 câu mới", "2 lượt làm", "16 mạch chưa đủ"]);
    expect(summary!.needText).toBe("5 câu mới · 2 lượt làm · 16 mạch chưa đủ");
    expect(summary!.hasSampleGap).toBe(true);
    expect(summary!.strands).toHaveLength(16);

    expect(summary!.strands[0]!.text).toBe("Xác suất: 1/5 câu, cần thêm 4");
    expect(summary!.strands[1]!.text).toBe(
      "Hàm số lượng giác và phương trình lượng giác: 1/5 câu, cần thêm 4",
    );
    expect(summary!.strands[8]!.text).toBe("Hình nón, trụ, cầu: 1/5 câu, cần thêm 4");
    expect(summary!.strands[9]!.text).toBe("Đại số tổ hợp: 2/5 câu, cần thêm 3");
    expect(summary!.strands[12]!.text).toBe("Ứng dụng đạo hàm để khảo sát hàm số: 3/5 câu, cần thêm 2");
    expect(summary!.strands[15]!.text).toBe("Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1");
  });

  it("AC-3: thứ tự nhánh Cần thêm — thiếu câu/lượt ưu tiên hơn coverageUnknown; chỉ coverageUnknown không có số; chỉ thiếu mạch không có phần 0; Hiện có giữ 0", () => {
    const sampleAndUnknown = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 5,
        requiredQuestions: 45,
        sampleAttempts: 1,
        requiredAttempts: 3,
        missingQuestions: 40,
        missingAttempts: 2,
        missingStrands: [],
        coverageUnknown: true,
      },
      tVi,
    )!;
    expect(sampleAndUnknown.have).toBe("5/45 câu · 1 lượt làm");
    expect(sampleAndUnknown.need).toEqual(["40 câu mới", "2 lượt làm"]);
    expect(sampleAndUnknown.needText).toBe("40 câu mới · 2 lượt làm");
    expect(sampleAndUnknown.hasSampleGap).toBe(true);

    const onlyUnknown = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 45,
        requiredQuestions: 45,
        sampleAttempts: 3,
        requiredAttempts: 3,
        missingQuestions: 0,
        missingAttempts: 0,
        missingStrands: [],
        coverageUnknown: true,
      },
      tVi,
    )!;
    expect(onlyUnknown.have).toBe("45/45 câu · 3 lượt làm");
    expect(onlyUnknown.need).toEqual(["chưa xác định được độ phủ"]);
    expect(onlyUnknown.needText).toBe("chưa xác định được độ phủ");
    expect(onlyUnknown.hasSampleGap).toBe(false);

    const onlyStrand = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 45,
        requiredQuestions: 45,
        sampleAttempts: 3,
        requiredAttempts: 3,
        missingQuestions: 0,
        missingAttempts: 0,
        missingStrands: [
          { strandKey: "GEO", name: "Hình học", actualCount: 3, requiredCount: 5, missingCount: 2 },
        ],
        coverageUnknown: false,
      },
      tVi,
    )!;
    expect(onlyStrand.have).toBe("45/45 câu · 3 lượt làm");
    expect(onlyStrand.need).toEqual(["1 mạch chưa đủ"]);
    expect(onlyStrand.needText).toBe("1 mạch chưa đủ");
    expect(onlyStrand.hasSampleGap).toBe(false);
    expect(onlyStrand.strands[0]!.text).toBe("Hình học: 3/5 câu, cần thêm 2");

    const zeroHave = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 0,
        requiredQuestions: 45,
        sampleAttempts: 0,
        requiredAttempts: 3,
        missingQuestions: 45,
        missingAttempts: 3,
        missingStrands: [],
        coverageUnknown: false,
      },
      tVi,
    )!;
    expect(zeroHave.have).toBe("0/45 câu · 0 lượt làm");
    expect(zeroHave.need).toEqual(["45 câu mới", "3 lượt làm"]);
  });

  it("AC-6 (AC-105a): tiếng Anh số ít / số nhiều đúng cho giá trị 1 và 2 và coverage not determined", () => {
    const singular = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 44,
        requiredQuestions: 45,
        sampleAttempts: 1,
        requiredAttempts: 2,
        missingQuestions: 1,
        missingAttempts: 1,
        missingStrands: [
          { strandKey: "GEO", name: "Geometry", actualCount: 4, requiredCount: 5, missingCount: 1 },
        ],
        coverageUnknown: false,
      },
      tEn,
    )!;
    expect(singular.have).toBe("44/45 questions · 1 attempt");
    expect(singular.needText).toBe("1 new question · 1 attempt · 1 strand short");
    expect(singular.strands[0]!.text).toBe("Geometry: 4/5 questions, 1 more");

    const plural = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 43,
        requiredQuestions: 45,
        sampleAttempts: 2,
        requiredAttempts: 4,
        missingQuestions: 2,
        missingAttempts: 2,
        missingStrands: [
          { strandKey: "GEO", name: "Geometry", actualCount: 3, requiredCount: 5, missingCount: 2 },
          { strandKey: "ALG", name: "Algebra", actualCount: 4, requiredCount: 5, missingCount: 1 },
        ],
        coverageUnknown: false,
      },
      tEn,
    )!;
    expect(plural.have).toBe("43/45 questions · 2 attempts");
    expect(plural.needText).toBe("2 new questions · 2 attempts · 2 strands short");
    expect(plural.strands[0]!.text).toBe("Geometry: 3/5 questions, 2 more");

    const unknownEn = buildMissingLabelSummary(
      {
        code: "NOT_ENOUGH",
        sampleQuestions: 45,
        requiredQuestions: 45,
        sampleAttempts: 3,
        requiredAttempts: 3,
        missingQuestions: 0,
        missingAttempts: 0,
        missingStrands: [],
        coverageUnknown: true,
      },
      tEn,
    )!;
    expect(unknownEn.needText).toBe("coverage not determined");
  });

  it("AC-4: formatPracticePlanText giữ nguyên PRACTICE và bỏ qua FILL_GAP (đã thay bằng tóm tắt R-23)", () => {
    expect(
      formatPracticePlanText(
        { kind: "PRACTICE", questionCount: 10, levelCode: "TH", questionTypes: ["SHORT_ANSWER"], coverageUnknown: false },
        tVi,
      ),
    ).toBe("10 câu · Thông hiểu · Trả lời ngắn");

    expect(
      formatPracticePlanText(
        { kind: "FILL_GAP", missingQuestions: 5, missingAttempts: 2, coverageUnknown: false },
        tVi,
      ),
    ).toBeNull();
  });
});
