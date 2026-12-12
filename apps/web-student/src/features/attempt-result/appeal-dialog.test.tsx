import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { AttemptReviewResponse } from "@/features/attempt-review/api";
import { ApiStatusError } from "@/lib/api/client";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import type { AppealView, SubmitAppealRequest } from "./api";
import { AppealDialog } from "./appeal-dialog";

const ATTEMPT_ID = "66666666-6666-4666-8666-666666666601";

function makeReviewFixture(): AttemptReviewResponse {
  return {
    attemptId: ATTEMPT_ID,
    state: "SCORED",
    parts: [{ partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, state: "CLOSED" }],
    items: [
      {
        itemId: "eeee1111-1111-4111-8111-111111111100",
        partId: "p1",
        partCode: "P1",
        ord: 1,
        displayNo: 1,
        questionType: "SINGLE_CHOICE",
        earnedPoints: 1,
        pointsMax: 1,
        outcome: "CORRECT",
      },
      {
        itemId: "eeee1111-1111-4111-8111-111111111102",
        partId: "p1",
        partCode: "P1",
        ord: 3,
        displayNo: 42,
        questionType: "ESSAY",
        earnedPoints: 7.5,
        pointsMax: 10,
        outcome: "PARTIAL",
      },
      {
        itemId: "eeee1111-1111-4111-8111-111111111103",
        partId: "p1",
        partCode: "P1",
        ord: 4,
        displayNo: 43,
        questionType: "ESSAY",
        earnedPoints: 0,
        pointsMax: 10,
        outcome: "BLANK",
      },
      {
        itemId: "eeee1111-1111-4111-8111-111111111104",
        partId: "p1",
        partCode: "P1",
        ord: 5,
        displayNo: 44,
        questionType: "ESSAY",
        pointsMax: 10,
        outcome: "PENDING_REVIEW",
      },
      {
        itemId: "eeee1111-1111-4111-8111-111111111101",
        partId: "p1",
        partCode: "P1",
        ord: 2,
        displayNo: 41,
        questionType: "ESSAY",
        earnedPoints: 6,
        pointsMax: 10,
        outcome: "PARTIAL",
      },
    ],
  };
}

describe("AppealDialog (AC-6, ĐT 68, 72, 74)", () => {
  it("chặn tại chỗ khi chưa chọn câu hoặc lý do < 20 ký tự; lọc đúng câu tự luận đủ điều kiện, hiện đủ hai dòng nhắc và không lộ UUID", async () => {
    const user = userEvent.setup();
    const submitAppeal = vi.fn();

    renderWithProviders(
      <AppealDialog
        open
        onOpenChange={vi.fn()}
        attemptId={ATTEMPT_ID}
        userId="u-1"
        locale="vi"
        loadReview={async () => makeReviewFixture()}
        submitAppeal={submitAppeal}
        onSubmitted={vi.fn()}
      />,
    );

    expect(await screen.findByText("Câu 41")).toBeInTheDocument();
    expect(screen.getByText("Câu 42")).toBeInTheDocument();
    expect(screen.queryByText("Câu 1")).not.toBeInTheDocument();
    expect(screen.queryByText("Câu 43")).not.toBeInTheDocument();
    expect(screen.queryByText("Câu 44")).not.toBeInTheDocument();
    expect(screen.getByText("6/10 điểm")).toBeInTheDocument();
    expect(screen.getByText("Điểm sau phúc khảo có thể tăng hoặc giảm.")).toBeInTheDocument();
    expect(
      screen.getByText("Bài được chấm ẩn danh, đừng ghi họ tên hay email vào lý do."),
    ).toBeInTheDocument();
    expect(screen.queryByText(/eeee1111/)).not.toBeInTheDocument();

    const checkboxes = screen.getAllByRole("checkbox");
    expect(checkboxes).toHaveLength(2);

    await user.type(screen.getByLabelText("Lý do phúc khảo"), "Ngắn quá!");
    await user.click(screen.getByRole("button", { name: "Gửi phúc khảo" }));

    expect(screen.getByText("Vui lòng chọn ít nhất một câu tự luận.")).toBeInTheDocument();
    expect(screen.getByText("Lý do phúc khảo phải có ít nhất 20 ký tự.")).toBeInTheDocument();
    expect(submitAppeal).not.toHaveBeenCalled();
  });

  it("gửi lại trong cùng lần mở hộp thoại dùng đúng cùng Idempotency-Key; đóng mở lại sinh khóa mới", async () => {
    const user = userEvent.setup();
    const loadReview = vi.fn(async () => makeReviewFixture());
    const submitAppeal = vi
      .fn<(attemptId: string, req: SubmitAppealRequest, key: string) => Promise<AppealView>>()
      .mockRejectedValueOnce(new Error("network glitch"))
      .mockResolvedValueOnce({ state: "SUBMITTED", submittedAt: "2026-12-12T08:00:00Z" })
      .mockResolvedValueOnce({ state: "SUBMITTED", submittedAt: "2026-12-12T08:05:00Z" });
    const onOpenChange = vi.fn();
    const onSubmitted = vi.fn();

    const view = renderWithProviders(
      <AppealDialog
        open
        onOpenChange={onOpenChange}
        attemptId={ATTEMPT_ID}
        userId="u-1"
        locale="vi"
        loadReview={loadReview}
        submitAppeal={submitAppeal}
        onSubmitted={onSubmitted}
      />,
    );

    await user.click(await screen.findByText("Câu 41"));
    await user.type(
      screen.getByLabelText("Lý do phúc khảo"),
      "Em đã nêu đủ luận điểm và dẫn chứng ở đoạn 2 nên xin xem xét lại.",
    );

    await user.click(screen.getByRole("button", { name: "Gửi phúc khảo" }));
    expect(
      await screen.findByText("Không gửi được yêu cầu phúc khảo. Vui lòng thử lại."),
    ).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Gửi phúc khảo" }));
    await waitFor(() => expect(onSubmitted).toHaveBeenCalledTimes(1));

    expect(submitAppeal).toHaveBeenCalledTimes(2);
    const firstKey = submitAppeal.mock.calls[0]![2];
    const secondKey = submitAppeal.mock.calls[1]![2];
    expect(firstKey).toBeTruthy();
    expect(secondKey).toBe(firstKey);

    view.rerender(
      <AppealDialog
        open={false}
        onOpenChange={onOpenChange}
        attemptId={ATTEMPT_ID}
        userId="u-1"
        locale="vi"
        loadReview={loadReview}
        submitAppeal={submitAppeal}
        onSubmitted={onSubmitted}
      />,
    );
    view.rerender(
      <AppealDialog
        open
        onOpenChange={onOpenChange}
        attemptId={ATTEMPT_ID}
        userId="u-1"
        locale="vi"
        loadReview={loadReview}
        submitAppeal={submitAppeal}
        onSubmitted={onSubmitted}
      />,
    );

    await user.click(await screen.findByText("Câu 42"));
    await user.type(
      screen.getByLabelText("Lý do phúc khảo"),
      "Em xin phúc khảo thêm câu 42 vì phần kết bài đã phân tích đủ ý.",
    );
    await user.click(screen.getByRole("button", { name: "Gửi phúc khảo" }));
    await waitFor(() => expect(submitAppeal).toHaveBeenCalledTimes(3));

    const thirdKey = submitAppeal.mock.calls[2]![2];
    expect(thirdKey).not.toBe(firstKey);
  });

  it.each([
    ["APPEAL_WINDOW_CLOSED", 422, "Đã hết thời hạn gửi phúc khảo cho lượt thi này."],
    ["APPEAL_LIMIT_REACHED", 409, "Bạn đã dùng hết 3 lần phúc khảo cho lượt thi này."],
    ["REGRADE_ALREADY_OPEN", 409, "Lượt thi này đang có yêu cầu chấm lại chưa hoàn tất."],
  ] as const)("lỗi %s hiện câu thân thiện tiếng Việt", async (code, status, expectedMessage) => {
    const user = userEvent.setup();
    const submitAppeal = vi
      .fn()
      .mockRejectedValue(new ApiStatusError(status, code, { code }));

    renderWithProviders(
      <AppealDialog
        open
        onOpenChange={vi.fn()}
        attemptId={ATTEMPT_ID}
        userId="u-1"
        locale="vi"
        loadReview={async () => makeReviewFixture()}
        submitAppeal={submitAppeal}
        onSubmitted={vi.fn()}
      />,
    );

    await user.click(await screen.findByText("Câu 41"));
    await user.type(
      screen.getByLabelText("Lý do phúc khảo"),
      "Em xin xem lại tiêu chí lập luận vì đã trình bày đủ dẫn chứng.",
    );
    await user.click(screen.getByRole("button", { name: "Gửi phúc khảo" }));

    expect(await screen.findByText(expectedMessage)).toBeInTheDocument();
  });

  it("hiển thị tiếng Anh đúng nhãn và câu lỗi khi locale là en", async () => {
    const user = userEvent.setup();
    const submitAppeal = vi
      .fn()
      .mockRejectedValue(new ApiStatusError(422, "closed", { code: "APPEAL_WINDOW_CLOSED" }));

    renderWithProviders(
      <AppealDialog
        open
        onOpenChange={vi.fn()}
        attemptId={ATTEMPT_ID}
        userId="u-en"
        locale="en"
        loadReview={async () => makeReviewFixture()}
        submitAppeal={submitAppeal}
        onSubmitted={vi.fn()}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Question 41")).toBeInTheDocument();
    expect(screen.getByText("Your score may increase or decrease after regrading.")).toBeInTheDocument();
    expect(
      screen.getByText("Grading is anonymous; do not include your name or email in the reason."),
    ).toBeInTheDocument();

    await user.click(screen.getByText("Question 41"));
    await user.type(
      screen.getByLabelText("Reason for appeal"),
      "Please review criterion 2 because my supporting examples were complete.",
    );
    await user.click(screen.getByRole("button", { name: "Submit appeal" }));

    expect(
      await screen.findByText("The appeal window for this attempt has closed."),
    ).toBeInTheDocument();
  });
});
