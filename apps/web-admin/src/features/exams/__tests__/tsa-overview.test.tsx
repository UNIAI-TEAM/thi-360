import { screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ContentReference } from "@/features/content/types";
import { mapExamDetail } from "../api-mapping";
import { ExamEditorLayout } from "../components/exam-editor-layout";
import { ExamGeneralForm } from "../components/exam-general-form";
import { pointsRows } from "../exam-overview";
import { sum } from "../matrix";
import type { ExamDetail } from "../types";
import { ExamsBackend } from "./fake-exams-backend";
import { examDetailWire } from "./fake-exams-server";
import { renderExamsUi } from "./render-exams-ui";
import { patchTsaReference, tsaTemplateWire, tsaWireTemplates } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") => {
    const resolved = locale === "en" ? "en" : "vi";
    const reference: ContentReference = await getContentReferenceFixture(resolved);
    return patchTsaReference(reference, resolved);
  };
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn() }),
  usePathname: () => window.location.pathname,
}));

const EXAM_ID = "ex-tsa-overview";

let backend: ExamsBackend;

function tsaFullEditedMath39(): ExamDetail {
  const template = tsaTemplateWire("TSA_FULL");
  const parts = structuredClone(template.structure.parts ?? []);
  const mathPart = parts[0]!;
  mathPart.questionCount = 39;
  mathPart.questionCountOnPaper = 39;
  mathPart.questionCountRequired = 39;
  mathPart.durationMinutes = 55;
  mathPart.maxPoints = 39;
  const mathSection = mathPart.sections![0]!;
  mathSection.questionCount = 39;
  mathSection.blocks = structuredClone(tsaTemplateWire("TSA_SUBJECT_TOAN").structure.parts![0]!.sections![0]!.blocks!);
  delete (mathSection as Record<string, unknown>).layoutMode;

  const wire = examDetailWire({
    id: EXAM_ID,
    code: "TSA-FULL-EDITED",
    name: "TSA toàn bài đã chỉnh Toán 39/55",
    kind: "TSA",
    scope: "FULL",
    buildMode: "STANDARD",
    templateCode: "TSA_FULL",
    timing: "PER_PART",
    maxScore: 99,
    questionCount: 99,
    durationMinutes: 145,
    parts: parts as unknown as NonNullable<Parameters<typeof examDetailWire>[0]>["parts"],
  });
  return mapExamDetail(wire);
}

function tsaSubjectHoa20m(): ExamDetail {
  const template = tsaTemplateWire("TSA_SUBJECT_HOA");
  const parts = structuredClone(template.structure.parts ?? []);
  const part = parts[0]!;
  part.durationMinutes = 20;

  const wire = examDetailWire({
    id: EXAM_ID,
    code: "TSA-HOA-001",
    name: "TSA Hóa học 13 câu 20 phút",
    kind: "TSA",
    scope: "SUBJECT",
    subjectCode: "HOA",
    buildMode: "STANDARD",
    templateCode: "TSA_SUBJECT_HOA",
    timing: "PER_PART",
    maxScore: 13,
    questionCount: 13,
    durationMinutes: 20,
    parts: parts as unknown as NonNullable<Parameters<typeof examDetailWire>[0]>["parts"],
  });
  return mapExamDetail(wire);
}

const summary = () => screen.getByRole("region", { name: "Tóm tắt" });
const summaryValue = (label: string) => within(summary()).getByText(label).parentElement?.querySelector("dd")?.firstElementChild?.textContent;

beforeEach(() => {
  window.history.replaceState(null, "", `/exams/${EXAM_ID}`);
  backend = new ExamsBackend().withWireTemplates(tsaWireTemplates());
  backend.install();
});

describe("TSA AC-8: tổng quan bước 1 dùng số của bài thi, không dùng số của mẫu", () => {
  it("TSA FULL đã sửa Toán thành 39 câu / 55 phút hiện tổng 99 câu, 145 phút, thang 99 (không hiện 100/150 của mẫu)", async () => {
    const exam = tsaFullEditedMath39();
    backend.seedExam(exam);

    renderExamsUi(
      <ExamEditorLayout examId={EXAM_ID}>
        <ExamGeneralForm mode="edit" examId={EXAM_ID} />
      </ExamEditorLayout>,
    );

    const tableRegion = await screen.findByRole("region", { name: "Bảng cấu trúc tổng quan của bài thi" });
    expect(within(tableRegion).getByRole("textbox", { name: "Số câu của Tư duy Toán học" })).toHaveValue("39");
    expect(within(tableRegion).getByRole("textbox", { name: "Thời lượng của Tư duy Toán học" })).toHaveValue("55");
    expect(within(tableRegion).getByRole("textbox", { name: "Điểm của Tư duy Toán học" })).toHaveValue("39");

    expect(summaryValue("Tổng số câu")).toBe("99");
    expect(summaryValue("Tổng thời gian")).toBe("145 phút");
    expect(summaryValue("Thang điểm")).toBe("99");
    expect(within(summary()).queryByText("100")).toBeNull();
    expect(within(summary()).queryByText("150 phút")).toBeNull();

    expect(screen.getByText("3 phần · 99 câu · 145 phút")).toBeInTheDocument();
    expect(screen.getAllByText("99 điểm")).toHaveLength(2);

    const rows = pointsRows(exam.parts);
    expect(rows.map((row) => [row.subjectCode, row.count, row.totalPoints])).toEqual([
      ["TOAN", 39, 39],
      ["VAN", 20, 20],
      ["LY", 14, 14],
      ["HOA", 13, 13],
      ["SINH", 13, 13],
    ]);
    expect(sum(rows.map((row) => row.count))).toBe(99);
    expect(sum(rows.map((row) => row.totalPoints))).toBe(99);
  });

  it("TSA_SUBJECT_HOA hiện đúng 13 câu, 20 phút, thang điểm 13", async () => {
    const exam = tsaSubjectHoa20m();
    backend.seedExam(exam);

    renderExamsUi(
      <ExamEditorLayout examId={EXAM_ID}>
        <ExamGeneralForm mode="edit" examId={EXAM_ID} />
      </ExamEditorLayout>,
    );

    const tableRegion = await screen.findByRole("region", { name: "Bảng cấu trúc tổng quan của bài thi" });
    expect(within(tableRegion).getByRole("textbox", { name: "Số câu của Hóa học" })).toHaveValue("13");
    expect(within(tableRegion).getByRole("textbox", { name: "Thời lượng của Hóa học" })).toHaveValue("20");
    expect(within(tableRegion).getByRole("textbox", { name: "Điểm của Hóa học" })).toHaveValue("13");

    expect(summaryValue("Tổng số câu")).toBe("13");
    expect(summaryValue("Tổng thời gian")).toBe("20 phút");
    expect(summaryValue("Thang điểm")).toBe("13");

    expect(screen.getByText("1 phần · 13 câu · 20 phút")).toBeInTheDocument();
    expect(screen.getAllByText("13 điểm")).toHaveLength(2);

    const rows = pointsRows(exam.parts);
    expect(rows.map((row) => [row.subjectCode, row.count, row.totalPoints])).toEqual([["HOA", 13, 13]]);
  });
});
