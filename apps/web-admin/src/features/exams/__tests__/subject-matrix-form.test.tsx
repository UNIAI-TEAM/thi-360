import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import standardTemplates from "./fixtures/exam-templates-dot3.json";
import { ExamStructureView } from "../components/exam-structure-view";
import { registerMatrixKindSlot } from "../subject-forms/matrix-form";
import { EXAM_ID } from "./fake-exams-server";
import { boot, checkCalls, openStructure, putCalls, requestLog, sectionsOf, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { MATRIX_STRUCTURE_HEADING, matrixOf, rowCountInput, rowSetsInput, rowSetSizeInput, structureInput, wireBcaHistory, wireQdaScience } from "./subject-matrix-harness";

// Danh mục là dữ liệu của lane Nội dung; ở nhánh thật chưa có client, dùng danh mục mẫu.
vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

/**
 * CR-2 & UNI-2776 (MatrixForm v3) trên `StructureEditor` thật với cờ MT của QDA, BCA bật như ở sản phẩm.
 * Phần V-ACT (hai cột %, Tiếng Việt, Toán) ở `subject-matrix-vact.test.tsx`.
 */
const type = async (user: UserEvent, input: HTMLElement, text: string) => {
  await user.clear(input);
  if (text !== "") await user.type(input, text);
};
const openSection = async (section: string, parts: Wire[], kind = "QDA") => {
  const booted = boot({ kind, parts });
  openStructure(`?section=${section}`);
  await screen.findByRole("heading", { level: 2, name: /Cấu trúc câu|Môn/ });
  return booted;
};

const lyParts = (over: Parameters<typeof wireQdaScience>[2] = {}) => [wirePart([wireQdaScience("sec-ly", "LY", over), wireQdaScience("sec-hoa", "HOA")])];

afterEach(() => routerMock.push.mockReset());

describe("MT của QDA, BCA: Cấu trúc thành phần câu hỏi v3 (R-3, UNI-2776)", () => {
  it("mở môn Khoa học thành MT v3: bảng cộng thẳng có Vị trí câu, không còn dòng phụ/banner đảo câu, Khớp 25 câu, không có trường của MD (noRemovedFields)", async () => {
    await openSection("sec-ly", lyParts());
    const structure = (await screen.findByRole("heading", { level: 3, name: MATRIX_STRUCTURE_HEADING })).closest("[data-form-field]") as HTMLElement;
    expect(within(structure).queryByTestId("matrix-shuffle-banner")).not.toBeInTheDocument();
    expect(within(structure).queryByText(/Quy tắc đảo vị trí mặc định:/)).not.toBeInTheDocument();
    expect(within(structure).queryByText(/Khai báo số lượng câu theo từng loại câu hỏi/)).not.toBeInTheDocument();
    expect(within(structure).getByText("1–21")).toBeInTheDocument();
    expect(within(structure).getByText("22–24")).toBeInTheDocument();
    expect(within(structure).getByText("Câu 25")).toBeInTheDocument();
    expect(rowCountInput("sec-ly don")).toHaveValue("21");
    expect(rowSetsInput("sec-ly chum")).toHaveValue("1");
    expect(rowSetSizeInput("sec-ly chum")).toHaveValue("3");
    expect(rowCountInput("sec-ly chum")).toHaveAttribute("readonly");
    expect(rowCountInput("sec-ly chum")).toHaveValue("3");
    expect(rowCountInput("sec-ly dien")).toHaveValue("1");
    expect(within(structure).getByText("Khớp 25 câu")).toBeInTheDocument();
    expect(within(structure).queryByText(/Tóm tắt theo định dạng:/)).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Phạm vi kiến thức" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Khối lớp và độ khó" })).toBeInTheDocument();
    // R-13: không có bảng dạng trả lời, Khai báo/Bỏ, kết hợp, đơn vị đếm, danh sách nhóm cũ, nút thêm nhóm cũ.
    for (const gone of [/Khai chỉ tiêu/, /Thêm nhóm/, /Thêm dạng/, /Lấy phần còn lại/, /Kết hợp/, /Lệnh hỏi/]) expect(screen.queryByText(gone)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Thêm nhóm/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 4, name: /Dạng trả lời/ })).not.toBeInTheDocument();
  });

  it("câu chùm Cố định cỡ tùy ý (2 chùm × 4 câu/chùm = 8) và chuyển sang Linh hoạt cỡ: cộng thẳng, giữ nguyên trường không dẫn xuất trong PUT", async () => {
    const user = userEvent.setup();
    const original = [wirePart([wireBcaHistory()])];
    const { server } = await openSection("sec-su", original, "BCA");
    await type(user, rowSetsInput("Su chum"), "2");
    await type(user, rowSetSizeInput("Su chum"), "4");
    expect(rowCountInput("Su don")).toHaveValue("7");
    expect(rowCountInput("Su chum")).toHaveValue("8");
    const structure = document.querySelector<HTMLElement>('[data-form-field="STRUCTURE"]')!;
    expect(within(structure).getByText("Vượt 5 câu")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const [single, set] = (sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.blocks as Wire[]) as [Wire, Wire];
    expect(single).toMatchObject({ id: "sec-su-single", questionCount: 7, templateGroupCode: "SU_SINGLE" });
    expect(set).toMatchObject({ id: "sec-su-set", setCount: 2, setSize: 4, questionCount: 8, templateGroupCode: "SU_SET", tagCodes: ["SU_TU_LIEU_LICH_SU"] });

    // Chuyển sang Linh hoạt cỡ -> ẩn ô chùm × câu/chùm, mở khóa ô Số câu và lưu setCount/setSize = null.
    await user.click(screen.getByRole("radio", { name: "Linh hoạt cỡ" }));
    expect(screen.queryByRole("textbox", { name: "Số chùm của Su chum" })).not.toBeInTheDocument();
    expect(rowCountInput("Su chum")).not.toHaveAttribute("readonly");
    await type(user, rowCountInput("Su chum"), "3");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    const [, flexSet] = (sectionsOf(putCalls(server)[1]!.body)["sec-su"]!.blocks as Wire[]) as [Wire, Wire];
    expect(flexSet).toMatchObject({ id: "sec-su-set", questionCount: 3, tagCodes: ["SU_TU_LIEU_LICH_SU"] });
    expect(flexSet.setCount ?? null).toBeNull();
    expect(flexSet.setSize ?? null).toBeNull();
  });

  it("fixedSetMinOne & setSizeMinOne: Số chùm 0 hoặc Số câu/chùm 0 báo lỗi tại ô, Lưu không gửi PUT và đặt focus đúng ô", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-su", [wirePart([wireBcaHistory()])], "BCA");
    await type(user, rowSetsInput("Su chum"), "0");
    expect(await screen.findByText("Ít nhất 1 chùm")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(rowSetsInput("Su chum")).toHaveFocus());

    await type(user, rowSetsInput("Su chum"), "1");
    await type(user, rowSetSizeInput("Su chum"), "0");
    expect(await screen.findByText("Ít nhất 1 câu/chùm")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(rowSetSizeInput("Su chum")).toHaveFocus());
  });

  it("thêm dòng loại câu mới (kèm nhãn Chấm tay), đổi tên, đảo thứ tự ↑/↓, xóa dòng giữ tối thiểu 1 dòng và đặt lại Mặc định của môn", async () => {
    const user = userEvent.setup();
    const bcaSuTemplate = {
      code: "BCA_SUBJECT_SU",
      kindCode: "BCA",
      scope: "SUBJECT",
      subjectCode: "SU",
      timing: "SHARED",
      structure: { parts: [wirePart([wireBcaHistory()])] },
      parts: [],
    };
    const { server } = boot({ kind: "BCA", parts: [wirePart([wireBcaHistory()])], templates: [bcaSuTemplate] });
    openStructure("?section=sec-su");
    await screen.findByRole("heading", { level: 2, name: /Cấu trúc câu|Môn/ });

    await user.click(screen.getByRole("button", { name: /Thêm dòng loại câu/ }));
    const essayItem = await screen.findByRole("menuitem", { name: /\+ Tự luận/ });
    expect(within(essayItem).getByText("Chấm tay")).toBeInTheDocument();
    await user.click(essayItem);

    expect(screen.getByText("Tổng cộng (3 dòng thành phần)")).toBeInTheDocument();
    await type(user, screen.getByRole("textbox", { name: "Tên hiển thị dòng 3" }), "Bài luận mở");
    await type(user, rowCountInput("Bài luận mở"), "2");

    // Đưa Bài luận mở lên trên Su chum rồi lưu kiểm tra thứ tự.
    await user.click(screen.getByRole("button", { name: "Đưa dòng Bài luận mở lên trên" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const reordered = sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.blocks as Wire[];
    expect(reordered.map((item) => item.name)).toEqual(["Su don", "Bài luận mở", "Su chum"]);

    // Xóa 2 dòng cho tới khi chỉ còn 1 dòng -> nút xóa dòng cuối bị khóa.
    await user.click(screen.getByRole("button", { name: "Xóa dòng Su don" }));
    await user.click(screen.getByRole("button", { name: "Xóa dòng Su chum" }));
    expect(screen.getByText("Tổng cộng (1 dòng thành phần)")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Xóa dòng Bài luận mở" })).toHaveAttribute("aria-disabled", "true");

    // Khôi phục Mặc định của môn từ template chuẩn -> về lại đúng 2 dòng gốc (Su don 7 + Su chum 3 = 10) kể cả sau khi đã Lưu 3 dòng.
    await user.click(screen.getByRole("button", { name: /Mặc định của môn/ }));
    expect(screen.getByText("Tổng cộng (2 dòng thành phần)")).toBeInTheDocument();
    expect(rowCountInput("Su don")).toHaveValue("7");
    expect(rowCountInput("Su chum")).toHaveValue("3");
  });

  it("công tắc Trộn lẫn giữa các loại câu: bật hiện ⇄ Trộn chung, khóa ↑/↓ và gửi mixBlocks: true; tắt gỡ mixBlocks (không còn banner đảo câu)", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-su", [wirePart([wireBcaHistory()])], "BCA");
    const mixSwitch = screen.getByRole("switch", { name: "Trộn lẫn giữa các loại câu" });
    expect(mixSwitch).not.toBeChecked();

    await user.click(mixSwitch);
    expect(mixSwitch).toBeChecked();
    expect(screen.queryByTestId("matrix-shuffle-banner")).not.toBeInTheDocument();
    expect(screen.getAllByText("⇄ Trộn chung")).toHaveLength(2);
    expect(screen.getByRole("button", { name: "Đưa dòng Su don xuống dưới" })).toHaveAttribute("aria-disabled", "true");
    expect(screen.getByRole("button", { name: "Đưa dòng Su chum lên trên" })).toHaveAttribute("aria-disabled", "true");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.mixBlocks).toBe(true);

    await user.click(mixSwitch);
    expect(mixSwitch).not.toBeChecked();
    expect(screen.queryByTestId("matrix-shuffle-banner")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    expect(sectionsOf(putCalls(server)[1]!.body)["sec-su"]).not.toHaveProperty("mixBlocks");
  });

  it("môn không có chỉ tiêu dạng trả lời và không ma trận giữ nguyên null sau khi sửa Cấu trúc câu", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-ly", lyParts());
    await type(user, structureInput("Điền đáp án"), "2");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = sectionsOf(putCalls(server)[0]!.body)["sec-ly"]!;
    expect(sent.answerQuotas ?? null).toBeNull();
    expect(sent.matrix ?? null).toBeNull();
  });

  it("answerQuotas dạng HSA-B của QDA Toán tính lại đúng dạng khi đổi Điền đáp án", async () => {
    const user = userEvent.setup();
    const toan = wireSection(
      "sec-toan",
      "TOAN",
      [
        wireBlock("t-single", { name: "Trắc nghiệm đơn", questionType: null, questionCount: 32 }),
        wireBlock("t-set", { name: "Chùm", questionType: "QUESTION_SET", setCount: 1, setSize: 3, questionCount: 3 }),
        wireBlock("t-fill", { name: "Trả lời ngắn", questionType: "SHORT_ANSWER", questionCount: 15 }),
      ],
      {
        answerQuotas: {
          unit: "COUNT",
          items: [
            { answerType: "SINGLE_CHOICE", value: 32 },
            { answerType: "SHORT_ANSWER", value: 15 },
            { answerType: "QUESTION_SET", value: 3 },
          ],
        },
      },
    );
    const { server } = await openSection("sec-toan", [wirePart([toan])]);
    await type(user, structureInput("Điền đáp án"), "12");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.answerQuotas).toEqual({
      unit: "COUNT",
      items: [
        { answerType: "SINGLE_CHOICE", value: 32 },
        { answerType: "SHORT_ANSWER", value: 12 },
        { answerType: "QUESTION_SET", value: 3 },
      ],
    });
  });

  it("UNI-3110: dòng Bộ câu hỏi có ô chọn Loại câu con chỉ gồm 3 dạng CHILD_QUESTION_TYPES + Không giới hạn dạng và lưu đúng childAnswerType", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-su", [wirePart([wireBcaHistory()])], "BCA");
    expect(screen.queryByRole("combobox", { name: "Loại câu con của Su don" })).not.toBeInTheDocument();

    const childSelect = screen.getByRole("combobox", { name: "Loại câu con của Su chum" });
    await user.click(childSelect);
    const options = screen.getAllByRole("option").map((item) => item.textContent);
    expect(options).toEqual(["Không giới hạn dạng", "Một đáp án", "Trả lời ngắn", "Đúng/Sai"]);

    await user.click(screen.getByRole("option", { name: "Đúng/Sai" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const [, savedTf] = sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.blocks as Wire[];
    expect(savedTf!.childAnswerType).toBe("TRUE_FALSE");

    await user.click(screen.getByRole("combobox", { name: "Loại câu con của Su chum" }));
    await user.click(screen.getByRole("option", { name: "Trả lời ngắn" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    const [, savedShort] = sectionsOf(putCalls(server)[1]!.body)["sec-su"]!.blocks as Wire[];
    expect(savedShort!.childAnswerType).toBe("SHORT_ANSWER");

    await user.click(screen.getByRole("combobox", { name: "Loại câu con của Su chum" }));
    await user.click(screen.getByRole("option", { name: "Không giới hạn dạng" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(3));
    const [, savedAny] = sectionsOf(putCalls(server)[2]!.body)["sec-su"]!.blocks as Wire[];
    expect(savedAny!.childAnswerType ?? null).toBeNull();
  });

  it("UNI-3110: đổi dòng câu đơn sang Bộ câu hỏi hiện ngay ô Loại câu con; bản tiếng Anh không lọt chữ Việt", async () => {
    const user = userEvent.setup();
    boot({ kind: "BCA", parts: [wirePart([wireBcaHistory()])] });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-su`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: enMessages });

    const setChildSelect = await screen.findByRole("combobox", { name: "Sub-question type of Context question set" });
    await user.click(setChildSelect);
    const enOptions = screen.getAllByRole("option").map((item) => item.textContent);
    expect(enOptions).toEqual(["Any type", "Single choice", "Short answer", "True/False"]);
    await user.click(screen.getByRole("option", { name: "Short answer" }));

    // Đổi dòng câu đơn thành Bộ câu hỏi -> xuất hiện ô chọn loại câu con thứ hai.
    expect(screen.queryByRole("combobox", { name: "Sub-question type of Single-choice questions" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("combobox", { name: "Question type of Single-choice questions" }));
    await user.click(screen.getByRole("option", { name: "Context question set" }));
    expect(screen.getByRole("combobox", { name: "Sub-question type of Context question set (1)" })).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Sub-question type of Context question set (2)" })).toBeInTheDocument();
  });
});

describe("MT của QDA, BCA: khối lớp, độ khó và mức áp dụng (R-4, R-8)", () => {
  it("declaredDimensions: QDA Lý khai 10/10/5 và để trống Vận dụng cao lưu REQUIRED với 3 giá trị; \"Đã khai x/y\"; trống hết ghi mảng rỗng", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-ly", lyParts());
    const difficulty = () => within(screen.getByRole("heading", { level: 4, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement);
    await type(user, difficulty().getByLabelText("Nhận biết"), "10");
    await type(user, difficulty().getByLabelText("Thông hiểu"), "10");
    await type(user, difficulty().getByLabelText("Vận dụng"), "5");
    // 25 = 22 trắc nghiệm + 1 điền... số câu của môn là 25 (21 + 3 + 1); tổng khai 25/25.
    expect(await screen.findByText("Đã khai 25/25")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const matrix = sectionsOf(putCalls(server)[0]!.body)["sec-ly"]!.matrix as Wire;
    expect(matrix.byDifficulty).toEqual([
      { code: "RECOGNITION", value: 10 },
      { code: "COMPREHENSION", value: 10 },
      { code: "APPLICATION", value: 5 },
    ]);
    expect(matrix.byGrade).toEqual([]);
    expect(matrix.difficultyEnforcement ?? "REQUIRED").toBe("REQUIRED");
    expect(matrix.unit).toBe("COUNT");
  });

  it("khai 10/5/5 (tổng 20) vẫn lưu nháp được và hiện \"Đã khai 20/25\"; Kiểm tra báo lệch ở máy chủ", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-ly", lyParts());
    const difficulty = () => within(screen.getByRole("heading", { level: 4, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement);
    await type(user, difficulty().getByLabelText("Nhận biết"), "10");
    await type(user, difficulty().getByLabelText("Thông hiểu"), "5");
    await type(user, difficulty().getByLabelText("Vận dụng"), "5");
    expect(await screen.findByText("Đã khai 20/25")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(checkCalls(server)).toHaveLength(0);
  });

  it("enforcementByKind (UNI-1769): QDA và BCA đều mở công tắc Áp dụng khi sinh đề cho chiều đã khai, chiều trống hiện Chưa khai báo", async () => {
    await openSection("sec-ly", lyParts({ matrix: matrixOf({ byGrade: [{ code: "GRADE_12", value: 25 }] }) }));
    const grade = within(screen.getByRole("heading", { level: 4, name: "Khối lớp" }).closest("[data-form-field]") as HTMLElement);
    const difficulty = within(screen.getByRole("heading", { level: 4, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement);
    expect(grade.getByRole("switch", { name: "Áp dụng khi sinh đề" })).toBeChecked();
    expect(difficulty.getByText("Chưa khai báo")).toBeInTheDocument();
  });

  it("enforcementByKind (UNI-1769): BCA mặc định Tham khảo nhưng vẫn bật/tắt công tắc Áp dụng khi sinh đề", async () => {
    await openSection("sec-toan", [wirePart([wireQdaScience("sec-toan", "TOAN", { matrix: matrixOf({ byGrade: [{ code: "GRADE_12", value: 25 }], gradeEnforcement: "REFERENCE", difficultyEnforcement: "REFERENCE" }) })])], "BCA");
    const grade = within(screen.getByRole("heading", { level: 4, name: "Khối lớp" }).closest("[data-form-field]") as HTMLElement);
    expect(grade.getByRole("switch", { name: "Áp dụng khi sinh đề" })).not.toBeChecked();
  });

  it("MT của QDA không có cột Liên lớp, BCA cũng không; hàng khối lớp có đủ Lớp 10, 11, 12", async () => {
    await openSection("sec-ly", lyParts());
    const grade = within(screen.getByRole("heading", { level: 4, name: "Khối lớp" }).closest("[data-form-field]") as HTMLElement);
    expect(grade.getAllByRole("textbox")).toHaveLength(3);
    expect(grade.queryByLabelText("Liên lớp")).not.toBeInTheDocument();
  });
});

describe("MT: Khoa học của QDA sau UNI-1769 (không còn khóa theo giới hạn mẫu R-12)", () => {
  it("scienceUnlocked: QDA Lý 3 chùm hoặc 0 câu điền đều lưu được, không báo lỗi giới hạn mẫu", async () => {
    const user = userEvent.setup();
    const parts = [wirePart([wireQdaScience("sec-ly", "LY"), wireQdaScience("sec-su", "SU", { fill: 0 })])];
    const { server } = await openSection("sec-ly", parts);
    await type(user, structureInput("Số chùm"), "3");
    await type(user, structureInput("Điền đáp án"), "0");
    expect(screen.queryByText(/Số chùm từ 1 đến 2/)).not.toBeInTheDocument();
    expect(screen.queryByText(/Cần ít nhất 1 câu điền/)).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("giới hạn chỉ áp cho Khoa học QDA: BCA Lý 3 chùm không bị chặn", async () => {
    const user = userEvent.setup();
    const parts = [wirePart([wireQdaScience("sec-ly", "LY")])];
    const { server } = await openSection("sec-ly", parts, "BCA");
    await type(user, structureInput("Số chùm"), "3");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });
});

describe("MT: QDA/BCA/V-ACT dùng quy tắc MAPID giống HSA (UNI-1729, UNI-1731, UNI-1766) & chỉ BCA Sử giữ Nguồn chùm (R-3, R-6)", () => {
  it("UNI-1731: QDA Toán dùng quy tắc MAPID giống HSA, không còn Nguồn chùm hay Phạm vi & chỉ tiêu chủ đề", async () => {
    const user = userEvent.setup();
    await openSection("sec-toan", [wirePart([wireQdaScience("sec-toan", "TOAN")])], "QDA");
    expect(await screen.findByRole("radio", { name: /Theo ma trận MAPID/ })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 3, name: "Phạm vi và chỉ tiêu chủ đề" })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("radio", { name: /Theo ma trận MAPID/ }));
    expect(await screen.findByTestId("mapid-rules-table")).toBeInTheDocument();
  });

  it("UNI-1729 & UNI-3109: BCA Lịch sử dùng quy tắc MAPID thống nhất (không nhánh mạch kiến thức riêng), ẩn Khối lớp và giữ Nguồn chùm chỉ cho Nhãn nguồn", async () => {
    const user = userEvent.setup();
    await openSection("sec-su", [wirePart([wireBcaHistory("sec-su")])], "BCA");
    expect(screen.getByRole("heading", { level: 3, name: "Phạm vi kiến thức" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Độ khó" })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 4, name: "Độ khó" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 4, name: "Nguồn chùm" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Thêm điều kiện" }));
    expect(screen.getByRole("menuitem", { name: /Nhãn nguồn/ })).toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: /Phạm vi MAPID/ })).not.toBeInTheDocument();
  });

  it("bài QDA cũ có knowledgeScope.nodeIds mở lên không bị báo có thay đổi chưa lưu và không tự chuyển sang mapidMode", async () => {
    await openSection(
      "sec-toan",
      [wirePart([wireQdaScience("sec-toan", "TOAN", { section: { knowledgeScope: { nodeIds: ["n-alg"] } } })])],
      "QDA",
    );
    expect(await screen.findByRole("heading", { level: 3, name: "Phạm vi và chỉ tiêu chủ đề" })).toBeInTheDocument();
    expect(screen.queryByText("Có thay đổi chưa lưu")).not.toBeInTheDocument();
  });

  it("môn ẩn khối lớp (BCA Sử): sửa độ khó không xóa âm thầm byGrade REQUIRED đã lưu, nhưng xóa byGrade REFERENCE", async () => {
    const user = userEvent.setup();
    const { server } = await openSection(
      "sec-su",
      [
        wirePart([
          wireBcaHistory("sec-su", {
            matrix: matrixOf({
              byGrade: [{ code: "GRADE_11", value: 4 }, { code: "GRADE_12", value: 6 }],
              gradeEnforcement: "REQUIRED",
              difficultyEnforcement: "REFERENCE",
            }),
          }),
        ]),
      ],
      "BCA",
    );
    const difficulty = within(screen.getByRole("heading", { level: 3, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement);
    await type(user, difficulty.getByLabelText("Nhận biết"), "3");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const saved = sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.matrix as Wire;
    expect(saved.byGrade).toEqual([{ code: "GRADE_11", value: 4 }, { code: "GRADE_12", value: 6 }]);
    expect(saved.gradeEnforcement).toBe("REQUIRED");
  });

  it.each(["SP2E", "SPT"])("UNI-2876: %s Toán thiết lập như HSA: MT với quy tắc MAPID, không Nguồn chùm hay Phạm vi & chỉ tiêu chủ đề; lưu mapidMode", async (kind) => {
    const user = userEvent.setup();
    const toan = wireSection("sec-toan", "TOAN", [
      wireBlock("toan-mot", { name: "Mot dap an", questionCount: 20 }),
      wireBlock("toan-nhieu", { name: "Nhieu dap an", questionType: "MULTIPLE_CHOICE", questionCount: 5 }),
    ]);
    const { server } = await openSection("sec-toan", [wirePart([toan])], kind);
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    expect(screen.queryByText(/thiết lập đầy đủ/)).not.toBeInTheDocument();
    expect(await screen.findByRole("radio", { name: /Theo ma trận MAPID/ })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 3, name: "Phạm vi và chỉ tiêu chủ đề" })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Các dòng lấy câu" })).not.toBeInTheDocument();
    expect(screen.queryByText("Có thay đổi chưa lưu")).not.toBeInTheDocument();
    await user.click(screen.getByRole("radio", { name: /Theo ma trận MAPID/ }));
    expect(await screen.findByTestId("mapid-rules-table")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(sectionsOf(putCalls(server)[0]!.body)["sec-toan"]!.mapidMode).toBe("MATRIX");
  });

  it.each(["SP2E", "SPT"])("UNI-2876: bài %s Toán cũ lưu ở màn sửa dòng mở lên không bị báo thay đổi; dòng có điều kiện riêng thì mở thiết lập đầy đủ", async (kind) => {
    // Phạm vi cấp môn kiểu cũ: vẫn MT, hiện Phạm vi & chỉ tiêu chủ đề như QDA cũ, không tự chuyển sang mapidMode.
    const scoped = wireSection("sec-toan", "TOAN", [wireBlock("toan-mot", { questionCount: 25 })], { knowledgeScope: { nodeIds: ["n-alg"] } });
    const first = boot({ kind, parts: [wirePart([scoped])] });
    const view = openStructure("?section=sec-toan");
    expect(await screen.findByRole("heading", { level: 3, name: "Phạm vi và chỉ tiêu chủ đề" })).toBeInTheDocument();
    expect(screen.queryByText("Có thay đổi chưa lưu")).not.toBeInTheDocument();
    expect(putCalls(first.server)).toHaveLength(0);
    view.unmount();

    // Dòng có phân bố riêng (chỉ màn sửa dòng có): rơi về thiết lập đầy đủ, dữ liệu giữ nguyên.
    const rowMatrix = matrixOf({ byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 5 }], difficultyEnforcement: "REFERENCE" });
    const rich = wireSection("sec-toan", "TOAN", [wireBlock("toan-mot", { questionCount: 25, matrix: rowMatrix })]);
    boot({ kind, parts: [wirePart([rich])] });
    openStructure("?section=sec-toan");
    expect(await screen.findByText(/thiết lập đầy đủ/)).toBeInTheDocument();
    expect(document.querySelector('[data-form-kind="MATRIX"]')).toBeNull();
    expect(screen.queryByText("Có thay đổi chưa lưu")).not.toBeInTheDocument();
  });

  it("mapidRulesFlow: V-ACT Toán mới có hai chế độ MAPID, không còn Phạm vi kiến thức và chỉ tiêu chủ đề; chọn ma trận mới hiện bảng quy tắc", async () => {
    const user = userEvent.setup();
    await openSection("sec-toan", [wirePart([wireQdaScience("sec-toan", "TOAN")])], "VACT");
    expect(await screen.findByRole("radio", { name: "Không giới hạn MAPID" })).toBeChecked();
    expect(screen.queryByRole("radio", { name: /Toàn môn/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 3, name: "Phạm vi và chỉ tiêu chủ đề" })).not.toBeInTheDocument();
    expect(screen.queryByRole("table", { name: /chỉ tiêu chủ đề/i })).not.toBeInTheDocument();
    expect(screen.queryByText("Phần còn lại")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Thêm chỉ tiêu chủ đề" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("radio", { name: "Theo ma trận MAPID" }));
    expect(await screen.findByTestId("mapid-rules-table")).toBeInTheDocument();
  });

  it("bài đã có dòng chỉ tiêu chủ đề hiện bảng sẵn, không hiện nút mở bảng", async () => {
    const quota = { id: "tq-1", name: "Xác suất", nodeIds: [], count: 3, enforcement: "REQUIRED", basis: "QUESTION" };
    await openSection("sec-toan", [wirePart([wireQdaScience("sec-toan", "TOAN", { section: { topicQuotas: [quota] } })])], "VACT");
    expect(await screen.findByRole("heading", { name: /Chỉ tiêu chủ đề/ })).toBeInTheDocument();
    expect(screen.queryByText("Mở bảng số câu tối thiểu theo từng chủ đề.")).not.toBeInTheDocument();
  });

  it("UNI-1766: V-ACT Toán đồng bộ với HSA/QDA/BCA, không hiện Nguồn chùm", async () => {
    await openSection("sec-toan", [wirePart([wireQdaScience("sec-toan", "TOAN", { fill: 0 })])], "VACT");
    expect(screen.queryByRole("heading", { level: 4, name: "Nguồn chùm" })).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="SET_SOURCE"]')).toBeNull();
  });

  it("BCA Sử: Nguồn chùm chỉ hiện ở nhóm chùm; không có điều kiện nào thì hiện dòng trống; menu Thêm điều kiện chỉ có Nhãn nguồn", async () => {
    const user = userEvent.setup();
    const su = wireSection("sec-su", "SU", [
      wireBlock("sec-su-single", { name: "Su don", questionCount: 7 }),
      wireBlock("sec-su-set", { name: "Su chum", questionType: "QUESTION_SET", setCount: 1, setSize: 3, questionCount: 3, tagCodes: [] }),
    ]);
    await openSection("sec-su", [wirePart([su])], "BCA");
    const source = await screen.findByRole("heading", { level: 4, name: "Nguồn chùm" });
    expect(within(source.closest("[data-form-field]") as HTMLElement).getByText(/Chưa có điều kiện/)).toBeInTheDocument();
    await user.click(within(source.closest("[data-form-field]") as HTMLElement).getByRole("button", { name: "Thêm điều kiện" }));
    expect(await screen.findByRole("menuitem", { name: /Nhãn nguồn/ })).toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: /MAPID/ })).not.toBeInTheDocument();
  });

  it("setSourceOnlyTouchesSetGroup: nhãn nguồn của chùm (BCA Sử) chỉ đổi `tagCodes` của nhóm chùm; môn, nhóm đơn và nhóm điền không đổi", async () => {
    const user = userEvent.setup();
    const original = [wirePart([wireQdaScience("sec-su", "SU")])];
    const { server } = await openSection("sec-su", original, "BCA");
    const source = (await screen.findByRole("heading", { level: 4, name: "Nguồn chùm" })).closest("[data-form-field]") as HTMLElement;
    await user.click(within(source).getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: /Nhãn nguồn/ }));
    const tag = await within(source).findAllByRole("checkbox");
    await user.click(tag[0]!);
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const [single, set, fill] = sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.blocks as Wire[];
    const seeded = (original[0]!.sections as Wire[])[0]!.blocks as Wire[];
    expect((set!.tagCodes as string[]).length).toBe(1);
    expect(single).toEqual(expect.objectContaining({ id: seeded[0]!.id, tagCodes: [] }));
    expect(fill).toEqual(expect.objectContaining({ id: seeded[2]!.id, tagCodes: [] }));
    expect(sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.knowledgeScope ?? null).toBeNull();
  });

  it("AD-135: bản en dùng nhãn đã dịch Question sets cho aria-label của MatrixSetSource (BCA Sử), không rò tên Chùm tiếng Việt và giữ nguyên set.name trong payload", async () => {
    const user = userEvent.setup();
    const su = wireQdaScience("sec-su", "SU");
    (su.blocks as Wire[])[1]!.name = "Chùm";
    const { server } = boot({ kind: "BCA", parts: [wirePart([su])] });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-su`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: enMessages });

    const source = (await screen.findByRole("heading", { level: 4, name: "Set source" })).closest("[data-form-field]") as HTMLElement;
    await user.click(within(source).getByRole("button", { name: "Add condition" }));
    await user.click(await screen.findByRole("menuitem", { name: /Source tags/ }));

    const searchInput = within(source).getByRole("searchbox");
    const searchLabel = searchInput.getAttribute("aria-label") ?? "";
    expect(searchLabel).toBe("Search tags of Question sets");
    expect(searchLabel).not.toContain("Chùm");
    expect(searchLabel).not.toMatch(/[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i);

    const tags = await within(source).findAllByRole("checkbox");
    await user.click(tags[0]!);
    const selectedList = within(source).getByRole("list", { name: /Question sets/ });
    expect(selectedList.getAttribute("aria-label")).not.toContain("Chùm");

    // R-18: Nguồn chùm không còn nhánh MAPID.
    await user.click(within(source).getByRole("button", { name: "Add condition" }));
    expect(await screen.findByRole("menuitem", { name: /Source tags/ })).toBeInTheDocument();
    expect(screen.queryByRole("menuitem", { name: /^MAPID/ })).toBeNull();
    await user.keyboard("{Escape}");

    for (const el of source.querySelectorAll("[aria-label]")) {
      expect(el.getAttribute("aria-label")).not.toMatch(/[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i);
    }

    await user.click(screen.getByRole("button", { name: "Continue: Scoring" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const [, savedSet] = sectionsOf(putCalls(server)[0]!.body)["sec-su"]!.blocks as Wire[];
    expect(savedSet!.name).toBe("Chùm");
    expect((savedSet!.tagCodes as string[]).length).toBe(1);
  });
});

describe("MT: chỗ gắn theo kỳ (ADV:CR-2:2; R-3, R-15)", () => {
  const slotBlock = () => <section data-testid="kind-slot" aria-label="Phần thử theo kỳ" />;

  it("slot trước Cấu trúc câu: phần thử đứng trên khối Cấu trúc câu, gỡ đăng ký khôi phục", async () => {
    const unregister = registerMatrixKindSlot("QDA", slotBlock, { placement: "before-structure" });
    try {
      await openSection("sec-ly", lyParts());
      const slot = screen.getByTestId("kind-slot");
      const structure = document.querySelector<HTMLElement>('[data-form-field="STRUCTURE"]');
      expect(structure).not.toBeNull();
      expect(slot.compareDocumentPosition(structure!) & Node.DOCUMENT_POSITION_FOLLOWING).not.toBe(0);
    } finally {
      unregister();
    }
    await openSection("sec-hoa", lyParts());
    expect(screen.queryByTestId("kind-slot")).toBeNull();
  });

  it("slot không tuỳ chọn giữ vị trí mặc định: đứng sau Cấu trúc câu, trước Khối lớp và Độ khó", async () => {
    const unregister = registerMatrixKindSlot("QDA", slotBlock);
    try {
      await openSection("sec-ly", lyParts());
      const slot = screen.getByTestId("kind-slot");
      const structure = document.querySelector<HTMLElement>('[data-form-field="STRUCTURE"]');
      const distribution = screen.getByRole("heading", { level: 4, name: "Độ khó" }).closest("[data-form-field]");
      expect(slot.compareDocumentPosition(structure!) & Node.DOCUMENT_POSITION_PRECEDING).not.toBe(0);
      expect(distribution!.compareDocumentPosition(slot) & Node.DOCUMENT_POSITION_PRECEDING).not.toBe(0);
    } finally {
      unregister();
    }
  });
});

describe("MT: bàn phím và focus (CR-2 AC-10; R1-3, R1-6)", () => {
  it("chế độ MAPID bằng bàn phím: mũi tên chọn Theo ma trận MAPID, bảng quy tắc hiện, Enter ở Thêm quy tắc mở hộp thoại", async () => {
    const user = userEvent.setup();
    await openSection("sec-toan", [wirePart([wireQdaScience("sec-toan", "TOAN")])], "VACT");
    (await screen.findByRole("radio", { name: "Không giới hạn MAPID" })).focus();
    await user.keyboard("{ArrowDown}");
    expect(screen.getByRole("radio", { name: "Theo ma trận MAPID" })).toBeChecked();
    (await screen.findByTestId("mapid-rule-add")).focus();
    await user.keyboard("{Enter}");
    expect(await screen.findByRole("dialog", { name: "Thêm quy tắc" })).toBeInTheDocument();
  });

  it("Nguồn chùm bằng bàn phím (BCA Sử): Enter mở menu tại Nhãn nguồn (mục duy nhất), Enter chọn; mục Nhãn nguồn hiện, menu đóng và focus về nút Thêm điều kiện", async () => {
    const user = userEvent.setup();
    await openSection("sec-su", [wirePart([wireQdaScience("sec-su", "SU", { fill: 0 })])], "BCA");
    const source = (await screen.findByRole("heading", { level: 4, name: "Nguồn chùm" })).closest("[data-form-field]") as HTMLElement;
    const trigger = within(source).getByRole("button", { name: "Thêm điều kiện" });
    trigger.focus();
    await user.keyboard("{Enter}");
    expect(await screen.findByRole("menuitem", { name: /Nhãn nguồn/ })).toHaveFocus();
    expect(screen.getAllByRole("menuitem")).toHaveLength(1);
    await user.keyboard("{Enter}");
    expect(await within(source).findByRole("heading", { level: 5, name: "Nhãn nguồn" })).toBeInTheDocument();
    expect(source.querySelector('[data-condition="MAPID"]')).toBeNull();
    await waitFor(() => expect(screen.queryByRole("menu")).not.toBeInTheDocument());
    await waitFor(() => expect(trigger).toHaveFocus());
  });

  it("ô lớp gõ sai: Lưu không gửi PUT và đặt focus vào chính ô đó", async () => {
    const user = userEvent.setup();
    const { server } = await openSection("sec-ly", lyParts());
    const grade = within(screen.getByRole("heading", { level: 4, name: "Khối lớp" }).closest("[data-form-field]") as HTMLElement);
    await type(user, grade.getByLabelText("Lớp 12"), "abc");
    expect(await grade.findByRole("alert")).toHaveTextContent("Nhập một số không âm.");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(grade.getByLabelText("Lớp 12")).toHaveFocus());
  });
});

describe("MT: số request lúc mở (FTM mục 9, plan B4; CR-2 AC-11)", () => {
  it("noExtraRequestsOnOpen: mở môn MT không gọi nhiều request hơn MD của cùng môn, cùng fixture", async () => {
    const opened = async (sets: number) => {
      const parts = [wirePart([wireQdaScience("sec-ly", "LY", { sets }), wireQdaScience("sec-hoa", "HOA")])];
      const { server } = boot({ kind: "QDA", parts });
      const view = openStructure("?section=sec-ly");
      await screen.findByRole("heading", { level: 2, name: /Môn|Vật|LY|Lý/ });
      await waitFor(() => expect(screen.queryByText(/Đang tải/)).not.toBeInTheDocument());
      const log = requestLog(server).toSorted();
      view.unmount();
      return log;
    };
    const withMatrix = await opened(1);
    const withDefault = await opened(3);
    const remaining = [...withDefault];
    for (const line of withMatrix) {
      const at = remaining.indexOf(line);
      expect(at, `MT gọi request MD không gọi: ${line}`).toBeGreaterThanOrEqual(0);
      remaining.splice(at, 1);
    }
  });
});

describe("BCA Tiếng Anh MT, không khai khối lớp (uniworkos 1729)", () => {
  const rawTemplate = (code: string) => standardTemplates.templates.find((item) => item.code === code)!;

  it("mở trực tiếp từ mẫu chuẩn BCA_SUBJECT_ANH vào MT: ẩn Khối lớp, độ khó 1 cột Số câu kèm chip Chỉ đối chiếu và công tắc tắt mặc định, không có Nguồn chùm", async () => {
    const template = rawTemplate("BCA_SUBJECT_ANH");
    const wireParts = template.structure.parts as unknown as Wire[];
    const sectionId = (wireParts[0]!.sections as Wire[])[0]!.id as string;
    boot({ kind: "BCA", parts: wireParts, templates: [template], examOverrides: { templateCode: "BCA_SUBJECT_ANH", scope: "SUBJECT" } });
    openStructure(`?section=${sectionId}`);
    await screen.findByRole("heading", { level: 3, name: MATRIX_STRUCTURE_HEADING });
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    expect(document.querySelector('[data-subject-form="ROWS"]')).toBeNull();
    expect(screen.queryByTestId("full-form-notice")).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).not.toBeInTheDocument();
    expect(document.querySelector('[data-form-field="GRADE"]')).toBeNull();
    expect(document.querySelector('[data-form-field="SET_SOURCE"]')).toBeNull();

    const difficultySection = screen.getByRole("region", { name: "Độ khó" });
    expect(within(difficultySection).queryByRole("button", { name: "Thêm điều kiện" })).not.toBeInTheDocument();
    const difficulty = within(screen.getByRole("heading", { level: 3, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement);
    expect(difficulty.getByText("Chỉ đối chiếu")).toBeInTheDocument();
    expect(difficulty.getByRole("switch", { name: "Áp dụng khi sinh đề" })).not.toBeChecked();
    expect(difficulty.queryByRole("textbox", { name: /Tỷ lệ của/ })).not.toBeInTheDocument();
  });

  it("BCA Tiếng Anh MT: hiển thị đủ 5 dòng (1+1+8 đơn, 2 chùm 1×5), sửa độ khó lưu COUNT với byGrade rỗng và mức Tham khảo", async () => {
    const user = userEvent.setup();
    const bcaEnglish = wireSection(
      "sec-bca-anh",
      "ANH",
      [
        wireBlock("bca-pron", { name: "Phát âm", questionCount: 1, requiredPointsPerQuestion: 0.75 }),
        wireBlock("bca-stress", { name: "Trọng âm", questionCount: 1, requiredPointsPerQuestion: 0.75 }),
        wireBlock("bca-grammar", { name: "Từ vựng và ngữ pháp", questionCount: 8, requiredPointsPerQuestion: 0.75 }),
        wireBlock("bca-cloze", { name: "Đọc điền", questionType: "QUESTION_SET", questionCount: 5, setCount: 1, setSize: 5, childAnswerType: "SINGLE_CHOICE", requiredPointsPerQuestion: 0.75 }),
        wireBlock("bca-reading", { name: "Đọc hiểu", questionType: "QUESTION_SET", questionCount: 5, setCount: 1, setSize: 5, childAnswerType: "SINGLE_CHOICE", requiredPointsPerQuestion: 0.75 }),
      ],
      {
        questionCount: 20,
        matrix: matrixOf({
          byGrade: [],
          byDifficulty: [
            { code: "RECOGNITION", value: 3 },
            { code: "COMPREHENSION", value: 9 },
            { code: "APPLICATION", value: 8 },
            { code: "HIGH_APPLICATION", value: 0 },
          ],
          gradeEnforcement: "REFERENCE",
          difficultyEnforcement: "REFERENCE",
        }),
      },
    );
    const { server } = boot({ kind: "BCA", parts: [wirePart([bcaEnglish])] });
    openStructure("?section=sec-bca-anh");
    await screen.findByRole("heading", { level: 3, name: MATRIX_STRUCTURE_HEADING });
    expect(document.querySelectorAll("[data-matrix-row]")).toHaveLength(5);
    expect(screen.getByRole("textbox", { name: "Số câu của Phát âm" })).toHaveValue("1");
    expect(screen.getByRole("textbox", { name: "Số câu của Trọng âm" })).toHaveValue("1");
    expect(screen.getByRole("textbox", { name: "Số câu của Từ vựng và ngữ pháp" })).toHaveValue("8");
    expect(screen.getByRole("textbox", { name: "Số câu của Đọc điền" })).toHaveValue("5");
    expect(screen.getByRole("textbox", { name: "Số câu của Đọc hiểu" })).toHaveValue("5");
    const difficulty = within(screen.getByRole("heading", { level: 3, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement);
    expect(difficulty.getByLabelText("Nhận biết")).toHaveValue("3");
    expect(difficulty.getByLabelText("Thông hiểu")).toHaveValue("9");
    expect(difficulty.getByLabelText("Vận dụng")).toHaveValue("8");
    expect(difficulty.getByLabelText("Vận dụng cao")).toHaveValue("0");

    await type(user, difficulty.getByLabelText("Nhận biết"), "4");
    await type(user, difficulty.getByLabelText("Thông hiểu"), "8");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const sent = sectionsOf(putCalls(server)[0]!.body)["sec-bca-anh"]!;
    expect(sent.matrix).toMatchObject({
      unit: "COUNT",
      byGrade: [],
      byDifficulty: [
        { code: "RECOGNITION", value: 4 },
        { code: "COMPREHENSION", value: 8 },
        { code: "APPLICATION", value: 8 },
        { code: "HIGH_APPLICATION", value: 0 },
      ],
      gradeEnforcement: "REFERENCE",
      difficultyEnforcement: "REFERENCE",
    });
    expect((sent.blocks as Wire[])).toHaveLength(5);
    expect((sent.blocks as Wire[])[3]).toMatchObject({ questionType: "QUESTION_SET", questionCount: 5, setCount: 1, setSize: 5 });
    expect((sent.blocks as Wire[])[4]).toMatchObject({ questionType: "QUESTION_SET", questionCount: 5, setCount: 1, setSize: 5 });
  });

  it("bài nháp BCA Tiếng Anh cũ dạng dòng (còn nhãn trên từng dòng) mở thiết lập đầy đủ kèm thông báo, không lỗi", async () => {
    const legacy = wireSection(
      "sec-bca-anh-legacy",
      "ANH",
      [
        wireBlock("old-pron", { name: "Phát âm", questionCount: 1, requiredPointsPerQuestion: 0.75, tagCodes: ["ANH_PHAT_AM"] }),
        wireBlock("old-reading", {
          name: "Đọc hiểu",
          questionType: "QUESTION_SET",
          questionCount: 5,
          setCount: 1,
          setSize: 5,
          childAnswerType: "SINGLE_CHOICE",
          requiredPointsPerQuestion: 0.75,
          tagCodes: ["ANH_DOC_HIEU"],
        }),
      ],
      { questionCount: 6, matrix: matrixOf({ byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 2 }, { code: "COMPREHENSION", value: 4 }], gradeEnforcement: "REFERENCE", difficultyEnforcement: "REFERENCE" }) },
    );
    boot({ kind: "BCA", parts: [wirePart([legacy])] });
    openStructure("?section=sec-bca-anh-legacy");
    const notice = await screen.findByTestId("full-form-notice");
    expect(notice).toHaveAttribute("data-reason", "BLOCK_SCOPE_OR_TAGS");
    expect(document.querySelector('[data-form-kind="MATRIX"]')).toBeNull();
    expect(document.querySelector('[data-subject-form="ROWS"]')).toBeNull();
  });
});

describe("MT giống HSA cho SP2E, SPT, THPTQG, H-SCA (uniworkos 1760, 1761)", () => {
  it("SP2E Lịch sử mở MT như HSA: có bảng thành phần, MAPID, ẩn Khối lớp; nhập Độ khó mặc định Bắt buộc nhưng công tắc mở cho phép đổi sang Chỉ đối chiếu (không khóa theo mẫu)", async () => {
    const user = userEvent.setup();
    const parts = [
      wirePart([wireSection("sec-su-p1", "SU", [wireBlock("su-sc", { name: "Một đáp án", questionType: "SINGLE_CHOICE", questionCount: 26, requiredPointsPerQuestion: 0.2 })], { questionCount: 26 })], { id: "p1", name: "Phần I · Trắc nghiệm", questionCount: 26 }),
      wirePart([wireSection("sec-su-p2", "SU", [wireBlock("su-tf", { name: "Đúng/Sai", questionType: "TRUE_FALSE", questionCount: 6, requiredPointsPerQuestion: 0.8 })], { questionCount: 6 })], { id: "p2", order: 2, name: "Phần II · Đúng/Sai", questionCount: 6 }),
    ];
    const { server } = await openSection("sec-su-p1", parts, "SP2E");
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    expect(screen.getByRole("heading", { level: 3, name: MATRIX_STRUCTURE_HEADING })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "Không giới hạn MAPID" })).toBeChecked();
    expect(screen.queryByRole("heading", { level: 4, name: "Khối lớp" })).toBeNull();
    const diffSection = screen.getByRole("heading", { level: 3, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement;
    expect(within(diffSection).getByText("Chưa khai báo")).toBeInTheDocument();
    await type(user, within(diffSection).getByLabelText("Nhận biết"), "10");
    const applySwitch = within(diffSection).getByRole("switch", { name: "Áp dụng khi sinh đề" });
    expect(applySwitch).toBeChecked();
    await user.click(applySwitch);
    expect(applySwitch).not.toBeChecked();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(sectionsOf(putCalls(server)[0]!.body)["sec-su-p1"]!.matrix).toMatchObject({
      mode: "SEPARATE",
      unit: "COUNT",
      difficultyEnforcement: "REFERENCE",
      byDifficulty: [{ code: "RECOGNITION", value: 10 }],
    });
  });

  it.each([
    ["THPTQG", "TOAN", [wireBlock("tf", { name: "Đúng/Sai", questionType: "TRUE_FALSE", questionCount: 4, requiredPointsPerQuestion: 1 })]],
    ["HSCA", "TOAN", [wireBlock("sc", { name: "Chọn một", questionType: "SINGLE_CHOICE", questionCount: 20 }), wireBlock("mc", { name: "Chọn nhiều", questionType: "MULTIPLE_CHOICE", questionCount: 5 })]],
    ["SPT", "LY", [wireBlock("sa", { name: "Trả lời ngắn", questionType: "SHORT_ANSWER", questionCount: 4 }), wireBlock("es", { name: "Tự luận", questionType: "ESSAY", questionCount: 2, omitted: true })]],
  ] as const)("%s %s mở MT có MAPID, Khối lớp và Độ khó mở công tắc Áp dụng khi sinh đề như HSA (UNI-1769)", async (kind, subject, blocks) => {
    const user = userEvent.setup();
    await openSection("sec-x", [wirePart([wireSection("sec-x", subject, [...blocks])])], kind);
    expect(document.querySelector('[data-form-kind="MATRIX"]')).not.toBeNull();
    expect(screen.getByRole("heading", { level: 3, name: MATRIX_STRUCTURE_HEADING })).toBeInTheDocument();
    expect(screen.getByRole("radio", { name: "Không giới hạn MAPID" })).toBeChecked();
    expect(screen.getByRole("heading", { level: 4, name: "Khối lớp" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 4, name: "Độ khó" })).toBeInTheDocument();
    expect(screen.getAllByText("Chưa khai báo")).toHaveLength(2);
    const diffSection = screen.getByRole("heading", { level: 4, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement;
    await type(user, within(diffSection).getByLabelText("Nhận biết"), "2");
    expect(within(diffSection).getByRole("switch", { name: "Áp dụng khi sinh đề" })).toBeChecked();
  });

  it("H-SCA mẫu đối chiếu lưu REFERENCE giữ nguyên REFERENCE khi sửa ô, không tự ép sang REQUIRED", async () => {
    const user = userEvent.setup();
    const sampleSection = wireSection(
      "sec-hsca",
      "TOAN",
      [wireBlock("sc", { name: "Trắc nghiệm chọn một", questionType: "SINGLE_CHOICE", questionCount: 20 }), wireBlock("mc", { name: "Trắc nghiệm chọn nhiều", questionType: "MULTIPLE_CHOICE", questionCount: 5 })],
      {
        questionCount: 25,
        matrix: {
          mode: "SEPARATE",
          unit: "COUNT",
          basis: "QUESTION",
          gradeEnforcement: "REFERENCE",
          difficultyEnforcement: "REFERENCE",
          byGrade: [],
          byDifficulty: [{ code: "RECOGNITION", value: 9 }, { code: "COMPREHENSION", value: 11 }, { code: "APPLICATION", value: 5 }],
        },
      },
    );
    const { server } = await openSection("sec-hsca", [wirePart([sampleSection])], "HSCA");
    const diffSection = screen.getByRole("heading", { level: 4, name: "Độ khó" }).closest("[data-form-field]") as HTMLElement;
    expect(within(diffSection).getByRole("switch", { name: "Áp dụng khi sinh đề" })).not.toBeChecked();
    await type(user, within(diffSection).getByLabelText("Nhận biết"), "10");
    expect(within(diffSection).getByRole("switch", { name: "Áp dụng khi sinh đề" })).not.toBeChecked();
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(sectionsOf(putCalls(server)[0]!.body)["sec-hsca"]!.matrix).toMatchObject({
      difficultyEnforcement: "REFERENCE",
      byDifficulty: [{ code: "RECOGNITION", value: 10 }, { code: "COMPREHENSION", value: 11 }, { code: "APPLICATION", value: 5 }],
    });
  });

  it("bài nháp cũ dạng dòng (có ma trận cấp dòng) của THPTQG Lý mở MD kèm FullFormNotice không lỗi", async () => {
    const legacy = wireSection("sec-ly", "LY", [
      wireBlock("ly-1", {
        name: "Một đáp án",
        questionCount: 18,
        matrix: { mode: "SEPARATE", unit: "COUNT", cells: [], byGrade: [], byDifficulty: [{ code: "RECOGNITION", value: 8 }] },
      }),
    ]);
    boot({ kind: "THPTQG", parts: [wirePart([legacy])] });
    openStructure("?section=sec-ly");
    const notice = await screen.findByTestId("full-form-notice");
    expect(notice).toHaveAttribute("data-reason", "BLOCK_MATRIX");
    expect(document.querySelector('[data-form-kind="MATRIX"]')).toBeNull();
  });
});
