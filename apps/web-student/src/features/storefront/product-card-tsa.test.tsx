import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import enMessages from "@/messages/en.json";
import { FULL_CARD } from "@/test/storefront-fixtures";
import { renderWithProviders } from "@/test/render";
import fullEditedFixture from "./__fixtures__/tsa-full-edited.card.json";
import partReadingFixture from "./__fixtures__/tsa-part-reading.card.json";
import subjectHoaFixture from "./__fixtures__/tsa-subject-hoa.card.json";
import { ProductCard } from "./product-card";
import type { ProductCard as ProductCardData } from "./types";

const fullEditedCard = fullEditedFixture as unknown as ProductCardData;
const partReadingCard = partReadingFixture as unknown as ProductCardData;
const subjectHoaCard = subjectHoaFixture as unknown as ProductCardData;

const action = <button type="button">Hanh dong</button>;

const VIETNAMESE_DIACRITIC_RE =
  /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]/;

function cardArticle(name: string) {
  return screen.getByRole("heading", { name }).closest("article")!;
}

function expectNoVietnameseOutsideExamContent(container: HTMLElement) {
  const clone = container.cloneNode(true) as HTMLElement;
  for (const examNode of clone.querySelectorAll("[data-exam-content]")) {
    examNode.remove();
  }
  expect(VIETNAMESE_DIACRITIC_RE.test(clone.textContent ?? "")).toBe(false);
}

describe("ProductCard TSA (AC-6)", () => {
  it("FULL đã sửa: hiện 99 câu, 145 phút, thang 99 và ba phần theo thứ tự ở vi và en", () => {
    const viView = renderWithProviders(<ProductCard product={fullEditedCard} action={action} />);
    const viArticle = cardArticle("Fixture TSA-1a891649");

    expect(within(viArticle).getByText("99 câu · 145 phút · Thang 99 điểm · 2 lượt")).toBeInTheDocument();

    const viParts = within(viArticle).getAllByRole("listitem");
    expect(viParts).toHaveLength(3);

    const expectedPartsVi = [
      { name: "Tư duy Toán học", questions: "39 câu", minutes: "55 phút" },
      { name: "Tư duy Đọc hiểu", questions: "20 câu", minutes: "30 phút" },
      { name: "Tư duy Khoa học", questions: "40 câu", minutes: "60 phút" },
    ];
    expectedPartsVi.forEach((expected, index) => {
      const item = viParts[index]!;
      const nameEl = within(item).getByText(expected.name);
      expect(nameEl).toHaveAttribute("data-exam-content");
      expect(item).toHaveTextContent(expected.questions);
      expect(item).toHaveTextContent(expected.minutes);
    });
    viView.unmount();

    const { container } = renderWithProviders(<ProductCard product={fullEditedCard} action={action} />, {
      locale: "en",
      messages: enMessages,
    });
    const enArticle = cardArticle("Fixture TSA-1a891649");

    expect(within(enArticle).getByText("99 questions · 145 minutes · Out of 99 points · 2 attempts")).toBeInTheDocument();

    const enParts = within(enArticle).getAllByRole("listitem");
    expect(enParts).toHaveLength(3);

    const expectedPartsEn = [
      { name: "Tư duy Toán học", questions: "39 questions", minutes: "55 minutes" },
      { name: "Tư duy Đọc hiểu", questions: "20 questions", minutes: "30 minutes" },
      { name: "Tư duy Khoa học", questions: "40 questions", minutes: "60 minutes" },
    ];
    expectedPartsEn.forEach((expected, index) => {
      const item = enParts[index]!;
      const nameEl = within(item).getByText(expected.name);
      expect(nameEl).toHaveAttribute("data-exam-content");
      expect(item).toHaveTextContent(expected.questions);
      expect(item).toHaveTextContent(expected.minutes);
    });
    expectNoVietnameseOutsideExamContent(container);
  });

  it("TSA_PART_READING: hiện 20 câu, 30 phút, thang 20 và một phần ở vi và en", () => {
    const viView = renderWithProviders(<ProductCard product={partReadingCard} action={action} />);
    const viArticle = cardArticle("Fixture TSA-bc610cf2");

    expect(within(viArticle).getByText("20 câu · 30 phút · Thang 20 điểm · 2 lượt")).toBeInTheDocument();
    const viParts = within(viArticle).getAllByRole("listitem");
    expect(viParts).toHaveLength(1);
    expect(within(viParts[0]!).getByText("Tư duy Đọc hiểu")).toHaveAttribute("data-exam-content");
    expect(viParts[0]!).toHaveTextContent("20 câu");
    expect(viParts[0]!).toHaveTextContent("30 phút");
    viView.unmount();

    const { container } = renderWithProviders(<ProductCard product={partReadingCard} action={action} />, {
      locale: "en",
      messages: enMessages,
    });
    const enArticle = cardArticle("Fixture TSA-bc610cf2");

    expect(within(enArticle).getByText("20 questions · 30 minutes · Out of 20 points · 2 attempts")).toBeInTheDocument();
    const enParts = within(enArticle).getAllByRole("listitem");
    expect(enParts).toHaveLength(1);
    expect(within(enParts[0]!).getByText("Tư duy Đọc hiểu")).toHaveAttribute("data-exam-content");
    expect(enParts[0]!).toHaveTextContent("20 questions");
    expect(enParts[0]!).toHaveTextContent("30 minutes");
    expectNoVietnameseOutsideExamContent(container);
  });

  it("TSA_SUBJECT_HOA: hiện 13 câu, 20 phút, thang 13 ở vi và en", () => {
    const viView = renderWithProviders(<ProductCard product={subjectHoaCard} action={action} />);
    const viArticle = cardArticle("Fixture TSA-d89d5e5b");

    expect(within(viArticle).getByText("13 câu · 20 phút · Thang 13 điểm · 2 lượt")).toBeInTheDocument();
    const viParts = within(viArticle).getAllByRole("listitem");
    expect(viParts).toHaveLength(1);
    expect(within(viParts[0]!).getByText("Hóa học")).toHaveAttribute("data-exam-content");
    expect(viParts[0]!).toHaveTextContent("13 câu");
    expect(viParts[0]!).toHaveTextContent("20 phút");
    viView.unmount();

    const { container } = renderWithProviders(<ProductCard product={subjectHoaCard} action={action} />, {
      locale: "en",
      messages: enMessages,
    });
    const enArticle = cardArticle("Fixture TSA-d89d5e5b");

    expect(within(enArticle).getByText("13 questions · 20 minutes · Out of 13 points · 2 attempts")).toBeInTheDocument();
    expect(within(enArticle).getByText("Chemistry")).toBeInTheDocument();
    const enParts = within(enArticle).getAllByRole("listitem");
    expect(enParts).toHaveLength(1);
    expect(within(enParts[0]!).getByText("Hóa học")).toHaveAttribute("data-exam-content");
    expect(enParts[0]!).toHaveTextContent("13 questions");
    expect(enParts[0]!).toHaveTextContent("20 minutes");
    expectNoVietnameseOutsideExamContent(container);
  });

  it("thẻ không có maxPoints và parts thì không hiện dòng thang và danh sách phần", () => {
    const legacyView = renderWithProviders(<ProductCard product={FULL_CARD} action={action} />);
    const legacyArticle = cardArticle(FULL_CARD.name);
    expect(within(legacyArticle).getByText("150 câu · 195 phút · 3 lượt")).toBeInTheDocument();
    expect(within(legacyArticle).queryByText(/Thang \d+ điểm|Out of \d+ points/i)).toBeNull();
    expect(within(legacyArticle).queryByRole("list")).toBeNull();
    legacyView.unmount();

    const withoutDetails: ProductCardData = { ...fullEditedCard, maxPoints: undefined, parts: undefined };
    renderWithProviders(<ProductCard product={withoutDetails} action={action} />);
    const plainArticle = cardArticle("Fixture TSA-1a891649");
    expect(within(plainArticle).getByText("99 câu · 145 phút · 2 lượt")).toBeInTheDocument();
    expect(within(plainArticle).queryByText(/Thang \d+ điểm|Out of \d+ points/i)).toBeNull();
    expect(within(plainArticle).queryByRole("list")).toBeNull();
  });
});
