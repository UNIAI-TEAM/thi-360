import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptReviewResponse } from "./api";
import { AttemptReviewView } from "./review-view";

const ATTEMPT_UUID = "33333333-3333-4333-8333-333333333319";

vi.mock("next/navigation", () => ({
  usePathname: () => `/attempts/${ATTEMPT_UUID}/review`,
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

function makePreliminaryReview(): AttemptReviewResponse {
  return {
    attemptId: ATTEMPT_UUID,
    state: "PENDING_REVIEW",
    selectedPartCode: "P1",
    parts: [
      { partId: "p1", partCode: "P1", partName: "Phần 1 · Văn", ord: 1, state: "CLOSED", pendingReview: true },
    ],
    items: [
      {
        itemId: "qset-1",
        partId: "p1",
        partCode: "P1",
        ord: 1,
        displayNo: 1,
        questionType: "QUESTION_SET",
        pointsMax: 12,
        outcome: "PENDING_REVIEW",
        body: { passage: "<p>Ngữ liệu chung câu chùm đọc hiểu.</p>" },
      },
      {
        itemId: "child-mc",
        parentItemId: "qset-1",
        partId: "p1",
        partCode: "P1",
        ord: 1,
        displayNo: 1,
        questionType: "SINGLE_CHOICE",
        content: "<p>Câu con trắc nghiệm</p>",
        pointsMax: 2,
        earnedPoints: 2,
        outcome: "CORRECT",
        body: { options: [{ id: "o1", content: "<p>Đáp án đúng</p>" }] },
        studentAnswer: { type: "SINGLE_CHOICE", optionId: "o1" },
        expectedAnswer: { expectedOptionIds: ["o1"] },
      },
      {
        itemId: "child-essay",
        parentItemId: "qset-1",
        partId: "p1",
        partCode: "P1",
        ord: 2,
        displayNo: 2,
        questionType: "ESSAY",
        content: "<p>Câu con tự luận chờ chấm</p>",
        pointsMax: 10,
        outcome: "PENDING_REVIEW",
        body: { wordLimit: 100 },
        studentAnswer: { type: "ESSAY", html: "<p>Bài làm câu con tự luận</p>", wordCount: 5 },
        solution: "<p>Hướng dẫn chấm bí mật không được hiện</p>",
        preliminary: {
          itemId: "child-essay",
          number: 2,
          points: 8,
          max: 10,
          summary: "AI nhận xét câu con rõ ràng",
          criteria: [
            { id: "c1", name: "Nội dung", points: 4, max: 5, reason: "Lý do câu con c1" },
            { id: "c2", name: "Trình bày", points: 4, max: 5, reason: "Lý do câu con c2" },
          ],
        },
      },
      {
        itemId: "standalone-essay",
        partId: "p1",
        partCode: "P1",
        ord: 3,
        displayNo: 3,
        questionType: "ESSAY",
        content: "<p>Câu tự luận độc lập chờ chấm</p>",
        pointsMax: 10,
        outcome: "PENDING_REVIEW",
        body: { wordLimit: 200 },
        studentAnswer: { type: "ESSAY", html: "<p>Bài làm tự luận độc lập</p>", wordCount: 5 },
        solution: "<p>Bài mẫu bí mật không được hiện</p>",
        preliminary: {
          itemId: "standalone-essay",
          number: 3,
          points: 7,
          max: 10,
          summary: "AI nhận xét câu độc lập mạch lạc",
          criteria: [
            { id: "c1", name: "Bố cục", points: 3, max: 4, reason: "Lý do độc lập c1" },
            { id: "c2", name: "Lập luận", points: 4, max: 6, reason: "Lý do độc lập c2" },
          ],
        },
      },
      {
        itemId: "pending-no-prelim",
        partId: "p1",
        partCode: "P1",
        ord: 4,
        displayNo: 4,
        questionType: "ESSAY",
        content: "<p>Câu tự luận chưa có điểm sơ bộ</p>",
        pointsMax: 10,
        outcome: "PENDING_REVIEW",
        body: {},
        studentAnswer: { type: "ESSAY", html: "<p>Bài chưa có sơ bộ</p>", wordCount: 4 },
      },
    ],
  };
}

describe("AttemptReviewView · điểm sơ bộ tự luận (AC-3, ĐT 19)", () => {
  it("hiện câu tự luận chờ chấm độc lập và câu con trong chùm với điểm sơ bộ, lý do tiêu chí, không hướng dẫn chấm/bài mẫu", async () => {
    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_UUID}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => makePreliminaryReview()}
        loadResult={async () => ({ examName: "Đề Văn SPT", state: "PENDING_REVIEW" })}
      />,
    );

    const setArticle = await screen.findByText("Ngữ liệu chung câu chùm đọc hiểu.");
    const setContainer = setArticle.closest("article")!;
    expect(within(setContainer).getByText("Câu con tự luận chờ chấm")).toBeInTheDocument();
    expect(within(setContainer).getByText("8/10 điểm")).toBeInTheDocument();
    expect(within(setContainer).getByText("AI chấm sơ bộ")).toBeInTheDocument();
    expect(within(setContainer).getAllByText("4 / 5")).toHaveLength(2);
    expect(within(setContainer).getByText("Lý do câu con c1")).toBeInTheDocument();
    expect(within(setContainer).getByText("AI nhận xét câu con rõ ràng")).toBeInTheDocument();

    const standaloneEl = screen.getByText("Câu tự luận độc lập chờ chấm").closest("article")!;
    expect(within(standaloneEl).getByRole("table", { name: "Điểm từng tiêu chí" })).toBeInTheDocument();
    expect(within(standaloneEl).getByText("7/10 điểm")).toBeInTheDocument();
    expect(within(standaloneEl).getByText("3 / 4")).toBeInTheDocument();
    expect(within(standaloneEl).getByText("Lý do độc lập c1")).toBeInTheDocument();
    expect(within(standaloneEl).getByText("AI nhận xét câu độc lập mạch lạc")).toBeInTheDocument();

    // Không hiện hướng dẫn chấm, bài mẫu (solution của câu PENDING_REVIEW bị chặn)
    expect(screen.queryByText(/Hướng dẫn chấm bí mật/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Bài mẫu bí mật/)).not.toBeInTheDocument();

    // Câu PENDING_REVIEW không có preliminary vẫn ẩn
    expect(screen.queryByText("Câu tự luận chưa có điểm sơ bộ")).not.toBeInTheDocument();
  });

  it("chùm chỉ có duy nhất câu con tự luận chờ chấm có điểm sơ bộ vẫn hiện ngữ liệu và khối sơ bộ", async () => {
    const attemptId = "33333333-3333-4333-8333-333333333320";
    renderWithProviders(
      <AttemptReviewView
        attemptId={attemptId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => ({
          attemptId,
          state: "PENDING_REVIEW",
          selectedPartCode: "P1",
          parts: [{ partId: "p1", partCode: "P1", partName: "Phần 1", ord: 1, state: "CLOSED" }],
          items: [
            {
              itemId: "only-set",
              partId: "p1",
              partCode: "P1",
              ord: 1,
              displayNo: 1,
              questionType: "QUESTION_SET",
              pointsMax: 10,
              outcome: "PENDING_REVIEW",
              body: { passage: "<p>Ngữ liệu chùm chỉ có tự luận</p>" },
            },
            {
              itemId: "only-child",
              parentItemId: "only-set",
              partId: "p1",
              partCode: "P1",
              ord: 1,
              displayNo: 1,
              questionType: "ESSAY",
              content: "<p>Viết phân tích đoạn trích</p>",
              pointsMax: 10,
              outcome: "PENDING_REVIEW",
              body: {},
              studentAnswer: { type: "ESSAY", html: "<p>Nội dung bài viết</p>", wordCount: 4 },
              preliminary: {
                itemId: "only-child",
                number: 1,
                points: 8,
                max: 10,
                summary: "Phân tích tốt",
                criteria: [{ id: "c1", name: "Phân tích", points: 8, max: 10, reason: "Sâu sắc" }],
              },
            },
          ],
        })}
        loadResult={async () => ({ examName: "Essay set only", state: "PENDING_REVIEW" })}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByText("Ngữ liệu chùm chỉ có tự luận")).toBeInTheDocument();
    expect(screen.getByText("8/10 pts")).toBeInTheDocument();
    expect(screen.getByText("AI preliminary")).toBeInTheDocument();
    expect(screen.getByText("8 / 10")).toBeInTheDocument();
  });
});
