import { screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptResultResponse, CatalogOptionResponse } from "./api";
import { AttemptResultView } from "./result-view";

const ATTEMPT_UUID_TSA = "11111111-1111-4111-8111-111111112956";

const EXAM_KINDS: CatalogOptionResponse[] = [
  {
    id: "ek-tsa",
    code: "TSA",
    nameVi: "Đánh giá tư duy ĐH Bách khoa Hà Nội (TSA)",
    nameEn: "HUST Thinking Skills Assessment (TSA)",
    displayOrder: 10,
    value: 10,
  },
];

const SUBJECTS: CatalogOptionResponse[] = [
  { id: "s-toan", code: "TOAN", nameVi: "Toán học", nameEn: "Mathematics", displayOrder: 1, value: 1 },
  { id: "s-van", code: "VAN", nameVi: "Ngữ văn", nameEn: "Literature", displayOrder: 2, value: 2 },
  { id: "s-ly", code: "LY", nameVi: "Vật lí", nameEn: "Physics", displayOrder: 3, value: 3 },
  { id: "s-hoa", code: "HOA", nameVi: "Hóa học", nameEn: "Chemistry", displayOrder: 4, value: 4 },
  { id: "s-sinh", code: "SINH", nameVi: "Sinh học", nameEn: "Biology", displayOrder: 5, value: 5 },
];

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

function expectNoVietnameseOutsideExamContent(container: HTMLElement) {
  const clone = container.cloneNode(true) as HTMLElement;
  for (const examNode of clone.querySelectorAll("[data-exam-content]")) {
    examNode.remove();
  }
  expect(VIETNAMESE_DIACRITIC_RE.test(clone.textContent ?? "")).toBe(false);
}

function parseScorePair(text: string): { score: number; max: number } {
  const match = text.trim().match(/^(\d+(?:[.,]\d+)?)\s*\/\s*(\d+(?:[.,]\d+)?)$/);
  if (!match) {
    throw new Error(`Could not parse score/max from: ${text}`);
  }
  return {
    score: Number(match[1]!.replace(",", ".")),
    max: Number(match[2]!.replace(",", ".")),
  };
}

function getPartScoreText(card: HTMLElement): string {
  const scoreEl = within(card).getByText(
    (_, node) => node?.tagName === "DIV" && /^\d+(?:[.,]\d+)?\/\d+(?:[.,]\d+)?$/.test((node.textContent ?? "").trim()),
  );
  return scoreEl.textContent ?? "";
}

function getSubjectRowScoreText(row: HTMLElement): string {
  const cells = within(row).getAllByRole("cell");
  return cells[cells.length - 1]?.textContent ?? "";
}

function makeTsaFullResult(): AttemptResultResponse {
  return {
    attemptId: ATTEMPT_UUID_TSA,
    attemptNo: 1,
    examId: "22222222-2222-4222-8222-222222222956",
    examName: "Đề TSA FULL chuẩn",
    examVersionNo: 1,
    examKindCode: "TSA",
    scope: "FULL",
    state: "SCORED",
    resultView: "FULL_SOLUTION",
    reviewAvailable: true,
    rawScore: 67,
    rawMaxScore: 100,
    scaleMax: 100,
    displayScore: 67,
    startedAt: "2026-12-01T01:00:00Z",
    finishedAt: "2026-12-01T03:20:00Z",
    gradedAt: "2026-12-01T03:20:05Z",
    endReason: "SUBMITTED",
    choices: {},
    statistics: {
      correctCount: 67,
      partialCount: 0,
      wrongCount: 33,
      blankCount: 0,
      pendingReviewCount: 0,
      totalCount: 100,
    },
    scoringPresentation: {
      wholeItem: ["TRUE_FALSE", "MATCHING"],
      matchingLabel: "DRAG_DROP",
    },
    parts: [
      {
        partId: "p-toan",
        partCode: "TOAN",
        partName: "Tư duy Toán học",
        ord: 1,
        score: 30,
        maxScore: 40,
        pendingReview: false,
        skipped: false,
        stats: { correctCount: 30, partialCount: 0, wrongCount: 10, blankCount: 0, pendingReviewCount: 0, totalCount: 40 },
      },
      {
        partId: "p-doc-hieu",
        partCode: "DOC_HIEU",
        partName: "Tư duy Đọc hiểu",
        ord: 2,
        score: 12,
        maxScore: 20,
        pendingReview: false,
        skipped: false,
        stats: { correctCount: 12, partialCount: 0, wrongCount: 8, blankCount: 0, pendingReviewCount: 0, totalCount: 20 },
      },
      {
        partId: "p-khoa-hoc",
        partCode: "KHOA_HOC",
        partName: "Tư duy Khoa học",
        ord: 3,
        score: 25,
        maxScore: 40,
        pendingReview: false,
        skipped: false,
        stats: { correctCount: 25, partialCount: 0, wrongCount: 15, blankCount: 0, pendingReviewCount: 0, totalCount: 40 },
      },
    ],
    subjects: [
      {
        code: "TOAN",
        name: "Toán học",
        score: 30,
        maxScore: 40,
        pendingReview: false,
        stats: { correctCount: 30, partialCount: 0, wrongCount: 10, blankCount: 0, pendingReviewCount: 0, totalCount: 40 },
      },
      {
        code: "VAN",
        name: "Ngữ văn",
        score: 12,
        maxScore: 20,
        pendingReview: false,
        stats: { correctCount: 12, partialCount: 0, wrongCount: 8, blankCount: 0, pendingReviewCount: 0, totalCount: 20 },
      },
      {
        code: "LY",
        name: "Vật lí",
        score: 9,
        maxScore: 14,
        pendingReview: false,
        stats: { correctCount: 9, partialCount: 0, wrongCount: 5, blankCount: 0, pendingReviewCount: 0, totalCount: 14 },
      },
      {
        code: "HOA",
        name: "Hóa học",
        score: 8,
        maxScore: 13,
        pendingReview: false,
        stats: { correctCount: 8, partialCount: 0, wrongCount: 5, blankCount: 0, pendingReviewCount: 0, totalCount: 13 },
      },
      {
        code: "SINH",
        name: "Sinh học",
        score: 8,
        maxScore: 13,
        pendingReview: false,
        stats: { correctCount: 8, partialCount: 0, wrongCount: 5, blankCount: 0, pendingReviewCount: 0, totalCount: 13 },
      },
    ],
  };
}

describe("AttemptResultView · TSA FULL (AC-4)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("hiện tổng điểm 67/100, ba điểm phần và ba điểm môn Khoa học (tổng ba môn bằng điểm phần Khoa học) ở vi và en", async () => {
    const viView = renderWithProviders(
      <AttemptResultView
        attemptId={ATTEMPT_UUID_TSA}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadResult={async () => makeTsaFullResult()}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Đề TSA FULL chuẩn" })).toHaveAttribute(
      "data-exam-content",
    );

    const viTotalSection = screen.getByRole("region", { name: "Tổng điểm" });
    expect(
      within(viTotalSection).getByText((_, node) => node?.tagName === "DIV" && node.textContent === "67/100"),
    ).toBeInTheDocument();

    const viPartsSection = screen.getByRole("region", { name: "Điểm từng phần" });
    const viPartCards = within(viPartsSection).getAllByRole("article");
    expect(viPartCards).toHaveLength(3);
    expect(viPartCards[0]).toHaveTextContent("Tư duy Toán học");
    expect(viPartCards[0]).toHaveTextContent("30/40");
    expect(viPartCards[1]).toHaveTextContent("Tư duy Đọc hiểu");
    expect(viPartCards[1]).toHaveTextContent("12/20");
    expect(viPartCards[2]).toHaveTextContent("Tư duy Khoa học");
    expect(viPartCards[2]).toHaveTextContent("25/40");

    const viSubjectsSection = screen.getByRole("region", { name: "Điểm theo môn" });
    const viSubjectsTable = within(viSubjectsSection).getByRole("table", { name: "Điểm theo môn" });
    const viRows = within(viSubjectsTable).getAllByRole("row");

    const viLyRow = viRows.find((row) => row.textContent?.includes("Vật lí"))!;
    const viHoaRow = viRows.find((row) => row.textContent?.includes("Hóa học"))!;
    const viSinhRow = viRows.find((row) => row.textContent?.includes("Sinh học"))!;
    expect(viLyRow).toHaveTextContent("9/14");
    expect(viHoaRow).toHaveTextContent("8/13");
    expect(viSinhRow).toHaveTextContent("8/13");

    const viSciencePart = parseScorePair(getPartScoreText(viPartCards[2]!));
    const viLy = parseScorePair(getSubjectRowScoreText(viLyRow));
    const viHoa = parseScorePair(getSubjectRowScoreText(viHoaRow));
    const viSinh = parseScorePair(getSubjectRowScoreText(viSinhRow));
    expect(viLy.score + viHoa.score + viSinh.score).toBe(viSciencePart.score);
    expect(viLy.max + viHoa.max + viSinh.max).toBe(viSciencePart.max);
    viView.unmount();

    const { container } = renderWithProviders(
      <AttemptResultView
        attemptId={ATTEMPT_UUID_TSA}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadResult={async () => makeTsaFullResult()}
        loadExamKinds={async () => EXAM_KINDS}
        loadSubjects={async () => SUBJECTS}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Đề TSA FULL chuẩn" })).toBeInTheDocument();
    expect(await screen.findAllByText("HUST Thinking Skills Assessment (TSA)")).toHaveLength(2);

    const enTotalSection = screen.getByRole("region", { name: "Total score" });
    expect(
      within(enTotalSection).getByText((_, node) => node?.tagName === "DIV" && node.textContent === "67/100"),
    ).toBeInTheDocument();

    const enPartsSection = screen.getByRole("region", { name: "Section breakdown" });
    const enPartCards = within(enPartsSection).getAllByRole("article");
    expect(enPartCards).toHaveLength(3);
    expect(enPartCards[0]).toHaveTextContent("Tư duy Toán học");
    expect(enPartCards[0]).toHaveTextContent("30/40");
    expect(enPartCards[1]).toHaveTextContent("Tư duy Đọc hiểu");
    expect(enPartCards[1]).toHaveTextContent("12/20");
    expect(enPartCards[2]).toHaveTextContent("Tư duy Khoa học");
    expect(enPartCards[2]).toHaveTextContent("25/40");

    const enSubjectsSection = screen.getByRole("region", { name: "Subject breakdown" });
    const enSubjectsTable = within(enSubjectsSection).getByRole("table", { name: "Subject breakdown" });
    const enRows = within(enSubjectsTable).getAllByRole("row");

    const enLyRow = enRows.find((row) => row.textContent?.includes("Physics"))!;
    const enHoaRow = enRows.find((row) => row.textContent?.includes("Chemistry"))!;
    const enSinhRow = enRows.find((row) => row.textContent?.includes("Biology"))!;
    expect(enLyRow).toHaveTextContent("9/14");
    expect(enHoaRow).toHaveTextContent("8/13");
    expect(enSinhRow).toHaveTextContent("8/13");

    const enSciencePart = parseScorePair(getPartScoreText(enPartCards[2]!));
    const enLy = parseScorePair(getSubjectRowScoreText(enLyRow));
    const enHoa = parseScorePair(getSubjectRowScoreText(enHoaRow));
    const enSinh = parseScorePair(getSubjectRowScoreText(enSinhRow));
    expect(enLy.score + enHoa.score + enSinh.score).toBe(enSciencePart.score);
    expect(enLy.max + enHoa.max + enSinh.max).toBe(enSciencePart.max);
    expectNoVietnameseOutsideExamContent(container);
  });
});
