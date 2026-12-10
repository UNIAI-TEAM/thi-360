import { QueryClient } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import { mapExamDetail } from "../api-mapping";
import { ExamEditorLayout } from "../components/exam-editor-layout";
import { ExamGeneralForm } from "../components/exam-general-form";
import { ExamListView } from "../components/exam-list-view";
import type { ExamDetail } from "../types";
import { ExamsBackend } from "./fake-exams-backend";
import { examDetailWire } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";
import { patchTsaReference, type TsaTemplateCode, tsaTemplateWire, tsaWireTemplates } from "./tsa-payload-harness";

const referenceMock = vi.hoisted(() => ({
  tsaName: undefined as string | undefined,
}));

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => {
    const resolved = locale === "en" ? "en" : "vi";
    const reference: ContentReference = await getContentReferenceFixture(resolved);
    return patchTsaReference(reference, resolved, referenceMock.tsaName ? { tsaName: referenceMock.tsaName } : {});
  };
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => routerMock,
  usePathname: () => window.location.pathname,
  useSearchParams: () => new URLSearchParams(window.location.search),
}));

const EXAMS_PATH = "/api/v1/admin/exams";
const EXAM_ID = "ex-tsa-step1";
const EXAM_PATH = `${EXAMS_PATH}/${EXAM_ID}`;

let backend: ExamsBackend;

function buildTsaExam(templateCode: TsaTemplateCode, overrides: Record<string, unknown> = {}): ExamDetail {
  const template = tsaTemplateWire(templateCode);
  const wireParts = template.structure.parts ?? [];
  const parts = structuredClone(wireParts) as unknown as NonNullable<Parameters<typeof examDetailWire>[0]>["parts"];
  const totalQuestions = wireParts.reduce((sum, part) => sum + (part.questionCount ?? 0), 0);
  const totalMinutes = wireParts.reduce((sum, part) => sum + (part.durationMinutes ?? 0), 0);
  const wire = examDetailWire({
    id: EXAM_ID,
    code: `${template.code.replace(/_/g, "-")}-001`,
    name: `Bài thi ${template.code}`,
    kind: "TSA",
    scope: template.scope,
    ...(template.partCode ? { partCode: template.partCode } : {}),
    ...(template.subjectCode ? { subjectCode: template.subjectCode } : {}),
    buildMode: "STANDARD",
    templateCode: template.code,
    timing: "PER_PART",
    maxScore: template.maxScore ?? 100,
    questionCount: totalQuestions,
    durationMinutes: totalMinutes,
    parts,
    ...overrides,
  });
  return mapExamDetail(wire);
}

beforeEach(() => {
  window.history.replaceState(null, "", "/exams/new");
  routerMock.push.mockReset();
  referenceMock.tsaName = undefined;
  backend = new ExamsBackend().withWireTemplates(tsaWireTemplates());
  backend.install();
});

async function openCreatePage(options: { locale?: "vi" | "en"; messages?: typeof en } = {}) {
  const user = userEvent.setup();
  const view = renderExamsUi(
    <ExamEditorLayout>
      <ExamGeneralForm mode="create" />
    </ExamEditorLayout>,
    options.locale === "en" ? { locale: "en", messages: options.messages ?? en } : {},
  );
  await screen.findByRole("form", { name: options.locale === "en" ? "Create exam" : "Tạo bài thi" });
  return { user, view };
}

describe("TSA bước 1 và danh mục tên kỳ (AC-1, AC-9)", () => {
  it("AC-1: chọn TSA hiện đủ 3 phạm vi; SUBJECT + REVIEW hiện thông báo chưa có mẫu", async () => {
    const { user } = await openCreatePage();

    await user.click(screen.getByRole("combobox", { name: /^Kỳ thi/ }));
    await user.click(await screen.findByRole("option", { name: /\(TSA\)$/ }));

    const scopeGroup = screen.getByRole("group", { name: /Phạm vi bài thi/ });
    const scopeLabels = within(scopeGroup)
      .getAllByRole("radio")
      .map((radio) => radio.closest("label")?.textContent ?? "");
    expect(scopeLabels.some((text) => text.startsWith("Toàn bài"))).toBe(true);
    expect(scopeLabels.some((text) => text.startsWith("Theo phần"))).toBe(true);
    expect(scopeLabels.some((text) => text.startsWith("Theo môn"))).toBe(true);

    await user.click(within(scopeGroup).getByRole("radio", { name: /^Theo môn/ }));
    await user.click(screen.getByRole("radio", { name: /Tự thiết lập bài ôn/ }));

    // uniworkos 1771: bài ôn không có bảng ở bước 1, kể cả khi chưa có mẫu; số câu, thời lượng, thang đặt ở bước 2.
    expect(await screen.findByText(/Bài ôn không khai cấu trúc ở bước này/)).toBeInTheDocument();
    expect(screen.queryByRole("region", { name: "Bảng cấu trúc tổng quan của bài thi" })).toBeNull();
    const summary = screen.getByRole("region", { name: "Tóm tắt" });
    expect(within(summary).getByText("Không có")).toBeInTheDocument();
  });

  it("AC-1: TSA SUBJECT chuẩn cho để trống thời lượng để lưu nháp, và ?field=durationMinutes focus ô thời lượng phần", async () => {
    const { user, view } = await openCreatePage();

    await user.click(screen.getByRole("combobox", { name: /^Kỳ thi/ }));
    await user.click(await screen.findByRole("option", { name: /\(TSA\)$/ }));
    await user.click(screen.getByRole("radio", { name: /^Theo môn/ }));

    await user.click(screen.getByRole("combobox", { name: /^Môn/ }));
    await user.click(await screen.findByRole("option", { name: "Hóa học" }));

    const durationInput = await screen.findByRole("textbox", { name: /^Thời lượng của Hóa học/ });
    const maxPointsInput = screen.getByRole("textbox", { name: /^Điểm của Hóa học/ });
    expect(durationInput).toHaveValue("");
    expect(maxPointsInput).toHaveValue("13");

    await user.type(screen.getByRole("textbox", { name: /Tên bài thi/ }), "TSA Hóa học lưu nháp");
    await user.click(screen.getByRole("button", { name: "Lưu nháp và thoát" }));

    await waitFor(() => expect(backend.calls("POST", EXAMS_PATH)).toHaveLength(1));
    const postBody = backend.calls("POST", EXAMS_PATH)[0]!.body as Record<string, unknown>;
    expect(postBody).toMatchObject({
      kind: "TSA",
      scope: "SUBJECT",
      subjectCode: "HOA",
      buildMode: "STANDARD",
    });
    expect(postBody.durationMinutes ?? null).toBeNull();
    expect(routerMock.push).toHaveBeenCalledWith("/exams");
    view.unmount();

    const draftSubject = buildTsaExam("TSA_SUBJECT_HOA", { durationMinutes: 0 });
    draftSubject.parts = draftSubject.parts.map((part) => ({ ...part, durationMinutes: null }));
    backend.seedExam(draftSubject);
    window.history.replaceState(null, "", `/exams/${EXAM_ID}?field=durationMinutes`);

    renderExamsUi(
      <ExamEditorLayout examId={EXAM_ID}>
        <ExamGeneralForm mode="edit" examId={EXAM_ID} />
      </ExamEditorLayout>,
      { client: new QueryClient({ defaultOptions: { queries: { retry: false } } }) },
    );

    await screen.findByRole("form", { name: "Thông tin bài thi" });
    const editDuration = await screen.findByRole("textbox", { name: /^Thời lượng của Hóa học/ });
    await waitFor(() => expect(document.activeElement).toBe(editDuration));
  });

  it("AC-1: đổi FULL -> PART Toán hiện xác nhận liệt kê Đọc hiểu và Khoa học (Vật lí, Hóa học, Sinh học); Hủy giữ nguyên FULL", async () => {
    const user = userEvent.setup();
    backend.seedExam(buildTsaExam("TSA_FULL"));
    window.history.replaceState(null, "", `/exams/${EXAM_ID}`);

    renderExamsUi(
      <ExamEditorLayout examId={EXAM_ID}>
        <ExamGeneralForm mode="edit" examId={EXAM_ID} />
      </ExamEditorLayout>,
    );

    await screen.findByRole("form", { name: "Thông tin bài thi" });
    await screen.findByRole("region", { name: "Bảng cấu trúc tổng quan của bài thi" });

    await user.click(screen.getByRole("radio", { name: /^Theo phần/ }));
    await user.click(screen.getByRole("checkbox", { name: "Tư duy Toán học" }));

    await user.click(screen.getAllByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" })[0]!);

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText(/Các phần sẽ bị bỏ: Tư duy Đọc hiểu, Tư duy Khoa học \(Vật lí, Hóa học, Sinh học\)\./)).toBeInTheDocument();

    await user.click(within(dialog).getByRole("button", { name: "Giữ cấu trúc hiện tại" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    expect(backend.calls("PATCH", EXAM_PATH)).toHaveLength(0);
    expect(backend.app(EXAM_ID).scope).toBe("FULL");
    expect(backend.app(EXAM_ID).parts).toHaveLength(3);
  });

  it("AC-9 (VI): tên kỳ TSA đọc từ danh mục ở bước 1 và danh sách bài thi, không có nhãn tĩnh TSA", async () => {
    const customName = "Đánh giá tư duy Bách khoa 2027";
    referenceMock.tsaName = customName;

    const { user, view } = await openCreatePage();
    const kindCombo = screen.getByRole("combobox", { name: /^Kỳ thi/ });
    await user.click(kindCombo);
    await user.click(await screen.findByRole("option", { name: customName }));

    const summary = screen.getByRole("region", { name: "Tóm tắt" });
    expect(within(summary).getByText(customName)).toBeInTheDocument();
    expect(within(summary).queryByText("TSA")).toBeNull();
    expect(within(kindCombo).getByText(customName)).toBeInTheDocument();
    view.unmount();

    backend.seedExam(buildTsaExam("TSA_FULL"));
    renderExamsUi(<ExamListView />);

    const table = await screen.findByRole("table", { name: "Danh sách bài thi" });
    await within(table).findByRole("link", { name: "Bài thi TSA_FULL" });
    const kindCells = table.querySelectorAll('[data-col="kind"]');
    expect([...kindCells].some((el) => el.textContent === customName)).toBe(true);
    expect([...kindCells].some((el) => el.textContent === "TSA")).toBe(false);

    const filterKind = screen.getByRole("combobox", { name: "Kỳ thi" });
    await user.click(filterKind);
    expect(await screen.findByRole("option", { name: customName })).toBeInTheDocument();
    expect(screen.queryByRole("option", { name: "TSA" })).toBeNull();
  });

  it("AC-9 (EN): tên kỳ và phần bị bỏ hiển thị đúng theo danh mục tiếng Anh, không lẫn tiếng Việt", async () => {
    const customEnName = "HUST Thinking Skills 2027";
    referenceMock.tsaName = customEnName;

    const { user, view } = await openCreatePage({ locale: "en", messages: en });
    await user.click(screen.getByRole("combobox", { name: /^Exam type/ }));
    await user.click(await screen.findByRole("option", { name: customEnName }));

    const summary = screen.getByRole("region", { name: "Summary" });
    expect(within(summary).getByText(customEnName)).toBeInTheDocument();
    expect(within(summary).queryByText("TSA")).toBeNull();
    expect(within(summary).queryByText(/Tư duy|Đánh giá|Toàn bài/)).toBeNull();
    view.unmount();

    backend.seedExam(buildTsaExam("TSA_FULL"));
    window.history.replaceState(null, "", `/exams/${EXAM_ID}`);

    renderExamsUi(
      <ExamEditorLayout examId={EXAM_ID}>
        <ExamGeneralForm mode="edit" examId={EXAM_ID} />
      </ExamEditorLayout>,
      {
        client: new QueryClient({ defaultOptions: { queries: { retry: false } } }),
        locale: "en",
        messages: en,
      },
    );

    await screen.findByRole("form", { name: "Exam information" });
    await user.click(screen.getByRole("radio", { name: /^By part/ }));
    await user.click(screen.getByRole("checkbox", { name: "Mathematical Thinking" }));
    await user.click(screen.getAllByRole("button", { name: "Continue: Structure and matrix" })[0]!);

    const dialog = await screen.findByRole("dialog");
    expect(
      within(dialog).getByText(/Parts that will be removed: Tư duy Đọc hiểu, Tư duy Khoa học \(Physics, Chemistry, Biology\)\./),
    ).toBeInTheDocument();
  });
});
