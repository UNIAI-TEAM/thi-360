import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type * as ContentApi from "@/features/content/api";
import en from "@/messages/en.json";
import { getContentReferenceFixture as getContentReference } from "@/test/fixtures/content-reference";
import { renderWithProviders } from "@/test/render";
import type { ExamDetail } from "../../types";
import { emptyRule } from "../model";
import { ScoringEditor } from "../scoring-editor";
import type { ExamScoring, ScoringRule } from "../types";

vi.mock("@/features/content/api", async (importOriginal) => ({
  ...(await importOriginal<typeof ContentApi>()),
  getContentReference,
  defaultContentApiDeps: { getContentReference },
}));

vi.mock("next/navigation", () => ({
  usePathname: () => "/exams/e-thptqg-toan/scoring",
  useSearchParams: () => new URLSearchParams(),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}));

function rule(patch: Partial<ScoringRule>): ScoringRule {
  return { ...emptyRule(), ...patch };
}

const FIXED_025 = rule({ mode: "FIXED_POINTS", points: 0.25, wrongPoints: 0, blankPoints: 0 });
const FIXED_050 = rule({ mode: "FIXED_POINTS", points: 0.5, wrongPoints: 0, blankPoints: 0 });
const TF_BGD = rule({ mode: "COUNT_TABLE", levels: [0, 0.1, 0.25, 0.5, 1], blankPoints: 0 });

const MOCK_EXAM = {
  id: "e-thptqg-toan",
  code: "THPTQG-TOAN-01",
  name: "THPTQG Math 2025",
  status: "DRAFT",
  revision: 3,
} as unknown as ExamDetail;

function thptqgMathScoring(): ExamScoring {
  return {
    examId: "e-thptqg-toan",
    revision: 3,
    setupMode: "BY_SUBJECT",
    source: {
      kindCode: "THPTQG",
      kindName: "THPTQG",
      templateCode: "THPTQG_MATH_2025",
      templateLabel: "THPTQG Math 2025",
      scope: "SUBJECT",
      partCode: null,
      subjectCode: "TOAN",
      structureYear: 2025,
      migrated: false,
    },
    kindDefaultsStatus: "OFFICIAL",
    kindDefaults: [
      {
        questionType: "SINGLE_CHOICE",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        status: "OFFICIAL",
        source: "MOET 2025",
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
      {
        questionType: "TRUE_FALSE",
        rule: TF_BGD,
        ruleTemplateCode: "TF_STAIRCASE_BGD_2025",
        ruleTemplateName: "True/False staircase MOET 2025",
        status: "OFFICIAL",
        source: "MOET 2025",
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
      {
        questionType: "SHORT_ANSWER",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        status: "OFFICIAL",
        source: "MOET 2025",
        usedByUnitCount: 1,
        overriddenUnitCount: 1,
        revision: 1,
      },
    ],
    templates: [
      {
        code: "TF_STAIRCASE_BGD_2025",
        name: "Đúng/Sai bậc thang BGD 2025",
        nameEn: "True/False staircase MOET 2025",
        questionType: "TRUE_FALSE",
        rule: TF_BGD,
        status: "OFFICIAL",
        source: "MOET 2025",
        usedByKinds: ["SPT", "THPTQG"],
        revision: 1,
      },
    ],
    units: [
      {
        unitId: "TOAN",
        unitKind: "SUBJECT",
        name: "Mathematics",
        subjectCodes: ["TOAN"],
        questionCount: 22,
        actualTotal: 10,
        targetScale: 10,
        scaleMatch: true,
        hasOverride: true,
        needsReview: false,
        missingRuleCount: 0,
      },
    ],
    cells: [
      {
        cellKey: "p1|TOAN|SINGLE_CHOICE",
        unitId: "TOAN",
        partId: "p1",
        partName: "Part I",
        partOrder: 1,
        subjectCode: "TOAN",
        optionId: null,
        optionCode: null,
        optionName: null,
        blockIds: ["b1"],
        questionType: "SINGLE_CHOICE",
        requiredCount: 12,
        onPaperCount: 12,
        unitsPerQuestion: 1,
        omitted: false,
        fromCluster: false,
        effectiveRule: FIXED_025,
        defaultRule: FIXED_025,
        level: "KIND_DEFAULT",
        ruleTemplateCode: null,
        ruleTemplateName: null,
        inputMode: "PER_QUESTION",
        partTotal: null,
        maxPerQuestion: 0.25,
        cellMax: 3,
        status: "OFFICIAL",
        source: "MOET 2025",
        overridden: false,
        needsReview: false,
        fingerprint: null,
        previous: null,
        issues: [],
      },
      {
        cellKey: "p2|TOAN|TRUE_FALSE",
        unitId: "TOAN",
        partId: "p2",
        partName: "Part II",
        partOrder: 2,
        subjectCode: "TOAN",
        optionId: null,
        optionCode: null,
        optionName: null,
        blockIds: ["b2"],
        questionType: "TRUE_FALSE",
        requiredCount: 4,
        onPaperCount: 4,
        unitsPerQuestion: 4,
        omitted: false,
        fromCluster: false,
        effectiveRule: TF_BGD,
        defaultRule: TF_BGD,
        level: "KIND_DEFAULT",
        ruleTemplateCode: "TF_STAIRCASE_BGD_2025",
        ruleTemplateName: "True/False staircase MOET 2025",
        inputMode: "PER_QUESTION",
        partTotal: null,
        maxPerQuestion: 1,
        cellMax: 4,
        status: "OFFICIAL",
        source: "MOET 2025",
        overridden: false,
        needsReview: false,
        fingerprint: null,
        previous: null,
        issues: [],
      },
      {
        cellKey: "p3|TOAN|SHORT_ANSWER",
        unitId: "TOAN",
        partId: "p3",
        partName: "Part III",
        partOrder: 3,
        subjectCode: "TOAN",
        optionId: null,
        optionCode: null,
        optionName: null,
        blockIds: ["b3"],
        questionType: "SHORT_ANSWER",
        requiredCount: 6,
        onPaperCount: 6,
        unitsPerQuestion: 1,
        omitted: false,
        fromCluster: false,
        effectiveRule: FIXED_050,
        defaultRule: FIXED_025,
        level: "PART_OVERRIDE",
        ruleTemplateCode: null,
        ruleTemplateName: null,
        inputMode: "PER_QUESTION",
        partTotal: null,
        maxPerQuestion: 0.5,
        cellMax: 3,
        status: "OFFICIAL",
        source: "THPTQG_MATH_2025",
        overridden: true,
        needsReview: false,
        fingerprint: null,
        previous: null,
        issues: [],
      },
    ],
    overrides: [
      {
        scope: "PART",
        partId: "p3",
        subjectCode: "TOAN",
        questionType: "SHORT_ANSWER",
        rule: FIXED_050,
        ruleTemplateCode: null,
        inputMode: "PER_QUESTION",
        partTotal: null,
        status: "OFFICIAL",
        source: "THPTQG_MATH_2025",
      },
    ],
    examRule: null,
    settings: { bands: [] },
    checks: {
      scaleMatched: true,
      questionCountMatched: true,
      allTypesHaveRules: true,
      conventionRuleCount: 0,
      undefinedRuleCount: 0,
      needsReviewCount: 0,
      mismatchedUnitIds: [],
      canCompleteStep3: true,
    },
    issues: [],
    examTotal: 10,
    examTargetScale: 10,
    examComplete: true,
    blocking: false,
    hasOverrides: true,
  };
}

function multiAnswerScoring(): ExamScoring {
  const base = thptqgMathScoring();
  const hscaMulti = rule({
    mode: "MULTI_ANSWER",
    points: 0.25,
    multiAnswer: {
      tables: {
        2: [0.125, 0.25],
        3: [0.125, 0, 0.25],
        4: [0.125, 0, 0, 0.25],
      },
      wrongPolicy: "ZERO_QUESTION",
      wrongPenalty: null,
      nonNegative: true,
    },
    blankPoints: 0,
  });
  return {
    ...base,
    source: { ...base.source!, kindCode: "HSCA", kindName: "H-SCA" },
    kindDefaults: [
      {
        questionType: "MULTIPLE_CHOICE",
        rule: hscaMulti,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        status: "OFFICIAL",
        source: "H-SCA",
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
    ],
    units: [{ ...base.units[0]!, questionCount: 5, actualTotal: 1.25, targetScale: 1.25, hasOverride: false }],
    cells: [
      {
        ...base.cells[0]!,
        cellKey: "p1|TOAN|MULTIPLE_CHOICE",
        questionType: "MULTIPLE_CHOICE",
        requiredCount: 5,
        onPaperCount: 5,
        effectiveRule: hscaMulti,
        defaultRule: hscaMulti,
        maxPerQuestion: 0.25,
        cellMax: 1.25,
      },
    ],
    overrides: [],
    hasOverrides: false,
  };
}

describe("ScoringEditor 3-column UI (UNI-1744 v2)", () => {
  it("hiển thị đủ 3 cột cho ví dụ THPTQG Toán (3 + 4 + 3 = 10), khôi phục Phần III làm lệch 8,5/10 và khóa Hoàn tất bước 3", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    expect(screen.getByTestId("scoring-left-column")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-kind-defaults")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-unit-table-card")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-right-column")).toBeInTheDocument();

    expect(screen.getByTestId("scoring-unit-total")).toHaveTextContent("10 / 10");
    expect(screen.getByTestId("scoring-complete-step3-btn")).toBeEnabled();

    // Khôi phục dòng Phần III (Trả lời ngắn 0,5 -> mặc định 0,25) -> tổng 8,5 / 10 -> khóa nút Hoàn tất bước 3
    await user.click(screen.getByTestId("restore-cell-SHORT_ANSWER"));
    expect(screen.getByTestId("scoring-unit-total")).toHaveTextContent("8,5 / 10");
    expect(screen.getByTestId("scoring-complete-step3-btn")).toBeDisabled();
  });

  it("Ngăn sửa quy tắc nhiều đáp án: nút Chia đều theo tỷ lệ + xem thử A, C dưới 3 chính sách xử lý sai", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={multiAnswerScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    await user.click(screen.getByTestId("edit-cell-MULTIPLE_CHOICE"));
    const drawer = screen.getByTestId("scoring-rule-drawer");
    expect(within(drawer).getByTestId("scoring-multi-answer-editor")).toBeInTheDocument();

    // Mặc định ô xem thử là "A, C" (1 đúng, 1 sai) với ZERO_QUESTION -> 0 điểm
    expect(within(drawer).getByTestId("scoring-preview-earned")).toHaveTextContent("0 điểm");

    // Đổi chính sách sang "Không trừ điểm" -> "A, C" được 0,125 điểm
    await user.click(within(drawer).getByRole("radio", { name: /Không trừ điểm/i }));
    expect(within(drawer).getByTestId("scoring-preview-earned")).toHaveTextContent("0,125 điểm");

    // Bấm Chia đều theo tỷ lệ không lỗi và giữ nguyên 0,125 cho 1/2
    await user.click(within(drawer).getByTestId("scoring-multi-proportional"));
    expect(within(drawer).getByTestId("scoring-preview-earned")).toHaveTextContent("0,125 điểm");

    // Kiểm tra a11y tablist/tab (role="tab", aria-selected) và aria-pressed của nút phương án
    const tab2 = within(drawer).getByRole("tab", { name: /2/ });
    const tab3 = within(drawer).getByRole("tab", { name: /3/ });
    expect(tab2).toHaveAttribute("aria-selected", "true");
    expect(tab3).toHaveAttribute("aria-selected", "false");
    await user.click(tab3);
    expect(tab3).toHaveAttribute("aria-selected", "true");
    expect(within(drawer).getByRole("button", { name: "A" })).toHaveAttribute("aria-pressed", "true");
    expect(within(drawer).getByRole("button", { name: "B" })).toHaveAttribute("aria-pressed", "false");
  });

  it("bản tiếng Anh không còn rò chữ Việt có dấu ở giao diện chính", () => {
    const { container } = renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
      { locale: "en", messages: en },
    );
    const VIETNAMESE = /[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ]/i;
    expect(container.textContent ?? "").not.toMatch(VIETNAMESE);
  });

  it("ô PART_TOTAL Văn THPTQG hiển thị điểm từng khối thực tế (0,8 / 2 / 4), không ghi 1,43", async () => {
    const user = userEvent.setup();
    const base = thptqgMathScoring();
    const manual1 = rule({ mode: "MANUAL", points: 1 });
    const manual4 = rule({ mode: "MANUAL", points: 4 });
    const blockPoints = [
      { blockId: "b1", blockName: "Đọc hiểu", questionCount: 5, pointsPerQuestion: 0.8 },
      { blockId: "b2", blockName: "Đoạn văn", questionCount: 1, pointsPerQuestion: 2 },
      { blockId: "b3", blockName: "Bài văn", questionCount: 1, pointsPerQuestion: 4 },
    ];
    const litScoring: ExamScoring = {
      ...base,
      kindDefaults: [
        {
          questionType: "ESSAY",
          rule: manual1,
          ruleTemplateCode: null,
          ruleTemplateName: null,
          status: "OFFICIAL",
          source: "Bộ GD&ĐT 2025",
          usedByUnitCount: 1,
          overriddenUnitCount: 1,
          revision: 1,
        },
      ],
      units: [
        {
          ...base.units[0]!,
          unitId: "VAN",
          name: "Ngữ văn",
          subjectCodes: ["VAN"],
          questionCount: 7,
          actualTotal: 10,
          targetScale: 10,
        },
      ],
      cells: [
        {
          ...base.cells[0]!,
          cellKey: "p1|VAN|ESSAY",
          unitId: "VAN",
          partId: "p1",
          partName: "Ngữ văn",
          subjectCode: "VAN",
          questionType: "ESSAY",
          requiredCount: 7,
          onPaperCount: 7,
          blockIds: ["b1", "b2", "b3"],
          effectiveRule: manual4,
          defaultRule: manual1,
          level: "PART_OVERRIDE",
          inputMode: "PART_TOTAL",
          partTotal: 10,
          maxPerQuestion: 4,
          cellMax: 10,
          overridden: true,
          blockPoints,
        },
      ],
      overrides: [
        {
          scope: "PART",
          partId: "p1",
          subjectCode: "VAN",
          questionType: "ESSAY",
          rule: rule({ mode: "MANUAL", points: null }),
          ruleTemplateCode: null,
          inputMode: "PART_TOTAL",
          partTotal: 10,
          status: "OFFICIAL",
          source: "THPTQG_LITERATURE_2025",
        },
      ],
    };

    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={litScoring} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    const essayRow = screen.getByTestId("scoring-cell-ESSAY");
    expect(essayRow).toHaveTextContent("5 × 0,8 · 1 × 2 · 1 × 4");
    expect(essayRow).not.toHaveTextContent("1,43");

    // Chuyển sang chế độ nhập Tổng điểm phần -> hiển thị 0,8 / 2 / 4 thay vì ≈ 1,43
    await user.click(within(screen.getByTestId("scoring-input-mode-toggle")).getByRole("button", { name: /Tổng điểm phần/i }));
    expect(essayRow).toHaveTextContent("0,8 / 2 / 4");
    expect(essayRow).not.toHaveTextContent("1,43");

    // Mở ngăn sửa quy tắc -> hiển thị ghi chú giữ nguyên điểm từng câu, không cảnh báo chia không hết 1,43
    await user.click(screen.getByTestId("edit-cell-ESSAY"));
    const drawer = screen.getByTestId("scoring-rule-drawer");
    expect(drawer).toHaveTextContent("5 × 0,8 · 1 × 2 · 1 × 4");
    expect(drawer).not.toHaveTextContent("1,43");
  });

  it("hiển thị lỗi chặn SCORING_POOL_TYPE_POINTS_MISMATCH và khóa Hoàn tất bước 3 khi kho trộn dạng lệch điểm/câu", () => {
    const base = thptqgMathScoring();
    const mismatchIssue = {
      code: "SCORING_POOL_TYPE_POINTS_MISMATCH",
      cellKey: "p3||SINGLE_CHOICE",
      field: "points",
      blocking: true,
      args: [],
    };
    const blockedScoring: ExamScoring = {
      ...base,
      setupMode: "BY_PART",
      units: [
        {
          ...base.units[0]!,
          unitId: "p3",
          unitKind: "PART",
          name: "Khoa học hoặc Tiếng Anh",
          subjectCodes: ["LY", "HOA", "SINH", "SU", "DIA", "ANH"],
          questionCount: 50,
          actualTotal: 50,
          targetScale: 50,
          scaleMatch: true,
        },
      ],
      cells: [
        {
          ...base.cells[0]!,
          cellKey: "p3||SINGLE_CHOICE",
          unitId: "p3",
          partId: "p3",
          partName: "Khoa học hoặc Tiếng Anh",
          subjectCode: null,
          questionType: "SINGLE_CHOICE",
          requiredCount: 48,
          onPaperCount: 172,
          effectiveRule: rule({ mode: "FIXED_POINTS", points: 0.9583333333 }),
          maxPerQuestion: 0.9583333333,
          cellMax: 46,
          issues: [mismatchIssue],
        },
        {
          ...base.cells[2]!,
          cellKey: "p3||SHORT_ANSWER",
          unitId: "p3",
          partId: "p3",
          partName: "Khoa học hoặc Tiếng Anh",
          subjectCode: null,
          questionType: "SHORT_ANSWER",
          requiredCount: 2,
          onPaperCount: 3,
          effectiveRule: rule({ mode: "FIXED_POINTS", points: 2 }),
          maxPerQuestion: 2,
          cellMax: 4,
          issues: [{ ...mismatchIssue, cellKey: "p3||SHORT_ANSWER" }],
        },
      ],
      overrides: [],
      checks: {
        ...base.checks,
        scaleMatched: true,
        allTypesHaveRules: true,
        canCompleteStep3: false,
      },
      blocking: true,
    };

    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={blockedScoring} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    expect(screen.getByTestId("scoring-complete-step3-btn")).toBeDisabled();
    expect(screen.getByTestId("scoring-cell-SINGLE_CHOICE")).toHaveTextContent(
      /Kho môn tự chọn trộn dạng câu có cơ cấu khác nhau giữa các môn phải dùng cùng mức điểm mỗi câu giữa các dạng/,
    );
    expect(screen.getByTestId("scoring-cell-SHORT_ANSWER")).toHaveTextContent(
      /Kho môn tự chọn trộn dạng câu có cơ cấu khác nhau giữa các môn phải dùng cùng mức điểm mỗi câu giữa các dạng/,
    );
  });

  it("uniworkos 1744: môn học hiện tên trong danh mục, không hiện mã (đơn vị theo môn, danh sách môn của phần, dòng bảng điểm)", async () => {
    const base = thptqgMathScoring();
    const bySubject: ExamScoring = {
      ...base,
      units: [{ ...base.units[0]!, unitId: "MATH", name: "MATH", subjectCodes: ["MATH"] }],
      cells: base.cells.map((cell) => ({ ...cell, unitId: "MATH", subjectCode: "MATH" })),
    };
    const first = renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={bySubject} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );
    expect(await within(screen.getByTestId("scoring-left-column")).findByText("Toán")).toBeInTheDocument();
    expect(within(screen.getByTestId("scoring-left-column")).queryByText("MATH")).not.toBeInTheDocument();
    first.unmount();

    const byPart: ExamScoring = {
      ...base,
      setupMode: "BY_PART",
      units: [
        {
          ...base.units[0]!,
          unitId: "p1",
          unitKind: "PART",
          name: "Trắc nghiệm bắt buộc",
          subjectCodes: ["PHYSICS", "CHEMISTRY"],
          questionCount: 12,
          actualTotal: 3,
          targetScale: 3,
        },
      ],
      cells: [{ ...base.cells[0]!, unitId: "p1", subjectCode: "PHYSICS", partName: "Trắc nghiệm bắt buộc" }],
    };
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={byPart} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );
    expect(await screen.findByText("Vật lí · Hóa học")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-cell-SINGLE_CHOICE")).toHaveTextContent("Vật lí");
    expect(screen.getByTestId("scoring-cell-SINGLE_CHOICE")).not.toHaveTextContent("PHYSICS");
  });

  it("uniworkos 1744: bậc thang theo số ý đúng cho chọn số ý khi cấu trúc chưa quyết định, khóa khi ô đã biết số ý", async () => {
    const user = userEvent.setup();
    const base = thptqgMathScoring();
    const cloze = rule({ mode: "COUNT_TABLE", levels: [0, null, 0], blankPoints: 0 });
    const scoring: ExamScoring = {
      ...base,
      kindDefaults: [
        ...base.kindDefaults,
        {
          questionType: "CLOZE",
          rule: cloze,
          ruleTemplateCode: null,
          ruleTemplateName: null,
          status: "UNDEFINED",
          source: null,
          usedByUnitCount: 1,
          overriddenUnitCount: 0,
          revision: 1,
        },
      ],
      cells: [
        ...base.cells,
        {
          ...base.cells[0]!,
          cellKey: "p4|TOAN|CLOZE",
          partId: "p4",
          partName: "Part IV",
          partOrder: 4,
          blockIds: ["b4"],
          questionType: "CLOZE",
          requiredCount: 2,
          onPaperCount: 2,
          unitsPerQuestion: null,
          effectiveRule: cloze,
          defaultRule: cloze,
          maxPerQuestion: null,
          cellMax: null,
          status: "UNDEFINED",
          overridden: false,
        },
      ],
    };
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={scoring} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    await user.click(screen.getByTestId("edit-default-CLOZE"));
    const drawer = screen.getByTestId("scoring-rule-drawer");
    const unitsSelect = within(drawer).getByRole("combobox", { name: "Số ý mỗi câu" });
    expect(unitsSelect).toHaveTextContent("2 ý");
    expect(within(drawer).getByRole("button", { name: "2/2" })).toBeInTheDocument();

    await user.click(unitsSelect);
    await user.click(screen.getByRole("option", { name: "4 ý" }));
    expect(within(drawer).getByLabelText("Đúng 4 ý")).toBeInTheDocument();
    expect(within(drawer).getByLabelText("Đúng 0 ý")).toHaveValue("0");
    expect(within(drawer).getByLabelText("Đúng 2 ý")).toHaveValue("0");
    expect(within(drawer).getByRole("button", { name: "4/4" })).toBeInTheDocument();

    await user.click(unitsSelect);
    await user.click(screen.getByRole("option", { name: "1 ý" }));
    expect(within(drawer).queryByLabelText("Đúng 2 ý")).not.toBeInTheDocument();
    expect(within(drawer).getByRole("button", { name: "1/1" })).toBeInTheDocument();
    await user.click(within(drawer).getByRole("button", { name: "Hủy" }));

    // Ô Đúng/Sai của đề có 4 ý theo cấu trúc: số ý cố định.
    await user.click(screen.getByTestId("edit-cell-TRUE_FALSE"));
    const cellDrawer = screen.getByTestId("scoring-rule-drawer");
    const fixedSelect = within(cellDrawer).getByRole("combobox", { name: "Số ý mỗi câu" });
    expect(fixedSelect).toBeDisabled();
    expect(fixedSelect).toHaveTextContent("4 ý");
  });

  it("chỉ hiển thị quy tắc mặc định cho các dạng câu có trong cấu trúc (ẩn dạng không có hoặc đã bỏ qua) và không có lựa chọn IRT", async () => {
    const user = userEvent.setup();
    const base = thptqgMathScoring();
    const scoring: ExamScoring = {
      ...base,
      kindDefaultsStatus: "UNDEFINED",
      kindDefaults: [
        ...base.kindDefaults,
        {
          questionType: "MATCHING",
          rule: rule({ mode: "PER_UNIT", unitPoints: 0.25, blankPoints: 0 }),
          ruleTemplateCode: null,
          ruleTemplateName: null,
          status: "UNDEFINED",
          source: null,
          usedByUnitCount: 0,
          overriddenUnitCount: 0,
          revision: 1,
        },
        {
          questionType: "ESSAY",
          rule: rule({ mode: "MANUAL", points: 1 }),
          ruleTemplateCode: null,
          ruleTemplateName: null,
          status: "OFFICIAL",
          source: "MOET 2025",
          usedByUnitCount: 0,
          overriddenUnitCount: 0,
          revision: 1,
        },
      ],
      cells: [
        ...base.cells,
        {
          ...base.cells[0]!,
          cellKey: "p4|TOAN|ESSAY",
          partId: "p4",
          partName: "Part IV",
          partOrder: 4,
          blockIds: ["b4"],
          questionType: "ESSAY",
          omitted: true,
        },
      ],
    };

    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={scoring} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    const defaultsCard = screen.getByTestId("scoring-kind-defaults");
    expect(within(defaultsCard).getByTestId("edit-default-SINGLE_CHOICE")).toBeInTheDocument();
    expect(within(defaultsCard).getByTestId("edit-default-TRUE_FALSE")).toBeInTheDocument();
    expect(within(defaultsCard).getByTestId("edit-default-SHORT_ANSWER")).toBeInTheDocument();
    expect(within(defaultsCard).queryByTestId("edit-default-MATCHING")).toBeNull();
    expect(within(defaultsCard).queryByTestId("edit-default-ESSAY")).toBeNull();
    expect(within(defaultsCard).getByText("Chính thức")).toBeInTheDocument();

    // Mở ngăn sửa quy tắc câu chọn một đáp án: không còn phương thức IRT.
    await user.click(screen.getByTestId("edit-cell-SINGLE_CHOICE"));
    const drawer = screen.getByTestId("scoring-rule-drawer");
    expect(within(drawer).queryByText(/IRT/i)).toBeNull();
    const modeSelect = within(drawer).getByRole("combobox", { name: "Phương thức chấm" });
    expect(modeSelect).toHaveTextContent("Điểm cố định mỗi câu");
    await user.click(modeSelect);
    expect(screen.getByRole("option", { name: "Điểm cố định mỗi câu" })).toBeInTheDocument();
    expect(screen.queryByRole("option", { name: /IRT/i })).toBeNull();
  });
});
