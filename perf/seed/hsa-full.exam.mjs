// Đề HSA phạm vi FULL của biến thể chọn phần dồn: dùng chung cho perf/seed/hsa-full.mjs và kịch bản k6
// perf/k6/scenarios/choice-burst.js. Module thuần, chạy được cả trong node lẫn k6.

export const HSA_FULL_EXAM_CODE = "PERF-HSA-FULL";

// Phần đầu 10 phút (mẫu HSA_FULL: 75) để cả lượt đo nằm trong khoảng 35 phút; phần tự chọn 5 phút.
// Phần tự chọn giữ đúng 50 câu của phương án Tiếng Anh trong mẫu: đỉnh đo là việc sinh phần này khi cả phòng chọn cùng lúc.
export const FIRST_PART = { subjectCode: "TOAN", questions: 20, minutes: 10 };
export const CHOSEN_PART = { optionCode: "ANH", subjectCode: "ANH", questions: 50, minutes: 5 };
export const POINTS_PER_QUESTION = 1;
export const MAX_SCORE = (FIRST_PART.questions + CHOSEN_PART.questions) * POINTS_PER_QUESTION;
export const TOTAL_MINUTES = FIRST_PART.minutes + CHOSEN_PART.minutes;

function shapeSection(section, count, leafId) {
  const block = section.blocks.find((b) => b.questionType === "SINGLE_CHOICE");
  if (!block) throw new Error(`mục ${section.subjectCode} của mẫu không có nhóm một lựa chọn`);
  return {
    ...section,
    questionCount: count,
    knowledgeScope: null,
    answerQuotas: null,
    matrix: null,
    blocks: [
      {
        ...block,
        questionCount: count,
        requiredPointsPerQuestion: POINTS_PER_QUESTION,
        tagCodes: [],
        matrix: null,
        knowledgeScope: { nodeIds: [leafId], competencyCodes: [] },
      },
    ],
  };
}

function shapePart(part, order, spec, sections, options) {
  return {
    ...part,
    order,
    durationMinutes: spec.minutes,
    questionCount: spec.questions,
    questionCountOnPaper: spec.questions,
    questionCountRequired: spec.questions,
    maxPoints: spec.questions * POINTS_PER_QUESTION,
    sections,
    options,
    subjectPool: [],
    displaySegments: [],
  };
}

/**
 * Thu cấu trúc mẫu HSA_FULL về hai phần: phần chung Toán (mọi người làm) và phần tự chọn sau khi bắt đầu chỉ còn
 * phương án Tiếng Anh, mỗi phần một nhóm câu một lựa chọn trên một nút kiến thức riêng. Giữ id của phần, mục, nhóm,
 * phương án; áp lên kết quả của chính nó thì không đổi, nên chạy lại công cụ dựng dữ liệu không lệch cấu trúc.
 * @param {Array<object>} parts `parts` của GET /admin/exams/{id}/structure
 * @param {{ first: string, chosen: string }} leafIds nút kiến thức của từng phần
 */
export function shapeStructure(parts, leafIds) {
  const first = parts.find(
    (p) => p.participation?.mode === "ALL" && p.sections.some((s) => s.subjectCode === FIRST_PART.subjectCode),
  );
  const choice = parts.find((p) => p.participation?.mode === "CHOICE");
  const option = choice?.options?.find((o) => o.code === CHOSEN_PART.optionCode);
  const optionSection = option?.sections?.find((s) => s.subjectCode === CHOSEN_PART.subjectCode);
  if (!first || !optionSection) {
    throw new Error("cấu trúc không có phần chung Toán hoặc phương án Tiếng Anh của phần tự chọn (mẫu HSA_FULL)");
  }
  const firstSection = first.sections.find((s) => s.subjectCode === FIRST_PART.subjectCode);
  return [
    shapePart(first, 1, FIRST_PART, [shapeSection(firstSection, FIRST_PART.questions, leafIds.first)], []),
    shapePart(choice, 2, CHOSEN_PART, [], [
      {
        ...option,
        sections: [shapeSection(optionSection, CHOSEN_PART.questions, leafIds.chosen)],
        blocks: [],
      },
    ]),
  ];
}
