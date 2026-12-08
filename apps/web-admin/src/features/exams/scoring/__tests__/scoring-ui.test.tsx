import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ScoringReviewSummary } from "../scoring-review-summary";
import { ScoringSettingsCard } from "../scoring-settings-card";
import type { ExamScoring, ScoringRow, ScoringSettings } from "../types";

const mockUseExamScoring = vi.fn();

vi.mock("../queries", () => ({
  useExamScoring: (...args: unknown[]) => mockUseExamScoring(...args),
}));

function makeRow(patch: Partial<ScoringRow> = {}): ScoringRow {
  return {
    blockId: "b1",
    blockName: "Nhóm 1",
    partId: "p1",
    partName: "Phần 1",
    partOrder: 1,
    sectionId: "s1",
    subjectCode: "TOAN",
    optionId: null,
    optionCode: null,
    optionName: null,
    pool: false,
    questionType: "SINGLE_CHOICE",
    childAnswerType: null,
    questionCount: 10,
    scoredCount: 10,
    unitsPerQuestion: 1,
    omitted: false,
    rule: { mode: "WHOLE_ITEM", points: 0.25, unitPoints: null, levels: null, multiAnswer: null, wrongPoints: 0, blankPoints: 0, children: null },
    groupTotal: null,
    effectiveRule: { mode: "WHOLE_ITEM", points: 0.25, unitPoints: null, levels: null, multiAnswer: null, wrongPoints: 0, blankPoints: 0, children: null },
    level: "ROW",
    maxPerQuestion: 0.25,
    rowMax: 2.5,
    basis: "DOCUMENTED",
    customized: false,
    needsReview: false,
    fingerprint: null,
    previous: null,
    defaultMaxPerQuestion: 0.25,
    hasDefault: true,
    issues: [],
    ...patch,
  };
}

function makeScoring(rows: ScoringRow[], blocking = false): ExamScoring {
  return {
    examId: "e1",
    revision: 1,
    source: null,
    examRule: null,
    scopeRules: [],
    rows,
    settings: { bands: [] },
    issues: [],
    totals: { sections: {}, options: {}, parts: { p1: 2.5 }, exam: 2.5, examComplete: true },
    blocking,
    templateDefaults: true,
  };
}

describe("ScoringSettingsCard (UNI-3077)", () => {
  it("chỉ giữ thiết lập band, không còn ô số chữ số lẻ / cách làm tròn / cơ sở band", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const settings: ScoringSettings = { bands: [] };
    renderWithProviders(<ScoringSettingsCard settings={settings} disabled={false} issues={[]} onChange={onChange} />);

    expect(screen.getByRole("heading", { name: "Band theo điểm" })).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
    expect(screen.getByText("Bài không dùng band.")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Thêm band" }));
    expect(onChange).toHaveBeenCalledWith({ bands: [{ from: null, to: null, label: "" }] });
  });

  it("bản tiếng Anh không còn khóa làm tròn", () => {
    renderWithProviders(<ScoringSettingsCard settings={{ bands: [] }} disabled={false} issues={[]} onChange={() => {}} />, {
      locale: "en",
      messages: en,
    });
    expect(screen.getByRole("heading", { name: "Score bands" })).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).toBeNull();
  });
});

describe("ScoringReviewSummary (UNI-3077)", () => {
  it("không đếm dòng bỏ qua (omitted) vào số dòng cần kiểm tra lại", () => {
    mockUseExamScoring.mockReturnValue({
      isPending: false,
      isError: false,
      data: makeScoring([
        makeRow({ blockId: "b1" }),
        makeRow({ blockId: "b2", omitted: true, needsReview: true, issues: [] }),
      ]),
    });

    renderWithProviders(<ScoringReviewSummary examId="e1" />);
    expect(screen.getByText("Đủ quy tắc")).toBeInTheDocument();
    expect(screen.queryByText(/cần kiểm tra lại/i)).toBeNull();
  });

  it("hiện số dòng chặn và số dòng cần kiểm tra lại khi dòng đang chấm có SCORING_NEEDS_REVIEW", () => {
    mockUseExamScoring.mockReturnValue({
      isPending: false,
      isError: false,
      data: makeScoring(
        [
          makeRow({
            blockId: "b1",
            needsReview: true,
            issues: [{ code: "SCORING_NEEDS_REVIEW", blockId: "b1", field: null, blocking: true, args: [] }],
          }),
        ],
        true,
      ),
    });

    renderWithProviders(<ScoringReviewSummary examId="e1" />);
    expect(screen.getByText("1 dòng chặn công bố")).toBeInTheDocument();
    expect(screen.getByText("1 dòng cần kiểm tra lại")).toBeInTheDocument();
  });
});
