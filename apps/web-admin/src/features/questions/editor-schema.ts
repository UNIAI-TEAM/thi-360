import { z } from "zod";
import { isChildQuestionType, QUESTION_TYPES } from "@/features/content/types";
import { questionHtmlText } from "@thi360/ui/rich-text";
import { countBlankMarkers, parsePoints, type EditorBody, type QuestionEditorValues } from "./editor-form";

/**
 * Kiểm tra biểu mẫu soạn câu hỏi (react-hook-form + zod). Thông báo lỗi là **khóa dịch** dưới
 * `questions.editor.errors.*` (DESIGN.md 5.13: lưu mã, dịch lúc hiển thị).
 *
 * Quy tắc theo bản vẽ và UniNote PBI-03:
 * - Bắt buộc: môn, khối, mức độ, kiến thức (bản vẽ đánh dấu *), đề bài, đáp án theo dạng câu.
 * - Câu hỏi không mang điểm (UNI-3061): điểm đặt ở bước Thiết lập điểm của bài thi.
 * - Trắc nghiệm 1 đáp án: ít nhất 2 phương án, đúng một phương án đúng.
 * - Trắc nghiệm nhiều đáp án: ít nhất 2 phương án, ít nhất một phương án đúng.
 * - Đúng/Sai: ít nhất 2 ý, mỗi ý chọn Đúng hoặc Sai.
 * - Trả lời ngắn: ít nhất một đáp án. Điền khuyết: ít nhất 1 ô, mỗi ô có ít nhất một đáp án, số chỗ trống `___` trong đề
 *   bài bằng số ô. Ghép đôi: ít nhất 1 mục trái, mỗi mục có nhãn và lựa chọn đúng; lựa chọn thừa không rỗng.
 * - Câu chùm: đoạn dẫn chung, ít nhất 2 câu con, mỗi câu con hợp lệ theo dạng của nó.
 * - Tự luận: hướng dẫn chấm bắt buộc; tiêu chí chấm tùy chọn, có thì mỗi tiêu chí có mô tả và điểm lớn hơn 0 (hướng
 *   dẫn chấm tay, D20); số chữ gợi ý (nếu có) là số nguyên dương.
 */

export const ANSWER_MAX = 200;
export const MIN_OPTIONS = 2;
export const MIN_STATEMENTS = 2;
export const MIN_CHILDREN = 2;

export type EditorErrorKey =
  | "subjectRequired"
  | "gradeRequired"
  | "difficultyRequired"
  | "knowledgeRequired"
  | "contentRequired"
  | "passageRequired"
  | "optionsMin"
  | "optionRequired"
  | "singleCorrectRequired"
  | "multipleCorrectRequired"
  | "statementsMin"
  | "statementRequired"
  | "statementAnswerRequired"
  | "blanksMin"
  | "blankAnswerRequired"
  | "answerMax"
  | "blankCountMismatch"
  | "matchLeftMin"
  | "matchLeftRequired"
  | "matchRightRequired"
  | "matchAnswerRequired"
  | "matchRightReused"
  | "childKnowledgeRequired"
  | "childrenMin"
  | "childContentRequired"
  | "childTypeUnsupported"
  | "gradingGuideRequired"
  | "criterionRequired"
  | "criterionPointsInvalid"
  | "wordLimitInvalid";

export interface EditorIssue {
  path: (string | number)[];
  message: EditorErrorKey;
}

const blank = (value: string) => value.trim().length === 0;

/** Ô HTML trống: không còn chữ nào và không có ảnh — mirror `isBlankHtml` của backend (`<p></p>` cũng là trống). */
const blankHtml = (value: string) => questionHtmlText(value).trim() === "" && !/<img\b/i.test(value);

/** Kiểm tra phần thân theo dạng câu; `prefix` là đường dẫn tới `body` (câu đơn hoặc câu con). */
export function validateBody(
  type: QuestionEditorValues["type"],
  body: EditorBody,
  content: string,
  prefix: (string | number)[],
  issues: EditorIssue[],
): void {
  switch (type) {
    case "SINGLE_CHOICE":
    case "MULTIPLE_CHOICE": {
      body.options.forEach((option, index) => {
        if (blankHtml(option.content)) issues.push({ path: [...prefix, "options", index, "content"], message: "optionRequired" });
      });
      const correct = body.options.filter((option) => option.correct).length;
      if (body.options.length < MIN_OPTIONS) issues.push({ path: [...prefix, "options"], message: "optionsMin" });
      else if (type === "SINGLE_CHOICE" && correct !== 1) {
        issues.push({ path: [...prefix, "options"], message: "singleCorrectRequired" });
      } else if (type === "MULTIPLE_CHOICE" && correct < 1) {
        issues.push({ path: [...prefix, "options"], message: "multipleCorrectRequired" });
      }
      return;
    }
    case "TRUE_FALSE": {
      body.statements.forEach((statement, index) => {
        if (blankHtml(statement.content)) {
          issues.push({ path: [...prefix, "statements", index, "content"], message: "statementRequired" });
        }
        if (statement.answer === "") {
          issues.push({ path: [...prefix, "statements", index, "answer"], message: "statementAnswerRequired" });
        }
      });
      if (body.statements.length < MIN_STATEMENTS) {
        issues.push({ path: [...prefix, "statements"], message: "statementsMin" });
      }
      return;
    }
    case "SHORT_ANSWER": {
      const answers = body.blanks[0]?.answers ?? [];
      if (answers.every((answer) => blank(answer.value))) {
        issues.push({ path: [...prefix, "blanks", 0, "answers"], message: "blankAnswerRequired" });
      }
      answers.forEach((answer, answerIndex) => {
        if (answer.value.length > ANSWER_MAX) {
          issues.push({ path: [...prefix, "blanks", 0, "answers", answerIndex, "value"], message: "answerMax" });
        }
      });
      return;
    }
    case "CLOZE": {
      body.blanks.forEach((entry, index) => {
        if (entry.answers.every((answer) => blank(answer.value))) {
          issues.push({ path: [...prefix, "blanks", index, "answers"], message: "blankAnswerRequired" });
        }
        entry.answers.forEach((answer, answerIndex) => {
          if (answer.value.length > ANSWER_MAX) {
            issues.push({ path: [...prefix, "blanks", index, "answers", answerIndex, "value"], message: "answerMax" });
          }
        });
      });
      if (body.blanks.length < 1) issues.push({ path: [...prefix, "blanks"], message: "blanksMin" });
      else if (countBlankMarkers(content) !== body.blanks.length) {
        issues.push({ path: [...prefix, "blanks"], message: "blankCountMismatch" });
      }
      return;
    }
    case "MATCHING": {
      const rightIds = new Set(body.right.map((item) => item.id));
      const used = new Set<string>();
      body.left.forEach((item, index) => {
        const at = [...prefix, "left", index];
        if (blankHtml(item.content)) issues.push({ path: [...at, "content"], message: "matchLeftRequired" });
        if (!item.rightId || !rightIds.has(item.rightId)) {
          issues.push({ path: [...at, "rightId"], message: "matchAnswerRequired" });
        } else {
          if (!body.reuseRight && used.has(item.rightId)) issues.push({ path: [...at, "rightId"], message: "matchRightReused" });
          used.add(item.rightId);
        }
      });
      body.right.forEach((item, index) => {
        const at = [...prefix, "right", index, "content"];
        if (blankHtml(item.content)) issues.push({ path: at, message: "matchRightRequired" });
      });
      if (body.left.length < 1) issues.push({ path: [...prefix, "left"], message: "matchLeftMin" });
      return;
    }
    case "QUESTION_SET":
      return;
    case "ESSAY": {
      if (blankHtml(body.gradingGuide)) issues.push({ path: [...prefix, "gradingGuide"], message: "gradingGuideRequired" });
      body.rubric.forEach((criterion, index) => {
        const at = [...prefix, "rubric", index];
        if (blankHtml(criterion.description)) issues.push({ path: [...at, "description"], message: "criterionRequired" });
        const value = parsePoints(criterion.points);
        if (!Number.isFinite(value) || value <= 0) issues.push({ path: [...at, "points"], message: "criterionPointsInvalid" });
      });
      const wordLimit = body.wordLimit.trim();
      if (wordLimit && (!/^\d+$/.test(wordLimit) || Number(wordLimit) <= 0)) {
        issues.push({ path: [...prefix, "wordLimit"], message: "wordLimitInvalid" });
      }
      return;
    }
  }
}

/** Mọi lỗi của biểu mẫu, theo thứ tự trên màn hình. Rỗng khi hợp lệ. */
export function validateQuestionEditor(values: QuestionEditorValues): EditorIssue[] {
  const issues: EditorIssue[] = [];
  const isSet = values.type === "QUESTION_SET";
  if (blank(values.subjectCode)) issues.push({ path: ["subjectCode"], message: "subjectRequired" });
  if (blank(values.gradeCode)) issues.push({ path: ["gradeCode"], message: "gradeRequired" });
  if (blank(values.difficultyCode)) issues.push({ path: ["difficultyCode"], message: "difficultyRequired" });
  if (values.knowledge.length === 0) issues.push({ path: ["knowledge"], message: "knowledgeRequired" });

  if (blankHtml(values.content)) issues.push({ path: ["content"], message: isSet ? "passageRequired" : "contentRequired" });

  validateBody(values.type, values.body, values.content, ["body"], issues);

  if (isSet) {
    values.children.forEach((child, index) => {
      const prefix = ["children", index];
      if (!isChildQuestionType(child.type)) {
        issues.push({ path: [...prefix, "type"], message: "childTypeUnsupported" });
        return;
      }
      if (blankHtml(child.content)) issues.push({ path: [...prefix, "content"], message: "childContentRequired" });
      validateBody(child.type, child.body, child.content, [...prefix, "body"], issues);
      if (child.knowledgeOverride && child.knowledge.length === 0) {
        issues.push({ path: [...prefix, "knowledge"], message: "childKnowledgeRequired" });
      }
    });
    if (values.children.length < MIN_CHILDREN) issues.push({ path: ["children"], message: "childrenMin" });
  }
  return issues;
}

const optionSchema = z.object({ id: z.string(), content: z.string(), correct: z.boolean() });
const statementAnswerSchema = z.preprocess(
  (value) => (value == null ? "" : value),
  z.enum(["", "TRUE", "FALSE"], { error: "statementAnswerRequired" }),
) as z.ZodType<"" | "TRUE" | "FALSE", "" | "TRUE" | "FALSE">;
const bodySchema = z.object({
  options: z.array(optionSchema),
  keepOptionOrder: z.boolean(),
  statements: z.array(
    z.object({ id: z.string(), content: z.string(), answer: statementAnswerSchema }),
  ),
  blanks: z.array(
    z.object({ id: z.string(), answers: z.array(z.object({ id: z.string(), value: z.string() })) }),
  ),
  left: z.array(z.object({ id: z.string(), content: z.string(), rightId: z.string() })),
  right: z.array(z.object({ id: z.string(), content: z.string() })),
  reuseRight: z.boolean(),
  gradingGuide: z.string(),
  inputHint: z.string(),
  answerFormat: z.string(),
  rubric: z.array(z.object({ id: z.string(), description: z.string(), points: z.string() })),
  sampleAnswer: z.string(),
  wordLimit: z.string(),
});

/** Lược đồ của biểu mẫu: kiểu dữ liệu ở `z.object`, quy tắc nghiệp vụ trong `validateQuestionEditor`. */
export const questionEditorSchema = z
  .object({
    type: z.enum(QUESTION_TYPES),
    subjectCode: z.string(),
    gradeCode: z.string(),
    difficultyCode: z.string(),
    competencyCode: z.string(),
    knowledge: z.array(z.object({ nodeId: z.string(), code: z.string(), name: z.string(), primary: z.boolean() })),
    tagCodes: z.array(z.string()),
    content: z.string(),
    solution: z.string(),
    commonMistakes: z.string(),
    attachmentIds: z.array(z.string()),
    body: bodySchema,
    children: z.array(
      z.object({
        key: z.string(),
        existingId: z.string().nullable(),
        type: z.enum(QUESTION_TYPES),
        content: z.string(),
        solution: z.string(),
        gradeCode: z.string(),
        difficultyCode: z.string(),
        knowledgeOverride: z.boolean(),
        knowledge: z.array(z.object({ nodeId: z.string(), code: z.string(), name: z.string(), primary: z.boolean() })),
        body: bodySchema,
      }),
    ),
  })
  .superRefine((values, ctx) => {
    for (const issue of validateQuestionEditor(values)) {
      ctx.addIssue({ code: "custom", path: issue.path, message: issue.message });
    }
  }) satisfies z.ZodType<QuestionEditorValues>;
