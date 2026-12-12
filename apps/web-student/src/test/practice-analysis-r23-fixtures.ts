import type {
  PracticeAnalysisMissingStrand,
  PracticeAnalysisResponse,
  PracticeAnalysisSubjectRow,
} from "@/features/practice-analysis/api";

export const R23_SUBJ_TOAN = "00000000-0000-7000-8200-000000000201";
export const R23_SUBJ_VAN = "00000000-0000-7000-8200-000000000202";
export const R23_SUBJ_LY = "00000000-0000-7000-8200-000000000203";
export const R23_SUBJ_HOA = "00000000-0000-7000-8200-000000000204";
export const R23_SUBJ_SINH = "00000000-0000-7000-8200-000000000205";

interface StrandSeed {
  key: string;
  nameVi: string;
  nameEn: string;
  actual: number;
  required: number;
}

const MATH_STRAND_SEEDS: readonly StrandSeed[] = [
  { key: "M01", nameVi: "Hàm số bậc hai và đồ thị", nameEn: "Quadratic functions and graphs", actual: 4, required: 5 },
  { key: "M02", nameVi: "Đại số tổ hợp", nameEn: "Combinatorics", actual: 2, required: 5 },
  { key: "M03", nameVi: "Xác suất", nameEn: "Probability", actual: 1, required: 5 },
  { key: "M04", nameVi: "Hàm số lượng giác và phương trình lượng giác", nameEn: "Trigonometric functions and equations", actual: 1, required: 5 },
  { key: "M05", nameVi: "Giới hạn. Hàm số liên tục", nameEn: "Limits and continuity", actual: 1, required: 5 },
  { key: "M06", nameVi: "Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm", nameEn: "Measures of central tendency for grouped data", actual: 1, required: 5 },
  { key: "M07", nameVi: "Hàm số mũ và hàm số lôgarít", nameEn: "Exponential and logarithmic functions", actual: 1, required: 5 },
  { key: "M08", nameVi: "Đạo hàm", nameEn: "Derivatives", actual: 1, required: 5 },
  { key: "M09", nameVi: "Đường thẳng, mặt phẳng. Quan hệ song song trong không gian", nameEn: "Lines, planes, and parallelism in space", actual: 2, required: 5 },
  { key: "M10", nameVi: "Quan hệ vuông góc trong không gian", nameEn: "Perpendicularity in space", actual: 2, required: 5 },
  { key: "M11", nameVi: "Ứng dụng đạo hàm để khảo sát hàm số", nameEn: "Applications of derivatives", actual: 3, required: 5 },
  { key: "M12", nameVi: "Nguyên hàm, tích phân và ứng dụng", nameEn: "Antiderivatives, integrals, and applications", actual: 3, required: 5 },
  { key: "M13", nameVi: "Một số yếu tố xác suất", nameEn: "Elements of probability", actual: 1, required: 5 },
  { key: "M14", nameVi: "Tọa độ của véc-tơ trong không gian", nameEn: "Vector coordinates in space", actual: 1, required: 5 },
  { key: "M15", nameVi: "Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz", nameEn: "Planes, lines, and spheres in Oxyz", actual: 3, required: 5 },
  { key: "M16", nameVi: "Hình nón, trụ, cầu", nameEn: "Cones, cylinders, and spheres", actual: 1, required: 5 },
];

const VAN_STRAND_SEEDS: readonly StrandSeed[] = [
  { key: "V01", nameVi: "Tiếng Việt", nameEn: "Vietnamese language", actual: 2, required: 5 },
];

const LY_STRAND_SEEDS: readonly StrandSeed[] = [
  { key: "L01", nameVi: "Vật lí nhiệt", nameEn: "Thermal physics", actual: 3, required: 5 },
  { key: "L02", nameVi: "Vật lí hạt nhân", nameEn: "Nuclear physics", actual: 1, required: 5 },
  { key: "L03", nameVi: "Sóng", nameEn: "Waves", actual: 2, required: 5 },
  { key: "L04", nameVi: "Dòng điện. Mạch điện", nameEn: "Electric current and circuits", actual: 3, required: 5 },
  { key: "L05", nameVi: "Động học", nameEn: "Kinematics", actual: 3, required: 5 },
  { key: "L06", nameVi: "Động lực học", nameEn: "Dynamics", actual: 1, required: 5 },
  { key: "L07", nameVi: "Công, năng lượng, công suất", nameEn: "Work, energy, and power", actual: 1, required: 5 },
];

const HOA_STRAND_SEEDS: readonly StrandSeed[] = [
  { key: "H01", nameVi: "Nguyên tố nhóm IA và IIA", nameEn: "Group IA and IIA elements", actual: 2, required: 5 },
  { key: "H02", nameVi: "Đại cương về hoá học hữu cơ", nameEn: "General organic chemistry", actual: 1, required: 5 },
  { key: "H03", nameVi: "Bài tập tổng hợp chủ đề Hydrocarbon", nameEn: "Hydrocarbon synthesis problems", actual: 1, required: 5 },
];

const SINH_STRAND_SEEDS: readonly StrandSeed[] = [
  { key: "S01", nameVi: "Di truyền Nhiễm sắc thể", nameEn: "Chromosomal genetics", actual: 3, required: 5 },
  { key: "S02", nameVi: "Quần xã sinh vật và hệ sinh thái", nameEn: "Communities and ecosystems", actual: 2, required: 5 },
  { key: "S03", nameVi: "Trao đổi chất và chuyển hoá năng lượng", nameEn: "Metabolism and energy conversion", actual: 1, required: 5 },
  { key: "S04", nameVi: "Phân bào", nameEn: "Cell division", actual: 2, required: 5 },
];

function toMissingStrands(
  seeds: readonly StrandSeed[],
  locale: "vi" | "en",
): PracticeAnalysisMissingStrand[] {
  return seeds.map((s) => ({
    strandKey: s.key,
    name: locale === "en" ? s.nameEn : s.nameVi,
    actualCount: s.actual,
    requiredCount: s.required,
    missingCount: s.required - s.actual,
  }));
}

function makeSubjectRow(params: {
  id: string;
  code: string;
  nameVi: string;
  nameEn: string;
  sampleQuestions: number;
  correctCount: number;
  seeds: readonly StrandSeed[];
  locale: "vi" | "en";
}): PracticeAnalysisSubjectRow {
  const missingQuestions = Math.max(0, 45 - params.sampleQuestions);
  const missingStrands = toMissingStrands(params.seeds, params.locale);
  return {
    subjectItemId: params.id,
    subjectCode: params.code,
    subjectNameVi: params.nameVi,
    subjectNameEn: params.nameEn,
    mandatory: true,
    practiceStatus: "NOT_ENOUGH_SAMPLE",
    attemptCount: 1,
    countableCount: params.sampleQuestions,
    answeredCount: params.sampleQuestions,
    correctCount: params.correctCount,
    partialCount: 0,
    wrongCount: params.sampleQuestions - params.correctCount,
    blankCount: 0,
    completionRate: 1,
    accuracyRate: params.correctCount / params.sampleQuestions,
    sampleQuestionCount: params.sampleQuestions,
    sampleAttemptCount: 1,
    label: {
      code: "NOT_ENOUGH",
      sampleQuestions: params.sampleQuestions,
      requiredQuestions: 45,
      sampleAttempts: 1,
      requiredAttempts: 3,
      missingQuestions,
      missingAttempts: 2,
      missingStrands,
      coverageUnknown: false,
    },
    level: { code: "NOT_ENOUGH" },
    practicePlan: {
      kind: "FILL_GAP",
      missingQuestions,
      missingAttempts: 2,
      coverageUnknown: false,
    },
  };
}

export function makeR23FiveSubjectsExamResponse(
  locale: "vi" | "en" = "vi",
): PracticeAnalysisResponse {
  const subjects: PracticeAnalysisSubjectRow[] = [
    makeSubjectRow({
      id: R23_SUBJ_TOAN,
      code: "TOAN",
      nameVi: "Toán học",
      nameEn: "Mathematics",
      sampleQuestions: 40,
      correctCount: 28,
      seeds: MATH_STRAND_SEEDS,
      locale,
    }),
    makeSubjectRow({
      id: R23_SUBJ_VAN,
      code: "VAN",
      nameVi: "Ngữ văn",
      nameEn: "Literature",
      sampleQuestions: 20,
      correctCount: 14,
      seeds: VAN_STRAND_SEEDS,
      locale,
    }),
    makeSubjectRow({
      id: R23_SUBJ_LY,
      code: "LY",
      nameVi: "Vật lí",
      nameEn: "Physics",
      sampleQuestions: 14,
      correctCount: 9,
      seeds: LY_STRAND_SEEDS,
      locale,
    }),
    makeSubjectRow({
      id: R23_SUBJ_HOA,
      code: "HOA",
      nameVi: "Hoá học",
      nameEn: "Chemistry",
      sampleQuestions: 13,
      correctCount: 8,
      seeds: HOA_STRAND_SEEDS,
      locale,
    }),
    makeSubjectRow({
      id: R23_SUBJ_SINH,
      code: "SINH",
      nameVi: "Sinh học",
      nameEn: "Biology",
      sampleQuestions: 13,
      correctCount: 9,
      seeds: SINH_STRAND_SEEDS,
      locale,
    }),
  ];

  return {
    analysisRunId: "01a25f00-r230-7000-8000-000000000001",
    ruleVersion: 2,
    computedAt: "2026-12-10T04:00:00Z",
    rangeFrom: "2026-09-11T17:00:00Z",
    filters: {
      selectedKindCode: "HSA",
      selectedRange: "D90",
      availableKinds: [
        {
          code: "HSA",
          nameVi: "Đánh giá năng lực ĐHQG Hà Nội (HSA)",
          nameEn: "VNU Hanoi Competency Assessment (HSA)",
          latestFinishedAt: "2026-12-10T03:00:00Z",
        },
      ],
      availableSubjects: subjects.map((s) => ({
        subjectItemId: s.subjectItemId,
        code: s.subjectCode,
        nameVi: s.subjectNameVi,
        nameEn: s.subjectNameEn,
      })),
    },
    summary: {
      attemptCount: 1,
      countableCount: 100,
      answeredCount: 100,
      correctCount: 68,
      partialCount: 0,
      wrongCount: 32,
      blankCount: 0,
      completionRate: 1,
      accuracyRate: 0.68,
    },
    crossSubjectPriorityEnabled: false,
    focusItems: [],
    strengthItems: [],
    progress: [
      {
        attemptId: "01a25f00-r230-7000-a000-000000000001",
        examId: "01a25f00-r230-7000-d000-000000000001",
        examName: locale === "en" ? "HSA Full Practice 01" : "HSA Toàn bài · Đề 01",
        attemptScope: "FULL",
        finishedAt: "2026-12-10T03:00:00Z",
        countableCount: 100,
        answeredCount: 100,
        correctCount: 68,
        partialCount: 0,
        wrongCount: 32,
        blankCount: 0,
        completionRate: 1,
        accuracyRate: 0.68,
        noAnsweredItems: false,
        milestones: [],
        topicMilestones: [],
      },
    ],
    fullExamScores: [],
    subjectStats: subjects,
    topicStats: [],
    notices: [{ code: "NOT_ENOUGH_DATA", params: {} }],
    examLevel: {
      level: { code: "NOT_ENOUGH" },
      missingSubjects: subjects.map((s) => ({
        subjectItemId: s.subjectItemId,
        code: s.subjectCode,
        nameVi: s.subjectNameVi,
        nameEn: s.subjectNameEn,
        reason: "NOT_ENOUGH",
      })),
    },
    stability: { code: "NOT_ENOUGH", attemptCount: 1 },
    trend: { code: "NOT_ENOUGH", attemptCount: 1 },
  };
}

export function makeR23MathSubjectResponse(
  locale: "vi" | "en" = "vi",
): PracticeAnalysisResponse {
  const whole = makeR23FiveSubjectsExamResponse(locale);
  const mathRow = whole.subjectStats![0]!;
  return {
    ...whole,
    analysisRunId: "01a25f00-r230-7000-8000-000000000002",
    filters: {
      ...whole.filters,
      selectedSubjectItemId: R23_SUBJ_TOAN,
    },
    summary: {
      attemptCount: 1,
      countableCount: 40,
      answeredCount: 40,
      correctCount: 28,
      partialCount: 0,
      wrongCount: 12,
      blankCount: 0,
      completionRate: 1,
      accuracyRate: 0.7,
    },
    scopeLabel: mathRow.label,
    level: { code: "NOT_ENOUGH" },
    examLevel: undefined,
    practicePlan: mathRow.practicePlan,
    subjectStats: [mathRow],
    topicStats: [
      {
        topicItemId: "00000000-0000-7000-8300-000000000301",
        topicCode: "BAI-HSBH",
        topicNameVi: "Hàm số bậc hai và đồ thị",
        topicNameEn: "Quadratic functions and graphs",
        sampleQuestionCount: 4,
        answeredCount: 4,
        correctCount: 3,
        partialCount: 0,
        blankCount: 0,
        label: {
          code: "NOT_ENOUGH",
          sampleQuestions: 4,
          requiredQuestions: 25,
          sampleAttempts: 1,
          requiredAttempts: 2,
          missingQuestions: 21,
          missingAttempts: 1,
          missingStrands: [],
          coverageUnknown: false,
        },
        level: { code: "NOT_ENOUGH" },
        practicePlan: {
          kind: "FILL_GAP",
          missingQuestions: 21,
          missingAttempts: 1,
          coverageUnknown: false,
        },
        basisItems: [],
      },
    ],
    questionTypeStats: [
      {
        questionType: "SINGLE_CHOICE",
        sampleQuestions: 32,
        correct: 23,
        partial: 0,
        wrong: 9,
        rate: 0.71875,
        level: {
          code: "FAIR",
          rate: 0.71875,
          wilsonLower: 0.546,
          wilsonUpper: 0.844,
        },
        label: {
          code: "NEUTRAL",
          sampleQuestions: 32,
          requiredQuestions: 10,
          sampleAttempts: 1,
          requiredAttempts: 1,
          missingQuestions: 0,
          missingAttempts: 0,
          missingStrands: [],
          coverageUnknown: false,
        },
        missingQuestions: 0,
      },
      {
        questionType: "SHORT_ANSWER",
        sampleQuestions: 8,
        correct: 5,
        partial: 0,
        wrong: 3,
        level: { code: "NOT_ENOUGH" },
        missingQuestions: 2,
      },
    ],
    difficultyStats: [
      {
        levelCode: "TH",
        nameVi: "Thông hiểu",
        nameEn: "Comprehension",
        sampleQuestions: 24,
        correct: 18,
        rate: 0.75,
        level: {
          code: "FAIR",
          rate: 0.75,
          wilsonLower: 0.551,
          wilsonUpper: 0.88,
        },
      },
    ],
    notices: [{ code: "NOT_ENOUGH_DATA", params: {} }],
  };
}
