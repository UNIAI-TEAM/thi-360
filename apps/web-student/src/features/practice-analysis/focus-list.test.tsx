import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import type { PracticeAnalysisFocusItem } from "./api";
import { FocusList } from "./focus-list";
import {
  makeR23FiveSubjectsExamResponse,
  makeR23MathSubjectResponse,
  R23_SUBJ_TOAN,
} from "@/test/practice-analysis-r23-fixtures";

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

  it("chưa đủ dữ liệu → hiện đúng tóm tắt R-23 (thiếu câu có mạch đóng sẵn; chỉ thiếu mạch mở sẵn)", async () => {
    const user = userEvent.setup();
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
    expect(within(section).getByText("18/25 câu · 2 lượt làm")).toBeInTheDocument();
    expect(within(section).getByText("7 câu mới · 1 mạch chưa đủ")).toBeInTheDocument();
    expect(within(section).queryByText(/Xác suất/)).not.toBeInTheDocument();

    const toggleBtn = within(section).getByRole("button", { name: "Xem 1 mạch chưa đủ" });
    await user.click(toggleBtn);
    expect(within(section).getByText("Xác suất: 3/5 câu, cần thêm 2")).toBeInTheDocument();
  });

  it("phạm vi môn chưa đủ độ phủ (AC-43, AC-103) nhưng đã có chủ đề Cần củng cố → danh sách mạch mở sẵn bên cạnh thẻ chủ đề", () => {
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
    expect(within(section).getByText("45/45 câu · 3 lượt làm")).toBeInTheDocument();
    expect(within(section).getByText("1 mạch chưa đủ")).toBeInTheDocument();
    expect(within(section).getByText("Xác suất: 3/5 câu, cần thêm 2")).toBeInTheDocument();
    expect(within(section).getByRole("heading", { level: 3, name: "Cấp số cộng" })).toBeInTheDocument();
  });

  it("CR1-T7 AC-1: Toàn kỳ thi 5 môn thiếu (dữ liệu r23-before.png) → đúng 5 dòng, không tên mạch, bấm dòng dẫn sang trang môn giữ kỳ thi và khoảng; môn chỉ thiếu mạch ghi '1 mạch chưa đủ'", () => {
    const whole = makeR23FiveSubjectsExamResponse("vi");

    const { unmount } = renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope={false}
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        subjectStats={whole.subjectStats}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D90"
      />,
    );

    const section = screen.getByRole("region", { name: "Nên ôn gì trước?" });
    expect(
      within(section).getByText("Cần làm thêm trước khi hệ thống chọn được phần cần ôn"),
    ).toBeInTheDocument();
    const subjectLinks = within(section).getAllByRole("link");
    expect(subjectLinks).toHaveLength(5);

    const mathLink = subjectLinks[0]!;
    expect(mathLink).toHaveAttribute(
      "href",
      `/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`,
    );
    expect(mathLink.textContent).toContain("Toán học");
    expect(mathLink.textContent).toContain("40/45 câu · 1 lượt làm");
    expect(mathLink.textContent).toContain("5 câu mới · 2 lượt làm · 16 mạch chưa đủ");

    expect(section.textContent).not.toContain("Hàm số bậc hai và đồ thị");
    expect(section.textContent).not.toContain("Xác suất");
    expect(section.textContent).not.toContain("Tiếng Việt");
    expect(section.textContent).not.toContain("Vật lí nhiệt");
    expect(section.textContent).not.toContain("Luyện tiếp");
    unmount();

    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D30"
        isSubjectScope={false}
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        subjectStats={[
          {
            subjectItemId: R23_SUBJ_TOAN,
            subjectCode: "TOAN",
            subjectNameVi: "Toán học",
            subjectNameEn: "Mathematics",
            attemptCount: 3,
            label: {
              code: "NOT_ENOUGH",
              sampleQuestions: 45,
              requiredQuestions: 45,
              sampleAttempts: 3,
              requiredAttempts: 3,
              missingQuestions: 0,
              missingAttempts: 0,
              missingStrands: [
                {
                  strandKey: "GEO",
                  name: "Hình học",
                  actualCount: 3,
                  requiredCount: 5,
                  missingCount: 2,
                },
              ],
              coverageUnknown: false,
            },
          },
        ]}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D30"
      />,
    );

    const strandOnlySection = screen.getByRole("region", { name: "Nên ôn gì trước?" });
    const link = within(strandOnlySection).getByRole("link");
    expect(link).toHaveAttribute(
      "href",
      `/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D30`,
    );
    expect(link.textContent).toContain("45/45 câu · 3 lượt làm");
    expect(link.textContent).toContain("1 mạch chưa đủ");
    expect(strandOnlySection.textContent).not.toContain("Hình học");
  });

  it("CR1-T7 AC-2: trang Toán thiếu câu có 16 mạch → đóng sẵn, bấm 'Xem 16 mạch chưa đủ' mở danh sách xếp thiếu giảm dần và giữ thứ tự API khi bằng nhau", async () => {
    const user = userEvent.setup();
    const mathResp = makeR23MathSubjectResponse("vi");

    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={mathResp.scopeLabel}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref={`/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`}
      />,
    );

    const section = screen.getByRole("region", { name: "Nên ôn gì trước?" });
    expect(within(section).getByText("40/45 câu · 1 lượt làm")).toBeInTheDocument();
    expect(within(section).getByText("5 câu mới · 2 lượt làm · 16 mạch chưa đủ")).toBeInTheDocument();
    expect(section.textContent).not.toContain("Luyện tiếp");

    expect(within(section).queryByText(/Xác suất:/)).not.toBeInTheDocument();

    const button = within(section).getByRole("button", { name: "Xem 16 mạch chưa đủ" });
    expect(button).toHaveAttribute("aria-expanded", "false");
    await user.click(button);

    const listItems = within(section).getAllByRole("listitem");
    expect(listItems).toHaveLength(16);
    expect(listItems[0]!.textContent).toBe("Xác suất: 1/5 câu, cần thêm 4");
    expect(listItems[1]!.textContent).toBe(
      "Hàm số lượng giác và phương trình lượng giác: 1/5 câu, cần thêm 4",
    );
    expect(listItems[8]!.textContent).toBe("Hình nón, trụ, cầu: 1/5 câu, cần thêm 4");
    expect(listItems[9]!.textContent).toBe("Đại số tổ hợp: 2/5 câu, cần thêm 3");
    expect(listItems[12]!.textContent).toBe("Ứng dụng đạo hàm để khảo sát hàm số: 3/5 câu, cần thêm 2");
    expect(listItems[15]!.textContent).toBe("Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1");
  });

  it("CR1-T7 AC-3: thứ tự nhánh Cần thêm (coverageUnknown kết hợp thiếu câu/lượt vs riêng lẻ) và Hiện có giữ giá trị 0", () => {
    const { unmount } = renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={{
          code: "NOT_ENOUGH",
          sampleQuestions: 5,
          requiredQuestions: 45,
          sampleAttempts: 1,
          requiredAttempts: 3,
          missingQuestions: 40,
          missingAttempts: 2,
          missingStrands: [],
          coverageUnknown: true,
        }}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref={`/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`}
      />,
    );

    expect(screen.getByText("5/45 câu · 1 lượt làm")).toBeInTheDocument();
    expect(screen.getByText("40 câu mới · 2 lượt làm")).toBeInTheDocument();
    expect(screen.queryByText(/độ phủ/)).not.toBeInTheDocument();
    unmount();

    const { unmount: unmount2 } = renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={{
          code: "NOT_ENOUGH",
          sampleQuestions: 45,
          requiredQuestions: 45,
          sampleAttempts: 3,
          requiredAttempts: 3,
          missingQuestions: 0,
          missingAttempts: 0,
          missingStrands: [],
          coverageUnknown: true,
        }}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref={`/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`}
      />,
    );

    expect(screen.getByText("45/45 câu · 3 lượt làm")).toBeInTheDocument();
    expect(screen.getByText("chưa xác định được độ phủ")).toBeInTheDocument();
    unmount2();

    const { container } = renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope={false}
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        subjectStats={[
          {
            subjectItemId: R23_SUBJ_TOAN,
            subjectCode: "TOAN",
            subjectNameVi: "Toán học",
            subjectNameEn: "Mathematics",
            attemptCount: 1,
            label: {
              code: "NOT_ENOUGH",
              sampleQuestions: 0,
              requiredQuestions: 45,
              sampleAttempts: 0,
              requiredAttempts: 3,
              missingQuestions: 45,
              missingAttempts: 3,
              missingStrands: [],
              coverageUnknown: false,
            },
          },
        ]}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D90"
      />,
    );

    expect(screen.getByText("0/45 câu · 0 lượt làm")).toBeInTheDocument();
    expect(screen.getByText("45 câu mới · 3 lượt làm")).toBeInTheDocument();
    expect(container.textContent).not.toContain("0 câu mới");
    expect(container.textContent).not.toContain("0 lượt làm ·");
    expect(container.textContent).not.toContain("0 mạch chưa đủ");
  });

  it("CR1-T7 AC-6 (AC-105a): tiếng Anh số ít / số nhiều với giá trị 1 và 2", async () => {
    const user = userEvent.setup();
    const { unmount } = renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={{
          code: "NOT_ENOUGH",
          sampleQuestions: 44,
          requiredQuestions: 45,
          sampleAttempts: 1,
          requiredAttempts: 2,
          missingQuestions: 1,
          missingAttempts: 1,
          missingStrands: [
            { strandKey: "GEO", name: "Geometry", actualCount: 3, requiredCount: 5, missingCount: 2 },
          ],
          coverageUnknown: false,
        }}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref={`/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(screen.getByText("44/45 questions · 1 attempt")).toBeInTheDocument();
    expect(screen.getByText("1 new question · 1 attempt · 1 strand short")).toBeInTheDocument();
    const show1Btn = screen.getByRole("button", { name: "Show 1 short strand" });
    await user.click(show1Btn);
    expect(screen.getByText("Geometry: 3/5 questions, 2 more")).toBeInTheDocument();
    unmount();

    renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope
        crossSubjectPriorityEnabled={false}
        focusItems={[]}
        scopeLabel={{
          code: "NOT_ENOUGH",
          sampleQuestions: 43,
          requiredQuestions: 45,
          sampleAttempts: 2,
          requiredAttempts: 4,
          missingQuestions: 2,
          missingAttempts: 2,
          missingStrands: [
            { strandKey: "GEO", name: "Geometry", actualCount: 3, requiredCount: 5, missingCount: 2 },
            { strandKey: "ALG", name: "Algebra", actualCount: 4, requiredCount: 5, missingCount: 1 },
          ],
          coverageUnknown: false,
        }}
        hasNotEnoughDataNotice
        commentaryState={{ kind: "NoBenefit" }}
        currentHref={`/history/analysis?kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(screen.getByText("43/45 questions · 2 attempts")).toBeInTheDocument();
    expect(screen.getByText("2 new questions · 2 attempts · 2 strands short")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Show 2 short strands" })).toBeInTheDocument();
  });

  it("CR1-T4 AC-1, AC-5: hiện chip mức trung tính và dòng Luyện tiếp (AC-96 đủ mức/dạng, AC-97 không mức độ)", () => {
    const itemWithPlan: PracticeAnalysisFocusItem = {
      ...FOCUS_TOPIC_IN_NEUTRAL_SUBJECT,
      level: { code: "VERY_WEAK", rate: 0.28, wilsonLower: 0.1428, wilsonUpper: 0.4758 },
      practicePlan: {
        kind: "PRACTICE",
        questionCount: 10,
        levelCode: "TH",
        questionTypes: ["SHORT_ANSWER"],
        coverageUnknown: false,
      },
    };
    const itemWithoutDifficulty: PracticeAnalysisFocusItem = {
      ...FOCUS_SUBJECT_NO_EXAMS,
      level: { code: "WEAK", rate: 0.35, wilsonLower: 0.24, wilsonUpper: 0.48 },
      practicePlan: {
        kind: "PRACTICE",
        questionCount: 10,
        coverageUnknown: false,
      },
    };

    const { container } = renderWithProviders(
      <FocusList
        selectedKind="HSA"
        selectedRange="D90"
        isSubjectScope={false}
        crossSubjectPriorityEnabled
        focusItems={[itemWithPlan, itemWithoutDifficulty]}
        hasNotEnoughDataNotice={false}
        commentaryState={{ kind: "NoBenefit" }}
        currentHref="/history/analysis?kind=HSA&range=D90"
      />,
    );

    expect(screen.getByText("Rất yếu · 28% (khoảng 14–48%)")).toBeInTheDocument();
    expect(screen.getByText("Yếu · 35% (khoảng 24–48%)")).toBeInTheDocument();
    expect(
      screen.getByText(
        (_, node) =>
          node?.tagName === "P" &&
          node.textContent === "Luyện tiếp: 10 câu · Thông hiểu · Trả lời ngắn",
      ),
    ).toBeInTheDocument();
    expect(
      screen.getByText(
        (_, node) => node?.tagName === "P" && node.textContent === "Luyện tiếp: 10 câu",
      ),
    ).toBeInTheDocument();

    const chips = Array.from(container.querySelectorAll("[data-level-chip]"));
    expect(chips).toHaveLength(2);
    expect(chips[0]!.className).toBe(chips[1]!.className);
  });
});
