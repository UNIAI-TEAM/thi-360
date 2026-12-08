import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { getExam } from "../api";
import { ExamReviewCheck } from "../components/exam-review-check";
import { ExamStructureView } from "../components/exam-structure-view";
import { focusMapidRuleWhenReady } from "../mapid-rules";
import { listSubjectFormPairs } from "../subject-forms/registry";
import { checkResultWire, EXAM_ID } from "./fake-exams-server";
import standardTemplates from "./fixtures/exam-templates-dot3.json";
import { boot, CHECK, openStructure, putCalls, sectionsOf, type BootOptions, wireBlock, wirePart, wireSection, withoutMappingDefaults, type Wire } from "./subject-form-harness";

// Danh mục mẫu đặt môn bằng mã riêng, cấu trúc dùng mã môn thật: đổi mã để hộp chọn MAPID lọc đúng môn.
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: Parameters<typeof getContentReferenceFixture>[0]) =>
    JSON.parse(JSON.stringify(await getContentReferenceFixture(locale)).replaceAll('"LITERATURE"', '"VAN"').replaceAll('"ENGLISH"', '"ANH"').replaceAll('"PHYSICS"', '"LY"')) as ContentReference;
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

/** R-18 (UNI-2915 AC-C1..C5): bộ chọn MAPID kiểu HSA cho mọi dạng đề. */
const row = (id: string, over: Wire = {}) => wireBlock(id, { name: `Dong ${id}`, ...over });
const rows = () => [row("r1"), row("r2")];
const parts = (subject: string, blocks: Wire[], over: Wire = {}) => [wirePart([wireSection("sec", subject, blocks, over)])];
const open = async (kind: string, wire: Wire[], { search = "?section=sec", ...options }: BootOptions & { search?: string } = {}) => {
  const booted = boot({ kind, parts: wire, ...options });
  openStructure(search);
  await screen.findByRole("button", { name: "Kiểm tra cấu trúc" });
  return booted;
};
const openRow = (user: UserEvent, name: string) => user.click(screen.getByRole("button", { name: `Sửa dòng ${name}` }));
const rowEditor = () => document.querySelector<HTMLElement>("[data-form-row-editor]")!;
const rowTable = () => within(rowEditor()).getByTestId("mapid-rules-table");
const save = (user: UserEvent) => user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
const saved = async (server: Parameters<typeof putCalls>[0]) => {
  await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  return sectionsOf(putCalls(server)[0]!.body).sec!;
};
const matrixMode = () => screen.getByRole("radio", { name: "Theo ma trận MAPID" });
const allMode = () => screen.getByRole("radio", { name: "Không giới hạn MAPID" });
const dialog = (name = "Thêm quy tắc") => screen.findByRole("dialog", { name });
const pickInDialog = async (user: UserEvent, box: HTMLElement, topic: RegExp) => {
  await user.click(within(box).getByTestId("mapid-rule-mapid-picker"));
  const picker = await screen.findByRole("dialog", { name: "Chọn kiến thức (MAPID)" });
  await user.click(await within(picker).findByRole("checkbox", { name: topic }));
  await user.click(within(picker).getByRole("button", { name: "Áp dụng (1)" }));
};
const rule = (id: string, over: Wire = {}): Wire => ({ id, type: "PRESENT", groupId: null, nodeIds: ["kn-2V1"], ...over });
const matrix = (...rules: Wire[]): Wire => ({ mapidMode: "MATRIX", mapidRules: rules });
const quota = (over: Wire = {}): Wire => ({ id: "q1", name: "Chu de", nodeIds: ["kn-2V1"], count: 3, enforcement: "REQUIRED", basis: "QUESTION", ...over });
const convert = () => screen.queryByRole("button", { name: "Chuyển sang quy tắc MAPID" });
/** Nút tắt vẫn nhận tiêu điểm bàn phím để đọc được lý do. */
const expectLocked = (button: HTMLElement | null) => {
  expect(button).toHaveAttribute("aria-disabled", "true");
  button!.focus();
  expect(button).toHaveFocus();
  fireEvent.click(button!);
  expect(screen.queryByTestId("mapid-mode-matrix")).toBeNull();
};
const choice = (section: Wire) => [
  wirePart([], { participation: { mode: "CHOICE", choose: 1 }, options: [{ id: "o1", kind: "SUBJECT_CHOICE", code: "O1", name: "O1", chooseSubjects: 1, countsByPick: [20], sections: [section] }] }),
];

describe("AC-C1 đề mới không còn bộ chọn MAPID cũ", () => {
  it.each(listSubjectFormPairs().map(({ kindCode, subjectCode, entry }) => [kindCode, subjectCode, entry.form] as const))(
    "%s:%s",
    async (kind, subject, form) => {
      const user = userEvent.setup();
      await open(kind, parts(subject, rows()));
      expect(allMode()).toBeChecked();
      expect(matrixMode()).not.toBeChecked();
      expect(document.querySelector("[data-topic-add]")).toBeNull();
      expect(screen.queryByRole("button", { name: "Thêm chỉ tiêu chủ đề" })).toBeNull();
      expect(screen.queryByRole("radio", { name: /Theo chủ đề|Theo mạch kiến thức/ })).toBeNull();
      expect(convert()).toBeNull();
      if (form !== "ROWS") return;
      await openRow(user, "Dong r1");
      await user.click(within(rowEditor()).getByRole("button", { name: "Thêm điều kiện" }));
      expect(await screen.findByRole("menuitem", { name: /^Nhãn/ })).toBeInTheDocument();
      expect(screen.queryByRole("menuitem", { name: /MAPID \(lọc\)|Phân bổ theo MAPID/ })).toBeNull();
    },
    30_000,
  );

  it("môn trong tổ hợp tự chọn (options) dùng chung bộ chọn", async () => {
    await open("THPTQG", choice(wireSection("sec", "LY", rows())));
    expect(allMode()).toBeChecked();
  });

  it("màn môn đầy đủ (MD) và màn nhóm cũng dùng bộ chọn mới, menu nhóm không có MAPID", async () => {
    const user = userEvent.setup();
    await open("THPTQG", parts("LY", [row("r1", { questionType: "QUESTION_SET", setCount: 2, setSize: 3, questionCount: 5 })]));
    expect(document.querySelector("[data-subject-form]")).toBeNull();
    expect(allMode()).toBeChecked();
    expect(document.querySelector("[data-topic-add]")).toBeNull();
    await user.click(screen.getByRole("button", { name: /Dong r1/ }));
    expect(await screen.findByTestId("mapid-group-rules")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thêm điều kiện" }));
    expect(await screen.findByRole("menuitem", { name: /^Nhãn/ })).toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: /^MAPID/ })).toBeNull();
  });

  it("V-ACT không còn Nguồn chùm (uniworkos 1766)", async () => {
    await open("VACT", parts("TOAN", [row("r1"), row("r2", { questionType: "QUESTION_SET", childAnswerType: "SINGLE_CHOICE" })]));
    expect(screen.queryByRole("heading", { name: "Nguồn chùm" })).toBeNull();
  });

  it("BCA Sử: Nguồn chùm chỉ còn Nhãn", async () => {
    const user = userEvent.setup();
    await open("BCA", parts("SU", [row("r1"), row("r2", { questionType: "QUESTION_SET", setCount: 1, setSize: 3, questionCount: 3, childAnswerType: "SINGLE_CHOICE" })]));
    const source = screen.getByRole("heading", { name: "Nguồn chùm" }).closest<HTMLElement>("[data-form-field]")!;
    await user.click(within(source).getByRole("button", { name: "Thêm điều kiện" }));
    expect(await screen.findByRole("menuitem", { name: /^Nhãn nguồn/ })).toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: /^MAPID/ })).toBeNull();
  });

  it("điều kiện từng chùm và vị trí câu con vẫn giữ", async () => {
    const user = userEvent.setup();
    await open("SP2E", parts("ANH", [row("r1", { questionType: "QUESTION_SET", setCount: 2, setSize: 5 })]));
    await openRow(user, "Dong r1");
    await user.click(within(rowEditor()).getByRole("button", { name: "Thêm điều kiện" }));
    expect(await screen.findByRole("menuitem", { name: /^Điều kiện từng chùm/ })).toBeEnabled();
    expect(screen.getByRole("menuitem", { name: /^Theo vị trí câu con/ })).toBeEnabled();
  });

  it("bài ôn mở màn ma trận như Toán HSA, có ô số câu, thời lượng, thang (uniworkos 1771)", async () => {
    await open("QDA", parts("LY", [row("r1")]), { examOverrides: { buildMode: "REVIEW", scope: "SUBJECT", subjectCode: "LY" } });
    expect(await screen.findByTestId("review-settings")).toBeInTheDocument();
    expect(screen.getByTestId("mapid-mode-matrix")).toBeInTheDocument();
  });
});

describe("AC-C2 bảng quy tắc ở cấp môn của danh sách dòng", () => {
  it("THPTQG Lý: chọn ma trận, thêm quy tắc cho một nhóm rồi lưu đúng hợp đồng", async () => {
    const user = userEvent.setup();
    const { server } = await open("THPTQG", parts("LY", rows()));
    await user.click(matrixMode());
    await user.click(screen.getByTestId("mapid-rule-add"));
    const box = await dialog();
    await user.click(within(within(box).getByTestId("mapid-rule-scope")).getByRole("combobox"));
    await user.click(await screen.findByRole("option", { name: /Dong r2/ }));
    await pickInDialog(user, box, /2L1 Dao động cơ/);
    await user.click(within(box).getByTestId("mapid-rule-save"));
    await save(user);
    const section = await saved(server);
    expect(section.mapidMode).toBe("MATRIX");
    expect(section.mapidRules).toEqual([expect.objectContaining({ type: "PRESENT", groupId: "r2", nodeIds: ["kn-2L1"] })]);
  });

  it("dòng môn khác Văn, Anh không có bảng quy tắc riêng", async () => {
    const user = userEvent.setup();
    await open("THPTQG", parts("LY", rows(), matrix(rule("m1", { nodeIds: ["kn-2L1"] }))));
    expect(screen.getAllByTestId("mapid-rules-table")).toHaveLength(1);
    await openRow(user, "Dong r1");
    expect(within(rowEditor()).queryByTestId("mapid-rules-table")).toBeNull();
  });

  it("tóm tắt dòng hiện số quy tắc MAPID của dòng", async () => {
    await open("THPTQG", parts("LY", rows(), matrix(rule("m1", { groupId: "r1", nodeIds: ["kn-2L1"] }), rule("m2", { groupId: "r1", type: "SOURCE", nodeIds: ["kn-2L1"] }))));
    expect(document.querySelector('[data-form-row="r1"]')).toHaveTextContent("Quy tắc MAPID: 2");
    expect(document.querySelector('[data-form-row="r2"]')).not.toHaveTextContent("Quy tắc MAPID");
  });

  it("đổi số câu của dòng: quy tắc theo tỷ lệ tính lại", async () => {
    const user = userEvent.setup();
    const { server } = await open("THPTQG", parts("LY", rows(), matrix(rule("m1", { groupId: "r1", type: "COUNT", comparator: "AT_LEAST", percent: 50, count: 5, nodeIds: ["kn-2L1"] }))));
    await openRow(user, "Dong r1");
    const count = rowEditor().querySelector<HTMLInputElement>('input[data-field$="questionCount"]')!;
    await user.clear(count);
    await user.type(count, "8");
    await save(user);
    expect(((await saved(server)).mapidRules as Wire[])[0]).toMatchObject({ percent: 50, count: 4 });
  });

  it("en: nhãn không lẫn tiếng Việt", async () => {
    boot({ kind: "QDA", parts: parts("ANH", rows(), matrix(rule("m1", { groupId: "r1", nodeIds: ["kn-2E1"] }))) });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    await userEvent.setup().click(await screen.findByRole("button", { name: "Edit row Dong r1" }));
    expect(document.querySelector('[data-form-row="r1"]')).toHaveTextContent("MAPID rules: 1");
    expect(within(rowEditor()).getByRole("heading", { name: "MAPID rules of this row" })).toBeInTheDocument();
    expect(within(rowEditor()).getByRole("button", { name: "Add a MAPID rule for row Dong r1" })).toBeInTheDocument();
  });
});

const ROW_PAIRS = listSubjectFormPairs().filter(({ entry, subjectCode }) => entry.form === "ROWS" && (subjectCode === "VAN" || subjectCode === "ANH"));

describe("AC-C3 Ngữ văn và Tiếng Anh: quy tắc riêng từng dòng", () => {
  it.each(ROW_PAIRS.map(({ kindCode, subjectCode }) => [kindCode, subjectCode] as const))("%s:%s có bảng ở môn và ở dòng", async (kind, subject) => {
    const user = userEvent.setup();
    await open(kind, parts(subject, rows(), matrix(rule("ms"), rule("m1", { groupId: "r1" }))));
    expect(screen.getAllByTestId("mapid-rules-table")).toHaveLength(1);
    expect(screen.getByTestId("mapid-rule-row-ms")).toBeInTheDocument();
    expect(screen.queryByTestId("mapid-rule-row-m1")).toBeNull();
    await openRow(user, "Dong r1");
    expect(within(rowTable()).getByTestId("mapid-rule-row-m1")).toBeInTheDocument();
    expect(within(rowTable()).queryByTestId("mapid-rule-row-ms")).toBeNull();
  });

  it("thêm quy tắc ở dòng: hộp thoại khóa vào dòng, cây chỉ của môn, lưu đúng groupId", async () => {
    const user = userEvent.setup();
    const { server } = await open("QDA", parts("VAN", rows(), matrix(rule("ms"))));
    await openRow(user, "Dong r2");
    await user.click(within(rowTable()).getByTestId("mapid-rule-add"));
    const box = await dialog();
    const scope = within(box).getByTestId("mapid-rule-scope");
    expect(within(scope).queryByRole("combobox")).toBeNull();
    expect(scope).toHaveTextContent("Dong r2");
    await user.click(within(box).getByTestId("mapid-rule-mapid-picker"));
    const picker = await screen.findByRole("dialog", { name: "Chọn kiến thức (MAPID)" });
    expect(within(picker).queryByRole("combobox", { name: "Môn" })).toBeNull();
    const search = within(picker).getByRole("searchbox", { name: "Tìm kiến thức" });
    await user.type(search, "Reading");
    expect(within(picker).queryByRole("checkbox", { name: /2E1 Reading/ })).toBeNull();
    await user.clear(search);
    await user.type(search, "2V1");
    await user.click(await within(picker).findByRole("checkbox", { name: /2V1 Đọc hiểu văn bản/ }));
    await user.click(within(picker).getByRole("button", { name: "Áp dụng (1)" }));
    await user.click(within(box).getByTestId("mapid-rule-type-SOURCE"));
    await user.click(within(box).getByTestId("mapid-rule-save"));
    expect(within(rowTable()).getAllByRole("row")).toHaveLength(2);
    await save(user);
    const section = await saved(server);
    expect((section.mapidRules as Wire[]).map((item) => ({ groupId: null, ...item }))).toEqual([expect.objectContaining(rule("ms")), expect.objectContaining({ type: "SOURCE", groupId: "r2", nodeIds: ["kn-2V1"] })]);
  });

  it("ở cấp môn, hộp thoại khóa Toàn môn", async () => {
    const user = userEvent.setup();
    await open("QDA", parts("VAN", rows(), matrix()));
    await user.click(screen.getByTestId("mapid-rule-add"));
    const scope = within(await dialog()).getByTestId("mapid-rule-scope");
    expect(within(scope).queryByRole("combobox")).toBeNull();
    expect(scope).toHaveTextContent("Toàn môn");
  });

  it("uniworkos UNI-1770: môn có câu đơn và câu chùm chọn được Áp dụng cho từng loại câu, quy tắc lưu theo loại", async () => {
    const user = userEvent.setup();
    const set = row("r3", { questionType: "QUESTION_SET", childAnswerType: "SINGLE_CHOICE", setCount: 2, setSize: 5, questionCount: 10 });
    const { server } = await open("QDA", parts("VAN", [...rows(), set], matrix(rule("ms"))));
    await user.click(screen.getByTestId("mapid-rule-add"));
    const box = await dialog();
    await user.click(within(within(box).getByTestId("mapid-rule-scope")).getByRole("combobox"));
    // UNI-1790: 20 câu đơn + 2 chùm (× 5 câu con) = 22 đơn vị MAPID; Các câu chùm = 2 câu (không phải 10).
    expect(screen.getAllByRole("option").map((option) => option.textContent)).toEqual(["Toàn môn · 22 câu", "Các câu đơn · 20 câu", "Các câu chùm · 2 câu"]);
    await user.click(screen.getByRole("option", { name: "Các câu chùm · 2 câu" }));
    expect(within(box).getByTestId("mapid-rule-scope")).toHaveTextContent("Gồm các dòng: Dong r3");
    await user.click(within(box).getByTestId("mapid-rule-type-COUNT"));
    await pickInDialog(user, box, /2V1 Đọc hiểu văn bản/);
    const count = within(box).getByTestId("mapid-rule-count");
    await user.clear(count);
    await user.type(count, "3");
    expect(within(box).getByText(/Số câu vượt số câu của các câu chùm \(2\)/)).toBeInTheDocument();
    await user.clear(count);
    await user.type(count, "1");
    expect(within(box).getByText(/Trong 2 câu của các câu chùm, lấy ít nhất 1 câu thuộc/)).toBeInTheDocument();
    await user.click(within(box).getByTestId("mapid-rule-save"));
    const added = screen.getAllByTestId(/^mapid-rule-row-/).at(-1)!;
    const [scopeCell, ruleCell] = within(added).getAllByRole("cell");
    expect(scopeCell).toHaveTextContent("Các câu chùm");
    expect(scopeCell).toHaveTextContent("2 câu");
    expect(ruleCell).toHaveTextContent(/^Ít nhất 1\/2 câu thuộc/);
    await user.click(within(added).getByRole("button", { name: /^Sửa quy tắc/ }));
    expect(within(within(await dialog("Sửa quy tắc")).getByTestId("mapid-rule-scope")).getByRole("combobox")).toHaveTextContent("Các câu chùm · 2 câu");
    await user.keyboard("{Escape}");
    await save(user);
    const section = await saved(server);
    expect((section.mapidRules as Wire[])[1]).toEqual(expect.objectContaining({ type: "COUNT", questionKind: "SET", comparator: "AT_LEAST", count: 1, nodeIds: ["kn-2V1"] }));
    expect((section.mapidRules as Wire[])[1]!.groupId ?? null).toBeNull();
  });

  it("ngân sách lồng: dòng vượt số của môn bị cảnh báo tại bảng của dòng", async () => {
    const user = userEvent.setup();
    const count = (id: string, groupId: string | null, n: number) => rule(id, { groupId, type: "COUNT", comparator: "EXACT", count: n });
    await open("QDA", parts("VAN", rows(), matrix(count("ms", null, 2), count("m1", "r1", 4))));
    await openRow(user, "Dong r1");
    expect(within(rowTable()).getByTestId("mapid-rule-warning-m1")).toBeInTheDocument();
  });

  it("chế độ Không giới hạn: dòng nêu rõ không áp dụng, không có bảng", async () => {
    const user = userEvent.setup();
    await open("QDA", parts("VAN", rows()));
    await openRow(user, "Dong r1");
    expect(within(rowEditor()).queryByTestId("mapid-rules-table")).toBeNull();
    expect(rowEditor()).toHaveTextContent("Không giới hạn MAPID");
  });

  it("dòng mới chưa lưu: quy tắc gắn id tạm lưu cùng dòng", async () => {
    const user = userEvent.setup();
    const { server } = await open("QDA", parts("VAN", rows(), matrix()));
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    await user.click(within(rowTable()).getByTestId("mapid-rule-add"));
    const box = await dialog();
    await pickInDialog(user, box, /2V1 Đọc hiểu văn bản/);
    await user.click(within(box).getByTestId("mapid-rule-save"));
    await save(user);
    const section = await saved(server);
    const added = (section.blocks as Wire[])[2]!;
    expect((section.mapidRules as Wire[])[0]!.groupId).toBe(added.id);
  });

  it("xóa dòng có quy tắc: báo dòng đã xóa ở bảng môn, chặn lưu tới khi xóa quy tắc", async () => {
    const user = userEvent.setup();
    const { server } = await open("QDA", parts("VAN", rows(), matrix(rule("m1", { groupId: "r1" }))));
    await user.click(screen.getByRole("button", { name: "Xóa dòng Dong r1" }));
    expect(screen.getByTestId("mapid-rule-row-m1")).toHaveTextContent("«Dong r1» đã xóa");
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(screen.getByTestId("mapid-rule-row-m1")).toHaveFocus());
    await user.click(within(screen.getByTestId("mapid-rule-row-m1")).getByRole("button", { name: /^Sửa quy tắc/ }));
    expect(within(within(await dialog("Sửa quy tắc")).getByTestId("mapid-rule-scope")).getByRole("combobox")).toBeInTheDocument();
    await user.keyboard("{Escape}");
    await user.click(within(screen.getByTestId("mapid-rule-row-m1")).getByRole("button", { name: /^Xóa quy tắc/ }));
    await save(user);
    expect((await saved(server)).mapidRules ?? []).toEqual([]);
  });

  it("tách dòng có quy tắc riêng: nút tắt, có lý do", async () => {
    const user = userEvent.setup();
    await open("HSCA", parts("ANH", rows(), matrix(rule("m1", { groupId: "r1", nodeIds: ["kn-2E1"] }))), { examOverrides: { scope: "PART" } });
    await openRow(user, "Dong r1");
    const split = within(rowEditor()).getByRole("button", { name: "Tách dòng" });
    expect(split).toBeDisabled();
    expect(split).toHaveAccessibleDescription(/quy tắc MAPID riêng/);
  });
});

describe("AC-C4 đề cũ giữ dữ liệu, chuyển tường minh", () => {
  const legacyRow = () => [row("r1", { knowledgeScope: { nodeIds: ["kn-2V1"] }, topicQuotas: [quota()] }), row("r2")];

  it.each(["QDA", "HSA", "THPTQG", "SPT"])("%s Văn: mở không đổi, hiện trình cũ và nút chuyển", async (kind) => {
    const user = userEvent.setup();
    const { server } = await open(kind, parts("VAN", legacyRow()));
    expect(convert()).toBeEnabled();
    expect(screen.queryByTestId("mapid-mode-matrix")).toBeNull();
    expect(screen.queryByText("Có thay đổi chưa lưu")).toBeNull();
    await openRow(user, "Dong r1");
    expect(rowEditor().querySelector('[data-condition="scope"]')).not.toBeNull();
    expect(rowEditor().querySelector('[data-condition="topicQuotas"]')).not.toBeNull();
    expect(within(rowEditor()).queryByTestId("mapid-rules-table")).toBeNull();
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
  });

  it("đổi tên dòng của đề cũ: MAPID cũ gửi lại nguyên vẹn, không có mapidMode", async () => {
    const user = userEvent.setup();
    const { server } = await open("QDA", parts("VAN", legacyRow()));
    expect(convert()).toBeEnabled();
    await openRow(user, "Dong r1");
    await user.type(within(rowEditor()).getByRole("textbox", { name: /^Tên nhóm/ }), "x");
    await save(user);
    const section = await saved(server);
    expect(section.mapidMode ?? null).toBeNull();
    expect((section.blocks as Wire[])[0]).toMatchObject({ knowledgeScope: { nodeIds: ["kn-2V1"] }, topicQuotas: [expect.objectContaining({ id: "q1", count: 3 })] });
  });

  it("bấm chuyển: phạm vi dòng thành SOURCE, chỉ tiêu dòng và môn thành COUNT, lưu theo MATRIX", async () => {
    const user = userEvent.setup();
    const { server } = await open("QDA", parts("VAN", legacyRow(), { topicQuotas: [quota({ id: "qs", count: 5 })] }));
    await user.click(convert()!);
    expect(matrixMode()).toBeChecked();
    await waitFor(() => expect(matrixMode()).toHaveFocus());
    await save(user);
    const section = await saved(server);
    expect(section.mapidMode).toBe("MATRIX");
    expect((section.mapidRules as Wire[]).map((item) => ({ groupId: null, ...item }))).toEqual([
      expect.objectContaining({ id: "legacy-qs", type: "COUNT", groupId: null, nodeIds: ["kn-2V1"], comparator: "AT_LEAST", count: 5 }),
      expect.objectContaining({ id: "legacy-source-r1", type: "SOURCE", groupId: "r1", nodeIds: ["kn-2V1"] }),
      expect.objectContaining({ id: "legacy-q1", type: "COUNT", groupId: "r1", nodeIds: ["kn-2V1"], comparator: "AT_LEAST", count: 3 }),
    ]);
    expect((section.blocks as Wire[])[0]!.knowledgeScope ?? null).toBeNull();
    expect((section.blocks as Wire[])[0]!.topicQuotas ?? []).toEqual([]);
  });

  it.each<[string, Wire[], Wire, RegExp]>([
    ["chỉ tiêu giới hạn lớp", rows(), { topicQuotas: [quota({ gradeCodes: ["GRADE_12"] })] }, /Toàn môn.*giới hạn khối lớp hoặc độ khó/],
    ["chỉ tiêu chọn nhóm", rows(), { topicQuotas: [quota({ groupIds: ["r1"] })] }, /chỉ tính ở một số nhóm/],
    ["chỉ tiêu tham khảo", rows(), { topicQuotas: [quota({ enforcement: "REFERENCE" })] }, /chỉ đối chiếu/],
    ["chỉ tiêu theo lệnh", rows(), { topicQuotas: [quota({ basis: "PROMPT", enforcement: "REFERENCE" })] }, /theo lệnh hỏi/],
    ["chỉ tiêu chưa gắn MAPID", rows(), { topicQuotas: [quota({ nodeIds: [] })] }, /chưa gắn MAPID/],
    ["phạm vi ở cả môn và dòng", [row("r1", { knowledgeScope: { nodeIds: ["kn-2V1-1"] } }), row("r2")], { knowledgeScope: { nodeIds: ["kn-2V1"] } }, /cả ở môn và ở nhóm/],
    ["chùm nhiều MAPID", [row("r1", { questionType: "QUESTION_SET", setCount: 2, setSize: 5, knowledgeScope: { nodeIds: ["kn-2V1-1", "kn-2V1-2"], everyChildInScope: true } })], {}, /Dong r1.*câu chùm/],
    ["tỷ lệ lệch số câu", [row("r1", { topicQuotas: [quota({ count: 3, percent: 50 })] }), row("r2")], {}, /Dong r1.*tỷ lệ/],
    ["số câu vượt môn", rows(), { topicQuotas: [quota({ count: 25 })] }, /nhiều hơn số câu/],
  ])("không chuyển được (%s): nút tắt kèm lý do", async (_name, blocks, over, reason) => {
    await open("SPT", parts("VAN", blocks, over));
    expectLocked(convert());
    expect(convert()).toHaveAccessibleDescription(reason);
    expect(screen.queryByText("Có thay đổi chưa lưu")).toBeNull();
  });

  it("chỉ tiêu của môn tự chọn: luật bớt câu khác nhau nên không chuyển", async () => {
    await open("THPTQG", choice(wireSection("sec", "LY", rows(), { questionCount: null, topicQuotas: [quota({ nodeIds: ["kn-2L1"] })] })));
    expectLocked(convert());
    expect(convert()).toHaveAccessibleDescription(/môn tự chọn/);
  });

  it.each([
    ["V-ACT Tiếng Việt", "VACT", "VACT_SUBJECT_VIETNAMESE"],
    ["V-SAT Văn", "VSAT", "VSAT_SUBJECT_VAN"],
  ])("%s: mạch chưa gắn MAPID không phải dữ liệu cũ, hiện chỉ đọc và giữ khi đổi chế độ", async (_name, kind, code) => {
    const user = userEvent.setup();
    const template = standardTemplates.templates.find((item) => item.code === code)!;
    const wire = template.structure.parts as unknown as Wire[];
    const section = (wire[0]!.sections as Wire[])[0]!;
    const { server } = await open(kind, wire, { search: `?section=${section.id as string}`, examOverrides: { templateCode: code, scope: "SUBJECT" } });
    expect(convert()).toBeNull();
    expect((await screen.findAllByText("Chờ mapping")).length).toBeGreaterThanOrEqual(1);
    expect(screen.queryByRole("button", { name: "Thêm chỉ tiêu chủ đề" })).toBeNull();
    await user.click(matrixMode());
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = sectionsOf(putCalls(server)[0]!.body)[section.id as string]!;
    expect(sent.mapidMode).toBe("MATRIX");
    expect(withoutMappingDefaults(sent.topicQuotas)).toEqual(withoutMappingDefaults(section.topicQuotas));
  });

  it.each(["HSA", "QDA", "BCA", "SPT", "SP2E"])("%s Toán: nhóm đơn có năng lực riêng vẫn mở MT, đổi chế độ MAPID rồi lưu giữ nguyên năng lực", async (kind) => {
    const user = userEvent.setup();
    const { server } = await open(kind, parts("TOAN", [row("r1", { knowledgeScope: { nodeIds: [], competencyCodes: ["NL"] } })]));
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    await user.click(matrixMode());
    await save(user);
    const section = await saved(server);
    expect(section.mapidMode).toBe("MATRIX");
    expect((section.blocks as Wire[])[0]!.knowledgeScope).toEqual({ nodeIds: [], competencyCodes: ["NL"] });
  });

  it("đề mới lưu sửa khác: không tự ghi mapidMode", async () => {
    const user = userEvent.setup();
    const { server } = await open("QDA", parts("ANH", rows()));
    expect(allMode()).toBeChecked();
    await openRow(user, "Dong r1");
    await user.type(within(rowEditor()).getByRole("textbox", { name: /^Tên nhóm/ }), "x");
    await save(user);
    const section = await saved(server);
    expect(section.mapidMode ?? null).toBeNull();
    expect(section.mapidRules ?? []).toEqual([]);
  });

  it("phạm vi và chỉ tiêu cũ ở cấp môn của danh sách dòng hiện đủ", async () => {
    await open("QDA", parts("VAN", rows(), { knowledgeScope: { nodeIds: ["kn-2V1"] }, topicQuotas: [quota()] }));
    expect(screen.getByRole("radio", { name: "Theo chủ đề" })).toBeChecked();
    expect(document.querySelector("[data-reference-block] [data-topic-add]")).not.toBeNull();
  });

  it("HSA môn MT cũ vẫn tự chuyển như trước", async () => {
    await open("HSA", parts("LY", rows(), { knowledgeScope: { nodeIds: ["kn-2L1"] } }));
    expect(matrixMode()).toBeChecked();
    expect(screen.getByTestId("mapid-rules-table")).toBeInTheDocument();
  });

  it("QDA môn MT cũ không tự chuyển: có nút chuyển", async () => {
    await open("QDA", parts("LY", rows(), { knowledgeScope: { nodeIds: ["kn-2L1"] } }));
    expect(convert()).toBeEnabled();
  });

  it("V-ACT Toán có phạm vi chùm cũ: dữ liệu còn nguyên, có nút chuyển", async () => {
    const user = userEvent.setup();
    const set = row("r2", { questionType: "QUESTION_SET", childAnswerType: "SINGLE_CHOICE", knowledgeScope: { nodeIds: ["kn-0D1"], everyChildInScope: true } });
    const { server } = await open("VACT", parts("TOAN", [row("r1"), set]));
    await user.click(convert()!);
    await save(user);
    expect((await saved(server)).mapidRules).toEqual([expect.objectContaining({ type: "SOURCE", groupId: "r2", nodeIds: ["kn-0D1"] })]);
  });
});

describe("AC-C5 lỗi dẫn đúng bảng", () => {
  it("bước 4: MAPID_RULE_CONFLICT có cả blockId và ruleId dẫn tới quy tắc và đặt tiêu điểm đúng quy tắc", async () => {
    const exact = (id: string, count: number) => rule(id, { groupId: "r2", type: "COUNT", comparator: "EXACT", count });
    const wire = parts("VAN", rows(), matrix(exact("m1", 2), exact("m2", 3)));
    const { server } = boot({ kind: "QDA", parts: wire, examOverrides: { parts: wire } });
    const conflict = {
      code: "MAPID_RULE_CONFLICT", severity: "ERROR", group: "MATRIX", subjectCode: "VAN",
      sectionId: "sec", blockId: "r2", ruleId: "m2", ruleIds: ["m2", "m1"],
      conflictKind: "EXACT_COUNTS_DIFFER", required: 3, available: 2,
    };
    server.on("GET", CHECK, {
      status: 200,
      body: { ...checkResultWire("INVALID"), issueCount: 1, groups: [{ group: "MATRIX", status: "FAIL", issues: [conflict] }] },
    });

    const exam = await getExam(EXAM_ID);
    const review = renderWithProviders(<ExamReviewCheck exam={exam} onPreview={() => {}} />);
    const link = within(await screen.findByTestId("findings-errors")).getByRole<HTMLAnchorElement>("link");
    const target = new URL(link.href);
    expect(target.pathname).toBe(`/exams/${EXAM_ID}/structure`);
    expect(target.searchParams.get("rule")).toBe("m2");
    expect(link).toHaveAccessibleName(/Đi tới quy tắc/);

    review.unmount();
    openStructure(target.search);
    await waitFor(() => expect(rowEditor()?.dataset.formRowEditor).toBe("r2"));
    await waitFor(() => expect(within(rowEditor()).getByTestId("mapid-rule-row-m2")).toHaveFocus());
  });

  it("?rule= của quy tắc dòng: mở màn sửa dòng và focus dòng quy tắc", async () => {
    await open("QDA", parts("VAN", rows(), matrix(rule("ms"), rule("m2", { groupId: "r2" }))), { search: "?section=sec&rule=m2" });
    await waitFor(() => expect(rowEditor()?.dataset.formRowEditor).toBe("r2"));
    await waitFor(() => expect(screen.getByTestId("mapid-rule-row-m2")).toHaveFocus());
  });

  it("đổi sang quy tắc của dòng khác khi đang mở một dòng (nút của kết quả kiểm tra, xung đột máy chủ)", async () => {
    const user = userEvent.setup();
    await open("QDA", parts("VAN", rows(), matrix(rule("m1", { groupId: "r1" }), rule("m2", { groupId: "r2" }))));
    await openRow(user, "Dong r1");
    await focusMapidRuleWhenReady("m2");
    expect(rowEditor().dataset.formRowEditor).toBe("r2");
    await waitFor(() => expect(screen.getByTestId("mapid-rule-row-m2")).toHaveFocus());
  });

  it("?rule= của quy tắc môn: focus bảng của môn", async () => {
    await open("QDA", parts("VAN", rows(), matrix(rule("ms"))), { search: "?section=sec&rule=ms" });
    await waitFor(() => expect(screen.getByTestId("mapid-rule-row-ms")).toHaveFocus());
    expect(rowEditor()).toBeNull();
  });

  it("Kiểm tra cấu trúc: quy tắc trỏ dòng đã xóa dẫn tới bảng môn", async () => {
    const user = userEvent.setup();
    await open("QDA", parts("VAN", rows(), matrix(rule("m1", { groupId: "gone" }))));
    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const result = await screen.findByTestId("structure-quick-check-result");
    await user.click(within(result).getByRole("button", { name: /Đến vị trí cần sửa/ }));
    await waitFor(() => expect(screen.getByTestId("mapid-rule-row-m1")).toHaveFocus());
  });
});

describe("AC-C5 quy tắc có số câu vượt môn chặn lưu", () => {
  const count = (id: string, value: number, over: Wire = {}) => rule(id, { type: "COUNT", comparator: "AT_LEAST", count: value, ...over });
  const MESSAGE = /Chưa lưu được: quy tắc «.+» đặt 15 câu, nhiều hơn 10 câu của môn/;

  it("xóa dòng làm môn ít câu hơn quy tắc của môn: nêu quy tắc, focus quy tắc, bỏ quy tắc thì lưu được", async () => {
    const user = userEvent.setup();
    const { server } = await open("HSA", parts("VAN", rows(), matrix(count("m1", 15))));
    await user.click(screen.getByRole("button", { name: "Xóa dòng Dong r2" }));
    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    expect(await screen.findByTestId("structure-quick-check-result")).toHaveTextContent(MESSAGE);
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(screen.getByTestId("mapid-rule-row-m1")).toHaveFocus());
    await user.click(within(screen.getByTestId("mapid-rule-row-m1")).getByRole("button", { name: /^Xóa quy tắc/ }));
    await save(user);
    expect((await saved(server)).questionCount).toBe(10);
  });

  it("quy tắc của dòng: mở màn sửa dòng giữ quy tắc", async () => {
    const user = userEvent.setup();
    const { server } = await open("HSA", parts("VAN", rows(), matrix(count("m1", 15, { groupId: "r1" }))));
    await user.click(screen.getByRole("button", { name: "Xóa dòng Dong r2" }));
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(within(rowTable()).getByTestId("mapid-rule-row-m1")).toHaveFocus());
  });

  it.each<[string, Wire[], boolean]>([
    ["bằng số câu của môn", parts("VAN", rows(), matrix(count("m1", 20))), false],
    ["chế độ Không giới hạn", parts("VAN", rows(), { mapidMode: "ALL", mapidRules: [count("m1", 25)] }), false],
    ["môn khác vượt", parts("LY", rows(), matrix(count("m1", 25))), true],
    ["môn tự chọn: so số câu lớn nhất có thể", choice(wireSection("sec", "LY", [row("r1", { questionCount: 1 })], { questionCount: null, ...matrix(count("m1", 20)) })), false],
    ["môn tự chọn: vượt số câu lớn nhất có thể", choice(wireSection("sec", "LY", [row("r1", { questionCount: 1 })], { questionCount: null, ...matrix(count("m1", 21)) })), true],
  ])("%s", async (_name, wire, blocked) => {
    const user = userEvent.setup();
    await open("HSA", wire);
    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const result = await screen.findByTestId("structure-quick-check-result");
    if (blocked) expect(result).toHaveTextContent(/nhiều hơn 20 câu của môn/);
    else expect(result).not.toHaveTextContent(/câu của môn\./);
  });

  it("en", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: parts("VAN", rows(), matrix(count("m1", 25))) });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    await user.click(await screen.findByRole("button", { name: "Check structure" }));
    expect(await screen.findByTestId("structure-quick-check-result")).toHaveTextContent(/Not saved: the rule “.+” sets 25 questions, more than the subject's 20/);
  });
});
