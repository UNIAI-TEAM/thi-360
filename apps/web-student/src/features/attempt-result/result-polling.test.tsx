import { act, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import {
  ESSAY_AI_POLL_INTERVAL_MS,
  ESSAY_AI_POLL_TIMEOUT_MS,
  GRADING_POLL_INTERVAL_MS,
  PENDING_REVIEW_POLL_INTERVAL_MS,
  type AttemptResultResponse,
  type CatalogOptionResponse,
} from "./api";
import { AttemptResultView } from "./result-view";
import { resultPollInterval } from "./use-attempt-result-query";

vi.mock("next/navigation", () => ({
  usePathname: () => "/attempts/44444444-4444-4444-8444-444444444401/result",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
}));

const EXAM_KINDS: CatalogOptionResponse[] = [
  { id: "ek-1", code: "SPT", nameVi: "SPT", nameEn: "SPT", displayOrder: 1, value: 1 },
];
const SUBJECTS: CatalogOptionResponse[] = [];

function makeResult(overrides: Partial<AttemptResultResponse> = {}): AttemptResultResponse {
  return {
    attemptId: "44444444-4444-4444-8444-444444444401",
    examId: "55555555-5555-4555-8555-555555555501",
    examVersionNo: 1,
    examName: "Đề tự cập nhật",
    examKindCode: "SPT",
    scope: "FULL",
    attemptNo: 1,
    state: "PENDING_REVIEW",
    regrading: false,
    rawMaxScore: 50,
    scaleMax: 50,
    reviewAvailable: true,
    essayAiPending: false,
    ...overrides,
  };
}

function setVisibility(state: DocumentVisibilityState) {
  Object.defineProperty(document, "visibilityState", {
    configurable: true,
    value: state,
  });
  document.dispatchEvent(new Event("visibilitychange"));
}

describe("resultPollInterval (bảng nhịp R-8)", () => {
  it("trả đúng nhịp theo trạng thái lượt, AI pending, phúc khảo mở và tab ẩn", () => {
    expect(resultPollInterval(undefined)).toBe(false);
    expect(resultPollInterval(makeResult({ state: "GRADING" }))).toBe(GRADING_POLL_INTERVAL_MS);
    expect(resultPollInterval(makeResult({ state: "GRADING" }), { gradingTimedOut: true })).toBe(false);
    expect(resultPollInterval(makeResult({ state: "PENDING_REVIEW", essayAiPending: true }))).toBe(
      ESSAY_AI_POLL_INTERVAL_MS,
    );
    expect(
      resultPollInterval(makeResult({ state: "PENDING_REVIEW", essayAiPending: true }), {
        aiPendingTimedOut: true,
      }),
    ).toBe(PENDING_REVIEW_POLL_INTERVAL_MS);
    expect(resultPollInterval(makeResult({ state: "PENDING_REVIEW", essayAiPending: false }))).toBe(
      PENDING_REVIEW_POLL_INTERVAL_MS,
    );
    expect(resultPollInterval(makeResult({ state: "PENDING_REVIEW", regrading: true }))).toBe(
      PENDING_REVIEW_POLL_INTERVAL_MS,
    );
    expect(
      resultPollInterval(
        makeResult({ state: "SCORED", appeal: { canSubmit: false, remaining: 2, openCase: { state: "SUBMITTED" } } }),
      ),
    ).toBe(PENDING_REVIEW_POLL_INTERVAL_MS);
    expect(resultPollInterval(makeResult({ state: "SCORED" }))).toBe(false);
    expect(resultPollInterval(makeResult({ state: "PENDING_REVIEW" }), { hidden: true })).toBe(false);
  });
});

describe("AttemptResultView · tự cập nhật (AC-4, ĐT 39, 40)", () => {
  afterEach(() => {
    setVisibility("visible");
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  it("ĐT 39: PENDING_REVIEW -> máy chủ đổi SCORED -> trong 60s hiện điểm tổng, sau đó không còn lời gọi", async () => {
    vi.useFakeTimers();
    const attemptId = "44444444-4444-4444-8444-444444444439";
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValueOnce(makeResult({ attemptId, state: "PENDING_REVIEW", essayAiPending: false }))
      .mockResolvedValueOnce(
        makeResult({
          attemptId,
          state: "SCORED",
          rawScore: 44,
          displayScore: 44,
          scaleMax: 50,
          essayAiPending: false,
        }),
      );

    const view = renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={loadResult}
      />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);
    expect(screen.getAllByText("Chờ chấm").length).toBeGreaterThanOrEqual(1);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(PENDING_REVIEW_POLL_INTERVAL_MS);
    });
    expect(loadResult).toHaveBeenCalledTimes(2);
    expect(screen.getByText("44")).toBeInTheDocument();

    // Không hỏi lại nữa sau khi đã SCORED và không có phúc khảo mở
    await act(async () => {
      await vi.advanceTimersByTimeAsync(PENDING_REVIEW_POLL_INTERVAL_MS * 3);
    });
    expect(loadResult).toHaveBeenCalledTimes(2);
    view.unmount();
  });

  it("ĐT 40: AI nháp đang tạo công bố sau 8s -> trong vòng 5s sau đó (mốc 10s) hiện điểm sơ bộ", async () => {
    vi.useFakeTimers();
    const attemptId = "44444444-4444-4444-8444-444444444440";
    let elapsed = 0;
    const loadResult = vi.fn<(id: string) => Promise<AttemptResultResponse>>(async () => {
      if (elapsed >= 8_000) {
        return makeResult({
          attemptId,
          state: "PENDING_REVIEW",
          essayAiPending: false,
          preliminary: {
            items: [{ itemId: "ai-1", number: 1, points: 7, max: 10, summary: "AI xong" }],
            total: { rawScore: 43, displayScore: 43, scaleMax: 50 },
          },
        });
      }
      return makeResult({ attemptId, state: "PENDING_REVIEW", essayAiPending: true });
    });

    const view = renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={loadResult}
      />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);
    expect(screen.queryByText("Tổng sơ bộ: 43/50")).not.toBeInTheDocument();

    // Mốc 5s: chưa công bố (8s)
    elapsed = 5_000;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(ESSAY_AI_POLL_INTERVAL_MS);
    });
    expect(loadResult).toHaveBeenCalledTimes(2);
    expect(screen.queryByText("Tổng sơ bộ: 43/50")).not.toBeInTheDocument();

    // Mốc 10s (trong vòng 5s sau khi công bố ở 8s): hiện điểm sơ bộ
    elapsed = 10_000;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(ESSAY_AI_POLL_INTERVAL_MS);
    });
    expect(loadResult).toHaveBeenCalledTimes(3);
    expect(screen.getByText("Tổng sơ bộ: 43/50")).toBeInTheDocument();
    view.unmount();
  });

  it("essayAiPending quá 2 phút chuyển từ nhịp 5s sang nhịp 60s", async () => {
    vi.useFakeTimers();
    const attemptId = "44444444-4444-4444-8444-444444444441";
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ attemptId, state: "PENDING_REVIEW", essayAiPending: true }));

    const view = renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={loadResult}
      />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(ESSAY_AI_POLL_TIMEOUT_MS + 100);
    });
    const callsAfterTimeout = loadResult.mock.calls.length;

    // 15s sau khi chuyển sang 60s -> chưa gọi thêm
    await act(async () => {
      await vi.advanceTimersByTimeAsync(15_000);
    });
    expect(loadResult).toHaveBeenCalledTimes(callsAfterTimeout);

    // Đủ 60s -> gọi thêm 1 lần
    await act(async () => {
      await vi.advanceTimersByTimeAsync(45_000);
    });
    expect(loadResult).toHaveBeenCalledTimes(callsAfterTimeout + 1);
    view.unmount();
  });

  it("tab ẩn -> dừng gọi hoàn toàn; quay lại hiện -> gọi ngay lập tức", async () => {
    vi.useFakeTimers();
    const attemptId = "44444444-4444-4444-8444-444444444442";
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValue(makeResult({ attemptId, state: "PENDING_REVIEW", essayAiPending: false }));

    const view = renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={loadResult}
      />,
    );

    await act(async () => {
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // Ẩn tab suốt 10 phút -> 0 lời gọi
    await act(async () => {
      setVisibility("hidden");
    });
    await act(async () => {
      await vi.advanceTimersByTimeAsync(10 * 60_000);
    });
    expect(loadResult).toHaveBeenCalledTimes(1);

    // Hiện lại tab -> gọi ngay
    await act(async () => {
      setVisibility("visible");
      await vi.advanceTimersByTimeAsync(20);
    });
    expect(loadResult).toHaveBeenCalledTimes(2);
    view.unmount();
  });
});
