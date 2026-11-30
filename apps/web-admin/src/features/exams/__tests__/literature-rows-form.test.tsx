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
    const user = userEvent.setup();
    const button = await screen.findByRole("button", { name: "Thêm dòng" });
    expect(button).toHaveAttribute("aria-disabled", "true");
    expect(button).toHaveAccessibleDescription(/30 nhóm/);
    button.focus();
    expect(button).toHaveFocus();
    await user.keyboard("{Enter}");
    expect(rowIds()).toHaveLength(30);
  });

  it("mục chỉ có dòng tạm bỏ qua không có Thêm dòng, dòng đó không xóa được", async () => {
    boot({ kind: "SP2E", parts: oneSection(wireSection("sec-van", "VAN", [wireBlock("w", { name: "Viet", questionType: "ESSAY", questionCount: 1, omitted: true })], { questionCount: 0 })) });
    openStructure("?section=sec-van");
    await opened();
    expect(screen.queryByRole("button", { name: "Thêm dòng" })).toBeNull();
    // R2-4: nút xóa giữ chỗ, tắt và nêu lý do như màn nhóm (DESIGN 5.14).
    const remove = screen.getByRole("button", { name: "Xóa dòng Viet" });
    expect(remove).toHaveAttribute("aria-disabled", "true");
    await userEvent.setup().hover(remove);
    expect((await screen.findAllByText("Không xóa được dòng tạm bỏ qua")).length).toBeGreaterThan(0);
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

  it("dòng tạm bỏ qua ở bản đã lưu, bật lại trong bản nháp: chưa xóa được, nêu lý do; lưu rồi thì xóa được", async () => {
    const user = userEvent.setup();
    const viet = wireBlock("w", { name: "Viet", questionType: "ESSAY", questionCount: 1, omitted: true });
    const { server } = boot({ kind: "SP2E", parts: vanParts([...rows(), viet]) });
    openStructure("?section=sec-van");
    await opened();
    await openRow(user, "Viet");
    await user.click(editor().getByRole("switch", { name: "Tạm bỏ qua" }));
    await user.click(screen.getByRole("button", { name: "Về danh sách" }));
    const remove = screen.getByRole("button", { name: "Xóa dòng Viet" });
    expect(remove).toHaveAttribute("aria-disabled", "true");
    await user.hover(remove);
    expect(await screen.findAllByText("Dòng này đang tạm bỏ qua ở bản đã lưu. Lưu lần bật lại trước rồi mới xóa được")).not.toHaveLength(0);
    await user.click(remove);
    expect(rowIds()).toContain("w");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    await waitFor(() => expect(screen.getByRole("button", { name: "Xóa dòng Viet" })).not.toHaveAttribute("aria-disabled", "true"));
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

describe("AC-B3 Ngữ văn nhập số câu, không nhập tỷ lệ", () => {
  it.each([["SP2E", 1], ["SPT", 2]])("%s: màn sửa dòng không có ô Tỷ lệ, số câu vẫn sửa được", async (kind, size) => {
    const user = userEvent.setup();
    const { server } = boot({ kind, parts: vanParts(rows(size, { questionCount: 20 })) });
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    expect(editor().queryByRole("textbox", { name: /[Tt]ỷ lệ/ })).toBeNull();
    await fill(user, countCell(), "10");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(savedSection(putCalls(server)[0]!).questionCount).toBe(size * 20 - 10);
  });

  it("dòng câu chùm: cũng không có ô Tỷ lệ", async () => {
    const user = userEvent.setup();
    boot({ kind: "SP2E", parts: vanParts([wireBlock("v1", { name: "Dong 1", questionType: "QUESTION_SET", setCount: 2, setSize: 5 }), ...rows(2).slice(1)]) });
    openStructure("?section=sec-van");
    await openRow(user, "Dong 1");
    expect(editor().queryByRole("textbox", { name: /[Tt]ỷ lệ/ })).toBeNull();
  });
});

/** Môn có dòng lấy phần còn lại mở bằng màn môn đầy đủ (MD). */
describe("R-17 ở màn môn đầy đủ", () => {
  const rest = wireBlock("w", { name: "Con lai", questionCount: null });
  const full = (blocks: Wire[], count = 50) => [
    wirePart([wireSection("sec-van", "VAN", blocks, { questionCount: count })], { questionCount: count, questionCountOnPaper: count, questionCountRequired: count, maxPoints: count }),
  ];
  const ready = () => screen.findByRole("button", { name: "Kiểm tra cấu trúc" });
  const removeButton = () => screen.getByRole("button", { name: /^Xóa nhóm/ });

  it("sửa số câu của dòng: môn giữ số câu vì có dòng lấy phần còn lại", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: full([...rows(), rest]) });
    openStructure("?block=v1");
    await ready();
    const cell = document.querySelector<HTMLInputElement>('input[data-field$="questionCount"]')!;
    await user.tripleClick(cell);
    await user.keyboard("11");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(savedSection(putCalls(server)[0]!).questionCount).toBe(50);
    expect((putCalls(server)[0]!.body as { parts: Wire[] }).parts[0]).toMatchObject({ questionCount: 50, maxPoints: 50 });
  });

  it("bỏ Lấy phần còn lại: dòng nhận đúng số câu còn lại", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: full([...rows(), rest]) });
    openStructure("?block=w");
    await ready();
    await user.click(screen.getByRole("checkbox", { name: /phần còn lại/ }));
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const saved = savedSection(putCalls(server)[0]!);
    expect([saved.questionCount, (saved.blocks as Wire[]).map((row) => row.questionCount)]).toEqual([50, [10, 10, 30]]);
  });

  describe("R2-21 gạt chính dòng lấy phần còn lại (BCA hai dòng 25 điểm)", () => {
    const essay = (id: string, over: Wire = {}) => wireBlock(id, { name: id, questionType: "ESSAY", questionCount: 1, requiredPointsPerQuestion: 25, ...over });
    const two = (over: Wire = {}) => [wirePart([wireSection("sec-van", "VAN", [essay("v1", over), essay("v2")], { questionCount: 2 })], { questionCount: 2, questionCountOnPaper: 2, questionCountRequired: 2, maxPoints: 50 })];
    const bodyOf = (call: { body?: unknown }) => {
      const value = (call.body as { parts: Wire[] }).parts[0]!;
      const van = (value.sections as Wire[])[0]!;
      return [value.questionCount, value.maxPoints, van.questionCount, (van.blocks as Wire[]).map((item) => [item.questionCount ?? null, item.omitted === true])];
    };
    const toggle = async (user: UserEvent) => user.click(await screen.findByRole("switch", { name: "Tạm bỏ qua" }));

    it("đặt phần còn lại, lược, bật, lưu: môn 2 câu, 50 điểm", async () => {
      const user = userEvent.setup();
      const { server } = boot({ kind: "BCA", parts: two({ childConditions: [{ from: 1, to: 1, nodeIds: ["n1"] }] }), examOverrides: { maxScore: 50 } });
      openStructure("?block=v1");
      await ready();
      await user.click(screen.getByRole("checkbox", { name: /phần còn lại/ }));
      await toggle(user);
      await toggle(user);
      await save(user);
      await waitFor(() => expect(putCalls(server)).toHaveLength(1));
      expect(bodyOf(putCalls(server)[0]!)).toEqual([2, 50, 2, [[null, false], [1, false]]]);
    });

    it("lược, lưu, mở lại, bật, lưu: môn 2 câu, 50 điểm ở cả hai lần lưu", async () => {
      const user = userEvent.setup();
      const { server } = boot({ kind: "BCA", parts: two({ questionCount: null }), examOverrides: { maxScore: 50 } });
      const first = openStructure("?block=v1");
      await ready();
      await toggle(user);
      await save(user);
      await waitFor(() => expect(putCalls(server)).toHaveLength(1));
      expect(bodyOf(putCalls(server)[0]!)).toEqual([2, 50, 2, [[null, true], [1, false]]]);
      first.unmount();
      openStructure("?block=v1");
      await ready();
      await toggle(user);
      await save(user);
      await waitFor(() => expect(putCalls(server)).toHaveLength(2));
      expect(bodyOf(putCalls(server)[1]!)).toEqual([2, 50, 2, [[null, false], [1, false]]]);
    });
  });

  it("màn nhóm của Ngữ văn không có nhập theo tỷ lệ", async () => {
    boot({ kind: "HSA", parts: full([...rows(), rest]) });
    openStructure("?block=v1");
    await ready();
    expect(screen.queryByRole("radio", { name: "Tỷ lệ" })).toBeNull();
  });

  it("không xóa được dòng đang tính cuối cùng, nêu lý do", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: full([rest], 10) });
    openStructure("?block=w");
    await ready();
    expect(removeButton()).toHaveAttribute("aria-disabled", "true");
    await user.hover(removeButton());
    expect((await screen.findAllByText("Không xóa được dòng đang tính cuối cùng")).length).toBeGreaterThan(0);
    await user.click(removeButton());
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("không xóa được dòng tạm bỏ qua, nêu lý do bằng ngôn ngữ của màn", async () => {
    const user = userEvent.setup();
    const omitted = wireBlock("o", { name: "Viet", questionType: "ESSAY", questionCount: 1, omitted: true });
    boot({ kind: "HSA", parts: full([...rows(), rest, omitted]) });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?block=o`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    const button = await screen.findByRole("button", { name: /^(Delete|Remove) group/ });
    expect(button).toHaveAttribute("aria-disabled", "true");
    await user.hover(button);
    expect((await screen.findAllByText("A temporarily skipped row cannot be deleted")).length).toBeGreaterThan(0);
  });

  it("dòng tạm bỏ qua ở bản đã lưu, bật lại trong bản nháp: chưa xóa được, nêu lý do", async () => {
    const user = userEvent.setup();
    const omitted = wireBlock("o", { name: "Viet", questionType: "ESSAY", questionCount: 1, omitted: true });
    boot({ kind: "HSA", parts: full([...rows(), rest, omitted]) });
    openStructure("?block=o");
    await ready();
    await user.click(screen.getByRole("switch", { name: "Tạm bỏ qua" }));
    expect(removeButton()).toHaveAttribute("aria-disabled", "true");
    await user.hover(removeButton());
    expect((await screen.findAllByText("Dòng này đang tạm bỏ qua ở bản đã lưu. Lưu lần bật lại trước rồi mới xóa được")).length).toBeGreaterThan(0);
    await user.click(removeButton());
    expect(screen.getByRole("switch", { name: "Tạm bỏ qua" })).toBeInTheDocument();
  });

  it("xóa dòng bỏ mã dòng khỏi chỉ tiêu chủ đề của môn", async () => {
    const user = userEvent.setup();
    const quota = { id: "q1", name: "Chu de", nodeIds: ["n1"], count: 3, enforcement: "REQUIRED", basis: "QUESTION", groupIds: ["v1", "v2"] };
    const parts = full([...rows(), rest]);
    (parts[0]!.sections as Wire[])[0]!.topicQuotas = [quota];
    const { server } = boot({ kind: "HSA", parts });
    openStructure("?block=v1");
    await ready();
    await user.click(removeButton());
    await user.click(within(await screen.findByRole("dialog")).getByRole("button", { name: /^Xóa/ }));
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const saved = savedSection(putCalls(server)[0]!);
    expect((saved.topicQuotas as Wire[]).map((item) => item.groupIds)).toEqual([["v2"]]);
  });

  it("thêm dòng theo quy tắc dòng mới: điểm mỗi câu của dòng đang tính cuối", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: full([...rows(), { ...rest, requiredPointsPerQuestion: 3 }]) });
    openStructure("?section=sec-van");
    await user.click(await screen.findByRole("button", { name: /^Thêm nhóm/ }));
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect((savedSection(putCalls(server)[0]!).blocks as Wire[]).at(-1)).toMatchObject({ questionCount: 1, requiredPointsPerQuestion: 3 });
  });

  it.each(["?section=sec-van", "?part=part-1"])("%s: đủ 30 nhóm thì nút thêm tắt, nêu lý do, vẫn tới được bằng bàn phím", async (search) => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: full([...rows(29, { questionCount: 1 }), rest]) });
    openStructure(search);
    const button = await screen.findByRole("button", { name: /^Thêm nhóm/ });
    expect(button).toHaveAttribute("aria-disabled", "true");
    expect(button).toHaveAccessibleDescription(/30 nhóm/);
    button.focus();
    await user.keyboard("{Enter}");
    expect(screen.getByRole("button", { name: /^Thêm nhóm/ })).toHaveFocus();
  });

  it.each(["?section=sec-van", "?part=part-1"])("%s: mục chỉ có dòng tạm bỏ qua không có nút thêm", async (search) => {
    boot({ kind: "HSA", parts: full([wireBlock("o", { name: "Viet", questionCount: null, omitted: true })], 0) });
    openStructure(search);
    await ready();
    expect(screen.queryByRole("button", { name: /^Thêm nhóm/ })).toBeNull();
  });
});

describe("ES-D-10 gạt Tạm bỏ qua trên màn cấu trúc", () => {
  const essays = () => ["v1", "v2"].map((id) => wireBlock(id, { name: id, questionType: "ESSAY", questionCount: 1, requiredPointsPerQuestion: 25 }));
  const parts = (maxPoints: number) => [
    wirePart([wireSection("sec-van", "VAN", essays(), { questionCount: 2 })], { questionCount: 2, questionCountOnPaper: 2, questionCountRequired: 2, maxPoints }),
  ];

  it("BCA hai dòng 25 điểm, lược một dòng: gửi phần 50, một câu, không báo đổi thang", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "BCA", parts: parts(50), examOverrides: { maxScore: 50 } as Wire });
    openStructure("?section=sec-van");
    await openRow(user, "v1");
    await user.click(editor().getByRole("switch", { name: "Tạm bỏ qua" }));
    expect(notice()).toBeEmptyDOMElement();
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect((putCalls(server)[0]!.body as { parts: Wire[] }).parts[0]).toMatchObject({ maxPoints: 50, questionCount: 1 });
  });
});

describe("T-3 dòng Ngữ văn tạm bỏ qua không vào số câu đã phân bổ", () => {
  it("BCA gạt Tạm bỏ qua dòng duy nhất: 0/0 câu, không báo vượt", async () => {
    const user = userEvent.setup();
    boot({ kind: "BCA", parts: oneSection(wireSection("sec-van", "VAN", [wireBlock("w", { name: "Viet", questionType: "ESSAY", questionCount: 1, requiredPointsPerQuestion: 25 })], { questionCount: 1 })) });
    openStructure("?section=sec-van");
    await openRow(user, "Viet");
    await user.click(editor().getByRole("switch", { name: "Tạm bỏ qua" }));
    const form = document.querySelector<HTMLElement>("[data-subject-form]")!;
    expect(form).toHaveTextContent("0 / 0 câu");
    expect(form).not.toHaveTextContent(/Vượt 1 câu/);
  });

  // Ma trận kết hợp buộc môn mở màn đầy đủ (MD).
  const matrix = { mode: "COMBINED", basis: "QUESTION", unit: "COUNT", byGrade: [], byDifficulty: [], cells: [{ grade: "G12", difficulty: "NB", value: 1 }] };
  const essay = (id: string, omitted = false) => wireBlock(id, { name: id, questionType: "ESSAY", questionCount: 1, requiredPointsPerQuestion: 25, ...(omitted ? { omitted } : {}) });
  const fullScreen = (subject: string, blocks: Wire[], count: number, over: Wire = {}) => [
    wirePart([wireSection("sec", subject, blocks, { questionCount: count, matrix, ...over })], { questionCount: count, questionCountOnPaper: count, questionCountRequired: count, maxPoints: 25 }),
  ];
  const screenText = async () => {
    expect((await screen.findAllByText(/thiết lập đầy đủ/)).length).toBeGreaterThan(0);
    return document.body;
  };

  it("MD, BCA gạt Tạm bỏ qua dòng duy nhất: 0 / 0 câu, không báo vượt", async () => {
    const user = userEvent.setup();
    boot({ kind: "BCA", parts: fullScreen("VAN", [essay("w")], 1) });
    openStructure("?block=w");
    await user.click(await screen.findByRole("switch", { name: "Tạm bỏ qua" }));
    await user.click((await screen.findAllByRole("button", { name: /Môn VAN/ }))[0]!);
    const body = await screenText();
    expect(body).toHaveTextContent(/Đã phân bổ ?0 \/ 0 câu/);
    expect(body).not.toHaveTextContent(/Đã phân bổ ?1 \/ 0 câu/);
    expect(body).not.toHaveTextContent(/Vượt 1 câu/);
  });

  it("MD, SPT hai dòng đã lược ở bản lưu: không còn 2 / 0 câu, Vượt 2", async () => {
    boot({ kind: "SPT", parts: fullScreen("VAN", [essay("w", true), essay("x", true)], 0) });
    openStructure("?section=sec");
    const body = await screenText();
    expect(body).not.toHaveTextContent(/Đã phân bổ ?2 \/ 0 câu/);
    expect(body).not.toHaveTextContent(/Vượt 2 câu/);
  });

  it("MD, môn không phải Văn: số câu đã phân bổ giữ như cũ", async () => {
    boot({ kind: "BCA", parts: fullScreen("ANH", [essay("w", true)], 0) });
    openStructure("?section=sec");
    expect(await screenText()).toHaveTextContent(/Đã phân bổ ?1 \/ 0 câu ?Vượt 1 câu/);
  });

  it("MD, Văn: bảng chỉ tiêu dạng trả lời vẫn tính dòng lược", async () => {
    const answerQuotas = { unit: "COUNT", items: [{ answerType: "ESSAY", value: 1 }] };
    boot({ kind: "SPT", parts: fullScreen("VAN", [essay("w", true), essay("x", true)], 0, { answerQuotas }) });
    openStructure("?section=sec");
    await screenText();
    const cells = screen.getAllByRole("row").map((row) => row.textContent ?? "").filter((text) => /^Tự luận/.test(text));
    expect(cells.join("|")).toContain("2");
  });
});
