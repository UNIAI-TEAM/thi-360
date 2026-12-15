import type { components } from "@thi360/api-client";
import { describe, expect, it } from "vitest";
import {
  countCombinationsByPart,
  deriveChoicePartsFromParts,
  formatExamChoiceLines,
  mapExamDetail,
  mapExamSummary,
  mapExamTemplate,
  mapPart,
  toApiParts,
  type ExamChoiceFormatters,
} from "../api-mapping";

type Template = components["schemas"]["ExamTemplateResponse"];

const block = { id: null, name: "Trac nghiem", questionType: "SINGLE_CHOICE", questionCount: 15, requiredPointsPerQuestion: 1 };

function template(parts: unknown[]): Template {
  return {
    active: true,
    buildMode: "STANDARD",
    isDefault: true,
    code: "BCA_FULL",
    kindCode: "BCA",
    scope: "FULL",
    timing: "SHARED",
    durationMinutes: 180,
    structure: { parts } as unknown as Template["structure"],
    parts: [],
  };
}

describe("mapExamTemplate", () => {
  it("lấy số câu và khối của tổ hợp từ countsByPick và blocks của lựa chọn", () => {
    const mapped = mapExamTemplate(
      template([
        {
          name: "Phan 3",
          questionCount: 15,
          participation: { mode: "CHOICE", choose: 1 },
          sections: [],
          options: [{ kind: "COMBINATION", code: "CA1", countsByPick: [15], sections: [], blocks: [block] }],
        },
      ]),
    );
    const part = mapped.parts[0]!;
    expect(part.mode).toBe("CHOICE");
    expect(part.options?.[0]).toMatchObject({ kind: "COMBINATION", code: "CA1", subjectCounts: [15] });
    expect(part.options?.[0]?.blocks?.[0]).toMatchObject({ questionCount: 15, matrix: null, answerTypeLocked: false });
  });

  it("phương án SUBJECT_CHOICE giữ môn, số môn chọn và countsByPick", () => {
    const mapped = mapExamTemplate(
      template([
        {
          name: "Phan 3",
          questionCount: 50,
          participation: { mode: "CHOICE", choose: 1 },
          sections: [],
          options: [
            {
              kind: "SUBJECT_CHOICE",
              code: "SCIENCE",
              chooseSubjects: 3,
              countsByPick: [17, 17, 16],
              sections: [{ subjectCode: "LY", questionCount: null, choiceGroup: "NATURAL", blocks: [] }],
            },
          ],
        },
      ]),
    );
    const option = mapped.parts[0]!.options![0]!;
    expect(option.subjectChoice).toMatchObject({ chooseSubjects: 3, countsByPick: [17, 17, 16] });
    expect(option.subjectChoice?.sections[0]).toMatchObject({ subjectCode: "LY", questionCount: null, choiceGroup: "NATURAL" });
  });

  it("chống thiếu structure/parts và khớp partId không ghép nhầm theo vị trí (R1-10)", () => {
    const partial = {
      ...template([]),
      structure: null,
      parts: undefined,
    } as unknown as Template;
    expect(mapExamTemplate(partial).parts).toEqual([]);

    const reordered = {
      ...template([
        { id: "p1", name: "Phần 1", questionCount: 10, participation: { mode: "ALL" }, sections: [] },
        { id: "p2", name: "Phần 2", questionCount: 15, participation: { mode: "ALL" }, sections: [] },
        { id: "p3", name: "Phần 3", questionCount: 5, participation: { mode: "ALL" }, sections: [] },
      ]),
      parts: [
        { partId: "p2", order: 2, name: "Phần 2", questionCount: 15, questionTypes: [{ questionType: "ESSAY", questionCount: 15 }] },
        { partId: "p1", order: 1, name: "Phần 1", questionCount: 10, questionTypes: [{ questionType: "SINGLE_CHOICE", questionCount: 10 }] },
      ],
    } as unknown as Template;

    const mapped = mapExamTemplate(reordered);
    expect(mapped.parts[0]!.questionTypes).toEqual([{ questionType: "SINGLE_CHOICE", questionCount: 10 }]);
    expect(mapped.parts[1]!.questionTypes).toEqual([{ questionType: "ESSAY", questionCount: 15 }]);
    expect(mapped.parts[2]!.questionTypes).toBeUndefined();
  });
});

describe("mapExamDetail thời lượng (F-4)", () => {
  const detail = (timing: string, durationMinutes: number) =>
    ({
      id: "ex-1",
      code: "E1",
      name: "E1",
      kind: "HSA",
      scope: "FULL",
      status: "DRAFT",
      revision: 1,
      hasUnpublishedChanges: false,
      questionCount: 2,
      hasEnglishOption: false,
      combinationCount: 0,
      timing,
      durationMinutes,
      check: { status: "UNCHECKED", issueCount: 0 },
      versions: [],
      parts: [
        { id: "p1", name: "P1", questionCount: 1, durationMinutes: 100, participation: { mode: "ALL" }, sections: [] },
        { id: "p2", name: "P2", questionCount: 1, durationMinutes: 100, participation: { mode: "ALL" }, sections: [] },
      ],
    }) as unknown as Parameters<typeof mapExamDetail>[0];

  it("thời gian theo phần: tổng các phần, bỏ số đã lưu của mẫu", () => {
    expect(mapExamDetail(detail("PER_PART", 195)).durationMinutes).toBe(200);
  });

  it("thời lượng chung: giữ số của bài", () => {
    expect(mapExamDetail(detail("SHARED", 180)).durationMinutes).toBe(180);
  });
});

describe("mapPart và toApiParts", () => {
  it("điền mặc định cho trường máy chủ bỏ và giữ expertConfirmed chỉ khi có", () => {
    const part = mapPart(
      {
        participation: { mode: "CHOICE", choose: 1 },
        options: [
          { kind: "BRANCH", code: "CA1", expertConfirmed: false },
          { kind: "BRANCH", code: "CA2" },
        ],
        sections: [{ subjectCode: "MATH", blocks: [{ name: "A" }] }],
      },
      0,
    );
    expect(part.mode).toBe("CHOICE");
    expect(part.options[0]!.expertConfirmed).toBe(false);
    expect("expertConfirmed" in part.options[1]!).toBe(false);
    expect(part.sections[0]!.blocks[0]).toMatchObject({ tagCodes: [], matrix: null, answerTypeLocked: false });
    expect(part.sections[0]!.matrix).toBeNull();
  });

  it("khi gửi bỏ null và mode của phần", () => {
    const part = mapPart({ name: "P", participation: { mode: "ALL" }, sections: [{ subjectCode: "MATH", knowledgeScope: { nodeIds: ["node"] }, blocks: [{ name: "A" }] }] }, 0);
    const [sent] = toApiParts([part]) as unknown as Array<Record<string, unknown>>;
    expect(sent).not.toHaveProperty("mode");
    expect(JSON.stringify(sent)).not.toContain("null");
    expect(sent!.participation).toEqual({ mode: "ALL" });
    expect(JSON.stringify(sent)).not.toContain('"match"');
    expect(JSON.stringify(sent)).not.toContain('"taskTypeCode"');
  });
});

describe("mapExamSummary & formatExamChoiceLines (UNI-3368)", () => {
  const fmt = (locale: "vi" | "en"): ExamChoiceFormatters => {
    const known: Record<string, string> =
      locale === "en"
        ? {
            ANH: "English",
            CS: "Computer science",
            ENGLISH: "English",
            ICT: "Applied informatics",
            KH: "Science",
            SCIENCE: "Science",
            TA: "English",
          }
        : {
            ANH: "Tiếng Anh",
            CS: "Khoa học máy tính",
            ENGLISH: "Tiếng Anh",
            ICT: "Tin học ứng dụng",
            KH: "Khoa học",
            SCIENCE: "Khoa học",
            TA: "Tiếng Anh",
          };
    return {
      locale,
      subjectName: (code) =>
        ({
          INFORMATICS: locale === "en" ? "Informatics" : "Tin học",
          ANH: locale === "en" ? "English" : "Tiếng Anh",
          TOAN: locale === "en" ? "Mathematics" : "Toán",
        })[code] ?? code,
      partName: (code) => ({ MATH: locale === "en" ? "Math" : "Toán", LITERATURE: locale === "en" ? "Literature" : "Văn" })[code] ?? code,
      knownOptionName: (code) => known[code] ?? null,
      elective: (options) => (locale === "en" ? `Elective: ${options}` : `Tự chọn: ${options}`),
      partElective: (order, options) => (locale === "en" ? `Part ${order}: ${options}` : `Phần ${order}: ${options}`),
      combinations: (count) => (locale === "en" ? `${count} ${count === 1 ? "combination" : "combinations"}` : `${count} tổ hợp`),
      namedCombinations: (name, combinations) => `${name} (${combinations})`,
      branches: (count) => (locale === "en" ? `${count} ${count === 1 ? "branch" : "branches"}` : `${count} nhánh`),
      subjectChoiceFallback: (count) => (locale === "en" ? `Choose ${count} subjects` : `Chọn ${count} môn`),
    };
  };

  it("mapExamSummary lấy totalDurationMinutes cho PER_PART và giữ 0 khi thiếu thời lượng phần", () => {
    const base = {
      id: "e1",
      code: "HSA-1",
      name: "HSA",
      kind: "HSA",
      scope: "FULL",
      partCodes: [],
      status: "DRAFT",
      revision: 1,
      hasUnpublishedChanges: false,
      questionCount: 150,
      hasEssay: false,
      hasEnglishOption: true,
      combinationCount: 0,
      timing: "PER_PART",
      practiceScoring: "RAW",
      check: { status: "UNCHECKED", issueCount: 0 },
      attemptCount: 0,
      updatedAt: "2026-12-15T00:00:00Z",
      deletable: true,
    } as unknown as Parameters<typeof mapExamSummary>[0];

    const complete = mapExamSummary({
      ...base,
      totalDurationMinutes: 195,
      choiceParts: [
        {
          partId: "p3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", chooseSubjects: 3 },
            { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English" },
          ],
        },
      ],
    });
    expect(complete.durationMinutes).toBe(195);
    expect(complete.choiceParts).toHaveLength(1);
    expect("englishOption" in complete).toBe(false);
    expect("branchCount" in complete).toBe(false);

    const missing = mapExamSummary({ ...base, totalDurationMinutes: undefined, choiceParts: [] });
    expect(missing.durationMinutes).toBe(0);
  });

  it("dựng chữ song ngữ vi/en không lộ mã: HSA, tổ hợp, nhánh, nhiều phần tự chọn, fallback khi thiếu tên", () => {
    const hsaChoiceParts = [
      {
        partId: "p3",
        partOrder: 3,
        options: [
          { kind: "SUBJECT_CHOICE" as const, code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", chooseSubjects: 3, combinationCount: null },
          { kind: "SUBJECT" as const, code: "ANH", nameVi: "Tiếng Anh", nameEn: "English", chooseSubjects: null, combinationCount: null },
        ],
      },
    ];
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: hsaChoiceParts }, fmt("vi"))).toEqual([
      "Tự chọn: Khoa học hoặc Tiếng Anh",
    ]);
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: hsaChoiceParts }, fmt("en"))).toEqual([
      "Elective: Science or English",
    ]);

    const multiParts = [
      {
        partId: "p2",
        partOrder: 2,
        options: [
          { kind: "BRANCH" as const, code: "CS", nameVi: "Khoa học máy tính", nameEn: "Computer science", chooseSubjects: null, combinationCount: null },
          { kind: "BRANCH" as const, code: "ICT", nameVi: "Tin học ứng dụng", nameEn: "Applied informatics", chooseSubjects: null, combinationCount: null },
        ],
      },
      {
        partId: "p3",
        partOrder: 3,
        options: [{ kind: "COMBINATION" as const, code: "SCIENCE", nameVi: "Khoa học", nameEn: "Science", chooseSubjects: null, combinationCount: 4 }],
      },
    ];
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: multiParts }, fmt("vi"))).toEqual([
      "Phần 2: Khoa học máy tính hoặc Tin học ứng dụng",
      "Phần 3: Khoa học (4 tổ hợp)",
    ]);
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: multiParts }, fmt("en"))).toEqual([
      "Part 2: Computer science or Applied informatics",
      "Part 3: Science (4 combinations)",
    ]);

    const unnamedFallback = [
      {
        partId: "p2",
        partOrder: 2,
        options: [
          { kind: "SUBJECT_CHOICE" as const, code: "CUSTOM_GRP", nameVi: null, nameEn: null, chooseSubjects: 3, combinationCount: null },
          { kind: "BRANCH" as const, code: "BR1", nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: null },
          { kind: "BRANCH" as const, code: "BR2", nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: null },
        ],
      },
    ];
    const fallbackVi = formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: unnamedFallback }, fmt("vi"));
    expect(fallbackVi).toEqual(["Tự chọn: Chọn 3 môn hoặc 2 nhánh"]);
    expect(fallbackVi.join(" ")).not.toMatch(/CUSTOM_GRP|BR1|BR2/);

    expect(formatExamChoiceLines({ scope: "PART", partCodes: ["MATH", "LITERATURE"], subjectCode: null, choiceParts: hsaChoiceParts }, fmt("vi"))).toEqual([
      "Toán, Văn",
    ]);
    expect(
      formatExamChoiceLines({ scope: "SUBJECT", partCodes: [], subjectCode: "INFORMATICS", choiceParts: [multiParts[0]!] }, fmt("en")),
    ).toEqual(["Informatics", "Elective: Computer science or Applied informatics"]);
  });

  it("deriveChoicePartsFromParts bỏ qua phần bắt buộc có Tiếng Anh và suy đúng phần codeSource", () => {
    const fixedEnglish = mapPart(
      { id: "p1", order: 1, name: "P1", participation: { mode: "ALL" }, sections: [{ subjectCode: "ANH", blocks: [] }] },
      0,
    );
    const coded = mapPart(
      { id: "p3", order: 3, name: "P3", participation: { mode: "ALL" }, codeSource: { source: "GLOBAL_LIST" }, sections: [] },
      2,
    );
    expect(deriveChoicePartsFromParts([fixedEnglish], 0)).toEqual([]);
    expect(deriveChoicePartsFromParts([fixedEnglish, coded], 4)).toEqual([
      {
        partId: "p3",
        partOrder: 3,
        options: [{ kind: "COMBINATION", code: null, nameVi: null, nameEn: null, chooseSubjects: null, combinationCount: 4 }],
      },
    ]);
  });

  it("red: r1 R1-1 môn khác Tiếng Anh ở chi tiết khớp hoàn toàn danh sách ở cả vi và en", () => {
    const base = {
      id: "e-subj",
      code: "HSA-SUBJ",
      name: "HSA môn tự chọn",
      kind: "HSA",
      scope: "FULL",
      partCodes: [],
      status: "DRAFT",
      revision: 1,
      hasUnpublishedChanges: false,
      questionCount: 100,
      hasEssay: false,
      hasEnglishOption: true,
      combinationCount: 0,
      timing: "PER_PART",
      practiceScoring: "RAW",
      check: { status: "UNCHECKED", issueCount: 0 },
      attemptCount: 0,
      updatedAt: "2026-12-15T00:00:00Z",
    };
    const listItem = mapExamSummary({
      ...base,
      deletable: true,
      totalDurationMinutes: 120,
      choiceParts: [
        {
          partId: "p3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT", code: "TOAN", nameVi: "Toán", nameEn: "Mathematics" },
            { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English" },
          ],
        },
      ],
    } as unknown as Parameters<typeof mapExamSummary>[0]);
    const detailItem = mapExamDetail({
      ...base,
      yearsConfirmed: true,
      versions: [],
      parts: [
        {
          id: "p3",
          order: 3,
          name: "Phần 3",
          durationMinutes: 60,
          questionCount: 50,
          participation: { mode: "CHOICE", choose: 1 },
          sections: [],
          options: [
            { id: "o1", kind: "SUBJECT", code: "TOAN", name: "Toán học", sections: [], blocks: [] },
            { id: "o2", kind: "SUBJECT", code: "ANH", name: "Tiếng Anh", sections: [], blocks: [] },
          ],
        },
      ],
    } as unknown as Parameters<typeof mapExamDetail>[0]);

    for (const locale of ["vi", "en"] as const) {
      const fromList = formatExamChoiceLines(listItem, fmt(locale));
      const fromDetail = formatExamChoiceLines(detailItem, fmt(locale));
      expect(fromDetail).toEqual(fromList);
    }
    expect(formatExamChoiceLines(detailItem, fmt("vi"))).toEqual(["Tự chọn: Toán hoặc Tiếng Anh"]);
    expect(formatExamChoiceLines(detailItem, fmt("en"))).toEqual(["Elective: Mathematics or English"]);
  });

  it("red: r1 R1-1 tên tuỳ chỉnh trên mã chuẩn SCIENCE/CS/ICT giữ nguyên giữa danh sách và chi tiết", () => {
    const base = {
      id: "e-custom",
      code: "HSA-CUSTOM",
      name: "HSA tên tuỳ chỉnh",
      kind: "HSA",
      scope: "FULL",
      partCodes: [],
      status: "DRAFT",
      revision: 1,
      hasUnpublishedChanges: false,
      questionCount: 100,
      hasEssay: false,
      hasEnglishOption: true,
      combinationCount: 0,
      timing: "PER_PART",
      practiceScoring: "RAW",
      check: { status: "UNCHECKED", issueCount: 0 },
      attemptCount: 0,
      updatedAt: "2026-12-15T00:00:00Z",
    };
    const listItem = mapExamSummary({
      ...base,
      deletable: true,
      totalDurationMinutes: 120,
      choiceParts: [
        {
          partId: "p2",
          partOrder: 2,
          options: [
            { kind: "BRANCH", code: "CS", nameVi: "Khoa học máy tính nâng cao" },
            { kind: "BRANCH", code: "ICT", nameVi: "Tin học ứng dụng chuyên sâu" },
          ],
        },
        {
          partId: "p3",
          partOrder: 3,
          options: [
            { kind: "SUBJECT_CHOICE", code: "SCIENCE", nameVi: "Khoa học tự nhiên nâng cao", chooseSubjects: 3 },
            { kind: "SUBJECT", code: "ANH", nameVi: "Tiếng Anh", nameEn: "English" },
          ],
        },
      ],
    } as unknown as Parameters<typeof mapExamSummary>[0]);
    const detailItem = mapExamDetail({
      ...base,
      yearsConfirmed: true,
      versions: [],
      parts: [
        {
          id: "p2",
          order: 2,
          name: "Phần 2",
          durationMinutes: 60,
          questionCount: 50,
          participation: { mode: "CHOICE", choose: 1 },
          sections: [],
          options: [
            { id: "o1", kind: "BRANCH", code: "CS", name: "Khoa học máy tính nâng cao", sections: [], blocks: [] },
            { id: "o2", kind: "BRANCH", code: "ICT", name: "Tin học ứng dụng chuyên sâu", sections: [], blocks: [] },
          ],
        },
        {
          id: "p3",
          order: 3,
          name: "Phần 3",
          durationMinutes: 60,
          questionCount: 50,
          participation: { mode: "CHOICE", choose: 1 },
          sections: [],
          options: [
            { id: "o3", kind: "SUBJECT_CHOICE", code: "SCIENCE", name: "Khoa học tự nhiên nâng cao", chooseSubjects: 3, sections: [], blocks: [] },
            { id: "o4", kind: "SUBJECT", code: "ANH", name: "Tiếng Anh", sections: [], blocks: [] },
          ],
        },
      ],
    } as unknown as Parameters<typeof mapExamDetail>[0]);

    for (const locale of ["vi", "en"] as const) {
      const fromList = formatExamChoiceLines(listItem, fmt(locale));
      const fromDetail = formatExamChoiceLines(detailItem, fmt(locale));
      expect(fromDetail).toEqual(fromList);
    }
    expect(formatExamChoiceLines(detailItem, fmt("vi"))).toEqual([
      "Phần 2: Khoa học máy tính nâng cao hoặc Tin học ứng dụng chuyên sâu",
      "Phần 3: Khoa học tự nhiên nâng cao hoặc Tiếng Anh",
    ]);
    expect(formatExamChoiceLines(detailItem, fmt("en"))).toEqual([
      "Part 2: Khoa học máy tính nâng cao or Tin học ứng dụng chuyên sâu",
      "Part 3: Khoa học tự nhiên nâng cao or English",
    ]);
  });

  it("countCombinationsByPart & deriveChoicePartsFromParts tính số tổ hợp theo từng nhánh và bỏ qua nhánh 0 tổ hợp (R1-2)", () => {
    const p2 = mapPart(
      { id: "p2", order: 2, name: "P2", participation: { mode: "ALL" }, codeSource: { source: "GLOBAL_LIST", branch: "SCIENCE" }, sections: [] },
      1,
    );
    const p3 = mapPart(
      { id: "p3", order: 3, name: "P3", participation: { mode: "ALL" }, codeSource: { source: "GLOBAL_LIST", branch: "ENGLISH" }, sections: [] },
      2,
    );
    const combo = (partId: string, code: string) => ({
      partId,
      code,
      examCode: code,
      subjectCodes: ["PHYSICS", "CHEMISTRY"],
      missingSubjects: [],
      nameVi: null,
      nameEn: null,
    });
    const perBranchCounts = countCombinationsByPart([
      combo("p2", "QD01"),
      combo("p2", "QD02"),
      combo("p2", "QD02"),
      combo("p2", "QD03"),
      combo("p2", "QD04"),
      combo("p3", "QD05"),
    ]);
    const both = deriveChoicePartsFromParts([p2, p3], 5, perBranchCounts);
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: both }, fmt("vi"))).toEqual([
      "Phần 2: Khoa học (4 tổ hợp)",
      "Phần 3: Tiếng Anh (1 tổ hợp)",
    ]);
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: both }, fmt("en"))).toEqual([
      "Part 2: Science (4 combinations)",
      "Part 3: English (1 combination)",
    ]);

    const oneZeroCounts = countCombinationsByPart([combo("p2", "QD01"), combo("p2", "QD02"), combo("p2", "QD03"), combo("p2", "QD04")]);
    const oneBranch = deriveChoicePartsFromParts([p2, p3], 4, oneZeroCounts);
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: oneBranch }, fmt("vi"))).toEqual([
      "Tự chọn: Khoa học (4 tổ hợp)",
    ]);
    expect(formatExamChoiceLines({ scope: "FULL", partCodes: [], subjectCode: null, choiceParts: oneBranch }, fmt("en"))).toEqual([
      "Elective: Science (4 combinations)",
    ]);

    const none = deriveChoicePartsFromParts([p2, p3], 4, countCombinationsByPart([]));
    expect(none).toEqual([]);
  });
});
