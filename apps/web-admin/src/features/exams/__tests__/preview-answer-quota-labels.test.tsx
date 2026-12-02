import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { ExamPreviewAllocation } from "../components/exam-preview-allocation";
import { generatePreview } from "../review-api";
import { EXAM_ID, EXAM_PATH, FakeServer } from "./fake-exams-server";
import { patchTsaReference } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") =>
    patchTsaReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const PREVIEW_PATH = `${EXAM_PATH}/preview`;

function expectedAnswerLabel(
  messages: typeof viMessages,
  typeCode: keyof typeof viMessages.content.questionType,
  formats: ReadonlyArray<keyof typeof viMessages.questions.detail.body.answerFormats> = [],
): string {
  const type = messages.content.questionType[typeCode];
  const name =
    formats.length > 0
      ? `${type} · ${formats.map((fmt) => messages.questions.detail.body.answerFormats[fmt]).join(", ")}`
      : type;
  return messages.exams.preview.compliance.criterion.ANSWER_TYPE.replace("{name}", name);
}

async function generateMapped(keys: ReadonlyArray<{ key: string; answerType: string; answerFormats?: readonly string[]; required: number; actual: number }>) {
  const server = new FakeServer().on("POST", PREVIEW_PATH, {
    status: 200,
    body: {
      examId: EXAM_ID,
      status: "GENERATED",
      version: null,
      seed: 1,
      generatedAt: "2026-12-02T01:00:00Z",
      previewId: "33333333-3333-3333-3333-333333333333",
      path: { pathId: "default", choices: [] },
      compliance: keys.map((item) => ({
        criterion: `ANSWER_TYPE:${item.key}`,
        scope: "SECTION:tsa-toan",
        required: item.required,
        actual: item.actual,
        enforcement: "REQUIRED",
        basis: "QUESTION",
        note: null,
        originalRequired: null,
        topicName: null,
      })),
      droppedQuestions: [],
      paper: {
        totalQuestions: 5,
        totalPoints: 5,
        totalMinutes: 20,
        sharedDuration: false,
        hasManualGrading: false,
        checks: [],
        knowledgeStats: [],
        subjects: [
          {
            sectionId: "tsa-toan",
            subjectCode: "TOAN",
            questionCount: 5,
            answerQuotas: keys.map((item) => ({
              answerType: item.answerType,
              required: item.required,
              achieved: item.actual,
              key: item.key,
              ...(item.answerFormats ? { answerFormats: item.answerFormats } : {}),
            })),
            byGrade: [],
            byDifficulty: [],
            cells: [],
          },
        ],
        parts: [
          {
            partId: "part-toan",
            name: "Tư duy Toán học",
            order: 1,
            durationMinutes: 20,
            firstNumber: 1,
            lastNumber: 5,
            points: 5,
            maxPoints: 5,
            blocks: [
              {
                blockId: "blk-toan",
                blockName: "Toán",
                subjectCode: "TOAN",
                questionType: "SHORT_ANSWER",
                firstNumber: 1,
                lastNumber: 5,
                questionCount: 5,
                items: [],
              },
            ],
          },
        ],
      },
    },
  });
  server.install();
  const result = await generatePreview({ examId: EXAM_ID, target: { kind: "EXAM" }, seed: 1 });
  if (result.status !== "GENERATED") throw new Error("Expected GENERATED preview");
  return result;
}

const DISJOINT_ROWS = [
  { key: "SHORT_ANSWER{INTEGER}", answerType: "SHORT_ANSWER", answerFormats: ["INTEGER"], required: 2, actual: 2 },
  { key: "SHORT_ANSWER{DECIMAL}", answerType: "SHORT_ANSWER", answerFormats: ["DECIMAL"], required: 1, actual: 1 },
  { key: "SINGLE_CHOICE", answerType: "SINGLE_CHOICE", required: 2, actual: 2 },
] as const;

describe("AC-7 (P10-7): nhãn hàng chỉ tiêu dạng theo khóa ở vi và en", () => {
  it("vi: hai hàng SHORT_ANSWER{INTEGER} và SHORT_ANSWER{DECIMAL} tách riêng, nhãn đúng từ vi.json, hàng không tập giữ nguyên", async () => {
    const mapped = await generateMapped(DISJOINT_ROWS);
    const { container } = renderWithProviders(
      <ExamPreviewAllocation paper={mapped.paper} compliance={mapped.compliance} />,
    );

    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(3);

    expect(within(rows[0]!).getByText(expectedAnswerLabel(viMessages, "SHORT_ANSWER", ["INTEGER"]))).toBeInTheDocument();
    expect(within(rows[1]!).getByText(expectedAnswerLabel(viMessages, "SHORT_ANSWER", ["DECIMAL"]))).toBeInTheDocument();
    expect(within(rows[2]!).getByText(expectedAnswerLabel(viMessages, "SINGLE_CHOICE"))).toBeInTheDocument();

    expect(container.textContent).not.toContain("questionType.");
    expect(container.textContent).not.toContain("SHORT_ANSWER{");
  });

  it("en: hai hàng SHORT_ANSWER{INTEGER} và SHORT_ANSWER{DECIMAL} tách riêng, nhãn đúng từ en.json, không lộ khóa thô", async () => {
    const mapped = await generateMapped(DISJOINT_ROWS);
    const { container } = renderWithProviders(
      <ExamPreviewAllocation paper={mapped.paper} compliance={mapped.compliance} />,
      { locale: "en", messages: en },
    );

    const table = await screen.findByRole("table", { name: en.exams.preview.compliance.tableLabel });
    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(3);

    expect(within(rows[0]!).getByText(expectedAnswerLabel(en, "SHORT_ANSWER", ["INTEGER"]))).toBeInTheDocument();
    expect(within(rows[1]!).getByText(expectedAnswerLabel(en, "SHORT_ANSWER", ["DECIMAL"]))).toBeInTheDocument();
    expect(within(rows[2]!).getByText(expectedAnswerLabel(en, "SINGLE_CHOICE"))).toBeInTheDocument();

    expect(container.textContent).not.toContain("questionType.");
    expect(container.textContent).not.toContain("SHORT_ANSWER{");
  });

  it("nhiều định dạng SHORT_ANSWER{DECIMAL,FRACTION,INTEGER} nối bằng dấu phẩy ở cả vi và en", async () => {
    const mapped = await generateMapped([
      {
        key: "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}",
        answerType: "SHORT_ANSWER",
        answerFormats: ["DECIMAL", "FRACTION", "INTEGER"],
        required: 2,
        actual: 3,
      },
    ]);

    const { container: viContainer, unmount } = renderWithProviders(
      <ExamPreviewAllocation paper={mapped.paper} compliance={mapped.compliance} />,
    );
    expect(
      await screen.findByText(expectedAnswerLabel(viMessages, "SHORT_ANSWER", ["DECIMAL", "FRACTION", "INTEGER"])),
    ).toBeInTheDocument();
    expect(viContainer.textContent).not.toContain("questionType.");
    unmount();

    const { container: enContainer } = renderWithProviders(
      <ExamPreviewAllocation paper={mapped.paper} compliance={mapped.compliance} />,
      { locale: "en", messages: en },
    );
    expect(
      await screen.findByText(expectedAnswerLabel(en, "SHORT_ANSWER", ["DECIMAL", "FRACTION", "INTEGER"])),
    ).toBeInTheDocument();
    expect(enContainer.textContent).not.toContain("questionType.");
  });
});
