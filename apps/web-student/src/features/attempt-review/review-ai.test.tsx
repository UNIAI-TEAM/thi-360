import { QueryClient } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { RealtimeProvider } from "@thi360/web-kit/realtime";
import { type ComponentProps } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import { createFakeRealtimeHub } from "@/lib/realtime/test-hub";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import { ATTEMPT_REVIEW_QUERY_KEY, type AttemptReviewResponse } from "./api";
import {
  ATTEMPT_EXPLANATIONS_QUERY_KEY,
  type ApiAiBlockState,
  type AttemptExplanationsResponse,
} from "./explanations";
import { AttemptReviewView } from "./review-view";

const ATTEMPT_ID = "44444444-4444-4444-8444-444444444401";

vi.mock("next/navigation", () => ({
  usePathname: () => `/attempts/${ATTEMPT_ID}/review`,
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(""),
}));

vi.mock("next/link", () => ({
  default: ({
    href,
    prefetch,
    children,
    ...rest
  }: ComponentProps<"a"> & { href: string; prefetch?: boolean }) => {
    void prefetch;
    return (
      <a href={href} {...rest}>
        {children}
      </a>
    );
  },
}));

function makeThreeQuestionReview(): AttemptReviewResponse {
  return {
    attemptId: ATTEMPT_ID,
    state: "SCORED",
    selectedPartCode: "P1",
    parts: [{ partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, score: 2, maxScore: 3, state: "CLOSED" }],
    items: [
      {
        itemId: "item-1",
        partId: "p1",
        partCode: "P1",
        ord: 1,
        displayNo: 1,
        questionType: "SINGLE_CHOICE",
        content: "<p>Câu 1: Thủ đô Việt Nam?</p>",
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT",
        body: {
          options: [
            { id: "o1", content: "<p>Hà Nội</p>" },
            { id: "o2", content: "<p>Huế</p>" },
          ],
        },
        studentAnswer: { type: "SINGLE_CHOICE", optionId: "o1" },
        expectedAnswer: { expectedOptionIds: ["o1"] },
        solution: "<p>Lời giải câu 1: Hà Nội là thủ đô.</p>",
      },
      {
        itemId: "item-2",
        partId: "p1",
        partCode: "P1",
        ord: 2,
        displayNo: 2,
        questionType: "SHORT_ANSWER",
        content: "<p>Câu 2: 2 + 2 = ?</p>",
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT",
        body: { answerFormat: "INTEGER" },
        studentAnswer: { type: "SHORT_ANSWER", text: "4" },
        expectedAnswer: { acceptedTexts: ["4"] },
      },
      {
        itemId: "item-3",
        partId: "p1",
        partCode: "P1",
        ord: 3,
        displayNo: 3,
        questionType: "SINGLE_CHOICE",
        content: "<p>Câu 3: Số hạng thứ năm của dãy u1=2, d=3?</p>",
        pointsMax: 1,
        earnedPoints: 0,
        outcome: "WRONG",
        body: {
          options: [
            { id: "a", content: "<p>14</p>" },
            { id: "b", content: "<p>17</p>" },
          ],
        },
        studentAnswer: { type: "SINGLE_CHOICE", optionId: "b" },
        expectedAnswer: { expectedOptionIds: ["a"] },
        solution: "<p>Lời giải câu 3: u5 = 2 + 4 × 3 = 14.</p>",
      },
      {
        itemId: "item-essay",
        partId: "p1",
        partCode: "P1",
        ord: 4,
        displayNo: 4,
        questionType: "ESSAY",
        content: "<p>Câu 4: Tự luận đã chấm</p>",
        pointsMax: 5,
        earnedPoints: 4,
        outcome: "PARTIAL",
        body: { wordLimit: 100 },
        studentAnswer: { type: "ESSAY", html: "<p>Bài làm</p>", wordCount: 2 },
      },
    ],
  };
}

function asApiContent(value: Record<string, unknown>): Record<string, never> {
  return value as unknown as Record<string, never>;
}

function makeWrongOutput(id: string, underReview = false) {
  return {
    id,
    createdAt: "2026-12-09T07:30:00Z",
    underReview,
    content: asApiContent({
      outcome: "WRONG",
      whyCorrect: "Từ \\(u_1\\) đến \\(u_5\\) có bốn khoảng cách nên đáp án là 14.",
      whyChosenWrong: "Chọn 17 là \\(u_6\\), đã cộng dư một lần công sai.",
      contentConflict: { present: underReview },
    }),
  };
}

function makeCorrectOutput(id: string) {
  return {
    id,
    createdAt: "2026-12-09T08:00:00Z",
    underReview: false,
    content: asApiContent({
      outcome: "CORRECT",
      basis: "Dãy có công sai \\(d = 3\\), thay vào công thức ra ngay 14.",
      contentConflict: { present: false },
    }),
  };
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("AttemptReviewView · Giải thích AI (T15 · UNI-3135)", () => {
  it("AC-1: mọi câu không tự luận đã chấm có nút dưới Lời giải; nhấn câu 3 chỉ câu 3 AI đang soạn nội dung, chờ trong giây lát…, rồi hiện giải thích", async () => {
    let phase: "initial" | "generating" | "ready" = "initial";
    const loadExplanations = vi.fn(async (): Promise<AttemptExplanationsResponse> => {
      if (phase === "generating") {
        phase = "ready";
        return {
          attemptId: ATTEMPT_ID,
          locale: "vi",
          items: [
            { itemId: "item-1", state: { kind: "Creatable" } },
            { itemId: "item-2", state: { kind: "Creatable" } },
            { itemId: "item-3", state: { kind: "Ready", output: makeWrongOutput("out-3") } },
            { itemId: "item-essay", state: { kind: "Hidden" } },
          ],
        };
      }
      return {
        attemptId: ATTEMPT_ID,
        locale: "vi",
        items: [
          { itemId: "item-1", state: { kind: "Creatable" } },
          { itemId: "item-2", state: { kind: "Creatable" } },
          { itemId: "item-3", state: { kind: "Creatable" } },
          { itemId: "item-essay", state: { kind: "Hidden" } },
        ],
      };
    });

    const requestExplanation = vi.fn(async (): Promise<ApiAiBlockState> => {
      phase = "generating";
      return { kind: "Generating" };
    });
    const recordView = vi.fn(async () => undefined);

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={loadExplanations}
        requestExplanation={requestExplanation}
        recordView={recordView}
        explanationPollIntervalMs={30}
      />,
    );

    const q1 = await screen.findByText("Câu 1: Thủ đô Việt Nam?");
    const q1Article = q1.closest("article")!;
    const q2Article = document.getElementById("review-item-item-2")!;
    const q3Article = document.getElementById("review-item-item-3")!;
    const essayArticle = document.getElementById("review-item-item-essay")!;

    await waitFor(() => {
      expect(within(q1Article).getByRole("button", { name: "AI giải thích" })).toBeInTheDocument();
      expect(within(q2Article).getByRole("button", { name: "AI giải thích" })).toBeInTheDocument();
      expect(within(q3Article).getByRole("button", { name: "AI giải thích" })).toBeInTheDocument();
    });
    expect(within(essayArticle).queryByRole("button", { name: "AI giải thích" })).toBeNull();

    const q3Solution = within(q3Article).getByText("Lời giải").parentElement!;
    const q3AiButton = within(q3Article).getByRole("button", { name: "AI giải thích" });
    expect(q3Solution.nextElementSibling?.contains(q3AiButton)).toBe(true);

    await userEvent.click(q3AiButton);

    expect(requestExplanation).toHaveBeenCalledTimes(1);
    expect(requestExplanation).toHaveBeenCalledWith(ATTEMPT_ID, "item-3");
    expect(within(q1Article).queryByText("AI đang soạn nội dung, chờ trong giây lát…")).toBeNull();
    expect(within(q2Article).queryByText("AI đang soạn nội dung, chờ trong giây lát…")).toBeNull();

    expect(await within(q3Article).findByText("Vì sao đáp án đúng")).toBeInTheDocument();
    expect(within(q3Article).getByText("Phương án bạn chọn sai ở đâu")).toBeInTheDocument();
    expect(within(q3Article).getByText(/bốn khoảng cách/)).toBeInTheDocument();
    expect(within(q3Article).getByRole("link", { name: "Báo nội dung AI chưa đúng" })).toHaveAttribute(
      "href",
      expect.stringContaining("kind=AI&source=out-3"),
    );

    await waitFor(() => {
      expect(recordView).toHaveBeenCalledTimes(1);
      expect(recordView).toHaveBeenCalledWith("out-3");
    });

    await userEvent.click(within(q3Article).getByRole("button", { name: "Thu gọn" }));
    expect(within(q3Article).queryByText("Vì sao đáp án đúng")).toBeNull();

    await userEvent.click(within(q3Article).getByRole("button", { name: "AI giải thích" }));
    expect(within(q3Article).getByText("Vì sao đáp án đúng")).toBeInTheDocument();
    expect(requestExplanation).toHaveBeenCalledTimes(1);
    expect(recordView).toHaveBeenCalledTimes(1);
  });

  it("AC-2: không quyền lợi chưa có bản thì không nút; câu đã có bản vẫn có nút mở và không POST tạo", async () => {
    const requestExplanation = vi.fn(async (): Promise<ApiAiBlockState> => ({ kind: "Generating" }));
    const recordView = vi.fn(async () => undefined);

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={async () => ({
          attemptId: ATTEMPT_ID,
          locale: "vi",
          items: [
            { itemId: "item-1", state: { kind: "NoBenefit" } },
            { itemId: "item-2", state: { kind: "NoBenefit" } },
            { itemId: "item-3", state: { kind: "Ready", output: makeWrongOutput("out-existing-3") } },
            { itemId: "item-essay", state: { kind: "Hidden" } },
          ],
        })}
        requestExplanation={requestExplanation}
        recordView={recordView}
      />,
    );

    const q3Article = await waitFor(() => {
      const el = document.getElementById("review-item-item-3");
      expect(el).not.toBeNull();
      return el!;
    });

    await waitFor(() => {
      expect(within(q3Article).getByRole("button", { name: "AI giải thích" })).toBeInTheDocument();
    });
    expect(within(document.getElementById("review-item-item-1")!).queryByRole("button", { name: "AI giải thích" })).toBeNull();
    expect(within(document.getElementById("review-item-item-2")!).queryByRole("button", { name: "AI giải thích" })).toBeNull();

    await userEvent.click(within(q3Article).getByRole("button", { name: "AI giải thích" }));
    expect(within(q3Article).getByText("Vì sao đáp án đúng")).toBeInTheDocument();
    expect(requestExplanation).not.toHaveBeenCalled();
    expect(recordView).toHaveBeenCalledWith("out-existing-3");
  });

  it("AC-3: PENDING_REVIEW — câu tự luận, câu cha không nút; câu con đủ điều kiện có nút; câu con tình huống 4 không nút", async () => {
    const pendingReview: AttemptReviewResponse = {
      attemptId: ATTEMPT_ID,
      state: "PENDING_REVIEW",
      selectedPartCode: "P1",
      parts: [{ partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, state: "CLOSED" }],
      items: [
        {
          itemId: "essay-graded",
          partId: "p1",
          partCode: "P1",
          ord: 1,
          displayNo: 1,
          questionType: "ESSAY",
          content: "<p>Tự luận đã chấm</p>",
          outcome: "CORRECT",
          earnedPoints: 5,
          pointsMax: 5,
          body: { wordLimit: 100 },
          studentAnswer: { type: "ESSAY", html: "<p>Bài làm</p>", wordCount: 2 },
        },
        {
          itemId: "parent-set",
          partId: "p1",
          partCode: "P1",
          ord: 2,
          displayNo: 2,
          questionType: "QUESTION_SET",
          outcome: "PARTIAL",
          body: { passage: "<p>Ngữ liệu chung cho câu chùm</p>" },
        },
        {
          itemId: "child-ok",
          parentItemId: "parent-set",
          partId: "p1",
          partCode: "P1",
          ord: 2,
          displayNo: 2,
          questionType: "SINGLE_CHOICE",
          content: "<p>Câu con đủ điều kiện</p>",
          outcome: "CORRECT",
          earnedPoints: 1,
          pointsMax: 1,
          body: { options: [{ id: "a", content: "<p>A</p>" }] },
          studentAnswer: { type: "SINGLE_CHOICE", optionId: "a" },
          expectedAnswer: { expectedOptionIds: ["a"] },
          solution: "<p>Lời giải câu con 2.</p>",
        },
        {
          itemId: "child-media-unsupported",
          parentItemId: "parent-set",
          partId: "p1",
          partCode: "P1",
          ord: 3,
          displayNo: 3,
          questionType: "SINGLE_CHOICE",
          content: "<p>Câu con có ảnh tình huống 4</p>",
          outcome: "WRONG",
          earnedPoints: 0,
          pointsMax: 1,
          body: { options: [{ id: "b", content: "<p>B</p>" }] },
          studentAnswer: { type: "SINGLE_CHOICE", optionId: "b" },
          expectedAnswer: { expectedOptionIds: ["b"] },
        },
        {
          itemId: "child-pending-essay",
          parentItemId: "parent-set",
          partId: "p1",
          partCode: "P1",
          ord: 4,
          displayNo: 4,
          questionType: "ESSAY",
          content: "<p>Câu con tự luận chờ chấm</p>",
          outcome: "PENDING_REVIEW",
          body: {},
        },
      ],
    };

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => pendingReview}
        loadExplanations={async () => ({
          attemptId: ATTEMPT_ID,
          locale: "vi",
          items: [
            { itemId: "essay-graded", state: { kind: "Hidden" } },
            { itemId: "parent-set", state: { kind: "Hidden" } },
            { itemId: "child-ok", state: { kind: "Creatable" } },
            { itemId: "child-media-unsupported", state: { kind: "MediaUnsupported" } },
            { itemId: "child-pending-essay", state: { kind: "Hidden" } },
          ],
        })}
      />,
    );

    expect(await screen.findByText("Câu con đủ điều kiện")).toBeInTheDocument();

    const essayCard = document.getElementById("review-item-essay-graded")!;
    expect(within(essayCard).queryByRole("button", { name: "AI giải thích" })).toBeNull();

    const setCard = document.getElementById("review-item-parent-set")!;
    await waitFor(() => {
      expect(within(setCard).getAllByRole("button", { name: "AI giải thích" })).toHaveLength(1);
    });
    const childOkSection = document.getElementById("child-ok-title")!.closest("section")!;
    const childUnsupportedSection = document.getElementById("child-media-unsupported-title")!.closest("section")!;
    expect(within(childOkSection).getByRole("button", { name: "AI giải thích" })).toBeInTheDocument();
    expect(within(childUnsupportedSection).queryByRole("button", { name: "AI giải thích" })).toBeNull();
  });

  it("AC-5: provider lỗi hết lượt hiện Lỗi dịch vụ + Thử lại; điểm, đáp án, lời giải vẫn hiện", async () => {
    const requestExplanation = vi
      .fn<() => Promise<ApiAiBlockState>>()
      .mockResolvedValueOnce({ kind: "Failed", failure: "TIMEOUT" })
      .mockResolvedValueOnce({ kind: "Ready", output: makeWrongOutput("out-retry-3") });

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={async () => ({
          attemptId: ATTEMPT_ID,
          locale: "vi",
          items: [{ itemId: "item-3", state: { kind: "Creatable" } }],
        })}
        requestExplanation={requestExplanation}
      />,
    );

    const q3Article = await waitFor(() => {
      const el = document.getElementById("review-item-item-3");
      expect(el).not.toBeNull();
      return el!;
    });

    await userEvent.click(await within(q3Article).findByRole("button", { name: "AI giải thích" }));
    expect((await within(q3Article).findAllByText("Lỗi dịch vụ")).length).toBeGreaterThanOrEqual(1);
    const retryBtn = within(q3Article).getByRole("button", { name: "Thử lại" });
    expect(retryBtn).toBeInTheDocument();

    expect(
      within(q3Article).getByText((_, node) => node?.tagName === "SPAN" && node.textContent === "0 / 1 điểm"),
    ).toBeInTheDocument();
    expect(within(q3Article).getByText("Đáp án đúng")).toBeInTheDocument();
    expect(within(q3Article).getByText(/Lời giải câu 3/)).toBeInTheDocument();

    await userEvent.click(retryBtn);
    expect(requestExplanation).toHaveBeenCalledTimes(2);
    expect(await within(q3Article).findByText("Vì sao đáp án đúng")).toBeInTheDocument();
  });

  it("AC-6: khoá đổi khi màn đang mở → bản cũ biến mất, khối tự động chuyển sang tạo mới", async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    let serverState: ApiAiBlockState = { kind: "Ready", output: makeWrongOutput("out-old-wrong") };

    const loadExplanations = vi.fn(async (): Promise<AttemptExplanationsResponse> => ({
      attemptId: ATTEMPT_ID,
      locale: "vi",
      items: [{ itemId: "item-3", state: serverState }],
    }));

    const requestExplanation = vi.fn(async (): Promise<ApiAiBlockState> => {
      serverState = { kind: "Ready", output: makeCorrectOutput("out-new-correct") };
      return { kind: "Generating" };
    });
    const recordView = vi.fn(async () => undefined);

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={loadExplanations}
        requestExplanation={requestExplanation}
        recordView={recordView}
        explanationPollIntervalMs={30}
      />,
      { client },
    );

    const q3Article = await waitFor(() => {
      const el = document.getElementById("review-item-item-3");
      expect(el).not.toBeNull();
      return el!;
    });

    await userEvent.click(await within(q3Article).findByRole("button", { name: "AI giải thích" }));
    expect(await within(q3Article).findByText("Vì sao đáp án đúng")).toBeInTheDocument();
    expect(requestExplanation).not.toHaveBeenCalled();

    serverState = { kind: "Creatable" };
    await act(async () => {
      await client.invalidateQueries();
    });

    await waitFor(() => {
      expect(requestExplanation).toHaveBeenCalledTimes(1);
      expect(requestExplanation).toHaveBeenCalledWith(ATTEMPT_ID, "item-3");
    });
    expect(within(q3Article).queryByText("Vì sao đáp án đúng")).toBeNull();
    expect(await within(q3Article).findByText("Căn cứ để nhận ra đáp án")).toBeInTheDocument();
    await waitFor(() => {
      expect(recordView).toHaveBeenCalledWith("out-old-wrong");
      expect(recordView).toHaveBeenCalledWith("out-new-correct");
    });
  });

  it("AC-8: trang có 10 bản Ready, chỉ mở câu 3 → đúng 1 POST .../view cho bản câu 3; hỏi lại danh sách không gửi thêm", async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const tenReview: AttemptReviewResponse = {
      attemptId: ATTEMPT_ID,
      state: "SCORED",
      selectedPartCode: "P1",
      parts: [{ partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, state: "CLOSED" }],
      items: Array.from({ length: 10 }, (_, idx) => ({
        itemId: `q-${idx + 1}`,
        partId: "p1",
        partCode: "P1",
        ord: idx + 1,
        displayNo: idx + 1,
        questionType: "SINGLE_CHOICE" as const,
        content: `<p>Câu hỏi số ${idx + 1}</p>`,
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT" as const,
        body: { options: [{ id: "o1", content: "<p>A</p>" }] },
        studentAnswer: { type: "SINGLE_CHOICE", optionId: "o1" },
        expectedAnswer: { expectedOptionIds: ["o1"] },
      })),
    };

    const loadExplanations = vi.fn(async (): Promise<AttemptExplanationsResponse> => ({
      attemptId: ATTEMPT_ID,
      locale: "vi",
      items: Array.from({ length: 10 }, (_, idx) => ({
        itemId: `q-${idx + 1}`,
        state: { kind: "Ready", output: makeCorrectOutput(`output-${idx + 1}`) },
      })),
    }));
    const recordView = vi.fn(async () => undefined);

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => tenReview}
        loadExplanations={loadExplanations}
        recordView={recordView}
      />,
      { client },
    );

    const q3Card = await waitFor(() => {
      const el = document.getElementById("review-item-q-3");
      expect(el).not.toBeNull();
      return el!;
    });
    await waitFor(() => {
      expect(within(q3Card).getByRole("button", { name: "AI giải thích" })).toBeInTheDocument();
    });
    expect(recordView).not.toHaveBeenCalled();

    await userEvent.click(within(q3Card).getByRole("button", { name: "AI giải thích" }));
    await waitFor(() => {
      expect(recordView).toHaveBeenCalledTimes(1);
      expect(recordView).toHaveBeenCalledWith("output-3");
    });

    await act(async () => {
      await client.invalidateQueries();
    });
    await waitFor(() => {
      expect(loadExplanations.mock.calls.length).toBeGreaterThanOrEqual(2);
    });
    expect(recordView).toHaveBeenCalledTimes(1);
  });

  const stateMatrix: Array<{
    name: string;
    state: ApiAiBlockState;
    clickToOpen: boolean;
    expectButton: boolean;
    expectTexts: string[];
    expectRetry?: boolean;
  }> = [
    { name: "Hidden", state: { kind: "Hidden" }, clickToOpen: false, expectButton: false, expectTexts: [] },
    { name: "NoBenefit", state: { kind: "NoBenefit" }, clickToOpen: false, expectButton: false, expectTexts: [] },
    { name: "MediaUnsupported", state: { kind: "MediaUnsupported" }, clickToOpen: false, expectButton: false, expectTexts: [] },
    {
      name: "Paused",
      state: { kind: "Paused" },
      clickToOpen: false,
      expectButton: false,
      expectTexts: ["Tính năng AI tạm ngưng"],
    },
    {
      name: "NotEnoughData",
      state: { kind: "NotEnoughData", reasons: ["Cần thêm dữ liệu chấm"] },
      clickToOpen: false,
      expectButton: false,
      expectTexts: ["Chưa đủ dữ liệu", "Cần thêm dữ liệu chấm"],
    },
    {
      name: "Generating (lần đầu)",
      state: { kind: "Generating" },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["AI đang soạn nội dung, chờ trong giây lát…"],
    },
    {
      name: "Generating (có bản cũ)",
      state: { kind: "Generating", previous: makeCorrectOutput("prev-gen") },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Đang cập nhật", "Căn cứ để nhận ra đáp án"],
    },
    {
      name: "Failed TIMEOUT",
      state: { kind: "Failed", failure: "TIMEOUT" },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Lỗi dịch vụ"],
      expectRetry: true,
    },
    {
      name: "Failed PROVIDER_UNAVAILABLE",
      state: { kind: "Failed", failure: "PROVIDER_UNAVAILABLE" },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Lỗi dịch vụ"],
      expectRetry: true,
    },
    {
      name: "Failed INVALID_RESULT",
      state: { kind: "Failed", failure: "INVALID_RESULT" },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Lỗi dịch vụ"],
      expectRetry: true,
    },
    {
      name: "Failed SOURCE_UNAVAILABLE (có bản cũ)",
      state: { kind: "Failed", failure: "SOURCE_UNAVAILABLE", previous: makeCorrectOutput("prev-fail") },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Không cập nhật được", "Căn cứ để nhận ra đáp án"],
      expectRetry: true,
    },
    {
      name: "Ready (WRONG + underReview)",
      state: { kind: "Ready", output: makeWrongOutput("ready-wrong", true) },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Vì sao đáp án đúng", "Phương án bạn chọn sai ở đâu", "Nội dung câu này đang được kiểm tra lại"],
    },
    {
      name: "Ready (PARTIAL)",
      state: {
        kind: "Ready",
        output: {
          id: "ready-partial",
          createdAt: "2026-12-09T07:30:00Z",
          underReview: false,
          content: asApiContent({
            outcome: "PARTIAL",
            parts: [
              { label: "a", status: "CORRECT", note: "Hai số liền nhau hơn kém nhau 3 đơn vị." },
              { label: "b", status: "WRONG", note: "Số thứ tư là 13, không phải 12." },
              { label: "c", status: "MISSING", note: "Tổng hai số đầu bằng 11 nên chọn Đúng." },
            ],
            contentConflict: { present: false },
          }),
        },
      },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Ý đúng", "Ý sai", "Ý thiếu", "Số thứ tư là 13"],
    },
    {
      name: "Ready (BLANK)",
      state: {
        kind: "Ready",
        output: {
          id: "ready-blank",
          createdAt: "2026-12-09T07:30:00Z",
          underReview: false,
          content: asApiContent({
            outcome: "BLANK",
            howToStart: "Ghép 1 với 10, rồi 2 với 9.",
            howToSolve: "Có 5 cặp tổng 11 nên tổng bằng 55.",
            contentConflict: { present: false },
          }),
        },
      },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Gợi ý bắt đầu", "Cách tìm đáp án", "Có 5 cặp tổng 11"],
    },
    {
      name: "Outdated (NONE)",
      state: { kind: "Outdated", previous: makeCorrectOutput("out-old"), refresh: "NONE" },
      clickToOpen: true,
      expectButton: true,
      expectTexts: ["Căn cứ để nhận ra đáp án"],
    },
  ];

  it.each(stateMatrix)("AC-7: trạng thái R-2 ($name)", async ({ state, clickToOpen, expectButton, expectTexts, expectRetry }) => {
    const view = renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={async () => ({
          attemptId: ATTEMPT_ID,
          locale: "vi",
          items: [{ itemId: "item-3", state }],
        })}
        explanationPollIntervalMs={60_000}
      />,
    );

    const q3Article = await waitFor(() => {
      const el = document.getElementById("review-item-item-3");
      expect(el).not.toBeNull();
      return el!;
    });

    if (expectButton) {
      const btn = await within(q3Article).findByRole("button", { name: "AI giải thích" });
      if (clickToOpen) {
        await userEvent.click(btn);
      }
    } else {
      await waitFor(() => {
        if (expectTexts.length > 0) {
          expect(within(q3Article).getAllByText(expectTexts[0]!).length).toBeGreaterThanOrEqual(1);
        }
      });
      expect(within(q3Article).queryByRole("button", { name: "AI giải thích" })).toBeNull();
    }

    for (const text of expectTexts) {
      expect((await within(q3Article).findAllByText(new RegExp(text))).length).toBeGreaterThanOrEqual(1);
    }
    if (expectRetry) {
      expect(within(q3Article).getByRole("button", { name: "Thử lại" })).toBeInTheDocument();
    }
    view.unmount();
  });

  it("AC-7 (en): hiển thị nhãn giải thích AI hoàn toàn bằng tiếng Anh không lẫn tiếng Việt", async () => {
    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={async () => ({
          attemptId: ATTEMPT_ID,
          locale: "en",
          items: [
            {
              itemId: "item-3",
              state: {
                kind: "Ready",
                output: {
                  id: "out-en-3",
                  createdAt: "2026-12-09T07:30:00Z",
                  underReview: false,
                  content: asApiContent({
                    outcome: "WRONG",
                    whyCorrect: "Four steps of 3 from 2 give 14.",
                    whyChosenWrong: "17 adds one extra step.",
                    contentConflict: { present: false },
                  }),
                },
              },
            },
          ],
        })}
      />,
      { locale: "en", messages: enMessages },
    );

    const q3Article = await waitFor(() => {
      const el = document.getElementById("review-item-item-3");
      expect(el).not.toBeNull();
      return el!;
    });

    await userEvent.click(await within(q3Article).findByRole("button", { name: "AI explanation" }));
    expect(within(q3Article).getByText("Why the answer is correct")).toBeInTheDocument();
    expect(within(q3Article).getByText("Where your choice went wrong")).toBeInTheDocument();
    expect(within(q3Article).getByRole("button", { name: "Collapse" })).toBeInTheDocument();
    expect(within(q3Article).getByRole("link", { name: "Report inaccurate AI content" })).toBeInTheDocument();
  });

  it("AC-1 (#11): kênh khỏe giãn nhịp 2s sang 60s và tải ngay khi có tín hiệu attempt; kênh không khỏe về 2s", async () => {
    vi.useFakeTimers();
    try {
      const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
      let ready = false;
      const loadExplanations = vi.fn(async (): Promise<AttemptExplanationsResponse> => ({
        attemptId: ATTEMPT_ID,
        locale: "vi",
        items: [
          {
            itemId: "item-3",
            state: ready ? { kind: "Ready", output: makeWrongOutput("out-sse-3") } : { kind: "Generating" },
          },
        ],
      }));

      const view = renderWithProviders(
        <RealtimeProvider hub={hub}>
          <AttemptReviewView
            attemptId={ATTEMPT_ID}
            loadCurrentSession={async () => STUDENT_SESSION}
            loadReview={async () => makeThreeQuestionReview()}
            loadExplanations={loadExplanations}
            recordView={async () => undefined}
          />
        </RealtimeProvider>,
      );

      await act(async () => {
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadExplanations).toHaveBeenCalledTimes(1);

      // Healthy channel stretches 2s -> 60s: 10s passes without polling
      await act(async () => {
        await vi.advanceTimersByTimeAsync(10_000);
      });
      expect(loadExplanations).toHaveBeenCalledTimes(1);

      // Matching attempt signal reloads immediately
      ready = true;
      await act(async () => {
        hub.emit("attempt", ATTEMPT_ID);
        await vi.advanceTimersByTimeAsync(20);
      });
      expect(loadExplanations).toHaveBeenCalledTimes(2);
      view.unmount();

      // Unhealthy channel uses 2s cadence
      const unhealthyHub = createFakeRealtimeHub({ kind: "unhealthy", reason: "eof" });
      const loadUnhealthy = vi.fn(async (): Promise<AttemptExplanationsResponse> => ({
        attemptId: ATTEMPT_ID,
        locale: "vi",
        items: [{ itemId: "item-3", state: { kind: "Generating" } }],
      }));
      const v2 = renderWithProviders(
        <RealtimeProvider hub={unhealthyHub}>
          <AttemptReviewView
            attemptId={ATTEMPT_ID}
            loadCurrentSession={async () => STUDENT_SESSION}
            loadReview={async () => makeThreeQuestionReview()}
            loadExplanations={loadUnhealthy}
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

  it("AC-8 (#11 QC-2): Generating có bản cũ -> 403 ẩn bản cũ -> 503 giữ ẩn -> 200 mới hiện lại", async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    let mode: "gen-prev" | "403" | "503" | "ready" = "gen-prev";
    const loadExplanations = vi.fn(async (): Promise<AttemptExplanationsResponse> => {
      if (mode === "403") throw new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_FORBIDDEN" });
      if (mode === "503") throw new ApiStatusError(503, "Unavailable");
      return {
        attemptId: ATTEMPT_ID,
        locale: "vi",
        items: [
          {
            itemId: "item-3",
            state:
              mode === "gen-prev"
                ? { kind: "Generating", previous: makeCorrectOutput("prev-qc2") }
                : { kind: "Ready", output: makeCorrectOutput("new-qc2") },
          },
        ],
      };
    });

    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_ID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makeThreeQuestionReview()}
        loadExplanations={loadExplanations}
        recordView={async () => undefined}
        explanationPollIntervalMs={60_000}
      />,
      { client },
    );

    const q3Article = await waitFor(() => {
      const el = document.getElementById("review-item-item-3");
      expect(el).not.toBeNull();
      return el!;
    });
    await userEvent.click(await within(q3Article).findByRole("button", { name: "AI giải thích" }));
    expect(await within(q3Article).findByText("Căn cứ để nhận ra đáp án")).toBeInTheDocument();

    // 403 hides previous explanation content immediately
    mode = "403";
    await act(async () => {
      await client.refetchQueries();
    });
    await waitFor(() => {
      expect(within(q3Article).queryByText("Căn cứ để nhận ra đáp án")).toBeNull();
    });

    // 503 stays hidden
    mode = "503";
    await act(async () => {
      await client.refetchQueries();
    });
    expect(within(q3Article).queryByText("Căn cứ để nhận ra đáp án")).toBeNull();

    // New 200 restores explanation
    mode = "ready";
    await act(async () => {
      await client.refetchQueries();
    });
    expect(await within(q3Article).findByText("Căn cứ để nhận ra đáp án")).toBeInTheDocument();
  });

  it("R1-10 (#11): đăng ký nghe attempt trước khi GET đầu lời giải kết thúc và hủy đăng ký khi không còn Generating", async () => {
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    let resolveFirst!: (val: AttemptExplanationsResponse) => void;
    const loadExplanations = vi.fn(
      () => new Promise<AttemptExplanationsResponse>((r) => { resolveFirst = r; }),
    );
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });

    renderWithProviders(
      <RealtimeProvider hub={hub}>
        <AttemptReviewView
          attemptId={ATTEMPT_ID}
          loadCurrentSession={async () => STUDENT_SESSION}
          loadReview={async () => makeThreeQuestionReview()}
          loadExplanations={loadExplanations}
          recordView={async () => undefined}
        />
      </RealtimeProvider>,
      { client },
    );

    await waitFor(() => expect(loadExplanations).toHaveBeenCalledTimes(1));
    expect(hub.subscriberCount("attempt")).toBe(1);

    await act(async () => {
      resolveFirst({ attemptId: ATTEMPT_ID, locale: "vi", items: [] });
      await Promise.resolve();
    });
    await waitFor(() => expect(hub.subscriberCount("attempt")).toBe(0));
  });

  it("R2-5 (#11): đổi attemptId tại chỗ khi hub giữ healthy vẫn gọi attachToHealthy(true) cho cache Generating của attempt mới", async () => {
    const secondAttemptId = "44444444-4444-4444-8444-444444444402";
    const hub = createFakeRealtimeHub({ kind: "healthy", lastFrameAt: 1 });
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, staleTime: 60_000 } },
    });
    client.setQueryData(
      ATTEMPT_REVIEW_QUERY_KEY(ATTEMPT_ID, STUDENT_SESSION.id),
      makeThreeQuestionReview(),
    );
    client.setQueryData(
      ATTEMPT_REVIEW_QUERY_KEY(secondAttemptId, STUDENT_SESSION.id),
      { ...makeThreeQuestionReview(), attemptId: secondAttemptId },
    );
    client.setQueryData<AttemptExplanationsResponse>(
      ATTEMPT_EXPLANATIONS_QUERY_KEY(ATTEMPT_ID, STUDENT_SESSION.id, "vi"),
      {
        attemptId: ATTEMPT_ID,
        locale: "vi",
        items: [{ itemId: "item-1", state: { kind: "Generating" } }],
      },
    );
    client.setQueryData<AttemptExplanationsResponse>(
      ATTEMPT_EXPLANATIONS_QUERY_KEY(secondAttemptId, STUDENT_SESSION.id, "vi"),
      {
        attemptId: secondAttemptId,
        locale: "vi",
        items: [{ itemId: "item-1", state: { kind: "Generating" } }],
      },
    );
    const loadExplanations = vi.fn(async (id: string): Promise<AttemptExplanationsResponse> => ({
      attemptId: id,
      locale: "vi",
      items: [{ itemId: "item-1", state: { kind: "Generating" } }],
    }));

    const view = renderWithProviders(
      <RealtimeProvider hub={hub}>
        <AttemptReviewView
          attemptId={ATTEMPT_ID}
          loadCurrentSession={async () => STUDENT_SESSION}
          loadReview={async (id) => ({ ...makeThreeQuestionReview(), attemptId: id })}
          loadExplanations={loadExplanations}
          recordView={async () => undefined}
        />
      </RealtimeProvider>,
      { client },
    );

    await waitFor(() => expect(loadExplanations).toHaveBeenCalledWith(ATTEMPT_ID));

    view.rerender(
      <RealtimeProvider hub={hub}>
        <AttemptReviewView
          attemptId={secondAttemptId}
          loadCurrentSession={async () => STUDENT_SESSION}
          loadReview={async (id) => ({ ...makeThreeQuestionReview(), attemptId: id })}
          loadExplanations={loadExplanations}
          recordView={async () => undefined}
        />
      </RealtimeProvider>,
    );
    await act(async () => {
      await new Promise((r) => setTimeout(r, 50));
    });

    expect(loadExplanations).toHaveBeenCalledWith(secondAttemptId);
  });
});
