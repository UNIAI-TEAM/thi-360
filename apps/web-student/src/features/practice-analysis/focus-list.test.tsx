import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import type { PracticeAnalysisFocusItem } from "./api";
import { FocusList } from "./focus-list";

const SUBJ_TOAN = "11111111-1111-4111-8111-111111111101";
const SUBJ_VAN = "11111111-1111-4111-8111-111111111102";
const TOPIC_CSC = "11111111-1111-4111-8111-111111111201";

const FOCUS_TOPIC_IN_NEUTRAL_SUBJECT: PracticeAnalysisFocusItem = {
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
      attemptId: "att-100",
      itemId: "item-501",
      questionId: "q-1",
      outcome: "WRONG",
      answeredAt: "2026-11-20T08:00:00Z",
    },
  ],
  suggestions: {
    kind: "EXAMS",
    storefrontKind: "HSA",
    items: [
      {
        entitlementId: "ent-math-01",
        examId: "exam-math-01",
        title: "HSA Toán · Cấp số cộng 01",
        scope: "SUBJECT",
        remainingAttempts: 2,
        expiresAt: "2026-12-21T00:00:00Z",
        attemptsTaken: 0,
      },
      {
        entitlementId: "ent-full-04",
        examId: "exam-full-04",
        title: "HSA toàn bài · Đề số 04",
        scope: "FULL",
        remainingAttempts: 1,
        expiresAt: "2026-12-31T00:00:00Z",
        attemptsTaken: 1,
      },
    ],
  },
};

const FOCUS_SUBJECT_NO_EXAMS: PracticeAnalysisFocusItem = {
  kind: "SUBJECT",
  subjectItemId: SUBJ_VAN,
  subjectCode: "NGUVAN",
  subjectNameVi: "Ngữ văn",
  subjectNameEn: "Literature",
  subjectLabelCode: "NEEDS_WORK",
  label: { code: "NEEDS_WORK", wilsonLower: 0.18, wilsonUpper: 0.39 },
  sampleQuestionCount: 65,
  sampleAttemptCount: 4,
  correctCount: 18,
  partialCount: 0,
  wrongCount: 47,
  basisItems: [
    {
      attemptId: "att-200",
      itemId: "item-808",
      questionId: "q-8",
      outcome: "WRONG",
      answeredAt: "2026-11-20T09:00:00Z",
    },
  ],
  suggestions: {
    kind: "STOREFRONT",
    storefrontKind: "HSA",
    items: [],
  },
};

describe("FocusList · AC-4, AC-6, AC-7", () => {
  it("hiển thị đúng mục từ API (AC-47e tiêu đề môn không mang nhãn Cần củng cố), liên kết câu liên quan và đề xuất bài thi thử / danh mục mở bán", () => {
    const fetchSpy = vi.spyOn(globalThis, "fetch");

    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope={false}
        crossSubjectPriorityEnabled
        focusItems={[FOCUS_TOPIC_IN_NEUTRAL_SUBJECT, FOCUS_SUBJECT_NO_EXAMS]}
        hasNotEnoughDataNotice={false}
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D90"
      />,
    );

    expect(screen.getByText("Toán học")).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Cấp số cộng" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Ngữ văn" })).toBeInTheDocument();

    expect(screen.getAllByText("Cần củng cố")).toHaveLength(2);
    expect(screen.getByText("10/25 câu đúng · 3 lượt")).toBeInTheDocument();
    expect(screen.getByText("18/65 câu đúng · 4 lượt")).toBeInTheDocument();

    const relatedLinks = screen.getAllByRole("link", { name: "Xem câu liên quan" });
    expect(relatedLinks[0]).toHaveAttribute("href", "/attempts/att-100/review#item-item-501");
    expect(relatedLinks[1]).toHaveAttribute("href", "/attempts/att-200/review#item-item-808");

    const startLinks = screen.getAllByRole("link", { name: "Làm bài" });
    expect(startLinks).toHaveLength(2);
    expect(startLinks[0]).toHaveAttribute("href", "/prepare/ent-math-01");
    expect(startLinks[1]).toHaveAttribute("href", "/prepare/ent-full-04");
    expect(screen.getByText("HSA Toán · Cấp số cộng 01")).toBeInTheDocument();
    expect(screen.getByText("HSA toàn bài · Đề số 04")).toBeInTheDocument();

    expect(screen.getByText("Chưa có bài đã mua phù hợp còn lượt.")).toBeInTheDocument();
    const storefrontLink = screen.getByRole("link", { name: "Xem bài thi đang mở bán" });
    expect(storefrontLink).toHaveAttribute("href", "/?kind=HSA");

    expect(fetchSpy).not.toHaveBeenCalled();
    fetchSpy.mockRestore();
  });

  it("không có mục nào trong phạm vi đủ mẫu → hiện đúng thông điệp 'Chưa có điểm nổi bật trong phạm vi đã chọn' (AC-4, AC-60)", () => {
    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={{ code: "NEUTRAL", sampleQuestions: 50, sampleAttempts: 4 }}
        hasNotEnoughDataNotice={false}
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D90"
      />,
    );

    expect(screen.getByText("Chưa có điểm nổi bật trong phạm vi đã chọn")).toBeInTheDocument();
  });

  it("chưa đủ dữ liệu → hiện đúng lý do thiếu câu, thiếu lượt và thiếu mạch độ phủ (D-09, AC-36, AC-43)", () => {
    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D30"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={{
          code: "NOT_ENOUGH",
          sampleQuestions: 18,
          requiredQuestions: 25,
          sampleAttempts: 2,
          requiredAttempts: 2,
          missingQuestions: 7,
          missingAttempts: 0,
          missingStrands: [
            {
              strandKey: "xs",
              name: "Xác suất",
              actualCount: 3,
              requiredCount: 5,
              missingCount: 2,
            },
          ],
          coverageUnknown: false,
        }}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D30"
      />,
    );

    const section = screen.getByRole("region", { name: "Nên ôn gì trước?" });
    expect(within(section).getByText("Chưa đủ dữ liệu")).toBeInTheDocument();
    expect(
      within(section).getByText("18/25 câu khác nhau qua 2 lượt, cần thêm 7 câu mới."),
    ).toBeInTheDocument();
    expect(
      within(section).getByText(
        "Chưa đủ độ phủ để đánh giá cả môn: mạch Xác suất có 3/5 câu, cần thêm 2 câu.",
      ),
    ).toBeInTheDocument();
  });

  it("phạm vi môn chưa đủ độ phủ (AC-43) nhưng đã có chủ đề Cần củng cố → vẫn hiện lý do thiếu mạch của môn bên cạnh thẻ chủ đề", () => {
    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[FOCUS_TOPIC_IN_NEUTRAL_SUBJECT]}
        scopeLabel={{
          code: "NOT_ENOUGH",
          sampleQuestions: 45,
          requiredQuestions: 45,
          sampleAttempts: 3,
          requiredAttempts: 3,
          missingQuestions: 0,
          missingAttempts: 0,
          missingStrands: [
            {
              strandKey: "xs",
              name: "Xác suất",
              actualCount: 3,
              requiredCount: 5,
              missingCount: 2,
            },
          ],
          coverageUnknown: false,
        }}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&subject=11111111-1111-4111-8111-111111111101&range=D90"
      />,
    );

    const section = screen.getByRole("region", { name: "Nên ôn gì trước?" });
    expect(within(section).getByText("Chưa đủ dữ liệu")).toBeInTheDocument();
    expect(
      within(section).getByText(
        "Chưa đủ độ phủ để đánh giá cả môn: mạch Xác suất có 3/5 câu, cần thêm 2 câu.",
      ),
    ).toBeInTheDocument();
    expect(within(section).getByRole("heading", { level: 3, name: "Cấp số cộng" })).toBeInTheDocument();
  });
});
