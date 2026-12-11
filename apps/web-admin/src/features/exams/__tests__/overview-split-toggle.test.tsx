import { screen, waitFor } from "@testing-library/react";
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
    toWireTemplate(hscaAnh),
    toWireTemplate(sptToanMulti),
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
});
