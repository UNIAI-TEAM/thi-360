import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { QuestionEditorView } from "../components/question-editor-view";
import { renderEn, rich } from "./editor-test-kit";

vi.mock("next/navigation", () => ({
  usePathname: () => "/questions/new",
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), back: vi.fn(), refresh: vi.fn(), prefetch: vi.fn() }),
}));

// UNI-2920: ô "lựa chọn đúng" của từng cặp phải dựng công thức của lựa chọn cột phải, không in mã LaTeX thô.
describe("trình soạn Ghép đôi: công thức ở ô chọn lựa chọn đúng", () => {
  it("danh sách và ô đã chọn dựng công thức; lựa chọn chữ thường và lựa chọn chưa nhập như trước", async () => {
    const user = userEvent.setup();
    renderEn(<QuestionEditorView mode="create" type="MATCHING" />);
    const choiceA = await screen.findByRole("textbox", { name: "Choice A" });
    const choiceB = screen.getByRole("textbox", { name: "Choice B" });
    rich(choiceA).set("<p>\\(2 \\sqrt{7}\\)</p>");
    rich(choiceB).set("<p>chữ thường</p>");

    const combobox = screen.getAllByRole("combobox", { name: /^Correct choice/ })[0]!;
    await user.click(combobox);
    const options = await screen.findAllByRole("option");
    const [optA, optB] = options;
    await waitFor(() => expect(optA!.querySelector(".katex")).not.toBeNull());
    expect(optA!.textContent).not.toContain("\\(");
    expect(optA!.textContent).toMatch(/^A\./);
    expect(optB!.textContent).toMatch(/^B\.\s*chữ thường$/);
    expect(optB!.querySelector(".katex")).toBeNull();
    // Lựa chọn chưa có nội dung giữ câu báo chưa nhập.
    for (const option of options.slice(2)) expect(option.textContent).toMatch(/^[A-Z]\. \(empty\)$/);

    await user.click(optA!);
    await waitFor(() => expect(combobox.querySelector(".katex")).not.toBeNull());
    expect(combobox.textContent).not.toContain("\\(");
    expect(combobox.textContent).toMatch(/^A\./);
  });
});
