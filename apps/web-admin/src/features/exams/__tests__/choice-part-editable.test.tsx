import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import viMessages from "@/messages/vi.json";
import { boot, openStructure, putCalls, type Wire, wireBlock, wirePart, wireSection } from "./subject-form-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

afterEach(() => {
  cleanup();
  routerMock.push.mockReset();
});

const choiceTexts = viMessages.exams.subjectChoice;
const structureTexts = viMessages.exams.subjectForm.matrix.structure;

function hsaChoicePart(): Wire {
  const sci = (code: string, group: "NATURAL" | "SOCIAL") =>
    wireSection(`sec-${code.toLowerCase()}`, code, [wireBlock(`blk-${code.toLowerCase()}`, { name: `${code} don`, questionCount: 17 })], {
      questionCount: 17,
      choiceGroup: group,
    });
  return wirePart([], {
    id: "part-3",
    order: 3,
    name: "Phần 3 · Khoa học hoặc Tiếng Anh",
    questionCount: 50,
    questionCountOnPaper: 50,
    questionCountRequired: 50,
    participation: { mode: "CHOICE", choose: 1 },
    options: [
      {
        id: "opt-sci",
        kind: "SUBJECT_CHOICE",
        code: "SCIENCE",
        name: "Khoa học",
        chooseSubjects: 3,
        countsByPick: [17, 17, 16],
        sections: [sci("LY", "NATURAL"), sci("HOA", "NATURAL"), sci("SINH", "NATURAL"), sci("SU", "SOCIAL"), sci("DIA", "SOCIAL")],
        blocks: [],
      },
      {
        id: "opt-anh",
        kind: "SUBJECT",
        code: "ANH",
        name: "Tiếng Anh",
        chooseSubjects: null,
        countsByPick: null,
        sections: [
          wireSection("sec-anh", "ANH", [wireBlock("blk-anh", { name: "Đọc hiểu", questionCount: 50 })], { questionCount: 50 }),
        ],
        blocks: [],
      },
    ],
  });
}

describe("Phần tự chọn (SUBJECT_CHOICE / SUBJECT) chỉnh sửa được hoàn toàn (UNI-3060 / 1769)", () => {
  it("sửa số môn thí sinh chọn (3 → 2), countsByPick và số câu phương án Tiếng Anh trên bảng Phần rồi lưu xuống PUT", async () => {
    const { server } = boot({ kind: "HSA", parts: [hsaChoicePart()] });
    const user = userEvent.setup({ delay: null });
    openStructure();

    const chooseInput = await screen.findByLabelText(choiceTexts.chooseAria);
    expect(chooseInput).toHaveValue("3");
    await user.clear(chooseInput);
    await user.type(chooseInput, "2");
    await user.tab();

    await waitFor(() => {
      expect(screen.getByLabelText(choiceTexts.pickSlotAria.replace("{index, number}", "1"))).toHaveValue("25");
      expect(screen.getByLabelText(choiceTexts.pickSlotAria.replace("{index, number}", "2"))).toHaveValue("25");
    });

    const pick1 = screen.getByLabelText(choiceTexts.pickSlotAria.replace("{index, number}", "1"));
    await user.clear(pick1);
    await user.type(pick1, "20");
    await user.tab();
    const pick2 = screen.getByLabelText(choiceTexts.pickSlotAria.replace("{index, number}", "2"));
    await user.clear(pick2);
    await user.type(pick2, "20");
    await user.tab();

    const englishInput = screen.getByLabelText(
      viMessages.exams.combinations.subjectCountAria.replace("{code}", "Tiếng Anh").replace("{subject}", "ANH"),
    );
    await user.clear(englishInput);
    await user.type(englishInput, "40");
    await user.tab();

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));

    const sentPart = (putCalls(server)[0]!.body as { parts: Wire[] }).parts[0]!;
    expect(sentPart.questionCount).toBe(40);
    expect(sentPart.questionCountRequired).toBe(40);
    const options = sentPart.options as Wire[];
    expect(options[0]!.chooseSubjects).toBe(2);
    expect(options[0]!.countsByPick).toEqual([20, 20]);
    expect((options[0]!.sections as Wire[]).every((s) => s.questionCount === 20)).toBe(true);
    expect((options[1]!.sections as Wire[])[0]!.questionCount).toBe(40);
  });

  it("mở môn thuộc phần tự chọn (LY ma trận và ANH danh sách) hiện và cho sửa trường Số câu môn, đồng thời menu thêm dòng HSA giữ đủ 8 dạng", async () => {
    const { server } = boot({ kind: "HSA", parts: [hsaChoicePart()] });
    const user = userEvent.setup({ delay: null });

    // Mở môn LY (MatrixForm) trong SUBJECT_CHOICE
    const lyView = openStructure("?section=sec-ly");
    const targetInput = await screen.findByLabelText(viMessages.exams.tsa.rows.targetLabel);
    expect(targetInput).toHaveValue("17");

    // Xác nhận không hồi quy cho kỳ thi ngoài TSA: menu thêm dòng HSA vẫn hiện đủ 8 dạng (gồm Nhiều đáp án, Điền khuyết, Tự luận).
    await user.click(screen.getByRole("button", { name: structureTexts.addRow }));
    const menu = await screen.findByRole("menu");
    const items = within(menu).getAllByRole("menuitem").map((item) => item.textContent ?? "");
    expect(items).toHaveLength(8);
    expect(items.some((text) => text.includes("Nhiều đáp án"))).toBe(true);
    expect(items.some((text) => text.includes("Điền khuyết"))).toBe(true);
    expect(items.some((text) => text.includes("Tự luận"))).toBe(true);
    await user.keyboard("{Escape}");

    await user.clear(targetInput);
    await user.type(targetInput, "15");
    await user.tab();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));

    const afterLy = (putCalls(server)[0]!.body as { parts: Wire[] }).parts[0]!;
    const sciOpt = (afterLy.options as Wire[])[0]!;
    expect(sciOpt.countsByPick).toEqual([15, 15, 15]);
    expect((sciOpt.sections as Wire[]).every((s) => s.questionCount === 15)).toBe(true);
    lyView.unmount();

    // Mở môn ANH (RowListForm) trong SUBJECT option
    openStructure("?section=sec-anh");
    const anhTarget = await screen.findByLabelText(viMessages.exams.tsa.rows.targetLabel);
    expect(anhTarget).toHaveValue("50");
    await user.clear(anhTarget);
    await user.type(anhTarget, "45");
    await user.tab();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));

    const afterAnh = (putCalls(server)[1]!.body as { parts: Wire[] }).parts[0]!;
    expect(afterAnh.questionCount).toBe(45);
    expect(((afterAnh.options as Wire[])[1]!.sections as Wire[])[0]!.questionCount).toBe(45);
  });
});
