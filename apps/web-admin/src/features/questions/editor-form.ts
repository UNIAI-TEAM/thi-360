import type { AppLocale } from "@thi360/web-kit/preferences";
import { isChildQuestionType, type ChildQuestionType, type KnowledgeRef, type QuestionType } from "@/features/content/types";
import { normalizePrimary } from "@/features/content/knowledge-tree";
import type { SaveChildQuestionRequest, SaveQuestionRequest } from "./editor-types";
import { clozeMarker, isAnswerFormat, type QuestionBody, type QuestionDetail } from "./types";

/**
 * Giá trị biểu mẫu soạn câu hỏi và chuyển đổi qua lại với dữ liệu API.
 *
 * Phần thân theo dạng câu gom vào một `EditorBody` có đủ các mảng của mọi dạng: đường dẫn trường giống nhau ở câu
 * đơn (`body.options`) và câu con của câu chùm (`children.0.body.options`), nên các khối soạn dùng lại được. Khi lưu
 * chỉ lấy phần của dạng đang chọn.
 */

export interface EditorOption {
  id: string;
  content: string;
  correct: boolean;
}

export type StatementAnswer = "" | "TRUE" | "FALSE";

export interface EditorStatement {
  id: string;
  content: string;
  answer: StatementAnswer;
}

export interface EditorBlank {
  id: string;
  /** Đối tượng thay cho chuỗi để `useFieldArray` giữ được khóa của từng dòng. */
  answers: { id: string; value: string }[];
}

/** Mục cột trái của câu Ghép đôi, kèm lựa chọn đúng ở cột phải. */
export interface EditorMatchLeft {
  id: string;
  content: string;
  /** Id lựa chọn đúng ở cột phải; chuỗi rỗng: chưa chọn. */
  rightId: string;
}

export interface EditorMatchRight {
  id: string;
  content: string;
}

/** Một tiêu chí chấm của câu Tự luận (hướng dẫn chấm tay); điểm là chuỗi để giữ đúng điều người dùng gõ ("1,5"). */
export interface EditorCriterion {
  id: string;
  description: string;
  points: string;
}

export interface EditorBody {
  options: EditorOption[];
  /** Một đáp án / Nhiều đáp án: giữ thứ tự phương án khi sinh đề (ô "Giữ thứ tự phương án", spec 2026-11-17 mục 2). */
  keepOptionOrder: boolean;
  /** Đúng/Sai: các ý; cách chấm và điểm đặt ở bước Thiết lập điểm của bài thi (UNI-3061, UNI-3077). */
  statements: EditorStatement[];
  blanks: EditorBlank[];
  /** Ghép đôi: cột trái (kèm đáp án), cột phải (có thể nhiều hơn cột trái). */
  left: EditorMatchLeft[];
  right: EditorMatchRight[];
  /** Ghép đôi: một lựa chọn dùng cho nhiều mục trái (`true`) hay một lần (`false`). */
  reuseRight: boolean;
  /** Tự luận: hướng dẫn chấm (bắt buộc khi Sẵn sàng), tiêu chí chấm (tùy chọn), bài làm mẫu, số chữ gợi ý (rỗng: không giới hạn). */
  gradingGuide: string;
  rubric: EditorCriterion[];
  sampleAnswer: string;
  wordLimit: string;
  /** Trả lời ngắn: hướng dẫn nhập cho học viên. */
  inputHint: string;
  /** Trả lời ngắn: định dạng đáp án (H11); chuỗi rỗng: không đặt. */
  answerFormat: string;
}

export interface EditorChild {
  /** Khóa dòng của biểu mẫu. */
  key: string;
  /** Id câu con đã lưu; `null` với câu con mới. */
  existingId: string | null;
  /** Giữ nguyên dạng gốc khi mở câu chùm đã ngừng dùng; kiểm tra biểu mẫu chặn lưu nếu ngoài `CHILD_QUESTION_TYPES`. */
  type: QuestionType;
  content: string;
  solution: string;
  /** Khối lớp, độ khó riêng của câu con; chuỗi rỗng: kế thừa của bộ. */
  gradeCode: string;
  difficultyCode: string;
  /** `true`: câu con có kiến thức riêng (`knowledge`); `false`: kế thừa của bộ. */
  knowledgeOverride: boolean;
  knowledge: KnowledgeRef[];
  body: EditorBody;
}

export interface QuestionEditorValues {
  type: QuestionType;
  subjectCode: string;
  gradeCode: string;
  difficultyCode: string;
  /** Năng lực (V-ACT); chuỗi rỗng: không gắn. */
  competencyCode: string;
  knowledge: KnowledgeRef[];
  tagCodes: string[];
  /** Đề bài; câu chùm: đoạn dẫn chung. */
  content: string;
  solution: string;
  /** Lỗi sai thường gặp. */
  commonMistakes: string;
  attachmentIds: string[];
  body: EditorBody;
  children: EditorChild[];
}

/** Chỗ trống trong đề bài của câu Điền đáp án (giống dữ liệu mẫu và tệp nhập). */
export const BLANK_MARKER = "___";

export function countBlankMarkers(content: string): number {
  return content.split(BLANK_MARKER).length - 1;
}

/**
 * Tìm vị trí chèn (theo chỉ số chỗ trống `0..n`) khi nội dung đề bài tăng thêm `___`
 * bằng cách đối chiếu tiền tố chung với nội dung trước đó, giúp gõ/dán `___` ở đầu hoặc giữa
 * không làm lệch đáp án của các ô đứng sau.
 */
export function findInsertedBlankIndex(previousContent: string, nextContent: string): number {
  const maxPrefix = Math.min(previousContent.length, nextContent.length);
  let prefixLen = 0;
  while (prefixLen < maxPrefix && previousContent[prefixLen] === nextContent[prefixLen]) {
    prefixLen += 1;
  }
  let keptBefore = 0;
  let cursor = 0;
  while (cursor <= previousContent.length - BLANK_MARKER.length) {
    const found = previousContent.indexOf(BLANK_MARKER, cursor);
    if (found === -1 || found + BLANK_MARKER.length > prefixLen) break;
    keptBefore += 1;
    cursor = found + BLANK_MARKER.length;
  }
  return keptBefore;
}

/** Vị trí bắt đầu của từng `___` (quét trái sang phải như `countBlankMarkers`). */
function blankMarkerStarts(content: string): number[] {
  const starts: number[] = [];
  let found = content.indexOf(BLANK_MARKER);
  while (found !== -1) {
    starts.push(found);
    found = content.indexOf(BLANK_MARKER, found + BLANK_MARKER.length);
  }
  return starts;
}

/**
 * Chiều ngược của `findInsertedBlankIndex`: khi đề bài mất bớt `___` (xóa, cắt, bôi đen rồi xóa, sửa một dấu gạch), trả
 * chỉ số (tính từ 0, tăng dần) của các chỗ trống cũ đã biến mất. Đối chiếu tiền tố chung và hậu tố chung của hai nội dung:
 * chỗ trống nằm trọn trong phần giữ nguyên ở hai đầu được giữ; trong đoạn bị thay, chỗ trống mới còn lại được coi là
 * những chỗ trống đầu của đoạn, phần dư phía sau là phần bị xóa. Không mất chỗ trống nào thì trả mảng rỗng.
 */
export function findRemovedBlankIndices(previousContent: string, nextContent: string): number[] {
  const starts = blankMarkerStarts(previousContent);
  const nextCount = countBlankMarkers(nextContent);
  if (nextCount >= starts.length) return [];
  const maxShared = Math.min(previousContent.length, nextContent.length);
  let prefixLen = 0;
  while (prefixLen < maxShared && previousContent[prefixLen] === nextContent[prefixLen]) prefixLen += 1;
  let suffixLen = 0;
  while (
    suffixLen < maxShared - prefixLen &&
    previousContent[previousContent.length - 1 - suffixLen] === nextContent[nextContent.length - 1 - suffixLen]
  ) {
    suffixLen += 1;
  }
  const changedEnd = previousContent.length - suffixLen;
  const keptBefore = starts.filter((start) => start + BLANK_MARKER.length <= prefixLen).length;
  const keptAfter = starts.filter((start) => start >= changedEnd).length;
  const affected = starts.length - keptBefore - keptAfter;
  const survivors = Math.max(0, nextCount - keptBefore - keptAfter);
  const removed = Math.min(affected - survivors, starts.length - nextCount);
  if (removed <= 0) return [];
  const first = keptBefore + survivors;
  return Array.from({ length: removed }, (_, offset) => first + offset);
}

let rowSequence = 0;
/** Id tạm cho dòng mới trong biểu mẫu; máy chủ giữ hoặc thay khi lưu. */
export function draftRowId(prefix: string): string {
  rowSequence += 1;
  return `new-${prefix}-${rowSequence}`;
}

/** Id này là id tạm của dòng chưa lưu (từ `draftRowId`)? */
export function isDraftRowId(id: string): boolean {
  return id.startsWith("new-");
}

export function emptyOption(): EditorOption {
  return { id: draftRowId("o"), content: "", correct: false };
}

export function emptyStatement(): EditorStatement {
  return { id: draftRowId("s"), content: "", answer: "" };
}

export function emptyBlank(): EditorBlank {
  return { id: draftRowId("b"), answers: [{ id: draftRowId("a"), value: "" }] };
}

export function emptyMatchRight(): EditorMatchRight {
  return { id: draftRowId("mr"), content: "" };
}

export function emptyMatchLeft(rightId = ""): EditorMatchLeft {
  return { id: draftRowId("ml"), content: "", rightId };
}

export function emptyCriterion(points = ""): EditorCriterion {
  return { id: draftRowId("r"), description: "", points };
}

/**
 * Phần thân trống theo dạng: 4 phương án, 2 ý Đúng/Sai, 2 cặp ghép; Điền đáp án thêm ô cùng lúc với chỗ trống. Câu hỏi
 * không mang điểm (UNI-3061): điểm đặt ở bước Thiết lập điểm của bài thi.
 */
export function emptyBody(type: QuestionType): EditorBody {
  const matchRight = type === "MATCHING" ? [emptyMatchRight(), emptyMatchRight()] : [];
  return {
    options:
      type === "SINGLE_CHOICE" || type === "MULTIPLE_CHOICE"
        ? [emptyOption(), emptyOption(), emptyOption(), emptyOption()]
        : [],
    keepOptionOrder: false,
    statements: type === "TRUE_FALSE" ? [emptyStatement(), emptyStatement()] : [],
    blanks: type === "SHORT_ANSWER" ? [emptyBlank()] : [],
    left: matchRight.map((right) => emptyMatchLeft(right.id)),
    right: matchRight,
    reuseRight: false,
    gradingGuide: "",
    rubric: [],
    sampleAnswer: "",
    wordLimit: "",
    inputHint: "",
    answerFormat: "",
  };
}

export function emptyChild(type: ChildQuestionType): EditorChild {
  return {
    key: draftRowId("c"),
    existingId: null,
    type,
    content: "",
    solution: "",
    gradeCode: "",
    difficultyCode: "",
    knowledgeOverride: false,
    knowledge: [],
    body: emptyBody(type),
  };
}

export function emptyEditorValues(type: QuestionType): QuestionEditorValues {
  return {
    type,
    subjectCode: "",
    gradeCode: "",
    difficultyCode: "",
    competencyCode: "",
    knowledge: [],
    tagCodes: [],
    content: "",
    solution: "",
    commonMistakes: "",
    attachmentIds: [],
    body: emptyBody(type),
    children: [],
  };
}

/** 1.5 → "1,5" (vi) hoặc "1.5" (en): cách viết của ô điểm tiêu chí theo ngôn ngữ giao diện. Khi đọc ô, cả hai dấu đều được nhận. */
export function formatPoints(points: number, locale: AppLocale = "vi"): string {
  return locale === "en" ? String(points) : String(points).replace(".", ",");
}

/** "1,5" hoặc "1.5" → 1.5; không phải số thì `NaN`. */
export function parsePoints(value: string): number {
  const normalized = value.trim().replace(",", ".");
  if (!/^\d+(\.\d+)?$/.test(normalized)) return Number.NaN;
  return Number(normalized);
}

/** Dòng đáp án của biểu mẫu; câu Nháp chưa có đáp án vẫn hiện một dòng trống để nhập. */
function answerRows(answers: readonly string[]): { id: string; value: string }[] {
  return (answers.length > 0 ? answers : [""]).map((value) => ({ id: draftRowId("a"), value }));
}

export function bodyToEditor(body: QuestionBody, locale: AppLocale = "vi"): EditorBody {
  const base = emptyBody("QUESTION_SET");
  switch (body.type) {
    case "SINGLE_CHOICE":
      return {
        ...base,
        options: body.options.map((option) => ({ ...option })),
        keepOptionOrder: body.shuffleOptions === false,
      };
    case "MULTIPLE_CHOICE":
      return {
        ...base,
        options: body.options.map((option) => ({ ...option })),
        keepOptionOrder: body.shuffleOptions === false,
      };
    case "TRUE_FALSE":
      return {
        ...base,
        statements: body.statements.map((statement) => ({
          id: statement.id,
          content: statement.content,
          answer: statement.answer ? "TRUE" : "FALSE",
        })),
      };
    case "SHORT_ANSWER":
      return {
        ...base,
        blanks: [
          {
            id: draftRowId("b"),
            answers: answerRows(body.answers),
          },
        ],
        inputHint: body.inputHint ?? "",
        answerFormat: body.answerFormat ?? "",
      };
    case "CLOZE":
      return {
        ...base,
        blanks: body.blanks.map((blank) => ({
          id: blank.id,
          answers: answerRows(blank.answers),
        })),
      };
    case "MATCHING": {
      const rightOf = new Map(body.pairs.map((pair) => [pair.leftId, pair]));
      return {
        ...base,
        left: body.left.map((item) => {
          const pair = rightOf.get(item.id);
          return { id: item.id, content: item.content, rightId: pair?.rightId ?? "" };
        }),
        right: body.right.map((item) => ({ ...item })),
        reuseRight: body.reuseRight,
      };
    }
    case "QUESTION_SET":
      return base;
    case "ESSAY":
      return {
        ...base,
        gradingGuide: body.gradingGuide,
        rubric: body.rubric.map((criterion) => ({
          id: criterion.id,
          description: criterion.description,
          points: formatPoints(criterion.points, locale),
        })),
        sampleAnswer: body.sampleAnswer ?? "",
        wordLimit: body.wordLimit === null ? "" : String(body.wordLimit),
      };
  }
}

export function toEditorValues(question: QuestionDetail, locale: AppLocale = "vi"): QuestionEditorValues {
  return {
    type: question.type,
    subjectCode: question.subjectCode,
    gradeCode: question.gradeCode,
    difficultyCode: question.difficultyCode,
    competencyCode: question.competencyCode ?? "",
    knowledge: normalizePrimary(question.knowledge),
    tagCodes: [...question.tagCodes],
    content: question.body.type === "CLOZE" ? clozeToEditorContent(question.body.passage) : question.content,
    solution: question.solution ?? "",
    commonMistakes: question.commonMistakes ?? "",
    attachmentIds: [...question.attachmentIds],
    body: bodyToEditor(question.body, locale),
    children: question.children.map((child) => {
      const sameKnowledge = sameNodeIds(child.knowledge, question.knowledge);
      return {
        key: child.id,
        existingId: child.id,
        type: child.type,
        content: child.content,
        solution: child.solution ?? "",
        // Máy chủ trả phân loại đã kế thừa: giống câu cha thì hiện là "kế thừa".
        gradeCode: child.gradeCode === question.gradeCode ? "" : child.gradeCode,
        difficultyCode: child.difficultyCode === question.difficultyCode ? "" : child.difficultyCode,
        knowledgeOverride: !sameKnowledge,
        knowledge: sameKnowledge ? [] : normalizePrimary(child.knowledge),
        body: bodyToEditor(child.body, locale),
      };
    }),
  };
}

function trimmed(value: string): string {
  return value.trim();
}

const CLOZE_MARKER_RE = /\[\[[^\]]+\]\]/g;

/** Ngữ liệu Điền khuyết (`[[b1]]`) sang đề bài của trình soạn (`___`). */
export function clozeToEditorContent(passage: string): string {
  return passage.replace(CLOZE_MARKER_RE, BLANK_MARKER);
}

/** Đề bài của trình soạn (`___`) sang ngữ liệu Điền khuyết: chỗ trống thứ n thành `[[id của ô n]]`. */
export function clozePassage(content: string, blankIds: readonly string[]): string {
  let index = 0;
  return content.split(BLANK_MARKER).reduce((text, part, position) => {
    if (position === 0) return part;
    const id = blankIds[index++];
    return `${text}${id === undefined ? BLANK_MARKER : clozeMarker(id)}${part}`;
  }, "");
}

/**
 * Phần thân gửi lên theo dạng câu. Không mang điểm (UNI-3061: máy chủ trả 422 `QUESTION_POINTS_REMOVED` khi còn gửi điểm
 * của ý, ô, cặp hay bảng điểm); điểm tiêu chí Tự luận là hướng dẫn chấm tay nên vẫn gửi.
 */
export function editorToBody(type: QuestionType, body: EditorBody, content: string): QuestionBody {
  switch (type) {
    case "SINGLE_CHOICE":
      return {
        type,
        options: body.options.map((option) => ({ id: option.id, content: trimmed(option.content), correct: option.correct })),
        // Chỉ gửi khi giữ thứ tự: thiếu hoặc `true` nghĩa là đảo như cũ.
        ...(body.keepOptionOrder ? { shuffleOptions: false } : {}),
      };
    case "MULTIPLE_CHOICE":
      return {
        type,
        options: body.options.map((option) => ({ id: option.id, content: trimmed(option.content), correct: option.correct })),
        ...(body.keepOptionOrder ? { shuffleOptions: false } : {}),
      };
    case "TRUE_FALSE":
      return {
        type,
        statements: body.statements.map((statement) => ({
          id: statement.id,
          content: trimmed(statement.content),
          answer: statement.answer === "TRUE",
        })),
      };
    case "SHORT_ANSWER":
      return {
        type,
        answers: (body.blanks[0]?.answers ?? []).map((answer) => trimmed(answer.value)).filter(Boolean),
        inputHint: trimmed(body.inputHint) || null,
        // Chỉ gửi khi đã đặt: thiếu nghĩa là chưa đặt định dạng (PUT thay cả thân câu, nên thiếu cũng là xóa).
        ...(isAnswerFormat(body.answerFormat) ? { answerFormat: body.answerFormat } : {}),
      };
    case "CLOZE":
      return {
        type,
        passage: clozePassage(content, body.blanks.map((blank) => blank.id)),
        blanks: body.blanks.map((blank) => ({
          id: blank.id,
          answers: blank.answers.map((answer) => trimmed(answer.value)).filter(Boolean),
        })),
      };
    case "MATCHING":
      return {
        type,
        left: body.left.map((item) => ({ id: item.id, content: trimmed(item.content) })),
        right: body.right.map((item) => ({ id: item.id, content: trimmed(item.content) })),
        pairs: body.left
          .filter((item) => item.rightId)
          .map((item) => ({ leftId: item.id, rightId: item.rightId })),
        reuseRight: body.reuseRight,
      };
    case "QUESTION_SET":
      return { type, passage: trimmed(content), childIds: [] };
    case "ESSAY": {
      const wordLimit = Number.parseInt(body.wordLimit.trim(), 10);
      return {
        type,
        gradingGuide: trimmed(body.gradingGuide),
        rubric: body.rubric.map((criterion) => ({
          id: criterion.id,
          description: trimmed(criterion.description),
          points: parsePoints(criterion.points),
        })),
        sampleAnswer: trimmed(body.sampleAnswer) || null,
        wordLimit: Number.isInteger(wordLimit) && wordLimit > 0 ? wordLimit : null,
      };
    }
  }
}

/** Làm tròn điểm tới 3 chữ số thập phân (0,125). */
export function roundPoints(value: number): number {
  return Math.round(value * 1000) / 1000;
}

function sameNodeIds(left: readonly { nodeId: string }[], right: readonly { nodeId: string }[]): boolean {
  const ids = new Set(right.map((ref) => ref.nodeId));
  return left.length === right.length && left.every((ref) => ids.has(ref.nodeId));
}

/** Tổng điểm các tiêu chí chấm có điểm hợp lệ. */
export function rubricTotal(rubric: readonly Pick<EditorCriterion, "points">[]): number {
  return roundPoints(
    rubric.reduce((sum, criterion) => {
      const points = parsePoints(criterion.points);
      return Number.isFinite(points) ? sum + points : sum;
    }, 0),
  );
}

function toChildRequest(child: EditorChild): SaveChildQuestionRequest {
  if (!isChildQuestionType(child.type)) {
    throw new Error(`Unsupported set child question type: ${child.type}`);
  }
  return {
    id: child.existingId,
    type: child.type,
    content: trimmed(child.content),
    body: editorToBody(child.type, child.body, child.content),
    solution: trimmed(child.solution) || null,
    gradeCode: child.gradeCode || null,
    difficultyCode: child.difficultyCode || null,
    knowledgeIds: child.knowledgeOverride ? child.knowledge.map((ref) => ref.nodeId) : null,
  };
}

/** Giá trị đã qua kiểm tra → thân yêu cầu lưu. */
export function toSaveRequest(values: QuestionEditorValues): SaveQuestionRequest {
  const isSet = values.type === "QUESTION_SET";
  const children = isSet ? values.children.map(toChildRequest) : [];
  return {
    type: values.type,
    subjectCode: values.subjectCode,
    gradeCode: values.gradeCode,
    difficultyCode: values.difficultyCode,
    competencyCode: values.competencyCode || null,
    knowledge: normalizePrimary(values.knowledge),
    tagCodes: [...values.tagCodes],
    content:
      values.type === "CLOZE"
        ? clozePassage(trimmed(values.content), values.body.blanks.map((blank) => blank.id))
        : trimmed(values.content),
    solution: isSet ? null : trimmed(values.solution) || null,
    commonMistakes: trimmed(values.commonMistakes) || null,
    attachmentIds: [...values.attachmentIds],
    body: editorToBody(values.type, values.body, values.content),
    children,
  };
}

/** Bỏ chỗ trống thứ `index` (tính từ 0) khỏi đề bài; không có thì giữ nguyên. */
export function removeBlankMarker(content: string, index: number): string {
  let start = -1;
  let from = 0;
  for (let found = 0; found <= index; found += 1) {
    start = content.indexOf(BLANK_MARKER, from);
    if (start === -1) return content;
    from = start + BLANK_MARKER.length;
  }
  return content.slice(0, start) + content.slice(start + BLANK_MARKER.length);
}
