import { screen, waitFor, within, cleanup } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import percentCases from "../../../../../../contracts/exam-structure/cases/percent.json";
import { apportion } from "../percentages";
import { resolveCounts } from "../row-counts";
import { CountPercentInput } from "../subject-forms/count-percent-input";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { ReferenceBlock } from "../subject-forms/reference-block";
import { subjectFormFor } from "../subject-forms/registry";
import type { BlockMatrix, ExamSection, QuestionBlock } from "../types";
import { renderWithProviders } from "@/test/render";
import { block, section as buildSection } from "./subject-form-builders";
import { openStructure, putCalls } from "./subject-form-harness";
import { blockingOf, MATH_AXES, MATH_LABELS, mathReference, mathSection, openRow, renderMath, rowElements, rowOf } from "./tsa-math-harness";
import { bootTsa, tsaTemplateWire } from "./tsa-payload-harness";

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

const VIETNAMESE_TEXT_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

function contractSection(raw: (typeof percentCases.resolve)[number]["section"]): ExamSection {
  const blocks = raw.blocks.map(({ id, ...rest }) => block(id, { questionCount: null, ...(rest as Partial<QuestionBlock>) }));
  return buildSection(raw.id, raw.subjectCode, blocks, { questionCount: "questionCount" in raw ? raw.questionCount! : null });
}

function customPercentSection(
  percents: number[],
  questionCount: number | null = 10,
  extraMatrix: BlockMatrix | null = null,
): ExamSection {
  const base = mathSection("TSA_SUBJECT_TOAN");
  return {
    ...base,
    questionCount,
    matrix: extraMatrix,
    blocks: percents.map((percent, index) => ({
      ...base.blocks[index % base.blocks.length]!,
      id: `row-${index + 1}`,
      name: `Dòng ${index + 1}`,
      questionCount: null,
      questionPercent: percent,
      matrix: null,
    })),
  };
}

function customCountRowSection(id: string, name: string, questionCount: number, matrix: BlockMatrix): ExamSection {
  const base = mathSection("TSA_SUBJECT_TOAN");
  return {
    ...base,
    questionCount,
    matrix: null,
    blocks: [block(id, { name, questionType: "SINGLE_CHOICE", questionCount, requiredPointsPerQuestion: 1, matrix })],
  };
}

const rowUnitGroup = (name = "Số câu của dòng") => within(screen.getByRole("group", { name }));

describe("T13 AC-3: hợp đồng contracts/exam-structure/cases/percent.json", () => {
  it.each(percentCases.apportion)("apportion: $name", ({ percents, total, expected }) => {
    expect(apportion(percents, total)).toEqual(expected);
  });

  it.each(percentCases.resolve)("resolve: $name", ({ section, expected, ...rest }) => {
    const resolved = resolveCounts(contractSection(section), "countOverride" in rest ? (rest.countOverride as number) : null);
    expect(resolved.allocated).toBe(expected.allocated);
    expect(resolved.form).toBe(expected.form);
    expect(resolved.percentTotal).toBe("percentTotal" in expected ? expected.percentTotal : null);
    for (const [blockId, value] of Object.entries(expected.counts)) {
      expect(resolved.of(blockId)).toBe(value);
    }
  });
});

describe("T13 AC-3 (TSA AC 97, 98, 101, 108): quy đổi trên màn hình và luật chặn lưu", () => {
  it("TSA AC 97: ma trận môn 10/42,5/35/12,5 % trên 40 → 4/17/14/5 câu; đổi mục tiêu 30 → 3/13/10/4 câu", async () => {
    const user = userEvent.setup();
    const matrix: BlockMatrix = {
      mode: "SEPARATE",
      unit: "PERCENT",
      basis: "QUESTION",
      gradeEnforcement: "REQUIRED",
      difficultyEnforcement: "REQUIRED",
      cells: [],
      byGrade: [
        { code: "G10", value: 15 },
        { code: "G11", value: 37.5 },
        { code: "G12", value: 47.5 },
      ],
      byDifficulty: [
        { code: "NB", value: 10 },
        { code: "TH", value: 42.5 },
        { code: "VD", value: 35 },
        { code: "VDC", value: 12.5 },
      ],
    };
    const sec40 = customPercentSection([60, 30, 10], 40, matrix);
    renderMath(sec40);
    await user.click(screen.getByText("Phân bổ đối chiếu"));
    const diffTable40 = within(document.querySelector<HTMLElement>('[data-reference-dimension="DIFFICULTY"]')!);
    expect(diffTable40.getAllByRole("row").slice(1).map((row) => within(row).getAllByRole("cell")[1]!.textContent)).toEqual([
      "4 câu",
      "17 câu",
      "14 câu",
      "5 câu",
    ]);

    cleanup();
    renderMath({ ...sec40, questionCount: 30 });
    await user.click(screen.getByText("Phân bổ đối chiếu"));
    const diffTable30 = within(document.querySelector<HTMLElement>('[data-reference-dimension="DIFFICULTY"]')!);
    expect(diffTable30.getAllByRole("row").slice(1).map((row) => within(row).getAllByRole("cell")[1]!.textContent)).toEqual([
      "3 câu",
      "13 câu",
      "10 câu",
      "4 câu",
    ]);
  });

  it("TSA AC 98: ma trận dòng 33,3/33,3/33,4 trên 30 → 10/10/10 và 25/25/50 trên 13 → 3/3/7", async () => {
    const user = userEvent.setup();
    const sec30 = customCountRowSection("row-30", "Dòng 30", 30, {
      mode: "SEPARATE",
      unit: "PERCENT",
      basis: "QUESTION",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: "NB", value: 33.3 },
        { code: "TH", value: 33.3 },
        { code: "VD", value: 33.4 },
      ],
    });
    renderMath(sec30);
    await user.click(openRow("row-30"));
    const diff30 = within(document.querySelector<HTMLElement>('[data-form-row-editor="row-30"] [data-condition="difficulty"]')!);
    expect(diff30.getAllByText(/9,99 → 10/)).toHaveLength(2);
    expect(diff30.getByText(/10,02 → 10/)).toBeInTheDocument();
    cleanup();

    const sec13 = customCountRowSection("row-13", "Dòng 13", 13, {
      mode: "SEPARATE",
      unit: "PERCENT",
      basis: "QUESTION",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: "NB", value: 25 },
        { code: "TH", value: 25 },
        { code: "VD", value: 50 },
      ],
    });
    renderMath(sec13);
    await user.click(openRow("row-13"));
    const diff13 = within(document.querySelector<HTMLElement>('[data-form-row-editor="row-13"] [data-condition="difficulty"]')!);
    expect(diff13.getAllByText(/3,25 → 3/)).toHaveLength(2);
    expect(diff13.getByText(/6,5 → 7/)).toBeInTheDocument();
  });

  it("TSA AC 101: 60/30/10 trên 10 → 6/3/1, mục tiêu 20 → 12/6/2; 50/50 trên 9 và đổi thứ tự; xóa 90 % / nhân bản 110 %", async () => {
    const user = userEvent.setup();
    const sec10 = customPercentSection([60, 30, 10], 10);
    const v10 = renderMath(sec10);
    expect(within(rowOf("row-1")).getByText("6 câu")).toBeInTheDocument();
    expect(within(rowOf("row-2")).getByText("3 câu")).toBeInTheDocument();
    expect(within(rowOf("row-3")).getByText("1 câu")).toBeInTheDocument();
    await user.click(openRow("row-1"));
    expect(screen.getByTestId("row-percent-converted")).toHaveTextContent("= 6 câu trên mục tiêu 10");

    await user.click(within(rowOf("row-3")).getByRole("button", { name: /Xóa dòng Dòng 3/ }));
    expect(rowOf("row-1")).toHaveTextContent("—");
    expect(rowOf("row-2")).toHaveTextContent("—");
    expect(screen.getByTestId("subject-allocated-value")).toHaveTextContent("— / 10 câu");
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Tỷ lệ dòng 90 / 100 %");
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Thiếu 10 %");
    expect(screen.getByTestId("row-percent-converted")).toHaveTextContent("— câu (tổng tỷ lệ dòng chưa đủ 100 %)");
    expect(blockingOf(v10.section())).toEqual([
      expect.objectContaining({ code: "PERCENT_TOTAL_INVALID", sectionId: sec10.id, blockId: null, field: "blocks.questionPercent" }),
    ]);
    cleanup();

    const v20 = renderMath(customPercentSection([60, 30, 10], 20));
    expect(within(rowOf("row-1")).getByText("12 câu")).toBeInTheDocument();
    expect(within(rowOf("row-2")).getByText("6 câu")).toBeInTheDocument();
    expect(within(rowOf("row-3")).getByText("2 câu")).toBeInTheDocument();
    await user.click(within(rowOf("row-3")).getByRole("button", { name: /Nhân bản dòng Dòng 3/ }));
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Tỷ lệ dòng 110 / 100 %");
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Vượt 10 %");
    expect(blockingOf(v20.section())).toContainEqual(
      expect.objectContaining({ code: "PERCENT_TOTAL_INVALID", sectionId: sec10.id, blockId: null, field: "blocks.questionPercent" }),
    );
    cleanup();

    renderMath(customPercentSection([50, 50], 9));
    expect(within(rowOf("row-1")).getByText("5 câu")).toBeInTheDocument();
    expect(within(rowOf("row-2")).getByText("4 câu")).toBeInTheDocument();
    await user.click(within(rowOf("row-2")).getByRole("button", { name: /Chuyển lên dòng Dòng 2/ }));
    expect(rowElements().map((el) => el.dataset.formRow)).toEqual(["row-2", "row-1"]);
    expect(within(rowOf("row-2")).getByText("5 câu")).toBeInTheDocument();
    expect(within(rowOf("row-1")).getByText("4 câu")).toBeInTheDocument();
  });

  it("TSA AC 101: tổng tỷ lệ 90 % chặn cả Lưu nháp và Tiếp tục trên ExamStructureView (0 PUT)", async () => {
    const user = userEvent.setup();
    const template = tsaTemplateWire("TSA_SUBJECT_TOAN");
    const parts = structuredClone(template.structure.parts) as unknown as Array<Record<string, unknown>>;
    const section = (parts[0]!.sections as Array<Record<string, unknown>>)[0]!;
    const blocks = (section.blocks as Array<Record<string, unknown>>).slice(0, 3);
    blocks[0]!.questionPercent = 60;
    blocks[1]!.questionPercent = 30;
    blocks[2]!.questionPercent = 10;
    section.blocks = blocks;
    section.questionCount = 10;
    parts[0]!.questionCount = 10;
    parts[0]!.questionCountOnPaper = 10;
    parts[0]!.questionCountRequired = 10;

    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts });
    openStructure(`?section=${section.id as string}`);
    await screen.findByTestId("row-percent-status");

    await user.click(within(rowOf(blocks[2]!.id as string)).getByRole("button", { name: /Xóa dòng/ }));
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Thiếu 10 %");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await user.click(screen.getByRole("button", { name: "Lưu nháp và thoát" }));
    expect(putCalls(server)).toHaveLength(0);
  });

  it("TSA AC 108: 1 % + 99 % mục tiêu 10 báo lỗi dòng 0 câu, mục tiêu 100 hết; 0 % + 100 % lỗi mọi mục tiêu, không tự xóa dòng", async () => {
    const user = userEvent.setup();
    const sec10 = customPercentSection([1, 99], 10);
    expect(blockingOf(sec10)).toEqual([
      expect.objectContaining({ code: "ROW_COUNT_NOT_POSITIVE", blockId: "row-1", field: "questionPercent" }),
    ]);

    renderMath(sec10);
    expect(rowElements()).toHaveLength(2);
    await user.click(openRow("row-1"));
    expect(within(document.querySelector<HTMLElement>('[data-form-row-editor="row-1"]')!).getByRole("alert")).toHaveTextContent(
      "Dòng nhận 0 câu với mục tiêu 10",
    );
    cleanup();

    const sec100 = customPercentSection([1, 99], 100);
    expect(blockingOf(sec100)).toEqual([]);
    renderMath(sec100);
    expect(within(rowOf("row-1")).getByText("1 câu")).toBeInTheDocument();
    expect(within(rowOf("row-2")).getByText("99 câu")).toBeInTheDocument();
    cleanup();

    for (const target of [10, 100]) {
      const zeroSec = customPercentSection([0, 100], target);
      expect(blockingOf(zeroSec)).toEqual([
        expect.objectContaining({ code: "ROW_COUNT_NOT_POSITIVE", blockId: "row-1", field: "questionPercent" }),
      ]);
      renderMath(zeroSec);
      expect(rowElements()).toHaveLength(2);
      cleanup();
    }
  });

  it("37,55 bị chặn ở cả 3 chỗ (ô tỷ lệ dòng, ô ma trận dòng, ô ma trận môn) và chặn lưu; 42,5 nhận; dấu phẩy/chấm ở vi & en", async () => {
    const user = userEvent.setup();
    const rowView = renderMath(customPercentSection([50, 50], 40));
    await user.click(openRow("row-1"));
    const rowInput = () =>
      within(document.querySelector<HTMLElement>('[data-form-row-editor="row-1"] [data-math-row-panel]')!).getByRole("textbox", {
        name: "Tỷ lệ % của mục tiêu môn",
      });

    await user.clear(rowInput());
    await user.type(rowInput(), "42,5");
    expect(rowView.section().blocks[0]!.questionPercent).toBe(42.5);
    expect(rowInput()).not.toHaveAttribute("aria-invalid");
    expect(rowView.rawInputs.list()).toHaveLength(0);

    // Gõ "37,55": phần "37,5" hợp lệ ghi tạm 37.5, phím thứ hai sau dấu phẩy bị từ chối nên không ghi 37.55 và khóa qua rawInputs.
    await user.clear(rowInput());
    await user.type(rowInput(), "37,55");
    expect(rowInput()).toHaveAttribute("aria-invalid", "true");
    expect(rowView.section().blocks[0]!.questionPercent).toBe(37.5);
    expect(blockingOf(rowView.section(), rowView.rawInputs)).toContainEqual(
      expect.objectContaining({ code: "PERCENT_INPUT:decimals", blockId: "row-1", field: "questionPercent" }),
    );

    for (const bad of ["37.55", "-5", "101", "abc"]) {
      await user.clear(rowInput());
      await user.type(rowInput(), bad);
      expect(rowInput()).toHaveAttribute("aria-invalid", "true");
      expect(rowView.section().blocks[0]!.questionPercent).not.toBe(37.55);
    }

    await user.clear(rowInput());
    await user.type(rowInput(), "42.5");
    expect(rowView.section().blocks[0]!.questionPercent).toBe(42.5);
    expect(rowInput()).not.toHaveAttribute("aria-invalid");
    expect(rowView.rawInputs.list()).toHaveLength(0);
    cleanup();

    expect(blockingOf(customPercentSection([37.55, 62.45], 40))).toContainEqual(
      expect.objectContaining({ code: "PERCENT_DECIMALS", blockId: "row-1", field: "questionPercent" }),
    );

    const rowMatrixSec = customCountRowSection("row-m", "Dòng ma trận", 40, {
      mode: "SEPARATE",
      unit: "PERCENT",
      basis: "QUESTION",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: "NB", value: 42.5 },
        { code: "TH", value: 57.5 },
      ],
    });
    const rmView = renderMath(rowMatrixSec);
    await user.click(openRow("row-m"));
    const diffEditor = within(document.querySelector<HTMLElement>('[data-form-row-editor="row-m"] [data-condition="difficulty"]')!);
    const nbCell = diffEditor.getByRole("textbox", { name: /^Nhận biết/ });
    expect(nbCell).toHaveValue("42,5");
    expect(document.querySelector("[data-tenth-error]")).toBeNull();

    await user.clear(nbCell);
    await user.type(nbCell, "37,55");
    expect(nbCell).toHaveAttribute("aria-invalid", "true");
    expect(document.querySelector("[data-tenth-error]")).toHaveTextContent("Tỷ lệ chỉ nhận tối đa một chữ số thập phân.");
    expect(blockingOf(rmView.section())).toContainEqual(
      expect.objectContaining({ code: "PERCENT_DECIMALS", blockId: "row-m", field: "matrix.byDifficulty:NB" }),
    );
    cleanup();

    const subjMatrix: BlockMatrix = {
      mode: "SEPARATE",
      unit: "PERCENT",
      basis: "QUESTION",
      gradeEnforcement: "REQUIRED",
      difficultyEnforcement: "REQUIRED",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: "NB", value: 42.5 },
        { code: "TH", value: 57.5 },
      ],
    };
    const smView = renderMath(customPercentSection([100], 40, subjMatrix));
    await user.click(screen.getByText("Phân bổ đối chiếu"));
    const subjNb = screen.getByRole("textbox", { name: "Độ khó: Nhận biết, tỷ lệ" });
    await user.clear(subjNb);
    await user.type(subjNb, "37,55");
    expect(subjNb).toHaveAttribute("aria-invalid", "true");
    expect(document.querySelector("[data-percent-decimals-error]")).toBeInTheDocument();
    expect(blockingOf(smView.section())).toContainEqual(
      expect.objectContaining({ code: "PERCENT_DECIMALS", blockId: null, field: "matrix.byDifficulty:NB" }),
    );
    cleanup();

    const enView = renderMath(customPercentSection([50, 50], 40), { locale: "en" });
    await user.click(openRow("row-1"));
    const enInput = () =>
      within(document.querySelector<HTMLElement>('[data-form-row-editor="row-1"] [data-math-row-panel]')!).getByRole("textbox", {
        name: "Percent of the subject target",
      });
    await user.clear(enInput());
    await user.type(enInput(), "37.55");
    const enAlert = within(document.querySelector<HTMLElement>('[data-form-row-editor="row-1"] [data-math-row-panel]')!).getByRole("alert");
    expect(enAlert).toHaveTextContent(en.exams.tsa.math.rowPercent.problem.decimals);
    expect(VIETNAMESE_TEXT_RE.test(enAlert.textContent ?? "")).toBe(false);

    await user.clear(enInput());
    await user.type(enInput(), "42,5");
    expect(enView.section().blocks[0]!.questionPercent).toBe(42.5);
    expect(enInput()).not.toHaveAttribute("aria-invalid");
  });

  it("đối chứng kỳ cũ (BCA / SP2E): CountPercentInput và ReferenceBlock giữ tỷ lệ cũ và cho phép 2 chữ số thập phân", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithProviders(
      <CountPercentInput label="Dòng BCA" entry="COUNT_OR_PERCENT" total={40} count={10} fieldName="COUNT" onChange={onChange} />,
    );
    await user.type(screen.getByRole("textbox", { name: "Tỷ lệ (%)" }), "30");
    expect(onChange).toHaveBeenLastCalledWith({ count: 12, percent: 30 });
    cleanup();

    const sp2eMatrix: BlockMatrix = {
      mode: "SEPARATE",
      unit: "PERCENT",
      basis: "QUESTION",
      gradeEnforcement: "REFERENCE",
      difficultyEnforcement: "REFERENCE",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: "NB", value: 42.5 },
        { code: "TH", value: 57.5 },
      ],
    };
    const initialSp2e = buildSection("sec-ly", "LY", [block("b1", { questionCount: 40 })], { questionCount: 40, matrix: sp2eMatrix });
    function Sp2eHarness() {
      const [section, setSection] = useState(initialSp2e);
      return (
        <ReferenceBlock
          legacy={false}
          section={section}
          entry={subjectFormFor("SP2E", "LY")!}
          axes={MATH_AXES}
          labels={MATH_LABELS}
          subjectName="Vật lí"
          count={40}
          budgetCount={40}
          rawInputs={createRawInputStore()}
          reference={mathReference()}
          examQuotas={[]}
          topicError={null}
          onChange={(update) => setSection(update)}
        />
      );
    }
    renderWithProviders(<Sp2eHarness />);
    await user.click(screen.getByText("Phân bổ đối chiếu"));
    const cell = screen.getByRole("textbox", { name: "Độ khó: Nhận biết, tỷ lệ" });
    await user.clear(cell);
    await user.type(cell, "37,55");
    expect(cell).toHaveValue("37,55");
    expect(cell).not.toHaveAttribute("aria-invalid");
    expect(document.querySelector("[data-percent-decimals-error]")).toBeNull();
  });
});

describe("đổi đơn vị dòng (Q-T13-1, D-107)", () => {
  const countSection = (counts: Array<number | null>, questionCount: number | null): ExamSection => {
    const base = mathSection("TSA_SUBJECT_TOAN");
    return {
      ...base,
      questionCount,
      blocks: counts.map((value, index) => {
        const next = { ...base.blocks[index % base.blocks.length]!, id: `c-${index + 1}`, name: `Dòng ${index + 1}`, questionCount: value };
        delete next.questionPercent;
        return next;
      }),
    };
  };

  it("công tắc tắt khi mục tiêu chưa có hoặc ≤ 0", () => {
    renderMath(countSection([2, 3], null));
    expect(rowUnitGroup().getByRole("radio", { name: "Số câu" })).toBeDisabled();
    expect(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" })).toBeDisabled();
    cleanup();

    renderMath(countSection([2, 3], 0));
    expect(rowUnitGroup().getByRole("radio", { name: "Số câu" })).toBeDisabled();
    expect(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" })).toBeDisabled();
  });

  it("Số câu → Tỷ lệ %: 20/11/7/2 trên 40 → 50/27,5/17,5/5; 1/1/1 trên 3 → 33,3 × 3 = 99,9 Thiếu 0,1 %; không hộp thoại", async () => {
    const user = userEvent.setup();
    const v40 = renderMath(countSection([20, 11, 7, 2], 40));
    await user.click(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" })).toBeChecked();
    expect(v40.section().blocks.map((b) => [b.questionCount, b.questionPercent])).toEqual([
      [null, 50],
      [null, 27.5],
      [null, 17.5],
      [null, 5],
    ]);
    expect(blockingOf(v40.section())).toEqual([]);
    cleanup();

    const v3 = renderMath(countSection([1, 1, 1], 3));
    await user.click(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(v3.section().blocks.map((b) => b.questionPercent)).toEqual([33.3, 33.3, 33.3]);
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Tỷ lệ dòng 99,9 / 100 %");
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Thiếu 0,1 %");
    expect(blockingOf(v3.section())).toEqual([
      expect.objectContaining({ code: "PERCENT_TOTAL_INVALID", blockId: null, field: "blocks.questionPercent" }),
    ]);
  });

  it("Số câu → Tỷ lệ %: dòng trống, dòng chùm và dòng bỏ qua giữ nguyên", async () => {
    const user = userEvent.setup();
    const base = mathSection("TSA_SUBJECT_TOAN");
    const section: ExamSection = {
      ...base,
      questionCount: 10,
      blocks: [
        { ...base.blocks[0]!, id: "s1", name: "Dòng số", questionCount: 5 },
        { ...base.blocks[1]!, id: "empty", name: "Dòng trống", questionCount: null },
        { ...base.blocks[2]!, id: "set", name: "Dòng chùm", questionType: "QUESTION_SET", questionCount: 3, setCount: 1, setSize: 3 },
        { ...base.blocks[3]!, id: "omit", name: "Dòng bỏ qua", questionCount: 2, omitted: true },
      ],
    };
    section.blocks.forEach((b) => delete b.questionPercent);

    const view = renderMath(section);
    await user.click(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    const after = view.section().blocks;
    expect(after[0]!.questionPercent).toBe(50);
    expect(after[0]!.questionCount).toBeNull();
    expect(after[1]!.questionCount).toBeNull();
    expect(after[1]!.questionPercent).toBeUndefined();
    expect(after[2]!.questionCount).toBe(3);
    expect(after[2]!.questionPercent).toBeUndefined();
    expect(after[3]!.questionCount).toBe(2);
    expect(after[3]!.questionPercent).toBeUndefined();
  });

  it("Tỷ lệ % → Số câu: 60/30/10 % của 10 → 6/3/1, 50/50 % của 9 → 5/4, tổng lệch báo Thiếu/Vượt, không hộp thoại", async () => {
    const user = userEvent.setup();
    const v10 = renderMath(customPercentSection([60, 30, 10], 10));
    await user.click(rowUnitGroup().getByRole("radio", { name: "Số câu" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(rowUnitGroup().getByRole("radio", { name: "Số câu" })).toBeChecked();
    expect(v10.section().blocks.map((b) => b.questionCount)).toEqual([6, 3, 1]);
    expect(v10.section().blocks.every((b) => b.questionPercent === undefined)).toBe(true);
    cleanup();

    const v9 = renderMath(customPercentSection([50, 50], 9));
    await user.click(rowUnitGroup().getByRole("radio", { name: "Số câu" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(v9.section().blocks.map((b) => b.questionCount)).toEqual([5, 4]);
    cleanup();

    const vUnder = renderMath(customPercentSection([60, 30], 10));
    await user.click(rowUnitGroup().getByRole("radio", { name: "Số câu" }));
    expect(vUnder.section().blocks.map((b) => b.questionCount)).toEqual([6, 3]);
    expect(screen.getByTestId("subject-allocated-value")).toHaveTextContent("9 / 10 câu");
    expect(screen.getByText("Thiếu 1 câu")).toBeInTheDocument();
    cleanup();

    const vOver = renderMath(customPercentSection([60, 50], 10));
    await user.click(rowUnitGroup().getByRole("radio", { name: "Số câu" }));
    expect(vOver.section().blocks.map((b) => b.questionCount)).toEqual([6, 5]);
    expect(screen.getByTestId("subject-allocated-value")).toHaveTextContent("11 / 10 câu");
    expect(screen.getByText("Vượt 1 câu")).toBeInTheDocument();
  });

  it("tiếng Anh: công tắc Questions / Percent, không hộp thoại, 99.9 % báo short và vượt báo over không lẫn tiếng Việt", async () => {
    const user = userEvent.setup();
    renderMath(countSection([1, 1, 1], 3), { locale: "en" });
    await user.click(rowUnitGroup("Row question count").getByRole("radio", { name: "Percent" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    const status = screen.getByTestId("row-percent-status");
    expect(status).toHaveTextContent("Row percentages 99.9 / 100%");
    expect(status).toHaveTextContent("0.1% short");
    expect(VIETNAMESE_TEXT_RE.test(status.textContent ?? "")).toBe(false);
    cleanup();

    renderMath(customPercentSection([60, 50], 10), { locale: "en" });
    await user.click(rowUnitGroup("Row question count").getByRole("radio", { name: "Questions" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(screen.getByText("Over by 1 questions")).toBeInTheDocument();
  });

  it("R1-3: gạt Tỷ lệ % → Số câu dọn rawInputs nhập dở (rỗng, abc, 37,55) và mở khóa nút Lưu", async () => {
    const user = userEvent.setup();
    for (const bad of ["", "abc", "37,55"]) {
      const view = renderMath(customPercentSection([60, 40], 10));
      await user.click(openRow("row-1"));
      const input = within(document.querySelector<HTMLElement>('[data-form-row-editor="row-1"] [data-math-row-panel]')!).getByRole(
        "textbox",
        { name: "Tỷ lệ % của mục tiêu môn" },
      );
      await user.clear(input);
      if (bad !== "") await user.type(input, bad);
      expect(blockingOf(view.section(), view.rawInputs)).toContainEqual(
        expect.objectContaining({ code: expect.stringMatching(/^PERCENT_INPUT:/), blockId: "row-1", field: "questionPercent" }),
      );

      await user.click(rowUnitGroup().getByRole("radio", { name: "Số câu" }));
      expect(view.rawInputs.list()).toEqual([]);
      expect(blockingOf(view.section(), view.rawInputs)).toEqual([]);
      cleanup();
    }

    const parts = structuredClone(tsaTemplateWire("TSA_SUBJECT_TOAN").structure.parts) as unknown as Array<Record<string, unknown>>;
    parts[0]!.durationMinutes = 60;
    parts[0]!.maxPoints = null;
    parts[0]!.questionCount = 10;
    parts[0]!.questionCountOnPaper = 10;
    parts[0]!.questionCountRequired = 10;
    const section = (parts[0]!.sections as Array<Record<string, unknown>>)[0]!;
    const blocks = (section.blocks as Array<Record<string, unknown>>).slice(0, 3);
    blocks[0]!.questionPercent = 60;
    blocks[1]!.questionPercent = 30;
    blocks[2]!.questionPercent = 10;
    section.blocks = blocks;
    section.questionCount = 10;

    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts });
    openStructure(`?section=${section.id as string}`);
    await screen.findByTestId("row-percent-status");

    await user.click(openRow(blocks[0]!.id as string));
    const percentInput = within(
      document.querySelector<HTMLElement>(`[data-form-row-editor="${blocks[0]!.id as string}"] [data-math-row-panel]`)!,
    ).getByRole("textbox", { name: "Tỷ lệ % của mục tiêu môn" });
    await user.clear(percentInput);
    await user.type(percentInput, "37,55");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    expect(putCalls(server)).toHaveLength(0);

    await user.click(rowUnitGroup().getByRole("radio", { name: "Số câu" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("R1-3: gạt Số câu → Tỷ lệ % dọn rawInputs nhập dở ở ô Số câu (abc) và mở khóa nút Lưu", async () => {
    const user = userEvent.setup();
    const view = renderMath(countSection([6, 4], 10));
    await user.click(openRow("c-1"));
    const countInput = within(document.querySelector<HTMLElement>('[data-form-row-editor="c-1"]')!).getByRole("textbox", {
      name: /^Số câu/,
    });
    await user.tripleClick(countInput);
    await user.keyboard("abc");
    expect(blockingOf(view.section(), view.rawInputs)).toContainEqual(
      expect.objectContaining({ code: "invalidNumber", blockId: "c-1", field: "COUNT" }),
    );

    await user.click(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" }));
    expect(view.rawInputs.list()).toEqual([]);
    expect(blockingOf(view.section(), view.rawInputs)).toEqual([]);
    cleanup();

    const parts = structuredClone(tsaTemplateWire("TSA_SUBJECT_TOAN").structure.parts) as unknown as Array<Record<string, unknown>>;
    parts[0]!.durationMinutes = 60;
    parts[0]!.maxPoints = null;
    const section = (parts[0]!.sections as Array<Record<string, unknown>>)[0]!;
    const blocks = section.blocks as Array<Record<string, unknown>>;
    const counts = [20, 11, 7, 2];
    blocks.forEach((b, index) => {
      b.questionCount = counts[index]!;
      delete b.questionPercent;
    });

    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_TOAN", parts });
    openStructure(`?section=${section.id as string}`);
    await screen.findByTestId("subject-target-input");

    await user.click(openRow(blocks[0]!.id as string));
    const editorCountInput = within(
      document.querySelector<HTMLElement>(`[data-form-row-editor="${blocks[0]!.id as string}"]`)!,
    ).getByRole("textbox", { name: /^Số câu/ });
    await user.tripleClick(editorCountInput);
    await user.keyboard("abc");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    expect(putCalls(server)).toHaveLength(0);

    await user.click(rowUnitGroup().getByRole("radio", { name: "Tỷ lệ %" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });
});
