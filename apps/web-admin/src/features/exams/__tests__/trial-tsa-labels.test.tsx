import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { TrialPaperView } from "../trial/trial-paper-view";
import { TrialResultView } from "../trial/trial-result-view";
import type { PreviewGradeResponse, PreviewTrialPaperResponse } from "../trial/types";

function buildTsaTrialPaper(withScoring: boolean): PreviewTrialPaperResponse {
  return {
    examId: "exam-tsa-1",
    previewId: "preview-tsa-1",
    versionNo: 1,
    timing: "PER_PART",
    durationMinutes: 60,
    ...(withScoring
      ? {
          scoringPresentation: {
            wholeItem: ["TRUE_FALSE", "MATCHING"],
            matchingLabel: "DRAG_DROP",
          },
        }
      : {}),
    parts: [
      {
        partId: "part-1",
        name: "Tư duy Toán học",
        order: 1,
        durationMinutes: 60,
        firstNumber: 1,
        lastNumber: 5,
        points: 5,
        blocks: [
          {
            blockId: "blk-1",
            name: "Nhóm câu TSA",
            firstNumber: 1,
            lastNumber: 5,
            questionCount: 5,
            items: [
              {
                kind: "QUESTION",
                question: {
                  number: 1,
                  questionId: "q-sc-1",
                  type: "SINGLE_CHOICE",
                  content: "<p>Câu đơn chọn một</p>",
                  points: 1,
                  body: {
                    type: "SINGLE_CHOICE",
                    options: [
                      { id: "o1", content: "<p>1</p>" },
                      { id: "o2", content: "<p>2</p>" },
                    ],
                  } as never,
                },
              },
              {
                kind: "QUESTION",
                question: {
                  number: 2,
                  questionId: "q-tf-2",
                  type: "TRUE_FALSE",
                  content: "<p>Câu đơn đúng sai</p>",
                  points: 1,
                  body: {
                    type: "TRUE_FALSE",
                    statements: [
                      { id: "s1", content: "<p>Ý a</p>" },
                      { id: "s2", content: "<p>Ý b</p>" },
                      { id: "s3", content: "<p>Ý c</p>" },
                    ],
                  } as never,
                },
              },
              {
                kind: "QUESTION",
                question: {
                  number: 3,
                  questionId: "q-m-3",
                  type: "MATCHING",
                  content: "<p>Câu đơn ghép đôi</p>",
                  points: 1,
                  body: {
                    type: "MATCHING",
                    reuseRight: false,
                    left: [{ id: "l1", content: "<p>Mục 1</p>" }],
                    right: [
                      { id: "r1", content: "<p>Chọn A</p>" },
                      { id: "r2", content: "<p>Chọn B</p>" },
                    ],
                  } as never,
                },
              },
              {
                kind: "SET",
                set: {
                  questionId: "q-set-1",
                  passage: "<p>Ngữ liệu chùm thử nghiệm</p>",
                  children: [
                    {
                      number: 4,
                      questionId: "q-set-tf",
                      type: "TRUE_FALSE",
                      content: "<p>Câu con đúng sai</p>",
                      points: 1,
                      body: {
                        type: "TRUE_FALSE",
                        statements: [
                          { id: "cs1", content: "<p>Con a</p>" },
                          { id: "cs2", content: "<p>Con b</p>" },
                          { id: "cs3", content: "<p>Con c</p>" },
                        ],
                      } as never,
                    },
                    {
                      number: 5,
                      questionId: "q-set-m",
                      type: "MATCHING",
                      content: "<p>Câu con kéo thả</p>",
                      points: 1,
                      body: {
                        type: "MATCHING",
                        reuseRight: false,
                        left: [{ id: "cl1", content: "<p>Mục con 1</p>" }],
                        right: [
                          { id: "cr1", content: "<p>Thẻ con A</p>" },
                          { id: "cr2", content: "<p>Thẻ con B</p>" },
                        ],
                      } as never,
                    },
                  ],
                },
              },
            ],
          },
        ],
      },
    ],
  };
}

function buildGradeResult(): PreviewGradeResponse {
  return {
    examId: "exam-tsa-1",
    previewId: "preview-tsa-1",
    rawScore: 1,
    maxScore: 5,
    hasPendingManualGrading: false,
    items: [
      { questionId: "q-m-3", number: 3, type: "MATCHING", outcome: "CORRECT", earnedPoints: 1, maxPoints: 1 },
      { questionId: "q-set-m", number: 5, type: "MATCHING", outcome: "BLANK", earnedPoints: 0, maxPoints: 1 },
    ],
  };
}

describe("Làm thử đề TSA · nhãn Kéo thả và ghi chú trọn câu", () => {
  it("vi: TrialPaperView hiện Kéo thả và ghi chú trọn câu ở câu đơn & câu con khi có scoringPresentation; thiếu thì giữ Ghép đôi", async () => {
    const tsaPaper = renderWithProviders(
      <TrialPaperView
        paper={buildTsaTrialPaper(true)}
        answers={{}}
        onAnswerChange={vi.fn()}
        onSubmit={vi.fn()}
        onRequestLeave={vi.fn()}
        submitting={false}
        submitError={null}
      />,
    );

    expect(await screen.findAllByText("Kéo thả")).toHaveLength(2);
    expect(screen.queryByText("Ghép đôi")).not.toBeInTheDocument();
    expect(screen.getAllByText("Đúng trọn câu mới được điểm")).toHaveLength(4);
    const singleSection = screen.getByText("Câu đơn chọn một").closest("section")!;
    expect(within(singleSection).queryByText("Đúng trọn câu mới được điểm")).not.toBeInTheDocument();
    tsaPaper.unmount();

    const normalPaper = renderWithProviders(
      <TrialPaperView
        paper={buildTsaTrialPaper(false)}
        answers={{}}
        onAnswerChange={vi.fn()}
        onSubmit={vi.fn()}
        onRequestLeave={vi.fn()}
        submitting={false}
        submitError={null}
      />,
    );

    expect(await screen.findAllByText("Ghép đôi")).toHaveLength(2);
    expect(screen.queryByText("Kéo thả")).not.toBeInTheDocument();
    expect(screen.queryByText("Đúng trọn câu mới được điểm")).not.toBeInTheDocument();
    normalPaper.unmount();
  });

  it("en: TrialPaperView hiện Drag and drop và ghi chú tiếng Anh; TrialResultView dùng nhãn theo scoringPresentation", async () => {
    const enPaper = renderWithProviders(
      <TrialPaperView
        paper={buildTsaTrialPaper(true)}
        answers={{}}
        onAnswerChange={vi.fn()}
        onSubmit={vi.fn()}
        onRequestLeave={vi.fn()}
        submitting={false}
        submitError={null}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findAllByText("Drag and drop")).toHaveLength(2);
    expect(screen.queryByText("Matching")).not.toBeInTheDocument();
    expect(screen.getAllByText("Full credit only when every part is correct")).toHaveLength(4);
    enPaper.unmount();

    const viResult = renderWithProviders(
      <TrialResultView
        examId="exam-tsa-1"
        paper={buildTsaTrialPaper(true)}
        grade={buildGradeResult()}
        answers={{}}
        onRetake={vi.fn()}
      />,
    );
    expect(screen.getAllByText("Kéo thả")).toHaveLength(2);
    expect(screen.queryByText("Ghép đôi")).not.toBeInTheDocument();
    viResult.unmount();

    const enResult = renderWithProviders(
      <TrialResultView
        examId="exam-tsa-1"
        paper={buildTsaTrialPaper(true)}
        grade={buildGradeResult()}
        answers={{}}
        onRetake={vi.fn()}
      />,
      { locale: "en", messages: enMessages },
    );
    expect(screen.getAllByText("Drag and drop")).toHaveLength(2);
    expect(screen.queryByText("Matching")).not.toBeInTheDocument();
    enResult.unmount();

    renderWithProviders(
      <TrialResultView
        examId="exam-tsa-1"
        paper={buildTsaTrialPaper(false)}
        grade={buildGradeResult()}
        answers={{}}
        onRetake={vi.fn()}
      />,
    );
    expect(screen.getAllByText("Ghép đôi")).toHaveLength(2);
    expect(screen.queryByText("Kéo thả")).not.toBeInTheDocument();
  });
});
