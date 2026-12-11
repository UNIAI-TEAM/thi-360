import { createElement } from "react";
import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "@/test/render";
import type { PracticeAnalysisProgressPoint, PracticeAnalysisTopicRow } from "./api";
import { buildProgressChartModel, ScoreTrend } from "./score-trend";

const TOPIC_CSC_ID = "11111111-1111-4111-8111-111111111201";
const TOPIC_HS_ID = "11111111-1111-4111-8111-111111111202";
const SUBJECT_TOAN_ID = "11111111-1111-4111-8111-111111111101";

const SAMPLE_POINTS: PracticeAnalysisProgressPoint[] = [
  {
    attemptId: "att-1",
    examId: "exam-full",
    examName: "HSA Toàn bài 01",
    attemptScope: "FULL",
    finishedAt: "2026-09-26T08:00:00Z",
    countableCount: 40,
    answeredCount: 40,
    correctCount: 15,
    partialCount: 0,
    wrongCount: 25,
    blankCount: 0,
    completionRate: 1,
    accuracyRate: 0.375,
    noAnsweredItems: false,
    milestones: [],
    topicMilestones: [],
  },
  {
    attemptId: "att-2",
    examId: "exam-full",
    examName: "HSA Toàn bài 02",
    attemptScope: "FULL",
    finishedAt: "2026-11-20T08:00:00Z",
    countableCount: 45,
    answeredCount: 45,
    correctCount: 26,
    partialCount: 0,
    wrongCount: 19,
    blankCount: 0,
    completionRate: 1,
    accuracyRate: 0.578,
    noAnsweredItems: false,
    milestones: [
      {
        targetKind: "SUBJECT",
        targetId: SUBJECT_TOAN_ID,
        targetCode: "TOAN",
        targetNameVi: "Toán",
        targetNameEn: "Mathematics",
        fromLabel: "NOT_ENOUGH",
        toLabel: "NEUTRAL",
      },
    ],
    topicMilestones: [
      {
        targetKind: "TOPIC",
        targetId: TOPIC_CSC_ID,
        targetCode: "CSC",
        targetNameVi: "Cấp số cộng",
        targetNameEn: "Arithmetic progression",
        fromLabel: "NOT_ENOUGH",
        toLabel: "NEEDS_WORK",
      },
    ],
  },
  {
    attemptId: "att-3",
    examId: "exam-toan",
    examName: "HSA Toán 03",
    attemptScope: "SUBJECT",
    finishedAt: "2026-12-01T08:00:00Z",
    countableCount: 10,
    answeredCount: 0,
    correctCount: 0,
    partialCount: 0,
    wrongCount: 0,
    blankCount: 10,
    completionRate: 0,
    accuracyRate: undefined,
    noAnsweredItems: true,
    milestones: [],
    topicMilestones: [],
  },
  {
    attemptId: "att-4",
    examId: "exam-toan",
    examName: "HSA Toán 04",
    attemptScope: "SUBJECT",
    finishedAt: "2026-12-08T08:00:00Z",
    countableCount: 10,
    answeredCount: 10,
    correctCount: 0,
    partialCount: 0,
    wrongCount: 10,
    blankCount: 0,
    completionRate: 1,
    accuracyRate: 0,
    noAnsweredItems: false,
    milestones: [],
    topicMilestones: [],
  },
];

const SAMPLE_TOPICS: PracticeAnalysisTopicRow[] = [
  {
    topicItemId: TOPIC_CSC_ID,
    topicCode: "CSC",
    topicNameVi: "Cấp số cộng",
    topicNameEn: "Arithmetic progression",
    sampleQuestionCount: 25,
    correctCount: 10,
    answeredCount: 25,
    partialCount: 0,
    blankCount: 0,
  },
  {
    topicItemId: TOPIC_HS_ID,
    topicCode: "HS",
    topicNameVi: "Hàm số",
    topicNameEn: "Functions",
    sampleQuestionCount: 25,
    correctCount: 22,
    answeredCount: 25,
    partialCount: 0,
    blankCount: 0,
  },
];

describe("buildProgressChartModel · AC-5", () => {
  it("vẽ điểm kể cả 0%, bỏ qua điểm cho lượt noAnsweredItems ('—') và gắn đúng mốc đổi nhãn theo môn hoặc chủ đề", () => {
    const subjectModel = buildProgressChartModel(SAMPLE_POINTS, "vi", null);
    expect(subjectModel.rows).toHaveLength(4);
    expect(subjectModel.plotted.map((p) => p.attemptId)).toEqual(["att-1", "att-2", "att-4"]);
    expect(subjectModel.plotted[2]?.rateLabel).toBe("0%");
    expect(subjectModel.rows[2]).toMatchObject({
      attemptId: "att-3",
      noAnsweredItems: true,
      rateLabel: "—",
    });
    expect(subjectModel.noAnsweredDates).toEqual(["01/12/2026"]);
    expect(subjectModel.milestoneEvents).toHaveLength(1);
    expect(subjectModel.milestoneEvents[0]?.milestone).toMatchObject({
      targetCode: "TOAN",
      fromLabel: "NOT_ENOUGH",
      toLabel: "NEUTRAL",
    });

    const topicModel = buildProgressChartModel(SAMPLE_POINTS, "vi", TOPIC_CSC_ID);
    expect(topicModel.milestoneEvents).toHaveLength(1);
    expect(topicModel.milestoneEvents[0]?.milestone).toMatchObject({
      targetId: TOPIC_CSC_ID,
      fromLabel: "NOT_ENOUGH",
      toLabel: "NEEDS_WORK",
    });
  });
});

describe("ScoreTrend component · AC-5", () => {
  it("hiển thị biểu đồ SVG đúng số điểm, mốc đổi nhãn, dòng '—' và cho phép lọc mốc theo chủ đề", async () => {
    const user = userEvent.setup();
    const { container } = renderWithProviders(
      createElement(ScoreTrend, {
        points: SAMPLE_POINTS,
        topics: SAMPLE_TOPICS,
        isSubjectScope: true,
      }),
    );

    const svg = screen.getByRole("img", { name: "Biểu đồ tỷ lệ đúng theo lượt làm bài" });
    expect(svg.querySelectorAll("circle")).toHaveLength(3);
    expect(screen.getByText("Mốc đổi nhãn")).toBeInTheDocument();
    expect(
      screen.getByText("20/11/2026 · Toán: Chưa đủ dữ liệu → Chưa có điểm nổi bật."),
    ).toBeInTheDocument();
    expect(screen.getByText("01/12/2026: chưa có câu đã trả lời; không vẽ điểm.")).toBeInTheDocument();
    expect(container.textContent).toContain("—");

    const topicSelect = screen.getByLabelText("Xem mốc đổi nhãn theo");
    await user.click(topicSelect);
    await user.click(screen.getByRole("option", { name: "Cấp số cộng" }));

    expect(
      screen.getByText("20/11/2026 · Cấp số cộng: Chưa đủ dữ liệu → Cần củng cố."),
    ).toBeInTheDocument();
  });
});
