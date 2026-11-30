import { screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { AnswersView, describeBody } from "../components/question-detail-body";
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
    // Hàng của từng mục bên trái: tìm theo nội dung mục, không dựa vào đánh dấu của bản sửa.
    const rowOf = (label: string) => {
      const row = screen.getByText(label).closest("li");
      if (!row) throw new Error(`Không thấy hàng của ${label}`);
      return row;
    };
    const first = rowOf("Ô (1)");
    const second = rowOf("Ô (2)");
    const third = rowOf("Ô (3)");
    await waitFor(() => expect(first.querySelector(".katex")).not.toBeNull());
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

  it("dòng mô tả dạng chữ (so sánh phiên bản) giữ chữ thuần, không lọt thẻ HTML", () => {
    const lines = describeBody(body, (key, values) => `${key}${values ? JSON.stringify(values) : ""}`);
    expect(lines.join(" | ")).not.toMatch(/<\/?p>/);
    expect(lines[0]).toContain("sqrt{7}");
  });

  it("cặp trỏ tới lựa chọn không còn tồn tại thì hiện chưa có đáp án", () => {
    const broken = { ...(body as object), pairs: [{ leftId: "l1", rightId: "gone" }] } as QuestionBody;
    renderEn(<AnswersView body={broken} />);
    const row = screen.getByText("Ô (1)").closest("li");
    expect(row?.textContent).toMatch(/no answer/i);
  });

  it("không có lựa chọn thừa thì giữ câu hiện có", () => {
    const noExtras = { ...(body as object), right: (body as { right: unknown[] }).right.slice(0, 2) } as QuestionBody;
    renderEn(<AnswersView body={noExtras} />);
    expect(screen.getByText("No extra choices.")).toBeInTheDocument();
  });
});
