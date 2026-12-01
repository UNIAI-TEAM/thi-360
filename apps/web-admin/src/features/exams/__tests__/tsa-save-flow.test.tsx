import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ExamKindStructureRules } from "../types";
import { checkResultWire, EXAM_ID, EXAM_PATH, examDetailWire, FakeServer, type Handler } from "./fake-exams-server";
import {
  boot,
  CHECK,
  openStructure,
  putCalls,
  sectionsOf,
  STRUCTURE,
  TEMPLATES,
  wireBlock,
  wirePart,
  wireSection,
  type Wire,
} from "./subject-form-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

afterEach(() => routerMock.push.mockReset());

const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

function setupTsaTwoSubjects(putHandlers?: Handler[]) {
  const state: { parts: Wire[]; revision: number } = {
    revision: 7,
    parts: [
      wirePart([
        wireSection("sec-toan", "TOAN", [wireBlock("t-1", { name: "Toán 1", questionCount: 39 })], { questionCount: 40 }),
        wireSection("sec-hoa", "HOA", [wireBlock("h-1", { name: "Hóa 1", questionCount: 13 })], { questionCount: 13 }),
      ]),
    ],
  };
  const server = new FakeServer()
    .on("GET", EXAM_PATH, () => ({ status: 200, body: examDetailWire({ kind: "TSA", revision: state.revision }) }))
    .on("GET", TEMPLATES, { status: 200, body: [] })
    .on("GET", STRUCTURE, () => ({ status: 200, body: { examId: EXAM_ID, revision: state.revision, parts: state.parts, examQuotas: [] } }))
    .on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: [{ code: "TSA", structureRules: TSA_RULES }] })
    .on("POST", CHECK, { status: 200, body: checkResultWire("VALID") })
    .on(
      "PUT",
      STRUCTURE,
      ...(putHandlers && putHandlers.length > 0
        ? putHandlers
        : [
            ((request) => {
              const body = request.body as { parts: Wire[] };
              state.parts = body.parts;
              state.revision += 1;
              return { status: 200, body: examDetailWire({ kind: "TSA", revision: state.revision }) };
            }) satisfies Handler,
          ]),
    )
    .install();
  return { server, state };
}

describe("AC-4: luồng kiểm tra, lưu, chống bấm đúp, lỗi 500/412 và lỗi tải luật kỳ", () => {
  it("Kiểm tra cấu trúc phản ánh thay đổi ở hai môn và không gửi PUT", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects();
    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });

    // Sửa môn Toán: thêm dòng 1 câu để Toán đủ 40/40 (từ 39 -> 40).
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    // Chuyển sang môn HOA và thêm dòng để HOA thành 14/13 (vượt 1 câu).
    await user.click(screen.getByRole("button", { name: /HOA/ }));
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));

    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const quick = await screen.findByTestId("structure-quick-check-result");
    expect(quick).toHaveTextContent("HOA");
    expect(quick).not.toHaveTextContent("TOAN");
    expect(putCalls(server)).toHaveLength(0);
  });

  it("bấm Tiếp tục hai lần liền trong cùng tick chỉ gửi đúng một PUT", async () => {
    const { server } = setupTsaTwoSubjects();
    server.hold("PUT", STRUCTURE);
    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await userEvent.setup().click(screen.getByRole("button", { name: "Thêm dòng" }));

    const continueBtn = screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" });
    fireEvent.click(continueBtn);
    fireEvent.click(continueBtn);

    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    server.release("PUT", STRUCTURE);
    await waitFor(() => expect(routerMock.push).toHaveBeenCalledWith(`/exams/${EXAM_ID}/listing`));
    expect(putCalls(server)).toHaveLength(1);
  });

  it("lỗi 500 giữ bản soạn và có nút Thử lại gửi cùng expectedRevision rồi sang bước 3", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects([
      { status: 500, body: { code: "INTERNAL", message: "boom" } },
      { status: 200, body: examDetailWire({ kind: "TSA", revision: 8 }) },
    ]);

    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    const errBanner = await screen.findByTestId("structure-save-error");
    expect(errBanner).toHaveTextContent("Không lưu được cấu trúc");
    expect(routerMock.push).not.toHaveBeenCalled();
    expect(document.querySelectorAll("[data-form-row]")).toHaveLength(2);
    expect(putCalls(server)[0]!.body).toMatchObject({ expectedRevision: 7 });

    await user.click(within(errBanner).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    expect(putCalls(server)[1]!.body).toMatchObject({ expectedRevision: 7 });
    await waitFor(() => expect(routerMock.push).toHaveBeenCalledWith(`/exams/${EXAM_ID}/listing`));
  });

  it("412 giữ bản soạn, không ghi đè và thử lại vẫn gửi cùng expectedRevision và nhận 412", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects([
      { status: 412, body: { code: "EXAM_REVISION_CONFLICT", message: "stale" } },
      { status: 412, body: { code: "EXAM_REVISION_CONFLICT", message: "stale" } },
    ]);

    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    const errBanner = await screen.findByTestId("structure-save-error");
    expect(errBanner).toHaveTextContent("Bài thi vừa được người khác sửa");
    expect(document.querySelectorAll("[data-form-row]")).toHaveLength(2);
    expect(routerMock.push).not.toHaveBeenCalled();

    await user.click(within(errBanner).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    expect(putCalls(server)[0]!.body).toMatchObject({ expectedRevision: 7 });
    expect(putCalls(server)[1]!.body).toMatchObject({ expectedRevision: 7 });
    expect(routerMock.push).not.toHaveBeenCalled();
    expect(document.querySelectorAll("[data-form-row]")).toHaveLength(2);
  });

  it("tải lỗi /exam-kinds vẫn mở màn, báo lỗi kèm Thử lại và chặn lưu cho tới khi tải lại thành công; 9 kỳ không hỏi /exam-kinds", async () => {
    const user = userEvent.setup();
    const { server } = boot({
      kind: "TSA",
      parts: [wirePart([wireSection("sec-toan", "TOAN", [wireBlock("t-1", { name: "Toán", questionCount: 40 })], { questionCount: 40 })])],
    });
    server.on(
      "GET",
      "/api/v1/admin/exam-kinds",
      { status: 500, body: { code: "ERR" } },
      { status: 200, body: [{ code: "TSA", structureRules: TSA_RULES }] },
    );

    const tsaRender = openStructure("?section=sec-toan");
    expect(await screen.findByRole("heading", { name: "Các dòng lấy câu" })).toBeInTheDocument();
    const rulesErr = await screen.findByTestId("kind-rules-error");
    expect(rulesErr).toHaveTextContent("Không tải được quy định cấu trúc");

    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    expect(putCalls(server)).toHaveLength(0);

    await user.click(within(rulesErr).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(screen.queryByTestId("kind-rules-error")).toBeNull());

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect((sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.blocks as Wire[]).length).toBe(2);
    tsaRender.unmount();

    // Đối chứng 9 kỳ: không gửi GET /api/v1/admin/exam-kinds.
    const qda = boot({ kind: "QDA" });
    openStructure("?section=sec-van");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    expect(qda.server.calls("GET", "/api/v1/admin/exam-kinds")).toHaveLength(0);
  });
});
