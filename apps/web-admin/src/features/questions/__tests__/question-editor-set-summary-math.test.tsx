import { screen, waitFor, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { QuestionEditorView } from "../components/question-editor-view";
import { emptyChild, type EditorChild } from "../editor-form";
import { fakeQuestions, renderEn, seedQuestion } from "./editor-test-kit";

vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/new",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

function choiceChild(content: string): EditorChild {
  const child = emptyChild("SINGLE_CHOICE");
  child.content = content;
  child.body.options = child.body.options.map((option, index) => ({ ...option, content: `P${index + 1}`, correct: index === 0 }));
  return child;
}

// UNI-2920: dòng tóm tắt của câu con đang thu gọn phải dựng công thức của đề bài, không in mã LaTeX thô.
describe("câu chùm: dòng tóm tắt câu con đang thu gọn", () => {
  it("dựng công thức trong đề bài câu con, giữ một đoạn chữ cắt ngắn; câu con chữ thường như trước", async () => {
    const id = await seedQuestion("QUESTION_SET", (values) => {
      values.content = "<p>Ngữ liệu</p>";
      values.children = [
        choiceChild("<p>Tính \\(2 \\sqrt{7}\\) rồi chọn.</p><p>Dòng hai &lt;b&gt;</p>"),
        choiceChild("<p>Câu chữ thường</p>"),
      ];
    });
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);

    const cardOf = async (name: string) => {
      const card = (await screen.findByRole("heading", { name })).closest("li");
      if (!card) throw new Error(`Không thấy thẻ ${name}`);
      return card;
    };
    const first = await cardOf("Question 1");
    const second = await cardOf("Question 2");
    // Đang thu gọn: chưa có ô soạn đề bài của câu con.
    expect(within(first).queryByRole("textbox")).toBeNull();

    await waitFor(() => expect(first.querySelector(".katex")).not.toBeNull());
    expect(first.textContent).not.toContain("\\(");
    expect(first.textContent).toContain("rồi chọn.");
    // Tóm tắt là chữ thuần kèm công thức: chữ trông như thẻ không thành thẻ thật, không lọt thẻ HTML ra màn hình.
    expect(first.textContent).toContain("Dòng hai <b>");
    expect(first.querySelector("b")).toBeNull();
    const summary = first.querySelector(".katex")!.closest(".line-clamp-2");
    expect(summary).not.toBeNull();
    expect(summary!.querySelector("p, img, table")).toBeNull();

    expect(within(second).getByText("Câu chữ thường")).toBeInTheDocument();
    expect(second.querySelector(".katex")).toBeNull();
  });

  it("công thức dạng khối \\[ … \\] dựng trong dòng, không thành khối chiếm cả dòng tóm tắt", async () => {
    const id = await seedQuestion("QUESTION_SET", (values) => {
      values.content = "<p>Ngữ liệu</p>";
      values.children = [
        choiceChild("<p>Cho \\(a\\) và \\[\\frac{a}{b}\\] rồi tính.</p>"),
        choiceChild("<p>Câu chữ thường</p>"),
      ];
    });
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);

    const card = (await screen.findByRole("heading", { name: "Question 1" })).closest("li")!;
    await waitFor(() => expect(card.querySelectorAll(".katex")).toHaveLength(2));
    expect(card.querySelector(".katex-display")).toBeNull();
    expect(card.textContent).not.toContain("\\[");
    expect(card.textContent).not.toContain("\\]");
    expect(card.textContent).not.toContain("\\(");
    expect(card.textContent).toContain("rồi tính.");
  });

  it("câu con chưa có đề bài vẫn hiện câu báo chưa có nội dung", async () => {
    const id = await seedQuestion("QUESTION_SET", (values) => {
      values.content = "<p>Ngữ liệu</p>";
      values.children = [choiceChild("<p>Câu một</p>"), choiceChild("<p>Câu hai</p>")];
    });
    // Câu con không còn chữ trong đề bài (chỉ thẻ rỗng).
    fakeQuestions.update(id, (question) => ({
      ...question,
      children: question.children?.map((child, index) => (index === 0 ? { ...child, content: "<p></p>" } : child)),
    }));
    renderEn(<QuestionEditorView mode="edit" questionId={id} />);
    const card = (await screen.findByRole("heading", { name: "Question 1" })).closest("li")!;
    expect(await within(card).findByText("No question text yet.")).toBeInTheDocument();
  });
});
