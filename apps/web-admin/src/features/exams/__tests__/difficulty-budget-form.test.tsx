import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { useContentReference } from "@/features/content/queries";
import { issueStructureHref } from "../check";
import { useIssueText } from "../components/exam-review-shared";
import { ExamStructureView } from "../components/exam-structure-view";
import { mapIssue } from "../review-api";
import { EXAM_ID } from "./fake-exams-server";
import { boot, openStructure, putCalls, sectionsOf, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { hsaLiteratureSection, oneSection } from "./subject-row-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

/** R-16 (UNI-2915 AC-A1..A6): ô nhập độ khó của dòng và của môn ở DS, MD, MT; lỗi cần xử lý và đích của nó. */
const NB = "RECOGNITION";
const TH = "COMPREHENSION";
const VDC = "HIGH_APPLICATION";
const byDifficulty = (values: Record<string, number>, over: Wire = {}): Wire => ({
  mode: "SEPARATE",
  unit: "COUNT",
  cells: [],
  byGrade: [],
  byDifficulty: Object.entries(values).map(([code, value]) => ({ code, value })),
  ...over,
});

/** Văn HSA 50 câu: môn NB 10, TH 40; van-1 NB 2, van-4 NB 6. */
function literature(subject: Record<string, number> | null = { [NB]: 10, [TH]: 40 }, rows: Record<string, Record<string, number>> = { "van-1": { [NB]: 2 }, "van-4": { [NB]: 6 } }): Wire[] {
  const base = hsaLiteratureSection();
  const blocks = (base.blocks as Wire[]).map((item) => (rows[item.id as string] ? { ...item, matrix: byDifficulty(rows[item.id as string]!) } : item));
  return oneSection({ ...base, blocks, matrix: subject ? byDifficulty(subject) : null });
}

/** Toán HSA: dòng có ma trận riêng nên mở bằng MD. */
const toanMd = (subject: Record<string, number>, rows: Array<Record<string, number>>) =>
  oneSection(
    wireSection("sec-toan", "TOAN", rows.map((row, index) => wireBlock(`t${index + 1}`, { name: `Toan ${index + 1}`, matrix: byDifficulty(row) })), {
      matrix: byDifficulty(subject, { byGrade: [{ code: "GRADE_12", value: rows.length * 10 }] }),
    }),
  );

const inRow = (id: string) => within(document.querySelector<HTMLElement>(`[data-form-row-editor="${id}"]`)!);
const rowCell = (id: string) => inRow(id).getByRole("textbox", { name: /Nhận biết · số câu/ });
const openRow = async (user: UserEvent, id: string) => {
  await screen.findByRole("heading", { name: "Các dòng lấy câu" });
  await user.click(within(document.querySelector<HTMLElement>(`[data-form-row="${id}"]`)!).getByRole("button", { name: /Sửa dòng/ }));
};
const retype = async (user: UserEvent, cell: HTMLElement, text: string) => {
  await user.tripleClick(cell);
  await user.keyboard(text);
};
const save = (user: UserEvent) => user.click(screen.getByRole("button", { name: "Tiếp tục: Thiết lập điểm" }));
const difficultyOf = (matrix: unknown) => Object.fromEntries((matrix as { byDifficulty: Array<{ code: string; value: number }> }).byDifficulty.map((item) => [item.code, item.value]));

const EXCEEDED_ROW = "Nhận biết: môn có 10 câu, các dòng đã chia 11 câu.";

describe("AC-A1 ô độ khó của dòng", () => {
  it("DS: hiện số còn lại, không nhận giá trị vượt, giữ chữ đã gõ, chặn lưu; sửa xuống thì lưu được", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature() });
    openStructure("?section=sec-van");
    await openRow(user, "van-1");
    expect(inRow("van-1").getByText("Còn lại 4 câu")).toBeInTheDocument();

    await retype(user, rowCell("van-1"), "5");
    expect(rowCell("van-1")).toHaveValue("5");
    expect(rowCell("van-1")).toHaveAccessibleDescription(expect.stringContaining(EXCEEDED_ROW));
    expect(rowCell("van-1")).toBeInvalid();
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
    expect(rowCell("van-1")).toHaveFocus();

    await retype(user, rowCell("van-1"), "4");
    expect(screen.queryByText(EXCEEDED_ROW)).toBeNull();
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const saved = (sectionsOf(putCalls(server)[0]!.body)["sec-van"]!.blocks as Wire[])[0]!;
    expect(difficultyOf(saved.matrix)[NB]).toBe(4);
  });

  it("DS: đóng rồi mở lại màn sửa dòng vẫn thấy chữ đã gõ và lỗi; kiểm tra nhanh đưa về đúng ô", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: literature() });
    openStructure("?section=sec-van");
    await openRow(user, "van-1");
    await retype(user, rowCell("van-1"), "5");
    await user.click(screen.getByRole("button", { name: "Về danh sách" }));
    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const result = await screen.findByTestId("structure-quick-check-result");
    const item = within(result).getByText(/Nhận biết/).closest("li")!;
    await user.click(within(item).getByRole("button", { name: "Đến vị trí cần sửa" }));
    await waitFor(() => expect(rowCell("van-1")).toHaveFocus());
    expect(rowCell("van-1")).toHaveValue("5");
    expect(screen.getByText(EXCEEDED_ROW)).toBeInTheDocument();
  });

  it("DS: dòng khác giảm xuống thì chữ đang bị từ chối thành hợp lệ và được ghi khi mở lại ô", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature() });
    openStructure("?section=sec-van");
    await openRow(user, "van-1");
    await retype(user, rowCell("van-1"), "5");
    await openRow(user, "van-4");
    await retype(user, rowCell("van-4"), "3");
    await openRow(user, "van-1");
    await waitFor(() => expect(screen.queryByText(EXCEEDED_ROW)).toBeNull());
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const saved = (sectionsOf(putCalls(server)[0]!.body)["sec-van"]!.blocks as Wire[])[0]!;
    expect(difficultyOf(saved.matrix)[NB]).toBe(5);
  });

  it("DS: bỏ điều kiện Độ khó của dòng bỏ luôn chữ đang bị từ chối", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature() });
    openStructure("?section=sec-van");
    await openRow(user, "van-1");
    await retype(user, rowCell("van-1"), "5");
    await user.click(inRow("van-1").getByRole("button", { name: /^(Bỏ|Xóa).*Độ khó/ }));
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("MD: màn nhóm hiện số còn lại, chặn giá trị vượt và chặn lưu", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: toanMd({ [NB]: 10, [TH]: 10 }, [{ [NB]: 4, [TH]: 6 }, { [NB]: 6, [TH]: 4 }]) });
    openStructure("?block=t1");
    await user.click(await screen.findByText(/^(Chỉ tiêu|Ma trận).*riêng/));
    const cell = () => screen.getByRole("textbox", { name: /Nhận biết · số câu/ });
    expect(document.querySelector(`[data-form-field="DIFFICULTY:${NB}"]`)).toHaveTextContent("Còn lại 4 câu");
    await retype(user, cell(), "5");
    expect(cell()).toHaveValue("5");
    expect(cell()).toHaveAccessibleDescription(expect.stringContaining(EXCEEDED_ROW));
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
    await retype(user, cell(), "3");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("DS en: số còn lại và lỗi bằng tiếng Anh", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: literature() });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-van`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    await screen.findByRole("heading", { name: "Question rows" });
    await user.click(within(document.querySelector<HTMLElement>('[data-form-row="van-1"]')!).getByRole("button", { name: /Edit row/ }));
    expect(inRow("van-1").getByText("4 questions left")).toBeInTheDocument();
    const cell = inRow("van-1").getAllByRole("textbox", { name: /· / })[0]!;
    await retype(user, cell, "5");
    expect(cell).toHaveAccessibleDescription(expect.stringMatching(/: the subject has 10 questions, the rows use 11\./));
  });
});

describe("AC-A2 ô độ khó của môn", () => {
  const subjectCell = () => screen.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu", hidden: true });

  it("DS: hiện tổng các dòng, không nhận giá trị nhỏ hơn tổng, giữ chữ đã gõ, chặn lưu", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature() });
    openStructure("?section=sec-van");
    await user.click(await screen.findByText("Phân bổ đối chiếu"));
    expect(document.querySelector(`[data-reference-block] [data-form-field="DIFFICULTY:${NB}"]`)).toHaveTextContent("Các dòng đã chia 8 câu");
    await retype(user, subjectCell(), "7");
    expect(subjectCell()).toHaveValue("7");
    expect(subjectCell()).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 7 câu, các dòng đã chia 8 câu."));
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
    await waitFor(() => expect(subjectCell()).toHaveFocus());
    await retype(user, subjectCell(), "8");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(difficultyOf(sectionsOf(putCalls(server)[0]!.body)["sec-van"]!.matrix)[NB]).toBe(8);
  });

  it("DS ca của BA: dòng NB 5, gõ môn VDC 50 bị từ chối và nêu mức Nhận biết", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: literature(null, { "van-1": { [NB]: 5 } }) });
    openStructure("?section=sec-van");
    await user.click(await screen.findByText("Phân bổ đối chiếu"));
    const cell = screen.getByRole("textbox", { name: "Độ khó: Vận dụng cao, số câu" });
    await retype(user, cell, "50");
    expect(cell).toHaveValue("50");
    expect(cell).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 0 câu, các dòng đã chia 5 câu."));
  });

  it("DS theo tỷ lệ: đủ 100% mà quy ra số câu nhỏ hơn tổng các dòng thì từ chối", async () => {
    const user = userEvent.setup();
    const row = wireBlock("r1", { name: "Dong 1", questionCount: 10, matrix: byDifficulty({ [NB]: 8 }) });
    // Kỳ còn nhập tỷ lệ ở môn DS ẩn lớp: V-SAT Địa lí (SPT bỏ nhập tỷ lệ từ uniworkos 1760).
    const { server } = boot({
      kind: "VSAT",
      parts: oneSection(wireSection("sec-su", "DIA", [row, wireBlock("r2", { name: "Dong 2" })], { matrix: byDifficulty({ [NB]: 50 }, { unit: "PERCENT", difficultyEnforcement: "REFERENCE" }) })),
    });
    openStructure("?section=sec-su");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    const high = screen.getByRole("textbox", { name: "Độ khó: Vận dụng cao, tỷ lệ", hidden: true });
    await retype(user, screen.getByRole("textbox", { name: "Độ khó: Nhận biết, tỷ lệ", hidden: true }), "30");
    await retype(user, high, "70");
    expect(high).toHaveValue("70");
    expect(high).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 6 câu, các dòng đã chia 8 câu."));
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
  });

  it("DS kết hợp: so tổng cột độ khó", async () => {
    const user = userEvent.setup();
    const row = wireBlock("r1", { name: "Dong 1", questionCount: 10, matrix: byDifficulty({ [NB]: 8 }) });
    const cells = [
      { gradeCode: "GRADE_11", difficultyCode: NB, value: 4 },
      { gradeCode: "GRADE_12", difficultyCode: NB, value: 6 },
      { gradeCode: "GRADE_12", difficultyCode: TH, value: 10 },
    ];
    boot({
      kind: "VSAT",
      parts: oneSection(wireSection("sec-ly", "LY", [row, wireBlock("r2", { name: "Dong 2" })], { matrix: byDifficulty({}, { mode: "COMBINED", cells, byDifficulty: [], gradeEnforcement: "REFERENCE", difficultyEnforcement: "REFERENCE" }) })),
    });
    openStructure("?section=sec-ly");
    await user.click(await screen.findByText("Phân bổ đối chiếu"));
    const cell = screen.getByRole("textbox", { name: /Lớp 12 × Nhận biết/ });
    await retype(user, cell, "3");
    expect(cell).toHaveValue("3");
    expect(cell).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 7 câu, các dòng đã chia 8 câu."));
  });

  // jsdom không đo bề rộng: khóa các lớp làm dòng phụ không góp bề rộng cho cột, kể cả khi tiêu đề không xuống dòng.
  it.each([
    ["DS", {}],
    ["MD", { byCompetency: [{ code: "HSA_TH", value: 10 }] }],
  ])("%s kết hợp: dòng phụ ở tiêu đề cột không nới bề rộng cột (T-7)", async (form, extra) => {
    const user = userEvent.setup();
    const cells = [{ gradeCode: "GRADE_12", difficultyCode: NB, value: 10 }];
    const matrix = byDifficulty({}, { mode: "COMBINED", cells, byDifficulty: [], gradeEnforcement: "REFERENCE", difficultyEnforcement: "REFERENCE" });
    const row = wireBlock("r1", { name: "Dong 1", questionCount: 10, matrix: { ...byDifficulty({ [NB]: 8 }), ...extra } });
    boot({ kind: "VSAT", parts: oneSection(wireSection("sec-ly", "LY", [row, wireBlock("r2", { name: "Dong 2" })], { matrix })) });
    openStructure("?section=sec-ly");
    if (form === "DS") await user.click(await screen.findByText("Phân bổ đối chiếu"));
    const header = await screen.findByRole("columnheader", { name: /^Nhận biết/ });
    expect(within(header).getByText("Các dòng đã chia 8 câu").parentElement).toHaveClass("w-0", "min-w-full", "whitespace-normal", "text-right");
  });

  it("MD: bảng của môn hiện tổng các dòng và chặn giá trị nhỏ hơn tổng", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: toanMd({ [NB]: 10, [TH]: 10 }, [{ [NB]: 4, [TH]: 6 }, { [NB]: 6, [TH]: 4 }]) });
    openStructure("?section=sec-toan");
    const cell = await screen.findByRole("textbox", { name: /Nhận biết · số câu/ });
    expect(document.querySelector(`[data-form-field="DIFFICULTY:${NB}"]`)).toHaveTextContent("Các dòng đã chia 10 câu");
    await retype(user, cell, "9");
    expect(cell).toHaveValue("9");
    expect(cell).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 9 câu, các dòng đã chia 10 câu."));
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
  });

  it("MT: môn có dòng khai độ khó mở bằng MD, ô của môn vẫn có ngân sách", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: toanMd({ [NB]: 10 }, [{ [NB]: 8 }]) });
    openStructure("?section=sec-toan");
    const cell = (await screen.findAllByRole("textbox", { name: /Nhận biết · số câu/ }))[0]!;
    await retype(user, cell, "7");
    expect(cell).toHaveValue("7");
    expect(cell).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 7 câu, các dòng đã chia 8 câu."));
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
  });

  it("DS: số của môn đang có không đưa về 0, không xóa trống khi các dòng đã chia; bỏ ở dòng trước thì được", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature({ [NB]: 10 }, { "van-1": { [NB]: 2 } }) });
    openStructure("?section=sec-van");
    await user.click(await screen.findByText("Phân bổ đối chiếu"));
    for (const [keys, shown] of [["0", "0"], ["{Backspace}", ""]] as const) {
      await retype(user, subjectCell(), keys);
      expect(subjectCell()).toHaveValue(shown);
      expect(subjectCell()).toHaveAccessibleDescription(expect.stringContaining("Nhận biết: môn có 0 câu, các dòng đã chia 2 câu."));
      await save(user);
      expect(putCalls(server)).toHaveLength(0);
    }
    await openRow(user, "van-1");
    await retype(user, rowCell("van-1"), "0");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("dữ liệu cũ đang vượt được sửa giảm dần ở dòng", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature({ [NB]: 5, [TH]: 45 }, { "van-4": { [NB]: 10 } }) });
    openStructure("?section=sec-van");
    await openRow(user, "van-4");
    await retype(user, rowCell("van-4"), "8");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    expect(difficultyOf((sectionsOf(putCalls(server)[0]!.body)["sec-van"]!.blocks as Wire[])[3]!.matrix)[NB]).toBe(8);
  });
});

describe("AC-A3 mọi dòng đều khai mà tổng thiếu", () => {
  it("MD: báo ở Lỗi cần xử lý, vẫn lưu nháp được", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: toanMd({ [NB]: 10, [TH]: 10 }, [{ [NB]: 3, [TH]: 7 }, { [NB]: 6, [TH]: 4 }]) });
    openStructure("?section=sec-toan");
    expect(await screen.findByText("TOAN: mức Nhận biết của môn là 10 câu, các dòng chia 9 câu.")).toBeInTheDocument();
    await retype(user, screen.getAllByRole("textbox", { name: /Lớp 12 · số câu/ })[0]!, "19");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });
});

describe("AC-A4 dữ liệu đã lưu lệch", () => {
  const goTo = async (user: UserEvent, text: string) => {
    const item = (await screen.findByText(text)).closest("li")!;
    await user.click(within(item).getByRole("button", { name: "Đến vị trí cần sửa" }));
  };

  it("DS: lỗi kèm đích là ô độ khó của môn trong Phân bổ đối chiếu", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: literature({ [VDC]: 50 }, { "van-1": { [NB]: 5 } }) });
    openStructure("?section=sec-van");
    await goTo(user, "VAN: mức Nhận biết của môn là 0 câu, các dòng chia 5 câu.");
    await waitFor(() => expect(screen.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu" })).toHaveFocus());
    expect(document.querySelector("[data-reference-block]")).toHaveAttribute("open");
  });

  it("DS: kiểm tra nhanh cũng đưa về đúng ô", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: literature({ [VDC]: 50 }, { "van-1": { [NB]: 5 } }) });
    openStructure("?section=sec-van");
    await user.click(await screen.findByRole("button", { name: "Kiểm tra cấu trúc" }));
    const item = within(await screen.findByTestId("structure-quick-check-result")).getByText(/mức Nhận biết/).closest("li")!;
    await user.click(within(item).getByRole("button", { name: "Đến vị trí cần sửa" }));
    await waitFor(() => expect(screen.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu" })).toHaveFocus());
  });

  it("MD: đích là ô độ khó của môn", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: toanMd({ [NB]: 10, [TH]: 10 }, [{ [NB]: 3, [TH]: 7 }, { [NB]: 6, [TH]: 4 }]) });
    openStructure("?block=t2");
    await goTo(user, "TOAN: mức Nhận biết của môn là 10 câu, các dòng chia 9 câu.");
    await waitFor(() => expect(document.querySelector(`[data-form-field="DIFFICULTY:${NB}"] input`)).toHaveFocus());
    expect(new URLSearchParams(window.location.search).get("section")).toBe("sec-toan");
  });

  it("DS kết hợp: đích là ô đầu của cột độ khó", async () => {
    const user = userEvent.setup();
    const cells = [{ gradeCode: "GRADE_12", difficultyCode: TH, value: 10 }];
    boot({
      kind: "VSAT",
      parts: oneSection(
        wireSection("sec-ly", "LY", [wireBlock("r1", { name: "Dong 1", matrix: byDifficulty({ [NB]: 10 }) })], {
          matrix: byDifficulty({}, { mode: "COMBINED", cells, byDifficulty: [], gradeEnforcement: "REFERENCE", difficultyEnforcement: "REFERENCE" }),
        }),
      ),
    });
    openStructure("?section=sec-ly");
    await goTo(user, "LY: mức Nhận biết của môn là 0 câu, các dòng chia 10 câu.");
    await waitFor(() => expect(document.querySelector(`[data-reference-block] [data-form-field^="DIFFICULTY:${NB}:"] input`)).toHaveFocus());
  });

  it("đường dẫn của mã máy chủ mở đúng ô khi tải trang", async () => {
    const href = issueStructureHref(EXAM_ID, mapIssue({ code: "SECTION_ROW_DIFFICULTY_MISMATCH", sectionId: "sec-van", difficultyCode: NB } as never));
    expect(href).toBe(`/exams/${EXAM_ID}/structure?section=sec-van&field=${encodeURIComponent(`DIFFICULTY:${NB}`)}`);
    boot({ kind: "HSA", parts: literature({ [VDC]: 50 }, { "van-1": { [NB]: 5 } }) });
    openStructure(href!.slice(href!.indexOf("?")));
    await waitFor(() => expect(screen.getByRole("textbox", { name: "Độ khó: Nhận biết, số câu" })).toHaveFocus());
  });

  function IssueLine({ issue }: { issue: ReturnType<typeof mapIssue> }) {
    const text = useIssueText();
    return useContentReference().isSuccess ? <p data-testid="line">{text(issue)}</p> : null;
  }
  const serverIssue = () =>
    mapIssue({ code: "SECTION_ROW_DIFFICULTY_MISMATCH", severity: "ERROR", group: "MATRIX", sectionId: "sec-van", subjectCode: "VAN", difficultyCode: NB, dimension: "DIFFICULTY", required: 0, available: 5 } as never);

  it("mã máy chủ có câu vi với tên mức", async () => {
    renderWithProviders(<IssueLine issue={serverIssue()} />);
    expect(await screen.findByTestId("line")).toHaveTextContent("Môn VAN: mức Nhận biết của môn là 0 câu, các dòng chia 5 câu.");
  });

  it("mã máy chủ có câu en", async () => {
    renderWithProviders(<IssueLine issue={serverIssue()} />, { locale: "en", messages: en });
    expect(await screen.findByTestId("line")).toHaveTextContent(/the subject has 0 questions at .+, the rows use 5\./);
  });
});

describe("AC-A5 chưa khai thì hành vi như cũ", () => {
  it("DS: môn không khai độ khó thì ô dòng không có số còn lại, không lỗi", async () => {
    const user = userEvent.setup();
    const { server } = boot({ kind: "HSA", parts: literature(null) });
    openStructure("?section=sec-van");
    await openRow(user, "van-1");
    expect(inRow("van-1").queryByText(/Còn lại/)).toBeNull();
    await retype(user, rowCell("van-1"), "5");
    await save(user);
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
  });

  it("DS: dòng không khai độ khó thì ô môn không có tổng các dòng", async () => {
    const user = userEvent.setup();
    boot({ kind: "HSA", parts: literature({ [NB]: 50 }, {}) });
    openStructure("?section=sec-van");
    await user.click(await screen.findByText("Phân bổ đối chiếu"));
    expect(screen.queryByText(/Các dòng đã chia/)).toBeNull();
    expect(screen.queryByText(/các dòng chia/)).toBeNull();
  });
});

describe("AC-A6 mọi dạng đề", () => {
  beforeEach(() => window.history.replaceState(null, "", "/"));

  it.each(["HSA", "QDA", "BCA", "SPT", "SP2E", "HSCA", "VSAT", "THPTQG"])("%s: dòng vượt số của môn bị từ chối", async (kind) => {
    const user = userEvent.setup();
    // UNI-1729: Tiếng Anh của BCA chuyển sang ma trận; dùng Ngữ văn (vẫn dạng danh sách dòng) để kiểm ràng buộc độ khó từng dòng.
    const subject = kind === "BCA" ? "VAN" : "ANH";
    const rows = [wireBlock("r1", { name: "Dong 1", matrix: byDifficulty({ [NB]: 2 }) }), wireBlock("r2", { name: "Dong 2", matrix: byDifficulty({ [NB]: 6 }) })];
    const reference = ["HSA", "QDA", "THPTQG"].includes(kind) ? {} : { difficultyEnforcement: "REFERENCE" };
    const { server } = boot({ kind, parts: [wirePart([wireSection("sec", subject, rows, { matrix: byDifficulty({ [NB]: 10, [TH]: 10 }, reference) })])] });
    openStructure("?section=sec");
    await openRow(user, "r1");
    await retype(user, rowCell("r1"), "5");
    expect(screen.getByText(EXCEEDED_ROW)).toBeInTheDocument();
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
  });

  // UNI-1766: V-ACT không còn môn dạng danh sách dòng (cả 4 môn đều dùng MT); dữ liệu cũ có độ khó từng dòng mở bằng MD.
  it("VACT: dữ liệu có độ khó từng dòng mở bằng MD và vẫn từ chối dòng vượt số của môn", async () => {
    const user = userEvent.setup();
    const rows = [wireBlock("r1", { name: "Dong 1", matrix: byDifficulty({ [NB]: 2 }) }), wireBlock("r2", { name: "Dong 2", matrix: byDifficulty({ [NB]: 6 }) })];
    const { server } = boot({
      kind: "VACT",
      parts: [wirePart([wireSection("sec", "ANH", rows, { matrix: byDifficulty({ [NB]: 10, [TH]: 10 }, { difficultyEnforcement: "REFERENCE" }) })])],
    });
    openStructure("?block=r1");
    await user.click(await screen.findByText(/^(Chỉ tiêu|Ma trận).*riêng/));
    const cell = screen.getByRole("textbox", { name: /Nhận biết · số câu/ });
    await retype(user, cell, "5");
    expect(screen.getByText(EXCEEDED_ROW)).toBeInTheDocument();
    await save(user);
    expect(putCalls(server)).toHaveLength(0);
  });
});
