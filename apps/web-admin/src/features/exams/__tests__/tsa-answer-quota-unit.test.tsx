import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import { getContentReferenceFixture } from "@/test/fixtures/content-reference";
import { renderWithProviders } from "@/test/render";
import { mapParts } from "../api-mapping";
import { examTabHref } from "../editor-tabs";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { RowListForm } from "../subject-forms/row-list-form";
import type { AnswerQuotas, ExamSection } from "../types";
import { EXAM_ID, TSA_STRUCTURE_RULES } from "./fake-exams-server";
import tsaTexts from "./fixtures/tsa-reference-texts.json";
import { openStructure, putCalls, sectionsOf, type Wire } from "./subject-form-harness";
import { part as buildPart } from "./subject-form-builders";
import { MATH_AXES, MATH_LABELS } from "./tsa-math-harness";
import { bootTsa, patchTsaReference, tsaTemplateWire, type TsaTemplateCode } from "./tsa-payload-harness";

const TSA_GRADES = new Set(tsaTexts.grades.map((item) => item.code));
const TSA_DIFFICULTIES = new Set(tsaTexts.difficulties.map((item) => item.code));

function tsaScienceReference(reference: ContentReference, locale: "vi" | "en"): ContentReference {
  const patched = patchTsaReference(reference, locale);
  return {
    ...patched,
    grades: patched.grades.filter((item) => TSA_GRADES.has(item.code)),
    difficulties: patched.difficulties.filter((item) => TSA_DIFFICULTIES.has(item.code)),
  };
}

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const getContentReference = async (locale?: "vi" | "en") =>
    tsaScienceReference(await getContentReferenceFixture(locale), locale === "en" ? "en" : "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const routerMock = vi.hoisted(() => ({ push: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => routerMock }));

beforeEach(() => {
  routerMock.push.mockReset();
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const HOA_NUMERIC_COUNT: AnswerQuotas = {
  unit: "COUNT",
  items: [{ answerType: "SHORT_ANSWER", value: 1, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }],
};

const HOA_NUMERIC_PERCENT: AnswerQuotas = {
  unit: "PERCENT",
  items: [{ answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }],
};

function hoaParts(answerQuotas?: AnswerQuotas): { parts: Wire[]; sectionId: string } {
  const parts = structuredClone(tsaTemplateWire("TSA_SUBJECT_HOA").structure.parts) as unknown as Wire[];
  const section = (parts[0]!.sections as Wire[])[0]!;
  if (answerQuotas) section.answerQuotas = structuredClone(answerQuotas) as unknown as Wire;
  return { parts, sectionId: section.id as string };
}

async function openQuotaUnitConfirm(user: UserEvent, buttonName: string) {
  const region = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
  await user.click(within(region).getByRole("button", { name: buttonName }));
  return screen.findByRole("dialog");
}

async function openQuotaUnitDraft(user: UserEvent, buttonName: string) {
  const dialog = await openQuotaUnitConfirm(user, buttonName);
  await user.click(within(dialog).getByRole("button", { name: "Đổi đơn vị" }));
  return document.querySelector<HTMLElement>("[data-answer-quota-draft]")!;
}

async function touchFirstRowName(user: UserEvent) {
  const row = document.querySelector<HTMLElement>("[data-form-row]")!;
  await user.click(within(row).getByRole("button", { name: /^Sửa dòng/ }));
  const nameField = await screen.findByRole("textbox", { name: new RegExp(tsaTexts.ui.rowName) });
  await user.type(nameField, "X");
}

describe("AC-6 (P10-4, B9 W16, D-22): vùng soạn đổi đơn vị danh sách chỉ tiêu dạng TSA", () => {
  it("bài Hóa: Hủy xác nhận giữ nguyên bản nháp; vùng trống giữ dạng và tập; quy đổi ≥ 2 trước Áp dụng; Hủy vùng giữ COUNT; Áp dụng và tải lại giữ PERCENT", async () => {
    const user = userEvent.setup({ delay: null });
    const { parts, sectionId } = hoaParts();
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_HOA", parts });
    const view = openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });
    const region = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Số câu");
    expect(region.querySelector("[data-answer-quota-numeric]")).toHaveTextContent("Điền định lượng");
    expect(within(region).getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("1");
    expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull();

    const confirmDialog = await openQuotaUnitConfirm(user, "Đổi sang Tỷ lệ %");
    expect(confirmDialog).toHaveTextContent("Đổi danh sách sang Tỷ lệ %?");
    expect(confirmDialog).toHaveTextContent("Đổi đơn vị sẽ xóa số đã nhập của danh sách");
    await user.click(within(confirmDialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(document.querySelector("[data-answer-quota-draft]")).toBeNull();
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Số câu");
    expect(within(region).getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("1");
    expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull();

    let draft = await openQuotaUnitDraft(user, "Đổi sang Tỷ lệ %");
    expect(within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 1" })).toHaveValue("");
    expect(draft).toHaveTextContent("Trả lời ngắn");
    expect(draft).toHaveTextContent("Số nguyên, Số thập phân, Phân số");
    expect(draft).toHaveTextContent("Ít nhất");
    expect(within(draft).getByRole("button", { name: "Áp dụng" })).toBeDisabled();

    await user.type(within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 1" }), "10");
    expect(within(draft).getByTestId("answer-quota-draft-converted")).toHaveTextContent("≥ 2 câu");
    expect(within(draft).getByRole("button", { name: "Áp dụng" })).toBeEnabled();
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Số câu");

    await user.click(within(draft).getByRole("button", { name: "Hủy" }));
    expect(document.querySelector("[data-answer-quota-draft]")).toBeNull();
    expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull();

    await touchFirstRowName(user);
    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const afterCancelSection = sectionsOf(putCalls(server)[0]!.body)[sectionId] as { answerQuotas: AnswerQuotas };
    expect(afterCancelSection.answerQuotas).toEqual(HOA_NUMERIC_COUNT);

    await waitFor(() => expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull());

    draft = await openQuotaUnitDraft(user, "Đổi sang Tỷ lệ %");
    await user.type(within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 1" }), "10");
    await user.click(within(draft).getByRole("button", { name: "Áp dụng" }));
    expect(document.querySelector("[data-answer-quota-draft]")).toBeNull();
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Tỷ lệ %");
    expect(within(region).getByTestId("answer-quota-converted")).toHaveTextContent("≥ 2 câu");

    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(2));
    const savedSection = sectionsOf(putCalls(server)[1]!.body)[sectionId] as { answerQuotas: AnswerQuotas };
    expect(savedSection.answerQuotas).toEqual(HOA_NUMERIC_PERCENT);

    view.unmount();
    openStructure(`?section=${sectionId}`);
    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });
    const reloadedRegion = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    expect(within(reloadedRegion).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Tỷ lệ %");
    expect(within(reloadedRegion).getByRole("textbox", { name: "Tỷ lệ % của mục 1" })).toHaveValue("10");
    expect(within(reloadedRegion).getByTestId("answer-quota-converted")).toHaveTextContent("≥ 2 câu");
  }, 15_000);

  it("chiều ngược (Tỷ lệ % -> Số câu): hộp xác nhận, Hủy giữ %, vùng trống, Hủy vùng, Áp dụng lưu unit COUNT", async () => {
    const user = userEvent.setup({ delay: null });
    const { parts, sectionId } = hoaParts(HOA_NUMERIC_PERCENT);
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_HOA", parts });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });
    const region = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Tỷ lệ %");
    expect(within(region).getByRole("textbox", { name: "Tỷ lệ % của mục 1" })).toHaveValue("10");

    const confirmDialog = await openQuotaUnitConfirm(user, "Đổi sang Số câu");
    expect(confirmDialog).toHaveTextContent("Đổi danh sách sang Số câu?");
    await user.click(within(confirmDialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Tỷ lệ %");
    expect(within(region).getByRole("textbox", { name: "Tỷ lệ % của mục 1" })).toHaveValue("10");

    let draft = await openQuotaUnitDraft(user, "Đổi sang Số câu");
    expect(draft).toHaveTextContent("Nhập lại danh sách theo Số câu");
    expect(within(draft).getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("");
    expect(within(draft).getByRole("button", { name: "Áp dụng" })).toBeDisabled();
    await user.click(within(draft).getByRole("button", { name: "Hủy" }));
    expect(document.querySelector("[data-answer-quota-draft]")).toBeNull();
    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Tỷ lệ %");

    draft = await openQuotaUnitDraft(user, "Đổi sang Số câu");
    await user.type(within(draft).getByRole("textbox", { name: "Số câu của mục 1" }), "2");
    expect(within(draft).getByRole("button", { name: "Áp dụng" })).toBeEnabled();
    await user.click(within(draft).getByRole("button", { name: "Áp dụng" }));

    expect(within(region).getByTestId("answer-quota-unit")).toHaveTextContent("Đơn vị: Số câu");
    expect(within(region).getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("2");
    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const savedSection = sectionsOf(putCalls(server)[0]!.body)[sectionId] as { answerQuotas: AnswerQuotas };
    expect(savedSection.answerQuotas).toEqual({
      unit: "COUNT",
      items: [{ answerType: "SHORT_ANSWER", value: 2, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] }],
    });
  });

  it("Áp dụng tắt khi: còn ô trống; Ít nhất 0 % ở mục câu số; Một lựa chọn Đúng 90 % + Ít nhất 15 % trên 13 câu (14 > 13)", async () => {
    const user = userEvent.setup({ delay: null });
    const { parts, sectionId } = hoaParts({
      unit: "COUNT",
      items: [
        { answerType: "SINGLE_CHOICE", value: 10, operator: "EXACT" },
        { answerType: "SHORT_ANSWER", value: 1, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] },
      ],
    });
    bootTsa({ templateCode: "TSA_SUBJECT_HOA", parts });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });
    const draft = await openQuotaUnitDraft(user, "Đổi sang Tỷ lệ %");
    const applyButton = within(draft).getByRole("button", { name: "Áp dụng" });
    const firstInput = within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 1" });
    const secondInput = within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 2" });

    expect(applyButton).toBeDisabled();

    await user.type(firstInput, "50");
    expect(applyButton).toBeDisabled();

    await user.type(secondInput, "0");
    expect(within(draft).getByTestId("answer-quota-draft-error")).toHaveTextContent('Cần mục "Điền định lượng"');
    expect(applyButton).toBeDisabled();

    await user.clear(firstInput);
    await user.type(firstInput, "90");
    await user.clear(secondInput);
    await user.type(secondInput, "15");
    expect(within(draft).getByTestId("answer-quota-draft-error")).toHaveTextContent("14 câu, môn có 13 câu");
    expect(applyButton).toBeDisabled();

    await user.clear(firstInput);
    await user.type(firstInput, "50");
    expect(within(draft).queryByTestId("answer-quota-draft-error")).toBeNull();
    expect(within(draft).getAllByTestId("answer-quota-draft-converted").map((el) => el.textContent)).toEqual(["= 7 câu", "≥ 2 câu"]);
    expect(applyButton).toBeEnabled();
  });

  it.each<[TsaTemplateCode, string, string]>([
    ["TSA_SUBJECT_TOAN", "TOAN", "Toán học"],
    ["TSA_SUBJECT_VAN", "VAN", "Ngữ văn"],
    ["TSA_SUBJECT_LY", "LY", "Vật lí"],
    ["TSA_SUBJECT_HOA", "HOA", "Hóa học"],
    ["TSA_SUBJECT_SINH", "SINH", "Sinh học"],
  ])(
    "%s · cặp TSA %s: có đúng một nút đổi đơn vị danh sách và Áp dụng đổi bản nháp đúng 1 lần",
    async (templateCode, subjectCode, subjectName) => {
      const user = userEvent.setup({ delay: null });
      const reference = tsaScienceReference(await getContentReferenceFixture("vi"), "vi");
      const rawTemplateParts = tsaTemplateWire(templateCode).structure.parts;
      const mapped = mapParts(rawTemplateParts as never);
      const partData = mapped[0]!;
      const loadedSection = partData.sections.find((sec) => sec.subjectCode === subjectCode)!;
      const initialSection: ExamSection = loadedSection.answerQuotas
        ? loadedSection
        : {
            ...loadedSection,
            answerQuotas: { unit: "COUNT", items: [{ answerType: "SINGLE_CHOICE", value: 10, operator: "AT_LEAST" }] },
          };

      const rawInputs = createRawInputStore();
      const onChangeSpy = vi.fn();
      let latest = initialSection;

      function Harness() {
        const [section, setSection] = useState(initialSection);
        latest = section;
        const currentPart = buildPart(partData.id, [section]);
        return (
          <RowListForm
            context={{ part: currentPart, option: null, section, location: { partId: currentPart.id, optionId: null, sectionId: section.id } }}
            subjectName={subjectName}
            axes={MATH_AXES}
            labels={MATH_LABELS}
            reference={reference}
            onChange={(update) => {
              onChangeSpy();
              setSection(update);
            }}
            examId="exam-tsa"
            examKind="TSA"
            rawInputs={rawInputs}
            rules={TSA_STRUCTURE_RULES}
            scope="SUBJECT"
          />
        );
      }

      renderWithProviders(<Harness />);

      const regions = document.querySelectorAll<HTMLElement>("[data-tsa-answer-quotas]");
      expect(regions).toHaveLength(1);
      const region = regions[0]!;
      expect(within(region).getAllByRole("button", { name: /^Đổi sang / })).toHaveLength(1);
      expect(within(region).queryAllByRole("radio")).toHaveLength(0);

      const cancelConfirm = await openQuotaUnitConfirm(user, "Đổi sang Tỷ lệ %");
      await user.click(within(cancelConfirm).getByRole("button", { name: "Hủy" }));
      expect(onChangeSpy).toHaveBeenCalledTimes(0);

      let draft = await openQuotaUnitDraft(user, "Đổi sang Tỷ lệ %");
      await user.type(within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 1" }), "10");
      expect(onChangeSpy).toHaveBeenCalledTimes(0);
      await user.click(within(draft).getByRole("button", { name: "Hủy" }));
      expect(onChangeSpy).toHaveBeenCalledTimes(0);
      expect(latest.answerQuotas?.unit).toBe("COUNT");

      draft = await openQuotaUnitDraft(user, "Đổi sang Tỷ lệ %");
      await user.type(within(draft).getByRole("textbox", { name: "Tỷ lệ % của mục 1" }), "10");
      await user.click(within(draft).getByRole("button", { name: "Áp dụng" }));
      expect(onChangeSpy).toHaveBeenCalledTimes(1);
      expect(latest.answerQuotas).toMatchObject({ unit: "PERCENT", items: [{ value: 10 }] });
    },
  );
});

describe("Kế hoạch dòng 1450: cảnh báo rời trang của vùng soạn đổi đơn vị danh sách", () => {
  it("vùng soạn mở -> bật cảnh báo rời trang (beforeunload, chuyển tab) và chặn lưu; Hủy/đóng -> hết cảnh báo", async () => {
    const user = userEvent.setup({ delay: null });
    const { parts, sectionId } = hoaParts();
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_HOA", parts, examOverrides: { id: EXAM_ID } });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });

    const cleanUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(cleanUnload);
    expect(cleanUnload.defaultPrevented).toBe(false);
    expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull();

    const confirmDialog = await openQuotaUnitConfirm(user, "Đổi sang Tỷ lệ %");
    await user.click(within(confirmDialog).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    const afterCancelConfirmUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(afterCancelConfirmUnload);
    expect(afterCancelConfirmUnload.defaultPrevented).toBe(false);
    expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull();

    const draft = await openQuotaUnitDraft(user, "Đổi sang Tỷ lệ %");
    expect(await screen.findByText(tsaTexts.ui.unsaved)).toBeInTheDocument();

    const dirtyUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(dirtyUnload);
    expect(dirtyUnload.defaultPrevented).toBe(true);

    const link = document.createElement("a");
    link.href = examTabHref(EXAM_ID, "review");
    link.textContent = "Kiem tra";
    document.body.append(link);
    await user.click(link);
    const leaveDialog = await screen.findByRole("dialog");
    expect(routerMock.push).not.toHaveBeenCalled();
    await user.click(within(leaveDialog).getByRole("button", { name: "Ở lại" }));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    link.remove();

    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    expect(putCalls(server)).toHaveLength(0);

    await user.click(within(draft).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(document.querySelector("[data-answer-quota-draft]")).toBeNull());
    await waitFor(() => expect(screen.queryByText(tsaTexts.ui.unsaved)).toBeNull());

    const afterCloseUnload = new Event("beforeunload", { cancelable: true });
    window.dispatchEvent(afterCloseUnload);
    expect(afterCloseUnload.defaultPrevented).toBe(false);
    expect(screen.getByRole("textbox", { name: "Số câu của mục 1" })).toHaveValue("1");
  });
});

describe("Hồi quy R1-2: xóa mục chỉ tiêu dạng giữ rawInputs các mục còn lại và dọn đúng mục bị xóa", () => {
  it("Hóa Tỷ lệ %, có mục mới trống và mục đang gõ '37,55': xóa mục khác giữ nguyên chữ và lỗi, không PUT; xóa chính mục '37,55' thì hết lỗi và không rò sang mục sau", async () => {
    const user = userEvent.setup({ delay: null });
    const { parts, sectionId } = hoaParts({
      unit: "PERCENT",
      items: [
        { answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST", answerFormats: ["INTEGER", "DECIMAL", "FRACTION"] },
        { answerType: "SINGLE_CHOICE", value: 30, operator: "EXACT" },
        { answerType: "TRUE_FALSE", value: 20, operator: "AT_LEAST" },
      ],
    });
    const { server } = bootTsa({ templateCode: "TSA_SUBJECT_HOA", parts });
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });
    const region = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;

    await user.click(within(region).getByRole("button", { name: "Thêm mục" }));
    const newItemRow = within(document.querySelector<HTMLElement>('[data-answer-quota-item="3"]')!);
    await user.click(newItemRow.getByRole("combobox", { name: "Toán tử của mục 4" }));
    await user.click(screen.getByRole("option", { name: "Ít nhất" }));
    expect(newItemRow.getByRole("textbox", { name: "Tỷ lệ % của mục 4" })).toHaveValue("");
    expect(newItemRow.getByRole("alert")).toHaveTextContent("Nhập giá trị");

    const item3Input = within(document.querySelector<HTMLElement>('[data-answer-quota-item="2"]')!).getByRole("textbox", {
      name: "Tỷ lệ % của mục 3",
    });
    await user.clear(item3Input);
    await user.type(item3Input, "37,55");
    expect(item3Input).toHaveAttribute("aria-invalid", "true");
    expect(within(document.querySelector<HTMLElement>('[data-answer-quota-item="2"]')!).getByRole("alert")).toHaveTextContent(
      "Tỷ lệ tối đa một chữ số thập phân",
    );

    await user.click(within(region).getByRole("button", { name: "Xóa mục 2" }));

    const survivingTyped = document.querySelector<HTMLElement>('[data-answer-quota-item="1"]')!;
    const survivingTypedInput = within(survivingTyped).getByRole("textbox", { name: "Tỷ lệ % của mục 2" });
    expect(survivingTypedInput).toHaveValue("37,55");
    expect(survivingTypedInput).toHaveAttribute("aria-invalid", "true");
    expect(within(survivingTyped).getByRole("alert")).toHaveTextContent("Tỷ lệ tối đa một chữ số thập phân");

    const survivingEmpty = document.querySelector<HTMLElement>('[data-answer-quota-item="2"]')!;
    const survivingEmptyInput = within(survivingEmpty).getByRole("textbox", { name: "Tỷ lệ % của mục 3" });
    expect(survivingEmptyInput).toHaveValue("");
    expect(survivingEmptyInput).toHaveAttribute("aria-invalid", "true");
    expect(within(survivingEmpty).getByRole("alert")).toHaveTextContent("Nhập giá trị");

    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    const { promise, resolve } = Promise.withResolvers<void>();
    setTimeout(resolve, 50);
    await promise;
    expect(putCalls(server)).toHaveLength(0);

    await user.type(survivingEmptyInput, "15");
    expect(survivingEmptyInput).not.toHaveAttribute("aria-invalid");

    await user.click(within(region).getByRole("button", { name: "Xóa mục 2" }));
    expect(within(region).queryByText("Tỷ lệ tối đa một chữ số thập phân")).toBeNull();

    const shiftedAfterRow = document.querySelector<HTMLElement>('[data-answer-quota-item="1"]')!;
    const shiftedInput = within(shiftedAfterRow).getByRole("textbox", { name: "Tỷ lệ % của mục 2" });
    expect(shiftedInput).toHaveValue("15");
    expect(shiftedInput).not.toHaveAttribute("aria-invalid");
    expect(within(shiftedAfterRow).queryByRole("alert")).toBeNull();

    await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    const savedQuotas = (sectionsOf(putCalls(server)[0]!.body)[sectionId] as { answerQuotas: AnswerQuotas }).answerQuotas;
    expect(savedQuotas.items).toHaveLength(2);
    expect(savedQuotas.items).toMatchObject([
      { answerType: "SHORT_ANSWER", value: 10 },
      { answerType: "MATCHING", value: 15, operator: "AT_LEAST" },
    ]);
  });
});
