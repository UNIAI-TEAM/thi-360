import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { validateMatrix } from "../matrix";
import type { ExamSection } from "../types";
import { openStructure, putCalls, sectionsOf, type Wire } from "./subject-form-harness";
import { MATH_AXES, mathReference, mathSection, openRow, rowElements, rowOf } from "./tsa-math-harness";
import { bootTsa, patchTsaReference, tsaTemplateWire } from "./tsa-payload-harness";

function tsaBudgetReference() {
  const ref = patchTsaReference(mathReference(), "vi");
  return {
    ...ref,
    grades: [
      ...ref.grades.filter((g) => ["G10", "G11", "G12"].includes(g.code)),
      { code: "GLL", name: "Liên lớp" },
    ],
    difficulties: ref.difficulties.filter((d) => ["NB", "TH", "VD", "VDC"].includes(d.code)),
  };
}

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const getContentReference = async () => tsaBudgetReference();
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

afterEach(() => {
  vi.unstubAllGlobals();
});

async function retype(user: ReturnType<typeof userEvent.setup>, input: HTMLElement, text: string) {
  await user.tripleClick(input);
  await user.keyboard(text);
}

async function runAc13TargetReduction(rowMode: "PERCENT" | "COUNT") {
  const user = userEvent.setup();
  const loaded = mathSection("TSA_SUBJECT_TOAN");
  const baseParts = structuredClone(tsaTemplateWire("TSA_SUBJECT_TOAN").structure.parts) as unknown as Wire[];
  // Mẫu đặt durationMinutes=null và maxPoints=40 nên gán thời lượng riêng để Kiểm tra cấu trúc chỉ bắt lỗi mục tiêu dòng.
  baseParts[0]!.durationMinutes = 60;
  baseParts[0]!.maxPoints = null;
  if (rowMode === "COUNT") {
    const counts = [20, 11, 7, 2];
    const sec = (baseParts[0]!.sections as Wire[])[0]!;
    for (const [index, block] of (sec.blocks as Wire[]).entries()) {
      block.questionCount = counts[index]!;
      delete block.questionPercent;
    }
  }
  const { server } = bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts: baseParts });
  openStructure(`?section=${loaded.id}`);

  const targetInput = await screen.findByTestId("subject-target-input");
  expect(targetInput).toHaveValue("40");
  expect(screen.queryByTestId("math-position-totals")).toBeNull();
  expect(document.querySelectorAll('[data-testid="row-topic-label"]')).toHaveLength(0);
  const rowUnitSwitch = within(screen.getByRole("group", { name: "Số câu của dòng" }));
  if (rowMode === "COUNT") {
    expect(rowUnitSwitch.getByRole("radio", { name: "Số câu" })).toBeChecked();
    expect(screen.queryByTestId("row-percent-status")).toBeNull();
  }

  // Đổi mục tiêu không tự co các ô phân bố của môn đã khai.
  await retype(user, targetInput, "10");
  await user.click(screen.getByText("Phân bổ đối chiếu"));

  const gradeDim = within(document.querySelector<HTMLElement>('[data-reference-dimension="GRADE"]')!);
  const diffDim = within(document.querySelector<HTMLElement>('[data-reference-dimension="DIFFICULTY"]')!);
  expect(document.querySelector('[data-reference-declared="GRADE"]')).toHaveTextContent("Đã khai 40/10 câu");
  expect(gradeDim.getByText("Vượt 30 câu")).toBeInTheDocument();
  expect(document.querySelector('[data-reference-declared="DIFFICULTY"]')).toHaveTextContent("Đã khai 40/10 câu");
  expect(diffDim.getByText("Vượt 30 câu")).toBeInTheDocument();
  expect(gradeDim.getByRole("textbox", { name: "Khối lớp: Lớp 12, số câu" })).toHaveValue("19");

  // validateStructure không kiểm tra ALLOCATION_TOTAL của section.matrix nên đối chiếu riêng qua validateMatrix.
  expect(validateMatrix(loaded.matrix, 10, MATH_AXES)).toEqual([
    { code: "ALLOCATION_TOTAL", dimension: "GRADE", expected: 10, actual: 40 },
    { code: "ALLOCATION_TOTAL", dimension: "DIFFICULTY", expected: 10, actual: 40 },
  ]);

  await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
  const failCheck = await screen.findByTestId("structure-quick-check-result");
  expect(failCheck).not.toHaveTextContent("Cấu trúc hợp lệ");
  if (rowMode === "PERCENT") {
    expect(failCheck).toHaveTextContent("Dòng nhận 0 câu với mục tiêu 10.");
  }

  await user.click(within(rowOf(loaded.blocks[3]!.id)).getByRole("button", { name: /Xóa dòng/ }));
  expect(rowElements()).toHaveLength(3);

  if (rowMode === "PERCENT") {
    await user.click(rowUnitSwitch.getByRole("radio", { name: "Số câu" }));
    await waitFor(() => expect(rowUnitSwitch.getByRole("radio", { name: "Số câu" })).toBeChecked());
  }

  for (const [blockId, count] of [
    [loaded.blocks[0]!.id, "6"],
    [loaded.blocks[1]!.id, "3"],
    [loaded.blocks[2]!.id, "1"],
  ] as const) {
    await user.click(openRow(blockId));
    const editor = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${blockId}"]`)!);
    await retype(user, editor.getByRole("textbox", { name: /Số câu/ }), count);
  }

  await retype(user, gradeDim.getByRole("textbox", { name: "Khối lớp: Lớp 10, số câu" }), "2");
  await retype(user, gradeDim.getByRole("textbox", { name: "Khối lớp: Lớp 11, số câu" }), "3");
  await retype(user, gradeDim.getByRole("textbox", { name: "Khối lớp: Lớp 12, số câu" }), "5");

  await retype(user, diffDim.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu" }), "1");
  await retype(user, diffDim.getByRole("textbox", { name: "Độ khó: Thông hiểu, số câu" }), "4");
  await retype(user, diffDim.getByRole("textbox", { name: "Độ khó: Vận dụng, số câu" }), "4");
  await retype(user, diffDim.getByRole("textbox", { name: "Độ khó: Vận dụng cao, số câu" }), "1");

  expect(document.querySelector('[data-reference-declared="GRADE"]')).toHaveTextContent("Đã khai 10/10 câu");
  expect(document.querySelector('[data-reference-declared="DIFFICULTY"]')).toHaveTextContent("Đã khai 10/10 câu");
  expect(gradeDim.queryByText(/Vượt|Thiếu/)).toBeNull();
  expect(diffDim.queryByText(/Vượt|Thiếu/)).toBeNull();

  await user.click(screen.getByRole("button", { name: /Thêm quy tắc MAPID cho Toán/ }));
  const ruleDialog = screen.getByTestId("mapid-rule-save").closest('[role="dialog"]') as HTMLElement;
  await user.click(within(ruleDialog).getByTestId("mapid-rule-type-SOURCE"));
  await user.click(within(ruleDialog).getByTestId("mapid-rule-mapid-picker"));
  const picker = await screen.findByRole("dialog", { name: /Chọn kiến thức/ });
  await user.type(within(picker).getByRole("searchbox"), "0D2-1");
  await user.click(await within(picker).findByRole("checkbox", { name: /^0D2-1 / }));
  await user.click(within(picker).getByRole("button", { name: /^Áp dụng/ }));
  await user.click(within(ruleDialog).getByTestId("mapid-rule-save"));

  await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
  expect(await screen.findByTestId("structure-quick-check-result")).toHaveTextContent("Cấu trúc hợp lệ");

  await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
  await waitFor(() => expect(putCalls(server)).toHaveLength(1));

  const saved = sectionsOf(putCalls(server)[0]!.body)[loaded.id]!;
  expect(saved.questionCount).toBe(10);
  const savedBlocks = saved.blocks as Wire[];
  expect(savedBlocks.map((b) => b.questionCount)).toEqual([6, 3, 1]);
  expect(savedBlocks.every((b) => b.questionPercent === undefined && !b.positionRow && !b.topicLabel)).toBe(true);
  expect(document.querySelectorAll('[data-testid="row-topic-label"]')).toHaveLength(0);
  expect(screen.queryByTestId("math-position-totals")).toBeNull();
}

describe("T13 AC-5 (TSA AC 13, 79, 30): ngân sách mục tiêu, độ khó R-16 và MAPID", () => {
  it("TSA AC 13 trên TSA_SUBJECT_TOAN: 40 → 10 báo lệch từng phân bố và Kiểm tra không qua; sửa 2/3/5, 1/4/4/1, 6/3/1, Hàm số thì hết lệch và lưu được", async () => {
    await runAc13TargetReduction("PERCENT");
  });

  it("R1-5 TSA AC 13 trên TSA_SUBJECT_TOAN dạng COUNT (20/11/7/2 như mẫu DB thật): 40 → 10 báo lệch, sửa 2/3/5, 1/4/4/1, 6/3/1, Hàm số thì lưu sạch", async () => {
    await runAc13TargetReduction("COUNT");
  });

  it.each(["REQUIRED", "REFERENCE"] as const)("TSA AC 79 (%s): môn Thông hiểu 17, gõ dòng Thông hiểu 18 báo lỗi tại ô và chặn lưu", async (enforcement) => {
    const user = userEvent.setup();
    const parts: Wire[] = [
      {
        id: "p-math",
        order: 1,
        name: "Tư duy Toán học",
        durationMinutes: 60,
        questionCount: 40,
        questionCountOnPaper: 40,
        questionCountRequired: 40,
        participation: { mode: "ALL" },
        options: [],
        sections: [
          {
            id: "sec-toan",
            subjectCode: "TOAN",
            questionCount: 40,
            layoutMode: "CUSTOM",
            matrix: {
              mode: "SEPARATE",
              unit: "COUNT",
              basis: "QUESTION",
              cells: [],
              byGrade: [],
              byDifficulty: [{ code: "TH", value: 17 }],
              gradeEnforcement: enforcement,
              difficultyEnforcement: enforcement,
            },
            blocks: [
              { id: "b-sc", name: "Một lựa chọn", questionType: "SINGLE_CHOICE", questionCount: 20, requiredPointsPerQuestion: 1 },
              { id: "b-sa", name: "Điền đáp án", questionType: "SHORT_ANSWER", questionCount: 20, requiredPointsPerQuestion: 1 },
            ],
          },
        ],
      },
    ];
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts });
    openStructure("?section=sec-toan");

    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await user.click(openRow("b-sc"));

    const editor = within(document.querySelector<HTMLElement>('[data-form-row-editor="b-sc"]')!);
    await user.click(editor.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: /Độ khó/ }));

    const thInput = editor.getByRole("textbox", { name: /^Thông hiểu/ });
    expect(editor.getByText("Còn lại 17 câu")).toBeInTheDocument();

    await retype(user, thInput, "18");
    expect(thInput).toHaveValue("18");
    expect(thInput).toBeInvalid();
    expect(thInput).toHaveAccessibleDescription(expect.stringContaining("Thông hiểu: môn có 17 câu, các dòng đã chia 18 câu."));

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    expect(putCalls(server)).toHaveLength(0);

    await retype(user, thInput, "17");
    expect(editor.queryByText(/các dòng đã chia 18 câu/)).toBeNull();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("TSA AC 30: ngân sách MAPID chặn ngay khi gõ và tính cỡ nhóm theo số câu quy đổi của dòng tỷ lệ", async () => {
    const user = userEvent.setup();
    const base = mathSection("TSA_SUBJECT_TOAN");
    const custom: ExamSection = {
      ...base,
      questionCount: 10,
      matrix: null,
      mapidMode: "MATRIX",
      mapidRules: [
        { id: "r-sa", type: "COUNT", groupId: "b-sa", nodeIds: ["kn-0D2-1"], comparator: "AT_LEAST", count: 2 },
        { id: "r-tf", type: "COUNT", groupId: "b-tf", nodeIds: ["kn-0D2-1"], comparator: "AT_LEAST", count: 2 },
      ],
      blocks: [
        { ...base.blocks[0]!, id: "b-sc", name: "Một lựa chọn", questionType: "SINGLE_CHOICE", questionCount: null, questionPercent: 50 },
        { ...base.blocks[1]!, id: "b-sa", name: "Điền đáp án", questionType: "SHORT_ANSWER", questionCount: null, questionPercent: 30 },
        { ...base.blocks[2]!, id: "b-tf", name: "Đúng/Sai", questionType: "TRUE_FALSE", questionCount: null, questionPercent: 20 },
      ],
    };

    const parts: Wire[] = [
      {
        id: "p-math",
        order: 1,
        name: "Tư duy Toán học",
        durationMinutes: 60,
        questionCount: 10,
        questionCountOnPaper: 10,
        questionCountRequired: 10,
        participation: { mode: "ALL" },
        options: [],
        sections: [custom as unknown as Wire],
      },
    ];
    bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts });
    openStructure(`?section=${custom.id}`);

    await user.click(await screen.findByTestId("mapid-rule-add"));
    const dialog = screen.getByTestId("mapid-rule-save").closest('[role="dialog"]') as HTMLElement;
    await user.click(within(dialog).getByTestId("mapid-rule-type-COUNT"));
    await user.click(within(dialog).getByTestId("mapid-rule-mapid-picker"));
    const picker = await screen.findByRole("dialog", { name: /Chọn kiến thức/ });
    await user.type(within(picker).getByRole("searchbox"), "0D2-1");
    await user.click(await within(picker).findByRole("checkbox", { name: /^0D2-1 / }));
    await user.click(within(picker).getByRole("button", { name: /^Áp dụng/ }));

    await user.click(within(within(dialog).getByTestId("mapid-rule-comparator")).getByRole("radio", { name: "Bằng" }));
    await retype(user, within(dialog).getByTestId("mapid-rule-count"), "3");

    expect(within(dialog).getByRole("alert")).toHaveTextContent("Các nhóm đã cần 4 câu Hàm số (Điền đáp án 2, Đúng/Sai 2). Nhập ít nhất 4.");
    expect(within(dialog).getByTestId("mapid-rule-count")).toHaveAttribute("aria-invalid", "true");
    expect(within(dialog).getByTestId("mapid-rule-save")).toBeDisabled();

    await user.click(within(within(dialog).getByTestId("mapid-rule-comparator")).getByRole("radio", { name: "Ít nhất" }));
    expect(within(dialog).getByTestId("mapid-rule-budget")).toHaveTextContent("Đã đủ nhờ các nhóm (Điền đáp án 2, Đúng/Sai 2).");
    expect(within(dialog).getByTestId("mapid-rule-save")).toBeEnabled();
    await user.click(within(dialog).getByRole("button", { name: "Hủy" }));

    await user.click(openRow("b-tf"));
    const tfEditor = within(document.querySelector<HTMLElement>('[data-form-row-editor="b-tf"]')!);
    await user.click(within(tfEditor.getByTestId("mapid-rule-row-r-tf")).getByRole("button", { name: /^Sửa/ }));
    const rowDialog = screen.getByTestId("mapid-rule-save").closest('[role="dialog"]') as HTMLElement;
    expect(within(rowDialog).getByTestId("mapid-rule-scope")).toHaveTextContent(/Đúng\/Sai · 2 câu/);

    await retype(user, within(rowDialog).getByTestId("mapid-rule-count"), "3");
    expect(within(rowDialog).getByTestId("mapid-rule-save")).toBeDisabled();
    expect(rowDialog).toHaveTextContent(/vượt số câu của nhóm/i);

    await retype(user, within(rowDialog).getByTestId("mapid-rule-count"), "2");
    expect(within(rowDialog).getByTestId("mapid-rule-save")).toBeEnabled();
  });
});
