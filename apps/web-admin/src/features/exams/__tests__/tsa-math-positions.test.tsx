import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { FakeServer } from "./fake-exams-server";
import { TEMPLATES } from "./subject-form-harness";
import { positionTotals } from "../subject-forms/tsa/math/layout";
import { MATH_AXES, mathReference, mathSection, openRow, renderMath, rowElements, rowOf, totalOf, totalsOf } from "./tsa-math-harness";
import { tsaWireTemplates } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const getContentReference = async () => mathReference();
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("T13 AC-1: Toán TSA theo vị trí của mẫu", () => {
  it("TSA_PART_MATH: 40 dòng đúng thứ tự, dạng, lớp, độ khó, tổng 20/11/7/2 · 6/15/19/0 · 4/17/14/5, dòng 39–40 Tổng hợp lớp 12", () => {
    const section = mathSection("TSA_PART_MATH");
    renderMath(section);

    expect(rowElements()).toHaveLength(40);
    expect(rowElements().map((row) => row.dataset.formRow)).toEqual(section.blocks.map((block) => block.id));
    expect(section.blocks.every((block) => block.positionRow === true && Boolean(block.topicLabel))).toBe(true);
    expect(section.blocks.every((block) => block.matrix?.byGrade.length === 1 && block.matrix.byDifficulty.length === 1)).toBe(true);

    expect(screen.getByRole("radio", { name: "Theo vị trí của mẫu" })).toBeChecked();
    expect(totalsOf("types")).toEqual([20, 11, 7, 2]);
    expect(totalsOf("grades")).toEqual([6, 15, 19, 0]);
    expect(totalsOf("difficulties")).toEqual([4, 17, 14, 5]);

    // Thống kê lớp giữ đủ 4 cột của trục (Liên lớp = 0) và không thêm cột Tổng hợp (D-13).
    const totalsBox = screen.getByTestId("math-position-totals");
    expect(totalsBox.querySelectorAll('[data-totals="grades"] [data-total-code]')).toHaveLength(MATH_AXES.grades.length);
    expect(totalsBox).not.toHaveTextContent("Tổng hợp");

    for (const index of [38, 39]) {
      const block = section.blocks[index]!;
      expect(block.matrix?.byGrade).toEqual([{ code: "G12", value: 1 }]);
      expect(within(rowOf(block.id)).getByTestId("row-topic-label")).toHaveTextContent("Tổng hợp");
    }
  });

  it("sửa độ khó dòng 3 từ Vận dụng sang Thông hiểu: tổng thành 4/18/13/5 ngay, không lỗi vượt độ khó môn", async () => {
    const user = userEvent.setup();
    const section = mathSection("TSA_PART_MATH");
    const third = section.blocks[2]!;
    expect(third.matrix?.byDifficulty).toEqual([{ code: "VD", value: 1 }]);
    const view = renderMath(section);

    await user.click(openRow(third.id));
    const editor = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${third.id}"]`)!);
    const thInput = await editor.findByRole("textbox", { name: /^Thông hiểu/ });
    await user.clear(thInput);
    await user.type(thInput, "1");
    const vdInput = editor.getByRole("textbox", { name: /^Vận dụng ·/ });
    await user.clear(vdInput);
    await user.type(vdInput, "0");

    await waitFor(() => expect(totalsOf("difficulties")).toEqual([4, 18, 13, 5]));
    expect(view.section().blocks[2]!.matrix?.byDifficulty.filter((item) => item.value > 0)).toEqual([{ code: "TH", value: 1 }]);
    expect(screen.queryByText(/vượt/i, { selector: "[role=alert]" })).toBeNull();
  });

  it("màn sửa dòng 22 có quy tắc nguồn 2D1 và cây chọn nút chỉ có nút của môn Toán", async () => {
    const user = userEvent.setup();
    const section = mathSection("TSA_PART_MATH");
    const row22 = section.blocks[21]!;
    renderMath(section);

    await user.click(openRow(row22.id));
    const pendingBox = await screen.findByTestId("row-pending-codes");
    expect(within(pendingBox).getByText("2D1")).toBeInTheDocument();

    await user.click(within(pendingBox).getByRole("button", { name: "Chọn nút thay cho mã 2D1" }));
    const dialog = await screen.findByRole("dialog", { name: /Chọn kiến thức/i });
    expect((await within(dialog).findAllByText(/Hàm số|Đạo hàm|Mệnh đề/)).length).toBeGreaterThan(0);
    expect(within(dialog).queryByText("Vật lí")).toBeNull();
    expect(within(dialog).queryByText("Hóa học")).toBeNull();
  });

  it("chuyển sang Tùy chỉnh: Hủy giữ 40 dòng; Đồng ý còn 4 dòng 20/11/7/2 + ma trận môn Bắt buộc; chuyển ngược lại đủ 40 dòng", async () => {
    const user = userEvent.setup();
    new FakeServer().on("GET", TEMPLATES, { status: 200, body: tsaWireTemplates() }).install();
    const section = mathSection("TSA_PART_MATH");
    const view = renderMath(section);

    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    const cancelDialog = await screen.findByRole("dialog");
    expect(cancelDialog).toHaveTextContent("40 dòng vị trí và điều kiện của chúng sẽ được thay bằng 4 dòng theo dạng trả lời");
    await user.click(within(cancelDialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(view.section()).toBe(section);
    expect(rowElements()).toHaveLength(40);

    await user.click(screen.getByRole("radio", { name: "Theo phân bổ tùy chỉnh" }));
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Chuyển cách" }));
    await waitFor(() => expect(rowElements()).toHaveLength(4));

    const custom = view.section();
    expect(custom.layoutMode).toBe("CUSTOM");
    expect(custom.blocks.map((block) => [block.questionType, block.questionCount])).toEqual([
      ["SINGLE_CHOICE", 20],
      ["SHORT_ANSWER", 11],
      ["TRUE_FALSE", 7],
      ["MATCHING", 2],
    ]);
    expect(custom.questionCount).toBe(section.questionCount);
    expect(custom.matrix).toMatchObject({
      unit: "COUNT",
      gradeEnforcement: "REQUIRED",
      difficultyEnforcement: "REQUIRED",
      byGrade: [
        { code: "G10", value: 6 },
        { code: "G11", value: 15 },
        { code: "G12", value: 19 },
      ],
      byDifficulty: [
        { code: "NB", value: 4 },
        { code: "TH", value: 17 },
        { code: "VD", value: 14 },
        { code: "VDC", value: 5 },
      ],
    });
    expect(screen.queryByTestId("math-position-totals")).toBeNull();

    await user.click(screen.getByRole("radio", { name: "Theo vị trí của mẫu" }));
    const backDialog = await screen.findByRole("dialog");
    expect(backDialog).toHaveTextContent("4 dòng đang có sẽ được thay bằng 40 dòng vị trí của mẫu");
    await user.click(within(backDialog).getByRole("button", { name: "Chuyển cách" }));

    await waitFor(() => expect(rowElements()).toHaveLength(40));
    expect(view.section().layoutMode).toBe("POSITION");
    expect(view.section().matrix).toBeNull();
    expect(totalsOf("types")).toEqual([20, 11, 7, 2]);
    expect(totalsOf("grades")).toEqual([6, 15, 19, 0]);
    expect(totalsOf("difficulties")).toEqual([4, 17, 14, 5]);
  });

  it("positionTotals cộng đúng câu chùm setCount × setSize (6 câu thay vì 0) ở chế độ Theo vị trí", () => {
    const base = mathSection("TSA_PART_MATH");
    const setRow = {
      ...base.blocks[0]!,
      id: "pos-set",
      name: "Vị trí chùm",
      questionType: "QUESTION_SET" as const,
      questionCount: null,
      setCount: 2,
      setSize: 3,
    };
    const blocks = [setRow, ...base.blocks.slice(1)];
    expect(positionTotals(blocks, MATH_AXES).types.find((item) => item.code === "QUESTION_SET")).toEqual({
      code: "QUESTION_SET",
      count: 6,
    });
    renderMath({ ...base, blocks });
    expect(totalOf("types", "QUESTION_SET")).toBe(6);
  });
});
