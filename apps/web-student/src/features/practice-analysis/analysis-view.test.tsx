import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type {
  CommentaryResponse,
  PracticeAnalysisQueryParams,
  PracticeAnalysisResponse,
} from "./api";
import { PracticeAnalysisView } from "./analysis-view";

const SUBJ_TOAN = "11111111-1111-4111-8111-111111111101";
const SUBJ_VAN = "11111111-1111-4111-8111-111111111102";
const TOPIC_CSC = "11111111-1111-4111-8111-111111111201";
const TOPIC_HS = "11111111-1111-4111-8111-111111111202";

const navMocks = vi.hoisted(() => ({
  search: "",
  replace: vi.fn((url: string) => {
    const idx = url.indexOf("?");
    navMocks.setSearch(idx >= 0 ? url.slice(idx + 1) : "");
  }),
  listeners: new Set<() => void>(),
  setSearch(next: string) {
    this.search = next;
    for (const listener of this.listeners) listener();
  },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/history/analysis",
  useRouter: () => ({ replace: navMocks.replace, push: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => {
    const search = useSyncExternalStore(
      (cb) => {
        navMocks.listeners.add(cb);
        return () => navMocks.listeners.delete(cb);
      },
      () => navMocks.search,
      () => navMocks.search,
    );
    return new URLSearchParams(search);
  },
}));

function makeHsaResponse(range: "D30" | "D90" | "ALL", subjectItemId?: string): PracticeAnalysisResponse {
  const is30 = range === "D30";
  return {
    analysisRunId: `run-${range}-${subjectItemId ?? "all"}`,
    ruleVersion: 1,
    computedAt: "2026-12-09T09:00:00Z",
    filters: {
      selectedKindCode: "HSA",
      selectedSubjectItemId: subjectItemId,
      selectedRange: range,
      availableKinds: [
        { code: "HSA", nameVi: "HSA", nameEn: "HSA", latestFinishedAt: "2026-12-08T10:00:00Z" },
        { code: "QDA", nameVi: "QDA", nameEn: "QDA", latestFinishedAt: "2026-12-01T10:00:00Z" },
      ],
      availableSubjects: [
        { subjectItemId: SUBJ_TOAN, code: "TOAN", nameVi: "Toán học", nameEn: "Mathematics" },
        { subjectItemId: SUBJ_VAN, code: "NGUVAN", nameVi: "Ngữ văn", nameEn: "Literature" },
      ],
    },
    summary: is30
      ? {
          attemptCount: 2,
          countableCount: 35,
          answeredCount: 25,
          correctCount: 20,
          partialCount: 0,
          wrongCount: 5,
          blankCount: 10,
          completionRate: 0.714,
          accuracyRate: 0.8,
        }
      : {
          attemptCount: subjectItemId ? 4 : 6,
          countableCount: subjectItemId ? 86 : 151,
          answeredCount: subjectItemId ? 75 : 140,
          correctCount: subjectItemId ? 50 : 68,
          partialCount: 1,
          wrongCount: 24,
          blankCount: 11,
          completionRate: subjectItemId ? 0.872 : 0.927,
          accuracyRate: subjectItemId ? 0.667 : 0.486,
        },
    crossSubjectPriorityEnabled: !is30,
    focusItems: is30
      ? []
      : [
          {
            kind: "TOPIC",
            subjectItemId: SUBJ_TOAN,
            subjectCode: "TOAN",
            subjectNameVi: "Toán học",
            subjectNameEn: "Mathematics",
            subjectLabelCode: "NEUTRAL",
            topicItemId: TOPIC_CSC,
            topicCode: "CSC",
            topicNameVi: "Cấp số cộng",
            topicNameEn: "Arithmetic progression",
            label: { code: "NEEDS_WORK", wilsonLower: 0.23, wilsonUpper: 0.59 },
            sampleQuestionCount: 25,
            sampleAttemptCount: 3,
            correctCount: 10,
            partialCount: 0,
            wrongCount: 15,
            basisItems: [
              {
                attemptId: "att-d90",
                itemId: "item-d90",
                questionId: "q-1",
                outcome: "WRONG",
                answeredAt: "2026-11-20T08:00:00Z",
              },
            ],
            suggestions: { kind: "STOREFRONT", storefrontKind: "HSA", items: [] },
          },
        ],
    strengthItems: is30
      ? []
      : [
          {
            kind: "TOPIC",
            subjectItemId: SUBJ_TOAN,
            subjectCode: "TOAN",
            subjectNameVi: "Toán học",
            subjectNameEn: "Mathematics",
            topicItemId: TOPIC_HS,
            topicCode: "HS",
            topicNameVi: "Hàm số",
            topicNameEn: "Functions",
            label: { code: "STRENGTH", wilsonLower: 0.7, wilsonUpper: 0.96 },
            sampleQuestionCount: 25,
            sampleAttemptCount: 3,
            correctCount: 22,
          },
        ],
    progress: is30
      ? [
          {
            attemptId: "att-30d",
            examId: "exam-1",
            examName: "HSA Toán 30d",
            attemptScope: "SUBJECT",
            finishedAt: "2026-12-01T08:00:00Z",
            countableCount: 10,
            answeredCount: 10,
            correctCount: 8,
            accuracyRate: 0.8,
            noAnsweredItems: false,
            milestones: [],
            topicMilestones: [],
          },
        ]
      : [
          {
            attemptId: "att-90d",
            examId: "exam-1",
            examName: "HSA Toàn bài 90d",
            attemptScope: "FULL",
            finishedAt: "2026-11-20T08:00:00Z",
            countableCount: 45,
            answeredCount: 45,
            correctCount: 26,
            accuracyRate: 0.578,
            noAnsweredItems: false,
            milestones: [],
            topicMilestones: [],
          },
        ],
    fullExamScores: [],
    subjectStats: [
      {
        subjectItemId: SUBJ_TOAN,
        subjectCode: "TOAN",
        subjectNameVi: "Toán học",
        subjectNameEn: "Mathematics",
        mandatory: true,
        practiceStatus: is30 ? "NOT_ENOUGH_SAMPLE" : "PRACTICED",
        attemptCount: is30 ? 2 : 4,
        countableCount: is30 ? 35 : 86,
        answeredCount: is30 ? 25 : 75,
        correctCount: is30 ? 20 : 50,
        partialCount: is30 ? 0 : 1,
        wrongCount: is30 ? 5 : 24,
        blankCount: is30 ? 10 : 11,
        completionRate: is30 ? 0.714 : 0.872,
        accuracyRate: is30 ? 0.8 : 0.667,
        label: is30
          ? {
              code: "NOT_ENOUGH",
              sampleQuestions: 25,
              requiredQuestions: 45,
              sampleAttempts: 1,
              requiredAttempts: 3,
              missingQuestions: 20,
              missingAttempts: 2,
              missingStrands: [],
              coverageUnknown: false,
            }
          : { code: "NEUTRAL" },
      },
    ],
    topicStats: subjectItemId
      ? [
          {
            topicItemId: TOPIC_CSC,
            topicCode: "CSC",
            topicNameVi: "Cấp số cộng",
            topicNameEn: "Arithmetic progression",
            sampleQuestionCount: 25,
            answeredCount: 25,
            correctCount: 10,
            partialCount: 0,
            blankCount: 4,
            label: { code: "NEEDS_WORK" },
            basisItems: [
              {
                attemptId: "att-d90",
                itemId: "item-d90",
                questionId: "q-1",
                outcome: "WRONG",
                answeredAt: "2026-11-20T08:00:00Z",
              },
            ],
          },
        ]
      : [],
    notices: is30 ? [{ code: "NOT_ENOUGH_DATA", params: {} }] : [],
  };
}

function makeQdaResponse(range: "D30" | "D90" | "ALL"): PracticeAnalysisResponse {
  return {
    ...makeHsaResponse(range),
    filters: {
      selectedKindCode: "QDA",
      selectedSubjectItemId: undefined,
      selectedRange: range,
      availableKinds: [
        { code: "HSA", nameVi: "HSA", nameEn: "HSA", latestFinishedAt: "2026-12-08T10:00:00Z" },
        { code: "QDA", nameVi: "QDA", nameEn: "QDA", latestFinishedAt: "2026-12-01T10:00:00Z" },
      ],
      availableSubjects: [],
    },
    summary: {
      attemptCount: 1,
      countableCount: 20,
      answeredCount: 20,
      correctCount: 15,
      partialCount: 0,
      wrongCount: 5,
      blankCount: 0,
      completionRate: 1,
      accuracyRate: 0.75,
    },
  };
}

describe("PracticeAnalysisView · AC-1, AC-3, AC-8", () => {
  beforeEach(() => {
    navMocks.setSearch("");
    navMocks.replace.mockClear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("AC-1 & AC-3: vào thẳng tab mặc định HSA / Toàn kỳ thi / 90 ngày, đồng bộ URL, đổi khoảng và đổi kỳ về Toàn kỳ thi giữ khoảng", async () => {
    const user = userEvent.setup();
    const loadAnalysis = vi.fn(async (params: PracticeAnalysisQueryParams) => {
      if (params.kind === "QDA") return makeQdaResponse(params.range);
      return makeHsaResponse(params.range, params.subjectItemId);
    });
    const loadCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => ({
      fingerprint: "fp-nobenefit",
      locale: "vi",
      state: { kind: "NoBenefit" },
    }));
    const requestCommentary = vi.fn<() => Promise<CommentaryResponse>>();

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={loadAnalysis}
        loadCommentary={loadCommentary}
        requestCommentary={requestCommentary}
      />,
    );

    expect(await screen.findByText("Tổng hợp từ 6 lượt")).toBeInTheDocument();
    await waitFor(() => {
      expect(navMocks.search).toBe("kind=HSA&range=D90");
    });
    expect(screen.getByRole("link", { name: "Xem câu liên quan" })).toHaveAttribute(
      "href",
      "/attempts/att-d90/review#item-item-d90",
    );

    const rangeSelect = screen.getByLabelText("Khoảng thời gian");
    await user.click(rangeSelect);
    await user.click(screen.getByRole("option", { name: "30 ngày" }));

    expect(await screen.findByText("Tổng hợp từ 2 lượt")).toBeInTheDocument();
    expect(navMocks.search).toBe("kind=HSA&range=D30");
    expect(
      screen.getAllByText(
        "25/45 câu khác nhau qua 1 lượt, cần thêm 20 câu mới và 2 lượt đóng góp.",
      ).length,
    ).toBeGreaterThan(0);
    expect(screen.queryByRole("link", { name: "Xem câu liên quan" })).not.toBeInTheDocument();

    const scopeSelect = screen.getByLabelText("Phạm vi");
    await user.click(scopeSelect);
    await user.click(screen.getByRole("option", { name: "Toán học" }));
    await waitFor(() => {
      expect(navMocks.search).toBe(`kind=HSA&subject=${SUBJ_TOAN}&range=D30`);
    });

    const kindSelect = screen.getByLabelText("Kỳ thi");
    await user.click(kindSelect);
    await user.click(screen.getByRole("option", { name: "QDA" }));

    await waitFor(() => {
      expect(navMocks.search).toBe("kind=QDA&range=D30");
    });
    expect(await screen.findByText("Tổng hợp từ 1 lượt")).toBeInTheDocument();
    expect(requestCommentary).not.toHaveBeenCalled();
  });

  it("AC-8: không quyền lợi nhận xét → vẫn hiện đầy đủ số liệu, nhãn, danh sách, tiến bộ, không lời AI; có bản Ready → hiện bản AI không POST", async () => {
    const requestCommentary = vi.fn<() => Promise<CommentaryResponse>>();
    navMocks.setSearch("kind=HSA&range=D90");

    const noBenefitView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeHsaResponse("D90")}
        loadCommentary={async () => ({
          fingerprint: "fp-1",
          locale: "vi",
          state: { kind: "NoBenefit" },
        })}
        requestCommentary={requestCommentary}
      />,
    );

    expect(await screen.findByText("Tổng hợp từ 6 lượt")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Cấp số cộng" })).toBeInTheDocument();
    expect(screen.getByText("Toán học · Hàm số")).toBeInTheDocument();
    expect(screen.getByRole("img", { name: "Biểu đồ tỷ lệ đúng theo lượt làm bài" })).toBeInTheDocument();
    expect(screen.queryByText("Nhận xét của AI")).not.toBeInTheDocument();
    expect(requestCommentary).not.toHaveBeenCalled();
    noBenefitView.unmount();

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeHsaResponse("D90")}
        loadCommentary={async () => ({
          fingerprint: "fp-1",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-ready-1",
              createdAt: "2026-12-08T10:00:00Z",
              underReview: false,
              content: {
                summary: "Nhận xét đã lưu",
                priorities: [
                  {
                    targetKind: "TOPIC",
                    targetId: TOPIC_CSC,
                    focus: "Tìm số hạng của cấp số cộng.",
                    evidence: "10/25 câu đúng qua 3 lượt trong 90 ngày.",
                    observation: "Cộng thừa công sai ở câu 1.",
                    whyPriority: "Chủ đề đang ở mức Cần củng cố.",
                    nextAction: "Ôn lại công thức tổng quát.",
                    selfCheck: "Tự tính lại u5 với d = 3.",
                  },
                ],
                strengths: [
                  {
                    targetKind: "TOPIC",
                    targetId: TOPIC_HS,
                    focus: "Nhận diện đồ thị hàm số tốt.",
                    evidence: "22/25 câu đúng.",
                    keepUpAction: "Duy trì một đề ngắn mỗi tuần.",
                  },
                ],
              },
            },
          },
        })}
        requestCommentary={requestCommentary}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText("Tìm số hạng của cấp số cộng.")).toBeInTheDocument();
    expect(screen.getByText("Duy trì một đề ngắn mỗi tuần.")).toBeInTheDocument();
    expect(requestCommentary).not.toHaveBeenCalled();
  });
});
