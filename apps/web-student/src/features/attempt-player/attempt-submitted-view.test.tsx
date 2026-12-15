import { act, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { ApiStatusError } from "@/lib/api/client";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { AttemptSubmittedView } from "./attempt-submitted-view";
import type { AttemptStateResponse } from "./mappers";

vi.mock("@/features/attempt-result/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/attempt-result/api")>()),
  loadAttemptResult: () => Promise.reject(new Error("no network in tests")),
}));

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/attempts/att-1",
}));

function makeScoredSingleSubjectState(
  overrides: Partial<AttemptStateResponse> = {},
): AttemptStateResponse {
  return {
    attemptId: "att-1",
    state: "SCORED",
    examName: "Rush B",
    examKindCode: "HSA",
    scope: "SUBJECT",
    attemptNo: 1,
    startedAt: "2026-12-07T08:10:00Z", // 15:10 Asia/Ho_Chi_Minh
    serverNow: "2026-12-07T08:17:00Z",
    parts: [
      {
        ord: 1,
        partId: "part-1",
        partName: "Phần 1",
        state: "CLOSED",
        closedAt: "2026-12-07T08:17:00Z", // 15:17 Asia/Ho_Chi_Minh
        items: [
          {
            itemId: "q1",
            displayNo: 1,
            questionType: "SINGLE_CHOICE",
            componentCode: "TOAN",
            answer: { type: "SINGLE_CHOICE", optionId: "opt-a" },
          },
          {
            itemId: "q2",
            displayNo: 2,
            questionType: "TRUE_FALSE",
            componentCode: "TOAN",
            questionBody: {
              type: "TRUE_FALSE",
              statements: [
                { id: "s1", content: "A" },
                { id: "s2", content: "B" },
              ],
            },
            answer: { type: "TRUE_FALSE", statements: { s1: true } },
          },
          {
            itemId: "q3",
            displayNo: 3,
            questionType: "SINGLE_CHOICE",
            componentCode: "TOAN",
          },
        ],
      },
    ],
    ...overrides,
  };
}

describe("AttemptSubmittedView", () => {
  it("hiển thị đầy đủ nội dung theo mockup: link quay lại, hero, nút hành động, thông tin bài, trạng thái và 3 ô tóm tắt", () => {
    const { container } = renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState()}
        endReason="SUBMITTED"
      />,
    );

    const main = screen.getByRole("main");

    // Link quay lại phía trên
    expect(within(main).getByRole("link", { name: "Bài thi của tôi" })).toHaveAttribute(
      "href",
      "/home",
    );

    // Hero: tiêu đề, phụ đề, 2 nút hành động
    expect(
      within(main).getByRole("heading", { level: 1, name: "Nộp bài thành công" }),
    ).toBeInTheDocument();
    expect(within(main).getByText("Đã chấm xong, kết quả đã sẵn sàng.")).toBeInTheDocument();
    expect(within(main).getByRole("link", { name: "Xem kết quả" })).toHaveAttribute(
      "href",
      "/attempts/att-1/result",
    );
    expect(within(main).getByRole("link", { name: "Về Bài thi của tôi" })).toHaveAttribute(
      "href",
      "/home",
    );

    // Hình minh họa SVG inline mang aria-hidden="true"
    const decorativeSvgs = container.querySelectorAll('main svg[aria-hidden="true"]');
    expect(decorativeSvgs.length).toBeGreaterThan(0);

    // Thông tin bài + dòng Kỳ thi · Môn · Lần n + nhãn trạng thái
    const examHeading = within(main).getByRole("heading", { level: 2, name: "Rush B" });
    expect(examHeading).toHaveAttribute("data-exam-content");
    expect(within(main).getByText("HSA")).toBeInTheDocument();
    expect(within(main).getByText("Toán học")).toBeInTheDocument();
    expect(within(main).getByText("Lần 1")).toBeInTheDocument();

    const statusChip = within(main).getByText("Đã chấm");
    expect(statusChip).toHaveAttribute("data-tone", "success");

    // 3 ô tóm tắt: Nộp lúc, Thời gian làm bài, Đã trả lời
    expect(within(main).getByText("Nộp lúc")).toBeInTheDocument();
    expect(within(main).getByText("07/12/2026 15:17")).toBeInTheDocument();

    expect(within(main).getByText("Thời gian làm bài")).toBeInTheDocument();
    expect(within(main).getByText("7 phút")).toBeInTheDocument();

    expect(within(main).getByText("Đã trả lời")).toBeInTheDocument();
    expect(within(main).getByText("2/3 câu")).toBeInTheDocument();
  });

  it.each([
    { state: "GRADING" as const, label: "Đang chấm", tone: "info" },
    { state: "PENDING_REVIEW" as const, label: "Chờ chấm", tone: "warning" },
    { state: "SCORED" as const, label: "Đã chấm", tone: "success" },
    { state: "GRADING_ERROR" as const, label: "Đang xử lý kết quả", tone: "danger" },
  ])("hiển thị đúng nhãn và tông trạng thái chấm cho $state", ({ state, label, tone }) => {
    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState({ state })}
        endReason="SUBMITTED"
      />,
    );

    const chip = screen.getByText(label);
    expect(chip).toHaveAttribute("data-tone", tone);
  });

  it("giữ đúng tiêu đề khi hết giờ (TIME_UP) và quá hạn chọn phần 3 (CHOICE_TIMEOUT)", () => {
    const first = renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState({ state: "GRADING" })}
        endReason="TIME_UP"
      />,
    );
    expect(
      screen.getByRole("heading", { level: 1, name: "Đã hết giờ làm bài" }),
    ).toBeInTheDocument();
    first.unmount();

    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState({ state: "GRADING" })}
        endReason="CHOICE_TIMEOUT"
      />,
    );
    expect(
      screen.getByRole("heading", { level: 1, name: "Đã quá thời gian chọn phần 3" }),
    ).toBeInTheDocument();
  });

  it("hiển thị nhãn phạm vi cho bài thi nhiều môn và tính đúng tổng câu khi có phần bị bỏ qua", () => {
    const multiSubjectState = makeScoredSingleSubjectState({
      scope: "FULL",
      parts: [
        {
          ord: 1,
          partId: "p1",
          state: "CLOSED",
          closedAt: "2026-12-07T08:15:00Z",
          items: [
            {
              itemId: "q1",
              displayNo: 1,
              questionType: "SINGLE_CHOICE",
              componentCode: "TOAN",
              answer: { type: "SINGLE_CHOICE", optionId: "a" },
            },
            {
              itemId: "q2",
              displayNo: 2,
              questionType: "SINGLE_CHOICE",
              componentCode: "VAN",
            },
          ],
        },
        {
          ord: 2,
          partId: "p2",
          state: "SKIPPED",
          closedAt: "2026-12-07T08:30:00Z",
          questionCount: 3,
          items: [],
        },
      ],
    });

    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={multiSubjectState}
        endReason="TIME_UP"
      />,
    );

    expect(screen.getByText("Bài thi FULL")).toBeInTheDocument();
    expect(screen.getByText("07/12/2026 15:30")).toBeInTheDocument();
    expect(screen.getByText("20 phút")).toBeInTheDocument();
    expect(screen.getByText("1/5 câu")).toBeInTheDocument();
  });

  it("ưu tiên finishedAt từ phản hồi nộp bài và hiện dấu gạch ngang khi thiếu dữ liệu thay vì bịa số", () => {
    const minimalState: AttemptStateResponse = {
      attemptId: "att-min",
      state: "GRADING",
      examName: "Đề tối thiểu",
      serverNow: "2026-12-07T09:00:00Z",
      parts: [],
    };

    const view = renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-min"
        attemptState={minimalState}
        endReason="SUBMITTED"
      />,
    );
    expect(screen.getAllByText("—")).toHaveLength(3);
    view.unmount();

    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-min"
        attemptState={{ ...minimalState, startedAt: "2026-12-07T08:00:00Z" }}
        endReason="SUBMITTED"
        finishedAt="2026-12-07T09:05:00Z"
      />,
    );
    expect(screen.getByText("07/12/2026 16:05")).toBeInTheDocument();
    expect(screen.getByText("1 giờ 5 phút")).toBeInTheDocument();
    expect(screen.getByText("—")).toBeInTheDocument();
  });

  it("hiển thị đầy đủ tiếng Anh không trộn ngôn ngữ khi locale là en", () => {
    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState()}
        endReason="SUBMITTED"
      />,
      { locale: "en", messages: enMessages },
    );

    const main = screen.getByRole("main");
    expect(within(main).getByRole("link", { name: "My exams" })).toBeInTheDocument();
    expect(
      within(main).getByRole("heading", { level: 1, name: "Submitted successfully" }),
    ).toBeInTheDocument();
    expect(within(main).getByText("Graded. Your result is ready.")).toBeInTheDocument();
    expect(within(main).getByRole("link", { name: "View result" })).toBeInTheDocument();
    expect(within(main).getByRole("link", { name: "Back to My exams" })).toBeInTheDocument();
    expect(within(main).getByText("Mathematics")).toBeInTheDocument();
    expect(within(main).getByText("Attempt 1")).toBeInTheDocument();
    expect(within(main).getByText("Scored")).toBeInTheDocument();
    expect(within(main).getByText("Submitted at")).toBeInTheDocument();
    expect(within(main).getByText("Time spent")).toBeInTheDocument();
    expect(within(main).getByText("7 min")).toBeInTheDocument();
    expect(within(main).getByText("Answered")).toBeInTheDocument();
    expect(within(main).getByText("2/3 questions")).toBeInTheDocument();
  });

  it("rơi về nhãn phạm vi (scope) khi mã môn duy nhất là mã lạ và không có trong danh mục choiceSubjectsByCode", () => {
    const customSubjectState = makeScoredSingleSubjectState({
      scope: "SUBJECT",
      parts: [
        {
          ord: 1,
          partId: "part-1",
          state: "CLOSED",
          closedAt: "2026-12-07T08:17:00Z",
          items: [
            {
              itemId: "q1",
              displayNo: 1,
              questionType: "SINGLE_CHOICE",
              componentCode: "CUSTOM_SUB_99",
              answer: { type: "SINGLE_CHOICE", optionId: "opt-a" },
            },
          ],
        },
      ],
    });

    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={customSubjectState}
        endReason="SUBMITTED"
      />,
    );

    const main = screen.getByRole("main");
    expect(within(main).getByText("HSA")).toBeInTheDocument();
    expect(within(main).getByText("Bài thi theo môn")).toBeInTheDocument();
    expect(within(main).getByText("Lần 1")).toBeInTheDocument();
    expect(within(main).queryByText("CUSTOM_SUB_99")).toBeNull();
  });

  it("mở lúc đang chấm: tự hỏi lại kết quả, chấm xong thì đổi nhãn (bật lên một lần), dòng phụ, hiện điểm", async () => {
    const loadResult = vi
      .fn()
      .mockResolvedValue({ attemptId: "att-1", state: "SCORED", displayScore: 7.5, scaleMax: 10 });
    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState({ state: "GRADING" })}
        endReason="SUBMITTED"
        userId="user-1"
        loadResult={loadResult}
      />,
    );

    expect(screen.getByText("Đang chấm")).toBeInTheDocument();
    expect(
      screen.getByText("Bài làm đã được ghi nhận. Hệ thống đang tính điểm, trang sẽ tự cập nhật."),
    ).toHaveAttribute("aria-live", "polite");

    const chip = await screen.findByText("Đã chấm");
    expect(chip).toHaveAttribute("data-tone", "success");
    expect(chip).toHaveClass("student-success-pop");
    expect(loadResult).toHaveBeenCalledWith("att-1");
    expect(screen.getByText("Đã chấm xong, kết quả đã sẵn sàng.")).toBeInTheDocument();
    expect(screen.getByText("Tổng điểm")).toBeInTheDocument();
    expect(screen.getByText("/10")).toBeInTheDocument();
  });

  it("mở lại khi đã chấm: hiện điểm nhưng không chạy hiệu ứng chuyển trạng thái", async () => {
    const loadResult = vi
      .fn()
      .mockResolvedValue({ attemptId: "att-1", state: "SCORED", displayScore: 8, scaleMax: 10 });
    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState()}
        endReason="SUBMITTED"
        userId="user-1"
        loadResult={loadResult}
      />,
    );

    expect(await screen.findByText("Tổng điểm")).toBeInTheDocument();
    expect(screen.getByText("Đã chấm")).not.toHaveClass("student-success-pop");
  });

  it("chờ chấm tay: không hiện điểm, không hiệu ứng", async () => {
    const loadResult = vi.fn().mockResolvedValue({ attemptId: "att-1", state: "PENDING_REVIEW" });
    renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState({ state: "GRADING" })}
        endReason="SUBMITTED"
        loadResult={loadResult}
      />,
    );

    expect(await screen.findByText("Chờ chấm")).toBeInTheDocument();
    expect(screen.queryByText("Tổng điểm")).toBeNull();
    expect(screen.getByText("Bài làm của bạn đã được ghi nhận.")).toBeInTheDocument();
  });

  it("AC-8 (#8): 200 -> 403 tài nguyên trên AttemptSubmittedView ẩn điểm cũ", async () => {
    const loadResult = vi
      .fn()
      .mockResolvedValueOnce({ attemptId: "att-1", state: "SCORED", displayScore: 9.25, scaleMax: 10 })
      .mockRejectedValueOnce(new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_FORBIDDEN" }));

    const { client } = renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-1"
        attemptState={makeScoredSingleSubjectState()}
        endReason="SUBMITTED"
        userId="user-1"
        loadResult={loadResult}
      />,
    );

    expect(await screen.findByText("Tổng điểm")).toBeInTheDocument();
    expect(screen.getByText("/10")).toBeInTheDocument();

    await act(async () => {
      await client.refetchQueries();
    });

    await waitFor(() => {
      expect(screen.queryByText("Tổng điểm")).toBeNull();
    });
  });

  it("R1-7 (#8): AttemptSubmittedView 200 -> 403 -> 503 -> 200 muộn đang bay không mở lại -> 200 mới hiện lại", async () => {
    let resolveStale!: (v: unknown) => void;
    let call = 0;
    const loadResult = vi.fn(() => {
      call += 1;
      if (call === 1) return Promise.resolve({ attemptId: "att-r17", state: "SCORED", displayScore: 8.5, scaleMax: 10 });
      if (call === 2) return new Promise((r) => { resolveStale = r; });
      if (call === 3) return Promise.reject(new ApiStatusError(403, "Forbidden", { code: "ATTEMPT_FORBIDDEN" }));
      if (call === 4) return Promise.reject(new ApiStatusError(503, "Unavailable"));
      return Promise.resolve({ attemptId: "att-r17", state: "SCORED", displayScore: 9.5, scaleMax: 10 });
    });

    const { client } = renderWithProviders(
      <AttemptSubmittedView
        attemptId="att-r17"
        attemptState={makeScoredSingleSubjectState()}
        endReason="SUBMITTED"
        userId="user-1"
        loadResult={loadResult as never}
      />,
    );

    expect(await screen.findByText("8,5")).toBeInTheDocument();

    void client.refetchQueries();
    await waitFor(() => expect(call).toBe(2));

    await act(async () => {
      await client.refetchQueries();
    });
    expect(screen.queryByText("8,5")).toBeNull();
    expect(screen.queryByText("Tổng điểm")).toBeNull();

    await act(async () => {
      await client.refetchQueries();
    });
    expect(screen.queryByText("Tổng điểm")).toBeNull();

    await act(async () => {
      resolveStale({ attemptId: "att-r17", state: "SCORED", displayScore: 7.25, scaleMax: 10 });
      await Promise.resolve();
    });
    expect(screen.queryByText("7,25")).toBeNull();

    await act(async () => {
      await client.refetchQueries();
    });
    expect(await screen.findByText("9,5")).toBeInTheDocument();
  });
});
