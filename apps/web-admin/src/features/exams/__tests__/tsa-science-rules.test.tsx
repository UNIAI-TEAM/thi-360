import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import cases from "../../../../../../contracts/exam-structure/cases/save-rules.json";
import { mapParts } from "../api-mapping";
import { validateDraft } from "../components/exam-structure-draft";
import { answerQuotaIssues } from "../subject-forms/tsa/answer-quotas/model";
import { scienceIssues } from "../subject-forms/tsa/science/science-limits";
import type { ExamScope } from "../types";
import { EXAM_KINDS_PATH, examKindsWire, TSA_STRUCTURE_RULES } from "./fake-exams-server";
import { boot, openStructure, putCalls, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";
import {
  fillInput,
  findSectionWire,
  openRowEditor,
  openScience,
  pressSave,
  scienceParts,
  selectOption,
  tsaScienceReference,
} from "./tsa-science-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => tsaScienceReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));
beforeEach(() => routerMock.push.mockReset());

interface RuleCase {
  name: string;
  kind: string;
  scope?: ExamScope;
  sent: { parts: Wire[] };
  result: "accept" | { code: string; target: { sectionId?: string; blockId?: string; field?: string } };
}

const SCIENCE_SUBJECTS = new Set(["LY", "HOA", "SINH"]);
const sectionsOfCase = (rule: RuleCase) => mapParts(rule.sent.parts as never).flatMap((part) => part.sections);

const SCIENCE_AND_QUOTA_CASES = (cases as { cases: RuleCase[] }).cases.filter((rule) => {
  if (rule.kind !== "TSA") return false;
  const sections = sectionsOfCase(rule);
  const hasScience = sections.some((section) => SCIENCE_SUBJECTS.has(section.subjectCode));
  const field = rule.result === "accept" ? undefined : rule.result.target.field;
  const hasQuotaTarget = field === "answerQuotas" || field === "sections.answerQuotas";
  const hasQuotas = sections.some((section) => section.answerQuotas != null);
  return hasScience || hasQuotaTarget || hasQuotas;
});

describe("AC-2 (a): ca TSA Khoa học và answerQuotas của save-rules.json khớp máy chủ", () => {
  it("bộ ca có hơn 20 ca, gồm ca nhận, ca từ chối và ca cấu trúc FULL", () => {
    expect(SCIENCE_AND_QUOTA_CASES.length).toBeGreaterThan(20);
    expect(SCIENCE_AND_QUOTA_CASES.some((rule) => rule.result === "accept")).toBe(true);
    expect(SCIENCE_AND_QUOTA_CASES.some((rule) => rule.result !== "accept")).toBe(true);
    expect(SCIENCE_AND_QUOTA_CASES.some((rule) => rule.scope === "FULL")).toBe(true);
  });

  it.each(SCIENCE_AND_QUOTA_CASES.map((rule) => [rule.name, rule] as const))("%s", (_name, rule) => {
    const issues = sectionsOfCase(rule).flatMap((section) =>
      SCIENCE_SUBJECTS.has(section.subjectCode)
        ? scienceIssues(section, TSA_STRUCTURE_RULES, rule.scope)
        : answerQuotaIssues(section, TSA_STRUCTURE_RULES, section.questionCount),
    );
    if (rule.result === "accept") {
      expect(issues).toEqual([]);
      return;
    }
    const first = issues[0];
    expect(first).toBeDefined();
    const { target } = rule.result;
    if (!target.sectionId && target.field === "sections.answerQuotas") {
      expect({ code: first!.code, field: first!.field }).toEqual({
        code: rule.result.code,
        field: "answerQuotas",
      });
      return;
    }
    expect({
      code: first!.code,
      sectionId: first!.sectionId,
      blockId: first!.blockId ?? undefined,
      field: first!.field,
    }).toEqual({
      code: rule.result.code,
      sectionId: target.sectionId,
      blockId: target.blockId,
      field: target.field,
    });
  });
});

describe("AC-2 (b): TSA AC 91 giới hạn Vật lí ở bài TSA_FULL", () => {
  it("đổi số chùm thành 4 → lỗi tại ô Số chùm, không PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("radio", { name: "Cỡ cố định" }));
    const setCountInput = editor.getByRole("textbox", { name: "Số chùm" });
    await fillInput(user, setCountInput, "4");
    expect(setCountInput).toHaveAttribute("aria-invalid", "true");
    expect(setCountInput).toHaveAccessibleDescription("Tổng số chùm của môn phải từ 2–3");
    await pressSave(server, user, sectionId, false);
  });

  it("đổi cỡ chùm thành 3–6 → lỗi tại ô Cỡ chùm tối đa, không PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await fillInput(user, editor.getByRole("textbox", { name: "Cỡ chùm tối thiểu" }), "3");
    const sizeMax = editor.getByRole("textbox", { name: "Cỡ chùm tối đa" });
    await fillInput(user, sizeMax, "6");
    expect(sizeMax).toHaveAttribute("aria-invalid", "true");
    expect(sizeMax).toHaveAccessibleDescription("Mỗi chùm phải có 3–5 câu con");
    await pressSave(server, user, sectionId, false);
  });

  it("thêm dòng chùm thứ hai khiến tổng tối thiểu 4 → lỗi tại đầu bảng dòng, không PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    const rows = [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
    const secondId = rows[1]!.dataset.formRow!;
    const editor = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${secondId}"]`)!);
    await user.click(editor.getByRole("radio", { name: "Câu chùm" }));
    await fillInput(user, editor.getByRole("textbox", { name: "Số câu con mỗi chùm" }), "4");

    const header = within(document.querySelector<HTMLElement>("[data-tsa-science-header]")!);
    expect(header.getByRole("alert")).toHaveTextContent("Tổng số chùm của môn phải từ 2–3");
    await pressSave(server, user, sectionId, false);
  });

  it("giảm còn 1 chùm → lỗi tại đầu bảng dòng, không PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("radio", { name: "Cỡ cố định" }));
    await fillInput(user, editor.getByRole("textbox", { name: "Số chùm" }), "1");

    const header = within(document.querySelector<HTMLElement>("[data-tsa-science-header]")!);
    expect(header.getByRole("alert")).toHaveTextContent("Tổng số chùm của môn phải từ 2–3");
    await pressSave(server, user, sectionId, false);
  });

  it("xóa mục Điền định lượng → lỗi tại vùng chỉ tiêu dạng, không PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const quotas = within(document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!);
    await user.click(quotas.getByRole("button", { name: "Xóa mục 1" }));
    const alert = quotas.getByTestId("answer-quota-list-error");
    expect(alert).toHaveAttribute("role", "alert");
    expect(alert).toHaveTextContent(/Điền định lượng/);
    await pressSave(server, user, sectionId, false);
  });

  it("đổi dòng chùm sang Chỉ nhập tổng câu con → lỗi tại ô Tổng số câu con, không PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("radio", { name: "Chỉ nhập tổng câu con" }));
    const totalInput = editor.getByRole("textbox", { name: "Tổng số câu con" });
    expect(totalInput).toHaveAttribute("aria-invalid", "true");
    expect(totalInput).toHaveAccessibleDescription("Môn Khoa học cần khai số chùm và cỡ chùm; không dùng kiểu chỉ nhập tổng câu con");
    await pressSave(server, user, sectionId, false);
  });

  it("đổi mục câu số thành Tỷ lệ Ít nhất 0 qua vùng soạn → lỗi trong vùng soạn, nút Áp dụng tắt, không PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const quotas = within(document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!);
    await user.click(quotas.getByRole("button", { name: "Đổi sang Tỷ lệ %" }));
    const dialog = within(await screen.findByRole("dialog", { name: "Đổi danh sách sang Tỷ lệ %?" }));
    await user.click(dialog.getByRole("button", { name: "Đổi đơn vị" }));

    const draftRegion = within(document.querySelector<HTMLElement>("[data-answer-quota-draft]")!);
    await fillInput(user, draftRegion.getByRole("textbox", { name: "Tỷ lệ % của mục 1" }), "0");
    const draftError = draftRegion.getByTestId("answer-quota-draft-error");
    expect(draftError).toHaveAttribute("role", "alert");
    expect(draftError).toHaveTextContent(/Điền định lượng/);
    expect(draftRegion.getByRole("button", { name: "Áp dụng" })).toBeDisabled();
    await pressSave(server, user, sectionId, false);
  });

  it("bỏ trống tập định dạng của mục Điền định lượng → lỗi tại vùng chỉ tiêu dạng, không PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const formatGroup = within(screen.getByRole("group", { name: "Định dạng đáp án của mục 1" }));
    await user.click(formatGroup.getByRole("checkbox", { name: "Số nguyên" }));
    await user.click(formatGroup.getByRole("checkbox", { name: "Số thập phân" }));
    await user.click(formatGroup.getByRole("checkbox", { name: "Phân số" }));

    const alert = screen.getByTestId("answer-quota-list-error");
    expect(alert).toHaveAttribute("role", "alert");
    expect(alert).toHaveTextContent(/Điền định lượng/);
    await pressSave(server, user, sectionId, false);
  });

  it("2 chùm × 5 + dòng câu đơn 4 câu: ô mục tiêu 14 khóa và lưu được đúng một PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    expect(screen.getByTestId("subject-target-locked")).toHaveTextContent("14");
    expect(screen.queryByTestId("subject-target-input")).toBeNull();

    const { editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("radio", { name: "Cỡ cố định" }));
    await fillInput(user, editor.getByRole("textbox", { name: "Số chùm" }), "2");
    await fillInput(user, editor.getByRole("textbox", { name: "Số câu con mỗi chùm" }), "5");

    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    const rows = [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
    expect(rows).toHaveLength(2);
    const singleEditor = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${rows[1]!.dataset.formRow!}"]`)!);
    await fillInput(user, singleEditor.getByRole("textbox", { name: "Số câu cần lấy" }), "4");

    const savedSection = await pressSave(server, user, sectionId, true);
    expect(savedSection.blocks).toHaveLength(2);
    expect((savedSection.blocks as Wire[])[0]).toMatchObject({
      questionType: "QUESTION_SET",
      setCount: 2,
      setSize: 5,
      questionCount: 10,
    });
    expect((savedSection.blocks as Wire[])[1]).toMatchObject({
      questionType: "SINGLE_CHOICE",
      questionCount: 4,
    });
  });

  it("TSA AC 91: hai dòng chùm 1–2 × 3–5 tổng 5 và 4 cùng một dòng câu đơn 5: không lỗi đầu bảng, lưu được một PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await fillInput(user, editor.getByRole("textbox", { name: "Số chùm tối thiểu" }), "1");
    await fillInput(user, editor.getByRole("textbox", { name: "Số chùm tối đa" }), "2");
    await fillInput(user, editor.getByRole("textbox", { name: "Cỡ chùm tối thiểu" }), "3");
    await fillInput(user, editor.getByRole("textbox", { name: "Cỡ chùm tối đa" }), "5");
    await fillInput(user, editor.getByRole("textbox", { name: "Tổng số câu con" }), "5");

    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    let rows = [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
    const editor2 = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${rows[1]!.dataset.formRow!}"]`)!);
    await user.click(editor2.getByRole("radio", { name: "Câu chùm" }));
    await user.click(editor2.getByRole("radio", { name: "Chùm trong khoảng" }));
    await fillInput(user, editor2.getByRole("textbox", { name: "Số chùm tối thiểu" }), "1");
    await fillInput(user, editor2.getByRole("textbox", { name: "Số chùm tối đa" }), "2");
    await fillInput(user, editor2.getByRole("textbox", { name: "Cỡ chùm tối thiểu" }), "3");
    await fillInput(user, editor2.getByRole("textbox", { name: "Cỡ chùm tối đa" }), "5");
    await fillInput(user, editor2.getByRole("textbox", { name: "Tổng số câu con" }), "4");

    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    rows = [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
    const editor3 = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${rows[2]!.dataset.formRow!}"]`)!);
    await fillInput(user, editor3.getByRole("textbox", { name: "Số câu cần lấy" }), "5");

    const header = within(document.querySelector<HTMLElement>("[data-tsa-science-header]")!);
    expect(header.queryByRole("alert")).toBeNull();

    const saved = await pressSave(server, user, sectionId, true);
    expect(saved.blocks).toHaveLength(3);
    expect(saved.blocks).toMatchObject([
      { questionType: "QUESTION_SET", setCountRange: { min: 1, max: 2 }, setSizeRange: { min: 3, max: 5 }, questionCount: 5 },
      { questionType: "QUESTION_SET", setCountRange: { min: 1, max: 2 }, setSizeRange: { min: 3, max: 5 }, questionCount: 4 },
      { questionType: "SINGLE_CHOICE", questionCount: 5 },
    ]);
  });
});

describe("AC-2 (c): TSA AC 83 Hóa thêm mục và kiểm trùng tập định dạng", () => {
  it("thêm Một đáp án: Đúng 10 lưu được; đổi thành 13 báo lỗi danh sách, không PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA" });
    const quotas = within(document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!);
    await user.click(quotas.getByRole("button", { name: "Thêm mục" }));

    const item2 = within(document.querySelector<HTMLElement>('[data-answer-quota-item="1"]')!);
    expect(item2.getByRole("combobox", { name: "Dạng trả lời của mục 2" })).toHaveTextContent("Một đáp án");
    expect(item2.getByRole("combobox", { name: "Toán tử của mục 2" })).toHaveTextContent("Đúng");
    const count2 = item2.getByRole("textbox", { name: "Số câu của mục 2" });
    await fillInput(user, count2, "10");

    const savedSection = await pressSave(server, user, sectionId, true);
    expect((savedSection.answerQuotas as { items: unknown[] }).items).toHaveLength(2);

    await fillInput(user, count2, "13");
    const listError = quotas.getByTestId("answer-quota-list-error");
    expect(listError).toHaveAttribute("role", "alert");
    expect(listError).toHaveTextContent("Tổng các mục sau quy đổi là 14 câu, môn có 13 câu");
    await pressSave(server, user, sectionId, false);
  });

  it("hai mục Trả lời ngắn {Số thập phân} và {Số thập phân, Số nguyên} báo lỗi trùng, không PUT", async () => {
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA" });
    const formats1 = within(screen.getByRole("group", { name: "Định dạng đáp án của mục 1" }));
    await user.click(formats1.getByRole("checkbox", { name: "Số nguyên" }));
    await user.click(formats1.getByRole("checkbox", { name: "Phân số" }));

    const quotas = within(document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!);
    await user.click(quotas.getByRole("button", { name: "Thêm mục" }));
    const item2 = within(document.querySelector<HTMLElement>('[data-answer-quota-item="1"]')!);
    await selectOption(user, item2.getByRole("combobox", { name: "Dạng trả lời của mục 2" }), "Trả lời ngắn");
    await fillInput(user, item2.getByRole("textbox", { name: "Số câu của mục 2" }), "1");
    const formats2 = within(item2.getByRole("group", { name: "Định dạng đáp án của mục 2" }));
    await user.click(formats2.getByRole("checkbox", { name: "Số thập phân" }));
    await user.click(formats2.getByRole("checkbox", { name: "Số nguyên" }));

    const listError = quotas.getByTestId("answer-quota-list-error");
    expect(listError).toHaveAttribute("role", "alert");
    expect(listError).toHaveTextContent("Hai mục cùng dạng có tập định dạng giao nhau");
    await pressSave(server, user, sectionId, false);
  });
});

describe("AC-2 (d): TSA AC 103, 98 vế Hóa quy đổi và hàng đầu môn", () => {
  it("Hóa 13 Tỷ lệ %: Một đáp án Đúng 50 % + Điền định lượng Ít nhất 10 % hiện = 7 câu, ≥ 2 câu và 7 / 13, ≥ 2 / 13 ở đầu môn", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.answerQuotas = {
        unit: "PERCENT",
        items: [
          { answerType: "SINGLE_CHOICE", value: 50, operator: "EXACT" },
          { answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] },
        ],
      };
    });
    await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });

    const converted = [...document.querySelectorAll<HTMLElement>('[data-tsa-answer-quotas] [data-testid="answer-quota-converted"]')].map(
      (el) => el.textContent,
    );
    expect(converted).toEqual(["= 7 câu", "≥ 2 câu"]);

    const headerQuotas = document.querySelector<HTMLElement>("[data-subject-answer-quotas]")!;
    const headerItems = within(headerQuotas).getAllByRole("listitem").map((el) => el.textContent);
    expect(headerItems).toEqual([
      "Một đáp án·7 / 13",
      "Trả lời ngắn (Số nguyên, Số thập phân, Phân số)·≥ 2 / 13",
    ]);
  });

  it("Hóa 13 Tỷ lệ %: Điền định lượng Ít nhất 10 % một mình hiện ≥ 2 câu và ≥ 2 / 13 ở đầu môn", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.answerQuotas = {
        unit: "PERCENT",
        items: [{ answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }],
      };
    });
    await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });

    expect(screen.getByTestId("answer-quota-converted")).toHaveTextContent("≥ 2 câu");
    const headerItems = within(document.querySelector<HTMLElement>("[data-subject-answer-quotas]")!).getAllByRole("listitem");
    expect(headerItems.map((el) => el.textContent)).toEqual(["Trả lời ngắn (Số nguyên, Số thập phân, Phân số)·≥ 2 / 13"]);
  });

  it("hai mục Trả lời ngắn tập rời {Số nguyên} và {Số thập phân} hiện thành hai hàng ở đầu môn", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.answerQuotas = {
        unit: "COUNT",
        items: [
          { answerType: "SHORT_ANSWER", value: 1, operator: "AT_LEAST", answerFormats: ["INTEGER"] },
          { answerType: "SHORT_ANSWER", value: 2, operator: "AT_LEAST", answerFormats: ["DECIMAL"] },
        ],
      };
    });
    await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });

    const headerItems = within(document.querySelector<HTMLElement>("[data-subject-answer-quotas]")!).getAllByRole("listitem");
    expect(headerItems.map((el) => el.textContent)).toEqual([
      "Trả lời ngắn (Số nguyên)·≥ 1 / 13",
      "Trả lời ngắn (Số thập phân)·≥ 2 / 13",
    ]);
  });

  it("TSA AC 103 trên màn: Hóa 13 'Đúng 35 % + Đúng 35 % + Ít nhất 10 %' hiện '= 5 câu', '= 4 câu', '≥ 2 câu'; đổi thứ tự hai mục Đúng đổi thành '= 4 câu', '= 5 câu'", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.answerQuotas = {
        unit: "PERCENT",
        items: [
          { answerType: "SINGLE_CHOICE", value: 35, operator: "EXACT" },
          { answerType: "TRUE_FALSE", value: 35, operator: "EXACT" },
          { answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] },
        ],
      };
    });
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });
    const convertedBefore = [...document.querySelectorAll<HTMLElement>('[data-tsa-answer-quotas] [data-testid="answer-quota-converted"]')].map(
      (el) => el.textContent,
    );
    expect(convertedBefore).toEqual(["= 5 câu", "= 4 câu", "≥ 2 câu"]);

    const quotas = within(document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!);
    await user.click(quotas.getByRole("button", { name: "Xóa mục 1" }));
    await user.click(quotas.getByRole("button", { name: "Thêm mục" }));

    const addedItem = within(document.querySelector<HTMLElement>('[data-answer-quota-item="2"]')!);
    expect(addedItem.getByRole("combobox", { name: "Dạng trả lời của mục 3" })).toHaveTextContent("Một đáp án");
    expect(addedItem.getByRole("combobox", { name: "Toán tử của mục 3" })).toHaveTextContent("Đúng");
    await fillInput(user, addedItem.getByRole("textbox", { name: "Tỷ lệ % của mục 3" }), "35");

    const convertedAfter = [...document.querySelectorAll<HTMLElement>('[data-tsa-answer-quotas] [data-testid="answer-quota-converted"]')].map(
      (el) => el.textContent,
    );
    expect(convertedAfter).toEqual(["= 5 câu", "≥ 2 câu", "= 4 câu"]);
    await pressSave(server, user, sectionId, true);
  });
});

describe("AC-2 (e, f, g, rủi ro): số thập phân, lưu/tải lại Hóa, khóa mục tiêu, 0,1 % và 0 %", () => {
  it("B9 W3: ô % nhận 37,5; nhập 37,55 báo 'Tỷ lệ tối đa một chữ số thập phân' tại ô và chặn PUT", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.answerQuotas = {
        unit: "PERCENT",
        items: [{ answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }],
      };
    });
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });
    const item0 = document.querySelector<HTMLElement>('[data-answer-quota-item="0"]')!;
    const percentInput = within(item0).getByRole("textbox", { name: "Tỷ lệ % của mục 1" });

    await fillInput(user, percentInput, "37,5");
    expect(percentInput).not.toHaveAttribute("aria-invalid");
    expect(within(item0).queryByRole("alert")).toBeNull();
    const saved = await pressSave(server, user, sectionId, true);
    expect((saved.answerQuotas as { items: Array<{ value: number }> }).items[0]!.value).toBe(37.5);

    await fillInput(user, percentInput, "37,55");
    expect(percentInput).toHaveAttribute("aria-invalid", "true");
    expect(percentInput).toHaveAccessibleDescription(/Tỷ lệ tối đa một chữ số thập phân/);
    expect(within(item0).getByRole("alert")).toHaveTextContent("Tỷ lệ tối đa một chữ số thập phân");
    await pressSave(server, user, sectionId, false);
  });

  it("bài từ mẫu Hóa: đổi tập định dạng thật (bỏ Phân số -> lưu -> tải lại {INTEGER, DECIMAL}; bật lại -> lưu -> tải lại) giữ operator = AT_LEAST", async () => {
    const { user, server, sectionId, reload } = await openScience({ templateCode: "TSA_SUBJECT_HOA", subjectCode: "HOA" });
    const item0 = within(document.querySelector<HTMLElement>('[data-answer-quota-item="0"]')!);
    const formats = within(item0.getByRole("group", { name: "Định dạng đáp án của mục 1" }));
    await user.click(formats.getByRole("checkbox", { name: "Phân số" }));
    await fillInput(user, item0.getByRole("textbox", { name: "Số câu của mục 1" }), "2");

    const saved = await pressSave(server, user, sectionId, true);
    expect(saved.answerQuotas).toEqual({
      unit: "COUNT",
      items: [
        {
          answerType: "SHORT_ANSWER",
          operator: "AT_LEAST",
          value: 2,
          answerFormats: ["INTEGER", "DECIMAL"],
        },
      ],
    });

    await reload();
    const reloadedItem = document.querySelector<HTMLElement>('[data-answer-quota-item="0"]')!;
    expect(reloadedItem.querySelector("[data-answer-quota-numeric]")).toHaveTextContent("Điền định lượng");
    const reloadedView = within(reloadedItem);
    expect(reloadedView.getByRole("combobox", { name: "Toán tử của mục 1" })).toHaveTextContent("Ít nhất");
    expect(reloadedView.getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("2");
    const reloadedFormats = within(reloadedView.getByRole("group", { name: "Định dạng đáp án của mục 1" }));
    for (const name of ["Số nguyên", "Số thập phân"]) {
      expect(reloadedFormats.getByRole("checkbox", { name })).toBeChecked();
    }
    for (const name of ["Phân số", "Văn bản", "Công thức hóa học", "Phương trình hóa học"]) {
      expect(reloadedFormats.getByRole("checkbox", { name })).not.toBeChecked();
    }

    await user.click(reloadedFormats.getByRole("checkbox", { name: "Phân số" }));
    const savedAgain = await pressSave(server, user, sectionId, true);
    expect(savedAgain.answerQuotas).toEqual({
      unit: "COUNT",
      items: [
        {
          answerType: "SHORT_ANSWER",
          operator: "AT_LEAST",
          value: 2,
          answerFormats: ["INTEGER", "DECIMAL", "FRACTION"],
        },
      ],
    });

    await reload();
    const reloadedAllFormats = within(screen.getByRole("group", { name: "Định dạng đáp án của mục 1" }));
    for (const name of ["Số nguyên", "Số thập phân", "Phân số"]) {
      expect(reloadedAllFormats.getByRole("checkbox", { name })).toBeChecked();
    }
  });

  it("ô mục tiêu khóa ở FULL và PART, sửa được ở SUBJECT", async () => {
    const full = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    expect(screen.getByTestId("subject-target-locked")).toHaveTextContent("14");
    expect(screen.queryByTestId("subject-target-input")).toBeNull();
    full.view.unmount();

    const part = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA" });
    expect(screen.getByTestId("subject-target-locked")).toHaveTextContent("13");
    expect(screen.queryByTestId("subject-target-input")).toBeNull();
    part.view.unmount();

    const subject = await openScience({ templateCode: "TSA_SUBJECT_LY", subjectCode: "LY" });
    expect(screen.queryByTestId("subject-target-locked")).toBeNull();
    const targetInput = screen.getByTestId("subject-target-input");
    expect(targetInput).toHaveValue("14");
    await fillInput(subject.user, targetInput, "10");
    const saved = await pressSave(subject.server, subject.user, subject.sectionId, true);
    expect(saved.questionCount).toBe(10);
  });

  it("rủi ro: nhập 0,1 % ở Hóa quy đổi 1 và nhận; nhập 0 % ở mục câu số bị chặn", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.answerQuotas = {
        unit: "PERCENT",
        items: [{ answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }],
      };
    });
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });
    const percentInput = screen.getByRole("textbox", { name: "Tỷ lệ % của mục 1" });

    await fillInput(user, percentInput, "0,1");
    await waitFor(() => expect(screen.getByTestId("answer-quota-converted")).toHaveTextContent("≥ 1 câu"));
    expect(screen.queryByTestId("answer-quota-list-error")).toBeNull();
    const saved = await pressSave(server, user, sectionId, true);
    expect((saved.answerQuotas as { items: Array<{ value: number }> }).items[0]!.value).toBe(0.1);

    await fillInput(user, percentInput, "0");
    const listError = screen.getByTestId("answer-quota-list-error");
    expect(listError).toHaveAttribute("role", "alert");
    expect(listError).toHaveTextContent(/Điền định lượng/);
    await pressSave(server, user, sectionId, false);
  });
});

describe("R1-5 / T1-1 (TSA AC 92): R-16 và bảng chuyên đề Vật lí", () => {
  const TSA_AXES = { grades: ["G10", "G11", "G12"], difficulties: ["NB", "TH", "VD", "VDC"] };

  it("(a) độ khó môn 3/5/6 Bắt buộc + bảng chuyên đề Bắt buộc 3/5/6 + dòng chùm khai 3/5/6: không cộng đúp, lưu được một PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" });
    const { editorRoot, editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: /Độ khó/ }));

    expect(editorRoot.querySelector('[data-form-field="DIFFICULTY:NB"]')).toHaveTextContent("Còn lại 3 câu");
    expect(editorRoot.querySelector('[data-form-field="DIFFICULTY:TH"]')).toHaveTextContent("Còn lại 5 câu");
    expect(editorRoot.querySelector('[data-form-field="DIFFICULTY:VD"]')).toHaveTextContent("Còn lại 6 câu");

    const nbInput = editor.getByRole("textbox", { name: /^Nhận biết/ });
    const thInput = editor.getByRole("textbox", { name: /^Thông hiểu/ });
    const vdInput = editor.getByRole("textbox", { name: /^Vận dụng ·/ });
    await fillInput(user, nbInput, "3");
    await fillInput(user, thInput, "5");
    await fillInput(user, vdInput, "6");

    expect(nbInput).not.toHaveAttribute("aria-invalid");
    expect(thInput).not.toHaveAttribute("aria-invalid");
    expect(vdInput).not.toHaveAttribute("aria-invalid");
    expect(editor.queryByText(/các dòng đã chia/)).toBeNull();

    const saved = await pressSave(server, user, sectionId, true);
    const savedMatrix = (saved.blocks as Wire[])[0]!.matrix as { byDifficulty: Array<{ code: string; value: number }> };
    expect(savedMatrix.byDifficulty).toEqual([
      { code: "NB", value: 3 },
      { code: "TH", value: 5 },
      { code: "VD", value: 6 },
      { code: "VDC", value: 0 },
    ]);

    const savedParts = mapParts((putCalls(server).at(-1)!.body as { parts: Wire[] }).parts as never);
    expect(validateDraft(savedParts, TSA_AXES).filter((issue) => issue.code === "ROW_DIFFICULTY_MISMATCH")).toEqual([]);

    await user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const quick = await screen.findByTestId("structure-quick-check-result");
    expect(quick).not.toHaveTextContent(/mức (Nhận biết|Thông hiểu|Vận dụng)/);
  });

  it("(b) độ khó môn 3/5/6 Bắt buộc + bảng chuyên đề Bắt buộc 3/5/6 + dòng chùm khai 3/5/7: lỗi R-16 vượt Vận dụng (7/6) tại ô, không PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("button", { name: "Thêm điều kiện" }));
    await user.click(await screen.findByRole("menuitem", { name: /Độ khó/ }));

    await fillInput(user, editor.getByRole("textbox", { name: /^Nhận biết/ }), "3");
    await fillInput(user, editor.getByRole("textbox", { name: /^Thông hiểu/ }), "5");
    const vdInput = editor.getByRole("textbox", { name: /^Vận dụng ·/ });
    await fillInput(user, vdInput, "7");

    expect(vdInput).toHaveValue("7");
    expect(vdInput).toBeInvalid();
    expect(vdInput).toHaveAccessibleDescription(expect.stringContaining("Vận dụng: môn có 6 câu, các dòng đã chia 7 câu."));
    await pressSave(server, user, sectionId, false);
  });

  it("(c) độ khó mức môn Chỉ đối chiếu, dòng khai hết 2/5/7: lệch 2 != 3 Nhận biết và 7 != 6 Vận dụng ở Kiểm tra cấu trúc, cùng mã và thông điệp như môn DS của kỳ khác", async () => {
    const rowMatrix: Wire = {
      mode: "SEPARATE",
      unit: "COUNT",
      basis: "QUESTION",
      cells: [],
      byGrade: [
        { code: "G10", value: 5 },
        { code: "G11", value: 5 },
        { code: "G12", value: 4 },
      ],
      byDifficulty: [
        { code: "NB", value: 2 },
        { code: "TH", value: 5 },
        { code: "VD", value: 7 },
      ],
    };
    const tsaParts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const ly = findSectionWire(allParts, "LY");
      (ly.matrix as Wire).difficultyEnforcement = "REFERENCE";
      (ly.blocks as Wire[])[0]!.matrix = structuredClone(rowMatrix);
    });
    const sptParts = [
      wirePart([
        wireSection(
          "sec-spt-ly",
          "LY",
          [wireBlock("b-spt", { name: "Dong 1", questionCount: 14, matrix: structuredClone(rowMatrix) })],
          {
            questionCount: 14,
            matrix: {
              mode: "SEPARATE",
              unit: "COUNT",
              basis: "QUESTION",
              cells: [],
              byGrade: [],
              byDifficulty: [
                { code: "NB", value: 3 },
                { code: "TH", value: 5 },
                { code: "VD", value: 6 },
              ],
              gradeEnforcement: "REFERENCE",
              difficultyEnforcement: "REFERENCE",
            },
          },
        ),
      ]),
    ];

    const tsaMismatches = validateDraft(mapParts(tsaParts as never), TSA_AXES)
      .filter((issue) => issue.code === "ROW_DIFFICULTY_MISMATCH")
      .map(({ code, difficultyCode, required, available }) => ({ code, difficultyCode, required, available }));
    const sptMismatches = validateDraft(mapParts(sptParts as never), TSA_AXES)
      .filter((issue) => issue.code === "ROW_DIFFICULTY_MISMATCH")
      .map(({ code, difficultyCode, required, available }) => ({ code, difficultyCode, required, available }));
    const expectedMismatches = [
      { code: "ROW_DIFFICULTY_MISMATCH", difficultyCode: "NB", required: 3, available: 2 },
      { code: "ROW_DIFFICULTY_MISMATCH", difficultyCode: "VD", required: 6, available: 7 },
    ];
    expect(tsaMismatches).toEqual(expectedMismatches);
    expect(sptMismatches).toEqual(expectedMismatches);

    const tsaRun = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "LY", parts: tsaParts });
    await tsaRun.user.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const tsaQuick = await screen.findByTestId("structure-quick-check-result");
    const tsaMessages = within(tsaQuick)
      .getAllByRole("listitem")
      .map((item) => item.querySelector("span")?.textContent ?? "");
    const expectedMessages = [
      "Vật lí: mức Nhận biết của môn là 3 câu, các dòng chia 2 câu.",
      "Vật lí: mức Vận dụng của môn là 6 câu, các dòng chia 7 câu.",
    ];
    expect(tsaMessages).toEqual(expectedMessages);
    tsaRun.view.unmount();

    const sptUser = userEvent.setup({ delay: null });
    const sptBoot = boot({ kind: "SPT", parts: sptParts, examOverrides: { scope: "PART", timing: "PER_PART" } });
    sptBoot.server.on("GET", EXAM_KINDS_PATH, { status: 200, body: examKindsWire("vi") });
    openStructure("?section=sec-spt-ly");
    await screen.findByRole("heading", { name: "Các dòng lấy câu" });
    await sptUser.click(screen.getByRole("button", { name: "Kiểm tra cấu trúc" }));
    const sptQuick = await screen.findByTestId("structure-quick-check-result");
    const sptMessages = within(sptQuick)
      .getAllByRole("listitem")
      .map((item) => item.querySelector("span")?.textContent ?? "");
    expect(sptMessages).toEqual(expectedMessages);
    expect(tsaMessages).toEqual(sptMessages);
  });
});

describe("Hồi quy r1: R1-3 dọn ô chùm khi đổi câu đơn và R1-4 tỷ lệ hai chữ số ở ma trận Khoa học", () => {
  it("R1-3 Vật lí FULL: dòng 1 sửa 2 chùm × 5; dòng 2 chọn Câu chùm → Chùm trong khoảng → xóa trống Số chùm tối thiểu → đổi Câu đơn 4 câu → đúng một PUT", async () => {
    const { user, server, sectionId, blockId } = await openScience({ templateCode: "TSA_FULL", subjectCode: "LY" });
    const { editor } = await openRowEditor(user, blockId);
    await user.click(editor.getByRole("radio", { name: "Cỡ cố định" }));
    await fillInput(user, editor.getByRole("textbox", { name: "Số chùm" }), "2");
    await fillInput(user, editor.getByRole("textbox", { name: "Số câu con mỗi chùm" }), "5");

    await user.click(screen.getByRole("button", { name: "Thêm dòng" }));
    const rows = [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
    const secondId = rows[1]!.dataset.formRow!;
    const editor2 = within(document.querySelector<HTMLElement>(`[data-form-row-editor="${secondId}"]`)!);
    await user.click(editor2.getByRole("radio", { name: "Câu chùm" }));
    await user.click(editor2.getByRole("radio", { name: "Chùm trong khoảng" }));

    const minSetsInput = editor2.getByRole("textbox", { name: "Số chùm tối thiểu" });
    await user.clear(minSetsInput);
    expect(minSetsInput).toHaveAttribute("aria-invalid", "true");

    await user.click(editor2.getByRole("radio", { name: "Câu đơn" }));
    await fillInput(user, editor2.getByRole("textbox", { name: "Số câu cần lấy" }), "4");

    const saved = await pressSave(server, user, sectionId, true);
    expect(putCalls(server)).toHaveLength(1);
    expect(saved.blocks).toHaveLength(2);
    expect((saved.blocks as Wire[])[0]).toMatchObject({ questionType: "QUESTION_SET", setCount: 2, setSize: 5, questionCount: 10 });
    expect((saved.blocks as Wire[])[1]).toMatchObject({ questionType: "SINGLE_CHOICE", questionCount: 4 });
  });

  it("R1-4 Hóa ma trận môn Tỷ lệ % 37,55 + 62,45: lỗi tại ô, không PUT; sửa thành 37,5 + 62,5 thì lưu được", async () => {
    const parts = scienceParts("TSA_PART_SCIENCE", (allParts) => {
      const hoa = findSectionWire(allParts, "HOA");
      hoa.matrix = {
        mode: "SEPARATE",
        unit: "PERCENT",
        basis: "QUESTION",
        cells: [],
        byGrade: [
          { code: "G10", value: 40 },
          { code: "G11", value: 60 },
        ],
        byDifficulty: [{ code: "NB", value: 100 }],
        gradeEnforcement: "REQUIRED",
        difficultyEnforcement: "REQUIRED",
      };
    });
    const { user, server, sectionId } = await openScience({ templateCode: "TSA_PART_SCIENCE", subjectCode: "HOA", parts });
    const refDetails = document.querySelector<HTMLElement>("[data-reference-block]")!;
    if (!refDetails.hasAttribute("open")) await user.click(within(refDetails).getByText("Phân bổ đối chiếu"));

    const gradeDim = within(document.querySelector<HTMLElement>('[data-reference-dimension="GRADE"]')!);
    const g10Input = gradeDim.getByRole("textbox", { name: "Khối lớp: Lớp 10, tỷ lệ" });
    const g11Input = gradeDim.getByRole("textbox", { name: "Khối lớp: Lớp 11, tỷ lệ" });
    await fillInput(user, g10Input, "37,55");
    await fillInput(user, g11Input, "62,45");

    const decimalErrors = refDetails.querySelectorAll("[data-percent-decimals-error]");
    expect(decimalErrors).toHaveLength(2);
    expect(decimalErrors[0]).toHaveTextContent("Tỷ lệ chỉ nhận tối đa 1 chữ số thập phân.");
    expect(g10Input).toHaveAttribute("aria-invalid", "true");
    expect(g11Input).toHaveAttribute("aria-invalid", "true");
    await pressSave(server, user, sectionId, false);

    await fillInput(user, g10Input, "37,5");
    await fillInput(user, g11Input, "62,5");
    expect(refDetails.querySelector("[data-percent-decimals-error]")).toBeNull();
    await pressSave(server, user, sectionId, true);
  });
});
