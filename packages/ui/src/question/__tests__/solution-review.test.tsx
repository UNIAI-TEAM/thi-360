import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { UI_STRINGS_VI } from "../../messages/ui-strings";
import { Question } from "../question";
import { QuestionFrame } from "../question-frame";
import type { AnswerValue, KitQuestion, QuestionReview } from "../types";
import { all, Live, questionSet, setChildA, setChildB, single } from "./fixtures";

const t = UI_STRINGS_VI.question;
const SOLUTION = "<p>Lời giải mẫu: lấy 7 nhân 6.</p>";

const cases: { name: string; question: KitQuestion; value: AnswerValue; children?: KitQuestion[] }[] = [
  ...all.map(({ question, value }) => ({ name: question.body.type, question, value })),
  {
    name: "QUESTION_SET",
    question: questionSet,
    value: { children: { "q-set-a": { optionId: "o1" }, "q-set-b": { text: "42" } } },
    children: [setChildA, setChildB],
  },
];

function review(extra: Partial<QuestionReview>): QuestionReview {
  return {
    outcome: "CORRECT",
    earned: 1,
    max: 1,
    essay: { state: "GRADED" },
    ...extra,
  };
}

describe("Lời giải soạn sẵn ở chế độ xem lại, mọi dạng câu (R1-11, AD-11)", () => {
  it("phủ đủ 8 dạng câu", () => {
    expect(cases.map((c) => c.name).sort()).toEqual(
      ["CLOZE", "ESSAY", "MATCHING", "MULTIPLE_CHOICE", "QUESTION_SET", "SHORT_ANSWER", "SINGLE_CHOICE", "TRUE_FALSE"].sort(),
    );
  });

  it.each(cases)("$name: có solutionHtml thì hiện khối Lời giải đúng một lần, qua RichTextView", ({ question, value, children }) => {
    const { container } = render(
      <Live question={question} children={children} mode="review" initial={value} review={review({ solutionHtml: SOLUTION })} />,
    );
    expect(screen.getAllByText(t.solutionLabel)).toHaveLength(1);
    const body = screen.getByText(/Lời giải mẫu/);
    expect(body.closest("[data-exam-content]")).not.toBeNull();
    // Nhãn là chữ giao diện: nằm ngoài vùng nội dung đề.
    expect(screen.getByText(t.solutionLabel).closest("[data-exam-content]")).toBeNull();
    expect(container.querySelectorAll(".rich-text-body")).not.toHaveLength(0);
  });

  it.each(cases)("$name: không có solutionHtml thì không dựng khối nào", ({ question, value, children }) => {
    const { rerender } = render(
      <Live key="none" question={question} children={children} mode="review" initial={value} review={review({})} />,
    );
    expect(screen.queryByText(t.solutionLabel)).toBeNull();
    rerender(
      <Live key="null" question={question} children={children} mode="review" initial={value} review={review({ solutionHtml: null })} />,
    );
    expect(screen.queryByText(t.solutionLabel)).toBeNull();
    rerender(
      <Live key="empty" question={question} children={children} mode="review" initial={value} review={review({ solutionHtml: "" })} />,
    );
    expect(screen.queryByText(t.solutionLabel)).toBeNull();
  });

  it.each(cases)("$name: khi showAnswers=false thì không hiện lời giải", ({ question, value, children }) => {
    render(
      <Live
        question={question}
        children={children}
        mode="review"
        initial={value}
        review={review({ solutionHtml: SOLUTION, showAnswers: false })}
      />,
    );
    expect(screen.queryByText(t.solutionLabel)).toBeNull();
    expect(screen.queryByText(/Lời giải mẫu/)).toBeNull();
  });

  it("chế độ làm bài không hiện lời giải dù có dữ liệu", () => {
    const { question, value } = cases[0]!;
    render(<Live question={question} initial={value} review={review({ solutionHtml: SOLUTION })} />);
    expect(screen.queryByText(t.solutionLabel)).toBeNull();
  });
});

describe("afterSolution và renderAfterSolution (T15, D-31)", () => {
  it("QuestionFrame dựng afterSolution ngay sau SolutionBlock và giữ nguyên khi không truyền", () => {
    const withoutSlot = render(
      <QuestionFrame question={single} reviewOutcome="CORRECT" reviewSolutionHtml={SOLUTION}>
        <div>answer-body</div>
      </QuestionFrame>,
    );
    const baselineHtml = withoutSlot.container.innerHTML;
    withoutSlot.unmount();

    const { container, rerender } = render(
      <QuestionFrame
        question={single}
        reviewOutcome="CORRECT"
        reviewSolutionHtml={SOLUTION}
        afterSolution={<div data-testid="after-slot">AI slot</div>}
      >
        <div>answer-body</div>
      </QuestionFrame>,
    );
    const solutionEl = screen.getByText(t.solutionLabel).parentElement!;
    const slotEl = screen.getByTestId("after-slot");
    expect(solutionEl.nextElementSibling).toBe(slotEl);

    rerender(
      <QuestionFrame question={single} reviewOutcome="CORRECT" reviewSolutionHtml={SOLUTION}>
        <div>answer-body</div>
      </QuestionFrame>,
    );
    expect(container.innerHTML).toBe(baselineHtml);
  });

  it.each(all.map(({ question, value }) => ({ name: question.body.type, question, value })))(
    "$name: renderAfterSolution(itemId) dựng ngay dưới Lời giải (hoặc sau phần đáp án khi không có lời giải)",
    ({ question, value }) => {
      const renderAfterSolution = vi.fn((itemId: string) => <div data-testid={`slot-${itemId}`}>slot-{itemId}</div>);
      const { rerender } = render(
        <Question
          question={question}
          mode="review"
          value={value}
          review={review({ solutionHtml: SOLUTION })}
          renderAfterSolution={renderAfterSolution}
        />,
      );
      expect(renderAfterSolution).toHaveBeenCalledWith(question.id);
      const solutionEl = screen.getByText(t.solutionLabel).parentElement!;
      expect(solutionEl.nextElementSibling).toBe(screen.getByTestId(`slot-${question.id}`));

      rerender(
        <Question
          question={question}
          mode="review"
          value={value}
          review={review({ solutionHtml: null })}
          renderAfterSolution={renderAfterSolution}
        />,
      );
      expect(screen.queryByText(t.solutionLabel)).toBeNull();
      expect(screen.getByTestId(`slot-${question.id}`)).toBeInTheDocument();
    },
  );

  it("QUESTION_SET: mỗi câu con gọi renderAfterSolution(child.id), câu cha không gọi và không dựng", () => {
    const seen: string[] = [];
    render(
      <Question
        question={questionSet}
        mode="review"
        value={{ children: { "q-set-a": { optionId: "o1" }, "q-set-b": { text: "42" } } }}
        review={{
          outcome: "CORRECT",
          earned: 2,
          max: 2,
          solutionHtml: SOLUTION,
          children: {
            "q-set-a": review({ solutionHtml: SOLUTION }),
            "q-set-b": review({ solutionHtml: null }),
          },
        }}
        renderAfterSolution={(itemId) => {
          seen.push(itemId);
          return <button type="button" data-testid={`ai-${itemId}`}>AI {itemId}</button>;
        }}
      >
        {[setChildA, setChildB]}
      </Question>,
    );

    expect(seen).toEqual(["q-set-a", "q-set-b"]);
    expect(seen).not.toContain(questionSet.id);
    expect(screen.getByTestId("ai-q-set-a")).toBeInTheDocument();
    expect(screen.getByTestId("ai-q-set-b")).toBeInTheDocument();
    expect(screen.queryByTestId(`ai-${questionSet.id}`)).toBeNull();
  });

  it("không truyền renderAfterSolution thì DOM giữ nguyên; chế độ làm bài không gọi renderAfterSolution", () => {
    const withoutProp = render(
      <Question
        question={questionSet}
        mode="review"
        value={{ children: { "q-set-a": { optionId: "o1" }, "q-set-b": { text: "42" } } }}
        review={{
          outcome: "CORRECT",
          earned: 2,
          max: 2,
          children: {
            "q-set-a": review({ solutionHtml: SOLUTION }),
            "q-set-b": review({ solutionHtml: null }),
          },
        }}
      >
        {[setChildA, setChildB]}
      </Question>,
    );
    expect(withoutProp.container.querySelector('[data-testid^="ai-"]')).toBeNull();
    withoutProp.unmount();

    const answerSpy = vi.fn((itemId: string) => <div data-testid={`ans-${itemId}`}>AI</div>);
    render(
      <Question
        question={single}
        mode="answer"
        value={{ optionId: "o1" }}
        renderAfterSolution={answerSpy}
      />,
    );
    expect(answerSpy).not.toHaveBeenCalled();
    expect(screen.queryByTestId(`ans-${single.id}`)).toBeNull();
  });
});
