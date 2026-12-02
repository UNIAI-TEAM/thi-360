import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";
import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import viMessages from "@/messages/vi.json";
import { renderWithProviders } from "@/test/render";
import { ExamPreviewAllocation } from "../components/exam-preview-allocation";
import { ExamPreviewComplianceBanner, mergeSubjectQuotasIntoCompliance } from "../components/exam-preview-compliance";
import { generatePreview } from "../review-api";
import type { PreviewResult } from "../review-types";
import { EXAM_ID, EXAM_PATH, FakeServer } from "./fake-exams-server";
import positiveFixture from "./fixtures/tsa-preview-answer-quota-positive.json";
import { patchTsaReference } from "./tsa-payload-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture } = await import("@/test/fixtures/content-reference");
  const getContentReference = async (locale?: "vi" | "en") =>
    patchTsaReference(await getContentReferenceFixture(locale), locale ?? "vi");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

const SOURCE_FIXTURE_PATH = "backend/src/test/resources/exam/tsa/preview-answer-quota-positive.json";
const EXPECTED_FIXTURE_SHA256 = "e0f9bcc66a5ada190c6e45486b1775275e621b890f6638f6b8d32fa4586a40ef";
const PREVIEW_PATH = `${EXAM_PATH}/preview`;

type GeneratedPreview = Extract<PreviewResult, { status: "GENERATED" }>;

async function mapWireThroughApi(wire: { compliance: unknown[]; paperSubjects: unknown[] }): Promise<GeneratedPreview> {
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
      compliance: wire.compliance,
      droppedQuestions: [],
      paper: {
        totalQuestions: 13,
        totalPoints: 13,
        totalMinutes: 20,
        sharedDuration: false,
        hasManualGrading: false,
        checks: [],
        knowledgeStats: [],
        subjects: wire.paperSubjects,
        parts: [
          {
            partId: "part-hoa",
            name: "Hóa học",
            order: 1,
            durationMinutes: 20,
            firstNumber: 1,
            lastNumber: 13,
            points: 13,
            maxPoints: 13,
            blocks: [
              {
                blockId: "blk-hoa",
                blockName: "Chùm Hóa học",
                subjectCode: "HOA",
                questionType: "QUESTION_SET",
                firstNumber: 1,
                lastNumber: 13,
                questionCount: 13,
                items: [],
              },
            ],
          },
        ],
      },
    },
  });
  server.install();
  const mapped = await generatePreview({ examId: EXAM_ID, target: { kind: "EXAM" }, seed: 1 });
  if (mapped.status !== "GENERATED") throw new Error("Expected GENERATED preview");
  return mapped;
}

function renderComplianceSurface(mapped: GeneratedPreview) {
  return renderWithProviders(
    <>
      <ExamPreviewComplianceBanner paper={mapped.paper} compliance={mapped.compliance} onOpenAllocation={() => {}} />
      <ExamPreviewAllocation paper={mapped.paper} compliance={mapped.compliance} />
    </>,
  );
}

function sha256NormalizedLf(filePath: string): string {
  return createHash("sha256").update(readFileSync(filePath, "utf8").replace(/\r\n/g, "\n")).digest("hex");
}

describe("AC-6 (TSA AC 103): chỉ tiêu dạng ở xem trước theo operator", () => {
  it(`bản chép fixture khớp sha256 của ${SOURCE_FIXTURE_PATH}`, () => {
    const sourcePath = path.resolve(import.meta.dirname, "../../../../../..", SOURCE_FIXTURE_PATH);
    const copiedPath = path.resolve(import.meta.dirname, "fixtures/tsa-preview-answer-quota-positive.json");
    const sourceSha = sha256NormalizedLf(sourcePath);
    const copiedSha = sha256NormalizedLf(copiedPath);
    expect(copiedSha).toBe(sourceSha);
    expect(copiedSha).toBe(EXPECTED_FIXTURE_SHA256);
  });

  it("phản hồi thật từ TsaPreviewComplianceIT: AT_LEAST 2/3 đạt, không lặp hàng giữa compliance và paper.subjects, không banner chặn", async () => {
    const mapped = await mapWireThroughApi(positiveFixture);

    expect(mapped.compliance[2]?.operator).toBe("AT_LEAST");
    expect(mapped.paper.subjects[0]?.quotas[2]).toMatchObject({
      kind: "ANSWER_TYPE",
      code: "SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}",
      required: 2,
      generated: 3,
      operator: "AT_LEAST",
    });
    expect(mergeSubjectQuotasIntoCompliance(mapped.paper, mapped.compliance)).toHaveLength(3);

    const { container } = renderComplianceSurface(mapped);
    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(3);

    const atLeastRow = rows[2]!;
    const cells = within(atLeastRow).getAllByRole("cell");
    expect(cells[3]).toHaveTextContent("ít nhất 2");
    expect(cells[4]).toHaveTextContent("3");
    expect(cells[5]).toHaveTextContent("+1");
    expect(within(atLeastRow).getByText(viMessages.exams.preview.compliance.result.OK)).toBeInTheDocument();

    expect(screen.getByText(viMessages.exams.preview.compliance.allPassed)).toBeInTheDocument();
    expect(screen.queryByText(/dòng lệch/)).toBeNull();
    expect(container.querySelector(".border-danger\\/30")).toBeNull();
  });

  // Các biến thể dưới đây dựng tay vì bộ giải thực không bao giờ trả về đề hợp lệ vi phạm chỉ tiêu bắt buộc.
  it("handBuiltUnderMinAtLeast: AT_LEAST cần 2 thực tế 1 -> thiếu (REQUIRED_DEVIATION, banner chặn)", async () => {
    const base = structuredClone(positiveFixture);
    base.compliance[2]!.actual = 1;
    base.paperSubjects[0]!.answerQuotas[2]!.achieved = 1;

    const mapped = await mapWireThroughApi(base);
    const { container } = renderComplianceSurface(mapped);

    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const row = within(table).getAllByRole("row").slice(1)[2]!;
    const cells = within(row).getAllByRole("cell");
    expect(cells[3]).toHaveTextContent("ít nhất 2");
    expect(cells[4]).toHaveTextContent("1");
    expect(cells[5]).toHaveTextContent("−1");
    expect(within(row).getByText(viMessages.exams.preview.compliance.result.REQUIRED_DEVIATION)).toBeInTheDocument();

    expect(screen.getByText("1 dòng lệch").closest("[data-tone]")).toHaveAttribute("data-tone", "danger");
    expect(container.querySelector(".border-danger\\/30")).not.toBeNull();
  });

  it("handBuiltNoOperatorExact: không có operator cần 2 thực tế 3 -> lệch như hôm nay (REQUIRED_DEVIATION)", async () => {
    const base = structuredClone(positiveFixture);
    delete (base.compliance[2] as { operator?: string }).operator;
    delete (base.paperSubjects[0]!.answerQuotas[2] as { operator?: string }).operator;

    const mapped = await mapWireThroughApi(base);
    const { container } = renderComplianceSurface(mapped);

    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const row = within(table).getAllByRole("row").slice(1)[2]!;
    const cells = within(row).getAllByRole("cell");
    expect(cells[3]).toHaveTextContent("2");
    expect(cells[4]).toHaveTextContent("3");
    expect(cells[5]).toHaveTextContent("+1");
    expect(within(row).getByText(viMessages.exams.preview.compliance.result.REQUIRED_DEVIATION)).toBeInTheDocument();

    expect(screen.getByText("1 dòng lệch").closest("[data-tone]")).toHaveAttribute("data-tone", "danger");
    expect(container.querySelector(".border-danger\\/30")).not.toBeNull();
  });

  it("handBuiltFallback: nhánh dự phòng khi compliance thiếu hàng nhưng paper.subjects[].answerQuotas có AT_LEAST -> tạo hàng ANSWER_TYPE:<key> và đạt", async () => {
    const fallbackWire = {
      compliance: [],
      paperSubjects: [
        {
          ...structuredClone(positiveFixture.paperSubjects[0]!),
          answerQuotas: [structuredClone(positiveFixture.paperSubjects[0]!.answerQuotas[2]!)],
        },
      ],
    };

    const mapped = await mapWireThroughApi(fallbackWire);
    const merged = mergeSubjectQuotasIntoCompliance(mapped.paper, mapped.compliance);
    expect(merged).toEqual([
      expect.objectContaining({
        criterion: "ANSWER_TYPE:SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}",
        scope: "SECTION:tsa-hoa",
        required: 2,
        actual: 3,
        operator: "AT_LEAST",
      }),
    ]);

    const { container } = renderComplianceSurface(mapped);
    const table = await screen.findByRole("table", { name: viMessages.exams.preview.compliance.tableLabel });
    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(1);
    const cells = within(rows[0]!).getAllByRole("cell");
    expect(cells[3]).toHaveTextContent("ít nhất 2");
    expect(cells[4]).toHaveTextContent("3");
    expect(cells[5]).toHaveTextContent("+1");
    expect(within(rows[0]!).getByText(viMessages.exams.preview.compliance.result.OK)).toBeInTheDocument();
    expect(screen.getByText(viMessages.exams.preview.compliance.allPassed)).toBeInTheDocument();
    expect(container.querySelector(".border-danger\\/30")).toBeNull();
  });

  it("hồi quy 9 kỳ: hàng không có operator vẫn so bằng", async () => {
    const wire = (required: number, actual: number) => ({
      compliance: [
        {
          criterion: "ANSWER_TYPE:SHORT_ANSWER",
          scope: "SECTION:sec-k12",
          required,
          actual,
          enforcement: "REQUIRED",
          basis: "QUESTION",
          note: null,
          originalRequired: null,
          topicName: null,
        },
      ],
      paperSubjects: [
        {
          sectionId: "sec-k12",
          subjectCode: "TOAN",
          questionCount: actual,
          answerQuotas: [{ answerType: "SHORT_ANSWER", required, achieved: actual }],
          byGrade: [],
          byDifficulty: [],
          cells: [],
        },
      ],
    });

    const okMapped = await mapWireThroughApi(wire(2, 2));
    const { unmount } = renderComplianceSurface(okMapped);
    expect(await screen.findByText(viMessages.exams.preview.compliance.allPassed)).toBeInTheDocument();
    unmount();

    const failMapped = await mapWireThroughApi(wire(2, 3));
    renderComplianceSurface(failMapped);
    expect(await screen.findByText(viMessages.exams.preview.compliance.result.REQUIRED_DEVIATION)).toBeInTheDocument();
  });
});
