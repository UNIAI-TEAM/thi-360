import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { mapExamDetail } from "../api-mapping";
import { ExamPreviewCompliance, ExamPreviewComplianceBanner } from "../components/exam-preview-compliance";
import { ExamPreviewPanel } from "../components/exam-preview-panel";
import { ExamPreviewPaper } from "../components/exam-preview-paper";
import { ExamReviewCheck } from "../components/exam-review-check";
import { complianceLevel, isAtLeastRow, parseCriterion } from "../review-compliance";
import type { PreviewCompliance, PreviewPaper } from "../review-types";
import type { ExamPart } from "../types";
import { checkResultWire, EXAM_ID, EXAM_PATH, examDetailWire, FakeServer } from "./fake-exams-server";
import { block, paperOf, partOf, question, set, single } from "./preview-paper-fixtures";
import { byTextContent } from "./text-content";
import { patchTsaReference } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") =>
    patchTsaReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn(), replace: vi.fn() }) }));

const PREVIEW_PATH = `${EXAM_PATH}/preview`;
const PARTS_TABLIST_LABEL = viMessages.exams.tsa.check.preview.partsLabel;

function tsaPaperWith3Parts(over: { mathLast?: number; mathMinutes?: number; totalMinutes?: number } = {}): PreviewPaper {
  const mathLast = over.mathLast ?? 40;
  const mathMinutes = over.mathMinutes ?? 60;
  const readingFirst = mathLast + 1;
  const readingLast = readingFirst + 19;
  const lyFirst = readingLast + 1;
  const lyLast = lyFirst + 13;
  const hoaFirst = lyLast + 1;
  const hoaLast = hoaFirst + 12;
  const sinhFirst = hoaLast + 1;
  const sinhLast = sinhFirst + 12;
  const totalQuestions = sinhLast;
  const totalMinutes = over.totalMinutes ?? mathMinutes + 30 + 60;

  return {
    totalQuestions,
    totalPoints: totalQuestions,
    totalMinutes,
    sharedDuration: false,
    hasManualGrading: false,
    subjects: [
      { sectionId: "sec-toan", subjectCode: "TOAN", questionCount: mathLast, quotas: [] },
      { sectionId: "sec-van", subjectCode: "VAN", questionCount: 20, quotas: [] },
      { sectionId: "sec-ly", subjectCode: "LY", questionCount: 14, quotas: [] },
      { sectionId: "sec-hoa", subjectCode: "HOA", questionCount: 13, quotas: [] },
      { sectionId: "sec-sinh", subjectCode: "SINH", questionCount: 13, quotas: [] },
    ],
    checks: [],
    knowledgeStats: [],
    parts: [
      partOf({
        partId: "part-math",
        name: "Tư duy Toán học",
        order: 1,
        durationMinutes: mathMinutes,
        firstNumber: 1,
        lastNumber: mathLast,
        points: mathLast,
        maxPoints: mathLast,
        blocks: [
          block({
            blockId: "blk-toan",
            blockName: "Toán học",
            subjectCode: "TOAN",
            firstNumber: 1,
            lastNumber: mathLast,
            questionCount: mathLast,
            items: [single(question(1, { questionId: "q-toan-1", code: "TOAN-01", gradeCode: "G12", difficultyCode: "TH" }))],
          }),
        ],
      }),
      partOf({
        partId: "part-reading",
        name: "Tư duy Đọc hiểu",
        order: 2,
        durationMinutes: 30,
        firstNumber: readingFirst,
        lastNumber: readingLast,
        points: 20,
        maxPoints: 20,
        blocks: [
          block({
            blockId: "blk-van",
            blockName: "Đọc hiểu",
            subjectCode: "VAN",
            questionType: "QUESTION_SET",
            firstNumber: readingFirst,
            lastNumber: readingLast,
            questionCount: 20,
            setCount: 2,
            setSize: 10,
            items: [
              set("set-van-1", [question(readingFirst, { questionId: "q-van-1", code: "VAN-41", gradeCode: "G12", difficultyCode: "NB" })]),
            ],
          }),
        ],
      }),
      partOf({
        partId: "part-science",
        name: "Tư duy Khoa học",
        order: 3,
        durationMinutes: 60,
        firstNumber: lyFirst,
        lastNumber: sinhLast,
        points: 40,
        maxPoints: 40,
        blocks: [
          block({
            blockId: "blk-ly",
            blockName: "Chùm Vật lí",
            subjectCode: "LY",
            questionType: "QUESTION_SET",
            firstNumber: lyFirst,
            lastNumber: lyLast,
            questionCount: 14,
            items: [set("set-ly-1", [question(lyFirst, { questionId: "q-ly-1", code: "LY-61", gradeCode: "G11", difficultyCode: "VD" })])],
          }),
          block({
            blockId: "blk-hoa",
            blockName: "Chùm Hóa học",
            subjectCode: "HOA",
            questionType: "QUESTION_SET",
            firstNumber: hoaFirst,
            lastNumber: hoaLast,
            questionCount: 13,
            items: [set("set-hoa-1", [question(hoaFirst, { questionId: "q-hoa-1", code: "HOA-74", gradeCode: "G11", difficultyCode: "TH" })])],
          }),
          block({
            blockId: "blk-sinh",
            blockName: "Chùm Sinh học",
            subjectCode: "SINH",
            questionType: "QUESTION_SET",
            firstNumber: sinhFirst,
            lastNumber: sinhLast,
            questionCount: 13,
            items: [set("set-sinh-1", [question(sinhFirst, { questionId: "q-sinh-1", code: "SINH-87", gradeCode: "G12", difficultyCode: "NB" })])],
          }),
        ],
      }),
    ],
  };
}

function previewWireFromPaper(paper: PreviewPaper) {
  return {
    examId: EXAM_ID,
    status: "GENERATED",
    version: null,
    seed: 1,
    generatedAt: "2026-12-02T01:00:00Z",
    previewId: "33333333-3333-3333-3333-333333333333",
    path: { pathId: "default", choices: [] },
    compliance: [],
    droppedQuestions: [],
    paper: {
      totalQuestions: paper.totalQuestions,
      totalPoints: paper.totalPoints,
      totalMinutes: paper.totalMinutes,
      sharedDuration: paper.sharedDuration,
      hasManualGrading: paper.hasManualGrading,
      checks: [],
      knowledgeStats: [],
      subjects: paper.subjects.map((subject) => ({
        sectionId: subject.sectionId,
        subjectCode: subject.subjectCode,
        questionCount: subject.questionCount,
        answerQuotas: [],
        byGrade: [],
        byDifficulty: [],
        cells: [],
      })),
      parts: paper.parts.map((part) => ({
        partId: part.partId,
        name: part.name,
        order: part.order,
        durationMinutes: part.durationMinutes,
        firstNumber: part.firstNumber,
        lastNumber: part.lastNumber,
        points: part.points,
        maxPoints: part.maxPoints,
        blocks: part.blocks.map((blk) => ({
          blockId: blk.blockId,
          blockName: blk.blockName,
          subjectCode: blk.subjectCode,
          questionType: blk.questionType,
          manualGrading: blk.manualGrading,
          pointsEach: blk.pointsEach,
          firstNumber: blk.firstNumber,
          lastNumber: blk.lastNumber,
          questionCount: blk.questionCount,
          setCount: blk.setCount,
          setSize: blk.setSize,
          items: blk.items,
        })),
      })),
    },
  };
}

describe("AC-4 (TSA AC 27) & xem trước TSA", () => {
  it("hàng TOPIC_MATRIX:<row>/<mức> mức REFERENCE tên 'Động lượng' required 1 actual 0 hiện lệch tham khảo và không chặn", async () => {
    const paper: PreviewPaper = {
      ...paperOf([partOf({ blocks: [] })]),
      subjects: [{ sectionId: "sec-ly", subjectCode: "LY", questionCount: 14, quotas: [] }],
    };
    const row: PreviewCompliance = {
      criterion: "TOPIC_MATRIX:row-ly-1/TH",
      scope: "SECTION:sec-ly",
      required: 1,
      actual: 0,
      enforcement: "REFERENCE",
      basis: "QUESTION",
      independent: false,
      note: null,
      originalRequired: null,
      topicName: "Động lượng",
    };

    const { container } = renderWithProviders(
      <>
        <ExamPreviewComplianceBanner paper={paper} compliance={[row]} onOpenAllocation={() => {}} />
        <ExamPreviewCompliance paper={paper} compliance={[row]} dropped={[]} />
      </>,
    );

    await screen.findByText("Vật lí");
    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const dataRow = within(table).getAllByRole("row")[1]!;
    expect(within(dataRow).getByText(byTextContent("Động lượng · Thông hiểu"))).toBeInTheDocument();
    expect(within(dataRow).getByText("Động lượng").closest("[data-exam-content]")).not.toBeNull();
    const cells = within(dataRow).getAllByRole("cell");
    expect(cells[3]).toHaveTextContent(viMessages.exams.preview.compliance.requiredAtLeast.replace("{value}", "1"));
    expect(cells[4]).toHaveTextContent("0");
    expect(cells[5]).toHaveTextContent("−1");
    expect(within(dataRow).getByText(viMessages.exams.preview.compliance.result.REFERENCE_DEVIATION)).toBeInTheDocument();

    const headerChip = screen.getByText("1 dòng lệch").closest("[data-tone]");
    expect(headerChip).toHaveAttribute("data-tone", "warning");
    expect(container.querySelector(".border-warning\\/30")).not.toBeNull();
    expect(container.querySelector(".border-danger\\/30")).toBeNull();
  });

  it("R1-2: hàng TOPIC_MATRIX mức REFERENCE required 1 actual 2 với rowId chứa ':' hiện 'Động học · Thông hiểu', Đạt và không banner", async () => {
    const paper: PreviewPaper = {
      ...paperOf([partOf({ blocks: [] })]),
      subjects: [{ sectionId: "sec-ly", subjectCode: "LY", questionCount: 14, quotas: [] }],
    };
    const row: PreviewCompliance = {
      criterion: "TOPIC_MATRIX:ly:row-1/TH",
      scope: "SECTION:sec-ly",
      required: 1,
      actual: 2,
      enforcement: "REFERENCE",
      basis: "QUESTION",
      independent: false,
      note: null,
      originalRequired: null,
      topicName: "Động học",
    };

    const { container } = renderWithProviders(
      <>
        <ExamPreviewComplianceBanner paper={paper} compliance={[row]} onOpenAllocation={() => {}} />
        <ExamPreviewCompliance paper={paper} compliance={[row]} dropped={[]} />
      </>,
    );

    await screen.findByText("Vật lí");
    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const dataRow = within(table).getAllByRole("row")[1]!;
    expect(within(dataRow).getByText(byTextContent("Động học · Thông hiểu"))).toBeInTheDocument();
    expect(within(dataRow).getByText("Động học").closest("[data-exam-content]")).not.toBeNull();
    const cells = within(dataRow).getAllByRole("cell");
    expect(cells[3]).toHaveTextContent(viMessages.exams.preview.compliance.requiredAtLeast.replace("{value}", "1"));
    expect(cells[4]).toHaveTextContent("2");
    expect(cells[5]).toHaveTextContent("+1");
    expect(within(dataRow).getByText(viMessages.exams.preview.compliance.result.OK)).toBeInTheDocument();

    expect(screen.getByText(viMessages.exams.preview.compliance.allPassed)).toBeInTheDocument();
    expect(screen.queryByText(/dòng lệch/)).toBeNull();
    expect(container.querySelector(".border-warning\\/30")).toBeNull();
    expect(container.querySelector(".border-danger\\/30")).toBeNull();
  });

  it("R1-2 unit: parseCriterion, isAtLeastRow và complianceLevel cho TOPIC_MATRIX", () => {
    expect(parseCriterion("TOPIC_MATRIX:ly:row-1/TH")).toEqual({
      kind: "TOPIC_MATRIX",
      rowId: "ly:row-1",
      difficultyCode: "TH",
    });
    expect(parseCriterion("TOPIC_MATRIX:a:b:c/VD")).toEqual({
      kind: "TOPIC_MATRIX",
      rowId: "a:b:c",
      difficultyCode: "VD",
    });
    for (const raw of ["TOPIC_MATRIX:row-only", "TOPIC_MATRIX:/TH", "TOPIC_MATRIX:row-1/", "TOPIC_MATRIX:"]) {
      expect(parseCriterion(raw)).toEqual({ kind: "UNKNOWN", raw });
    }

    const base: PreviewCompliance = {
      criterion: "TOPIC_MATRIX:ly:row-1/TH",
      scope: "SECTION:sec-ly",
      required: 1,
      actual: 2,
      enforcement: "REFERENCE",
      basis: "QUESTION",
      independent: false,
      note: null,
      originalRequired: null,
      topicName: "Động học",
    };
    expect(isAtLeastRow(base)).toBe(true);
    expect(complianceLevel(base)).toBe("OK");
    expect(complianceLevel({ ...base, actual: 0 })).toBe("REFERENCE_DEVIATION");
  });

  it("bộ Đọc hiểu có childConditions: mỗi câu con hiện đúng nhãn kỹ năng theo vị trí ở cả vi và en", async () => {
    const labels = ["Ý chính, chủ đề", "Thông tin chi tiết", "Hoàn thành đoạn tóm tắt"] as const;
    const parts = [
      {
        id: "part-reading",
        order: 1,
        name: "Tư duy Đọc hiểu",
        durationMinutes: 30,
        questionCount: 4,
        questionCountOnPaper: 4,
        questionCountRequired: 4,
        participation: { mode: "ALL", choose: null },
        mode: "FIXED",
        sections: [
          {
            id: "sec-van",
            subjectCode: "VAN",
            questionCount: 4,
            knowledgeScope: null,
            answerQuotas: null,
            matrix: null,
            choiceGroup: null,
            blocks: [
              {
                id: "blk-read",
                name: "Đọc hiểu",
                questionType: "QUESTION_SET",
                questionCount: 4,
                setCount: 1,
                setSize: 4,
                requiredPointsPerQuestion: 1,
                knowledgeScope: null,
                tagCodes: [],
                matrix: null,
                childAnswerType: null,
                templateGroupCode: null,
                answerTypeLocked: false,
                childConditions: [
                  { from: 1, to: 1, nodeIds: [], label: labels[0] },
                  { from: 2, to: 2, nodeIds: [], label: labels[1] },
                  { from: 3, to: 3, nodeIds: [], label: labels[2] },
                ],
              },
            ],
          },
        ],
        options: [],
      },
    ] as unknown as ExamPart[];

    const children = [1, 2, 3, 4].map((num) =>
      question(num, {
        questionId: `q-read-${num}`,
        code: `RD-${num}`,
        gradeCode: "G12",
        difficultyCode: "TH",
      }),
    );
    const paper = paperOf([
      partOf({
        partId: "part-reading",
        name: "Tư duy Đọc hiểu",
        firstNumber: 1,
        lastNumber: 4,
        blocks: [
          block({
            blockId: "blk-read",
            blockName: "Đọc hiểu",
            subjectCode: "VAN",
            questionType: "QUESTION_SET",
            firstNumber: 1,
            lastNumber: 4,
            questionCount: 4,
            setCount: 1,
            setSize: 4,
            items: [set("set-read-1", children)],
          }),
        ],
      }),
    ]);

    const { unmount } = renderWithProviders(<ExamPreviewPaper paper={paper} kind="TSA" parts={parts} />);
    await screen.findByText(/Ngữ văn/);
    for (let i = 0; i < labels.length; i += 1) {
      const article = screen.getByRole("heading", { name: `Câu ${i + 1}` }).closest("article")!;
      expect(within(article).getByText(byTextContent(`Kỹ năng: ${labels[i]}`))).toBeInTheDocument();
      expect(within(article).getByText(labels[i]!).closest("[data-exam-content]")).not.toBeNull();
    }
    const child4Article = screen.getByRole("heading", { name: "Câu 4" }).closest("article")!;
    expect(within(child4Article).queryByText(/^Kỹ năng:/)).toBeNull();
    unmount();

    renderWithProviders(<ExamPreviewPaper paper={paper} kind="TSA" parts={parts} />, { locale: "en", messages: en });
    await screen.findByText(/Literature/);
    for (let i = 0; i < labels.length; i += 1) {
      const article = screen.getByRole("heading", { name: `Question ${i + 1}` }).closest("article")!;
      expect(within(article).getByText(byTextContent(`Skill: ${labels[i]}`))).toBeInTheDocument();
      expect(within(article).getByText(labels[i]!).closest("[data-exam-content]")).not.toBeNull();
    }
  });

  it("thẻ chuyển phần: TSA 3 phần có 3 thẻ, chuyển Toán → Đọc hiểu → Khoa học → Toán giữ mã câu và 0 lần gọi sinh mới", async () => {
    const user = userEvent.setup();
    const paper = tsaPaperWith3Parts();
    const exam = mapExamDetail(
      examDetailWire({
        kind: "TSA",
        scope: "FULL",
        parts: paper.parts.map((part, idx) => ({
          id: part.partId,
          order: idx + 1,
          name: part.name,
          durationMinutes: part.durationMinutes,
          questionCount: part.lastNumber - part.firstNumber + 1,
          participation: { mode: "ALL" },
          sections: [],
        })) as never,
      }),
    );
    const server = new FakeServer().on("POST", PREVIEW_PATH, { status: 200, body: previewWireFromPaper(paper) });
    server.install();

    renderWithProviders(
      <ExamPreviewPanel
        exam={exam}
        check={null}
        initialPathId={null}
        autoGenerate={false}
        version={null}
        onClearVersion={() => {}}
        onShowCheck={() => {}}
      />,
    );

    await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.generate }));
    expect(await screen.findByText("TOAN-01 · v1")).toBeInTheDocument();
    expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(1);

    const tablist = screen.getByRole("tablist", { name: PARTS_TABLIST_LABEL });
    expect(tablist).toHaveAttribute("data-variant", "content");
    const tabs = within(tablist).getAllByRole("tab");
    expect(tabs.map((tab) => tab.textContent)).toEqual(["Tư duy Toán học", "Tư duy Đọc hiểu", "Tư duy Khoa học"]);

    await user.click(within(tablist).getByRole("tab", { name: "Tư duy Đọc hiểu" }));
    expect(await screen.findByText("VAN-41 · v1")).toBeInTheDocument();

    await user.click(within(tablist).getByRole("tab", { name: "Tư duy Khoa học" }));
    expect(await screen.findByText("LY-61 · v1")).toBeInTheDocument();

    await user.click(within(tablist).getByRole("tab", { name: "Tư duy Toán học" }));
    expect(await screen.findByText("TOAN-01 · v1")).toBeInTheDocument();
    expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(1);
  });

  it("kỳ khác (HSA nhiều phần) và TSA một phần không hiện thẻ chuyển phần", () => {
    const multiPart = tsaPaperWith3Parts();
    const { unmount } = renderWithProviders(<ExamPreviewPaper paper={multiPart} kind="HSA" />);
    expect(screen.queryByRole("tablist", { name: PARTS_TABLIST_LABEL })).toBeNull();
    expect(screen.getByRole("heading", { name: /Tư duy Toán học/ })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: /Tư duy Đọc hiểu/ })).toBeInTheDocument();
    unmount();

    const singlePart = paperOf([multiPart.parts[0]!]);
    renderWithProviders(<ExamPreviewPaper paper={singlePart} kind="TSA" />);
    expect(screen.queryByRole("tablist", { name: PARTS_TABLIST_LABEL })).toBeNull();
    expect(screen.getByRole("heading", { name: /Tư duy Toán học/ })).toBeInTheDocument();
  });
});

describe("AC-5 (TSA AC 89): bài TSA FULL Toán 39 câu -> 99 câu, 145 phút", () => {
  it("xem trước đánh số 1–39, 40–59, 60–73/74–86/87–99; tổng 99 câu · 145 phút; bước 4 hiện 99 câu · 145 phút", async () => {
    const user = userEvent.setup();
    const paper = tsaPaperWith3Parts({ mathLast: 39, mathMinutes: 55, totalMinutes: 145 });

    const { unmount } = renderWithProviders(<ExamPreviewPaper paper={paper} kind="TSA" />);
    await screen.findByText(/99 câu · 99 điểm · 145 phút/);
    expect(screen.getByRole("heading", { name: /Tư duy Toán học · câu 1–39 · 55 phút/ })).toBeInTheDocument();

    const tablist = screen.getByRole("tablist", { name: PARTS_TABLIST_LABEL });
    expect(tablist).toHaveAttribute("data-variant", "content");
    await user.click(within(tablist).getByRole("tab", { name: "Tư duy Đọc hiểu" }));
    expect(screen.getByRole("heading", { name: /Tư duy Đọc hiểu · câu 40–59 · 30 phút/ })).toBeInTheDocument();

    await user.click(within(tablist).getByRole("tab", { name: "Tư duy Khoa học" }));
    expect(screen.getByRole("heading", { name: /Tư duy Khoa học · câu 60–99 · 60 phút/ })).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole("heading", { name: /Khối Vật lí · Chùm Vật lí · câu 60–73/ })).toBeInTheDocument(),
    );
    expect(screen.getByRole("heading", { name: /Khối Hóa học · Chùm Hóa học · câu 74–86/ })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: /Khối Sinh học · Chùm Sinh học · câu 87–99/ })).toBeInTheDocument();
    unmount();

    const tsa39Detail = examDetailWire({
      kind: "TSA",
      scope: "FULL",
      questionCount: 99,
      maxScore: 99,
      parts: paper.parts.map((part, idx) => ({
        id: part.partId,
        order: idx + 1,
        name: part.name,
        durationMinutes: part.durationMinutes,
        questionCount: part.lastNumber - part.firstNumber + 1,
        participation: { mode: "ALL" },
        sections: [],
      })) as never,
    });
    const checkWire = {
      ...checkResultWire("VALID"),
      partCount: 3,
      totalPoints: 99,
      printedQuestions: 99,
      maxScore: 99,
      paths: [
        {
          pathId: "default",
          result: "VALID",
          choices: [],
          totalQuestions: 99,
          totalMinutes: 145,
          totalPoints: 99,
          partIds: paper.parts.map((part) => part.partId),
          blocks: [],
          subjects: [],
          selections: [],
          issues: [],
        },
      ],
      groups: [],
      listingCheck: { group: "LISTING", status: "PASS", issues: [] },
    };
    new FakeServer().on("GET", `${EXAM_PATH}/check`, { status: 200, body: checkWire }).install();

    renderWithProviders(<ExamReviewCheck exam={mapExamDetail(tsa39Detail)} onPreview={() => {}} active />);
    const pathsSection = await screen.findByRole("region", { name: "Kết quả theo đường lựa chọn" });
    await user.click(within(pathsSection).getByRole("button", { expanded: false }));
    expect(await screen.findByText("99 câu · 145 phút")).toBeInTheDocument();
  });
});

function renderTsaPreviewPanel(server: FakeServer, paper: PreviewPaper, locale: "vi" | "en" = "vi") {
  const exam = mapExamDetail(
    examDetailWire({
      kind: "TSA",
      scope: "FULL",
      parts: paper.parts.map((part, idx) => ({
        id: part.partId,
        order: idx + 1,
        name: part.name,
        durationMinutes: part.durationMinutes,
        questionCount: part.lastNumber - part.firstNumber + 1,
        participation: { mode: "ALL" },
        sections: [],
      })) as never,
    }),
  );
  server.install();
  return renderWithProviders(
    <ExamPreviewPanel
      exam={exam}
      check={null}
      initialPathId={null}
      autoGenerate={false}
      version={null}
      onClearVersion={() => {}}
      onShowCheck={() => {}}
    />,
    locale === "en" ? { locale: "en", messages: en } : undefined,
  );
}

describe("R3-1: nút sinh đề giữ tên khi đang sinh lại và chặn bấm kép cùng lượt", () => {
  it("lần bấm đầu khi POST /preview đang giữ: nút giữ tên 'Sinh đề xem trước' và aria-busy='true'; nhả thì thành 'Sinh đề thử mới'", async () => {
    const user = userEvent.setup();
    const paper = tsaPaperWith3Parts();
    const server = new FakeServer()
      .on("POST", PREVIEW_PATH, { status: 200, body: previewWireFromPaper(paper) })
      .hold("POST", PREVIEW_PATH);

    renderTsaPreviewPanel(server, paper);

    try {
      await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.generate }));
      await waitFor(() => expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(1));

      const pendingBtn = screen.getByRole("button", { name: viMessages.exams.preview.generate });
      expect(pendingBtn).toHaveAttribute("aria-busy", "true");
      expect(screen.queryByRole("button", { name: viMessages.exams.preview.regenerate })).toBeNull();

      server.release("POST", PREVIEW_PATH);

      const regenerateBtn = await screen.findByRole("button", { name: viMessages.exams.preview.regenerate });
      expect(regenerateBtn).not.toHaveAttribute("aria-busy");
      expect(screen.queryByRole("button", { name: viMessages.exams.preview.generate })).toBeNull();
    } finally {
      server.release("POST", PREVIEW_PATH);
    }
  });

  it.each([
    ["vi", viMessages],
    ["en", en],
  ] as const)(
    "bấm 'Sinh đề thử mới' khi POST /preview đang giữ (%s): nút giữ nguyên tên và aria-busy='true'",
    async (locale, messages) => {
      const user = userEvent.setup();
      const paper = tsaPaperWith3Parts();
      const server = new FakeServer().on("POST", PREVIEW_PATH, { status: 200, body: previewWireFromPaper(paper) });

      renderTsaPreviewPanel(server, paper, locale);

      await user.click(await screen.findByRole("button", { name: messages.exams.preview.generate }));
      const regenerateBtn = await screen.findByRole("button", { name: messages.exams.preview.regenerate });
      expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(1);

      server.hold("POST", PREVIEW_PATH);
      try {
        await user.click(regenerateBtn);
        await waitFor(() => expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(2));

        const pendingRegenerateBtn = screen.getByRole("button", { name: messages.exams.preview.regenerate });
        expect(pendingRegenerateBtn).toHaveAttribute("aria-busy", "true");
        expect(screen.queryByRole("button", { name: messages.exams.preview.generate })).toBeNull();

        server.release("POST", PREVIEW_PATH);

        await waitFor(() =>
          expect(screen.getByRole("button", { name: messages.exams.preview.regenerate })).not.toHaveAttribute("aria-busy"),
        );
      } finally {
        server.release("POST", PREVIEW_PATH);
      }
    },
  );

  it("bấm kép cùng lượt và bấm thêm khi đang pending chỉ gửi đúng 1 POST /preview (cả lần đầu và lần sinh lại)", async () => {
    const paper = tsaPaperWith3Parts();
    const server = new FakeServer()
      .on("POST", PREVIEW_PATH, { status: 200, body: previewWireFromPaper(paper) })
      .hold("POST", PREVIEW_PATH);

    renderTsaPreviewPanel(server, paper);

    try {
      const generateBtn = await screen.findByRole("button", { name: viMessages.exams.preview.generate });
      act(() => {
        fireEvent.click(generateBtn);
        fireEvent.click(generateBtn);
      });

      await waitFor(() => expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(1));
      expect(screen.getByRole("button", { name: viMessages.exams.preview.generate })).toHaveAttribute("aria-busy", "true");

      fireEvent.click(screen.getByRole("button", { name: viMessages.exams.preview.generate }));
      await Promise.resolve();
      expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(1);

      server.release("POST", PREVIEW_PATH);

      const regenerateBtn = await screen.findByRole("button", { name: viMessages.exams.preview.regenerate });
      await waitFor(() => expect(regenerateBtn).not.toHaveAttribute("aria-busy"));

      server.hold("POST", PREVIEW_PATH);
      act(() => {
        fireEvent.click(regenerateBtn);
        fireEvent.click(regenerateBtn);
      });

      await waitFor(() => expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(2));
      expect(screen.getByRole("button", { name: viMessages.exams.preview.regenerate })).toHaveAttribute("aria-busy", "true");

      fireEvent.click(screen.getByRole("button", { name: viMessages.exams.preview.regenerate }));
      await Promise.resolve();
      expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(2);

      server.release("POST", PREVIEW_PATH);

      await waitFor(() =>
        expect(screen.getByRole("button", { name: viMessages.exams.preview.regenerate })).not.toHaveAttribute("aria-busy"),
      );
    } finally {
      server.release("POST", PREVIEW_PATH);
    }
  });

  it("sau lỗi 410 PREVIEW_EXPIRED không có kết quả: nút ở thẻ phạm vi là 'Sinh đề xem trước', không trùng tên với nút ở màn lỗi", async () => {
    const user = userEvent.setup();
    const paper = tsaPaperWith3Parts();
    const server = new FakeServer().on(
      "POST",
      PREVIEW_PATH,
      { status: 200, body: previewWireFromPaper(paper) },
      { status: 410, body: { code: "PREVIEW_EXPIRED", message: "expired" } },
      { status: 200, body: previewWireFromPaper(paper) },
    );

    renderTsaPreviewPanel(server, paper);

    await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.generate }));
    await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.regenerate }));

    expect(await screen.findByRole("heading", { name: viMessages.exams.preview.expired.title })).toBeInTheDocument();

    const scopeCard = screen.getByRole("group", { name: viMessages.exams.preview.scope.label }).parentElement!;
    expect(within(scopeCard).getByRole("button", { name: viMessages.exams.preview.generate })).toBeInTheDocument();
    expect(within(scopeCard).queryByRole("button", { name: viMessages.exams.preview.regenerate })).toBeNull();

    const regenerateButtons = screen.getAllByRole("button", { name: viMessages.exams.preview.regenerate });
    expect(regenerateButtons).toHaveLength(1);

    await user.click(regenerateButtons[0]!);
    expect(await screen.findByText("TOAN-01 · v1")).toBeInTheDocument();
    expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(3);
    expect(within(scopeCard).getByRole("button", { name: viMessages.exams.preview.regenerate })).toBeInTheDocument();
  });

  it("sau lỗi 500 không có kết quả: nút ở thẻ phạm vi là 'Sinh đề xem trước' và sinh lại thành công", async () => {
    const user = userEvent.setup();
    const paper = tsaPaperWith3Parts();
    const server = new FakeServer().on(
      "POST",
      PREVIEW_PATH,
      { status: 200, body: previewWireFromPaper(paper) },
      { status: 500, body: { code: "INTERNAL_ERROR", message: "boom" } },
      { status: 200, body: previewWireFromPaper(paper) },
    );

    renderTsaPreviewPanel(server, paper);

    await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.generate }));
    await user.click(await screen.findByRole("button", { name: viMessages.exams.preview.regenerate }));

    expect(await screen.findByRole("heading", { name: viMessages.exams.preview.errorTitle })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: viMessages.exams.preview.retry })).toBeInTheDocument();

    const scopeCard = screen.getByRole("group", { name: viMessages.exams.preview.scope.label }).parentElement!;
    const scopeGenerateBtn = within(scopeCard).getByRole("button", { name: viMessages.exams.preview.generate });
    expect(scopeGenerateBtn).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: viMessages.exams.preview.regenerate })).toBeNull();

    await user.click(scopeGenerateBtn);
    expect(await screen.findByText("TOAN-01 · v1")).toBeInTheDocument();
    expect(server.calls("POST", PREVIEW_PATH)).toHaveLength(3);
    expect(within(scopeCard).getByRole("button", { name: viMessages.exams.preview.regenerate })).toBeInTheDocument();
  });
});
