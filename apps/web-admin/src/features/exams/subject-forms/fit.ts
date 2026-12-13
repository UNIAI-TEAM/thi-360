import { mapidViewMode } from "../mapid-rules";
import type { BlockMatrix, ExamSection, KnowledgeScope, QuestionBlock, TopicQuota } from "../types";
import type { SubjectFormEntry } from "./registry";

export type FitReason =
  | "COMBINED_MATRIX"
  /** Nhóm có số câu để trống ("lấy phần còn lại"). */
  | "COUNT_NULL"
  | "PERCENT_ENTRY"
  /** Đơn vị đếm khác `QUESTION` ở phân bố Bắt buộc. */
  | "COUNT_BASIS"
  | "GRADE_REQUIRED_HIDDEN"
  /** MT: hai nhóm cùng vai trò. */
  | "ROLE_DUPLICATE"
  /** MT: nhóm có dạng khác ba vai trò (câu đơn, câu chùm, điền đáp án). */
  | "ROLE_UNKNOWN"
  /** MT: nhóm có ma trận riêng. */
  | "BLOCK_MATRIX"
  | "BLOCK_TOPIC_QUOTAS"
  /** MT: nhóm có điều kiện vị trí câu con. */
  | "POSITION_CONDITION"
  /** MT: nhóm có điều kiện từng chùm. */
  | "SET_CONDITION"
  /** MT: nhóm có phạm vi MAPID cũ chưa chuyển, có nhãn riêng ở nơi không có ô, hoặc nhóm đơn V-ACT có năng lực riêng. */
  | "BLOCK_SCOPE_OR_TAGS"
  /** MT: `answerQuotas` không thuộc một trong ba dạng. */
  | "ANSWER_QUOTAS_SHAPE"
  /** Nhóm chùm cỡ cố định có `setCount` ≤ 0 hoặc số câu khác số chùm × cỡ chùm. */
  | "SET_SIZE_MISMATCH"
  /** DS: nhóm có điều kiện mà màn sửa dòng không có mục tương ứng. */
  | "ROW_CONDITION_UNSUPPORTED"
  /** MT: mục có phân bố theo năng lực (V-ACT Tư duy khoa học đề cũ, uniworkos 1767); MT không có ô năng lực. */
  | "COMPETENCY_MATRIX"
  /** MT: bản lưu theo cách khai riêng của TSA trước UNI-3060 (dòng theo vị trí hoặc theo tỷ lệ, chùm trong khoảng, bảng chuyên đề × mức độ). */
  | "KIND_LAYOUT";

export type FitResult = { fits: true } | { fits: false; reason: FitReason };

export interface FitContext {
  kindCode: string;
  subjectCode: string;
}

const FITS: FitResult = { fits: true };

const CHILD_CONDITION_PAIRS: readonly string[] = ["SP2E:ANH", "VSAT:ANH"];

const unfit = (reason: FitReason): FitResult => ({ fits: false, reason });

function hasOwnScope(scope: KnowledgeScope | null): boolean {
  return scope !== null && (scope.nodeIds.length > 0 || (scope.competencyCodes?.length ?? 0) > 0);
}

/** Chiều đã khai (mảng không rỗng) của ma trận và mức của nó; `REQUIRED` khi không ghi. */
function requiredDimensions(matrix: BlockMatrix): { grade: boolean; difficulty: boolean } {
  const combined = matrix.mode === "COMBINED";
  const declaredGrade = combined ? matrix.cells.length > 0 : matrix.byGrade.length > 0;
  const declaredDifficulty = combined ? matrix.cells.length > 0 : matrix.byDifficulty.length > 0;
  const gradeRequired = (matrix.gradeEnforcement ?? "REQUIRED") === "REQUIRED";
  const difficultyRequired = combined ? gradeRequired : (matrix.difficultyEnforcement ?? "REQUIRED") === "REQUIRED";
  return { grade: declaredGrade && gradeRequired, difficulty: declaredDifficulty && difficultyRequired };
}

function matrixReason(matrix: BlockMatrix | null, entry: SubjectFormEntry, blockLevel: boolean): FitReason | null {
  if (!matrix) return null;
  if (matrix.mode === "COMBINED" && (entry.combinedMatrix === "NONE" || blockLevel)) return "COMBINED_MATRIX";
  if (matrix.unit === "PERCENT" && entry.percentEntry === "NONE") return "PERCENT_ENTRY";
  const required = requiredDimensions(matrix);
  if ((matrix.basis ?? "QUESTION") !== "QUESTION" && (required.grade || required.difficulty)) return "COUNT_BASIS";
  if (entry.form === "ROWS" && entry.hideGrade && required.grade) return "GRADE_REQUIRED_HIDDEN";
  return null;
}

function topicQuotaReason(quotas: readonly TopicQuota[] | undefined, entry: SubjectFormEntry): FitReason | null {
  for (const quota of quotas ?? []) {
    const required = quota.enforcement === "REQUIRED";
    if (quota.percent != null && entry.percentEntry === "NONE") return "PERCENT_ENTRY";
    if (required && (quota.basis ?? "QUESTION") !== "QUESTION") return "COUNT_BASIS";
    if (required && entry.hideGrade && (quota.gradeCodes?.length ?? 0) > 0) return "GRADE_REQUIRED_HIDDEN";
  }
  return null;
}

function commonReason(section: ExamSection, entry: SubjectFormEntry): FitReason | null {
  const sectionReason = matrixReason(section.matrix, entry, false) ?? topicQuotaReason(section.topicQuotas, entry);
  if (sectionReason) return sectionReason;
  if (section.answerQuotas?.unit === "PERCENT" && entry.percentEntry === "NONE") return "PERCENT_ENTRY";
  for (const block of section.blocks) {
    if (block.questionCount === null && block.questionPercent === undefined) return "COUNT_NULL";
    const reason = matrixReason(block.matrix, entry, true) ?? topicQuotaReason(block.topicQuotas, entry);
    if (reason) return reason;
  }
  return null;
}

function setSizeMismatch(block: QuestionBlock): boolean {
  if (block.questionType !== "QUESTION_SET" || (block.setCount === null && block.setSize === null)) return false;
  const count = block.setCount ?? 0;
  return count <= 0 || (block.setSize ?? 0) <= 0 || block.questionCount !== count * (block.setSize ?? 0);
}

const ANSWER_QUOTA_TYPES: readonly string[] = [
  "SINGLE_CHOICE",
  "QUESTION_SET",
  "SHORT_ANSWER",
  "TRUE_FALSE",
  "MULTIPLE_CHOICE",
  "CLOZE",
  "MATCHING",
  "ESSAY",
];

/** `answerQuotas` trống hoặc gồm các loại câu hợp lệ của bảng thành phần v3, mỗi loại tối đa một dòng. */
function answerQuotasFit(section: ExamSection): boolean {
  const items = section.answerQuotas?.items ?? [];
  const types = items.map((item) => item.answerType);
  return types.every((type) => ANSWER_QUOTA_TYPES.includes(type)) && new Set(types).size === types.length;
}

/** Các trường MT không có ô: giữ nguyên khi mở bằng màn đầy đủ để không mất dữ liệu. */
function kindLayoutOf(section: ExamSection): boolean {
  if (section.layoutMode === "POSITION" || (section.topicMatrix?.length ?? 0) > 0) return true;
  return section.blocks.some(
    (block) => block.positionRow === true || (block.questionPercent ?? null) !== null || block.setCountRange != null || block.setSizeRange != null,
  );
}

function matrixFormReason(section: ExamSection, entry: SubjectFormEntry, context: FitContext): FitReason | null {
  if (kindLayoutOf(section)) return "KIND_LAYOUT";
  // Chỉ bỏ qua phạm vi/chỉ tiêu riêng cấp nhóm khi môn thực sự ở chế độ quy tắc MAPID (mapidViewMode !== null);
  // dữ liệu cũ chưa chuyển đổi hoặc có tag nguồn khi không có khung Nguồn chùm phải rơi về MD để xem/sửa được.
  const inMapidMode = mapidViewMode(section) !== null;
  if ((section.matrix?.byCompetency?.length ?? 0) > 0) return "COMPETENCY_MATRIX";
  let setTagSignature: string | null = null;
  for (const block of section.blocks) {
    const isSet = block.questionType === "QUESTION_SET";
    if (block.matrix !== null) return "BLOCK_MATRIX";
    if (!inMapidMode && (block.topicQuotas?.length ?? 0) > 0) return "BLOCK_TOPIC_QUOTAS";
    if ((block.childConditions?.length ?? 0) > 0) return "POSITION_CONDITION";
    if ((block.slots?.length ?? 0) > 0) return "SET_CONDITION";
    if ((!isSet || !entry.setSource) && block.tagCodes.length > 0) return "BLOCK_SCOPE_OR_TAGS";
    // Nguồn chùm của MT dùng một tập nhãn chung cho mọi dòng chùm đang bật; nếu các dòng chùm có tập nhãn khác nhau, mở MD để giữ đúng từng dòng.
    if (isSet && entry.setSource) {
      const signature = [...new Set(block.tagCodes)].sort().join("\0");
      if (setTagSignature !== null && setTagSignature !== signature) return "BLOCK_SCOPE_OR_TAGS";
      setTagSignature = signature;
    }
    // V-ACT: MT không có ô năng lực riêng của nhóm đơn, mở MD để xem và sửa được.
    if (context.kindCode === "VACT" && !isSet && (block.knowledgeScope?.competencyCodes?.length ?? 0) > 0) return "BLOCK_SCOPE_OR_TAGS";
    if (!inMapidMode && hasOwnScope(block.knowledgeScope)) return "BLOCK_SCOPE_OR_TAGS";
  }
  if (!answerQuotasFit(section)) return "ANSWER_QUOTAS_SHAPE";
  if (section.blocks.some(setSizeMismatch)) return "SET_SIZE_MISMATCH";
  return null;
}

function hasCompetencyMatrix(section: ExamSection): boolean {
  return (section.matrix?.byCompetency?.length ?? 0) > 0 || section.blocks.some((block) => (block.matrix?.byCompetency?.length ?? 0) > 0);
}

function rowsFormReason(section: ExamSection, context: FitContext): FitReason | null {
  const childAllowed = CHILD_CONDITION_PAIRS.includes(`${context.kindCode}:${context.subjectCode}`);
  if (!childAllowed && section.blocks.some((block) => (block.childConditions?.length ?? 0) > 0)) return "ROW_CONDITION_UNSUPPORTED";
  if (hasCompetencyMatrix(section)) return "ROW_CONDITION_UNSUPPORTED";
  return section.blocks.some(setSizeMismatch) ? "SET_SIZE_MISMATCH" : null;
}

export function fitsForm(section: ExamSection, entry: SubjectFormEntry, context: FitContext): FitResult {
  const reason = commonReason(section, entry) ?? (entry.form === "MATRIX" ? matrixFormReason(section, entry, context) : rowsFormReason(section, context));
  return reason ? unfit(reason) : FITS;
}
