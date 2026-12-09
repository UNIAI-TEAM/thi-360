import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import en from "@/messages/en.json";
import { renderWithProviders } from "@/test/render";
import { ScoringReviewSummary } from "../scoring-review-summary";
import { ScoringSettingsCard } from "../scoring-settings-card";
import type { AutoChecks, ExamScoring, ScoringCell, ScoringSettings } from "../types";

const mockUseExamScoring = vi.fn();

vi.mock("../queries", () => ({
  useExamScoring: (...args: unknown[]) => mockUseExamScoring(...args),
}));

function makeCell(patch: Partial<ScoringCell> = {}): ScoringCell {
  return {
    cellKey: "u1::SINGLE_CHOICE",
    unitId: "u1",
    partId: "p1",
    partName: "Phần 1",
    partOrder: 1,
    subjectCode: "TOAN",
    optionId: null,
    optionCode: null,
    optionName: null,
    questionType: "SINGLE_CHOICE",
    requiredCount: 10,
    onPaperCount: 10,
    unitsPerQuestion: 1,
    omitted: false,
    fromCluster: false,
    blockIds: ["b1"],
    effectiveRule: { mode: "FIXED_POINTS", points: 0.25, unitPoints: null, levels: null, multiAnswer: null, wrongPoints: 0, blankPoints: 0 },
    defaultRule: { mode: "FIXED_POINTS", points: 0.25, unitPoints: null, levels: null, multiAnswer: null, wrongPoints: 0, blankPoints: 0 },
    level: "KIND_DEFAULT",
    ruleTemplateCode: null,
    ruleTemplateName: null,
    inputMode: "PER_QUESTION",
    partTotal: null,
    maxPerQuestion: 0.25,
    cellMax: 2.5,
    status: "OFFICIAL",
    source: null,
    overridden: false,
    needsReview: false,
    fingerprint: null,
    previous: null,
    issues: [],
    ...patch,
  };
}

function makeScoring(cells: ScoringCell[], patch: { blocking?: boolean; checks?: Partial<AutoChecks> } = {}): ExamScoring {
  const needsReviewCount = cells.filter((cell) => !cell.omitted && cell.needsReview).length;
  return {
    examId: "e1",
    revision: 1,
    source: null,
    setupMode: "BY_SUBJECT",
    kindDefaults: [],
    kindDefaultsStatus: "OFFICIAL",
    templates: [],
    units: [
      {
        unitId: "u1",
        unitKind: "SUBJECT",
        name: "Toán",
        subjectCodes: ["TOAN"],
        questionCount: 10,
        actualTotal: 2.5,
        targetScale: 2.5,
        scaleMatch: true,
        hasOverride: false,
        needsReview: needsReviewCount > 0,
        missingRuleCount: 0,
      },
    ],
    cells,
    overrides: [],
    examRule: null,
    settings: { bands: [] },
    checks: {
      scaleMatched: true,
      questionCountMatched: true,
      allTypesHaveRules: true,
      conventionRuleCount: 0,
      undefinedRuleCount: 0,
      needsReviewCount,
      mismatchedUnitIds: [],
      canCompleteStep3: !(patch.blocking ?? false),
      ...patch.checks,
    },
    issues: [],
    examTotal: 2.5,
    examTargetScale: 2.5,
    examComplete: true,
    blocking: patch.blocking ?? false,
    hasOverrides: false,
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
  it("không đếm dòng bỏ qua (omitted) vào số mục cần kiểm tra lại", () => {
    mockUseExamScoring.mockReturnValue({
      isPending: false,
      isError: false,
      data: makeScoring([
        makeCell({ cellKey: "u1::SINGLE_CHOICE" }),
        makeCell({ cellKey: "u1::ESSAY", questionType: "ESSAY", omitted: true, needsReview: true, issues: [] }),
      ]),
    });

    renderWithProviders(<ScoringReviewSummary examId="e1" />);
    expect(screen.getByText("Khớp thang điểm")).toBeInTheDocument();
    expect(screen.queryByText(/cần kiểm tra lại/i)).toBeNull();
  });

  it("hiện trạng thái chặn và số mục cần kiểm tra lại khi ô đang chấm có SCORING_NEEDS_REVIEW", () => {
    mockUseExamScoring.mockReturnValue({
      isPending: false,
      isError: false,
      data: makeScoring(
        [
          makeCell({
            cellKey: "u1::SINGLE_CHOICE",
            needsReview: true,
            issues: [{ code: "SCORING_NEEDS_REVIEW", cellKey: "u1::SINGLE_CHOICE", field: null, blocking: true, args: [] }],
          }),
        ],
        { blocking: true },
      ),
    });

    renderWithProviders(<ScoringReviewSummary examId="e1" />);
    expect(screen.getByText("Chưa đủ điều kiện công bố")).toBeInTheDocument();
    expect(screen.getByText("1 mục cần kiểm tra lại")).toBeInTheDocument();
  });
});
