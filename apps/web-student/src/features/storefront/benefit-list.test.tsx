import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import enMessages from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { BenefitList } from "./benefit-list";

describe("BenefitList (UNI-3067, UNI-3121)", () => {
  it("hiện đúng hai quyền lợi AI và ghi chú, không còn mức xem hay ôn luyện bổ sung", () => {
    renderWithProviders(
      <BenefitList
        benefits={{ aiExplanation: true, strengthWeakness: false, note: "Ghi chú quyền lợi" }}
      />,
    );

    const items = within(screen.getByRole("list")).getAllByRole("listitem");
    expect(items.map((item) => item.textContent)).toEqual([
      "Giải thích bằng AI: Có",
      "Đánh giá điểm mạnh, điểm yếu: Không",
    ]);
    expect(screen.getByText("Ghi chú quyền lợi")).toHaveAttribute("data-exam-content");
    expect(screen.queryByText(/Mức xem kết quả|Ôn luyện bổ sung/)).toBeNull();
  });

  it("hiện hai dòng quyền lợi ở tiếng Anh và không hiện mức xem hay ôn luyện bổ sung", () => {
    renderWithProviders(
      <BenefitList benefits={{ aiExplanation: false, strengthWeakness: true }} />,
      { locale: "en", messages: enMessages },
    );

    const items = within(screen.getByRole("list")).getAllByRole("listitem");
    expect(items.map((item) => item.textContent)).toEqual([
      "AI explanations: No",
      "Strengths and weaknesses report: Yes",
    ]);
    expect(screen.queryByText(/Result detail|Extra practice/)).toBeNull();
  });
});
