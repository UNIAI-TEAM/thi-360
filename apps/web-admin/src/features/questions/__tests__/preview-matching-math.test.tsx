import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { QuestionPreviewView } from "../preview/question-preview-view";
import type { QuestionDetail } from "../types";
import { withQuestionsServer } from "./api-fixtures";

vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/q-math-match/preview",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

const fakeQuestions = withQuestionsServer();

beforeEach(() => window.history.replaceState(null, "", "/"));

// UNI-2920: lựa chọn bên phải của câu Ghép đôi có công thức phải dựng công thức ở ô chọn và ở dòng đáp án sau khi chấm.
function insertMathMatching(extraRight: { id: string; content: string }[] = []) {
  const base = fakeQuestions.require("q-0009");
  if (base.body.type !== "MATCHING") throw new Error("q-0009 phải là câu Ghép đôi");
  const [first, second] = base.body.pairs;
  const question: QuestionDetail = {
    ...base,
    id: "q-math-match",
    body: {
      ...base.body,
      left: [
        { id: "l1", content: "<p>Ô (1)</p>" },
        { id: "l2", content: "<p>Ô (2)</p>" },
      ],
      right: [
        { id: "r1", content: "<p>\\(2 \\sqrt{7}\\)</p>" },
        { id: "r2", content: "<p>Chữ thường</p>" },
        { id: "r3", content: "<p>\\(\\sqrt{14}\\)</p>" },
        ...extraRight,
      ],
      pairs: [
        { ...first!, leftId: "l1", rightId: "r1" },
        { ...second!, leftId: "l2", rightId: "r2" },
      ],
    },
  };
  fakeQuestions.insert(question);
}

const rowOf = (label: string) => {
  const row = screen.getByText(label).closest("li");
  if (!row) throw new Error(`Không thấy hàng của ${label}`);
  return row;
};

describe("Xem trước câu Ghép đôi: công thức ở lựa chọn và đáp án", () => {
  it("danh sách lựa chọn và ô đã chọn dựng công thức, không in mã LaTeX thô", async () => {
    insertMathMatching();
    renderWithProviders(<QuestionPreviewView questionId="q-math-match" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });

    const select = () => screen.getByRole("combobox", { name: "Lựa chọn ghép với mục 1" });
    await userEvent.click(select());
    const options = await screen.findAllByRole("option");
    // Chưa chọn + ba lựa chọn bên phải.
    expect(options).toHaveLength(4);
    await waitFor(() => expect(options[1]!.querySelector(".katex")).not.toBeNull());
    expect(options[1]!.textContent).not.toContain("\\(");
    expect(options[1]!.textContent).toMatch(/^1\./);
    expect(within(options[2]!).getByText("Chữ thường")).toBeInTheDocument();
    expect(options[2]!.querySelector(".katex")).toBeNull();

    await userEvent.click(options[3]!);
    await waitFor(() => expect(select().querySelector(".katex")).not.toBeNull());
    expect(select().textContent).not.toContain("\\(");
    expect(select().textContent).toMatch(/^3\./);
  });

  it("lựa chọn nhiều đoạn hiện một dòng cắt ngắn như học viên thấy, ở danh sách và ở ô đã chọn", async () => {
    insertMathMatching([{ id: "r4", content: "<p>Đoạn một \\(x^2\\)</p><p>Đoạn hai</p>" }]);
    renderWithProviders(<QuestionPreviewView questionId="q-math-match" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });

    const select = () => screen.getByRole("combobox", { name: "Lựa chọn ghép với mục 1" });
    await userEvent.click(select());
    const options = await screen.findAllByRole("option");
    expect(options).toHaveLength(5);
    const long = options[4]!;
    await waitFor(() => expect(long.querySelector(".katex")).not.toBeNull());
    // Cùng cách hiện với ô chọn của học viên: nội dung đề một dòng, cắt bằng dấu ba chấm, đoạn văn nối liền.
    const contentOf = (root: Element) => {
      const paragraph = within(root as HTMLElement).getByText("Đoạn hai");
      const content = paragraph.closest(".rich-text-body");
      if (!content) throw new Error("Không thấy vùng nội dung của lựa chọn");
      return content;
    };
    expect(contentOf(long)).toHaveClass("truncate", "[&_p]:inline");
    expect(contentOf(long).closest("[data-exam-content]")).not.toBeNull();
    expect(long.textContent).toMatch(/^4\./);

    await userEvent.click(long);
    await waitFor(() => expect(select().querySelector(".katex")).not.toBeNull());
    expect(contentOf(select())).toHaveClass("truncate", "[&_p]:inline");
    expect(select().textContent).toMatch(/^4\./);
    expect(select().textContent).not.toContain("\\(");
  });

  it("dòng đáp án đúng sau khi chấm dựng công thức; đáp án chữ thường giữ nguyên", async () => {
    insertMathMatching();
    renderWithProviders(<QuestionPreviewView questionId="q-math-match" />);
    await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
    // Bỏ trống cả hai mục: sau khi chấm, mỗi mục hiện đáp án đúng.
    await userEvent.click(screen.getByRole("button", { name: "Chấm thử" }));

    const first = rowOf("Ô (1)");
    const second = rowOf("Ô (2)");
    await waitFor(() => expect(first.querySelector(".katex")).not.toBeNull());
    expect(first.textContent).toContain("Ghép đúng với:");
    expect(first.textContent).not.toContain("\\(");
    expect(second.textContent).toContain("Ghép đúng với:");
    expect(within(second).getByText("Chữ thường")).toBeInTheDocument();
    expect(second.querySelector(".katex")).toBeNull();
  });
});
