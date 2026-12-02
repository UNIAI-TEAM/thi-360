import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import {
  addFullRow,
  canRemoveFullRow,
  duplicateFullRow,
  moveFullRow,
  newFullRow,
  partRowLimitReached,
  removeFullRow,
} from "../subject-forms/row-operations";
import type { ExamKindStructureRules, ExamPart, ExamSection, QuestionBlock } from "../types";
import { EXAM_ID } from "./fake-exams-server";
import { block, part, section } from "./subject-form-builders";
import { boot, openStructure, putCalls, sectionsOf, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import { bcaLiteratureSection, oneSection, thptqgLiteratureSection } from "./subject-row-builders";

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
  topicMatrixMaxRows: 20,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
  sections: {
    LY: { sets: [2, 3], setSize: [3, 5], numericAnswerMin: 1, lockedCount: { FULL: 14, PART: 14 } },
    HOA: { sets: [2, 3], setSize: [3, 5], numericAnswerMin: 1, lockedCount: { FULL: 13, PART: 13 } },
    SINH: { sets: [2, 3], setSize: [3, 5], numericAnswerMin: 1, lockedCount: { FULL: 13, PART: 13 } },
  },
};

function bootTsa({
  parts,
  scope = "FULL",
  rules = TSA_RULES,
}: {
  parts: Wire[];
  scope?: "FULL" | "PART" | "SUBJECT";
  rules?: ExamKindStructureRules;
}) {
  const booted = boot({
    kind: "TSA",
    parts,
    examOverrides: { scope, maxScore: 100 },
  });
  booted.server.on("GET", "/api/v1/admin/exam-kinds", {
    status: 200,
    body: [{ code: "TSA", structureRules: rules }],
  });
  return booted;
}

const rowIds = () => Array.from(document.querySelectorAll<HTMLElement>("[data-form-row]")).map((el) => el.dataset.formRow);
const rowOf = (id: string) => document.querySelector<HTMLElement>(`[data-form-row="${id}"]`)!;

describe("row-operations.ts: hàm thuần thao tác dòng FULL (AC-2, AC-3)", () => {
  it("newFullRow & addFullRow tạo dòng trống 1 câu theo dạng đầu tiên kỳ cho phép và giữ nguyên mục tiêu/chỉ tiêu môn", () => {
    const base = section("sec", "TOAN", [block("b1", { questionCount: 20, requiredPointsPerQuestion: 1 })], {
      questionCount: 40,
      answerQuotas: { unit: "COUNT", items: [{ answerType: "SINGLE_CHOICE", value: 40 }] },
    });
    const created = newFullRow(base, "Dòng mới", TSA_RULES);
    expect(created).toMatchObject({
      name: "Dòng mới",
      questionType: "SINGLE_CHOICE",
      questionCount: 1,
      requiredPointsPerQuestion: 1,
      templateGroupCode: null,
    });
    const next = addFullRow(base, created);
    expect(next.blocks).toHaveLength(2);
    expect(next.questionCount).toBe(40);
    expect(next.answerQuotas).toEqual(base.answerQuotas);
  });

  it("duplicateFullRow chèn ngay sau, clone điều kiện & quy tắc MAPID trừ ONLY_IN_GROUP, cập nhật topicQuotas.groupIds", () => {
    const base: ExamSection = {
      ...section("sec", "VAN", [
        block("b1", {
          name: "Đọc hiểu",
          questionType: "QUESTION_SET",
          setCount: 2,
          setSize: 10,
          questionCount: 20,
          templateGroupCode: "TSA_VAN_1",
          tagCodes: ["DOC_HIEU"],
          positionRange: { from: 1, to: 20 },
          topicQuotas: [{ id: "tq-blk", name: "Chùm", nodeIds: ["n1"], count: 2, enforcement: "REQUIRED" }],
        }),
        block("b2", { name: "Dòng 2", questionCount: 5 }),
      ]),
      questionCount: 25,
      mapidMode: "MATRIX",
      mapidRules: [
        { id: "r-present", type: "PRESENT", groupId: "b1", nodeIds: ["n1"] },
        { id: "r-only", type: "ONLY_IN_GROUP", groupId: "b1", nodeIds: ["n2"] },
        { id: "r-other", type: "COUNT", groupId: "b2", nodeIds: ["n3"], count: 2 },
      ],
      topicQuotas: [
        { id: "tq-1", name: "Theo nhóm", nodeIds: ["n1"], count: 3, enforcement: "REQUIRED", groupIds: ["b1"] },
        { id: "tq-2", name: "Nhóm khác", nodeIds: ["n2"], count: 2, enforcement: "REQUIRED", groupIds: ["b2"] },
      ],
    };

    const res = duplicateFullRow(base, "b1", (name) => `${name} (bản sao)`);
    expect(res).not.toBeNull();
    const { section: next, copy } = res!;
    expect(next.blocks.map((b) => b.id)).toEqual(["b1", copy.id, "b2"]);
    expect(copy.name).toBe("Đọc hiểu (bản sao)");
    expect(copy.id).not.toBe("b1");
    expect(copy.positionRange).toBeUndefined();
    expect(copy.templateGroupCode).toBe("TSA_VAN_1");
    expect(copy.tagCodes).toEqual(["DOC_HIEU"]);
    expect(copy.topicQuotas?.[0]?.id).not.toBe("tq-blk");
    expect(next.questionCount).toBe(25);

    const copyRules = next.mapidRules!.filter((r) => r.groupId === copy.id);
    expect(copyRules).toHaveLength(1);
    expect(copyRules[0]).toMatchObject({ type: "PRESENT", nodeIds: ["n1"], groupId: copy.id });
    expect(copyRules[0]!.id).not.toBe("r-present");

    expect(next.topicQuotas![0]!.groupIds).toEqual(["b1", copy.id]);
    expect(next.topicQuotas![1]!.groupIds).toEqual(["b2"]);
  });

  it("removeFullRow xóa dòng, quy tắc MAPID và groupIds; không xóa dòng cuối", () => {
    const base: ExamSection = {
      ...section("sec", "TOAN", [block("b1"), block("b2")]),
      questionCount: 20,
      mapidRules: [
        { id: "r1", type: "PRESENT", groupId: "b1", nodeIds: ["n1"] },
        { id: "r2", type: "PRESENT", groupId: "b2", nodeIds: ["n2"] },
      ],
      topicQuotas: [
        { id: "tq-only", name: "Chỉ b1", nodeIds: ["n1"], count: 2, enforcement: "REQUIRED", groupIds: ["b1"] },
        { id: "tq-both", name: "Cả hai", nodeIds: ["n2"], count: 3, enforcement: "REQUIRED", groupIds: ["b1", "b2"] },
      ],
    };

    expect(canRemoveFullRow(base, "b1")).toBe(true);
    const afterOne = removeFullRow(base, "b1");
    expect(afterOne.blocks.map((b) => b.id)).toEqual(["b2"]);
    expect(afterOne.mapidRules?.map((r) => r.id)).toEqual(["r2"]);
    expect(afterOne.topicQuotas).toEqual([
      { id: "tq-both", name: "Cả hai", nodeIds: ["n2"], count: 3, enforcement: "REQUIRED", groupIds: ["b2"] },
    ]);
    expect(afterOne.questionCount).toBe(20);

    expect(canRemoveFullRow(afterOne, "b2")).toBe(false);
    expect(removeFullRow(afterOne, "b2")).toBe(afterOne);
  });

  it("moveFullRow chuyển lên/xuống và partRowLimitReached phân biệt 60 (TSA) vs 30 (kỳ khác)", () => {
    const s = section("sec", "TOAN", [block("a"), block("b"), block("c")]);
    expect(moveFullRow(s, "b", -1).blocks.map((x) => x.id)).toEqual(["b", "a", "c"]);
    expect(moveFullRow(s, "b", 1).blocks.map((x) => x.id)).toEqual(["a", "c", "b"]);
    expect(moveFullRow(s, "a", -1)).toBe(s);

    const blocks30: QuestionBlock[] = Array.from({ length: 30 }, (_, i) => block(`k-${i}`, { questionCount: 1 }));
    const p30: ExamPart = part("p", [section("s30", "TOAN", blocks30)]);
    expect(partRowLimitReached(p30, null)).toBe(true);
    expect(partRowLimitReached(p30, TSA_RULES)).toBe(false);

    const blocks60: QuestionBlock[] = Array.from({ length: 60 }, (_, i) => block(`k-${i}`, { questionCount: 1 }));
    const p60: ExamPart = part("p", [section("s60", "TOAN", blocks60)]);
    expect(partRowLimitReached(p60, TSA_RULES)).toBe(true);
  });
});

describe("AC-2 & AC-3: Form DS đầy đủ cho 5 cặp TSA, thao tác dòng & mục tiêu môn", () => {
  it.each(["TOAN", "VAN", "LY", "HOA", "SINH"])("cặp TSA:%s mở form DS và có đủ thao tác FULL", async (subject) => {
    bootTsa({
      parts: [
        wirePart([
          wireSection("sec-tsa", subject, [
            wireBlock("b-1", { name: "Dòng một", questionCount: 10, requiredPointsPerQuestion: 1 }),
            wireBlock("b-2", { name: "Dòng hai", questionCount: 10, requiredPointsPerQuestion: 1 }),
          ]),
        ]),
      ],
    });
    openStructure("?section=sec-tsa");
    expect(await screen.findByRole("heading", { name: "Các dòng lấy câu" })).toBeInTheDocument();
    expect(document.querySelector('[data-subject-form="ROWS"]')).not.toBeNull();
    expect(screen.getByRole("button", { name: "Thêm dòng" })).toBeEnabled();
    expect(screen.getByRole("button", { name: /Nhân bản dòng Dòng một/ })).toBeEnabled();
    expect(screen.getByRole("button", { name: /Chuyển lên dòng Dòng hai/ })).toBeEnabled();
    expect(screen.getByRole("button", { name: /Chuyển xuống dòng Dòng một/ })).toBeEnabled();
  });

  it("TSA:VAN nhân bản, thêm, xóa dòng chùm có điểm không có công tắc lược và không đổi mục tiêu môn/điểm phần/thang; đối chứng BCA:VAN, THPTQG:VAN", async () => {
    const user = userEvent.setup();
    const { server } = bootTsa({
      parts: [
        wirePart(
          [
            wireSection(
              "sec-van",
              "VAN",
              [
                wireBlock("van-set", {
                  name: "Đọc hiểu",
                  questionType: "QUESTION_SET",
                  setCount: 2,
                  setSize: 10,
                  questionCount: 20,
                  requiredPointsPerQuestion: 1,
                }),
              ],
              { questionCount: 20 },
            ),
          ],
          { maxPoints: 20 },
        ),
      ],
    });
    const vanRender = openStructure("?section=sec-van");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });

    // Dòng duy nhất của TSA:VAN: nút xóa tắt kèm lý do (AC-2 / TSA AC 48).
    const deleteOnly = screen.getByRole("button", { name: /Xóa dòng Đọc hiểu/ });
    expect(deleteOnly).toHaveAttribute("aria-disabled", "true");
    await user.hover(deleteOnly);
    expect((await screen.findAllByText(/dòng cuối cùng/)).length).toBeGreaterThan(0);

    // Mở sửa dòng chùm: không có công tắc tạm bỏ qua.
    await user.click(screen.getByRole("button", { name: /Sửa dòng Đọc hiểu/ }));
    expect(screen.queryByRole("switch", { name: /Tạm bỏ qua/ })).toBeNull();

    // Nhân bản dòng chùm -> đứng ngay sau, tên "(bản sao)".
    await user.click(screen.getByRole("button", { name: /Nhân bản dòng Đọc hiểu/ }));
    expect(rowIds()).toHaveLength(2);
    expect(rowOf(rowIds()[1]!)).toHaveTextContent("Đọc hiểu (bản sao)");

    // Thêm dòng và lưu -> mục tiêu môn (20), điểm phần (20) giữ nguyên.
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    expect(rowIds()).toHaveLength(3);
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const savedBody = putCalls(server)[0]!.body as { parts: Wire[] };
    const savedPart = savedBody.parts[0]!;
    expect(savedPart).toMatchObject({ questionCount: 20, maxPoints: 20 });
    expect(sectionsOf(savedBody)["sec-van"]!.questionCount).toBe(20);
    vanRender.unmount();

    // Đối chứng BCA:VAN và THPTQG:VAN vẫn dùng ADD_AND_REMOVE (thêm dòng đổi mục tiêu môn và điểm phần).
    const bca = boot({ kind: "BCA", parts: oneSection(bcaLiteratureSection()), examOverrides: { maxScore: 25 } });
    const bcaRender = openStructure("?section=sec-van");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(bca.server)).toHaveLength(1));
    const bcaSaved = putCalls(bca.server)[0]!.body as { parts: Wire[] };
    expect(bcaSaved.parts[0]).toMatchObject({ questionCount: 2 });
    expect(sectionsOf(bcaSaved)["sec-van"]!.questionCount).toBe(2);
    bcaRender.unmount();

    boot({ kind: "THPTQG", parts: oneSection(thptqgLiteratureSection()) });
    openStructure("?section=sec-van");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    expect(screen.queryByRole("button", { name: /Nhân bản/ })).toBeNull();
  });

  it("chuyển lên/xuống bằng bàn phím và giữ focus trên nút vừa bấm", async () => {
    const user = userEvent.setup();
    bootTsa({
      parts: [
        wirePart([
          wireSection("sec-toan", "TOAN", [
            wireBlock("r-1", { name: "Dòng một", questionCount: 10 }),
            wireBlock("r-2", { name: "Dòng hai", questionCount: 10 }),
          ]),
        ]),
      ],
    });
    openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    const upSecond = document.querySelector<HTMLButtonElement>('[data-row-move-up="r-2"]')!;
    upSecond.focus();
    expect(upSecond).toHaveFocus();
    await user.keyboard("{Enter}");
    expect(rowIds()).toEqual(["r-2", "r-1"]);
    await waitFor(() => expect(document.querySelector('[data-row-move-up="r-2"]')).toHaveFocus());
  });

  it("nhân bản bản tiếng Anh dùng '(copy)' và tôn trọng giới hạn 60 dòng của TSA", async () => {
    const user = userEvent.setup();
    const blocks59 = Array.from({ length: 59 }, (_, i) => wireBlock(`b-${i + 1}`, { name: `Row ${i + 1}`, questionCount: 1 }));
    bootTsa({
      parts: [wirePart([wireSection("sec-toan", "TOAN", blocks59)])],
    });
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=sec-toan`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });
    await screen.findByRole("heading", { name: "Question rows" });

    await user.click(screen.getByRole("button", { name: /Duplicate row Row 1$/ }));
    expect(rowIds()).toHaveLength(60);
    expect(rowOf(rowIds()[1]!)).toHaveTextContent("Row 1 (copy)");

    const addBtn = screen.getByRole("button", { name: "Add row" });
    expect(addBtn).toHaveAttribute("aria-disabled", "true");
    expect(addBtn).toHaveAccessibleDescription(/60 groups/);
  });

  it("AC-3: nhân bản dòng thành 47/40 vẫn lưu nháp được và tải lại giữ nguyên; sửa mục tiêu cập nhật phần, khóa ở LY/HOA/SINH FULL & PART", async () => {
    const user = userEvent.setup();
    const SCIENCE_SET = { questionType: "QUESTION_SET", setCountRange: { min: 3, max: 3 }, setSizeRange: { min: 4, max: 5 } };
    const NUMERIC_QUOTA = { unit: "COUNT", items: [{ answerType: "SHORT_ANSWER", value: 1, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }] };
    const { server } = bootTsa({
      parts: [
        wirePart([
          wireSection(
            "sec-toan",
            "TOAN",
            [
              wireBlock("sc", { name: "Một lựa chọn", questionCount: 33 }),
              wireBlock("tf", { name: "Đúng/Sai", questionType: "TRUE_FALSE", questionCount: 7 }),
            ],
            { questionCount: 40 },
          ),
          // D-128: ba môn Khoa học như mẫu (một dòng chùm 3 × 4–5, mục "Điền định lượng: Ít nhất 1") để thỏa luật lưu T6.
          wireSection("sec-ly", "LY", [wireBlock("ly-1", { ...SCIENCE_SET, name: "Lý", questionCount: 14 })], { questionCount: 14, answerQuotas: NUMERIC_QUOTA }),
          wireSection("sec-hoa", "HOA", [wireBlock("hoa-1", { ...SCIENCE_SET, name: "Hóa", questionCount: 13 })], { questionCount: 13, answerQuotas: NUMERIC_QUOTA }),
          wireSection("sec-sinh", "SINH", [wireBlock("sinh-1", { ...SCIENCE_SET, name: "Sinh", questionCount: 13 })], { questionCount: 13, answerQuotas: NUMERIC_QUOTA }),
        ]),
      ],
    });
    const first = openStructure("?section=sec-toan");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    expect(screen.queryByText(/sửa ở Thông tin tổng quan/)).toBeNull();

    // Nhân bản dòng Đúng/Sai 7 -> 47/40 · Vượt 7 câu, mục tiêu vẫn 40, lưu nháp được.
    await user.click(screen.getByRole("button", { name: /Nhân bản dòng Đúng\/Sai/ }));
    const header = within(screen.getByTestId("subject-form-header"));
    expect(header.getByTestId("subject-allocated-value")).toHaveTextContent("47 / 40 câu");
    expect(header.getByText("Vượt 7 câu")).toBeInTheDocument();
    expect(header.getByTestId("subject-target-input")).toHaveValue("40");

    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    first.unmount();

    // Tải lại vẫn 47/40.
    const reloaded = openStructure("?section=sec-toan");
    const reloadedHeader = within(await screen.findByTestId("subject-form-header"));
    expect(reloadedHeader.getByTestId("subject-allocated-value")).toHaveTextContent("47 / 40 câu");

    // Đổi mục tiêu Toán 40 -> 50 cập nhật part.questionCount.
    const targetInput = reloadedHeader.getByTestId("subject-target-input");
    await user.clear(targetInput);
    await user.type(targetInput, "50");
    await user.click(screen.getByRole("button", { name: "Tiếp tục: Thông tin bán" }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    const saved = putCalls(server)[1]!.body as { parts: Wire[] };
    expect(sectionsOf(saved)["sec-toan"]!.questionCount).toBe(50);

    // Mở LY ở FULL -> khóa 14 câu; HOA ở PART -> khóa 13 câu; HOA ở SUBJECT -> mở nhập.
    await user.click(screen.getByRole("button", { name: /LY/ }));
    expect(await screen.findByTestId("subject-target-locked")).toHaveTextContent("14 câu");
    expect(screen.queryByTestId("subject-target-input")).toBeNull();
    reloaded.unmount();

    const partRun = bootTsa({
      scope: "PART",
      parts: [wirePart([wireSection("sec-hoa", "HOA", [wireBlock("h1", { questionCount: 13 })], { questionCount: 13 })])],
    });
    const partRender = openStructure("?section=sec-hoa");
    expect(await screen.findByTestId("subject-target-locked")).toHaveTextContent("13 câu");
    expect(screen.queryByTestId("subject-target-input")).toBeNull();
    expect(partRun.server.requests.length).toBeGreaterThan(0);
    partRender.unmount();

    bootTsa({
      scope: "SUBJECT",
      parts: [wirePart([wireSection("sec-hoa", "HOA", [wireBlock("h1", { questionCount: 13 })], { questionCount: 13 })])],
    });
    openStructure("?section=sec-hoa");
    expect(await screen.findByTestId("subject-target-input")).toHaveValue("13");
  });
});
