// Đề HSA phạm vi FULL của biến thể chọn phần dồn: dùng chung cho perf/seed/hsa-full.mjs và kịch bản k6
// perf/k6/scenarios/choice-burst.js. Module thuần, chạy được cả trong node lẫn k6.

export const HSA_FULL_EXAM_CODE = "PERF-HSA-FULL";

// P2-D-111, P2-D-112: chỉ phần đứng trước và thời lượng được rút ngắn. Phần chung Toán 20 câu 10 phút (mẫu: 50 câu,
// 75 phút); phần tự chọn giữ nguyên văn mẫu với cả hai phương án Tiếng Anh và Khoa học (50 câu mỗi đường), chỉ đổi
// thời lượng 60 → 5 phút, để cả lượt đo nằm trong khoảng 35 phút.
export const FIRST_PART = { subjectCode: "TOAN", questions: 20, minutes: 10 };
export const CHOICE_PART = { questions: 50, minutes: 5 };
// Phương án Khoa học của mẫu: chọn 3 trong 5 môn, đúng thứ tự mục của mẫu (kịch bản k6 khai sẵn tổ hợp lúc init).
export const SCIENCE = { subjects: ["LY", "HOA", "SINH", "SU", "DIA"], choose: 3 };
export const CHOICE_OPTIONS = ["ANH", "SCIENCE"];
export const POINTS_PER_QUESTION = 1;
export const MAX_SCORE = (FIRST_PART.questions + CHOICE_PART.questions) * POINTS_PER_QUESTION;
export const TOTAL_MINUTES = FIRST_PART.minutes + CHOICE_PART.minutes;

// Mục không có ma trận bắt buộc (Tiếng Anh): examQuotas "hsa-english-grade" của mẫu (tham khảo) là G10/G11 30%,
// G12 70%. Ngân hàng đúng bằng số câu đề cần nên mọi câu đều lên đề; 15/50 câu đầu mang lớp 11 thì trùng chỉ tiêu.
const LOWER_GRADE_UNITS = 15;
const DEFAULT_DIFFICULTY = "TH";

function shapeFirstSection(section, leafId) {
  const block = section.blocks.find((b) => b.questionType === "SINGLE_CHOICE");
  if (!block) throw new Error(`mục ${section.subjectCode} của mẫu không có nhóm một lựa chọn`);
  return {
    ...section,
    questionCount: FIRST_PART.questions,
    knowledgeScope: null,
    answerQuotas: null,
    matrix: null,
    blocks: [
      {
        ...block,
        questionCount: FIRST_PART.questions,
        requiredPointsPerQuestion: POINTS_PER_QUESTION,
        tagCodes: [],
        matrix: null,
        knowledgeScope: { nodeIds: [leafId], competencyCodes: [] },
      },
    ],
  };
}

/**
 * Thu cấu trúc mẫu HSA_FULL về hai phần: phần chung Toán thu nhỏ (một nhóm câu một lựa chọn trên nút kiến thức
 * `firstLeafId`) và phần tự chọn sau khi bắt đầu giữ nguyên văn như mẫu (phương án Tiếng Anh và Khoa học), chỉ đổi
 * thời lượng và thứ tự phần. Giữ mọi id; áp lên kết quả của chính nó thì không đổi.
 * @param {Array<object>} parts `parts` của GET /admin/exams/{id}/structure
 * @param {string} firstLeafId nút kiến thức của câu Toán
 */
export function shapeStructure(parts, firstLeafId) {
  const first = parts.find(
    (p) => p.participation?.mode === "ALL" && p.sections.some((s) => s.subjectCode === FIRST_PART.subjectCode),
  );
  const choice = parts.find((p) => p.participation?.mode === "CHOICE");
  const codes = (choice?.options ?? []).map((o) => o.code);
  if (!first || CHOICE_OPTIONS.some((code) => !codes.includes(code))) {
    throw new Error(`cấu trúc không có phần chung Toán hoặc phương án ${CHOICE_OPTIONS.join(", ")} của phần tự chọn (mẫu HSA_FULL)`);
  }
  const firstSection = first.sections.find((s) => s.subjectCode === FIRST_PART.subjectCode);
  return [
    {
      ...first,
      order: 1,
      durationMinutes: FIRST_PART.minutes,
      questionCount: FIRST_PART.questions,
      questionCountOnPaper: FIRST_PART.questions,
      questionCountRequired: FIRST_PART.questions,
      maxPoints: FIRST_PART.questions * POINTS_PER_QUESTION,
      sections: [shapeFirstSection(firstSection, firstLeafId)],
      options: [],
      subjectPool: [],
      displaySegments: [],
    },
    { ...choice, order: 2, durationMinutes: CHOICE_PART.minutes },
  ];
}

const expand = (values) => values.flatMap((v) => Array.from({ length: Number(v.value) }, () => v.code));

/**
 * Lớp và độ khó cho từng đơn vị đếm của một mục. Mục có ma trận lớp và độ khó bắt buộc: dãy lớp, dãy độ khó đúng số
 * của ma trận (`SEPARATE`); câu con của bộ câu nhận lớp, độ khó của câu bộ (QuestionSourceAdapter), nên mỗi bộ lấy
 * trước một lớp và một độ khó còn đủ chỗ cho cả bộ. Mục không có ma trận bắt buộc dùng quy tắc của Tiếng Anh.
 */
function labelSection(section, roots, unitOffset) {
  const m = section.matrix;
  if (m?.gradeEnforcement !== "REQUIRED" || m?.difficultyEnforcement !== "REQUIRED") {
    let unit = unitOffset;
    return roots.map((r) => {
      const label = { gradeCode: unit < LOWER_GRADE_UNITS ? "G11" : "G12", difficultyCode: DEFAULT_DIFFICULTY };
      unit += r.size;
      return label;
    });
  }
  const grades = expand(m.byGrade);
  const difficulties = expand(m.byDifficulty);
  const take = (list, size) => {
    const counts = new Map();
    for (const code of list) counts.set(code, (counts.get(code) ?? 0) + 1);
    const [code, n] = [...counts].sort((a, b) => b[1] - a[1])[0];
    if (n < size) throw new Error(`mục ${section.subjectCode}: ma trận không đủ chỗ cho bộ ${size} câu cùng lớp, độ khó`);
    for (let i = 0; i < size; i++) list.splice(list.indexOf(code), 1);
    return code;
  };
  const labels = roots.map((r) => (r.size > 1 ? { gradeCode: take(grades, r.size), difficultyCode: take(difficulties, r.size) } : null));
  return labels.map((label) => label ?? { gradeCode: grades.shift(), difficultyCode: difficulties.shift() });
}

/**
 * Ngân hàng câu cho phương án `option` đúng từng mục và nhóm, cỡ bằng số câu đề cần ở trường hợp lấy nhiều nhất
 * (Khoa học: 17 câu mỗi môn, đường 16 câu do máy chủ bỏ một câu sau khi giải): nhóm câu độc lập `questionCount` câu,
 * nhóm bộ câu `setCount` bộ mỗi bộ `setSize` câu con (dạng `childAnswerType`), mỗi câu mang `tagCodes` của nhóm, lớp
 * và độ khó theo ma trận của mục.
 * @returns {Array<{ subjectCode: string, key: string, type: string, tagCodes: string[], tagName: string, size: number,
 *   childType: string|null, points: number, gradeCode: string, difficultyCode: string }>} `key` duy nhất trong môn
 */
export function bankPlan(option) {
  const plan = [];
  let unit = 0;
  for (const section of option.sections) {
    const roots = [];
    section.blocks.forEach((block, b) => {
      if (block.omitted) return;
      const isSet = block.questionType === "QUESTION_SET";
      const count = isSet ? block.setCount : block.questionCount;
      for (let i = 0; i < count; i++) {
        roots.push({
          subjectCode: section.subjectCode,
          key: `${block.tagCodes?.[0] ?? `B${b + 1}-${block.questionType}`}-${String(i + 1).padStart(2, "0")}`,
          type: block.questionType,
          tagCodes: block.tagCodes ?? [],
          tagName: block.name,
          size: isSet ? block.setSize : 1,
          childType: isSet ? block.childAnswerType : null,
          points: block.requiredPointsPerQuestion,
        });
      }
    });
    const labels = labelSection(section, roots, unit);
    roots.forEach((r, i) => plan.push({ ...r, ...labels[i] }));
    unit += roots.reduce((n, r) => n + r.size, 0);
  }
  return plan;
}

/** Mọi tổ hợp `choose` môn theo đúng thứ tự `codes` (thứ tự từ điển trên chỉ số). */
export function combinations(codes, choose) {
  if (choose === 0) return [[]];
  const out = [];
  for (let i = 0; i <= codes.length - choose; i++) {
    for (const rest of combinations(codes.slice(i + 1), choose - 1)) out.push([codes[i], ...rest]);
  }
  return out;
}
