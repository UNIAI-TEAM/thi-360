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
        wireSection("sec-van", "VAN", [wireBlock("v-1", { name: "Đọc hiểu 1", questionCount: 19 })], { questionCount: 20 }),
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

describe("AC-4: luồng kiểm tra, lưu, chống bấm đúp và lỗi 500/412 trên ma trận TSA", () => {
  it("Kiểm tra cấu trúc phản ánh thay đổi ở hai môn và không gửi PUT", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects();
    openStructure("?section=sec-van");
    const vanCount = await screen.findByRole("textbox", { name: "Số câu của Đọc hiểu 1" });

    // Sửa Đọc hiểu (MT như Toán HSA): đổi từ 19 -> 20 để đủ 20/20.
    await user.clear(vanCount);
    await user.type(vanCount, "20");
    // Chuyển sang HOA (MT như Toán HSA) và sửa số câu để HOA thành 14/13 (vượt 1 câu).
    await user.click(screen.getByRole("button", { name: /HOA/ }));
    const hoaCount = await screen.findByRole("textbox", { name: "Số câu của Hóa 1" });
    await user.clear(hoaCount);
    await user.type(hoaCount, "14");

    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const quick = await screen.findByTestId("structure-quick-check-result");
    expect(quick).toHaveTextContent("HOA");
    expect(quick).not.toHaveTextContent("VAN");
    expect(putCalls(server)).toHaveLength(0);
  });

  it("bấm Tiếp tục hai lần liền trong cùng tick chỉ gửi đúng một PUT", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects();
    server.hold("PUT", STRUCTURE);
    openStructure("?section=sec-van");
    const vanCount = await screen.findByRole("textbox", { name: "Số câu của Đọc hiểu 1" });
    await user.clear(vanCount);
    await user.type(vanCount, "20");

    const continueBtn = screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" });
    fireEvent.click(continueBtn);
    fireEvent.click(continueBtn);

    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    server.release("PUT", STRUCTURE);
    await waitFor(() => expect(routerMock.push).toHaveBeenCalledWith(`/exams/${EXAM_ID}/scoring`));
    expect(putCalls(server)).toHaveLength(1);
  });

  it("lỗi 500 giữ bản soạn và có nút Thử lại gửi cùng expectedRevision rồi sang bước Thiết lập điểm", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects([
      { status: 500, body: { code: "INTERNAL", message: "boom" } },
      { status: 200, body: examDetailWire({ kind: "TSA", revision: 8 }) },
    ]);

    openStructure("?section=sec-van");
    const vanCount = await screen.findByRole("textbox", { name: "Số câu của Đọc hiểu 1" });
    await user.clear(vanCount);
    await user.type(vanCount, "20");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    const errBanner = await screen.findByTestId("structure-save-error");
    expect(errBanner).toHaveTextContent("Không lưu được cấu trúc");
    expect(routerMock.push).not.toHaveBeenCalled();
    expect(vanCount).toHaveValue("20");
    expect(putCalls(server)[0]!.body).toMatchObject({ expectedRevision: 7 });

    await user.click(within(errBanner).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    expect(putCalls(server)[1]!.body).toMatchObject({ expectedRevision: 7 });
    await waitFor(() => expect(routerMock.push).toHaveBeenCalledWith(`/exams/${EXAM_ID}/scoring`));
  });

  it("412 giữ bản soạn, không ghi đè và thử lại vẫn gửi cùng expectedRevision và nhận 412", async () => {
    const user = userEvent.setup();
    const { server } = setupTsaTwoSubjects([
      { status: 412, body: { code: "EXAM_REVISION_CONFLICT", message: "stale" } },
      { status: 412, body: { code: "EXAM_REVISION_CONFLICT", message: "stale" } },
    ]);

    openStructure("?section=sec-van");
    const vanCount = await screen.findByRole("textbox", { name: "Số câu của Đọc hiểu 1" });
    await user.clear(vanCount);
    await user.type(vanCount, "20");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    const errBanner = await screen.findByTestId("structure-save-error");
    expect(errBanner).toHaveTextContent("Bài thi vừa được người khác sửa");
    expect(vanCount).toHaveValue("20");
    expect(routerMock.push).not.toHaveBeenCalled();

    await user.click(within(errBanner).getByRole("button", { name: "Thử lại" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    expect(putCalls(server)[0]!.body).toMatchObject({ expectedRevision: 7 });
    expect(putCalls(server)[1]!.body).toMatchObject({ expectedRevision: 7 });
    expect(routerMock.push).not.toHaveBeenCalled();
    expect(vanCount).toHaveValue("20");
  });

  it("TSA gọi /api/v1/admin/exam-kinds để lọc dạng câu được phép; 9 kỳ khác không gọi thừa", async () => {
    const tsa = boot({
      kind: "TSA",
      parts: [wirePart([wireSection("sec-van", "VAN", [wireBlock("v-1", { name: "Đọc hiểu", questionCount: 20 })], { questionCount: 20 })])],
    });
    const tsaRender = openStructure("?section=sec-van");
    expect(await screen.findByRole("textbox", { name: "Số câu của Đọc hiểu" })).toBeInTheDocument();
    expect(tsa.server.calls("GET", "/api/v1/admin/exam-kinds")).toHaveLength(1);
    tsaRender.unmount();

    const qda = boot({ kind: "QDA" });
    openStructure("?section=sec-van");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    expect(qda.server.calls("GET", "/api/v1/admin/exam-kinds")).toHaveLength(0);
  });

  it("menu Thêm dòng của ma trận TSA chỉ hiện 4 dạng trả lời được phép cộng Câu chùm, ẩn các dạng máy chủ từ chối", async () => {
    const user = userEvent.setup();
    setupTsaTwoSubjects();
    openStructure("?section=sec-van");
    await screen.findByRole("textbox", { name: "Số câu của Đọc hiểu 1" });

    await user.click(screen.getByRole("button", { name: "Thêm dòng loại câu" }));
    const menu = await screen.findByRole("menu");
    const items = within(menu).getAllByRole("menuitem").map((item) => item.textContent ?? "");
    expect(items).toHaveLength(5);
    expect(items.some((text) => text.includes("Một đáp án"))).toBe(true);
    expect(items.some((text) => text.includes("Trả lời ngắn"))).toBe(true);
    expect(items.some((text) => text.includes("Đúng/Sai"))).toBe(true);
    expect(items.some((text) => text.includes("Ghép đôi"))).toBe(true);
    expect(items.some((text) => text.includes("Bộ câu hỏi"))).toBe(true);
    expect(items.some((text) => text.includes("Nhiều đáp án"))).toBe(false);
    expect(items.some((text) => text.includes("Điền khuyết"))).toBe(false);
    expect(items.some((text) => text.includes("Tự luận"))).toBe(false);
  });
});
