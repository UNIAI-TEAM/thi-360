import { screen, within } from "@testing-library/react";
import { useState } from "react";
import type { ContentReference } from "@/features/content/types";
import en from "@/messages/en.json";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import { mapParts } from "../api-mapping";
import { formBlockingIssues } from "../subject-forms/blocking";
import { createRawInputStore, type RawInputStore } from "../subject-forms/raw-input-store";
import { RowListForm } from "../subject-forms/row-list-form";
import type { ExamKindStructureRules, ExamSection } from "../types";
import { part as buildPart, standardExam } from "./subject-form-builders";
import { tsaTemplateWire, type TsaTemplateCode } from "./tsa-payload-harness";

/** Bộ dựng chung của các kiểm thử Toán TSA (T13): môn Toán của mẫu thật trong fixture, form DS thật với điểm cắm sản phẩm. */

/** Trục lớp có thêm "Liên lớp" như danh mục thật: thống kê lớp của Toán là 6/15/19/0 (D-13). */
export const MATH_AXES = { grades: ["G10", "G11", "G12", "GLL"], difficulties: ["NB", "TH", "VD", "VDC"] };
const NAMES: Record<string, string> = { GLL: "Liên lớp", G10: "Lớp 10", G11: "Lớp 11", G12: "Lớp 12", NB: "Nhận biết", TH: "Thông hiểu", VD: "Vận dụng", VDC: "Vận dụng cao" };
export const MATH_LABELS = { grade: (code: string) => NAMES[code] ?? code, difficulty: (code: string) => NAMES[code] ?? code };
export const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

/** Môn Toán của mẫu, ánh xạ như khi đọc cấu trúc bài (giữ ID dòng, quy tắc MAPID, mã chưa giải). */
export function mathSection(code: TsaTemplateCode = "TSA_PART_MATH"): ExamSection {
  const section = mapParts(tsaTemplateWire(code).structure.parts as never)
    .flatMap((part) => part.sections)
    .find((item) => item.subjectCode === "TOAN");
  if (!section) throw new Error(`No TOAN section in ${code}`);
  return section;
}

/** Cây kiến thức của fixture với môn Toán mang mã `TOAN` như danh mục TSA. */
export function mathReference(): ContentReference {
  const copy = structuredClone(reference) as unknown as ContentReference;
  copy.knowledgeTree = copy.knowledgeTree.map((node) => (node.subjectCode === "MATH" ? relabel(node) : node));
  copy.subjects = copy.subjects.map((subject) => (subject.code === "MATH" ? { ...subject, code: "TOAN" } : subject));
  return copy;
}

function relabel<T extends { subjectCode: string; children?: T[] }>(node: T): T {
  return { ...node, subjectCode: "TOAN", children: (node.children ?? []).map(relabel) };
}

export interface MathHarnessHandle {
  section: () => ExamSection;
  rawInputs: RawInputStore;
}

export function renderMath(initial: ExamSection, options: { reference?: ContentReference; locale?: "vi" | "en" } = {}): MathHarnessHandle {
  const rawInputs = createRawInputStore();
  let latest = initial;
  function Harness() {
    const [section, setSection] = useState(initial);
    latest = section;
    const partData = buildPart("p-math", [section]);
    return (
      <RowListForm
        context={{ part: partData, option: null, section, location: { partId: "p-math", optionId: null, sectionId: section.id } }}
        subjectName="Toán học"
        axes={MATH_AXES}
        labels={MATH_LABELS}
        reference={options.reference ?? mathReference()}
        onChange={(update) => setSection(update)}
        examId="exam-tsa"
        examKind="TSA"
        rawInputs={rawInputs}
        rules={TSA_RULES}
        scope="PART"
      />
    );
  }
  renderWithProviders(<Harness />, options.locale === "en" ? { locale: "en", messages: en } : {});
  return { section: () => latest, rawInputs };
}

/** Lỗi chặn lưu của bản đang soạn như màn bước 2 tính (form DS đã ghim, kho nhập thô thật). */
export function blockingOf(section: ExamSection, rawInputs: RawInputStore | null = null) {
  return formBlockingIssues({
    exam: standardExam("TSA"),
    draft: [buildPart("p-math", [section])],
    pinnedForms: { [section.id]: { form: "ROWS", notice: false } },
    rawInputs: rawInputs?.list() ?? [],
    rules: TSA_RULES,
  });
}

export const rowElements = () => [...document.querySelectorAll<HTMLElement>("[data-form-row]")];
export const rowOf = (blockId: string) => document.querySelector<HTMLElement>(`[data-form-row="${blockId}"]`)!;
export const openRow = (blockId: string) => rowOf(blockId).querySelector<HTMLElement>("button")!;

/** Số của một mã trong bảng tổng chỉ đọc. */
export function totalOf(group: "types" | "grades" | "difficulties", code: string): number {
  const list = screen.getByTestId("math-position-totals").querySelector(`[data-totals="${group}"]`)!;
  const item = list.querySelector(`[data-total-code="${code}"]`);
  return item ? Number(within(item as HTMLElement).getByText(/^\d+$/).textContent) : NaN;
}

export function totalsOf(group: "types" | "grades" | "difficulties"): number[] {
  const list = screen.getByTestId("math-position-totals").querySelector(`[data-totals="${group}"]`)!;
  return [...list.querySelectorAll("[data-total-code]")].map((item) => Number(item.querySelector(".tabular-nums")!.textContent));
}
