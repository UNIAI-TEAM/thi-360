import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import type { ContentReference } from "@/features/content/types";
import { difficultyBudget } from "../difficulty-budget";
import { computeAllocation } from "../matrix";
import type { KindPanelProps, KindPanels } from "../subject-forms/kind-panel-types";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { ReferenceBlock } from "../subject-forms/reference-block";
import { subjectFormFor } from "../subject-forms/registry";
import { RowEditor } from "../subject-forms/row-editor";
import { RowListForm } from "../subject-forms/row-list-form";
import { subjectAllocation } from "../subject-matrix";
import type { BlockMatrix, ExamKindStructureRules, ExamSection } from "../types";
import { block, part as buildPart, section as buildSection } from "./subject-form-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

const AXES = { grades: ["G10", "G11"], difficulties: ["A", "B"] };
const LABELS = { grade: (c: string) => c, difficulty: (c: string) => c };
const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

const EmptyPanel = () => null;

function injectedPanels(MatrixUnit: (props: KindPanelProps) => React.ReactNode): KindPanels {
  return {
    TSA: {
      TOAN: {
        SectionHeaderPanel: EmptyPanel,
        RowPanel: EmptyPanel,
        rowRules: [],
        AnswerQuotas: EmptyPanel,
        MatrixUnit,
      },
    },
  };
}

describe("AC-12 (a, b): ReferenceBlock unitSwitch và điểm cắm tsa/matrix-unit", () => {
  it("(a) ReferenceBlock với unitSwitch='none' không vẽ công tắc inline; mặc định 'inline' quy 6/15/19 trên 40 → 15/38/47", async () => {
    const user = userEvent.setup();
    const matrix: BlockMatrix = {
      mode: "SEPARATE",
      unit: "COUNT",
      basis: "QUESTION",
      gradeEnforcement: "REFERENCE",
      difficultyEnforcement: "REFERENCE",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: "EASY", value: 6 },
        { code: "MED", value: 15 },
        { code: "HARD", value: 19 },
      ],
    };
    const axes = { grades: ["G10"], difficulties: ["EASY", "MED", "HARD"] };
    let latestSection: ExamSection = buildSection("sec-1", "LY", [block("b1", { questionCount: 40 })], {
      questionCount: 40,
      matrix,
    });
    const entrySp2e = subjectFormFor("SP2E", "LY")!;
    const entryTsa = subjectFormFor("TSA", "TOAN")!;

    const tsaRender = renderWithProviders(
      <ReferenceBlock
        legacy={false}
        section={latestSection}
        entry={entryTsa}
        axes={axes}
        labels={LABELS}
        subjectName="Toán"
        count={40}
        budgetCount={40}
        rawInputs={createRawInputStore()}
        reference={reference as unknown as ContentReference}
        examQuotas={[]}
        topicError={null}
        unitSwitch="none"
        onChange={() => undefined}
      />,
    );
    expect(screen.queryByRole("group", { name: "Đơn vị nhập" })).toBeNull();
    tsaRender.unmount();

    const sp2eRender = renderWithProviders(
      <ReferenceBlock
        legacy={false}
        section={latestSection}
        entry={entrySp2e}
        axes={axes}
        labels={LABELS}
        subjectName="Vật lí"
        count={40}
        budgetCount={40}
        rawInputs={createRawInputStore()}
        reference={reference as unknown as ContentReference}
        examQuotas={[]}
        topicError={null}
        onChange={(updater) => {
          latestSection = updater(latestSection);
        }}
      />,
    );
    expect(screen.getByRole("group", { name: "Đơn vị nhập" })).toBeInTheDocument();
    await user.click(screen.getByRole("radio", { name: "Tỷ lệ" }));
    expect(latestSection.matrix?.unit).toBe("PERCENT");
    expect(latestSection.matrix?.byDifficulty.map((d) => d.value)).toEqual([15, 38, 47]);
    sp2eRender.unmount();
  });

  it("(b) RowListForm tiêm registry kiểm thử (không đọc registry sản phẩm): rỗng không có công tắc, tiêm nút hiện đúng nút ở điểm cắm", () => {
    const sec = buildSection("sec-toan", "TOAN", [block("b1", { questionCount: 40 })], {
      questionCount: 40,
      matrix: {
        mode: "SEPARATE",
        unit: "PERCENT",
        cells: [],
        byGrade: [],
        byDifficulty: [
          { code: "A", value: 50 },
          { code: "B", value: 50 },
        ],
      },
    });
    const partData = buildPart("p1", [sec]);
    const baseProps = {
      context: { part: partData, option: null, section: sec, location: { partId: "p1", optionId: null, sectionId: "sec-toan" } },
      subjectName: "Toán học",
      axes: AXES,
      labels: LABELS,
      reference: reference as unknown as ContentReference,
      onChange: () => undefined,
      examId: "exam-1",
      examKind: "TSA",
      rawInputs: createRawInputStore(),
      rules: TSA_RULES,
      scope: "FULL" as const,
    };

    const withEmpty = renderWithProviders(<RowListForm {...baseProps} kindPanels={injectedPanels(EmptyPanel)} />);
    const refEmpty = document.querySelector<HTMLElement>("[data-reference-block]")!;
    expect(within(refEmpty).queryByRole("group", { name: "Đơn vị nhập" })).toBeNull();
    expect(within(refEmpty).queryByRole("button", { name: "Công tắc đơn vị giả" })).toBeNull();
    withEmpty.unmount();

    const FakeUnitButton = () => (
      <button type="button" data-testid="fake-matrix-unit-btn">
        Công tắc đơn vị giả
      </button>
    );
    renderWithProviders(<RowListForm {...baseProps} kindPanels={injectedPanels(FakeUnitButton)} />);
    const refWithBtn = document.querySelector<HTMLElement>("[data-reference-block]")!;
    expect(within(refWithBtn).queryByRole("group", { name: "Đơn vị nhập" })).toBeNull();
    expect(within(refWithBtn).getByRole("button", { name: "Công tắc đơn vị giả" })).toBeInTheDocument();
  });
});

describe("AC-12 (c, d): hòa phần dư theo thứ tự lưu ở TSA vs theo trục ở 9 kỳ", () => {
  const tieMatrix = (first: "A" | "B", second: "A" | "B"): BlockMatrix => ({
    mode: "SEPARATE",
    unit: "PERCENT",
    cells: [],
    byGrade: [],
    byDifficulty: [
      { code: first, value: 50 },
      { code: second, value: 50 },
    ],
  });

  it("(c) ma trận môn [B:50, A:50] trục [A, B] mẫu số 3: TSA cho B=2, A=1 khớp difficultyBudget; 9 kỳ cho A=2, B=1", () => {
    const mBA = tieMatrix("B", "A");
    const mAB = tieMatrix("A", "B");

    expect(computeAllocation({ questionCount: 3, matrix: mBA }, AXES, "stored").byDifficulty).toEqual([1, 2]);
    expect(computeAllocation({ questionCount: 3, matrix: mAB }, AXES, "stored").byDifficulty).toEqual([2, 1]);
    expect(computeAllocation({ questionCount: 3, matrix: mBA }, AXES, "axes").byDifficulty).toEqual([2, 1]);

    const sec = buildSection("sec-toan", "TOAN", [block("b1", { questionCount: 3, matrix: mBA })], {
      questionCount: 3,
      matrix: mBA,
    });
    const budget = difficultyBudget(sec, 3, AXES);
    expect(budget.levels.map((l) => [l.code, l.subject, l.allocated])).toEqual([
      ["A", 1, 1],
      ["B", 2, 2],
    ]);

    const allocTsa = subjectAllocation(sec, AXES, 3, { kindHasRules: true, order: "stored" });
    expect(allocTsa.difficulties?.map((d) => [d.key, d.quota, d.allocated])).toEqual([
      ["A", 1, 1],
      ["B", 2, 2],
    ]);

    const allocLegacy = subjectAllocation(sec, AXES, 3);
    expect(allocLegacy.difficulties?.map((d) => [d.key, d.quota, d.allocated])).toEqual([
      ["A", 2, 2],
      ["B", 1, 1],
    ]);

    renderWithProviders(
      <ReferenceBlock
        legacy={false}
        section={sec}
        entry={subjectFormFor("TSA", "TOAN")!}
        axes={AXES}
        labels={LABELS}
        subjectName="Toán"
        count={3}
        budgetCount={3}
        rawInputs={createRawInputStore()}
        reference={reference as unknown as ContentReference}
        examQuotas={[]}
        topicError={null}
        unitSwitch="none"
        onChange={() => undefined}
      />,
    );
    const diffDim = document.querySelector<HTMLElement>('[data-reference-dimension="DIFFICULTY"]')!;
    const rowA = within(diffDim).getByRole("rowheader", { name: "A" }).closest("tr")!;
    const rowB = within(diffDim).getByRole("rowheader", { name: "B" }).closest("tr")!;
    expect(rowA).toHaveTextContent("1 câu");
    expect(rowB).toHaveTextContent("2 câu");
  });

  // Ca phụ thuộc Worker B thêm prop `order` vào `block-matrix-editor.tsx`: chạy sau khi ghép Worker B.
  it("(d) ma trận dòng trong RowEditor [B:50, A:50] mẫu số 3: cặp TSA hiện B=2, A=1; cặp 9 kỳ hiện A=2", async () => {
    const mBA = tieMatrix("B", "A");
    const row = block("b1", { questionCount: 3, matrix: mBA });
    const sec = buildSection("sec", "TOAN", [row], { questionCount: 3, matrix: mBA });
    expect(difficultyBudget(sec, 3, AXES).levels.map((l) => [l.code, l.allocated])).toEqual([
      ["A", 1],
      ["B", 2],
    ]);

    const tsaRender = renderWithProviders(
      <RowEditor
        block={row}
        section={sec}
        kindCode="TSA"
        entry={subjectFormFor("TSA", "TOAN")!}
        position={1}
        total={1}
        context={{ scope: "FULL", reviewMode: false, template: null }}
        template={null}
        axes={AXES}
        labels={LABELS}
        reference={reference as unknown as ContentReference}
        topicError={null}
        onChange={() => undefined}
        onRules={() => undefined}
        onClose={() => undefined}
        focusNonce={0}
        focusField={null}
        sectionCount={3}
        budgetCount={3}
        rawInputs={createRawInputStore()}
        split={{ status: "HIDDEN" }}
        onSplit={() => undefined}
        rules={TSA_RULES}
      />,
    );
    const tsaDiff = document.querySelector<HTMLElement>('[data-condition="difficulty"]')!;
    const tsaRowA = within(tsaDiff).getByRole("rowheader", { name: "A" }).closest("tr")!;
    const tsaRowB = within(tsaDiff).getByRole("rowheader", { name: "B" }).closest("tr")!;
    await waitFor(() => expect(tsaRowB).toHaveTextContent(/→\s*2(?!\d)/));
    expect(tsaRowA).toHaveTextContent(/→\s*1(?!\d)/);
    tsaRender.unmount();

    const sp2eRender = renderWithProviders(
      <RowEditor
        block={row}
        section={sec}
        kindCode="SP2E"
        entry={subjectFormFor("SP2E", "LY")!}
        position={1}
        total={1}
        context={{ scope: "FULL", reviewMode: false, template: null }}
        template={null}
        axes={AXES}
        labels={LABELS}
        reference={reference as unknown as ContentReference}
        topicError={null}
        onChange={() => undefined}
        onRules={() => undefined}
        onClose={() => undefined}
        focusNonce={0}
        focusField={null}
        sectionCount={3}
        budgetCount={3}
        rawInputs={createRawInputStore()}
        split={{ status: "HIDDEN" }}
        onSplit={() => undefined}
      />,
    );
    const sp2eDiff = document.querySelector<HTMLElement>('[data-condition="difficulty"]')!;
    const sp2eRowA = within(sp2eDiff).getByRole("rowheader", { name: "A" }).closest("tr")!;
    const sp2eRowB = within(sp2eDiff).getByRole("rowheader", { name: "B" }).closest("tr")!;
    expect(sp2eRowA).toHaveTextContent(/→\s*2(?!\d)/);
    expect(sp2eRowB).toHaveTextContent(/→\s*1(?!\d)/);
    sp2eRender.unmount();
  });
});
