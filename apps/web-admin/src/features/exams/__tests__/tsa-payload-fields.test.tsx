import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { getExamKindRules } from "../api";
import { mapExamTemplate } from "../api-mapping";
import { useExamKindRules } from "../queries";
import { EXAM_KINDS_PATH, examKindsWire, TSA_STRUCTURE_RULES } from "./fake-exams-server";
import { boot, openStructure, putCalls, qdaParts, type Wire } from "./subject-form-harness";
import {
  bootTsa,
  diffTsaWire,
  openTsaMatrixAndSaveUnchanged,
  patchTsaReference,
  tsaTemplateWire,
  type TsaTemplateCode,
} from "./tsa-payload-harness";
import legacySections from "./fixtures/tsa-legacy-sections.json";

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

/**
 * Bài đủ ba phần lưu theo cách thiết lập cũ (trước uniworkos 1764): Toán theo vị trí, Toán dòng theo tỷ lệ, Đọc hiểu có
 * điều kiện vị trí câu con và MAPID gắn dòng, Vật lí chùm trong khoảng và bảng chuyên đề; Hóa giữ ma trận hiện hành để lưu từ Hóa. Đủ 14 trường B1.
 */
function compositeAllB1Parts(): Wire[] {
  const fullParts = tsaTemplateWire("TSA_FULL").structure.parts as unknown as Wire[];
  const legacy = structuredClone(legacySections) as unknown as Record<"positionMath" | "percentMath" | "rangeScienceLy" | "legacyReading", Wire>;
  legacy.percentMath.id = "custom-toan-b1";
  fullParts[0]!.sections = [legacy.positionMath, legacy.percentMath];
  fullParts[1]!.sections = [legacy.legacyReading];
  const sciences = fullParts[2]!.sections as Wire[];
  sciences[0] = legacy.rangeScienceLy;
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
    "$templateCode ($subjectCode): mở đúng form MT như Toán HSA, không mặc định MAPID, không dirty và thân PUT giống hệt bản nạp",
    async ({ templateCode, subjectCode }) => {
      const result = await openTsaMatrixAndSaveUnchanged({ templateCode, subjectCode });
      expect(diffTsaWire(result.loadedParts, result.sentParts)).toEqual([]);
    },
    30_000,
  );

  it("bản lưu theo cách cũ có đủ 14 trường B1: lưu từ Hóa giữ nguyên từng trường của các môn cũ (kể cả Đọc hiểu cũ), và đỏ khi bỏ bất kỳ trường nào", async () => {
    const parts = compositeAllB1Parts();
    const { loadedParts, sentParts } = await openTsaMatrixAndSaveUnchanged({
      templateCode: "TSA_FULL",
      parts,
      subjectCode: "HOA",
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

  it.each([
    ["Toán theo vị trí", 0, 0, "KIND_LAYOUT"],
    ["Toán dòng theo tỷ lệ %", 0, 1, "KIND_LAYOUT"],
    ["Đọc hiểu cũ (childConditions)", 1, 0, "POSITION_CONDITION"],
    ["Vật lí cũ (topicMatrix + chùm trong khoảng)", 2, 0, "KIND_LAYOUT"],
  ] as const)(
    "bài nháp TSA cũ (%s) mở trực tiếp được trên bước 2 (màn đầy đủ) và lưu lại không mất dữ liệu",
    async (_label, partIdx, sectionIdx, expectedReason) => {
      const user = userEvent.setup({ delay: null });
      const parts = compositeAllB1Parts();
      const targetSection = (parts[partIdx]!.sections as Wire[])[sectionIdx]!;
      const sectionId = targetSection.id as string;
      const hoaSectionId = ((parts[2]!.sections as Wire[])[1]!).id as string;
      const { server, wireParts } = bootTsa({ templateCode: "TSA_FULL", parts });

      const view = openStructure(`?section=${sectionId}`);
      const notice = await screen.findByTestId("full-form-notice");
      expect(notice).toHaveAttribute("data-reason", expectedReason);
      expect(screen.queryByText("Có thay đổi chưa lưu")).toBeNull();
      expect(screen.queryByText(/content\.questionType\./)).toBeNull();

      // Chuyển sang Hóa để tạo thay đổi nhỏ có thể hoàn nguyên rồi bấm Lưu nháp, xác nhận các môn cũ đã mở vẫn giữ đủ 14 trường B1.
      await user.click(screen.getByRole("button", { name: /Hóa học/ }));
      const nameField = await screen.findByRole("textbox", { name: "Tên hiển thị dòng 1" });
      await user.type(nameField, "X");
      await user.click(screen.getByRole("button", { name: "Lưu nháp và thoát" }));
      await waitFor(() => expect(putCalls(server)).toHaveLength(1));
      const sentParts = structuredClone((putCalls(server)[0]!.body as { parts: Wire[] }).parts);
      const hoaBlocks = (sentParts.flatMap((part) => (part.sections as Wire[]) ?? []).find((s) => s.id === hoaSectionId)?.blocks as Wire[]) ?? [];
      expect(hoaBlocks[0]!.name).toMatch(/X$/);
      hoaBlocks[0]!.name = (hoaBlocks[0]!.name as string).slice(0, -1);
      expect(diffTsaWire(wireParts, sentParts)).toEqual([]);
      view.unmount();
    },
    30_000,
  );

  it("chiều mẫu mapExamTemplate giữ nguyên các trường B1 của mẫu TSA và của bản lưu theo cách cũ", () => {
    const full = mapExamTemplate(tsaTemplateWire("TSA_FULL"));
    // UNI-3060: Toán của mẫu là bốn dạng câu theo ma trận MAPID, không còn vị trí.
    const templateMath = full.parts[0]!.sections![0]!;
    expect(templateMath.layoutMode).toBeUndefined();
    expect(templateMath.blocks?.map((block) => [block.questionType, block.questionCount, block.positionRow ?? false])).toEqual([
      ["SINGLE_CHOICE", 20, false],
      ["SHORT_ANSWER", 11, false],
      ["TRUE_FALSE", 7, false],
      ["MATCHING", 2, false],
    ]);

    const legacyFull = mapExamTemplate({ ...tsaTemplateWire("TSA_FULL"), structure: { ...tsaTemplateWire("TSA_FULL").structure, parts: compositeAllB1Parts() as never } });
    const mathSection = legacyFull.parts[0]!.sections![0]!;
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

    const wireFull = tsaTemplateWire("TSA_FULL");
    for (const part of wireFull.structure.parts ?? []) {
      for (const section of part.sections ?? []) {
        expect(section.mapidMode).toBeUndefined();
        expect(section.mapidRules).toBeUndefined();
      }
    }

    const templateReading = full.parts[1]!.sections![0]!;
    expect(templateReading.blocks?.[0]).toMatchObject({
      questionType: "QUESTION_SET",
      questionCount: 20,
      setCount: 2,
      setSize: 10,
    });
    expect(templateReading.blocks?.[0]?.childConditions).toBeUndefined();
    expect(templateReading.matrix?.byGrade).toEqual([]);
    expect(templateReading.matrix?.byDifficulty).toEqual([
      { code: "NB", value: 4 },
      { code: "TH", value: 8 },
      { code: "VD", value: 8 },
    ]);

    const legacyReading = legacyFull.parts[1]!.sections![0]!;
    expect(legacyReading.blocks?.[0]?.childConditions?.[0]).toMatchObject({
      from: 1,
      to: 1,
      answerType: "SINGLE_CHOICE",
      itemShape: { optionsIn: [4] },
      difficultyCode: "TH",
      label: "Ý chính, chủ đề của bài/đoạn",
    });
    expect(legacyReading.blocks?.[0]?.childConditions?.[2]).toMatchObject({
      from: 3,
      to: 3,
      answerType: "TRUE_FALSE",
      itemShape: { statementsIn: [3, 4] },
      difficultyCode: "TH",
    });

    const templateLy = full.parts[2]!.sections![0]!;
    expect(templateLy.topicMatrix).toBeUndefined();
    expect(templateLy.blocks?.map((block) => [block.setCount, block.setSize, block.setCountRange ?? null, block.setSizeRange ?? null])).toEqual([
      [2, 5, null, null],
      [1, 4, null, null],
    ]);

    const lySection = legacyFull.parts[2]!.sections![0]!;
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

    const customSection = legacyFull.parts[0]!.sections![1]!;
    expect(customSection.layoutMode).toBe("CUSTOM");
    expect(customSection.blocks?.map((block) => block.questionPercent)).toEqual([50, 27.5, 17.5, 5]);
  });

  it("GET /exam-kinds trả structureRules của TSA; useExamKindRules chỉ gọi cho TSA và không gọi thừa cho các kỳ khác", async () => {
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
    await waitFor(() => expect(screen.getByTestId("kind-rules")).toHaveTextContent("SINGLE_CHOICE"));
    expect(server.calls("GET", EXAM_KINDS_PATH)).toHaveLength(callsBeforeOther + 1);
  });
});
