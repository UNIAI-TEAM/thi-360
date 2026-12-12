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
    kindDefaults: [
      {
        questionType: "SINGLE_CHOICE",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
      {
        questionType: "TRUE_FALSE",
        rule: TF_BGD,
        ruleTemplateCode: "TF_STAIRCASE_BGD_2025",
        ruleTemplateName: "True/False staircase MOET 2025",
        usedByUnitCount: 1,
        overriddenUnitCount: 0,
        revision: 1,
      },
      {
        questionType: "SHORT_ANSWER",
        rule: FIXED_025,
        ruleTemplateCode: null,
        ruleTemplateName: null,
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
      },
    ],
    examRule: null,
    settings: { bands: [] },
    checks: {
      scaleMatched: true,
      questionCountMatched: true,
      allTypesHaveRules: true,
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
  it("hiển thị đủ 3 cột cho ví dụ THPTQG Toán (3 + 4 + 3 = 10), nút chính nằm trên thanh bước, khôi phục Phần III làm lệch 8,5/10 thì khóa nút và hiện Hoàn tác", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    expect(screen.getByTestId("scoring-left-column")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-kind-defaults")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-unit-table-card")).toBeInTheDocument();
    expect(screen.getByTestId("scoring-right-column")).toBeInTheDocument();
    // Hồi quy R1: ghi chú hiệu lực bước 3 luôn hiện trong nội dung màn hình (không dùng hidden ở màn nhỏ).
    const effectNote = screen.getByTestId("scoring-effect-note");
    expect(effectNote).toHaveAttribute("role", "note");
    expect(effectNote.className).not.toMatch(/\bhidden\b/);

    // UNI-3228: thanh bước có cùng bộ nút với các bước khác; không có "Lưu nháp" riêng, không có "Hoàn tất bước 3" ở Thao tác nhanh.
    const toolbar = screen.getByTestId("scoring-toolbar");
    const quickActions = screen.getByTestId("scoring-quick-actions");
    expect(within(toolbar).queryByRole("button", { name: /^Lưu nháp$/ })).toBeNull();
    expect(within(toolbar).queryByTestId("scoring-discard-btn")).toBeNull();
    expect(within(toolbar).getByRole("button", { name: "Quay lại" })).toBeInTheDocument();
    expect(within(toolbar).getByRole("button", { name: "Lưu nháp và thoát" })).toBeInTheDocument();
    const primaryBtn = within(toolbar).getByTestId("scoring-complete-step3-btn");
    expect(primaryBtn).toHaveTextContent("Tiếp tục: Thông tin bán");
    expect(primaryBtn).toBeEnabled();
    expect(within(toolbar).queryByTestId("scoring-lock-reason")).toBeNull();

    expect(within(quickActions).getByTestId("scoring-copy-unit-btn")).toBeInTheDocument();
    expect(within(quickActions).getByTestId("scoring-restore-all-btn")).toBeInTheDocument();
    expect(within(quickActions).queryByTestId("scoring-complete-step3-btn")).toBeNull();
    expect(within(quickActions).queryByText("Hoàn tất bước 3")).toBeNull();

    expect(screen.getByTestId("scoring-unit-total")).toHaveTextContent("10 / 10");

    // Khôi phục dòng Phần III (Trả lời ngắn 0,5 -> mặc định 0,25) -> tổng 8,5 / 10 -> khóa nút chính trên thanh, hiện lý do và nút Hoàn tác
    await user.click(screen.getByTestId("restore-cell-SHORT_ANSWER"));
    expect(screen.getByTestId("scoring-unit-total")).toHaveTextContent("8,5 / 10");
    expect(primaryBtn).toBeDisabled();
    const lockReason = within(toolbar).getByTestId("scoring-lock-reason");
    expect(lockReason).toHaveTextContent("Cần khớp tổng điểm với thang điểm trước khi hoàn tất bước 3.");
    expect(primaryBtn).toHaveAttribute("aria-describedby", lockReason.id);
    const discardBtn = within(toolbar).getByTestId("scoring-discard-btn");
    expect(discardBtn).toHaveTextContent("Hoàn tác");

    // Bấm Quay lại khi đang có thay đổi chưa lưu -> vẫn bật cảnh báo rời trang
    await user.click(within(toolbar).getByRole("button", { name: "Quay lại" }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: /Ở lại/i }));

    // Bấm Hoàn tác -> khôi phục bản nháp về 10/10, ẩn Hoàn tác và mở khóa nút chính
    await user.click(discardBtn);
    expect(screen.getByTestId("scoring-unit-total")).toHaveTextContent("10 / 10");
    expect(within(toolbar).queryByTestId("scoring-discard-btn")).toBeNull();
    expect(primaryBtn).toBeEnabled();
    expect(within(toolbar).queryByTestId("scoring-lock-reason")).toBeNull();
  });

  it("UNI-3228: vào từ bước 5 (?from=review) đổi nhãn nút chính trên thanh sang 'Lưu và quay lại kiểm tra'; chỉ xem chỉ hiện Quay lại và Tiếp tục", () => {
    const prevUrl = window.location.href;
    window.history.replaceState({}, "", "/exams/e-thptqg-toan/scoring?from=review");
    try {
      const { unmount } = renderWithProviders(
        <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
      );
      const toolbar = screen.getByTestId("scoring-toolbar");
      expect(within(toolbar).getByTestId("scoring-complete-step3-btn")).toHaveTextContent("Lưu và quay lại kiểm tra");
      unmount();
    } finally {
      window.history.replaceState({}, "", prevUrl);
    }

    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit={false} onConflict={vi.fn()} onSaved={vi.fn()} />,
    );
    const readOnlyToolbar = screen.getByTestId("scoring-toolbar");
    expect(within(readOnlyToolbar).getByRole("button", { name: "Quay lại" })).toBeInTheDocument();
    expect(within(readOnlyToolbar).getByRole("link", { name: "Tiếp tục: Thông tin bán" })).toBeInTheDocument();
    expect(within(readOnlyToolbar).queryByRole("button", { name: "Lưu nháp và thoát" })).toBeNull();
    expect(within(readOnlyToolbar).queryByTestId("scoring-discard-btn")).toBeNull();
  });

  it("Ngăn sửa quy tắc nhiều đáp án (vòng 3): chỉ còn 2 chính sách chọn sai, kiểm tra 0 < X <= max, bỏ Xem thử chấm ngay và khóa phạm vi chỉ đọc", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={multiAnswerScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    await user.click(screen.getByTestId("edit-cell-MULTIPLE_CHOICE"));
    const drawer = screen.getByTestId("scoring-rule-drawer");
    expect(within(drawer).getByTestId("scoring-multi-answer-editor")).toBeInTheDocument();

    // Ảnh 6: phạm vi chỉ đọc cố định theo chỗ bấm Sửa, không radio chuyển phạm vi
    expect(within(drawer).getByTestId("scoring-drawer-scope")).toHaveTextContent(
      /Phạm vi:\s*Chỉ phần Part I của môn TOAN/i,
    );
    expect(drawer.querySelector('input[name="scoring-edit-scope"]')).toBeNull();
    expect(within(drawer).getByTestId("scoring-drawer-save")).toHaveTextContent("Áp dụng cho phần này");

    // Vòng 4: đã bỏ hoàn toàn Trạng thái dữ liệu, Nguồn / Ghi chú và chip Chính thức / Quy ước / Chưa xác định
    expect(within(drawer).queryByTestId("scoring-drawer-preview")).toBeNull();
    expect(within(drawer).queryByText(/Xem thử chấm ngay/i)).toBeNull();
    expect(within(drawer).queryByText("Trạng thái dữ liệu")).toBeNull();
    expect(within(drawer).queryByText("Nguồn / Ghi chú")).toBeNull();
    expect(within(drawer).queryByText(/Chính thức|Quy ước|Chưa xác định/i)).toBeNull();
    expect(screen.queryByText(/Quy tắc chưa chính thức/i)).toBeNull();

    // Ảnh 4: bỏ Không trừ điểm, bỏ lưu ý chọn quá số đáp án đúng, bỏ công tắc Điểm câu không âm
    expect(within(drawer).queryByRole("radio", { name: /Không trừ điểm/i })).toBeNull();
    expect(within(drawer).queryByText(/Chọn quá số đáp án đúng/i)).toBeNull();
    expect(within(drawer).queryByText(/Điểm câu không âm/i)).toBeNull();
    expect(within(drawer).getByRole("radio", { name: /Trừ X điểm/i })).toBeInTheDocument();
    expect(within(drawer).getByRole("radio", { name: /0 điểm câu/i })).toBeInTheDocument();

    // Bấm Chia đều theo tỷ lệ + kiểm tra a11y tablist/tab (role="tab", aria-selected)
    await user.click(within(drawer).getByTestId("scoring-multi-proportional"));
    const tab2 = within(drawer).getByRole("tab", { name: /2/ });
    const tab3 = within(drawer).getByRole("tab", { name: /3/ });
    expect(tab2).toHaveAttribute("aria-selected", "true");
    expect(tab3).toHaveAttribute("aria-selected", "false");
    await user.click(tab3);
    expect(tab3).toHaveAttribute("aria-selected", "true");

    // Chọn "Trừ X điểm": bỏ trống rồi bấm lưu -> hiện lỗi tại ô và không đóng ngăn
    await user.click(within(drawer).getByRole("radio", { name: /Trừ X điểm/i }));
    const penaltyInput = drawer.querySelector<HTMLInputElement>('[data-scoring-field="multi.wrongPenalty"]')!;
    expect(penaltyInput).toBeInTheDocument();
    await user.click(within(drawer).getByTestId("scoring-drawer-save"));
    expect(within(drawer).getByText(/Nhập mức điểm trừ lớn hơn 0/i)).toBeInTheDocument();
    expect(screen.getByTestId("scoring-rule-drawer")).toBeInTheDocument();

    // Nhập 0 -> báo lỗi > 0 và chặn lưu
    await user.type(penaltyInput, "0");
    expect(within(drawer).getByText(/phải lớn hơn 0/i)).toBeInTheDocument();
    expect(within(drawer).getByTestId("scoring-drawer-save")).toBeDisabled();

    // Nhập 0,5 (> điểm tối đa 0,25) -> báo lỗi vượt tối đa và chặn lưu
    await user.clear(penaltyInput);
    await user.type(penaltyInput, "0,5");
    expect(within(drawer).getByText(/không được lớn hơn điểm tối đa một câu \(0,25\)/i)).toBeInTheDocument();
    expect(within(drawer).getByTestId("scoring-drawer-save")).toBeDisabled();

    // Nhập 0,25 (bằng đúng tối đa) -> hợp lệ, cho lưu và đóng ngăn
    await user.clear(penaltyInput);
    await user.type(penaltyInput, "0,25");
    expect(within(drawer).getByTestId("scoring-drawer-save")).toBeEnabled();
    await user.click(within(drawer).getByTestId("scoring-drawer-save"));
    expect(screen.queryByTestId("scoring-rule-drawer")).toBeNull();
  });

  it("Ảnh 6: bấm Sửa ở bảng Quy tắc mặc định cố định phạm vi Mặc định loại đề, không có radio chọn phạm vi", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    await user.click(screen.getByTestId("edit-default-SINGLE_CHOICE"));
    const drawer = screen.getByTestId("scoring-rule-drawer");
    expect(within(drawer).getByTestId("scoring-drawer-scope")).toHaveTextContent(
      /Phạm vi:\s*Mặc định của loại đề THPTQG/i,
    );
    expect(drawer.querySelector('input[name="scoring-edit-scope"]')).toBeNull();
    expect(within(drawer).getByTestId("scoring-drawer-save")).toHaveTextContent("Lưu mặc định loại đề");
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

  it("vòng 4: thiết lập theo môn cho đề nhiều phần (HSA) nhóm nhẹ theo phần, chọn từng môn chỉ hiện dòng của môn đó và giữ cảnh báo Còn thiếu", async () => {
    const user = userEvent.setup();
    const base = thptqgMathScoring();
    const fixed1 = rule({ mode: "FIXED_POINTS", points: 1, wrongPoints: 0, blankPoints: 0 });
    const incompleteMulti = rule({
      mode: "MULTI_ANSWER",
      points: 1,
      multiAnswer: { tables: { 2: [null, null], 3: [null, null, null], 4: [null, null, null, null] }, wrongPolicy: "ZERO_QUESTION", wrongPenalty: null },
      blankPoints: 0,
    });
    const hsaScoring: ExamScoring = {
      ...base,
      setupMode: "BY_SUBJECT",
      source: { ...base.source!, kindCode: "HSA", kindName: "HSA" },
      kindDefaults: [
        { questionType: "SINGLE_CHOICE", rule: fixed1, ruleTemplateCode: null, ruleTemplateName: null, usedByUnitCount: 3, overriddenUnitCount: 0, revision: 1 },
        { questionType: "MULTIPLE_CHOICE", rule: incompleteMulti, ruleTemplateCode: null, ruleTemplateName: null, usedByUnitCount: 1, overriddenUnitCount: 0, revision: 1 },
      ],
      units: [
        { ...base.units[0]!, unitId: "MATH", name: "MATH", subjectCodes: ["MATH"], questionCount: 50, actualTotal: 50, targetScale: 50, hasOverride: false },
        { ...base.units[0]!, unitId: "PHYSICS", name: "PHYSICS", subjectCodes: ["PHYSICS"], questionCount: 17, actualTotal: 17, targetScale: 17, hasOverride: false },
        { ...base.units[0]!, unitId: "CHEMISTRY", name: "CHEMISTRY", subjectCodes: ["CHEMISTRY"], questionCount: 17, actualTotal: 17, targetScale: 17, hasOverride: false, missingRuleCount: 1 },
      ],
      cells: [
        { ...base.cells[0]!, cellKey: "p1|MATH|SINGLE_CHOICE", unitId: "MATH", partId: "p1", partName: "Tư duy định lượng", partOrder: 1, subjectCode: "MATH", questionType: "SINGLE_CHOICE", requiredCount: 50, onPaperCount: 50, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 50 },
        { ...base.cells[0]!, cellKey: "p3|PHYSICS|SINGLE_CHOICE", unitId: "PHYSICS", partId: "p3", partName: "Khoa học hoặc Tiếng Anh", partOrder: 3, subjectCode: "PHYSICS", questionType: "SINGLE_CHOICE", requiredCount: 17, onPaperCount: 17, effectiveRule: fixed1, defaultRule: fixed1, maxPerQuestion: 1, cellMax: 17 },
        { ...base.cells[0]!, cellKey: "p3|CHEMISTRY|MULTIPLE_CHOICE", unitId: "CHEMISTRY", partId: "p3", partName: "Khoa học hoặc Tiếng Anh", partOrder: 3, subjectCode: "CHEMISTRY", questionType: "MULTIPLE_CHOICE", requiredCount: 17, onPaperCount: 17, effectiveRule: incompleteMulti, defaultRule: incompleteMulti, maxPerQuestion: 1, cellMax: 17 },
      ],
      overrides: [],
      checks: { ...base.checks, allTypesHaveRules: false, canCompleteStep3: false },
      blocking: true,
      hasOverrides: false,
    };

    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={hsaScoring} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    const left = screen.getByTestId("scoring-left-column");
    expect(within(left).getByText("Danh sách môn")).toBeInTheDocument();
    expect(within(left).getByTestId("scoring-part-group-p1")).toHaveTextContent("Tư duy định lượng");
    expect(within(left).getByTestId("scoring-part-group-p3")).toHaveTextContent("Khoa học hoặc Tiếng Anh");
    expect(within(left).getByTestId("scoring-unit-MATH")).toHaveTextContent("50/50");
    expect(within(left).getByTestId("scoring-unit-PHYSICS")).toHaveTextContent("17/17");

    // Chọn môn Hóa học: bảng điểm chỉ hiển thị dòng của Hóa học và vẫn giữ cảnh báo Còn thiếu + khóa Hoàn tất bước 3
    await user.click(within(left).getByTestId("scoring-unit-CHEMISTRY"));
    const tableCard = screen.getByTestId("scoring-unit-table-card");
    expect(within(tableCard).getByText(/Bảng điểm — Hóa học/)).toBeInTheDocument();
    expect(within(tableCard).queryByTestId("scoring-cell-SINGLE_CHOICE")).toBeNull();
    expect(within(tableCard).getByTestId("scoring-cell-MULTIPLE_CHOICE")).toHaveTextContent(/Còn thiếu:/);
    expect(screen.getByTestId("scoring-complete-step3-btn")).toBeDisabled();

    // Không có chip trạng thái dữ liệu hay dòng Quy tắc chưa chính thức ở bất kỳ đâu
    expect(screen.queryByText(/Chính thức|Quy ước|Chưa xác định/i)).toBeNull();
    expect(screen.queryByText(/Quy tắc chưa chính thức/i)).toBeNull();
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
    expect(within(drawer).getByLabelText("Đúng 2 ý")).toBeInTheDocument();

    await user.click(unitsSelect);
    await user.click(screen.getByRole("option", { name: "4 ý" }));
    expect(within(drawer).getByLabelText("Đúng 4 ý")).toBeInTheDocument();
    expect(within(drawer).getByLabelText("Đúng 0 ý")).toHaveValue("0");
    expect(within(drawer).getByLabelText("Đúng 2 ý")).toHaveValue("0");

    await user.click(unitsSelect);
    await user.click(screen.getByRole("option", { name: "1 ý" }));
    expect(within(drawer).queryByLabelText("Đúng 2 ý")).not.toBeInTheDocument();
    expect(within(drawer).getByLabelText("Đúng 1 ý")).toBeInTheDocument();
    await user.click(within(drawer).getByRole("button", { name: "Hủy" }));

    // Ô Đúng/Sai của đề có 4 ý theo cấu trúc: số ý cố định.
    await user.click(screen.getByTestId("edit-cell-TRUE_FALSE"));
    const cellDrawer = screen.getByTestId("scoring-rule-drawer");
    const fixedSelect = within(cellDrawer).getByRole("combobox", { name: "Số ý mỗi câu" });
    expect(fixedSelect).toBeDisabled();
    expect(fixedSelect).toHaveTextContent("4 ý");
  });

  it("hiển thị quy tắc mặc định đúng theo dữ liệu backend và không có lựa chọn IRT trong ngăn sửa", async () => {
    const user = userEvent.setup();
    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={thptqgMathScoring()} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    const defaultsCard = screen.getByTestId("scoring-kind-defaults");
    expect(within(defaultsCard).getByTestId("edit-default-SINGLE_CHOICE")).toBeInTheDocument();
    expect(within(defaultsCard).getByTestId("edit-default-TRUE_FALSE")).toBeInTheDocument();
    expect(within(defaultsCard).getByTestId("edit-default-SHORT_ANSWER")).toBeInTheDocument();
    expect(within(defaultsCard).queryByTestId("edit-default-ESSAY")).toBeNull();
    expect(within(defaultsCard).queryByText(/Chính thức|Quy ước|Chưa xác định/i)).toBeNull();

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

  it("nhóm Tự luận hiện như dòng chấm điểm bình thường, sửa được và không có chip Không chấm (R-15)", () => {
    const base = thptqgMathScoring();
    const essayRule: ScoringRule = {
      mode: "MANUAL",
      points: 1,
      unitPoints: null,
      levels: null,
      multiAnswer: null,
      wrongPoints: null,
      blankPoints: null,
    };
    const withEssay: ExamScoring = {
      ...base,
      units: [{ ...base.units[0]!, questionCount: 25, actualTotal: 13, targetScale: 13 }],
      cells: [
        ...base.cells,
        {
          cellKey: "u1::ESSAY",
          unitId: "TOAN",
          partId: "p3",
          partName: "Phần III",
          partOrder: 3,
          subjectCode: "TOAN",
          optionId: null,
          optionCode: null,
          optionName: null,
          blockIds: ["b4"],
          questionType: "ESSAY",
          requiredCount: 3,
          onPaperCount: 3,
          unitsPerQuestion: 1,
          fromCluster: false,
          effectiveRule: essayRule,
          defaultRule: essayRule,
          ruleTemplateCode: null,
          ruleTemplateName: null,
          level: "KIND_DEFAULT",
          inputMode: "PER_QUESTION",
          partTotal: null,
          maxPerQuestion: 1,
          cellMax: 3,
          overridden: false,
          needsReview: false,
          fingerprint: null,
          previous: null,
          issues: [],
        },
      ],
    };

    renderWithProviders(
      <ScoringEditor exam={MOCK_EXAM} scoring={withEssay} canEdit onConflict={vi.fn()} onSaved={vi.fn()} />,
    );

    const essayRow = screen.getByTestId("scoring-cell-ESSAY");
    expect(within(essayRow).queryByText("Không chấm")).toBeNull();
    expect(within(essayRow).getByTestId("edit-cell-ESSAY")).toBeInTheDocument();
    expect(within(essayRow).getByText("3")).toBeInTheDocument();
  });
});
