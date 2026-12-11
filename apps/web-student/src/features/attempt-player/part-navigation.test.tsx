import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithProviders } from "@/test/render";
import type { AttemptPartStateView } from "./mappers";
import { PartNavigation } from "./part-navigation";

const SAMPLE_PARTS: AttemptPartStateView[] = [
  { ord: 1, partId: "p-1", partName: "Phần 1 · Toán học", state: "CLOSED" },
  { ord: 2, partId: "p-2", partName: "Phần 2 · Ngữ văn", state: "OPEN" },
  { ord: 3, partId: "p-3", partName: "Phần 3 · Khoa học", state: "AWAITING_CHOICE" },
  { ord: 4, partId: "p-4", partName: "Phần 4 · Tổng hợp", state: "PENDING" },
];

describe("PartNavigation (SEQUENTIAL stepper)", () => {
  it("render stepper không bấm nhảy (không có tablist/tab), đánh dấu bước hiện tại và ưu tiên tên đã chọn", () => {
    renderWithProviders(
      <PartNavigation
        parts={SAMPLE_PARTS}
        currentPartOrd={2}
        choiceMap={{ 3: { name: "Khoa học · Vật lý + Hóa" } }}
      />,
    );

    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.queryAllByRole("tab")).toHaveLength(0);
    expect(screen.getByRole("navigation", { name: "Các phần của bài thi" })).toBeInTheDocument();

    const currentStep = screen.getByRole("listitem", { current: "step" });
    expect(currentStep).toHaveTextContent("Phần 2 · Ngữ văn");
    expect(currentStep).toHaveTextContent("Đang làm");

    const choiceLabel = screen.getByText("Khoa học · Vật lý + Hóa");
    expect(choiceLabel).toHaveAttribute("data-exam-content", "");
    expect(screen.getByText("Đã hoàn thành")).toBeInTheDocument();
    expect(screen.getByText("Đang chọn phần")).toBeInTheDocument();
    expect(screen.getByText("Đã khóa")).toBeInTheDocument();
  });
});
