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
        { id: "l1", content: "<p>Ô (1) \\(\\int x\\)</p>" },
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

const resultRow = (label: string) => {
  const row = within(screen.getByRole("group", { name: "Xem trước trên trình duyệt máy tính" })).getByText(label).closest("li");
  if (!row) throw new Error(`Không thấy dòng kết quả ${label}`);
  return row;
};
const card = (id: string) => document.querySelector<HTMLElement>(`[data-matching-card="${id}"]`)!;
const slot = (id: string) => document.querySelector<HTMLElement>(`[data-matching-slot-button="${id}"]`)!;

async function openPreview() {
  renderWithProviders(<QuestionPreviewView questionId="q-math-match" />);
  await screen.findByRole("group", { name: "Xem trước trên trình duyệt máy tính" });
  await screen.findByRole("region", { name: "Khay lựa chọn" });
}

describe("Xem trước câu Ghép đôi: công thức ở lựa chọn và đáp án", () => {
  it("vế trái, thẻ trong khay và ô đã ghép dựng công thức, không in mã LaTeX thô", async () => {
    insertMathMatching();
    await openPreview();

    expect(document.querySelectorAll("[data-matching-card]")).toHaveLength(3);
    await waitFor(() => expect(card("r1").querySelector(".katex")).not.toBeNull());
    expect(card("r1").textContent).not.toContain("\\(");
    expect(card("r1")).toHaveAccessibleName(/^Lựa chọn a\./);
    expect(within(card("r2")).getByText("Chữ thường")).toBeInTheDocument();
    expect(card("r2").querySelector(".katex")).toBeNull();

    const left = slot("l1").closest("li")!.querySelector("[data-exam-content]")!;
    await waitFor(() => expect(left.querySelector(".katex")).not.toBeNull());
    expect(left.textContent).not.toContain("\\(");

    await userEvent.click(card("r3"));
    await userEvent.click(slot("l1"));
    await waitFor(() => expect(slot("l1").querySelector(".katex")).not.toBeNull());
    expect(slot("l1").textContent).not.toContain("\\(");
    expect(slot("l1")).toHaveAccessibleName(/c\./);
  });

  it("lựa chọn nhiều đoạn hiện đủ nội dung, xuống dòng, ở khay và ở ô đã ghép", async () => {
    insertMathMatching([{ id: "r4", content: "<p>Đoạn một \\(x^2\\)</p><p>Đoạn hai</p>" }]);
    await openPreview();

    expect(document.querySelectorAll("[data-matching-card]")).toHaveLength(4);
    const expectFull = async (root: () => HTMLElement) => {
      await waitFor(() => expect(root().querySelector(".katex")).not.toBeNull());
      const content = within(root()).getByText("Đoạn hai").closest(".rich-text-body");
      expect(content).toHaveClass("wrap-break-word");
      expect(content).not.toHaveClass("truncate");
      expect(content!.textContent).toContain("Đoạn một");
      expect(content!.closest("[data-exam-content]")).not.toBeNull();
      expect(root().textContent).not.toContain("\\(");
    };
    await expectFull(() => card("r4"));
    await userEvent.click(card("r4"));
    await userEvent.click(slot("l1"));
    await expectFull(() => slot("l1"));
    expect(slot("l1")).toHaveAccessibleName(/d\./);
  });

  it("dòng đáp án đúng sau khi chấm dựng công thức; đáp án chữ thường giữ nguyên", async () => {
    insertMathMatching();
    await openPreview();
    // Bỏ trống cả hai mục: sau khi chấm, mỗi mục hiện đáp án đúng.
    await userEvent.click(screen.getByRole("button", { name: "Chấm thử" }));

    const first = resultRow("Mục 1");
    const second = resultRow("Mục 2");
    await waitFor(() => expect(first.querySelector(".katex")).not.toBeNull());
    expect(first.textContent).toContain("Ghép đúng với:");
    expect(first.textContent).not.toContain("\\(");
    expect(second.textContent).toContain("Ghép đúng với:");
    expect(within(second).getByText("Chữ thường")).toBeInTheDocument();
    expect(second.querySelector(".katex")).toBeNull();
  });
});
