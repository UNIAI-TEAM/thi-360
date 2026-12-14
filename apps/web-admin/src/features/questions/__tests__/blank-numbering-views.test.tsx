import { waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { ExamPreviewPaper } from "@/features/exams/components/exam-preview-paper";
import type { PreviewPaper, PreviewQuestion } from "@/features/exams/review-types";
import { QuestionPreview } from "@/features/question-import/components/question-preview";
import type { ImportQuestionDraft, ImportRowResult } from "@/features/question-import/types";
import { renderWithProviders } from "@/test/render";
import { createRef } from "react";
import { QuestionBodyView } from "../components/question-detail-body";
import { QuestionVersionsCompare } from "../components/question-versions-compare";
import type { QuestionVersion } from "../editor-types";
import { QuestionPlayer } from "../preview/question-player";
import { emptyAnswer } from "../preview/grading";
import type { QuestionDetail } from "../types";
import { fixtureAll } from "./api-fixtures";
import { renderEn } from "./editor-test-kit";

vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/q-0001",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

const PASSAGE =
  '<p>The word was <span class="blank" data-blank="1"></span> by Crutzen. It began <span class="blank" data-blank="2"></span> years ago.</p>';

async function expectBlanks(expected: string[], container: HTMLElement = document.body) {
  await waitFor(() => {
    const blanks = [...container.querySelectorAll(".blank")].map((node) => node.textContent);
    expect(blanks).toEqual(expected);
  });
}

function set(): QuestionDetail {
  const base = fixtureAll().find((question) => question.type === "QUESTION_SET");
  if (!base) throw new Error("fixture has no QUESTION_SET");
  return {
    ...base,
    content: PASSAGE,
    body: { type: "QUESTION_SET", passage: PASSAGE, childIds: base.children.map((child) => child.id) },
  };
}

function makeVersion(version: number, content: string, passage = "<p>Plain</p>"): QuestionVersion {
  const question = set();
  return {
    version,
    state: "SUPERSEDED",
    savedAt: "2026-11-17T00:00:00Z",
    savedBy: { id: "u1", name: "A" } as QuestionVersion["savedBy"],
    attemptCount: 0,
    snapshot: {
      subjectCode: question.subjectCode,
      gradeCode: question.gradeCode,
      difficultyCode: question.difficultyCode,
      competencyCode: question.competencyCode,
      knowledge: question.knowledge,
      tagCodes: question.tagCodes,
      content,
      body: { ...(question.body as Extract<QuestionDetail["body"], { type: "QUESTION_SET" }>), passage },
      solution: question.solution,
      commonMistakes: question.commonMistakes,
      attachmentIds: question.attachmentIds,
      children: question.children,
    },
  };
}

function makePreviewChild(id: string, number: number, originalNumber: number): PreviewQuestion {
  return {
    number,
    questionId: id,
    code: `Q-${number}`,
    version: 1,
    simulated: false,
    type: "SINGLE_CHOICE",
    gradeCode: "G12",
    difficultyCode: "NB",
    knowledge: null,
    points: 1,
    content: `<p>Câu con ${number}</p>`,
    options: [
      { id: `${id}-a`, content: "<p>A</p>", correct: true },
      { id: `${id}-b`, content: "<p>B</p>", correct: false },
    ],
    answer: null,
    solution: null,
    rubric: null,
    body: {
      type: "SINGLE_CHOICE",
      options: [
        { id: `${id}-a`, content: "<p>A</p>", correct: true },
        { id: `${id}-b`, content: "<p>B</p>", correct: false },
      ],
    },
    originalNumber,
    optionOrder: null,
    originalOptionOrder: null,
    assignedTopicQuotaIds: [],
  };
}

describe("số chỗ trống: 1, 2, 3… ở Ngân hàng và theo displayNo câu con ở đề thi", () => {
  it("chi tiết câu hỏi và hộp xem phiên bản (QuestionBodyView) đánh 1, 2", async () => {
    renderEn(<QuestionBodyView question={set()} />);
    await expectBlanks(["(1) ____", "(2) ____"]);
  });

  it("xem trước câu hỏi lẻ (QuestionPlayer) đánh 1, 2", async () => {
    const question = set();
    renderEn(<QuestionPlayer question={question} answer={emptyAnswer(question)} onChange={() => {}} result={null} />);
    await expectBlanks(["(1) ____", "(2) ____"]);
  });

  it("so sánh phiên bản (QuestionVersionsCompare) đánh 1, 2 ở cả hai bên", async () => {
    renderEn(
      <QuestionVersionsCompare
        before={makeVersion(1, "<p>Đề</p>", PASSAGE.replace("Crutzen", "Other"))}
        after={makeVersion(2, "<p>Đề</p>", PASSAGE)}
      />,
    );
    await expectBlanks(["(1) ____", "(2) ____", "(1) ____", "(2) ____"]);
  });

  it("xem trước đề thi (ExamPreviewPaper) hiện đúng displayNo của từng câu con và suy từ câu đầu khi thiếu", async () => {
    const passageThree =
      '<p>A <span class="blank" data-blank="1"></span> B <span class="blank" data-blank="2"></span> C <span class="blank" data-blank="3"></span></p>';
    const paper: PreviewPaper = {
      totalQuestions: 2,
      totalPoints: 2,
      totalMinutes: 0,
      sharedDuration: false,
      hasManualGrading: false,
      subjects: [],
      checks: [],
      knowledgeStats: [],
      parts: [
        {
          partId: "p1",
          name: "Part 1",
          order: 1,
          durationMinutes: null,
          firstNumber: 31,
          lastNumber: 32,
          points: 2,
          maxPoints: null,
          blocks: [
            {
              blockId: "b1",
              blockName: "Block",
              subjectCode: "ENGLISH",
              questionType: "QUESTION_SET",
              manualGrading: false,
              pointsEach: 1,
              firstNumber: 31,
              lastNumber: 32,
              questionCount: 2,
              setCount: 1,
              setSize: 2,
              requirement: { mode: "COMBINED", cells: [], byGrade: [], byDifficulty: [], byCompetency: [] },
              allocation: [],
              items: [
                {
                  kind: "SET",
                  setId: "s1",
                  code: "CH-1",
                  version: 1,
                  simulated: false,
                  passage: passageThree,
                  children: [makePreviewChild("c1", 31, 5), makePreviewChild("c2", 32, 6)],
                },
              ],
            },
          ],
        },
      ],
    };
    const view = renderEn(<ExamPreviewPaper paper={paper} />);
    await expectBlanks(["(31) ____", "(32) ____", "(33) ____"]);

    // Bật chế độ thứ tự gốc: số ô trống cập nhật theo originalNumber của câu con.
    view.rerender(<ExamPreviewPaper paper={paper} original />);
    await expectBlanks(["(5) ____", "(6) ____", "(7) ____"]);
  });

  it("xem trước đề thi (ExamPreviewPaper) giữ đúng số ô trống của cả bộ khi câu chùm cắt qua hai phân đoạn", async () => {
    const paper: PreviewPaper = {
      totalQuestions: 2,
      totalPoints: 2,
      totalMinutes: 0,
      sharedDuration: false,
      hasManualGrading: false,
      subjects: [],
      checks: [],
      knowledgeStats: [],
      parts: [
        {
          partId: "p1",
          name: "Part 1",
          order: 1,
          durationMinutes: null,
          firstNumber: 31,
          lastNumber: 32,
          points: 2,
          maxPoints: null,
          displaySegments: [
            { code: "SEG_1", name: "Đoạn 1", fromPosition: 1, toPosition: 1, commandCount: 1, maxPoints: 1 },
            { code: "SEG_2", name: "Đoạn 2", fromPosition: 2, toPosition: 2, commandCount: 1, maxPoints: 1 },
          ],
          blocks: [
            {
              blockId: "b1",
              blockName: "Block",
              subjectCode: "ENGLISH",
              questionType: "QUESTION_SET",
              manualGrading: false,
              pointsEach: 1,
              firstNumber: 31,
              lastNumber: 32,
              questionCount: 2,
              setCount: 1,
              setSize: 2,
              requirement: { mode: "COMBINED", cells: [], byGrade: [], byDifficulty: [], byCompetency: [] },
              allocation: [],
              items: [
                {
                  kind: "SET",
                  setId: "s1",
                  code: "CH-1",
                  version: 1,
                  simulated: false,
                  passage: PASSAGE,
                  children: [makePreviewChild("c1", 31, 5), makePreviewChild("c2", 32, 6)],
                },
              ],
            },
          ],
        },
      ],
    };
    renderEn(<ExamPreviewPaper paper={paper} />);
    // Cả 2 lát cắt phân đoạn đều hiện đúng (31) (32), lát cắt 2 không bị lệch thành (32) (33).
    await expectBlanks(["(31) ____", "(32) ____", "(31) ____", "(32) ____"]);
  });

  it("xem trước dòng nhập (QuestionPreview) đánh 1, 2", async () => {
    const draft = {
      type: "QUESTION_SET",
      content: PASSAGE,
      options: [],
      statements: [],
      acceptedAnswers: [],
      blanks: [],
      matching: null,
      commonMistakes: null,
      keepOptionOrder: false,
      inputHint: null,
      answerFormat: null,
      gradingGuide: null,
      rubric: [],
      sampleAnswer: null,
      solution: null,
      subjectCode: null,
      gradeCode: null,
      difficultyCode: null,
      knowledge: [],
      tagCodes: [],
      setCode: null,
    } satisfies ImportQuestionDraft;
    const row: ImportRowResult = {
      rowNumber: 2,
      sourceCode: null,
      status: "VALID",
      issues: [],
      duplicateOf: null,
      isSetPassage: true,
      parentRowNumber: null,
      draft,
    };
    renderWithProviders(
      <QuestionPreview row={row} rows={[row]} reference={undefined} headingRef={createRef<HTMLHeadingElement>()} describe={() => ({ message: "", hint: "" }) as never} />,
    );
    await expectBlanks(["(1) ____", "(2) ____"]);
  });
});
