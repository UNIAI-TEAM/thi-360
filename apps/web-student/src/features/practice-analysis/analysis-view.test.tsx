import { readFileSync } from "node:fs";
import path from "node:path";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { readListReturnUrl } from "@/lib/list-return";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type {
  CommentaryOutput,
  CommentaryResponse,
  PracticeAnalysisQueryParams,
  PracticeAnalysisResponse,
} from "./api";
import { PracticeAnalysisView } from "./analysis-view";
import {
  makeR23FiveSubjectsExamResponse,
  makeR23MathSubjectResponse,
  R23_SUBJ_TOAN,
} from "@/test/practice-analysis-r23-fixtures";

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
    expect(screen.getAllByText("25/45 câu · 1 lượt làm").length).toBeGreaterThan(0);
    expect(screen.getAllByText("20 câu mới · 2 lượt làm").length).toBeGreaterThan(0);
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

function loadCr1Fixture<T>(fileName: string): T {
  const fullPath = path.resolve(__dirname, "../../../../../contracts/fixtures/cr1", fileName);
  return JSON.parse(readFileSync(fullPath, "utf8")) as T;
}

describe("PracticeAnalysisView · CR1-T4 (AC-1..AC-5, AC-8)", () => {
  beforeEach(() => {
    navMocks.setSearch("");
    navMocks.replace.mockClear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("AC-1, AC-2, AC-4, AC-5: subject-enough.json hiển thị chip mức trung tính cùng kiểu, bảng dạng câu/độ khó, ổn định/xu hướng và Luyện tiếp", async () => {
    const fixture = loadCr1Fixture<PracticeAnalysisResponse>("subject-enough.json");
    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");

    const { container } = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => fixture}
        loadCommentary={async () => ({
          fingerprint: "fp-cr1-sub",
          locale: "vi",
          state: { kind: "NoBenefit" },
        })}
      />,
    );

    expect(await screen.findByText("Tổng hợp từ 4 lượt có môn Toán học")).toBeInTheDocument();

    expect(screen.getByText("Khá · 72% (khoảng 52–86%)")).toBeInTheDocument();
    expect(screen.getByText("Trung bình · 63% (khoảng 51–73%)")).toBeInTheDocument();
    expect(screen.getAllByText("Rất yếu · 28% (khoảng 14–48%)").length).toBeGreaterThan(0);
    expect(screen.getAllByText("Tốt · 88% (khoảng 70–96%)").length).toBeGreaterThan(0);

    const levelChips = Array.from(container.querySelectorAll("[data-level-chip]"));
    expect(levelChips.length).toBeGreaterThanOrEqual(5);
    const chipClasses = new Set(levelChips.map((el) => el.className));
    expect(chipClasses.size).toBe(1);
    const sharedClass = levelChips[0]!.className;
    expect(sharedClass).not.toContain("bg-success");
    expect(sharedClass).not.toContain("bg-warning");
    expect(sharedClass).not.toContain("bg-danger");

    const qTypeTable = screen.getByRole("table", { name: "Bảng thống kê theo dạng câu" });
    const qTypeRows = within(qTypeTable).getAllByRole("row");
    expect(qTypeRows.some((r) => r.textContent?.includes("Một đáp án") && r.textContent?.includes("75%") && r.textContent?.includes("Khá · 75% (khoảng 47–91%)") && r.textContent?.includes("Chưa có điểm nổi bật"))).toBe(true);
    expect(qTypeRows.some((r) => r.textContent?.includes("Đúng/Sai") && r.textContent?.includes("cần thêm 4 câu"))).toBe(true);

    const diffTable = screen.getByRole("table", { name: "Bảng thống kê theo mức độ khó" });
    const diffRows = within(diffTable).getAllByRole("row");
    const thRow = diffRows.find((r) => r.textContent?.includes("Thông hiểu"));
    const vdRow = diffRows.find((r) => r.textContent?.includes("Vận dụng") && !r.textContent?.includes("Vận dụng cao"));
    const unassignedRow = diffRows.find((r) => r.textContent?.includes("Chưa gán mức độ"));
    expect(thRow?.textContent).toContain("70%");
    expect(thRow?.textContent).toContain("Khá · 70% (khoảng 48–85%)");
    expect(vdRow?.textContent).toContain("25%");
    expect(vdRow?.querySelector("[data-level-chip]")).toBeNull();
    expect(unassignedRow?.textContent).toContain("20%");
    expect(unassignedRow?.querySelector("[data-level-chip]")).toBeNull();

    expect(screen.getByText(/Dao động · lệch 11,2 điểm %/)).toBeInTheDocument();
    expect(screen.getByText(/Tiến bộ · \+20 điểm % so với nửa đầu/)).toBeInTheDocument();

    expect(screen.getByText(/10 câu · Thông hiểu · Trả lời ngắn/)).toBeInTheDocument();
  });

  it("AC-3 & AC-4: exam-enough.json (66/95 -> Khá · 69%) và exam-missing-subject.json (thiếu Ngữ văn, xu hướng Chưa đủ lượt)", async () => {
    navMocks.setSearch("kind=HSA&range=D90");
    const enoughFixture = loadCr1Fixture<PracticeAnalysisResponse>("exam-enough.json");

    const enoughView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => enoughFixture}
        loadCommentary={async () => ({
          fingerprint: "fp-exam-enough",
          locale: "vi",
          state: { kind: "NoBenefit" },
        })}
      />,
    );

    expect(await screen.findByText("Khá · 69% (khoảng 60–78%)")).toBeInTheDocument();
    expect(screen.getByText(/Thất thường · lệch 24,2 điểm %/)).toBeInTheDocument();
    expect(screen.getByText(/Giữ mức · −1 điểm % so với nửa đầu/)).toBeInTheDocument();
    expect(screen.queryByRole("table", { name: "Bảng thống kê theo dạng câu" })).not.toBeInTheDocument();
    expect(screen.queryByRole("table", { name: "Bảng thống kê theo mức độ khó" })).not.toBeInTheDocument();
    enoughView.unmount();

    const missingFixture = loadCr1Fixture<PracticeAnalysisResponse>("exam-missing-subject.json");
    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => missingFixture}
        loadCommentary={async () => ({
          fingerprint: "fp-exam-missing",
          locale: "vi",
          state: { kind: "NoBenefit" },
        })}
      />,
    );

    expect(await screen.findByText(/Chưa đủ dữ liệu đánh giá kỳ thi/)).toBeInTheDocument();
    expect(screen.getAllByText(/Ngữ văn/).length).toBeGreaterThan(0);
    expect(screen.getByText(/Ổn định · lệch 1,6 điểm %/)).toBeInTheDocument();
    expect(screen.getByText(/Chưa đủ lượt/)).toBeInTheDocument();
  });

  it("AC-4 & AC-5 & CR1-T7 AC-4: tóm tắt R-23 thay dòng FILL_GAP ở khối Nên ôn và bảng thống kê, giữ nguyên PRACTICE và xu hướng âm −100", async () => {
    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const strandView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => loadCr1Fixture<PracticeAnalysisResponse>("subject-missing-strand.json")}
        loadCommentary={async () => ({ fingerprint: "fp-s1", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );
    expect(await screen.findByText("45/45 câu · 3 lượt làm")).toBeInTheDocument();
    expect(screen.getByText("1 mạch chưa đủ")).toBeInTheDocument();
    expect(screen.getByText("Hình học: 3/5 câu, cần thêm 2")).toBeInTheDocument();
    expect(strandView.container.textContent).not.toContain("Luyện tiếp");
    expect(strandView.container.textContent).not.toContain("Chưa đủ độ phủ để đánh giá cả môn");
    expect(strandView.container.textContent).not.toMatch(/(?<!\d)0 câu/);
    expect(screen.getByText(/Ổn định · lệch 3,1 điểm %/)).toBeInTheDocument();
    expect(screen.getByText(/Chưa đủ lượt/)).toBeInTheDocument();
    strandView.unmount();

    const unknownView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => loadCr1Fixture<PracticeAnalysisResponse>("subject-coverage-unknown.json")}
        loadCommentary={async () => ({ fingerprint: "fp-s2", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );
    expect(await screen.findByText("chưa xác định được độ phủ")).toBeInTheDocument();
    expect(unknownView.container.textContent).not.toContain("Luyện tiếp");
    unknownView.unmount();

    navMocks.setSearch("kind=HSA&range=D90");
    const twoSubjView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => loadCr1Fixture<PracticeAnalysisResponse>("exam-two-subjects-missing.json")}
        loadCommentary={async () => ({ fingerprint: "fp-s3", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );
    const subjTable = await screen.findByRole("table", { name: "Bảng chi tiết thống kê theo môn" });
    const subjRows = within(subjTable).getAllByRole("row");
    const toanRow = subjRows.find((r) => r.textContent?.includes("Toán học"));
    const vanRow = subjRows.find((r) => r.textContent?.includes("Ngữ văn"));
    expect(toanRow?.textContent).toContain("35/45 câu · 3 lượt làm");
    expect(toanRow?.textContent).toContain("10 câu mới");
    expect(toanRow?.textContent).not.toContain("Luyện tiếp");
    expect(vanRow?.textContent).toContain("45/45 câu · 2 lượt làm");
    expect(vanRow?.textContent).toContain("1 lượt làm");
    expect(vanRow?.textContent).not.toContain("Luyện tiếp");
    expect(twoSubjView.container.textContent).not.toMatch(/(?<!\d)0 câu/);
    twoSubjView.unmount();

    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const topicMissView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => loadCr1Fixture<PracticeAnalysisResponse>("subject-enough-topic-missing.json")}
        loadCommentary={async () => ({ fingerprint: "fp-s4", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );
    const topicTable = await screen.findByRole("table", { name: "Bảng chi tiết thống kê theo chủ đề" });
    expect(topicTable.textContent).toContain("18/25 câu · 2 lượt làm");
    expect(topicTable.textContent).toContain("7 câu mới");
    expect(topicTable.textContent).not.toContain("Luyện tiếp");
    expect(
      screen.getByText((_, node) => node?.tagName === "P" && node.textContent === "Luyện tiếp: 10 câu"),
    ).toBeInTheDocument();
    topicMissView.unmount();

    const extremeView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => loadCr1Fixture<PracticeAnalysisResponse>("trend-declining-extreme.json")}
        loadCommentary={async () => ({ fingerprint: "fp-s5", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );
    expect(await screen.findByText(/Thất thường · lệch 50 điểm %/)).toBeInTheDocument();
    expect(screen.getByText(/Đi xuống · −100 điểm % so với nửa đầu/)).toBeInTheDocument();
    extremeView.unmount();
  });

  it("CR1-T7 AC-1, AC-2, AC-4: Toàn kỳ thi 5 môn bấm dòng Toán mở trang Toán giữ kỳ thi/khoảng, bảng thống kê không liệt kê mạch và nút mở 16 mạch xếp giảm dần", async () => {
    const user = userEvent.setup();
    navMocks.setSearch("kind=HSA&range=D90");
    const wholeResp = makeR23FiveSubjectsExamResponse("vi");
    const mathResp = makeR23MathSubjectResponse("vi");

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async (params) =>
          params.subjectItemId === R23_SUBJ_TOAN ? mathResp : wholeResp
        }
        loadCommentary={async () => ({
          fingerprint: "fp-r23-flow",
          locale: "vi",
          state: { kind: "NoBenefit" },
        })}
      />,
    );

    const focusSection = await screen.findByRole("region", { name: "Nên ôn gì trước?" });
    expect(
      within(focusSection).getByText("Cần làm thêm trước khi hệ thống chọn được phần cần ôn"),
    ).toBeInTheDocument();
    const links = within(focusSection).getAllByRole("link");
    expect(links).toHaveLength(5);

    const subjTable = screen.getByRole("table", { name: "Bảng chi tiết thống kê theo môn" });
    expect(subjTable.textContent).not.toContain("Chưa đủ độ phủ để đánh giá cả môn");
    expect(subjTable.textContent).not.toContain("Hàm số bậc hai và đồ thị");
    expect(subjTable.textContent).not.toContain("Luyện tiếp");
    expect(subjTable.textContent).toContain("40/45 câu · 1 lượt làm");
    expect(subjTable.textContent).toContain("5 câu mới · 2 lượt làm · 16 mạch chưa đủ");

    await user.click(links[0]!);
    await waitFor(() => {
      expect(navMocks.search).toBe(`kind=HSA&subject=${R23_SUBJ_TOAN}&range=D90`);
    });

    const toggleBtn = await screen.findByRole("button", { name: "Xem 16 mạch chưa đủ" });
    await user.click(toggleBtn);
    expect(screen.getByText("Xác suất: 1/5 câu, cần thêm 4")).toBeInTheDocument();
    expect(screen.getByText("Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1")).toBeInTheDocument();

    const topicTable = screen.getByRole("table", { name: "Bảng chi tiết thống kê theo chủ đề" });
    expect(topicTable.textContent).toContain("4/25 câu · 1 lượt làm");
    expect(topicTable.textContent).toContain("21 câu mới · 1 lượt làm");
    expect(topicTable.textContent).not.toContain("Luyện tiếp");
  });

  it("AC-8: legacy-without-cr1-fields.json giữ màn như trước CR-1, không khối mới và không hiện 0%", async () => {
    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const legacyFixture = loadCr1Fixture<PracticeAnalysisResponse>("legacy-without-cr1-fields.json");

    const { container } = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => legacyFixture}
        loadCommentary={async () => ({ fingerprint: "fp-legacy", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );

    expect(await screen.findByText("Tổng hợp từ 4 lượt có môn Toán học")).toBeInTheDocument();
    expect(container.querySelectorAll("[data-level-chip]")).toHaveLength(0);
    expect(screen.queryByRole("table", { name: "Bảng thống kê theo dạng câu" })).not.toBeInTheDocument();
    expect(screen.queryByRole("table", { name: "Bảng thống kê theo mức độ khó" })).not.toBeInTheDocument();
    expect(screen.queryByText(/Ổn định/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Xu hướng/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Luyện tiếp/)).not.toBeInTheDocument();

    const nonChartClone = container.cloneNode(true) as HTMLElement;
    for (const svg of nonChartClone.querySelectorAll("svg")) {
      svg.remove();
    }
    expect(nonChartClone.textContent).not.toContain("0%");
  });

  it("UNI-3209: ghi lại URL Phân tích luyện thi đã lọc vào cơ chế quay lại chung", async () => {
    window.sessionStorage.clear();
    navMocks.setSearch("kind=HSA&range=D30");
    const legacyFixture = loadCr1Fixture<PracticeAnalysisResponse>("legacy-without-cr1-fields.json");

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => legacyFixture}
        loadCommentary={async () => ({ fingerprint: "fp-return", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );

    await screen.findByText("Tổng hợp từ 4 lượt có môn Toán học");
    expect(readListReturnUrl("/history/analysis")).toContain("/history/analysis?kind=HSA");
    expect(readListReturnUrl("/history/analysis")).toContain("range=D30");
  });

  it("CR3 AC-117: PracticeAnalysisView hiện nhận xét sơ bộ từ commentary-v3-preliminary.json và giữ nguyên commentary-v2.json không có chip Sơ bộ", async () => {
    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const preliminaryContent = loadCr1Fixture<CommentaryOutput>("commentary-v3-preliminary.json");
    const missingAnalysis = loadCr1Fixture<PracticeAnalysisResponse>("subject-missing-strand.json");

    const prelimView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => missingAnalysis}
        loadCommentary={async () => ({
          fingerprint: "fp-av-prelim",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-av-prelim",
              createdAt: "2026-12-11T03:00:00Z",
              underReview: false,
              content: preliminaryContent,
            },
          },
        })}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText("Sơ bộ")).toHaveAttribute("data-preliminary-chip");
    expect(screen.getByTestId("commentary-preliminary-notes")).toHaveTextContent("Cấp số cộng");
    expect(screen.getByTestId("commentary-preliminary-notes")).toHaveTextContent("Giới hạn");
    prelimView.unmount();

    const enoughAnalysis = loadCr1Fixture<PracticeAnalysisResponse>("subject-enough.json");
    const v2Content = loadCr1Fixture<CommentaryOutput>("commentary-v2.json");

    const v2View = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => enoughAnalysis}
        loadCommentary={async () => ({
          fingerprint: "fp-av-v2",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-av-v2",
              createdAt: "2026-12-10T03:05:00Z",
              underReview: false,
              content: v2Content,
            },
          },
        })}
        recordView={async () => undefined}
      />,
    );

    expect(
      await screen.findByText("Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn."),
    ).toBeInTheDocument();
    expect(v2View.container.querySelector("[data-preliminary-chip]")).toBeNull();
    expect(screen.queryByTestId("commentary-preliminary-notes")).not.toBeInTheDocument();
  });
});
