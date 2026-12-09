import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import standardTemplates from "./fixtures/exam-templates-dot3.json";
import { boot, checkCalls, openStructure, putCalls, sectionsOf, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { matrixOf } from "./subject-matrix-harness";

// Danh mục là dữ liệu của lane Nội dung; ở nhánh thật chưa có client, dùng danh mục mẫu.
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

/**
 * CR-2a′ (FTM R-4, R-8, R-9, R-6; CR-2 AC-3..AC-5) trên `StructureEditor` thật: V-ACT Toán và Tiếng Việt mở MT, nhập % ở hai cột Số câu /
 * Tỷ lệ cho Cấu trúc câu, khối lớp, độ khó; lưu theo loại; chùm cỡ linh hoạt giữ `null`.
 */
const type = async (user: UserEvent, input: HTMLElement, text: string) => {
  await user.clear(input);
  if (text !== "") await user.type(input, text);
};

const GRADES = [
  { code: "GRADE_10", value: 12 },
  { code: "GRADE_11", value: 9 },
  { code: "GRADE_12", value: 8 },
  { code: "GRADE_MIXED", value: 1 },
];
const DIFFICULTIES = [
  { code: "RECOGNITION", value: 4 },
  { code: "COMPREHENSION", value: 10 },
  { code: "APPLICATION", value: 16 },
];
const reference = { gradeEnforcement: "REFERENCE", difficultyEnforcement: "REFERENCE" };

/** V-ACT Toán đúng như mẫu: 12 câu đơn + 18 câu con (chùm cỡ linh hoạt), lớp 12/9/8/1, độ khó 4/10/16, chỉ đối chiếu. */
function wireVactMath(over: Wire = {}, matrix: Wire | null = matrixOf({ byGrade: GRADES, byDifficulty: DIFFICULTIES, ...reference })): Wire {
  return wireSection(
    "sec-toan",
    "TOAN",
    [
      wireBlock("toan-single", { name: "Toan don", questionCount: 12 }),
      wireBlock("toan-set", { name: "Toan chum", questionType: "QUESTION_SET", questionCount: 18, childAnswerType: "SINGLE_CHOICE" }),
    ],
    { questionCount: 30, matrix, knowledgeScope: { nodeIds: [], competencyCodes: ["VACT-TOAN"] }, ...over },
  );
}

const openToan = async (section: Wire = wireVactMath()) => {
  const booted = boot({ kind: "VACT", parts: [wirePart([section])] });
  openStructure("?section=sec-toan");
  await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
  return booted;
};

const dimension = (title: "Khối lớp" | "Độ khó") =>
  within(screen.getByRole("heading", { name: title }).closest("[data-form-field]") as HTMLElement);

describe("V-ACT Toán MT: hai cột Số câu / Tỷ lệ (R-9, CR-2 AC-5)", () => {
  it("vactMathMixedGrade: V-ACT Toán có cột Liên lớp; mức áp dụng Chỉ đối chiếu kèm nút Áp dụng khi sinh đề; không hiện Nguồn chùm", async () => {
    await openToan();
    const grade = dimension("Khối lớp");
    expect(grade.getByLabelText("Liên lớp")).toHaveValue("1");
    expect(grade.getAllByRole("textbox").length).toBeGreaterThanOrEqual(4);
    expect(grade.getByText("Chỉ đối chiếu")).toBeInTheDocument();
    expect(grade.getByRole("switch", { name: "Áp dụng khi sinh đề" })).not.toBeChecked();
    expect(document.querySelector('[data-form-field="SET_SOURCE"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
  });

  it("vactPercentStorage: độ khó 25/50/25% của 30 hiện 8/15/7 và lưu unit PERCENT 25/50/25; ghi chỉ trên hai cột", async () => {
    const user = userEvent.setup();
    const { server } = await openToan(wireVactMath({}, matrixOf({ byDifficulty: [], ...reference })));
    const difficulty = dimension("Độ khó");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Nhận biết" }), "25");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Thông hiểu" }), "50");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Vận dụng" }), "25");
    expect(difficulty.getByLabelText("Nhận biết")).toHaveValue("8");
    expect(difficulty.getByLabelText("Thông hiểu")).toHaveValue("15");
    expect(difficulty.getByLabelText("Vận dụng")).toHaveValue("7");
    expect(await screen.findByText("Tổng tỷ lệ 100%")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const matrix = sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.matrix as Wire;
    expect(matrix.unit).toBe("PERCENT");
    expect(matrix.byDifficulty).toEqual([
      { code: "RECOGNITION", value: 25 },
      { code: "COMPREHENSION", value: 50 },
      { code: "APPLICATION", value: 25 },
    ]);
    expect(matrix.difficultyEnforcement).toBe("REFERENCE");
    expect(matrix.byGrade).toEqual([]);
  });

  it("vactPercentStorage: sau tải lại vẫn hiện 25/50/25% (không đổi sang số) và số câu 8/15/7", async () => {
    const percent = matrixOf({ unit: "PERCENT", byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 25 }, { code: "COMPREHENSION", value: 50 }, { code: "APPLICATION", value: 25 }], ...reference });
    await openToan(wireVactMath({}, percent));
    const difficulty = dimension("Độ khó");
    expect(difficulty.getByRole("textbox", { name: "Tỷ lệ của Nhận biết" })).toHaveValue("25");
    expect(difficulty.getByLabelText("Nhận biết")).toHaveValue("8");
    expect(difficulty.getByLabelText("Thông hiểu")).toHaveValue("15");
    expect(difficulty.getByLabelText("Vận dụng")).toHaveValue("7");
  });

  it("vactPercentStorage: mở sau khi tổng đã thành 40 (ngoài phiên) tính lại từ % đã lưu ra 10/20/10, không hỏi xác nhận", async () => {
    const percent = matrixOf({ unit: "PERCENT", byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 25 }, { code: "COMPREHENSION", value: 50 }, { code: "APPLICATION", value: 25 }], ...reference });
    await openToan(wireVactMath({ questionCount: 40 }, percent));
    const difficulty = dimension("Độ khó");
    expect(difficulty.getByLabelText("Nhận biết")).toHaveValue("10");
    expect(difficulty.getByLabelText("Thông hiểu")).toHaveValue("20");
    expect(difficulty.getByLabelText("Vận dụng")).toHaveValue("10");
    expect(screen.queryByText(/Tổng đổi thành/)).not.toBeInTheDocument();
  });

  it("vactPercentStorage: ma trận độ khó tổng 90% hiện \"cần 100%\"; Lưu không gửi PUT (guard MATRIX_PERCENT giữ nguyên)", async () => {
    const user = userEvent.setup();
    const { server } = await openToan(wireVactMath({}, matrixOf({ byDifficulty: [], ...reference })));
    const difficulty = dimension("Độ khó");
    for (const name of ["Nhận biết", "Thông hiểu", "Vận dụng"]) await type(user, difficulty.getByRole("textbox", { name: `Tỷ lệ của ${name}` }), "30");
    expect(await screen.findByText("Tổng tỷ lệ 90%, cần 100%")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(putCalls(server)).toHaveLength(0);
    expect(checkCalls(server)).toHaveLength(0);
  });

  it("vactPercentStorage: Cấu trúc câu 40%/60% của 30 ra 12/18 (tải lại hiện 12/18, % gợi ý 40/60 tính từ số); 40%/50% hiện \"cần 100%\", không quy ra số, chặn lưu", async () => {
    const user = userEvent.setup();
    const { server } = await openToan(wireVactMath({}, null));
    // Tải lại hiện số đã lưu; ô Tỷ lệ chưa gõ gợi ý % tính từ số.
    expect(screen.getByRole("textbox", { name: "Tỷ lệ của Toan don" })).toHaveAttribute("placeholder", "40");
    expect(screen.getByRole("textbox", { name: "Tỷ lệ của Toan chum" })).toHaveAttribute("placeholder", "60");
    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Toan don" }), "40");
    expect(await screen.findByText("Tổng tỷ lệ 40%, cần 100%")).toBeInTheDocument();
    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Toan chum" }), "50");
    expect(await screen.findByText("Tổng tỷ lệ 90%, cần 100%")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Số câu của Toan don" })).toHaveValue("12");
    // Nhập thô chưa đủ 100% chặn lưu dù bản nháp sạch: Kiểm tra cấu trúc không gửi request.
    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    expect(putCalls(server)).toHaveLength(0);
    expect(checkCalls(server)).toHaveLength(0);
    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Toan chum" }), "60");
    await waitFor(() => expect(screen.queryByText(/cần 100%/)).not.toBeInTheDocument());
    expect(screen.getByRole("textbox", { name: "Số câu của Toan don" })).toHaveValue("12");
    expect(screen.getByRole("textbox", { name: "Số câu của Toan chum" })).toHaveValue("18");
    // Số không đổi nên bản nháp sạch và hết nhập thô: không còn chặn.
    expect(screen.queryByText("Có thay đổi chưa lưu")).not.toBeInTheDocument();
  });

  it("vactPercentStorage: tỷ lệ 30%/70% quy ra 9/21 theo phần dư lớn nhất và lưu số câu, `setCount`, `setSize` vẫn null", async () => {
    const user = userEvent.setup();
    const { server } = await openToan(wireVactMath({}, null));
    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Toan don" }), "30");
    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Toan chum" }), "70");
    await waitFor(() => expect(screen.getByRole("textbox", { name: "Số câu của Toan don" })).toHaveValue("9"));
    expect(screen.getByRole("textbox", { name: "Số câu của Toan chum" })).toHaveValue("21");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const [single, set] = sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.blocks as Wire[];
    expect(single!.questionCount).toBe(9);
    expect(set).toMatchObject({ questionCount: 21 });
    expect(set!.setCount ?? null).toBeNull();
    expect(set!.setSize ?? null).toBeNull();
  });

  it("vactFlexibleKeepsNulls: sửa tổng câu con 18 → 15 giữ `setCount`, `setSize` là null trong thân PUT", async () => {
    const user = userEvent.setup();
    const { server } = await openToan();
    await type(user, screen.getByRole("textbox", { name: "Số câu của Toan chum" }), "15");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const set = (sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.blocks as Wire[])[1]!;
    expect(set.questionCount).toBe(15);
    expect(set.setCount ?? null).toBeNull();
    expect(set.setSize ?? null).toBeNull();
  });

  it("chip và nút Áp dụng khi sinh đề: bật ghi REQUIRED của riêng chiều đó, chiều kia vẫn REFERENCE", async () => {
    const user = userEvent.setup();
    const { server } = await openToan();
    await user.click(dimension("Độ khó").getByRole("switch", { name: "Áp dụng khi sinh đề" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const matrix = sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.matrix as Wire;
    expect(matrix).toMatchObject({ difficultyEnforcement: "REQUIRED", gradeEnforcement: "REFERENCE" });
  });
});

const rawTemplate = (code: string) => standardTemplates.templates.find((item) => item.code === code)!;

describe("V-ACT Tiếng Việt MT (R-4, R-6, CR-2 AC-4)", () => {
  const openVietnamese = async (code: string, examOverrides: Wire = {}, scope = "SUBJECT") => {
    const template = rawTemplate(code);
    const wireParts = template.structure.parts as unknown as Wire[];
    const sectionId = (wireParts[0]!.sections as Wire[])[0]!.id as string;
    const booted = boot({ kind: "VACT", parts: wireParts, templates: [template], examOverrides: { templateCode: code, scope, ...examOverrides } });
    openStructure(`?section=${sectionId}`);
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    return { ...booted, sectionId };
  };

  it("vactVietnameseScopes: không có hàng khối lớp khi chưa có số; \"Thêm điều kiện\" thêm hàng; bài đã khai thì hàng hiện sẵn", async () => {
    const user = userEvent.setup();
    await openVietnamese("VACT_SUBJECT_VIETNAMESE");
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Độ khó" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: "Khối lớp" }));
    expect(await screen.findByRole("heading", { level: 4, name: "Khối lớp" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 4, name: "Độ khó" })).toBeInTheDocument();
  });

  it("vactVietnameseScopes: bài cũ đã khai số lớp hiện hàng khối lớp sẵn với số đó", async () => {
    const section = wireSection("sec-vn", "VIETNAMESE", [wireBlock("vn-single", { name: "Tieng Viet", questionCount: 30 })], {
      questionCount: 30,
      matrix: matrixOf({ byGrade: [{ code: "GRADE_12", value: 30 }], byDifficulty: [], ...reference }),
    });
    boot({ kind: "VACT", parts: [wirePart([section])] });
    openStructure("?section=sec-vn");
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    expect(dimension("Khối lớp").getByLabelText("Lớp 12")).toHaveValue("30");
  });

  it("vactVietnameseScopes (UNI-1769): bài FULL không khóa tổng 30, sửa được số câu như bài tiểu mục", async () => {
    await openVietnamese("VACT_FULL", {}, "FULL");
    const countInput = screen.getByRole("textbox", { name: /^Số câu của / });
    expect(countInput).not.toHaveAttribute("readonly");
    expect(screen.queryByText("Số câu của mục theo mẫu, không đổi")).not.toBeInTheDocument();
  });

  it("vactVietnameseScopes bằng bàn phím: Enter mở Thêm điều kiện, Enter chọn Khối lớp; hàng Khối lớp hiện và focus vào ô lớp đầu tiên (R1-3, R1-6)", async () => {
    const user = userEvent.setup();
    await openVietnamese("VACT_SUBJECT_VIETNAMESE");
    const trigger = screen.getByRole("button", { name: "Thêm điều kiện" });
    trigger.focus();
    await user.keyboard("{Enter}");
    expect(await screen.findByRole("menuitem", { name: "Khối lớp" })).toHaveFocus();
    await user.keyboard("{Enter}");
    const grade = await screen.findByRole("heading", { level: 4, name: "Khối lớp" });
    expect(grade).toBeInTheDocument();
    const first = within(grade.closest("[data-form-field]") as HTMLElement).getAllByRole("textbox")[0]!;
    await waitFor(() => expect(first).toHaveFocus());
    expect(screen.queryByRole("button", { name: "Thêm điều kiện" })).not.toBeInTheDocument();
  });

  it("ô lớp thêm từ Thêm điều kiện gõ sai: Lưu không gửi PUT, focus vào ô lớp đó và hàng vẫn hiện (R1-5)", async () => {
    const user = userEvent.setup();
    const { server } = await openVietnamese("VACT_SUBJECT_VIETNAMESE");
    await user.click(screen.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: "Khối lớp" }));
    const cell = await within((await screen.findByRole("heading", { level: 4, name: "Khối lớp" })).closest("[data-form-field]") as HTMLElement).findByLabelText("Lớp 12");
    await type(user, cell, "abc");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(dimension("Khối lớp").getByLabelText("Lớp 12")).toHaveFocus());
    expect(dimension("Khối lớp").getByRole("alert")).toBeInTheDocument();
  });

  it("vactVietnameseScopes: tiểu mục (không khóa tổng) sửa được số câu; 8 dòng mạch chờ mapping hiện sẵn và lưu được nguyên vẹn", async () => {
    const user = userEvent.setup();
    const { server, sectionId } = await openVietnamese("VACT_SUBJECT_VIETNAMESE");
    const singleCount = screen.getByRole("textbox", { name: /^Số câu của / });
    expect(singleCount).not.toHaveAttribute("readonly");
    expect((await screen.findAllByText(/Chờ mapping/)).length).toBeGreaterThanOrEqual(1);
    await type(user, singleCount, "12");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = sectionsOf(putCalls(server)[0]!.body)[sectionId]!;
    const seeded = ((rawTemplate("VACT_SUBJECT_VIETNAMESE").structure.parts[0] as unknown as { sections: Wire[] }).sections[0]!.topicQuotas as Wire[]);
    expect((sent.topicQuotas as Wire[]).length).toBe(seeded.length);
    expect((sent.topicQuotas as Wire[]).every((quota) => (quota.nodeIds as string[]).length === 0)).toBe(true);
    expect((sent.blocks as Wire[])[0]!.questionCount).toBe(12);
  });
});

describe("V-ACT Tư duy khoa học MT như Tiếng Việt, Toán (uniworkos 1767)", () => {
  const logic = (matrix: Wire | null = matrixOf({ byDifficulty: [], ...reference })) =>
    wireSection(
      "sec-logic",
      "SCIENTIFIC_THINKING",
      [wireBlock("logic-set", { name: "Logic", questionType: "QUESTION_SET", questionCount: 12, setCount: 4, setSize: 3, childAnswerType: "SINGLE_CHOICE" })],
      { questionCount: 12, matrix, knowledgeScope: { nodeIds: [], competencyCodes: ["VACT-TD-LOGIC"] } },
    );

  it("mở MT, không có hàng khối lớp khi chưa khai; độ khó nhập ở hai cột Số câu / Tỷ lệ, lưu PERCENT, chùm 4 × 3 giữ nguyên", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "VACT", parts: [wirePart([logic()])] });
    openStructure("?section=sec-logic");
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    expect(document.querySelector('[data-subject-form="ROWS"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="SET_SOURCE"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
    const difficulty = dimension("Độ khó");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Nhận biết" }), "25");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Thông hiểu" }), "50");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Vận dụng" }), "25");
    expect(difficulty.getByLabelText("Nhận biết")).toHaveValue("3");
    expect(difficulty.getByLabelText("Thông hiểu")).toHaveValue("6");
    expect(difficulty.getByLabelText("Vận dụng")).toHaveValue("3");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = sectionsOf(putCalls(server)[0]!.body)["sec-logic"]!;
    expect(sent.matrix).toMatchObject({ unit: "PERCENT", byGrade: [] });
    expect((sent.blocks as Wire[])[0]).toMatchObject({ questionType: "QUESTION_SET", questionCount: 12, setCount: 4, setSize: 3 });
  });
});

describe("V-ACT Tiếng Anh MT, không khai khối lớp (uniworkos 1766)", () => {
  const english = (matrix: Wire | null = matrixOf({ byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 6 }, { code: "COMPREHENSION", value: 16 }, { code: "APPLICATION", value: 8 }], ...reference })) =>
    wireSection(
      "sec-anh",
      "ANH",
      [
        wireBlock("anh-1", { name: "Điền khuyết", questionCount: 5 }),
        wireBlock("anh-2", { name: "Phát hiện lỗi sai", questionCount: 5 }),
        wireBlock("anh-3", { name: "Diễn đạt tương đương", questionCount: 5 }),
        wireBlock("anh-4", { name: "Đọc hiểu – bài đọc 1", questionType: "QUESTION_SET", questionCount: 7, setCount: 1, setSize: 7, childAnswerType: "SINGLE_CHOICE" }),
        wireBlock("anh-5", { name: "Đọc hiểu – bài đọc 2", questionType: "QUESTION_SET", questionCount: 8, setCount: 1, setSize: 8, childAnswerType: "SINGLE_CHOICE" }),
      ],
      { questionCount: 30, matrix, knowledgeScope: { nodeIds: [], competencyCodes: ["VACT-NN-TA"] } },
    );

  it("mở MT từ mẫu VACT_SUBJECT_ANH: không có bảng Khối lớp và không có nút Thêm điều kiện thêm khối lớp; độ khó nhập ở hai cột Số câu / Tỷ lệ, lưu PERCENT", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "VACT", parts: [wirePart([english(matrixOf({ byGrade: [], byDifficulty: [], ...reference }))])] });
    openStructure("?section=sec-anh");
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    expect(document.querySelector('[data-subject-form="ROWS"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="SET_SOURCE"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="GRADE"]')).toBeNull();
    const difficultySection = screen.getByRole("region", { name: "Độ khó" });
    expect(within(difficultySection).queryByRole("button", { name: "Thêm điều kiện" })).not.toBeInTheDocument();
    const difficulty = dimension("Độ khó");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Nhận biết" }), "20");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Thông hiểu" }), "50");
    await type(user, difficulty.getByRole("textbox", { name: "Tỷ lệ của Vận dụng" }), "30");
    expect(difficulty.getByLabelText("Nhận biết")).toHaveValue("6");
    expect(difficulty.getByLabelText("Thông hiểu")).toHaveValue("15");
    expect(difficulty.getByLabelText("Vận dụng")).toHaveValue("9");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = sectionsOf(putCalls(server)[0]!.body)["sec-anh"]!;
    expect(sent.matrix).toMatchObject({ unit: "PERCENT", byGrade: [] });
    expect((sent.blocks as Wire[])[3]).toMatchObject({ questionType: "QUESTION_SET", questionCount: 7, setCount: 1, setSize: 7 });
    expect((sent.blocks as Wire[])[4]).toMatchObject({ questionType: "QUESTION_SET", questionCount: 8, setCount: 1, setSize: 8 });
  });

  it("mở trực tiếp từ mẫu chuẩn VACT_SUBJECT_ANH vào MT: ẩn Khối lớp và không hiện Nguồn chùm (uniworkos 1766)", async () => {
    const template = rawTemplate("VACT_SUBJECT_ANH");
    const wireParts = template.structure.parts as unknown as Wire[];
    const sectionId = (wireParts[0]!.sections as Wire[])[0]!.id as string;
    boot({ kind: "VACT", parts: wireParts, templates: [template], examOverrides: { templateCode: "VACT_SUBJECT_ANH", scope: "SUBJECT" } });
    openStructure(`?section=${sectionId}`);
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    expect(document.querySelector('[data-subject-form="ROWS"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="GRADE"]')).toBeNull();
    expect(screen.queryByTestId("full-form-notice")).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="SET_SOURCE"]')).toBeNull();
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Thêm điều kiện" })).not.toBeInTheDocument();
  });

  it("bài nháp V-ACT Tiếng Anh cũ dạng dòng (có ma trận và nhãn trên từng dòng) mở thiết lập đầy đủ kèm thông báo, không lỗi", async () => {
    const legacy = wireSection(
      "sec-anh-legacy",
      "ANH",
      [
        wireBlock("old-1", {
          name: "Điền khuyết",
          questionCount: 5,
          tagCodes: ["ANH_HOAN_THANH_CAU"],
          matrix: matrixOf({ byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 3 }, { code: "COMPREHENSION", value: 2 }], ...reference }),
        }),
        wireBlock("old-2", {
          name: "Đọc hiểu – bài đọc 1",
          questionType: "QUESTION_SET",
          questionCount: 7,
          setCount: 1,
          setSize: 7,
          childAnswerType: "SINGLE_CHOICE",
          tagCodes: ["ANH_DOC_HIEU"],
          matrix: matrixOf({ byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 1 }, { code: "COMPREHENSION", value: 4 }, { code: "APPLICATION", value: 2 }], ...reference }),
        }),
      ],
      { questionCount: 12, matrix: null, knowledgeScope: { nodeIds: [], competencyCodes: ["VACT-NN-TA"] } },
    );
    boot({ kind: "VACT", parts: [wirePart([legacy])] });
    openStructure("?section=sec-anh-legacy");
    const notice = await screen.findByTestId("full-form-notice");
    expect(notice).toHaveAttribute("data-reason", "BLOCK_MATRIX");
    expect(document.querySelector('[data-form-kind="MATRIX"]')).toBeNull();
    expect(document.querySelector('[data-subject-form="ROWS"]')).toBeNull();
  });

  it("nhập tỷ lệ (%) ở Cấu trúc thành phần của V-ACT Tiếng Anh tính kèm 50% của hai chùm cố định (7 + 8 / 30)", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "VACT", parts: [wirePart([english()])] });
    openStructure("?section=sec-anh");
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });

    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Điền khuyết" }), "20");
    expect(await screen.findByText("Tổng tỷ lệ 70%, cần 100%")).toBeInTheDocument();
    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Phát hiện lỗi sai" }), "20");
    expect(await screen.findByText("Tổng tỷ lệ 90%, cần 100%")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(putCalls(server)).toHaveLength(0);

    await type(user, screen.getByRole("textbox", { name: "Tỷ lệ của Diễn đạt tương đương" }), "10");
    await waitFor(() => expect(screen.queryByText(/cần 100%/)).not.toBeInTheDocument());
    expect(screen.getByRole("textbox", { name: "Số câu của Điền khuyết" })).toHaveValue("6");
    expect(screen.getByRole("textbox", { name: "Số câu của Phát hiện lỗi sai" })).toHaveValue("6");
    expect(screen.getByRole("textbox", { name: "Số câu của Diễn đạt tương đương" })).toHaveValue("3");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const blocks = sectionsOf(putCalls(server)[0]!.body)["sec-anh"]!.blocks as Wire[];
    expect(blocks.map((item) => item.questionCount)).toEqual([6, 6, 3, 7, 8]);
  });

  it("ẩn khối lớp: sửa độ khó xóa byGrade REFERENCE đã lưu nhưng không xóa âm thầm byGrade REQUIRED", async () => {
    const user = userEvent.setup();
    const withRefGrade = english(matrixOf({ byGrade: [{ code: "GRADE_12", value: 30 }], byDifficulty: [{ code: "RECOGNITION", value: 6 }], ...reference }));
    const { server: serverRef } = boot({ kind: "VACT", parts: [wirePart([withRefGrade])] });
    const first = openStructure("?section=sec-anh");
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    await type(user, dimension("Độ khó").getByLabelText("Nhận biết"), "8");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(serverRef)).toHaveLength(1));
    expect((sectionsOf(putCalls(serverRef)[0]!.body)["sec-anh"]!.matrix as Wire).byGrade).toEqual([]);
    first.unmount();

    const withReqGrade = english(matrixOf({ byGrade: [{ code: "GRADE_12", value: 30 }], byDifficulty: [{ code: "RECOGNITION", value: 6 }], gradeEnforcement: "REQUIRED", difficultyEnforcement: "REFERENCE" }));
    const { server: serverReq } = boot({ kind: "VACT", parts: [wirePart([withReqGrade])] });
    openStructure("?section=sec-anh");
    await screen.findByRole("heading", { level: 3, name: "Cấu trúc thành phần câu hỏi" });
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    await type(user, dimension("Độ khó").getByLabelText("Nhận biết"), "8");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(serverReq)).toHaveLength(1));
    expect(sectionsOf(putCalls(serverReq)[0]!.body)["sec-anh"]!.matrix).toMatchObject({
      gradeEnforcement: "REQUIRED",
      byGrade: [{ code: "GRADE_12", value: 30 }],
    });
  });
});
