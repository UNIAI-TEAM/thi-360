import { readFileSync } from "node:fs";
import path from "node:path";
import { QueryClient } from "@tanstack/react-query";
import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { useSyncExternalStore } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import enMessages from "@/messages/en.json";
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
    expect(v2View.container.querySelector("[data-preliminary-chip]")).toBeNull();
    expect(screen.queryByTestId("commentary-preliminary-subtitle")).not.toBeInTheDocument();
    expect(screen.queryByTestId("commentary-preliminary-notes")).not.toBeInTheDocument();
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

  it("CR3 AC-117: commentary-v3-preliminary.json hiện chip trung tính Sơ bộ, dòng phụ, 2 note đúng thứ tự, khối Còn thiếu (vi & en) và không tô màu Thế mạnh/Cần củng cố", async () => {
    const loadFixture = <T,>(name: string) =>
      JSON.parse(
        readFileSync(path.resolve(__dirname, "../../../../../contracts/fixtures/cr1", name), "utf8"),
      ) as T;

    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const analysis = loadFixture<PracticeAnalysisResponse>("subject-missing-strand.json");
    const preliminaryContent = loadFixture<CommentaryOutput>("commentary-v3-preliminary.json");

    const viView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => analysis}
        loadCommentary={async () => ({
          fingerprint: "fp-v3-prelim",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-v3-prelim",
              createdAt: "2026-12-11T03:00:00Z",
              underReview: false,
              content: preliminaryContent,
            },
          },
        })}
        recordView={async () => undefined}
      />,
    );

    const chip = await viView.findByText("Sơ bộ");
    expect(chip).toHaveAttribute("data-preliminary-chip");
    expect(chip.className).toContain("bg-neutral-bg");
    expect(chip.className).not.toMatch(/bg-(success|warning|danger)|text-(success|warning|danger)/);

    const subtitle = screen.getByTestId("commentary-preliminary-subtitle");
    expect(subtitle).toHaveTextContent(
      "Dựa trên kết quả đã làm, chưa đủ dữ liệu để đánh giá chính thức.",
    );

    const summaryEl = screen.getByText(/Nhận xét sơ bộ dựa trên 1 lượt làm/);
    const notesSection = screen.getByTestId("commentary-preliminary-notes");
    expect(notesSection).toHaveTextContent("Nhận xét sơ bộ");

    const noteItems = Array.from(notesSection.querySelectorAll("[data-preliminary-note]"));
    expect(noteItems).toHaveLength(2);
    expect(noteItems[0]!.textContent).toContain("Cấp số cộng");
    expect(noteItems[0]!.textContent).toContain("Cấp số cộng là phần có kết quả thấp nhất trong lượt này.");
    expect(noteItems[0]!.textContent).toContain("Kết quả");
    expect(noteItems[0]!.textContent).toContain("Đúng 2/6 câu (33%), sai 4 câu, qua 1 lượt làm");
    expect(noteItems[0]!.textContent).toContain("Quan sát");
    expect(noteItems[0]!.textContent).toContain("Nên làm");
    expect(noteItems[0]!.textContent).toContain(
      "Xem lại 4 câu sai trong lượt vừa làm, rồi làm thêm một đề Toán để có thêm dữ liệu.",
    );
    expect(noteItems[1]!.textContent).toContain("Giới hạn");
    expect(noteItems[1]!.textContent).toContain("Đúng 5/6 câu (83%), sai 1 câu, qua 1 lượt làm");

    for (const noteEl of noteItems) {
      const html = noteEl.outerHTML;
      expect(html).not.toMatch(/(?:bg|text|border)-(?:success|warning|danger)/);
    }

    const missingLabel = screen.getByText("Còn thiếu");
    expect(
      screen.getByText("Cần thêm 28 câu và 2 lượt làm để hệ thống đánh giá chính thức môn Toán học."),
    ).toBeInTheDocument();

    expect(
      subtitle.compareDocumentPosition(summaryEl) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(
      summaryEl.compareDocumentPosition(notesSection) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
    expect(
      notesSection.compareDocumentPosition(missingLabel) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();

    viView.unmount();

    const enView = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => analysis}
        loadCommentary={async () => ({
          fingerprint: "fp-v3-prelim-en",
          locale: "en",
          state: {
            kind: "Ready",
            output: {
              id: "out-v3-prelim-en",
              createdAt: "2026-12-11T03:00:00Z",
              underReview: false,
              content: preliminaryContent,
            },
          },
        })}
        recordView={async () => undefined}
      />,
      { locale: "en", messages: enMessages },
    );

    const enChip = await enView.findByText("Preliminary");
    expect(enChip).toHaveAttribute("data-preliminary-chip");
    expect(screen.getByTestId("commentary-preliminary-subtitle")).toHaveTextContent(
      "Based on your results so far; not enough data for a full evaluation yet.",
    );
    const enNotes = screen.getByTestId("commentary-preliminary-notes");
    expect(enNotes).toHaveTextContent("Preliminary notes");
    expect(enNotes).toHaveTextContent("Result");
    expect(enNotes).toHaveTextContent("Observation");
    expect(enNotes).toHaveTextContent("Next action");
  });

  it("CR3 AC-117: chế độ thường có mục ưu tiên và preliminaryNotes (không preliminary) → không chip Sơ bộ, không dòng phụ, note nằm sau mục ưu tiên", async () => {
    const loadFixture = <T,>(name: string) =>
      JSON.parse(
        readFileSync(path.resolve(__dirname, "../../../../../contracts/fixtures/cr1", name), "utf8"),
      ) as T;

    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const subjectFixture = loadFixture<PracticeAnalysisResponse>("subject-enough.json");
    const v2Content = loadFixture<CommentaryOutput>("commentary-v2.json");

    const mixedContent: CommentaryOutput = {
      ...v2Content,
      preliminaryNotes: [
        {
          targetKind: "TOPIC",
          targetId: "00000000-0000-7000-8300-000000000199",
          targetName: "Tổ hợp xác suất",
          group: "LOWER",
          focus: "Tổ hợp xác suất mới có ít câu nên chỉ ghi nhận bước đầu.",
          evidence: "Đúng 2/5 câu (40%), sai 3 câu, qua 1 lượt làm",
          observation: "Nhầm giữa hoán vị và tổ hợp ở câu đếm cách chọn.",
          nextAction: "Xem lại 3 câu sai và làm thêm bài tập đếm cơ bản.",
        },
      ],
    };

    const { container } = renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => subjectFixture}
        loadCommentary={async () => ({
          fingerprint: "fp-v3-mixed",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-v3-mixed",
              createdAt: "2026-12-11T03:10:00Z",
              underReview: false,
              content: mixedContent,
            },
          },
        })}
        recordView={async () => undefined}
      />,
    );

    const priorityText = await screen.findByText(
      "Luyện thêm 10 câu mới ở mức Thông hiểu, tập trung dạng Trả lời ngắn.",
    );
    const notesSection = screen.getByTestId("commentary-preliminary-notes");
    expect(notesSection).toHaveTextContent("Nhận xét sơ bộ");
    expect(notesSection).toHaveTextContent("Tổ hợp xác suất");
    expect(notesSection).toHaveTextContent("Đúng 2/5 câu (40%), sai 3 câu, qua 1 lượt làm");

    expect(container.querySelector("[data-preliminary-chip]")).toBeNull();
    expect(screen.queryByTestId("commentary-preliminary-subtitle")).not.toBeInTheDocument();
    expect(
      priorityText.compareDocumentPosition(notesSection) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
  });

  it("CR3 AC-113c: preliminary=true với preliminaryNotes rỗng → hiện chip Sơ bộ, dòng phụ, summary, Còn thiếu nhưng không hiện tiêu đề danh sách note trống", async () => {
    const loadFixture = <T,>(name: string) =>
      JSON.parse(
        readFileSync(path.resolve(__dirname, "../../../../../contracts/fixtures/cr1", name), "utf8"),
      ) as T;

    navMocks.setSearch("kind=HSA&subject=00000000-0000-7000-8200-000000000201&range=D90");
    const analysis = loadFixture<PracticeAnalysisResponse>("subject-missing-strand.json");

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => analysis}
        loadCommentary={async () => ({
          fingerprint: "fp-v3-empty-notes",
          locale: "vi",
          state: {
            kind: "Ready",
            output: {
              id: "out-v3-empty-notes",
              createdAt: "2026-12-11T03:15:00Z",
              underReview: false,
              content: {
                summary: "Nhận xét sơ bộ dựa trên 1 lượt làm: còn 10 câu bỏ trống.",
                priorities: [],
                strengths: [],
                preliminary: true,
                preliminaryNotes: [],
                notEnoughData: {
                  whatIsMissing: "Cần thêm 45 câu và 2 lượt làm.",
                  recommendedNextStep: "Hoàn thành thêm 2 lượt làm đề đầy đủ.",
                },
              },
            },
          },
        })}
        recordView={async () => undefined}
      />,
    );

    expect(await screen.findByText("Sơ bộ")).toHaveAttribute("data-preliminary-chip");
    expect(screen.getByTestId("commentary-preliminary-subtitle")).toBeInTheDocument();
    expect(screen.getByText("Nhận xét sơ bộ dựa trên 1 lượt làm: còn 10 câu bỏ trống.")).toBeInTheDocument();
    expect(screen.queryByTestId("commentary-preliminary-notes")).not.toBeInTheDocument();
    expect(screen.getByText("Cần thêm 45 câu và 2 lượt làm.")).toBeInTheDocument();
  });

  it("AC-1 (#14): kênh khỏe giãn nhịp 2s sang 60s và tải ngay khi có tín hiệu practice.commentary; kênh không khỏe giữ 2s", async () => {
    vi.useFakeTimers();
    try {
      navMocks.setSearch("kind=HSA&range=D90");
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      let ready = false;
      const loadCommentary = vi.fn(async (): Promise<CommentaryResponse> => ({
        fingerprint: "fp-sse-14",
        locale: "vi",
        state: ready
          ? {
              kind: "Ready",
              output: {
                id: "out-sse-14",
                createdAt: "2026-12-15T03:00:00Z",
                underReview: false,
                content: {
                  summary: "Nhận xét mới cập nhật qua SSE.",
                  priorities: [],
                  strengths: [],
                },
              },
            }
          : { kind: "Generating" },
      }));

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <PracticeAnalysisView
            loadCurrentSession={async () => STUDENT_SESSION}
            loadAnalysis={async () => makeAnalysis()}
            loadCommentary={loadCommentary}
            recordView={async () => undefined}
          />
        </RealtimeProvider>,
      );

      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadCommentary).toHaveBeenCalledTimes(1);

      // Healthy channel stretches 2s -> 60s
      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadCommentary).toHaveBeenCalledTimes(1);

      // Signal reloads immediately
      ready = true;
      await act(async () => {
        hub.emit("practice.commentary", STUDENT_SESSION.id);
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadCommentary).toHaveBeenCalledTimes(2);
      expect(screen.getByText("Nhận xét mới cập nhật qua SSE.")).toBeInTheDocument();
      view.unmount();

      // Unhealthy channel polls every 2s
      const unhealthyHub = createFakeRealtimeHub({ kind: "unhealthy", reason: "eof" });
      const loadUnhealthy = vi.fn(async (): Promise<CommentaryResponse> => ({
        fingerprint: "fp-fallback-14",
        locale: "vi",
        state: { kind: "Generating" },
      }));
      const v2 = renderWithProviders(
        <RealtimeProvider hub={unhealthyHub}>
          <PracticeAnalysisView
            loadCurrentSession={async () => STUDENT_SESSION}
            loadAnalysis={async () => makeAnalysis()}
            loadCommentary={loadUnhealthy}
            recordView={async () => undefined}
          />
        </RealtimeProvider>,
      );
      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadUnhealthy).toHaveBeenCalledTimes(1);
      await act(async () => {
        await vi.advanceTimersByTimeAsync(2_000);
      });
      expect(loadUnhealthy.mock.calls.length).toBeGreaterThanOrEqual(2);
      v2.unmount();
    } finally {
      vi.useRealTimers();
    }
  });

  it("AC-8 (#14 QC-2): 200 -> 403 ẩn nhận xét cũ -> 503 giữ ẩn -> 200 mới hiện lại", async () => {
    navMocks.setSearch("kind=HSA&range=D90");
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    let mode: "ok" | "403" | "503" | "ok2" = "ok";
    const loadCommentary = vi.fn(async (): Promise<CommentaryResponse> => {
      if (mode === "403") throw new ApiStatusError(403, "Forbidden", { code: "ANALYSIS_FORBIDDEN" });
      if (mode === "503") throw new ApiStatusError(503, "Unavailable");
      return {
        fingerprint: "fp-qc2-14",
        locale: "vi",
        state: {
          kind: "Ready",
          output: {
            id: mode === "ok" ? "out-old" : "out-new",
            createdAt: "2026-12-15T03:00:00Z",
            underReview: false,
            content: {
              summary: mode === "ok" ? "Nhận xét cũ cần ẩn khi 403." : "Nhận xét mới sau hồi phục.",
              priorities: [],
              strengths: [],
            },
          },
        },
      };
    });

    renderWithProviders(
      <PracticeAnalysisView
        loadCurrentSession={async () => STUDENT_SESSION}
        loadAnalysis={async () => makeAnalysis()}
        loadCommentary={loadCommentary}
        recordView={async () => undefined}
      />,
      { client },
    );

    expect(await screen.findByText("Nhận xét cũ cần ẩn khi 403.")).toBeInTheDocument();

    mode = "403";
    await act(async () => {
      await client.refetchQueries();
    });
    await waitFor(() => {
      expect(screen.queryByText("Nhận xét cũ cần ẩn khi 403.")).toBeNull();
    });

    mode = "503";
    await act(async () => {
      await client.refetchQueries();
    });
    expect(screen.queryByText("Nhận xét cũ cần ẩn khi 403.")).toBeNull();

    mode = "ok2";
    await act(async () => {
      await client.refetchQueries();
    });
    expect(await screen.findByText("Nhận xét mới sau hồi phục.")).toBeInTheDocument();
  });

  it("R1-10 (#14): đăng ký nghe practice.commentary trước khi GET đầu kết thúc và hủy đăng ký khi không còn Generating", async () => {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let resolveFirst!: (val: CommentaryResponse) => void;
    const loadCommentary = vi.fn(
      () => new Promise<CommentaryResponse>((r) => { resolveFirst = r; }),
    );
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });

    renderWithProviders(
      <RealtimeProvider hub={hub}>
        <PracticeAnalysisView
          loadCurrentSession={async () => STUDENT_SESSION}
          loadAnalysis={async () => makeAnalysis()}
          loadCommentary={loadCommentary}
          recordView={async () => undefined}
        />
      </RealtimeProvider>,
      { client },
    );

    await waitFor(() => expect(loadCommentary).toHaveBeenCalledTimes(1));
    expect(hub.subscriberCount("practice.commentary")).toBe(1);

    await act(async () => {
      resolveFirst({
        fingerprint: "fp-done",
        locale: "vi",
        state: { kind: "Creatable" },
      });
      await Promise.resolve();
    });
    await waitFor(() => expect(hub.subscriberCount("practice.commentary")).toBe(0));
  });
});
