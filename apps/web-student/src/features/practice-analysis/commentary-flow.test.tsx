import { readFileSync } from "node:fs";
import path from "node:path";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type {
  CommentaryOutput,
  CommentaryResponse,
  CommentaryScopeParams,
  PracticeAnalysisQueryParams,
  PracticeAnalysisResponse,
} from "./api";
import { PracticeAnalysisView } from "./analysis-view";

const SUBJ_TOAN = "11111111-1111-4111-8111-111111111101";
const TOPIC_CSC = "11111111-1111-4111-8111-111111111201";

const navMocks = vi.hoisted(() => ({
  search: "kind=HSA&range=D90",
  listeners: new Set<() => void>(),
  setSearch(next: string) {
    this.search = next;
    for (const listener of this.listeners) listener();
  },
  replace: vi.fn((url: string) => {
    const idx = url.indexOf("?");
    navMocks.setSearch(idx >= 0 ? url.slice(idx + 1) : "");
  }),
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

function makeAnalysis(): PracticeAnalysisResponse {
  return {
    analysisRunId: "run-1",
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
      attemptCount: 4,
      countableCount: 80,
      answeredCount: 75,
      correctCount: 50,
      partialCount: 0,
      wrongCount: 25,
      blankCount: 5,
      completionRate: 0.9375,
      accuracyRate: 0.667,
    },
    crossSubjectPriorityEnabled: true,
    focusItems: [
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
            attemptId: "att-1",
            itemId: "item-1",
            questionId: "q-1",
            outcome: "WRONG",
            answeredAt: "2026-11-20T08:00:00Z",
          },
        ],
        suggestions: { kind: "STOREFRONT", storefrontKind: "HSA", items: [] },
      },
    ],
    strengthItems: [],
    progress: [],
    fullExamScores: [],
    subjectStats: [],
    topicStats: [],
    notices: [],
  };
}

function makeCommentaryContent(note: string): CommentaryOutput {
  return {
    summary: note,
    priorities: [
      {
        targetKind: "TOPIC",
        targetId: TOPIC_CSC,
        focus: `Trọng tâm: ${note}`,
        evidence: "10/25 câu đúng qua 3 lượt trong 90 ngày.",
        observation: "Sai phép cộng công sai ở câu 1.",
        whyPriority: "Chủ đề cần củng cố.",
        nextAction: "Ôn công thức \\(u_n = u_1 + (n-1)d\\).",
        selfCheck: "Thử tính u5 với u1 = 2, d = 3.",
      },
    ],
    strengths: [],
  };
}

describe("Commentary flow · AC-9 & P-12", () => {
  beforeEach(() => {
    navMocks.setSearch("kind=HSA&range=D90");
    navMocks.replace.mockClear();
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("ca 1 (dữ liệu mới): hiện bản cũ kèm Đang cập nhật, gửi đúng MỘT POST cho mỗi fingerprint, poll tới Ready và ghi nhận lượt xem", async () => {
    const oldOutput = {
      id: "out-old",
      createdAt: "2026-12-08T08:00:00Z",
      content: makeCommentaryContent("Bản cũ cần làm mới"),
      underReview: false,
    };
    const newOutput = {
      id: "out-new",
      createdAt: "2026-12-09T09:05:00Z",
      content: makeCommentaryContent("Bản mới đã cập nhật"),
      underReview: false,
    };

    let getCount = 0;
    const loadCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => {
      getCount += 1;
      if (getCount === 1) {
        return {
          fingerprint: "fp-2",
          locale: "vi",
          state: { kind: "Outdated", previous: oldOutput, refresh: "CREATE" },
        };
      }
      return {
        fingerprint: "fp-2",
        locale: "vi",
        state: { kind: "Ready", output: newOutput },
      };
    });

    const requestCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => ({
      fingerprint: "fp-2",
      locale: "vi",
      state: { kind: "Generating", previous: oldOutput },
    }));
    const recordView = vi.fn(async () => undefined);

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeAnalysis()}
        loadCommentary={loadCommentary}
        requestCommentary={requestCommentary}
        recordView={recordView}
        commentaryPollIntervalMs={40}
      />,
    );

    expect(await screen.findByText(/Trọng tâm: Bản cũ cần làm mới/)).toBeInTheDocument();
    await waitFor(() => {
      expect(requestCommentary).toHaveBeenCalledTimes(1);
    });
    expect(screen.getAllByText("Đang cập nhật").length).toBeGreaterThan(0);

    expect(await screen.findByText(/Trọng tâm: Bản mới đã cập nhật/)).toBeInTheDocument();
    expect(requestCommentary).toHaveBeenCalledTimes(1);
    await waitFor(() => {
      expect(recordView).toHaveBeenCalledWith("out-old");
      expect(recordView).toHaveBeenCalledWith("out-new");
    });
    expect(recordView).toHaveBeenCalledTimes(2);
  });

  it("ca 2 (tác vụ lỗi còn bản cũ): hiện bản cũ kèm Không cập nhật được + Thử lại, bấm Thử lại gửi POST mới", async () => {
    const user = userEvent.setup();
    const oldOutput = {
      id: "out-prev",
      createdAt: "2026-12-08T08:00:00Z",
      content: makeCommentaryContent("Bản cũ khi lỗi"),
      underReview: false,
    };
    const recoveredOutput = {
      id: "out-ok",
      createdAt: "2026-12-09T09:10:00Z",
      content: makeCommentaryContent("Bản phục hồi"),
      underReview: false,
    };

    const loadCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => ({
      fingerprint: "fp-err",
      locale: "vi",
      state: { kind: "Failed", failure: "TIMEOUT", previous: oldOutput },
    }));
    const requestCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => ({
      fingerprint: "fp-err",
      locale: "vi",
      state: { kind: "Ready", output: recoveredOutput },
    }));

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeAnalysis()}
        loadCommentary={loadCommentary}
        requestCommentary={requestCommentary}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText(/Trọng tâm: Bản cũ khi lỗi/)).toBeInTheDocument();
    expect(screen.getAllByText("Không cập nhật được").length).toBeGreaterThan(0);
    expect(requestCommentary).not.toHaveBeenCalled();

    await user.click(screen.getByRole("button", { name: "Thử lại" }));

    expect(requestCommentary).toHaveBeenCalledTimes(1);
    expect(await screen.findByText(/Trọng tâm: Bản phục hồi/)).toBeInTheDocument();
  });

  it("ca 3 (bản cũ mất căn cứ): không hiện bản cũ, chỉ hiện Lỗi dịch vụ + Thử lại trong khi số liệu hệ thống vẫn hiện", async () => {
    const loadCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => ({
      fingerprint: "fp-invalidated",
      locale: "vi",
      state: { kind: "Failed", failure: "PROVIDER_UNAVAILABLE" },
    }));
    const requestCommentary = vi.fn<() => Promise<CommentaryResponse>>();

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeAnalysis()}
        loadCommentary={loadCommentary}
        requestCommentary={requestCommentary}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText("10/25 câu đúng · 3 lượt")).toBeInTheDocument();
    expect((await screen.findAllByText("Lỗi dịch vụ")).length).toBeGreaterThan(0);
    expect(screen.getByRole("button", { name: "Thử lại" })).toBeInTheDocument();
    expect(screen.queryByText(/Trọng tâm:/)).not.toBeInTheDocument();
    expect(requestCommentary).not.toHaveBeenCalled();
  });

  it("ca 4 (mất quyền tạo): hiện bản cũ, không hiện Đang cập nhật và không bao giờ gửi POST", async () => {
    const oldOutput = {
      id: "out-readonly",
      createdAt: "2026-12-07T08:00:00Z",
      content: makeCommentaryContent("Bản cũ chỉ đọc"),
      underReview: false,
    };

    const loadCommentary = vi.fn<() => Promise<CommentaryResponse>>(async () => ({
      fingerprint: "fp-readonly",
      locale: "vi",
      state: { kind: "Outdated", previous: oldOutput, refresh: "NONE" },
    }));
    const requestCommentary = vi.fn<() => Promise<CommentaryResponse>>();

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeAnalysis()}
        loadCommentary={loadCommentary}
        requestCommentary={requestCommentary}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText(/Trọng tâm: Bản cũ chỉ đọc/)).toBeInTheDocument();
    await act(async () => {
      await new Promise((r) => setTimeout(r, 30));
    });
    expect(screen.queryByText("Đang cập nhật")).not.toBeInTheDocument();
    expect(requestCommentary).not.toHaveBeenCalled();
  });

  it("ca 5 (URL có ?subject=TOAN chưa chuẩn hoá UUID): không gọi GET/POST commentary cho toàn kỳ thi mà chỉ gọi sau khi chuẩn hoá về subjectItemId (Creatable gửi đúng 1 POST)", async () => {
    navMocks.setSearch("kind=HSA&subject=TOAN&range=D90");

    const loadAnalysis = vi.fn(async (params: PracticeAnalysisQueryParams): Promise<PracticeAnalysisResponse> => {
      const base = makeAnalysis();
      return {
        ...base,
        filters: {
          ...base.filters,
          selectedSubjectItemId: params.subjectItemId,
        },
      };
    });

    const newOutput = {
      id: "out-subj-1",
      createdAt: "2026-12-09T09:15:00Z",
      content: makeCommentaryContent("Bản nhận xét riêng môn Toán"),
      underReview: false,
    };

    const loadCommentary = vi.fn<
      (params: CommentaryScopeParams) => Promise<CommentaryResponse>
    >(async () => ({
      fingerprint: "fp-toan-1",
      locale: "vi",
      state: { kind: "Creatable" },
    }));
    const requestCommentary = vi.fn<
      (params: CommentaryScopeParams) => Promise<CommentaryResponse>
    >(async () => ({
      fingerprint: "fp-toan-1",
      locale: "vi",
      state: { kind: "Ready", output: newOutput },
    }));
    const recordView = vi.fn(async () => undefined);

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={loadAnalysis}
        loadCommentary={loadCommentary}
        requestCommentary={requestCommentary}
        recordView={recordView}
      />,
    );

    expect(await screen.findByText(/Trọng tâm: Bản nhận xét riêng môn Toán/)).toBeInTheDocument();
    expect(navMocks.search).toBe(`kind=HSA&subject=${SUBJ_TOAN}&range=D90`);

    expect(loadCommentary).toHaveBeenCalledTimes(1);
    expect(loadCommentary).toHaveBeenCalledWith({
      kind: "HSA",
      subjectItemId: SUBJ_TOAN,
      range: "D90",
    });
    expect(requestCommentary).toHaveBeenCalledTimes(1);
    expect(requestCommentary).toHaveBeenCalledWith({
      kind: "HSA",
      subjectItemId: SUBJ_TOAN,
      range: "D90",
    });
    await waitFor(() => {
      expect(recordView).toHaveBeenCalledWith("out-subj-1");
    });
  });

  it("CR1-T4 AC-7: commentary-v2.json hiện trend trong khối Tiến bộ và practicePlan dưới đúng mục ưu tiên; commentary-v1-legacy.json không lỗi, không ô trống", async () => {
    const loadFixture = <T,>(name: string) =>
      JSON.parse(
        readFileSync(path.resolve(__dirname, "../../../../../contracts/fixtures/cr1", name), "utf8"),
      ) as T;

    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const subjectFixture = loadFixture<PracticeAnalysisResponse>("subject-enough.json");
    const v2Content = loadFixture<CommentaryOutput>("commentary-v2.json");

    const v2View = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => subjectFixture}
        loadCommentary={async () => ({
          fingerprint: "fp-v2",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-v2",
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
    expect(
      screen.getByText(
        "Qua 4 lượt làm, kết quả còn dao động (lệch 11,2 điểm %) nhưng xu hướng tiến bộ rõ với +20,0 điểm % so với nửa đầu.",
      ),
    ).toBeInTheDocument();
    v2View.unmount();

    const legacyAnalysis = loadFixture<PracticeAnalysisResponse>("legacy-without-cr1-fields.json");
    const v1Content = loadFixture<CommentaryOutput>("commentary-v1-legacy.json");

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => legacyAnalysis}
        loadCommentary={async () => ({
          fingerprint: "fp-v1",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-v1",
              createdAt: "2026-12-09T08:05:00Z",
              underReview: false,
              content: v1Content,
            },
          },
        })}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText("Cấp số cộng", { selector: "dd, p, span" })).toBeInTheDocument();
    expect(screen.queryByTestId("commentary-trend-note")).not.toBeInTheDocument();
    expect(screen.queryByText("Luyện tiếp")).not.toBeInTheDocument();
  });
});
