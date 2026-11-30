// Đề HSA phạm vi FULL của biến thể chọn phần dồn: dùng chung cho perf/seed/hsa-full.mjs và kịch bản k6
// perf/k6/scenarios/choice-burst.js. Module thuần, chạy được cả trong node lẫn k6.

export const HSA_FULL_EXAM_CODE = "PERF-HSA-FULL";

// P2-D-111: chỉ phần đứng trước và thời lượng được rút ngắn. Phần chung Toán 20 câu 10 phút (mẫu: 50 câu, 75 phút);
// phần tự chọn giữ nguyên văn phương án Tiếng Anh của mẫu (50 câu, 11 nhóm), chỉ đổi thời lượng 60 → 5 phút,
// để cả lượt đo nằm trong khoảng 35 phút.
export const FIRST_PART = { subjectCode: "TOAN", questions: 20, minutes: 10 };
export const CHOSEN_PART = { optionCode: "ANH", subjectCode: "ANH", questions: 50, minutes: 5 };
export const POINTS_PER_QUESTION = 1;
export const MAX_SCORE = (FIRST_PART.questions + CHOSEN_PART.questions) * POINTS_PER_QUESTION;
export const TOTAL_MINUTES = FIRST_PART.minutes + CHOSEN_PART.minutes;

// examQuotas "hsa-english-grade" của mẫu (tham khảo): G10/G11 30%, G12 70% số câu Tiếng Anh. Ngân hàng đúng bằng
// số câu đề cần nên mọi câu đều lên đề; 15/50 câu đầu mang lớp 11 thì phân bố trùng chỉ tiêu.
const LOWER_GRADE_UNITS = 15;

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
 * `firstLeafId`) và phần tự chọn sau khi bắt đầu chỉ còn phương án Tiếng Anh, giữ nguyên văn như mẫu, chỉ đổi
 * thời lượng và thứ tự phần. Giữ mọi id; áp lên kết quả của chính nó thì không đổi.
 * @param {Array<object>} parts `parts` của GET /admin/exams/{id}/structure
 * @param {string} firstLeafId nút kiến thức của câu Toán
 */
export function shapeStructure(parts, firstLeafId) {
  const first = parts.find(
    (p) => p.participation?.mode === "ALL" && p.sections.some((s) => s.subjectCode === FIRST_PART.subjectCode),
  );
  const choice = parts.find((p) => p.participation?.mode === "CHOICE");
  const option = choice?.options?.find((o) => o.code === CHOSEN_PART.optionCode);
  if (!first || !option) {
    throw new Error("cấu trúc không có phần chung Toán hoặc phương án Tiếng Anh của phần tự chọn (mẫu HSA_FULL)");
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
    { ...choice, order: 2, durationMinutes: CHOSEN_PART.minutes, options: [option] },
  ];
}

/**
 * Ngân hàng câu cho phương án `option` đúng từng nhóm: nhóm một lựa chọn `questionCount` câu, nhóm bộ câu `setCount`
 * bộ mỗi bộ `setSize` câu con (dạng `childAnswerType`), mỗi câu mang `tagCodes` của nhóm.
 * @returns {Array<{ key: string, type: string, tagCodes: string[], tagName: string, size: number,
 *   childType: string|null, points: number, gradeCode: string }>} `key` duy nhất theo nhóm và thứ tự, dùng làm mã nguồn
 */
export function bankPlan(option) {
  const plan = [];
  let unit = 0;
  for (const section of option.sections) {
    for (const block of section.blocks) {
      if (block.omitted) continue;
      const isSet = block.questionType === "QUESTION_SET";
      const roots = isSet ? block.setCount : block.questionCount;
      const size = isSet ? block.setSize : 1;
      for (let i = 0; i < roots; i++) {
        plan.push({
          key: `${block.tagCodes[0]}-${String(i + 1).padStart(2, "0")}`,
          type: block.questionType,
          tagCodes: block.tagCodes,
          tagName: block.name,
          size,
          childType: isSet ? block.childAnswerType : null,
          points: block.requiredPointsPerQuestion,
          gradeCode: unit < LOWER_GRADE_UNITS ? "G11" : "G12",
        });
        unit += size;
      }
    }
  }
  return plan;
}
