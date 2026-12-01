import { screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { getExamKindRules } from "../api";
import { mapExamTemplate } from "../api-mapping";
import { useExamKindRules } from "../queries";
import { EXAM_KINDS_PATH, examKindsWire, TSA_STRUCTURE_RULES } from "./fake-exams-server";
import { boot, openStructure, qdaParts, type Wire } from "./subject-form-harness";
import {
  diffTsaWire,
  openTsaRowsAndSaveUnchanged,
  patchTsaReference,
  tsaTemplateWire,
  type TsaTemplateCode,
} from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") =>
    patchTsaReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

beforeEach(() => {
  routerMock.push.mockReset();
});

function compositeAllB1Parts(): Wire[] {
  const fullParts = tsaTemplateWire("TSA_FULL").structure.parts as unknown as Wire[];
  const customMathSection = structuredClone(
    (tsaTemplateWire("TSA_SUBJECT_TOAN").structure.parts![0]! as unknown as { sections: Wire[] }).sections[0]!,
  );
  customMathSection.id = "custom-toan-b1";
  (fullParts[0]!.sections as Wire[]).push(customMathSection);
  const fullMath = fullParts[0]!;
  fullMath.questionCount = 80;
  fullMath.questionCountOnPaper = 80;
  fullMath.questionCountRequired = 80;
  return fullParts;
}

function stripOneB1Field(parts: Wire[], field: string): Wire[] {
  const cloned = structuredClone(parts);
  const p0 = cloned[0]!;
  const p0Sections = p0.sections as Wire[];
  const mathPosSection = p0Sections[0]!;
  const mathCustomSection = p0Sections[1]!;
  const mathPosBlocks = mathPosSection.blocks as Wire[];
  const mathCustomBlocks = mathCustomSection.blocks as Wire[];
  const readingSection = (cloned[1]!.sections as Wire[])[0]!;
  const readingBlock = (readingSection.blocks as Wire[])[0]!;
  const scienceLySection = (cloned[2]!.sections as Wire[])[0]!;
  const scienceLyBlock = (scienceLySection.blocks as Wire[])[0]!;

  switch (field) {
    case "positionRow":
      delete mathPosBlocks[0]!.positionRow;
      break;
    case "topicLabel":
      delete mathPosBlocks[0]!.topicLabel;
      break;
    case "questionPercent":
      delete mathCustomBlocks[0]!.questionPercent;
      break;
    case "setCountRange":
      delete scienceLyBlock.setCountRange;
      break;
    case "setSizeRange":
      delete scienceLyBlock.setSizeRange;
      break;
    case "childConditions.difficultyCode":
      delete (readingBlock.childConditions as Wire[])[0]!.difficultyCode;
      break;
    case "childConditions.label":
      delete (readingBlock.childConditions as Wire[])[0]!.label;
      break;
    case "itemShape.statementsIn":
      delete (mathPosBlocks[4]!.itemShape as Wire).statementsIn;
      break;
    case "itemShape.optionsIn":
      delete (mathPosBlocks[0]!.itemShape as Wire).optionsIn;
      break;
    case "answerQuotas.operator":
      delete ((scienceLySection.answerQuotas as Wire).items as Wire[])[0]!.operator;
      break;
    case "answerQuotas.answerFormats":
      delete ((scienceLySection.answerQuotas as Wire).items as Wire[])[0]!.answerFormats;
      break;
    case "layoutMode":
      delete mathPosSection.layoutMode;
      break;
    case "topicMatrix":
      delete scienceLySection.topicMatrix;
      break;
    case "mapidRules.unresolved":
      delete (mathPosSection.mapidRules as Wire[])[0]!.unresolved;
      break;
    default:
      throw new Error(`Trường B1 không xác định: ${field}`);
  }
  return cloned;
}

describe("TSA AC-5 / TSA AC 47: giữ nguyên toàn bộ trường B1 qua tải và lưu", () => {
  const TEMPLATE_CASES: ReadonlyArray<{ templateCode: TsaTemplateCode; subjectCode: string }> = [
    { templateCode: "TSA_FULL", subjectCode: "TOAN" },
    { templateCode: "TSA_FULL", subjectCode: "VAN" },
    { templateCode: "TSA_FULL", subjectCode: "LY" },
    { templateCode: "TSA_FULL", subjectCode: "HOA" },
    { templateCode: "TSA_FULL", subjectCode: "SINH" },
    { templateCode: "TSA_PART_MATH", subjectCode: "TOAN" },
    { templateCode: "TSA_PART_READING", subjectCode: "VAN" },
    { templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" },
    { templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA" },
    { templateCode: "TSA_PART_SCIENCE", subjectCode: "SINH" },
    { templateCode: "TSA_SUBJECT_TOAN", subjectCode: "TOAN" },
    { templateCode: "TSA_SUBJECT_VAN", subjectCode: "VAN" },
    { templateCode: "TSA_SUBJECT_LY", subjectCode: "LY" },
    { templateCode: "TSA_SUBJECT_HOA", subjectCode: "HOA" },
    { templateCode: "TSA_SUBJECT_SINH", subjectCode: "SINH" },
  ];

  it.each(TEMPLATE_CASES)(
    "$templateCode ($subjectCode): mở đúng form DS, không dirty và thân PUT giống hệt bản nạp",
    async ({ templateCode, subjectCode }) => {
      const result = await openTsaRowsAndSaveUnchanged({ templateCode, subjectCode });
      expect(diffTsaWire(result.loadedParts, result.sentParts)).toEqual([]);
    },
    30_000,
  );

  it("cấu trúc tổng hợp có đủ 14 trường B1: lưu không sửa giữ nguyên từng trường, và đỏ khi bỏ bất kỳ trường nào", async () => {
    const parts = compositeAllB1Parts();
    const { loadedParts, sentParts } = await openTsaRowsAndSaveUnchanged({
      templateCode: "TSA_FULL",
      parts,
      subjectCode: "TOAN",
    });

    expect(diffTsaWire(loadedParts, sentParts)).toEqual([]);

    const b1Fields = [
      "positionRow",
      "topicLabel",
      "questionPercent",
      "setCountRange",
      "setSizeRange",
      "childConditions.difficultyCode",
      "childConditions.label",
      "itemShape.statementsIn",
      "itemShape.optionsIn",
      "answerQuotas.operator",
      "answerQuotas.answerFormats",
      "layoutMode",
      "topicMatrix",
      "mapidRules.unresolved",
    ] as const;

    for (const field of b1Fields) {
      const dropped = stripOneB1Field(sentParts, field);
      expect(diffTsaWire(loadedParts, dropped).length, `Phải báo khác biệt khi thiếu trường ${field}`).toBeGreaterThan(0);
    }
  }, 30_000);

  it("chiều mẫu mapExamTemplate giữ nguyên toàn bộ các trường B1 của mẫu TSA", () => {
    const full = mapExamTemplate(tsaTemplateWire("TSA_FULL"));
    const mathSection = full.parts[0]!.sections![0]!;
    expect(mathSection.layoutMode).toBe("POSITION");
    expect(mathSection.blocks?.[0]).toMatchObject({
      positionRow: true,
      topicLabel: "Mệnh đề – Tập hợp",
      itemShape: { optionsIn: [4] },
    });
    expect(mathSection.blocks?.[4]).toMatchObject({
      positionRow: true,
      topicLabel: "Hình Oxy",
      itemShape: { statementsIn: [3, 4] },
    });

    const readingSection = full.parts[1]!.sections![0]!;
    expect(readingSection.blocks?.[0]?.childConditions?.[0]).toMatchObject({
      from: 1,
      to: 1,
      answerType: "SINGLE_CHOICE",
      itemShape: { optionsIn: [4] },
      difficultyCode: "TH",
      label: "Ý chính, chủ đề của bài/đoạn",
    });
    expect(readingSection.blocks?.[0]?.childConditions?.[2]).toMatchObject({
      from: 3,
      to: 3,
      answerType: "TRUE_FALSE",
      itemShape: { statementsIn: [3, 4] },
      difficultyCode: "TH",
    });

    const lySection = full.parts[2]!.sections![0]!;
    expect(lySection.blocks?.[0]).toMatchObject({
      setCountRange: { min: 3, max: 3 },
      setSizeRange: { min: 4, max: 5 },
    });
    expect(lySection.answerQuotas).toEqual({
      unit: "COUNT",
      items: [
        {
          answerType: "SHORT_ANSWER",
          value: 1,
          operator: "AT_LEAST",
          answerFormats: ["INTEGER", "DECIMAL", "FRACTION"],
        },
      ],
    });
    expect(lySection.topicMatrix?.length).toBe(11);
    expect(lySection.topicMatrix?.[0]).toMatchObject({
      gradeCode: "G10",
      unresolved: [{ code: "LY10-3994", name: "Động học (chuyển động thẳng, ném)" }],
      cells: [
        { difficultyCode: "NB", count: 1 },
        { difficultyCode: "TH", count: 1 },
      ],
      enforcement: "REQUIRED",
    });

    const subjectToan = mapExamTemplate(tsaTemplateWire("TSA_SUBJECT_TOAN"));
    const customSection = subjectToan.parts[0]!.sections![0]!;
    expect(customSection.layoutMode).toBe("CUSTOM");
    expect(customSection.blocks?.map((block) => block.questionPercent)).toEqual([50, 27.5, 17.5, 5]);
  });

  it("GET /exam-kinds trả structureRules của TSA (chỉ TSA có); hook useExamKindRules chỉ gọi ở TSA và không gọi ở kỳ khác", async () => {
    const { server } = boot({ kind: "QDA", parts: qdaParts() });
    server.on("GET", EXAM_KINDS_PATH, { status: 200, body: examKindsWire() });

    const rules = await getExamKindRules();
    expect(Object.keys(rules)).toEqual(["TSA"]);
    expect(rules.TSA).toEqual(TSA_STRUCTURE_RULES);

    function KindRulesProbe({ kind }: { kind: string }) {
      const query = useExamKindRules(kind);
      return <output data-testid="kind-rules">{JSON.stringify(query.data ?? null)}</output>;
    }

    const callsBeforeOther = server.calls("GET", EXAM_KINDS_PATH).length;
    const otherView = renderWithProviders(<KindRulesProbe kind="QDA" />);
    expect(screen.getByTestId("kind-rules")).toHaveTextContent("null");
    expect(server.calls("GET", EXAM_KINDS_PATH)).toHaveLength(callsBeforeOther);
    otherView.unmount();

    const structureView = openStructure("?section=sec-van");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    expect(server.calls("GET", EXAM_KINDS_PATH)).toHaveLength(callsBeforeOther);
    structureView.unmount();

    renderWithProviders(<KindRulesProbe kind="TSA" />);
    await waitFor(() => expect(server.calls("GET", EXAM_KINDS_PATH)).toHaveLength(callsBeforeOther + 1));
    await waitFor(() =>
      expect(JSON.parse(screen.getByTestId("kind-rules").textContent ?? "null")).toEqual(TSA_STRUCTURE_RULES),
    );
  });
});
