import { screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { renderWithProviders } from "@/test/render";
import { FinishPartDialog } from "./finish-part-dialog";

describe("FinishPartDialog", () => {
  it("hides the unanswered count when missingCount is 0 and only partial answers remain", () => {
    renderWithProviders(
      <FinishPartDialog
        open
        onOpenChange={vi.fn()}
        partName="Phần 1"
        missingCount={0}
        partialCount={2}
        totalCount={9}
        status="idle"
        onConfirm={vi.fn()}
        onReconcile={vi.fn()}
      />,
    );

    expect(screen.queryByText(/Còn 0\/9 câu chưa trả lời/)).not.toBeInTheDocument();
    expect(screen.queryByText(/chưa trả lời/)).not.toBeInTheDocument();
    expect(screen.getByText("Có 2 câu đang làm dở")).toBeInTheDocument();
  });

  it("shows both unanswered and partial counts when both are positive", () => {
    renderWithProviders(
      <FinishPartDialog
        open
        onOpenChange={vi.fn()}
        partName="Phần 1"
        missingCount={3}
        partialCount={2}
        totalCount={9}
        status="idle"
        onConfirm={vi.fn()}
        onReconcile={vi.fn()}
      />,
    );

    expect(screen.getByText("Còn 3/9 câu chưa trả lời")).toBeInTheDocument();
    expect(screen.getByText("Có 2 câu đang làm dở")).toBeInTheDocument();
  });

  it("shows the all-answered summary when neither missing nor partial answers remain", () => {
    renderWithProviders(
      <FinishPartDialog
        open
        onOpenChange={vi.fn()}
        partName="Phần 1"
        missingCount={0}
        partialCount={0}
        totalCount={9}
        status="idle"
        onConfirm={vi.fn()}
        onReconcile={vi.fn()}
      />,
    );

    expect(screen.getByText("Đã trả lời đủ 9/9 câu")).toBeInTheDocument();
    expect(screen.queryByText(/chưa trả lời/)).not.toBeInTheDocument();
    expect(screen.queryByText(/đang làm dở/)).not.toBeInTheDocument();
  });
});
