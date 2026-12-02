import { screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { editPosition, positionCells, readingIssues } from "../subject-forms/tsa/reading/model";
import type { ChildCondition, ExamSection } from "../types";
import { TSA_STRUCTURE_RULES } from "./fake-exams-server";
import { openReadingRow, positionRows, pressSave, tsaReadingReference } from "./tsa-reading-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => tsaReadingReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

/** Bảng 10 vị trí của đặc tả R-4: kỹ năng, dạng trả lời, độ khó. */
const R4 = [
  ["Ý chính, chủ đề của bài/đoạn", "Một đáp án", "Thông hiểu"],
  ["Thông tin chi tiết được nêu trực tiếp", "Một đáp án", "Nhận biết"],
  ["Thông tin chi tiết – nhận định đúng/sai", "Đúng/Sai", "Thông hiểu"],
  ["Nghĩa của từ/thuật ngữ trong ngữ cảnh", "Một đáp án", "Nhận biết"],
  ["Mục đích, chức năng của một đoạn/chi tiết", "Một đáp án", "Thông hiểu"],
  ["Cấu trúc lập luận, quan hệ giữa các ý", "Một đáp án", "Vận dụng"],
  ["Suy luận thông tin không nêu trực tiếp", "Một đáp án", "Vận dụng"],
  ["Đọc – so sánh số liệu, bảng biểu trong bài", "Đúng/Sai", "Vận dụng"],
  ["Thái độ, quan điểm của tác giả", "Một đáp án", "Thông hiểu"],
  ["Hoàn thành đoạn tóm tắt", "Kéo thả", "Vận dụng"],
] as const;

const totals = () => document.querySelector<HTMLElement>("[data-tsa-reading-totals]")!;
const typeTotals = () => document.querySelector<HTMLElement>("[data-tsa-reading-totals-type]")!.textContent;
const difficultyTotals = () => document.querySelector<HTMLElement>("[data-tsa-reading-totals-difficulty]")!.textContent;

describe("AC-1 (TSA AC 16): mẫu Đọc hiểu một dòng 2 × 10, bảng 10 vị trí, tổng chỉ đọc", () => {
  it("bảng dòng có đúng một dòng 2 chùm × 10, màn sửa có 10 vị trí đúng R-4 và dòng chú thích", async () => {
    const { blockId, editor } = await openReadingRow();
    const rows = document.querySelectorAll("[data-form-row]");
    expect(rows).toHaveLength(1);
    expect(rows[0]).toHaveTextContent("2 chùm × 10 (20 câu)");

    const cells = positionRows(blockId);
    expect(cells).toHaveLength(10);
    R4.forEach(([skill, type, difficulty], offset) => {
      const n = offset + 1;
      const row = within(cells[offset]!);
      expect(row.getByRole("rowheader")).toHaveTextContent(`Vị trí ${n}`);
      expect(row.getByRole("textbox", { name: `Kỹ năng ở vị trí ${n}` })).toHaveValue(skill);
      expect(row.getByRole("combobox", { name: `Dạng trả lời ở vị trí ${n}` })).toHaveTextContent(type);
      expect(row.getByRole("combobox", { name: `Độ khó ở vị trí ${n}` })).toHaveTextContent(difficulty);
    });
    expect(editor.getByText("Câu con thứ n của bài đọc phải là câu kỹ năng ở vị trí n.")).toBeInTheDocument();
    expect(editor.getByRole("radio", { name: "Cỡ cố định" })).toBeChecked();
    expect(editor.getByRole("textbox", { name: /Số bài đọc/ })).toHaveValue("2");
    expect(editor.getByRole("textbox", { name: /Số câu con mỗi bài/ })).toHaveValue("10");
  });

  it("tổng đầu môn 14/4/2 và 4/8/8; tổng chỉ đọc, không có ô nhập", async () => {
    await openReadingRow();
    expect(typeTotals()).toBe("Theo dạng trả lời: Một đáp án 14 · Đúng/Sai 4 · Kéo thả 2");
    expect(difficultyTotals()).toBe("Theo độ khó: Nhận biết 4 · Thông hiểu 8 · Vận dụng 8");
    expect(within(totals()).queryAllByRole("textbox")).toHaveLength(0);
    expect(within(totals()).queryAllByRole("combobox")).toHaveLength(0);
  });

  it("sửa dạng và độ khó một vị trí thì tổng đổi theo; sửa vị trí hợp lệ không bị tổng cũ chặn lưu", async () => {
    const { blockId, server, user, sectionId } = await openReadingRow();
    const first = within(positionRows(blockId)[0]!);
    await user.click(first.getByRole("combobox", { name: "Dạng trả lời ở vị trí 1" }));
    await user.click(screen.getByRole("option", { name: "Đúng/Sai" }));
    expect(typeTotals()).toBe("Theo dạng trả lời: Một đáp án 12 · Đúng/Sai 6 · Kéo thả 2");

    await user.click(first.getByRole("combobox", { name: "Độ khó ở vị trí 1" }));
    await user.click(screen.getByRole("option", { name: "Vận dụng" }));
    expect(difficultyTotals()).toBe("Theo độ khó: Nhận biết 4 · Thông hiểu 6 · Vận dụng 10");

    const section = await pressSave(server, user, sectionId, true);
    const condition = ((section!.blocks as Array<{ childConditions: Array<Record<string, unknown>> }>)[0]!.childConditions)[0]!;
    expect(condition).toMatchObject({ from: 1, to: 1, answerType: "TRUE_FALSE", itemShape: { statementsIn: [3, 4] }, difficultyCode: "VD", label: R4[0][0] });
  });

  it("bản tiếng Anh: tổng và bảng vị trí không lẫn chữ tiếng Việt", async () => {
    const { blockId } = await openReadingRow(undefined, "en");
    expect(typeTotals()).toBe("By answer type: Single choice 14 · True/False 4 · Drag and drop 2");
    expect(difficultyTotals()).toBe("By difficulty: Remembering 4 · Understanding 8 · Applying 8");
    const table = document.querySelector<HTMLElement>(`[data-tsa-reading-positions='${blockId}']`)!;
    const headers = [...table.querySelectorAll("thead th")].map((th) => th.textContent).join(" ");
    expect(headers).toBe("Position Skill Answer type Difficulty MAPID Actions");
    expect(within(positionRows(blockId)[9]!).getByRole("combobox", { name: "Answer type at position 10" })).toHaveTextContent("Drag and drop");
  });
});

describe("Nguồn của dòng: Chờ mapping (R-6)", () => {
  it("mẫu có mã nguồn chưa giải: nhãn ở bảng dòng và màn sửa; bỏ mã thì nhãn hết, quy tắc không còn mã nào thì bị bỏ", async () => {
    const { user, server, sectionId, blockId, editor } = await openReadingRow();
    const row = document.querySelector<HTMLElement>(`[data-form-row='${blockId}']`)!;
    expect(within(row).getByText("Chờ mapping (1/1 mã)")).toBeInTheDocument();
    expect(editor.getByText("VAN12-13282 – ĐGTD Bách Khoa")).toBeInTheDocument();

    await user.click(editor.getByRole("button", { name: "Bỏ mã VAN12-13282" }));
    expect(within(row).queryByText(/Chờ mapping/)).toBeNull();
    expect(editor.queryByText(/Chờ mapping/)).toBeNull();
    const section = await pressSave(server, user, sectionId, true);
    expect((section!.mapidRules as unknown[] | undefined) ?? []).toEqual([]);
  });
});

describe("R1-3: editPosition gộp điều kiện cùng phủ một vị trí", () => {
  const rangeCondition: ChildCondition = { from: 1, to: 10, nodeIds: [], answerType: "SINGLE_CHOICE", difficultyCode: "NB" };
  const mapidCondition: ChildCondition = { from: 2, to: 2, nodeIds: ["kn-1"] };
  const sectionOf = (childConditions: ChildCondition[] | undefined): ExamSection => ({
    id: "s-van",
    subjectCode: "VAN",
    questionCount: 20,
    knowledgeScope: null,
    answerQuotas: null,
    matrix: null,
    choiceGroup: null,
    blocks: [
      {
        id: "b-van",
        name: "Đọc hiểu",
        questionType: "QUESTION_SET",
        questionCount: 20,
        setCount: 2,
        setSize: 10,
        requiredPointsPerQuestion: 1,
        knowledgeScope: null,
        tagCodes: [],
        matrix: null,
        childAnswerType: null,
        templateGroupCode: null,
        answerTypeLocked: false,
        childConditions,
      },
    ],
  });

  it.each([
    ["dải trước, MAPID sau", [rangeCondition, mapidCondition]],
    ["MAPID trước, dải sau", [mapidCondition, rangeCondition]],
  ])("%s: bỏ chip MAPID và đổi dạng/độ khó ở vị trí 2 giữ readingIssues rỗng", (_name, initial) => {
    expect(readingIssues(sectionOf(initial), TSA_STRUCTURE_RULES)).toEqual([]);

    const afterDrop = editPosition(initial, 2, { field: "nodeIds", value: [] }, TSA_STRUCTURE_RULES);
    expect(positionCells({ setCount: 2, setSize: 10, childConditions: afterDrop })[1]!.nodeIds).toEqual([]);
    expect(readingIssues(sectionOf(afterDrop), TSA_STRUCTURE_RULES)).toEqual([]);

    const afterType = editPosition(initial, 2, { field: "answerType", value: "TRUE_FALSE" }, TSA_STRUCTURE_RULES);
    expect(positionCells({ setCount: 2, setSize: 10, childConditions: afterType })[1]).toMatchObject({
      answerType: "TRUE_FALSE",
      nodeIds: ["kn-1"],
    });
    expect(readingIssues(sectionOf(afterType), TSA_STRUCTURE_RULES)).toEqual([]);

    const afterDifficulty = editPosition(initial, 2, { field: "difficultyCode", value: "VD" }, TSA_STRUCTURE_RULES);
    expect(positionCells({ setCount: 2, setSize: 10, childConditions: afterDifficulty })[1]).toMatchObject({
      difficultyCode: "VD",
      nodeIds: ["kn-1"],
    });
    expect(readingIssues(sectionOf(afterDifficulty), TSA_STRUCTURE_RULES)).toEqual([]);
  });
});
