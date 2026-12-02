import { screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import enMessages from "@/messages/en.json";
import viMessages from "@/messages/vi.json";
import type { ProductCard } from "@/features/storefront/types";
import { renderWithProviders } from "@/test/render";
import { STUDENT_SESSION } from "@/test/storefront-fixtures";
import fullEditedCardJson from "../storefront/__fixtures__/tsa-full-edited.card.json";
import partReadingCardJson from "../storefront/__fixtures__/tsa-part-reading.card.json";
import subjectHoaCardJson from "../storefront/__fixtures__/tsa-subject-hoa.card.json";
import fullEditedPrepareJson from "./__fixtures__/tsa-full-edited.prepare.json";
import partReadingPrepareJson from "./__fixtures__/tsa-part-reading.prepare.json";
import subjectHoaPrepareJson from "./__fixtures__/tsa-subject-hoa.prepare.json";
import type { AttemptPrepareResponse } from "./api";
import { PrepareView } from "./prepare-view";

vi.mock("next/navigation", () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  usePathname: () => "/prepare/ent-tsa",
}));

const fullEditedCard = fullEditedCardJson as unknown as ProductCard;
const partReadingCard = partReadingCardJson as unknown as ProductCard;
const subjectHoaCard = subjectHoaCardJson as unknown as ProductCard;

const fullEditedPrepare = fullEditedPrepareJson as unknown as AttemptPrepareResponse;
const partReadingPrepare = partReadingPrepareJson as unknown as AttemptPrepareResponse;
const subjectHoaPrepare = subjectHoaPrepareJson as unknown as AttemptPrepareResponse;

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

function expectNoVietnameseOutsideExamContent(container: HTMLElement) {
  const clone = container.cloneNode(true) as HTMLElement;
  for (const examNode of clone.querySelectorAll("[data-exam-content]")) {
    examNode.remove();
  }
  expect(VIETNAMESE_DIACRITIC_RE.test(clone.textContent ?? "")).toBe(false);
}

describe("màn chuẩn bị TSA (AC-2, AC-6)", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("mã bài của fixture prepare khớp mã bài của fixture thẻ cùng phạm vi", () => {
    expect(fullEditedPrepare.examCode).toBe("TSA-1a891649");
    expect(fullEditedPrepare.examCode).toBe(fullEditedCard.code);
    expect(partReadingPrepare.examCode).toBe("TSA-bc610cf2");
    expect(partReadingPrepare.examCode).toBe(partReadingCard.code);
    expect(subjectHoaPrepare.examCode).toBe("TSA-d89d5e5b");
    expect(subjectHoaPrepare.examCode).toBe(subjectHoaCard.code);
  });

  it("FULL đã sửa: hiện 3 phần (39 câu · 55 phút, 20 câu · 30 phút, 40 câu · 60 phút), tổng 99 câu · 145 phút và hai ghi chú ở vi và en", async () => {
    const viView = renderWithProviders(
      <PrepareView
        entitlementId={fullEditedPrepare.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => fullEditedPrepare}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-1a891649" })).toHaveAttribute(
      "data-exam-content",
    );

    const viSidebar = screen.getByRole("complementary", { name: "Sẵn sàng làm bài" });
    expect(viSidebar).toHaveTextContent("99 câu");
    expect(viSidebar).toHaveTextContent("145 phút");
    expect(viSidebar).toHaveTextContent("99 điểm");

    const viStructure = screen.getByRole("region", { name: "Cấu trúc bài thi" });
    const viPartItems = Array.from(viStructure.querySelectorAll("ol > li"));
    expect(viPartItems).toHaveLength(3);

    const expectedPartsVi = [
      { name: "Tư duy Toán học", questions: "39 câu", minutes: "55 phút", points: "39 điểm" },
      { name: "Tư duy Đọc hiểu", questions: "20 câu", minutes: "30 phút", points: "20 điểm" },
      { name: "Tư duy Khoa học", questions: "40 câu", minutes: "60 phút", points: "40 điểm" },
    ];
    expectedPartsVi.forEach((expected, index) => {
      const item = viPartItems[index] as HTMLElement;
      expect(within(item).getByText(expected.name)).toHaveAttribute("data-exam-content");
      expect(item).toHaveTextContent(expected.questions);
      expect(item).toHaveTextContent(expected.minutes);
      expect(item).toHaveTextContent(expected.points);
    });

    expect(screen.getByText(viMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    const viWholeItemNote = screen.getByText(/đúng trọn câu mới được điểm/i);
    expect(viWholeItemNote).toHaveTextContent("Đúng/Sai");
    expect(viWholeItemNote).toHaveTextContent("Kéo thả");
    const viFormatsList = within(viStructure)
      .getByText(viMessages.prepare.answerFormatsLabel)
      .parentElement!.querySelector("ul") as HTMLElement;
    expect(within(viFormatsList).getByText("Kéo thả")).toBeInTheDocument();
    expect(within(viFormatsList).queryByText("Ghép đôi")).toBeNull();
    viView.unmount();

    const { container } = renderWithProviders(
      <PrepareView
        entitlementId={fullEditedPrepare.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => fullEditedPrepare}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-1a891649" })).toBeInTheDocument();
    const enSidebar = screen.getByRole("complementary", { name: "Ready to start" });
    expect(enSidebar).toHaveTextContent("99 questions");
    expect(enSidebar).toHaveTextContent("145 minutes");
    expect(enSidebar).toHaveTextContent("99 points");

    const enStructure = screen.getByRole("region", { name: "Exam structure" });
    const enPartItems = Array.from(enStructure.querySelectorAll("ol > li"));
    expect(enPartItems).toHaveLength(3);

    const expectedPartsEn = [
      { name: "Tư duy Toán học", questions: "39 questions", minutes: "55 minutes", points: "39 points" },
      { name: "Tư duy Đọc hiểu", questions: "20 questions", minutes: "30 minutes", points: "20 points" },
      { name: "Tư duy Khoa học", questions: "40 questions", minutes: "60 minutes", points: "40 points" },
    ];
    expectedPartsEn.forEach((expected, index) => {
      const item = enPartItems[index] as HTMLElement;
      expect(within(item).getByText(expected.name)).toHaveAttribute("data-exam-content");
      expect(item).toHaveTextContent(expected.questions);
      expect(item).toHaveTextContent(expected.minutes);
      expect(item).toHaveTextContent(expected.points);
    });

    expect(screen.getByText(enMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    const enWholeItemNote = screen.getByText(/full credit only when every part is correct/i);
    expect(enWholeItemNote).toHaveTextContent("True/False");
    expect(enWholeItemNote).toHaveTextContent("Drag and drop");
    const enFormatsList = within(enStructure)
      .getByText(enMessages.prepare.answerFormatsLabel)
      .parentElement!.querySelector("ul") as HTMLElement;
    expect(within(enFormatsList).getByText("Drag and drop")).toBeInTheDocument();
    expect(within(enFormatsList).queryByText("Matching")).toBeNull();
    expectNoVietnameseOutsideExamContent(container);
  });

  it("PART Đọc hiểu: hiện 20 câu, 30 phút và hai ghi chú ở vi và en", async () => {
    const viView = renderWithProviders(
      <PrepareView
        entitlementId={partReadingPrepare.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => partReadingPrepare}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-bc610cf2" })).toBeInTheDocument();
    const viSidebar = screen.getByRole("complementary", { name: "Sẵn sàng làm bài" });
    expect(viSidebar).toHaveTextContent("20 câu");
    expect(viSidebar).toHaveTextContent("30 phút");
    expect(viSidebar).toHaveTextContent("20 điểm");

    const viStructure = screen.getByRole("region", { name: "Cấu trúc bài thi" });
    const viPartItems = Array.from(viStructure.querySelectorAll("ol > li"));
    expect(viPartItems).toHaveLength(1);
    expect(within(viPartItems[0] as HTMLElement).getByText("Tư duy Đọc hiểu")).toHaveAttribute("data-exam-content");
    expect(viPartItems[0]).toHaveTextContent("20 câu");
    expect(viPartItems[0]).toHaveTextContent("30 phút");
    expect(screen.getByText(viMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    const viNote = screen.getByText(/đúng trọn câu mới được điểm/i);
    expect(viNote).toHaveTextContent("Đúng/Sai");
    expect(viNote).toHaveTextContent("Kéo thả");
    viView.unmount();

    const { container } = renderWithProviders(
      <PrepareView
        entitlementId={partReadingPrepare.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => partReadingPrepare}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-bc610cf2" })).toBeInTheDocument();
    const enSidebar = screen.getByRole("complementary", { name: "Ready to start" });
    expect(enSidebar).toHaveTextContent("20 questions");
    expect(enSidebar).toHaveTextContent("30 minutes");
    expect(enSidebar).toHaveTextContent("20 points");

    const enStructure = screen.getByRole("region", { name: "Exam structure" });
    const enPartItems = Array.from(enStructure.querySelectorAll("ol > li"));
    expect(enPartItems).toHaveLength(1);
    expect(within(enPartItems[0] as HTMLElement).getByText("Tư duy Đọc hiểu")).toHaveAttribute("data-exam-content");
    expect(enPartItems[0]).toHaveTextContent("20 questions");
    expect(enPartItems[0]).toHaveTextContent("30 minutes");
    expect(screen.getByText(enMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    const enNote = screen.getByText(/full credit only when every part is correct/i);
    expect(enNote).toHaveTextContent("True/False");
    expect(enNote).toHaveTextContent("Drag and drop");
    expectNoVietnameseOutsideExamContent(container);
  });

  it("SUBJECT Hóa học: hiện 13 câu, 20 phút, thang 13 và hai ghi chú ở vi và en", async () => {
    const viView = renderWithProviders(
      <PrepareView
        entitlementId={subjectHoaPrepare.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => subjectHoaPrepare}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-d89d5e5b" })).toBeInTheDocument();
    expect(screen.getByText("Bài thi theo môn · Hóa học")).toBeInTheDocument();
    const viSidebar = screen.getByRole("complementary", { name: "Sẵn sàng làm bài" });
    expect(viSidebar).toHaveTextContent("13 câu");
    expect(viSidebar).toHaveTextContent("20 phút");
    expect(viSidebar).toHaveTextContent("13 điểm");

    const viStructure = screen.getByRole("region", { name: "Cấu trúc bài thi" });
    const viPartItems = Array.from(viStructure.querySelectorAll("ol > li"));
    expect(viPartItems).toHaveLength(1);
    expect(within(viPartItems[0] as HTMLElement).getByText("Hóa học")).toHaveAttribute("data-exam-content");
    expect(viPartItems[0]).toHaveTextContent("13 câu");
    expect(viPartItems[0]).toHaveTextContent("20 phút");
    expect(viPartItems[0]).toHaveTextContent("13 điểm");
    expect(screen.getByText(viMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    const viNote = screen.getByText(/đúng trọn câu mới được điểm/i);
    expect(viNote).toHaveTextContent("Đúng/Sai");
    expect(viNote).toHaveTextContent("Kéo thả");
    viView.unmount();

    const { container } = renderWithProviders(
      <PrepareView
        entitlementId={subjectHoaPrepare.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => subjectHoaPrepare}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-d89d5e5b" })).toBeInTheDocument();
    expect(screen.getByText("Subject exam · Chemistry")).toBeInTheDocument();
    const enSidebar = screen.getByRole("complementary", { name: "Ready to start" });
    expect(enSidebar).toHaveTextContent("13 questions");
    expect(enSidebar).toHaveTextContent("20 minutes");
    expect(enSidebar).toHaveTextContent("13 points");

    const enStructure = screen.getByRole("region", { name: "Exam structure" });
    const enPartItems = Array.from(enStructure.querySelectorAll("ol > li"));
    expect(enPartItems).toHaveLength(1);
    expect(within(enPartItems[0] as HTMLElement).getByText("Hóa học")).toHaveAttribute("data-exam-content");
    expect(enPartItems[0]).toHaveTextContent("13 questions");
    expect(enPartItems[0]).toHaveTextContent("20 minutes");
    expect(enPartItems[0]).toHaveTextContent("13 points");
    expect(screen.getByText(enMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    const enNote = screen.getByText(/full credit only when every part is correct/i);
    expect(enNote).toHaveTextContent("True/False");
    expect(enNote).toHaveTextContent("Drag and drop");
    expectNoVietnameseOutsideExamContent(container);
  });

  it("thiếu scoringPresentation thì không hiện ghi chú chấm trọn câu, giữ nguyên ghi chú phần", async () => {
    const withoutScoring: AttemptPrepareResponse = { ...fullEditedPrepare, scoringPresentation: undefined };

    const viView = renderWithProviders(
      <PrepareView
        entitlementId={withoutScoring.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => withoutScoring}
      />,
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-1a891649" })).toBeInTheDocument();
    expect(screen.getByText(viMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    expect(screen.queryByText(/đúng trọn câu mới được điểm/i)).toBeNull();
    const viStructure = screen.getByRole("region", { name: "Cấu trúc bài thi" });
    const viFormatsList = within(viStructure)
      .getByText(viMessages.prepare.answerFormatsLabel)
      .parentElement!.querySelector("ul") as HTMLElement;
    expect(within(viFormatsList).getByText("Ghép đôi")).toBeInTheDocument();
    expect(within(viFormatsList).queryByText("Kéo thả")).toBeNull();
    viView.unmount();

    renderWithProviders(
      <PrepareView
        entitlementId={withoutScoring.entitlementId}
        loadCurrentSession={async () => STUDENT_SESSION}
        loadPrepare={async () => withoutScoring}
      />,
      { locale: "en", messages: enMessages },
    );

    expect(await screen.findByRole("heading", { level: 1, name: "Fixture TSA-1a891649" })).toBeInTheDocument();
    expect(screen.getByText(enMessages.prepare.timing.PER_PART.description)).toBeInTheDocument();
    expect(screen.queryByText(/full credit only when every part is correct/i)).toBeNull();
    const enStructure = screen.getByRole("region", { name: "Exam structure" });
    const enFormatsList = within(enStructure)
      .getByText(enMessages.prepare.answerFormatsLabel)
      .parentElement!.querySelector("ul") as HTMLElement;
    expect(within(enFormatsList).getByText("Matching")).toBeInTheDocument();
    expect(within(enFormatsList).queryByText("Drag and drop")).toBeNull();
  });
});
