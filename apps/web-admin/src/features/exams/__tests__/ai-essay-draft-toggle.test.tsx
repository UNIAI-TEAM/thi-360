import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { ExamEditorLayout } from "../components/exam-editor-layout";
import { ExamGeneralForm } from "../components/exam-general-form";
import type { ExamDetail } from "../types";
import { ExamsBackend, toWireExam } from "./fake-exams-backend";
import { renderExamsUi } from "./render-exams-ui";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => getContentReferenceFixture(locale);
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => routerMock,
  usePathname: () => window.location.pathname,
}));

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

let backend: ExamsBackend;

beforeEach(() => {
  window.history.replaceState(null, "", "/exams/ex-ai-toggle");
  routerMock.push.mockReset();
  backend = new ExamsBackend();
});

function makeExam(overrides: Partial<ExamDetail> = {}): ExamDetail {
  const base = backend.app("ex-hsa-f-001");
  return {
    ...base,
    id: "ex-ai-toggle",
    code: "HSA-AI-001",
    name: "Đề thử nghiệm công tắc AI",
    status: "PUBLISHED",
    servingVersion: 1,
    hasEssay: false,
    aiEssayDraft: false,
    ...overrides,
  };
}

describe("AC-1: Công tắc AI chấm nháp tự luận trong ExamGeneralForm", () => {
  it("hiện cả khi hasEssay=false, gọi đúng PATCH /ai-essay-draft không gọi PATCH /exams/{id}, tải lại vẫn bật", async () => {
    const exam = makeExam({ hasEssay: false, aiEssayDraft: false });
    backend.seedExam(exam);

    let aiFlag = false;
    const aiPatchBodies: Array<{ enabled: boolean }> = [];
    backend.server
      .on("GET", "/api/v1/admin/exams/:id", () => ({
        status: 200,
        body: { ...toWireExam(exam), aiEssayDraft: aiFlag },
      }))
      .on("PATCH", "/api/v1/admin/exams/:id/ai-essay-draft", (request) => {
        const body = request.body as { enabled: boolean };
        aiPatchBodies.push(body);
        aiFlag = body.enabled;
        return { status: 200, body: { enabled: aiFlag } };
      });
    backend.install();

    const user = userEvent.setup();
    const { unmount } = renderExamsUi(
      <ExamEditorLayout examId={exam.id}>
        <ExamGeneralForm mode="edit" exam={exam} />
      </ExamEditorLayout>,
      { locale: "vi", messages: viMessages },
    );

    const toggle = await screen.findByTestId("exam-ai-essay-draft-switch");
    expect(toggle).toHaveAttribute("aria-checked", "false");
    expect(toggle).not.toBeDisabled();
    expect(screen.getByText("AI chấm nháp tự luận")).toBeInTheDocument();
    expect(
      screen.getByText(
        "AI chấm sơ bộ các câu tự luận ngay khi học viên nộp bài. Điểm chính thức do người chấm chốt. Không có tác dụng với bài không có câu tự luận.",
      ),
    ).toBeInTheDocument();

    await user.click(toggle);
    await waitFor(() => expect(toggle).toHaveAttribute("aria-checked", "true"));
    expect(aiPatchBodies).toEqual([{ enabled: true }]);
    expect(backend.calls("PATCH", `/api/v1/admin/exams/${exam.id}`)).toHaveLength(0);
    unmount();

    // Tải lại màn với trạng thái aiEssayDraft đã bật -> công tắc vẫn bật
    const reloadedExam = makeExam({ hasEssay: false, aiEssayDraft: aiFlag });
    backend.seedExam(reloadedExam);
    renderExamsUi(
      <ExamEditorLayout examId={reloadedExam.id}>
        <ExamGeneralForm mode="edit" exam={reloadedExam} />
      </ExamEditorLayout>,
      { locale: "vi", messages: viMessages },
    );
    expect(await screen.findByTestId("exam-ai-essay-draft-switch")).toHaveAttribute(
      "aria-checked",
      "true",
    );
  }, 20_000);

  it("hoàn tác công tắc khi API trả 403 và hiển thị chữ tiếng Anh sạch ở locale en", async () => {
    const exam = makeExam({ hasEssay: false, aiEssayDraft: false });
    backend.seedExam(exam);

    let aiPatchCalls = 0;
    backend.server.on("PATCH", "/api/v1/admin/exams/:id/ai-essay-draft", () => {
      aiPatchCalls += 1;
      return { status: 403, body: { code: "FORBIDDEN", message: "Forbidden" } };
    });
    backend.install();

    const user = userEvent.setup();
    renderExamsUi(
      <ExamEditorLayout examId={exam.id}>
        <ExamGeneralForm mode="edit" exam={exam} />
      </ExamEditorLayout>,
      { locale: "en", messages: enMessages },
    );

    const toggle = await screen.findByTestId("exam-ai-essay-draft-switch");
    expect(screen.getByText("AI essay draft grading")).toBeInTheDocument();
    const desc = screen.getByText(/AI scores essay items preliminarily right after submission/);
    expect(VIETNAMESE_DIACRITIC_RE.test(desc.textContent ?? "")).toBe(false);

    // Dùng token sáng/tối (không mã màu cứng)
    const row = toggle.closest("div");
    expect(row?.className).toContain("border-border");
    expect(row?.className).toContain("bg-subtle/50");

    await user.click(toggle);
    await waitFor(() => expect(aiPatchCalls).toBe(1));
    await waitFor(() => expect(toggle).toHaveAttribute("aria-checked", "false"));
  }, 20_000);
});
