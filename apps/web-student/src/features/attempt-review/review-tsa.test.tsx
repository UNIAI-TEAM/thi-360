import { screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import type { AttemptReviewResponse } from "./api";
import { AttemptReviewView } from "./review-view";

const ATTEMPT_UUID_TSA = "33333333-3333-4333-8333-333333333301";
const ATTEMPT_UUID_NORMAL = "33333333-3333-4333-8333-333333333302";

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

vi.mock("next/navigation", () => ({
  usePathname: () => `/attempts/${ATTEMPT_UUID_TSA}/review`,
  useRouter: () => ({ push: vi.fn(), replace: vi.fn(), refresh: vi.fn() }),
  useSearchParams: () => new URLSearchParams(),
}));

function buildTsaReviewPayload(withScoring: boolean): AttemptReviewResponse {
  return {
    attemptId: withScoring ? ATTEMPT_UUID_TSA : ATTEMPT_UUID_NORMAL,
    state: "SCORED",
    resultView: "FULL_SOLUTION",
    selectedPartCode: "TSA_MATH",
    ...(withScoring
      ? {
          scoringPresentation: {
            wholeItem: ["TRUE_FALSE", "MATCHING"],
            matchingLabel: "DRAG_DROP",
          },
        }
      : {}),
    parts: [
      {
        partId: "p-math",
        partCode: "TSA_MATH",
        partName: "Tư duy Toán học",
        ord: 1,
        score: 2,
        maxScore: 5,
        state: "CLOSED",
      },
    ],
    items: [
      {
        itemId: "q-sc",
        partId: "p-math",
        partCode: "TSA_MATH",
        ord: 1,
        displayNo: 1,
        questionType: "SINGLE_CHOICE",
        content: "<p>Giá trị của 2 + 3 là?</p>",
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT",
        body: {
          options: [
            { id: "a", content: "<p>5</p>" },
            { id: "b", content: "<p>6</p>" },
          ],
        },
        studentAnswer: { type: "SINGLE_CHOICE", optionId: "a" },
        expectedAnswer: { expectedOptionIds: ["a"] },
      },
      {
        itemId: "q-tf",
        partId: "p-math",
        partCode: "TSA_MATH",
        ord: 2,
        displayNo: 2,
        questionType: "TRUE_FALSE",
        content: "<p>Xét các mệnh đề số học</p>",
        pointsMax: 1,
        earnedPoints: 0,
        outcome: "WRONG",
        body: {
          statements: [
            { id: "s1", content: "<p>2 là số nguyên tố</p>" },
            { id: "s2", content: "<p>4 là số nguyên tố</p>" },
            { id: "s3", content: "<p>9 là số lẻ</p>" },
          ],
        },
        studentAnswer: { type: "TRUE_FALSE", statements: { s1: true, s2: true } },
        expectedAnswer: {
          trueFalseKeys: [
            { statementId: "s1", expected: true },
            { statementId: "s2", expected: false },
            { statementId: "s3", expected: true },
          ],
        },
        gradingDetail: {
          statementResults: [
            { id: "s1", answered: true, matched: true },
            { id: "s2", answered: true, matched: false },
            { id: "s3", answered: false, matched: false },
          ],
        },
      },
      {
        itemId: "q-match",
        partId: "p-math",
        partCode: "TSA_MATH",
        ord: 3,
        displayNo: 3,
        questionType: "MATCHING",
        content: "<p>Ghép phép tính với kết quả</p>",
        pointsMax: 1,
        earnedPoints: withScoring ? 0 : 0.5,
        outcome: withScoring ? "WRONG" : "PARTIAL",
        body: {
          reuseRight: false,
          left: [
            { id: "l1", content: "<p>2 x 3</p>" },
            { id: "l2", content: "<p>4 x 5</p>" },
          ],
          right: [
            { id: "r1", content: "<p>6</p>" },
            { id: "r2", content: "<p>20</p>" },
            { id: "r3", content: "<p>12</p>" },
          ],
        },
        studentAnswer: { type: "MATCHING", pairs: { l1: "r1", l2: "r3" } },
        expectedAnswer: {
          matchingKeys: [
            { leftId: "l1", rightId: "r1" },
            { leftId: "l2", rightId: "r2" },
          ],
        },
        gradingDetail: {
          reuseRight: false,
          pairResults: [
            { leftId: "l1", matched: true, ...(withScoring ? {} : { pointsEarned: 0.5 }) },
            { leftId: "l2", matched: false, ...(withScoring ? {} : { pointsEarned: 0 }) },
          ],
        },
      },
      {
        itemId: "q-set",
        partId: "p-math",
        partCode: "TSA_MATH",
        ord: 4,
        displayNo: 4,
        questionType: "QUESTION_SET",
        pointsMax: 2,
        earnedPoints: 1,
        outcome: "PARTIAL",
        body: { passage: "<p>Ngữ liệu hình học không gian.</p>" },
      },
      {
        itemId: "q-set-tf",
        parentItemId: "q-set",
        partId: "p-math",
        partCode: "TSA_MATH",
        ord: 4,
        displayNo: 4,
        questionType: "TRUE_FALSE",
        content: "<p>Mệnh đề trong chùm</p>",
        pointsMax: 1,
        earnedPoints: 1,
        outcome: "CORRECT",
        body: {
          statements: [
            { id: "cs1", content: "<p>Ý 1 chùm</p>" },
            { id: "cs2", content: "<p>Ý 2 chùm</p>" },
            { id: "cs3", content: "<p>Ý 3 chùm</p>" },
          ],
        },
        studentAnswer: { type: "TRUE_FALSE", statements: { cs1: true, cs2: false, cs3: true } },
        expectedAnswer: {
          trueFalseKeys: [
            { statementId: "cs1", expected: true },
            { statementId: "cs2", expected: false },
            { statementId: "cs3", expected: true },
          ],
        },
        gradingDetail: {
          statementResults: [
            { id: "cs1", answered: true, matched: true },
            { id: "cs2", answered: true, matched: true },
            { id: "cs3", answered: true, matched: true },
          ],
        },
      },
      {
        itemId: "q-set-match",
        parentItemId: "q-set",
        partId: "p-math",
        partCode: "TSA_MATH",
        ord: 5,
        displayNo: 5,
        questionType: "MATCHING",
        content: "<p>Kéo thả trong chùm</p>",
        pointsMax: 1,
        earnedPoints: 0,
        outcome: "WRONG",
        body: {
          reuseRight: false,
          left: [
            { id: "cl1", content: "<p>Cạnh vuông</p>" },
            { id: "cl2", content: "<p>Đường chéo</p>" },
          ],
          right: [
            { id: "cr1", content: "<p>a</p>" },
            { id: "cr2", content: "<p>a căn 2</p>" },
          ],
        },
        studentAnswer: { type: "MATCHING", pairs: { cl1: "cr2" } },
        expectedAnswer: {
          matchingKeys: [
            { leftId: "cl1", rightId: "cr1" },
            { leftId: "cl2", rightId: "cr2" },
          ],
        },
        gradingDetail: {
          reuseRight: false,
          pairResults: [
            { leftId: "cl1", matched: false, ...(withScoring ? {} : { pointsEarned: 0 }) },
            { leftId: "cl2", matched: false, ...(withScoring ? {} : { pointsEarned: 0 }) },
          ],
        },
      },
    ],
  };
}

function collectVietnameseOutsideExamContent(): string[] {
  const skipSelector = "[data-exam-content],script,style,noscript,template";
  const hits: string[] = [];
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  while (walker.nextNode()) {
    const node = walker.currentNode as Text;
    const text = node.data.trim();
    if (!text || node.parentElement?.closest(skipSelector)) continue;
    if (VIETNAMESE_DIACRITIC_RE.test(text)) {
      hits.push(`text:${text}`);
    }
  }
  for (const el of document.body.querySelectorAll("[aria-label],[placeholder],[title],[alt]")) {
    if (el.closest(skipSelector)) continue;
    for (const attr of ["aria-label", "placeholder", "title", "alt"]) {
      const value = el.getAttribute(attr);
      if (value && VIETNAMESE_DIACRITIC_RE.test(value)) {
        hits.push(`${attr}:${value}`);
      }
    }
  }
  return hits;
}

describe("AttemptReviewView TSA · AC-4 & AC-5", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("có scoringPresentation TSA: ẩn cột điểm lẻ ở Đúng/Sai và Kéo thả (câu đơn & câu con), giữ trạng thái và ghi chú", async () => {
    const tsaView = renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_UUID_TSA}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => buildTsaReviewPayload(true)}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Xem lại bài làm" })).toBeInTheDocument();

    const tfArticle = document.getElementById("review-item-q-tf")!;
    expect(within(tfArticle).getByText("Đúng trọn câu mới được điểm")).toBeInTheDocument();
    expect(within(tfArticle).queryByRole("columnheader", { name: "Điểm" })).not.toBeInTheDocument();
    expect(within(tfArticle).getByText("Đúng", { selector: ".sr-only" })).toBeInTheDocument();
    expect(within(tfArticle).getByText("Sai", { selector: ".sr-only" })).toBeInTheDocument();
    expect(within(tfArticle).getByText("Bỏ trống", { selector: ".sr-only" })).toBeInTheDocument();
    expect(within(tfArticle).getByText((_, node) => node?.tagName === "SPAN" && node.textContent === "0 / 1 điểm")).toBeInTheDocument();

    const matchArticle = document.getElementById("review-item-q-match")!;
    expect(within(matchArticle).getByText("Kéo thả")).toBeInTheDocument();
    expect(within(matchArticle).queryByText("Ghép đôi")).not.toBeInTheDocument();
    expect(within(matchArticle).getByText("Đúng trọn câu mới được điểm")).toBeInTheDocument();
    expect(within(matchArticle).queryByRole("columnheader", { name: "Điểm" })).not.toBeInTheDocument();
    expect(within(matchArticle).getByText("Đúng", { selector: ".sr-only" })).toBeInTheDocument();
    expect(within(matchArticle).getByText("Sai", { selector: ".sr-only" })).toBeInTheDocument();

    const scArticle = document.getElementById("review-item-q-sc")!;
    expect(within(scArticle).queryByText("Đúng trọn câu mới được điểm")).not.toBeInTheDocument();

    const setArticle = document.getElementById("review-item-q-set")!;
    expect(within(setArticle).getAllByText("Đúng trọn câu mới được điểm")).toHaveLength(2);
    expect(within(setArticle).getByText("Kéo thả")).toBeInTheDocument();
    expect(within(setArticle).queryByRole("columnheader", { name: "Điểm" })).not.toBeInTheDocument();
    expect(within(setArticle).getAllByText("Bỏ trống", { selector: ".sr-only" }).length).toBeGreaterThanOrEqual(1);
    tsaView.unmount();

    const normalView = renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_UUID_NORMAL}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => buildTsaReviewPayload(false)}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Xem lại bài làm" })).toBeInTheDocument();
    expect(screen.queryByText("Đúng trọn câu mới được điểm")).not.toBeInTheDocument();
    expect(screen.queryByText("Kéo thả")).not.toBeInTheDocument();
    expect(screen.getAllByText("Ghép đôi")).toHaveLength(2);
    expect(screen.getAllByRole("columnheader", { name: "Điểm" })).toHaveLength(4);
    expect(screen.getByText("0,5 / 0,5 điểm")).toBeInTheDocument();
    normalView.unmount();
  });

  it("locale en: hiện nhãn Drag and drop, ghi chú tiếng Anh, ẩn cột Points và không sót chữ Việt ngoài nội dung đề", async () => {
    renderWithProviders(
      <AttemptReviewView
        attemptId={ATTEMPT_UUID_TSA}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadReview={async () => buildTsaReviewPayload(true)}
        loadResult={async () => ({
          attemptId: ATTEMPT_UUID_TSA,
          attemptNo: 1,
          examName: "TSA Mock Exam",
          scope: "FULL",
          state: "SCORED",
          displayScore: 2,
          rawMaxScore: 5,
        })}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Review attempt" })).toBeInTheDocument();
    expect(screen.getAllByText("Drag and drop")).toHaveLength(2);
    expect(screen.queryByText("Matching")).not.toBeInTheDocument();
    expect(screen.getAllByText("Full credit only when every part is correct")).toHaveLength(4);
    expect(screen.queryByRole("columnheader", { name: "Points" })).not.toBeInTheDocument();
    expect(collectVietnameseOutsideExamContent()).toEqual([]);
  });
});
