import { screen, waitFor, within } from "@testing-library/react";
import userEvent, { type UserEvent } from "@testing-library/user-event";
import { expect } from "vitest";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import vi from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { ExamStructureView } from "../components/exam-structure-view";
import { EXAM_ID, type FakeServer } from "./fake-exams-server";
import { putCalls, sectionsOf, type Wire } from "./subject-form-harness";
import { bootTsa, patchTsaReference, tsaTemplateWire } from "./tsa-payload-harness";
import tsaTexts from "./fixtures/tsa-reference-texts.json";

const TSA_DIFFICULTIES = new Set(tsaTexts.difficulties.map((item) => item.code));

/** Tên nút Sửa dòng của bảng dòng, phần đứng trước tên dòng. */
const editRowLabel = (messages: typeof vi) => new RegExp(`^${messages.exams.subjectForm.rows.table.editAria.split("{")[0]!.trim()}`);

/** Danh mục tham chiếu của bài TSA: chỉ các mức độ khó của TSA (danh mục chung của fixture có mã khác trùng tên). */
export function tsaReadingReference(reference: ContentReference, locale: "vi" | "en"): ContentReference {
  const patched = patchTsaReference(reference, locale);
  return { ...patched, difficulties: patched.difficulties.filter((item) => TSA_DIFFICULTIES.has(item.code)) };
}

/** Mẫu `TSA_PART_READING` của fixture T9: một phần, môn VAN, một dòng chùm 2 × 10 có 10 điều kiện vị trí. */
export function readingParts(mutate?: (block: Wire, section: Wire) => void): Wire[] {
  const parts = structuredClone(tsaTemplateWire("TSA_PART_READING").structure.parts) as unknown as Wire[];
  const section = (parts[0]!.sections as Wire[])[0]!;
  mutate?.((section.blocks as Wire[])[0]!, section);
  return parts;
}

export const readingSectionId = (parts: Wire[]) => ((parts[0]!.sections as Wire[])[0]!.id as string);
export const readingBlockId = (parts: Wire[]) => (((parts[0]!.sections as Wire[])[0]!.blocks as Wire[])[0]!.id as string);

/** Mở môn Đọc hiểu của bài `TSA_PART_READING` (cấu trúc `parts`) và màn sửa dòng chùm đầu tiên. */
export async function openReadingRow(parts: Wire[] = readingParts(), locale: "vi" | "en" = "vi") {
  const booted = bootTsa({ templateCode: "TSA_PART_READING", parts, locale });
  const sectionId = readingSectionId(parts);
  const blockId = readingBlockId(parts);
  window.history.replaceState(null, "", `/exams/${EXAM_ID}/structure?section=${sectionId}`);
  const view = renderWithProviders(<ExamStructureView examId={EXAM_ID} />, locale === "en" ? { locale: "en", messages: en } : undefined);
  const user = userEvent.setup();
  await screen.findByRole("heading", { name: locale === "vi" ? tsaTexts.ui.rowsHeading : "Question rows" });
  const row = document.querySelector<HTMLElement>(`[data-form-row='${blockId}']`)!;
  await user.click(within(row).getByRole("button", { name: editRowLabel(locale === "vi" ? vi : en) }));
  const editorRoot = await waitFor(() => {
    const element = document.querySelector<HTMLElement>(`[data-form-row-editor='${blockId}']`);
    expect(element).not.toBeNull();
    return element!;
  });
  return { ...booted, view, user, sectionId, blockId, editor: within(editorRoot), editorRoot };
}

/** Hàng của bảng vị trí theo thứ tự vị trí. */
export const positionRows = (blockId: string) => [...document.querySelectorAll<HTMLElement>(`[data-tsa-reading-positions='${blockId}'] tbody tr`)];

/** Bản nháp không đổi thì màn không gửi `PUT`: thêm một ký tự vào tên dòng để lưu được mà không đụng điều kiện. */
export async function touchRowName(user: UserEvent) {
  await user.type(screen.getByRole("textbox", { name: new RegExp(tsaTexts.ui.rowName) }), "X");
}

/** Bấm Tiếp tục; `expectPut` đúng một `PUT` thì trả thân của môn Đọc hiểu, không thì chờ màn chặn lưu rồi xác nhận không có `PUT`. */
export async function pressSave(server: FakeServer, user: UserEvent, sectionId: string, expectPut: boolean) {
  await user.click(screen.getByRole("button", { name: tsaTexts.ui.save }));
  if (expectPut) {
    await waitFor(() => expect(putCalls(server)).toHaveLength(1));
    return sectionsOf(putCalls(server)[0]!.body)[sectionId]!;
  }
  const { promise, resolve } = Promise.withResolvers<void>();
  setTimeout(resolve, 50);
  await promise;
  expect(putCalls(server)).toHaveLength(0);
  return null;
}
