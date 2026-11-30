import { screen, waitFor, within } from "@testing-library/react";
import { createRef } from "react";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "@/test/render";
import { QuestionPreview } from "../components/question-preview";
import type { ImportQuestionDraft, ImportRowResult } from "../types";

// UNI-2920: xem trước dòng Ghép đôi khi nhập câu hỏi phải dựng công thức ở lựa chọn đã ghép và ở danh sách lựa chọn bên phải.
const draft: ImportQuestionDraft = {
  type: "MATCHING",
  content: "<p>Ghép mỗi ô với giá trị đúng.</p>",
  options: [],
  statements: [],
  acceptedAnswers: [],
  scoringRule: null,
  trueFalseScoring: null,
  blanks: [],
  matching: {
    left: [
      { key: "1", content: "<p>Ô (1)</p>" },
      { key: "2", content: "<p>Ô (2)</p>" },
      { key: "3", content: "<p>Ô (3)</p>" },
    ],
    right: [
      { key: "A", content: "<p>\\(2 \\sqrt{7}\\)</p>" },
      { key: "B", content: "<p>Chữ thường</p>" },
      { key: "C", content: "<p>\\(\\sqrt{14}\\)</p>" },
    ],
    pairs: [
      { leftKey: "1", rightKey: "A" },
      { leftKey: "2", rightKey: "B" },
    ],
    reuseRight: false,
  },
  commonMistakes: null,
  taskTypeCode: null,
  keepOptionOrder: false,
  points: null,
  inputHint: null,
  gradingGuide: null,
  rubric: [],
  sampleAnswer: null,
  solution: null,
  subjectCode: null,
  gradeCode: null,
  difficultyCode: null,
  knowledge: [],
  tagCodes: [],
  setCode: null,
};

const target: ImportRowResult = {
  rowNumber: 7,
  sourceCode: null,
  status: "VALID",
  issues: [],
  duplicateOf: null,
  isSetPassage: false,
  parentRowNumber: null,
  draft,
};

function renderPreview() {
  return renderWithProviders(
    <QuestionPreview
      row={target}
      rows={[target]}
      reference={undefined}
      headingRef={createRef<HTMLHeadingElement>()}
      describe={() => ({ message: "", fix: "" })}
    />,
  );
}

describe("Xem trước dòng Ghép đôi khi nhập: công thức ở cặp ghép và lựa chọn bên phải", () => {
  it("lựa chọn đã ghép dựng công thức, không in mã LaTeX thô; mục chưa ghép giữ câu hiện có", async () => {
    renderPreview();
    const pairs = await screen.findByRole("list", { name: "Các cặp ghép" });
    const [first, second, third] = within(pairs).getAllByRole("listitem");
    await waitFor(() => expect(first!.querySelector(".katex")).not.toBeNull());
    expect(first!.textContent).not.toContain("\\(");
    expect(first!.textContent).toContain("ghép với A.");
    expect(second!.textContent).toContain("ghép với B.");
    expect(within(second!).getByText("Chữ thường")).toBeInTheDocument();
    expect(second!.querySelector(".katex")).toBeNull();
    expect(within(third!).getByText("Chưa đọc được đáp án")).toBeInTheDocument();
  });

  it("danh sách lựa chọn bên phải dựng công thức kèm ký hiệu từng lựa chọn", async () => {
    const { container } = renderPreview();
    const choices = await screen.findByRole("list", { name: "Lựa chọn bên phải:" });
    const items = within(choices).getAllByRole("listitem");
    expect(items).toHaveLength(3);
    await waitFor(() => expect(items[0]!.querySelector(".katex")).not.toBeNull());
    expect(items[0]!.textContent).toMatch(/^A\./);
    expect(within(items[1]!).getByText("Chữ thường")).toBeInTheDocument();
    expect(items[2]!.querySelector(".katex")).not.toBeNull();
    expect(container.textContent).not.toContain("\\(");
    expect(screen.getByText("Mỗi lựa chọn dùng một lần")).toBeInTheDocument();
  });
});
