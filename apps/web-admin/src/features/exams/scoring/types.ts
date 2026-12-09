/** Bước 3 "Thiết lập điểm" (UNI-1744 v2): kiểu dữ liệu phía giao diện, ánh xạ từ `ExamScoringResponse`. */

export const SCORING_MODES = [
  "FIXED_POINTS",
  "COUNT_TABLE",
  "PER_UNIT",
  "ALL_OR_NOTHING",
  "MULTI_ANSWER",
  "MANUAL",
  "QUESTION_POINTS",
] as const;
export type ScoringMode = (typeof SCORING_MODES)[number];

export const SCORING_STATUSES = ["OFFICIAL", "CONVENTION", "UNDEFINED"] as const;
export type ScoringStatus = (typeof SCORING_STATUSES)[number];

export const WRONG_SELECTION_POLICIES = ["IGNORE", "DEDUCT_PER_WRONG", "ZERO_QUESTION"] as const;
export type WrongSelectionPolicy = (typeof WRONG_SELECTION_POLICIES)[number];

export type ScoringLevel = "PART_OVERRIDE" | "SUBJECT_OVERRIDE" | "KIND_DEFAULT" | "EXAM_FALLBACK";
export type SetupMode = "BY_SUBJECT" | "BY_PART";
export type OverrideScope = "PART" | "SUBJECT";
export type InputMode = "PER_QUESTION" | "PART_TOTAL";
export type RestoreScope = "EXAM" | "UNIT" | "CELL";

export interface MultiAnswerConfig {
  /** Khóa 2, 3, 4 (số đáp án đúng của câu) → danh sách điểm cho k = 1..N đáp án đúng chọn được. */
  tables: Record<number, (number | null)[]>;
  wrongPolicy: WrongSelectionPolicy | null;
  wrongPenalty: number | null;
  nonNegative: boolean;
}

export interface ScoringRule {
  mode: ScoringMode | null;
  points: number | null;
  unitPoints: number | null;
  levels: (number | null)[] | null;
  multiAnswer: MultiAnswerConfig | null;
  wrongPoints: number | null;
  blankPoints: number | null;
}

export interface ScoringIssue {
  code: string;
  cellKey: string | null;
  field: string | null;
  blocking: boolean;
  args: string[];
}

export interface ScoringFingerprint {
  questionCount: number | null;
  unitsPerQuestion: number | null;
  omitted: boolean;
}

export interface RuleTemplate {
  code: string;
  name: string;
  nameEn: string | null;
  questionType: string;
  rule: ScoringRule;
  status: ScoringStatus;
  source: string | null;
  usedByKinds: string[];
  revision: number;
}

export interface KindDefault {
  questionType: string;
  rule: ScoringRule | null;
  ruleTemplateCode: string | null;
  ruleTemplateName: string | null;
  status: ScoringStatus;
  source: string | null;
  usedByUnitCount: number;
  overriddenUnitCount: number;
  revision: number;
}

export interface ScoringOverride {
  scope: OverrideScope;
  partId: string | null;
  subjectCode: string | null;
  questionType: string;
  rule: ScoringRule | null;
  ruleTemplateCode: string | null;
  inputMode: InputMode;
  partTotal: number | null;
  status: ScoringStatus;
  source: string | null;
}

export interface ScoringUnit {
  unitId: string;
  unitKind: "SUBJECT" | "PART";
  name: string;
  subjectCodes: string[];
  questionCount: number;
  actualTotal: number | null;
  targetScale: number | null;
  scaleMatch: boolean;
  hasOverride: boolean;
  needsReview: boolean;
  missingRuleCount: number;
}

export interface ScoringBlockPoint {
  blockId: string;
  blockName: string | null;
  questionCount: number;
  pointsPerQuestion: number;
}

export interface ScoringCell {
  cellKey: string;
  unitId: string;
  partId: string;
  partName: string;
  partOrder: number;
  subjectCode: string | null;
  optionId: string | null;
  optionCode: string | null;
  optionName: string | null;
  questionType: string;
  requiredCount: number;
  onPaperCount: number;
  unitsPerQuestion: number | null;
  omitted: boolean;
  fromCluster: boolean;
  blockIds: string[];
  effectiveRule: ScoringRule | null;
  defaultRule: ScoringRule | null;
  level: ScoringLevel | null;
  ruleTemplateCode: string | null;
  ruleTemplateName: string | null;
  inputMode: InputMode;
  partTotal: number | null;
  maxPerQuestion: number | null;
  cellMax: number | null;
  status: ScoringStatus | null;
  source: string | null;
  overridden: boolean;
  needsReview: boolean;
  fingerprint: ScoringFingerprint | null;
  previous: ScoringFingerprint | null;
  issues: ScoringIssue[];
  blockPoints?: ScoringBlockPoint[];
}

export interface AutoChecks {
  scaleMatched: boolean;
  questionCountMatched: boolean;
  allTypesHaveRules: boolean;
  conventionRuleCount: number;
  undefinedRuleCount: number;
  needsReviewCount: number;
  mismatchedUnitIds: string[];
  canCompleteStep3: boolean;
}

export interface ScoringBand {
  from: number | null;
  to: number | null;
  label: string;
}

export interface ScoringSettings {
  bands: ScoringBand[];
}

export interface ScoringSource {
  templateCode: string | null;
  templateLabel: string | null;
  kindCode: string | null;
  kindName: string | null;
  scope: string | null;
  partCode: string | null;
  subjectCode: string | null;
  structureYear: number | null;
  migrated: boolean;
}

export interface ExamScoring {
  examId: string;
  revision: number;
  source: ScoringSource | null;
  setupMode: SetupMode;
  kindDefaults: KindDefault[];
  kindDefaultsStatus: ScoringStatus;
  templates: RuleTemplate[];
  units: ScoringUnit[];
  cells: ScoringCell[];
  overrides: ScoringOverride[];
  examRule: ScoringRule | null;
  settings: ScoringSettings;
  checks: AutoChecks;
  issues: ScoringIssue[];
  examTotal: number | null;
  examTargetScale: number | null;
  examComplete: boolean;
  blocking: boolean;
  hasOverrides: boolean;
}

export interface ScoringDraft {
  examRule: ScoringRule | null;
  overrides: ScoringOverride[];
  reviewedCellKeys: string[];
  settings: ScoringSettings;
}

export interface RestoreChange {
  cellKey: string;
  label: string;
  current: ScoringRule | null;
  defaults: ScoringRule | null;
  currentMax: number | null;
  defaultMax: number | null;
}

export interface RestorePreview {
  changes: RestoreChange[];
  applied: boolean;
  scoring: ExamScoring | null;
}

export interface TrialAnswer {
  cellKey?: string;
  blockId?: string;
  rule?: ScoringRule;
  units?: number;
  correctUnits?: number;
  blank?: boolean;
  correctSelected?: number;
  wrongSelected?: number;
  totalCorrect?: number;
}

export interface TrialLine {
  cellKey: string;
  earned: number;
  max: number | null;
  outcome: string;
  reason: string | null;
  level: ScoringLevel | null;
}

export interface TrialResult {
  lines: TrialLine[];
  total: number;
  max: number;
  band: string | null;
}
