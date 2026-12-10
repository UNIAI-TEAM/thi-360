import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { getContentReferenceFixture as getContentReference } from "@/test/fixtures/content-reference";
import type * as ContentApi from "@/features/content/api";
import { renderWithProviders } from "@/test/render";
import { ExamGeneralForm } from "../components/exam-general-form";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID, EXAM_PATH, examDetailWire, FakeServer, FIXED_PART } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";

// Danh mục tham chiếu là dữ liệu của FE-1 (Nội dung): dùng bản mẫu cố định làm dữ liệu nền, không phụ thuộc cờ.
vi.mock("@/features/content/api", async (importOriginal) => ({
  ...(await importOriginal<typeof ContentApi>()),
  getContentReference,
  defaultContentApiDeps: { getContentReference },
}));

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn(), replace: vi.fn() }) }));

const STRUCTURE_PATH = `${EXAM_PATH}/structure`;
const REVISION_CONFLICT = { status: 412, body: { code: "EXAM_REVISION_CONFLICT", message: "stale" } };

let server: FakeServer;

beforeEach(() => {
  server = new FakeServer()
    .on("GET", EXAM_PATH, { status: 200, body: examDetailWire() })
    .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
    .on("GET", STRUCTURE_PATH, { status: 200, body: { examId: EXAM_ID, revision: 7, parts: [FIXED_PART] } })
    .install();
});

describe("lưu cấu trúc, nhánh thật", () => {
  async function editAndSave() {
    const user = userEvent.setup();
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?part=part-1`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />);
    const duration = await screen.findByRole("textbox", { name: /Thời lượng \(phút\)/ });
    await user.clear(duration);
    await user.type(duration, "65");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    return { user };
  }

  it("gửi expectedRevision của bài đang hiển thị", async () => {
    server.on("PUT", STRUCTURE_PATH, { status: 200, body: examDetailWire({ revision: 8 }) });
    await editAndSave();

    await waitFor(() => expect(server.calls("PUT", STRUCTURE_PATH)).toHaveLength(1));
    expect(server.calls("PUT", STRUCTURE_PATH)[0]!.body).toMatchObject({ expectedRevision: 7 });
  });

  it("412 báo bài đã được người khác sửa, giữ thay đổi chưa lưu", async () => {
    server.on("PUT", STRUCTURE_PATH, REVISION_CONFLICT);
    await editAndSave();

    expect((await screen.findAllByText(/Bài thi vừa được người khác sửa/)).length).toBeGreaterThan(0);
    expect(screen.queryByText(/Không lưu được cấu trúc/)).not.toBeInTheDocument();
    expect(screen.getByText("Có thay đổi chưa lưu")).toBeInTheDocument();
  });

  it("422 báo cấu trúc có giá trị không hợp lệ, không in mã thô của máy chủ", async () => {
    server.on("PUT", STRUCTURE_PATH, {
      status: 422,
      body: {
        code: "EXAM_STRUCTURE_INVALID",
        message: "durationMinutes must be positive",
        fieldErrors: [{ field: "parts[0].durationMinutes", code: "NEGATIVE" }],
      },
    });
    await editAndSave();

    expect((await screen.findAllByText(/Cấu trúc có giá trị không hợp lệ/)).length).toBeGreaterThan(0);
    expect(screen.queryByText(/must be positive/)).not.toBeInTheDocument();
    expect(screen.getByText("Có thay đổi chưa lưu")).toBeInTheDocument();
  });
});

describe("lưu thông tin chung, nhánh thật", () => {
  async function renameAndSave() {
    const user = userEvent.setup();
    window.history.replaceState(null, "", `/exams/${EXAM_ID}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={EXAM_ID} />);
    const name = await screen.findByRole("textbox", { name: /Tên bài thi/ });
    await user.clear(name);
    await user.type(name, "HSA đề 1 (sửa)");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }));
    return { name };
  }

  it("gửi expectedRevision của bài đang hiển thị", async () => {
    server.on("PATCH", EXAM_PATH, { status: 200, body: examDetailWire({ name: "HSA đề 1 (sửa)", revision: 8 }) });
    await renameAndSave();

    await waitFor(() => expect(server.calls("PATCH", EXAM_PATH)).toHaveLength(1));
    expect(server.calls("PATCH", EXAM_PATH)[0]!.body).toMatchObject({ expectedRevision: 7, name: "HSA đề 1 (sửa)" });
  });

  it("412 báo bài đã được người khác sửa thay vì lỗi chung", async () => {
    server.on("PATCH", EXAM_PATH, REVISION_CONFLICT);
    await renameAndSave();

    expect(await screen.findByText(/Bài thi vừa được người khác sửa/)).toBeInTheDocument();
    expect(screen.queryByText(/Không lưu được thông tin chung/)).not.toBeInTheDocument();
  });

  it("422 theo trường đánh dấu đúng ô nhập bằng câu tiếng Việt", async () => {
    server.on("PATCH", EXAM_PATH, {
      status: 422,
      body: { code: "EXAM_FIELD_INVALID", message: "name too long", fieldErrors: [{ field: "name", code: "SIZE" }] },
    });
    const { name } = await renameAndSave();

    expect((await screen.findAllByText("Giá trị không hợp lệ.")).length).toBeGreaterThan(0);
    expect(name).toBeInvalid();
    expect(screen.queryByText(/name too long/)).not.toBeInTheDocument();
  });

  it("422 có mã nghiệp vụ đã dịch thì báo đúng câu tiếng Việt của mã đó", async () => {
    server.on("PATCH", EXAM_PATH, { status: 422, body: { code: "EXAM_SCOPE_NOT_ALLOWED", message: "scope" } });
    await renameAndSave();

    expect(await screen.findByText("Kỳ thi này không cho phạm vi đã chọn. Chọn phạm vi khác.")).toBeInTheDocument();
    expect(screen.queryByText(/Không lưu được thông tin chung/)).not.toBeInTheDocument();
    expect(screen.queryByText(/\bscope\b/)).not.toBeInTheDocument();
  });

  it("422 không gắn được vào ô nhập và không có bản dịch mã riêng thì báo chung bằng tiếng Việt", async () => {
    server.on("PATCH", EXAM_PATH, { status: 422, body: { code: "EXAM_UNKNOWN_RULE", message: "raw backend reason" } });
    await renameAndSave();

    expect(await screen.findByText(/Thông tin bài thi có giá trị không hợp lệ/)).toBeInTheDocument();
    expect(screen.queryByText(/Không lưu được thông tin chung/)).not.toBeInTheDocument();
    expect(screen.queryByText(/raw backend reason/)).not.toBeInTheDocument();
  });

  async function changeCodeAndSave(published = false) {
    const user = userEvent.setup();
    if (published) {
      new FakeServer()
        .on("GET", EXAM_PATH, { status: 200, body: examDetailWire({ servingVersion: 1 }) })
        .on("GET", "/api/v1/admin/exam-templates", { status: 200, body: [] })
        .on("GET", STRUCTURE_PATH, { status: 200, body: { examId: EXAM_ID, revision: 7, parts: [FIXED_PART] } })
        .on("PATCH", EXAM_PATH, { status: 409, body: { code: "EXAM_CODE_TAKEN", message: "taken" } })
        .install();
    }
    window.history.replaceState(null, "", `/exams/${EXAM_ID}`);
    renderExamsUi(<ExamGeneralForm mode="edit" examId={EXAM_ID} />);
    const code = await screen.findByRole("textbox", { name: /Mã bài thi/ });
    await user.clear(code);
    await user.type(code, "HSA-DUPLICATE");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Cấu trúc và ma trận" }));
    return { code };
  }

  it("409 EXAM_CODE_TAKEN trên bài nháp: báo lỗi và focus vào ô Mã", async () => {
    server.on("PATCH", EXAM_PATH, { status: 409, body: { code: "EXAM_CODE_TAKEN", message: "taken" } });
    const { code } = await changeCodeAndSave(false);

    expect((await screen.findAllByText("Mã bài thi đã được dùng. Nhập mã khác.")).length).toBeGreaterThan(0);
    expect(code).toBeInvalid();
    expect(code).toHaveFocus();
    expect(screen.queryByText(/Không lưu được thông tin chung/)).not.toBeInTheDocument();
  });

  it("409 EXAM_CODE_TAKEN trên bài đã công bố (lockScope): vẫn báo lỗi và focus vào ô Mã", async () => {
    const { code } = await changeCodeAndSave(true);

    expect((await screen.findAllByText("Mã bài thi đã được dùng. Nhập mã khác.")).length).toBeGreaterThan(0);
    expect(code).toBeInvalid();
    expect(code).toHaveFocus();
    expect(screen.queryByText(/Không lưu được thông tin chung/)).not.toBeInTheDocument();
  });

  it("409 không phải EXAM_CODE_TAKEN trên bài nháp: không gán nhầm vào ô Mã", async () => {
    server.on("PATCH", EXAM_PATH, { status: 409, body: { code: "EXAM_STRUCTURE_REPLACE_CONFIRM", message: "confirm" } });
    const { code } = await changeCodeAndSave(false);

    expect(await screen.findByText(/Không lưu được thông tin chung/)).toBeInTheDocument();
    expect(code).not.toBeInvalid();
    expect(screen.queryByText("Mã bài thi đã được dùng. Nhập mã khác.")).not.toBeInTheDocument();
  });
});
