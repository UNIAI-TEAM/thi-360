import { screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import reference from "@/test/fixtures/content-reference.json";
import { renderWithProviders } from "@/test/render";
import type { ContentReference } from "@/features/content/types";
import { createRawInputStore } from "../subject-forms/raw-input-store";
import { RowListForm } from "../subject-forms/row-list-form";
import type { ExamKindStructureRules, ExamPart, ExamSection } from "../types";
import { block, part as buildPart, section as buildSection, setBlock } from "./subject-form-builders";
import { boot, openStructure, wireBlock, wirePart, wireSection, type Wire } from "./subject-form-harness";

vi.mock(import("@/features/content/api"), async (importOriginal) => {
  const actual = await importOriginal();
  const { getContentReferenceFixture: getContentReference } = await import("@/test/fixtures/content-reference");
  return { ...actual, getContentReference, defaultContentApiDeps: { getContentReference } };
});

vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn() }) }));

const AXES = {
  grades: reference.grades.map((g) => g.code),
  difficulties: reference.difficulties.map((d) => d.code),
};
const LABELS = { grade: (c: string) => c, difficulty: (c: string) => c };
const TSA_RULES: ExamKindStructureRules = {
  maxBlocksPerPart: 60,
  pointsPerQuestion: 1,
  answerTypes: ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
};

function renderHeaderSection(
  kind: string,
  sectionData: ExamSection,
  locale: "vi" | "en" = "vi",
) {
  const partData: ExamPart = buildPart("part-1", [sectionData]);
  const props = {
    context: { part: partData, option: null, section: sectionData, location: { partId: partData.id, optionId: null, sectionId: sectionData.id } },
    subjectName: locale === "en" ? "Chemistry" : "Hóa học",
    axes: AXES,
    labels: LABELS,
    reference: reference as unknown as ContentReference,
    onChange: () => undefined,
    examId: "exam-1",
    examKind: kind,
    rawInputs: createRawInputStore(),
    rules: kind === "TSA" ? TSA_RULES : null,
    scope: "FULL" as const,
  };
  return renderWithProviders(
    <RowListForm {...props} />,
    locale === "en" ? { locale: "en", messages: en } : undefined,
  );
}

describe("AC-6: hàng chỉ tiêu dạng ở đầu môn DS", () => {
  it("Hóa 13 câu danh sách trộn 50% + Ít nhất 10% hiện 7 / 13 và ≥ 2 / 13", () => {
    const sec = buildSection("sec-hoa", "HOA", [setBlock("h1", 2, 5), block("h2", { questionCount: 3 })], {
      questionCount: 13,
      answerQuotas: {
        unit: "PERCENT",
        items: [
          { answerType: "SINGLE_CHOICE", value: 50 },
          { answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST" },
        ],
      },
    });
    renderHeaderSection("TSA", sec);
    const list = screen.getByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" });
    const items = within(list).getAllByRole("listitem");
    expect(items.map((el) => el.textContent)).toEqual(["Một đáp án·7 / 13", "Trả lời ngắn·≥ 2 / 13"]);
  });

  it("danh sách trộn 35% + 35% + Ít nhất 10% hiện 5, 4, ≥ 2 và đảo thứ tự khiến mục đứng đầu nhận 5", () => {
    const makeSec = (first: "SINGLE_CHOICE" | "TRUE_FALSE", second: "SINGLE_CHOICE" | "TRUE_FALSE") =>
      buildSection("sec-hoa", "HOA", [block("h1", { questionCount: 13 })], {
        questionCount: 13,
        answerQuotas: {
          unit: "PERCENT",
          items: [
            { answerType: first, value: 35 },
            { answerType: second, value: 35 },
            { answerType: "SHORT_ANSWER", value: 10, operator: "AT_LEAST" },
          ],
        },
      });

    const firstRender = renderHeaderSection("TSA", makeSec("SINGLE_CHOICE", "TRUE_FALSE"));
    let items = within(screen.getByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" })).getAllByRole("listitem");
    expect(items.map((el) => el.textContent)).toEqual(["Một đáp án·5 / 13", "Đúng/Sai·4 / 13", "Trả lời ngắn·≥ 2 / 13"]);
    firstRender.unmount();

    renderHeaderSection("TSA", makeSec("TRUE_FALSE", "SINGLE_CHOICE"));
    items = within(screen.getByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" })).getAllByRole("listitem");
    expect(items.map((el) => el.textContent)).toEqual(["Đúng/Sai·5 / 13", "Một đáp án·4 / 13", "Trả lời ngắn·≥ 2 / 13"]);
  });

  it("hai mục SHORT_ANSWER tập rời {INTEGER} 5 và {DECIMAL} 8 hiện đủ hai hàng không ghi đè, không số đạt/thiếu/'Đã đủ', vi và en", () => {
    const sec = buildSection("sec-hoa", "HOA", [block("h1", { questionType: "SHORT_ANSWER", questionCount: 8, answerFormats: ["DECIMAL"] })], {
      questionCount: 13,
      answerQuotas: {
        unit: "COUNT",
        items: [
          { answerType: "SHORT_ANSWER", value: 5, answerFormats: ["INTEGER"] },
          { answerType: "SHORT_ANSWER", value: 8, answerFormats: ["DECIMAL"] },
        ],
      },
    });

    const viRender = renderHeaderSection("TSA", sec, "vi");
    const viList = screen.getByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" });
    expect(within(viList).getAllByRole("listitem").map((el) => el.textContent)).toEqual([
      "Trả lời ngắn (Số nguyên)·5 / 13",
      "Trả lời ngắn (Số thập phân)·8 / 13",
    ]);
    expect(viList.textContent).not.toMatch(/Đã đủ|thiếu|−|-5/i);
    viRender.unmount();

    renderHeaderSection("TSA", sec, "en");
    const enList = screen.getByRole("list", { name: "Subject answer-type quotas" });
    expect(within(enList).getAllByRole("listitem").map((el) => el.textContent)).toEqual([
      "Short answer (Integer)·5 / 13",
      "Short answer (Decimal number)·8 / 13",
    ]);
    expect(enList.textContent).not.toMatch(/Enough|missing|−|-5/i);
  });

  it("Toán TSA 40 câu tỷ lệ lẻ 50 / 27,5 / 17,5 / 5 hiện 20, 11, 7, 2 và nhãn Kéo thả; cặp 9 kỳ không hiện hàng chỉ tiêu", () => {
    const toan = buildSection("sec-toan", "TOAN", [block("t1", { questionCount: 40 })], {
      questionCount: 40,
      answerQuotas: {
        unit: "PERCENT",
        items: [
          { answerType: "SINGLE_CHOICE", value: 50 },
          { answerType: "SHORT_ANSWER", value: 27.5 },
          { answerType: "TRUE_FALSE", value: 17.5 },
          { answerType: "MATCHING", value: 5 },
        ],
      },
    });
    const tsa = renderHeaderSection("TSA", toan, "vi");
    expect(within(screen.getByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" })).getAllByRole("listitem").map((el) => el.textContent)).toEqual([
      "Một đáp án·20 / 40",
      "Trả lời ngắn·11 / 40",
      "Đúng/Sai·7 / 40",
      "Kéo thả·2 / 40",
    ]);
    tsa.unmount();

    const sp2e = buildSection("sec-ly", "LY", [block("l1", { questionCount: 40 })], {
      questionCount: 40,
      answerQuotas: { unit: "COUNT", items: [{ answerType: "SINGLE_CHOICE", value: 40 }] },
    });
    renderHeaderSection("SP2E", sp2e, "vi");
    expect(document.querySelector("[data-subject-answer-quotas]")).toBeNull();
  });

  it("đầu môn không phụ thuộc nguồn và không gọi check, preview hay available-questions khi render", async () => {
    const hoaWire = (id: string, formats?: string[]): Wire[] => [
      wirePart([
        wireSection(
          "sec-hoa",
          "HOA",
          [
            wireBlock(id, {
              name: "Chùm hỗn hợp",
              questionType: "QUESTION_SET",
              setCount: 2,
              setSize: 5,
              questionCount: 10,
              ...(formats ? { answerFormats: formats } : {}),
            }),
            wireBlock("hoa-single", { name: "Đơn", questionCount: 3 }),
          ],
          {
            questionCount: 13,
            answerQuotas: {
              unit: "COUNT",
              items: [{ answerType: "SHORT_ANSWER", value: 1, operator: "AT_LEAST", answerFormats: ["INTEGER"] }],
            },
          },
        ),
      ]),
    ];

    const runA = boot({ kind: "TSA", parts: hoaWire("set-a", ["INTEGER", "TEXT"]) });
    runA.server.on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: [{ code: "TSA", structureRules: TSA_RULES }] });
    const renderA = openStructure("?section=sec-hoa");
    const listA = await screen.findByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" });
    const htmlA = listA.innerHTML;
    expect(listA).toHaveTextContent("Trả lời ngắn (Số nguyên)·≥ 1 / 13");
    expect(runA.server.requests.some((req) => /check|preview|available-questions/.test(req.url.pathname))).toBe(false);
    renderA.unmount();

    const runB = boot({ kind: "TSA", parts: hoaWire("set-b") });
    runB.server.on("GET", "/api/v1/admin/exam-kinds", { status: 200, body: [{ code: "TSA", structureRules: TSA_RULES }] });
    openStructure("?section=sec-hoa");
    const listB = await screen.findByRole("list", { name: "Chỉ tiêu dạng trả lời của môn" });
    expect(listB.innerHTML).toBe(htmlA);
    expect(runB.server.requests.some((req) => /check|preview|available-questions/.test(req.url.pathname))).toBe(false);
  });

  it("khi allocation.unresolved (tổng tỷ lệ khác 100%) đầu môn hiện '—' thay số đã phân bổ", () => {
    const unresolvedSection = buildSection(
      "sec-toan",
      "TOAN",
      [
        block("a", { questionCount: null, questionPercent: 50 }),
        block("b", { questionCount: null, questionPercent: 40 }),
      ],
      { questionCount: 9 },
    );
    renderHeaderSection("TSA", unresolvedSection);
    const allocated = screen.getByTestId("subject-allocated-value");
    expect(allocated).toHaveTextContent("— / 9 câu");
    // D-121: vùng số câu đã phân bổ (ô giá trị và chip cạnh nó) không có Thiếu/Vượt/Khớp; dòng trạng thái tỷ lệ của các dòng Toán (T13, R-3) báo riêng thiếu 10 %.
    const allocation = allocated.closest<HTMLElement>('[role="status"]')!;
    expect(within(allocation).queryByText(/Thiếu|Vượt|Khớp/)).toBeNull();
    expect(screen.getByTestId("row-percent-status")).toHaveTextContent("Thiếu 10 %");
  });
});
