import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import vi_ from "@/messages/vi.json";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import { BlockEditor } from "../components/block-editor";
import { BlockMatrixEditor } from "../components/block-matrix-editor";
import { ExamStructureSubjectPanel } from "../components/exam-structure-subject-panel";
import { PracticeReviewSubjectPanel } from "../components/practice-review-subject-panel";
import { difficultyBudget } from "../difficulty-budget";
import { groupSize, ruleUnits } from "../mapid-rules";
import type { BlockMatrix, ExamPart, ExamSection, QuestionBlock } from "../types";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock(import("../queries"), async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    useAvailableQuestions: () => ({ isError: false, data: undefined }) as never,
    useSubjectAvailableQuestions: () => ({ isError: false, data: undefined }) as never,
  };
});

const AXES = {
  grades: reference.grades.slice(0, 2).map((grade) => grade.code),
  difficulties: reference.difficulties.slice(0, 3).map((difficulty) => difficulty.code),
};
const LABELS = {
  grade: (code: string) => reference.grades.find((item) => item.code === code)?.name ?? code,
  difficulty: (code: string) => reference.difficulties.find((item) => item.code === code)?.name ?? code,
};
const REF = reference as unknown as ContentReference;

const percentDifficulty = (values: Record<string, number>): BlockMatrix => ({
  mode: "SEPARATE",
  unit: "PERCENT",
  cells: [],
  byGrade: [],
  byDifficulty: Object.entries(values).map(([code, value]) => ({ code, value })),
});

function makePercentBlock(id: string, percent: number, over: Partial<QuestionBlock> = {}): QuestionBlock {
  return {
    id,
    name: `Nhóm ${id}`,
    questionType: "SINGLE_CHOICE",
    questionCount: null,
    questionPercent: percent,
    setCount: null,
    setSize: null,
    requiredPointsPerQuestion: null,
    knowledgeScope: null,
    tagCodes: [],
    matrix: percentDifficulty({ [AXES.difficulties[0]!]: 100 }),
    childAnswerType: null,
    templateGroupCode: null,
    answerTypeLocked: false,
    ...over,
  };
}

function makeTsaMathSection(blocks: QuestionBlock[], matrix: BlockMatrix | null = null): ExamSection {
  return {
    id: "sec-tsa-toan",
    subjectCode: "TOAN",
    questionCount: 9,
    knowledgeScope: null,
    answerQuotas: null,
    matrix,
    choiceGroup: null,
    blocks,
  };
}

function makePart(section: ExamSection): ExamPart {
  return {
    id: "part-1",
    order: 1,
    name: "Tư duy Toán học",
    durationMinutes: 60,
    questionCount: section.questionCount ?? 0,
    questionCountOnPaper: section.questionCount ?? 0,
    questionCountRequired: section.questionCount ?? 0,
    participation: { mode: "ALL", choose: null },
    mode: "FIXED",
    sections: [section],
    options: [],
  };
}

function makeContext(section: ExamSection) {
  const part = makePart(section);
  return { part, option: null, section, location: { partId: part.id, optionId: null, sectionId: section.id } };
}

describe("AC-11 render trực tiếp các màn đọc số câu dòng", () => {
  it("BlockEditor SINGLE_CHOICE 50/50 trên 9: không hiện ownMatrixNeedsCount, mẫu số ma trận dòng là 5 và 4, không thêm nhãn điểm", async () => {
    const user = userEvent.setup();
    const rowA = makePercentBlock("a", 50);
    const rowB = makePercentBlock("b", 50);
    const section = makeTsaMathSection([rowA, rowB]);

    const first = renderWithProviders(
      <BlockEditor
        block={rowA}
        section={section}
        subjectCode="TOAN"
        locationText="Phần 1 · Toán · nhóm 1 / 2"
        position={1}
        siblingCount={2}
        axes={AXES}
        labels={LABELS}
        reference={REF}
        examKind="TSA"
        scoringDefaults={null}
        competencies={[]}
        onChange={() => undefined}
        onMove={() => undefined}
        onRemove={() => undefined}
        onOpenSection={() => undefined}
      />,
    );
    expect(screen.queryByText(vi_.exams.structure.block.ownMatrixNeedsCount)).not.toBeInTheDocument();
    expect(screen.queryByText(/tối đa .* điểm/)).not.toBeInTheDocument();
    await user.click(screen.getByText(vi_.exams.structure.block.ownMatrix));
    expect(screen.getByText("Theo độ khó: Đã phân bổ 5 / 5 câu")).toBeInTheDocument();
    expect(screen.getByText("Theo khối lớp: Đã phân bổ 0 / 5 câu")).toBeInTheDocument();
    first.unmount();

    renderWithProviders(
      <BlockEditor
        block={rowB}
        section={section}
        subjectCode="TOAN"
        locationText="Phần 1 · Toán · nhóm 2 / 2"
        position={2}
        siblingCount={2}
        axes={AXES}
        labels={LABELS}
        reference={REF}
        examKind="TSA"
        scoringDefaults={null}
        competencies={[]}
        onChange={() => undefined}
        onMove={() => undefined}
        onRemove={() => undefined}
        onOpenSection={() => undefined}
      />,
    );
    expect(screen.queryByText(vi_.exams.structure.block.ownMatrixNeedsCount)).not.toBeInTheDocument();
    expect(screen.queryByText(/tối đa .* điểm/)).not.toBeInTheDocument();
    await user.click(screen.getByText(vi_.exams.structure.block.ownMatrix));
    expect(screen.getByText("Theo độ khó: Đã phân bổ 4 / 4 câu")).toBeInTheDocument();
    expect(screen.getByText("Theo khối lớp: Đã phân bổ 0 / 4 câu")).toBeInTheDocument();
  });

  it("BlockEditor TRUE_FALSE 50/50 trên 9 (4 ý, 1 điểm): hiện đúng số câu, số ý và điểm tối đa ở vi và en", () => {
    const rowA = makePercentBlock("a", 50, {
      questionType: "TRUE_FALSE",
      itemShape: { statements: 4 },
      requiredPointsPerQuestion: 1,
    });
    const rowB = makePercentBlock("b", 50, {
      questionType: "TRUE_FALSE",
      itemShape: { statements: 4 },
      requiredPointsPerQuestion: 1,
    });
    const section = makeTsaMathSection([rowA, rowB]);

    for (const [locale, messages, expectedA, expectedB] of [
      ["vi", vi_, "5 câu · 20 ý · tối đa 5 điểm", "4 câu · 16 ý · tối đa 4 điểm"],
      ["en", en, "5 questions · 20 statements · up to 5 points", "4 questions · 16 statements · up to 4 points"],
    ] as const) {
      const a = renderWithProviders(
        <BlockEditor
          block={rowA}
          section={section}
          subjectCode="TOAN"
          locationText="Toán · 1 / 2"
          position={1}
          siblingCount={2}
          axes={AXES}
          labels={LABELS}
          reference={REF}
          examKind="TSA"
          scoringDefaults={null}
          competencies={[]}
          onChange={() => undefined}
          onMove={() => undefined}
          onRemove={() => undefined}
          onOpenSection={() => undefined}
        />,
        { locale, messages },
      );
      expect(screen.getByText(expectedA)).toBeInTheDocument();
      a.unmount();

      const b = renderWithProviders(
        <BlockEditor
          block={rowB}
          section={section}
          subjectCode="TOAN"
          locationText="Toán · 2 / 2"
          position={2}
          siblingCount={2}
          axes={AXES}
          labels={LABELS}
          reference={REF}
          examKind="TSA"
          scoringDefaults={null}
          competencies={[]}
          onChange={() => undefined}
          onMove={() => undefined}
          onRemove={() => undefined}
          onOpenSection={() => undefined}
        />,
        { locale, messages },
      );
      expect(screen.getByText(expectedB)).toBeInTheDocument();
      b.unmount();
    }
  });

  it("ExamStructureSubjectPanel 50/50 và 50/40 trên 9: ma trận môn giữ mẫu số 9, không thành '—'", () => {
    const subjectMatrix = percentDifficulty({ [AXES.difficulties[0]!]: 100 });
    const full = makeTsaMathSection([makePercentBlock("a", 50), makePercentBlock("b", 50)], subjectMatrix);
    const fullRender = renderWithProviders(
      <ExamStructureSubjectPanel
        context={makeContext(full)}
        subjectName="Toán"
        axes={AXES}
        labels={LABELS}
        reference={REF}
        onChange={() => undefined}
        onSelectBlock={() => undefined}
        onAddBlock={() => undefined}
        examId="exam-1"
      />,
    );
    expect(screen.getByText("Theo độ khó: Đã phân bổ 9 / 9 câu")).toBeInTheDocument();
    expect(screen.queryByText(/Đã phân bổ — \/ —/)).not.toBeInTheDocument();
    fullRender.unmount();

    const short = makeTsaMathSection([makePercentBlock("a", 50), makePercentBlock("b", 40)], subjectMatrix);
    renderWithProviders(
      <ExamStructureSubjectPanel
        context={makeContext(short)}
        subjectName="Toán"
        axes={AXES}
        labels={LABELS}
        reference={REF}
        onChange={() => undefined}
        onSelectBlock={() => undefined}
        onAddBlock={() => undefined}
        examId="exam-1"
      />,
    );
    expect(screen.getByText("Theo độ khó: Đã phân bổ 9 / 9 câu")).toBeInTheDocument();
    expect(screen.queryByText(/Đã phân bổ — \/ —/)).not.toBeInTheDocument();
  });

  it("PracticeReviewSubjectPanel một nhóm 10 câu: ma trận hiện mẫu số 10", async () => {
    const user = userEvent.setup();
    const section: ExamSection = {
      id: "sec-review",
      subjectCode: "TOAN",
      questionCount: 10,
      knowledgeScope: null,
      answerQuotas: null,
      matrix: {
        mode: "SEPARATE",
        unit: "COUNT",
        cells: [],
        byGrade: [],
        byDifficulty: [{ code: AXES.difficulties[0]!, value: 10 }],
      },
      choiceGroup: null,
      blocks: [
        {
          id: "blk-review",
          name: "Nhóm duy nhất",
          questionType: "SINGLE_CHOICE",
          questionCount: 10,
          setCount: null,
          setSize: null,
          requiredPointsPerQuestion: null,
          knowledgeScope: null,
          tagCodes: [],
          matrix: null,
          childAnswerType: null,
          templateGroupCode: null,
          answerTypeLocked: false,
        },
      ],
    };
    renderWithProviders(
      <PracticeReviewSubjectPanel
        context={makeContext(section)}
        subjectName="Toán"
        axes={AXES}
        labels={LABELS}
        reference={REF}
        onChange={() => undefined}
        step1Count={10}
        examId="exam-review"
        minutes={20}
        maxScore={10}
      />,
    );
    await user.click(screen.getByText(vi_.exams.reviewExam.more));
    await user.click(screen.getByText(vi_.exams.reviewExam.distribution));
    expect(screen.getByText("Theo độ khó: Đã phân bổ 10 / 10 câu")).toBeInTheDocument();
  });

  it("BlockMatrixEditor SEPARATE với questionCount = null: mẫu số, quy đổi và tổng quy đổi hiện '—', giữ 60+40=100% và 0 nhập rõ, tắt nút đổi đơn vị, mở lại khi có mẫu số", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const matrix: BlockMatrix = {
      mode: "SEPARATE",
      unit: "PERCENT",
      cells: [],
      byGrade: [],
      byDifficulty: [
        { code: AXES.difficulties[0]!, value: 60 },
        { code: AXES.difficulties[1]!, value: 40 },
        { code: AXES.difficulties[2]!, value: 0 },
      ],
    };
    const baseBlock = makePercentBlock("a", 50, { matrix });
    const view = renderWithProviders(
      <BlockMatrixEditor
        block={{ ...baseBlock, matrix, questionCount: null }}
        axes={AXES}
        labels={LABELS}
        competencies={[]}
        onChange={onChange}
        available={undefined}
        availableState="loading"
        dimensions={["DIFFICULTY"]}
      />,
    );

    const recInput = screen.getByRole("textbox", { name: `${LABELS.difficulty(AXES.difficulties[0]!)} · tỷ lệ phần trăm` });
    const compInput = screen.getByRole("textbox", { name: `${LABELS.difficulty(AXES.difficulties[1]!)} · tỷ lệ phần trăm` });
    const appInput = screen.getByRole("textbox", { name: `${LABELS.difficulty(AXES.difficulties[2]!)} · tỷ lệ phần trăm` });
    expect(recInput).toHaveValue("60");
    expect(compInput).toHaveValue("40");
    expect(appInput).toHaveValue("0");
    expect(appInput).toBeEnabled();

    const diffRegion = screen.getByRole("region", { name: "Theo độ khó" });
    const footerCells = within(diffRegion).getAllByRole("cell");
    expect(footerCells.some((cell) => cell.textContent?.includes("100%"))).toBe(true);
    expect(within(diffRegion).getAllByText("—").length).toBeGreaterThanOrEqual(4);

    expect(screen.getByText("Theo độ khó: Đã phân bổ — / — câu")).toBeInTheDocument();
    expect(screen.getByRole("meter")).toHaveAttribute("aria-valuetext", "— trên — câu");
    expect(screen.queryByText("Khớp số câu của khối")).not.toBeInTheDocument();

    const unitGroup = screen.getByRole("group", { name: "Nhập theo" });
    const countRadio = within(unitGroup).getByRole("radio", { name: "Số câu" });
    expect(countRadio).toBeDisabled();
    await user.click(countRadio);
    expect(onChange).not.toHaveBeenCalled();

    await user.clear(appInput);
    await user.type(appInput, "5");
    expect(onChange).toHaveBeenCalled();

    view.rerender(
      <BlockMatrixEditor
        block={{ ...baseBlock, matrix, questionCount: 5 }}
        axes={AXES}
        labels={LABELS}
        competencies={[]}
        onChange={onChange}
        available={undefined}
        availableState="loading"
        dimensions={["DIFFICULTY"]}
      />,
    );
    expect(screen.getByText("Theo độ khó: Đã phân bổ 5 / 5 câu")).toBeInTheDocument();
    expect(screen.getByText("3 → 3")).toBeInTheDocument();
    expect(screen.getByText("2 → 2")).toBeInTheDocument();
  });

  it("BlockMatrixEditor COMBINED với questionCount = null: chú thích quy đổi, ô quy đổi và tổng hàng hiện '—', tổng đầu vào giữ 100%", () => {
    const matrix: BlockMatrix = {
      mode: "COMBINED",
      unit: "PERCENT",
      cells: [
        { gradeCode: AXES.grades[0]!, difficultyCode: AXES.difficulties[0]!, value: 60 },
        { gradeCode: AXES.grades[0]!, difficultyCode: AXES.difficulties[1]!, value: 40 },
        { gradeCode: AXES.grades[0]!, difficultyCode: AXES.difficulties[2]!, value: 0 },
      ],
      byGrade: [],
      byDifficulty: [],
    };
    renderWithProviders(
      <BlockMatrixEditor
        block={{ ...makePercentBlock("a", 50, { matrix }), matrix, questionCount: null }}
        axes={AXES}
        labels={LABELS}
        competencies={[]}
        onChange={() => undefined}
        available={undefined}
        availableState="loading"
      />,
    );

    expect(screen.getByText("Quy đổi thành số câu · khối — câu")).toBeInTheDocument();
    expect(screen.getByText("Lấy phần nguyên: tổng được — câu, còn thiếu —.")).toBeInTheDocument();
    expect(screen.getByText("Phân phần còn thiếu cho mục có phần thập phân lớn nhất (—); bằng nhau thì theo thứ tự hiển thị.")).toBeInTheDocument();
    expect(screen.getByText("Đã phân bổ — / — câu")).toBeInTheDocument();
    const convRegion = screen.getByRole("region", { name: "Số câu sau quy đổi, khối — câu" });
    expect(within(convRegion).getAllByText("—").length).toBeGreaterThanOrEqual(8);
  });

  it("ngân sách độ khó và ngân sách MAPID của dòng tỷ lệ 50/50 trên 9 dùng số đã giải 5 và 4", () => {
    const rowA = makePercentBlock("a", 50, { matrix: percentDifficulty({ [AXES.difficulties[0]!]: 100 }) });
    const rowB = makePercentBlock("b", 50, { matrix: percentDifficulty({ [AXES.difficulties[0]!]: 100 }) });
    const section = makeTsaMathSection([rowA, rowB], percentDifficulty({ [AXES.difficulties[0]!]: 100 }));

    const budget = difficultyBudget(section, 9, AXES);
    expect(budget.levels.find((item) => item.code === AXES.difficulties[0])?.allocated).toBe(9);
    expect(budget.declaredRows).toBe(2);

    expect(ruleUnits(section, { groupId: "a" })).toBe(5);
    expect(ruleUnits(section, { groupId: "b" })).toBe(4);
    expect(groupSize(section, rowA).units).toBe(5);
    expect(groupSize(section, rowB).units).toBe(4);
  });
});
