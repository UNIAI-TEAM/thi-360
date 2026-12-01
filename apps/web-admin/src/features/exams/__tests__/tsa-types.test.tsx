import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import type { ExamKindStructureRules } from "../types";
import { EXAM_ID } from "./fake-exams-server";
import { boot, openStructure, putCalls, sectionsOf, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { oneSection } from "./subject-row-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

afterEach(() => routerMock.push.mockReset());

const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

function bootTsaRows(blocks: Wire[], subjectCode = "TOAN") {
  const booted = boot({
    kind: "TSA",
    parts: [wirePart([wireSection("sec-toan", subjectCode, blocks)])],
  });
  booted.server.on("GET", "/api/v1/admin/exam-kinds", {
    status: 200,
    body: [{ code: "TSA", structureRules: TSA_RULES }],
  });
  return booted;
}

describe("AC-7 & R-7: danh sách dạng, nhãn Kéo thả và ghi chú Đúng trọn câu", () => {
  it("mọi ô chọn dạng màn DS TSA chỉ có 4 dạng cho phép, đổi được dạng dòng đơn và dạng câu con chùm", async () => {
    const user = userEvent.setup();
    const { server } = bootTsaRows([
      wireBlock("row-single", { name: "Dòng đơn", questionType: "SINGLE_CHOICE", questionCount: 10 }),
      wireBlock("row-set", { name: "Dòng chùm", questionType: "QUESTION_SET", setCount: 2, setSize: 5, questionCount: 10 }),
    ], "VAN");

    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });

    // 1. Dòng câu đơn: mở sửa, kiểm danh sách dạng và đổi sang Kéo thả.
    await user.click(screen.getByRole("button", { name: /Sửa dòng Dòng đơn/ }));
    const editor = within(document.querySelector<HTMLElement>("[data-form-row-editor='row-single']")!);
    await user.click(editor.getByRole("combobox", { name: "Dạng câu hỏi" }));
    const singleOptions = screen.getAllByRole("option").map((el) => el.textContent);
    expect(singleOptions).toEqual(["Một đáp án", "Trả lời ngắn", "Đúng/Sai", "Kéo thả"]);
    expect(singleOptions.join(" ")).not.toMatch(/Nhiều đáp án|Điền khuyết|Tự luận|Ghép đôi/);

    await user.click(screen.getByRole("option", { name: "Kéo thả" }));
    expect(document.querySelector("[data-form-row='row-single']")!).toHaveTextContent("Câu đơn · Kéo thả");
    expect(document.querySelector("[data-form-row='row-single'] [data-whole-item-note]")).toHaveTextContent("Đúng trọn câu mới được điểm");
    expect(editor.getByText("Đúng trọn câu mới được điểm")).toBeInTheDocument();

    // 2. Dòng câu chùm: kiểm dạng câu con ("Mọi dạng" + 4 dạng cho phép) và điều kiện theo vị trí.
    await user.click(screen.getByRole("button", { name: /Sửa dòng Dòng chùm/ }));
    const setEditor = within(document.querySelector<HTMLElement>("[data-form-row-editor='row-set']")!);
    await user.click(setEditor.getByRole("combobox", { name: "Dạng câu con" }));
    const childOptions = screen.getAllByRole("option").map((el) => el.textContent);
    expect(childOptions).toEqual(["Mọi dạng", "Một đáp án", "Trả lời ngắn", "Đúng/Sai", "Kéo thả"]);
    expect(childOptions.join(" ")).not.toMatch(/Nhiều đáp án|Điền khuyết|Tự luận|Ghép đôi/);
    await user.click(screen.getByRole("option", { name: "Đúng/Sai" }));
    expect(document.querySelector("[data-form-row='row-set'] [data-whole-item-note]")).toHaveTextContent("Đúng trọn câu mới được điểm");

    // 3. Thêm điều kiện -> Theo vị trí câu con -> Thêm điều kiện -> Loại câu hỏi chỉ gồm 4 dạng cho phép.
    await user.click(setEditor.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: /Theo vị trí câu con/ }));
    const positionsBox = within(document.querySelector<HTMLElement>('[data-condition="positions"]')!);
    await user.click(positionsBox.getByRole("button", { name: "Thêm điều kiện theo vị trí" }));
    await user.click(positionsBox.getByRole("combobox", { name: "Loại câu hỏi của câu con" }));
    const posOptions = screen.getAllByRole("option").map((el) => el.textContent);
    expect(posOptions).toEqual(["Không giới hạn dạng", "Một đáp án", "Trả lời ngắn", "Đúng/Sai", "Kéo thả"]);
    expect(posOptions.join(" ")).not.toMatch(/Nhiều đáp án|Điền khuyết|Tự luận|Ghép đôi/);
    await user.click(screen.getByRole("option", { name: "Một đáp án" }));

    // Lưu kiểm tra dữ liệu PUT.
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const blocks = sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.blocks as Wire[];
    expect(blocks[0]).toMatchObject({ questionType: "MATCHING" });
    expect(blocks[1]).toMatchObject({ childAnswerType: "TRUE_FALSE" });
  });

  it("bản tiếng Anh hiển thị Drag and drop và All parts must be correct to earn points cho Đúng/Sai và Kéo thả", async () => {
    const user = userEvent.setup();
    bootTsaRows([
      wireBlock("row-tf", { name: "TF row", questionType: "TRUE_FALSE", questionCount: 5 }),
      wireBlock("row-mc", { name: "MC row", questionType: "MATCHING", questionCount: 5 }),
      wireBlock("row-sc", { name: "SC row", questionType: "SINGLE_CHOICE", questionCount: 5 }),
    ]);

    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-toan`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    await screen.findByRole("heading", { name: "Question rows" });

    expect(document.querySelector("[data-form-row='row-mc']")!).toHaveTextContent("Single · Drag and drop");
    expect(document.querySelector("[data-form-row='row-mc']")!).not.toHaveTextContent(/Matching/);
    expect(document.querySelector("[data-form-row='row-mc'] [data-whole-item-note]")).toHaveTextContent(
      "All parts must be correct to earn points",
    );
    expect(document.querySelector("[data-form-row='row-tf'] [data-whole-item-note]")).toHaveTextContent(
      "All parts must be correct to earn points",
    );
    expect(document.querySelector("[data-form-row='row-sc'] [data-whole-item-note]")).toBeNull();

    await user.click(screen.getByRole("button", { name: /Edit row TF row/ }));
    expect(within(document.querySelector<HTMLElement>("[data-form-row-editor='row-tf']")!).getByText("All parts must be correct to earn points")).toBeInTheDocument();
  });

  it("đối chứng 9 kỳ (SP2E:ANH): giữ nhãn Ghép đôi, không có ghi chú trọn câu và ô chọn vị trí vẫn đủ mọi dạng", async () => {
    const user = userEvent.setup();
    boot({
      kind: "SP2E",
      parts: oneSection(
        wireSection("sec-anh", "ANH", [
          wireBlock("mc-1", { name: "Ghép", questionType: "MATCHING", questionCount: 5 }),
          wireBlock("set-1", { name: "Đọc hiểu", questionType: "QUESTION_SET", setCount: 1, setSize: 5, questionCount: 5 }),
        ]),
      ),
    });

    openStructure("?section=sec-anh");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    expect(document.querySelector("[data-form-row='mc-1']")!).toHaveTextContent("Câu đơn · Ghép đôi");
    expect(document.querySelector("[data-whole-item-note]")).toBeNull();

    await user.click(screen.getByRole("button", { name: /Sửa dòng Đọc hiểu/ }));
    const setEditor = within(document.querySelector<HTMLElement>("[data-form-row-editor='set-1']")!);
    await user.click(setEditor.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: /Theo vị trí câu con/ }));
    const positionsBox = within(document.querySelector<HTMLElement>('[data-condition="positions"]')!);
    await user.click(positionsBox.getByRole("button", { name: "Thêm điều kiện theo vị trí" }));
    await user.click(positionsBox.getByRole("combobox", { name: "Loại câu hỏi của câu con" }));
    const options = screen.getAllByRole("option").map((el) => el.textContent);
    expect(options).toEqual(expect.arrayContaining(["Nhiều đáp án", "Ghép đôi", "Tự luận"]));
  });

  it("điều kiện theo vị trí chỉ có ở TSA:VAN: Toán và Khoa học không có mục này", async () => {
    const user = userEvent.setup();
    bootTsaRows([wireBlock("row-set", { name: "Dòng chùm", questionType: "QUESTION_SET", setCount: 1, setSize: 5, questionCount: 5 })], "LY");
    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await user.click(screen.getByRole("button", { name: /Sửa dòng Dòng chùm/ }));
    await user.click(screen.getByRole("button", { name: "Thêm điều kiện" }));
    expect((await screen.findAllByRole("menuitem")).length).toBeGreaterThan(0);
    expect(screen.queryByRole("menuitem", { name: /Theo vị trí câu con/ })).toBeNull();
  });
});
