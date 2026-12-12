import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { AttemptReviewResponse } from "@/features/attempt-review/api";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptResultResponse, CatalogOptionResponse } from "./api";
import { AttemptResultView } from "./result-view";

vi.mock("next/navigation", () => ({
  usePathname: () => "/attempts/77777777-7777-4777-8777-777777777701/result",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
}));

const EXAM_KINDS: CatalogOptionResponse[] = [
  { id: "ek-1", code: "SPT", nameVi: "SPT", nameEn: "SPT", displayOrder: 1, value: 1 },
];
const SUBJECTS: CatalogOptionResponse[] = [];

function makeScoredResult(overrides: Partial<AttemptResultResponse> = {}): AttemptResultResponse {
  return {
    attemptId: "77777777-7777-4777-8777-777777777701",
    examId: "88888888-8888-4888-8888-888888888801",
    examVersionNo: 1,
    examName: "Đề tự luận có phúc khảo",
    examKindCode: "SPT",
    scope: "FULL",
    attemptNo: 1,
    state: "SCORED",
    regrading: false,
    rawScore: 6,
    displayScore: 6,
    rawMaxScore: 10,
    scaleMax: 10,
    reviewAvailable: true,
    ...overrides,
  };
}

function makeReviewForAppeal(attemptId: string): AttemptReviewResponse {
  return {
    attemptId,
    state: "SCORED",
    parts: [{ partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, state: "CLOSED" }],
    items: [
      {
        itemId: "aaaa2222-2222-4222-8222-222222222241",
        partId: "p1",
        partCode: "P1",
        ord: 1,
        displayNo: 41,
        questionType: "ESSAY",
        content: "<p>Viết bài luận</p>",
        pointsMax: 10,
        earnedPoints: 6,
        outcome: "PARTIAL",
      },
    ],
  };
}

describe("AttemptResultView · trạng thái và luồng phúc khảo (AC-6, ĐT 68, 70, 74)", () => {
  it("hiện nút Phúc khảo, hạn cửa sổ, số lần còn lại; gửi xong tải lại kết quả thành Đang xét phúc khảo và Còn 2 lần", async () => {
    const user = userEvent.setup();
    const attemptId = "77777777-7777-4777-8777-777777777768";
    const loadResult = vi
      .fn<(id: string) => Promise<AttemptResultResponse>>()
      .mockResolvedValueOnce(
        makeScoredResult({
          attemptId,
          appeal: {
            canSubmit: true,
            windowEndsAt: "2026-12-19T08:00:00Z",
            remaining: 3,
          },
        }),
      )
      .mockResolvedValueOnce(
        makeScoredResult({
          attemptId,
          appeal: {
            canSubmit: false,
            windowEndsAt: "2026-12-19T08:00:00Z",
            remaining: 2,
            openCase: { state: "SUBMITTED" },
          },
        }),
      );
    const submitAppeal = vi
      .fn()
      .mockResolvedValue({ state: "SUBMITTED", submittedAt: "2026-12-12T08:00:00Z" });

    renderWithProviders(
      <AttemptResultView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={loadResult}
        loadReview={async () => makeReviewForAppeal(attemptId)}
        submitAppeal={submitAppeal}
      />,
    );

    const appealBtn = await screen.findByRole("button", { name: "Phúc khảo" });
    expect(screen.getByText("Còn 3 lần")).toBeInTheDocument();
    expect(screen.getByText(/Có thể phúc khảo đến 19\/12\/2026 15:00/)).toBeInTheDocument();

    await user.click(appealBtn);
    await user.click(await screen.findByText("Câu 41"));
    await user.type(
      screen.getByLabelText("Lý do phúc khảo"),
      "Em xin phúc khảo câu 41 vì bài làm đã trình bày đầy đủ các ý chính.",
    );
    await user.click(screen.getByRole("button", { name: "Gửi phúc khảo" }));

    await waitFor(() => {
      expect(screen.getByText("Đang xét phúc khảo")).toBeInTheDocument();
    });
    expect(screen.getByText("Còn 2 lần")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Phúc khảo" })).not.toBeInTheDocument();
  });

  it("hiện đủ 4 trạng thái phúc khảo: Đang xét phúc khảo, Đang chấm lại, Đã có kết quả phúc khảo: 6 → 4, Không chấp nhận: <lý do>", async () => {
    // 1. SUBMITTED
    const submittedView = renderWithProviders(
      <AttemptResultView
        attemptId="77777777-7777-4777-8777-777777777711"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeScoredResult({
            attemptId: "77777777-7777-4777-8777-777777777711",
            appeal: { canSubmit: false, remaining: 2, openCase: { state: "SUBMITTED" } },
          })
        }
      />,
    );
    expect(await screen.findByText("Đang xét phúc khảo")).toBeInTheDocument();
    submittedView.unmount();

    // 2. APPROVED (regrading)
    const approvedView = renderWithProviders(
      <AttemptResultView
        attemptId="77777777-7777-4777-8777-777777777712"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeScoredResult({
            attemptId: "77777777-7777-4777-8777-777777777712",
            state: "PENDING_REVIEW",
            regrading: true,
            appeal: { canSubmit: false, remaining: 2, openCase: { state: "APPROVED" } },
          })
        }
      />,
    );
    expect((await screen.findAllByText("Đang chấm lại")).length).toBeGreaterThanOrEqual(2);
    approvedView.unmount();

    // 3. RESOLVED: 6 -> 4
    const resolvedView = renderWithProviders(
      <AttemptResultView
        attemptId="77777777-7777-4777-8777-777777777713"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeScoredResult({
            attemptId: "77777777-7777-4777-8777-777777777713",
            displayScore: 4,
            rawScore: 4,
            appeal: {
              canSubmit: true,
              windowEndsAt: "2026-12-20T08:00:00Z",
              remaining: 2,
              last: { state: "RESOLVED", before: 6, after: 4 },
            },
          })
        }
      />,
    );
    expect(await screen.findByText("Đã có kết quả phúc khảo: 6 → 4")).toBeInTheDocument();
    expect(screen.getByText("Còn 2 lần")).toBeInTheDocument();
    resolvedView.unmount();

    // 4. REJECTED with reason
    renderWithProviders(
      <AttemptResultView
        attemptId="77777777-7777-4777-8777-777777777714"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeScoredResult({
            attemptId: "77777777-7777-4777-8777-777777777714",
            displayScore: 4,
            rawScore: 4,
            appeal: {
              canSubmit: true,
              windowEndsAt: "2026-12-21T08:00:00Z",
              remaining: 1,
              last: { state: "REJECTED", rejectReason: "Bài chấm phúc khảo đã đủ căn cứ" },
            },
          })
        }
      />,
    );
    expect(await screen.findByText(/Không chấp nhận:/)).toBeInTheDocument();
    expect(screen.getByText("Bài chấm phúc khảo đã đủ căn cứ")).toBeInTheDocument();
    expect(screen.getByText("Còn 1 lần")).toBeInTheDocument();
  });

  it("trạng thái phúc khảo hiển thị đầy đủ tiếng Anh khi locale là en", async () => {
    renderWithProviders(
      <AttemptResultView
        attemptId="77777777-7777-4777-8777-777777777715"
        loadCurrentSession={async () => STUDENT_SESSION}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
        loadResult={async () =>
          makeScoredResult({
            attemptId: "77777777-7777-4777-8777-777777777715",
            displayScore: 4,
            appeal: {
              canSubmit: true,
              windowEndsAt: "2026-12-20T08:00:00Z",
              remaining: 2,
              last: { state: "RESOLVED", before: 6, after: 4 },
            },
          })
        }
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Appeal result: 6 → 4")).toBeInTheDocument();
    expect(screen.getByText("2 remaining")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Request appeal" })).toBeInTheDocument();
  });
});
