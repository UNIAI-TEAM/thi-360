import { describe, expect, it, vi } from "vitest";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import type { ContentReference } from "@/features/content/types";
import { formBlockingIssues } from "../subject-forms/blocking";
import type { KindPanelProps, KindPanels, SubjectPanels } from "../subject-forms/kind-panel-types";
import { KIND_PANELS } from "../subject-forms/kind-panels";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { RowListForm } from "../subject-forms/row-list-form";
import type { SubjectFormPins } from "../subject-forms/selection";
import type { ExamKindStructureRules, ExamSection } from "../types";
import { block, part as buildPart, section as buildSection } from "./subject-form-builders";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

/** D-127: luật danh sách chỉ tiêu dạng nối cho cả năm cặp TSA; điểm cắm `TopicMatrix` sau khối phân bổ lớp × độ khó. */

const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

const duplicateQuotas = (id: string, subject: string): ExamSection =>
  buildSection(id, subject, [block(`${id}-r`, { questionType: "SINGLE_CHOICE", questionCount: 10 })], {
    questionCount: 10,
    answerQuotas: {
      unit: "COUNT",
      items: [
        { answerType: "SHORT_ANSWER", value: 5, answerFormats: ["DECIMAL"] },
        { answerType: "SHORT_ANSWER", value: 5, answerFormats: ["DECIMAL", "INTEGER"] },
      ],
    },
  });

describe("D-127 (1): luật danh sách chỉ tiêu dạng ở năm cặp TSA", () => {
  it.each(["TOAN", "VAN", "LY", "HOA", "SINH"])("%s: hai mục Trả lời ngắn tập giao nhau chặn lưu tại answerQuotas", (subject) => {
    const sec = duplicateQuotas(`s-${subject}`, subject);
    const pinnedForms: SubjectFormPins = { [sec.id]: { form: "ROWS", notice: false } };
    const issues = formBlockingIssues({ exam: { kind: "TSA", buildMode: "STANDARD" } as never, draft: [buildPart("p", [sec])], pinnedForms, rawInputs: [], scope: "SUBJECT", rules: TSA_RULES });
    expect(issues.filter((issue) => issue.field === "answerQuotas").map((issue) => issue.code)).toEqual(["ANSWER_QUOTA_DUPLICATE"]);
  });

  it("kỳ khác không có điểm cắm nên danh sách trùng không qua luật này", () => {
    const sec = duplicateQuotas("s-hsa", "LY");
    const issues = formBlockingIssues({ exam: { kind: "HSA", buildMode: "STANDARD" } as never, draft: [buildPart("p", [sec])], pinnedForms: { [sec.id]: { form: "ROWS", notice: false } }, rawInputs: [] });
    expect(issues.some((issue) => issue.field === "answerQuotas")).toBe(false);
  });

  it("luật riêng của môn đứng trước luật danh sách", () => {
    const rules = KIND_PANELS.TSA!.TOAN!.rowRules;
    expect(rules.length).toBeGreaterThan(1);
    expect(rules.at(-1)).toBe(KIND_PANELS.TSA!.VAN!.rowRules.at(-1));
  });
});

const EmptyPanel = () => null;

function renderRows(extra: Partial<SubjectPanels>) {
  const kindPanels: KindPanels = { TSA: { LY: { SectionHeaderPanel: EmptyPanel, RowPanel: EmptyPanel, rowRules: [], AnswerQuotas: EmptyPanel, MatrixUnit: EmptyPanel, ...extra } } };
  const sec = buildSection("sec-ly", "LY", [block("row-a", { name: "Dòng A", questionType: "SINGLE_CHOICE", questionCount: 14 })], { questionCount: 14 });
  const partData = buildPart("p1", [sec]);
  return renderWithProviders(
    <RowListForm
      context={{ part: partData, option: null, section: sec, location: { partId: "p1", optionId: null, sectionId: "sec-ly" } }}
      subjectName="Vật lí"
      axes={{ grades: ["G10", "G11", "G12"], difficulties: ["NB", "TH", "VD"] }}
      labels={{ grade: (code: string) => code, difficulty: (code: string) => code }}
      reference={reference as unknown as ContentReference}
      onChange={() => undefined}
      examId="exam-1"
      examKind="TSA"
      rawInputs={createRawInputStore()}
      rules={TSA_RULES}
      scope="FULL"
      kindPanels={kindPanels}
    />,
  );
}

describe("D-127 (2): điểm cắm TopicMatrix của màn DS", () => {
  it("không khai thì màn không có khối cắm", () => {
    const { container } = renderRows({});
    expect(container.querySelector("[data-test-topic-plug]")).toBeNull();
  });

  it("có khai thì vẽ một lần, sau khối phân bổ lớp × độ khó, nhận dữ liệu của môn", () => {
    const Plug = ({ section, subjectName }: KindPanelProps) => <p data-test-topic-plug>{`${subjectName} ${section.id}`}</p>;
    const { container } = renderRows({ TopicMatrix: Plug });
    const plugs = container.querySelectorAll("[data-test-topic-plug]");
    expect(plugs).toHaveLength(1);
    expect(plugs[0]).toHaveTextContent("Vật lí sec-ly");
    const form = container.querySelector("[data-subject-form='ROWS']")!;
    const rowsCard = form.querySelector("[data-rows-card]")!;
    expect(rowsCard.compareDocumentPosition(plugs[0]!) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(rowsCard.contains(plugs[0]!)).toBe(false);
  });
});
