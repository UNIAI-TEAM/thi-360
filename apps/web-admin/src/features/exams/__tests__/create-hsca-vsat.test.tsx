import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import { ExamGeneralForm } from "../components/exam-general-form";
import { ExamsBackend } from "./fake-exams-backend";
import { examDetailWire } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";

/**
 * Bước 1 Tạo bài thi cho H-SCA, V-SAT (UNI-2694, FE-6; bản vẽ `TaoBaiThiHscaVsat2B`). Mẫu cấu trúc là dữ liệu giả theo spec
 * H-SCA, V-SAT mục 4, 5: mẫu thật của BE-18, BE-21 chưa có trên nhánh này; QA chạy lại trên máy chủ thật.
 */

const referenceMock = vi.hoisted(() => ({ patch: null as ((reference: ContentReference, locale: string) => void) | null }));
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => {
    const reference = await getContentReferenceFixture(locale);
    referenceMock.patch?.(reference, locale ?? "vi");
    return reference;
  };
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

const EXAMS_PATH = "/api/v1/admin/exams";
const TEMPLATES_PATH = "/api/v1/admin/exam-templates";

type Wire = Record<string, unknown>;

const block = (name: string, count: number, extra: Wire = {}) => ({ id: null, name, questionType: "SINGLE_CHOICE", questionCount: count, ...extra });
const section = (subjectCode: string, count: number, extra: Wire = {}, blocks: Wire[] = [block("Trắc nghiệm", count)]) => ({
  id: null,
  subjectCode,
  questionCount: count,
  blocks,
  ...extra,
});
const part = (order: number, name: string, count: number, sections: Wire[], extra: Wire = {}) => ({
  id: null,
  order,
  name,
  durationMinutes: null,
  questionCount: count,
  participation: { mode: "ALL" },
  mode: "FIXED",
  sections,
  ...extra,
});
const wireTemplate = (code: string, fields: Wire, parts: Wire[]): Wire => ({
  active: true,
  scope: "SUBJECT",
  timing: "SHARED",
  buildMode: "STANDARD",
  isDefault: true,
  ...fields,
  code,
  structure: { parts },
  parts: [],
});
const omittedPart = (order: number, name: string, subjectCode: string) =>
  part(order, name, 0, [section(subjectCode, 0, {}, [block("Viết", 1, { questionType: "ESSAY", omitted: true })])]);

const HSCA = { kindCode: "HSCA", maxScore: 10 };
const VSAT = { kindCode: "VSAT", maxScore: 150 };
const hscaSciencePart = (order: number, name: string, count: number) => part(order, name, count, [section("MATH", count)]);
const vsatPart = (order: number, name: string, count: number, subject = "MATH") => part(order, name, count, [section(subject, count)]);

const TEMPLATES: Wire[] = [
  wireTemplate("HSCA_MATH", { ...HSCA, subjectCode: "MATH", durationMinutes: 90 }, [
    hscaSciencePart(1, "Phần 1 · Trắc nghiệm", 25),
    hscaSciencePart(2, "Phần 2 · Dữ liệu tổng hợp", 5),
    hscaSciencePart(3, "Phần 3 · Điền đáp án", 10),
  ]),
  wireTemplate("HSCA_ENGLISH", { ...HSCA, subjectCode: "ENGLISH", durationMinutes: null }, [
    part(1, "Nghe", 35, [section("ENGLISH", 35, { audioRequirement: "REQUIRED" })]),
    part(2, "Đọc", 40, [section("ENGLISH", 40, { audioRequirement: "FORBIDDEN" })]),
  ]),
  wireTemplate("HSCA_LITERATURE", { ...HSCA, subjectCode: "LITERATURE", durationMinutes: null }, [
    part(1, "Đọc hiểu", 20, [section("LITERATURE", 20)]),
    omittedPart(2, "Viết đoạn", "LITERATURE"),
    omittedPart(3, "Viết bài", "LITERATURE"),
  ]),
  wireTemplate("VSAT_MATH", { ...VSAT, subjectCode: "MATH", durationMinutes: 90 }, [
    vsatPart(1, "Phần I · Đúng/Sai", 9),
    vsatPart(2, "Phần II · Một đáp án", 6),
    vsatPart(3, "Phần III · Ghép đôi", 5),
    vsatPart(4, "Phần IV · Trả lời ngắn", 5),
  ]),
  wireTemplate("VSAT_LITERATURE", { ...VSAT, subjectCode: "LITERATURE", durationMinutes: null }, [
    vsatPart(1, "Phần I · Đúng/Sai", 9, "LITERATURE"),
    vsatPart(2, "Phần II · Một đáp án", 6, "LITERATURE"),
    vsatPart(3, "Phần III · Ghép đôi", 5, "LITERATURE"),
    omittedPart(4, "Phần IV · Viết", "LITERATURE"),
  ]),
  wireTemplate("VSAT_ENGLISH", { ...VSAT, subjectCode: "ENGLISH", durationMinutes: 60 }, [
    part(1, "Tiếng Anh · cả bài", 25, [section("ENGLISH", 25)], {
      displaySegments: [{ code: "I", name: "Phần I", fromPosition: 1, toPosition: 25, commandCount: 67, maxPoints: 150 }],
    }),
  ]),
  ...[
    [2, "Phần II · Một đáp án", 6],
    [3, "Phần III · Ghép đôi", 5],
    [4, "Phần IV · Điền khuyết", 5],
  ].map(([order, name, count]) =>
    wireTemplate(`VSAT_ENGLISH_P${order}`, { ...VSAT, scope: "PART", partCode: `P${order}`, subjectCode: "ENGLISH", durationMinutes: null }, [
      part(1, name as string, count as number, [section("ENGLISH", count as number)]),
    ]),
  ),
  wireTemplate("THPTQG_MATH", { kindCode: "THPTQG", subjectCode: "MATH", maxScore: 10, durationMinutes: 90 }, [
    part(1, "Phần I", 12, [section("MATH", 12)]),
    part(2, "Phần II", 4, [section("MATH", 4)]),
  ]),
  // D25: Ngữ văn và Tiếng Anh THPTQG là mẫu môn một phần tính giờ theo phần (mẫu thật V202611181305).
  wireTemplate("THPTQG_LITERATURE", { kindCode: "THPTQG", subjectCode: "LITERATURE", timing: "PER_PART", maxScore: 10, durationMinutes: 120 }, [
    part(1, "Ngữ văn", 7, [section("LITERATURE", 7, {}, [block("Đọc hiểu", 5, { questionType: "QUESTION_SET" })])], { durationMinutes: 120 }),
  ]),
  wireTemplate("THPTQG_ENGLISH", { kindCode: "THPTQG", subjectCode: "ENGLISH", timing: "PER_PART", maxScore: 10, durationMinutes: 50 }, [
    part(1, "Tiếng Anh", 40, [section("ENGLISH", 40, {}, [block("Đọc điền", 6, { questionType: "QUESTION_SET" })])], { durationMinutes: 50 }),
  ]),
];

/** Hồ sơ kỳ thi của BE-16 (chưa có trong danh mục mẫu): H-SCA, V-SAT một đồng hồ chung cho cả môn; THPTQG thêm Theo phần. */
function patchProfiles(reference: ContentReference, locale: string) {
  const base = reference.examKinds.find((kind) => kind.code === "SPT")!;
  const en = locale === "en";
  const profile = { ...base, templateBy: "SUBJECT" as const, timing: "SHARED" as const, maxScore: null, scopes: ["SUBJECT" as const, "PART" as const] };
  reference.examKinds.push(
    { ...profile, code: "HSCA", name: en ? "H-SCA assessment (HSCA)" : "Đánh giá H-SCA (HSCA)" },
    { ...profile, code: "VSAT", name: en ? "V-SAT assessment (VSAT)" : "Đánh giá V-SAT (VSAT)" },
  );
  reference.examKinds.find((kind) => kind.code === "THPTQG")!.scopes = ["SUBJECT", "PART"];
}

let backend: ExamsBackend;

beforeEach(() => {
  window.history.replaceState(null, "", "/exams/new");
  routerMock.push.mockReset();
  referenceMock.patch = patchProfiles;
});

async function renderPage(locale: "vi" | "en" = "vi", templates: Wire[] = TEMPLATES) {
  backend = new ExamsBackend();
  backend.server.on("GET", TEMPLATES_PATH, { status: 200, body: templates });
  backend.server.on("POST", EXAMS_PATH, { status: 201, body: examDetailWire() });
  backend.install();
  const user = userEvent.setup();
  renderExamsUi(<ExamGeneralForm mode="create" />, locale === "en" ? { locale, messages: en } : {});
  await screen.findByRole("form", { name: locale === "en" ? "Create exam" : "Tạo bài thi" });
  return user;
}

const SUBMIT = /^(Tiếp tục: Cấu trúc và ma trận|Continue: Structure and matrix)$/;
const submitButton = () => screen.getAllByRole("button", { name: SUBMIT })[0]!;
const nameInput = () => screen.getByRole("textbox", { name: /Tên bài thi/ });
const sharedDuration = () => screen.getByRole("textbox", { name: /^Thời lượng chung/ });
const countInputs = () => screen.getAllByRole("textbox", { name: /^Số câu của/ });
const scopeLabels = () =>
  within(screen.getByRole("group", { name: /Phạm vi bài thi/ }))
    .getAllByRole("radio")
    .map((radio) => radio.closest("label")?.textContent ?? "");
const partLabels = () =>
  within(screen.getByRole("group", { name: /^Phần thi/ }))
    .getAllByRole("checkbox")
    .map((box) => box.closest("label")?.textContent ?? "");

async function pickKind(user: UserEvent, code: string) {
  await user.click(screen.getByRole("combobox", { name: /^Kỳ thi/ }));
  await user.click(await screen.findByRole("option", { name: new RegExp(`\\(${code}\\)$`) }));
}
async function pickSubject(user: UserEvent, label: string) {
  await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
  await user.click(await screen.findByRole("option", { name: label }));
}
const chooseScope = (user: UserEvent, name: RegExp) => user.click(screen.getByRole("radio", { name }));

describe("bước 1 cho H-SCA, V-SAT: phạm vi và môn", () => {
  it("uniworkos 1763 · H-SCA đặt phạm vi trước môn; Tiếng Anh Theo môn là cả bài, Theo phần chọn một hoặc nhiều phần", async () => {
    const user = await renderPage();
    await pickKind(user, "HSCA");
    expect(scopeLabels()).toEqual([expect.stringMatching(/^Theo phần/), expect.stringMatching(/^Theo môn/)]);
    const scopeGroup = screen.getByRole("group", { name: /Phạm vi bài thi/ });
    const subject = screen.getByRole("combobox", { name: /^Môn/ });
    expect(scopeGroup.compareDocumentPosition(subject) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    await chooseScope(user, /^Theo môn/);
    await pickSubject(user, "Tiếng Anh");
    await waitFor(() => expect(countInputs()).toHaveLength(2));
    expect(screen.queryByRole("group", { name: /^Phần thi/ })).toBeNull();

    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(partLabels().map((label) => label.replace(/\d.*$/, ""))).toEqual(["Nghe", "Đọc"]));
    expect(partLabels()[0]).toContain("35 câu · chỉ lấy câu có audio");
    expect(partLabels()[1]).toContain("40 câu · chỉ lấy câu không có audio");
    await waitFor(() => expect(countInputs()).toHaveLength(1));
    expect(screen.getByRole("textbox", { name: "Số câu của Nghe" })).toHaveValue("35");

    await user.click(screen.getByRole("checkbox", { name: /^Đọc/ }));
    await waitFor(() => expect(countInputs()).toHaveLength(2));
    await user.click(screen.getByRole("checkbox", { name: /^Nghe/ }));
    await waitFor(() => expect(countInputs()).toHaveLength(1));
    expect(screen.getByRole("textbox", { name: "Số câu của Đọc" })).toHaveValue("40");
  }, 30_000);

  it("uniworkos 1763 · H-SCA Tiếng Anh cả hai phần gửi partCodes theo thứ tự cấu trúc", async () => {
    const user = await renderPage();
    await pickKind(user, "HSCA");
    await chooseScope(user, /^Theo phần/);
    await pickSubject(user, "Tiếng Anh");
    await user.click(await screen.findByRole("checkbox", { name: /^Đọc/ }));
    await waitFor(() => expect(countInputs()).toHaveLength(2));
    await user.type(nameInput(), "H-SCA Anh hai phần");
    if (sharedDuration().getAttribute("value") === "") await user.type(sharedDuration(), "90");
    await user.click(submitButton());
    await waitFor(() => expect(routerMock.push).toHaveBeenCalled());
    expect(backend.calls("POST", EXAMS_PATH)[0]!.body).toMatchObject({ kind: "HSCA", scope: "PART", partCodes: ["P1", "P2"], subjectCode: "ENGLISH" });
  }, 30_000);

  it("dòng 1 · tiếng Anh: thẻ phần và tên dòng không có chữ tiếng Việt", async () => {
    const user = await renderPage("en");
    await user.click(screen.getByRole("combobox", { name: /^Exam type/ }));
    await user.click(await screen.findByRole("option", { name: /\(HSCA\)$/ }));
    await user.click(screen.getByRole("radio", { name: /^By part/ }));
    await user.click(screen.getByRole("combobox", { name: /^Subject/ }));
    await user.click(await screen.findByRole("option", { name: "English" }));
    const group = await screen.findByRole("group", { name: /^Part/ });
    const cards = within(group).getAllByRole("checkbox").map((box) => box.closest("label")?.textContent ?? "");
    expect(cards.map((card) => card.replace(/\d.*$/, ""))).toEqual(["Listening", "Reading"]);
    await user.click(within(group).getByRole("checkbox", { name: /^Reading/ }));
    const table = screen.getByRole("region", { name: "Exam structure overview table" });
    expect(await within(table).findByRole("textbox", { name: "Questions of Reading" })).toBeInTheDocument();
    expect(within(table).getByRole("textbox", { name: "Questions of Listening" })).toBeInTheDocument();
    const text = [group.textContent, table.textContent].join(" ");
    expect(text).not.toMatch(/Nghe|Đọc|câu/);
  }, 30_000);

  it("kỳ thi hiện tên H-SCA, V-SAT, không hiện mã thô; phạm vi cả môn gọi là Cả môn", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    expect(screen.getAllByText(/V-SAT/).length).toBeGreaterThan(0);
    expect(screen.queryByText("VSAT")).toBeNull();
    expect(scopeLabels()).toEqual([
      expect.stringMatching(/^Cả môn/),
      expect.stringMatching(/^Theo phần/),
    ]);
    expect(screen.queryByText("FULL")).toBeNull();
  }, 20_000);

  it("dòng 5 · V-SAT Tiếng Anh theo phần: chỉ có Phần II, III, IV (mẫu Theo phần riêng)", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    await pickSubject(user, "Tiếng Anh");
    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(partLabels()).toEqual(["Phần II · Một đáp án", "Phần III · Ghép đôi", "Phần IV · Điền khuyết"]));
    expect(screen.getByText(/chỉ luyện riêng được các phần trong danh sách/)).toBeInTheDocument();
    expect(countInputs()).toHaveLength(1);
    expect(screen.getByRole("textbox", { name: "Số câu của Phần II · Một đáp án" })).toHaveValue("6");
  }, 30_000);

  it("dòng 10 · Ngữ văn theo phần vẫn cho chọn mọi phần kể cả phần viết đã lược ở mẫu (H-SCA và V-SAT)", async () => {
    const user = await renderPage();
    await pickKind(user, "HSCA");
    await pickSubject(user, "Ngữ văn");
    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(partLabels()).toEqual(["Đọc hiểu", "Viết đoạn", "Viết bài"]));
    expect(screen.queryByText("Phần viết chưa có trong V1 nên không chọn được.")).toBeNull();

    await pickKind(user, "VSAT");
    await pickSubject(user, "Ngữ văn");
    await waitFor(() => expect(partLabels()).toEqual(["Phần I · Đúng/Sai", "Phần II · Một đáp án", "Phần III · Ghép đôi", "Phần IV · Viết"]));
  }, 30_000);
});

describe("bước 1 cho H-SCA, V-SAT: thời lượng theo mẫu và phạm vi", () => {
  it("dòng 3 · V-SAT Toán cả môn: thời lượng 90 phút điền sẵn", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    await pickSubject(user, "Toán");
    await waitFor(() => expect(sharedDuration()).toHaveValue("90"));
  }, 20_000);

  it("dòng 2 · V-SAT Ngữ văn cả môn: mẫu để trống thời lượng nên bắt buộc nhập, bỏ trống không tạo được", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    await pickSubject(user, "Ngữ văn");
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await user.type(nameInput(), "V-SAT Ngữ văn");
    await user.click(submitButton());
    await waitFor(() => expect(sharedDuration()).toBeInvalid());
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);

    await user.type(sharedDuration(), "120");
    await user.click(submitButton());
    await waitFor(() => expect(routerMock.push).toHaveBeenCalled());
    expect(backend.calls("POST", EXAMS_PATH)[0]!.body).toMatchObject({ kind: "VSAT", scope: "SUBJECT", subjectCode: "LITERATURE", durationMinutes: 120 });
  }, 30_000);

  it("dòng 4 · H-SCA Toán theo phần: bắt buộc nhập thời lượng riêng, không lấy 90 phút của cả môn", async () => {
    const user = await renderPage();
    await pickKind(user, "HSCA");
    await pickSubject(user, "Toán");
    await waitFor(() => expect(sharedDuration()).toHaveValue("90"));
    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await user.type(nameInput(), "H-SCA Toán Phần 2");
    await user.click(submitButton());
    const message = "Chưa nhập thời lượng. Bài theo phần phải có thời lượng riêng.";
    await screen.findByText(message, { selector: "p" });
    expect(sharedDuration()).toHaveAccessibleDescription(message);
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);
  }, 30_000);

  it("dòng 4 · V-SAT Tiếng Anh Phần IV: mẫu Theo phần riêng để trống thời lượng nên bắt buộc nhập", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    await pickSubject(user, "Tiếng Anh");
    await waitFor(() => expect(sharedDuration()).toHaveValue("60"));
    await chooseScope(user, /^Theo phần/);
    await user.click(await screen.findByRole("checkbox", { name: /Phần IV/ }));
    await user.click(screen.getByRole("checkbox", { name: /^Phần II ·/ }));
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await user.type(nameInput(), "V-SAT Anh IV");
    await user.click(submitButton());
    await waitFor(() => expect(sharedDuration()).toBeInvalid());
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);
    await user.type(sharedDuration(), "15");
    await user.click(submitButton());
    await waitFor(() => expect(routerMock.push).toHaveBeenCalled());
    expect(backend.calls("POST", EXAMS_PATH)[0]!.body).toMatchObject({ kind: "VSAT", scope: "PART", partCodes: ["P4"], subjectCode: "ENGLISH", durationMinutes: 15 });
  }, 30_000);

  it("dòng 6 · THPTQG theo phần: thời lượng chung không lấy từ mẫu môn, người tạo nhập (không đổi)", async () => {
    const user = await renderPage();
    await pickKind(user, "THPTQG");
    await waitFor(() => expect(sharedDuration()).toHaveValue("90"));
    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await user.type(nameInput(), "THPTQG Toán Phần I");
    await user.click(submitButton());
    const message = "Chưa nhập thời lượng. Bài theo phần phải có thời lượng riêng.";
    await screen.findByText(message, { selector: "p" });
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);
  }, 30_000);
  it("dòng 6 (D25) · THPTQG Ngữ văn, Tiếng Anh theo phần: mẫu môn một phần PER_PART giữ thời lượng, ô nhập được", async () => {
    const user = await renderPage();
    await pickKind(user, "THPTQG");
    await pickSubject(user, "Ngữ văn");
    await chooseScope(user, /^Theo phần/);
    // Một phần duy nhất nên chọn sẵn; mẫu PER_PART mang sẵn thời lượng riêng của phần.
    const litDuration = await screen.findByRole("textbox", { name: "Thời lượng của Ngữ văn" });
    await waitFor(() => expect(litDuration).toHaveValue("120"));
    expect(litDuration).not.toHaveAttribute("readonly");
    expect(litDuration).toBeEnabled();
    await user.clear(litDuration);
    await user.type(litDuration, "130");
    await waitFor(() => expect(litDuration).toHaveValue("130"));

    // Đổi môn sau khi sửa ô nạp lại mẫu mới ngay lập tức, không hiện dải xác nhận (UNI-3060 / 1769).
    await pickSubject(user, "Tiếng Anh");
    expect(screen.queryByText(/^Đổi sang/)).toBeNull();
    const engDuration = await screen.findByRole("textbox", { name: "Thời lượng của Tiếng Anh" });
    await waitFor(() => expect(engDuration).toHaveValue("50"));
    expect(engDuration).toBeEnabled();
  }, 30_000);

  it("gợi ý thời lượng theo nguồn giá trị (G2c, F-2) và câu lỗi của bài cả môn mẫu để trống (F-1)", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    // Toán: mẫu điền sẵn 90 phút.
    await waitFor(() => expect(sharedDuration()).toHaveValue("90"));
    expect(screen.getByText("Điền sẵn theo mẫu, sửa được.")).toBeInTheDocument();

    // Ngữ văn: mẫu để trống thời lượng; bài cả môn bắt buộc nhập, báo đúng câu của bản vẽ.
    await pickSubject(user, "Ngữ văn");
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await screen.findByText("Mẫu của môn này để trống thời lượng.");
    await user.type(nameInput(), "V-SAT Văn");
    await user.click(submitButton());
    await screen.findByText("Chưa nhập thời lượng. Môn này không có thời lượng mặc định.", { selector: "p" });
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);

    // THPTQG Toán theo phần: mẫu môn một đồng hồ chung, phần cắt không lấy thời lượng của cả môn (D24).
    await pickKind(user, "THPTQG");
    await pickSubject(user, "Toán");
    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await screen.findByText("Bài theo phần không lấy thời lượng của cả môn.");
  }, 30_000);

  it("F-1 chỉ khi ô còn trống: V-SAT Ngữ văn cả môn gõ chữ thì báo câu số phút nguyên dương chung", async () => {
    const user = await renderPage();
    await pickKind(user, "VSAT");
    await pickSubject(user, "Ngữ văn");
    await waitFor(() => expect(sharedDuration()).toHaveValue(""));
    await user.type(nameInput(), "V-SAT Văn chữ");
    await user.type(sharedDuration(), "abc");
    await user.click(submitButton());
    const message = "Thời lượng chung phải là số phút nguyên dương.";
    await screen.findByText(message, { selector: "p" });
    expect(sharedDuration()).toHaveAccessibleDescription(message);
    expect(screen.queryByText("Chưa nhập thời lượng. Môn này không có thời lượng mặc định.")).toBeNull();
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);
  }, 30_000);

  it("gợi ý \"Bài theo phần không lấy thời lượng của cả môn\" không hiện khi không có mẫu khớp", async () => {
    const user = await renderPage("vi", []);
    await pickKind(user, "VSAT");
    await pickSubject(user, "Toán");
    await chooseScope(user, /^Theo phần/);
    await screen.findByText(/Không có mẫu mặc định cho lựa chọn này/);
    expect(screen.queryByText("Bài theo phần không lấy thời lượng của cả môn.")).toBeNull();
  }, 30_000);

  it("F-1/F-2 tiếng Anh: gợi ý và câu lỗi thời lượng có bản dịch", async () => {
    const user = await renderPage("en");
    await user.click(screen.getByRole("combobox", { name: /^Exam type/ }));
    await user.click(await screen.findByRole("option", { name: /\(VSAT\)$/ }));
    await screen.findByText("Prefilled from the template; you can edit it.");
    await user.click(screen.getByRole("combobox", { name: /^Subject/ }));
    await user.click(await screen.findByRole("option", { name: "Literature" }));
    await screen.findByText("This subject's template leaves the duration empty.");
    await user.type(screen.getByRole("textbox", { name: /Exam name/ }), "V-SAT Lit");
    await user.click(submitButton());
    await screen.findByText("Duration missing. This subject has no default duration.", { selector: "p" });
    expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(0);
  }, 30_000);

});

describe("bước 1 cho H-SCA, V-SAT: không còn khóa dòng theo mẫu (UNI-1769)", () => {
  it("dòng 11 · bài cả môn: ô số câu vẫn sửa được, không có chip khóa", async () => {
    const user = await renderPage();
    await pickKind(user, "HSCA");
    await pickSubject(user, "Toán");
    await waitFor(() => expect(countInputs()).toHaveLength(3));
    for (const input of countInputs()) expect(input).not.toHaveAttribute("readonly");
    expect(screen.queryByText("Mẫu đã khóa số câu")).toBeNull();

    await chooseScope(user, /^Theo phần/);
    await waitFor(() => expect(countInputs()).toHaveLength(1));
    expect(countInputs()[0]).not.toHaveAttribute("readonly");
    expect(screen.queryByText("Mẫu đã khóa số câu")).toBeNull();
  }, 30_000);

  it("mẫu không khóa dòng (H-SCA Ngữ văn, bài ôn): số câu nhập được", async () => {
    const user = await renderPage();
    await pickKind(user, "HSCA");
    await pickSubject(user, "Ngữ văn");
    const [first] = await screen.findAllByRole("textbox", { name: /^Số câu của/ });
    expect(first).not.toHaveAttribute("readonly");
    expect(screen.queryByText("Mẫu đã khóa số câu")).toBeNull();
  }, 20_000);
});

describe("bước 1 khi mẫu cấu trúc về sau lựa chọn của người tạo (UNI-2995)", () => {
  const BCA_FULL = wireTemplate("BCA_FULL", { kindCode: "BCA", scope: "FULL", durationMinutes: 150, maxScore: 100 }, [
    part(1, "Phần 1 · Toán", 30, [section("MATH", 30)]),
    part(2, "Phần 2 · Ngữ văn", 20, [section("LITERATURE", 20)]),
  ]);

  const HSA_PART_MATH = wireTemplate(
    "HSA_PART_MATH",
    { kindCode: "HSA", scope: "PART", partCode: "TOAN", timing: "PER_PART", maxScore: 50, durationMinutes: 75 },
    [part(1, "Tư duy định lượng", 50, [section("MATH", 50)])],
  );

  async function renderWithTemplatesHeld() {
    backend = new ExamsBackend();
    backend.server.on("GET", TEMPLATES_PATH, { status: 200, body: [...TEMPLATES, BCA_FULL, HSA_PART_MATH] });
    backend.server.hold("GET", TEMPLATES_PATH);
    backend.install();
    const user = userEvent.setup();
    renderExamsUi(<ExamGeneralForm mode="create" />);
    await screen.findByRole("form", { name: "Tạo bài thi" });
    return user;
  }
  const subjectSelect = () => screen.getByRole("combobox", { name: /^Môn/ });

  it("chọn kỳ thi lúc mẫu còn tải: mẫu về thì bảng tổng quan và thời lượng nạp theo mẫu, không hỏi đổi lựa chọn", async () => {
    const user = await renderWithTemplatesHeld();
    await pickKind(user, "BCA");
    backend.server.release("GET", TEMPLATES_PATH);
    expect(await screen.findByRole("textbox", { name: "Số câu của Phần 1 · Toán" })).toHaveValue("30");
    expect(sharedDuration()).toHaveValue("150");
    expect(screen.queryByText(/^Đổi sang/)).toBeNull();
  }, 20_000);

  it("ô Môn chờ mẫu về rồi mới chào các môn có mẫu, không chào cả danh mục", async () => {
    const user = await renderWithTemplatesHeld();
    await pickKind(user, "VSAT");
    expect(subjectSelect()).toBeDisabled();
    backend.server.release("GET", TEMPLATES_PATH);
    await waitFor(() => expect(subjectSelect()).toBeEnabled());
    await user.click(subjectSelect());
    const options = await screen.findAllByRole("option");
    expect(options.map((option) => option.textContent)).toEqual(["Toán", "Ngữ văn", "Tiếng Anh"]);
  }, 20_000);

  it("lúc mẫu còn tải không báo nhầm số môn có mẫu hay môn chưa có mẫu", async () => {
    const user = await renderWithTemplatesHeld();
    await pickKind(user, "VSAT");
    expect(screen.queryByText(/môn có mẫu cấu trúc/)).toBeNull();
    expect(screen.queryByText(/chưa có mẫu cấu trúc/)).toBeNull();
    backend.server.release("GET", TEMPLATES_PATH);
    expect(await screen.findByText(/^3 môn có mẫu cấu trúc/)).toBeInTheDocument();
  }, 20_000);

  it("HSA Theo phần lúc mẫu còn tải: chưa chào phần dự phòng, mẫu về thì chỉ có phần của mẫu", async () => {
    const user = await renderWithTemplatesHeld();
    await pickKind(user, "HSA");
    await chooseScope(user, /^Theo phần/);
    expect(screen.queryByRole("group", { name: /^Phần thi/ })).toBeNull();
    backend.server.release("GET", TEMPLATES_PATH);
    await waitFor(() => expect(partLabels()).toHaveLength(1));
    expect(screen.getByRole("textbox", { name: "Số câu của Tư duy định lượng" })).toHaveValue("50");
  }, 20_000);

  it("mẫu lỗi, người tạo đã sửa thời lượng, thử lại thì mẫu về: nạp lại ngay theo mẫu mới và không hiện dải xác nhận", async () => {
    backend = new ExamsBackend();
    backend.server.on("GET", TEMPLATES_PATH, { status: 500, body: { code: "BOOM" } }, { status: 200, body: [...TEMPLATES, BCA_FULL] });
    backend.install();
    const user = userEvent.setup();
    renderExamsUi(<ExamGeneralForm mode="create" />);
    await screen.findByRole("form", { name: "Tạo bài thi" });
    await pickKind(user, "BCA");
    const alert = await screen.findByRole("alert");
    await user.type(sharedDuration(), "95");
    await user.click(within(alert).getByRole("button", { name: "Thử lại" }));
    expect(await screen.findByRole("textbox", { name: "Số câu của Phần 1 · Toán" })).toHaveValue("30");
    expect(sharedDuration()).toHaveValue("150");
    expect(screen.queryByText(/^Đổi sang/)).toBeNull();
  }, 20_000);

  it("mẫu lỗi, người tạo đã sửa số câu, thử lại thì mẫu về: giữ nguyên số câu đã sửa (UNI-3060 / 1769)", async () => {
    backend = new ExamsBackend();
    backend.server.on("GET", TEMPLATES_PATH, { status: 500, body: { code: "BOOM" } }, { status: 200, body: [...TEMPLATES, BCA_FULL] });
    backend.install();
    const user = userEvent.setup();
    renderExamsUi(<ExamGeneralForm mode="create" />);
    await screen.findByRole("form", { name: "Tạo bài thi" });
    await pickKind(user, "BCA");
    const alert = await screen.findByRole("alert");
    const [countInput] = await screen.findAllByRole("textbox", { name: /^Số câu của/ });
    await user.clear(countInput!);
    await user.type(countInput!, "42");
    expect(countInput).toHaveValue("42");

    await user.click(within(alert).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(screen.queryByRole("alert")).toBeNull());
    // Số câu người tạo đã nhập được giữ nguyên, không bị reloadForTemplates ghi đè bằng mẫu BCA_FULL (30 / 20).
    expect(countInput).toHaveValue("42");
    expect(screen.queryByRole("textbox", { name: "Số câu của Phần 1 · Toán" })).toBeNull();
  }, 20_000);
});
