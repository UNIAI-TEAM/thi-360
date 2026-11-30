import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID } from "./fake-exams-server";
import { boot, openStructure, putCalls, sectionsOf, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { hsaLiteratureSection, oneSection, thptqgLiteratureSection } from "./subject-row-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

/** R-17 (UNI-2915 AC-B1..B6): thêm, xóa dòng Ngữ văn trên màn cấu trúc. */
const KINDS = ["HSA", "QDA", "BCA", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT"];
const rows = (count = 2, over: Wire = {}) => Array.from({ length: count }, (_, index) => wireBlock(`v${index + 1}`, { name: `Dong ${index + 1}`, templateGroupCode: `T${index + 1}`, ...over }));
const ranged = () => rows().map((row, index) => ({ ...row, positionRange: { from: index * 10 + 1, to: index * 10 + 10 } }));
const vanParts = (blocks: Wire[] = rows()) => [wirePart([wireSection("sec-van", "VAN", blocks)])];
const rowIds = () => Array.from(document.querySelectorAll<HTMLElement>("[data-form-row]")).map((row) => row.dataset.formRow);
const editor = () => within(document.querySelector<HTMLElement>("[data-form-row-editor]")!);
const opened = () => screen.findByRole("heading", { name: "Các dòng lấy câu" });
const addRow = async (user: UserEvent) => user.click(await screen.findByRole("button", { name: "Thêm dòng" }));
const save = (user: UserEvent) => user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
const fill = async (user: UserEvent, cell: HTMLElement, text: string) => {
  await user.clear(cell);
  await user.type(cell, text);
};
const countCell = () => document.querySelector<HTMLInputElement>('[data-form-row-editor] [data-form-field="COUNT"] input, [data-form-row-editor] input[data-form-field="COUNT"]')!;
const openRow = async (user: UserEvent, name: string) => {
  await opened();
  await user.click(screen.getByRole("button", { name: `Sửa dòng ${name}` }));
};
const savedSection = (call: { body?: unknown }) => sectionsOf(call.body)["sec-van"]!;
const notice = () => document.querySelector<HTMLElement>("[data-scale-change]")!;

describe("AC-B1 nút thêm, xóa dòng", () => {
  it.each(KINDS)("%s: có Thêm dòng và Xóa dòng, không có Tách dòng", async (kind) => {
    boot({ kind, parts: vanParts() });
    openStructure("?section=sec-van");
    await opened();
    expect(screen.getByRole("button", { name: "Thêm dòng" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Xóa dòng Dong 1" })).toBeEnabled();
    expect(screen.queryByRole("button", { name: "Tách dòng" })).toBeNull();
  });

  it("môn khác và bài ôn không có nút", async () => {
    boot({ kind: "HSA", parts: oneSection(wireSection("sec-anh", "ANH", rows())) });
    const english = openStructure("?section=sec-anh");
    await opened();
    expect(screen.queryByRole("button", { name: /Thêm dòng|Xóa dòng/ })).toBeNull();
    english.unmount();
    boot({ kind: "HSA", parts: vanParts(), examOverrides: { buildMode: "REVIEW", scope: "SUBJECT", subjectCode: "VAN" } });
    openStructure("?section=sec-van");
    await screen.findByRole("button", { name: "Kiểm tra cấu trúc" });
    expect(screen.queryByRole("button", { name: /Thêm dòng|Xóa dòng/ })).toBeNull();
  });

  it("THPTQG Văn không còn dòng chữ chỉ đọc, sửa được dòng", async () => {
    boot({ kind: "THPTQG", parts: oneSection(thptqgLiteratureSection()) });
    openStructure("?section=sec-van");
    await opened();
    expect(document.querySelector("[data-read-only-notice]")).toBeNull();
    expect(screen.getByRole("button", { name: "Sửa dòng Tu luan" })).toBeInTheDocument();
  });

  it("en: nhãn nút bằng tiếng Anh", async () => {
    boot({ kind: "HSA", parts: vanParts() });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-van`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    expect(await screen.findByRole("button", { name: "Add row" })).toBeEnabled();
    expect(screen.getByRole("button", { name: "Delete row Dong 1" })).toBeEnabled();
  });
});

describe("AC-B2 thêm dòng rồi sửa, lưu", () => {
  it("dòng mới mở ngay màn sửa, đổi được tên, câu chùm, số chùm, cỡ chùm, điểm mỗi câu; lưu một lần", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: vanParts() });
    openStructure("?section=sec-van");
    await addRow(user);
    expect(rowIds()).toHaveLength(3);
    expect(editor().getByRole("heading", { level: 3, name: /Sửa dòng/ })).toHaveFocus();
    expect(editor().queryByText(/^Theo mẫu/)).toBeNull();
    const field = (name: string) => document.querySelector<HTMLInputElement>(`[data-form-row-editor] input[data-field$="${name}"]`)!;
    await fill(user, editor().getByRole("textbox", { name: /^Tên nhóm/ }), "Dong them");
    await user.click(editor().getByRole("radio", { name: "Câu chùm" }));
    await fill(user, field("setCount"), "2");
    await fill(user, field("setSize"), "3");
    await fill(user, editor().getByRole("textbox", { name: /Điểm mỗi câu/ }), "0,5");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const section = savedSection(putCalls(server)[0]!);
    expect(section.questionCount).toBe(26);
    const added = (section.blocks as Wire[])[2]!;
    expect(added).toMatchObject({ name: "Dong them", questionType: "QUESTION_SET", setCount: 2, setSize: 3, questionCount: 6, requiredPointsPerQuestion: 0.5 });
    expect(added.templateGroupCode ?? null).toBeNull();
    expect((putCalls(server)[0]!.body as { parts: Wire[] }).parts[0]).toMatchObject({ questionCount: 26, questionCountOnPaper: 26, questionCountRequired: 26 });
  });

  it("dòng của mẫu giữ trường chỉ đọc: không sửa được điểm mỗi câu", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: vanParts() });
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    expect(editor().getByText(/^Theo mẫu/)).toBeInTheDocument();
    expect(editor().queryByRole("textbox", { name: /Điểm mỗi câu/ })).toBeNull();
  });

  it("phần đủ 30 nhóm: nút tắt và nêu lý do", async () => {
    boot({ kind: "HSA", parts: vanParts(rows(30, { questionCount: 1 })) });
    openStructure("?section=sec-van");
    const button = await screen.findByRole("button", { name: "Thêm dòng" });
    expect(button).toBeDisabled();
    expect(button).toHaveAccessibleDescription(/30 nhóm/);
  });

  it("mục chỉ có dòng tạm bỏ qua không có Thêm dòng, dòng đó không xóa được", async () => {
    boot({ kind: "SP2E", parts: oneSection(wireSection("sec-van", "VAN", [wireBlock("w", { name: "Viet", questionType: "ESSAY", questionCount: 1, omitted: true })], { questionCount: 0 })) });
    openStructure("?section=sec-van");
    await opened();
    expect(screen.queryByRole("button", { name: /Thêm dòng|Xóa dòng/ })).toBeNull();
  });
});

describe("AC-B3 số câu, số thứ tự hiện ngay", () => {
  it("thêm dòng: vị trí câu hiện ngay, không có lỗi lệch tổng", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: vanParts(ranged()) });
    openStructure("?section=sec-van");
    await addRow(user);
    expect(document.querySelectorAll("[data-form-row]")[2]).toHaveTextContent("21");
    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    expect(await screen.findByTestId("structure-quick-check-result")).toHaveTextContent("Cấu trúc hợp lệ");
  });

  it("đổi số câu của dòng có sẵn rồi trả lại: hết thay đổi chưa lưu", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: vanParts(ranged()) });
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    await fill(user, countCell(), "12");
    expect(document.querySelector('[data-form-row="v2"] td')).toHaveTextContent("13");
    await fill(user, countCell(), "10");
    await waitFor(() => expect(screen.queryByText("Có thay đổi chưa lưu")).toBeNull());
  });
});

describe("AC-B4 xóa dòng", () => {
  it("xóa dòng có sẵn không hỏi lại; focus về Thêm dòng; lưu thiếu dòng đó", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "QDA", parts: vanParts(rows(3)) });
    openStructure("?section=sec-van");
    await opened();
    await user.click(screen.getByRole("button", { name: "Xóa dòng Dong 2" }));
    expect(rowIds()).toEqual(["v1", "v3"]);
    expect(screen.getByRole("button", { name: "Thêm dòng" })).toHaveFocus();
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(savedSection(putCalls(server)[0]!).questionCount).toBe(20);
  });

  it("còn một dòng đang tính thì nút xóa tắt", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: vanParts() });
    openStructure("?section=sec-van");
    await opened();
    await user.click(screen.getByRole("button", { name: "Xóa dòng Dong 1" }));
    expect(screen.getByRole("button", { name: "Xóa dòng Dong 2" })).toHaveAttribute("aria-disabled", "true");
  });

  it("xóa dòng đang có nhập thô thì lỗi đó không chặn lưu nữa", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "SPT", parts: vanParts() });
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    await fill(user, countCell(), "x");
    await user.click(screen.getByRole("button", { name: "Xóa dòng Dong 1" }));
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });
});

describe("AC-B5 khóa theo mẫu không áp cho Ngữ văn", () => {
  const template = (kindCode: string, over: Wire) => ({
    code: `${kindCode}_VAN`,
    kindCode,
    scope: "SUBJECT",
    subjectCode: "VAN",
    timing: "SHARED",
    questionCount: 20,
    partCount: 1,
    parts: [],
    structure: { parts: [] },
    ...over,
  });
  const locked = (kind: string, over: Wire, blocks?: Wire[]) =>
    boot({ kind, parts: vanParts(blocks), templates: [template(kind, over)], examOverrides: { scope: "SUBJECT", subjectCode: "VAN", templateCode: `${kind}_VAN` } });

  it.each([["fixedBlockCounts", "VSAT"], ["fixedCounts", "HSA"]])("%s (%s): thêm, đổi số câu được, không còn ổ khóa", async (lock, kind) => {
    const user = userEvent.setup();
    const { server } = locked(kind, { [lock]: true });
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    expect(document.querySelector('[data-lock-reason="rowCounts"], [data-lock-reason="templateTotal"]')).toBeNull();
    expect(countCell()).not.toHaveAttribute("readonly");
    await addRow(user);
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(savedSection(putCalls(server)[0]!).questionCount).toBe(21);
  });

  it("answerTypeLocked vẫn khóa Cách lấy của dòng mẫu", async () => {
    const user = userEvent.setup();
    locked("VSAT", { fixedBlockCounts: true }, rows(2, { answerTypeLocked: true }));
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    expect(editor().getByRole("radio", { name: "Câu chùm" })).toBeDisabled();
  });
});

describe("AC-B6 thông báo đổi thang", () => {
  const hsa = (over: Wire = {}) => boot({ kind: "HSA", parts: oneSection(hsaLiteratureSection()), examOverrides: { maxScore: 50, ...over } as Wire });

  it("thêm dòng báo 50 thành 51, xóa dòng đó thì hết; vùng thông báo là aria-live", async () => {
    const user = userEvent.setup();
    hsa();
    openStructure("?section=sec-van");
    await opened();
    expect(notice()).toHaveAttribute("aria-live", "polite");
    expect(notice()).toBeEmptyDOMElement();
    await addRow(user);
    expect(notice()).toHaveTextContent("Thang điểm của bài đổi từ 50 thành 51");
    await user.click(screen.getAllByRole("button", { name: /^Xóa dòng/ }).at(-1)!);
    expect(notice()).toBeEmptyDOMElement();
    await user.click(screen.getByRole("button", { name: "Xóa dòng Tu sai" }));
    expect(notice()).toHaveTextContent("Thang điểm của bài đổi từ 50 thành 45");
  });

  it("đổi số câu và điểm của dòng mới", async () => {
    const user = userEvent.setup();
    hsa();
    openStructure("?section=sec-van");
    await addRow(user);
    await fill(user, countCell(), "4");
    expect(notice()).toHaveTextContent("từ 50 thành 54");
    await fill(user, editor().getByRole("textbox", { name: /Điểm mỗi câu/ }), "0,5");
    expect(notice()).toHaveTextContent("từ 50 thành 52");
  });

  it("LINEAR báo theo thang tham chiếu; thang đang lệch không báo", async () => {
    const user = userEvent.setup();
    hsa({ practiceScoring: "LINEAR", referenceMax: 50, maxScore: 100 });
    const linear = openStructure("?section=sec-van");
    await addRow(user);
    expect(notice()).toHaveTextContent("từ 50 thành 51");
    linear.unmount();
    hsa({ maxScore: 60 });
    openStructure("?section=sec-van");
    await addRow(user);
    expect(notice()).toBeEmptyDOMElement();
  });

  it("en", async () => {
    const user = userEvent.setup();
    hsa();
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-van`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    await user.click(await screen.findByRole("button", { name: "Add row" }));
    expect(notice()).toHaveTextContent("The exam score scale changes from 50 to 51");
  });
});
