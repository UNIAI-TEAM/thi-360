import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { createExam } from "../api";
import { ExamGeneralForm } from "../components/exam-general-form";
import { ExamsBackend } from "./fake-exams-backend";
import { EXAM_ID, EXAM_PATH, examDetailWire, examKindsWire, FakeServer, FIXED_PART } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";

// Danh mục là dữ liệu của lane Nội dung; ở nhánh thật chưa có client, dùng danh mục mẫu.
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

let backend: ExamsBackend;

beforeEach(() => {
  routerMock.push.mockReset();
  backend = new ExamsBackend();
  backend.install();
});

function facts() {
  const panel = screen.getByRole("heading", { name: "Tình trạng" }).closest("div");
  if (!panel) throw new Error("khong thay Tinh trang");
  return within(panel);
}

describe("Thông tin chung: trường mới của bảy kỳ thi", () => {
  it("BCA: thời lượng chung, thang điểm và tự luận hiện ở Tình trạng; sửa thời lượng chung rồi Lưu", async () => {
    const exam = await createExam({
      name: "BCA thu",
      code: "BCA-F-902",
      kind: "BCA",
      scope: "FULL",
      description: null,
    });
    const user = userEvent.setup();
    window.history.replaceState(null, "", `/exams/${exam.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={exam.id} />);
    const shared = await screen.findByRole("textbox", { name: /Thời lượng chung/ });
    expect(shared).toHaveValue("180");
    expect(screen.getByRole("combobox", { name: /^Kỳ thi/ })).toHaveTextContent(/BCA/);
    expect(facts().getByText("3 phần · 81 câu · 180 phút chung")).toBeInTheDocument();
    expect(facts().getByText("100 điểm")).toBeInTheDocument();
    expect(facts().getByText("Có câu tự luận, chấm tay")).toBeInTheDocument();

    await user.clear(shared);
    await user.type(shared, "170");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }));
    await waitFor(() => expect(backend.app(exam.id).durationMinutes).toBe(170));
    expect(backend.app(exam.id).parts).toHaveLength(3);
  });

  it("SP2E Toán 2026: chờ chuyên gia xác nhận năm ma trận; xác nhận rồi Lưu", async () => {
    const exam = await createExam({
      name: "SP2E thu",
      code: "SP2E-F-TOAN-902",
      kind: "SP2E",
      scope: "SUBJECT",
      subjectCode: "MATH",
      description: null,
    });
    const user = userEvent.setup();
    window.history.replaceState(null, "", `/exams/${exam.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={exam.id} />);
    const confirm = await screen.findByRole("checkbox", { name: /Chuyên gia đã xác nhận chỉ tiêu/ });
    expect(confirm).not.toBeChecked();
    expect(facts().getByText("Năm cấu trúc 2026 · năm ma trận 2025")).toBeInTheDocument();
    expect(facts().getByText("Chờ chuyên gia xác nhận")).toBeInTheDocument();

    await user.click(confirm);
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }));
    await waitFor(() => expect(backend.app(exam.id).yearsConfirmed).toBe(true));
    expect(await facts().findByText("Chuyên gia đã xác nhận")).toBeInTheDocument();
  });
});

describe("red: D-56 ExamFactsCard Đường lựa chọn", () => {
  function mountDetail(detail: ReturnType<typeof examDetailWire>) {
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: detail })
      .on("GET", `${EXAM_PATH}/structure`, { status: 200, body: { examId: detail.id, revision: detail.revision, parts: detail.parts, combinations: [] } })
      .on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: examKindsWire("vi") })
      .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
      .install();
    window.history.replaceState(null, "", `/exams/${detail.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={detail.id} />);
  }

  it("HSA toàn bài hiện đủ Tự chọn: Khoa học hoặc Tiếng Anh ở Tình trạng", async () => {
    const part3 = {
      id: "part-3",
      order: 3,
      name: "Khoa học hoặc Tiếng Anh",
      durationMinutes: 60,
      questionCount: 50,
      participation: { mode: "CHOICE", choose: 1 },
      sections: [],
      options: [
        { id: "opt-sci", kind: "SUBJECT_CHOICE", code: "SCIENCE", name: "Khoa học", chooseSubjects: 3, countsByPick: [17, 17, 16], sections: [], blocks: [] },
        { id: "opt-en", kind: "SUBJECT", code: "ENGLISH", name: "Tiếng Anh", sections: [], blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    mountDetail(examDetailWire({ id: EXAM_ID, kind: "HSA", scope: "FULL", hasEnglishOption: true, parts: [FIXED_PART, part3] }));

    await screen.findByRole("heading", { name: "Tình trạng" });
    expect(facts().getByText("Tự chọn: Khoa học hoặc Tiếng Anh")).toBeInTheDocument();
  });

  it("V-ACT toàn bài có Tiếng Anh bắt buộc (hasEnglishOption=true) không hiện Tiếng Anh ở Đường lựa chọn", async () => {
    const mandatoryEnglishPart = {
      ...FIXED_PART,
      sections: [
        { id: "sec-en", subjectCode: "ENGLISH", questionCount: 30, blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    mountDetail(
      examDetailWire({
        id: EXAM_ID,
        code: "VACT-F-RED",
        name: "V-ACT Đỏ",
        kind: "VACT",
        scope: "FULL",
        timing: "SHARED",
        durationMinutes: 150,
        hasEnglishOption: true,
        parts: [mandatoryEnglishPart],
      }),
    );

    await screen.findByRole("heading", { name: "Tình trạng" });
    expect(facts().queryByText("Tiếng Anh")).not.toBeInTheDocument();
    expect(facts().getByText("Không có phần tự chọn")).toBeInTheDocument();
  });

  it("giao diện en: ExamFactsCard dùng cùng hàm dựng chữ với danh sách (nhiều phần tự chọn không trộn tiếng Việt)", async () => {
    const part2 = {
      id: "part-2",
      order: 2,
      name: "Phần 2",
      durationMinutes: 45,
      questionCount: 4,
      participation: { mode: "CHOICE", choose: 1 },
      sections: [],
      options: [
        { id: "o1", kind: "BRANCH", code: "CS", name: "Khoa học máy tính", sections: [], blocks: [] },
        { id: "o2", kind: "BRANCH", code: "ICT", name: "Tin học ứng dụng", sections: [], blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    const part3 = {
      id: "part-3",
      order: 3,
      name: "Phần 3",
      durationMinutes: 60,
      questionCount: 50,
      participation: { mode: "CHOICE", choose: 1 },
      sections: [],
      options: [
        { id: "o3", kind: "SUBJECT_CHOICE", code: "SCIENCE", name: "Khoa học", chooseSubjects: 3, countsByPick: [17, 17, 16], sections: [], blocks: [] },
        { id: "o4", kind: "SUBJECT", code: "ANH", name: "Tiếng Anh", sections: [], blocks: [] },
      ],
    } as unknown as typeof FIXED_PART;
    const detail = examDetailWire({ id: EXAM_ID, kind: "HSA", scope: "FULL", hasEnglishOption: true, parts: [FIXED_PART, part2, part3] });
    new FakeServer()
      .on("GET", EXAM_PATH, { status: 200, body: detail })
      .on("GET", `${EXAM_PATH}/structure`, { status: 200, body: { examId: detail.id, revision: detail.revision, parts: detail.parts, combinations: [] } })
      .on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: examKindsWire("en") })
      .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
      .install();
    window.history.replaceState(null, "", `/exams/${detail.id}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={detail.id} />, { locale: "en", messages: en });

    const panel = (await screen.findByRole("heading", { name: "Status" })).closest("div")!;
    expect(within(panel).getByText("Part 2: Computer science or Applied informatics")).toBeInTheDocument();
    expect(within(panel).getByText("Part 3: Science or English")).toBeInTheDocument();
  });
});
