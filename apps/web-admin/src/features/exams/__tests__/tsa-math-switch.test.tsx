import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { toApiParts } from "../api-mapping";
import type { ExamSection, MapidRule } from "../types";
import { FakeServer } from "./fake-exams-server";
import { part as buildPart } from "./subject-form-builders";
import { openStructure, putCalls, sectionsOf, TEMPLATES, type Wire } from "./subject-form-harness";
import { blockingOf, mathReference, mathSection, openRow, renderMath, rowElements, totalsOf } from "./tsa-math-harness";
import { bootTsa, tsaTemplateWire, tsaWireTemplates } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const getContentReference = async () => mathReference();
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const SUBJECT_RULE: MapidRule = {
  id: "rule-subj-2d4",
  type: "PRESENT",
  groupId: null,
  nodeIds: ["kn-2D3"],
};

function positionWithoutMatching(): ExamSection {
  const base = mathSection("TSA_PART_MATH");
  const removedIds = new Set([base.blocks[25]!.id, base.blocks[37]!.id]);
  return {
    ...base,
    blocks: base.blocks.filter((block) => !removedIds.has(block.id)),
    mapidRules: [SUBJECT_RULE, ...(base.mapidRules ?? []).filter((rule) => !rule.groupId || !removedIds.has(rule.groupId))],
  };
}

describe("T13 AC-2 (TSA AC 77): chuyển cách thiết lập, quy tắc MAPID và dạng 0 câu", () => {
  it("hộp xác nhận liệt kê quy tắc của dòng 22; Hủy giữ 38 dòng; Đồng ý còn 3 dòng 20/11/7, giữ quy tắc môn, không còn quy tắc trỏ dòng cũ", async () => {
    const user = userEvent.setup();
    const initial = positionWithoutMatching();
    const view = renderMath(initial);

    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("38 dòng vị trí và điều kiện của chúng sẽ được thay bằng 3 dòng theo dạng trả lời");
    const rulesList = within(dialog).getByTestId("layout-switch-rules");
    expect(rulesList).toHaveTextContent(/Vị trí 22/);
    expect(rulesList).toHaveTextContent(/2D1/);

    await user.click(within(dialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(rowElements()).toHaveLength(38);
    expect(view.section()).toBe(initial);

    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));

    await waitFor(() => expect(rowElements()).toHaveLength(3));
    const after = view.section();
    expect(after.blocks.map((block) => [block.questionType, block.questionCount])).toEqual([
      ["SINGLE_CHOICE", 20],
      ["SHORT_ANSWER", 11],
      ["TRUE_FALSE", 7],
    ]);
    expect(after.mapidRules).toEqual([SUBJECT_RULE]);
    expect(after.mapidRules!.some((rule) => rule.groupId != null)).toBe(false);
  });

  it("lưu toàn màn sau chuyển cách: thân PUT còn 3 dòng, giữ quy tắc môn và không có quy tắc trỏ dòng cũ", async () => {
    const user = userEvent.setup();
    const section = positionWithoutMatching();
    const apiParts = toApiParts([
      buildPart("p-math", [{ ...section, questionCount: 38 }], { name: "Tư duy Toán học", maxPoints: 40 }),
    ]) as unknown as Wire[];
    const partTarget = apiParts[0]!;

    const { server } = bootTsa({ templateCode: "TSA_PART_MATH", parts: [partTarget] });
    openStructure(`?section=${section.id}`);

    expect(await screen.findByRole("radio", { name: "Theo vị trí của mẫu" })).toBeChecked();
    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));
    await waitFor(() => expect(rowElements()).toHaveLength(3));

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));

    const sentSection = sectionsOf(putCalls(server)[0]!.body)[section.id]!;
    const sentBlocks = sentSection.blocks as Array<{ id: string; questionType: string; questionCount: number }>;
    const sentRules = sentSection.mapidRules as Array<{ id: string; groupId?: string | null }>;
    const sentBlockIds = new Set(sentBlocks.map((block) => block.id));
    expect(sentBlocks.map((block) => [block.questionType, block.questionCount])).toEqual([
      ["SINGLE_CHOICE", 20],
      ["SHORT_ANSWER", 11],
      ["TRUE_FALSE", 7],
    ]);
    expect(sentRules.map((rule) => rule.id)).toEqual([SUBJECT_RULE.id]);
    expect(sentRules.every((rule) => rule.groupId == null || sentBlockIds.has(rule.groupId))).toBe(true);
  });

  describe("chuyển ngược Tùy chỉnh → Theo vị trí qua fetchPositionSource", () => {
    function customSectionWithRules(): ExamSection {
      const custom = mathSection("TSA_SUBJECT_TOAN");
      const firstRowId = custom.blocks[0]!.id;
      return {
        ...custom,
        mapidRules: [
          SUBJECT_RULE,
          { id: "rule-custom-row", type: "SOURCE", groupId: firstRowId, nodeIds: ["kn-0D1"] },
        ],
      };
    }

    it("đang tải hiện trạng thái và khóa radio; xong thì hộp xác nhận liệt kê dòng và quy tắc mất; Hủy giữ nguyên, Đồng ý nạp 40 dòng mới", async () => {
      const user = userEvent.setup();
      const server = new FakeServer().on("GET", TEMPLATES, { status: 200, body: tsaWireTemplates() }).install();
      server.hold("GET", TEMPLATES);

      const initial = customSectionWithRules();
      const templateRowIds = new Set(mathSection("TSA_PART_MATH").blocks.map((block) => block.id));
      const view = renderMath(initial);

      await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
      const mathHeader = within(document.querySelector<HTMLElement>("[data-math-header]")!);
      expect(await mathHeader.findByText("Đang tải các dòng vị trí của mẫu…")).toHaveAttribute("role", "status");
      expect(screen.getByRole("radio", { name: "Theo vị trí của mẫu" })).toBeDisabled();
      expect(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" })).toBeDisabled();

      server.release("GET", TEMPLATES);
      const dialog = await screen.findByRole("dialog");
      expect(within(dialog).getByTestId("layout-switch-rows")).toHaveTextContent(initial.blocks[0]!.name);
      expect(within(dialog).getByTestId("layout-switch-rules")).toHaveTextContent(/Mệnh đề/);

      await user.click(within(dialog).getByRole("button", { name: "Hủy" }));
      await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
      expect(view.section()).toBe(initial);

      await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
      await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));

      await waitFor(() => expect(rowElements()).toHaveLength(40));
      const next = view.section();
      expect(next.layoutMode).toBe("POSITION");
      expect(next.matrix).toBeNull();
      expect(next.questionCount).toBe(40);
      expect(next.blocks.every((block) => !templateRowIds.has(block.id))).toBe(true);
      expect(next.mapidRules!.some((rule) => rule.id === SUBJECT_RULE.id)).toBe(true);
      expect(next.mapidRules!.some((rule) => rule.id === "rule-custom-row")).toBe(false);
      expect(totalsOf("types")).toEqual([20, 11, 7, 2]);
    });

    it("lỗi tải từ máy chủ báo lỗi và giữ nguyên cách Tùy chỉnh", async () => {
      const user = userEvent.setup();
      new FakeServer().on("GET", TEMPLATES, { status: 500, body: { code: "ERR", message: "boom" } }).install();
      const initial = customSectionWithRules();
      const view = renderMath(initial);

      await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
      expect(await screen.findByRole("alert")).toHaveTextContent("Không tải được các dòng vị trí của mẫu. Thử lại sau.");
      expect(view.section()).toBe(initial);
      expect(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" })).toBeChecked();
    });

    it("không có mẫu TSA vị trí trả null báo không có mẫu và giữ nguyên bản đang soạn", async () => {
      const user = userEvent.setup();
      new FakeServer().on("GET", TEMPLATES, { status: 200, body: [tsaTemplateWire("TSA_SUBJECT_TOAN")] }).install();
      const initial = customSectionWithRules();
      const view = renderMath(initial);

      await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
      expect(await screen.findByRole("alert")).toHaveTextContent("Không có mẫu TSA nào có các dòng vị trí của Toán.");
      expect(view.section()).toBe(initial);
      expect(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" })).toBeChecked();
    });
  });

  it("ROW_FORM_MIXED: trộn dòng tỷ lệ và dòng số chặn lưu và báo ngay trong RowPanel", async () => {
    const user = userEvent.setup();
    const base = mathSection("TSA_SUBJECT_TOAN");
    const mixed: ExamSection = {
      ...base,
      questionCount: 10,
      blocks: [
        { ...base.blocks[0]!, id: "mix-a", name: "Một lựa chọn", questionType: "SINGLE_CHOICE", questionCount: null, questionPercent: 60 },
        { id: "mix-b", name: "Điền đáp án", questionType: "SHORT_ANSWER", questionCount: 4, setCount: null, setSize: null, requiredPointsPerQuestion: 1, knowledgeScope: null, tagCodes: [], matrix: null, childAnswerType: null, templateGroupCode: null, answerTypeLocked: false },
      ],
    };

    expect(blockingOf(mixed)).toEqual([
      expect.objectContaining({ code: "ROW_FORM_MIXED", sectionId: mixed.id, blockId: "mix-b", field: "questionPercent" }),
      expect.objectContaining({ code: "PERCENT_TOTAL_INVALID", sectionId: mixed.id, blockId: null, field: "blocks.questionPercent" }),
    ]);

    const view = renderMath(mixed);
    await user.click(openRow("mix-b"));
    const panel = within(document.querySelector<HTMLElement>('[data-form-row-editor="mix-b"] [data-math-row-panel]')!);
    expect(panel.getByRole("alert")).toHaveTextContent("Các dòng của môn phải cùng đơn vị Tỷ lệ %. Nhập tỷ lệ cho dòng này.");

    const input = panel.getByRole("textbox", { name: "Tỷ lệ % của mục tiêu môn" });
    await user.type(input, "40");
    await waitFor(() => expect(blockingOf(view.section())).toEqual([]));
  });

  it("R1-3 Tùy chỉnh → Theo vị trí: Hủy giữ rawInputs dòng cũ; Chuyển cách dọn mục dòng cũ, giữ MATRIX_UNIT và mở khóa Lưu", async () => {
    const user = userEvent.setup();
    new FakeServer().on("GET", TEMPLATES, { status: 200, body: tsaWireTemplates() }).install();
    const custom = mathSection("TSA_SUBJECT_TOAN");
    const firstRowId = custom.blocks[0]!.id;
    const view = renderMath(custom);

    await user.click(openRow(firstRowId));
    const percentInput = within(
      document.querySelector<HTMLElement>(`[data-form-row-editor="${firstRowId}"] [data-math-row-panel]`)!,
    ).getByRole("textbox", { name: "Tỷ lệ % của mục tiêu môn" });
    await user.clear(percentInput);
    await user.type(percentInput, "37,55");
    view.rawInputs.set({ sectionId: custom.id, blockId: null, field: "matrixUnit", text: "", code: "MATRIX_UNIT" });
    expect(blockingOf(view.section(), view.rawInputs)).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ code: "PERCENT_INPUT:decimals", blockId: firstRowId, field: "questionPercent" }),
        expect.objectContaining({ code: "MATRIX_UNIT", blockId: null, field: "matrixUnit" }),
      ]),
    );

    await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(view.rawInputs.list()).toHaveLength(2);

    await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));
    await waitFor(() => expect(rowElements()).toHaveLength(40));
    expect(view.rawInputs.list()).toEqual([
      { sectionId: custom.id, blockId: null, field: "matrixUnit", text: "", code: "MATRIX_UNIT" },
    ]);
    cleanup();

    const baseParts = structuredClone(tsaTemplateWire("TSA_SUBJECT_TOAN").structure.parts) as unknown as Wire[];
    baseParts[0]!.durationMinutes = 60;
    baseParts[0]!.maxPoints = null;
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts: baseParts });
    openStructure(`?section=${custom.id}`);
    await screen.findByTestId("subject-target-input");

    await user.click(openRow(firstRowId));
    const editorPercentInput = within(
      document.querySelector<HTMLElement>(`[data-form-row-editor="${firstRowId}"] [data-math-row-panel]`)!,
    ).getByRole("textbox", { name: "Tỷ lệ % của mục tiêu môn" });
    await user.clear(editorPercentInput);
    await user.type(editorPercentInput, "37,55");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    expect(putCalls(server)).toHaveLength(0);

    await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));
    await waitFor(() => expect(rowElements()).toHaveLength(40));

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("R1-3 Theo vị trí → Tùy chỉnh: Chuyển cách dọn sạch rawInputs dòng vị trí gõ dở (abc) và mở khóa nút Lưu", async () => {
    const user = userEvent.setup();
    const initial = mathSection("TSA_PART_MATH");
    const firstRowId = initial.blocks[0]!.id;
    const view = renderMath(initial);

    await user.click(openRow(firstRowId));
    const countInput = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${firstRowId}"]`)!).getByRole(
      "textbox",
      { name: /^Số câu/ },
    );
    await user.tripleClick(countInput);
    await user.keyboard("abc");
    expect(blockingOf(view.section(), view.rawInputs)).toContainEqual(
      expect.objectContaining({ code: "invalidNumber", blockId: firstRowId, field: "COUNT" }),
    );

    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));
    await waitFor(() => expect(rowElements()).toHaveLength(4));
    expect(view.rawInputs.list()).toEqual([]);
    expect(blockingOf(view.section(), view.rawInputs)).toEqual([]);
    cleanup();

    const { server } = bootTsa({ templateCode: "TSA_PART_MATH" });
    openStructure(`?section=${initial.id}`);
    await screen.findByTestId("math-position-totals");

    await user.click(openRow(firstRowId));
    const editorCountInput = within(
      document.querySelector<HTMLElement>(`[data-form-row-editor="${firstRowId}"]`)!,
    ).getByRole("textbox", { name: /^Số câu/ });
    await user.tripleClick(editorCountInput);
    await user.keyboard("abc");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    expect(putCalls(server)).toHaveLength(0);

    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));
    await waitFor(() => expect(rowElements()).toHaveLength(4));

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });
});
