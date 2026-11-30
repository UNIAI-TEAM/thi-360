import { screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { AnswersView } from "../components/question-detail-body";
import type { QuestionBody } from "../types";
import { renderEn } from "./editor-test-kit";

// UNI-2920: đáp án và lựa chọn thừa của câu Ghép đôi phải dựng công thức như đề bài, không in mã LaTeX thô.
const body = {
  type: "MATCHING",
  left: [
    { id: "l1", content: "<p>Ô (1)</p>" },
    { id: "l2", content: "<p>Ô (2)</p>" },
    { id: "l3", content: "<p>Ô (3)</p>" },
  ],
  right: [
    { id: "r1", content: "<p>\\(2 \\sqrt{7}\\)</p>" },
    { id: "r2", content: "<p>Chữ thường</p>" },
    { id: "r3", content: "<p>\\(\\sqrt{14}\\)</p>" },
    { id: "r4", content: "<p>Thừa không công thức</p>" },
  ],
  pairs: [
    { leftId: "l1", rightId: "r1" },
    { leftId: "l2", rightId: "r2" },
  ],
} as unknown as QuestionBody;

describe("Chi tiết câu Ghép đôi: công thức ở đáp án và lựa chọn thừa", () => {
  it("dựng công thức ở đáp án đúng của từng mục, không in mã LaTeX thô", async () => {
    renderEn(<AnswersView body={body} />);
    const [first, second, third] = screen
      .getAllByRole("listitem")
      .filter((row) => row.querySelector("[data-matching-answer]")) as [HTMLElement, HTMLElement, HTMLElement];
    await waitFor(() => expect(first.querySelector("[data-matching-answer] .katex")).not.toBeNull());
    expect(first.textContent).not.toContain("\\(");
    expect(within(second).getByText("Chữ thường")).toBeInTheDocument();
    expect(second.querySelector(".katex")).toBeNull();
    expect(within(third).getByText(/no answer/i)).toBeInTheDocument();
  });

  it("dựng công thức ở lựa chọn thừa và giữ lựa chọn chữ thường", async () => {
    renderEn(<AnswersView body={body} />);
    const extras = screen.getByTestId("matching-distractors");
    await waitFor(() => expect(extras.querySelector(".katex")).not.toBeNull());
    expect(extras.textContent).not.toContain("\\(");
    expect(extras.textContent).toContain("Extra choices");
    expect(within(extras).getByText("Thừa không công thức")).toBeInTheDocument();
  });

  it("không có lựa chọn thừa thì giữ câu hiện có", () => {
    const noExtras = { ...(body as object), right: (body as { right: unknown[] }).right.slice(0, 2) } as QuestionBody;
    renderEn(<AnswersView body={noExtras} />);
    expect(screen.getByText("No extra choices.")).toBeInTheDocument();
  });
});
