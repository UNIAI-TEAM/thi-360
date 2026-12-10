import { act, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ADMIN_SESSION, STUDENT_SESSION } from "@/test/storefront-fixtures";
import type {
  CommentaryBlockStateDto,
  CommentaryOutputDto,
  PracticeAnalysisResponse,
} from "./api";
import { PracticeAnalysisView } from "./analysis-view";

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

const SUBJ_TOAN = "11111111-1111-4111-8111-111111111101";
const SUBJ_VAN = "11111111-1111-4111-8111-111111111102";

const navMocks = vi.hoisted(() => ({
  search: "kind=HSA&range=D90",
  replace: vi.fn(),
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/history/analysis",
  useRouter: () => ({ replace: navMocks.replace, push: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(navMocks.search),
}));

const SAMPLE_OUTPUT: CommentaryOutputDto = {
  id: "out-state-1",
  createdAt: "2026-12-09T07:30:00Z",
  underReview: false,
  content: {
    summary: "Summary note from AI commentary",
    priorities: [],
    strengths: [],
  },
};

function makeDataWithPartialNotice(): PracticeAnalysisResponse {
  return {
    analysisRunId: "run-state",
    ruleVersion: 1,
    computedAt: "2026-12-09T09:00:00Z",
    filters: {
      selectedKindCode: "HSA",
      selectedRange: "D90",
      availableKinds: [
        { code: "HSA", nameVi: "HSA", nameEn: "HSA", latestFinishedAt: "2026-12-08T10:00:00Z" },
      ],
      availableSubjects: [
        { subjectItemId: SUBJ_TOAN, code: "TOAN", nameVi: "Toán học", nameEn: "Mathematics" },
      ],
    },
    summary: {
      attemptCount: 2,
      countableCount: 50,
      answeredCount: 40,
      correctCount: 30,
      partialCount: 0,
      wrongCount: 10,
      blankCount: 10,
      completionRate: 0.8,
      accuracyRate: 0.75,
    },
    crossSubjectPriorityEnabled: false,
    focusItems: [],
    strengthItems: [],
    progress: [
      {
        attemptId: "att-1",
        examId: "ex-1",
        examName: "HSA Math 01",
        attemptScope: "SUBJECT",
        finishedAt: "2026-12-08T10:00:00Z",
        countableCount: 25,
        answeredCount: 20,
        correctCount: 15,
        accuracyRate: 0.75,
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
        practiceStatus: "PRACTICED",
        attemptCount: 2,
        answeredCount: 40,
        blankCount: 10,
        partialCount: 0,
        accuracyRate: 0.75,
        label: { code: "NEUTRAL" },
      },
      {
        subjectItemId: SUBJ_VAN,
        subjectCode: "NGUVAN",
        subjectNameVi: "Ngữ văn",
        subjectNameEn: "Literature",
        mandatory: true,
        practiceStatus: "UNPRACTICED",
        attemptCount: 0,
        answeredCount: 0,
        blankCount: 0,
        partialCount: 0,
        label: { code: "NO_DATA" },
      },
    ],
    topicStats: [],
    notices: [
      {
        code: "PARTIAL_SUBJECTS_PRACTICED",
        params: {
          examKindCode: "HSA",
          practicedSubjectCodes: ["TOAN"],
          practicedSubjectNamesVi: ["Toán học"],
          practicedSubjectNamesEn: ["Mathematics"],
        } as unknown as Record<string, Record<string, never>>,
      },
    ],
  };
}

describe("PracticeAnalysisView states & R-2 commentary matrix · AC-10", () => {
  beforeEach(() => {
    navMocks.search = "kind=HSA&range=D90";
    navMocks.replace.mockReset();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("đủ 4 trạng thái màn (đang tải, rỗng, lỗi + Thử lại, có dữ liệu) và chặn admin", async () => {
    const user = userEvent.setup();

    const adminView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => ADMIN_SESSION}
        loadAnalysis={vi.fn()}
      />,
    );
    expect(await screen.findByRole("heading", { level: 2, name: "Tài khoản quản trị" })).toBeInTheDocument();
    adminView.unmount();

    let resolvePending!: (value: PracticeAnalysisResponse) => void;
    const loadingView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={() =>
          new Promise<PracticeAnalysisResponse>((resolve) => {
            resolvePending = resolve;
          })
        }
        loadCommentary={async () => ({ fingerprint: "fp", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );
    const loadingRegion = await screen.findByRole("status", { name: "Đang tải phân tích luyện thi…" });
    expect(loadingRegion).toHaveAttribute("aria-busy", "true");
    await act(async () => {
      resolvePending({
        analysisRunId: undefined,
        ruleVersion: 1,
        filters: { selectedRange: "D90", availableKinds: [], availableSubjects: [] },
        summary: { attemptCount: 0, countableCount: 0, answeredCount: 0 },
        focusItems: [],
        strengthItems: [],
        progress: [],
        subjectStats: [],
        topicStats: [],
        notices: [{ code: "NO_SCORED_ATTEMPTS", params: {} }],
      });
    });
    expect(
      await screen.findByText("Chưa có lượt thi đã chấm trong khoảng thời gian này"),
    ).toBeInTheDocument();
    loadingView.unmount();

    let attempts = 0;
    const errorThenSuccess = vi.fn(async () => {
      attempts += 1;
      if (attempts === 1) throw new Error("boom");
      return makeDataWithPartialNotice();
    });

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={errorThenSuccess}
        loadCommentary={async () => ({ fingerprint: "fp", locale: "vi", state: { kind: "NoBenefit" } })}
      />,
    );

    expect(
      await screen.findByText("Không tải được phân tích cho khoảng thời gian này."),
    ).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    expect(
      await screen.findByText("Trong khoảng thời gian này, bạn mới luyện môn Toán học của kỳ thi HSA."),
    ).toBeInTheDocument();
    expect(screen.getByText("Ngữ văn · Chưa luyện")).toBeInTheDocument();
  });

  const R2_CASES: Array<{ name: string; dto: CommentaryBlockStateDto; expected: string | null }> = [
    { name: "Hidden", dto: { kind: "Hidden" }, expected: null },
    { name: "NoBenefit", dto: { kind: "NoBenefit" }, expected: null },
    { name: "MediaUnsupported", dto: { kind: "MediaUnsupported" }, expected: null },
    { name: "Creatable (auto-POST transitions to Generating)", dto: { kind: "Creatable" }, expected: "Đang tạo…" },
    { name: "Generating (first time)", dto: { kind: "Generating" }, expected: "Đang tạo…" },
    {
      name: "Generating (with previous)",
      dto: { kind: "Generating", previous: SAMPLE_OUTPUT },
      expected: "Đang cập nhật",
    },
    {
      name: "Failed (no previous)",
      dto: { kind: "Failed", failure: "TIMEOUT" },
      expected: "Lỗi dịch vụ",
    },
    {
      name: "Failed (with previous)",
      dto: { kind: "Failed", failure: "INVALID_RESULT", previous: SAMPLE_OUTPUT },
      expected: "Không cập nhật được",
    },
    {
      name: "Ready",
      dto: { kind: "Ready", output: SAMPLE_OUTPUT },
      expected: "Summary note from AI commentary",
    },
    {
      name: "Outdated (CREATE)",
      dto: { kind: "Outdated", previous: SAMPLE_OUTPUT, refresh: "CREATE" },
      expected: "Đang cập nhật",
    },
    {
      name: "Outdated (NONE)",
      dto: { kind: "Outdated", previous: SAMPLE_OUTPUT, refresh: "NONE" },
      expected: "Summary note from AI commentary",
    },
    { name: "Paused", dto: { kind: "Paused" }, expected: "Tính năng AI tạm ngưng" },
    {
      name: "NotEnoughData",
      dto: { kind: "NotEnoughData", reasons: ["Cần thêm 7 câu mới"] },
      expected: "Cần thêm 7 câu mới",
    },
  ];

  it.each(R2_CASES)("trạng thái R-2 của nhận xét AI: $name", async ({ dto, expected }) => {
    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeDataWithPartialNotice()}
        loadCommentary={async () => ({
          fingerprint: "fp-r2",
          locale: "vi",
          state: dto,
        })}
        requestCommentary={async () => ({
          fingerprint: "fp-r2",
          locale: "vi",
          state:
            dto.kind === "Outdated"
              ? { kind: "Generating", previous: dto.previous }
              : { kind: "Generating" },
        })}
        recordView={async () => undefined}
        commentaryPollIntervalMs={60_000}
      />,
    );

    expect(await screen.findByText("Tổng hợp từ 2 lượt")).toBeInTheDocument();
    if (expected === null) {
      expect(screen.queryByText("Nhận xét của AI")).not.toBeInTheDocument();
    } else {
      const matches = await screen.findAllByText(expected);
      expect(matches.length).toBeGreaterThan(0);
    }
  });

  it("chế độ tiếng Anh (en) không lẫn ký tự tiếng Việt có dấu", async () => {
    const { container } = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeDataWithPartialNotice()}
        loadCommentary={async () => ({
          fingerprint: "fp-en",
          locale: "en",
          state: { kind: "Ready", output: SAMPLE_OUTPUT },
        })}
        recordView={async () => undefined}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(
      await screen.findByText(
        "In this time range, you have only practiced Mathematics for HSA.",
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "Practice analysis" })).toBeInTheDocument();
    expect(await screen.findByText("Summary note from AI commentary")).toBeInTheDocument();
    expect(VIETNAMESE_DIACRITIC_RE.test(container.textContent ?? "")).toBe(false);
  });
});
