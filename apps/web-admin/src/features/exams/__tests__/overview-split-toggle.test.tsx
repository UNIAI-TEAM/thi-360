import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import { ExamEditorLayout } from "../components/exam-editor-layout";
import { ExamGeneralForm } from "../components/exam-general-form";
import type { ExamDetail, ExamTemplate } from "../types";
import { FIXTURE_TEMPLATES } from "./exam-fixture";
import { ExamsBackend, toWireTemplate } from "./fake-exams-backend";
import { renderExamsUi } from "./render-exams-ui";

const referenceMock = vi.hoisted(() => ({
  patch: null as ((reference: ContentReference) => void) | null,
}));
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => {
    const reference = await getContentReferenceFixture(locale);
    referenceMock.patch?.(reference);
    return reference;
  };
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

const EXAMS_PATH = "/api/v1/admin/exams";
const SUBMIT = "Tiếp tục: Cấu trúc và ma trận";

const SPT_REVIEW_WIRE = {
  ...toWireTemplate({
    ...FIXTURE_TEMPLATES[0]!,
    code: "SPT_REVIEW",
    kind: "SPT",
    scope: "SUBJECT",
    partCode: null,
    subjectCode: null,
    name: "SPT REVIEW",
    timing: "SHARED",
    durationMinutes: null,
    maxScore: null,
    parts: [],
  }),
  buildMode: "REVIEW" as const,
};

function tsaFullTemplate(): ExamTemplate {
  const base = FIXTURE_TEMPLATES.find((item) => item.code === "HSA_FULL")!;
  return {
    ...structuredClone(base),
    code: "TSA_FULL_2026",
    kind: "TSA",
    scope: "FULL",
    timing: "PER_PART",
    durationMinutes: 150,
    maxScore: 100,
    parts: [
      {
        ...structuredClone(base.parts[0]!),
        name: "Tư duy Toán học",
        mode: "FIXED",
        questionCount: 40,
        durationMinutes: 60,
        points: 40,
        subjectCode: "MATH",
        options: [],
      },
      {
        ...structuredClone(base.parts[1]!),
        name: "Tư duy Đọc hiểu",
        mode: "FIXED",
        questionCount: 20,
        durationMinutes: 30,
        points: 20,
        subjectCode: "LITERATURE",
        options: [],
      },
      {
        ...structuredClone(base.parts[0]!),
        name: "Tư duy Khoa học",
        mode: "FIXED",
        questionCount: 40,
        durationMinutes: 60,
        points: 40,
        subjectCode: "PHYSICS",
        options: [],
      },
    ],
  };
}

async function pickKind(user: UserEvent, code: string) {
  await user.click(screen.getByRole("combobox", { name: /^Kỳ thi/ }));
  await user.click(await screen.findByRole("option", { name: new RegExp(`\\(${code}\\)$`) }));
}

let backend: ExamsBackend;

beforeEach(() => {
  window.history.replaceState(null, "", "/exams/new");
  routerMock.push.mockReset();
  referenceMock.patch = (reference) => {
    if (!reference.examKinds.some((k) => k.code === "TSA")) {
      reference.examKinds.push({
        code: "TSA",
        name: "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)",
        scopes: ["FULL", "PART", "SUBJECT"],
        templateBy: "KIND",
        timing: "PER_PART",
        maxScore: 100,
        referenceMax: null,
        practiceScoring: "RAW",
        scoringDefaults: reference.examKinds[0]!.scoringDefaults,
      });
    }
    if (!reference.examKinds.some((k) => k.code === "HSCA")) {
      reference.examKinds.push({
        code: "HSCA",
        name: "Đánh giá năng lực chuyên biệt ĐHSP TP.HCM (HSCA)",
        scopes: ["PART", "SUBJECT"],
        templateBy: "SUBJECT",
        timing: "SHARED",
        maxScore: null,
        referenceMax: null,
        practiceScoring: "RAW",
        scoringDefaults: reference.examKinds[0]!.scoringDefaults,
      });
    }
    if (!reference.subjects.some((s) => s.code === "ANH")) {
      reference.subjects.push({ code: "ANH", name: "Tiếng Anh (ANH)" });
    }
    if (!reference.subjects.some((s) => s.code === "TOAN")) {
      reference.subjects.push({ code: "TOAN", name: "Toán học (TOAN)" });
    }
    if (!reference.subjects.some((s) => s.code === "LY")) {
      reference.subjects.push({ code: "LY", name: "Vật lí (LY)" });
    }
  };
  const basePart = FIXTURE_TEMPLATES.find((item) => item.code === "SPT_MATH_2025")!.parts[0]!;
  const hscaToan: ExamTemplate = {
    code: "HSCA_SUBJECT_TOAN",
    kind: "HSCA",
    scope: "SUBJECT",
    partCode: null,
    subjectCode: "TOAN",
    name: "H-SCA – Toán",
    structureYear: 2026,
    matrixYear: 2026,
    timing: "SHARED",
    durationMinutes: 90,
    maxScore: 10,
    buildMode: "STANDARD",
    isDefault: true,
    parts: [
      { ...structuredClone(basePart), order: 1, name: "Phần 1 · Trắc nghiệm", durationMinutes: null, subjectCode: "TOAN" },
      { ...structuredClone(basePart), order: 2, name: "Phần 2 · Điền đáp án", durationMinutes: null, subjectCode: "TOAN" },
    ],
  };
  const hscaLy: ExamTemplate = {
    ...structuredClone(hscaToan),
    code: "HSCA_SUBJECT_LY",
    subjectCode: "LY",
    name: "H-SCA – Vật lí",
    durationMinutes: 60,
    parts: hscaToan.parts.map((p) => ({ ...structuredClone(p), subjectCode: "LY" })),
  };
  const hscaAnh: ExamTemplate = {
    code: "HSCA_SUBJECT_ANH",
    kind: "HSCA",
    scope: "SUBJECT",
    partCode: null,
    subjectCode: "ANH",
    name: "H-SCA – Tiếng Anh",
    structureYear: 2026,
    matrixYear: 2026,
    timing: "SHARED",
    durationMinutes: 60,
    maxScore: 75,
    buildMode: "STANDARD",
    isDefault: true,
    parts: [
      { ...structuredClone(basePart), order: 1, name: "Nghe", durationMinutes: null, subjectCode: "ANH" },
      { ...structuredClone(basePart), order: 2, name: "Đọc", durationMinutes: null, subjectCode: "ANH" },
    ],
  };
  const sptToanMulti: ExamTemplate = {
    code: "SPT_TOAN_MULTI",
    kind: "SPT",
    scope: "SUBJECT",
    partCode: null,
    subjectCode: "TOAN",
    name: "SPT – Toán 2 phần",
    structureYear: 2025,
    matrixYear: 2025,
    timing: "PER_PART",
    durationMinutes: null,
    maxScore: 7,
    buildMode: "STANDARD",
    isDefault: true,
    parts: [
      { ...structuredClone(basePart), order: 1, name: "Phần I · Trắc nghiệm", durationMinutes: null, subjectCode: "TOAN" },
      { ...structuredClone(basePart), order: 2, name: "Phần II · Đúng/Sai", durationMinutes: null, subjectCode: "TOAN" },
    ],
  };
  const sptLyMulti: ExamTemplate = {
    ...structuredClone(sptToanMulti),
    code: "SPT_LY_MULTI",
    subjectCode: "LY",
    name: "SPT – Vật lí 2 phần",
    parts: sptToanMulti.parts.map((p) => ({ ...structuredClone(p), subjectCode: "LY" })),
  };
  const sptAnhMulti: ExamTemplate = {
    code: "SPT_ANH_MULTI",
    kind: "SPT",
    scope: "SUBJECT",
    partCode: null,
    subjectCode: "ANH",
    name: "SPT – Tiếng Anh 2 phần",
    structureYear: 2025,
    matrixYear: 2025,
    timing: "PER_PART",
    durationMinutes: null,
    maxScore: 8,
    buildMode: "STANDARD",
    isDefault: true,
    parts: [
      { ...structuredClone(basePart), order: 1, name: "Phần I · Use of English", durationMinutes: null, subjectCode: "ANH" },
      { ...structuredClone(basePart), order: 2, name: "Phần II · Reading", durationMinutes: null, subjectCode: "ANH" },
    ],
  };
  const sptInfoChoice: ExamTemplate = {
    code: "SPT_INFORMATICS_CHOICE",
    kind: "SPT",
    scope: "SUBJECT",
    partCode: null,
    subjectCode: "INFORMATICS",
    name: "SPT – Tin học",
    structureYear: 2026,
    matrixYear: 2026,
    timing: "PER_PART",
    durationMinutes: null,
    maxScore: 7,
    buildMode: "STANDARD",
    isDefault: true,
    parts: [
      { ...structuredClone(basePart), order: 1, name: "Phần I · Trắc nghiệm", durationMinutes: null, subjectCode: "INFORMATICS" },
      {
        ...structuredClone(basePart),
        order: 2,
        name: "Phần II · Đúng/Sai",
        mode: "CHOICE",
        durationMinutes: null,
        subjectCode: "INFORMATICS",
        options: [
          { kind: "BRANCH", code: "CS", name: "KHMT" },
          { kind: "BRANCH", code: "ICT", name: "Tin học ứng dụng" },
        ],
      },
    ],
  };
  backend = new ExamsBackend();
  backend.withWireTemplates([
    toWireTemplate(tsaFullTemplate()),
    toWireTemplate(hscaToan),
    toWireTemplate(hscaLy),
    toWireTemplate(hscaAnh),
    toWireTemplate(sptToanMulti),
    toWireTemplate(sptLyMulti),
    toWireTemplate(sptAnhMulti),
    toWireTemplate(sptInfoChoice),
  ]);
  backend.install();
});

async function renderCreate() {
  const user = userEvent.setup();
  renderExamsUi(
    <ExamEditorLayout>
      <ExamGeneralForm mode="create" />
    </ExamEditorLayout>,
  );
  await screen.findByRole("form", { name: "Tạo bài thi" });
  await waitFor(() => expect(screen.getByRole("textbox", { name: /Mã bài thi/ })).not.toHaveValue(""));
  return user;
}

describe("UNI-3146: mục 3 Cấu trúc tổng quan — bỏ dòng phụ và công tắc Chia đề thành nhiều phần", () => {
  it("không hiện dòng phụ chung ở bước 1; HSA FULL, QDA FULL & BCA FULL khóa bật công tắc kèm lý do", async () => {
    const user = await renderCreate();
    expect(screen.queryByText(/Số lấy từ mẫu mặc định/)).toBeNull();
    expect(screen.queryByText(/Số lấy từ cấu trúc đã lưu/)).toBeNull();

    const hsaSwitch = await screen.findByTestId("overview-split-parts-switch");
    expect(hsaSwitch).toHaveAttribute("aria-checked", "true");
    expect(hsaSwitch).toBeDisabled();
    expect(screen.getByText(/phần tự chọn mở sau khi hoàn thành phần trước/)).toBeInTheDocument();

    await pickKind(user, "QDA");
    const qdaSwitch = await screen.findByTestId("overview-split-parts-switch");
    expect(qdaSwitch).toHaveAttribute("aria-checked", "true");
    expect(qdaSwitch).toBeDisabled();

    await pickKind(user, "BCA");
    const bcaSwitch = await screen.findByTestId("overview-split-parts-switch");
    expect(bcaSwitch).toHaveAttribute("aria-checked", "true");
    expect(bcaSwitch).toBeDisabled();
  }, 20_000);

  it("ẩn công tắc khi bài chỉ có 1 phần hoặc là bài ôn (vẫn giữ ghi chú bài ôn)", async () => {
    backend.withWireTemplates([SPT_REVIEW_WIRE]);
    const user = await renderCreate();
    await pickKind(user, "SPT");
    expect(screen.queryByTestId("overview-split-parts-switch")).toBeNull();

    await user.click(screen.getByRole("radio", { name: /Tự thiết lập bài ôn/ }));
    expect(screen.queryByTestId("overview-split-parts-switch")).toBeNull();
    expect(screen.getByText(/Bài ôn không khai cấu trúc ở bước này/i)).toBeInTheDocument();
  }, 20_000);

  it("TSA FULL: mặc định bật (60/30/60), tắt gộp 150 phút + ẩn cột thời lượng, bật lại khôi phục 60/30/60", async () => {
    const user = await renderCreate();
    await pickKind(user, "TSA");

    const toggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(toggle).not.toBeDisabled();
    expect(screen.getAllByRole("textbox", { name: /^Thời lượng của/ }).map((el) => (el as HTMLInputElement).value)).toEqual([
      "60",
      "30",
      "60",
    ]);

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(screen.queryAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(0);
    const sharedInput = screen.getByRole("textbox", { name: /^Thời lượng chung/ });
    expect(sharedInput).toHaveValue("150");

    // Bật lại -> khôi phục đúng thời lượng từng phần trước khi tắt
    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(screen.getAllByRole("textbox", { name: /^Thời lượng của/ }).map((el) => (el as HTMLInputElement).value)).toEqual([
      "60",
      "30",
      "60",
    ]);

    // Tắt lại và bấm tạo -> gửi timing SHARED, navigationMode FREE, durationMinutes 150
    await user.click(toggle);
    await user.type(screen.getByRole("textbox", { name: /Tên bài thi/ }), "TSA gộp một bài");
    await user.click(screen.getAllByRole("button", { name: SUBMIT })[0]!);
    await waitFor(() => expect(routerMock.push).toHaveBeenCalled());
    expect(backend.calls("POST", EXAMS_PATH)[0]!.body).toMatchObject({
      kind: "TSA",
      scope: "FULL",
      timing: "SHARED",
      navigationMode: "FREE",
      durationMinutes: 150,
    });
  }, 20_000);

  it("THPTQG nhiều phần: mặc định tắt (FREE + SHARED), bật lên chuyển sang SEQUENTIAL + PER_PART", async () => {
    const user = await renderCreate();
    await pickKind(user, "THPTQG");
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tin học/ }));

    const toggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(toggle).not.toBeDisabled();
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("50");

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(screen.queryByRole("textbox", { name: /^Thời lượng chung/ })).toBeNull();
    expect(screen.getAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(2);
  }, 20_000);

  it("V-ACT FULL: mặc định bật (SEQUENTIAL + SHARED 150 phút), tắt/bật lại vẫn giữ đồng hồ chung 150 phút", async () => {
    const user = await renderCreate();
    await pickKind(user, "V-ACT");

    const toggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(toggle).not.toBeDisabled();
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("150");
    expect(screen.queryAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(0);

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("150");

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("150");
    expect(screen.queryAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(0);
  }, 20_000);

  it("chế độ sửa: không hiện dòng phụ chung; tắt công tắc TSA FULL gửi PATCH timing SHARED + FREE + 150 phút", async () => {
    const examId = "ex-tsa-toggle-edit";
    const base = backend.app("ex-hsa-f-001");
    const tsaExam: ExamDetail = {
      ...base,
      id: examId,
      code: "TSA-TOG-001",
      name: "TSA sửa công tắc",
      kind: "TSA",
      scope: "FULL",
      timing: "PER_PART",
      navigationMode: "SEQUENTIAL",
      templateCode: "TSA_FULL_2026",
      parts: base.parts.map((part, index) => ({
        ...part,
        id: `tsa-p-${index + 1}`,
        name: ["Tư duy Toán học", "Tư duy Đọc hiểu", "Tư duy Khoa học"][index]!,
        mode: "FIXED",
        participation: { mode: "ALL", choose: null },
        options: [],
        durationMinutes: [60, 30, 60][index]!,
        questionCount: [40, 20, 40][index]!,
        questionCountOnPaper: [40, 20, 40][index]!,
        questionCountRequired: [40, 20, 40][index]!,
      })),
    };
    backend.seedExam(tsaExam);

    const user = userEvent.setup();
    renderExamsUi(
      <ExamEditorLayout>
        <ExamGeneralForm mode="edit" exam={tsaExam} />
      </ExamEditorLayout>,
    );

    expect(screen.queryByText(/Số lấy từ cấu trúc đã lưu/)).toBeNull();
    const toggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(toggle).not.toBeDisabled();

    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("150");

    await user.click(screen.getAllByRole("button", { name: SUBMIT })[0]!);
    await waitFor(() => expect(backend.calls("PATCH", `${EXAMS_PATH}/${examId}`)).toHaveLength(1));
    expect(backend.calls("PATCH", `${EXAMS_PATH}/${examId}`)[0]!.body).toMatchObject({
      timing: "SHARED",
      navigationMode: "FREE",
      durationMinutes: 150,
    });
  }, 20_000);

  it("UNI-3246: H-SCA môn thường mặc định tắt (FREE + SHARED); Tiếng Anh (ANH) mặc định bật (SEQUENTIAL + SHARED) và tắt/bật lại vẫn giữ SHARED", async () => {
    const user = await renderCreate();
    await pickKind(user, "HSCA");
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Toán học \(TOAN\)/ }));

    const toanToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toanToggle).toHaveAttribute("aria-checked", "false");
    expect(toanToggle).not.toBeDisabled();
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("90");

    // Chuyển sang Tiếng Anh (ANH) -> công tắc mặc định bật (SEQUENTIAL) + giữ SHARED 60 phút
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tiếng Anh \(ANH\)/ }));
    const anhToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(anhToggle).toHaveAttribute("aria-checked", "true");
    expect(anhToggle).not.toBeDisabled();
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("60");

    // Tắt rồi bật lại trên H-SCA ANH vẫn giữ SHARED 60 phút
    await user.click(anhToggle);
    expect(anhToggle).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("60");
    await user.click(anhToggle);
    expect(anhToggle).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("60");
  }, 20_000);

  it("UNI-3246: SPT môn thường mặc định tắt (FREE + SHARED), Tiếng Anh (ANH) mặc định bật (SEQUENTIAL + PER_PART), Tin học tự chọn khóa bật", async () => {
    const user = await renderCreate();
    await pickKind(user, "SPT");

    // Chọn Toán (TOAN, 2 phần, mẫu gốc PER_PART) -> tắt công tắc (FREE) + thời lượng chung (SHARED)
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Toán học \(TOAN\)/ }));
    const toanToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toanToggle).toHaveAttribute("aria-checked", "false");
    expect(toanToggle).not.toBeDisabled();
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toBeInTheDocument();
    expect(screen.queryAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(0);

    // Chuyển sang Tiếng Anh (ANH) -> mặc định bật (SEQUENTIAL) + PER_PART
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tiếng Anh \(ANH\)/ }));
    const anhToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(anhToggle).toHaveAttribute("aria-checked", "true");
    expect(anhToggle).not.toBeDisabled();
    expect(screen.queryByRole("textbox", { name: /^Thời lượng chung/ })).toBeNull();
    expect(screen.getAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(2);

    // Chuyển sang Tin học (có phần tự chọn sau khi bắt đầu) -> mặc định bật và khóa công tắc
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tin học/ }));
    const infoToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(infoToggle).toHaveAttribute("aria-checked", "true");
    expect(infoToggle).toBeDisabled();
  }, 20_000);

  it("UNI-3246 R1: trên form tạo, đã tự bấm công tắc thì đổi kỳ/môn giữ lựa chọn (ưu tiên khóa blocksMerge), kể cả bấm 2 lần về mặc định", async () => {
    const user = await renderCreate();
    await pickKind(user, "HSCA");
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tiếng Anh \(ANH\)/ }));

    // 1. Tự tắt công tắc trên HSCA ANH (SEQUENTIAL -> FREE) rồi đổi kỳ sang SPT + chọn ANH -> vẫn giữ FREE + SHARED
    const anhToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(anhToggle).toHaveAttribute("aria-checked", "true");
    await user.click(anhToggle);
    expect(anhToggle).toHaveAttribute("aria-checked", "false");

    await pickKind(user, "SPT");
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tiếng Anh \(ANH\)/ }));
    const sptAnhToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(sptAnhToggle).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toBeInTheDocument();

    // 2. Đổi sang SPT Tin học (blocksMerge) -> ưu tiên khóa bật SEQUENTIAL; rời sang SPT Vật lí -> vẫn giữ lựa chọn FREE
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tin học/ }));
    const lockedToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(lockedToggle).toHaveAttribute("aria-checked", "true");
    expect(lockedToggle).toBeDisabled();

    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Vật lí \(LY\)/ }));
    const sptLyToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(sptLyToggle).toHaveAttribute("aria-checked", "false");
    expect(sptLyToggle).not.toBeDisabled();

    // 3. Tự bật lên SEQUENTIAL trên SPT Vật lí rồi đổi sang SPT Toán (môn thường khác) -> vẫn giữ SEQUENTIAL + PER_PART
    await user.click(sptLyToggle);
    expect(sptLyToggle).toHaveAttribute("aria-checked", "true");
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Toán học \(TOAN\)/ }));
    const sptToanToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(sptToanToggle).toHaveAttribute("aria-checked", "true");
    expect(screen.queryByRole("textbox", { name: /^Thời lượng chung/ })).toBeNull();
    expect(screen.getAllByRole("textbox", { name: /^Thời lượng của/ })).toHaveLength(2);
  }, 25_000);

  it("UNI-3246 R1: bấm công tắc 2 lần quay về đúng giá trị mặc định vẫn tính là đã chọn và giữ qua lần đổi môn sau", async () => {
    const user = await renderCreate();
    await pickKind(user, "HSCA");
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Toán học \(TOAN\)/ }));

    const toggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toggle).toHaveAttribute("aria-checked", "false");
    await user.click(toggle); // bật -> SEQUENTIAL
    await user.click(toggle); // tắt lại -> FREE (trùng mặc định ban đầu nhưng là lựa chọn thủ công)
    expect(toggle).toHaveAttribute("aria-checked", "false");

    // Đổi sang HSCA ANH (mặc định là SEQUENTIAL) -> vẫn giữ FREE người dùng đã chọn
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Tiếng Anh \(ANH\)/ }));
    const anhToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(anhToggle).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("60");
  }, 20_000);

  it("UNI-3246 R1: chế độ sửa đổi môn trên bài đã lưu giữ nguyên navigationMode cũ (không áp mặc định tạo mới)", async () => {
    const base = backend.app("ex-hsa-f-001");
    const makeHscaExam = (id: string, code: string, navigationMode: "SEQUENTIAL" | "FREE"): ExamDetail => ({
      ...base,
      id,
      code,
      name: `H-SCA ${navigationMode}`,
      status: "DRAFT",
      servingVersion: null,
      kind: "HSCA",
      scope: "SUBJECT",
      subjectCode: "TOAN",
      timing: "SHARED",
      durationMinutes: 90,
      navigationMode,
      templateCode: "HSCA_SUBJECT_TOAN",
      parts: base.parts.slice(0, 2).map((part, index) => ({
        ...part,
        id: `${id}-p-${index + 1}`,
        name: index === 0 ? "Phần 1 · Trắc nghiệm" : "Phần 2 · Điền đáp án",
        mode: "FIXED",
        participation: { mode: "ALL", choose: null },
        options: [],
        durationMinutes: null,
      })),
    });

    // 1. Bài lưu sẵn SEQUENTIAL đổi sang môn thường LY -> vẫn giữ SEQUENTIAL (không tự tắt thành FREE)
    const seqExam = makeHscaExam("ex-hsca-edit-seq", "HSCA-ED-SEQ", "SEQUENTIAL");
    backend.seedExam(seqExam);
    const user1 = userEvent.setup();
    const { unmount } = renderExamsUi(
      <ExamEditorLayout>
        <ExamGeneralForm mode="edit" exam={seqExam} />
      </ExamEditorLayout>,
    );
    await waitFor(() => expect(screen.getByRole("combobox", { name: /^Môn/ })).toHaveTextContent(/Toán học \(TOAN\)/));
    const seqToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(seqToggle).toHaveAttribute("aria-checked", "true");
    await user1.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user1.click(await screen.findByRole("option", { name: /Vật lí \(LY\)/ }));
    expect(await screen.findByTestId("overview-split-parts-switch")).toHaveAttribute("aria-checked", "true");
    await user1.click(screen.getAllByRole("button", { name: SUBMIT })[0]!);
    const seqDialog = await screen.findByRole("dialog");
    await user1.click(within(seqDialog).getByRole("button", { name: "Nạp lại cấu trúc" }));
    await waitFor(() => expect(backend.calls("PATCH", `${EXAMS_PATH}/${seqExam.id}`)).toHaveLength(1));
    expect(backend.calls("PATCH", `${EXAMS_PATH}/${seqExam.id}`)[0]!.body).toMatchObject({
      subjectCode: "LY",
      navigationMode: "SEQUENTIAL",
      timing: "SHARED",
    });
    unmount();

    // 2. Bài lưu sẵn FREE đổi sang ANH -> vẫn giữ FREE (không tự bật thành SEQUENTIAL)
    const freeExam = makeHscaExam("ex-hsca-edit-free", "HSCA-ED-FREE", "FREE");
    backend.seedExam(freeExam);
    const user2 = userEvent.setup();
    renderExamsUi(
      <ExamEditorLayout>
        <ExamGeneralForm mode="edit" exam={freeExam} />
      </ExamEditorLayout>,
    );
    await waitFor(() => expect(screen.getByRole("combobox", { name: /^Môn/ })).toHaveTextContent(/Toán học \(TOAN\)/));
    const freeToggle = await screen.findByTestId("overview-split-parts-switch");
    expect(freeToggle).toHaveAttribute("aria-checked", "false");
    await user2.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user2.click(await screen.findByRole("option", { name: /Tiếng Anh \(ANH\)/ }));
    expect(await screen.findByTestId("overview-split-parts-switch")).toHaveAttribute("aria-checked", "false");
    await user2.click(screen.getAllByRole("button", { name: SUBMIT })[0]!);
    const freeDialog = await screen.findByRole("dialog");
    await user2.click(within(freeDialog).getByRole("button", { name: "Nạp lại cấu trúc" }));
    await waitFor(() => expect(backend.calls("PATCH", `${EXAMS_PATH}/${freeExam.id}`)).toHaveLength(1));
    expect(backend.calls("PATCH", `${EXAMS_PATH}/${freeExam.id}`)[0]!.body).toMatchObject({
      subjectCode: "ANH",
      navigationMode: "FREE",
      timing: "SHARED",
    });
  }, 25_000);

  it("UNI-3246 R2: chế độ sửa bấm công tắc rồi đổi môn và quay lại môn gốc giữ nguyên thời lượng/điểm riêng của bài và gửi đúng PATCH", async () => {
    const base = backend.app("ex-hsa-f-001");
    // Mẫu HSCA_SUBJECT_TOAN trong fixture có 90 phút / 10 điểm; tạo bài đã lưu với giá trị riêng 120 phút / 15 điểm
    const customExam: ExamDetail = {
      ...base,
      id: "ex-hsca-edit-back-saved",
      code: "HSCA-BACK-01",
      name: "H-SCA Toán tùy chỉnh",
      status: "DRAFT",
      servingVersion: null,
      kind: "HSCA",
      scope: "SUBJECT",
      subjectCode: "TOAN",
      timing: "SHARED",
      durationMinutes: 120,
      maxScore: 15,
      navigationMode: "SEQUENTIAL",
      templateCode: "HSCA_SUBJECT_TOAN",
      parts: base.parts.slice(0, 2).map((part, index) => ({
        ...part,
        id: `back-p-${index + 1}`,
        name: index === 0 ? "Phần 1 · Trắc nghiệm" : "Phần 2 · Điền đáp án",
        mode: "FIXED",
        participation: { mode: "ALL", choose: null },
        options: [],
        durationMinutes: null,
        maxPoints: null,
      })),
    };
    backend.seedExam(customExam);

    const user = userEvent.setup();
    renderExamsUi(
      <ExamEditorLayout>
        <ExamGeneralForm mode="edit" exam={customExam} />
      </ExamEditorLayout>,
    );

    await waitFor(() => expect(screen.getByRole("combobox", { name: /^Môn/ })).toHaveTextContent(/Toán học \(TOAN\)/));
    const toggle = await screen.findByTestId("overview-split-parts-switch");
    expect(toggle).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("120");
    expect(screen.getByRole("textbox", { name: /^Điểm tối đa/ })).toHaveValue("15");

    // 1. Tắt công tắc (SEQUENTIAL -> FREE), giữ 120 phút / 15 điểm
    await user.click(toggle);
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("120");

    // 2. Đổi môn sang Vật lí (LY, mẫu 60 phút / 10 điểm) rồi quay lại môn gốc Toán (TOAN) mà chưa lưu
    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Vật lí \(LY\)/ }));
    expect(await screen.findByTestId("overview-split-parts-switch")).toHaveAttribute("aria-checked", "false");

    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: /Toán học \(TOAN\)/ }));

    // 3. Quay lại môn gốc: vẫn giữ lựa chọn thủ công FREE VÀ giữ nguyên 120 phút / 15 điểm riêng của bài (không lấy 90/10 của mẫu)
    expect(await screen.findByTestId("overview-split-parts-switch")).toHaveAttribute("aria-checked", "false");
    expect(screen.getByRole("textbox", { name: /^Thời lượng chung/ })).toHaveValue("120");
    expect(screen.getByRole("textbox", { name: /^Điểm tối đa/ })).toHaveValue("15");

    // 4. Lưu -> gửi PATCH với navigationMode FREE, timing SHARED, durationMinutes 120, maxScore 15 (không hỏi nạp lại cấu trúc)
    await user.click(screen.getAllByRole("button", { name: SUBMIT })[0]!);
    await waitFor(() => expect(backend.calls("PATCH", `${EXAMS_PATH}/${customExam.id}`)).toHaveLength(1));
    expect(backend.calls("PATCH", `${EXAMS_PATH}/${customExam.id}`)[0]!.body).toMatchObject({
      subjectCode: "TOAN",
      navigationMode: "FREE",
      timing: "SHARED",
      durationMinutes: 120,
      maxScore: 15,
    });
  }, 25_000);
});
