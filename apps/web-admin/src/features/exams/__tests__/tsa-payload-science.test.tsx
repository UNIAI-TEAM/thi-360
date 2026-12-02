import { cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import { getContentReferenceFixture } from "@/test/fixtures/content-reference";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID } from "./fake-exams-server";
import tsaTexts from "./fixtures/tsa-reference-texts.json";
import { openStructure, type Wire } from "./subject-form-harness";
import { bootTsa, diffTsaWire, openTsaRowsAndSaveUnchanged, patchTsaReference, tsaTemplateWire, type TsaTemplateCode } from "./tsa-payload-harness";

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

const VIETNAMESE_DIACRITICS = /[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ]/i;

const INTERACTIVE_SELECTOR =
  'button:not([disabled]), input:not([disabled]), select:not([disabled]), [role="combobox"]:not([aria-disabled="true"]), [role="checkbox"]:not([aria-disabled="true"]), [role="radio"]:not([disabled])';

function interactiveControls(root: HTMLElement): HTMLElement[] {
  return [...root.querySelectorAll<HTMLElement>(INTERACTIVE_SELECTOR)];
}

function textWithoutExamContent(root: HTMLElement): string {
  const clone = root.cloneNode(true) as HTMLElement;
  for (const el of clone.querySelectorAll("[data-exam-content]")) el.remove();
  return clone.textContent ?? "";
}

describe("AC-5 (TSA AC 47): mở và lưu không sửa giữ nguyên thân PUT cho các môn Khoa học", () => {
  it.each<[TsaTemplateCode, string]>([
    ["TSA_SUBJECT_LY", "LY"],
    ["TSA_SUBJECT_HOA", "HOA"],
    ["TSA_SUBJECT_SINH", "SINH"],
    ["TSA_PART_SCIENCE", "LY"],
    ["TSA_PART_SCIENCE", "HOA"],
    ["TSA_PART_SCIENCE", "SINH"],
    ["TSA_FULL", "LY"],
    ["TSA_FULL", "HOA"],
    ["TSA_FULL", "SINH"],
  ])(
    "%s · môn %s: mở form DS không thông báo full-form và lưu không sửa cho diffTsaWire rỗng",
    async (templateCode, subjectCode) => {
      const { loadedParts, sentParts } = await openTsaRowsAndSaveUnchanged({ templateCode, subjectCode });
      expect(diffTsaWire(loadedParts, sentParts)).toEqual([]);
    },
    30_000,
  );
});

describe("AC-5: bàn phím, tên truy cập và đa ngôn ngữ vi / en cho trình sửa chỉ tiêu dạng, chùm Khoa học và bảng chuyên đề", () => {
  it("mọi điều khiển có tên truy cập, tabIndex >= 0, đi Tab theo thứ tự đọc và hộp xác nhận đổi đơn vị mở/đóng bằng bàn phím", async () => {
    const user = userEvent.setup({ delay: null });
    const { wireParts } = bootTsa({ templateCode: "TSA_SUBJECT_HOA" });
    const sectionId = ((wireParts[0]!.sections as Array<{ id: string }>)[0]!.id);
    openStructure(`?section=${sectionId}`);

    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });
    const row = document.querySelector<HTMLElement>("[data-form-row]")!;
    await user.click(within(row).getByRole("button", { name: /^Sửa dòng/ }));

    const answerQuotas = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    const scienceRow = document.querySelector<HTMLElement>("[data-tsa-science-row]")!;
    const topicMatrix = document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!;
    expect(answerQuotas).toBeInTheDocument();
    expect(scienceRow).toBeInTheDocument();
    expect(topicMatrix).toBeInTheDocument();

    for (const region of [answerQuotas, scienceRow, topicMatrix]) {
      const controls = interactiveControls(region);
      expect(controls.length).toBeGreaterThan(0);
      for (const control of controls) {
        expect(control).toHaveAccessibleName();
        expect(control.tabIndex).toBeGreaterThanOrEqual(0);
      }
    }

    await user.click(within(scienceRow).getByRole("radio", { name: "Cỡ cố định" }));
    for (const control of interactiveControls(scienceRow)) {
      expect(control).toHaveAccessibleName();
      expect(control.tabIndex).toBeGreaterThanOrEqual(0);
    }
    await user.click(within(scienceRow).getByRole("radio", { name: "Chùm trong khoảng" }));

    const switchButton = within(answerQuotas).getByRole("button", { name: "Đổi sang Tỷ lệ %" });
    switchButton.focus();
    expect(switchButton).toHaveFocus();
    const expectedQuotaOrder = [
      within(answerQuotas).getByRole("combobox", { name: "Dạng trả lời của mục 1" }),
      within(answerQuotas).getByRole("combobox", { name: "Toán tử của mục 1" }),
      within(answerQuotas).getByRole("textbox", { name: "Số câu của mục 1" }),
      within(answerQuotas).getByRole("button", { name: "Xóa mục 1" }),
      within(answerQuotas).getByRole("checkbox", { name: "Số nguyên" }),
    ];
    for (const expected of expectedQuotaOrder) {
      await user.tab();
      expect(expected).toHaveFocus();
    }

    const setCountMin = within(scienceRow).getByRole("textbox", { name: "Số chùm tối thiểu" });
    setCountMin.focus();
    expect(setCountMin).toHaveFocus();
    const expectedScienceOrder = [
      within(scienceRow).getByRole("textbox", { name: "Số chùm tối đa" }),
      within(scienceRow).getByRole("textbox", { name: "Cỡ chùm tối thiểu" }),
      within(scienceRow).getByRole("textbox", { name: "Cỡ chùm tối đa" }),
      within(scienceRow).getByRole("textbox", { name: "Tổng số câu con" }),
    ];
    for (const expected of expectedScienceOrder) {
      await user.tab();
      expect(expected).toHaveFocus();
    }

    const firstTopicRow = topicMatrix.querySelector<HTMLElement>("tbody tr[data-topic-row]")!;
    const topicNameInput = within(firstTopicRow).getByRole("textbox", { name: "Tên chuyên đề ở dòng 1" });
    topicNameInput.focus();
    expect(topicNameInput).toHaveFocus();
    let previous: Element = topicNameInput;
    for (let step = 0; step < 5; step += 1) {
      await user.tab();
      const active = document.activeElement!;
      expect(firstTopicRow.contains(active)).toBe(true);
      expect(Boolean(previous.compareDocumentPosition(active) & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true);
      previous = active;
    }

    switchButton.focus();
    await user.keyboard("{Enter}");
    let dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("Đổi danh sách sang Tỷ lệ %?");
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());

    switchButton.focus();
    await user.keyboard(" ");
    dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent("Đổi danh sách sang Tỷ lệ %?");
    await user.keyboard("{Escape}");
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  }, 15_000);

  it("locale en: hiện đúng nhãn tiếng Anh và không còn chuỗi tiếng Việt ở các khối Khoa học và chỉ tiêu dạng", async () => {
    const user = userEvent.setup({ delay: null });
    const { wireParts } = bootTsa({ templateCode: "TSA_SUBJECT_HOA", locale: "en" });
    const sectionId = ((wireParts[0]!.sections as Array<{ id: string }>)[0]!.id);
    window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=${sectionId}`);
    renderWithProviders(<ExamStructureView examId={EXAM_ID} />, { locale: "en", messages: en });

    await screen.findByRole("heading", { name: "Question rows" });
    const row = document.querySelector<HTMLElement>("[data-form-row]")!;
    await user.click(within(row).getByRole("button", { name: /^Edit row/ }));

    const answerQuotas = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    const topicMatrix = document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!;
    const scienceHeader = document.querySelector<HTMLElement>("[data-tsa-science-header]")!;
    const scienceRow = document.querySelector<HTMLElement>("[data-tsa-science-row]")!;

    expect(within(answerQuotas).getByRole("heading", { name: "Answer type quotas" })).toBeInTheDocument();
    expect(within(answerQuotas).getByTestId("answer-quota-unit")).toHaveTextContent("Unit: Questions");
    expect(within(answerQuotas).getByRole("button", { name: "Switch to Percent" })).toBeInTheDocument();
    expect(answerQuotas.querySelector("[data-answer-quota-numeric]")).toHaveTextContent("Numeric answer");
    expect(within(answerQuotas).getByRole("button", { name: "Add item" })).toBeInTheDocument();

    expect(within(topicMatrix).getByRole("heading", { name: "Topic × difficulty table" })).toBeInTheDocument();
    expect(within(topicMatrix).getByRole("button", { name: "Add topic row" })).toBeInTheDocument();
    expect(topicMatrix).toHaveTextContent("Required");
    expect(topicMatrix).toHaveTextContent("Choose MAPID");

    expect(scienceHeader).toHaveTextContent("Subject limits:");
    expect(within(scienceHeader).getByTestId("science-set-span")).toHaveTextContent("The set rows give 3 sets.");
    expect(scienceRow).toHaveTextContent("Set layout");
    expect(scienceRow).toHaveTextContent("Sets in a range");
    expect(scienceRow).toHaveTextContent("Fixed size");

    for (const block of [answerQuotas, scienceHeader, scienceRow, topicMatrix]) {
      const uiText = textWithoutExamContent(block);
      expect(uiText).not.toMatch(VIETNAMESE_DIACRITICS);
      for (const oldVi of [
        "Chỉ tiêu dạng trả lời",
        "Đơn vị:",
        "Đổi sang",
        "Bảng chuyên đề",
        "Thêm dòng chuyên đề",
        "Bắt buộc",
        "Chỉ đối chiếu",
        "Chờ mapping",
        "Chọn MAPID",
        "Giới hạn của môn",
        "Cách khai chùm",
      ]) {
        expect(uiText).not.toContain(oldVi);
      }
    }
  });
});

describe("Hồi quy R1-7: tiêu điểm bàn phím sau Hủy/Áp dụng vùng soạn và sau xóa mục/dòng", () => {
  it("Hủy và Áp dụng vùng soạn đổi đơn vị trả tiêu điểm về nút 'Đổi sang …'", async () => {
    const user = userEvent.setup({ delay: null });
    const { wireParts } = bootTsa({ templateCode: "TSA_SUBJECT_HOA" });
    const sectionId = (wireParts[0]!.sections as Array<{ id: string }>)[0]!.id;
    openStructure(`?section=${sectionId}`);
    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });

    const answerQuotas = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    await user.click(within(answerQuotas).getByRole("button", { name: "Đổi sang Tỷ lệ %" }));
    let dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Đổi đơn vị" }));

    const draftAfterOpen = document.querySelector<HTMLElement>("[data-answer-quota-draft]")!;
    await user.click(within(draftAfterOpen).getByRole("button", { name: "Hủy" }));
    await waitFor(() => expect(within(answerQuotas).getByRole("button", { name: "Đổi sang Tỷ lệ %" })).toHaveFocus());

    await user.click(within(answerQuotas).getByRole("button", { name: "Đổi sang Tỷ lệ %" }));
    dialog = await screen.findByRole("dialog");
    await user.click(within(dialog).getByRole("button", { name: "Đổi đơn vị" }));

    const draftForApply = document.querySelector<HTMLElement>("[data-answer-quota-draft]")!;
    await user.type(within(draftForApply).getByRole("textbox", { name: "Tỷ lệ % của mục 1" }), "10");
    await user.click(within(draftForApply).getByRole("button", { name: "Áp dụng" }));
    await waitFor(() => expect(within(answerQuotas).getByRole("button", { name: "Đổi sang Số câu" })).toHaveFocus());
  });

  it("xóa mục chỉ tiêu dạng và dòng chuyên đề bằng bàn phím trả tiêu điểm về nút xóa kế cận hoặc nút Thêm (không về document.body)", async () => {
    const user = userEvent.setup({ delay: null });
    const { wireParts } = bootTsa({ templateCode: "TSA_SUBJECT_HOA" });
    const sectionId = (wireParts[0]!.sections as Array<{ id: string }>)[0]!.id;
    const view = openStructure(`?section=${sectionId}`);
    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });

    const answerQuotas = document.querySelector<HTMLElement>("[data-tsa-answer-quotas]")!;
    await user.click(within(answerQuotas).getByRole("button", { name: "Thêm mục" }));
    const firstQuotaRemove = within(answerQuotas).getByRole("button", { name: "Xóa mục 1" });
    firstQuotaRemove.focus();
    expect(firstQuotaRemove).toHaveFocus();
    await user.keyboard("{Enter}");
    await waitFor(() => {
      expect(document.activeElement).not.toBe(document.body);
      expect(document.activeElement).toBe(answerQuotas.querySelector("[data-answer-quota-remove]"));
    });

    await user.keyboard("{Enter}");
    await waitFor(() => {
      expect(document.activeElement).not.toBe(document.body);
      expect(within(answerQuotas).getByRole("button", { name: "Thêm mục" })).toHaveFocus();
    });

    const topicMatrix = document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!;
    const firstTopicRemove = topicMatrix.querySelector<HTMLElement>("[data-topic-remove]")!;
    firstTopicRemove.focus();
    expect(firstTopicRemove).toHaveFocus();
    await user.keyboard("{Enter}");
    await waitFor(() => {
      expect(document.activeElement).not.toBe(document.body);
      expect(document.activeElement).toBe(topicMatrix.querySelector("[data-topic-remove]"));
    });

    view.unmount();

    const singleTopicParts = structuredClone(tsaTemplateWire("TSA_SUBJECT_HOA").structure.parts) as unknown as Wire[];
    const hoaSec = (singleTopicParts[0]!.sections as Wire[])[0]!;
    hoaSec.topicMatrix = [(hoaSec.topicMatrix as Wire[])[0]!];
    bootTsa({ templateCode: "TSA_SUBJECT_HOA", parts: singleTopicParts });
    openStructure(`?section=${hoaSec.id as string}`);
    await screen.findByRole("heading", { name: tsaTexts.ui.rowsHeading });

    const topicMatrixSingle = document.querySelector<HTMLElement>("[data-tsa-topic-matrix]")!;
    const lastTopicRemove = topicMatrixSingle.querySelector<HTMLElement>("[data-topic-remove]")!;
    lastTopicRemove.focus();
    expect(lastTopicRemove).toHaveFocus();
    await user.keyboard("{Enter}");
    await waitFor(() => {
      expect(document.activeElement).not.toBe(document.body);
      expect(within(topicMatrixSingle).getByRole("button", { name: "Thêm dòng chuyên đề" })).toHaveFocus();
    });
  });
});
