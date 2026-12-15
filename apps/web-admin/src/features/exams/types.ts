import type { components } from "@thi360/api-client";
import type {
  ExamBuildMode,
  ExamScope,
  ExamTiming,
  MultipleChoiceRule,
  PersonRef,
  PracticeScoring,
  QuestionType,
  TrueFalseMethod,
} from "@/features/content/types";
import type { ApiPage } from "@/lib/api/page";

export type { ExamBuildMode, ExamScope, ExamTiming, PracticeScoring } from "@/features/content/types";

type Schema = components["schemas"];

export type ExamKind = string;
export const EXAM_KINDS = ["HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT", "TSA"] as const;
export type ExamNavigationMode = "SEQUENTIAL" | "FREE";
export type ExamStatus = "DRAFT" | "PUBLISHED" | "DISCONTINUED";
export type ExamCheckStatus = "UNCHECKED" | "VALID" | "INVALID" | "NEEDS_RECHECK";
export type ExamDeleteBlockReason =
  | "EXAM_DELETE_PUBLISHED"
  | "EXAM_DELETE_HAS_ATTEMPTS"
  | "EXAM_DELETE_HAS_ORDERS"
  | "EXAM_DELETE_ASSIGNED_TO_CLASS"
  | "EXAM_DELETE_IN_BUNDLE";

export interface ExamCheckSummary {
  status: ExamCheckStatus;
  issueCount: number;
  checkedAt: string | null;
}

export type ExamChoiceOptionKind = "SUBJECT" | "SUBJECT_CHOICE" | "BRANCH" | "COMBINATION";

export interface ExamChoiceOption {
  kind: ExamChoiceOptionKind;
  code: string | null;
  nameVi: string | null;
  nameEn: string | null;
  chooseSubjects: number | null;
  combinationCount: number | null;
}

export interface ExamChoicePart {
  partId: string | null;
  partOrder: number;
  options: ExamChoiceOption[];
}

export interface ExamSummary {
  id: string;
  code: string;
  name: string;
  kind: ExamKind;
  scope: ExamScope;
  status: ExamStatus;
  revision: number;
  servingVersion: number | null;
  hasUnpublishedChanges: boolean;
  totalQuestions: number;
  durationMinutes: number;
  combinationCount: number;
  choiceParts: ExamChoicePart[];
  /** Phần đầu tiên của bài Theo phần; dùng `partCodes`. */
  partCode: string | null;
  /** Các phần của bài Theo phần theo thứ tự cấu trúc (UNI-3060); rỗng với phạm vi khác. */
  partCodes: string[];
  subjectCode: string | null;
  timing: ExamTiming;
  maxScore: number | null;
  referenceMax: number | null;
  practiceScoring: PracticeScoring;
  hasEssay: boolean;
  check: ExamCheckSummary;
  attemptCount: number;
  updatedAt: string;
  updatedBy: PersonRef;
  deletable: boolean;
  deleteBlockReason: ExamDeleteBlockReason | null;
}

export interface KnowledgeScope {
  nodeIds: string[];
  competencyCodes?: string[];
  everyChildInScope?: boolean;
}

export interface BlockSlot {
  index: number;
  knowledgeScope?: KnowledgeScope | null;
  tagCodes?: string[];
}

export type ItemShape = Schema["ItemShape"];
export type DisplaySegment = Schema["DisplaySegment"];
export type ExamOverviewRow = Schema["ExamOverviewRow"];
export type DuplicateExamRequest = Schema["DuplicateExamRequest"];
export type CountRange = Required<Schema["CountRange"]>;
export type UnresolvedNode = Required<Schema["UnresolvedNode"]>;
export type ExamKindStructureRules = Schema["ExamKindStructureRules"];
export type MatrixCell = Required<Schema["MatrixCell"]>;
export type MatrixDimensionValue = Required<Schema["MatrixDimensionValue"]>;

export interface ChildCondition {
  from: number;
  to: number;
  nodeIds: string[];
  answerType?: QuestionType;
  itemShape?: ItemShape;
  difficultyCode?: string;
  label?: string;
}

export type MatrixMode = "COMBINED" | "SEPARATE";
export type MatrixUnit = "COUNT" | "PERCENT";
export type QuotaEnforcement = "REQUIRED" | "REFERENCE";
export type QuotaBasis = "QUESTION" | "PROMPT" | "POINTS";

export interface BlockMatrix {
  mode: MatrixMode;
  unit: MatrixUnit;
  cells: MatrixCell[];
  byGrade: MatrixDimensionValue[];
  byDifficulty: MatrixDimensionValue[];
  byCompetency?: MatrixDimensionValue[];
  gradeEnforcement?: QuotaEnforcement;
  difficultyEnforcement?: QuotaEnforcement;
  basis?: QuotaBasis;
}

export interface TopicQuota {
  id: string;
  name: string;
  nodeIds: string[];
  count: number;
  percent?: number | null;
  gradeCodes?: string[];
  difficultyCodes?: string[];
  enforcement: QuotaEnforcement;
  basis?: QuotaBasis;
  groupIds?: string[];
}

export interface ExamQuota {
  id: string;
  name: string;
  dimension: "GRADE" | "DIFFICULTY";
  buckets: Array<{ codes: string[]; count?: number | null; percent?: number | null }>;
  basis: QuotaBasis;
  enforcement: QuotaEnforcement;
  subjectCodes?: string[];
  excludeSubjectCodes?: string[];
}

export interface BlockExpectedScoring {
  trueFalseMethod?: TrueFalseMethod;
  trueFalseTable?: number[];
  multipleChoiceRule?: MultipleChoiceRule;
}

export interface QuestionBlock {
  id: string;
  name: string;
  questionType: QuestionType | null;
  /** `null` = "lấy phần còn lại" của môn có số câu thay đổi (ví dụ HSA Khoa học). */
  questionCount: number | null;
  setCount: number | null;
  setSize: number | null;
  requiredPointsPerQuestion: number | null;
  knowledgeScope: KnowledgeScope | null;
  tagCodes: string[];
  matrix: BlockMatrix | null;
  childAnswerType: QuestionType | null;
  templateGroupCode: string | null;
  answerTypeLocked: boolean;
  expectedScoring?: BlockExpectedScoring;
  shuffleUnits?: boolean;
  shuffleEditable?: boolean;
  slots?: BlockSlot[];
  childConditions?: ChildCondition[];
  itemShape?: ItemShape | null;
  answerFormats?: string[];
  /** Chỉ có ở phản hồi; không gửi lại khi lưu cấu trúc. */
  positionRange?: { from: number; to: number } | null;
  topicQuotas?: TopicQuota[];
  /** Số câu của dòng theo tỷ lệ của mục tiêu môn (R-3); dòng có trường này không có `questionCount`. */
  questionPercent?: number;
  setCountRange?: CountRange;
  setSizeRange?: CountRange;
  positionRow?: boolean;
  topicLabel?: string;
}

export type AnswerFormat = NonNullable<Schema["AnswerQuota"]["answerFormats"]>[number];
export type AnswerQuotaOperator = NonNullable<Schema["AnswerQuota"]["operator"]>;

export interface AnswerQuota {
  answerType: QuestionType;
  value: number;
  /** Bỏ trống: "đúng". */
  operator?: AnswerQuotaOperator;
  /** Bỏ trống: mọi định dạng đáp án. */
  answerFormats?: AnswerFormat[];
}

export interface AnswerQuotas {
  unit: MatrixUnit;
  items: AnswerQuota[];
}

export interface TopicMatrixRow {
  id: string;
  name: string;
  gradeCode?: string;
  nodeIds: string[];
  unresolved?: UnresolvedNode[];
  cells: Array<{ difficultyCode: string; count: number }>;
  enforcement?: QuotaEnforcement;
}

export type LayoutMode = NonNullable<Schema["ExamSection"]["layoutMode"]>;

export type ChoiceGroup = "NATURAL" | "SOCIAL";
export type AudioRequirement = "ANY" | "REQUIRED" | "FORBIDDEN";
export type MapidMode = "ALL" | "MATRIX";
export type MapidRuleType = "PRESENT" | "COUNT" | "ONLY_IN_GROUP" | "SOURCE";
export type MapidComparator = "EXACT" | "AT_LEAST";
/** Loại câu mà quy tắc của môn áp dụng (uniworkos UNI-1770): mọi dòng câu đơn hoặc mọi dòng câu chùm. */
export type MapidQuestionKind = "SINGLE" | "SET";

export interface MapidRule {
  id: string;
  type: MapidRuleType;
  groupId?: string | null;
  /** Chỉ khi không có `groupId`: quy tắc của môn thu hẹp vào các dòng cùng loại câu. */
  questionKind?: MapidQuestionKind | null;
  nodeIds: string[];
  comparator?: MapidComparator;
  count?: number | null;
  percent?: number | null;
  /** Tên nhóm đã bị xóa khỏi bản nháp; chỉ giữ ở client, không gửi lên máy chủ. */
  deletedGroupName?: string;
  /** Mã MAPID của mẫu chưa có nút ở môi trường đang chạy (R-6). */
  unresolved?: UnresolvedNode[];
}

export interface ExamSection {
  id: string;
  subjectCode: string;
  questionCount: number | null;
  knowledgeScope: KnowledgeScope | null;
  answerQuotas: AnswerQuotas | null;
  matrix: BlockMatrix | null;
  choiceGroup: ChoiceGroup | null;
  blocks: QuestionBlock[];
  topicQuotas?: TopicQuota[];
  audioRequirement?: AudioRequirement;
  mapidMode?: MapidMode;
  mapidRules?: MapidRule[];
  mixBlocks?: boolean;
  layoutMode?: LayoutMode;
  topicMatrix?: TopicMatrixRow[];
}

export interface ExamPartOption {
  id: string;
  kind: "SUBJECT" | "COMBINATION" | "BRANCH" | "SUBJECT_CHOICE";
  code: string;
  name?: string | null;
  sections: ExamSection[];
  chooseSubjects: number | null;
  countsByPick: number[] | null;
  expertConfirmed?: boolean;
  blocks?: QuestionBlock[];
}

export interface ExamPart {
  id: string;
  order: number;
  name: string;
  durationMinutes: number | null;
  questionCount: number;
  questionCountOnPaper: number;
  questionCountRequired: number;
  participation: { mode: "ALL" | "CHOICE"; choose: number | null };
  maxPoints?: number | null;
  mode: "FIXED" | "CHOICE";
  sections: ExamSection[];
  options: ExamPartOption[];
  subjectPool?: ExamSection[] | null;
  codeSource?: { source: string; branch: string | null } | null;
  displaySegments?: DisplaySegment[];
}

export interface ExamVersion {
  version: number | null;
  state: "WORKING" | "SERVING" | "RETIRED";
  publishedAt: string | null;
  publishedBy: PersonRef | null;
  attemptCount: number;
  note: string | null;
}

export interface ExamDetail extends Omit<ExamSummary, "deletable" | "deleteBlockReason"> {
  navigationMode?: ExamNavigationMode;
  aiEssayDraft?: boolean;
  description: string | null;
  instructions: string | null;
  templateCode: string | null;
  buildMode: ExamBuildMode;
  structureYear: number | null;
  matrixYear: number | null;
  yearsConfirmed: boolean;
  parts: ExamPart[];
  versions: ExamVersion[];
}

export interface ListExamsQuery {
  q?: string;
  kind?: ExamKind;
  scope?: ExamScope;
  subjectCode?: string;
  status?: ExamStatus;
  checkStatus?: ExamCheckStatus;
  hasUnpublishedChanges?: boolean;
  page?: number;
  size?: number;
  sort?: string;
}

export type ExamListPage = ApiPage<ExamSummary>;

export interface ExamTemplate {
  code: string;
  kind: ExamKind;
  scope: ExamScope;
  name: string;
  partCode?: string | null;
  subjectCode?: string | null;
  structureYear?: number | null;
  matrixYear?: number | null;
  timing: ExamTiming;
  durationMinutes: number | null;
  maxScore: number | null;
  buildMode?: ExamBuildMode | null;
  isDefault?: boolean | null;
  label?: string | null;
  summary?: string | null;
  expertNote?: string | null;
  /** `false`: mẫu đã ngừng dùng, chỉ còn làm nguồn gốc của bài cũ (V-ACT Tư duy khoa học, uniworkos 1768). */
  active?: boolean | null;
  parts: ExamTemplatePart[];
}

export interface TypeCount {
  questionType: QuestionType | "ANY";
  questionCount: number;
}

export interface ExamTemplatePart {
  partId?: string | null;
  order?: number | null;
  name: string;
  questionCount: number;
  durationMinutes: number | null;
  mode: "FIXED" | "CHOICE";
  subjectCode?: string | null;
  points?: number | null;
  maxPoints?: number | null;
  sections?: ExamTemplateSection[];
  options?: Array<{
    kind: ExamPartOption["kind"];
    code: string;
    name?: string | null;
    subjectCounts?: number[];
    expertConfirmed?: boolean;
    blocks?: ExamTemplateBlock[];
    subjectChoice?: TemplateSubjectChoice;
  }>;
  blocks?: ExamTemplateBlock[];
  displaySegments?: DisplaySegment[];
  questionTypes?: TypeCount[];
}

export interface ExamTemplateSection {
  sectionId?: string | null;
  subjectCode: string;
  questionCount: number | null;
  blocks?: ExamTemplateBlock[];
  audioRequirement?: AudioRequirement;
  knowledgeScope?: KnowledgeScope | null;
  answerQuotas?: AnswerQuotas | null;
  matrix?: BlockMatrix | null;
  choiceGroup?: ChoiceGroup | null;
  layoutMode?: LayoutMode;
  topicMatrix?: TopicMatrixRow[];
}

export interface TemplateSubjectChoice {
  sections: ExamTemplateSection[];
  chooseSubjects: number;
  countsByPick: number[];
}

export interface ExamTemplateBlock {
  name: string;
  questionType: QuestionType | null;
  questionCount: number | null;
  requiredPointsPerQuestion: number | null;
  setCount?: number | null;
  setSize?: number | null;
  competencyCode?: string | null;
  expectedScoring?: BlockExpectedScoring;
  childAnswerType?: QuestionType | null;
  templateGroupCode?: string | null;
  answerTypeLocked?: boolean;
  knowledgeScope?: KnowledgeScope | null;
  matrix?: BlockMatrix | null;
  childConditions?: ChildCondition[];
  itemShape?: ItemShape | null;
  questionPercent?: number;
  setCountRange?: CountRange;
  setSizeRange?: CountRange;
  positionRow?: boolean;
  topicLabel?: string;
}

export interface CreateExamRequest {
  name: string;
  code: string;
  kind: ExamKind;
  scope: ExamScope;
  partCodes?: string[] | null;
  subjectCode?: string | null;
  buildMode?: ExamBuildMode | null;
  timing?: ExamTiming | null;
  navigationMode?: ExamNavigationMode | null;
  description: string | null;
  instructions?: string | null;
  durationMinutes?: number | null;
  maxScore?: number | null;
  overview?: ExamOverviewRow[];
}

export interface UpdateExamInfoRequest {
  name?: string;
  code?: string;
  kind?: ExamKind;
  scope?: ExamScope;
  partCodes?: string[] | null;
  subjectCode?: string | null;
  buildMode?: ExamBuildMode | null;
  timing?: ExamTiming | null;
  navigationMode?: ExamNavigationMode | null;
  description?: string | null;
  instructions?: string | null;
  durationMinutes?: number | null;
  maxScore?: number | null;
  yearsConfirmed?: boolean;
  confirmReplace?: boolean;
  expectedRevision: number;
}

export type StructureOverviewPolicy = "KEEP_EDITED" | "USE_TEMPLATE";

export interface ApplyExamTemplateRequest {
  templateCode: string;
  confirmReplace: boolean;
  overviewPolicy?: StructureOverviewPolicy | null;
  expectedRevision: number;
}

export interface ExamSectionState {
  partId: string | null;
  sectionId: string | null;
  subjectCode: string | null;
  state: "INCOMPLETE" | "CHECKED" | "NEEDS_CHECK";
}

export interface StructureCombination {
  code: string;
  examCode: string | null;
  partId: string | null;
  subjectCodes: string[];
  missingSubjects: string[];
  nameVi: string | null;
  nameEn: string | null;
}

export interface ExamStructure {
  examId: string;
  revision: number;
  parts: ExamPart[];
  combinations?: StructureCombination[];
  sectionStates?: ExamSectionState[] | null;
  examQuotas?: ExamQuota[];
}

export interface ExamStructureSummaryRow {
  name: string | null;
  partId: string | null;
  sectionId: string | null;
  blockId: string | null;
  target: number | null;
  allocated: number | null;
  difference: number | null;
  essayCount: number | null;
  objectiveCount: number | null;
  setCount: number | null;
  commandCount: number | null;
  childCount: number | null;
  maxPoints: number | null;
}

export interface ExamStructureSummary {
  rows: ExamStructureSummaryRow[];
}

export interface UpdateExamStructureRequest {
  examQuotas?: ExamQuota[];
  parts: ExamPart[];
  expectedRevision: number;
}

export interface DiscontinueExamRequest {
  examId: string;
  expectedRevision: number;
  idempotencyKey: string;
}

export interface SuggestExamCodeQuery {
  kind: ExamKind;
  scope: ExamScope;
  partCodes?: string[] | null;
  subjectCode?: string | null;
}

export interface CountKnowledgeScope extends KnowledgeScope {
  excludedNodeIds?: string[];
  nodeGroups?: string[][];
  everyChildSameNode?: boolean;
}

export interface AvailableQuestionsQuery {
  subjectCode: string;
  questionType: QuestionType | null;
  answerTypes: QuestionType[];
  childAnswerType: QuestionType | null;
  knowledgeScope: CountKnowledgeScope | null;
  tagCodes?: string[];
  competencyCodes?: string[];
  itemShape?: ItemShape | null;
  answerFormats?: string[];
  childConditions?: ChildCondition[];
}

export interface SubjectAvailableQuestionsQuery {
  subjectCode: string;
  groups: AvailableQuestionsQuery[];
}

export interface AvailableQuestionCounts {
  total: number;
  cells: MatrixCell[];
  byAnswerType: Array<{ answerType: QuestionType; value: number }>;
  byCompetency?: MatrixDimensionValue[];
}
